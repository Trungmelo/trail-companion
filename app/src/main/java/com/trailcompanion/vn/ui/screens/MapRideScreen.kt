package com.trailcompanion.vn.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trailcompanion.vn.core.model.MotionSafetyState
import com.trailcompanion.vn.core.model.ObstacleType
import com.trailcompanion.vn.core.model.RideProgressStats
import com.trailcompanion.vn.core.model.SystemHealthState
import com.trailcompanion.vn.core.util.GeoMath
import com.trailcompanion.vn.map.contract.MapEngineKind
import com.trailcompanion.vn.map.contract.RideMapRenderState
import com.trailcompanion.vn.map.maplibre.MapLibreEngineSlotView
import com.trailcompanion.vn.map.osmdroid.OsmDroidRideMapView
import com.trailcompanion.vn.ui.components.ElevationProfileCard
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MapRideScreen(
    mapState: RideMapRenderState,
    rideProgress: RideProgressStats,
    safetyState: MotionSafetyState,
    healthState: SystemHealthState,
    onPickTrailFile: () -> Unit,
    onReloadSampleTrack: () -> Unit,
    onToggleTileStyle: () -> Unit,
    onSwitchToOsmDroid: () -> Unit,
    onMapDraggedByUser: () -> Unit,
    onRecenterLocation: () -> Unit,
    onReportObstacle: (ObstacleType, String) -> Unit,
    onTriggerImmediateSos: () -> Unit
) {
    var showReportObstacleDialog by remember { mutableStateOf(false) }
    var selectedObstacleType by remember { mutableStateOf(ObstacleType.LANDSLIDE_ROCK) }
    var customObstacleNote by remember { mutableStateOf("") }

    Box(modifier = Modifier.fillMaxSize()) {
        // 1. Nền bản đồ (osmdroid 2D mặc định hoặc Khe cắm MapLibre 3D)
        when (mapState.engineKind) {
            MapEngineKind.OSMDROID_2D -> {
                OsmDroidRideMapView(
                    state = mapState,
                    onMapDraggedByUser = onMapDraggedByUser,
                    modifier = Modifier.fillMaxSize()
                )
            }
            MapEngineKind.MAPLIBRE_3D_SLOT -> {
                MapLibreEngineSlotView(
                    state = mapState,
                    onSwitchBackToOsmDroid = onSwitchToOsmDroid,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // 2. Thanh thông tin cung đường phía trên (Mở GPX/KML/KMZ + Trạng thái Pin/Sóng/Độ rung)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0F172A).copy(alpha = 0.92f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    val track = mapState.activeTrack
                    Text(
                        text = track?.let { "[${it.format.name}] ${it.name}" }
                            ?: "Chưa mở file GPX / KML / KMZ",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = track?.let {
                            "Tổng ${GeoMath.formatDistance(it.totalDistanceMeters)} • " +
                                "Cao nhất ${it.maxAltitudeMeters.roundToInt()}m • " +
                                "${mapState.obstacles.size} cảnh báo"
                        } ?: "Bấm biểu tượng thư mục để nạp cung đường",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(onClick = onPickTrailFile) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = "Mở file GPX/KML/KMZ",
                        tint = Color(0xFF38BDF8)
                    )
                }
                IconButton(onClick = onReloadSampleTrack) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Nạp lại cung mẫu Đà Lạt",
                        tint = Color(0xFFCBD5E1)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Hàng chip trạng thái nhanh: Lớp bản đồ + Độ rung xe + Pin & Cột sóng
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AssistChip(
                    onClick = onToggleTileStyle,
                    label = {
                        Text(
                            text = mapState.tileStyle.labelVn,
                            fontSize = 11.sp,
                            color = Color.White
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Layers,
                            contentDescription = null,
                            tint = Color(0xFF38BDF8)
                        )
                    },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = Color(0xFF1E293B).copy(alpha = 0.92f)
                    )
                )

                AssistChip(
                    onClick = {},
                    label = {
                        Text(
                            text = "${safetyState.vibrationLevel.labelVn} • Pin ${healthState.batteryPercent}% • Sóng ${healthState.cellularSignalLevel}/4",
                            fontSize = 11.sp,
                            color = Color(0xFFFDE047),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = Color(0xFF1E293B).copy(alpha = 0.92f)
                    )
                )
            }
        }

        // 3. Cụm nút nổi bên phải: SOS Khẩn cấp, Báo chướng ngại vật, Về tâm GPS
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp, bottom = 90.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.End
        ) {
            SmallFloatingActionButton(
                onClick = onTriggerImmediateSos,
                containerColor = Color(0xFFDC2626),
                contentColor = Color.White
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Call, contentDescription = "Gọi SOS")
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("SOS", fontWeight = FontWeight.ExtraBold)
                }
            }

            FloatingActionButton(
                onClick = { showReportObstacleDialog = true },
                containerColor = Color(0xFFF97316),
                contentColor = Color.White
            ) {
                Icon(Icons.Default.Warning, contentDescription = "Báo chướng ngại vật")
            }

            FloatingActionButton(
                onClick = onRecenterLocation,
                containerColor = Color(0xFF0284C7),
                contentColor = Color.White
            ) {
                Icon(Icons.Default.MyLocation, contentDescription = "Về vị trí của tôi")
            }
        }

        // 4. Bảng tiến độ quãng đường + biểu đồ phân màu cao độ đơn giản ở cạnh dưới
        ElevationProfileCard(
            track = mapState.activeTrack,
            progress = rideProgress,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }

    if (showReportObstacleDialog) {
        val selectableTypes = listOf(
            ObstacleType.LANDSLIDE_ROCK,
            ObstacleType.POTHOLE_BAD_ROAD,
            ObstacleType.FLOOD_STREAM,
            ObstacleType.TREE_CONSTRUCTION,
            ObstacleType.SHARP_TURN
        )
        AlertDialog(
            onDismissRequest = { showReportObstacleDialog = false },
            title = {
                Text(
                    text = "Báo chướng ngại vật trên đường",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column {
                    Text(
                        text = "Chọn loại chướng ngại vật tại vị trí hiện tại để ghim lên bản đồ và báo ngay cho cả phòng:",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        selectableTypes.forEach { type ->
                            val isSelected = selectedObstacleType == type
                            Button(
                                onClick = { selectedObstacleType = type },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isSelected) Color(0xFFF97316) else Color(0xFF334155)
                                )
                            ) {
                                Text(type.titleVn, fontSize = 12.sp, color = Color.White)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = customObstacleNote,
                        onValueChange = { customObstacleNote = it },
                        label = { Text("Ghi chú ngắn (tùy chọn)") },
                        placeholder = { Text("VD: Cây đổ chắn nửa làn bên phải") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onReportObstacle(selectedObstacleType, customObstacleNote)
                        customObstacleNote = ""
                        showReportObstacleDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF97316))
                ) {
                    Text("Ghim & Báo cho đoàn", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showReportObstacleDialog = false }) {
                    Text("Đóng")
                }
            }
        )
    }
}
