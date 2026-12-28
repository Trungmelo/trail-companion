package com.trailcompanion.vn.safety

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.ServiceState
import android.telephony.SignalStrength
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import com.trailcompanion.vn.core.model.SystemHealthState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Giám sát Pin yếu & Mất sóng di động / Mất mạng để bật khung Popup CỰC TO (Yêu cầu 7):
 * - Báo hết pin khi <= 20% (và nhắc lại khẩn cấp ở mốc <= 10%) khi không cắm sạc.
 * - Báo mất sóng khi mất hoàn toàn mạng dữ liệu hoặc cột sóng di động = 0 / Out Of Service kéo dài > 4 giây.
 * - Hỗ trợ tạm ẩn (Snooze 10 phút) sau khi người lái đã bấm xác nhận để tiếp tục nhìn bản đồ offline.
 */
class SystemHealthMonitor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onNetworkRestored: () -> Unit = {}
) {
    private val _healthState = MutableStateFlow(SystemHealthState())
    val healthState: StateFlow<SystemHealthState> = _healthState.asStateFlow()

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val telephonyManager =
        context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
    private val prefs =
        context.getSharedPreferences("trail_health_prefs", Context.MODE_PRIVATE)

    private var lowBatterySnoozedUntilMs: Long = 0L
    private var criticalTenPercentAlerted: Boolean = false
    private var isManualLowBatteryTestPopup: Boolean = false

    // BUG-006: Chỉ hiện popup Mất sóng 1 lần cho mỗi đợt mất sóng (lưu bền qua cả lần restart app),
    // chỉ đặt lại khi thiết bị thực sự có sóng/mạng trở lại.
    private var lostSignalAcknowledgedForCurrentOutage: Boolean =
        prefs.getBoolean(KEY_LOST_SIGNAL_ACK, false)
    private var signalDebounceJob: Job? = null
    private var isRegistered = false

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_BATTERY_CHANGED) return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            if (level < 0 || scale <= 0) return

            val pct = ((level.toFloat() / scale.toFloat()) * 100f).toInt().coerceIn(0, 100)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL

            if (pct > 12 || charging) {
                criticalTenPercentAlerted = false
            }

            val now = System.currentTimeMillis()
            val shouldPopLowBattery = !charging && (
                (pct <= 10 && !criticalTenPercentAlerted) ||
                    (pct <= 20 && now >= lowBatterySnoozedUntilMs)
                )

            if (pct <= 10 && !charging) {
                criticalTenPercentAlerted = true
            }

            _healthState.update { current ->
                val keepPopup = if (isManualLowBatteryTestPopup) {
                    current.showGiantLowBatteryPopup
                } else if (charging) {
                    false
                } else {
                    current.showGiantLowBatteryPopup || shouldPopLowBattery
                }
                current.copy(
                    batteryPercent = pct,
                    isCharging = charging,
                    showGiantLowBatteryPopup = keepPopup
                )
            }
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            signalDebounceJob?.cancel()
            // Có mạng trở lại -> reset cờ để đợt mất sóng tiếp theo mới báo lại 1 lần
            setLostSignalAcknowledged(false)
            _healthState.update {
                it.copy(
                    hasNetworkConnection = true,
                    showGiantLostSignalPopup = false
                )
            }
            onNetworkRestored()
        }

        override fun onLost(network: Network) {
            val stillConnected = checkCurrentInternetAvailable()
            _healthState.update { it.copy(hasNetworkConnection = stillConnected) }
            if (!stillConnected) {
                scheduleLostSignalPopupCheck()
            }
        }
    }

    private var modernTelephonyCallback: Any? = null

    @Suppress("DEPRECATION")
    private var legacyPhoneListener: PhoneStateListener? = null

    fun start() {
        if (isRegistered) return
        isRegistered = true

        runCatching {
            context.registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }

        val hasNet = checkCurrentInternetAvailable()
        _healthState.update { it.copy(hasNetworkConnection = hasNet) }
        if (hasNet) {
            setLostSignalAcknowledged(false)
        } else if (!lostSignalAcknowledgedForCurrentOutage) {
            scheduleLostSignalPopupCheck()
        }

        runCatching {
            connectivityManager.registerDefaultNetworkCallback(networkCallback)
        }

        registerCellularSignalListener()
    }

    fun stop() {
        if (!isRegistered) return
        isRegistered = false
        signalDebounceJob?.cancel()
        runCatching { context.unregisterReceiver(batteryReceiver) }
        runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
        unregisterCellularSignalListener()
    }

    fun dismissLowBatteryPopupForTenMinutes() {
        isManualLowBatteryTestPopup = false
        lowBatterySnoozedUntilMs = System.currentTimeMillis() + 10 * 60 * 1000L
        _healthState.update { it.copy(showGiantLowBatteryPopup = false) }
    }

    fun dismissLostSignalPopupForTenMinutes() {
        // Giữ nguyên tên hàm để tương thích nhưng ẩn hẳn cho đến khi có sóng lại (BUG-006)
        setLostSignalAcknowledged(true)
        _healthState.update { it.copy(showGiantLostSignalPopup = false) }
    }

    fun triggerTestLowBatteryPopup() {
        isManualLowBatteryTestPopup = true
        _healthState.update { it.copy(showGiantLowBatteryPopup = true) }
    }

    fun triggerTestLostSignalPopup() {
        _healthState.update { it.copy(showGiantLostSignalPopup = true) }
    }

    private fun setLostSignalAcknowledged(ack: Boolean) {
        lostSignalAcknowledgedForCurrentOutage = ack
        runCatching { prefs.edit().putBoolean(KEY_LOST_SIGNAL_ACK, ack).apply() }
    }

    private fun scheduleLostSignalPopupCheck() {
        if (lostSignalAcknowledgedForCurrentOutage) return
        signalDebounceJob?.cancel()
        signalDebounceJob = scope.launch(Dispatchers.Main) {
            delay(4_000L) // Chờ 4 giây tránh nháy giả khi chuyển trạm phát sóng 4G
            val state = _healthState.value
            val lost = !state.hasNetworkConnection || state.isCellularOutOfService || state.cellularSignalLevel == 0
            if (lost && !lostSignalAcknowledgedForCurrentOutage) {
                _healthState.update { it.copy(showGiantLostSignalPopup = true) }
            }
        }
    }

    companion object {
        private const val KEY_LOST_SIGNAL_ACK = "lost_signal_acknowledged_current_outage"
    }

    private fun checkCurrentInternetAvailable(): Boolean {
        val activeNetwork = connectivityManager.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun registerCellularSignalListener() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                registerApi31TelephonyCallback()
            } else {
                registerLegacyPhoneStateListener()
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun registerApi31TelephonyCallback() {
        val cb = object : TelephonyCallback(),
            TelephonyCallback.SignalStrengthsListener,
            TelephonyCallback.ServiceStateListener {
            override fun onSignalStrengthsChanged(signalStrength: SignalStrength) {
                onNewSignalLevel(signalStrength.level)
            }

            override fun onServiceStateChanged(serviceState: ServiceState) {
                onNewServiceState(serviceState)
            }
        }
        modernTelephonyCallback = cb
        telephonyManager.registerTelephonyCallback(context.mainExecutor, cb)
    }

    @Suppress("DEPRECATION")
    private fun registerLegacyPhoneStateListener() {
        val listener = object : PhoneStateListener() {
            @Deprecated("Deprecated in Java")
            override fun onSignalStrengthsChanged(signalStrength: SignalStrength?) {
                signalStrength?.let { onNewSignalLevel(it.level) }
            }

            @Deprecated("Deprecated in Java")
            override fun onServiceStateChanged(serviceState: ServiceState?) {
                serviceState?.let { onNewServiceState(it) }
            }
        }
        legacyPhoneListener = listener
        telephonyManager.listen(
            listener,
            PhoneStateListener.LISTEN_SIGNAL_STRENGTHS or PhoneStateListener.LISTEN_SERVICE_STATE
        )
    }

    private fun unregisterCellularSignalListener() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (modernTelephonyCallback as? TelephonyCallback)?.let {
                    telephonyManager.unregisterTelephonyCallback(it)
                }
            } else {
                @Suppress("DEPRECATION")
                legacyPhoneListener?.let {
                    telephonyManager.listen(it, PhoneStateListener.LISTEN_NONE)
                }
            }
        }
    }

    private fun onNewSignalLevel(level: Int) {
        val clamped = level.coerceIn(0, 4)
        _healthState.update { it.copy(cellularSignalLevel = clamped) }
        if (clamped == 0 && !_healthState.value.hasNetworkConnection) {
            scheduleLostSignalPopupCheck()
        }
    }

    private fun onNewServiceState(serviceState: ServiceState) {
        val outOfService = serviceState.state == ServiceState.STATE_OUT_OF_SERVICE ||
            serviceState.state == ServiceState.STATE_POWER_OFF
        _healthState.update { it.copy(isCellularOutOfService = outOfService) }
        if (outOfService) {
            scheduleLostSignalPopupCheck()
        }
    }
}
