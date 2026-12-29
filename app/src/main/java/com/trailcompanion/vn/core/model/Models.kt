package com.trailcompanion.vn.core.model

import kotlinx.serialization.Serializable

/**
 * Tọa độ chuẩn WGS84 kèm cao độ (m) dùng chung độc lập với mọi Engine bản đồ
 * (osmdroid, MapLibre hoặc Google Maps sau này).
 */
@Serializable
data class GeoPoint3D(
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double = 0.0,
    val timestampEpochMs: Long = 0L
)

/**
 * Bậc chia cao độ đơn giản, dễ liếc nhìn nhanh khi đang chạy xe ngoài trời nắng.
 */
enum class ElevationBand(
    val labelVn: String,
    val rangeText: String,
    val colorArgb: Int
) {
    LOW_FLAT(
        labelVn = "Thấp / Bằng",
        rangeText = "< 400m",
        colorArgb = 0xFF16A34A.toInt() // Xanh lá đậm rõ nét
    ),
    MID_HILL(
        labelVn = "Trung du / Đồi",
        rangeText = "400m – 900m",
        colorArgb = 0xFFEAB308.toInt() // Vàng nắng
    ),
    HIGH_PASS(
        labelVn = "Đèo cao",
        rangeText = "900m – 1.400m",
        colorArgb = 0xFFF97316.toInt() // Cam nổi bật
    ),
    PEAK_EXTREME(
        labelVn = "Đỉnh cao / Dốc gắt",
        rangeText = "> 1.400m",
        colorArgb = 0xFFDC2626.toInt() // Đỏ cảnh báo
    );

    companion object {
        fun fromAltitudeAndSlope(altitudeMeters: Double, slopePercent: Double = 0.0): ElevationBand {
            if (kotlin.math.abs(slopePercent) >= 14.0 || altitudeMeters >= 1400.0) {
                return PEAK_EXTREME
            }
            return when {
                altitudeMeters >= 900.0 || kotlin.math.abs(slopePercent) >= 9.0 -> HIGH_PASS
                altitudeMeters >= 400.0 || kotlin.math.abs(slopePercent) >= 4.5 -> MID_HILL
                else -> LOW_FLAT
            }
        }
    }
}

/**
 * Một đoạn nhỏ trên vạch lộ trình đã được gán bậc màu cao độ & độ dốc.
 */
data class ColoredTrackSegment(
    val points: List<GeoPoint3D>,
    val band: ElevationBand,
    val averageSlopePercent: Double
)

@Serializable
data class TrailWaypoint(
    val name: String,
    val description: String = "",
    val point: GeoPoint3D
)

enum class TrailFormat(val badgeVn: String) {
    GPX("GPX"),
    KML("KML"),
    KMZ("KMZ"),
    ROUTE("LỘ TRÌNH")
}

data class TrailTrack(
    val id: String,
    val name: String,
    val description: String,
    val folderName: String = "",
    val format: TrailFormat,
    val points: List<GeoPoint3D>,
    val segments: List<List<GeoPoint3D>> = if (points.size >= 2) listOf(points) else emptyList(),
    val waypoints: List<TrailWaypoint>,
    val coloredSegments: List<ColoredTrackSegment>,
    val predictedHazards: List<ObstacleAlert>,
    val totalDistanceMeters: Double,
    val minAltitudeMeters: Double,
    val maxAltitudeMeters: Double,
    val totalAscentMeters: Double,
    val totalDescentMeters: Double,
    val hasElevationData: Boolean = false,
    val isStraightLineFallback: Boolean = false
)

/**
 * Gói bản đồ động chuẩn của ứng dụng sau khi convert từ file .KMZ / .KML / .GPX:
 * - Tách riêng từng route con (Folder / Placemark / Track), không gộp phẳng và không nối vòng loop.
 * - Lưu dạng JSON gọn nhẹ offline trong SQLite để mở lại tức thì.
 */
