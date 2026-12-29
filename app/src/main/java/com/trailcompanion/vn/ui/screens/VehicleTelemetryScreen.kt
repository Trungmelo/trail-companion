package com.trailcompanion.vn.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trailcompanion.vn.obd.AfrSensorMode
import com.trailcompanion.vn.obd.BleScannedDevice
import com.trailcompanion.vn.obd.DetectedObdProtocol
import com.trailcompanion.vn.obd.ObdConnectionStatus
import com.trailcompanion.vn.obd.ObdDiagnosticState
import com.trailcompanion.vn.obd.ObdVehicleTelemetry
import com.trailcompanion.vn.obd.VehicleAlert
import com.trailcompanion.vn.obd.VehicleAlertSeverity
import com.trailcompanion.vn.obd.VehicleMonitorConfig
import kotlin.math.roundToInt

/**
 * Tab riêng "Thông số xe" (ECU Read-Only):
 * - Chỉ đọc thông số động cơ qua BLE Nordic UART (cục OBD DN Tuning), KHÔNG chỉnh/map xăng lửa.
 * - Hoàn toàn riêng tư trên máy người lái (không gửi dữ liệu ECU lên phòng nhóm).
 * - Hỗ trợ bật Cửa sổ nổi (Floating Window) đè lên mọi app trên điện thoại.
 */
