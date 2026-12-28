package com.trailcompanion.vn.routing

import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.ObstacleAlert
import com.trailcompanion.vn.core.model.ObstacleType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class AutoMotoSpeedLimitResult(
    val speedLimitKmh: Int,
    val roadLabelVn: String,
    val sourceNoteVn: String,
    val isTerrainSlowdown: Boolean = false
)

/**
 * Dịch vụ tự động xác định giới hạn tốc độ an toàn cho **Xe máy tại Việt Nam**
 * theo Thông tư 38/2024/TT-BGTVT (40 / 50 / 60 / 70 km/h):
 *
 * - Tầng 1 (Online): Tra đoạn đường gần nhất trên OpenStreetMap (Overpass API) để đọc `maxspeed`,
 *   `highway`, `oneway`, `lanes`, `dual_carriageway` và tên đường (nhận diện Đèo / Quốc lộ / Nội đô / Hẻm).
 * - Tầng 2 (Offline / Địa hình đèo dốc): Nếu phía trước <= 300m có khúc cua gắt hoặc dốc đứng > 10%
 *   trên cung đường, tự động hạ ngưỡng báo động xuống 40 km/h để nhắc giảm tốc kịp thời.
 */
object RoadSpeedLimitService {

    private val json = Json { ignoreUnknownKeys = true }
    private const val USER_AGENT = "TrailCompanionVN/1.3 (Android; OpenStreetMap)"
    private const val MAX_VN_MOTO_SPEED_KMH = 70
    private const val MIN_VN_MOTO_SPEED_KMH = 40

    /**
     * Truy vấn giới hạn tốc độ tuyến đường gần vị trí GPS hiện tại từ OSM Overpass API.
     */
    suspend fun fetchMotoSpeedLimitForLocation(
        point: GeoPoint3D
    ): Result<AutoMotoSpeedLimitResult?> = withContext(Dispatchers.IO) {
        runCatching {
            val query = String.format(
                Locale.US,
                "[out:json][timeout:6];way(around:38,%.6f,%.6f)[\"highway\"];out tags 4;",
                point.latitude,
                point.longitude
            )
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "https://overpass-api.de/api/interpreter?data=$encoded"
            val body = httpGetString(url, timeoutMs = 6_500)
            parseOverpassMotoSpeedLimit(body)
        }
    }

    /**
     * Phân tích JSON từ Overpass API và suy ra giới hạn tốc độ xe máy hợp lý nhất (40 / 50 / 60 / 70 km/h).
     */
    internal fun parseOverpassMotoSpeedLimit(jsonText: String): AutoMotoSpeedLimitResult? {
        val root = json.parseToJsonElement(jsonText).jsonObject
        val elements = root["elements"]?.jsonArray ?: return null
        if (elements.isEmpty()) return null

        // Chọn đoạn đường có cấp đường cao nhất / phù hợp nhất với xe máy (bỏ qua lối đi bộ footway/steps)
        val candidates = elements.mapNotNull { elem ->
            val tags = elem.jsonObject["tags"]?.jsonObject ?: return@mapNotNull null
            val highway = tags["highway"]?.jsonPrimitive?.content?.lowercase()?.trim().orEmpty()
            if (highway.isBlank() || highway in IGNORED_HIGHWAYS) return@mapNotNull null
            val name = tags["name"]?.jsonPrimitive?.content?.trim().orEmpty()
            val maxspeedRaw = tags["maxspeed"]?.jsonPrimitive?.content?.trim().orEmpty()
            val oneway = tags["oneway"]?.jsonPrimitive?.content?.lowercase()?.trim().orEmpty()
            val dual = tags["dual_carriageway"]?.jsonPrimitive?.content?.lowercase()?.trim().orEmpty()
            val lanes = tags["lanes"]?.jsonPrimitive?.content?.toIntOrNull()
            val urban = tags["zone:traffic"]?.jsonPrimitive?.content?.lowercase()?.trim().orEmpty()
            RoadTags(
                highway = highway,
                name = name,
                maxspeedRaw = maxspeedRaw,
                oneway = oneway,
                dualCarriageway = dual,
                lanes = lanes,
                trafficZone = urban
            )
        }

        val best = candidates.maxByOrNull { highwayPriority(it.highway) } ?: return null
        return inferVnMotoSpeedLimitFromTags(best)
    }

    internal data class RoadTags(
        val highway: String,
        val name: String = "",
        val maxspeedRaw: String = "",
        val oneway: String = "",
        val dualCarriageway: String = "",
        val lanes: Int? = null,
        val trafficZone: String = ""
    )

