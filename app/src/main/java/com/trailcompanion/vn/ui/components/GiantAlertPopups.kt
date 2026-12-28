package com.trailcompanion.vn.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.SignalCellularOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.MotionSafetyState
import com.trailcompanion.vn.core.model.SystemHealthState
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Khung Popup CỰC TO, tương phản cao (Yêu cầu 7 & Yêu cầu 6):
 * 1. Đếm ngược SOS Tai nạn (Gyroscope / G-Force) — ưu tiên cao nhất.
 * 2. Popup Cỡ Lớn báo HẾT PIN / PIN YẾU.
 * 3. Popup Cỡ Lớn báo MẤT SÓNG DI ĐỘNG / MẤT MẠNG.
 */
@Composable
fun GiantSafetyAndSystemPopups(
    safetyState: MotionSafetyState,
    healthState: SystemHealthState,
    currentLocation: GeoPoint3D?,
    onCancelSosCountdown: () -> Unit,
    onCallEmergencyNow: () -> Unit,
    onDismissLowBattery: () -> Unit,
    onDismissLostSignal: () -> Unit
) {
    // 1. POPUP KHẨN CẤP ĐẾM NGƯỢC TAI NẠN (YÊU CẦU 6)
    val countdown = safetyState.sosCountdownSeconds
    if (countdown != null) {
        Dialog(
            onDismissRequest = { /* Bắt buộc bấm nút rõ ràng để tránh tắt nhầm */ },
            properties = DialogProperties(
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false
            )
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 20.dp),
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF7F1D1D)),
                border = BorderStroke(5.dp, Color(0xFFFCA5A5))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = Color(0xFFFDE047),
                        modifier = Modifier.size(72.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "NGHI NGỜ TAI NẠN!",
                        fontSize = 32.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = safetyState.triggerReason,
                        fontSize = 16.sp,
                        color = Color(0xFFFECACA),
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(18.dp))

                    Box(
                        modifier = Modifier
                            .size(124.dp)
                            .background(Color(0xFFDC2626), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${countdown}s",
                            fontSize = 48.sp,
                            fontWeight = FontWeight.Black,
                            color = Color.White
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Tự động gọi ${safetyState.emergencyPhoneNumber} & phát tọa độ SOS cho cả phòng khi hết giờ!",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFFDE047),
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(22.dp))

                    Button(
                        onClick = onCancelSosCountdown,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A)),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(
                            text = "TÔI AN TOÀN — HỦY GỌI",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedButton(
                        onClick = onCallEmergencyNow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        border = BorderStroke(2.dp, Color.White),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(Icons.Default.Call, contentDescription = null, tint = Color.White)
                        Text(
                            text = "  GỌI CẤP CỨU NGAY (${safetyState.emergencyPhoneNumber})",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }
            }
        }
        return
    }

    // 2. KHUNG POPUP CỰC TO BÁO SẮP HẾT PIN (YÊU CẦU 7)
    if (healthState.showGiantLowBatteryPopup) {
        GiantWarningDialogFrame(
            borderColor = Color(0xFFEF4444),
            backgroundColor = Color(0xFF450A0A),
            icon = {
                Icon(
                    imageVector = Icons.Default.BatteryAlert,
                    contentDescription = null,
                    tint = Color(0xFFFACC15),
                    modifier = Modifier.size(88.dp)
                )
            },
            giantTitle = "CẢNH BÁO SẮP HẾT PIN!",
            giantMetric = "${healthState.batteryPercent}%",
            detailMessage = "Pin điện thoại đang ở mức thấp. Hãy cắm sạc dự phòng ngay để không bị mất định vị GPS và liên lạc khẩn cấp với đoàn!",
            locationNote = formatLastKnownLocation(currentLocation),
            primaryButtonText = "ĐÃ RÕ (TẠM ẨN 10 PHÚT)",
            onPrimaryClick = onDismissLowBattery
        )
        return
    }

    // 3. KHUNG POPUP CỰC TO BÁO MẤT SÓNG DI ĐỘNG / MẤT MẠNG (YÊU CẦU 7)
    if (healthState.showGiantLostSignalPopup) {
        GiantWarningDialogFrame(
            borderColor = Color(0xFFF97316),
            backgroundColor = Color(0xFF431407),
            icon = {
                Icon(
                    imageVector = Icons.Default.SignalCellularOff,
                    contentDescription = null,
                    tint = Color(0xFFFB923C),
                    modifier = Modifier.size(88.dp)
                )
            },
            giantTitle = "MẤT SÓNG DI ĐỘNG!",
            giantMetric = "${healthState.cellularSignalLevel}/4 VẠCH",
            detailMessage = "Thiết bị hiện không có kết nối mạng / sóng viễn thông.\n• Bản đồ Offline & vạch GPX/KML vẫn hoạt động.\n• Vị trí & ảnh chụp đang được lưu tạm, sẽ tự gửi bù cho đoàn ngay khi có sóng lại.",
            locationNote = formatLastKnownLocation(currentLocation),
            primaryButtonText = "TIẾP TỤC CHẠY OFFLINE (ẨN 10 PHÚT)",
            onPrimaryClick = onDismissLostSignal
        )
    }
}

@Composable
private fun GiantWarningDialogFrame(
    borderColor: Color,
    backgroundColor: Color,
    icon: @Composable () -> Unit,
    giantTitle: String,
    giantMetric: String,
    detailMessage: String,
    locationNote: String,
    primaryButtonText: String,
    onPrimaryClick: () -> Unit
) {
    Dialog(
        onDismissRequest = onPrimaryClick,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 16.dp),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = backgroundColor),
            border = BorderStroke(5.dp, borderColor)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                icon()
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = giantTitle,
                    fontSize = 30.sp,
                    lineHeight = 36.sp,
                    fontWeight = FontWeight.Black,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = giantMetric,
                        fontSize = 44.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFFFDE047)
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = detailMessage,
                    fontSize = 17.sp,
                    lineHeight = 24.sp,
                    color = Color(0xFFF1F5F9),
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = locationNote,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFFFDBA74),
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(24.dp))
                Button(
                    onClick = onPrimaryClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = borderColor),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(
                        text = primaryButtonText,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

private fun formatLastKnownLocation(point: GeoPoint3D?): String {
    if (point == null || (point.latitude == 0.0 && point.longitude == 0.0)) {
        return "Vị trí GPS gần nhất: Đang chờ tín hiệu vệ tinh"
    }
    val coords = String.format(Locale.US, "%.5f, %.5f", point.latitude, point.longitude)
    return "Tọa độ ghi nhận gần nhất: $coords • Cao độ ${point.altitudeMeters.roundToInt()}m"
}
