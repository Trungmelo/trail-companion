package com.trailcompanion.vn.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.camera.core.ImageCapture
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.trailcompanion.vn.camera.TrailCameraManager
import com.trailcompanion.vn.core.model.AutoRerouteUiState
import com.trailcompanion.vn.core.model.CapturedPhotoRecord
import com.trailcompanion.vn.core.model.ContactBuddy
import com.trailcompanion.vn.core.model.DynamicTrailMap
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.HudWidgetId
import com.trailcompanion.vn.core.model.MapHudConfig
import com.trailcompanion.vn.core.model.MapVisibleBounds
import com.trailcompanion.vn.core.model.MotionSafetyState
import com.trailcompanion.vn.core.model.ObstacleAlert
import com.trailcompanion.vn.core.model.ObstacleSource
import com.trailcompanion.vn.core.model.ObstacleType
import com.trailcompanion.vn.core.model.ObstacleVisibilityMode
import com.trailcompanion.vn.core.model.OfflineCacheStatus
import com.trailcompanion.vn.core.model.PlaceSearchResult
import com.trailcompanion.vn.core.model.RideProgressStats
import com.trailcompanion.vn.core.model.RoutePickTarget
import com.trailcompanion.vn.core.model.RoutePlannerState
import com.trailcompanion.vn.core.model.RouteStop
import com.trailcompanion.vn.core.model.SystemHealthState
import com.trailcompanion.vn.core.model.TrailTrack
import com.trailcompanion.vn.core.model.VnMotoSpeedPreset
import com.trailcompanion.vn.core.storage.LocalStoreDatabase
import com.trailcompanion.vn.core.util.GeoMath
import com.trailcompanion.vn.location.RideLocationTracker
import com.trailcompanion.vn.location.RideTrackingForegroundService
import com.trailcompanion.vn.map.contract.DestinationArrivalDetector
import com.trailcompanion.vn.map.contract.DynamicSpeedZoomController
import com.trailcompanion.vn.map.contract.MapEngineKind
import com.trailcompanion.vn.map.contract.NavigationCameraConfig
import com.trailcompanion.vn.map.contract.OsmTileStyle
import com.trailcompanion.vn.map.contract.RideMapRenderState
import com.trailcompanion.vn.map.osmdroid.OfflineTileDownloader
import com.trailcompanion.vn.obd.BleScannedDevice
import com.trailcompanion.vn.obd.DnTuningBleObdModule
import com.trailcompanion.vn.obd.ObdDiagnosticState
import com.trailcompanion.vn.obd.ObdModuleContract
import com.trailcompanion.vn.obd.ObdVehicleTelemetry
import com.trailcompanion.vn.obd.VehicleFloatingWindowService
import com.trailcompanion.vn.obd.VehicleMonitorConfig
import com.trailcompanion.vn.obd.VehicleTelemetryHub
import com.trailcompanion.vn.parser.GoogleDriveTrailImporter
import com.trailcompanion.vn.parser.TrailFileParser
import com.trailcompanion.vn.routing.AutoMotoSpeedLimitResult
import com.trailcompanion.vn.routing.AutoReroutingService
import com.trailcompanion.vn.routing.OfflineRoutingUnavailableException
import com.trailcompanion.vn.routing.PlaceSearchAndRoutingService
import com.trailcompanion.vn.routing.RoadSpeedLimitService
import com.trailcompanion.vn.safety.EmergencyCallHelper
import com.trailcompanion.vn.safety.GyroCrashDetector
import com.trailcompanion.vn.safety.SystemHealthMonitor
import com.trailcompanion.vn.sync.AesGcmCrypto
import com.trailcompanion.vn.sync.ContactsInviteHelper
import com.trailcompanion.vn.sync.GroupRoomState
import com.trailcompanion.vn.sync.MqttGroupSyncManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val localDb = LocalStoreDatabase(appContext)
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val hudJson = Json { ignoreUnknownKeys = true }

    val locationTracker = RideLocationTracker(appContext)
    val groupSyncManager = MqttGroupSyncManager(localDb, viewModelScope)
    val bleObdModule: DnTuningBleObdModule = VehicleTelemetryHub.getOrCreateModule(appContext)
    val obdModule: ObdModuleContract = bleObdModule
    private var lastFuelGpsPoint: GeoPoint3D? = null

    val systemHealthMonitor = SystemHealthMonitor(
        context = appContext,
        scope = viewModelScope,
        onNetworkRestored = { groupSyncManager.flushOfflineOutbox() }
    )

    val crashDetector = GyroCrashDetector(
        context = appContext,
        scope = viewModelScope,
        onEmergencyCountdownFinished = { phoneNumber, reason ->
            handleEmergencyTriggered(phoneNumber, reason)
        }
    )

    private val _activeDynamicMap = MutableStateFlow<DynamicTrailMap?>(null)
    private val _selectedRouteIndex = MutableStateFlow(0)
    private val _showAllMapRoutesOverview = MutableStateFlow(false)

    private val _savedDynamicMaps = MutableStateFlow<List<DynamicTrailMap>>(emptyList())
    val savedDynamicMaps: StateFlow<List<DynamicTrailMap>> = _savedDynamicMaps.asStateFlow()

    private val _isEnrichingElevation = MutableStateFlow(false)
    val isEnrichingElevation: StateFlow<Boolean> = _isEnrichingElevation.asStateFlow()

    private val _routeSelectorPromptToken = MutableStateFlow(0)
    val routeSelectorPromptToken: StateFlow<Int> = _routeSelectorPromptToken.asStateFlow()

    private val _hudConfig = MutableStateFlow(loadSavedHudConfig())
    val hudConfig: StateFlow<MapHudConfig> = _hudConfig.asStateFlow()

    private val _activeTrack = MutableStateFlow<TrailTrack?>(null)
    val activeTrack: StateFlow<TrailTrack?> = _activeTrack.asStateFlow()

    private val _engineKind = MutableStateFlow(MapEngineKind.OSMDROID_2D)
    val engineKind: StateFlow<MapEngineKind> = _engineKind.asStateFlow()

    private val _tileStyle = MutableStateFlow(loadSavedTileStyle())
    val tileStyle: StateFlow<OsmTileStyle> = _tileStyle.asStateFlow()

    private val _isBottomPanelExpanded = MutableStateFlow(
        prefs.getBoolean(KEY_BOTTOM_PANEL_EXPANDED, false)
    )
    val isBottomPanelExpanded: StateFlow<Boolean> = _isBottomPanelExpanded.asStateFlow()

    private val _isBottomNavVisible = MutableStateFlow(
        prefs.getBoolean(KEY_BOTTOM_NAV_VISIBLE, true)
    )
    val isBottomNavVisible: StateFlow<Boolean> = _isBottomNavVisible.asStateFlow()

    private val _isLandscapeMode = MutableStateFlow(false)
    val isLandscapeMode: StateFlow<Boolean> = _isLandscapeMode.asStateFlow()

    private val _offlineCacheStatus = MutableStateFlow(OfflineCacheStatus())
    val offlineCacheStatus: StateFlow<OfflineCacheStatus> = _offlineCacheStatus.asStateFlow()
    private var offlineDownloadJob: Job? = null

    // Tự động nhận diện giới hạn tốc độ theo tuyến đường cho xe máy (OSM Overpass + cache khoảng cách)
    private val _roadAutoSpeedLimit = MutableStateFlow<AutoMotoSpeedLimitResult?>(null)
    private var lastAutoSpeedQueryPoint: GeoPoint3D? = null
    private var lastAutoSpeedQueryMs: Long = 0L
    private var autoSpeedQueryJob: Job? = null

    private val _obstacleVisibilityMode = MutableStateFlow(loadSavedObstacleMode())
    private val _dynamicAlertRadiusMeters = MutableStateFlow(loadSavedDynamicRadiusMeters())

    private val _followMyLocation = MutableStateFlow(false)
    private val _isTripNavigationActive = MutableStateFlow(false)
    private val _isHeadingLockEnabled = MutableStateFlow(false)
    private val _tripStartToken = MutableStateFlow(0)
    private val _fitRouteToken = MutableStateFlow(0)
    private val _recenterToken = MutableStateFlow(0)
    private val _zoomInToken = MutableStateFlow(0)
    private val _zoomOutToken = MutableStateFlow(0)
    private val _dynamicZoomState = MutableStateFlow<Pair<Double?, Int>>(null to 0)
    private val _focusPointState = MutableStateFlow<Pair<GeoPoint3D?, Int>>(null to 0)

    private val dynamicSpeedZoomController = DynamicSpeedZoomController()
    private val destinationArrivalDetector = DestinationArrivalDetector()
    private val _autoRerouteUiState = MutableStateFlow(AutoRerouteUiState())
    val autoRerouteUiState: StateFlow<AutoRerouteUiState> = _autoRerouteUiState.asStateFlow()
    private var lastAutoRerouteAttemptMs: Long = 0L
    private var autoRerouteJob: Job? = null
    private var uTurnJob: Job? = null

    private val _visibleMapBounds = MutableStateFlow<MapVisibleBounds?>(null)
    val visibleMapBounds: StateFlow<MapVisibleBounds?> = _visibleMapBounds.asStateFlow()

    private val _isImportingFromDrive = MutableStateFlow(false)
    val isImportingFromDrive: StateFlow<Boolean> = _isImportingFromDrive.asStateFlow()

    private val _routePlannerState = MutableStateFlow(RoutePlannerState())
    val routePlannerState: StateFlow<RoutePlannerState> = _routePlannerState.asStateFlow()

    private val _rideProgress = MutableStateFlow(RideProgressStats())
    val rideProgress: StateFlow<RideProgressStats> = _rideProgress.asStateFlow()

    private val _photoRecords = MutableStateFlow<List<CapturedPhotoRecord>>(emptyList())
    val photoRecords: StateFlow<List<CapturedPhotoRecord>> = _photoRecords.asStateFlow()

    private val _savedBuddies = MutableStateFlow<List<ContactBuddy>>(emptyList())
    val savedBuddies: StateFlow<List<ContactBuddy>> = _savedBuddies.asStateFlow()

    private val _isCapturingPhoto = MutableStateFlow(false)
    val isCapturingPhoto: StateFlow<Boolean> = _isCapturingPhoto.asStateFlow()

    private val _toastBanner = MutableStateFlow<String?>(null)
    val toastBanner: StateFlow<String?> = _toastBanner.asStateFlow()

    private val _isBackgroundServiceActive = MutableStateFlow(false)
    val isBackgroundServiceActive: StateFlow<Boolean> = _isBackgroundServiceActive.asStateFlow()

    val roomState: StateFlow<GroupRoomState> = groupSyncManager.roomState
    val safetyState: StateFlow<MotionSafetyState> = crashDetector.safetyState
    val healthState: StateFlow<SystemHealthState> = systemHealthMonitor.healthState
    val obdState: StateFlow<ObdVehicleTelemetry> = obdModule.telemetryState
    val obdDiagnosticState: StateFlow<ObdDiagnosticState> = bleObdModule.diagnosticState
    val vehicleConfig: StateFlow<VehicleMonitorConfig> = bleObdModule.config
    val scannedBleDevices: StateFlow<List<BleScannedDevice>> = bleObdModule.scannedDevices
    val isBleScanning: StateFlow<Boolean> = bleObdModule.isScanning
    val isFloatingWindowActive: StateFlow<Boolean> = VehicleTelemetryHub.isFloatingWindowActive

    val allObstacles: StateFlow<List<ObstacleAlert>> = combine(
        _activeTrack,
        groupSyncManager.roomState
    ) { track, room ->
        (room.teamObstacles + track?.predictedHazards.orEmpty()).distinctBy { it.id }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val visibleObstacles: StateFlow<List<ObstacleAlert>> = combine(
        allObstacles,
        _obstacleVisibilityMode,
        _dynamicAlertRadiusMeters,
        locationTracker.latestReading,
        _activeTrack
    ) { obstacles, mode, radiusMeters, reading, track ->
        val referencePoint = reading?.point ?: track?.points?.firstOrNull()
        GeoMath.filterObstaclesForVisibility(
            allObstacles = obstacles,
            mode = mode,
            referenceLocation = referencePoint,
            dynamicRadiusMeters = radiusMeters.toDouble()
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private data class CameraControlState(
        val followMyLocation: Boolean,
        val isTripNavigationActive: Boolean,
        val isHeadingLockEnabled: Boolean,
        val headingDegrees: Float,
        val tripStartToken: Int,
        val fitRouteToken: Int,
        val recenterToken: Int,
        val zoomInToken: Int,
        val zoomOutToken: Int,
        val dynamicZoomTargetLevel: Double?,
        val dynamicZoomToken: Int,
        val uTurnTargetPoint: GeoPoint3D?,
        val uTurnTargetLabel: String?,
        val focusPoint: GeoPoint3D?,
        val focusPointToken: Int
    )

    private val effectiveHeadingDegrees: StateFlow<Float> = combine(
        locationTracker.headingDegrees,
        locationTracker.hasLiveHeading,
        _rideProgress
    ) { liveHeading, hasLive, progress ->
        if (hasLive) {
            liveHeading
        } else {
            progress.tripNavigationHint?.routeForwardBearingDegrees ?: 0f
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, 0f)

    private data class TripHeadingControl(
        val tripActive: Boolean,
        val headingLock: Boolean,
        val heading: Float,
        val tripStartTok: Int,
        val fitRouteTok: Int
    )

    private val tripNavControlState = combine(
        _isTripNavigationActive,
        _isHeadingLockEnabled,
        effectiveHeadingDegrees,
        _tripStartToken,
        _fitRouteToken
    ) { active, headingLock, heading, startTok, fitTok ->
        TripHeadingControl(active, headingLock, heading, startTok, fitTok)
    }

    private data class ZoomAndUTurnSignals(
        val zoomIn: Int,
        val zoomOut: Int,
        val dynamicZoomTarget: Double?,
        val dynamicZoomToken: Int,
        val uTurnPoint: GeoPoint3D?,
        val uTurnLabel: String?
    )

    private val zoomAndUTurnSignals = combine(
        _zoomInToken,
        _zoomOutToken,
        _dynamicZoomState,
        _autoRerouteUiState
    ) { zoomIn, zoomOut, (dynTarget, dynTok), rerouteUi ->
        ZoomAndUTurnSignals(
            zoomIn = zoomIn,
            zoomOut = zoomOut,
            dynamicZoomTarget = dynTarget,
            dynamicZoomToken = dynTok,
            uTurnPoint = rerouteUi.activeUTurnGuidance?.targetPoint,
            uTurnLabel = rerouteUi.activeUTurnGuidance?.labelVn
        )
    }

    private val cameraControlState = combine(
        _followMyLocation,
        tripNavControlState,
        _recenterToken,
        zoomAndUTurnSignals,
        _focusPointState
    ) { follow, nav, recenter, zoomUturn, (focusPt, focusTok) ->
        CameraControlState(
            followMyLocation = follow,
            isTripNavigationActive = nav.tripActive,
            isHeadingLockEnabled = nav.headingLock,
            headingDegrees = nav.heading,
            tripStartToken = nav.tripStartTok,
            fitRouteToken = nav.fitRouteTok,
            recenterToken = recenter,
            zoomInToken = zoomUturn.zoomIn,
            zoomOutToken = zoomUturn.zoomOut,
            dynamicZoomTargetLevel = zoomUturn.dynamicZoomTarget,
            dynamicZoomToken = zoomUturn.dynamicZoomToken,
            uTurnTargetPoint = zoomUturn.uTurnPoint,
            uTurnTargetLabel = zoomUturn.uTurnLabel,
            focusPoint = focusPt,
            focusPointToken = focusTok
        )
    }

    private val dynamicMapUiState = combine(
        _activeDynamicMap,
        _selectedRouteIndex,
        _showAllMapRoutesOverview
    ) { map, idx, overview ->
        Triple(map, idx, overview)
    }

    val mapRenderState: StateFlow<RideMapRenderState> = combine(
        combine(_engineKind, _tileStyle, _activeTrack) { e, t, tr -> Triple(e, t, tr) },
        combine(locationTracker.latestReading, groupSyncManager.roomState, visibleObstacles) { loc, room, visibleObs ->
            Triple(loc?.point, room.members, visibleObs)
        },
        combine(_photoRecords, cameraControlState, _routePlannerState) { photos, cam, planner ->
            Triple(photos, cam, planner)
        },
        combine(allObstacles, _obstacleVisibilityMode, _dynamicAlertRadiusMeters) { allObs, mode, radius ->
            Triple(allObs.size, mode, radius)
        },
        dynamicMapUiState
    ) { (engine, style, track), (myPoint, members, visibleObs), (photos, cam, planner), (totalObsCount, mode, radius), (dynMap, routeIdx, showOverview) ->
        RideMapRenderState(
            engineKind = engine,
            tileStyle = style,
            activeDynamicMap = dynMap,
            selectedRouteIndex = routeIdx,
            showAllMapRoutesOverview = showOverview,
            activeTrack = track,
            myLocation = myPoint,
            groupMembers = members,
            obstacles = visibleObs,
            totalObstacleCount = totalObsCount,
            obstacleVisibilityMode = mode,
            dynamicAlertRadiusMeters = radius,
            plannedStartStop = planner.start,
            plannedIntermediateStops = planner.intermediates,
            plannedDestinationStop = planner.destination,
            isPickingMapPoint = planner.isPickingOnMap,
            photoRecords = photos,
            followMyLocation = cam.followMyLocation,
            isTripNavigationActive = cam.isTripNavigationActive,
            isHeadingLockEnabled = cam.isHeadingLockEnabled,
            headingDegrees = cam.headingDegrees,
            tripStartRequestToken = cam.tripStartToken,
            fitRouteRequestToken = cam.fitRouteToken,
            recenterRequestToken = cam.recenterToken,
            zoomInRequestToken = cam.zoomInToken,
            zoomOutRequestToken = cam.zoomOutToken,
            dynamicZoomTargetLevel = cam.dynamicZoomTargetLevel,
            dynamicZoomRequestToken = cam.dynamicZoomToken,
            uTurnTargetPoint = cam.uTurnTargetPoint,
            uTurnTargetLabel = cam.uTurnTargetLabel,
            focusPoint = cam.focusPoint,
            focusPointToken = cam.focusPointToken
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, RideMapRenderState())

    init {
        systemHealthMonitor.start()
        crashDetector.startMonitoring()
        loadInitialData()
        observeGpsUpdates()
        observeRideProgressUpdates()
    }

    private fun loadSavedTileStyle(): OsmTileStyle {
        val raw = prefs.getString(KEY_TILE_STYLE, OsmTileStyle.STANDARD_STREET.name)
        return OsmTileStyle.entries.firstOrNull { it.name == raw }
            ?: OsmTileStyle.STANDARD_STREET
    }

    private fun loadSavedObstacleMode(): ObstacleVisibilityMode {
        val raw = prefs.getString(KEY_OBSTACLE_MODE, ObstacleVisibilityMode.DYNAMIC_NEARBY.name)
        return ObstacleVisibilityMode.entries.firstOrNull { it.name == raw }
            ?: ObstacleVisibilityMode.DYNAMIC_NEARBY
    }

    private fun loadSavedDynamicRadiusMeters(): Int {
        val saved = prefs.getInt(KEY_DYNAMIC_RADIUS_METERS, DEFAULT_DYNAMIC_RADIUS_METERS)
        return if (saved in ALLOWED_DYNAMIC_RADII_METERS) saved else DEFAULT_DYNAMIC_RADIUS_METERS
    }

    private fun loadInitialData() {
        viewModelScope.launch(Dispatchers.IO) {
            _photoRecords.value = localDb.loadPhotoRecords()
            _savedBuddies.value = localDb.loadBuddies()
            val savedMaps = localDb.loadSavedDynamicMaps()
            _savedDynamicMaps.value = savedMaps
            refreshOfflineCacheSizeInternal()

            // BUG-004 + Smaller item: Luôn khôi phục đúng tuyến cuối cùng (kể cả khi người dùng chủ động chọn cung mẫu)
            if (_activeTrack.value == null) {
                val lastMapId = prefs.getString(KEY_LAST_ACTIVE_MAP_ID, null)
                val lastRouteIdx = prefs.getInt(KEY_LAST_SELECTED_ROUTE_INDEX, 0)
                val restoredMap = when (lastMapId) {
                    SAMPLE_DALAT_MAP_KEY -> null
                    null -> savedMaps.firstOrNull()
                    else -> savedMaps.firstOrNull { it.id == lastMapId } ?: savedMaps.firstOrNull()
                }

                if (restoredMap != null && restoredMap.routes.isNotEmpty()) {
                    applyDynamicTrailMap(
                        map = restoredMap,
                        saveOffline = false,
                        autoPromptIfMultiRoute = false,
                        initialRouteIndex = lastRouteIdx.coerceIn(0, restoredMap.routes.lastIndex),
                        persistAsLastActive = false
                    )
                } else {
                    TrailFileParser.loadSampleDalatDynamicMap(appContext)
                        .onSuccess { sampleMap ->
                            applyDynamicTrailMap(
                                map = sampleMap,
                                saveOffline = false,
                                autoPromptIfMultiRoute = false,
                                persistAsLastActive = false
                            )
                        }
                }
            }
        }
    }

    private fun loadSavedHudConfig(): MapHudConfig {
        val schemaVersion = prefs.getInt(KEY_HUD_SCHEMA_VERSION, 1)
        val raw = prefs.getString(KEY_HUD_CONFIG_JSON, null)
        // Khi nâng cấp từ layout cũ (v1 quá dày nút) sang v2 gọn thoáng (BUG-001), áp dụng bố cục mặc định gọn gàng mới
        if (raw == null || schemaVersion < CURRENT_HUD_SCHEMA_VERSION) {
            val fresh = MapHudConfig()
            prefs.edit().putInt(KEY_HUD_SCHEMA_VERSION, CURRENT_HUD_SCHEMA_VERSION).apply()
            persistHudConfig(fresh)
            return fresh
        }
        return runCatching {
            val decoded = hudJson.decodeFromString<MapHudConfig>(raw)
            val mergedWidgets = MapHudConfig.defaultWidgets().toMutableMap()
            mergedWidgets.putAll(decoded.widgets)
            decoded.copy(
                widgets = mergedWidgets,
                isEditLayoutMode = false,
                speedLimitKmh = decoded.speedLimitKmh.coerceIn(30, 120)
            )
        }.getOrDefault(MapHudConfig())
    }

    private fun persistHudConfig(config: MapHudConfig) {
        val storable = config.copy(isEditLayoutMode = false)
        runCatching {
            prefs.edit().putString(KEY_HUD_CONFIG_JSON, hudJson.encodeToString(storable)).apply()
        }
    }

    fun setHudWidgetVisible(id: HudWidgetId, visible: Boolean) {
        _hudConfig.update { current ->
            val updated = current.widgets.toMutableMap()
            val curLayout = current.layoutOf(id)
            updated[id.name] = curLayout.copy(visible = visible)
            current.copy(widgets = updated).also(::persistHudConfig)
        }
    }

    fun moveHudWidget(id: HudWidgetId, offsetXFraction: Float, offsetYFraction: Float) {
        _hudConfig.update { current ->
            val updated = current.widgets.toMutableMap()
            val curLayout = current.layoutOf(id)
            updated[id.name] = curLayout.copy(
                offsetXFraction = offsetXFraction.coerceIn(0f, 0.82f),
                offsetYFraction = offsetYFraction.coerceIn(0f, 0.78f)
            )
            current.copy(widgets = updated).also(::persistHudConfig)
        }
    }

    fun scaleHudWidget(id: HudWidgetId, scale: Float) {
        _hudConfig.update { current ->
            val updated = current.widgets.toMutableMap()
            val curLayout = current.layoutOf(id)
            updated[id.name] = curLayout.copy(
                scale = scale.coerceIn(MapHudConfig.MIN_SCALE, MapHudConfig.MAX_SCALE)
            )
            current.copy(widgets = updated).also(::persistHudConfig)
        }
    }

    fun setHudEditLayoutMode(enabled: Boolean) {
        _hudConfig.update { it.copy(isEditLayoutMode = enabled) }
    }

    fun setShowTopHeaderBar(show: Boolean) {
        _hudConfig.update { current ->
            current.copy(showTopHeaderBar = show).also(::persistHudConfig)
        }
    }

    fun setMapButtonScale(scale: Float) {
        val clamped = scale.coerceIn(MapHudConfig.MIN_BUTTON_SCALE, MapHudConfig.MAX_BUTTON_SCALE)
        _hudConfig.update { current ->
            current.copy(mapButtonScale = clamped).also(::persistHudConfig)
        }
    }

    fun setMapButtonOpacity(opacity: Float) {
        val clamped = opacity.coerceIn(MapHudConfig.MIN_BUTTON_OPACITY, MapHudConfig.MAX_BUTTON_OPACITY)
        _hudConfig.update { current ->
            current.copy(mapButtonOpacity = clamped).also(::persistHudConfig)
        }
    }

    fun updateVisibleMapBounds(bounds: MapVisibleBounds) {
        _visibleMapBounds.value = bounds
    }

    fun setBottomPanelExpanded(expanded: Boolean) {
        _isBottomPanelExpanded.value = expanded
        prefs.edit().putBoolean(KEY_BOTTOM_PANEL_EXPANDED, expanded).apply()
    }

    fun setBottomNavVisible(visible: Boolean) {
        _isBottomNavVisible.value = visible
        prefs.edit().putBoolean(KEY_BOTTOM_NAV_VISIBLE, visible).apply()
    }

    fun toggleLandscapeMode() {
        _isLandscapeMode.update { !it }
    }

    fun refreshOfflineCacheSize() {
        viewModelScope.launch(Dispatchers.IO) {
            refreshOfflineCacheSizeInternal()
        }
    }

    private fun refreshOfflineCacheSizeInternal() {
        val sizeMb = OfflineTileDownloader.getCurrentCacheSizeMb(appContext)
        _offlineCacheStatus.update { it.copy(cacheSizeMb = sizeMb) }
    }

    fun downloadOfflineMapArea(
        bounds: OfflineTileDownloader.OfflineAreaBounds,
        includeBothStyles: Boolean
    ) {
        if (_offlineCacheStatus.value.isDownloading) return
        val styles = if (includeBothStyles) {
            listOf(OsmTileStyle.STANDARD_STREET, OsmTileStyle.OPEN_TOPO_CONTOUR)
        } else {
            listOf(_tileStyle.value)
        }
        offlineDownloadJob?.cancel()
        offlineDownloadJob = viewModelScope.launch {
            _offlineCacheStatus.update {
                it.copy(
                    isDownloading = true,
                    progressCurrent = 0,
                    progressTotal = OfflineTileDownloader.estimateTileCount(bounds, styles.size),
                    statusMessage = "Đang tải bản đồ offline: ${bounds.labelVn}..."
                )
            }
            OfflineTileDownloader.downloadArea(
                context = appContext,
                bounds = bounds,
                styles = styles,
                onProgress = { done, total ->
                    _offlineCacheStatus.update {
                        it.copy(progressCurrent = done, progressTotal = total)
                    }
                }
            ).onSuccess { count ->
                val newSize = OfflineTileDownloader.getCurrentCacheSizeMb(appContext)
                _offlineCacheStatus.value = OfflineCacheStatus(
                    isDownloading = false,
                    progressCurrent = count,
                    progressTotal = count,
                    cacheSizeMb = newSize,
                    statusMessage = "Đã tải xong $count ô bản đồ (${String.format("%.1f", newSize)} MB)!"
                )
                showMessage("Đã tải xong bản đồ Offline cho '${bounds.labelVn}'!")
            }.onFailure { err ->
                val newSize = OfflineTileDownloader.getCurrentCacheSizeMb(appContext)
                _offlineCacheStatus.value = OfflineCacheStatus(
                    isDownloading = false,
                    cacheSizeMb = newSize,
                    statusMessage = err.localizedMessage ?: "Không tải được bản đồ offline (kiểm tra mạng)."
                )
                showMessage("Tải bản đồ Offline thất bại: kiểm tra kết nối mạng.")
            }
        }
    }

    fun cancelOfflineMapDownload() {
        offlineDownloadJob?.cancel()
        offlineDownloadJob = null
        viewModelScope.launch(Dispatchers.IO) {
            val sizeMb = OfflineTileDownloader.getCurrentCacheSizeMb(appContext)
            _offlineCacheStatus.value = OfflineCacheStatus(
                isDownloading = false,
                cacheSizeMb = sizeMb,
                statusMessage = "Đã dừng tải bản đồ offline."
            )
        }
    }

    fun clearOfflineMapCache() {
        offlineDownloadJob?.cancel()
        offlineDownloadJob = null
        viewModelScope.launch(Dispatchers.IO) {
            OfflineTileDownloader.clearOfflineTileCache(appContext)
            _offlineCacheStatus.value = OfflineCacheStatus(
                isDownloading = false,
                cacheSizeMb = 0.0,
                statusMessage = "Đã xóa toàn bộ bộ đệm bản đồ offline."
            )
            showMessage("Đã xóa bộ nhớ đệm bản đồ offline")
        }
    }

    fun setSpeedLimitKmh(limitKmh: Int) {
        val clamped = limitKmh.coerceIn(30, 120)
        _hudConfig.update { current ->
            current.copy(
                speedLimitKmh = clamped,
                autoSpeedLimitEnabled = false
            ).also(::persistHudConfig)
        }
        showMessage("Giới hạn tốc độ chỉnh tay: $clamped km/h (bật lại AUTO trong Tùy biến HUD)")
    }

    fun setAutoSpeedLimitEnabled(enabled: Boolean) {
        _hudConfig.update { current ->
            current.copy(autoSpeedLimitEnabled = enabled).also(::persistHudConfig)
        }
        if (enabled) {
            lastAutoSpeedQueryPoint = null
            lastAutoSpeedQueryMs = 0L
            locationTracker.latestReading.value?.point?.let { maybeRefreshAutoRoadSpeedLimit(it, force = true) }
            showMessage("Đã bật Tự động nhảy tốc độ báo động theo tuyến đường (Xe máy)")
        } else {
            showMessage("Đã chuyển sang chỉnh tay giới hạn tốc độ (${_hudConfig.value.speedLimitKmh} km/h)")
        }
    }

    fun cycleVnSpeedLimitPreset() {
        val presets = VnMotoSpeedPreset.entries.map { it.speedKmh }
        val current = if (_hudConfig.value.autoSpeedLimitEnabled && _rideProgress.value.autoSpeedLimitKmh != null) {
            _rideProgress.value.autoSpeedLimitKmh!!
        } else {
            _hudConfig.value.speedLimitKmh
        }
        val next = presets.firstOrNull { it > current } ?: presets.first()
        setSpeedLimitKmh(next)
    }

    fun setSpeedAlertSoundEnabled(enabled: Boolean) {
        _hudConfig.update { current ->
            current.copy(speedAlertSoundEnabled = enabled).also(::persistHudConfig)
        }
    }

    fun resetHudConfigToDefault() {
        val reset = MapHudConfig(
            widgets = MapHudConfig.defaultWidgets(),
            isEditLayoutMode = false,
            showTopHeaderBar = true,
            autoSpeedLimitEnabled = true,
            speedLimitKmh = 60,
            speedAlertSoundEnabled = true,
            mapButtonScale = 1.0f,
            mapButtonOpacity = 0.72f
        )
        _hudConfig.value = reset
        persistHudConfig(reset)
        showMessage("Đã đặt lại bố cục HUD gọn gàng mặc định!")
    }

    private fun maybeRefreshAutoRoadSpeedLimit(point: GeoPoint3D, force: Boolean = false) {
        if (!_hudConfig.value.autoSpeedLimitEnabled) return
        if (!healthState.value.hasNetworkConnection) return
        val now = System.currentTimeMillis()
        val prevPt = lastAutoSpeedQueryPoint
        val movedMeters = prevPt?.let { GeoMath.distanceMeters(it, point) } ?: Double.MAX_VALUE
        if (!force && movedMeters < 220.0 && (now - lastAutoSpeedQueryMs) < 18_000L) return
        if (autoSpeedQueryJob?.isActive == true) return

        lastAutoSpeedQueryPoint = point
        lastAutoSpeedQueryMs = now
        autoSpeedQueryJob = viewModelScope.launch {
            RoadSpeedLimitService.fetchMotoSpeedLimitForLocation(point)
                .onSuccess { result ->
                    if (result != null) {
                        _roadAutoSpeedLimit.value = result
                    }
                }
        }
    }

    private fun observeGpsUpdates() {
        viewModelScope.launch {
            locationTracker.latestReading.collect { reading ->
                if (reading != null) {
                    crashDetector.updateCurrentSpeedKmh(reading.speedKmh)
                    val prev = lastFuelGpsPoint
                    val deltaMeters = if (prev != null) {
                        GeoMath.distanceMeters(prev, reading.point)
                    } else {
                        0.0
                    }
                    lastFuelGpsPoint = reading.point
                    // Cập nhật tốc độ & quãng đường tiêu thụ xăng cục bộ (KHÔNG gửi dữ liệu ECU lên nhóm)
                    bleObdModule.onGpsRideUpdate(reading.speedKmh, deltaMeters)

                    groupSyncManager.publishMyLocation(
                        point = reading.point,
                        speedKmh = reading.speedKmh,
                        batteryPercent = healthState.value.batteryPercent
                    )
                    maybeRefreshAutoRoadSpeedLimit(reading.point)
                    handleActiveNavigationGpsTick(reading.point, reading.speedKmh)
                }
            }
        }
    }

    /**
     * Xử lý toàn bộ logic điều hướng theo thời gian thực trên mỗi mẫu GPS khi đang bật Trip Navigation:
     * 1. Tự động kết thúc (Auto-Stop) khi đã đến Điểm cuối (Destination).
     * 2. Tự động zoom theo tốc độ (Dynamic Speed-based Zoom có vùng đệm 40–50 km/h).
     * 3. Tự động xóa ghim Quay đầu khi đã đi qua điểm quay đầu.
     * 4. Tự động tìm lại tuyến mới (Auto-Rerouting) khi đi lệch tuyến > 40m.
     */
    private fun handleActiveNavigationGpsTick(currentPoint: GeoPoint3D, speedKmh: Float) {
        if (!_isTripNavigationActive.value) return
        val nowMs = System.currentTimeMillis()
        val track = _activeTrack.value

        // 1. Tự động kết thúc điều hướng khi đã tới Điểm cuối (Destination)
        if (track != null && track.points.size >= 2) {
            val remainingDist = _rideProgress.value.remainingDistanceMeters
            if (destinationArrivalDetector.update(currentPoint, remainingDist)) {
                stopTripNavigation(arrivedAtDestination = true)
                return
            }
        }

        // 2. Tự động zoom theo tốc độ khi đang bám theo vị trí (auto-follow)
        if (_followMyLocation.value) {
            val newZoom = dynamicSpeedZoomController.onSpeedSample(speedKmh, nowMs)
            if (newZoom != null) {
                _dynamicZoomState.update { (_, tok) -> newZoom to (tok + 1) }
            }
        }

        // 3. Nếu đang dẫn tới điểm Quay đầu (U-turn) và đã đến sát điểm đó (<= 25m) thì chuyển sang theo tuyến mới
        _autoRerouteUiState.value.activeUTurnGuidance?.let { uTurn ->
            if (GeoMath.distanceMeters(currentPoint, uTurn.targetPoint) <= 25.0) {
                _autoRerouteUiState.update { it.copy(activeUTurnGuidance = null) }
                showMessage("Đã đến điểm quay đầu — tiếp tục dẫn đường theo tuyến mới!")
            }
        }

        // 4. Tự động tìm lại tuyến (Auto-Rerouting) khi đi lệch tuyến > 40m
        if (track != null && !track.isStraightLineFallback && track.points.size >= 2) {
            maybeTriggerAutoRerouteIfOffRoute(currentPoint, track, nowMs)
        }
    }

    private fun computeMinDistanceToTrackMeters(point: GeoPoint3D, track: TrailTrack): Double {
        val pts = track.points
        if (pts.isEmpty()) return 0.0
        if (pts.size == 1) return GeoMath.distanceMeters(point, pts[0])
        var minDist = Double.MAX_VALUE
        for (i in 1 until pts.size) {
            val segDist = GeoMath.distancePointToSegmentMeters(point, pts[i - 1], pts[i])
            if (segDist < minDist) minDist = segDist
        }
        return minDist
    }

    private fun maybeTriggerAutoRerouteIfOffRoute(
        currentPoint: GeoPoint3D,
        track: TrailTrack,
        nowMs: Long
    ) {
        if (!healthState.value.hasNetworkConnection) return
        if (autoRerouteJob?.isActive == true || uTurnJob?.isActive == true) return
        if (nowMs - lastAutoRerouteAttemptMs < NavigationCameraConfig.AUTO_REROUTE_COOLDOWN_MS) return

        val offRouteMeters = computeMinDistanceToTrackMeters(currentPoint, track)
        if (offRouteMeters <= NavigationCameraConfig.OFF_ROUTE_REROUTE_THRESHOLD_METERS) return

        val planner = _routePlannerState.value
        val destinationPoint = planner.destination?.point ?: track.points.lastOrNull() ?: return
        val destinationName = planner.destination?.name ?: track.name
        // Không tìm lại tuyến nếu đã đứng sát điểm cuối
        if (GeoMath.distanceMeters(currentPoint, destinationPoint) <= NavigationCameraConfig.DESTINATION_ARRIVAL_RADIUS_METERS * 1.5) {
            return
        }

        // Giữ lại các điểm dừng giữa chưa đi qua (cách hiện tại > 80m và gần đích hơn hoặc chưa qua)
        val remainingIntermediates = planner.intermediates.filter { stop ->
            GeoMath.distanceMeters(currentPoint, stop.point) > 80.0
        }

        lastAutoRerouteAttemptMs = nowMs
        _autoRerouteUiState.update { it.copy(isRerouting = true) }

        autoRerouteJob = viewModelScope.launch {
            AutoReroutingService.calculatePriorityReroute(
                currentLocation = currentPoint,
                remainingStops = remainingIntermediates,
                destination = destinationPoint,
                destinationName = destinationName
            ).onSuccess { result ->
                if (_isTripNavigationActive.value) {
                    _activeTrack.value = result.newTrack
                    destinationArrivalDetector.reset(result.newTrack, destinationPoint)
                    _autoRerouteUiState.update {
                        it.copy(
                            isRerouting = false,
                            narrowRoadAlert = result.narrowRoadAlert,
                            activeUTurnGuidance = null,
                            lastRerouteSummaryVn = result.selectedCandidate.selectionPriorityReasonVn
                        )
                    }
                    showMessage(
                        "🔄 Đã tự động nhảy sang tuyến mới (${GeoMath.formatDistance(result.newTrack.totalDistanceMeters)}) • ${result.selectedCandidate.selectionPriorityReasonVn}"
                    )
                } else {
                    _autoRerouteUiState.update { it.copy(isRerouting = false) }
                }
            }.onFailure {
                _autoRerouteUiState.update { it.copy(isRerouting = false) }
            }
        }
    }

    /**
     * Luồng 1 của cảnh báo đường hẹp / chặt hẻm liên tục:
     * Người dùng tắt thông báo -> tiếp tục điều hướng bình thường theo tuyến mới.
     */
    fun dismissNarrowRoadAlert() {
        _autoRerouteUiState.update { it.copy(narrowRoadAlert = null) }
    }

    /**
     * Luồng 2 của cảnh báo đường hẹp / chặt hẻm liên tục:
     * Người dùng bấm nút "Quay đầu" -> tìm điểm quay đầu (U-turn) dễ nhất tiếp theo và điều hướng tới đó.
     */
    fun requestUTurnToEasiestPoint() {
        val currentPoint = locationTracker.latestReading.value?.point
            ?: _rideProgress.value.currentLocation
            ?: _activeTrack.value?.points?.firstOrNull()
        if (currentPoint == null) {
            showMessage("Chưa xác định được vị trí GPS để tìm điểm quay đầu.")
            return
        }
        val heading = effectiveHeadingDegrees.value
        val track = _activeTrack.value
        val planner = _routePlannerState.value
        val destinationPoint = planner.destination?.point ?: track?.points?.lastOrNull()
        val destinationName = planner.destination?.name ?: track?.name.orEmpty()

        autoRerouteJob?.cancel()
        uTurnJob?.cancel()
        _autoRerouteUiState.update {
            it.copy(
                narrowRoadAlert = null,
                isFindingUTurn = true
            )
        }

        uTurnJob = viewModelScope.launch {
            AutoReroutingService.findEasiestUTurnAndReroute(
                currentLocation = currentPoint,
                headingDegrees = heading,
                currentTrack = track,
                destination = destinationPoint,
                destinationName = destinationName
            ).onSuccess { plan ->
                if (_isTripNavigationActive.value) {
                    plan.updatedTrack?.let { newTrack ->
                        _activeTrack.value = newTrack
                        destinationArrivalDetector.reset(newTrack, destinationPoint)
                    }
                    _autoRerouteUiState.update {
                        it.copy(
                            isFindingUTurn = false,
                            activeUTurnGuidance = plan.guidance
                        )
                    }
                    _followMyLocation.value = true
                    _recenterToken.update { it + 1 }
                    showMessage("↩ Điều hướng đến điểm quay đầu dễ nhất: ${plan.guidance.labelVn}")
                } else {
                    _autoRerouteUiState.update { it.copy(isFindingUTurn = false) }
                }
            }.onFailure {
                _autoRerouteUiState.update { it.copy(isFindingUTurn = false) }
                showMessage("Không thể tính điểm quay đầu lúc này, hãy quay đầu ở ngã rẽ rộng tiếp theo.")
            }
        }
    }

    fun cancelUTurnGuidance() {
        _autoRerouteUiState.update { it.copy(activeUTurnGuidance = null) }
    }

    private fun observeRideProgressUpdates() {
        viewModelScope.launch {
            combine(
                combine(
                    locationTracker.latestReading,
                    _activeTrack,
                    visibleObstacles
                ) { reading, track, obs -> Triple(reading, track, obs) },
                combine(
                    _obstacleVisibilityMode,
                    _dynamicAlertRadiusMeters,
                    _roadAutoSpeedLimit
                ) { mode, radius, roadAuto -> Triple(mode, radius, roadAuto) },
                _hudConfig,
                _autoRerouteUiState
            ) { (reading, track, obsForDisplay), (mode, radiusMeters, roadAuto), hud, rerouteUi ->
                val currentPt = reading?.point ?: track?.points?.firstOrNull()
                val baseStats = if (currentPt == null) {
                    RideProgressStats()
                } else {
                    val alertRadius = if (mode == ObstacleVisibilityMode.DYNAMIC_NEARBY) {
                        radiusMeters.toDouble()
                    } else {
                        2_500.0
                    }
                    GeoMath.computeRideProgress(
                        currentLocation = currentPt,
                        speedKmh = reading?.speedKmh ?: 0f,
                        track = track,
                        allObstacles = obsForDisplay,
                        upcomingAlertRadiusMeters = alertRadius,
                        offRouteThresholdMeters = NavigationCameraConfig.OFF_ROUTE_REROUTE_THRESHOLD_METERS,
                        activeUTurnGuidance = rerouteUi.activeUTurnGuidance
                    )
                }

                if (!hud.autoSpeedLimitEnabled) {
                    baseStats
                } else {
                    val baseLimit = roadAuto?.speedLimitKmh ?: hud.speedLimitKmh
                    val terrainOverride = RoadSpeedLimitService.applyTerrainSafetyOverride(
                        baseSpeedLimitKmh = baseLimit,
                        upcomingObstacle = baseStats.nearestUpcomingObstacle,
                        distanceToUpcomingMeters = baseStats.distanceToUpcomingObstacleMeters
                    )
                    val resolved = terrainOverride ?: roadAuto
                    baseStats.copy(
                        autoSpeedLimitKmh = resolved?.speedLimitKmh ?: hud.speedLimitKmh,
                        autoSpeedLimitNoteVn = resolved?.sourceNoteVn ?: "Tự động theo tuyến đường (mặc định ${hud.speedLimitKmh} km/h)",
                        isTerrainSpeedSlowdown = terrainOverride != null
                    )
                }
            }.collect { stats ->
                _rideProgress.value = stats
            }
        }
    }

    fun startGpsTrackingIfPermitted() {
        locationTracker.startTracking()
    }

    fun toggleForegroundRideService(enable: Boolean) {
        if (enable) {
            locationTracker.startTracking()
            RideTrackingForegroundService.start(appContext)
            _isBackgroundServiceActive.value = true
            showMessage("Đã bật chế độ chạy nền giữ GPS khi tắt màn hình")
        } else {
            RideTrackingForegroundService.stop(appContext)
            _isBackgroundServiceActive.value = false
            showMessage("Đã tắt dịch vụ chạy nền")
        }
    }

    private suspend fun applyDynamicTrailMap(
        map: DynamicTrailMap,
        saveOffline: Boolean,
        autoPromptIfMultiRoute: Boolean,
        initialRouteIndex: Int = 0,
        persistAsLastActive: Boolean = true,
        clearPlannedStops: Boolean = true,
        forceFitBounds: Boolean = false
    ) {
        val safeIndex = initialRouteIndex.coerceIn(0, (map.routes.size - 1).coerceAtLeast(0))
        val activeRoute = map.routes.getOrNull(safeIndex) ?: return
        // BUG-024: Xóa ghim Điểm đầu/Đích của tuyến lập trước đó khi nạp một bản đồ khác
        if (clearPlannedStops) {
            _routePlannerState.update {
                it.copy(
                    start = null,
                    intermediates = emptyList(),
                    destination = null,
                    isPickingOnMap = false,
                    canDrawOfflineStraightLine = false
                )
            }
        }
        _activeDynamicMap.value = map
        _selectedRouteIndex.value = safeIndex
        _showAllMapRoutesOverview.value = map.routes.size > 1 && autoPromptIfMultiRoute
        _activeTrack.value = activeRoute
        _followMyLocation.value = false
        if (forceFitBounds) {
            _fitRouteToken.update { it + 1 }
        }

        if (roomState.value.isDemoBuddiesEnabled) {
            groupSyncManager.setDemoBuddiesEnabled(true, activeRoute)
        }
        if (saveOffline) {
            localDb.saveDynamicMap(map)
            _savedDynamicMaps.value = localDb.loadSavedDynamicMaps()
        }
        if (persistAsLastActive) {
            persistLastActiveRoute(map.id, safeIndex)
        }
        if (autoPromptIfMultiRoute && map.routes.size > 1) {
            _routeSelectorPromptToken.update { it + 1 }
        }
        if (!activeRoute.hasElevationData && !activeRoute.isStraightLineFallback) {
            triggerAutoElevationEnrichmentForActiveRoute(silent = true)
        }
    }

    private fun persistLastActiveRoute(mapId: String, routeIndex: Int) {
        prefs.edit()
            .putString(KEY_LAST_ACTIVE_MAP_ID, mapId)
            .putInt(KEY_LAST_SELECTED_ROUTE_INDEX, routeIndex)
            .apply()
    }

    fun selectDynamicRoute(index: Int, exitOverview: Boolean = true) {
        val map = _activeDynamicMap.value ?: return
        if (index !in map.routes.indices) return
        val chosen = map.routes[index]
        _selectedRouteIndex.value = index
        if (exitOverview) {
            _showAllMapRoutesOverview.value = false
        }
        _activeTrack.value = chosen
        _followMyLocation.value = false
        persistLastActiveRoute(map.id, index)
        if (roomState.value.isDemoBuddiesEnabled) {
            groupSyncManager.setDemoBuddiesEnabled(true, chosen)
        }
        showMessage("Đang chọn tuyến ${index + 1}/${map.routes.size}: ${chosen.name} (${GeoMath.formatDistance(chosen.totalDistanceMeters)})")
        if (!chosen.hasElevationData && !chosen.isStraightLineFallback) {
            triggerAutoElevationEnrichmentForActiveRoute(silent = true)
        }
    }

    fun setShowAllMapRoutesOverview(enabled: Boolean) {
        _showAllMapRoutesOverview.value = enabled
    }

    fun openSavedDynamicMap(map: DynamicTrailMap) {
        viewModelScope.launch(Dispatchers.IO) {
            applyDynamicTrailMap(
                map = map,
                saveOffline = false,
                autoPromptIfMultiRoute = map.routes.size > 1
            )
            showMessage("Đã mở bản đồ động offline: ${map.title} (${map.routes.size} tuyến)")
        }
    }

    fun deleteSavedDynamicMap(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            localDb.deleteDynamicMap(id)
            _savedDynamicMaps.value = localDb.loadSavedDynamicMaps()
            showMessage("Đã xóa bản đồ động khỏi thư viện máy")
        }
    }

    fun enrichSelectedRouteElevation() {
        triggerAutoElevationEnrichmentForActiveRoute(silent = false)
    }

    private fun triggerAutoElevationEnrichmentForActiveRoute(silent: Boolean) {
        val map = _activeDynamicMap.value ?: return
        val idx = _selectedRouteIndex.value
        val track = map.routes.getOrNull(idx) ?: return
        if (_isEnrichingElevation.value) return

        _isEnrichingElevation.value = true
        viewModelScope.launch {
            PlaceSearchAndRoutingService.enrichTrackWithRealElevation(track)
                .onSuccess { enriched ->
                    val latestMap = _activeDynamicMap.value
                    if (latestMap != null && latestMap.id == map.id && idx in latestMap.routes.indices) {
                        val updatedRoutes = latestMap.routes.toMutableList()
                        updatedRoutes[idx] = enriched
                        val updatedMap = latestMap.copy(routes = updatedRoutes)
                        _activeDynamicMap.value = updatedMap
                        if (_selectedRouteIndex.value == idx) {
                            _activeTrack.value = enriched
                        }
                        if (_savedDynamicMaps.value.any { it.id == updatedMap.id }) {
                            localDb.saveDynamicMap(updatedMap)
                            _savedDynamicMaps.value = localDb.loadSavedDynamicMaps()
                        }
                        if (!silent && enriched.hasElevationData) {
                            showMessage("Đã nạp cao độ 4 màu cho '${enriched.name}' (đỉnh ${enriched.maxAltitudeMeters.toInt()}m)")
                        }
                    }
                }
                .onFailure {
                    if (!silent) {
                        showMessage("Chưa tải được cao độ trực tuyến (kiểm tra kết nối mạng)")
                    }
                }
            _isEnrichingElevation.value = false
        }
    }

    /**
     * Đẩy tuyến đang chọn (từ KMZ/KML/GPX) sang Trình lập lộ trình để người dùng có thể
     * thêm/bớt điểm dừng ở giữa linh hoạt giống Google Maps.
     */
    fun sendActiveRouteToRoutePlanner() {
        val track = _activeTrack.value ?: return
        if (track.points.size < 2) return
        val startPt = track.points.first()
        val endPt = track.points.last()

        val middleStops = buildList {
            if (track.points.size >= 8) {
                val sampleFractions = if (track.totalDistanceMeters >= 15_000.0) {
                    listOf(0.33, 0.66)
                } else {
                    listOf(0.5)
                }
                sampleFractions.forEachIndexed { idx, frac ->
                    val pt = track.points[(track.points.lastIndex * frac).toInt().coerceIn(1, track.points.lastIndex - 1)]
                    add(
                        RouteStop(
                            id = UUID.randomUUID().toString(),
                            name = "Điểm giữa ${idx + 1} (${track.name.take(18)})",
                            subtitle = "Trích từ tuyến đã chọn",
                            point = pt
                        )
                    )
                }
            }
        }

        _routePlannerState.value = RoutePlannerState(
            start = RouteStop(
                id = UUID.randomUUID().toString(),
                name = "Đầu tuyến: ${track.name}",
                subtitle = String.format(java.util.Locale.US, "%.5f, %.5f", startPt.latitude, startPt.longitude),
                point = startPt
            ),
            intermediates = middleStops,
            destination = RouteStop(
                id = UUID.randomUUID().toString(),
                name = "Cuối tuyến: ${track.name}",
                subtitle = String.format(java.util.Locale.US, "%.5f, %.5f", endPt.latitude, endPt.longitude),
                point = endPt
            ),
            activeTarget = RoutePickTarget.INTERMEDIATE
        )
        showMessage("Đã chuyển tuyến '${track.name}' sang Trình lập lộ trình — bạn có thể thêm/sửa điểm ở giữa!")
    }

    fun importTrailFileFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            TrailFileParser.parseToDynamicMapFromUri(appContext, uri)
                .onSuccess { dynamicMap ->
                    applyDynamicTrailMap(
                        map = dynamicMap,
                        saveOffline = true,
                        autoPromptIfMultiRoute = true
                    )
                    val polygonNote = if (dynamicMap.ignoredPolygonCount > 0) {
                        " • đã bỏ ${dynamicMap.ignoredPolygonCount} vùng vòng lặp"
                    } else {
                        ""
                    }
                    showMessage(
                        "Đã convert ${dynamicMap.sourceFormat.badgeVn} -> Dynamic Map: ${dynamicMap.routes.size} tuyến con$polygonNote"
                    )
                }
                .onFailure { err ->
                    showMessage("Không đọc được file bản đồ: ${err.localizedMessage}")
                }
        }
    }

    fun importTrailFromGoogleDriveLink(rawLink: String, onSuccess: () -> Unit = {}) {
        if (_isImportingFromDrive.value) return
        val trimmed = rawLink.trim()
        if (trimmed.isEmpty()) {
            showMessage("Vui lòng dán link Google Drive hoặc link file GPX/KML/KMZ")
            return
        }
        _isImportingFromDrive.value = true
        viewModelScope.launch {
            GoogleDriveTrailImporter.downloadAndConvertToDynamicMap(trimmed)
                .onSuccess { dynamicMap ->
                    applyDynamicTrailMap(
                        map = dynamicMap,
                        saveOffline = true,
                        autoPromptIfMultiRoute = true
                    )
                    showMessage(
                        "Đã nạp từ Google Drive: ${dynamicMap.title} (${dynamicMap.routes.size} tuyến con)"
                    )
                    onSuccess()
                }
                .onFailure { err ->
                    showMessage(err.localizedMessage ?: "Không tải được bản đồ từ Google Drive")
                }
            _isImportingFromDrive.value = false
        }
    }

    fun reloadSampleDalatRoute() {
        viewModelScope.launch(Dispatchers.IO) {
            TrailFileParser.loadSampleDalatDynamicMap(appContext).onSuccess { sampleMap ->
                applyDynamicTrailMap(
                    map = sampleMap,
                    saveOffline = false,
                    autoPromptIfMultiRoute = false,
                    persistAsLastActive = false,
                    clearPlannedStops = true,
                    forceFitBounds = true
                )
                persistLastActiveRoute(SAMPLE_DALAT_MAP_KEY, 0)
                showMessage("Đã nạp cung mẫu Đèo Prenn - Đà Lạt")
            }
        }
    }

    fun zoomInMap() {
        _zoomInToken.update { it + 1 }
    }

    fun zoomOutMap() {
        _zoomOutToken.update { it + 1 }
    }

    private fun focusMapOn(point: GeoPoint3D) {
        _followMyLocation.value = false
        _focusPointState.update { (_, token) -> point to (token + 1) }
    }

    // --- Lập lộ trình & Tìm kiếm địa điểm (Điểm đầu → Điểm giữa → Điểm cuối) ---

    fun updateRouteSearchQuery(query: String) {
        _routePlannerState.update { it.copy(searchQuery = query, errorMessage = null) }
    }

    fun searchPlacesForRoute(queryOverride: String? = null) {
        val query = (queryOverride ?: _routePlannerState.value.searchQuery).trim()
        if (query.length < 2) {
            _routePlannerState.update {
                it.copy(searchResults = emptyList(), errorMessage = "Nhập ít nhất 2 ký tự tên địa điểm hoặc tọa độ (lat, lon)")
            }
            return
        }
        _routePlannerState.update { it.copy(searchQuery = query, isSearching = true, errorMessage = null) }
        val bias = locationTracker.latestReading.value?.point ?: _activeTrack.value?.points?.firstOrNull()
        viewModelScope.launch {
            PlaceSearchAndRoutingService.searchPlaces(query, bias)
                .onSuccess { results ->
                    _routePlannerState.update {
                        it.copy(
                            searchResults = results,
                            isSearching = false,
                            errorMessage = if (results.isEmpty()) "Không tìm thấy địa điểm phù hợp cho '$query'" else null
                        )
                    }
                }
                .onFailure { err ->
                    val friendlyMsg = err.message?.takeIf {
                        !it.contains("Unable to resolve host", ignoreCase = true) &&
                            !it.contains("Failed to connect", ignoreCase = true) &&
                            !it.contains("timeout", ignoreCase = true)
                    } ?: PlaceSearchAndRoutingService.OFFLINE_SEARCH_ERROR_VN
                    _routePlannerState.update {
                        it.copy(
                            isSearching = false,
                            errorMessage = friendlyMsg
                        )
                    }
                }
        }
    }

    fun selectRoutePickTarget(target: RoutePickTarget, intermediateIndex: Int? = null) {
        _routePlannerState.update {
            it.copy(
                activeTarget = target,
                activeIntermediateIndex = intermediateIndex,
                errorMessage = null
            )
        }
    }

    fun assignPlaceToActiveTarget(place: PlaceSearchResult) {
        val stop = RouteStop(
            id = UUID.randomUUID().toString(),
            name = place.name,
            subtitle = place.displayAddress,
            point = place.point
        )
        applyStopToActiveTarget(stop)
        focusMapOn(place.point)
    }

    fun useMyLocationAsStart() {
        val myPoint = locationTracker.latestReading.value?.point
            ?: _rideProgress.value.currentLocation
        if (myPoint == null) {
            showMessage("Chưa có tọa độ GPS hiện tại. Hãy tìm kiếm hoặc chấm trực tiếp lên bản đồ.")
            return
        }
        val stop = RouteStop(
            id = UUID.randomUUID().toString(),
            name = "Vị trí hiện tại của tôi",
            subtitle = String.format(java.util.Locale.US, "%.5f, %.5f", myPoint.latitude, myPoint.longitude),
            point = myPoint
        )
        _routePlannerState.update { current ->
            val nextTarget = if (current.destination == null) {
                RoutePickTarget.DESTINATION
            } else {
                current.activeTarget
            }
            current.copy(
                start = stop,
                activeTarget = nextTarget,
                activeIntermediateIndex = null,
                errorMessage = null
            )
        }
        focusMapOn(myPoint)
    }

    fun startAddingIntermediateStop() {
        _routePlannerState.update {
            it.copy(
                activeTarget = RoutePickTarget.INTERMEDIATE,
                activeIntermediateIndex = null,
                searchQuery = "",
                searchResults = emptyList(),
                errorMessage = null
            )
        }
    }

    fun removeIntermediateStop(index: Int) {
        _routePlannerState.update { current ->
            if (index !in current.intermediates.indices) return@update current
            val updated = current.intermediates.toMutableList().apply { removeAt(index) }
            val nextActiveIdx = when (val activeIdx = current.activeIntermediateIndex) {
                null -> null
                index -> null
                else -> if (activeIdx > index) activeIdx - 1 else activeIdx
            }
            current.copy(
                intermediates = updated,
                activeIntermediateIndex = nextActiveIdx
            )
        }
    }

    fun moveIntermediateStop(fromIndex: Int, toIndex: Int) {
        _routePlannerState.update { current ->
            if (fromIndex !in current.intermediates.indices || toIndex !in current.intermediates.indices) {
                return@update current
            }
            val updated = current.intermediates.toMutableList()
            val item = updated.removeAt(fromIndex)
            updated.add(toIndex, item)
            current.copy(intermediates = updated)
        }
    }

    fun swapStartAndDestination() {
        _routePlannerState.update { current ->
            current.copy(
                start = current.destination,
                destination = current.start,
                intermediates = current.intermediates.reversed()
            )
        }
    }

    fun startPickingOnMap(target: RoutePickTarget, intermediateIndex: Int? = null) {
        _routePlannerState.update {
            it.copy(
                activeTarget = target,
                activeIntermediateIndex = intermediateIndex,
                isPickingOnMap = true,
                errorMessage = null
            )
        }
    }

    fun cancelPickingOnMap() {
        _routePlannerState.update { it.copy(isPickingOnMap = false) }
    }

    fun onMapTappedAt(point: GeoPoint3D) {
        if (!_routePlannerState.value.isPickingOnMap) return
        val stopId = UUID.randomUUID().toString()
        val coordLabel = String.format(java.util.Locale.US, "%.4f, %.4f", point.latitude, point.longitude)
        val initialStop = RouteStop(
            id = stopId,
            name = "Điểm $coordLabel",
            subtitle = "Đã chọn trên bản đồ",
            point = point
        )
        applyStopToActiveTarget(initialStop, closeMapPick = true)

        // Tự động tra tên địa danh dễ đọc cho điểm vừa chấm trên bản đồ
        viewModelScope.launch {
            val resolvedName = PlaceSearchAndRoutingService.reverseGeocodeShortName(point)
            _routePlannerState.update { current ->
                current.copy(
                    start = current.start?.let { if (it.id == stopId) it.copy(name = resolvedName) else it },
                    destination = current.destination?.let { if (it.id == stopId) it.copy(name = resolvedName) else it },
                    intermediates = current.intermediates.map {
                        if (it.id == stopId) it.copy(name = resolvedName) else it
                    }
                )
            }
        }
    }

    private fun applyStopToActiveTarget(stop: RouteStop, closeMapPick: Boolean = false) {
        _routePlannerState.update { current ->
            when (current.activeTarget) {
                RoutePickTarget.START -> current.copy(
                    start = stop,
                    activeTarget = if (current.destination == null) RoutePickTarget.DESTINATION else RoutePickTarget.START,
                    activeIntermediateIndex = null,
                    isPickingOnMap = if (closeMapPick) false else current.isPickingOnMap,
                    searchQuery = "",
                    searchResults = emptyList(),
                    errorMessage = null
                )
                RoutePickTarget.DESTINATION -> current.copy(
                    destination = stop,
                    // BUG-012: Sau khi chọn Điểm cuối (Đích), nếu Điểm đầu (A) còn trống thì tự chuyển sang chọn Điểm đầu
                    activeTarget = if (current.start == null) RoutePickTarget.START else RoutePickTarget.DESTINATION,
                    activeIntermediateIndex = null,
                    isPickingOnMap = if (closeMapPick) false else current.isPickingOnMap,
                    searchQuery = "",
                    searchResults = emptyList(),
                    canDrawOfflineStraightLine = false,
                    errorMessage = null
                )
                RoutePickTarget.INTERMEDIATE -> {
                    val updatedList = current.intermediates.toMutableList()
                    val idx = current.activeIntermediateIndex
                    if (idx != null && idx in updatedList.indices) {
                        updatedList[idx] = stop
                    } else {
                        updatedList.add(stop)
                    }
                    current.copy(
                        intermediates = updatedList,
                        activeTarget = if (current.destination == null) RoutePickTarget.DESTINATION else RoutePickTarget.INTERMEDIATE,
                        activeIntermediateIndex = null,
                        isPickingOnMap = if (closeMapPick) false else current.isPickingOnMap,
                        searchQuery = "",
                        searchResults = emptyList(),
                        errorMessage = null
                    )
                }
            }
        }
    }

    fun clearPlannedRoute() {
        _routePlannerState.value = RoutePlannerState()
    }

    fun buildAndApplyPlannedRoute(
        onSuccess: () -> Unit = {},
        allowStraightLineFallback: Boolean = false
    ) {
        val current = _routePlannerState.value
        if (current.isBuildingRoute) return
        val stops = current.allOrderedStops
        if (current.start == null || current.destination == null || stops.size < 2) {
            _routePlannerState.update {
                it.copy(errorMessage = "Hãy chọn đủ Điểm đầu và Điểm cuối hành trình trước khi lập tuyến.")
            }
            return
        }

        _routePlannerState.update {
            it.copy(
                isBuildingRoute = true,
                canDrawOfflineStraightLine = false,
                errorMessage = null
            )
        }
        viewModelScope.launch {
            PlaceSearchAndRoutingService.buildRouteTrack(
                stops = stops,
                allowStraightLineFallback = allowStraightLineFallback
            )
                .onSuccess { track ->
                    val dynamicMap = DynamicTrailMap(
                        id = track.id,
                        title = track.name,
                        sourceFormat = track.format,
                        routes = listOf(track),
                        sharedWaypoints = track.waypoints
                    )
                    applyDynamicTrailMap(
                        map = dynamicMap,
                        saveOffline = true,
                        autoPromptIfMultiRoute = false,
                        clearPlannedStops = false,
                        forceFitBounds = true
                    )
                    _routePlannerState.update {
                        it.copy(
                            isBuildingRoute = false,
                            isPickingOnMap = false,
                            canDrawOfflineStraightLine = false
                        )
                    }
                    if (track.isStraightLineFallback) {
                        showMessage("⚠ Đã vẽ Đường chim bay (${GeoMath.formatDistance(track.totalDistanceMeters)}) — chỉ tham khảo hướng!")
                    } else {
                        showMessage("Đã lập lộ trình: ${track.name} (${GeoMath.formatDistance(track.totalDistanceMeters)})")
                    }
                    onSuccess()
                }
                .onFailure { err ->
                    val isOfflineErr = err is OfflineRoutingUnavailableException
                    _routePlannerState.update {
                        it.copy(
                            isBuildingRoute = false,
                            canDrawOfflineStraightLine = isOfflineErr,
                            errorMessage = err.localizedMessage ?: "Không thể lập tuyến đường."
                        )
                    }
                }
        }
    }

    fun setObstacleVisibilityMode(mode: ObstacleVisibilityMode) {
        _obstacleVisibilityMode.value = mode
        prefs.edit().putString(KEY_OBSTACLE_MODE, mode.name).apply()
        val message = when (mode) {
            ObstacleVisibilityMode.DYNAMIC_NEARBY ->
                "Cảnh báo đường: Động (chỉ hiện khi cách ≤ ${GeoMath.formatShortRadius(_dynamicAlertRadiusMeters.value)})"
            ObstacleVisibilityMode.SHOW_ALL ->
                "Cảnh báo đường: Hiện tất cả (${allObstacles.value.size} điểm)"
            ObstacleVisibilityMode.OFF ->
                "Đã tắt cảnh báo trên đường (vẫn giữ tín hiệu SOS khẩn cấp)"
        }
        showMessage(message)
    }

    fun setDynamicAlertRadiusMeters(radiusMeters: Int) {
        val normalized = if (radiusMeters in ALLOWED_DYNAMIC_RADII_METERS) {
            radiusMeters
        } else {
            DEFAULT_DYNAMIC_RADIUS_METERS
        }
        _dynamicAlertRadiusMeters.value = normalized
        prefs.edit().putInt(KEY_DYNAMIC_RADIUS_METERS, normalized).apply()
        if (_obstacleVisibilityMode.value != ObstacleVisibilityMode.DYNAMIC_NEARBY) {
            _obstacleVisibilityMode.value = ObstacleVisibilityMode.DYNAMIC_NEARBY
            prefs.edit().putString(KEY_OBSTACLE_MODE, ObstacleVisibilityMode.DYNAMIC_NEARBY.name).apply()
        }
        showMessage("Cảnh báo động: hiện khi tới gần ≤ ${GeoMath.formatShortRadius(normalized)}")
    }

    fun toggleOsmTileStyle() {
        _tileStyle.update { current ->
            val next = if (current == OsmTileStyle.STANDARD_STREET) {
                OsmTileStyle.OPEN_TOPO_CONTOUR
            } else {
                OsmTileStyle.STANDARD_STREET
            }
            prefs.edit().putString(KEY_TILE_STYLE, next.name).apply()
            next
        }
    }

    fun setMapEngineKind(kind: MapEngineKind) {
        _engineKind.value = kind
    }

    fun onMapDraggedByUser() {
        _followMyLocation.value = false
    }

    fun recenterOnMyLocation() {
        _followMyLocation.value = true
        _recenterToken.update { it + 1 }
    }

    /**
     * BUG-002 & BUG-023: Nút La bàn / Khóa hướng xoay độc lập (dùng được cả khi không bấm Bắt đầu):
     * - Bật -> khóa bản đồ xoay mượt theo hướng đi tới (GPS bearing + la bàn) và bám tâm.
     * - Tắt -> tắt khóa xoay và trả bản đồ thẳng về hướng Bắc (0°).
     */
    fun toggleHeadingLock() {
        val next = !_isHeadingLockEnabled.value
        _isHeadingLockEnabled.value = next
        if (next) {
            locationTracker.startTracking()
            _followMyLocation.value = true
            _recenterToken.update { it + 1 }
            showMessage("Đã bật Khóa xoay theo hướng di chuyển")
        } else {
            showMessage("Đã tắt khóa xoay — trả bản đồ về hướng Bắc")
        }
    }

    /**
     * Bắt đầu chế độ dẫn đường Trip kiểu Google Maps:
     * - Lập tức zoom vào đúng vị trí GPS hiện tại ở mức [NavigationCameraConfig.ZOOM_LEVEL_DEFAULT_TRACKING]
     *   và bật chế độ tự động bám theo (auto-follow / tracking) + xoay bản đồ theo hướng đi tới.
     * - Khởi động bộ Dynamic Speed Zoom (vùng đệm 40–50 km/h), Auto-Rerouting (> 40m) & Auto-Stop tại Đích.
     */
    fun startTripNavigation() {
        locationTracker.startTracking()
        locationTracker.setHighFrequencyNavigationMode(true)
        if (_showAllMapRoutesOverview.value) {
            _showAllMapRoutesOverview.value = false
        }
        autoRerouteJob?.cancel()
        uTurnJob?.cancel()
        lastAutoRerouteAttemptMs = 0L
        dynamicSpeedZoomController.reset()
        destinationArrivalDetector.reset(
            track = _activeTrack.value,
            explicitDestination = _routePlannerState.value.destination?.point
        )
        _autoRerouteUiState.value = AutoRerouteUiState()
        _isTripNavigationActive.value = true
        _isHeadingLockEnabled.value = true
        _followMyLocation.value = true
        _tripStartToken.update { it + 1 }
        _recenterToken.update { it + 1 }
        showMessage("Đã bắt đầu dẫn đường — camera tự zoom & bám theo GPS của bạn!")
    }

    /**
     * Dừng chế độ dẫn đường Trip (chủ động hoặc tự động khi đã đến điểm cuối),
     * tắt khóa xoay để trả bản đồ thẳng về hướng Bắc và đưa GPS về tiết kiệm pin.
     */
    fun stopTripNavigation(arrivedAtDestination: Boolean = false) {
        if (!_isTripNavigationActive.value) return
        autoRerouteJob?.cancel()
        uTurnJob?.cancel()
        dynamicSpeedZoomController.reset()
        _autoRerouteUiState.value = AutoRerouteUiState()
        _isTripNavigationActive.value = false
        _isHeadingLockEnabled.value = false
        locationTracker.setHighFrequencyNavigationMode(false)
        if (arrivedAtDestination) {
            showMessage("🏁 Bạn đã đến điểm cuối! Đã tự động tắt chế độ điều hướng.")
        } else {
            showMessage("Đã kết thúc chế độ dẫn đường — bản đồ về hướng Bắc")
        }
    }

    fun generateAndJoinNewRoom(displayName: String, roomPin: String) {
        val code = AesGcmCrypto.generateRandomRoomCode()
        groupSyncManager.createOrJoinRoom(
            roomCode = code,
            roomPin = roomPin,
            displayName = displayName
        )
        locationTracker.latestReading.value?.let { reading ->
            groupSyncManager.publishMyLocation(
                point = reading.point,
                speedKmh = reading.speedKmh,
                batteryPercent = healthState.value.batteryPercent
            )
        }
        showMessage("Đã tạo phòng mới: $code (Mã hóa AES-256)")
    }

    fun joinExistingRoom(roomCode: String, roomPin: String, displayName: String) {
        groupSyncManager.createOrJoinRoom(
            roomCode = roomCode,
            roomPin = roomPin,
            displayName = displayName
        )
    }

    fun leaveCurrentRoom() {
        groupSyncManager.leaveRoom()
        showMessage("Đã rời phòng chia sẻ vị trí")
    }

    fun toggleDemoBuddies(enabled: Boolean) {
        groupSyncManager.setDemoBuddiesEnabled(enabled, _activeTrack.value)
    }

    fun onContactPicked(contactUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val buddy = ContactsInviteHelper.extractContactBuddy(appContext, contactUri)
            if (buddy != null) {
                localDb.saveBuddy(buddy)
                _savedBuddies.value = localDb.loadBuddies()
                showMessage("Đã thêm ${buddy.name} từ Danh bạ")
            } else {
                showMessage("Liên hệ này chưa có số điện thoại hợp lệ")
            }
        }
    }

    fun removeSavedBuddy(buddyId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            localDb.deleteBuddy(buddyId)
            _savedBuddies.value = localDb.loadBuddies()
        }
    }

    fun reportObstacleAtCurrentPosition(type: ObstacleType, customNote: String = "") {
        val anchorPoint = locationTracker.latestReading.value?.point
            ?: _activeTrack.value?.points?.getOrNull(_activeTrack.value?.points?.size?.div(2) ?: 0)
            ?: GeoPoint3D(11.9035, 108.4398, 1245.0)

        val alert = ObstacleAlert(
            id = "team-${UUID.randomUUID()}",
            type = type,
            title = type.titleVn,
            description = customNote.ifBlank { "Cảnh báo trực tiếp từ thành viên đi trước trên đường" },
            point = anchorPoint,
            reportedBy = roomState.value.myDisplayName,
            source = ObstacleSource.TEAMMATE_REPORTED
        )
        groupSyncManager.broadcastObstacleToRoom(alert)
        showMessage("Đã ghim & gửi cảnh báo '${type.titleVn}' cho cả đoàn!")
    }

    fun capturePhotoAndPredictObjects(imageCapture: ImageCapture) {
        if (_isCapturingPhoto.value) return
        _isCapturingPhoto.value = true

        viewModelScope.launch {
            val loc = locationTracker.latestReading.value?.point
                ?: _rideProgress.value.currentLocation
            TrailCameraManager.captureAndAnalyzePhoto(appContext, imageCapture, loc)
                .onSuccess { record ->
                    localDb.savePhotoRecord(record)
                    _photoRecords.value = localDb.loadPhotoRecords()
                    showMessage("Đã lưu ảnh! AI nhận diện: ${record.summaryTextVn}")
                }
                .onFailure { err ->
                    showMessage("Chụp ảnh thất bại: ${err.localizedMessage}")
                }
            _isCapturingPhoto.value = false
        }
    }

    fun onUserTouchInteraction() {
        crashDetector.notifyUserTouchInteraction()
    }

    private fun handleEmergencyTriggered(phoneNumber: String, reason: String) {
        val currentPt = locationTracker.latestReading.value?.point
            ?: _rideProgress.value.currentLocation
            ?: _activeTrack.value?.points?.firstOrNull()

        if (currentPt != null) {
            groupSyncManager.publishMyLocation(
                point = currentPt,
                speedKmh = 0f,
                batteryPercent = healthState.value.batteryPercent,
                isSosActive = true
            )
            val sosAlert = ObstacleAlert(
                id = "sos-${UUID.randomUUID()}",
                type = ObstacleType.SOS_ACCIDENT,
                title = "🆘 SOS TAI NẠN: ${roomState.value.myDisplayName}",
                description = EmergencyCallHelper.buildSosCoordinateMessage(
                    riderName = roomState.value.myDisplayName,
                    point = currentPt,
                    reason = reason
                ),
                point = currentPt,
                reportedBy = roomState.value.myDisplayName,
                source = ObstacleSource.TEAMMATE_REPORTED
            )
            groupSyncManager.broadcastObstacleToRoom(sosAlert)
        }

        EmergencyCallHelper.placeEmergencyCall(appContext, phoneNumber)
    }

    fun startObdBleScan() {
        bleObdModule.startBleScan()
            .onSuccess { showMessage("Đang dò cục OBD Bluetooth BLE (10 giây)...") }
            .onFailure { err -> showMessage(err.localizedMessage ?: "Không thể quét Bluetooth BLE") }
    }

    fun connectObdDevice(device: BleScannedDevice) {
        bleObdModule.connectToMac(device.macAddress, device.name)
            .onSuccess { showMessage("Đang kết nối tới ${device.name}...") }
            .onFailure { err -> showMessage(err.localizedMessage ?: "Kết nối BLE thất bại") }
    }

    fun reconnectLastObdDevice() {
        val mac = obdState.value.adapterMac
        if (mac.isNullOrBlank()) {
            startObdBleScan()
            return
        }
        bleObdModule.connectToMac(mac, obdState.value.adapterName)
            .onSuccess { showMessage("Đang kết nối lại ${obdState.value.adapterName}...") }
            .onFailure { err -> showMessage(err.localizedMessage ?: "Không thể kết nối lại") }
    }

    fun disconnectObd() {
        bleObdModule.disconnect()
        showMessage("Đã ngắt kết nối OBD xe")
    }

    fun runObdDiagnosticProbe() {
        bleObdModule.runManualDiagnosticProbe()
            .onSuccess { showMessage("Đang chạy bộ dò giao thức & bắt log thô OBD (chỉ đọc)...") }
            .onFailure { err -> showMessage(err.localizedMessage ?: "Cần kết nối cục OBD trước khi dò") }
    }

    fun clearObdDiagnosticLogs() {
        bleObdModule.clearDiagnosticLogs()
        showMessage("Đã xóa log chẩn đoán OBD")
    }

    fun notifyObdLogCopied() {
        showMessage("Đã sao chép Log chẩn đoán OBD vào bộ nhớ tạm — bạn có thể dán gửi Cốm kiểm tra!")
    }

    fun toggleObdDemoMode(enable: Boolean) {
        if (enable) {
            bleObdModule.startDemoSimulation()
            showMessage("Đã bật chế độ mô phỏng thông số ECU xe")
        } else {
            bleObdModule.stopDemoSimulation()
            showMessage("Đã tắt chế độ mô phỏng ECU")
        }
    }

    fun resetFuelTankFull() {
        bleObdModule.resetFuelTankFull()
        showMessage("Đã đặt lại bình xăng 100% (Trip 0.0 km)")
    }

    fun calibrateFuelRefuel(actualLitersPumped: Float) {
        val resultMsg = bleObdModule.refuelFullAndCalibrate(actualLitersPumped)
        showMessage(resultMsg)
    }

    fun resetVehiclePeaks() {
        bleObdModule.resetSessionPeaks()
        showMessage("Đã xóa các mức đỉnh RPM / Nhiệt độ / Điện áp")
    }

    fun updateVehicleConfig(transform: (VehicleMonitorConfig) -> VehicleMonitorConfig) {
        bleObdModule.updateConfig(transform)
    }

    fun setFloatingWindowEnabled(enable: Boolean) {
        if (enable) {
            val started = VehicleFloatingWindowService.start(appContext)
            if (started) {
                showMessage("Đã bật Cửa sổ nổi Thông số xe (kéo thả tự do trên màn hình)")
            } else {
                showMessage("Cần cấp quyền 'Hiển thị trên ứng dụng khác' để mở Cửa sổ nổi")
            }
        } else {
            VehicleFloatingWindowService.stop(appContext)
            showMessage("Đã tắt Cửa sổ nổi Thông số xe")
        }
    }

    fun clearBanner() {
        _toastBanner.value = null
    }

    private fun showMessage(msg: String) {
        _toastBanner.value = msg
    }

    override fun onCleared() {
        super.onCleared()
        locationTracker.stopTracking()
        crashDetector.stopMonitoring()
        systemHealthMonitor.stop()
        groupSyncManager.leaveRoom()
    }

    companion object {
        private const val PREFS_NAME = "trail_companion_prefs"
        private const val KEY_OBSTACLE_MODE = "obstacle_visibility_mode"
        private const val KEY_DYNAMIC_RADIUS_METERS = "dynamic_alert_radius_meters"
        private const val KEY_HUD_CONFIG_JSON = "map_hud_config_json"
        private const val KEY_HUD_SCHEMA_VERSION = "map_hud_schema_version"
        private const val CURRENT_HUD_SCHEMA_VERSION = 2
        private const val KEY_LAST_ACTIVE_MAP_ID = "last_active_dynamic_map_id"
        private const val SAMPLE_DALAT_MAP_KEY = "__sample_dalat_prenn__"
        private const val KEY_LAST_SELECTED_ROUTE_INDEX = "last_selected_route_index"
        private const val KEY_TILE_STYLE = "selected_osm_tile_style"
        private const val KEY_BOTTOM_PANEL_EXPANDED = "bottom_panel_expanded"
        private const val KEY_BOTTOM_NAV_VISIBLE = "bottom_nav_visible"
        const val DEFAULT_DYNAMIC_RADIUS_METERS = 1_000
        val ALLOWED_DYNAMIC_RADII_METERS = listOf(300, 500, 1_000, 2_000)
    }
}
