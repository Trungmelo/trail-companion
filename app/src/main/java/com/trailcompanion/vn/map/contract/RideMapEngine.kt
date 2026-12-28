package com.trailcompanion.vn.map.contract

import com.trailcompanion.vn.core.model.CapturedPhotoRecord
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.GroupMember
import com.trailcompanion.vn.core.model.ObstacleAlert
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
    val activeTrack: TrailTrack? = null,
    val myLocation: GeoPoint3D? = null,
    val groupMembers: List<GroupMember> = emptyList(),
    val obstacles: List<ObstacleAlert> = emptyList(),
    val photoRecords: List<CapturedPhotoRecord> = emptyList(),
    val followMyLocation: Boolean = true,
    val recenterRequestToken: Int = 0
)
