package com.trailcompanion.vn.map.osmdroid

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.trailcompanion.vn.BuildConfig
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.ObstacleType
import com.trailcompanion.vn.core.model.ObstacleVisibilityMode
import com.trailcompanion.vn.core.util.GeoMath
import com.trailcompanion.vn.map.contract.OsmTileStyle
import com.trailcompanion.vn.map.contract.RideMapRenderState
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Hiển thị bản đồ OpenStreetMap bằng osmdroid:
 * - Hỗ trợ 2 lớp nền: OSM Đường phố tiêu chuẩn & OpenTopoMap (đường đồng mức cao độ).
 * - Vẽ lộ trình GPX/KML/KMZ chia theo 4 bậc màu cao độ đơn giản (Xanh lá / Vàng / Cam / Đỏ) có viền đen tương phản cao.
 * - Vẽ vị trí bản thân, đồng đội trong phòng, điểm cảnh báo chướng ngại vật và điểm chụp ảnh AI.
 * - Tự động lưu cache các ô bản đồ đã xem vào bộ nhớ trong để dùng tiếp khi vào vùng mất sóng.
 */
@Composable
fun OsmDroidRideMapView(
    state: RideMapRenderState,
    onMapDraggedByUser: () -> Unit,
    onMapSingleTap: (GeoPoint3D) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentFollowMyLocation by rememberUpdatedState(state.followMyLocation)
    val currentIsPickingMapPoint by rememberUpdatedState(state.isPickingMapPoint)
    val currentOnMapDraggedByUser by rememberUpdatedState(onMapDraggedByUser)
    val currentOnMapSingleTap by rememberUpdatedState(onMapSingleTap)

    val openTopoSource: OnlineTileSourceBase = remember {
        XYTileSource(
            "OpenTopoMap",
            1,
            17,
            256,
            ".png",
            arrayOf(
                "https://a.tile.opentopomap.org/",
                "https://b.tile.opentopomap.org/",
                "https://c.tile.opentopomap.org/"
            ),
            "© OpenStreetMap contributors, SRTM | © OpenTopoMap"
        )
    }

    remember {
        configureOsmDroidOfflineCache(context)
        true
    }

    var lastFittedTrackId by remember { mutableStateOf<String?>(null) }
    var lastHandledRecenterToken by remember { mutableIntStateOf(0) }
    var lastHandledZoomInToken by remember { mutableIntStateOf(0) }
    var lastHandledZoomOutToken by remember { mutableIntStateOf(0) }
    var lastHandledFocusToken by remember { mutableIntStateOf(0) }
    var lastAnimatedLocation by remember { mutableStateOf<GeoPoint3D?>(null) }

    val mapEventsOverlay = remember {
        MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean {
                if (p != null && currentIsPickingMapPoint) {
                    currentOnMapSingleTap(GeoPoint3D(latitude = p.latitude, longitude = p.longitude))
                    return true
                }
                return false
            }

            override fun longPressHelper(p: GeoPoint?): Boolean = false
        })
    }

    val mapView = remember {
        MapView(context).apply {
            // Bật đầy đủ thao tác chạm 2 ngón zoom in/out và kéo bản đồ bằng tay
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            isTilesScaledToDpi = true
            isFlingEnabled = true
            minZoomLevel = 4.0
            maxZoomLevel = 19.5
            controller.setZoom(13.5)
            // Mặc định mở ở trung tâm Việt Nam / Đà Lạt khi chưa có GPS
            controller.setCenter(GeoPoint(11.9100, 108.4400))
        }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onDetach()
        }
    }

    AndroidView(
        factory = {
            mapView.setOnTouchListener { _, motionEvent ->
                val action = motionEvent.actionMasked
                // Dừng tự động bám tâm ngay khi người dùng kéo tay hoặc chụm/mở 2 ngón zoom
                if ((action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_POINTER_DOWN) &&
                    currentFollowMyLocation
                ) {
                    currentOnMapDraggedByUser()
                }
                false
            }
            mapView
        },
        modifier = modifier,
        update = { view ->
            // Đảm bảo thao tác zoom 2 ngón bằng tay luôn bật
            view.setMultiTouchControls(true)

            // 1. Đổi lớp nền bản đồ (Đường phố vs Địa hình Topo)
            val desiredSource = when (state.tileStyle) {
                OsmTileStyle.STANDARD_STREET -> TileSourceFactory.MAPNIK
                OsmTileStyle.OPEN_TOPO_CONTOUR -> openTopoSource
            }
            if (view.tileProvider.tileSource.name() != desiredSource.name()) {
                view.setTileSource(desiredSource)
            }

            view.overlays.clear()
            // Đặt MapEventsOverlay đầu tiên để bắt sự kiện chạm chọn điểm đầu/giữa/cuối trên bản đồ
            view.overlays.add(mapEventsOverlay)

            // 2. Vẽ các tuyến con trong chế độ Xem tổng quan (nếu bật & bản đồ có >= 2 tuyến con)
            val dynMap = state.activeDynamicMap
            if (state.showAllMapRoutesOverview && dynMap != null && dynMap.routes.size > 1) {
                val routePalette = intArrayOf(
                    Color.rgb(56, 189, 248),  // Xanh dương sáng
                    Color.rgb(168, 85, 247),  // Tím
                    Color.rgb(34, 197, 94),   // Xanh lá
                    Color.rgb(249, 115, 22),  // Cam
                    Color.rgb(236, 72, 153),  // Hồng
                    Color.rgb(234, 179, 8)    // Vàng
                )
                dynMap.routes.forEachIndexed { idx, route ->
                    if (idx == state.selectedRouteIndex) return@forEachIndexed
                    val routeColor = routePalette[idx % routePalette.size]
                    // Vẽ từng segment độc lập — KHÔNG nối điểm cuối segment này với điểm đầu segment khác
                    route.segments.forEach { segPts ->
                        if (segPts.size >= 2) {
                            val outline = Polyline(view).apply {
                                setPoints(segPts.map { GeoPoint(it.latitude, it.longitude) })
                                outlinePaint.color = Color.argb(150, 15, 23, 42)
                                outlinePaint.strokeWidth = 11f
                                outlinePaint.strokeCap = Paint.Cap.ROUND
                                outlinePaint.strokeJoin = Paint.Join.ROUND
                            }
                            view.overlays.add(outline)

                            val branchLine = Polyline(view).apply {
                                setPoints(segPts.map { GeoPoint(it.latitude, it.longitude) })
                                outlinePaint.color = routeColor
                                outlinePaint.strokeWidth = 6.5f
                                outlinePaint.strokeCap = Paint.Cap.ROUND
                                outlinePaint.strokeJoin = Paint.Join.ROUND
                                title = "Tuyến ${idx + 1}: ${route.name} (${GeoMath.formatDistance(route.totalDistanceMeters)})"
                            }
                            view.overlays.add(branchLine)
                        }
                    }
                    route.points.firstOrNull()?.let { startPt ->
                        val startMarker = Marker(view).apply {
                            position = GeoPoint(startPt.latitude, startPt.longitude)
                            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                            icon = createBadgePinDrawable(
                                context = view.context,
                                label = "${idx + 1}. ${route.name.take(14)}",
                                bgColor = routeColor
                            )
                            title = "Tuyến ${idx + 1}: ${route.name}"
                            snippet = "Quãng đường: ${GeoMath.formatDistance(route.totalDistanceMeters)}"
                        }
                        view.overlays.add(startMarker)
                    }
                }
            }

            // 2b. Vẽ vạch lộ trình đang chọn theo từng segment độc lập (chống nối loop / nối chéo)
            state.activeTrack?.let { track ->
                val segmentsToDraw = track.segments.ifEmpty {
                    if (track.points.size >= 2) listOf(track.points) else emptyList()
                }
                segmentsToDraw.forEach { segPts ->
                    if (segPts.size >= 2) {
                        val casingLine = Polyline(view).apply {
                            setPoints(segPts.map { GeoPoint(it.latitude, it.longitude) })
                            outlinePaint.color = Color.argb(215, 15, 23, 42)
                            outlinePaint.strokeWidth = 18f
                            outlinePaint.strokeCap = Paint.Cap.ROUND
                            outlinePaint.strokeJoin = Paint.Join.ROUND
                        }
                        view.overlays.add(casingLine)
                    }
                }

                track.coloredSegments.forEach { segment ->
                    if (segment.points.size >= 2) {
                        val segLine = Polyline(view).apply {
                            setPoints(segment.points.map { GeoPoint(it.latitude, it.longitude) })
                            outlinePaint.color = segment.band.colorArgb
                            outlinePaint.strokeWidth = 11f
                            outlinePaint.strokeCap = Paint.Cap.ROUND
                            outlinePaint.strokeJoin = Paint.Join.ROUND
                            title = "${segment.band.labelVn} (${segment.band.rangeText})"
                        }
                        view.overlays.add(segLine)
                    }
                }

                // Ghim điểm đầu & điểm cuối rõ ràng của tuyến đang chọn (khi chưa đặt ghim từ Route Planner)
                if (state.plannedStartStop == null && track.points.size >= 2) {
                    val startPt = track.points.first()
                    val endPt = track.points.last()
                    val isRealLoop = GeoMath.distanceMeters(startPt, endPt) < 40.0
                    view.overlays.add(
                        Marker(view).apply {
                            position = GeoPoint(startPt.latitude, startPt.longitude)
                            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                            icon = createBadgePinDrawable(
                                context = view.context,
                                label = if (isRealLoop) "🚩 ĐẦU / CUỐI" else "🚩 BẮT ĐẦU",
                                bgColor = Color.rgb(22, 163, 74)
                            )
                            title = "Điểm bắt đầu: ${track.name}"
                        }
                    )
                    if (!isRealLoop) {
                        view.overlays.add(
                            Marker(view).apply {
                                position = GeoPoint(endPt.latitude, endPt.longitude)
                                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                                icon = createBadgePinDrawable(
                                    context = view.context,
                                    label = "🏁 KẾT THÚC",
                                    bgColor = Color.rgb(220, 38, 38)
                                )
                                title = "Điểm kết thúc: ${track.name}"
                            }
                        )
                    }
                }

                // Tự động zoom vừa khung tuyến đang chọn hoặc toàn bộ gói KMZ ở chế độ tổng quan
                val fitKey = if (state.showAllMapRoutesOverview && dynMap != null && dynMap.routes.size > 1) {
                    "overview:${dynMap.id}"
                } else {
                    "track:${track.id}"
                }
                if (lastFittedTrackId != fitKey) {
                    val fitPoints = if (state.showAllMapRoutesOverview && dynMap != null && dynMap.routes.size > 1) {
                        dynMap.routes.flatMap { it.points }
                    } else {
                        track.points
                    }
                    if (fitPoints.isNotEmpty()) {
                        lastFittedTrackId = fitKey
                        fitTrackBounds(view, fitPoints.map { GeoPoint(it.latitude, it.longitude) })
                    }
                }
            }

            // 3. Vẽ các điểm chướng ngại vật (đã lọc theo chế độ Hiện hết / Động tới gần / Tắt)
            val referenceLoc = state.myLocation ?: state.activeTrack?.points?.firstOrNull()
            state.obstacles.forEach { obs ->
                val distMeters = referenceLoc?.let { GeoMath.distanceMeters(it, obs.point) }
                val marker = Marker(view).apply {
                    position = GeoPoint(obs.point.latitude, obs.point.longitude)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    val bgColor = when (obs.type) {
                        ObstacleType.SOS_ACCIDENT -> Color.rgb(220, 38, 38)
                        ObstacleType.LANDSLIDE_ROCK, ObstacleType.STEEP_SLOPE -> Color.rgb(234, 88, 12)
                        else -> Color.rgb(217, 119, 6)
                    }
                    val badgeLabel = if (
                        state.obstacleVisibilityMode == ObstacleVisibilityMode.DYNAMIC_NEARBY &&
                        distMeters != null
                    ) {
                        "⚠ ${obs.type.badgeText} • ${GeoMath.formatDistance(distMeters)}"
                    } else {
                        "⚠ ${obs.type.badgeText}"
                    }
                    icon = createBadgePinDrawable(
                        context = view.context,
                        label = badgeLabel,
                        bgColor = bgColor
                    )
                    title = obs.title
                    val distancePrefix = distMeters?.let { "Cách bạn ${GeoMath.formatDistance(it)} • " }.orEmpty()
                    snippet = "$distancePrefix${obs.description}\n(${obs.reportedBy} • Cao độ ${obs.point.altitudeMeters.roundToInt()}m)"
                }
                view.overlays.add(marker)
            }

            // 4. Vẽ các điểm đã chụp ảnh trên đường kèm tóm tắt vật thể AI
            state.photoRecords.forEach { photo ->
                val marker = Marker(view).apply {
                    position = GeoPoint(photo.point.latitude, photo.point.longitude)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    icon = createBadgePinDrawable(
                        context = view.context,
                        label = "📷 ${photo.point.altitudeMeters.roundToInt()}m",
                        bgColor = Color.rgb(124, 58, 237)
                    )
                    title = "Ảnh chụp lúc ${photo.formattedTime}"
                    snippet = "Cao độ: ${photo.point.altitudeMeters.roundToInt()}m\nNhận diện: ${photo.summaryTextVn}"
                }
                view.overlays.add(marker)
            }

            // 5. Vẽ vị trí các thành viên trong phòng chạy chung (MQTT AES-256)
            state.groupMembers.forEach { member ->
                val ageSec = max(0L, (System.currentTimeMillis() - member.lastUpdatedMs) / 1000L)
                val staleSuffix = if (ageSec > 90) " (mất tín hiệu ${ageSec / 60}p)" else ""
                val badgeColor = when {
                    member.isSosActive -> Color.rgb(220, 38, 38)
                    ageSec > 90 -> Color.rgb(100, 116, 139)
                    else -> Color.rgb(22, 163, 74)
                }
                val labelText = if (member.isSosActive) {
                    "🆘 SOS: ${member.displayName}"
                } else {
                    "🏍 ${member.displayName} • ${member.speedKmh.roundToInt()}km/h"
                }
                val marker = Marker(view).apply {
                    position = GeoPoint(member.point.latitude, member.point.longitude)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    icon = createBadgePinDrawable(view.context, labelText, badgeColor)
                    title = "${member.displayName}$staleSuffix"
                    snippet = "Tốc độ: ${member.speedKmh.roundToInt()} km/h • Pin: ${member.batteryPercent}% • Cao độ: ${member.point.altitudeMeters.roundToInt()}m"
                }
                view.overlays.add(marker)
            }

            // 5b. Vẽ các điểm hành trình đang lập (Điểm đầu A → Các điểm dừng ở giữa → Điểm cuối Đích)
            state.plannedStartStop?.let { stop ->
                val marker = Marker(view).apply {
                    position = GeoPoint(stop.point.latitude, stop.point.longitude)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    icon = createBadgePinDrawable(
                        context = view.context,
                        label = "🚩 A: ${stop.name.take(18)}",
                        bgColor = Color.rgb(22, 163, 74)
                    )
                    title = "Điểm bắt đầu: ${stop.name}"
                    snippet = stop.subtitle
                }
                view.overlays.add(marker)
            }

            state.plannedIntermediateStops.forEachIndexed { idx, stop ->
                val marker = Marker(view).apply {
                    position = GeoPoint(stop.point.latitude, stop.point.longitude)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    icon = createBadgePinDrawable(
                        context = view.context,
                        label = "📍 ${idx + 1}: ${stop.name.take(16)}",
                        bgColor = Color.rgb(2, 132, 199)
                    )
                    title = "Điểm dừng giữa #${idx + 1}: ${stop.name}"
                    snippet = stop.subtitle
                }
                view.overlays.add(marker)
            }

            state.plannedDestinationStop?.let { stop ->
                val marker = Marker(view).apply {
                    position = GeoPoint(stop.point.latitude, stop.point.longitude)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    icon = createBadgePinDrawable(
                        context = view.context,
                        label = "🏁 Đích: ${stop.name.take(16)}",
                        bgColor = Color.rgb(220, 38, 38)
                    )
                    title = "Điểm kết thúc: ${stop.name}"
                    snippet = stop.subtitle
                }
                view.overlays.add(marker)
            }

            // 6. Vẽ vị trí hiện tại của người dùng
            state.myLocation?.let { loc ->
                val myGeo = GeoPoint(loc.latitude, loc.longitude)
                val meMarker = Marker(view).apply {
                    position = myGeo
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    icon = createMyLocationDotDrawable(view.context)
                    title = "Vị trí của bạn (${loc.altitudeMeters.roundToInt()}m)"
                }
                view.overlays.add(meMarker)

                val recenterRequested = state.recenterRequestToken != lastHandledRecenterToken
                val locationMoved = loc != lastAnimatedLocation
                if (recenterRequested || (state.followMyLocation && locationMoved)) {
                    lastHandledRecenterToken = state.recenterRequestToken
                    lastAnimatedLocation = loc
                    view.controller.animateTo(myGeo)
                }
            }

            // 7. Xử lý điều khiển Zoom In / Zoom Out từ nút trên màn hình
            if (state.zoomInRequestToken != lastHandledZoomInToken) {
                lastHandledZoomInToken = state.zoomInRequestToken
                view.controller.zoomIn()
            }
            if (state.zoomOutRequestToken != lastHandledZoomOutToken) {
                lastHandledZoomOutToken = state.zoomOutRequestToken
                view.controller.zoomOut()
            }

            // 8. Di chuyển tới địa điểm người dùng vừa chọn khi tìm kiếm
            if (state.focusPoint != null && state.focusPointToken != lastHandledFocusToken) {
                lastHandledFocusToken = state.focusPointToken
                val targetGeo = GeoPoint(state.focusPoint.latitude, state.focusPoint.longitude)
                if (view.zoomLevelDouble < 13.5) {
                    view.controller.setZoom(14.5)
                }
                view.controller.animateTo(targetGeo)
            }

            view.invalidate()
        }
    )
}

