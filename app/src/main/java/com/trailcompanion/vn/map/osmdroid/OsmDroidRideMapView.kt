package com.trailcompanion.vn.map.osmdroid

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.view.MotionEvent
import android.view.animation.DecelerateInterpolator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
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
import com.trailcompanion.vn.core.model.MapVisibleBounds
import com.trailcompanion.vn.core.model.ObstacleAlert
import com.trailcompanion.vn.core.model.ObstacleType
import com.trailcompanion.vn.core.model.ObstacleVisibilityMode
import com.trailcompanion.vn.core.util.GeoMath
import com.trailcompanion.vn.map.contract.NavigationCameraConfig
import com.trailcompanion.vn.map.contract.OsmTileStyle
import com.trailcompanion.vn.map.contract.RideMapRenderState
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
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
    onVisibleBoundsChanged: (MapVisibleBounds) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentFollowMyLocation by rememberUpdatedState(state.followMyLocation)
    val currentIsPickingMapPoint by rememberUpdatedState(state.isPickingMapPoint)
    val currentOnMapDraggedByUser by rememberUpdatedState(onMapDraggedByUser)
    val currentOnMapSingleTap by rememberUpdatedState(onMapSingleTap)
    val currentOnVisibleBoundsChanged by rememberUpdatedState(onVisibleBoundsChanged)

    val openTopoSource: OnlineTileSourceBase = remember {
        OfflineTileDownloader.createOpenTopoTileSource()
    }

    remember {
        configureOsmDroidOfflineCache(context)
        true
    }

    var lastFittedTrackId by remember { mutableStateOf<String?>(null) }
    var lastHandledFitRouteToken by remember { mutableIntStateOf(0) }
    var lastHandledTripStartToken by remember { mutableIntStateOf(0) }
    var pendingInitialGpsSnapOnStart by remember { mutableStateOf(false) }
    var lastHandledRecenterToken by remember { mutableIntStateOf(0) }
    var lastHandledZoomInToken by remember { mutableIntStateOf(0) }
    var lastHandledZoomOutToken by remember { mutableIntStateOf(0) }
    var lastHandledDynamicZoomToken by remember { mutableIntStateOf(0) }
    var lastHandledFocusToken by remember { mutableIntStateOf(0) }
    var lastAnimatedLocation by remember { mutableStateOf<GeoPoint3D?>(null) }
    var lastTargetOrientation by remember { mutableFloatStateOf(0f) }
    var lastCameraHeading by remember { mutableFloatStateOf(0f) }
    var isAnimatingToNorth by remember { mutableStateOf(false) }
    var orientationAnimator by remember { mutableStateOf<ValueAnimator?>(null) }
    // Theo dõi mức zoom thực tế qua MapListener để mật độ nhãn cảnh báo luôn nhất quán khi zoom bằng tay (BUG-010)
    var observedZoomBucket by remember { mutableDoubleStateOf(14.0) }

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
            // BUG-016: Tắt phóng đại tile theo DPI quá mức (tránh vỡ hạt / nhòe chữ trên màn hình độ phân giải cao)
            isTilesScaledToDpi = false
            tilesScaleFactor = 1.15f
            isFlingEnabled = true
            minZoomLevel = 4.0
            maxZoomLevel = 18.0
            controller.setZoom(14.0)
            // Mặc định mở ở trung tâm Việt Nam / Đà Lạt khi chưa có GPS
            controller.setCenter(GeoPoint(11.9100, 108.4400))

            addMapListener(object : MapListener {
                override fun onScroll(event: ScrollEvent?): Boolean {
                    emitVisibleBounds(this@apply) { currentOnVisibleBoundsChanged(it) }
                    return false
                }

                override fun onZoom(event: ZoomEvent?): Boolean {
                    val bucket = (zoomLevelDouble * 4.0).roundToInt() / 4.0
                    if (abs(bucket - observedZoomBucket) >= 0.24) {
                        observedZoomBucket = bucket
                    }
                    emitVisibleBounds(this@apply) { currentOnVisibleBoundsChanged(it) }
                    return false
                }
            })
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
            orientationAnimator?.cancel()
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

            // 1. Đổi lớp nền bản đồ (Đường phố vs Địa hình Topo) & giới hạn đúng maxZoomLevel để chống vỡ hạt (BUG-016)
            val desiredSource = when (state.tileStyle) {
                OsmTileStyle.STANDARD_STREET -> TileSourceFactory.MAPNIK
                OsmTileStyle.OPEN_TOPO_CONTOUR -> openTopoSource
            }
            val sourceMaxZoom = when (state.tileStyle) {
                OsmTileStyle.STANDARD_STREET -> 18.0
                OsmTileStyle.OPEN_TOPO_CONTOUR -> 17.0
            }
            view.maxZoomLevel = sourceMaxZoom
            if (view.zoomLevelDouble > sourceMaxZoom) {
                view.controller.setZoom(sourceMaxZoom)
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

            // 2b. Vẽ vạch lộ trình đang chọn:
            // - BUG-003: Nếu là Đường chim bay offline -> vẽ nét đứt + nhãn "Đường chim bay" rõ ràng.
            // - BUG-010: Nếu là lộ trình thật -> vẽ 3 lớp viền (Trắng ngoài + Đen giữa + Màu cao độ lõi) để nổi bật trên mọi nền map.
            state.activeTrack?.let { track ->
                val segmentsToDraw = track.segments.ifEmpty {
                    if (track.points.size >= 2) listOf(track.points) else emptyList()
                }
                if (track.isStraightLineFallback) {
                    val dashEffect = DashPathEffect(floatArrayOf(28f, 18f), 0f)
                    segmentsToDraw.forEach { segPts ->
                        if (segPts.size >= 2) {
                            val outerWhite = Polyline(view).apply {
                                setPoints(segPts.map { GeoPoint(it.latitude, it.longitude) })
                                outlinePaint.color = Color.argb(230, 255, 255, 255)
                                outlinePaint.strokeWidth = 17f
                                outlinePaint.pathEffect = dashEffect
                                outlinePaint.strokeCap = Paint.Cap.ROUND
                            }
                            view.overlays.add(outerWhite)

                            val dashedLine = Polyline(view).apply {
                                setPoints(segPts.map { GeoPoint(it.latitude, it.longitude) })
                                outlinePaint.color = Color.rgb(219, 39, 119) // Hồng đậm dễ nhận ra khác đường bộ
                                outlinePaint.strokeWidth = 10f
                                outlinePaint.pathEffect = dashEffect
                                outlinePaint.strokeCap = Paint.Cap.ROUND
                                title = "Đường chim bay (chỉ tham khảo hướng)"
                            }
                            view.overlays.add(dashedLine)
                        }
                    }
                    // Gắn nhãn "Đường chim bay" ngay giữa tuyến
                    val midPt = track.points.getOrNull(track.points.size / 2)
                    if (midPt != null) {
                        view.overlays.add(
                            Marker(view).apply {
                                position = GeoPoint(midPt.latitude, midPt.longitude)
                                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                                icon = createBadgePinDrawable(
                                    context = view.context,
                                    label = "✈ ĐƯỜNG CHIM BAY",
                                    bgColor = Color.rgb(190, 24, 93)
                                )
                                title = "Đường chim bay (Offline)"
                                snippet = "Nối thẳng tham khảo hướng — KHÔNG phải đường đi thực tế"
                            }
                        )
                    }
                } else {
                    segmentsToDraw.forEach { segPts ->
                        if (segPts.size >= 2) {
                            val whiteHaloLine = Polyline(view).apply {
                                setPoints(segPts.map { GeoPoint(it.latitude, it.longitude) })
                                outlinePaint.color = Color.argb(235, 255, 255, 255)
                                outlinePaint.strokeWidth = 23f
                                outlinePaint.strokeCap = Paint.Cap.ROUND
                                outlinePaint.strokeJoin = Paint.Join.ROUND
                            }
                            view.overlays.add(whiteHaloLine)

                            val casingLine = Polyline(view).apply {
                                setPoints(segPts.map { GeoPoint(it.latitude, it.longitude) })
                                outlinePaint.color = Color.argb(230, 15, 23, 42)
                                outlinePaint.strokeWidth = 17f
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
                                outlinePaint.strokeWidth = 10.5f
                                outlinePaint.strokeCap = Paint.Cap.ROUND
                                outlinePaint.strokeJoin = Paint.Join.ROUND
                                title = "${segment.band.labelVn} (${segment.band.rangeText})"
                            }
                            view.overlays.add(segLine)
                        }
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
                val explicitFitRequested = state.fitRouteRequestToken != lastHandledFitRouteToken
                if (lastFittedTrackId != fitKey || explicitFitRequested) {
                    lastHandledFitRouteToken = state.fitRouteRequestToken
                    lastFittedTrackId = fitKey
                    // Khi đang dẫn đường (VD vừa Auto-Rerouting nhảy sang tuyến mới), KHÔNG zoom tổng quan làm mất bám GPS!
                    if (!state.isTripNavigationActive || explicitFitRequested) {
                        val fitPoints = if (state.showAllMapRoutesOverview && dynMap != null && dynMap.routes.size > 1) {
                            dynMap.routes.flatMap { it.points }
                        } else {
                            track.points
                        }
                        if (fitPoints.isNotEmpty()) {
                            fitTrackBounds(view, fitPoints.map { GeoPoint(it.latitude, it.longitude) })
                        }
                    }
                }
            }

            // Đọc observedZoomBucket để Compose tự động cập nhật mật độ nhãn cảnh báo mỗi lần zoom tay/nút (BUG-010)
            val effectiveZoomForLabels = max(view.zoomLevelDouble, observedZoomBucket.coerceAtMost(view.maxZoomLevel))

            // 3. Vẽ các điểm đã chụp ảnh trên đường kèm tóm tắt vật thể AI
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

            // 4. Vẽ các điểm chướng ngại vật (BUG-010: lọc theo đúng khoảng cách pixel thực trên màn hình -> 0% chồng đè!)
            val referenceLoc = state.myLocation ?: state.activeTrack?.points?.firstOrNull()
            val showFullHazardLabels = effectiveZoomForLabels >= 16.5
            val declutteredObstacles = declutterObstaclesByScreenSpace(
                mapView = view,
                obstacles = state.obstacles,
                showFullLabels = showFullHazardLabels
            )
            declutteredObstacles.forEach { obs ->
                val distMeters = referenceLoc?.let { GeoMath.distanceMeters(it, obs.point) }
                val bgColor = when (obs.type) {
                    ObstacleType.SOS_ACCIDENT -> Color.rgb(220, 38, 38)
                    ObstacleType.LANDSLIDE_ROCK, ObstacleType.STEEP_SLOPE -> Color.rgb(234, 88, 12)
                    else -> Color.rgb(217, 119, 6)
                }
                val markerIcon = if (!showFullHazardLabels && obs.type != ObstacleType.SOS_ACCIDENT) {
                    createCompactWarningPinDrawable(view.context, bgColor)
                } else {
                    val badgeLabel = if (
                        state.obstacleVisibilityMode == ObstacleVisibilityMode.DYNAMIC_NEARBY &&
                        distMeters != null
                    ) {
                        "⚠ ${obs.type.badgeText} • ${GeoMath.formatDistance(distMeters)}"
                    } else {
                        "⚠ ${obs.type.badgeText}"
                    }
                    createBadgePinDrawable(
                        context = view.context,
                        label = badgeLabel,
                        bgColor = bgColor
                    )
                }
                val marker = Marker(view).apply {
                    position = GeoPoint(obs.point.latitude, obs.point.longitude)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    icon = markerIcon
                    title = obs.title
                    val distancePrefix = distMeters?.let { "Cách bạn ${GeoMath.formatDistance(it)} • " }.orEmpty()
                    snippet = "$distancePrefix${obs.description}\n(${obs.reportedBy} • Cao độ ${obs.point.altitudeMeters.roundToInt()}m)"
                }
                view.overlays.add(marker)
            }

            // 5. Vẽ đồng đội SAU cảnh báo để tên đồng đội KHÔNG BAO GIỜ bị icon cảnh báo che mất (BUG-010)
            state.groupMembers.forEach { member ->
                val ageSec = max(0L, (System.currentTimeMillis() - member.lastUpdatedMs) / 1000L)
                val staleSuffix = if (ageSec > 90) " (mất tín hiệu ${ageSec / 60}p)" else ""
                val badgeColor = when {
                    member.isSosActive -> Color.rgb(220, 38, 38)
                    ageSec > 90 -> Color.rgb(100, 116, 139)
                    else -> Color.rgb(22, 163, 74)
                }
                val labelText = if (member.isSosActive) {
                    "🆘 ${member.displayName.take(10)}"
                } else {
                    "🏍 ${member.displayName.take(10)}"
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

            // 5c. Ghim điểm Quay đầu (U-turn) dễ nhất tiếp theo khi người chạy bấm nút "Quay đầu"
            state.uTurnTargetPoint?.let { uTurnPt ->
                val uTurnMarker = Marker(view).apply {
                    position = GeoPoint(uTurnPt.latitude, uTurnPt.longitude)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    icon = createBadgePinDrawable(
                        context = view.context,
                        label = "↩ QUAY ĐẦU",
                        bgColor = Color.rgb(124, 58, 237)
                    )
                    title = state.uTurnTargetLabel ?: "Điểm quay đầu dễ nhất tiếp theo"
                    snippet = "Đi tới điểm này để quay đầu an toàn ra đường lớn"
                }
                view.overlays.add(uTurnMarker)
            }

            // 6. Vẽ vị trí hiện tại & điều khiển góc xoay Heading-Up (BUG-002 & BUG-023)
            val headingRotationModeOn = state.isHeadingLockEnabled || state.isTripNavigationActive
            val isHeadingUpFollowing = headingRotationModeOn && state.followMyLocation
            val navAnchorLocation = state.myLocation ?: if (headingRotationModeOn) {
                state.activeTrack?.points?.firstOrNull()
            } else {
                null
            }

            // 6a. Xoay bản đồ theo hướng đi tới khi bật Khóa hướng / Trip;
            // BUG-023: Luôn đảm bảo trả bản đồ thẳng về hướng Bắc (0°) khi tắt Khóa hướng / kết thúc Trip!
            val tripStartRequested = state.tripStartRequestToken != lastHandledTripStartToken
            val recenterRequested = state.recenterRequestToken != lastHandledRecenterToken
            val dynamicZoomRequested = state.dynamicZoomRequestToken != lastHandledDynamicZoomToken

            if (tripStartRequested) {
                lastHandledTripStartToken = state.tripStartRequestToken
                pendingInitialGpsSnapOnStart = true
            }
            if (!state.isTripNavigationActive) {
                pendingInitialGpsSnapOnStart = false
            }

            if (isHeadingUpFollowing) {
                isAnimatingToNorth = false
                val targetOrientation = GeoMath.normalizeDegrees(-state.headingDegrees)
                val deltaFromCurrent = abs(GeoMath.shortestAngleDeltaDegrees(view.mapOrientation, targetOrientation))
                val deltaFromLastTarget = abs(GeoMath.shortestAngleDeltaDegrees(lastTargetOrientation, targetOrientation))
                if (tripStartRequested || recenterRequested || (deltaFromCurrent >= 1.5f && deltaFromLastTarget >= 1.5f)) {
                    lastTargetOrientation = targetOrientation
                    orientationAnimator?.cancel()
                    orientationAnimator = animateMapOrientationSmoothly(view, targetOrientation)
                }
            } else if (!headingRotationModeOn) {
                val distFromNorth = abs(GeoMath.shortestAngleDeltaDegrees(view.mapOrientation, 0f))
                if (distFromNorth >= 0.5f && !isAnimatingToNorth) {
                    isAnimatingToNorth = true
                    lastTargetOrientation = 0f
                    orientationAnimator?.cancel()
                    orientationAnimator = animateMapOrientationSmoothly(view, 0f) {
                        isAnimatingToNorth = false
                    }
                } else if (distFromNorth < 0.5f) {
                    isAnimatingToNorth = false
                    if (view.mapOrientation != 0f) {
                        view.setMapOrientation(0f, true)
                    }
                }
            }

            navAnchorLocation?.let { loc ->
                val myGeo = GeoPoint(loc.latitude, loc.longitude)
                val markerIcon = if (headingRotationModeOn) {
                    // Khi khóa bám hướng, bản đồ đã xoay theo hướng đi nên mũi tên chỉ thẳng lên 12 giờ (0°).
                    // Khi người dùng kéo tay xem chỗ khác, mũi tên tự xoay đúng hướng thực tế trên bản đồ.
                    val screenArrowAngle = if (state.followMyLocation) {
                        0f
                    } else {
                        GeoMath.normalizeDegrees(state.headingDegrees + view.mapOrientation)
                    }
                    createNavigationArrowDrawable(view.context, screenArrowAngle)
                } else {
                    createMyLocationDotDrawable(view.context)
                }

                val meMarker = Marker(view).apply {
                    position = myGeo
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    icon = markerIcon
                    title = if (headingRotationModeOn) {
                        "Hướng ${state.headingDegrees.roundToInt()}° (${loc.altitudeMeters.roundToInt()}m)"
                    } else {
                        "Vị trí của bạn (${loc.altitudeMeters.roundToInt()}m)"
                    }
                }
                view.overlays.add(meMarker)

                val locationMoved = loc != lastAnimatedLocation
                val headingChangedDuringTrip = isHeadingUpFollowing &&
                    abs(GeoMath.shortestAngleDeltaDegrees(lastCameraHeading, state.headingDegrees)) >= 6f

                // Yêu cầu 1 (Start Navigation): Bấm Bắt đầu lập tức zoom vào đúng vị trí GPS ở ZOOM_LEVEL_DEFAULT_TRACKING
                // (nếu GPS chưa có ngay lúc bấm, sẽ lập tức snap + zoom ngay khi có GPS đầu tiên!)
                val shouldSnapToStartGps = pendingInitialGpsSnapOnStart && state.myLocation != null
                val defaultTrackingZoom = min(view.maxZoomLevel, NavigationCameraConfig.ZOOM_LEVEL_DEFAULT_TRACKING)

                // Yêu cầu 3 (Dynamic Speed-based Zoom): áp dụng mức zoom mục tiêu mượt khi tốc độ vượt ngưỡng duy trì
                val dynamicZoomTarget = if (
                    dynamicZoomRequested &&
                    state.isTripNavigationActive &&
                    state.followMyLocation &&
                    state.dynamicZoomTargetLevel != null
                ) {
                    state.dynamicZoomTargetLevel.coerceIn(view.minZoomLevel, view.maxZoomLevel)
                } else {
                    null
                }
                if (dynamicZoomRequested) {
                    lastHandledDynamicZoomToken = state.dynamicZoomRequestToken
                }

                val shouldForceZoom = shouldSnapToStartGps ||
                    (tripStartRequested && state.myLocation == null) ||
                    (recenterRequested && view.zoomLevelDouble < defaultTrackingZoom - 0.5) ||
                    dynamicZoomTarget != null

                val targetZoom = when {
                    shouldSnapToStartGps -> defaultTrackingZoom
                    tripStartRequested -> defaultTrackingZoom
                    dynamicZoomTarget != null -> dynamicZoomTarget
                    recenterRequested && view.zoomLevelDouble < defaultTrackingZoom - 0.5 -> defaultTrackingZoom
                    else -> view.zoomLevelDouble
                }

                if (shouldSnapToStartGps) {
                    pendingInitialGpsSnapOnStart = false
                }

                if (
                    shouldSnapToStartGps ||
                    tripStartRequested ||
                    recenterRequested ||
                    dynamicZoomTarget != null ||
                    (state.followMyLocation && (locationMoved || headingChangedDuringTrip))
                ) {
                    lastHandledRecenterToken = state.recenterRequestToken
                    lastAnimatedLocation = loc
                    lastCameraHeading = state.headingDegrees
                    val cameraTargetGeo = if (shouldSnapToStartGps) {
                        // Khi vừa bấm Bắt đầu: đặt tâm đúng ngay vị trí GPS hiện tại
                        myGeo
                    } else if (state.isTripNavigationActive && state.followMyLocation) {
                        // Khi đang chạy: đẩy tâm camera về phía trước theo hướng đi để mũi tên ở 1/3 dưới màn hình
                        val lookAheadMeters = lookAheadDistanceMetersForZoom(targetZoom)
                        val aheadPt = GeoMath.destinationPoint(
                            origin = loc,
                            bearingDegrees = state.headingDegrees.toDouble(),
                            distanceMeters = lookAheadMeters
                        )
                        GeoPoint(aheadPt.latitude, aheadPt.longitude)
                    } else {
                        myGeo
                    }
                    if (shouldForceZoom) {
                        val animMs = if (dynamicZoomTarget != null) {
                            NavigationCameraConfig.DYNAMIC_ZOOM_ANIMATION_MS
                        } else {
                            380L
                        }
                        view.controller.animateTo(cameraTargetGeo, targetZoom, animMs)
                    } else {
                        view.controller.animateTo(cameraTargetGeo)
                    }
                }
            }

            // 7. Xử lý điều khiển Zoom In / Zoom Out nhảy theo mức số nguyên sắc nét (BUG-016)
            if (state.zoomInRequestToken != lastHandledZoomInToken) {
                lastHandledZoomInToken = state.zoomInRequestToken
                val nextIntZoom = min(view.maxZoomLevel, floor(view.zoomLevelDouble) + 1.0)
                view.controller.zoomTo(nextIntZoom, 200L)
            }
            if (state.zoomOutRequestToken != lastHandledZoomOutToken) {
                lastHandledZoomOutToken = state.zoomOutRequestToken
                val prevIntZoom = max(view.minZoomLevel, ceil(view.zoomLevelDouble) - 1.0)
                view.controller.zoomTo(prevIntZoom, 200L)
            }

            // 8. Di chuyển & zoom đủ gần (17.0 sắc nét) tới địa điểm vừa tìm kiếm / vị trí hiện tại
            if (state.focusPoint != null && state.focusPointToken != lastHandledFocusToken) {
                lastHandledFocusToken = state.focusPointToken
                val targetGeo = GeoPoint(state.focusPoint.latitude, state.focusPoint.longitude)
                val targetZoom = max(view.zoomLevelDouble, min(view.maxZoomLevel, 17.0))
                view.controller.animateTo(targetGeo, targetZoom, 400L)
            }

            view.invalidate()
        }
    )
}

internal fun configureOsmDroidOfflineCache(context: Context) {
    val osmConfig = Configuration.getInstance()
    osmConfig.userAgentValue = "${BuildConfig.APPLICATION_ID}/${BuildConfig.VERSION_NAME}"
    val baseDir = File(context.filesDir, "osmdroid").apply { mkdirs() }
    val tileCache = File(context.cacheDir, "osmdroid_tiles").apply { mkdirs() }
    osmConfig.osmdroidBasePath = baseDir
    osmConfig.osmdroidTileCache = tileCache
    osmConfig.cacheMapTileCount = 18
    osmConfig.cacheMapTileOvershoot = 18
    // Cho phép lưu cache bản đồ tới 250MB để đi vào vùng mất sóng vẫn còn dữ liệu bản đồ đã xem
    osmConfig.tileFileSystemCacheMaxBytes = 250L * 1024L * 1024L
    osmConfig.tileFileSystemCacheTrimBytes = 200L * 1024L * 1024L
}

private fun emitVisibleBounds(mapView: MapView, onBounds: (MapVisibleBounds) -> Unit) {
    val box = mapView.boundingBox ?: return
    if (box.latNorth > box.latSouth && box.lonEast > box.lonWest) {
        onBounds(
            MapVisibleBounds(
                minLat = box.latSouth,
                maxLat = box.latNorth,
                minLon = box.lonWest,
                maxLon = box.lonEast
            )
        )
    }
}

/**
 * BUG-010: Lọc chồng đè nhãn cảnh báo theo đúng tọa độ pixel thực tế trên màn hình (`projection.toPixels`).
 * - Khi hiện icon tròn gọn: tối thiểu cách nhau 30dp.
 * - Khi hiện nhãn chữ đầy đủ: tối thiểu cách nhau 126dp ngang x 38dp dọc -> đảm bảo 0% đè nhau!
 */
private fun declutterObstaclesByScreenSpace(
    mapView: MapView,
    obstacles: List<ObstacleAlert>,
    showFullLabels: Boolean
): List<ObstacleAlert> {
    if (obstacles.size <= 1) return obstacles
    val density = mapView.context.resources.displayMetrics.density
    val minDxPx = (if (showFullLabels) 126f else 30f) * density
    val minDyPx = (if (showFullLabels) 38f else 30f) * density
    val projection = mapView.projection
    val hasValidLayout = mapView.width > 0 && mapView.height > 0

    val kept = mutableListOf<ObstacleAlert>()
    val keptPixels = mutableListOf<Point>()
    val sorted = obstacles.sortedByDescending {
        when (it.type) {
            ObstacleType.SOS_ACCIDENT -> 3
            ObstacleType.LANDSLIDE_ROCK, ObstacleType.FLOOD_STREAM -> 2
            else -> 1
        }
    }

    for (obs in sorted) {
        if (obs.type == ObstacleType.SOS_ACCIDENT) {
            kept.add(obs)
            if (hasValidLayout) {
                keptPixels.add(projection.toPixels(GeoPoint(obs.point.latitude, obs.point.longitude), null))
            }
            continue
        }
        if (hasValidLayout) {
            val px = projection.toPixels(GeoPoint(obs.point.latitude, obs.point.longitude), null)
            val overlaps = keptPixels.any { prev ->
                abs(px.x - prev.x) < minDxPx && abs(px.y - prev.y) < minDyPx
            }
            if (!overlaps) {
                kept.add(obs)
                keptPixels.add(px)
            }
        } else {
            val fallbackMeters = if (showFullLabels) 180.0 else 450.0
            val tooClose = kept.any { GeoMath.distanceMeters(it.point, obs.point) < fallbackMeters }
            if (!tooClose) kept.add(obs)
        }
    }
    return kept
}

private fun createCompactWarningPinDrawable(context: Context, bgColor: Int): BitmapDrawable {
    val density = context.resources.displayMetrics.density
    val size = (24f * density).roundToInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = size / 2f
    val cy = size / 2f

    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = bgColor
        style = Paint.Style.FILL
    }
    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    canvas.drawCircle(cx, cy, cx - 2f * density, bgPaint)
    canvas.drawCircle(cx, cy, cx - 2f * density, borderPaint)

    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    val fm = textPaint.fontMetrics
    canvas.drawText("!", cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
    return BitmapDrawable(context.resources, bitmap)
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

/**
 * Biểu tượng mũi tên điều hướng kiểu Google Maps Trip (vòng hào quang xanh + đĩa trắng + mũi tên xanh đậm).
 */
private fun createNavigationArrowDrawable(context: Context, rotationDegrees: Float): BitmapDrawable {
    val density = context.resources.displayMetrics.density
    val size = (48f * density).roundToInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = size / 2f
    val cy = size / 2f

    // Vòng hào quang sáng xung quanh xe
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(65, 37, 99, 235)
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, cx - 2f * density, haloPaint)

    // Đĩa tròn trắng có viền xanh nhẹ tạo độ nổi trên nền bản đồ
    val discShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(55, 15, 23, 42)
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy + 1.2f * density, 16f * density, discShadowPaint)

    val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, 15.5f * density, discPaint)

    val discBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(37, 99, 235)
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    canvas.drawCircle(cx, cy, 15.5f * density, discBorderPaint)

    // Vẽ mũi tên chỉ hướng kiểu Google Maps xoay theo screen rotationDegrees
    canvas.save()
    canvas.rotate(rotationDegrees, cx, cy)
    val arrowPath = Path().apply {
        moveTo(cx, cy - 10.5f * density)                 // Đỉnh mũi tên hướng lên trên
        lineTo(cx + 8.2f * density, cy + 8.5f * density) // Cánh phải
        lineTo(cx, cy + 4.2f * density)                  // Lõm đuôi giữa
        lineTo(cx - 8.2f * density, cy + 8.5f * density) // Cánh trái
        close()
    }
    val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(29, 78, 216)
        style = Paint.Style.FILL
    }
    canvas.drawPath(arrowPath, arrowPaint)
    canvas.restore()

    return BitmapDrawable(context.resources, bitmap)
}