data class DynamicTrailMap(
    val id: String,
    val title: String,
    val sourceFormat: TrailFormat,
    val routes: List<TrailTrack>,
    val sharedWaypoints: List<TrailWaypoint> = emptyList(),
    val ignoredPolygonCount: Int = 0,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Serializable
data class DynamicRouteSnapshot(
    val id: String,
    val name: String,
    val description: String = "",
    val folderName: String = "",
    val segments: List<List<GeoPoint3D>>,
    val waypoints: List<TrailWaypoint> = emptyList(),
    val isStraightLineFallback: Boolean = false
)

@Serializable
data class DynamicTrailMapSnapshot(
    val id: String,
    val title: String,
    val sourceFormatName: String,
    val routes: List<DynamicRouteSnapshot>,
    val sharedWaypoints: List<TrailWaypoint> = emptyList(),
    val ignoredPolygonCount: Int = 0,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Serializable
enum class ObstacleType(val titleVn: String, val badgeText: String) {
    SHARP_TURN("Khúc cua gắt / Cua tay áo", "CUA GẮT"),
    STEEP_SLOPE("Đèo dốc cao (>10%)", "DỐC GẮT"),
    LANDSLIDE_ROCK("Sạt lở / Đá rơi", "SẠT LỞ"),
    POTHOLE_BAD_ROAD("Ổ gà / Đường xấu", "ĐƯỜNG XẤU"),
    FLOOD_STREAM("Ngập nước / Qua suối", "NGẬP/SUỐI"),
    TREE_CONSTRUCTION("Cây đổ / Công trình", "VẬT CẢN"),
    CHECKPOINT_NOTE("Điểm lưu ý trên map", "LƯU Ý"),
    SOS_ACCIDENT("Tín hiệu gặp nạn SOS!", "SOS")
}

@Serializable
enum class ObstacleSource {
    AUTO_PREDICTED_FROM_MAP,
    TEAMMATE_REPORTED
}

/**
 * Chế độ hiển thị các cảnh báo trên đường (khúc cua gắt, dốc cao, sạt lở, ổ gà...):
 * - DYNAMIC_NEARBY: Tự động (Dynamic) — chỉ hiện cảnh báo khi người dùng tới gần trong bán kính đã chọn.
 * - SHOW_ALL: Luôn hiển thị toàn bộ cảnh báo dọc cung đường.
 * - OFF: Ẩn cảnh báo thường trên đường để bản đồ thoáng (vẫn giữ tín hiệu SOS khẩn cấp).
 */
enum class ObstacleVisibilityMode(
    val titleVn: String,
    val descriptionVn: String
) {
    DYNAMIC_NEARBY(
        titleVn = "Động (Tới gần mới hiện)",
        descriptionVn = "Chỉ hiện cảnh báo trên đường khi bạn tiến tới gần trong bán kính đã chọn để bản đồ thoáng hơn."
    ),
    SHOW_ALL(
        titleVn = "Hiện tất cả cảnh báo",
        descriptionVn = "Luôn hiển thị toàn bộ khúc cua gắt, dốc cao và chướng ngại vật dọc cung đường."
    ),
    OFF(
        titleVn = "Tắt cảnh báo trên đường",
        descriptionVn = "Ẩn các ghim và băng nhắc cảnh báo thường trên đường (vẫn giữ tín hiệu SOS khẩn cấp)."
    )
}

@Serializable
data class ObstacleAlert(
    val id: String,
    val type: ObstacleType,
    val title: String,
    val description: String,
    val point: GeoPoint3D,
    val reportedBy: String,
    val source: ObstacleSource,
    val createdAtMs: Long = System.currentTimeMillis(),
    val distanceAlongTrackMeters: Double = 0.0
)

/**
 * Thông tin thành viên trong phòng chạy chung (đồng bộ qua MQTT mã hóa AES-256).
 */
@Serializable
data class GroupMember(
    val memberId: String,
    val displayName: String,
    val phoneHint: String = "",
    val point: GeoPoint3D,
    val speedKmh: Float = 0f,
    val batteryPercent: Int = 100,
    val isSosActive: Boolean = false,
    val lastUpdatedMs: Long = System.currentTimeMillis(),
    val isSimulated: Boolean = false
)

/**
 * Bạn đồng hành đã chọn từ Danh bạ (Contacts) để mời nhanh mã phòng.
 */
@Serializable
data class ContactBuddy(
    val id: String,
    val name: String,
    val phoneNumber: String
)

/**
 * Hướng rẽ / chỉ dẫn tiếp theo khi bật chế độ Dẫn đường (Trip kiểu Google Maps).
 */
enum class ManeuverDirection(val labelVn: String) {
    STRAIGHT("Đi thẳng"),
    SLIGHT_LEFT("Chếch trái"),
    TURN_LEFT("Rẽ trái"),
    SHARP_LEFT("Cua gắt trái"),
    SLIGHT_RIGHT("Chếch phải"),
    TURN_RIGHT("Rẽ phải"),
    SHARP_RIGHT("Cua gắt phải"),
    U_TURN("Quay đầu"),
    ARRIVE("Sắp tới đích"),
    OFF_ROUTE("Quay lại lộ trình")
}

/**
 * Cảnh báo đường khó sau khi tự động tìm lại tuyến (chặt hẻm liên tục / đường quá hẹp chỉ vừa 1 xe máy).
 */
data class NarrowRoadAlert(
    val id: String,
    val headlineVn: String,
    val detailVn: String,
    val consecutiveAlleyTurnsCount: Int = 0,
    val isSingleMotoWidth: Boolean = false,
    val hasForestOrOvergrownRoad: Boolean = false,
    val routeName: String = ""
)

/**
 * Điểm quay đầu (U-turn) dễ nhất tiếp theo khi người chạy chọn nút "Quay đầu".
 */
data class UTurnGuidanceState(
    val targetPoint: GeoPoint3D,
    val labelVn: String,
    val detailVn: String = ""
)

/**
 * Trạng thái UI của bộ tự động tìm lại tuyến (Auto-Rerouting), cảnh báo đường hẹp và quay đầu U-turn.
 */
data class AutoRerouteUiState(
    val isRerouting: Boolean = false,
    val isFindingUTurn: Boolean = false,
    val narrowRoadAlert: NarrowRoadAlert? = null,
    val activeUTurnGuidance: UTurnGuidanceState? = null,
    val lastRerouteSummaryVn: String? = null
)

data class TripNavigationHint(
    val direction: ManeuverDirection = ManeuverDirection.STRAIGHT,
    val distanceToManeuverMeters: Double = 0.0,
    val primaryInstructionVn: String = "Đi theo lộ trình",
    val secondaryDetailVn: String = "",
    val routeForwardBearingDegrees: Float? = null
)

/**
 * Tiến độ di chuyển thực tế của người dùng trên cung đường (Yêu cầu 3).
 */
data class RideProgressStats(
    val currentLocation: GeoPoint3D? = null,
    val currentSpeedKmh: Float = 0f,
    val currentAltitudeMeters: Double = 0.0,
    val traveledDistanceMeters: Double = 0.0,
    val remainingDistanceMeters: Double = 0.0,
    val estimatedMinutesRemaining: Int = 0,
    val offRouteDistanceMeters: Double = 0.0,
    val offRouteBearingDegrees: Float? = null,
    val isOffRoute: Boolean = false,
    val nearestUpcomingObstacle: ObstacleAlert? = null,
    val distanceToUpcomingObstacleMeters: Double? = null,
    val tripNavigationHint: TripNavigationHint? = null,
    val autoSpeedLimitKmh: Int? = null,
    val autoSpeedLimitNoteVn: String = "",
    val isTerrainSpeedSlowdown: Boolean = false
)

/**
 * Bản ghi ảnh chụp hành trình kèm vị trí, thời gian, cao độ & dự đoán vật thể AI (Yêu cầu 4).
 */
@Serializable
data class DetectedObjectTag(
    val labelEn: String,
    val labelVn: String,
    val confidencePercent: Int
)

@Serializable
data class CapturedPhotoRecord(
    val id: String,
    val filePath: String,
    val point: GeoPoint3D,
    val capturedAtMs: Long,
    val formattedTime: String,
    val detectedObjects: List<DetectedObjectTag>,
    val summaryTextVn: String,
    val sharedToRoom: Boolean = false
)

/**
 * Trạng thái độ rung xe & phát hiện tai nạn từ Gyroscope + Accelerometer (Yêu cầu 6).
 */
enum class VibrationLevel(val labelVn: String) {
    STATIONARY("Đứng yên"),
    SMOOTH_RIDE("Chạy êm"),
    ROUGH_TERRAIN("Đường xóc / Rung mạnh"),
    SEVERE_IMPACT("Chấn động mạnh / Nghi ngã xe!")
}

data class MotionSafetyState(
    val isMonitoringEnabled: Boolean = true,
    val isOffRoadMode: Boolean = false,
    val gyroMagnitudeRadPerSec: Float = 0f,
    val accelGForce: Float = 1.0f,
    val tiltAngleDegrees: Float = 0f,
    val currentSpeedKmh: Float = 0f,
    val recentPeakSpeedKmh: Float = 0f,
    val isVerifyingImpactStillness: Boolean = false,
    val vibrationLevel: VibrationLevel = VibrationLevel.STATIONARY,
    val secondsSinceLastUserTouch: Long = 0L,
    val sosCountdownSeconds: Int? = null, // Khác null nghĩa là đang đếm ngược gọi cấp cứu
    val triggerReason: String = "",
    val emergencyPhoneNumber: String = "115"
)

/**
 * Trạng thái Pin & Sóng để bật Popup cảnh báo CỰC TO (Yêu cầu 7).
 */
data class SystemHealthState(
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val cellularSignalLevel: Int = 4, // 0..4 vạch
    val hasNetworkConnection: Boolean = true,
    val isCellularOutOfService: Boolean = false,
    val showGiantLowBatteryPopup: Boolean = false,
    val showGiantLostSignalPopup: Boolean = false
)

/**
 * Kết quả tìm kiếm địa điểm (Nominatim OSM hoặc tọa độ trực tiếp).
 */
@Serializable
data class PlaceSearchResult(
    val id: String,
    val name: String,
    val displayAddress: String,
    val point: GeoPoint3D
)

/**
 * Một điểm dừng trong hành trình (Điểm đầu, Điểm dừng ở giữa, hoặc Điểm cuối).
 */
@Serializable
data class RouteStop(
    val id: String,
    val name: String,
    val subtitle: String = "",
    val point: GeoPoint3D
)

enum class RoutePickTarget {
    START,
    INTERMEDIATE,
    DESTINATION
}

/**
 * Trạng thái trình lập lộ trình giống Google Maps (Điểm đầu → nhiều điểm ở giữa → Điểm cuối).
 */
data class RoutePlannerState(
    val start: RouteStop? = null,
    val intermediates: List<RouteStop> = emptyList(),
    val destination: RouteStop? = null,
    val searchQuery: String = "",
    val searchResults: List<PlaceSearchResult> = emptyList(),
    val isSearching: Boolean = false,
    val isBuildingRoute: Boolean = false,
    val activeTarget: RoutePickTarget = RoutePickTarget.DESTINATION,
    val activeIntermediateIndex: Int? = null,
    val isPickingOnMap: Boolean = false,
    val canDrawOfflineStraightLine: Boolean = false,
    val errorMessage: String? = null
) {
    val allOrderedStops: List<RouteStop>
        get() = buildList {
            start?.let { add(it) }
            addAll(intermediates)
            destination?.let { add(it) }
        }
}

/**
 * Danh sách các ô điều khiển / hiển thị (HUD Widgets) trên bản đồ có thể bật/tắt, kéo vị trí & tăng giảm kích thước.
 */
enum class HudWidgetId(val titleVn: String, val subtitleVn: String) {
    SPEEDOMETER(
        titleVn = "Ô Tốc độ & Báo động tốc độ VN",
        subtitleVn = "Đồng hồ km/h lớn có thể kéo phóng to/thu nhỏ, cảnh báo vượt giới hạn xe máy tại Việt Nam"
    ),
    ROUTE_SELECTOR(
        titleVn = "Chọn tuyến (Dynamic Map)",
        subtitleVn = "Chuyển nhanh giữa các tuyến con đã tách từ file KMZ/KML/GPX"
    ),
    ROUTE_PLANNER(
        titleVn = "Tìm đường / Lập lộ trình",
        subtitleVn = "Tìm địa điểm, chọn Điểm đầu – Điểm giữa – Điểm cuối"
    ),
    TILE_STYLE(
        titleVn = "Lớp bản đồ (Đường phố / Topo)",
        subtitleVn = "Chuyển nhanh giữa bản đồ đường phố và bản đồ địa hình đường đồng mức"
    ),
    ROAD_ALERTS(
        titleVn = "Cảnh báo trên đường",
        subtitleVn = "Chuyển nhanh chế độ Động (tới gần mới hiện) / Hiện hết / Tắt"
    ),
    SYSTEM_STATUS(
        titleVn = "Báo Pin • Sóng • Độ rung xe",
        subtitleVn = "Hiển thị nhanh % pin, vạch sóng di động và độ rung xe"
    )
}

/**
 * Các mốc giới hạn tốc độ tối đa chuẩn cho xe máy tại Việt Nam (Thông tư 38/2024/TT-BGTVT).
 */
enum class VnMotoSpeedPreset(
    val speedKmh: Int,
    val shortLabelVn: String,
    val detailVn: String
) {
    MOPED_OR_PASS(40, "40 km/h", "Xe gắn máy (<50cc) / Đèo gắt"),
    URBAN_TWO_WAY(50, "50 km/h", "Khu đông dân cư — Đường 2 chiều"),
    URBAN_DUAL_OR_RURAL_TWO_WAY(60, "60 km/h", "Dân cư đường đôi / Ngoài dân cư 2 chiều"),
    RURAL_DUAL(70, "70 km/h", "Ngoài khu đông dân cư — Đường đôi")
}

@Serializable
data class HudWidgetLayout(
    val visible: Boolean = true,
    val offsetXFraction: Float = 0.02f,
    val offsetYFraction: Float = 0.02f,
    val scale: Float = 1.0f
)

/**
 * Mức độ chi tiết khi tải bản đồ Offline (BUG-025 & BUG-005).
 */
enum class OfflineDetailLevel(
    val titleVn: String,
    val maxZoom: Int,
    val subtitleVn: String
) {
    STANDARD("Tiêu chuẩn (Z11–15)", 15, "Nhẹ dung lượng, xem tổng quan tuyến"),
    RIDING("Chi tiết chạy xe (Z11–16)", 16, "Đọc rõ tên đường chính & giao lộ"),
    HIGH_DETAIL("Siêu nét (Z11–17)", 17, "Đọc rõ đường nhỏ/hẻm khi zoom sát")
}

/**
 * Khung tọa độ đang hiển thị trên bản đồ để người dùng tự chọn bất kỳ khu vực nào tải offline (BUG-005).
 */
data class MapVisibleBounds(
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double
)

/**
 * Trạng thái tải & lưu trữ bản đồ Offline (SUG-002 / BUG-005).
 */
data class OfflineCacheStatus(
    val isDownloading: Boolean = false,
    val progressCurrent: Int = 0,
    val progressTotal: Int = 0,
    val cacheSizeMb: Double = 0.0,
    val statusMessage: String = ""
)

@Serializable
data class MapHudConfig(
    val widgets: Map<String, HudWidgetLayout> = defaultWidgets(),
    val isEditLayoutMode: Boolean = false,
    val showTopHeaderBar: Boolean = true,
    val autoSpeedLimitEnabled: Boolean = true,
    val speedLimitKmh: Int = 60,
    val speedAlertSoundEnabled: Boolean = true,
    val mapButtonScale: Float = 1.0f,
    val mapButtonOpacity: Float = 0.72f
) {
    fun layoutOf(id: HudWidgetId): HudWidgetLayout =
        widgets[id.name] ?: defaultWidgets().getValue(id.name)

    companion object {
        const val MIN_SCALE = 0.70f
        const val MAX_SCALE = 1.80f
        const val MIN_BUTTON_SCALE = 0.70f
        const val MAX_BUTTON_SCALE = 1.25f
        const val MIN_BUTTON_OPACITY = 0.45f
        const val MAX_BUTTON_OPACITY = 1.0f

        /**
         * Bố cục mặc định gọn thoáng tối đa (BUG-001):
         * - Ẩn các nút phụ vào Burger Menu (vẫn cho phép bật lại trong Cửa sổ HUD).
         * - Đặt Ô Tốc độ xuống góc dưới bên trái.
         */
        fun defaultWidgets(): Map<String, HudWidgetLayout> = mapOf(
            HudWidgetId.ROUTE_SELECTOR.name to HudWidgetLayout(
                visible = false,
                offsetXFraction = 0.02f,
                offsetYFraction = 0.01f,
                scale = 0.90f
            ),
            HudWidgetId.ROUTE_PLANNER.name to HudWidgetLayout(
                visible = false,
                offsetXFraction = 0.44f,
                offsetYFraction = 0.01f,
                scale = 0.90f
            ),
            HudWidgetId.TILE_STYLE.name to HudWidgetLayout(
                visible = false,
                offsetXFraction = 0.02f,
                offsetYFraction = 0.085f,
                scale = 0.90f
            ),
            HudWidgetId.ROAD_ALERTS.name to HudWidgetLayout(
                visible = false,
                offsetXFraction = 0.44f,
                offsetYFraction = 0.085f,
                scale = 0.90f
            ),
            HudWidgetId.SPEEDOMETER.name to HudWidgetLayout(
                visible = true,
                offsetXFraction = 0.02f,
                offsetYFraction = 0.78f,
                scale = 0.92f
            ),
            HudWidgetId.SYSTEM_STATUS.name to HudWidgetLayout(
                visible = false,
                offsetXFraction = 0.02f,
                offsetYFraction = 0.16f,
                scale = 0.88f
            )
        )
    }
}
