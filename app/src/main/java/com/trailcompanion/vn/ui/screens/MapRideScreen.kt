package com.trailcompanion.vn.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.trailcompanion.vn.core.model.DynamicTrailMap
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.MotionSafetyState
import com.trailcompanion.vn.core.model.ObstacleType
import com.trailcompanion.vn.core.model.ObstacleVisibilityMode
import com.trailcompanion.vn.core.model.PlaceSearchResult
import com.trailcompanion.vn.core.model.RideProgressStats
import com.trailcompanion.vn.core.model.RoutePickTarget
import com.trailcompanion.vn.core.model.RoutePlannerState
import com.trailcompanion.vn.core.model.SystemHealthState
import com.trailcompanion.vn.core.util.GeoMath
import com.trailcompanion.vn.map.contract.MapEngineKind
import com.trailcompanion.vn.map.contract.RideMapRenderState
import com.trailcompanion.vn.map.maplibre.MapLibreEngineSlotView
import com.trailcompanion.vn.map.osmdroid.OsmDroidRideMapView
import com.trailcompanion.vn.ui.MainViewModel
import com.trailcompanion.vn.ui.components.DynamicRouteSelectorDialog
import com.trailcompanion.vn.ui.components.ElevationProfileCard
import com.trailcompanion.vn.ui.components.ImportMapSourceDialog
import com.trailcompanion.vn.ui.components.RoutePlannerDialog
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MapRideScreen(
    mapState: RideMapRenderState,
    rideProgress: RideProgressStats,
    safetyState: MotionSafetyState,
    healthState: SystemHealthState,
    isImportingFromDrive: Boolean,
    isEnrichingElevation: Boolean,
    savedDynamicMaps: List<DynamicTrailMap>,
    routeSelectorPromptToken: Int,
    routePlannerState: RoutePlannerState,
    onPickTrailFile: () -> Unit,
    onImportFromGoogleDriveLink: (String, () -> Unit) -> Unit,
    onOpenSavedDynamicMap: (DynamicTrailMap) -> Unit,
    onDeleteSavedDynamicMap: (String) -> Unit,
    onSelectDynamicRoute: (Int) -> Unit,
    onToggleShowAllRoutesOverview: (Boolean) -> Unit,
    onEnrichSelectedRouteElevation: () -> Unit,
    onSendActiveRouteToRoutePlanner: () -> Unit,
    onReloadSampleTrack: () -> Unit,
    onToggleTileStyle: () -> Unit,
    onSelectObstacleVisibilityMode: (ObstacleVisibilityMode) -> Unit,
    onSelectDynamicAlertRadius: (Int) -> Unit,
    onSwitchToOsmDroid: () -> Unit,
    onMapDraggedByUser: () -> Unit,
    onMapSingleTap: (GeoPoint3D) -> Unit,
    onRecenterLocation: () -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onRouteSearchQueryChange: (String) -> Unit,
    onRunRouteSearch: () -> Unit,
    onSelectRouteTarget: (RoutePickTarget, Int?) -> Unit,
    onSelectPlaceResult: (PlaceSearchResult) -> Unit,
    onUseMyLocationAsStart: () -> Unit,
    onAddIntermediateStop: () -> Unit,
    onRemoveIntermediateStop: (Int) -> Unit,
    onMoveIntermediateStop: (Int, Int) -> Unit,
    onSwapStartAndDestination: () -> Unit,
    onStartPickingOnMap: (RoutePickTarget, Int?) -> Unit,
    onCancelPickingOnMap: () -> Unit,
    onClearPlannedRoute: () -> Unit,
    onBuildPlannedRoute: (() -> Unit) -> Unit,
    onReportObstacle: (ObstacleType, String) -> Unit,
    onTriggerImmediateSos: () -> Unit
) {
    var showReportObstacleDialog by remember { mutableStateOf(false) }
    var showAlertVisibilityDialog by remember { mutableStateOf(false) }
    var showImportSourceDialog by remember { mutableStateOf(false) }
    var showRoutePlannerDialog by remember { mutableStateOf(false) }
    var showDynamicRouteSelectorDialog by remember { mutableStateOf(false) }
    var reopenPlannerAfterMapPick by remember { mutableStateOf(false) }
    var selectedObstacleType by remember { mutableStateOf(ObstacleType.LANDSLIDE_ROCK) }
    var customObstacleNote by remember { mutableStateOf("") }

    // Khi vừa nạp 1 file KMZ/KML/GPX có nhiều tuyến con, tự mở bảng chọn tuyến cho người dùng
    LaunchedEffect(routeSelectorPromptToken) {
        if (routeSelectorPromptToken > 0 && (mapState.activeDynamicMap?.routes?.size ?: 0) > 1) {
            showDynamicRouteSelectorDialog = true
        }
    }

    // Khi vừa chấm xong điểm trên bản đồ, tự động mở lại bảng lập lộ trình để thêm điểm giữa hoặc vẽ tuyến
    LaunchedEffect(routePlannerState.isPickingOnMap) {
        if (!routePlannerState.isPickingOnMap && reopenPlannerAfterMapPick) {
            reopenPlannerAfterMapPick = false
            showRoutePlannerDialog = true
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 1. Nền bản đồ (osmdroid 2D mặc định hoặc Khe cắm MapLibre 3D)
        when (mapState.engineKind) {
            MapEngineKind.OSMDROID_2D -> {
                OsmDroidRideMapView(
                    state = mapState,
                    onMapDraggedByUser = onMapDraggedByUser,
                    onMapSingleTap = onMapSingleTap,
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
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(enabled = mapState.activeDynamicMap != null) {
                            showDynamicRouteSelectorDialog = true
                        }
                ) {
                    val track = mapState.activeTrack
                    val dynMap = mapState.activeDynamicMap
                    val routeCountBadge = if (dynMap != null && dynMap.routes.size > 1) {
                        " (${mapState.selectedRouteIndex + 1}/${dynMap.routes.size})"
                    } else {
                        ""
                    }
                    Text(
                        text = track?.let { "[${it.format.badgeVn}$routeCountBadge] ${it.name}" }
                            ?: "Chưa mở bản đồ hoặc chưa lập lộ trình",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val alertSummaryText = when (mapState.obstacleVisibilityMode) {
                        ObstacleVisibilityMode.SHOW_ALL -> "${mapState.obstacles.size} cảnh báo"
                        ObstacleVisibilityMode.DYNAMIC_NEARBY ->
                            "Động ≤${GeoMath.formatShortRadius(mapState.dynamicAlertRadiusMeters)} (${mapState.obstacles.size}/${mapState.totalObstacleCount})"
                        ObstacleVisibilityMode.OFF ->
                            "Tắt cảnh báo (${mapState.totalObstacleCount})"
                    }
                    Text(
                        text = track?.let {
                            "Tổng ${GeoMath.formatDistance(it.totalDistanceMeters)} • " +
                                "Cao nhất ${it.maxAltitudeMeters.roundToInt()}m • " +
                                alertSummaryText
                        } ?: "Nạp từ Files / Google Drive hoặc bấm Tìm đường",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(onClick = { showRoutePlannerDialog = true }) {
                    Icon(
                        imageVector = Icons.Default.Directions,
                        contentDescription = "Tìm địa điểm & Lập lộ trình",
                        tint = Color(0xFF4ADE80)
                    )
                }
                IconButton(onClick = { showImportSourceDialog = true }) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = "Nạp bản đồ từ Files hoặc Google Drive",
                        tint = Color(0xFF38BDF8)
                    )
                }
            }

            // Băng hướng dẫn nổi bật khi đang ở chế độ chấm trực tiếp điểm trên bản đồ
            if (routePlannerState.isPickingOnMap) {
                Spacer(modifier = Modifier.height(6.dp))
                val targetName = when (routePlannerState.activeTarget) {
                    RoutePickTarget.START -> "Điểm bắt đầu (A)"
                    RoutePickTarget.DESTINATION -> "Điểm kết thúc (Đích)"
                    RoutePickTarget.INTERMEDIATE -> {
                        val idx = routePlannerState.activeIntermediateIndex
                        if (idx != null) "Điểm dừng giữa #${idx + 1}" else "Điểm dừng ở giữa"
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0284C7), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "👆 Chạm lên bản đồ để chọn: $targetName",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            reopenPlannerAfterMapPick = true
                            onCancelPickingOnMap()
                        }
                    ) {
                        Text("Hủy", color = Color(0xFFFDE047), fontWeight = FontWeight.ExtraBold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Hàng chip trạng thái nhanh: Chọn tuyến KMZ + Tìm đường + Lớp bản đồ + Cảnh báo + Pin & Sóng
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                mapState.activeDynamicMap?.let { dynMap ->
                    val multiRoute = dynMap.routes.size > 1
                    AssistChip(
                        onClick = { showDynamicRouteSelectorDialog = true },
                        label = {
                            Text(
                                text = if (multiRoute) {
                                    "Chọn tuyến (${mapState.selectedRouteIndex + 1}/${dynMap.routes.size})"
                                } else {
                                    "Tùy chọn tuyến"
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.AltRoute,
                                contentDescription = "Chọn route con trong bản đồ động",
                                tint = Color(0xFFD8B4FE)
                            )
                        },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = Color(0xFF581C87).copy(alpha = 0.94f)
                        )
                    )
                }
                val plannedCount = routePlannerState.allOrderedStops.size
                AssistChip(
                    onClick = { showRoutePlannerDialog = true },
                    label = {
                        Text(
                            text = if (plannedCount > 0) "Lộ trình ($plannedCount điểm)" else "Tìm đường",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Directions,
                            contentDescription = "Tìm địa điểm & Lập lộ trình",
                            tint = Color(0xFF4ADE80)
                        )
                    },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = Color(0xFF14532D).copy(alpha = 0.92f)
                    )
                )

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

                val alertChipLabel = when (mapState.obstacleVisibilityMode) {
                    ObstacleVisibilityMode.DYNAMIC_NEARBY ->
                        "Cảnh báo: Động ≤${GeoMath.formatShortRadius(mapState.dynamicAlertRadiusMeters)} (${mapState.obstacles.size}/${mapState.totalObstacleCount})"
                    ObstacleVisibilityMode.SHOW_ALL ->
                        "Cảnh báo: Bật (${mapState.obstacles.size})"
                    ObstacleVisibilityMode.OFF ->
                        "Cảnh báo: Tắt"
                }
                val alertChipIcon = when (mapState.obstacleVisibilityMode) {
                    ObstacleVisibilityMode.DYNAMIC_NEARBY -> Icons.Default.NearMe
                    ObstacleVisibilityMode.SHOW_ALL -> Icons.Default.NotificationsActive
                    ObstacleVisibilityMode.OFF -> Icons.Default.NotificationsOff
                }
                val alertChipTint = when (mapState.obstacleVisibilityMode) {
                    ObstacleVisibilityMode.DYNAMIC_NEARBY -> Color(0xFF38BDF8)
                    ObstacleVisibilityMode.SHOW_ALL -> Color(0xFFFB923C)
                    ObstacleVisibilityMode.OFF -> Color(0xFF94A3B8)
                }
                val alertChipBg = when (mapState.obstacleVisibilityMode) {
                    ObstacleVisibilityMode.DYNAMIC_NEARBY -> Color(0xFF0C4A6E).copy(alpha = 0.94f)
                    ObstacleVisibilityMode.SHOW_ALL -> Color(0xFF7C2D12).copy(alpha = 0.94f)
                    ObstacleVisibilityMode.OFF -> Color(0xFF1E293B).copy(alpha = 0.92f)
                }

                AssistChip(
                    onClick = { showAlertVisibilityDialog = true },
                    label = {
                        Text(
                            text = alertChipLabel,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = alertChipIcon,
                            contentDescription = "Chế độ cảnh báo trên đường",
                            tint = alertChipTint
                        )
                    },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = alertChipBg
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

        // 2b. Cụm nút Zoom In (+) / Zoom Out (-) bên trái (kết hợp zoom 2 ngón bằng tay)
        Surface(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 12.dp, bottom = 90.dp),
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF0F172A).copy(alpha = 0.92f),
            shadowElevation = 6.dp
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(onClick = onZoomIn) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Phóng to bản đồ",
                        tint = Color.White
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.width(30.dp),
                    color = Color(0xFF334155)
                )
                IconButton(onClick = onZoomOut) {
                    Icon(
                        imageVector = Icons.Default.Remove,
                        contentDescription = "Thu nhỏ bản đồ",
                        tint = Color.White
                    )
                }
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

    if (showAlertVisibilityDialog) {
        AlertDialog(
            onDismissRequest = { showAlertVisibilityDialog = false },
            title = {
                Text(
                    text = "Hiển thị cảnh báo trên đường",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Đang có ${mapState.totalObstacleCount} điểm cảnh báo trên cung đường. Chọn cách hiển thị phù hợp khi chạy xe:",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFCBD5E1)
                    )

                    ObstacleVisibilityMode.entries.forEach { mode ->
                        val isSelected = mapState.obstacleVisibilityMode == mode
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectObstacleVisibilityMode(mode) },
                            shape = RoundedCornerShape(12.dp),
                            border = if (isSelected) {
                                BorderStroke(1.5.dp, Color(0xFF38BDF8))
                            } else {
                                null
                            },
                            colors = CardDefaults.cardColors(
                                containerColor = if (isSelected) Color(0xFF1E3A5F) else Color(0xFF1E293B)
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { onSelectObstacleVisibilityMode(mode) }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = mode.titleVn,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = Color.White
                                    )
                                    Text(
                                        text = mode.descriptionVn,
                                        fontSize = 11.sp,
                                        color = Color(0xFF94A3B8)
                                    )
                                }
                            }
                        }
                    }

                    if (mapState.obstacleVisibilityMode == ObstacleVisibilityMode.DYNAMIC_NEARBY) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Khoảng cách tới gần để hiện cảnh báo:",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            color = Color(0xFF38BDF8)
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MainViewModel.ALLOWED_DYNAMIC_RADII_METERS.forEach { radiusMeters ->
                                val isRadiusSelected = mapState.dynamicAlertRadiusMeters == radiusMeters
                                Button(
                                    onClick = { onSelectDynamicAlertRadius(radiusMeters) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isRadiusSelected) Color(0xFF0284C7) else Color(0xFF334155)
                                    )
                                ) {
                                    Text(
                                        text = GeoMath.formatShortRadius(radiusMeters),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { showAlertVisibilityDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                ) {
                    Text("Xong", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showImportSourceDialog) {
        ImportMapSourceDialog(
            isImportingFromDrive = isImportingFromDrive,
            savedDynamicMaps = savedDynamicMaps,
            onDismiss = { showImportSourceDialog = false },
            onPickFromDeviceFiles = onPickTrailFile,
            onImportFromGoogleDriveLink = { rawLink ->
                onImportFromGoogleDriveLink(rawLink) {
                    showImportSourceDialog = false
                }
            },
            onOpenSavedDynamicMap = onOpenSavedDynamicMap,
            onDeleteSavedDynamicMap = onDeleteSavedDynamicMap,
            onReloadSampleTrack = onReloadSampleTrack
        )
    }

    if (showDynamicRouteSelectorDialog) {
        mapState.activeDynamicMap?.let { dynMap ->
            DynamicRouteSelectorDialog(
                dynamicMap = dynMap,
                selectedRouteIndex = mapState.selectedRouteIndex,
                showAllRoutesOverview = mapState.showAllMapRoutesOverview,
                isEnrichingElevation = isEnrichingElevation,
                onDismiss = { showDynamicRouteSelectorDialog = false },
                onSelectRoute = onSelectDynamicRoute,
                onToggleShowAllOverview = onToggleShowAllRoutesOverview,
                onEnrichSelectedElevation = onEnrichSelectedRouteElevation,
                onSendSelectedToRoutePlanner = {
                    onSendActiveRouteToRoutePlanner()
                    showRoutePlannerDialog = true
                }
            )
        }
    }

    if (showRoutePlannerDialog && !routePlannerState.isPickingOnMap) {
        RoutePlannerDialog(
            state = routePlannerState,
            onDismiss = { showRoutePlannerDialog = false },
            onSearchQueryChange = onRouteSearchQueryChange,
            onRunSearch = onRunRouteSearch,
            onSelectTarget = onSelectRouteTarget,
            onSelectSearchResult = onSelectPlaceResult,
            onUseMyLocationAsStart = onUseMyLocationAsStart,
            onAddIntermediateStopClick = onAddIntermediateStop,
            onRemoveIntermediateStop = onRemoveIntermediateStop,
            onMoveIntermediateStop = onMoveIntermediateStop,
            onSwapStartAndDestination = onSwapStartAndDestination,
            onPickOnMapForTarget = { target, idx ->
                reopenPlannerAfterMapPick = true
                showRoutePlannerDialog = false
                onStartPickingOnMap(target, idx)
            },
            onClearAllStops = onClearPlannedRoute,
            onBuildRoute = {
                onBuildPlannedRoute {
                    showRoutePlannerDialog = false
                }
            }
        )
    }
}
