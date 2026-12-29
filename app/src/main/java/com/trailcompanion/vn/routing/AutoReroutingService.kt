package com.trailcompanion.vn.routing

import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.NarrowRoadAlert
import com.trailcompanion.vn.core.model.RouteStop
import com.trailcompanion.vn.core.model.TrailFormat
import com.trailcompanion.vn.core.model.TrailTrack
import com.trailcompanion.vn.core.model.TrailWaypoint
import com.trailcompanion.vn.core.model.UTurnGuidanceState
import com.trailcompanion.vn.core.util.GeoMath
import com.trailcompanion.vn.parser.TrailFileParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Thông tin từng bước rẽ (step) từ OSRM để đánh giá mật độ giao lộ, chặt hẻm liên tục và tên đường.
 */
data class OsrmRouteStepInfo(
    val name: String = "",
    val ref: String = "",
    val distanceMeters: Double = 0.0,
    val durationSeconds: Double = 0.0,
    val maneuverType: String = "",
    val maneuverModifier: String = "",
    val intersectionsCount: Int = 1,
    val location: GeoPoint3D? = null
)

/**
 * Ứng viên tuyến đường thô đọc từ OSRM (alternatives=3&steps=true).
 */
data class OsrmRouteCandidate(
    val points: List<GeoPoint3D>,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val steps: List<OsrmRouteStepInfo>
)

/**
 * Đặc tính mặt đường & cảnh quan lấy từ OpenStreetMap Overpass API dọc theo tuyến ứng viên.
 */
data class OsmRoadEnvironmentTag(
    val highway: String = "",
    val name: String = "",
    val widthMeters: Double? = null,
    val lanes: Int? = null,
    val isNarrow: Boolean = false,
    val service: String = "",
    val surface: String = "",
    val tracktype: String = "",
    val naturalTag: String = "",
    val landuseTag: String = "",
    val hasTrafficSignal: Boolean = false
)

/**
 * Kết quả chấm điểm 1 tuyến ứng viên theo đúng 3 thứ tự ưu tiên từ trên xuống dưới:
 * 1. Tuyến ngắn nhất (`distanceMeters` nhỏ nhất)
 * 2. Tuyến ít traffic nhất (`trafficCongestionIndex` thấp nhất)
 * 3. Tuyến dễ đi nhất (`easeOfRidingScore` cao nhất: đường rộng, ít cua gắt, ít chặt hẻm, tránh rừng rậm & cỏ/lá)
 */
data class ScoredRouteCandidate(
    val candidate: OsrmRouteCandidate,
    val distanceMeters: Double,
    val trafficCongestionIndex: Double,
    val easeOfRidingScore: Double,
    val consecutiveAlleyTurnsCount: Int,
    val isSingleMotoWidth: Boolean,
    val hasForestOrOvergrownRoad: Boolean,
    val sharpTurnCount: Int,
    val selectionPriorityReasonVn: String = "",
    val narrowRoadAlert: NarrowRoadAlert? = null
)

data class AutoRerouteResult(
    val newTrack: TrailTrack,
    val selectedCandidate: ScoredRouteCandidate,
    val narrowRoadAlert: NarrowRoadAlert?
)

data class UTurnPlanResult(
    val guidance: UTurnGuidanceState,
    val updatedTrack: TrailTrack?
)

/**
 * Dịch vụ Tự động tìm lại tuyến đường (Auto-Rerouting) khi lệch > 40m, phân tích đường khó/chặt hẻm
 * và tìm điểm quay đầu (U-turn) dễ nhất tiếp theo dựa trên OSRM + OpenStreetMap Overpass API.
 */
object AutoReroutingService {

    private val json = Json { ignoreUnknownKeys = true }
    private const val USER_AGENT = "TrailCompanionVN/1.4 (Android; OpenStreetMap)"

    // Dung sai so sánh ưu tiên tầng trên trước khi xét sang tầng ưu tiên tiếp theo
    private const val PRIORITY_1_SHORTEST_TOLERANCE_RATIO = 0.04   // 4%
    private const val PRIORITY_1_SHORTEST_TOLERANCE_MIN_M = 120.0  // tối thiểu 120m
    private const val PRIORITY_2_TRAFFIC_TIE_TOLERANCE = 0.08

    // Ngưỡng cảnh báo đường quá hẹp / chặt hẻm liên tục
    private const val SINGLE_MOTO_MAX_WIDTH_METERS = 2.2
    private const val CONSECUTIVE_ALLEY_TURNS_WARNING_THRESHOLD = 3

    private val ALLEY_NAME_KEYWORDS = listOf(
        "hẻm", "hem ", "ngõ", "ngo ", "ngách", "ngach", "kiệt", "kiet", "lối đi", "đường đất", "đường mòn"
    )
    private val OVERGROWN_OR_OFFROAD_SURFACES = setOf(
        "grass", "dirt", "earth", "mud", "ground", "leaves", "woodchips", "sand", "unpaved", "gravel", "pebblestone"
    )
    private val FOREST_NATURAL_OR_LANDUSE = setOf(
        "wood", "forest", "scrub", "heath", "grassland", "meadow", "jungle"
    )
    private val NARROW_OR_ALLEY_HIGHWAYS = setOf(
        "service", "living_street", "track", "path", "footway", "bridleway"
    )

