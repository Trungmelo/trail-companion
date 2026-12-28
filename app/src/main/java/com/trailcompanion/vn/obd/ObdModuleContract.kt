package com.trailcompanion.vn.obd

import kotlinx.coroutines.flow.StateFlow

enum class ObdConnectionStatus(val labelVn: String) {
    MODULE_NOT_INSTALLED("Module chờ bản cập nhật v2"),
    DISCONNECTED("Chưa kết nối thiết bị OBD"),
    SCANNING("Đang dò Bluetooth ELM327..."),
    CONNECTED("Đã kết nối ECU xe")
}

data class ObdVehicleTelemetry(
    val status: ObdConnectionStatus = ObdConnectionStatus.MODULE_NOT_INSTALLED,
    val adapterName: String = "Chưa gắn module",
    val engineRpm: Int? = null,
    val ecuSpeedKmh: Int? = null,
    val coolantTempCelsius: Int? = null,
    val batteryVoltage: Float? = null,
    val throttlePercent: Int? = null,
    val diagnosticTroubleCodes: List<String> = emptyList()
)

/**
 * [MODULE CHỪA SẴN - YÊU CẦU 5]
 * Giao diện chuẩn (Interface Contract) để gắn module đọc OBD-II (Bluetooth Classic / BLE ELM327,
 * K-Line / CAN-Bus cho xe máy Honda/Yamaha Euro5 hoặc ô tô) trong bản cập nhật tiếp theo
 * mà không phải sửa lại tầng UI hay ViewModel chính.
 */
interface ObdModuleContract {
    val isModuleAvailable: Boolean
    val telemetryState: StateFlow<ObdVehicleTelemetry>

    suspend fun startScanAndConnect(macAddress: String? = null): Result<Unit>
    suspend fun requestDtcFaultCodes(): Result<List<String>>
    fun disconnect()
}
