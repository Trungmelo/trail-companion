package com.trailcompanion.vn.map.osmdroid

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.trailcompanion.vn.BuildConfig
import com.trailcompanion.vn.core.model.ObstacleType
import com.trailcompanion.vn.map.contract.OsmTileStyle
import com.trailcompanion.vn.map.contract.RideMapRenderState
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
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
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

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
    var lastHandledRecenterToken by remember { mutableStateOf(0) }

    val mapView = remember {
        MapView(context).apply {
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            isTilesScaledToDpi = true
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
                if (motionEvent.action == android.view.MotionEvent.ACTION_MOVE && state.followMyLocation) {
                    onMapDraggedByUser()
                }
                false
            }
            mapView
        },
        modifier = modifier,
        update = { view ->
            // 1. Đổi lớp nền bản đồ (Đường phố vs Địa hình Topo)
            val desiredSource = when (state.tileStyle) {
                OsmTileStyle.STANDARD_STREET -> TileSourceFactory.MAPNIK
                OsmTileStyle.OPEN_TOPO_CONTOUR -> openTopoSource
            }
            if (view.tileProvider.tileSource.name() != desiredSource.name()) {
                view.setTileSource(desiredSource)
            }

            view.overlays.clear()

            // 2. Vẽ vạch lộ trình GPX/KML/KMZ phân màu theo bậc cao độ đơn giản
            state.activeTrack?.let { track ->
                // Vẽ viền nền tối bên dưới để màu cao độ nổi bật rõ ngoài nắng gắt
                if (track.points.size >= 2) {
                    val casingLine = Polyline(view).apply {
                        setPoints(track.points.map { GeoPoint(it.latitude, it.longitude) })
                        outlinePaint.color = Color.argb(210, 15, 23, 42)
                        outlinePaint.strokeWidth = 18f
                        outlinePaint.strokeCap = Paint.Cap.ROUND
                        outlinePaint.strokeJoin = Paint.Join.ROUND
                    }
                    view.overlays.add(casingLine)
                }

                track.coloredSegments.forEach { segment ->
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

                // Tự động zoom vừa khung toàn bộ lộ trình ngay khi người dùng mở file mới
                if (lastFittedTrackId != track.id && track.points.isNotEmpty()) {
                    lastFittedTrackId = track.id
                    fitTrackBounds(view, track.points.map { GeoPoint(it.latitude, it.longitude) })
                }
            }

            // 3. Vẽ các điểm chướng ngại vật (tự dự đoán từ địa hình + đồng đội báo)
            state.obstacles.forEach { obs ->
                val marker = Marker(view).apply {
                    position = GeoPoint(obs.point.latitude, obs.point.longitude)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    val bgColor = when (obs.type) {
                        ObstacleType.SOS_ACCIDENT -> Color.rgb(220, 38, 38)
                        ObstacleType.LANDSLIDE_ROCK, ObstacleType.STEEP_SLOPE -> Color.rgb(234, 88, 12)
                        else -> Color.rgb(217, 119, 6)
                    }
                    icon = createBadgePinDrawable(
                        context = view.context,
                        label = "⚠ ${obs.type.badgeText}",
                        bgColor = bgColor
                    )
                    title = obs.title
                    snippet = "${obs.description}\n(${obs.reportedBy} • Cao độ ${obs.point.altitudeMeters.roundToInt()}m)"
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

                if (state.followMyLocation || state.recenterRequestToken != lastHandledRecenterToken) {
                    lastHandledRecenterToken = state.recenterRequestToken
                    view.controller.animateTo(myGeo)
                }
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