    /**
     * Suy luận giới hạn tốc độ chuẩn xe máy VN (TT 38/2024/TT-BGTVT):
     * - Không vượt quá 70 km/h (xe máy ngoài đô thị đường đôi) và không thấp hơn 40 km/h.
     */
    internal fun inferVnMotoSpeedLimitFromTags(tags: RoadTags): AutoMotoSpeedLimitResult {
        val lowerName = tags.name.lowercase()
        val isMountainPass = listOf("đèo", "deo ", "dốc", "pass").any { it in lowerName }
        val isNationalHighway = listOf("quốc lộ", "quoc lo", "ql.", "ql ", "ql1", "ql2", "ql14", "ql20", "ql27", "đại lộ", "xa lộ")
            .any { it in lowerName }
        val isDualOrOneway = tags.dualCarriageway == "yes" ||
            tags.oneway == "yes" ||
            (tags.lanes != null && tags.lanes >= 4)

        // 1. Ưu tiên biển maxspeed gắn trực tiếp trên OSM (nếu có), kẹp trong trần xe máy VN (40..70)
        val parsedMax = parseMaxSpeedKmh(tags.maxspeedRaw)
        if (parsedMax != null) {
            val motoSpeed = parsedMax.coerceIn(MIN_VN_MOTO_SPEED_KMH, MAX_VN_MOTO_SPEED_KMH)
            return AutoMotoSpeedLimitResult(
                speedLimitKmh = motoSpeed,
                roadLabelVn = tags.name.ifBlank { describeHighwayVn(tags.highway) },
                sourceNoteVn = "Biển OSM (${parsedMax} km/h → xe máy $motoSpeed)"
            )
        }

        // 2. Đường đèo dốc / đường đất / hẻm nhỏ -> 40 km/h
        if (isMountainPass || tags.highway in setOf("track", "path", "living_street", "service")) {
            return AutoMotoSpeedLimitResult(
                speedLimitKmh = 40,
                roadLabelVn = tags.name.ifBlank { if (isMountainPass) "Đường đèo dốc" else "Đường nhỏ / Đường đất" },
                sourceNoteVn = if (isMountainPass) "Tự động: Đèo dốc (40 km/h)" else "Tự động: Đường nhỏ/đất (40 km/h)"
            )
        }

        // 3. Đường khu dân cư / nội đô 2 chiều -> 50 km/h
        if (tags.highway == "residential" || "urban" in tags.trafficZone) {
            val speed = if (isDualOrOneway && tags.highway != "residential") 60 else 50
            return AutoMotoSpeedLimitResult(
                speedLimitKmh = speed,
                roadLabelVn = tags.name.ifBlank { "Khu dân cư" },
                sourceNoteVn = "Tự động: Khu dân cư ($speed km/h)"
            )
        }

        // 4. Quốc lộ / đường trục lớn (trunk / primary)
        if (tags.highway in setOf("trunk", "trunk_link", "primary", "primary_link")) {
            val speed = when {
                isDualOrOneway && (isNationalHighway || tags.highway == "trunk") -> 70
                isDualOrOneway || isNationalHighway -> 60
                else -> 50
            }
            return AutoMotoSpeedLimitResult(
                speedLimitKmh = speed,
                roadLabelVn = tags.name.ifBlank { if (speed >= 70) "Quốc lộ / Đường đôi" else "Đường trục chính" },
                sourceNoteVn = "Tự động: ${if (speed >= 70) "Đường đôi ngoài đô thị" else "Đường trục"} ($speed km/h)"
            )
        }

        // 5. Đường tỉnh / liên huyện (secondary / tertiary / unclassified)
        val speed = when (tags.highway) {
            "secondary", "secondary_link" -> if (isDualOrOneway) 60 else 50
            "tertiary", "tertiary_link" -> 50
            else -> 40
        }
        return AutoMotoSpeedLimitResult(
            speedLimitKmh = speed,
            roadLabelVn = tags.name.ifBlank { describeHighwayVn(tags.highway) },
            sourceNoteVn = "Tự động: ${describeHighwayVn(tags.highway)} ($speed km/h)"
        )
    }

    /**
     * Lớp bảo vệ Offline theo địa hình đèo dốc / khúc cua gắt phía trước (<= 300m):
     * Nếu sắp vào cua gắt hoặc dốc đứng > 10%, tự hạ tạm giới hạn báo động xuống 40 km/h.
     */
    fun applyTerrainSafetyOverride(
        baseSpeedLimitKmh: Int,
        upcomingObstacle: ObstacleAlert?,
        distanceToUpcomingMeters: Double?
    ): AutoMotoSpeedLimitResult? {
        if (upcomingObstacle == null || distanceToUpcomingMeters == null) return null
        if (distanceToUpcomingMeters > 300.0) return null
        val requiresSlowdown = upcomingObstacle.type == ObstacleType.SHARP_TURN ||
            upcomingObstacle.type == ObstacleType.STEEP_SLOPE ||
            upcomingObstacle.type == ObstacleType.LANDSLIDE_ROCK ||
            upcomingObstacle.type == ObstacleType.FLOOD_STREAM
        if (!requiresSlowdown || baseSpeedLimitKmh <= 40) return null

        return AutoMotoSpeedLimitResult(
            speedLimitKmh = 40,
            roadLabelVn = upcomingObstacle.type.badgeText,
            sourceNoteVn = "Tự hạ 40 km/h (${upcomingObstacle.title})",
            isTerrainSlowdown = true
        )
    }

    private fun parseMaxSpeedKmh(raw: String): Int? {
        if (raw.isBlank()) return null
        val digits = Regex("(\\d{2,3})").find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: return null
        return if (raw.contains("mph", ignoreCase = true)) {
            (digits * 1.609).toInt()
        } else {
            digits
        }
    }

    private fun highwayPriority(highway: String): Int = when (highway) {
        "trunk" -> 10
        "primary" -> 9
        "secondary" -> 8
        "tertiary" -> 7
        "unclassified" -> 6
        "residential" -> 5
        "living_street" -> 4
        "track" -> 3
        "service" -> 2
        else -> 1
    }

    private fun describeHighwayVn(highway: String): String = when (highway) {
        "trunk", "trunk_link" -> "Quốc lộ"
        "primary", "primary_link" -> "Đường trục chính"
        "secondary", "secondary_link" -> "Đường tỉnh / Huyện lộ"
        "tertiary", "tertiary_link" -> "Đường liên xã / Nội thị"
        "residential", "living_street" -> "Đường khu dân cư"
        "track", "path" -> "Đường đất / Đường mòn"
        else -> "Đường hỗn hợp"
    }

    private val IGNORED_HIGHWAYS = setOf(
        "footway", "pedestrian", "steps", "cycleway", "bridleway", "corridor", "proposed", "construction"
    )

    private fun httpGetString(urlString: String, timeoutMs: Int): String {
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
                error("Overpass HTTP $code")
            }
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
