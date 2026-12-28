package com.trailcompanion.vn.map.osmdroid

import android.content.Context
import com.trailcompanion.vn.BuildConfig
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.MapVisibleBounds
import com.trailcompanion.vn.core.model.OfflineDetailLevel
import com.trailcompanion.vn.core.model.TrailTrack
import com.trailcompanion.vn.map.contract.OsmTileStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.modules.SqlTileWriter
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.MapTileIndex
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/**
 * Bộ tải bản đồ Offline theo tuyến đường hoặc theo vùng (SUG-002 & BUG-005):
 * - Lưu trực tiếp vào bộ đệm SQLite của osmdroid (`SqlTileWriter`) nên khi mất sóng bản đồ
 *   hiển thị mượt ở tất cả các mức zoom đã tải cho cả lớp Đường phố và Địa hình Topo.
 */
object OfflineTileDownloader {

    private const val MAX_TILES_PER_STYLE = 2_400
    private const val AVG_KB_PER_TILE = 24.0

    data class OfflineAreaBounds(
        val labelVn: String,
        val minLat: Double,
        val maxLat: Double,
        val minLon: Double,
        val maxLon: Double,
        val minZoom: Int,
        val maxZoom: Int
    )

    val presetRegionsVn: List<OfflineAreaBounds> = listOf(
        OfflineAreaBounds("Đà Lạt – Đèo Prenn", 11.83, 12.02, 108.36, 108.54, 11, 16),
        OfflineAreaBounds("TP.HCM – Trung tâm", 10.68, 10.88, 106.58, 106.80, 11, 16),
        OfflineAreaBounds("Hà Nội – Trung tâm", 20.94, 21.10, 105.74, 105.92, 11, 16),
        OfflineAreaBounds("Hà Giang – Đèo Mã Pí Lèng", 23.08, 23.36, 105.24, 105.54, 11, 16),
        OfflineAreaBounds("Đà Nẵng – Đèo Hải Vân", 16.00, 16.25, 108.05, 108.30, 11, 16)
    )

