package com.trailcompanion.vn

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
                val hudConfig by viewModel.hudConfig.collectAsStateWithLifecycle()
                val isBottomPanelExpanded by viewModel.isBottomPanelExpanded.collectAsStateWithLifecycle()
                val isLandscapeMode by viewModel.isLandscapeMode.collectAsStateWithLifecycle()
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

                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            NavigationBarItem(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                icon = { Icon(Icons.Default.Map, contentDescription = null) },
                                label = { Text("Bản đồ", fontSize = 11.sp, maxLines = 1) }
                            )
                            NavigationBarItem(
                                selected = selectedTab == TAB_VEHICLE_ECU,
                                onClick = { selectedTab = TAB_VEHICLE_ECU },
                                icon = { Icon(Icons.Default.Speed, contentDescription = null) },
                                label = { Text("Xe ECU", fontSize = 11.sp, maxLines = 1) }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 2,
                                onClick = { selectedTab = 2 },
                                icon = { Icon(Icons.Default.Groups, contentDescription = null) },
                                label = { Text("Nhóm", fontSize = 11.sp, maxLines = 1) }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 3,
                                onClick = { selectedTab = 3 },
                                icon = { Icon(Icons.Default.PhotoCamera, contentDescription = null) },
                                label = { Text("Chụp AI", fontSize = 11.sp, maxLines = 1) }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 4,
                                onClick = { selectedTab = 4 },
                                icon = { Icon(Icons.Default.Security, contentDescription = null) },
                                label = { Text("An toàn", fontSize = 11.sp, maxLines = 1) }
                            )
                        }
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        when (selectedTab) {
                            0 -> MapRideScreen(
                                mapState = mapState,
                                rideProgress = rideProgress,
                                safetyState = safetyState,
                                healthState = healthState,
                                hudConfig = hudConfig,
                                isBottomPanelExpanded = isBottomPanelExpanded,
                                isLandscapeMode = isLandscapeMode,
                                offlineCacheStatus = offlineCacheStatus,
                                isImportingFromDrive = isImportingFromDrive,
                                isEnrichingElevation = isEnrichingElevation,
                                savedDynamicMaps = savedDynamicMaps,
                                routeSelectorPromptToken = routeSelectorPromptToken,
                                routePlannerState = routePlannerState,
                                onBottomPanelExpandedChange = { expanded ->
                                    viewModel.setBottomPanelExpanded(expanded)
                                },
                                onToggleLandscapeMode = { viewModel.toggleLandscapeMode() },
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

                        // BUG-013: Đặt thông báo ngắn ở phía trên cùng để KHÔNG BAO GIỜ che cảnh báo lệch tuyến / tiến độ ở đáy màn hình
                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 64.dp, start = 8.dp, end = 8.dp)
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
