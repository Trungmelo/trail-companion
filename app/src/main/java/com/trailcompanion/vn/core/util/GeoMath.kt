package com.trailcompanion.vn.core.util

import com.trailcompanion.vn.core.model.ColoredTrackSegment
import com.trailcompanion.vn.core.model.ElevationBand
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.ObstacleAlert
import com.trailcompanion.vn.core.model.ObstacleSource
import com.trailcompanion.vn.core.model.ObstacleType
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
     * Tự động dự đoán các chướng ngại vật có thể có trên đường từ hình học lộ trình
     * (khúc cua tay áo, dốc đứng > 10%) và từ các Waypoint cảnh báo trong file GPX/KML/KMZ.
     */
    fun predictRouteHazards(
        points: List<GeoPoint3D>,
        waypoints: List<TrailWaypoint>
    ): List<ObstacleAlert> {
        val hazards = mutableListOf<ObstacleAlert>()
        var cumulativeDist = 0.0
        var lastSharpTurnDist = -500.0
        var lastSteepSlopeDist = -800.0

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
     * Tính toán vị trí hiện tại so với cung đường: quãng đường đã đi, quãng đường còn lại,
     * thời gian dự kiến (có bù hệ số leo dốc), lệch cung đường và chướng ngại vật sắp tới gần nhất.
     */
    fun computeRideProgress(
        currentLocation: GeoPoint3D,
        speedKmh: Float,
        track: TrailTrack?,
        allObstacles: List<ObstacleAlert>
    ): RideProgressStats {
        val upcomingPair = allObstacles
            .map { obs -> obs to distanceMeters(currentLocation, obs.point) }
            .filter { (_, dist) -> dist <= 2_500.0 } // Cảnh báo trong bán kính 2.5 km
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
}
