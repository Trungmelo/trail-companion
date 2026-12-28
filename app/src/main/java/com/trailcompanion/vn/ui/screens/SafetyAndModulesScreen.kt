package com.trailcompanion.vn.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trailcompanion.vn.core.model.MotionSafetyState
import com.trailcompanion.vn.core.util.DeviceCapabilityChecker
import com.trailcompanion.vn.map.contract.MapEngineKind
import com.trailcompanion.vn.obd.ObdVehicleTelemetry
import kotlin.math.roundToInt

/**
 * Màn hình An toàn Gyroscope & Các Module mở rộng:
 * - Yêu cầu 6: Theo dõi độ rung xe, Gyroscope, thời gian tương tác người dùng, cấu hình số SOS & Test đếm ngược tai nạn.
 * - Yêu cầu 7: Test nhanh 2 khung Popup CỰC TO báo Hết Pin và Mất Sóng.
 * - Cân đối Engine bản đồ: osmdroid 2D vs Khe cắm MapLibre 3D kèm chẩn đoán RAM/CPU máy hiện tại.
 * - Yêu cầu 5: Khe cắm module OBD-II Xe máy / Ô tô chừa sẵn cho bản cập nhật tiếp theo.
 */
@Composable
fun SafetyAndModulesScreen(
    safetyState: MotionSafetyState,
    obdState: ObdVehicleTelemetry,
    currentEngineKind: MapEngineKind,
    isBackgroundServiceActive: Boolean,
    onToggleBackgroundService: (Boolean) -> Unit,
    onToggleCrashMonitoring: (Boolean) -> Unit,
    onUpdateEmergencyPhone: (String) -> Unit,
    onToggleOffRoadTolerance: (Boolean) -> Unit,
    onSimulateCrashTest: () -> Unit,
    onTestLowBatteryPopup: () -> Unit,
    onTestLostSignalPopup: () -> Unit,
    onSelectMapEngine: (MapEngineKind) -> Unit,
    onOpenVehicleTab: () -> Unit = {}
) {
    val context = LocalContext.current
    val deviceProfile = remember { DeviceCapabilityChecker.inspect(context) }
    var phoneInput by remember(safetyState.emergencyPhoneNumber) {
        mutableStateOf(safetyState.emergencyPhoneNumber)
    }
    var offRoadMode by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "An toàn, Cảm biến & Module mở rộng",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White
            )
        }

        // 0. Chạy nền giữ GPS khi tắt màn hình
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Chế độ chạy nền giữ GPS khi tắt màn hình",
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "Duy trì báo vị trí cho phòng và giám sát tai nạn ngay cả khi khóa máy",
                            fontSize = 12.sp,
                            color = Color(0xFF94A3B8)
                        )
                    }
                    Switch(
                        checked = isBackgroundServiceActive,
                        onCheckedChange = onToggleBackgroundService
                    )
                }
            }
        }

        // 1. Giám sát Gyroscope + Độ rung xe + Gọi khẩn cấp SOS (Yêu cầu 6)
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Bảo vệ Tai nạn (Cảm biến ngã xe)",
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFF87171),
                            fontSize = 16.sp,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        )
                        Switch(
                            checked = safetyState.isMonitoringEnabled,
                            onCheckedChange = { enabled ->
                                onToggleCrashMonitoring(enabled)
                                // BUG-009: Bật bảo vệ tai nạn thì tự đồng bộ bật chạy nền để hoạt động cả khi khóa màn hình
                                if (enabled && !isBackgroundServiceActive) {
                                    onToggleBackgroundService(true)
                                }
                            }
                        )
                    }

                    // BUG-009: Cảnh báo rõ ràng nếu Bảo vệ tai nạn đang bật nhưng Chế độ chạy nền đang tắt
                    if (safetyState.isMonitoringEnabled && !isBackgroundServiceActive) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Card(
                            shape = RoundedCornerShape(10.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF78350F))
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = "⚠ Chế độ chạy nền đang TẮT: giám sát tai nạn sẽ tạm dừng khi bạn khóa màn hình điện thoại.",
                                    color = Color(0xFFFDE047),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Button(
                                    onClick = { onToggleBackgroundService(true) },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B))
                                ) {
                                    Text(
                                        text = "Bật chế độ chạy nền ngay",
                                        color = Color(0xFF0F172A),
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    val verificationNote = if (safetyState.isVerifyingImpactStillness) {
                        "\n• Trạng thái: Đang xác minh 5s sau chấn động..."
                    } else {
                        ""
                    }
                    Text(
                        text = "• Cơ chế chống báo giả 4 tầng: Chỉ kích hoạt khi chạy ≥ 12 km/h, va chạm ≥ ${if (safetyState.isOffRoadMode) "8.0G" else "6.5G"} + dừng bất động 5 giây\n" +
                            "• Độ rung xe: ${safetyState.vibrationLevel.labelVn} | Tốc độ đỉnh 12s: ${safetyState.recentPeakSpeedKmh.roundToInt()} km/h\n" +
                            "• Con quay Gyroscope: ${String.format("%.2f", safetyState.gyroMagnitudeRadPerSec)} rad/s\n" +
                            "• Gia tốc chấn động: ${String.format("%.2f", safetyState.accelGForce)} G  |  Góc nghiêng: ${safetyState.tiltAngleDegrees.roundToInt()}°\n" +
                            "• Tương tác chạm gần nhất: ${safetyState.secondsSinceLastUserTouch} giây trước$verificationNote",
                        fontSize = 12.sp,
                        color = Color(0xFFCBD5E1)
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = phoneInput,
                        onValueChange = {
                            phoneInput = it
                            onUpdateEmergencyPhone(it)
                        },
                        label = { Text("Số điện thoại gọi khẩn cấp (115 hoặc người thân)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Chế độ đường Off-road / Đá xóc mạnh (8.0G)", color = Color.White, fontSize = 13.sp)
                            Text(
                                "Tăng ngưỡng chịu xóc lên 8.0G để tránh báo nhầm khi chạy địa hình gồ ghề",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp
                            )
                        }
                        Switch(
                            checked = safetyState.isOffRoadMode,
                            onCheckedChange = {
                                offRoadMode = it
                                onToggleOffRoadTolerance(it)
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = onSimulateCrashTest,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                    ) {
                        Text(
                            text = "Test thử Đếm ngược Tai nạn & Gọi khẩn cấp",
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // 2. Kiểm tra nhanh Popup CỰC TO báo hết pin & mất sóng (Yêu cầu 7)
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Khung Popup Cỡ Lớn (Hết pin & Mất sóng)",
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFFACC15)
                    )
                    Text(
                        text = "Hệ thống tự động bật Popup chữ to khi Pin <= 20% hoặc khi mất sóng di động. Bấm dưới đây để xem trước giao diện Popup:",
                        fontSize = 12.sp,
                        color = Color(0xFF94A3B8)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onTestLowBatteryPopup,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Test Popup Pin yếu", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = onTestLostSignalPopup,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Test Popup Mất sóng", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // 3. Cân đối Engine bản đồ (osmdroid 2D vs Module chờ MapLibre 3D)
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Engine Bản đồ & Đo cấu hình máy Android",
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF38BDF8)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = deviceProfile.recommendationVn,
                        fontSize = 12.sp,
                        color = Color(0xFF4ADE80)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    MapEngineKind.entries.forEach { kind ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = currentEngineKind == kind,
                                onClick = { onSelectMapEngine(kind) }
                            )
                            Column {
                                Text(kind.titleVn, color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text(kind.subtitleVn, color = Color(0xFF94A3B8), fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        // 4. Kết nối cảm biến xe ECU (BLE OBD - Chỉ đọc)
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Kết nối thông số xe ECU (BLE OBD — Chỉ đọc)",
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFC084FC)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Trạng thái: ${obdState.status.labelVn}",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Đã tích hợp tab 'Xe ECU' riêng tư & Cửa sổ nổi (Floating Window) đọc RPM, nhiệt độ nước mát, điện áp ắc-quy, TPS, AFR và cảnh báo quá nhiệt.",
                        fontSize = 12.sp,
                        color = Color(0xFF94A3B8)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = onOpenVehicleTab,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                    ) {
                        Text("Mở tab Thông số xe (Xe ECU)", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