@Composable
fun VehicleTelemetryScreen(
    telemetry: ObdVehicleTelemetry,
    diagnosticState: ObdDiagnosticState = ObdDiagnosticState(),
    config: VehicleMonitorConfig,
    scannedDevices: List<BleScannedDevice>,
    isScanning: Boolean,
    isFloatingWindowActive: Boolean,
    hasOverlayPermission: Boolean,
    onToggleFloatingWindow: (Boolean) -> Unit,
    onStartBleScan: () -> Unit,
    onConnectDevice: (BleScannedDevice) -> Unit,
    onReconnectLastDevice: () -> Unit,
    onDisconnectObd: () -> Unit,
    onRunDiagnosticProbe: () -> Unit = {},
    onClearDiagnosticLogs: () -> Unit = {},
    onDiagnosticLogCopied: () -> Unit = {},
    onToggleDemoMode: (Boolean) -> Unit,
    onResetFuelTankFull: () -> Unit,
    onCalibrateFuelRefuel: (Float) -> Unit,
    onResetPeaks: () -> Unit,
    onUpdateConfig: ((VehicleMonitorConfig) -> VehicleMonitorConfig) -> Unit
) {
    val context = LocalContext.current
    var showSettings by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(true) }
    var showGattServices by remember { mutableStateOf(false) }
    var showRefuelCalibDialog by remember { mutableStateOf(false) }
    var refuelLitersInput by remember { mutableStateOf("") }

    if (showRefuelCalibDialog) {
        AlertDialog(
            onDismissRequest = { showRefuelCalibDialog = false },
            title = { Text("Đổ đầy bình & Hiệu chuẩn kim phun", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Nhập đúng số lít cây xăng vừa bơm đầy (App ước tính bạn đã đốt ~${String.format("%.2f", telemetry.fuelConsumedLiters)}L sau ${String.format("%.1f", telemetry.fuelTripKm)} km).\n" +
                            "App sẽ tự chỉnh lại lưu lượng kim phun (hiện tại ${config.injectorFlowCcPerMin.roundToInt()} cc/phút) để đo chuẩn ±3–5% cho kim độ trên xe bạn!",
                        fontSize = 12.5.sp
                    )
                    OutlinedTextField(
                        value = refuelLitersInput,
                        onValueChange = { refuelLitersInput = it },
                        label = { Text("Số lít thực tế cây xăng báo (VD: 8.4)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val parsed = refuelLitersInput.replace(',', '.').toFloatOrNull()
                        if (parsed != null && parsed >= 0.3f) {
                            onCalibrateFuelRefuel(parsed)
                        } else {
                            onResetFuelTankFull()
                        }
                        refuelLitersInput = ""
                        showRefuelCalibDialog = false
                    }
                ) {
                    Text("Lưu & Reset 100%")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRefuelCalibDialog = false }) {
                    Text("Hủy")
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Tiêu đề + Trạng thái kết nối + Nút bật Cửa sổ nổi (Floating Window)
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Thông số xe (ECU Chỉ đọc)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White
                            )
                            Text(
                                text = "Riêng tư trên máy bạn • Không chia sẻ nhóm • Không can thiệp map xăng",
                                fontSize = 11.sp,
                                color = Color(0xFF94A3B8)
                            )
                        }
                        ConnectionBadge(telemetry.status)
                    }

                    // Nút Bật/Tắt Cửa sổ nổi (Floating Window)
                    val floatingBtnColor = if (isFloatingWindowActive) Color(0xFFDC2626) else Color(0xFF0284C7)
                    Button(
                        onClick = { onToggleFloatingWindow(!isFloatingWindowActive) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = floatingBtnColor),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PictureInPictureAlt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when {
                                isFloatingWindowActive -> "Tắt Cửa sổ nổi (Floating Window)"
                                !hasOverlayPermission -> "Cấp quyền & Bật Cửa sổ nổi trên màn hình"
                                else -> "Bật Cửa sổ nổi đè lên mọi ứng dụng"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = Color.White
                        )
                    }

                    telemetry.lastErrorMessage?.let { err ->
                        Text(
                            text = "⚠ $err",
                            color = Color(0xFFFCA5A5),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        // 2. Cảnh báo chủ động khi đang chạy xe (Quá nhiệt / Sạc / Xăng / Hòa khí / Tua cao)
        if (telemetry.activeAlerts.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    telemetry.activeAlerts.forEach { alert ->
                        VehicleAlertCard(alert)
                    }
                }
            }
        }

        // 3. Đồng hồ chính: Vòng tua RPM + Tốc độ GPS + Đỉnh phiên chạy
        item {
            val rpm = telemetry.engineRpm ?: 0
            val rpmRatio = (rpm.toFloat() / 11_000f).coerceIn(0f, 1f)
            val rpmColor = when {
                rpm >= config.rpmShiftAlert -> Color(0xFFEF4444)
                rpm >= (config.rpmShiftAlert * 0.82f) -> Color(0xFFFACC15)
                else -> Color(0xFF38BDF8)
            }

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF0B1220)),
                border = BorderStroke(1.dp, rpmColor.copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("VÒNG TUA MÁY (RPM)", fontSize = 10.sp, color = Color(0xFF94A3B8), fontWeight = FontWeight.Bold)
                            Text(
                                text = telemetry.engineRpm?.toString() ?: "--",
                                fontSize = 36.sp,
                                fontWeight = FontWeight.Black,
                                color = rpmColor,
                                lineHeight = 36.sp
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("TỐC ĐỘ GPS", fontSize = 10.sp, color = Color(0xFF94A3B8), fontWeight = FontWeight.Bold)
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = "${telemetry.gpsSpeedKmh}",
                                    fontSize = 32.sp,
                                    fontWeight = FontWeight.Black,
                                    color = Color.White,
                                    lineHeight = 32.sp
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("km/h", fontSize = 12.sp, color = Color(0xFFCBD5E1), modifier = Modifier.padding(bottom = 4.dp))
                            }
                        }
                    }

                    LinearProgressIndicator(
                        progress = { rpmRatio },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(6.dp)),
                        color = rpmColor,
                        trackColor = Color(0xFF1E293B)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val peakEctText = telemetry.peakEctCelsius?.let { "${it.roundToInt()}°C" } ?: "--"
                        val minBatText = telemetry.minBatteryVoltage?.let { String.format("%.1fV", it) } ?: "--"
                        Text(
                            text = "Đỉnh: ${telemetry.peakRpm} RPM • Max nước $peakEctText • Min bình $minBatText",
                            fontSize = 11.sp,
                            color = Color(0xFFCBD5E1),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(onClick = onResetPeaks) {
                            Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Reset đỉnh", fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        // 4. Lưới Thông số Cảm biến ECU trực tiếp (Chỉ đọc)
        item {
            val ect = telemetry.coolantTempExact
            val ectColor = when {
                ect == null -> Color(0xFFCBD5E1)
                ect >= config.ectCriticalCelsius -> Color(0xFFEF4444)
                ect >= config.ectWarningCelsius -> Color(0xFFFACC15)
                else -> Color(0xFF4ADE80)
            }
            val bat = telemetry.batteryVoltage
            val batColor = when {
                bat == null -> Color(0xFFCBD5E1)
                bat > config.batteryHighVoltage || ((telemetry.engineRpm ?: 0) >= 1000 && bat < config.batteryLowVoltage) -> Color(0xFFEF4444)
                bat < 12.2f -> Color(0xFFFACC15)
                else -> Color(0xFF38BDF8)
            }
            val afr = telemetry.afrRatio
            val afrStatus = when {
                afr == null -> "Chưa có dữ liệu"
                afr >= 14.8f -> "Nghèo xăng (Lean)"
                afr <= 12.2f -> "Giàu xăng (Rich)"
                else -> "Hòa khí ổn định"
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Thông số cảm biến ECU thời gian thực",
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    fontSize = 14.sp
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SensorMetricTile(
                        title = "Nhiệt nước mát (ECT)",
                        value = ect?.let { "${String.format("%.1f", it)}°C" } ?: "--°C",
                        subtitle = telemetry.ectVoltage?.let { "Cảm biến: ${String.format("%.2f", it)}V" } ?: "Ngưỡng nóng ${config.ectWarningCelsius}°C",
                        accent = ectColor,
                        modifier = Modifier.weight(1f)
                    )
                    SensorMetricTile(
                        title = "Điện áp ắc-quy / sạc",
                        value = bat?.let { "${String.format("%.1f", it)} V" } ?: "-- V",
                        subtitle = if (telemetry.minBatteryVoltage != null && telemetry.maxBatteryVoltage != null) {
                            "Min ${String.format("%.1f", telemetry.minBatteryVoltage)} • Max ${String.format("%.1f", telemetry.maxBatteryVoltage)}"
                        } else {
                            "Chuẩn nổ máy 13.2–14.5V"
                        },
                        accent = batColor,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SensorMetricTile(
                        title = "Độ mở tay ga (TPS)",
                        value = telemetry.throttlePercent?.let { "$it%" } ?: "--%",
                        subtitle = telemetry.throttleVoltage?.let { "Điện áp: ${String.format("%.2f", it)}V" } ?: "Cảm biến bướm ga",
                        accent = Color(0xFFFACC15),
                        modifier = Modifier.weight(1f)
                    )
                    SensorMetricTile(
                        title = "Nhiệt khí nạp (IAT)",
                        value = telemetry.intakeAirTempCelsius?.let { "${String.format("%.1f", it)}°C" } ?: "--°C",
                        subtitle = telemetry.iatVoltage?.let { "Cảm biến: ${String.format("%.2f", it)}V" } ?: "Nhiệt gió họng nạp",
                        accent = if ((telemetry.intakeAirTempCelsius ?: 0f) >= config.iatWarningCelsius) Color(0xFFFB923C) else Color(0xFF7DD3FC),
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SensorMetricTile(
                        title = "Tỷ lệ hòa khí (AFR)",
                        value = afr?.let { String.format("%.1f", it) } ?: "--",
                        subtitle = "$afrStatus • ${telemetry.afrVoltage?.let { String.format("%.2fV", it) } ?: "--"}",
                        accent = when {
                            afr == null -> Color(0xFFCBD5E1)
                            afr >= config.afrLeanWarning -> Color(0xFFFB923C)
                            else -> Color(0xFFC084FC)
                        },
                        modifier = Modifier.weight(1f)
                    )
                    SensorMetricTile(
                        title = "Áp suất nạp (MAP)",
                        value = telemetry.mapKpa?.let { "${it.roundToInt()} kPa" } ?: "-- kPa",
                        subtitle = telemetry.mapVoltage?.let { "Điện áp: ${String.format("%.2f", it)}V" } ?: "Tải cổ hút động cơ",
                        accent = Color(0xFF2DD4BF),
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SensorMetricTile(
                        title = "Kim phun (INJ)",
                        value = telemetry.injectionTimeMs?.let { "${String.format("%.2f", it)} ms" } ?: "-- ms",
                        subtitle = "Thời gian mở kim phun",
                        accent = Color(0xFF93C5FD),
                        modifier = Modifier.weight(1f)
                    )
                    SensorMetricTile(
                        title = "Đánh lửa (IGN)",
                        value = telemetry.ignitionAdvanceDeg?.let { "${String.format("%.1f", it)}°" } ?: "--°",
                        subtitle = telemetry.activeMapMode?.let { "Map đang chạy: #$it (chỉ đọc)" } ?: "Góc đánh lửa sớm",
                        accent = Color(0xFFFDA4AF),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 5. Quản lý bình xăng thông minh Hybrid (INJ × RPM khi nối OBD + GPS dự phòng + Tự hiệu chuẩn cây xăng)
        item {
            val fuelColor = when {
                telemetry.estimatedFuelRemainingPercent <= 10 -> Color(0xFFEF4444)
                telemetry.estimatedFuelRemainingPercent <= config.fuelLowWarningPercent -> Color(0xFFFACC15)
                else -> Color(0xFF22C55E)
            }
            val instantLine = buildString {
                telemetry.instantFuelLitersPer100Km?.let { append("Tức thời: ${String.format("%.1f", it)} L/100km") }
                telemetry.instantFuelFlowLitersPerHour?.let {
                    if (isNotEmpty()) append(" • ")
                    append("${String.format("%.2f", it)} L/h")
                }
                telemetry.averageFuelLitersPer100Km?.let {
                    if (isNotEmpty()) append(" • ")
                    append("TB: ${String.format("%.1f", it)} L/100km")
                }
            }.ifBlank { "Đang chờ xe lăn bánh hoặc tín hiệu kim phun ECU" }

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.LocalGasStation, contentDescription = null, tint = fuelColor)
                            Spacer(modifier = Modifier.width(6.dp))
                            Column {
                                Text(
                                    text = "Đo xăng thông minh (${telemetry.fuelMeteringSource})",
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    fontSize = 13.5.sp
                                )
                                Text(
                                    text = instantLine,
                                    fontSize = 11.sp,
                                    color = Color(0xFF38BDF8)
                                )
                            }
                        }
                        Text(
                            text = "${telemetry.estimatedFuelRemainingPercent}%",
                            fontWeight = FontWeight.Black,
                            fontSize = 19.sp,
                            color = fuelColor
                        )
                    }

                    LinearProgressIndicator(
                        progress = { (telemetry.estimatedFuelRemainingPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(6.dp)),
                        color = fuelColor,
                        trackColor = Color(0xFF0F172A)
                    )

                    Text(
                        text = "• Còn ~${String.format("%.1f", telemetry.estimatedFuelRemainingLiters)}L / ${String.format("%.1f", config.tankCapacityLiters)}L (đã dùng ${String.format("%.2f", telemetry.fuelConsumedLiters)}L) • Tầm chạy ~${telemetry.estimatedFuelRangeKm} km\n" +
                            "• Quãng đường từ lần đổ gần nhất: ${String.format("%.1f", telemetry.fuelTripKm)} km • Kim phun cài: ${config.injectorFlowCcPerMin.roundToInt()} cc/phút\n" +
                            "• Tự dùng tích phân INJ × RPM khi nối OBD (tính cả garanti/đổ đèo) & tự bù GPS khi ngắt OBD.",
                        fontSize = 11.5.sp,
                        color = Color(0xFFCBD5E1)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onResetFuelTankFull,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF15803D))
                        ) {
                            Text("⛽ Đổ đầy (100%)", fontWeight = FontWeight.Bold, fontSize = 11.5.sp, color = Color.White)
                        }
                        OutlinedButton(
                            onClick = { showRefuelCalibDialog = true },
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, Color(0xFF38BDF8))
                        ) {
                            Text("🎯 Hiệu chuẩn kim", fontWeight = FontWeight.Bold, fontSize = 11.5.sp, color = Color(0xFF7DD3FC))
                        }
                    }
                }
            }
        }

        // 6. Kết nối cục OBD Bluetooth BLE (DN Tuning NUS) + Chế độ Demo
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = when (telemetry.status) {
                                ObdConnectionStatus.CONNECTED -> Icons.Default.BluetoothConnected
                                ObdConnectionStatus.SCANNING, ObdConnectionStatus.CONNECTING -> Icons.Default.BluetoothSearching
                                else -> Icons.Default.Bluetooth
                            },
                            contentDescription = null,
                            tint = Color(0xFF38BDF8)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Kết nối cục OBD Bluetooth (BLE)", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 14.sp)
                            Text(
                                text = "Thiết bị: ${telemetry.adapterName}" +
                                    (telemetry.adapterMac?.let { " ($it)" } ?: "") +
                                    if (telemetry.framesReceived > 0) " • Đã nhận ${telemetry.framesReceived} gói" else "",
                                fontSize = 11.sp,
                                color = Color(0xFF94A3B8)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onStartBleScan,
                            modifier = Modifier.weight(1f),
                            enabled = !isScanning,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                        ) {
                            Text(if (isScanning) "Đang dò BLE..." else "Dò cục OBD", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }

                        if (telemetry.status == ObdConnectionStatus.CONNECTED || telemetry.status == ObdConnectionStatus.CONNECTING) {
                            OutlinedButton(
                                onClick = onDisconnectObd,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Ngắt kết nối", fontSize = 12.sp, color = Color(0xFFFCA5A5))
                            }
                        } else if (!telemetry.adapterMac.isNullOrBlank() && telemetry.status != ObdConnectionStatus.DEMO_SIMULATION) {
                            OutlinedButton(
                                onClick = onReconnectLastDevice,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Kết nối lại", fontSize = 12.sp)
                            }
                        }
                    }

                    val isDemo = telemetry.status == ObdConnectionStatus.DEMO_SIMULATION
                    OutlinedButton(
                        onClick = { onToggleDemoMode(!isDemo) },
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, if (isDemo) Color(0xFFF59E0B) else Color(0xFF475569))
                    ) {
                        Icon(
                            imageVector = if (isDemo) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = Color(0xFFFACC15),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isDemo) "Dừng chạy thử Mô phỏng" else "Chạy thử Mô phỏng xe (Test bảng & Cửa sổ nổi)",
                            fontSize = 12.sp,
                            color = Color(0xFFFDE047),
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (scannedDevices.isNotEmpty()) {
                        HorizontalDivider(color = Color(0xFF334155))
                        Text(
                            text = "Thiết bị BLE tìm thấy (${scannedDevices.size}) — chạm để kết nối:",
                            fontSize = 12.sp,
                            color = Color(0xFFCBD5E1),
                            fontWeight = FontWeight.SemiBold
                        )
                        scannedDevices.take(8).forEach { dev ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onConnectDevice(dev) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (dev.hasNordicUartService) Color(0xFF0C4A6E) else Color(0xFF0F172A),
                                border = BorderStroke(
                                    1.dp,
                                    if (dev.hasNordicUartService) Color(0xFF38BDF8) else Color(0xFF334155)
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = dev.name + if (dev.hasNordicUartService) " ★ (OBD UART)" else "",
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = dev.macAddress,
                                            color = Color(0xFF94A3B8),
                                            fontSize = 11.sp
                                        )
                                    }
                                    Text(
                                        text = "${dev.rssi} dBm",
                                        color = Color(0xFF38BDF8),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 6b. Hộp Chẩn đoán lỗi, Tự dò loại OBD & Log thô (HEX / ASCII) cho ECU độ
        item {
            ObdDiagnosticConsoleCard(
                telemetry = telemetry,
                diagnosticState = diagnosticState,
                expanded = showDiagnostics,
                showGattServices = showGattServices,
                onToggleExpanded = { showDiagnostics = !showDiagnostics },
                onToggleGattServices = { showGattServices = !showGattServices },
                onRunDiagnosticProbe = onRunDiagnosticProbe,
                onClearLogs = onClearDiagnosticLogs,
                onCopyReport = {
                    val report = diagnosticState.buildShareableReportText(
                        deviceName = telemetry.adapterName,
                        macAddress = telemetry.adapterMac
                    )
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("TrailCompanion OBD Log", report))
                    onDiagnosticLogCopied()
                }
            )
        }

        // 7. Cài đặt Ngưỡng cảnh báo & Bình xăng (thu gọn / mở rộng)
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showSettings = !showSettings },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = null, tint = Color(0xFF38BDF8))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Cài đặt ngưỡng cảnh báo, bình xăng & O2",
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = if (showSettings) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = Color(0xFFCBD5E1)
                        )
                    }

                    if (showSettings) {
                        Spacer(modifier = Modifier.height(10.dp))
                        HorizontalDivider(color = Color(0xFF334155))
                        Spacer(modifier = Modifier.height(10.dp))

                        StepperSettingRow(
                            label = "Cảnh báo nóng nước mát (Vàng)",
                            valueText = "${config.ectWarningCelsius}°C",
                            onMinus = { onUpdateConfig { it.copy(ectWarningCelsius = (it.ectWarningCelsius - 2).coerceIn(80, it.ectCriticalCelsius - 4)) } },
                            onPlus = { onUpdateConfig { it.copy(ectWarningCelsius = (it.ectWarningCelsius + 2).coerceIn(80, it.ectCriticalCelsius - 4)) } }
                        )
                        StepperSettingRow(
                            label = "Báo động QUÁ NHIỆT nước mát (Đỏ)",
                            valueText = "${config.ectCriticalCelsius}°C",
                            onMinus = { onUpdateConfig { it.copy(ectCriticalCelsius = (it.ectCriticalCelsius - 2).coerceIn(it.ectWarningCelsius + 4, 125)) } },
                            onPlus = { onUpdateConfig { it.copy(ectCriticalCelsius = (it.ectCriticalCelsius + 2).coerceIn(it.ectWarningCelsius + 4, 125)) } }
                        )
                        StepperSettingRow(
                            label = "Nhắc chuyển số / Tua cao (RPM)",
                            valueText = "${config.rpmShiftAlert} RPM",
                            onMinus = { onUpdateConfig { it.copy(rpmShiftAlert = (it.rpmShiftAlert - 500).coerceIn(5_000, 14_000)) } },
                            onPlus = { onUpdateConfig { it.copy(rpmShiftAlert = (it.rpmShiftAlert + 500).coerceIn(5_000, 14_000)) } }
                        )
                        StepperSettingRow(
                            label = "Dung tích bình xăng xe (Acerbis ~11.7L)",
                            valueText = "${String.format("%.1f", config.tankCapacityLiters)} L",
                            onMinus = { onUpdateConfig { it.copy(tankCapacityLiters = (((it.tankCapacityLiters - 0.5f).coerceAtLeast(2.0f)) * 10f).roundToInt() / 10f) } },
                            onPlus = { onUpdateConfig { it.copy(tankCapacityLiters = (((it.tankCapacityLiters + 0.5f).coerceAtMost(25.0f)) * 10f).roundToInt() / 10f) } }
                        )
                        StepperSettingRow(
                            label = "Lưu lượng kim phun (tự học khi hiệu chuẩn)",
                            valueText = "${config.injectorFlowCcPerMin.roundToInt()} cc/phút",
                            onMinus = { onUpdateConfig { it.copy(injectorFlowCcPerMin = (it.injectorFlowCcPerMin - 10f).coerceIn(80f, 450f)) } },
                            onPlus = { onUpdateConfig { it.copy(injectorFlowCcPerMin = (it.injectorFlowCcPerMin + 10f).coerceIn(80f, 450f)) } }
                        )
                        StepperSettingRow(
                            label = "Mức ăn xăng dự phòng (khi không nối OBD)",
                            valueText = "${String.format("%.1f", config.avgFuelLitersPer100Km)} L/100km",
                            onMinus = { onUpdateConfig { it.copy(avgFuelLitersPer100Km = (((it.avgFuelLitersPer100Km - 0.2f).coerceAtLeast(1.2f)) * 10f).roundToInt() / 10f) } },
                            onPlus = { onUpdateConfig { it.copy(avgFuelLitersPer100Km = (((it.avgFuelLitersPer100Km + 0.2f).coerceAtMost(10.0f)) * 10f).roundToInt() / 10f) } }
                        )

                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Loại cảm biến O2 / AFR", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                            OutlinedButton(
                                onClick = {
                                    val next = if (config.afrSensorMode == AfrSensorMode.OEM_NARROWBAND) {
                                        AfrSensorMode.WIDEBAND_0_5V
                                    } else {
                                        AfrSensorMode.OEM_NARROWBAND
                                    }
                                    onUpdateConfig { it.copy(afrSensorMode = next) }
                                }
                            ) {
                                Text(config.afrSensorMode.labelVn, fontSize = 11.5.sp)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Phát tiếng bíp khi báo động ĐỎ", color = Color.White, fontSize = 12.5.sp)
                                Text("Bíp cảnh báo quá nhiệt nước mát / tụt áp / cạn xăng", color = Color(0xFF94A3B8), fontSize = 10.5.sp)
                            }
                            Switch(
                                checked = config.alertBeepEnabled,
                                onCheckedChange = { enabled -> onUpdateConfig { it.copy(alertBeepEnabled = enabled) } }
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun ConnectionBadge(status: ObdConnectionStatus) {
    val (bg, fg, label) = when (status) {
        ObdConnectionStatus.CONNECTED -> Triple(Color(0xFF14532D), Color(0xFF4ADE80), "ĐÃ KẾT NỐI")
        ObdConnectionStatus.DEMO_SIMULATION -> Triple(Color(0xFF713F12), Color(0xFFFDE047), "MÔ PHỎNG")
        ObdConnectionStatus.SCANNING, ObdConnectionStatus.CONNECTING -> Triple(Color(0xFF0C4A6E), Color(0xFF38BDF8), "ĐANG DÒ...")
        else -> Triple(Color(0xFF334155), Color(0xFFCBD5E1), "CHƯA KẾT NỐI")
    }
    Surface(shape = RoundedCornerShape(999.dp), color = bg) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.size(7.dp).background(fg, CircleShape))
            Spacer(modifier = Modifier.width(5.dp))
            Text(label, color = fg, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
        }
    }
}