private fun configureOsmDroidOfflineCache(context: Context) {
    val osmConfig = Configuration.getInstance()
    osmConfig.userAgentValue = "${BuildConfig.APPLICATION_ID}/${BuildConfig.VERSION_NAME}"
    val baseDir = File(context.filesDir, "osmdroid").apply { mkdirs() }
    val tileCache = File(context.cacheDir, "osmdroid_tiles").apply { mkdirs() }
    osmConfig.osmdroidBasePath = baseDir
    osmConfig.osmdroidTileCache = tileCache
    // Cho phép lưu cache bản đồ tới 250MB để đi vào vùng mất sóng vẫn còn dữ liệu bản đồ đã xem
    osmConfig.tileFileSystemCacheMaxBytes = 250L * 1024L * 1024L
    osmConfig.tileFileSystemCacheTrimBytes = 200L * 1024L * 1024L
}

private fun fitTrackBounds(mapView: MapView, points: List<GeoPoint>) {
    if (points.isEmpty()) return
    if (points.size == 1) {
        mapView.controller.setCenter(points.first())
        mapView.controller.setZoom(15.0)
        return
    }
    var minLat = Double.MAX_VALUE
    var maxLat = -Double.MAX_VALUE
    var minLon = Double.MAX_VALUE
    var maxLon = -Double.MAX_VALUE
    points.forEach { p ->
        minLat = min(minLat, p.latitude)
        maxLat = max(maxLat, p.latitude)
        minLon = min(minLon, p.longitude)
        maxLon = max(maxLon, p.longitude)
    }
    val padLat = max(0.003, (maxLat - minLat) * 0.15)
    val padLon = max(0.003, (maxLon - minLon) * 0.15)
    val box = BoundingBox(maxLat + padLat, maxLon + padLon, minLat - padLat, minLon - padLon)
    mapView.post {
        runCatching {
            mapView.zoomToBoundingBox(box, true)
        }
    }
}

