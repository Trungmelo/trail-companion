package com.trailcompanion.vn.routing

import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.PlaceSearchResult
import com.trailcompanion.vn.core.model.RouteStop
import com.trailcompanion.vn.core.model.TrailFormat
import com.trailcompanion.vn.core.model.TrailTrack
import com.trailcompanion.vn.core.model.TrailWaypoint
import com.trailcompanion.vn.core.util.GeoMath
import com.trailcompanion.vn.parser.TrailFileParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Lỗi chuyên biệt khi không thể kết nối máy chủ tính tuyến đường bộ (Offline / Mất mạng).
 */
class OfflineRoutingUnavailableException(message: String) : IOException(message)

/**
 * Dịch vụ Tìm kiếm địa điểm & Lập lộ trình đa điểm dừng (Điểm đầu → Các điểm ở giữa → Điểm cuối):
 * - Tìm kiếm địa điểm qua OpenStreetMap Nominatim (hỗ trợ tiếng Việt + nhập trực tiếp tọa độ lat, lon).
 * - Tính tuyến đường bộ thực tế qua tất cả các điểm dừng bằng OSRM Public API (có fallback nối thẳng nếu mất mạng).
 * - Tự động bổ sung cao độ thực tế từ Open-Meteo Elevation API để phân màu 4 bậc cao độ & dự đoán khúc cua/dốc gắt.
 */
object PlaceSearchAndRoutingService {

    private val json = Json { ignoreUnknownKeys = true }
    private const val USER_AGENT = "TrailCompanionVN/1.0 (Android; OpenStreetMap)"
    private const val TIMEOUT_MS = 10_000
    private val RAW_COORD_REGEX =
        Regex("^\\s*(-?\\d{1,2}(?:\\.\\d+)?)\\s*[,\\s]+\\s*(-?\\d{1,3}(?:\\.\\d+)?)\\s*$")

    /**
     * Nhận diện nhanh nếu người dùng gõ trực tiếp tọa độ dạng "11.9404, 108.4583".
     */
    fun parseRawCoordinateQuery(query: String): PlaceSearchResult? {
        val match = RAW_COORD_REGEX.matchEntire(query) ?: return null
        val lat = match.groupValues[1].toDoubleOrNull() ?: return null
        val lon = match.groupValues[2].toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        val formatted = String.format(Locale.US, "%.5f, %.5f", lat, lon)
        return PlaceSearchResult(
            id = "coord-$formatted",
            name = "Tọa độ $formatted",
            displayAddress = "Điểm tọa độ GPS nhập trực tiếp",
            point = GeoPoint3D(latitude = lat, longitude = lon)
        )
    }

    /**
     * Tìm kiếm địa điểm theo tên (VD: "Đà Lạt", "Đèo Hải Vân", "Hồ Xuân Hương", hoặc tọa độ "11.94, 108.45").
     */
    suspend fun searchPlaces(
        query: String,
        biasLocation: GeoPoint3D? = null
    ): Result<List<PlaceSearchResult>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanQuery = query.trim()
            if (cleanQuery.length < 2) return@runCatching emptyList()

            // Hỗ trợ gõ trực tiếp tọa độ kể cả khi không có mạng
            parseRawCoordinateQuery(cleanQuery)?.let { coordPlace ->
                return@runCatching listOf(coordPlace)
            }

            val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
            val viewboxParam = biasLocation?.let { loc ->
                val minLon = loc.longitude - 1.2
                val maxLon = loc.longitude + 1.2
                val minLat = loc.latitude - 1.2
                val maxLat = loc.latitude + 1.2
                String.format(
                    Locale.US,
                    "&viewbox=%.4f,%.4f,%.4f,%.4f",
                    minLon,
                    maxLat,
                    maxLon,
                    minLat
                )
            }.orEmpty()

