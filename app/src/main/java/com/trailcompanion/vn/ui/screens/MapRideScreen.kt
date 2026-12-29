package com.trailcompanion.vn.ui.screens

import android.content.res.Configuration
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material.icons.filled.KeyboardArrowUp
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.trailcompanion.vn.core.model.AutoRerouteUiState
import com.trailcompanion.vn.core.model.DynamicTrailMap
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.HudWidgetId
import com.trailcompanion.vn.core.model.ManeuverDirection
import com.trailcompanion.vn.core.model.MapHudConfig
import com.trailcompanion.vn.core.model.MapVisibleBounds
import com.trailcompanion.vn.core.model.MotionSafetyState
import com.trailcompanion.vn.core.model.NarrowRoadAlert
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
    isBottomNavVisible: Boolean,
    isLandscapeMode: Boolean,
    visibleMapBounds: MapVisibleBounds?,
    offlineCacheStatus: OfflineCacheStatus,
    isImportingFromDrive: Boolean,
    isEnrichingElevation: Boolean,
    savedDynamicMaps: List<DynamicTrailMap>,
    routeSelectorPromptToken: Int,
    routePlannerState: RoutePlannerState,
    autoRerouteUiState: AutoRerouteUiState = AutoRerouteUiState(),
    onDismissNarrowRoadAlert: () -> Unit = {},
    onRequestUTurnToEasiestPoint: () -> Unit = {},
    onCancelUTurnGuidance: () -> Unit = {},
    onBottomPanelExpandedChange: (Boolean) -> Unit,
    onBottomNavVisibleChange: (Boolean) -> Unit,
    onToggleLandscapeMode: () -> Unit,
    onVisibleMapBoundsChanged: (MapVisibleBounds) -> Unit,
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
    onToggleAutoSpeedLimit: (Boolean) -> Unit,
    onSetMapButtonScale: (Float) -> Unit,
    onSetMapButtonOpacity: (Float) -> Unit,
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
    onToggleHeadingLock: () -> Unit,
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
    val configuration = LocalConfiguration.current
    val context = LocalContext.current
    val isLandscapeNow = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE || isLandscapeMode

    // BUG-021: Tự động cân bằng kích thước nút trên màn hình độ phân giải/DPI thấp (như 720x1600)
    // kết hợp với thanh trượt chỉnh cỡ & độ trong suốt người dùng chọn trong Cửa sổ HUD.
    val adaptiveScale = remember(configuration.smallestScreenWidthDp) {
        val dm = context.resources.displayMetrics
        val xdpiRatio = if (dm.xdpi in 120f..650f && dm.densityDpi > 0) {
            dm.xdpi / dm.densityDpi.toFloat()
        } else {
            1f
        }
        val widthRatio = configuration.smallestScreenWidthDp / 411f
        (widthRatio * xdpiRatio).coerceIn(0.70f, 1.0f)
    }
    val effectiveBtnScale = (adaptiveScale * hudConfig.mapButtonScale).coerceIn(0.65f, 1.20f)
    val visibleActionSize: Dp = (46f * effectiveBtnScale).dp
    val visibleSosSize: Dp = (42f * effectiveBtnScale).dp
    val btnAlpha = hudConfig.mapButtonOpacity.coerceIn(MapHudConfig.MIN_BUTTON_OPACITY, 1.0f)
    val sosAlpha = (btnAlpha + 0.16f).coerceIn(0.75f, 1.0f)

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
        // 1. Nền bản đồ full-screen (osmdroid 2D mặc định hoặc Khe cắm MapLibre 3D)
        when (mapState.engineKind) {
            MapEngineKind.OSMDROID_2D -> {
                OsmDroidRideMapView(
                    state = mapState,
                    onMapDraggedByUser = onMapDraggedByUser,
                    onMapSingleTap = onMapSingleTap,
                    onVisibleBoundsChanged = onVisibleMapBoundsChanged,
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

        // BUG-026: Dùng Column chia vùng trên (weight 1f) + Thanh hành trình dưới cùng để khi thanh dưới mở rộng,
        // Ô tốc độ, nút Bắt đầu, Zoom và SOS tự trượt lên theo — KHÔNG BAO GIỜ bị che cắt dù chỉ 1 pixel!
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                // 2. Lớp các ô HUD di động (Ô Tốc độ ở góc dưới trái...)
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
                                mapState.isTripNavigationActive -> 84.dp
                                hudConfig.showTopHeaderBar -> 56.dp
                                else -> 8.dp
                            },
                            bottom = 8.dp
                        )
                )

                // 3. Phần đầu màn hình gọn thoáng
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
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

                        // Trạng thái đang tự động tìm lại tuyến (> 40m) hoặc đang tìm điểm Quay đầu dễ nhất
                        if (autoRerouteUiState.isRerouting || autoRerouteUiState.isFindingUTurn) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = Color(0xFF0369A1).copy(alpha = 0.94f),
                                border = BorderStroke(1.dp, Color(0xFF7DD3FC)),
                                shadowElevation = 4.dp
                            ) {
                                Text(
                                    text = if (autoRerouteUiState.isFindingUTurn) {
                                        "↩ Đang tìm điểm quay đầu (U-turn) dễ nhất tiếp theo..."
                                    } else {
                                        "🔄 Lệch tuyến > 40m — đang tự động chọn tuyến mới tối ưu..."
                                    },
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }

                        // Cảnh báo đường khó / chặt hẻm liên tục / đường chỉ vừa 1 xe máy với 2 luồng xử lý
                        autoRerouteUiState.narrowRoadAlert?.let { alert ->
                            Spacer(modifier = Modifier.height(6.dp))
                            NarrowRoadWarningCard(
                                alert = alert,
                                onDismissContinue = onDismissNarrowRoadAlert,
                                onRequestUTurn = onRequestUTurnToEasiestPoint
                            )
                        }

                        // Chip nhỏ cho phép tắt nhanh chỉ dẫn Quay đầu nếu người chạy đã quay xong
                        autoRerouteUiState.activeUTurnGuidance?.let { uTurn ->
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = Color(0xFF581C87).copy(alpha = 0.94f),
                                border = BorderStroke(1.dp, Color(0xFFD8B4FE)),
                                shadowElevation = 5.dp
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.UTurnLeft,
                                        contentDescription = null,
                                        tint = Color(0xFFFDE047),
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Điểm quay đầu: ${uTurn.labelVn}",
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(onClick = onCancelUTurnGuidance) {
                                        Text(
                                            text = "Đã quay",
                                            color = Color(0xFFFDE047),
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 11.5.sp
                                        )
                                    }
                                }
                            }
                        }
                    } else if (hudConfig.showTopHeaderBar) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF0F172A).copy(alpha = 0.88f), RoundedCornerShape(14.dp))
                                .padding(start = 2.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { showBurgerMenuDialog = true },
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Menu,
                                    contentDescription = "Mở Menu bản đồ",
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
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
                                    fontSize = 12.5.sp,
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
                                    fontSize = 10.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            // BUG-020: Nút xoay về Dọc 1 chạm ngay trên Header khi đang ở màn hình ngang!
                            if (isLandscapeNow) {
                                IconButton(
                                    onClick = onToggleLandscapeMode,
                                    modifier = Modifier.size(42.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ScreenRotation,
                                        contentDescription = "Quay lại màn hình dọc",
                                        tint = Color(0xFFC084FC),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }

                            IconButton(
                                onClick = { showRoutePlannerDialog = true },
                                modifier = Modifier.size(42.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Directions,
                                    contentDescription = "Tìm địa điểm & Lập lộ trình",
                                    tint = Color(0xFF4ADE80),
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                            IconButton(
                                onClick = { showImportSourceDialog = true },
                                modifier = Modifier.size(42.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = "Nạp bản đồ từ Files hoặc Google Drive",
                                    tint = Color(0xFF38BDF8),
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }
                    } else {
                        // Header đang ẩn -> chỉ hiện nút Burger Menu (☰) + nút xoay về Dọc 1 chạm nếu đang ngang
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                modifier = Modifier
                                    .size(44.dp)
                                    .alpha(btnAlpha)
                                    .clickable { showBurgerMenuDialog = true },
                                shape = CircleShape,
                                color = Color(0xFF0F172A),
                                border = BorderStroke(1.dp, Color(0xFF334155)),
                                shadowElevation = 4.dp
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Menu,
                                        contentDescription = "Mở Menu bản đồ",
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                            if (isLandscapeNow) {
                                Surface(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .alpha(btnAlpha)
                                        .clickable(onClick = onToggleLandscapeMode),
                                    shape = CircleShape,
                                    color = Color(0xFF0F172A),
                                    border = BorderStroke(1.dp, Color(0xFFA78BFA)),
                                    shadowElevation = 4.dp
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.ScreenRotation,
                                            contentDescription = "Quay lại màn hình dọc",
                                            tint = Color(0xFFC084FC),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Chip nhỏ gọn báo trạng thái Offline (không che bản đồ)
                    if (!healthState.hasNetworkConnection) {
                        Spacer(modifier = Modifier.height(5.dp))
                        Surface(
                            modifier = Modifier.clickable {
                                onRefreshOfflineCacheSize()
                                showOfflineMapDialog = true
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = Color(0xFF7C2D12).copy(alpha = 0.90f),
                            border = BorderStroke(1.dp, Color(0xFFFB923C))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudOff,
                                    contentDescription = null,
                                    tint = Color(0xFFFDE047),
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "Offline • Chỉ hiện vùng đã tải (bấm xem)",
                                    color = Color(0xFFFDE047),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    if (hudConfig.isEditLayoutMode) {
                        Spacer(modifier = Modifier.height(5.dp))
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

                    if (routePlannerState.isPickingOnMap) {
                        Spacer(modifier = Modifier.height(5.dp))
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

                // 3b. Thanh Zoom dọc mảnh gọn sát cạnh trái giao diện (tự scale + bán trong suốt theo BUG-021)
                val zoomBtnW = (32f * effectiveBtnScale).coerceAtLeast(26f).dp
                val zoomBtnH = (34f * effectiveBtnScale).coerceAtLeast(28f).dp
                Surface(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 6.dp)
                        .alpha(btnAlpha),
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF0F172A),
                    border = BorderStroke(1.dp, Color(0xFF334155)),
                    shadowElevation = 3.dp
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        IconButton(
                            onClick = onZoomIn,
                            modifier = Modifier.size(width = zoomBtnW, height = zoomBtnH)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Phóng to bản đồ",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        HorizontalDivider(
                            modifier = Modifier.width(16.dp),
                            color = Color(0xFF334155)
                        )
                        IconButton(
                            onClick = onZoomOut,
                            modifier = Modifier.size(width = zoomBtnW, height = zoomBtnH)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Remove,
                                contentDescription = "Thu nhỏ bản đồ",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                // 4. Cụm nút góc dưới trái ("Về giữa" & "Menu" khi ẩn tab) và góc dưới phải (tự đổi sang hàng ngang ở Landscape để SOS KHÔNG BAO GIỜ đè Header - BUG-022!)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalAlignment = Alignment.Start
                    ) {
                        if ((mapState.isTripNavigationActive || mapState.isHeadingLockEnabled) && !mapState.followMyLocation) {
                            Surface(
                                modifier = Modifier
                                    .alpha((btnAlpha + 0.15f).coerceAtMost(1f))
                                    .clickable(onClick = onRecenterLocation),
                                shape = RoundedCornerShape(22.dp),
                                color = Color.White,
                                border = BorderStroke(1.5.dp, Color(0xFF0284C7)),
                                shadowElevation = 5.dp
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.MyLocation,
                                        contentDescription = "Về giữa theo hướng đi",
                                        tint = Color(0xFF0284C7),
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Về giữa",
                                        color = Color(0xFF0F172A),
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }

                        if (!isBottomNavVisible) {
                            Surface(
                                modifier = Modifier
                                    .alpha(btnAlpha)
                                    .clickable { onBottomNavVisibleChange(true) },
                                shape = RoundedCornerShape(18.dp),
                                color = Color(0xFF0F172A),
                                border = BorderStroke(1.dp, Color(0xFF334155)),
                                shadowElevation = 3.dp
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.KeyboardArrowUp,
                                        contentDescription = "Hiện thanh menu tab",
                                        tint = Color(0xFF38BDF8),
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "Menu",
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    // Cụm nút bên phải: ở màn hình ngang xếp thành hàng ngang siêu gọn (tránh SOS chạm Header BUG-022); ở màn hình dọc xếp cột gọn!
                    if (isLandscapeNow) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AdaptiveMapSosButton(
                                visibleSize = visibleSosSize,
                                alpha = sosAlpha,
                                onClick = onTriggerImmediateSos
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            AdaptiveCircleMapButton(
                                visibleSize = visibleActionSize,
                                alpha = btnAlpha,
                                containerColor = Color(0xFFF97316),
                                icon = Icons.Default.Warning,
                                contentDescription = "Báo chướng ngại vật",
                                onClick = { showReportObstacleDialog = true }
                            )
                            AdaptiveCircleMapButton(
                                visibleSize = visibleActionSize,
                                alpha = btnAlpha,
                                containerColor = if (mapState.isHeadingLockEnabled) Color(0xFF2563EB) else Color(0xFF1E293B),
                                icon = Icons.Default.Explore,
                                contentDescription = if (mapState.isHeadingLockEnabled) "Tắt khóa hướng (về Bắc)" else "Khóa xoay theo hướng đi",
                                onClick = onToggleHeadingLock
                            )
                            AdaptiveCircleMapButton(
                                visibleSize = visibleActionSize,
                                alpha = btnAlpha,
                                containerColor = if (mapState.isTripNavigationActive && mapState.followMyLocation) Color(0xFF16A34A) else Color(0xFF0284C7),
                                icon = Icons.Default.MyLocation,
                                contentDescription = "Về vị trí của tôi",
                                onClick = onRecenterLocation
                            )
                            TripStartStopButton(
                                isTripActive = mapState.isTripNavigationActive,
                                alpha = (btnAlpha + 0.15f).coerceAtMost(1f),
                                onStart = onStartTripNavigation,
                                onStop = onStopTripNavigation
                            )
                        }
                    } else {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            horizontalAlignment = Alignment.End
                        ) {
                            AdaptiveMapSosButton(
                                visibleSize = visibleSosSize,
                                alpha = sosAlpha,
                                onClick = onTriggerImmediateSos
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            AdaptiveCircleMapButton(
                                visibleSize = visibleActionSize,
                                alpha = btnAlpha,
                                containerColor = Color(0xFFF97316),
                                icon = Icons.Default.Warning,
                                contentDescription = "Báo chướng ngại vật",
                                onClick = { showReportObstacleDialog = true }
                            )
                            AdaptiveCircleMapButton(
                                visibleSize = visibleActionSize,
                                alpha = btnAlpha,
                                containerColor = if (mapState.isHeadingLockEnabled) Color(0xFF2563EB) else Color(0xFF1E293B),
                                icon = Icons.Default.Explore,
                                contentDescription = if (mapState.isHeadingLockEnabled) "Tắt khóa hướng (về Bắc)" else "Khóa xoay theo hướng đi",
                                onClick = onToggleHeadingLock
                            )
                            AdaptiveCircleMapButton(
                                visibleSize = visibleActionSize,
                                alpha = btnAlpha,
                                containerColor = if (mapState.isTripNavigationActive && mapState.followMyLocation) Color(0xFF16A34A) else Color(0xFF0284C7),
                                icon = Icons.Default.MyLocation,
                                contentDescription = "Về vị trí của tôi",
                                onClick = onRecenterLocation
                            )
                            TripStartStopButton(
                                isTripActive = mapState.isTripNavigationActive,
                                alpha = (btnAlpha + 0.15f).coerceAtMost(1f),
                                onStart = onStartTripNavigation,
                                onStop = onStopTripNavigation
                            )
                        }
                    }
                }
            }

            // Thanh bar thông báo khoảng cách / vị trí / độ cao / tốc độ luôn nằm ngoài Box trên -> KHÔNG cắt Ô tốc độ!
            ElevationProfileCard(
                track = mapState.activeTrack,
                progress = rideProgress,
                isExpanded = isBottomPanelExpanded,
                onExpandedChange = onBottomPanelExpandedChange,
                isTripNavigationActive = mapState.isTripNavigationActive
            )
        }
    }

    // BUG-018: Burger Menu dùng Dialog chuẩn có tiêu đề & nút Đóng cố định + danh sách cuộn mượt cả ở Landscape 360dp!
    if (showBurgerMenuDialog) {
        val tileLabel = if (mapState.tileStyle.name.contains("TOPO")) "Địa hình Topo" else "Đường phố"
        val alertLabel = when (mapState.obstacleVisibilityMode) {
            ObstacleVisibilityMode.DYNAMIC_NEARBY -> "Động ≤${GeoMath.formatShortRadius(mapState.dynamicAlertRadiusMeters)}"
            ObstacleVisibilityMode.SHOW_ALL -> "Hiện tất cả (${mapState.obstacles.size})"
            ObstacleVisibilityMode.OFF -> "Đang tắt"
        }
        val maxMenuHeight = (configuration.screenHeightDp * 0.86f).coerceAtLeast(240f).dp
        Dialog(
            onDismissRequest = { showBurgerMenuDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .heightIn(max = maxMenuHeight),
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFF0F172A),
                tonalElevation = 6.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Menu Bản đồ & Công cụ",
                            color = Color.White,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 16.sp,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { showBurgerMenuDialog = false },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Đóng", tint = Color.White)
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        BurgerMenuRow(
                            icon = Icons.Default.ScreenRotation,
                            iconTint = Color(0xFFA78BFA),
                            title = if (isLandscapeNow) "Chuyển về màn hình Dọc" else "Xoay màn hình Ngang (Landscape)",
                            subtitle = "Chuyển nhanh ngang/dọc theo ý muốn (không tự xoay khi nghiêng xe)",
                            onClick = {
                                onToggleLandscapeMode()
                                showBurgerMenuDialog = false
                            }
                        )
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
                            subtitle = "Lưu sẵn vùng bất kỳ hoặc cung đang mở (${String.format("%.1f", offlineCacheStatus.cacheSizeMb)} MB)",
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
                            icon = if (isBottomNavVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            iconTint = Color(0xFF38BDF8),
                            title = if (isBottomNavVisible) "Ẩn thanh menu tab" else "Hiện thanh menu tab",
                            subtitle = "Ẩn/hiện 4 tab Bản đồ • Nhóm • Chụp AI • An toàn",
                            onClick = {
                                onBottomNavVisibleChange(!isBottomNavVisible)
                                showBurgerMenuDialog = false
                            }
                        )
                        BurgerMenuRow(
                            icon = Icons.Default.Tune,
                            iconTint = Color(0xFFFDE047),
                            title = "Tùy biến HUD, Cỡ nút & Tốc độ VN",
                            subtitle = "Chỉnh cỡ & độ mờ nút, tốc độ (${hudConfig.speedLimitKmh} km/h) & bố cục",
                            onClick = {
                                showBurgerMenuDialog = false
                                showHudWindowManagerDialog = true
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { showBurgerMenuDialog = false }) {
                            Text("Đóng", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }

    if (showOfflineMapDialog) {
        OfflineMapDownloadDialog(
            activeTrack = mapState.activeTrack,
            myLocation = mapState.myLocation,
            visibleMapBounds = visibleMapBounds,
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
            autoSpeedNoteVn = rideProgress.autoSpeedLimitNoteVn,
            activeAutoSpeedLimitKmh = rideProgress.autoSpeedLimitKmh,
            onDismiss = { showHudWindowManagerDialog = false },
            onToggleEditLayoutMode = onToggleHudEditMode,
            onToggleShowTopHeaderBar = onToggleShowTopHeaderBar,
            onToggleAutoSpeedLimit = onToggleAutoSpeedLimit,
            onSetMapButtonScale = onSetMapButtonScale,
            onSetMapButtonOpacity = onSetMapButtonOpacity,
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
private fun AdaptiveCircleMapButton(
    visibleSize: Dp,
    alpha: Float,
    containerColor: Color,
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    // Vùng chạm 44dp vô hình bên ngoài để vẫn dễ bấm khi đeo găng tay, phần hình tròn bên trong co gọn + bán trong suốt (BUG-021)
    Box(
        modifier = Modifier
            .size(maxOf(visibleSize, 42.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .size(visibleSize)
                .alpha(alpha),
            shape = CircleShape,
            color = containerColor,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
            shadowElevation = 4.dp
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = Color.White,
                    modifier = Modifier.size((visibleSize.value * 0.48f).dp)
                )
            }
        }
    }
}

@Composable
private fun AdaptiveMapSosButton(
    visibleSize: Dp,
    alpha: Float,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(maxOf(visibleSize, 42.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .size(visibleSize)
                .alpha(alpha),
            shape = CircleShape,
            color = Color(0xFFDC2626),
            border = BorderStroke(1.3.dp, Color.White.copy(alpha = 0.85f)),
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
                    modifier = Modifier.size((visibleSize.value * 0.32f).dp)
                )
                Text(
                    text = "SOS",
                    color = Color.White,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Black,
                    lineHeight = 9.sp
                )
            }
        }
    }
}

@Composable
private fun TripStartStopButton(
    isTripActive: Boolean,
    alpha: Float,
    onStart: () -> Unit,
    onStop: () -> Unit
) {
    if (!isTripActive) {
        Button(
            onClick = onStart,
            modifier = Modifier.alpha(alpha),
            shape = RoundedCornerShape(24.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF16A34A),
                contentColor = Color.White
            ),
            elevation = ButtonDefaults.buttonElevation(defaultElevation = 5.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Navigation,
                contentDescription = "Bắt đầu dẫn đường",
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = "Bắt đầu",
                fontWeight = FontWeight.ExtraBold,
                fontSize = 14.sp
            )
        }
    } else {
        Button(
            onClick = onStop,
            modifier = Modifier.alpha(alpha),
            shape = RoundedCornerShape(24.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFFDC2626),
                contentColor = Color.White
            ),
            elevation = ButtonDefaults.buttonElevation(defaultElevation = 5.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Kết thúc chuyến đi",
                modifier = Modifier.size(17.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "Kết thúc",
                fontWeight = FontWeight.ExtraBold,
                fontSize = 13.sp
            )
        }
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
    val isUTurn = direction == ManeuverDirection.U_TURN
    val bannerColor = when {
        isUTurn -> Color(0xFF581C87)
        isOffRoute -> Color(0xFF991B1B)
        else -> Color(0xFF065F46)
    }
    val accentColor = when {
        isUTurn -> Color(0xFFFDE047)
        isOffRoute -> Color(0xFFFDE047)
        else -> Color(0xFF6EE7B7)
    }

    val maneuverIcon: ImageVector = when (direction) {
        ManeuverDirection.STRAIGHT -> Icons.Default.Straight
        ManeuverDirection.SLIGHT_LEFT -> Icons.Default.TurnSlightLeft
        ManeuverDirection.TURN_LEFT -> Icons.Default.TurnLeft
        ManeuverDirection.SHARP_LEFT -> Icons.Default.TurnSharpLeft
        ManeuverDirection.SLIGHT_RIGHT -> Icons.Default.TurnSlightRight
        ManeuverDirection.TURN_RIGHT -> Icons.Default.TurnRight
        ManeuverDirection.SHARP_RIGHT -> Icons.Default.TurnSharpRight
        ManeuverDirection.U_TURN -> Icons.Default.UTurnLeft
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
                            fontSize = 18.sp
                        )
                    }
                    Text(
                        text = hint?.primaryInstructionVn ?: "Đang dẫn đường",
                        color = if (distanceHeadline != null) accentColor else Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = if (distanceHeadline != null) 13.sp else 15.sp,
                        maxLines = 2,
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

/**
 * Thẻ cảnh báo tuyến mới đi vào đoạn chặt hẻm liên tục hoặc đường quá hẹp (chỉ vừa 1 xe máy):
 * - Tắt thông báo (✕ / "Đi tiếp"): Tiếp tục điều hướng theo tuyến mới.
 * - Nhấn nút "Quay đầu": Điều hướng đến điểm quay đầu (U-turn) dễ nhất tiếp theo.
 */
@Composable
private fun NarrowRoadWarningCard(
    alert: NarrowRoadAlert,
    onDismissContinue: () -> Unit,
    onRequestUTurn: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF7C2D12).copy(alpha = 0.96f),
        border = BorderStroke(1.5.dp, Color(0xFFFACC15)),
        shadowElevation = 8.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = "Cảnh báo đường hẹp / chặt hẻm",
                    tint = Color(0xFFFDE047),
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = alert.headlineVn,
                        color = Color(0xFFFDE047),
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.5.sp
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = alert.detailVn,
                        color = Color.White,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                }
                IconButton(
                    onClick = onDismissContinue,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Tắt thông báo và tiếp tục đi tuyến mới",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onDismissContinue,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF334155),
                        contentColor = Color.White
                    )
                ) {
                    Text(
                        text = "Đi tiếp tuyến mới",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp
                    )
                }
                Button(
                    onClick = onRequestUTurn,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFFACC15),
                        contentColor = Color(0xFF0F172A)
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.UTurnLeft,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Quay đầu",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.sp
                    )
                }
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