    fun createOpenTopoTileSource(): OnlineTileSourceBase = XYTileSource(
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

    /**
     * Tạo vùng tải từ khung màn hình bản đồ người dùng đang kéo/zoom tới (BUG-005 & SUG-002).
     */
    fun boundsForVisibleScreen(
        visible: MapVisibleBounds,
        detailLevel: OfflineDetailLevel = OfflineDetailLevel.RIDING
    ): OfflineAreaBounds {
        // Giới hạn span tối đa ~0.45 độ (~50km) để tránh kẹt bộ nhớ khi tải zoom 16-17
        val centerLat = (visible.minLat + visible.maxLat) / 2.0
        val centerLon = (visible.minLon + visible.maxLon) / 2.0
        val halfLat = min((visible.maxLat - visible.minLat) / 2.0, 0.22).coerceAtLeast(0.015)
        val halfLon = min((visible.maxLon - visible.minLon) / 2.0, 0.22).coerceAtLeast(0.015)
        return OfflineAreaBounds(
            labelVn = "Vùng đang xem trên màn hình",
            minLat = (centerLat - halfLat).coerceIn(-85.0, 85.0),
            maxLat = (centerLat + halfLat).coerceIn(-85.0, 85.0),
            minLon = (centerLon - halfLon).coerceIn(-180.0, 180.0),
            maxLon = (centerLon + halfLon).coerceIn(-180.0, 180.0),
            minZoom = 11,
            maxZoom = detailLevel.maxZoom
        )
    }

    fun boundsForTrack(
        track: TrailTrack,
        detailLevel: OfflineDetailLevel = OfflineDetailLevel.RIDING
    ): OfflineAreaBounds? {
        if (track.points.isEmpty()) return null
        var minLat = Double.MAX_VALUE
        var maxLat = -Double.MAX_VALUE
        var minLon = Double.MAX_VALUE
        var maxLon = -Double.MAX_VALUE
        track.points.forEach { p ->
            minLat = min(minLat, p.latitude)
            maxLat = max(maxLat, p.latitude)
            minLon = min(minLon, p.longitude)
            maxLon = max(maxLon, p.longitude)
        }
        val pad = 0.018 // ~2km mỗi phía dọc cung đường để zoom 16-17 vẫn gọn dung lượng
        return OfflineAreaBounds(
            labelVn = "Cung: ${track.name.take(26)}",
            minLat = (minLat - pad).coerceIn(-85.0, 85.0),
            maxLat = (maxLat + pad).coerceIn(-85.0, 85.0),
            minLon = (minLon - pad).coerceIn(-180.0, 180.0),
            maxLon = (maxLon + pad).coerceIn(-180.0, 180.0),
            minZoom = 11,
            maxZoom = detailLevel.maxZoom
        )
    }

    fun boundsAroundPoint(
        point: GeoPoint3D,
        radiusDeg: Double = 0.045,
        detailLevel: OfflineDetailLevel = OfflineDetailLevel.RIDING
    ): OfflineAreaBounds =
        OfflineAreaBounds(
            labelVn = "Quanh vị trí hiện tại (~10km)",
            minLat = (point.latitude - radiusDeg).coerceIn(-85.0, 85.0),
            maxLat = (point.latitude + radiusDeg).coerceIn(-85.0, 85.0),
            minLon = (point.longitude - radiusDeg).coerceIn(-180.0, 180.0),
            maxLon = (point.longitude + radiusDeg).coerceIn(-180.0, 180.0),
            minZoom = 11,
            maxZoom = detailLevel.maxZoom
        )

    fun estimateTileCount(bounds: OfflineAreaBounds, stylesCount: Int = 1): Int {
        var total = 0
        for (z in bounds.minZoom..bounds.maxZoom) {
            val xMin = lonToTileX(bounds.minLon, z)
            val xMax = lonToTileX(bounds.maxLon, z)
            val yMin = latToTileY(bounds.maxLat, z)
            val yMax = latToTileY(bounds.minLat, z)
            val dx = max(1, xMax - xMin + 1)
            val dy = max(1, yMax - yMin + 1)
            total += dx * dy
            if (total > MAX_TILES_PER_STYLE) break
        }
        return min(total, MAX_TILES_PER_STYLE) * stylesCount
    }

    fun estimateDownloadMb(tileCount: Int): Double =
        (tileCount * AVG_KB_PER_TILE) / 1024.0

    fun getCurrentCacheSizeMb(context: Context): Double {
        val dir = File(context.cacheDir, "osmdroid_tiles")
        if (!dir.exists()) return 0.0
        val bytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return bytes / (1024.0 * 1024.0)
    }

    fun clearOfflineTileCache(context: Context) {
        runCatching {
            val writer = SqlTileWriter()
            writer.purgeCache()
            writer.onDetach()
        }
        runCatching {
            val dir = File(context.cacheDir, "osmdroid_tiles")
            dir.listFiles()?.forEach { it.deleteRecursively() }
        }
    }

    suspend fun downloadArea(
        context: Context,
        bounds: OfflineAreaBounds,
        styles: List<OsmTileStyle>,
        onProgress: (done: Int, total: Int) -> Unit
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            configureOsmDroidOfflineCache(context)
            val sources = styles.map { style ->
                when (style) {
                    OsmTileStyle.STANDARD_STREET -> TileSourceFactory.MAPNIK
                    OsmTileStyle.OPEN_TOPO_CONTOUR -> createOpenTopoTileSource()
                }
            }

            val jobs = mutableListOf<Pair<OnlineTileSourceBase, Long>>()
            sources.forEach { source ->
                var perSourceCount = 0
                val maxZ = min(bounds.maxZoom, source.maximumZoomLevel)
                for (z in bounds.minZoom..maxZ) {
                    val xMin = lonToTileX(bounds.minLon, z)
                    val xMax = lonToTileX(bounds.maxLon, z)
                    val yMin = latToTileY(bounds.maxLat, z)
                    val yMax = latToTileY(bounds.minLat, z)
                    for (x in xMin..xMax) {
                        for (y in yMin..yMax) {
                            if (perSourceCount >= MAX_TILES_PER_STYLE) break
                            jobs.add(source to MapTileIndex.getTileIndex(z, x, y))
                            perSourceCount++
                        }
                        if (perSourceCount >= MAX_TILES_PER_STYLE) break
                    }
                    if (perSourceCount >= MAX_TILES_PER_STYLE) break
                }
            }

            val total = jobs.size
            if (total == 0) return@runCatching 0

            val writer = SqlTileWriter()
            val userAgent = Configuration.getInstance().userAgentValue
                .ifBlank { "${BuildConfig.APPLICATION_ID}/${BuildConfig.VERSION_NAME}" }
            var completed = 0
            var downloadedSuccess = 0
            onProgress(0, total)

            try {
                for ((source, tileIndex) in jobs) {
                    coroutineContext.ensureActive()
                    if (writer.exists(source, tileIndex)) {
                        completed++
                        downloadedSuccess++
                        if (completed % 10 == 0 || completed == total) {
                            onProgress(completed, total)
                        }
                        continue
                    }

                    val tileUrl = source.getTileURLString(tileIndex)
                    val ok = runCatching {
                        val conn = (URL(tileUrl).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 8_000
                            readTimeout = 8_000
                            requestMethod = "GET"
                            setRequestProperty("User-Agent", userAgent)
                        }
                        try {
                            if (conn.responseCode in 200..299) {
                                conn.inputStream.use { stream ->
                                    writer.saveFile(source, tileIndex, stream, null)
                                }
                                true
                            } else {
                                false
                            }
                        } finally {
                            conn.disconnect()
                        }
                    }.getOrDefault(false)

                    if (ok) downloadedSuccess++
                    completed++
                    if (completed % 6 == 0 || completed == total) {
                        onProgress(completed, total)
                    }
                }
            } finally {
                runCatching { writer.onDetach() }
            }

            if (downloadedSuccess == 0) {
                error("Không tải được ô bản đồ nào. Vui lòng kiểm tra kết nối mạng.")
            }
            downloadedSuccess
        }
    }

    private fun lonToTileX(lon: Double, zoom: Int): Int {
        val n = 1 shl zoom
        return floor((lon + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1)
    }

    private fun latToTileY(lat: Double, zoom: Int): Int {
        val latRad = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        val n = 1 shl zoom
        val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n
        return floor(y).toInt().coerceIn(0, n - 1)
    }
}