private fun createBadgePinDrawable(context: Context, label: String, bgColor: Int): BitmapDrawable {
    val density = context.resources.displayMetrics.density
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11.5f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val padX = 8f * density
    val padY = 5f * density
    val pointerHeight = 7f * density
    val textWidth = textPaint.measureText(label)
    val boxWidth = textWidth + padX * 2
    val boxHeight = 22f * density + padY
    val totalWidth = max(24, boxWidth.roundToInt() + 4)
    val totalHeight = max(28, (boxHeight + pointerHeight).roundToInt() + 4)

    val bitmap = Bitmap.createBitmap(totalWidth, totalHeight, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = bgColor
        style = Paint.Style.FILL
    }
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
    }

    val rect = RectF(2f, 2f, totalWidth - 2f, boxHeight)
    canvas.drawRoundRect(rect, 8f * density, 8f * density, bgPaint)
    canvas.drawRoundRect(rect, 8f * density, 8f * density, strokePaint)

    // Mũi nhọn ghim xuống đúng tọa độ
    val cx = totalWidth / 2f
    val path = android.graphics.Path().apply {
        moveTo(cx - 5f * density, boxHeight - 1f)
        lineTo(cx + 5f * density, boxHeight - 1f)
        lineTo(cx, totalHeight - 1f)
        close()
    }
    canvas.drawPath(path, bgPaint)

    val fontMetrics = textPaint.fontMetrics
    val textY = rect.centerY() - (fontMetrics.ascent + fontMetrics.descent) / 2f
    canvas.drawText(label, (totalWidth - textWidth) / 2f, textY, textPaint)

    return BitmapDrawable(context.resources, bitmap)
}

private fun createMyLocationDotDrawable(context: Context): BitmapDrawable {
    val density = context.resources.displayMetrics.density
    val size = (30f * density).roundToInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = size / 2f

    // Vòng hào quang bán trong suốt
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(80, 14, 165, 233)
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cx, cx - 2f, haloPaint)

    // Viền trắng
    val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cx, 9.5f * density, whitePaint)

    // Tâm xanh dương đậm
    val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(2, 132, 199)
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cx, 7f * density, corePaint)

    return BitmapDrawable(context.resources, bitmap)
}
