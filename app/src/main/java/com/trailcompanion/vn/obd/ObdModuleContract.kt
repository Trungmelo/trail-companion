package com.trailcompanion.vn.obd

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

enum class ObdConnectionStatus(val labelVn: String) {
    MODULE_NOT_INSTALLED("Chưa sẵn sàng"),
    DISCONNECTED("Chưa kết nối OBD xe"),
    SCANNING("Đang dò cục OBD Bluetooth..."),
    CONNECTING("Đang kết nối BLE tới ECU..."),
    CONNECTED("Đã kết nối ECU xe (Chỉ đọc)"),
    DEMO_SIMULATION("Đang chạy chế độ Mô phỏng")
}

@Serializable
enum class AfrSensorMode(val labelVn: String) {
    OEM_NARROWBAND("O2 Zin (0–1V)"),
    WIDEBAND_0_5V("Wideband (0–5V)")
}

enum class VehicleAlertSeverity(val labelVn: String) {
    INFO("Lưu ý"),
    WARNING("Cảnh báo"),
    CRITICAL("NGUY HIỂM")
}

data class VehicleAlert(
    val code: String,
    val severity: VehicleAlertSeverity,
    val titleVn: String,
    val detailVn: String,
    val metricBadge: String
)

data class BleScannedDevice(
    val name: String,
    val macAddress: String,
    val rssi: Int,
    val hasNordicUartService: Boolean = false
)

@Serializable
data class VehicleMonitorConfig(
    // Mặc định tối ưu cho Honda CRF250M đã lên bình Acerbis (~11.7L) + bài trái/cam/cò & kim độ
    val ectWarningCelsius: Int = 102,
    val ectCriticalCelsius: Int = 108,
    val iatWarningCelsius: Int = 55,
    val batteryLowVoltage: Float = 12.1f,
    val batteryHighVoltage: Float = 14.9f,
    val rpmShiftAlert: Int = 9_500,
    val afrLeanWarning: Float = 15.0f,
    val tpsMinVolt: Float = 1.03f,
    val tpsMaxVolt: Float = 3.80f,
    val afrSensorMode: AfrSensorMode = AfrSensorMode.OEM_NARROWBAND,
    val tankCapacityLiters: Float = 11.7f,
    val avgFuelLitersPer100Km: Float = 3.8f,
    val fuelLowWarningPercent: Int = 20,
    val injectorFlowCcPerMin: Float = 200.0f,
    val injectorDeadTimeMs: Float = 0.55f,
    val cylinderCount: Int = 1,
    val useInjectorFuelMetering: Boolean = true,
    val alertBeepEnabled: Boolean = true
)

data class ObdVehicleTelemetry(
    val status: ObdConnectionStatus = ObdConnectionStatus.DISCONNECTED,
    val adapterName: String = "Chưa kết nối",
    val adapterMac: String? = null,
    val engineRpm: Int? = null,
    val ecuSpeedKmh: Int? = null,
    val gpsSpeedKmh: Int = 0,
    val coolantTempCelsius: Int? = null,
    val coolantTempExact: Float? = null,
    val ectVoltage: Float? = null,
    val ectRiseRateDegPer20s: Float = 0f,
    val intakeAirTempCelsius: Float? = null,
    val iatVoltage: Float? = null,
    val batteryVoltage: Float? = null,
    val throttlePercent: Int? = null,
    val throttleVoltage: Float? = null,
    val mapKpa: Float? = null,
    val mapVoltage: Float? = null,
    val afrRatio: Float? = null,
    val afrVoltage: Float? = null,
    val injectionTimeMs: Float? = null,
    val ignitionAdvanceDeg: Float? = null,
    val activeMapMode: Int? = null,
    val ecuFlags: Int? = null,
    val peakRpm: Int = 0,
    val peakEctCelsius: Float? = null,
    val minBatteryVoltage: Float? = null,
    val maxBatteryVoltage: Float? = null,
    val fuelTripKm: Float = 0f,
    val fuelConsumedLiters: Float = 0f,
    val instantFuelFlowLitersPerHour: Float? = null,
    val instantFuelLitersPer100Km: Float? = null,
    val averageFuelLitersPer100Km: Float? = null,
    val fuelMeteringSource: String = "GPS dự phòng",
    val estimatedFuelRemainingPercent: Int = 100,
    val estimatedFuelRemainingLiters: Float = 11.7f,
    val estimatedFuelRangeKm: Int = 308,
    val diagnosticTroubleCodes: List<String> = emptyList(),
    val activeAlerts: List<VehicleAlert> = emptyList(),
    val highestAlertSeverity: VehicleAlertSeverity? = null,
    val framesReceived: Long = 0L,
    val lastFrameTimestampMs: Long = 0L,
    val lastErrorMessage: String? = null
) {
    val isLiveOrDemo: Boolean
        get() = status == ObdConnectionStatus.CONNECTED || status == ObdConnectionStatus.DEMO_SIMULATION
}

/**
 * Giao diện chuẩn cho module đọc thông số ECU (chỉ đọc - read-only, không can thiệp map xăng/lửa).
 */
interface ObdModuleContract {
    val isModuleAvailable: Boolean
    val telemetryState: StateFlow<ObdVehicleTelemetry>

    suspend fun startScanAndConnect(macAddress: String? = null): Result<Unit>
    suspend fun requestDtcFaultCodes(): Result<List<String>>
    fun disconnect()
}