            val url =
                "https://nominatim.openstreetmap.org/search?format=jsonv2&q=$encoded&limit=6&addressdetails=1&accept-language=vi$viewboxParam"
            val body = try {
                httpGetString(url)
            } catch (e: UnknownHostException) {
                throw IOException(OFFLINE_SEARCH_ERROR_VN, e)
            } catch (e: ConnectException) {
                throw IOException(OFFLINE_SEARCH_ERROR_VN, e)
            } catch (e: SocketTimeoutException) {
                throw IOException("Kết nối tìm kiếm bị quá thời gian. Vui lòng thử lại hoặc nhập tọa độ trực tiếp (VD: 11.94, 108.45).", e)
            }
            parseNominatimSearchJson(body)
        }
    }

    const val OFFLINE_SEARCH_ERROR_VN =
        "Không có kết nối mạng để tìm theo tên địa điểm. Bạn vẫn có thể nhập tọa độ trực tiếp (VD: 11.94, 108.45) hoặc chấm trên bản đồ."

    const val OFFLINE_ROUTING_ERROR_VN =
        "Cần có kết nối mạng để lập lộ trình theo đường bộ thực tế. Nếu chỉ cần xem hướng tham khảo, bạn có thể chọn 'Vẽ đường chim bay (Offline)'."

    /**
     * Tra nhanh tên địa điểm gần nhất khi người dùng chạm trực tiếp lên bản đồ.
     */
    suspend fun reverseGeocodeShortName(point: GeoPoint3D): String = withContext(Dispatchers.IO) {
        val fallback = String.format(Locale.US, "Điểm %.4f, %.4f", point.latitude, point.longitude)
        runCatching {
            val url = String.format(
                Locale.US,
                "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=%.6f&lon=%.6f&accept-language=vi",
                point.latitude,
                point.longitude
            )
            val body = httpGetString(url, timeoutMs = 4_500)
            val obj = json.parseToJsonElement(body).jsonObject
            val name = obj["name"]?.jsonPrimitive?.content?.trim().orEmpty()
            val display = obj["display_name"]?.jsonPrimitive?.content?.trim().orEmpty()
            when {
                name.isNotBlank() -> name
                display.isNotBlank() -> display.split(',').take(2).joinToString(", ").trim()
                else -> fallback
            }
        }.getOrDefault(fallback)
    }

    /**
     * Lập lộ trình đi qua lần lượt tất cả các điểm dừng (Điểm đầu → Điểm giữa 1, 2... → Điểm cuối).
     *
     * BUG-003: Mặc định KHÔNG tự vẽ đường thẳng khi mất mạng mà báo lỗi rõ ràng để tránh dẫn sai đường.
     * Chỉ khi người dùng chủ động chọn [allowStraightLineFallback] = true mới vẽ "Đường chim bay" nét đứt.
     */
    suspend fun buildRouteTrack(
        stops: List<RouteStop>,
        allowStraightLineFallback: Boolean = false
    ): Result<TrailTrack> = withContext(Dispatchers.IO) {
        runCatching {
            require(stops.size >= 2) { "Cần chọn ít nhất Điểm đầu và Điểm cuối hành trình." }

            val coordList = stops.joinToString(";") { stop ->
                String.format(Locale.US, "%.6f,%.6f", stop.point.longitude, stop.point.latitude)
            }

            var usedOfflineFallback = false
            val rawRoutePoints: List<GeoPoint3D> = if (allowStraightLineFallback) {
                usedOfflineFallback = true
                buildInterpolatedStraightRoute(stops.map { it.point })
            } else {
                try {
                    val osrmUrl =
                        "https://router.project-osrm.org/route/v1/driving/$coordList?overview=full&geometries=geojson&steps=false"
                    val osrmJson = httpGetString(osrmUrl, timeoutMs = 8_000)
                    val parsed = parseOsrmRouteGeoJson(osrmJson)
                    if (parsed.size >= 2) parsed else error("Không tìm thấy đường bộ nối các điểm đã chọn.")
                } catch (e: IOException) {
                    throw OfflineRoutingUnavailableException(OFFLINE_ROUTING_ERROR_VN)
                }
            }

            // Nạp thêm cao độ thực tế từ Open-Meteo (chỉ gọi khi đang online — tránh chờ timeout khi vẽ đường chim bay)
            val pointsWithElevation = if (usedOfflineFallback) {
                rawRoutePoints
            } else {
                runCatching {
                    enrichRouteWithElevations(rawRoutePoints)
                }.getOrDefault(rawRoutePoints)
            }

            val waypoints = stops.mapIndexed { idx, stop ->
                val prefix = when (idx) {
                    0 -> "A • Điểm đầu"
                    stops.lastIndex -> "Đích"
                    else -> "Điểm giữa $idx"
                }
                TrailWaypoint(
                    name = "$prefix: ${stop.name}",
                    description = stop.subtitle.ifBlank { prefix },
                    point = stop.point
                )
            }

            val startName = stops.first().name
            val endName = stops.last().name
            val midCount = max(0, stops.size - 2)
            val baseTitle = if (midCount > 0) {
                "$startName → $endName (+$midCount điểm giữa)"
            } else {
                "$startName → $endName"
            }
            val routeTitle = if (usedOfflineFallback) {
                "Đường chim bay: $baseTitle"
            } else {
                baseTitle
            }
            val desc = if (usedOfflineFallback) {
                "Đường chim bay nối thẳng tham khảo hướng (KHÔNG phải đường đi thực tế)."
            } else {
                "Lộ trình đường bộ đi qua ${stops.size} điểm dừng."
            }

            TrailFileParser.buildTrailTrack(
                name = routeTitle,
                description = desc,
                format = TrailFormat.ROUTE,
                points = pointsWithElevation,
                waypoints = waypoints,
                isStraightLineFallback = usedOfflineFallback
            )
        }
    }

    internal fun parseNominatimSearchJson(jsonText: String): List<PlaceSearchResult> {
        val arr = json.parseToJsonElement(jsonText).jsonArray
        val results = mutableListOf<PlaceSearchResult>()
        arr.forEachIndexed { i, elem ->
            val item = runCatching { elem.jsonObject }.getOrNull() ?: return@forEachIndexed
            val lat = item["lat"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@forEachIndexed
            val lon = item["lon"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@forEachIndexed
            val displayName = item["display_name"]?.jsonPrimitive?.content?.trim().orEmpty()
            val explicitName = item["name"]?.jsonPrimitive?.content?.trim().orEmpty()
            val shortName = when {
                explicitName.isNotBlank() -> explicitName
                displayName.isNotBlank() -> displayName.substringBefore(',').trim()
                else -> String.format(Locale.US, "%.4f, %.4f", lat, lon)
            }
            val address = if (displayName.isNotBlank()) {
                displayName
            } else {
                String.format(Locale.US, "%.5f, %.5f", lat, lon)
            }
            val point = GeoPoint3D(latitude = lat, longitude = lon)
            // Khử trùng kết quả tìm kiếm giống hệt nhau nằm sát nhau (< 60m)
            val isDuplicate = results.any { existing ->
                existing.name.equals(shortName, ignoreCase = true) &&
                    GeoMath.distanceMeters(existing.point, point) < 60.0
            }
            if (isDuplicate) return@forEachIndexed

            val id = item["place_id"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                ?: "nom-$i-$lat-$lon"
            results.add(
                PlaceSearchResult(
                    id = id,
                    name = shortName,
                    displayAddress = address,
                    point = point
                )
            )
        }
        return results
    }

    internal fun parseOsrmRouteGeoJson(jsonText: String): List<GeoPoint3D> {
        val root = json.parseToJsonElement(jsonText).jsonObject
        val routes = root["routes"]?.jsonArray ?: return emptyList()
        if (routes.isEmpty()) return emptyList()
        val geometry = routes[0].jsonObject["geometry"]?.jsonObject ?: return emptyList()
        val coords = geometry["coordinates"]?.jsonArray ?: return emptyList()
        val points = ArrayList<GeoPoint3D>(coords.size)
        coords.forEach { entry ->
            val pair = runCatching { entry.jsonArray }.getOrNull() ?: return@forEach
            if (pair.size < 2) return@forEach
            val lon = pair[0].jsonPrimitive.doubleOrNull ?: return@forEach
            val lat = pair[1].jsonPrimitive.doubleOrNull ?: return@forEach
            points.add(GeoPoint3D(latitude = lat, longitude = lon, altitudeMeters = 0.0))
        }
        return points
    }

    /**
     * Bổ sung cao độ thực tế (Open-Meteo Elevation) cho một route KMZ/KML bị thiếu dữ liệu cao độ (toàn 0m),
     * đồng thời giữ nguyên cấu trúc multi-segment và tính lại phân màu 4 bậc + dự đoán dốc gắt.
     */
    suspend fun enrichTrackWithRealElevation(track: TrailTrack): Result<TrailTrack> = withContext(Dispatchers.IO) {
        runCatching {
            val updatedSegments = track.segments.map { seg ->
                if (seg.size >= 2) enrichRouteWithElevations(seg) else seg
            }
            TrailFileParser.buildTrailTrackFromSegments(
                id = track.id,
                name = track.name,
                description = track.description,
                folderName = track.folderName,
                format = track.format,
                segments = updatedSegments,
                waypoints = track.waypoints
            )
        }
    }

    /**
     * Lấy mẫu thích ứng (16–60 điểm tùy độ dài tuyến) để hỏi cao độ từ Open-Meteo nhanh hơn (giảm thời gian lập tuyến).
     */
    private fun enrichRouteWithElevations(points: List<GeoPoint3D>): List<GeoPoint3D> {
        if (points.size < 2) return points
        val maxSamples = when {
            points.size <= 25 -> points.size
            points.size <= 120 -> 20
            else -> 55
        }
        val sampleIndices = if (points.size <= maxSamples) {
            points.indices.toList()
        } else {
            (0 until maxSamples).map { k ->
                ((k.toDouble() / (maxSamples - 1)) * (points.size - 1)).roundToInt()
                    .coerceIn(0, points.lastIndex)
            }.distinct()
        }

        val latParam = sampleIndices.joinToString(",") {
            String.format(Locale.US, "%.5f", points[it].latitude)
        }
        val lonParam = sampleIndices.joinToString(",") {
            String.format(Locale.US, "%.5f", points[it].longitude)
        }
        val url = "https://api.open-meteo.com/v1/elevation?latitude=$latParam&longitude=$lonParam"
        val body = httpGetString(url, timeoutMs = 3_500)
        val elevArray = json.parseToJsonElement(body).jsonObject["elevation"]?.jsonArray
            ?: return points
        if (elevArray.size != sampleIndices.size) return points

        val sampledElevations = DoubleArray(sampleIndices.size) { i ->
            elevArray[i].jsonPrimitive.doubleOrNull ?: 0.0
        }
        return interpolateElevations(points, sampleIndices, sampledElevations)
    }

    internal fun interpolateElevations(
        points: List<GeoPoint3D>,
        sampleIndices: List<Int>,
        sampledElevations: DoubleArray
    ): List<GeoPoint3D> {
        if (points.isEmpty() || sampleIndices.isEmpty() || sampleIndices.size != sampledElevations.size) {
            return points
        }
        val result = ArrayList<GeoPoint3D>(points.size)
        var seg = 0
        for (i in points.indices) {
            while (seg < sampleIndices.lastIndex - 1 && i > sampleIndices[seg + 1]) {
                seg++
            }
            val i0 = sampleIndices[seg]
            val i1 = sampleIndices[min(seg + 1, sampleIndices.lastIndex)]
            val e0 = sampledElevations[seg]
            val e1 = sampledElevations[min(seg + 1, sampledElevations.lastIndex)]
            val interpolatedAlt = if (i1 == i0) {
                e0
            } else {
                val t = ((i - i0).toDouble() / (i1 - i0).toDouble()).coerceIn(0.0, 1.0)
                e0 + (e1 - e0) * t
            }
            result.add(points[i].copy(altitudeMeters = interpolatedAlt))
        }
        return result
    }

    private fun buildInterpolatedStraightRoute(stopPoints: List<GeoPoint3D>): List<GeoPoint3D> {
        val result = mutableListOf<GeoPoint3D>()
        for (s in 0 until stopPoints.lastIndex) {
            val a = stopPoints[s]
            val b = stopPoints[s + 1]
            val dist = GeoMath.distanceMeters(a, b)
            val steps = max(2, min(40, (dist / 250.0).roundToInt()))
            for (k in 0 until steps) {
                val t = k.toDouble() / steps.toDouble()
                result.add(
                    GeoPoint3D(
                        latitude = a.latitude + (b.latitude - a.latitude) * t,
                        longitude = a.longitude + (b.longitude - a.longitude) * t,
                        altitudeMeters = a.altitudeMeters + (b.altitudeMeters - a.altitudeMeters) * t
                    )
                )
            }
        }
        result.add(stopPoints.last())
        return result
    }

    private fun httpGetString(urlString: String, timeoutMs: Int = TIMEOUT_MS): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            requestMethod = "GET"
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                error("HTTP $code khi gọi dịch vụ bản đồ.")
            }
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