    /**
     * Tự động tính toán và chọn ngay tuyến mới từ [currentLocation] tới [destination] (qua các điểm dừng còn lại)
     * theo đúng 3 thứ tự ưu tiên từ trên xuống dưới:
     * 1. Ngắn nhất -> 2. Ít traffic nhất -> 3. Dễ đi nhất (đường rộng, ít cua gắt, ít chặt hẻm, tránh rừng rậm/cỏ lá).
     */
    suspend fun calculatePriorityReroute(
        currentLocation: GeoPoint3D,
        remainingStops: List<RouteStop>,
        destination: GeoPoint3D,
        destinationName: String,
        preferEaseOverShortest: Boolean = false
    ): Result<AutoRerouteResult> = withContext(Dispatchers.IO) {
        runCatching {
            val allPoints = buildList {
                add(currentLocation)
                remainingStops.forEach { add(it.point) }
                add(destination)
            }
            val coordList = allPoints.joinToString(";") { pt ->
                String.format(Locale.US, "%.6f,%.6f", pt.longitude, pt.latitude)
            }

            val osrmUrl =
                "https://router.project-osrm.org/route/v1/driving/$coordList?overview=full&geometries=geojson&steps=true&alternatives=3"
            val osrmJson = httpGetString(osrmUrl, timeoutMs = 8_000)
            val candidates = parseOsrmAlternativeRoutes(osrmJson)
            if (candidates.isEmpty()) {
                error("Không tìm thấy tuyến đường thay thế phù hợp.")
            }

            // Truy vấn nhanh thẻ OSM (width, highway, surface, forest/grass, traffic_signals) dọc các ứng viên
            val scored = candidates.map { candidate ->
                val osmTags = runCatching {
                    fetchOsmRoadTagsAlongRoute(candidate.points)
                }.getOrDefault(emptyList())
                analyzeRouteCandidate(candidate, osmTags, destinationName)
            }

            val winner = if (preferEaseOverShortest) {
                scored.maxWithOrNull(
                    compareBy<ScoredRouteCandidate> { it.easeOfRidingScore }
                        .thenBy { -it.trafficCongestionIndex }
                        .thenBy { -it.distanceMeters }
                ) ?: scored.first()
            } else {
                selectBestRouteByPriority(scored) ?: scored.first()
            }

            val baseTrack = TrailFileParser.buildTrailTrack(
                name = "Tuyến mới → ${destinationName.ifBlank { "Đích" }}",
                description = winner.selectionPriorityReasonVn,
                format = TrailFormat.ROUTE,
                points = winner.candidate.points,
                waypoints = listOf(
                    TrailWaypoint(
                        name = "Đích: ${destinationName.ifBlank { "Điểm cuối" }}",
                        description = winner.selectionPriorityReasonVn,
                        point = destination
                    )
                )
            )

            // Nạp cao độ nhẹ nhàng nếu nhanh (không chặn lâu việc nhảy sang tuyến mới)
            val enrichedTrack = runCatching {
                PlaceSearchAndRoutingService.enrichTrackWithRealElevation(baseTrack).getOrDefault(baseTrack)
            }.getOrDefault(baseTrack)

            AutoRerouteResult(
                newTrack = enrichedTrack,
                selectedCandidate = winner,
                narrowRoadAlert = winner.narrowRoadAlert
            )
        }
    }

    /**
     * Tìm điểm quay đầu (U-turn) dễ nhất tiếp theo phía trước mặt người chạy (vòng xuyến, chỗ quay xe,
     * giao lộ đường rộng) và lập lộ trình đi tới điểm quay đầu đó rồi vòng sang đường lớn về đích.
     */
    suspend fun findEasiestUTurnAndReroute(
        currentLocation: GeoPoint3D,
        headingDegrees: Float,
        currentTrack: TrailTrack?,
        destination: GeoPoint3D?,
        destinationName: String
    ): Result<UTurnPlanResult> = withContext(Dispatchers.IO) {
        runCatching {
            val uTurnSpot = runCatching {
                queryEasiestUTurnSpotFromOverpass(currentLocation, headingDegrees)
            }.getOrNull() ?: buildGeometricFallbackUTurnSpot(currentLocation, headingDegrees, currentTrack)

            // Tạo điểm thoát hướng ngược lại (sau khi quay đầu tại uTurnSpot) để ép OSRM không đi sâu tiếp vào hẻm
            val reverseHeading = GeoMath.normalizeDegrees(headingDegrees + 180f).toDouble()
            val exitAfterUTurn = GeoMath.destinationPoint(
                origin = uTurnSpot.targetPoint,
                bearingDegrees = reverseHeading,
                distanceMeters = 55.0
            )

            val updatedTrack = if (destination != null) {
                // Thử lập tuyến: Hiện tại -> Điểm quay đầu -> Điểm thoát hướng ngược -> Đích (ưu tiên đường rộng dễ đi)
                val viaStops = listOf(
                    RouteStop(
                        id = "uturn-spot",
                        name = uTurnSpot.labelVn,
                        subtitle = uTurnSpot.detailVn,
                        point = uTurnSpot.targetPoint
                    ),
                    RouteStop(
                        id = "uturn-exit",
                        name = "Thoát hẻm sau quay đầu",
                        point = exitAfterUTurn
                    )
                )
                calculatePriorityReroute(
                    currentLocation = currentLocation,
                    remainingStops = viaStops,
                    destination = destination,
                    destinationName = destinationName,
                    preferEaseOverShortest = true
                ).getOrNull()?.newTrack ?: calculatePriorityReroute(
                    currentLocation = currentLocation,
                    remainingStops = listOf(viaStops.first()),
                    destination = destination,
                    destinationName = destinationName,
                    preferEaseOverShortest = true
                ).getOrNull()?.newTrack
            } else {
                null
            }

            UTurnPlanResult(
                guidance = uTurnSpot,
                updatedTrack = updatedTrack
            )
        }
    }