@Composable
private fun VehicleAlertCard(alert: VehicleAlert) {
    val (bg, border, titleColor) = when (alert.severity) {
        VehicleAlertSeverity.CRITICAL -> Triple(Color(0xFF7F1D1D), Color(0xFFEF4444), Color(0xFFFEE2E2))
        VehicleAlertSeverity.WARNING -> Triple(Color(0xFF78350F), Color(0xFFF59E0B), Color(0xFFFEF3C7))
        VehicleAlertSeverity.INFO -> Triple(Color(0xFF0C4A6E), Color(0xFF38BDF8), Color(0xFFE0F2FE))
    }
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = bg),
        border = BorderStroke(1.5.dp, border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = border,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = alert.titleVn,
                    color = titleColor,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 13.sp
                )
                Text(
                    text = alert.detailVn,
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 11.5.sp
                )
            }
        }
    }
}

@Composable
private fun SensorMetricTile(
    title: String,
    value: String,
    subtitle: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.30f))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = title,
                color = Color(0xFF94A3B8),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                color = accent,
                fontSize = 22.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1
            )
            Text(
                text = subtitle,
                color = Color(0xFFCBD5E1),
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun StepperSettingRow(
    label: String,
    valueText: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, color = Color(0xFFCBD5E1), fontSize = 12.sp)
            Text(valueText, color = Color(0xFF38BDF8), fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = onMinus) { Text("−", fontWeight = FontWeight.Bold) }
            OutlinedButton(onClick = onPlus) { Text("+", fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun ObdDiagnosticConsoleCard(
    telemetry: ObdVehicleTelemetry,
    diagnosticState: ObdDiagnosticState,
    expanded: Boolean,
    showGattServices: Boolean,
    onToggleExpanded: () -> Unit,
    onToggleGattServices: () -> Unit,
    onRunDiagnosticProbe: () -> Unit,
    onClearLogs: () -> Unit,
    onCopyReport: () -> Unit
) {
    val protocolColor = when (diagnosticState.detectedProtocol) {
        DetectedObdProtocol.DN_TUNING_BINARY,
        DetectedObdProtocol.ELM327_ASCII -> Color(0xFF4ADE80)
        DetectedObdProtocol.CUSTOM_ECU_BINARY,
        DetectedObdProtocol.CUSTOM_ECU_ASCII -> Color(0xFFFACC15)
        DetectedObdProtocol.UNKNOWN -> Color(0xFFFB923C)
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, protocolColor.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpanded),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.BugReport, contentDescription = null, tint = protocolColor)
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Chẩn đoán lỗi, Tự dò loại OBD & Log thô",
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        fontSize = 14.sp
                    )
                    Text(
                        text = "Loại dò được: ${diagnosticState.detectedProtocol.labelVn}",
                        fontSize = 11.5.sp,
                        color = protocolColor,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = Color(0xFFCBD5E1)
                )
            }

            if (expanded) {
                HorizontalDivider(color = Color(0xFF334155))

                // Bảng thống kê trạng thái 4 tầng BLE -> UART -> TX -> RX
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF0B1220),
                    border = BorderStroke(1.dp, Color(0xFF1E293B))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Kênh UART: ${diagnosticState.selectedTransportProfile} • MTU: ${diagnosticState.negotiatedMtu}B",
                            color = Color(0xFF7DD3FC),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Notify: ${diagnosticState.notifyMode} • CCCD: ${diagnosticState.cccdWriteStatus}",
                            color = Color(0xFFCBD5E1),
                            fontSize = 11.sp
                        )
                        Text(
                            text = "TX gửi: ${diagnosticState.txSentCount} (OK ${diagnosticState.txSuccessCount} / Lỗi ${diagnosticState.txFailCount}) • RX: ${diagnosticState.rxTotalBytes}B (${diagnosticState.rxChunkCount} gói) • Đọc được: ${diagnosticState.validFramesCount}",
                            color = if (diagnosticState.rxTotalBytes > 0) Color(0xFF4ADE80) else Color(0xFFFCA5A5),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        diagnosticState.elmChipIdentity?.let { chip ->
                            Text(
                                text = "Chip phát hiện: $chip" + (diagnosticState.elmProtocolName?.let { " • Bus: $it" } ?: ""),
                                color = Color(0xFFFDE047),
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                // Kết luận bắt bệnh tự động + Gợi ý xử lý
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF1E293B),
                    border = BorderStroke(1.dp, protocolColor.copy(alpha = 0.55f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (diagnosticState.isProbing) "⏳ Đang tự dò loại OBD..." else "📋 Kết luận chẩn đoán:",
                            color = protocolColor,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 12.sp
                        )
                        Text(
                            text = diagnosticState.diagnosisVerdictVn,
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        diagnosticState.diagnosisSuggestionsVn.forEach { tip ->
                            Text(
                                text = "• $tip",
                                color = Color(0xFFCBD5E1),
                                fontSize = 11.sp,
                                lineHeight = 15.sp
                            )
                        }
                    }
                }

                // Cụm nút thao tác: Tự dò lại / Sao chép Log / Xóa log
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onRunDiagnosticProbe,
                        modifier = Modifier.weight(1f),
                        enabled = !diagnosticState.isProbing && telemetry.status == ObdConnectionStatus.CONNECTED,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                    ) {
                        Text(
                            text = if (diagnosticState.isProbing) "Đang dò..." else "🔍 Dò lại OBD",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = Color.White
                        )
                    }
                    Button(
                        onClick = onCopyReport,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF15803D))
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "Sao chép Log",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = Color.White
                        )
                    }
                }

                // Mẫu byte thô RX gần nhất (HEX & ASCII)
                if (diagnosticState.lastRawHexPreview.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFF020617),
                        border = BorderStroke(1.dp, Color(0xFF334155))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = "Gói RX gần nhất (HEX):",
                                color = Color(0xFF94A3B8),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = diagnosticState.lastRawHexPreview,
                                color = Color(0xFF4ADE80),
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = "ASCII: ${diagnosticState.lastRawAsciiPreview}",
                                color = Color(0xFFFDE047),
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }

                // Danh sách GATT Services & Characteristics (thu gọn/mở rộng)
                if (diagnosticState.discoveredServices.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onToggleGattServices)
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Chi tiết GATT Services (${diagnosticState.discoveredServices.size} dịch vụ)",
                            color = Color(0xFF38BDF8),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Icon(
                            imageVector = if (showGattServices) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    if (showGattServices) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFF020617),
                            border = BorderStroke(1.dp, Color(0xFF1E293B))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                diagnosticState.discoveredServices.forEach { svc ->
                                    Text(
                                        text = "• ${svc.knownLabel}\n  ${svc.uuid}",
                                        color = Color(0xFF7DD3FC),
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    svc.characteristics.forEach { ch ->
                                        val badge = buildString {
                                            if (ch.isSelectedWrite) append(" ★TX")
                                            if (ch.isSelectedNotify) append(" ★RX")
                                        }
                                        Text(
                                            text = "    ↳ ${ch.uuid.take(8)}… [${ch.propertiesText}]$badge",
                                            color = if (badge.isNotBlank()) Color(0xFF4ADE80) else Color(0xFF94A3B8),
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Bảng Log trực tiếp (20 dòng gần nhất)
                if (diagnosticState.logs.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Nhật ký kết nối trực tiếp (${diagnosticState.logs.size} dòng):",
                            color = Color(0xFFCBD5E1),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        TextButton(onClick = onClearLogs) {
                            Text("Xóa log", fontSize = 11.sp, color = Color(0xFF94A3B8))
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFF020617),
                        border = BorderStroke(1.dp, Color(0xFF1E293B))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            diagnosticState.logs.takeLast(18).forEach { entry ->
                                val tagColor = when (entry.tag) {
                                    "RX" -> Color(0xFF4ADE80)
                                    "TX" -> Color(0xFF38BDF8)
                                    "WARN" -> Color(0xFFFCA5A5)
                                    "PROBE" -> Color(0xFFFDE047)
                                    else -> Color(0xFFCBD5E1)
                                }
                                Text(
                                    text = buildString {
                                        append("[${entry.timestampText}][${entry.tag}] ${entry.message}")
                                        if (!entry.hexBytes.isNullOrBlank()) append("\n  HEX: ${entry.hexBytes}")
                                    },
                                    color = tagColor,
                                    fontSize = 10.sp,
                                    lineHeight = 13.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
