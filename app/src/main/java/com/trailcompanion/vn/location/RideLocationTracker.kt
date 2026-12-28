package com.trailcompanion.vn.location

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.util.GeoMath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

data class LiveGpsReading(
    val point: GeoPoint3D,
    val speedKmh: Float,
    val accuracyMeters: Float,
    val bearingDegrees: Float
)

/**
 * Bộ thu nhận vị trí GPS, Cao độ & Hướng di chuyển mượt (Heading Fusion):
 * - Ưu tiên FusedLocationProviderClient, đồng thời có fallback sang Android LocationManager
 *   để chạy tốt trên cả các dòng máy Android nội địa/máy yếu không có Google Play Services.
 * - Kết hợp thêm cảm biến Khí áp kế (Barometer TYPE_PRESSURE) nếu máy hỗ trợ để đo cao độ mượt hơn.
 * - Kết hợp GPS Bearing (khi đang chạy >= 4 km/h) và La bàn phần cứng (TYPE_ROTATION_VECTOR /
 *   Accelerometer + Magnetometer khi đứng yên) giúp bản đồ xoay mượt kiểu Google Maps Trip.
 */
class RideLocationTracker(private val context: Context) : SensorEventListener {

    private val fusedClient: FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(context)
    private val locationManager =
        context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val sensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private val _latestReading = MutableStateFlow<LiveGpsReading?>(null)
    val latestReading: StateFlow<LiveGpsReading?> = _latestReading.asStateFlow()

    private val _headingDegrees = MutableStateFlow(0f)
    val headingDegrees: StateFlow<Float> = _headingDegrees.asStateFlow()

    private val _hasLiveHeading = MutableStateFlow(false)
    val hasLiveHeading: StateFlow<Boolean> = _hasLiveHeading.asStateFlow()

    private var barometerAltitudeMeters: Double? = null
    private var isTracking = false
    private var isHighFrequencyNavMode = false