    /**
     * Phân tích JSON từ OSRM (`alternatives=3&steps=true`) thành danh sách tuyến ứng viên.
     */
    internal fun parseOsrmAlternativeRoutes(jsonText: String): List<OsrmRouteCandidate> {
        val root = json.parseToJsonElement(jsonText).jsonObject
        val routes = root["routes"]?.jsonArray ?: return emptyList()
        val result = mutableListOf<OsrmRouteCandidate>()

        routes.forEach { routeElem ->
            val routeObj = runCatching { routeElem.jsonObject }.getOrNull() ?: return@forEach
            val distance = routeObj["distance"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val duration = routeObj["duration"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val coords = routeObj["geometry"]?.jsonObject?.get("coordinates")?.jsonArray ?: return@forEach

            val points = ArrayList<GeoPoint3D>(coords.size)
            coords.forEach { entry ->
                val pair = runCatching { entry.jsonArray }.getOrNull() ?: return@forEach
                if (pair.size < 2) return@forEach
                val lon = pair[0].jsonPrimitive.doubleOrNull ?: return@forEach
                val lat = pair[1].jsonPrimitive.doubleOrNull ?: return@forEach
                points.add(GeoPoint3D(latitude = lat, longitude = lon, altitudeMeters = 0.0))
            }
            if (points.size < 2) return@forEach

            val steps = mutableListOf<OsrmRouteStepInfo>()
            val legs = routeObj["legs"]?.jsonArray.orEmpty()
            legs.forEach { legElem ->
                val legSteps = runCatching { legElem.jsonObject["steps"]?.jsonArray }.getOrNull().orEmpty()
                legSteps.forEach { stepElem ->
                    val sObj = runCatching { stepElem.jsonObject }.getOrNull() ?: return@forEach
                    val maneuver = runCatching { sObj["maneuver"]?.jsonObject }.getOrNull()
                    val locArr = runCatching { maneuver?.get("location")?.jsonArray }.getOrNull()
                    val locPt = if (locArr != null && locArr.size >= 2) {
                        val lon = locArr[0].jsonPrimitive.doubleOrNull
                        val lat = locArr[1].jsonPrimitive.doubleOrNull
                        if (lat != null && lon != null) GeoPoint3D(lat, lon) else null
                    } else {
                        null
                    }
                    val intersectionsCount = runCatching {
                        sObj["intersections"]?.jsonArray?.size ?: 1
                    }.getOrDefault(1)
                    steps.add(
                        OsrmRouteStepInfo(
                            name = sObj["name"]?.jsonPrimitive?.content?.trim().orEmpty(),
                            ref = sObj["ref"]?.jsonPrimitive?.content?.trim().orEmpty(),
                            distanceMeters = sObj["distance"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                            durationSeconds = sObj["duration"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                            maneuverType = maneuver?.get("type")?.jsonPrimitive?.content?.lowercase().orEmpty(),
                            maneuverModifier = maneuver?.get("modifier")?.jsonPrimitive?.content?.lowercase().orEmpty(),
                            intersectionsCount = intersectionsCount,
                            location = locPt
                        )
                    )
                }
            }

            val computedDist = if (distance > 1.0) distance else computePolylineDistance(points)
            result.add(
                OsrmRouteCandidate(
                    points = points,
                    distanceMeters = computedDist,
                    durationSeconds = max(1.0, duration),
                    steps = steps
                )
            )
        }
        return result
    }

    /**
     * Chấm điểm 1 tuyến ứng viên dựa trên hình học, danh sách bước rẽ OSRM và thẻ đường OSM Overpass.
     */
    internal fun analyzeRouteCandidate(
        candidate: OsrmRouteCandidate,
        osmTags: List<OsmRoadEnvironmentTag>,
        routeName: String = ""
    ): ScoredRouteCandidate {
        val distMeters = max(1.0, candidate.distanceMeters)
        val distKm = max(0.05, distMeters / 1000.0)
        val durationSec = max(1.0, candidate.durationSeconds)

        // --- CHỈ SỐ TRAFFIC (Ưu tiên 2: thấp hơn = ít kẹt xe / ít dừng đèn hơn) ---
        val avgSpeedKmh = (distMeters / durationSec) * 3.6
        val speedSlowdownPenalty = ((42.0 - avgSpeedKmh) / 42.0).coerceIn(0.0, 1.5)
        val totalIntersections = candidate.steps.sumOf { max(1, it.intersectionsCount) }
        val intersectionsPerKm = totalIntersections / distKm
        val signalCount = osmTags.count { it.hasTrafficSignal }
        val trafficIndex = speedSlowdownPenalty +
            (intersectionsPerKm / 18.0).coerceIn(0.0, 1.2) +
            (signalCount * 0.12)

        // --- PHÂN TÍCH ĐỘ DỄ ĐI & CẢNH BÁO CHẶT HẺM / ĐƯỜNG HẸP (Ưu tiên 3) ---
        val sharpTurnCount = countSharpTurns(candidate.points)
        val consecutiveAlleyTurns = computeMaxConsecutiveAlleyTurns(candidate.steps, osmTags)

        val isSingleMotoWidth = osmTags.any { tag ->
            (tag.widthMeters != null && tag.widthMeters <= SINGLE_MOTO_MAX_WIDTH_METERS) ||
                tag.isNarrow ||
                tag.highway in setOf("path", "footway", "bridleway") ||
                (tag.highway == "track" && tag.tracktype in setOf("grade4", "grade5")) ||
                (tag.service == "alley" && (tag.lanes == null || tag.lanes <= 1))
        }

        val hasForestOrOvergrown = osmTags.any { tag ->
            tag.naturalTag in FOREST_NATURAL_OR_LANDUSE ||
                tag.landuseTag in FOREST_NATURAL_OR_LANDUSE ||
                tag.surface in OVERGROWN_OR_OFFROAD_SURFACES ||
                tag.highway in setOf("track", "path")
        }

        // Bắt đầu từ 100 điểm độ dễ đi: cộng điểm đường rộng/lớn, trừ điểm cua gắt, hẻm, hẹp, rừng/cỏ lá
        var easeScore = 100.0
        if (osmTags.isNotEmpty()) {
            val wideRoadRatio = osmTags.count { tag ->
                tag.highway in setOf("trunk", "primary", "secondary", "tertiary") ||
                    (tag.widthMeters != null && tag.widthMeters >= 5.5) ||
                    (tag.lanes != null && tag.lanes >= 2)
            }.toDouble() / osmTags.size.toDouble()
            easeScore += wideRoadRatio * 20.0

            val alleyOrNarrowRatio = osmTags.count { tag ->
                tag.highway in NARROW_OR_ALLEY_HIGHWAYS ||
                    tag.service == "alley" ||
                    tag.isNarrow ||
                    (tag.widthMeters != null && tag.widthMeters <= SINGLE_MOTO_MAX_WIDTH_METERS)
            }.toDouble() / osmTags.size.toDouble()
            easeScore -= alleyOrNarrowRatio * 45.0

            val forestOrGrassRatio = osmTags.count { tag ->
                tag.naturalTag in FOREST_NATURAL_OR_LANDUSE ||
                    tag.landuseTag in FOREST_NATURAL_OR_LANDUSE ||
                    tag.surface in OVERGROWN_OR_OFFROAD_SURFACES
            }.toDouble() / osmTags.size.toDouble()
            easeScore -= forestOrGrassRatio * 40.0
        }

        easeScore -= (sharpTurnCount * 4.5).coerceAtMost(35.0)
        easeScore -= (consecutiveAlleyTurns * 9.0).coerceAtMost(45.0)
        if (isSingleMotoWidth) easeScore -= 28.0
        if (hasForestOrOvergrown) easeScore -= 22.0

        val alert = buildNarrowRoadAlertIfNeeded(
            consecutiveAlleyTurns = consecutiveAlleyTurns,
            isSingleMotoWidth = isSingleMotoWidth,
            hasForestOrOvergrown = hasForestOrOvergrown,
            routeName = routeName
        )

        return ScoredRouteCandidate(
            candidate = candidate,
            distanceMeters = distMeters,
            trafficCongestionIndex = trafficIndex,
            easeOfRidingScore = easeScore.coerceIn(0.0, 120.0),
            consecutiveAlleyTurnsCount = consecutiveAlleyTurns,
            isSingleMotoWidth = isSingleMotoWidth,
            hasForestOrOvergrownRoad = hasForestOrOvergrown,
            sharpTurnCount = sharpTurnCount,
            narrowRoadAlert = alert
        )
    }

    /**
     * Chọn tuyến tốt nhất theo đúng thứ tự ưu tiên từ trên xuống dưới:
     * a. Ưu tiên 1: Tuyến ngắn nhất
     * b. Ưu tiên 2: Tuyến có ít traffic nhất (giữa các tuyến xấp xỉ ngắn nhất)
     * c. Ưu tiên 3: Tuyến dễ đi nhất (đường rộng, ít cua gắt, ít chặt hẻm, tránh rừng rậm/cỏ lá)
     */
    internal fun selectBestRouteByPriority(candidates: List<ScoredRouteCandidate>): ScoredRouteCandidate? {
        if (candidates.isEmpty()) return null
        if (candidates.size == 1) {
            return candidates.first().copy(selectionPriorityReasonVn = "Tuyến đường bộ khả dụng ngắn nhất")
        }

        // Ưu tiên 1: Tuyến ngắn nhất
        val minDist = candidates.minOf { it.distanceMeters }
        val distTolerance = max(PRIORITY_1_SHORTEST_TOLERANCE_MIN_M, minDist * PRIORITY_1_SHORTEST_TOLERANCE_RATIO)
        val priority1Pool = candidates.filter { it.distanceMeters <= minDist + distTolerance }
        if (priority1Pool.size == 1) {
            return priority1Pool.first().copy(
                selectionPriorityReasonVn = "Ưu tiên 1: Tuyến ngắn nhất (${GeoMath.formatDistance(priority1Pool.first().distanceMeters)})"
            )
        }

        // Ưu tiên 2: Tuyến ít traffic nhất trong nhóm ngắn nhất
        val minTraffic = priority1Pool.minOf { it.trafficCongestionIndex }
        val priority2Pool = priority1Pool.filter {
            it.trafficCongestionIndex <= minTraffic + PRIORITY_2_TRAFFIC_TIE_TOLERANCE
        }
        if (priority2Pool.size == 1) {
            return priority2Pool.first().copy(
                selectionPriorityReasonVn = "Ưu tiên 2: Tuyến ngắn & ít traffic nhất"
            )
        }

        // Ưu tiên 3: Tuyến dễ đi nhất (đường rộng, ít cua gắt, ít chặt hẻm, tránh rừng/cỏ lá)
        val winner = priority2Pool.maxWithOrNull(
            compareBy<ScoredRouteCandidate> { it.easeOfRidingScore }
                .thenBy { -it.distanceMeters }
        ) ?: priority2Pool.first()

        return winner.copy(
            selectionPriorityReasonVn = "Ưu tiên 3: Tuyến dễ đi nhất (đường rộng, ít cua gắt & tránh hẻm/rừng)"
        )
    }

    internal fun buildNarrowRoadAlertIfNeeded(
        consecutiveAlleyTurns: Int,
        isSingleMotoWidth: Boolean,
        hasForestOrOvergrown: Boolean,
        routeName: String
    ): NarrowRoadAlert? {
        val isAlleyCutting = consecutiveAlleyTurns >= CONSECUTIVE_ALLEY_TURNS_WARNING_THRESHOLD
        if (!isAlleyCutting && !isSingleMotoWidth) return null

        val headline = when {
            isSingleMotoWidth && isAlleyCutting ->
                "Cảnh báo: Đường hẹp 1 xe máy & chặt hẻm liên tục!"
            isSingleMotoWidth ->
                "Cảnh báo: Tuyến mới có đoạn quá hẹp (chỉ vừa 1 xe máy)!"
            else ->
                "Cảnh báo: Tuyến mới phải chặt hẻm liên tục ($consecutiveAlleyTurns khúc rẽ)!"
        }

        val detailParts = buildList {
            if (isAlleyCutting) add("Phải rẽ chặt hẻm liên tiếp ($consecutiveAlleyTurns lượt)")
            if (isSingleMotoWidth) add("Mặt đường hẹp ≤ 2.2m (chỉ vừa 1 xe máy)")
            if (hasForestOrOvergrown) add("Có đoạn đường mòn/cỏ lá hoặc xuyên rừng")
        }

        return NarrowRoadAlert(
            id = "narrow-${UUID.randomUUID()}",
            headlineVn = headline,
            detailVn = detailParts.joinToString(" • ") + ". Bạn có thể tắt để đi tiếp hoặc chọn Quay đầu.",
            consecutiveAlleyTurnsCount = consecutiveAlleyTurns,
            isSingleMotoWidth = isSingleMotoWidth,
            hasForestOrOvergrownRoad = hasForestOrOvergrown,
            routeName = routeName
        )
    }

    private fun computeMaxConsecutiveAlleyTurns(
        steps: List<OsrmRouteStepInfo>,
        osmTags: List<OsmRoadEnvironmentTag>
    ): Int {
        var currentStreak = 0
        var maxStreak = 0
        val hasAlleyTag = osmTags.any { it.service == "alley" || it.highway == "living_street" || it.isNarrow }

        for (step in steps) {
            if (step.maneuverType in setOf("depart", "arrive")) continue
            val lowerName = step.name.lowercase()
            val isTurnManeuver = step.maneuverType in setOf("turn", "end of road", "fork", "new name") &&
                step.maneuverModifier in setOf("left", "right", "sharp left", "sharp right", "slight left", "slight right", "uturn")
            val isAlleyNamed = ALLEY_NAME_KEYWORDS.any { it in lowerName }
            val isUnnamedShortSegment = step.name.isBlank() && step.ref.isBlank() && step.distanceMeters in 12.0..180.0
            val isTightShortTurn = isTurnManeuver && step.distanceMeters in 12.0..170.0 &&
                (isAlleyNamed || isUnnamedShortSegment || hasAlleyTag)

            if (isTightShortTurn || (isAlleyNamed && step.distanceMeters <= 250.0)) {
                currentStreak++
                if (currentStreak > maxStreak) maxStreak = currentStreak
            } else if (step.distanceMeters > 280.0 && !isAlleyNamed) {
                currentStreak = 0
            }
        }
        return maxStreak
    }

    private fun countSharpTurns(points: List<GeoPoint3D>): Int {
        if (points.size < 3) return 0
        var count = 0
        var distSinceLast = 100.0
        for (i in 1 until points.lastIndex) {
            val prev = points[i - 1]
            val curr = points[i]
            val next = points[i + 1]
            distSinceLast += GeoMath.distanceMeters(prev, curr)
            if (distSinceLast < 40.0) continue
            val angle = GeoMath.turnAngleDeltaDegrees(prev, curr, next)
            if (angle >= 78.0) {
                count++
                distSinceLast = 0.0
            }
        }
        return count
    }

    private fun computePolylineDistance(points: List<GeoPoint3D>): Double {
        var total = 0.0
        for (i in 1 until points.size) {
            total += GeoMath.distanceMeters(points[i - 1], points[i])
        }
        return total
    }

    /**
     * Truy vấn nhanh thẻ OSM (highway, width, lanes, surface, natural, landuse, traffic_signals)
     * tại tối đa 6 điểm đại diện dọc theo tuyến ứng viên trong 1 request Overpass duy nhất.
     */
    private fun fetchOsmRoadTagsAlongRoute(points: List<GeoPoint3D>): List<OsmRoadEnvironmentTag> {
        if (points.size < 2) return emptyList()
        val sampleCount = min(6, points.size)
        val sampledPoints = (0 until sampleCount).map { k ->
            val idx = if (sampleCount == 1) 0 else ((k.toDouble() / (sampleCount - 1)) * points.lastIndex).roundToInt()
            points[idx.coerceIn(0, points.lastIndex)]
        }

        val queryBody = buildString {
            append("[out:json][timeout:4];(")
            sampledPoints.forEach { pt ->
                append(String.format(Locale.US, "way(around:28,%.5f,%.5f)[\"highway\"];", pt.latitude, pt.longitude))
                append(String.format(Locale.US, "way(around:35,%.5f,%.5f)[\"natural\"];", pt.latitude, pt.longitude))
                append(String.format(Locale.US, "way(around:35,%.5f,%.5f)[\"landuse\"=\"forest\"];", pt.latitude, pt.longitude))
                append(String.format(Locale.US, "node(around:25,%.5f,%.5f)[\"highway\"=\"traffic_signals\"];", pt.latitude, pt.longitude))
            }
            append(");out tags 40;")
        }

        val encoded = URLEncoder.encode(queryBody, "UTF-8")
        val url = "https://overpass-api.de/api/interpreter?data=$encoded"
        val response = httpGetString(url, timeoutMs = 3_800)
        return parseOverpassRoadEnvironmentJson(response)
    }

    internal fun parseOverpassRoadEnvironmentJson(jsonText: String): List<OsmRoadEnvironmentTag> {
        val root = json.parseToJsonElement(jsonText).jsonObject
        val elements = root["elements"]?.jsonArray ?: return emptyList()
        return elements.mapNotNull { elem ->
            val obj = runCatching { elem.jsonObject }.getOrNull() ?: return@mapNotNull null
            val tags = runCatching { obj["tags"]?.jsonObject }.getOrNull() ?: return@mapNotNull null
            val highway = tags["highway"]?.jsonPrimitive?.content?.lowercase()?.trim().orEmpty()
            val widthRaw = tags["width"]?.jsonPrimitive?.content?.trim().orEmpty()
            val widthMeters = Regex("(\\d+(?:\\.\\d+)?)").find(widthRaw)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
            val lanes = tags["lanes"]?.jsonPrimitive?.content?.toIntOrNull()
            val narrow = tags["narrow"]?.jsonPrimitive?.content?.equals("yes", ignoreCase = true) == true
            val service = tags["service"]?.jsonPrimitive?.content?.lowercase()?.trim().orEmpty()
            val surface = tags["surface"]?.jsonPrimitive?.content?.lowercase()?.trim().orEmpty()
            val tracktype = tags["tracktype"]?.jsonPrimitive?.content?.lowercase()?.trim().orEmpty()
            val naturalTag = tags["natural"]?.jsonPrimitive?.content?.lowercase()?.trim().orEmpty()
            val landuseTag = tags["landuse"]?.jsonPrimitive?.content?.lowercase()?.trim().orEmpty()
            val name = tags["name"]?.jsonPrimitive?.content?.trim().orEmpty()
            val hasSignal = highway == "traffic_signals"

            OsmRoadEnvironmentTag(
                highway = highway,
                name = name,
                widthMeters = widthMeters,
                lanes = lanes,
                isNarrow = narrow,
                service = service,
                surface = surface,
                tracktype = tracktype,
                naturalTag = naturalTag,
                landuseTag = landuseTag,
                hasTrafficSignal = hasSignal
            )
        }
    }

    /**
     * Truy vấn Overpass API phía trước người chạy để tìm điểm quay đầu dễ nhất:
     * Vòng xuyến (`junction=roundabout`) > Bãi quay đầu (`turning_circle`/`turning_loop`) > Giao lộ đường rộng.
     */
    private fun queryEasiestUTurnSpotFromOverpass(
        currentLocation: GeoPoint3D,
        headingDegrees: Float
    ): UTurnGuidanceState? {
        val searchCenter = GeoMath.destinationPoint(
            origin = currentLocation,
            bearingDegrees = headingDegrees.toDouble(),
            distanceMeters = 180.0
        )
        val query = String.format(
            Locale.US,
            "[out:json][timeout:4];(" +
                "node(around:240,%.5f,%.5f)[\"highway\"~\"turning_circle|turning_loop|mini_roundabout\"];" +
                "way(around:260,%.5f,%.5f)[\"junction\"=\"roundabout\"];" +
                "way(around:260,%.5f,%.5f)[\"highway\"~\"primary|secondary|tertiary|residential|unclassified\"];" +
                ");out body geom 35;",
            searchCenter.latitude, searchCenter.longitude,
            searchCenter.latitude, searchCenter.longitude,
            searchCenter.latitude, searchCenter.longitude
        )
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://overpass-api.de/api/interpreter?data=$encoded"
        val body = httpGetString(url, timeoutMs = 4_000)
        return parseEasiestUTurnFromOverpass(body, currentLocation, headingDegrees)
    }

    internal fun parseEasiestUTurnFromOverpass(
        jsonText: String,
        currentLocation: GeoPoint3D,
        headingDegrees: Float
    ): UTurnGuidanceState? {
        val root = json.parseToJsonElement(jsonText).jsonObject
        val elements = root["elements"]?.jsonArray ?: return null

        data class UTurnCandidate(
            val point: GeoPoint3D,
            val label: String,
            val detail: String,
            val easeScore: Double,
            val distanceMeters: Double
        )

        val candidates = mutableListOf<UTurnCandidate>()
        // Đếm các node chia sẻ giữa nhiều tuyến đường để nhận diện giao lộ rộng
        val nodeWayCount = mutableMapOf<Long, Int>()
        val nodeCoord = mutableMapOf<Long, GeoPoint3D>()
        val nodeBestRoadLabel = mutableMapOf<Long, String>()
        val nodeBestRoadScore = mutableMapOf<Long, Double>()

        elements.forEach { elem ->
            val obj = runCatching { elem.jsonObject }.getOrNull() ?: return@forEach
            val type = obj["type"]?.jsonPrimitive?.content.orEmpty()
            val tags = runCatching { obj["tags"]?.jsonObject }.getOrNull()

            if (type == "node") {
                val lat = obj["lat"]?.jsonPrimitive?.doubleOrNull ?: return@forEach
                val lon = obj["lon"]?.jsonPrimitive?.doubleOrNull ?: return@forEach
                val pt = GeoPoint3D(lat, lon)
                val dist = GeoMath.distanceMeters(currentLocation, pt)
                if (dist in 15.0..450.0) {
                    val bearing = GeoMath.bearingDegrees(currentLocation, pt).toFloat()
                    val headingDelta = abs(GeoMath.shortestAngleDeltaDegrees(headingDegrees, bearing))
                    if (headingDelta <= 85f) {
                        val hw = tags?.get("highway")?.jsonPrimitive?.content.orEmpty()
                        val label = when (hw) {
                            "mini_roundabout" -> "Vòng xuyến nhỏ phía trước"
                            "turning_loop" -> "Vòng quay đầu phía trước"
                            else -> "Điểm mở rộng quay xe"
                        }
                        candidates.add(
                            UTurnCandidate(
                                point = pt,
                                label = label,
                                detail = "Điểm quay đầu chuyên dụng cách ${GeoMath.formatDistance(dist)}",
                                easeScore = 96.0 - (dist / 25.0),
                                distanceMeters = dist
                            )
                        )
                    }
                }
            } else if (type == "way") {
                val junction = tags?.get("junction")?.jsonPrimitive?.content.orEmpty()
                val highway = tags?.get("highway")?.jsonPrimitive?.content.orEmpty()
                val roadName = tags?.get("name")?.jsonPrimitive?.content?.trim().orEmpty()
                val geom = runCatching { obj["geometry"]?.jsonArray }.getOrNull().orEmpty()
                val nodeIds = runCatching { obj["nodes"]?.jsonArray }.getOrNull().orEmpty()

                if (junction == "roundabout" && geom.isNotEmpty()) {
                    val first = geom[0].jsonObject
                    val lat = first["lat"]?.jsonPrimitive?.doubleOrNull
                    val lon = first["lon"]?.jsonPrimitive?.doubleOrNull
                    if (lat != null && lon != null) {
                        val pt = GeoPoint3D(lat, lon)
                        val dist = GeoMath.distanceMeters(currentLocation, pt)
                        val headingDelta = abs(
                            GeoMath.shortestAngleDeltaDegrees(
                                headingDegrees,
                                GeoMath.bearingDegrees(currentLocation, pt).toFloat()
                            )
                        )
                        if (dist in 15.0..500.0 && headingDelta <= 85f) {
                            candidates.add(
                                UTurnCandidate(
                                    point = pt,
                                    label = if (roadName.isNotBlank()) "Vòng xuyến $roadName" else "Vòng xuyến phía trước",
                                    detail = "Quay đầu an toàn nhất tại vòng xuyến (cách ${GeoMath.formatDistance(dist)})",
                                    easeScore = 105.0 - (dist / 30.0),
                                    distanceMeters = dist
                                )
                            )
                        }
                    }
                } else if (geom.size == nodeIds.size) {
                    val roadScore = when (highway) {
                        "primary" -> 88.0
                        "secondary" -> 85.0
                        "tertiary" -> 80.0
                        "residential" -> 72.0
                        else -> 65.0
                    }
                    for (i in geom.indices) {
                        val nId = nodeIds[i].jsonPrimitive.content.toLongOrNull() ?: continue
                        val gObj = runCatching { geom[i].jsonObject }.getOrNull() ?: continue
                        val lat = gObj["lat"]?.jsonPrimitive?.doubleOrNull ?: continue
                        val lon = gObj["lon"]?.jsonPrimitive?.doubleOrNull ?: continue
                        nodeWayCount[nId] = (nodeWayCount[nId] ?: 0) + 1
                        nodeCoord[nId] = GeoPoint3D(lat, lon)
                        if (roadScore > (nodeBestRoadScore[nId] ?: 0.0)) {
                            nodeBestRoadScore[nId] = roadScore
                            nodeBestRoadLabel[nId] = roadName.ifBlank { "Giao lộ đường rộng" }
                        }
                    }
                }
            }
        }

        // Các giao lộ có >= 2 đường cắt nhau nằm phía trước người chạy
        nodeWayCount.forEach { (nId, count) ->
            if (count < 2) return@forEach
            val pt = nodeCoord[nId] ?: return@forEach
            val dist = GeoMath.distanceMeters(currentLocation, pt)
            if (dist !in 20.0..420.0) return@forEach
            val bearing = GeoMath.bearingDegrees(currentLocation, pt).toFloat()
            val headingDelta = abs(GeoMath.shortestAngleDeltaDegrees(headingDegrees, bearing))
            if (headingDelta > 80f) return@forEach
            val baseRoadScore = nodeBestRoadScore[nId] ?: 70.0
            val label = nodeBestRoadLabel[nId] ?: "Giao lộ phía trước"
            candidates.add(
                UTurnCandidate(
                    point = pt,
                    label = "Giao lộ $label",
                    detail = "Ngã rẽ rộng dễ quay đầu (cách ${GeoMath.formatDistance(dist)})",
                    easeScore = baseRoadScore + (count * 3.0) - (dist / 22.0),
                    distanceMeters = dist
                )
            )
        }

        val best = candidates.maxByOrNull { it.easeScore } ?: return null
        return UTurnGuidanceState(
            targetPoint = best.point,
            labelVn = best.label,
            detailVn = best.detail
        )
    }

    /**
     * Fallback tìm điểm quay đầu phía trước ngay trên hình học tuyến hiện tại (hoạt động cả khi Overpass chậm/offline).
     */
    internal fun buildGeometricFallbackUTurnSpot(
        currentLocation: GeoPoint3D,
        headingDegrees: Float,
        currentTrack: TrailTrack?
    ): UTurnGuidanceState {
        if (currentTrack != null && currentTrack.points.size >= 3) {
            var nearestIdx = 0
            var minDist = Double.MAX_VALUE
            currentTrack.points.forEachIndexed { idx, pt ->
                val d = GeoMath.distanceMeters(currentLocation, pt)
                if (d < minDist) {
                    minDist = d
                    nearestIdx = idx
                }
            }
            var accumDist = 0.0
            for (i in max(1, nearestIdx + 1) until currentTrack.points.lastIndex) {
                accumDist += GeoMath.distanceMeters(currentTrack.points[i - 1], currentTrack.points[i])
                if (accumDist < 25.0) continue
                if (accumDist > 260.0) break
                val angle = GeoMath.turnAngleDeltaDegrees(
                    currentTrack.points[i - 1],
                    currentTrack.points[i],
                    currentTrack.points[i + 1]
                )
                if (angle >= 35.0) {
                    return UTurnGuidanceState(
                        targetPoint = currentTrack.points[i],
                        labelVn = "Ngã rẽ tiếp theo",
                        detailVn = "Điểm mở đường cách ${GeoMath.formatDistance(accumDist)} để quay đầu an toàn"
                    )
                }
            }
        }
        val aheadPt = GeoMath.destinationPoint(
            origin = currentLocation,
            bearingDegrees = headingDegrees.toDouble(),
            distanceMeters = 75.0
        )
        return UTurnGuidanceState(
            targetPoint = aheadPt,
            labelVn = "Chỗ rộng phía trước (~75m)",
            detailVn = "Chạy tới điểm rộng thuận tiện rồi quay đầu ra đường lớn"
        )
    }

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
                error("HTTP $code khi gọi dịch vụ tìm lại tuyến.")
            }
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
