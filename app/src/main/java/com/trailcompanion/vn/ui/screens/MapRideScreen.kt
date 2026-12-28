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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Straight
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.TurnSharpLeft
import androidx.compose.material.icons.filled.TurnSharpRight
import androidx.compose.material.icons.filled.TurnSlightLeft
import androidx.compose.material.icons.filled.TurnSlightRight
import androidx.compose.material.icons.filled.UTurnLeft
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trailcompanion.vn.core.model.DynamicTrailMap
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.HudWidgetId
import com.trailcompanion.vn.core.model.ManeuverDirection
import com.trailcompanion.vn.core.model.MapHudConfig
import com.trailcompanion.vn.core.model.MotionSafetyState
import com.trailcompanion.vn.core.model.ObstacleType
import com.trailcompanion.vn.core.model.ObstacleVisibilityMode
import com.trailcompanion.vn.core.model.OfflineCacheStatus
import com.trailcompanion.vn.core.model.PlaceSearchResult
import com.trailcompanion.vn.core.model.RideProgressStats
import com.trailcompanion.vn.core.model.RoutePickTarget
import com.trailcompanion.vn.core.model.RoutePlannerState
import com.trailcompanion.vn.core.model.SystemHealthState
import com.trailcompanion.vn.core.model.TripNavigationHint
import com.trailcompanion.vn.core.util.GeoMath
import com.trailcompanion.vn.map.contract.MapEngineKind
import com.trailcompanion.vn.map.contract.RideMapRenderState
import com.trailcompanion.vn.map.maplibre.MapLibreEngineSlotView
import com.trailcompanion.vn.map.osmdroid.OfflineTileDownloader
import com.trailcompanion.vn.map.osmdroid.OsmDroidRideMapView
import com.trailcompanion.vn.ui.MainViewModel
import com.trailcompanion.vn.ui.components.DynamicRouteSelectorDialog
import com.trailcompanion.vn.ui.components.ElevationProfileCard
import com.trailcompanion.vn.ui.components.HudWindowManagerDialog
import com.trailcompanion.vn.ui.components.ImportMapSourceDialog
import com.trailcompanion.vn.ui.components.MapHudFloatingCanvas
import com.trailcompanion.vn.ui.components.OfflineMapDownloadDialog
import com.trailcompanion.vn.ui.components.RoutePlannerDialog
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MapRideScreen(
    mapState: RideMapRenderState,
    rideProgress: RideProgressStats,
    safetyState: MotionSafetyState,
    healthState: SystemHealthState,
    hudConfig: MapHudConfig,
    isBottomPanelExpanded: Boolean,
    isLandscapeMode: Boolean,
    offlineCacheStatus: OfflineCacheStatus,
    isImportingFromDrive: Boolean,
    isEnrichingElevation: Boolean,
    savedDynamicMaps: List<DynamicTrailMap>,
    routeSelectorPromptToken: Int,
    routePlannerState: RoutePlannerState,
    onBottomPanelExpandedChange: (Boolean) -> Unit,
    onToggleLandscapeMode: () -> Unit,
    onRefreshOfflineCacheSize: () -> Unit,
    onDownloadOfflineMapArea: (OfflineTileDownloader.OfflineAreaBounds, Boolean) -> Unit,
    onCancelOfflineMapDownload: () -> Unit,
    onClearOfflineMapCache: () -> Unit,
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
    onToggleHudEditMode: (Boolean) -> Unit,
    onToggleShowTopHeaderBar: (Boolean) -> Unit,
    onToggleHudWidgetVisible: (HudWidgetId, Boolean) -> Unit,
    onMoveHudWidget: (HudWidgetId, Float, Float) -> Unit,
    onScaleHudWidget: (HudWidgetId, Float) -> Unit,
    onSetSpeedLimitKmh: (Int) -> Unit,
    onCycleSpeedLimitPreset: () -> Unit,
    onToggleSpeedAlertSound: (Boolean) -> Unit,
    onResetHudDefault: () -> Unit,
    onSwitchToOsmDroid: () -> Unit,
    onMapDraggedByUser: () -> Unit,
    onMapSingleTap: (GeoPoint3D) -> Unit,
    onRecenterLocation: () -> Unit,
    onStartTripNavigation: () -> Unit,
    onStopTripNavigation: () -> Unit,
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
    onBuildOfflineStraightLineRoute: (() -> Unit) -> Unit,
    onReportObstacle: (ObstacleType, String) -> Unit,
    onTriggerImmediateSos: () -> Unit
) {
    var showReportObstacleDialog by remember { mutableStateOf(false) }
    var showAlertVisibilityDialog by remember { mutableStateOf(false) }
    var showImportSourceDialog by remember { mutableStateOf(false) }
    var showRoutePlannerDialog by remember { mutableStateOf(false) }
    var showDynamicRouteSelectorDialog by remember { mutableStateOf(false) }
    var showHudWindowManagerDialog by remember { mutableStateOf(false) }
    var showBurgerMenuDialog by remember { mutableStateOf(false) }
    var showOfflineMapDialog by remember { mutableStateOf(false) }
    var reopenPlannerAfterMapPick by remember { mutableStateOf(false) }
    var selectedObstacleType by remember { mutableStateOf(ObstacleType.LANDSLIDE_ROCK) }
    var customObstacleNote by remember { mutableStateOf("") }

    // Giữ màn hình luôn sáng khi đang ở chế độ dẫn đường Trip giống Google Maps
    val hostView = LocalView.current
    DisposableEffect(hostView, mapState.isTripNavigationActive) {
        val prevKeepScreenOn = hostView.keepScreenOn
        if (mapState.isTripNavigationActive) {
            hostView.keepScreenOn = true
        }
        onDispose {
            hostView.keepScreenOn = prevKeepScreenOn
        }
    }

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

        // 2. Lớp các ô HUD di động (có thể bật/tắt, kéo vị trí, phóng to/thu nhỏ + Ô tốc độ VN)
        MapHudFloatingCanvas(
            hudConfig = hudConfig,
            mapState = mapState,
            rideProgress = rideProgress,
            safetyState = safetyState,
            healthState = healthState,
            routePlannerState = routePlannerState,
            onMoveWidget = onMoveHudWidget,
            onScaleWidget = onScaleHudWidget,
            onOpenRouteSelector = { showDynamicRouteSelectorDialog = true },
            onOpenRoutePlanner = { showRoutePlannerDialog = true },
            onToggleTileStyle = onToggleTileStyle,
            onOpenAlertVisibilityDialog = { showAlertVisibilityDialog = true },
            onCycleSpeedLimit = onCycleSpeedLimitPreset,
            onOpenHudWindowManager = { showHudWindowManagerDialog = true },
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = when {
                        mapState.isTripNavigationActive -> 92.dp
                        hudConfig.showTopHeaderBar -> 64.dp
                        else -> 12.dp
                    },
                    bottom = if (isBottomPanelExpanded) 170.dp else 72.dp
                )
        )

        // 3. Phần đầu màn hình gọn thoáng (BUG-001):
        // - Khi đang Trip: Banner dẫn đường kiểu Google Maps Trip.
        // - Khi bật Header: Thanh tiêu đề gọn kèm nút Burger Menu (☰ 48dp).
        // - Khi ẩn Header: Chỉ hiện đúng nút Burger Menu (☰ 48dp) (+ chip Offline nhỏ nếu mất mạng).
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            if (mapState.isTripNavigationActive) {
                GoogleMapsStyleTripBanner(
                    hint = rideProgress.tripNavigationHint,
                    headingDegrees = mapState.headingDegrees,
                    trackName = mapState.activeTrack?.name,
                    isEditHudMode = hudConfig.isEditLayoutMode,
                    onOpenMenu = { showBurgerMenuDialog = true },
                    onStopTrip = onStopTripNavigation
                )
            } else if (hudConfig.showTopHeaderBar) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0F172A).copy(alpha = 0.92f), RoundedCornerShape(14.dp))
                        .padding(start = 2.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Nút Burger Menu (48dp chuẩn găng tay) gom toàn bộ tính năng phụ
                    IconButton(
                        onClick = { showBurgerMenuDialog = true },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Menu,
                            contentDescription = "Mở Menu bản đồ",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }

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
                            text = track?.let {
                                val prefix = if (it.isStraightLineFallback) "✈ " else "[${it.format.badgeVn}$routeCountBadge] "
                                "$prefix${it.name}"
                            } ?: "Chưa mở bản đồ hoặc chưa lập lộ trình",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val peakText = if (track != null && track.hasElevationData) {
                            " • Đỉnh ${track.maxAltitudeMeters.roundToInt()}m"
                        } else {
                            ""
                        }
                        Text(
                            text = track?.let {
                                "${GeoMath.formatDistance(it.totalDistanceMeters)}$peakText"
                            } ?: "Bấm ☰ để nạp bản đồ hoặc tìm đường",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    IconButton(
                        onClick = { showRoutePlannerDialog = true },
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Directions,
                            contentDescription = "Tìm địa điểm & Lập lộ trình",
                            tint = Color(0xFF4ADE80),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    IconButton(
                        onClick = { showImportSourceDialog = true },
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = "Nạp bản đồ từ Files hoặc Google Drive",
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            } else {
                // Header đang ẩn -> chỉ hiện nút Burger Menu (☰ 48dp) góc trên trái
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        modifier = Modifier
                            .size(48.dp)
                            .clickable { showBurgerMenuDialog = true },
                        shape = CircleShape,
                        color = Color(0xFF0F172A).copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, Color(0xFF334155)),
                        shadowElevation = 5.dp
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Menu,
                                contentDescription = "Mở Menu bản đồ",
                                tint = Color.White,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }

            // BUG-005 & BUG-006: Chip nhỏ gọn báo trạng thái Offline (không che bản đồ), bấm mở tải bản đồ Offline
            if (!healthState.hasNetworkConnection) {
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    modifier = Modifier.clickable {
                        onRefreshOfflineCacheSize()
                        showOfflineMapDialog = true
                    },
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF7C2D12).copy(alpha = 0.94f),
                    border = BorderStroke(1.dp, Color(0xFFFB923C))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudOff,
                            contentDescription = null,
                            tint = Color(0xFFFDE047),
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Offline • Chỉ hiện vùng đã tải (bấm xem)",
                            color = Color(0xFFFDE047),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Băng hướng dẫn khi đang chỉnh bố cục HUD trực tiếp trên bản đồ
            if (hudConfig.isEditLayoutMode) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0369A1).copy(alpha = 0.95f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "✋ Kéo để di chuyển ô, kéo góc ↘ để chỉnh cỡ",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onResetHudDefault) {
                        Text("Reset", color = Color(0xFFFDE047), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    TextButton(onClick = { onToggleHudEditMode(false) }) {
                        Text("Xong", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }

            // Băng hướng dẫn khi đang ở chế độ chấm trực tiếp điểm trên bản đồ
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
                        .background(Color(0xFF0284C7), RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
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
        }

        // 4. Cụm điều khiển gọn gàng neo ngay phía trên thanh hành trình dưới cùng (BUG-001):
        // - Toàn bộ cụm Zoom +/- (48dp), Về vị trí, Báo cảnh báo, SOS (tách khoảng cách an toàn) & nút Bắt đầu/Kết thúc
        //   đều neo theo Column BottomCenter để KHÔNG BAO GIỜ bị thanh dưới che dù mở hay thu gọn!
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                // Cột trái dưới: Nút "Về giữa" khi đang Trip và người dùng kéo tay xem chỗ khác
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.Start
                ) {
                    if (mapState.isTripNavigationActive && !mapState.followMyLocation) {
                        Surface(
                            modifier = Modifier.clickable(onClick = onRecenterLocation),
                            shape = RoundedCornerShape(24.dp),
                            color = Color.White,
                            border = BorderStroke(1.5.dp, Color(0xFF0284C7)),
                            shadowElevation = 6.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MyLocation,
                                    contentDescription = "Về giữa theo hướng đi",
                                    tint = Color(0xFF0284C7),
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Về giữa",
                                    color = Color(0xFF0F172A),
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }

                // Cột phải dưới (BUG-001): SOS tách riêng phía trên + Cụm Zoom +/- (48dp) + Về tâm + Báo cảnh báo + Nút Bắt đầu/Kết thúc
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    // Nút SOS nhỏ gọn tách xa cụm Zoom một khoảng an toàn tránh bấm nhầm
                    Surface(
                        modifier = Modifier
                            .size(44.dp)
                            .clickable(onClick = onTriggerImmediateSos),
                        shape = CircleShape,
                        color = Color(0xFFDC2626),
                        border = BorderStroke(1.4.dp, Color.White.copy(alpha = 0.8f)),
                        shadowElevation = 5.dp
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Default.Call,
                                contentDescription = "Gọi SOS khẩn cấp",
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "SOS",
                                color = Color.White,
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Black,
                                lineHeight = 9.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Hàng Zoom +/- & Báo chướng ngại vật + Về vị trí (vùng chạm 48dp chuẩn găng tay)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF0F172A).copy(alpha = 0.92f),
                            border = BorderStroke(1.dp, Color(0xFF334155)),
                            shadowElevation = 4.dp
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                IconButton(
                                    onClick = onZoomIn,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = "Phóng to bản đồ",
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                HorizontalDivider(
                                    modifier = Modifier.width(28.dp),
                                    color = Color(0xFF334155)
                                )
                                IconButton(
                                    onClick = onZoomOut,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Remove,
                                        contentDescription = "Thu nhỏ bản đồ",
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }

                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            SmallFloatingActionButton(
                                onClick = { showReportObstacleDialog = true },
                                containerColor = Color(0xFFF97316),
                                contentColor = Color.White,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = "Báo chướng ngại vật",
                                    modifier = Modifier.size(22.dp)
                                )
                            }

                            SmallFloatingActionButton(
                                onClick = onRecenterLocation,
                                containerColor = if (mapState.isTripNavigationActive && mapState.followMyLocation) {
                                    Color(0xFF16A34A)
                                } else {
                                    Color(0xFF0284C7)
                                },
                                contentColor = Color.White,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MyLocation,
                                    contentDescription = "Về vị trí của tôi",
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }

                    // Nút "Bắt đầu" màu xanh lá nổi bật (hoặc "Kết thúc" màu đỏ khi đang dẫn đường Trip)
                    if (!mapState.isTripNavigationActive) {
                        Button(
                            onClick = onStartTripNavigation,
                            shape = RoundedCornerShape(26.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF16A34A),
                                contentColor = Color.White
                            ),
                            elevation = ButtonDefaults.buttonElevation(defaultElevation = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Navigation,
                                contentDescription = "Bắt đầu dẫn đường",
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Bắt đầu",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 15.sp
                            )
                        }
                    } else {
                        Button(
                            onClick = onStopTripNavigation,
                            shape = RoundedCornerShape(26.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFDC2626),
                                contentColor = Color.White
                            ),
                            elevation = ButtonDefaults.buttonElevation(defaultElevation = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Kết thúc chuyến đi",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Kết thúc",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }

            // Thanh bar thông báo khoảng cách / vị trí / độ cao / tốc độ có thể kéo lên vuốt xuống (nhớ trạng thái qua tab)
            ElevationProfileCard(
                track = mapState.activeTrack,
                progress = rideProgress,
                isExpanded = isBottomPanelExpanded,
                onExpandedChange = onBottomPanelExpandedChange,
                isTripNavigationActive = mapState.isTripNavigationActive
            )
        }
    }

    // Burger Menu (☰) gom toàn bộ chức năng phụ để màn hình bản đồ luôn thoáng tối đa (BUG-001 & SUG-001 & SUG-002)
    if (showBurgerMenuDialog) {
        val tileLabel = if (mapState.tileStyle.name.contains("TOPO")) "Địa hình Topo" else "Đường phố"
        val alertLabel = when (mapState.obstacleVisibilityMode) {
            ObstacleVisibilityMode.DYNAMIC_NEARBY -> "Động ≤${GeoMath.formatShortRadius(mapState.dynamicAlertRadiusMeters)}"
            ObstacleVisibilityMode.SHOW_ALL -> "Hiện tất cả (${mapState.obstacles.size})"
            ObstacleVisibilityMode.OFF -> "Đang tắt"
        }
        AlertDialog(
            onDismissRequest = { showBurgerMenuDialog = false },
            title = {
                Text(
                    text = "Menu Bản đồ & Công cụ",
                    fontWeight = FontWeight.ExtraBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BurgerMenuRow(
                        icon = Icons.Default.Directions,
                        iconTint = Color(0xFF4ADE80),
                        title = "Tìm địa điểm & Lập lộ trình",
                        subtitle = "Điểm đầu – Điểm giữa – Điểm cuối",
                        onClick = {
                            showBurgerMenuDialog = false
                            showRoutePlannerDialog = true
                        }
                    )
                    BurgerMenuRow(
                        icon = Icons.Default.FolderOpen,
                        iconTint = Color(0xFF38BDF8),
                        title = "Nạp bản đồ (Files / Google Drive / Thư viện)",
                        subtitle = "Mở file GPX, KML, KMZ hoặc cung đã lưu",
                        onClick = {
                            showBurgerMenuDialog = false
                            showImportSourceDialog = true
                        }
                    )
                    if (mapState.activeDynamicMap != null) {
                        BurgerMenuRow(
                            icon = Icons.AutoMirrored.Filled.AltRoute,
                            iconTint = Color(0xFFD8B4FE),
                            title = "Chọn tuyến con & Nạp cao độ",
                            subtitle = "${mapState.activeDynamicMap.routes.size} tuyến trong gói đang mở",
                            onClick = {
                                showBurgerMenuDialog = false
                                showDynamicRouteSelectorDialog = true
                            }
                        )
                    }
                    BurgerMenuRow(
                        icon = Icons.Default.CloudDownload,
                        iconTint = Color(0xFF22D3EE),
                        title = "Tải bản đồ Offline",
                        subtitle = "Lưu sẵn vùng/tuyến để xem khi mất sóng (${String.format("%.1f", offlineCacheStatus.cacheSizeMb)} MB)",
                        onClick = {
                            showBurgerMenuDialog = false
                            onRefreshOfflineCacheSize()
                            showOfflineMapDialog = true
                        }
                    )
                    BurgerMenuRow(
                        icon = Icons.Default.Layers,
                        iconTint = Color(0xFF60A5FA),
                        title = "Đổi lớp bản đồ",
                        subtitle = "Đang dùng: $tileLabel",
                        onClick = {
                            onToggleTileStyle()
                            showBurgerMenuDialog = false
                        }
                    )
                    BurgerMenuRow(
                        icon = Icons.Default.NotificationsActive,
                        iconTint = Color(0xFFFB923C),
                        title = "Hiển thị cảnh báo trên đường",
                        subtitle = alertLabel,
                        onClick = {
                            showBurgerMenuDialog = false
                            showAlertVisibilityDialog = true
                        }
                    )
                    BurgerMenuRow(
                        icon = Icons.Default.ScreenRotation,
                        iconTint = Color(0xFFA78BFA),
                        title = if (isLandscapeMode) "Chuyển về màn hình Dọc" else "Xoay màn hình Ngang (Landscape)",
                        subtitle = "Chuyển nhanh ngang/dọc theo ý muốn (không tự xoay khi nghiêng xe)",
                        onClick = {
                            onToggleLandscapeMode()
                            showBurgerMenuDialog = false
                        }
                    )
                    BurgerMenuRow(
                        icon = if (hudConfig.showTopHeaderBar) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        iconTint = Color(0xFFFACC15),
                        title = if (hudConfig.showTopHeaderBar) "Ẩn thanh tiêu đề phía trên" else "Hiện thanh tiêu đề phía trên",
                        subtitle = "Tăng thêm không gian nhìn bản đồ",
                        onClick = {
                            onToggleShowTopHeaderBar(!hudConfig.showTopHeaderBar)
                            showBurgerMenuDialog = false
                        }
                    )
                    BurgerMenuRow(
                        icon = Icons.Default.Tune,
                        iconTint = Color(0xFFFDE047),
                        title = "Tùy biến HUD & Báo động tốc độ VN",
                        subtitle = "Ẩn/hiện, chỉnh cỡ ô tốc độ (${hudConfig.speedLimitKmh} km/h) & kéo bố cục",
                        onClick = {
                            showBurgerMenuDialog = false
                            showHudWindowManagerDialog = true
                        }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showBurgerMenuDialog = false }) {
                    Text("Đóng")
                }
            }
        )
    }

    if (showOfflineMapDialog) {
        OfflineMapDownloadDialog(
            activeTrack = mapState.activeTrack,
            myLocation = mapState.myLocation,
            hasNetworkConnection = healthState.hasNetworkConnection,
            status = offlineCacheStatus,
            onDismiss = { showOfflineMapDialog = false },
            onDownloadArea = onDownloadOfflineMapArea,
            onCancelDownload = onCancelOfflineMapDownload,
            onClearCache = onClearOfflineMapCache
        )
    }

    if (showHudWindowManagerDialog) {
        HudWindowManagerDialog(
            hudConfig = hudConfig,
            onDismiss = { showHudWindowManagerDialog = false },
            onToggleEditLayoutMode = onToggleHudEditMode,
            onToggleShowTopHeaderBar = onToggleShowTopHeaderBar,
            onToggleWidgetVisible = onToggleHudWidgetVisible,
            onScaleWidget = onScaleHudWidget,
            onSetSpeedLimitKmh = onSetSpeedLimitKmh,
            onToggleSpeedAlertSound = onToggleSpeedAlertSound,
            onResetDefault = onResetHudDefault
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
            },
            onBuildOfflineStraightLineRoute = {
                onBuildOfflineStraightLineRoute {
                    showRoutePlannerDialog = false
                }
            }
        )
    }
}

@Composable
private fun BurgerMenuRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF1E293B)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = subtitle,
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Thẻ chỉ dẫn hành trình phía trên cùng kiểu Google Maps Trip:
 * - Nền xanh lá đậm (hoặc đỏ đậm khi lệch tuyến), mũi tên hướng rẽ lớn, khoảng cách tới khúc rẽ & góc la bàn.
 */
