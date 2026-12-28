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
import kotlin.math.acos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Giám sát an toàn bằng cảm biến Con quay hồi chuyển (Gyroscope) + Gia tốc kế (Accelerometer) (Yêu cầu 6):
 * - Đo độ rung thực tế của xe (Đứng yên / Chạy êm / Đường xóc / Chấn động mạnh).
 * - Theo dõi tương tác chạm màn hình của người dùng (User Interaction Watchdog).
 * - Phát hiện va chạm hoặc ngã/đổ xe đột ngột (G-force cao kết hợp tốc độ góc quay Gyroscope lớn).
 * - Bật đồng hồ đếm ngược 30 giây kèm còi báo động & rung mạnh trước khi tự động gọi số điện thoại khẩn cấp.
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
    private var peakGyroInWindow: Float = 0f
    private var smoothedVibrationG: Float = 0f

    // Ngưỡng phát hiện tai nạn (có thể điều chỉnh độ nhạy tùy xe máy đường nhựa hay cào cào off-road)
    private var impactGThreshold: Float = 3.8f
    private var gyroRollThresholdRad: Float = 4.5f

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
                val idleSec = (System.currentTimeMillis() - lastUserInteractionMs) / 1000L
                _safetyState.update { it.copy(secondsSinceLastUserTouch = idleSec) }
                delay(1_000L)
            }
        }
    }

    fun stopMonitoring() {
        isStarted = false
        runCatching { sensorManager.unregisterListener(this) }
        watchdogTickerJob?.cancel()
        cancelSosCountdown()
    }

    fun setMonitoringEnabled(enabled: Boolean) {
        _safetyState.update { it.copy(isMonitoringEnabled = enabled) }
        if (enabled) startMonitoring() else cancelSosCountdown()
    }

    fun setEmergencyPhoneNumber(phone: String) {
        _safetyState.update { it.copy(emergencyPhoneNumber = phone.trim().ifBlank { "115" }) }
    }

    fun setOffRoadHighToleranceMode(isOffRoad: Boolean) {
        // Khi đi đường off-road đá hộc xóc mạnh, nâng ngưỡng lên để tránh báo nhầm do dằn ổ gà
        impactGThreshold = if (isOffRoad) 4.8f else 3.8f
        gyroRollThresholdRad = if (isOffRoad) 5.8f else 4.5f
    }

    /**
     * Được gọi từ MainActivity mỗi khi người dùng chạm tay vào màn hình.
     */
    fun notifyUserTouchInteraction() {
        lastUserInteractionMs = System.currentTimeMillis()
        _safetyState.update { it.copy(secondsSinceLastUserTouch = 0L) }
    }

    /**
     * Cho phép người dùng bấm test thử quy trình đếm ngược SOS mà không cần làm rơi điện thoại.
     */
    fun triggerSimulatedCrashTest() {
        startSosCountdown("Kiểm tra thử nghiệm cảnh báo ngã xe / va chạm (Gyroscope + G-Force)")
    }

    fun triggerImmediateManualSos() {
        val number = _safetyState.value.emergencyPhoneNumber
        cancelSosCountdown()
        onEmergencyCountdownFinished(number, "Người dùng bấm nút SOS khẩn cấp trực tiếp")
    }

    fun cancelSosCountdown() {
        countdownJob?.cancel()
        countdownJob = null
        notifyUserTouchInteraction()
        _safetyState.update {
            it.copy(
                sosCountdownSeconds = null,
                triggerReason = "",
                vibrationLevel = VibrationLevel.STATIONARY
            )
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null || !_safetyState.value.isMonitoringEnabled) return
        val now = System.currentTimeMillis()

        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> {
                val wx = event.values[0]
                val wy = event.values[1]
                val wz = event.values[2]
                val gyroMag = sqrt(wx * wx + wy * wy + wz * wz)

                if (gyroMag >= gyroRollThresholdRad) {
                    lastGyroSpikeMs = now
                    peakGyroInWindow = maxOf(peakGyroInWindow, gyroMag)
                } else if (now - lastGyroSpikeMs > 2_000L) {
                    peakGyroInWindow = 0f
                }

                // Trường hợp xe bị quăng/lật ngang cực mạnh trên Gyroscope (> 7.2 rad/s ~ > 410 độ/giây)
                if (gyroMag >= 7.2f && _safetyState.value.sosCountdownSeconds == null) {
                    val recentlyTouched = (now - lastUserInteractionMs) < 1_500L
                    if (!recentlyTouched) {
                        startSosCountdown(
                            "Con quay Gyroscope phát hiện xe xoay/nghiêng đổ đột ngột (${(gyroMag * 57.3f).roundToInt()}°/s)"
                        )
                    }
                }

                _safetyState.update { it.copy(gyroMagnitudeRadPerSec = gyroMag) }
            }

            Sensor.TYPE_ACCELEROMETER -> {
                val ax = event.values[0]
                val ay = event.values[1]
                val az = event.values[2]
                val totalAccel = sqrt(ax * ax + ay * ay + az * az)
                val gForce = totalAccel / SensorManager.GRAVITY_EARTH
                val dynamicDeltaG = kotlin.math.abs(gForce - 1.0f)

                smoothedVibrationG = smoothedVibrationG * 0.85f + dynamicDeltaG * 0.15f

                // Tính góc nghiêng tương đối của máy so với phương thẳng đứng trọng trường
                val normalizedZ = (az / totalAccel.coerceAtLeast(0.1f)).coerceIn(-1f, 1f)
                val tiltDeg = Math.toDegrees(acos(kotlin.math.abs(normalizedZ).toDouble())).toFloat()

                val vibLevel = when {
                    _safetyState.value.sosCountdownSeconds != null || gForce >= impactGThreshold ->
                        VibrationLevel.SEVERE_IMPACT
                    smoothedVibrationG >= 0.42f -> VibrationLevel.ROUGH_TERRAIN
                    smoothedVibrationG >= 0.08f -> VibrationLevel.SMOOTH_RIDE
                    else -> VibrationLevel.STATIONARY
                }

                // Kết hợp chấn động G-force mạnh + xung xoay Gyroscope trong cửa sổ 1.8 giây & người dùng không đang thao tác tay
                val hasRecentGyroTumble = (now - lastGyroSpikeMs) <= 1_800L
                val recentlyTouched = (now - lastUserInteractionMs) < 1_500L

                if (gForce >= impactGThreshold &&
                    (hasRecentGyroTumble || gForce >= impactGThreshold + 1.2f) &&
                    !recentlyTouched &&
                    _safetyState.value.sosCountdownSeconds == null
                ) {
                    val gText = String.format("%.1fG", gForce)
                    startSosCountdown("Phát hiện chấn động va chạm mạnh ($gText) kèm xoay lắc xe bất thường")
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

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun startSosCountdown(reason: String, totalSeconds: Int = 30) {
        if (countdownJob?.isActive == true) return
        _safetyState.update {
            it.copy(
                sosCountdownSeconds = totalSeconds,
                triggerReason = reason,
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
}
