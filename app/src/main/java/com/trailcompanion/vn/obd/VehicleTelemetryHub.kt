package com.trailcompanion.vn.obd

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Trung tâm dữ liệu ECU dùng chung trong toàn tiến trình app (Tab Thông số xe & Cửa sổ nổi Floating Window).
 * Dữ liệu luôn giữ cục bộ trên máy người lái, không gửi lên mạng hay phòng nhóm.
 */
object VehicleTelemetryHub {

    @Volatile
    private var _obdModule: DnTuningBleObdModule? = null

    private val _isFloatingWindowActive = MutableStateFlow(false)
    val isFloatingWindowActive: StateFlow<Boolean> = _isFloatingWindowActive.asStateFlow()

    fun getOrCreateModule(context: Context): DnTuningBleObdModule {
        return _obdModule ?: synchronized(this) {
            _obdModule ?: DnTuningBleObdModule(context.applicationContext).also {
                _obdModule = it
            }
        }
    }

    internal fun setFloatingWindowActive(active: Boolean) {
        _isFloatingWindowActive.value = active
    }
}
