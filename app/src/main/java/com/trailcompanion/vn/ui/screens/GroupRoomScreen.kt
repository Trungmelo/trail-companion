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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import com.trailcompanion.vn.core.model.ContactBuddy
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.util.GeoMath
import com.trailcompanion.vn.sync.ContactsInviteHelper
import com.trailcompanion.vn.sync.GroupRoomState
import com.trailcompanion.vn.sync.RoomConnectionStatus
import kotlin.math.roundToInt

/**
 * Màn hình Tạo phòng / Nhập mã chạy chung (MQTT + AES-256-GCM) và Mời bạn bè qua Danh bạ (Yêu cầu 2).
 */
@Composable
fun GroupRoomScreen(
    roomState: GroupRoomState,
    myLocation: GeoPoint3D?,
    savedBuddies: List<ContactBuddy>,
    onCreateRandomRoom: (displayName: String, roomPin: String) -> Unit,
    onJoinRoom: (roomCode: String, roomPin: String, displayName: String) -> Unit,
    onLeaveRoom: () -> Unit,
    onToggleDemoBuddies: (Boolean) -> Unit,
    onPickContactFromPhonebook: () -> Unit,
    onDeleteBuddy: (String) -> Unit
) {
    val context = LocalContext.current
    var nickname by remember(roomState.myDisplayName) { mutableStateOf(roomState.myDisplayName) }
    var inputRoomCode by remember(roomState.roomCode) { mutableStateOf(roomState.roomCode) }
    var inputPin by remember(roomState.roomPin) { mutableStateOf(roomState.roomPin) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "Phòng chạy chung & Danh bạ",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White
            )
            Text(
                text = "Tọa độ nhóm được mã hóa đầu-cuối AES-256-GCM và tự lưu hàng đợi khi đi qua vùng mất sóng.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF94A3B8)
            )
        }

        // 1. Thẻ Tạo phòng / Nhập mã phòng
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    val statusColor = when (roomState.status) {
                        RoomConnectionStatus.CONNECTED -> Color(0xFF22C55E)
                        RoomConnectionStatus.CONNECTING -> Color(0xFFFACC15)
                        RoomConnectionStatus.OFFLINE_QUEUING -> Color(0xFFF97316)
                        RoomConnectionStatus.NOT_IN_ROOM -> Color(0xFF94A3B8)
                    }
                    Text(
                        text = "Trạng thái: ${roomState.status.labelVn}",
                        color = statusColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    if (roomState.pendingOfflinePackets > 0) {
                        Text(
                            text = "Đang giữ ${roomState.pendingOfflinePackets} gói tọa độ chờ có sóng gửi bù",
                            color = Color(0xFFFDBA74),
                            fontSize = 12.sp
                        )
                    }
                    roomState.lastErrorMessage?.let { err ->
                        Text(text = err, color = Color(0xFFFCA5A5), fontSize = 12.sp)
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedTextField(
                        value = nickname,
                        onValueChange = { nickname = it },
                        label = { Text("Tên hiển thị của bạn trên bản đồ") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = inputRoomCode,
                            onValueChange = { inputRoomCode = it.uppercase() },
                            label = { Text("Mã phòng (VD: VN-8K4P)") },
                            singleLine = true,
                            modifier = Modifier.weight(1.3f)
                        )
                        OutlinedTextField(
                            value = inputPin,
                            onValueChange = { inputPin = it },
                            label = { Text("PIN (tùy chọn)") },
                            singleLine = true,
                            modifier = Modifier.weight(0.9f)
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    if (roomState.roomCode.isBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { onCreateRandomRoom(nickname, inputPin) },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A))
                            ) {
                                Text("Tạo phòng mới", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                            Button(
                                onClick = { onJoinRoom(inputRoomCode, inputPin, nickname) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Vào theo mã", fontWeight = FontWeight.Bold)
                            }
                        }
                    } else {
                        Text(
                            text = "Mã phòng hiện tại: ${roomState.roomCode}",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF38BDF8)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = {
                                    ContactsInviteHelper.shareRoomInviteSheet(
                                        context,
                                        roomState.roomCode,
                                        roomState.roomPin
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Chia sẻ mã")
                            }
                            OutlinedButton(
                                onClick = onLeaveRoom,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Rời phòng", color = Color(0xFFF87171))
                            }
                        }
                    }
                }
            }
        }

        // 2. Bật giả lập 2 đồng đội chạy cùng để test ngay trên 1 máy
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Chế độ Demo đồng đội chạy cùng",
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "Tạo 2 xe giả lập di chuyển trên cung đường để test hiển thị nhóm trên 1 máy",
                            fontSize = 12.sp,
                            color = Color(0xFF94A3B8)
                        )
                    }
                    Switch(
                        checked = roomState.isDemoBuddiesEnabled,
                        onCheckedChange = onToggleDemoBuddies
                    )
                }
            }
        }

        // 3. Danh sách bạn đồng hành từ Danh bạ điện thoại (Contacts)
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Kết nối từ Danh bạ (${savedBuddies.size})",
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = "Chọn bạn bè từ Contacts để bấm gửi nhanh Mã phòng qua SMS",
                                fontSize = 12.sp,
                                color = Color(0xFF94A3B8)
                            )
                        }
                        Button(onClick = onPickContactFromPhonebook) {
                            Icon(Icons.Default.PersonAdd, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Danh bạ")
                        }
                    }

                    if (savedBuddies.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        savedBuddies.forEach { buddy ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(buddy.name, color = Color.White, fontWeight = FontWeight.SemiBold)
                                    Text(buddy.phoneNumber, color = Color(0xFF94A3B8), fontSize = 12.sp)
                                }
                                IconButton(
                                    onClick = {
                                        val codeToUse = roomState.roomCode.ifBlank {
                                            inputRoomCode.ifBlank { "VN-DEMO" }
                                        }
                                        ContactsInviteHelper.sendSmsInviteToBuddy(
                                            context = context,
                                            phoneNumber = buddy.phoneNumber,
                                            roomCode = codeToUse,
                                            roomPin = roomState.roomPin
                                        )
                                    }
                                ) {
                                    Icon(
                                        Icons.Default.Send,
                                        contentDescription = "Gửi SMS mời mã phòng",
                                        tint = Color(0xFF38BDF8)
                                    )
                                }
                                IconButton(onClick = { onDeleteBuddy(buddy.id) }) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Xóa",
                                        tint = Color(0xFFF87171)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Danh sách thành viên đang online trong phòng
        item {
            Text(
                text = "Thành viên đang hiển thị trên bản đồ (${roomState.members.size})",
                fontWeight = FontWeight.Bold,
                color = Color(0xFF38BDF8)
            )
        }

        if (roomState.members.isEmpty()) {
            item {
                Text(
                    text = "Chưa có đồng đội nào trong phòng. Hãy chia sẻ Mã phòng cho bạn bè hoặc gạt nút Demo ở trên.",
                    fontSize = 13.sp,
                    color = Color(0xFF94A3B8)
                )
            }
        } else {
            items(roomState.members, key = { it.memberId }) { member ->
                val distText = myLocation?.let {
                    "Cách bạn ${GeoMath.formatDistance(GeoMath.distanceMeters(it, member.point))}"
                } ?: "Cao độ ${member.point.altitudeMeters.roundToInt()}m"

                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (member.isSosActive) Color(0xFF7F1D1D) else Color(0xFF1E293B)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (member.isSosActive) "🆘 ${member.displayName} (CẦN CỨU HỘ!)" else member.displayName,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = "$distText • Tốc độ ${member.speedKmh.roundToInt()} km/h • Pin ${member.batteryPercent}%",
                                fontSize = 12.sp,
                                color = Color(0xFFCBD5E1)
                            )
                        }
                    }
                }
            }
        }
    }
}
