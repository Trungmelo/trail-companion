package com.trailcompanion.vn.map.contract

import com.trailcompanion.vn.core.model.CapturedPhotoRecord
import com.trailcompanion.vn.core.model.DynamicTrailMap
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.GroupMember
import com.trailcompanion.vn.core.model.ObstacleAlert
import com.trailcompanion.vn.core.model.ObstacleVisibilityMode
import com.trailcompanion.vn.core.model.RouteStop
import com.trailcompanion.vn.core.model.TrailTrack

/**
 * Kiến trúc tách lớp bản đồ (Pluggable Map Engine):
 * - Mặc định chạy osmdroid 2D (nhẹ RAM/CPU, cache offline tự động, hiển thị vạch chia cao độ đơn giản).
 * - Chừa sẵn khe cắm cho MapLibre 3D Vector SDK để test cân đối giữa máy Android mạnh và yếu.
 * - Tương lai nếu cần thêm Google Maps SDK cũng chỉ cần viết thêm 1 Adapter thực thi trạng thái này.
 */
enum class MapEngineKind(val titleVn: String, val subtitleVn: String) {
    OSMDROID_2D(
        titleVn = "OpenStreetMap 2D (osmdroid)",
        subtitleVn = "Nhẹ, mượt trên cả máy Android yếu, phân màu cao độ đơn giản & lưu cache offline"
    ),
    MAPLIBRE_3D_SLOT(
        titleVn = "MapLibre 3D Vector (Module chờ)",
        subtitleVn = "Xoay nghiêng góc lái 3D — dùng để test đối chiếu trên máy cấu hình mạnh"
    )
}

enum class OsmTileStyle(val labelVn: String) {
    STANDARD_STREET("Đường phố (Dễ nhìn)"),
    OPEN_TOPO_CONTOUR("Địa hình Topo (Đường đồng mức)")
}

data class RideMapRenderState(
    val engineKind: MapEngineKind = MapEngineKind.OSMDROID_2D,
    val tileStyle: OsmTileStyle = OsmTileStyle.STANDARD_STREET,
    val activeDynamicMap: DynamicTrailMap? = null,
    val selectedRouteIndex: Int = 0,
    val showAllMapRoutesOverview: Boolean = false,
    val activeTrack: TrailTrack? = null,
    val myLocation: GeoPoint3D? = null,
    val groupMembers: List<GroupMember> = emptyList(),
    val obstacles: List<ObstacleAlert> = emptyList(),
    val totalObstacleCount: Int = 0,
    val obstacleVisibilityMode: ObstacleVisibilityMode = ObstacleVisibilityMode.DYNAMIC_NEARBY,
    val dynamicAlertRadiusMeters: Int = 1_000,
    val plannedStartStop: RouteStop? = null,
    val plannedIntermediateStops: List<RouteStop> = emptyList(),
    val plannedDestinationStop: RouteStop? = null,
    val isPickingMapPoint: Boolean = false,
    val photoRecords: List<CapturedPhotoRecord> = emptyList(),
    val followMyLocation: Boolean = true,
    val isTripNavigationActive: Boolean = false,
    val isHeadingLockEnabled: Boolean = false,
    val headingDegrees: Float = 0f,
    val tripStartRequestToken: Int = 0,
    val fitRouteRequestToken: Int = 0,
    val recenterRequestToken: Int = 0,
    val zoomInRequestToken: Int = 0,
    val zoomOutRequestToken: Int = 0,
    val dynamicZoomTargetLevel: Double? = null,
    val dynamicZoomRequestToken: Int = 0,
    val uTurnTargetPoint: GeoPoint3D? = null,
    val uTurnTargetLabel: String? = null,
    val focusPoint: GeoPoint3D? = null,
    val focusPointToken: Int = 0
)