    // Dữ liệu hỗ trợ lọc mượt hướng di chuyển (GPS Bearing + La bàn)
    private var previousGpsPoint: GeoPoint3D? = null
    private var lastMovementHeadingMs: Long = 0L
    private var lastCompassEmitMs: Long = 0L
    private val rotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)
    private var lastAccelValues: FloatArray? = null
    private var lastMagnetValues: FloatArray? = null
    private var hasRotationVectorSensor = false

    private val fusedCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let { onNewAndroidLocation(it) }
        }
    }

    private val fallbackListener = LocationListener { loc ->
        onNewAndroidLocation(loc)
    }

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    fun startTracking() {
        if (isTracking || !hasLocationPermission()) return
        isTracking = true

        // 1. Đăng ký cảm biến áp suất khí quyển (nếu có) để hỗ trợ đo cao độ
        sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let { pressureSensor ->
            sensorManager.registerListener(this, pressureSensor, SensorManager.SENSOR_DELAY_UI)
        }

        // 2. Đăng ký cảm biến la bàn để xoay bản đồ theo hướng điện thoại khi đứng yên / chạy chậm
        val rotationVector = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (rotationVector != null) {
            hasRotationVectorSensor = true
            sensorManager.registerListener(this, rotationVector, SensorManager.SENSOR_DELAY_UI)
        } else {
            hasRotationVectorSensor = false
            sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { acc ->
                sensorManager.registerListener(this, acc, SensorManager.SENSOR_DELAY_UI)
            }
            sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)?.let { mag ->
                sensorManager.registerListener(this, mag, SensorManager.SENSOR_DELAY_UI)
            }
        }

        requestLocationStream()

        // Bật song song GPS_PROVIDER dự phòng nếu thiết bị không có GMS
        if (_latestReading.value == null) {
            runCatching {
                locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    ?.let { onNewAndroidLocation(it) }
            }
        }
    }

    /**
     * Bật tần suất định vị cao (1 giây / 1 mét) khi đang ở chế độ Dẫn đường Trip để bản đồ
     * di chuyển và xoay mượt như Google Maps; trả về tiết kiệm pin khi kết thúc chuyến đi.
     */
    fun setHighFrequencyNavigationMode(enabled: Boolean) {
        if (isHighFrequencyNavMode == enabled) return
        isHighFrequencyNavMode = enabled
        if (isTracking && hasLocationPermission()) {
            runCatching { fusedClient.removeLocationUpdates(fusedCallback) }
            runCatching { locationManager.removeUpdates(fallbackListener) }
            requestLocationStream()
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestLocationStream() {
        val intervalMs = if (isHighFrequencyNavMode) 1_000L else 2_500L
        val minIntervalMs = if (isHighFrequencyNavMode) 750L else 1_500L
        val minDistanceMeters = if (isHighFrequencyNavMode) 1.5f else 3f

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMs)
            .setMinUpdateIntervalMillis(minIntervalMs)
            .setMinUpdateDistanceMeters(minDistanceMeters)
            .build()

        runCatching {
            fusedClient.requestLocationUpdates(request, fusedCallback, Looper.getMainLooper())
            fusedClient.lastLocation.addOnSuccessListener { loc ->
                loc?.let { onNewAndroidLocation(it) }
            }
        }.onFailure {
            startNativeLocationManagerFallback()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startNativeLocationManagerFallback() {
        val intervalMs = if (isHighFrequencyNavMode) 1_000L else 2_500L
        val minDist = if (isHighFrequencyNavMode) 1.5f else 3f
        runCatching {
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    intervalMs,
                    minDist,
                    fallbackListener,
                    Looper.getMainLooper()
                )
            } else if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    3_500L,
                    5f,
                    fallbackListener,
                    Looper.getMainLooper()
                )
            }
        }
    }

    fun stopTracking() {
        if (!isTracking) return
        isTracking = false
        runCatching { fusedClient.removeLocationUpdates(fusedCallback) }
        runCatching { locationManager.removeUpdates(fallbackListener) }
        runCatching { sensorManager.unregisterListener(this) }
    }

    private fun onNewAndroidLocation(loc: Location) {
        val altitude = when {
            loc.hasAltitude() && abs(loc.altitude) > 0.1 -> loc.altitude
            barometerAltitudeMeters != null -> barometerAltitudeMeters!!
            else -> 0.0
        }
        val speedKmh = if (loc.hasSpeed()) loc.speed * 3.6f else 0f
        val newPoint = GeoPoint3D(
            latitude = loc.latitude,
            longitude = loc.longitude,
            altitudeMeters = altitude,
            timestampEpochMs = System.currentTimeMillis()
        )

        // Khi đang chạy xe (>= 4 km/h), ưu tiên GPS bearing để không bị nhiễu từ trường từ khung xe
        val prevPt = previousGpsPoint
        val movedMeters = prevPt?.let { GeoMath.distanceMeters(it, newPoint) } ?: 0.0
        val computedGpsHeading: Float? = when {
            loc.hasBearing() && speedKmh >= 4.0f -> GeoMath.normalizeDegrees(loc.bearing)
            prevPt != null && movedMeters >= 4.0 -> GeoMath.bearingDegrees(prevPt, newPoint).toFloat()
            loc.hasBearing() && loc.bearing != 0f -> GeoMath.normalizeDegrees(loc.bearing)
            else -> null
        }

        if (computedGpsHeading != null) {
            lastMovementHeadingMs = System.currentTimeMillis()
            emitSmoothedHeading(computedGpsHeading, alpha = 0.40f, deadbandDeg = 1.0f)
        }
        if (prevPt == null || movedMeters >= 2.5) {
            previousGpsPoint = newPoint
        }

        _latestReading.value = LiveGpsReading(
            point = newPoint,
            speedKmh = speedKmh,
            accuracyMeters = if (loc.hasAccuracy()) loc.accuracy else 15f,
            bearingDegrees = computedGpsHeading ?: _headingDegrees.value
        )
    }

    private fun emitSmoothedHeading(targetDeg: Float, alpha: Float, deadbandDeg: Float) {
        val normalizedTarget = GeoMath.normalizeDegrees(targetDeg)
        if (!_hasLiveHeading.value) {
            _headingDegrees.value = normalizedTarget
            _hasLiveHeading.value = true
            return
        }
        val delta = abs(GeoMath.shortestAngleDeltaDegrees(_headingDegrees.value, normalizedTarget))
        if (delta >= deadbandDeg) {
            _headingDegrees.value = GeoMath.smoothHeadingDegrees(_headingDegrees.value, normalizedTarget, alpha)
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null || event.values.isEmpty()) return
        when (event.sensor.type) {
            Sensor.TYPE_PRESSURE -> {
                val hPa = event.values[0]
                if (hPa in 500f..1100f) {
                    barometerAltitudeMeters = SensorManager.getAltitude(
                        SensorManager.PRESSURE_STANDARD_ATMOSPHERE,
                        hPa
                    ).toDouble()
                }
            }

            Sensor.TYPE_ROTATION_VECTOR -> {
                handleCompassAzimuthIfStationary {
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    SensorManager.getOrientation(rotationMatrix, orientationAngles)
                    GeoMath.normalizeDegrees(Math.toDegrees(orientationAngles[0].toDouble()).toFloat())
                }
            }

            Sensor.TYPE_ACCELEROMETER -> {
                if (!hasRotationVectorSensor) {
                    lastAccelValues = event.values.clone()
                    tryComputeFallbackCompass()
                }
            }

            Sensor.TYPE_MAGNETIC_FIELD -> {
                if (!hasRotationVectorSensor) {
                    lastMagnetValues = event.values.clone()
                    tryComputeFallbackCompass()
                }
            }
        }
    }

    private fun tryComputeFallbackCompass() {
        val acc = lastAccelValues ?: return
        val mag = lastMagnetValues ?: return
        handleCompassAzimuthIfStationary {
            if (SensorManager.getRotationMatrix(rotationMatrix, null, acc, mag)) {
                SensorManager.getOrientation(rotationMatrix, orientationAngles)
                GeoMath.normalizeDegrees(Math.toDegrees(orientationAngles[0].toDouble()).toFloat())
            } else {
                null
            }
        }
    }

    /**
     * Chỉ dùng la bàn khi xe đang đứng yên / chạy chậm (< 4.5 km/h) và chưa có GPS bearing tươi,
     * giới hạn tần suất ~12 Hz để bản đồ xoay êm và tiết kiệm CPU/Pin.
     */
    private inline fun handleCompassAzimuthIfStationary(computeAzimuth: () -> Float?) {
        val now = System.currentTimeMillis()
        if (now - lastCompassEmitMs < 85L) return
        val currentSpeed = _latestReading.value?.speedKmh ?: 0f
        if (currentSpeed >= 4.5f && (now - lastMovementHeadingMs) < 3_000L) return

        val azimuth = computeAzimuth() ?: return
        lastCompassEmitMs = now
        emitSmoothedHeading(azimuth, alpha = 0.20f, deadbandDeg = 2.0f)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
