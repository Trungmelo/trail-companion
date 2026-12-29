package com.trailcompanion.vn

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trailcompanion.vn.map.contract.MapEngineKind
import com.trailcompanion.vn.obd.VehicleFloatingWindowService
import com.trailcompanion.vn.ui.MainViewModel
import com.trailcompanion.vn.ui.components.GiantSafetyAndSystemPopups
import com.trailcompanion.vn.ui.screens.CameraGalleryScreen
import com.trailcompanion.vn.ui.screens.GroupRoomScreen
import com.trailcompanion.vn.ui.screens.MapRideScreen
import com.trailcompanion.vn.ui.screens.SafetyAndModulesScreen
import com.trailcompanion.vn.ui.screens.VehicleTelemetryScreen
import com.trailcompanion.vn.ui.theme.TrailCompanionTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private val requestedTabFromIntent = mutableIntStateOf(-1)
    private val hasOverlayPermissionState = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hasOverlayPermissionState.value = VehicleFloatingWindowService.canDrawOverlays(this)
        handleIncomingIntent(intent)

        setContent {
            TrailCompanionTheme {
                val mapState by viewModel.mapRenderState.collectAsStateWithLifecycle()
                val rideProgress by viewModel.rideProgress.collectAsStateWithLifecycle()
                val roomState by viewModel.roomState.collectAsStateWithLifecycle()
                val safetyState by viewModel.safetyState.collectAsStateWithLifecycle()
                val healthState by viewModel.healthState.collectAsStateWithLifecycle()
                val obdState by viewModel.obdState.collectAsStateWithLifecycle()
                val obdDiagnosticState by viewModel.obdDiagnosticState.collectAsStateWithLifecycle()
                val vehicleConfig by viewModel.vehicleConfig.collectAsStateWithLifecycle()
                val scannedBleDevices by viewModel.scannedBleDevices.collectAsStateWithLifecycle()
                val isBleScanning by viewModel.isBleScanning.collectAsStateWithLifecycle()
                val isFloatingWindowActive by viewModel.isFloatingWindowActive.collectAsStateWithLifecycle()
                val photoRecords by viewModel.photoRecords.collectAsStateWithLifecycle()
                val savedBuddies by viewModel.savedBuddies.collectAsStateWithLifecycle()
                val isCapturingPhoto by viewModel.isCapturingPhoto.collectAsStateWithLifecycle()
                val isBgServiceActive by viewModel.isBackgroundServiceActive.collectAsStateWithLifecycle()
                val isImportingFromDrive by viewModel.isImportingFromDrive.collectAsStateWithLifecycle()
                val isEnrichingElevation by viewModel.isEnrichingElevation.collectAsStateWithLifecycle()
                val savedDynamicMaps by viewModel.savedDynamicMaps.collectAsStateWithLifecycle()
                val routeSelectorPromptToken by viewModel.routeSelectorPromptToken.collectAsStateWithLifecycle()
                val routePlannerState by viewModel.routePlannerState.collectAsStateWithLifecycle()
                val autoRerouteUiState by viewModel.autoRerouteUiState.collectAsStateWithLifecycle()
                val hudConfig by viewModel.hudConfig.collectAsStateWithLifecycle()
                val isBottomPanelExpanded by viewModel.isBottomPanelExpanded.collectAsStateWithLifecycle()
                val isBottomNavVisible by viewModel.isBottomNavVisible.collectAsStateWithLifecycle()
                val isLandscapeMode by viewModel.isLandscapeMode.collectAsStateWithLifecycle()
                val visibleMapBounds by viewModel.visibleMapBounds.collectAsStateWithLifecycle()
                val offlineCacheStatus by viewModel.offlineCacheStatus.collectAsStateWithLifecycle()
                val bannerMsg by viewModel.toastBanner.collectAsStateWithLifecycle()

                var selectedTab by remember { mutableIntStateOf(0) }
                val snackbarHostState = remember { SnackbarHostState() }
                val pendingIntentTab by requestedTabFromIntent
                val hasOverlayPermission by hasOverlayPermissionState

                LaunchedEffect(pendingIntentTab) {
                    if (pendingIntentTab in 0..4) {
                        selectedTab = pendingIntentTab
                        requestedTabFromIntent.intValue = -1
                    }
                }

                // BUG-008: Bấm nút Back ở các tab khác sẽ quay về tab Bản đồ thay vì thoát app
                BackHandler(enabled = selectedTab != 0) {
                    selectedTab = 0
                }

                // SUG-001: Chuyển nhanh màn hình Ngang / Dọc bằng nút riêng (không tự xoay khi nghiêng xe)
                LaunchedEffect(isLandscapeMode) {
                    requestedOrientation = if (isLandscapeMode) {
                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    } else {
                        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    }
                }

                // Xin quyền GPS, Cuộc gọi khẩn cấp & Thông báo ngay lần mở đầu tiên
                val initialPermissionsLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    viewModel.startGpsTrackingIfPermitted()
                }

                LaunchedEffect(Unit) {
                    val perms = buildList {
                        add(Manifest.permission.ACCESS_FINE_LOCATION)
                        add(Manifest.permission.ACCESS_COARSE_LOCATION)
                        add(Manifest.permission.CALL_PHONE)
                        add(Manifest.permission.READ_PHONE_STATE)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                    initialPermissionsLauncher.launch(perms.toTypedArray())
                }

                LaunchedEffect(bannerMsg) {
                    bannerMsg?.let { msg ->
                        snackbarHostState.showSnackbar(msg)
                        viewModel.clearBanner()
                    }
                }

                // Bộ chọn file bản đồ GPX / KML / KMZ từ bộ nhớ máy
                val openTrailFileLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    uri?.let { viewModel.importTrailFileFromUri(it) }
                }

                // Bộ chọn Liên hệ từ Danh bạ (kèm xin quyền READ_CONTACTS trước khi mở)
                val pickContactLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.PickContact()
                ) { contactUri ->
                    contactUri?.let { viewModel.onContactPicked(it) }
                }

                val contactsPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) {
                        pickContactLauncher.launch(null)
                    }
                }

                // Xin quyền Bluetooth BLE khi người dùng bấm dò cục OBD
                val blePermissionsLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    viewModel.startObdBleScan()
                }

                // Xin quyền vẽ Cửa sổ nổi đè lên ứng dụng khác (SYSTEM_ALERT_WINDOW)
                val overlayPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult()
                ) {
                    val granted = VehicleFloatingWindowService.canDrawOverlays(this@MainActivity)
                    hasOverlayPermissionState.value = granted
                    if (granted) {
                        viewModel.setFloatingWindowEnabled(true)
                    }
                }

                val showBottomNav = isBottomNavVisible || selectedTab != 0
                val isLandscapeScreen = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

                // BUG-019: Ở màn hình ngang (Landscape), chuyển thanh tab thành thanh dọc bên cạnh (56dp)
                // để KHÔNG chiếm chiều cao ngắn của màn hình và không bao giờ che thanh thông số/cảnh báo dưới!
                Scaffold(
                    bottomBar = {
                        if (showBottomNav && !isLandscapeScreen) {
                            CompactBottomNavigationBar(
                                selectedTab = selectedTab,
                                showHideButton = selectedTab == 0,
                                onSelectTab = { selectedTab = it },
                                onHideBar = { viewModel.setBottomNavVisible(false) }
                            )
                        }
                    }
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        if (showBottomNav && isLandscapeScreen) {
                            CompactVerticalNavigationRail(
                                selectedTab = selectedTab,
                                showHideButton = selectedTab == 0,
                                onSelectTab = { selectedTab = it },
                                onHideBar = { viewModel.setBottomNavVisible(false) }
                            )
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        ) {
                            when (selectedTab) {
                                0 -> MapRideScreen(
                                    mapState = mapState,
                                    rideProgress = rideProgress,
                                    safetyState = safetyState,
                                    healthState = healthState,
                                    hudConfig = hudConfig,
                                    isBottomPanelExpanded = isBottomPanelExpanded,
                                    isBottomNavVisible = isBottomNavVisible,
                                    isLandscapeMode = isLandscapeMode,
                                    visibleMapBounds = visibleMapBounds,
                                    offlineCacheStatus = offlineCacheStatus,
                                    isImportingFromDrive = isImportingFromDrive,
                                    isEnrichingElevation = isEnrichingElevation,
                                    savedDynamicMaps = savedDynamicMaps,
                                    routeSelectorPromptToken = routeSelectorPromptToken,
                                    routePlannerState = routePlannerState,
                                    autoRerouteUiState = autoRerouteUiState,
                                    onDismissNarrowRoadAlert = { viewModel.dismissNarrowRoadAlert() },
                                    onRequestUTurnToEasiestPoint = { viewModel.requestUTurnToEasiestPoint() },
                                    onCancelUTurnGuidance = { viewModel.cancelUTurnGuidance() },
                                    onBottomPanelExpandedChange = { expanded ->
                                        viewModel.setBottomPanelExpanded(expanded)
                                    },
                                    onBottomNavVisibleChange = { visible ->
                                        viewModel.setBottomNavVisible(visible)
                                    },
                                    onToggleLandscapeMode = { viewModel.toggleLandscapeMode() },
                                    onVisibleMapBoundsChanged = { bounds ->
                                        viewModel.updateVisibleMapBounds(bounds)
                                    },
                                    onRefreshOfflineCacheSize = { viewModel.refreshOfflineCacheSize() },
                                    onDownloadOfflineMapArea = { bounds, both ->
                                        viewModel.downloadOfflineMapArea(bounds, both)
                                    },
                                    onCancelOfflineMapDownload = { viewModel.cancelOfflineMapDownload() },
                                    onClearOfflineMapCache = { viewModel.clearOfflineMapCache() },
                                    onPickTrailFile = {
                                        openTrailFileLauncher.launch(arrayOf("*/*"))
                                    },
                                    onImportFromGoogleDriveLink = { rawLink, onSuccess ->
                                        viewModel.importTrailFromGoogleDriveLink(rawLink, onSuccess)
                                    },
                                    onOpenSavedDynamicMap = { map ->
                                        viewModel.openSavedDynamicMap(map)
                                    },
                                    onDeleteSavedDynamicMap = { id ->
                                        viewModel.deleteSavedDynamicMap(id)
                                    },
                                    onSelectDynamicRoute = { idx ->
                                        viewModel.selectDynamicRoute(idx)
                                    },
                                    onToggleShowAllRoutesOverview = { enabled ->
                                        viewModel.setShowAllMapRoutesOverview(enabled)
                                    },
                                    onEnrichSelectedRouteElevation = {
                                        viewModel.enrichSelectedRouteElevation()
                                    },
                                    onSendActiveRouteToRoutePlanner = {
                                        viewModel.sendActiveRouteToRoutePlanner()
                                    },
                                    onReloadSampleTrack = { viewModel.reloadSampleDalatRoute() },
                                    onToggleTileStyle = { viewModel.toggleOsmTileStyle() },
                                    onSelectObstacleVisibilityMode = { mode ->
                                        viewModel.setObstacleVisibilityMode(mode)
                                    },
                                    onSelectDynamicAlertRadius = { radiusMeters ->
                                        viewModel.setDynamicAlertRadiusMeters(radiusMeters)
                                    },
                                    onToggleHudEditMode = { enabled ->
                                        viewModel.setHudEditLayoutMode(enabled)
                                    },
                                    onToggleShowTopHeaderBar = { show ->
                                        viewModel.setShowTopHeaderBar(show)
                                    },
                                    onToggleAutoSpeedLimit = { enabled ->
                                        viewModel.setAutoSpeedLimitEnabled(enabled)
                                    },
                                    onSetMapButtonScale = { scale ->
                                        viewModel.setMapButtonScale(scale)
                                    },
                                    onSetMapButtonOpacity = { opacity ->
                                        viewModel.setMapButtonOpacity(opacity)
                                    },
                                    onToggleHudWidgetVisible = { id, visible ->
                                        viewModel.setHudWidgetVisible(id, visible)
                                    },
                                    onMoveHudWidget = { id, xFrac, yFrac ->
                                        viewModel.moveHudWidget(id, xFrac, yFrac)
                                    },
                                    onScaleHudWidget = { id, scale ->
                                        viewModel.scaleHudWidget(id, scale)
                                    },
                                    onSetSpeedLimitKmh = { limit ->
                                        viewModel.setSpeedLimitKmh(limit)
                                    },
                                    onCycleSpeedLimitPreset = {
                                        viewModel.cycleVnSpeedLimitPreset()
                                    },
                                    onToggleSpeedAlertSound = { enabled ->
                                        viewModel.setSpeedAlertSoundEnabled(enabled)
                                    },
                                    onResetHudDefault = {
                                        viewModel.resetHudConfigToDefault()
                                    },
                                    onSwitchToOsmDroid = {
                                        viewModel.setMapEngineKind(MapEngineKind.OSMDROID_2D)
                                    },
                                    onMapDraggedByUser = { viewModel.onMapDraggedByUser() },
                                    onMapSingleTap = { point -> viewModel.onMapTappedAt(point) },
                                    onRecenterLocation = { viewModel.recenterOnMyLocation() },
                                    onToggleHeadingLock = { viewModel.toggleHeadingLock() },
                                    onStartTripNavigation = { viewModel.startTripNavigation() },
                                    onStopTripNavigation = { viewModel.stopTripNavigation() },
                                    onZoomIn = { viewModel.zoomInMap() },
                                    onZoomOut = { viewModel.zoomOutMap() },
                                    onRouteSearchQueryChange = { q -> viewModel.updateRouteSearchQuery(q) },
                                    onRunRouteSearch = { viewModel.searchPlacesForRoute() },
                                    onSelectRouteTarget = { target, idx ->
                                        viewModel.selectRoutePickTarget(target, idx)
                                    },
                                    onSelectPlaceResult = { place ->
                                        viewModel.assignPlaceToActiveTarget(place)
                                    },
                                    onUseMyLocationAsStart = { viewModel.useMyLocationAsStart() },
                                    onAddIntermediateStop = { viewModel.startAddingIntermediateStop() },
                                    onRemoveIntermediateStop = { idx ->
                                        viewModel.removeIntermediateStop(idx)
                                    },
                                    onMoveIntermediateStop = { from, to ->
                                        viewModel.moveIntermediateStop(from, to)
                                    },
                                    onSwapStartAndDestination = {
                                        viewModel.swapStartAndDestination()
                                    },
                                    onStartPickingOnMap = { target, idx ->
                                        viewModel.startPickingOnMap(target, idx)
                                    },
                                    onCancelPickingOnMap = { viewModel.cancelPickingOnMap() },
                                    onClearPlannedRoute = { viewModel.clearPlannedRoute() },
                                    onBuildPlannedRoute = { onSuccess ->
                                        viewModel.buildAndApplyPlannedRoute(onSuccess, allowStraightLineFallback = false)
                                    },
                                    onBuildOfflineStraightLineRoute = { onSuccess ->
                                        viewModel.buildAndApplyPlannedRoute(onSuccess, allowStraightLineFallback = true)
                                    },
                                    onReportObstacle = { type, note ->
                                        viewModel.reportObstacleAtCurrentPosition(type, note)
                                    },
                                    onTriggerImmediateSos = {
                                        viewModel.crashDetector.triggerSimulatedCrashTest()
                                    }
                                )

                                TAB_VEHICLE_ECU -> VehicleTelemetryScreen(
                                    telemetry = obdState,
                                    diagnosticState = obdDiagnosticState,
                                    config = vehicleConfig,
                                    scannedDevices = scannedBleDevices,
                                    isScanning = isBleScanning,
                                    isFloatingWindowActive = isFloatingWindowActive,
                                    hasOverlayPermission = hasOverlayPermission,
                                    onToggleFloatingWindow = { enable ->
                                        if (enable && !VehicleFloatingWindowService.canDrawOverlays(this@MainActivity)) {
                                            val settingsIntent = Intent(
                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                Uri.parse("package:$packageName")
                                            )
                                            overlayPermissionLauncher.launch(settingsIntent)
                                        } else {
                                            viewModel.setFloatingWindowEnabled(enable)
                                        }
                                    },
                                    onStartBleScan = {
                                        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                            arrayOf(
                                                Manifest.permission.BLUETOOTH_SCAN,
                                                Manifest.permission.BLUETOOTH_CONNECT
                                            )
                                        } else {
                                            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
                                        }
                                        blePermissionsLauncher.launch(perms)
                                    },
                                    onConnectDevice = { dev -> viewModel.connectObdDevice(dev) },
                                    onReconnectLastDevice = { viewModel.reconnectLastObdDevice() },
                                    onDisconnectObd = { viewModel.disconnectObd() },
                                    onRunDiagnosticProbe = { viewModel.runObdDiagnosticProbe() },
                                    onClearDiagnosticLogs = { viewModel.clearObdDiagnosticLogs() },
                                    onDiagnosticLogCopied = { viewModel.notifyObdLogCopied() },
                                    onToggleDemoMode = { enable -> viewModel.toggleObdDemoMode(enable) },
                                    onResetFuelTankFull = { viewModel.resetFuelTankFull() },
                                    onCalibrateFuelRefuel = { liters -> viewModel.calibrateFuelRefuel(liters) },
                                    onResetPeaks = { viewModel.resetVehiclePeaks() },
                                    onUpdateConfig = { transform -> viewModel.updateVehicleConfig(transform) }
                                )

                                2 -> GroupRoomScreen(
                                    roomState = roomState,
                                    myLocation = mapState.myLocation,
                                    savedBuddies = savedBuddies,
                                    onCreateRandomRoom = { name, pin ->
                                        viewModel.generateAndJoinNewRoom(name, pin)
                                    },
                                    onJoinRoom = { code, pin, name ->
                                        viewModel.joinExistingRoom(code, pin, name)
                                    },
                                    onLeaveRoom = { viewModel.leaveCurrentRoom() },
                                    onToggleDemoBuddies = { enabled ->
                                        viewModel.toggleDemoBuddies(enabled)
                                    },
                                    onPickContactFromPhonebook = {
                                        contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                                    },
                                    onDeleteBuddy = { id -> viewModel.removeSavedBuddy(id) }
                                )

                                3 -> CameraGalleryScreen(
                                    currentLocation = mapState.myLocation ?: rideProgress.currentLocation,
                                    photoRecords = photoRecords,
                                    isCapturing = isCapturingPhoto,
                                    onCapturePhoto = { capture ->
                                        viewModel.capturePhotoAndPredictObjects(capture)
                                    }
                                )

                                4 -> SafetyAndModulesScreen(
                                    safetyState = safetyState,
                                    obdState = obdState,
                                    currentEngineKind = mapState.engineKind,
                                    isBackgroundServiceActive = isBgServiceActive,
                                    onToggleBackgroundService = {
                                        viewModel.toggleForegroundRideService(it)
                                    },
                                    onToggleCrashMonitoring = {
                                        viewModel.crashDetector.setMonitoringEnabled(it)
                                    },
                                    onUpdateEmergencyPhone = {
                                        viewModel.crashDetector.setEmergencyPhoneNumber(it)
                                    },
                                    onToggleOffRoadTolerance = {
                                        viewModel.crashDetector.setOffRoadHighToleranceMode(it)
                                    },
                                    onSimulateCrashTest = {
                                        viewModel.crashDetector.triggerSimulatedCrashTest()
                                    },
                                    onTestLowBatteryPopup = {
                                        viewModel.systemHealthMonitor.triggerTestLowBatteryPopup()
                                    },
                                    onTestLostSignalPopup = {
                                        viewModel.systemHealthMonitor.triggerTestLostSignalPopup()
                                    },
                                    onSelectMapEngine = { kind ->
                                        viewModel.setMapEngineKind(kind)
                                    },
                                    onOpenVehicleTab = {
                                        selectedTab = TAB_VEHICLE_ECU
                                    }
                                )
                            }

                            // Đặt Snackbar phía trên dưới chip Offline để KHÔNG che chip Offline hay cảnh báo đỏ phía dưới
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(
                                        top = if (!healthState.hasNetworkConnection) 104.dp else 64.dp,
                                        start = 8.dp,
                                        end = 8.dp
                                    )
                            )

                            // Lớp phủ Khung Popup CỰC TO (Hết pin / Mất sóng / Đếm ngược Tai nạn SOS) đè lên mọi tab
                            GiantSafetyAndSystemPopups(
                                safetyState = safetyState,
                                healthState = healthState,
                                currentLocation = mapState.myLocation ?: rideProgress.currentLocation,
                                onCancelSosCountdown = { viewModel.crashDetector.cancelSosCountdown() },
                                onCallEmergencyNow = { viewModel.crashDetector.triggerImmediateManualSos() },
                                onDismissLowBattery = {
                                    viewModel.systemHealthMonitor.dismissLowBatteryPopupForTenMinutes()
                                },
                                onDismissLostSignal = {
                                    viewModel.systemHealthMonitor.dismissLostSignalPopupForTenMinutes()
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hasOverlayPermissionState.value = VehicleFloatingWindowService.canDrawOverlays(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    /**
     * Ghi nhận mọi thao tác chạm tay của người dùng để làm chuẩn đánh giá tương tác cho cảm biến Gyroscope.
     */
    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev?.action == MotionEvent.ACTION_DOWN) {
            viewModel.onUserTouchInteraction()
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val openTab = intent?.getIntExtra(EXTRA_OPEN_TAB, -1) ?: -1
        if (openTab in 0..4) {
            requestedTabFromIntent.intValue = openTab
        }
        val dataUri = intent?.data ?: return
        if (dataUri.scheme == "trailcompanion" && dataUri.host == "join") {
            val code = dataUri.getQueryParameter("room").orEmpty()
            if (code.isNotBlank()) {
                viewModel.joinExistingRoom(
                    roomCode = code,
                    roomPin = "",
                    displayName = viewModel.roomState.value.myDisplayName
                )
            }
        } else if (intent.action == Intent.ACTION_VIEW) {
            viewModel.importTrailFileFromUri(dataUri)
        }
    }

    companion object {
        const val EXTRA_OPEN_TAB = "extra_open_tab"
        const val TAB_VEHICLE_ECU = 1
    }
}

private val APP_NAV_TABS = listOf(
    Triple(0, "Bản đồ", Icons.Default.Map),
    Triple(MainActivity.TAB_VEHICLE_ECU, "Xe ECU", Icons.Default.Speed),
    Triple(2, "Nhóm", Icons.Default.Groups),
    Triple(3, "Chụp AI", Icons.Default.PhotoCamera),
    Triple(4, "An toàn", Icons.Default.Security)
)

/**
 * Thanh menu dưới cùng dạng gọn nhẹ (~50dp thay vì 80dp mặc định) kèm nút ẩn nhanh ở mép phải
 * để trả tối đa diện tích hiển thị bản đồ khi đang di chuyển.
 */
@Composable
private fun CompactBottomNavigationBar(
    selectedTab: Int,
    showHideButton: Boolean,
    onSelectTab: (Int) -> Unit,
    onHideBar: () -> Unit
) {
    Surface(
        color = Color(0xFF0F172A),
        tonalElevation = 3.dp
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            HorizontalDivider(color = Color(0xFF1E293B))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                APP_NAV_TABS.forEach { (idx, label, icon) ->
                    val selected = selectedTab == idx
                    CompactTabItem(
                        icon = icon,
                        label = label,
                        selected = selected,
                        onClick = { onSelectTab(idx) },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (showHideButton) {
                    IconButton(
                        onClick = onHideBar,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Ẩn thanh menu dưới",
                            tint = Color(0xFF94A3B8),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * BUG-019: Thanh menu dọc gọn (~56dp rộng) dành riêng cho màn hình Ngang (Landscape),
 * giữ trọn chiều cao màn hình cho bản đồ & thanh cảnh báo dưới.
 */
@Composable
private fun CompactVerticalNavigationRail(
    selectedTab: Int,
    showHideButton: Boolean,
    onSelectTab: (Int) -> Unit,
    onHideBar: () -> Unit
) {
    Surface(
        color = Color(0xFF0F172A),
        tonalElevation = 3.dp
    ) {
        Row(modifier = Modifier.fillMaxHeight()) {
            Column(
                modifier = Modifier
                    .width(56.dp)
                    .fillMaxHeight()
                    .padding(vertical = 4.dp, horizontal = 3.dp),
                verticalArrangement = Arrangement.SpaceEvenly,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                APP_NAV_TABS.forEach { (idx, label, icon) ->
                    CompactTabItem(
                        icon = icon,
                        label = label,
                        selected = selectedTab == idx,
                        onClick = { onSelectTab(idx) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (showHideButton) {
                    IconButton(
                        onClick = onHideBar,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = "Ẩn thanh menu",
                            tint = Color(0xFF94A3B8),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
            VerticalDivider(color = Color(0xFF1E293B))
        }
    }
}

@Composable
private fun CompactTabItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tint = if (selected) Color(0xFF38BDF8) else Color(0xFF94A3B8)
    Column(
        modifier = modifier
            .height(46.dp)
            .background(
                color = if (selected) Color(0xFF1E3A5F).copy(alpha = 0.65f) else Color.Transparent,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
            .padding(vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(19.dp)
        )
        Text(
            text = label,
            color = tint,
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
            lineHeight = 11.sp
        )
    }
}
