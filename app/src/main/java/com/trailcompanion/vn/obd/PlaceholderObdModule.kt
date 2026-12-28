package com.trailcompanion.vn.obd

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Bản cài đặt chờ (Stub) cho phiên bản v1.0.
 * Khi nâng cấp v2, chỉ cần viết `Elm327BluetoothObdModule : ObdModuleContract`
 * và thay thế tại `MainViewModel` là toàn bộ thông số tua máy, nhiệt độ nước mát,
 * điện áp bình ắc-quy và mã lỗi ECU sẽ tự hiển thị lên giao diện.
 */
class PlaceholderObdModule : ObdModuleContract {
    override val isModuleAvailable: Boolean = false

    private val _telemetryState = MutableStateFlow(ObdVehicleTelemetry())
    override val telemetryState: StateFlow<ObdVehicleTelemetry> = _telemetryState.asStateFlow()

    override suspend fun startScanAndConnect(macAddress: String?): Result<Unit> {
        return Result.failure(
            UnsupportedOperationException(
                "Module OBD-II đang được chừa sẵn cho bản cập nhật tiếp theo."
            )
        )
    }

    override suspend fun requestDtcFaultCodes(): Result<List<String>> {
        return Result.success(emptyList())
    }

    override fun disconnect() {
        _telemetryState.value = ObdVehicleTelemetry()
    }
}
