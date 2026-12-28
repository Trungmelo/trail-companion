package com.trailcompanion.vn.core.util

import com.trailcompanion.vn.core.model.ColoredTrackSegment
import com.trailcompanion.vn.core.model.ElevationBand
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.ObstacleAlert
import com.trailcompanion.vn.core.model.ObstacleSource
import com.trailcompanion.vn.core.model.ObstacleType
import com.trailcompanion.vn.core.model.ObstacleVisibilityMode
import com.trailcompanion.vn.core.model.RideProgressStats
import com.trailcompanion.vn.core.model.TrailTrack
import com.trailcompanion.vn.core.model.TrailWaypoint
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object GeoMath {
    private const val EARTH_RADIUS_METERS = 6_371_000.0

    /**
     * Khoảng cách mặt đất Haversine (mét) giữa 2 tọa độ WGS84.
     */
    fun distanceMeters(a: GeoPoint3D, b: GeoPoint3D): Double {
        val dLat = Math.toRadians(b.latitude - a.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)

        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
        val c = 2 * atan2(sqrt(h), sqrt(1.0 - h))
        return EARTH_RADIUS_METERS * c
    }

    /**
     * Góc phương vị (0..360 độ) từ điểm A sang điểm B.
     */
    fun bearingDegrees(a: GeoPoint3D, b: GeoPoint3D): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    /**
     * Chênh lệch góc rẽ tuyệt đối (0..180 độ) tại đỉnh B của 3 điểm A -> B -> C.
     */
    fun turnAngleDeltaDegrees(a: GeoPoint3D, b: GeoPoint3D, c: GeoPoint3D): Double {
        val b1 = bearingDegrees(a, b)
        val b2 = bearingDegrees(b, c)
        var diff = kotlin.math.abs(b2 - b1) % 360.0
        if (diff > 180.0) diff = 360.0 - diff
        return diff
    }

    /**
     * Chia lộ trình thành các đoạn màu theo bậc cao độ & độ dốc đơn giản, dễ nhìn trên osmdroid.
     */
    fun buildElevationColoredSegments(points: List<GeoPoint3D>): List<ColoredTrackSegment> {
        if (points.size < 2) return emptyList()

        val result = mutableListOf<ColoredTrackSegment>()
        var currentPoints = mutableListOf(points[0])
        var currentBand: ElevationBand? = null
        var slopeAccumulator = 0.0
        var slopeCount = 0

        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val curr = points[i]
            val dist = max(distanceMeters(prev, curr), 1.0)
            val slopePct = ((curr.altitudeMeters - prev.altitudeMeters) / dist) * 100.0
            val avgAlt = (prev.altitudeMeters + curr.altitudeMeters) / 2.0
            val band = ElevationBand.fromAltitudeAndSlope(avgAlt, slopePct)

            if (currentBand == null) {
                currentBand = band
            }

            if (band == currentBand) {
                currentPoints.add(curr)
                slopeAccumulator += slopePct
                slopeCount++
            } else {
                // Khép đoạn cũ và nối liền điểm giao nhau để vạch bản đồ không bị đứt nét
                currentPoints.add(curr)
                val avgSlope = if (slopeCount > 0) slopeAccumulator / slopeCount else slopePct
                result.add(
                    ColoredTrackSegment(
                        points = currentPoints.toList(),
                        band = currentBand,
                        averageSlopePercent = avgSlope
                    )
                )
                currentPoints = mutableListOf(curr)
                currentBand = band
                slopeAccumulator = slopePct
                slopeCount = 1
            }
        }

        if (currentPoints.size >= 2 && currentBand != null) {
            val avgSlope = if (slopeCount > 0) slopeAccumulator / slopeCount else 0.0
            result.add(
                ColoredTrackSegment(
                    points = currentPoints.toList(),
                    band = currentBand,
                    averageSlopePercent = avgSlope
                )
            )
        }
        return result
    }

    /**
     * Phân màu cao độ cho tuyến gồm nhiều đoạn rời nhau (MultiGeometry / trkseg),
     * đảm bảo KHÔNG nối thẳng điểm cuối đoạn trước sang điểm đầu đoạn sau.
     */
    fun buildElevationColoredSegmentsForSegments(
        segments: List<List<GeoPoint3D>>
    ): List<ColoredTrackSegment> {
        return segments.flatMap { seg ->
            if (seg.size >= 2) buildElevationColoredSegments(seg) else emptyList()
        }
    }

    /**
     * Làm sạch 1 đoạn đường từ KMZ/KML/GPX:
     * - Lọc bỏ các điểm trùng sát nhau (< 0.5m).
     * - Cắt bỏ điểm "đóng vòng giả" (loop) khi điểm cuối bị nối thẳng ngược về điểm đầu bằng một đoạn nhảy bất thường.
     * - Tối ưu nhẹ số điểm (Douglas-Peucker ~4m) nếu đoạn quá dày (> 1.200 điểm) để mượt trên máy Android yếu.
     */
    fun sanitizeAndOptimizeSegment(rawPoints: List<GeoPoint3D>): List<GeoPoint3D> {
        if (rawPoints.size < 2) return rawPoints

        val deduped = ArrayList<GeoPoint3D>(rawPoints.size)
        deduped.add(rawPoints.first())
        for (i in 1 until rawPoints.size) {
            val pt = rawPoints[i]
            if (distanceMeters(deduped.last(), pt) >= 0.5) {
                deduped.add(pt)
            }
        }
        if (deduped.size < 2) return deduped

        // Phát hiện điểm đóng vòng giả (cuối đoạn nhảy thẳng về đúng điểm đầu)
        val withoutFakeLoop = if (deduped.size >= 4) {
            val firstToLast = distanceMeters(deduped.first(), deduped.last())
            val lastStep = distanceMeters(deduped[deduped.lastIndex - 1], deduped.last())
            var sumPrevSteps = 0.0
            for (i in 1 until deduped.lastIndex) {
                sumPrevSteps += distanceMeters(deduped[i - 1], deduped[i])
            }
            val avgPrevStep = sumPrevSteps / max(1, deduped.lastIndex - 1)
            if (firstToLast <= 25.0 && lastStep > max(120.0, avgPrevStep * 3.5)) {
                deduped.dropLast(1)
            } else {
                deduped
            }
        } else {
            deduped
        }

        return if (withoutFakeLoop.size > 1_200) {
            simplifyDouglasPeucker(withoutFakeLoop, toleranceMeters = 4.0)
        } else {
            withoutFakeLoop
        }
    }

    private fun simplifyDouglasPeucker(
        points: List<GeoPoint3D>,
        toleranceMeters: Double
    ): List<GeoPoint3D> {
        if (points.size <= 2) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.lastIndex] = true

        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to points.lastIndex)

        while (stack.isNotEmpty()) {
            val (startIdx, endIdx) = stack.removeLast()
            var maxDist = 0.0
            var splitIdx = -1
            val a = points[startIdx]
            val b = points[endIdx]
            for (i in (startIdx + 1) until endIdx) {
                val d = perpendicularDistanceMeters(points[i], a, b)
                if (d > maxDist) {
                    maxDist = d
                    splitIdx = i
                }
            }
            if (maxDist > toleranceMeters && splitIdx != -1) {
                keep[splitIdx] = true
                stack.addLast(startIdx to splitIdx)
                stack.addLast(splitIdx to endIdx)
            }
        }

        val out = ArrayList<GeoPoint3D>()
        for (i in points.indices) {
            if (keep[i]) out.add(points[i])
        }
        return out
    }

    private fun perpendicularDistanceMeters(
        p: GeoPoint3D,
        a: GeoPoint3D,
        b: GeoPoint3D
    ): Double {
        val cosLat = cos(Math.toRadians((a.latitude + b.latitude) / 2.0))
        val metersPerDegLat = 111_320.0
        val metersPerDegLon = 111_320.0 * cosLat
        val ax = a.longitude * metersPerDegLon
        val ay = a.latitude * metersPerDegLat
        val bx = b.longitude * metersPerDegLon
        val by = b.latitude * metersPerDegLat
        val px = p.longitude * metersPerDegLon
        val py = p.latitude * metersPerDegLat

        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-6) {
            return sqrt((px - ax) * (px - ax) + (py - ay) * (py - ay))
        }
        val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0.0, 1.0)
        val projX = ax + t * dx
        val projY = ay + t * dy
        return sqrt((px - projX) * (px - projX) + (py - projY) * (py - projY))
    }

    /**
     * Tự động dự đoán chướng ngại vật trên tuyến gồm nhiều đoạn rời nhau (không tính góc cua/dốc giả giữa 2 đoạn).
     */
    fun predictRouteHazardsForSegments(
        segments: List<List<GeoPoint3D>>,
        waypoints: List<TrailWaypoint>
    ): List<ObstacleAlert> {
        val hazards = mutableListOf<ObstacleAlert>()
        var cumulativeDist = 0.0

        segments.forEach { points ->
            if (points.size < 2) return@forEach
            var lastSharpTurnDist = cumulativeDist - 500.0
            var lastSteepSlopeDist = cumulativeDist - 800.0

            for (i in 1 until points.size) {
                val prev = points[i - 1]
                val curr = points[i]
                val segDist = distanceMeters(prev, curr)
                cumulativeDist += segDist

                // 1. Phát hiện đèo dốc cao hoặc đổ đèo nguy hiểm (> 10%)
                if (segDist >= 15.0) {
                    val gradePct = ((curr.altitudeMeters - prev.altitudeMeters) / segDist) * 100.0
                    if (kotlin.math.abs(gradePct) >= 10.5 && (cumulativeDist - lastSteepSlopeDist) >= 500.0) {
                        val isUphill = gradePct > 0
                        val gradeRounded = (kotlin.math.abs(gradePct) * 10).roundToInt() / 10.0
                        hazards.add(
                            ObstacleAlert(
                                id = "auto-slope-${UUID.randomUUID()}",
                                type = ObstacleType.STEEP_SLOPE,
                                title = if (isUphill) "Đoạn leo dốc cao ($gradeRounded%)" else "Đoạn đổ đèo dốc ($gradeRounded%)",
                                description = if (isUphill) {
                                    "Cao độ ${curr.altitudeMeters.roundToInt()}m — giữ đều ga, về số thấp."
                                } else {
                                    "Cao độ ${curr.altitudeMeters.roundToInt()}m — phanh bằng động cơ, tránh rà phanh liên tục."
                                },
                                point = curr,
                                reportedBy = "Phân tích địa hình",
                                source = ObstacleSource.AUTO_PREDICTED_FROM_MAP,
                                distanceAlongTrackMeters = cumulativeDist
                            )
                        )
                        lastSteepSlopeDist = cumulativeDist
                    }
                }

                // 2. Phát hiện khúc cua gắt / cua tay áo (góc ngoặt >= 85 độ)
                if (i < points.size - 1) {
                    val next = points[i + 1]
                    val turnAngle = turnAngleDeltaDegrees(prev, curr, next)
                    if (turnAngle >= 85.0 && (cumulativeDist - lastSharpTurnDist) >= 300.0) {
                        hazards.add(
                            ObstacleAlert(
                                id = "auto-turn-${UUID.randomUUID()}",
                                type = ObstacleType.SHARP_TURN,
                                title = "Khúc cua gắt (${turnAngle.roundToInt()}°)",
                                description = "Giảm tốc độ, bấm còi báo hiệu và giữ đúng phần đường trước khi vào cua.",
                                point = curr,
                                reportedBy = "Phân tích địa hình",
                                source = ObstacleSource.AUTO_PREDICTED_FROM_MAP,
                                distanceAlongTrackMeters = cumulativeDist
                            )
                        )
                        lastSharpTurnDist = cumulativeDist
                    }
                }
            }
        }

        // 3. Quét từ khóa rủi ro trong Waypoints có sẵn của file GPX/KML/KMZ
        waypoints.forEach { wpt ->
            val combinedText = "${wpt.name} ${wpt.description}".lowercase()
            val inferredType = when {
                listOf("sạt", "đá", "taluy", "lở", "rock", "landslide").any { it in combinedText } ->
                    ObstacleType.LANDSLIDE_ROCK
                listOf("suối", "ngập", "lũ", "tràn", "cầu", "river", "stream", "flood").any { it in combinedText } ->
                    ObstacleType.FLOOD_STREAM
                listOf("ổ gà", "xấu", "bùn", "lầy", "công trình", "sửa").any { it in combinedText } ->
                    ObstacleType.POTHOLE_BAD_ROAD
                listOf("cua", " nguy ", "cảnh báo", "chú ý", "hazard", "danger", "warning").any { it in combinedText } ->
                    ObstacleType.SHARP_TURN
                else -> ObstacleType.CHECKPOINT_NOTE
            }
            hazards.add(
                ObstacleAlert(
                    id = "wpt-${UUID.randomUUID()}",
                    type = inferredType,
                    title = wpt.name.ifBlank { inferredType.titleVn },
                    description = wpt.description.ifBlank { "Điểm đánh dấu trên file bản đồ (cao độ ${wpt.point.altitudeMeters.roundToInt()}m)" },
                    point = wpt.point,
                    reportedBy = "Dữ liệu bản đồ",
                    source = ObstacleSource.AUTO_PREDICTED_FROM_MAP
                )
            )
        }

        return hazards
    }

    /**
     * Tự động dự đoán các chướng ngại vật có thể có trên đường từ hình học lộ trình
     * (khúc cua tay áo, dốc đứng > 10%) và từ các Waypoint cảnh báo trong file GPX/KML/KMZ.
     */
    fun predictRouteHazards(
        points: List<GeoPoint3D>,
        waypoints: List<TrailWaypoint>
    ): List<ObstacleAlert> = predictRouteHazardsForSegments(listOf(points), waypoints)

    /**
     * Lọc danh sách cảnh báo trên đường theo chế độ hiển thị:
     * - [ObstacleVisibilityMode.SHOW_ALL]: giữ toàn bộ cảnh báo.
     * - [ObstacleVisibilityMode.OFF]: ẩn cảnh báo thường, chỉ giữ tín hiệu SOS khẩn cấp.
     * - [ObstacleVisibilityMode.DYNAMIC_NEARBY]: chỉ hiện cảnh báo khi người dùng tới gần trong [dynamicRadiusMeters]
     *   (và luôn ưu tiên giữ tín hiệu SOS khẩn cấp).
     */
    fun filterObstaclesForVisibility(
        allObstacles: List<ObstacleAlert>,
        mode: ObstacleVisibilityMode,
        referenceLocation: GeoPoint3D?,
        dynamicRadiusMeters: Double
    ): List<ObstacleAlert> {
        return when (mode) {
            ObstacleVisibilityMode.SHOW_ALL -> allObstacles
            ObstacleVisibilityMode.OFF -> allObstacles.filter { it.type == ObstacleType.SOS_ACCIDENT }
            ObstacleVisibilityMode.DYNAMIC_NEARBY -> {
                if (referenceLocation == null) {
                    allObstacles.filter { it.type == ObstacleType.SOS_ACCIDENT }
                } else {
                    allObstacles.filter { obs ->
                        obs.type == ObstacleType.SOS_ACCIDENT ||
                            distanceMeters(referenceLocation, obs.point) <= dynamicRadiusMeters
                    }
                }
            }
        }
    }

    /**
     * Tính toán vị trí hiện tại so với cung đường: quãng đường đã đi, quãng đường còn lại,
     * thời gian dự kiến (có bù hệ số leo dốc), lệch cung đường và chướng ngại vật sắp tới gần nhất.
     */
    fun computeRideProgress(
        currentLocation: GeoPoint3D,
        speedKmh: Float,
        track: TrailTrack?,
        allObstacles: List<ObstacleAlert>,
        upcomingAlertRadiusMeters: Double = 2_500.0
    ): RideProgressStats {
        val upcomingPair = allObstacles
            .map { obs -> obs to distanceMeters(currentLocation, obs.point) }
            .filter { (obs, dist) ->
                obs.type == ObstacleType.SOS_ACCIDENT || dist <= upcomingAlertRadiusMeters
            }
            .minByOrNull { it.second }

        if (track == null || track.points.size < 2) {
            return RideProgressStats(
                currentLocation = currentLocation,
                currentSpeedKmh = speedKmh,
                currentAltitudeMeters = currentLocation.altitudeMeters,
                nearestUpcomingObstacle = upcomingPair?.first,
                distanceToUpcomingObstacleMeters = upcomingPair?.second
            )
        }

        // Tìm điểm trên track gần người dùng nhất và cộng dồn quãng đường
        var nearestIndex = 0
        var minDistanceToTrack = Double.MAX_VALUE
        val cumulativeAtPoint = DoubleArray(track.points.size)
        for (i in track.points.indices) {
            if (i > 0) {
                cumulativeAtPoint[i] = cumulativeAtPoint[i - 1] + distanceMeters(track.points[i - 1], track.points[i])
            }
            val d = distanceMeters(currentLocation, track.points[i])
            if (d < minDistanceToTrack) {
                minDistanceToTrack = d
                nearestIndex = i
            }
        }

        val traveled = cumulativeAtPoint[nearestIndex]
        val remaining = max(0.0, track.totalDistanceMeters - traveled)

        // Tính tổng cao độ leo thêm ở phần đường còn lại để ước lượng ETA sát thực tế đèo dốc
        var remainingAscent = 0.0
        for (i in max(1, nearestIndex + 1) until track.points.size) {
            val diff = track.points[i].altitudeMeters - track.points[i - 1].altitudeMeters
            if (diff > 0) remainingAscent += diff
        }

        val effectiveSpeedKmh = if (speedKmh >= 5f) speedKmh.toDouble() else 30.0
        val baseMinutes = (remaining / 1000.0) / effectiveSpeedKmh * 60.0
        val climbPenaltyMinutes = (remainingAscent / 300.0) * 4.0 // Cộng thêm ~4 phút cho mỗi 300m leo đèo gắt
        val etaMinutes = max(0, (baseMinutes + climbPenaltyMinutes).roundToInt())

        // Nếu GPS thiết bị không trả về altitude chuẩn (== 0.0), nội suy từ điểm track gần nhất
        val displayAltitude = if (kotlin.math.abs(currentLocation.altitudeMeters) > 0.5) {
            currentLocation.altitudeMeters
        } else {
            track.points[nearestIndex].altitudeMeters
        }

        return RideProgressStats(
            currentLocation = currentLocation,
            currentSpeedKmh = speedKmh,
            currentAltitudeMeters = displayAltitude,
            traveledDistanceMeters = traveled,
            remainingDistanceMeters = remaining,
            estimatedMinutesRemaining = etaMinutes,
            offRouteDistanceMeters = minDistanceToTrack,
            isOffRoute = minDistanceToTrack > 100.0,
            nearestUpcomingObstacle = upcomingPair?.first,
            distanceToUpcomingObstacleMeters = upcomingPair?.second
        )
    }

    fun formatDistance(meters: Double): String {
        return if (meters >= 1000.0) {
            String.format("%.2f km", meters / 1000.0)
        } else {
            "${meters.roundToInt()} m"
        }
    }

    fun formatShortRadius(meters: Int): String {
        return when {
            meters >= 1000 && meters % 1000 == 0 -> "${meters / 1000}km"
            meters >= 1000 -> String.format("%.1fkm", meters / 1000.0)
            else -> "${meters}m"
        }
    }
}
