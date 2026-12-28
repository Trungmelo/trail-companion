package com.trailcompanion.vn.safety

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.trailcompanion.vn.core.model.MotionSafetyState
import com.trailcompanion.vn.core.model.VibrationLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Hệ thống phát hiện té xe / tai nạn ĐA TẦNG (4 tầng chống báo động giả):
 *
 * - Tầng 1 (Điều kiện đang chạy xe — Speed Gate):
 *   Theo dõi tốc độ GPS đỉnh trong 12 giây gần nhất. Khi người dùng đang đứng yên (< 12 km/h),
 *   cầm máy xoay tay, bỏ túi hay đặt máy xuống bàn sẽ KHÔNG kích hoạt báo động té xe.
 * - Tầng 2 (Xác thực xung va chạm thật — Multi-Sample High-G + Gyro Tumble):
 *   Bỏ kích hoạt bằng Gyroscope đơn lẻ. Yêu cầu tối thiểu 2 mẫu gia tốc liên tiếp vượt ngưỡng cao
 *   (6.5G đường nhựa / 8.0G off-road) kết hợp xoay lắc Gyro mạnh (hoặc cú va cực mạnh >= 9.0G/11.0G)
 *   và người dùng không chạm màn hình trong 5 giây gần nhất.
 * - Tầng 3 (Xác minh bất động sau va chạm — 5 giây Post-Impact Verification):
 *   Sau cú va chạm, chờ 5 giây để xác minh: nếu người dùng chạm màn hình hoặc xe vẫn tiếp tục
 *   chạy bình thường (>= 12 km/h — chỉ vừa sụp ổ gà rồi đi tiếp) → tự hủy im lặng 100%.
 *   Chỉ khi xe dừng hẳn / nằm bất động sau 5 giây mới chuyển sang Tầng 4.
 * - Tầng 4 (Đếm ngược 30 giây kèm còi & rung, có nút "TÔI AN TOÀN").
 */
