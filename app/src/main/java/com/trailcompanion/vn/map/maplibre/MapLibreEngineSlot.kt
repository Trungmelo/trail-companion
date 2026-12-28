package com.trailcompanion.vn.map.maplibre

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.trailcompanion.vn.core.util.DeviceCapabilityChecker
import com.trailcompanion.vn.map.contract.RideMapRenderState

/**
 * [MODULE CHỪA SẴN] Khe cắm (Adapter Slot) cho MapLibre Android SDK (3D Vector / Pitch / Bearing).
 *
 * Toàn bộ dữ liệu `RideMapRenderState` (Track GPX/KML/KMZ, Bậc màu cao độ, Thành viên MQTT,
 * Chướng ngại vật, Điểm chụp ảnh) đã được chuẩn hóa độc lập khỏi osmdroid.
 *
 * Cách bật MapLibre thực tế khi cần test đối chiếu hiệu năng máy mạnh/yếu:
 * 1. Bỏ comment `implementation("org.maplibre.gl:android-sdk:11.5.1")` trong `app/build.gradle.kts`.
 * 2. Gọi `MapLibre.getInstance(context)` và gắn `org.maplibre.android.maps.MapView` ngay trong Composable này,
 *    đọc trực tiếp `state.activeTrack`, `state.groupMembers`, `state.obstacles`.
 */
@Composable
fun MapLibreEngineSlotView(
    state: RideMapRenderState,
    onSwitchBackToOsmDroid: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val profile = remember { DeviceCapabilityChecker.inspect(context) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0F172A))
            .padding(20.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "Khe cắm Module MapLibre 3D SDK",
                    style = MaterialTheme.typography.titleLarge,
                    color = Color(0xFF38BDF8),
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Đang ở chế độ Module chờ để giữ dung lượng APK gọn nhẹ (~6-8MB nhẹ hơn) khi test trên máy Android phổ thông.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFCBD5E1)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Đánh giá phần cứng máy hiện tại:",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color(0xFFFACC15),
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = profile.recommendationVn,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Dữ liệu đang sẵn sàng truyền sang MapLibre: " +
                        "${state.activeTrack?.points?.size ?: 0} điểm tọa độ cung đường, " +
                        "${state.groupMembers.size} thành viên nhóm, " +
                        "${state.obstacles.size} cảnh báo chướng ngại vật.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF94A3B8)
                )
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = onSwitchBackToOsmDroid,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Quay lại bản đồ osmdroid 2D (Phân màu cao độ)")
                }
            }
        }
    }
}