private fun animateMapOrientationSmoothly(
    mapView: MapView,
    targetOrientation: Float,
    onCompleted: () -> Unit = {}
): ValueAnimator {
    val startOrientation = GeoMath.normalizeDegrees(mapView.mapOrientation)
    val delta = GeoMath.shortestAngleDeltaDegrees(startOrientation, targetOrientation)
    var wasCancelled = false
    return ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 280L
        interpolator = DecelerateInterpolator()
        addUpdateListener { anim ->
            val frac = anim.animatedValue as Float
            val current = GeoMath.normalizeDegrees(startOrientation + delta * frac)
            mapView.setMapOrientation(current, true)
        }
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: Animator) {
                wasCancelled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (!wasCancelled) {
                    // BUG-023: Chốt chính xác góc cuối (đặc biệt là 0f hướng Bắc) & ép vẽ lại bản đồ
                    mapView.setMapOrientation(GeoMath.normalizeDegrees(targetOrientation), true)
                    mapView.invalidate()
                }
                onCompleted()
            }
        })
        start()
    }
}

private fun lookAheadDistanceMetersForZoom(zoomLevel: Double): Double {
    return when {
        zoomLevel >= 18.0 -> 45.0
        zoomLevel >= 17.0 -> 75.0
        zoomLevel >= 16.0 -> 130.0
        zoomLevel >= 15.0 -> 240.0
        zoomLevel >= 14.0 -> 420.0
        else -> 650.0
    }
}
