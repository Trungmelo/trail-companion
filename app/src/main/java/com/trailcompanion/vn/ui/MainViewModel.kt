package com.trailcompanion.vn.ui

import android.app.Application
import android.net.Uri
import androidx.camera.core.ImageCapture
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.trailcompanion.vn.camera.TrailCameraManager
import com.trailcompanion.vn.core.model.CapturedPhotoRecord
import com.trailcompanion.vn.core.model.ContactBuddy
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.MotionSafetyState
import com.trailcompanion.vn.core.model.ObstacleAlert
import com.trailcompanion.vn.core.model.ObstacleSource
import com.trailcompanion.vn.core.model.ObstacleType
import com.trailcompanion.vn.core.model.RideProgressStats
import com.trailcompanion.vn.core.model.SystemHealthState
import com.trailcompanion.vn.core.model.TrailTrack
import com.trailcompanion.vn.core.storage.LocalStoreDatabase
import com.trailcompanion.vn.core.util.GeoMath
import com.trailcompanion.vn.location.RideLocationTracker
import com.trailcompanion.vn.location.RideTrackingForegroundService
import com.trailcompanion.vn.map.contract.MapEngineKind
import com.trailcompanion.vn.map.contract.OsmTileStyle
import com.trailcompanion.vn.map.contract.RideMapRenderState
import com.trailcompanion.vn.obd.ObdModuleContract
import com.trailcompanion.vn.obd.ObdVehicleTelemetry
import com.trailcompanion.vn.obd.PlaceholderObdModule
import com.trailcompanion.vn.parser.TrailFileParser
import com.trailcompanion.vn.safety.EmergencyCallHelper
import com.trailcompanion.vn.safety.GyroCrashDetector
import com.trailcompanion.vn.safety.SystemHealthMonitor
import com.trailcompanion.vn.sync.AesGcmCrypto
import com.trailcompanion.vn.sync.ContactsInviteHelper
import com.trailcompanion.vn.sync.GroupRoomState
import com.trailcompanion.vn.sync.MqttGroupSyncManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val localDb = LocalStoreDatabase(appContext)

    val locationTracker = RideLocationTracker(appContext)
    val groupSyncManager = MqttGroupSyncManager(localDb, viewModelScope)
    val obdModule: ObdModuleContract = PlaceholderObdModule()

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

    private val _activeTrack = MutableStateFlow<TrailTrack?>(null)
    val activeTrack: StateFlow<TrailTrack?> = _activeTrack.asStateFlow()

    private val _engineKind = MutableStateFlow(MapEngineKind.OSMDROID_2D)
    val engineKind: StateFlow<MapEngineKind> = _engineKind.asStateFlow()

    private val _tileStyle = MutableStateFlow(OsmTileStyle.STANDARD_STREET)
    val tileStyle: StateFlow<OsmTileStyle> = _tileStyle.asStateFlow()

    private val _followMyLocation = MutableStateFlow(false)
    private val _recenterToken = MutableStateFlow(0)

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

    val allObstacles: StateFlow<List<ObstacleAlert>> = combine(
        _activeTrack,
        groupSyncManager.roomState
    ) { track, room ->
        (room.teamObstacles + track?.predictedHazards.orEmpty()).distinctBy { it.id }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val mapRenderState: StateFlow<RideMapRenderState> = combine(
        combine(_engineKind, _tileStyle, _activeTrack) { e, t, tr -> Triple(e, t, tr) },
        combine(locationTracker.latestReading, groupSyncManager.roomState, allObstacles) { loc, room, obs ->
            Triple(loc?.point, room.members, obs)
        },
        combine(_photoRecords, _followMyLocation, _recenterToken) { photos, follow, token ->
            Triple(photos, follow, token)
        }
    ) { (engine, style, track), (myPoint, members, obstacles), (photos, follow, token) ->
        RideMapRenderState(
            engineKind = engine,
            tileStyle = style,
            activeTrack = track,
            myLocation = myPoint,
            groupMembers = members,
            obstacles = obstacles,
            photoRecords = photos,
            followMyLocation = follow,
            recenterRequestToken = token
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, RideMapRenderState())

    init {
        systemHealthMonitor.start()
        crashDetector.startMonitoring()
        loadInitialData()
        observeGpsUpdates()
    }

    private fun loadInitialData() {
        viewModelScope.launch(Dispatchers.IO) {
            _photoRecords.value = localDb.loadPhotoRecords()
            _savedBuddies.value = localDb.loadBuddies()

            // Nạp sẵn cung mẫu Đèo Prenn - Đà Lạt để mở app lần đầu có ngay bản đồ chia cao độ & cảnh báo cua gắt
            if (_activeTrack.value == null) {
                TrailFileParser.loadSampleDalatTrack(appContext)
                    .onSuccess { sample ->
                        _activeTrack.value = sample
                        recomputeProgressFromCurrentOrTrackStart(sample)
                    }
            }
        }
    }

    private fun observeGpsUpdates() {
        viewModelScope.launch {
            locationTracker.latestReading.collect { reading ->
                if (reading != null) {
                    val stats = GeoMath.computeRideProgress(
                        currentLocation = reading.point,
                        speedKmh = reading.speedKmh,
                        track = _activeTrack.value,
                        allObstacles = allObstacles.value
                    )
                    _rideProgress.value = stats

                    groupSyncManager.publishMyLocation(
                        point = reading.point,
                        speedKmh = reading.speedKmh,
                        batteryPercent = healthState.value.batteryPercent
                    )
                }
            }
        }
    }

    private fun recomputeProgressFromCurrentOrTrackStart(track: TrailTrack) {
        val currentPt = locationTracker.latestReading.value?.point ?: track.points.firstOrNull() ?: return
        val currentSpd = locationTracker.latestReading.value?.speedKmh ?: 0f
        _rideProgress.value = GeoMath.computeRideProgress(
            currentLocation = currentPt,
            speedKmh = currentSpd,
            track = track,
            allObstacles = track.predictedHazards + roomState.value.teamObstacles
        )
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

    fun importTrailFileFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            TrailFileParser.parseFromUri(appContext, uri)
                .onSuccess { parsed ->
                    _activeTrack.value = parsed
                    _followMyLocation.value = false
                    recomputeProgressFromCurrentOrTrackStart(parsed)
                    if (roomState.value.isDemoBuddiesEnabled) {
                        groupSyncManager.setDemoBuddiesEnabled(true, parsed)
                    }
                    showMessage(
                        "Đã nạp ${parsed.format.name}: ${parsed.name} (${GeoMath.formatDistance(parsed.totalDistanceMeters)})"
                    )
                }
                .onFailure { err ->
                    showMessage("Không đọc được file bản đồ: ${err.localizedMessage}")
                }
        }
    }

    fun reloadSampleDalatRoute() {
        viewModelScope.launch(Dispatchers.IO) {
            TrailFileParser.loadSampleDalatTrack(appContext).onSuccess { sample ->
                _activeTrack.value = sample
                _followMyLocation.value = false
                recomputeProgressFromCurrentOrTrackStart(sample)
                showMessage("Đã nạp cung mẫu Đèo Prenn - Đà Lạt")
            }
        }
    }

    fun toggleOsmTileStyle() {
        _tileStyle.update { current ->
            if (current == OsmTileStyle.STANDARD_STREET) {
                OsmTileStyle.OPEN_TOPO_CONTOUR
            } else {
                OsmTileStyle.STANDARD_STREET
            }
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
}