class GyroCrashDetector(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onEmergencyCountdownFinished: (phoneNumber: String, reason: String) -> Unit
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private val _safetyState = MutableStateFlow(MotionSafetyState())
    val safetyState: StateFlow<MotionSafetyState> = _safetyState.asStateFlow()

    private var lastUserInteractionMs: Long = System.currentTimeMillis()
    private var lastGyroSpikeMs: Long = 0L
    private var smoothedVibrationG: Float = 0f
    private var consecutiveHighGSamples: Int = 0

    // Bộ đệm tốc độ GPS trong 12 giây gần nhất để xác nhận xe thực sự đang di chuyển trước va chạm
    private val recentSpeedSamples = ArrayDeque<Pair<Long, Float>>()
    private var latestGpsSpeedKmh: Float = 0f
    private var lastGpsSpeedUpdateMs: Long = 0L

    // Ngưỡng chống báo giả đã được nâng hợp lý hơn
    private var impactGThreshold: Float = NORMAL_IMPACT_G
    private var severeSoloImpactGThreshold: Float = NORMAL_SEVERE_SOLO_G
    private var gyroRollThresholdRad: Float = NORMAL_GYRO_RAD

    private var verificationJob: Job? = null
    private var countdownJob: Job? = null
    private var watchdogTickerJob: Job? = null
    private var isStarted = false

    fun startMonitoring() {
        if (isStarted) return
        isStarted = true

        sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { gyro ->
            sensorManager.registerListener(this, gyro, SensorManager.SENSOR_DELAY_GAME)
        }
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { accel ->
            sensorManager.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME)
        }

        watchdogTickerJob?.cancel()
        watchdogTickerJob = scope.launch(Dispatchers.Default) {
            while (isActive) {
                val now = System.currentTimeMillis()
                val idleSec = (now - lastUserInteractionMs) / 1000L
                val peakSpeed = computeRecentPeakSpeedKmh(now)
                _safetyState.update {
                    it.copy(
                        secondsSinceLastUserTouch = idleSec,
                        recentPeakSpeedKmh = peakSpeed
                    )
                }
                delay(1_000L)
            }
        }
    }

    fun stopMonitoring() {
        isStarted = false
        runCatching { sensorManager.unregisterListener(this) }
        watchdogTickerJob?.cancel()
        cancelPendingVerification()
        cancelSosCountdown()
    }

    fun setMonitoringEnabled(enabled: Boolean) {
        _safetyState.update { it.copy(isMonitoringEnabled = enabled) }
        if (enabled) {
            startMonitoring()
        } else {
            cancelPendingVerification()
            cancelSosCountdown()
        }
    }

    fun setEmergencyPhoneNumber(phone: String) {
        _safetyState.update { it.copy(emergencyPhoneNumber = phone.trim().ifBlank { "115" }) }
    }

    fun setOffRoadHighToleranceMode(isOffRoad: Boolean) {
        impactGThreshold = if (isOffRoad) OFFROAD_IMPACT_G else NORMAL_IMPACT_G
        severeSoloImpactGThreshold = if (isOffRoad) OFFROAD_SEVERE_SOLO_G else NORMAL_SEVERE_SOLO_G
        gyroRollThresholdRad = if (isOffRoad) OFFROAD_GYRO_RAD else NORMAL_GYRO_RAD
        _safetyState.update { it.copy(isOffRoadMode = isOffRoad) }
    }

    /**
     * Cập nhật tốc độ GPS thực tế từ RideLocationTracker để kích hoạt Tầng 1 (Speed Gate)
     * và Tầng 3 (tự hủy nếu xe vẫn tiếp tục chạy sau cú xóc ổ gà).
     */
    fun updateCurrentSpeedKmh(speedKmh: Float) {
        val now = System.currentTimeMillis()
        val safeSpeed = max(0f, speedKmh)
        latestGpsSpeedKmh = safeSpeed
        lastGpsSpeedUpdateMs = now

        synchronized(recentSpeedSamples) {
            recentSpeedSamples.addLast(now to safeSpeed)
            while (recentSpeedSamples.isNotEmpty() && (now - recentSpeedSamples.first().first) > SPEED_WINDOW_MS) {
                recentSpeedSamples.removeFirst()
            }
        }

        val peakSpeed = computeRecentPeakSpeedKmh(now)
        _safetyState.update {
            it.copy(
                currentSpeedKmh = safeSpeed,
                recentPeakSpeedKmh = peakSpeed
            )
        }
    }

    /**
     * Được gọi từ MainActivity mỗi khi người dùng chạm tay vào màn hình.
     */
    fun notifyUserTouchInteraction() {
        lastUserInteractionMs = System.currentTimeMillis()
        // Người dùng vừa chủ động chạm màn hình → hủy ngay nếu đang trong pha xác minh 5 giây sau xóc
        cancelPendingVerification()
        _safetyState.update { it.copy(secondsSinceLastUserTouch = 0L) }
    }

    /**
     * Cho phép người dùng bấm test thử quy trình đếm ngược SOS mà không cần làm rơi điện thoại.
     */
    fun triggerSimulatedCrashTest() {
        cancelPendingVerification()
        startSosCountdown("Kiểm tra thử nghiệm cảnh báo ngã xe / va chạm (Gyroscope + G-Force)")
    }

    fun triggerImmediateManualSos() {
        cancelPendingVerification()
        val number = _safetyState.value.emergencyPhoneNumber
        cancelSosCountdown()
        onEmergencyCountdownFinished(number, "Người dùng kích hoạt gọi khẩn cấp SOS thủ công")
    }

    fun cancelSosCountdown() {
        countdownJob?.cancel()
        countdownJob = null
        cancelPendingVerification()
        _safetyState.update {
            it.copy(
                sosCountdownSeconds = null,
                triggerReason = "",
                isVerifyingImpactStillness = false,
                vibrationLevel = VibrationLevel.SMOOTH_RIDE
            )
        }
    }

    private fun cancelPendingVerification() {
        verificationJob?.cancel()
        verificationJob = null
        _safetyState.update { it.copy(isVerifyingImpactStillness = false) }
    }

    private fun computeRecentPeakSpeedKmh(nowMs: Long): Float {
        synchronized(recentSpeedSamples) {
            while (recentSpeedSamples.isNotEmpty() && (nowMs - recentSpeedSamples.first().first) > SPEED_WINDOW_MS) {
                recentSpeedSamples.removeFirst()
            }
            return recentSpeedSamples.maxOfOrNull { it.second } ?: 0f
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!_safetyState.value.isMonitoringEnabled) return
        val now = System.currentTimeMillis()

        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> {
                val gx = event.values[0]
                val gy = event.values[1]
                val gz = event.values[2]
                val gyroMag = sqrt(gx * gx + gy * gy + gz * gz)

                // Chỉ ghi nhận xung xoay làm tín hiệu phụ trợ cho va chạm G-force, KHÔNG tự kích hoạt SOS đơn lẻ
                if (gyroMag >= gyroRollThresholdRad) {
                    lastGyroSpikeMs = now
                }
                _safetyState.update { it.copy(gyroMagnitudeRadPerSec = gyroMag) }
            }

            Sensor.TYPE_ACCELEROMETER -> {
                val ax = event.values[0]
                val ay = event.values[1]
                val az = event.values[2]
                val totalAccel = sqrt(ax * ax + ay * ay + az * az)
                val gForce = totalAccel / SensorManager.GRAVITY_EARTH
                val dynamicDeltaG = abs(gForce - 1.0f)

                smoothedVibrationG = smoothedVibrationG * 0.88f + dynamicDeltaG * 0.12f

                val normalizedZ = (az / totalAccel.coerceAtLeast(0.1f)).coerceIn(-1f, 1f)
                val tiltDeg = Math.toDegrees(acos(abs(normalizedZ).toDouble())).toFloat()

                val vibLevel = when {
                    _safetyState.value.sosCountdownSeconds != null || gForce >= impactGThreshold ->
                        VibrationLevel.SEVERE_IMPACT
                    smoothedVibrationG >= 0.55f -> VibrationLevel.ROUGH_TERRAIN
                    smoothedVibrationG >= 0.10f -> VibrationLevel.SMOOTH_RIDE
                    else -> VibrationLevel.STATIONARY
                }

                // Đếm số mẫu liên tiếp vượt ngưỡng G-Force để lọc nhiễu đơn lẻ (single-frame spike)
                if (gForce >= impactGThreshold) {
                    consecutiveHighGSamples++
                } else {
                    consecutiveHighGSamples = 0
                }

                val hasRecentGyroTumble = (now - lastGyroSpikeMs) <= GYRO_COINCIDENCE_WINDOW_MS
                val msSinceTouch = now - lastUserInteractionMs
                val recentPeakSpeed = computeRecentPeakSpeedKmh(now)
                val hasFreshGps = (now - lastGpsSpeedUpdateMs) <= 20_000L

                val shouldVerifyImpact = _safetyState.value.sosCountdownSeconds == null &&
                    verificationJob?.isActive != true &&
                    evaluateImpactCandidate(
                        gForce = gForce,
                        consecutiveHighGSamples = consecutiveHighGSamples,
                        hasRecentGyroTumble = hasRecentGyroTumble,
                        msSinceUserTouch = msSinceTouch,
                        recentPeakSpeedKmh = recentPeakSpeed,
                        hasFreshGps = hasFreshGps,
                        impactGThreshold = impactGThreshold,
                        severeSoloImpactGThreshold = severeSoloImpactGThreshold
                    )

                if (shouldVerifyImpact) {
                    consecutiveHighGSamples = 0
                    beginPostImpactStillnessVerification(gForce, recentPeakSpeed)
                }

                _safetyState.update {
                    it.copy(
                        accelGForce = gForce,
                        tiltAngleDegrees = tiltDeg,
                        vibrationLevel = vibLevel
                    )
                }
            }
        }
    }

    /**
     * Tầng 3: Xác minh 5 giây sau va chạm — chỉ bật đếm ngược SOS nếu xe thực sự dừng hẳn / bất động
     * và người dùng không chạm màn hình hay tiếp tục chạy xe.
     */
    private fun beginPostImpactStillnessVerification(impactG: Float, peakSpeedBeforeImpact: Float) {
        val triggerTimeMs = System.currentTimeMillis()
        _safetyState.update { it.copy(isVerifyingImpactStillness = true) }

        verificationJob?.cancel()
        verificationJob = scope.launch(Dispatchers.Default) {
            delay(POST_IMPACT_VERIFICATION_MS)

            // 1. Nếu người dùng đã chạm màn hình sau cú va → hủy
            if (lastUserInteractionMs >= triggerTimeMs) {
                _safetyState.update { it.copy(isVerifyingImpactStillness = false) }
                return@launch
            }

            // 2. Nếu có GPS tươi và xe vẫn đang chạy bình thường (>= 12 km/h) → chỉ vừa qua ổ gà, hủy im lặng!
            val now = System.currentTimeMillis()
            val hasFreshGps = (now - lastGpsSpeedUpdateMs) <= 15_000L
            if (hasFreshGps && latestGpsSpeedKmh >= STILL_RIDING_CANCEL_KMH) {
                _safetyState.update { it.copy(isVerifyingImpactStillness = false) }
                return@launch
            }

            // 3. Nếu không có GPS nhưng máy đang rung chạy đều liên tục (không nằm yên) → hủy
            if (!hasFreshGps && smoothedVibrationG >= 0.35f) {
                _safetyState.update { it.copy(isVerifyingImpactStillness = false) }
                return@launch
            }

            _safetyState.update { it.copy(isVerifyingImpactStillness = false) }
            val gText = String.format("%.1fG", impactG)
            val speedNote = if (peakSpeedBeforeImpact >= MIN_RIDING_SPEED_KMH) {
                " từ ${peakSpeedBeforeImpact.roundToInt()} km/h"
            } else {
                ""
            }
            startSosCountdown("Phát hiện va chạm mạnh ($gText$speedNote) và xe dừng bất động không phản hồi")
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun startSosCountdown(reason: String, totalSeconds: Int = 30) {
        if (countdownJob?.isActive == true) return
        _safetyState.update {
            it.copy(
                sosCountdownSeconds = totalSeconds,
                triggerReason = reason,
                isVerifyingImpactStillness = false,
                vibrationLevel = VibrationLevel.SEVERE_IMPACT
            )
        }

        countdownJob = scope.launch(Dispatchers.Main) {
            val toneGen = runCatching {
                ToneGenerator(AudioManager.STREAM_ALARM, 100)
            }.getOrNull()

            try {
                for (remaining in totalSeconds downTo 1) {
                    _safetyState.update { it.copy(sosCountdownSeconds = remaining) }
                    runCatching {
                        toneGen?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 350)
                    }
                    pulseEmergencyVibration()
                    delay(1_000L)
                }

                val targetPhone = _safetyState.value.emergencyPhoneNumber
                _safetyState.update { it.copy(sosCountdownSeconds = null) }
                onEmergencyCountdownFinished(targetPhone, reason)
            } finally {
                runCatching { toneGen?.release() }
            }
        }
    }

    private fun pulseEmergencyVibration() {
        runCatching {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            vibrator?.vibrate(VibrationEffect.createOneShot(450L, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    companion object {
        const val NORMAL_IMPACT_G = 6.5f
        const val NORMAL_SEVERE_SOLO_G = 9.0f
        const val NORMAL_GYRO_RAD = 6.0f

        const val OFFROAD_IMPACT_G = 8.0f
        const val OFFROAD_SEVERE_SOLO_G = 11.0f
        const val OFFROAD_GYRO_RAD = 7.5f

        const val MIN_RIDING_SPEED_KMH = 12f
        const val STILL_RIDING_CANCEL_KMH = 12f
        const val MIN_CONSECUTIVE_IMPACT_SAMPLES = 2
        const val TOUCH_GRACE_MS = 5_000L
        const val GYRO_COINCIDENCE_WINDOW_MS = 1_500L
        const val SPEED_WINDOW_MS = 12_000L
        const val POST_IMPACT_VERIFICATION_MS = 5_000L

        /**
         * Bộ lọc thuần (unit-testable) đánh giá một cú chấn động có đủ điều kiện bước vào
         * Tầng 3 (Xác minh bất động 5 giây) hay chỉ là rung lắc / cầm tay thông thường.
         */
        fun evaluateImpactCandidate(
            gForce: Float,
            consecutiveHighGSamples: Int,
            hasRecentGyroTumble: Boolean,
            msSinceUserTouch: Long,
            recentPeakSpeedKmh: Float,
            hasFreshGps: Boolean,
            impactGThreshold: Float = NORMAL_IMPACT_G,
            severeSoloImpactGThreshold: Float = NORMAL_SEVERE_SOLO_G
        ): Boolean {
            // 1. Đang thao tác tay trên màn hình trong 5 giây gần nhất -> không báo
            if (msSinceUserTouch < TOUCH_GRACE_MS) return false

            // 2. Phải có tối thiểu 2 mẫu gia tốc liên tiếp vượt ngưỡng (lọc nhiễu 1 frame)
            if (consecutiveHighGSamples < MIN_CONSECUTIVE_IMPACT_SAMPLES) return false

            // 3. Nếu có tín hiệu GPS tươi mà xe không di chuyển (< 12 km/h) -> loại bỏ đặt máy / rơi nhẹ tại chỗ
            if (hasFreshGps && recentPeakSpeedKmh < MIN_RIDING_SPEED_KMH) return false

            // 4. Khi mất GPS (trong hầm/rừng), chỉ kích hoạt khi cú va cực mạnh + có xoay lắc rõ rệt
            if (!hasFreshGps) {
                return gForce >= severeSoloImpactGThreshold && hasRecentGyroTumble
            }

            // 5. Khi đang chạy xe (>= 12 km/h): G cao + có xoay lắc Gyro HOẶC va đập cực mạnh
            return (gForce >= impactGThreshold && hasRecentGyroTumble) ||
                gForce >= severeSoloImpactGThreshold
        }
    }
}
