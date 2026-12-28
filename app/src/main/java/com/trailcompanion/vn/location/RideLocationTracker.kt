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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LiveGpsReading(
    val point: GeoPoint3D,
    val speedKmh: Float,
    val accuracyMeters: Float,
    val bearingDegrees: Float
)

/**
 * Bộ thu nhận vị trí GPS & Cao độ chính xác:
 * - Ưu tiên FusedLocationProviderClient, đồng thời có fallback sang Android LocationManager
 *   để chạy tốt trên cả các dòng máy Android nội địa/máy yếu không có Google Play Services.
 * - Kết hợp thêm cảm biến Khí áp kế (Barometer TYPE_PRESSURE) nếu máy hỗ trợ để đo cao độ mượt hơn.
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

    private var barometerAltitudeMeters: Double? = null
    private var isTracking = false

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

        // Đăng ký cảm biến áp suất khí quyển (nếu có) để hỗ trợ đo cao độ
        sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let { pressureSensor ->
            sensorManager.registerListener(this, pressureSensor, SensorManager.SENSOR_DELAY_UI)
        }

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2_500L)
            .setMinUpdateIntervalMillis(1_500L)
            .setMinUpdateDistanceMeters(3f)
            .build()

        runCatching {
            fusedClient.requestLocationUpdates(request, fusedCallback, Looper.getMainLooper())
            fusedClient.lastLocation.addOnSuccessListener { loc ->
                loc?.let { onNewAndroidLocation(it) }
            }
        }.onFailure {
            startNativeLocationManagerFallback()
        }

        // Bật song song GPS_PROVIDER dự phòng nếu thiết bị không có GMS
        if (_latestReading.value == null) {
            runCatching {
                locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    ?.let { onNewAndroidLocation(it) }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startNativeLocationManagerFallback() {
        runCatching {
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    2_500L,
                    3f,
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
            loc.hasAltitude() && kotlin.math.abs(loc.altitude) > 0.1 -> loc.altitude
            barometerAltitudeMeters != null -> barometerAltitudeMeters!!
            else -> 0.0
        }
        val speedKmh = if (loc.hasSpeed()) loc.speed * 3.6f else 0f
        _latestReading.value = LiveGpsReading(
            point = GeoPoint3D(
                latitude = loc.latitude,
                longitude = loc.longitude,
                altitudeMeters = altitude,
                timestampEpochMs = System.currentTimeMillis()
            ),
            speedKmh = speedKmh,
            accuracyMeters = if (loc.hasAccuracy()) loc.accuracy else 15f,
            bearingDegrees = if (loc.hasBearing()) loc.bearing else 0f
        )
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_PRESSURE && event.values.isNotEmpty()) {
            val hPa = event.values[0]
            if (hPa in 500f..1100f) {
                barometerAltitudeMeters = SensorManager.getAltitude(
                    SensorManager.PRESSURE_STANDARD_ATMOSPHERE,
                    hPa
                ).toDouble()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