@Composable
private fun GoogleMapsStyleTripBanner(
    hint: TripNavigationHint?,
    headingDegrees: Float,
    trackName: String?,
    isEditHudMode: Boolean,
    onOpenMenu: () -> Unit,
    onStopTrip: () -> Unit
) {
    val direction = hint?.direction ?: ManeuverDirection.STRAIGHT
    val isOffRoute = direction == ManeuverDirection.OFF_ROUTE
    val bannerColor = if (isOffRoute) Color(0xFF991B1B) else Color(0xFF065F46)
    val accentColor = if (isOffRoute) Color(0xFFFDE047) else Color(0xFF6EE7B7)

    val maneuverIcon: ImageVector = when (direction) {
        ManeuverDirection.STRAIGHT -> Icons.Default.Straight
        ManeuverDirection.SLIGHT_LEFT -> Icons.Default.TurnSlightLeft
        ManeuverDirection.TURN_LEFT -> Icons.Default.TurnLeft
        ManeuverDirection.SHARP_LEFT -> Icons.Default.TurnSharpLeft
        ManeuverDirection.SLIGHT_RIGHT -> Icons.Default.TurnSlightRight
        ManeuverDirection.TURN_RIGHT -> Icons.Default.TurnRight
        ManeuverDirection.SHARP_RIGHT -> Icons.Default.TurnSharpRight
        ManeuverDirection.ARRIVE -> Icons.Default.Flag
        ManeuverDirection.OFF_ROUTE -> Icons.Default.UTurnLeft
    }

    val distanceHeadline = hint?.takeIf { it.distanceToManeuverMeters > 0.5 }?.let {
        GeoMath.formatDistance(it.distanceToManeuverMeters)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = bannerColor.copy(alpha = 0.96f),
        border = BorderStroke(1.2.dp, accentColor.copy(alpha = 0.55f)),
        shadowElevation = 8.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Hộp mũi tên hướng rẽ lớn kiểu Google Maps
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(Color.Black.copy(alpha = 0.24f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = maneuverIcon,
                    contentDescription = direction.labelVn,
                    tint = Color.White,
                    modifier = Modifier.size(34.dp)
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (distanceHeadline != null) {
                        Text(
                            text = distanceHeadline,
                            color = Color.White,
                            fontWeight = FontWeight.Black,
                            fontSize = 19.sp
                        )
                    }
                    Text(
                        text = hint?.primaryInstructionVn ?: "Đang dẫn đường",
                        color = if (distanceHeadline != null) accentColor else Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = if (distanceHeadline != null) 14.sp else 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                val subLine = hint?.secondaryDetailVn?.takeIf { it.isNotBlank() }
                    ?: trackName?.let { "Đang chạy theo $it" }
                    ?: "Bản đồ tự xoay theo hướng di chuyển"
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Explore,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "${headingDegrees.roundToInt()}° (${compassCardinalVn(headingDegrees)}) • $subLine",
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            IconButton(
                onClick = onOpenMenu,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Menu,
                    contentDescription = "Mở Menu bản đồ",
                    tint = if (isEditHudMode) Color(0xFF38BDF8) else Color(0xFFFACC15),
                    modifier = Modifier.size(22.dp)
                )
            }
            IconButton(
                onClick = onStopTrip,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Thoát chế độ dẫn đường",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

private fun compassCardinalVn(degrees: Float): String {
    val norm = GeoMath.normalizeDegrees(degrees)
    return when {
        norm < 22.5f || norm >= 337.5f -> "Bắc"
        norm < 67.5f -> "Đông Bắc"
        norm < 112.5f -> "Đông"
        norm < 157.5f -> "Đông Nam"
        norm < 202.5f -> "Nam"
        norm < 247.5f -> "Tây Nam"
        norm < 292.5f -> "Tây"
        else -> "Tây Bắc"
    }
}
