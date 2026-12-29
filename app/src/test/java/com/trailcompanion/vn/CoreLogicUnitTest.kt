package com.trailcompanion.vn

import com.trailcompanion.vn.core.model.ElevationBand
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.ObstacleAlert
import com.trailcompanion.vn.core.model.ObstacleSource
import com.trailcompanion.vn.core.model.ObstacleType
import com.trailcompanion.vn.core.model.ObstacleVisibilityMode
import com.trailcompanion.vn.core.util.GeoMath
import com.trailcompanion.vn.sync.AesGcmCrypto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLogicUnitTest {

    @Test
    fun aes256Gcm_encryptAndDecryptWithMatchingRoomCode_succeeds() {
        val keyA = AesGcmCrypto.deriveRoomSecretKey("vn-8k4p", "2468")
        val keyB = AesGcmCrypto.deriveRoomSecretKey("VN-8K4P", "2468")
        val wrongKey = AesGcmCrypto.deriveRoomSecretKey("VN-8K4P", "9999")

        val secretPayload = """{"lat":11.9182,"lon":108.4446,"alt":1410.0}"""
        val cipherText = AesGcmCrypto.encrypt(secretPayload, keyA)

        val decrypted = AesGcmCrypto.decrypt(cipherText, keyB)
        assertTrue(decrypted.isSuccess)
        assertEquals(secretPayload, decrypted.getOrNull())

        // Sai PIN hoặc sai Mã phòng bắt buộc giải mã thất bại (GCM Auth Tag)
        val tampered = AesGcmCrypto.decrypt(cipherText, wrongKey)
        assertTrue(tampered.isFailure)
    }

    @Test
    fun geoMath_elevationBandsAndHazardPrediction_detectsSteepClimbAndSharpTurn() {
        val p1 = GeoPoint3D(11.8810, 108.4290, 250.0)
        val p2 = GeoPoint3D(11.8840, 108.4310, 520.0) // Leo dốc gắt > 10%
        val p3 = GeoPoint3D(11.8835, 108.4285, 1520.0) // Ngoặt cua gắt > 90 độ & đỉnh cao > 1400m

        val segments = GeoMath.buildElevationColoredSegments(listOf(p1, p2, p3))
        assertTrue(segments.isNotEmpty())
        assertEquals(
            ElevationBand.PEAK_EXTREME,
            ElevationBand.fromAltitudeAndSlope(1520.0, 4.0)
        )

        val hazards = GeoMath.predictRouteHazards(listOf(p1, p2, p3), emptyList())
        assertTrue(hazards.any { it.type == ObstacleType.STEEP_SLOPE })
        assertTrue(hazards.any { it.type == ObstacleType.SHARP_TURN })
    }

    @Test
    fun geoMath_filterObstaclesForVisibility_supportsOffShowAllAndDynamicNearby() {
        val userLocation = GeoPoint3D(11.9000, 108.4400, 1100.0)
        val nearbyTurn = ObstacleAlert(
            id = "near-1",
            type = ObstacleType.SHARP_TURN,
            title = "Cua gắt gần",
            description = "Cách ~330m",
            point = GeoPoint3D(11.9030, 108.4400, 1120.0),
            reportedBy = "Auto",
            source = ObstacleSource.AUTO_PREDICTED_FROM_MAP
        )
        val farSlope = ObstacleAlert(
            id = "far-1",
            type = ObstacleType.STEEP_SLOPE,
            title = "Dốc xa",
            description = "Cách ~3.3km",
            point = GeoPoint3D(11.9300, 108.4400, 1300.0),
            reportedBy = "Auto",
            source = ObstacleSource.AUTO_PREDICTED_FROM_MAP
        )
        val remoteSos = ObstacleAlert(
            id = "sos-1",
            type = ObstacleType.SOS_ACCIDENT,
            title = "SOS đồng đội",
            description = "Cấp cứu",
            point = GeoPoint3D(11.9500, 108.4400, 1400.0),
            reportedBy = "Bạn A",
            source = ObstacleSource.TEAMMATE_REPORTED
        )
        val all = listOf(nearbyTurn, farSlope, remoteSos)

        // 1. SHOW_ALL giữ nguyên tất cả
        val showAll = GeoMath.filterObstaclesForVisibility(
            allObstacles = all,
            mode = ObstacleVisibilityMode.SHOW_ALL,
            referenceLocation = userLocation,
            dynamicRadiusMeters = 1_000.0
        )
        assertEquals(3, showAll.size)

        // 2. DYNAMIC_NEARBY trong bán kính 1km chỉ giữ cảnh báo gần + SOS khẩn cấp
        val dynamic1km = GeoMath.filterObstaclesForVisibility(
            allObstacles = all,
            mode = ObstacleVisibilityMode.DYNAMIC_NEARBY,
            referenceLocation = userLocation,
            dynamicRadiusMeters = 1_000.0
        )
        assertEquals(listOf("near-1", "sos-1"), dynamic1km.map { it.id })

        // 3. Thu hẹp bán kính xuống 200m thì ẩn cả near-1 (~330m), chỉ còn SOS
        val dynamic200m = GeoMath.filterObstaclesForVisibility(
            allObstacles = all,
            mode = ObstacleVisibilityMode.DYNAMIC_NEARBY,
            referenceLocation = userLocation,
            dynamicRadiusMeters = 200.0
        )
        assertEquals(listOf("sos-1"), dynamic200m.map { it.id })

        // 4. OFF ẩn toàn bộ cảnh báo thường, vẫn giữ SOS khẩn cấp
        val off = GeoMath.filterObstaclesForVisibility(
            allObstacles = all,
            mode = ObstacleVisibilityMode.OFF,
            referenceLocation = userLocation,
            dynamicRadiusMeters = 1_000.0
        )
        assertEquals(listOf("sos-1"), off.map { it.id })

        // 5. Khi không có SOS và chế độ OFF, computeRideProgress không hiện băng cảnh báo sắp tới
        val offNoSos = GeoMath.filterObstaclesForVisibility(
            allObstacles = listOf(nearbyTurn, farSlope),
            mode = ObstacleVisibilityMode.OFF,
            referenceLocation = userLocation,
            dynamicRadiusMeters = 1_000.0
        )
        val progress = GeoMath.computeRideProgress(
            currentLocation = userLocation,
            speedKmh = 35f,
            track = null,
            allObstacles = offNoSos,
            upcomingAlertRadiusMeters = 1_000.0
        )
        assertNull(progress.nearestUpcomingObstacle)
    }

    @Test
    fun googleDriveTrailImporter_extractsFileIdAndBuildsDirectUrls() {
        val shareUrl = "https://drive.google.com/file/d/1AbCdEfGhIjKlMnOpQrStUvWxYz123456/view?usp=sharing"
        val openUrl = "https://drive.google.com/open?id=1AbCdEfGhIjKlMnOpQrStUvWxYz123456"
        val directHttps = "https://example.com/routes/deo-prenn.gpx"

        assertEquals(
            "1AbCdEfGhIjKlMnOpQrStUvWxYz123456",
            com.trailcompanion.vn.parser.GoogleDriveTrailImporter.extractGoogleDriveFileId(shareUrl)
        )
        assertEquals(
            "1AbCdEfGhIjKlMnOpQrStUvWxYz123456",
            com.trailcompanion.vn.parser.GoogleDriveTrailImporter.extractGoogleDriveFileId(openUrl)
        )
        assertNull(
            com.trailcompanion.vn.parser.GoogleDriveTrailImporter.extractGoogleDriveFileId(directHttps)
        )

        val driveCandidates = com.trailcompanion.vn.parser.GoogleDriveTrailImporter.buildDownloadCandidateUrls(shareUrl)
        assertEquals(2, driveCandidates.size)
        assertTrue(driveCandidates.first().contains("1AbCdEfGhIjKlMnOpQrStUvWxYz123456"))

        val directCandidates = com.trailcompanion.vn.parser.GoogleDriveTrailImporter.buildDownloadCandidateUrls(directHttps)
        assertEquals(listOf(directHttps), directCandidates)
    }

    @Test
    fun placeSearchAndRoutingService_parsesCoordinatesNominatimOsrmAndMultiStopOrder() {
        // 1. Parse tọa độ trực tiếp
        val coordPlace = com.trailcompanion.vn.routing.PlaceSearchAndRoutingService
            .parseRawCoordinateQuery("11.9404, 108.4583")
        assertTrue(coordPlace != null)
        assertEquals(11.9404, coordPlace!!.point.latitude, 0.0001)
        assertEquals(108.4583, coordPlace.point.longitude, 0.0001)

        // 2. Parse Nominatim JSON
        val nominatimJson = """
            [
              {
                "place_id": "1001",
                "lat": "11.94042",
                "lon": "108.45831",
                "name": "Hồ Xuân Hương",
                "display_name": "Hồ Xuân Hương, Đà Lạt, Lâm Đồng, Việt Nam"
              }
            ]
        """.trimIndent()
        val places = com.trailcompanion.vn.routing.PlaceSearchAndRoutingService
            .parseNominatimSearchJson(nominatimJson)
        assertEquals(1, places.size)
        assertEquals("Hồ Xuân Hương", places.first().name)

        // 3. Parse OSRM GeoJSON & nội suy cao độ
        val osrmJson = """
            {
              "routes": [
                {
                  "geometry": {
                    "type": "LineString",
                    "coordinates": [
                      [108.4300, 11.8800],
                      [108.4400, 11.9100],
                      [108.4500, 11.9400]
                    ]
                  }
                }
              ]
            }
        """.trimIndent()
        val routePts = com.trailcompanion.vn.routing.PlaceSearchAndRoutingService
            .parseOsrmRouteGeoJson(osrmJson)
        assertEquals(3, routePts.size)
        val enriched = com.trailcompanion.vn.routing.PlaceSearchAndRoutingService
            .interpolateElevations(routePts, listOf(0, 2), doubleArrayOf(900.0, 1500.0))
        assertEquals(1200.0, enriched[1].altitudeMeters, 0.01)

        // 4. Thứ tự điểm đầu -> các điểm ở giữa -> điểm cuối
        val plannerState = com.trailcompanion.vn.core.model.RoutePlannerState(
            start = com.trailcompanion.vn.core.model.RouteStop("s", "Điểm A", point = routePts[0]),
            intermediates = listOf(
                com.trailcompanion.vn.core.model.RouteStop("m1", "Điểm giữa 1", point = routePts[1])
            ),
            destination = com.trailcompanion.vn.core.model.RouteStop("d", "Điểm B", point = routePts[2])
        )
        assertEquals(listOf("Điểm A", "Điểm giữa 1", "Điểm B"), plannerState.allOrderedStops.map { it.name })
    }

    @Test
    fun geoMath_sanitizeSegment_breaksArtificialLoopAndPreservesMultiSegmentDistance() {
        // Đoạn đường đi thẳng ~1.1km theo hướng Bắc rồi có 1 điểm cuối bị nối ngược thẳng về điểm đầu (loop giả)
        val rawWithFakeLoop = listOf(
            GeoPoint3D(11.9000, 108.4400, 1000.0),
            GeoPoint3D(11.9025, 108.4400, 1020.0),
            GeoPoint3D(11.9050, 108.4400, 1040.0),
            GeoPoint3D(11.9075, 108.4400, 1060.0),
            GeoPoint3D(11.9100, 108.4400, 1080.0),
            GeoPoint3D(11.9000, 108.4400, 1000.0) // Đóng vòng giả nhảy thẳng 1.1km về điểm đầu!
        )

        val cleaned = GeoMath.sanitizeAndOptimizeSegment(rawWithFakeLoop)
        assertEquals(5, cleaned.size)
        assertEquals(11.9100, cleaned.last().latitude, 0.0001)

        // Multi-segment không nối khoảng cách chim bay giữa đoạn 1 và đoạn 2 (cách nhau > 5km)
        val seg1 = listOf(
            GeoPoint3D(11.9000, 108.4400, 1000.0),
            GeoPoint3D(11.9010, 108.4400, 1010.0) // ~111m
        )
        val seg2 = listOf(
            GeoPoint3D(11.9500, 108.4400, 1200.0),
            GeoPoint3D(11.9510, 108.4400, 1210.0) // ~111m
        )
        val track = com.trailcompanion.vn.parser.TrailFileParser.buildTrailTrackFromSegments(
            name = "MultiSeg",
            description = "",
            format = com.trailcompanion.vn.core.model.TrailFormat.KMZ,
            segments = listOf(seg1, seg2),
            waypoints = emptyList()
        )
        assertEquals(2, track.segments.size)
        // Tổng quãng đường chỉ khoảng ~222m (không cộng đoạn nhảy 5.5km giữa 2 segment!)
        assertTrue(track.totalDistanceMeters in 200.0..260.0)
        // Snapshot round-trip giữ nguyên các route và segment độc lập
        val map = com.trailcompanion.vn.core.model.DynamicTrailMap(
            id = "map-1",
            title = "Cung Đà Lạt",
            sourceFormat = com.trailcompanion.vn.core.model.TrailFormat.KMZ,
            routes = listOf(track),
            ignoredPolygonCount = 2
        )
        val restored = com.trailcompanion.vn.parser.TrailFileParser.fromSnapshot(
            com.trailcompanion.vn.parser.TrailFileParser.toSnapshot(map)
        )
        assertEquals("Cung Đà Lạt", restored.title)
        assertEquals(1, restored.routes.size)
        assertEquals(2, restored.routes.first().segments.size)
        assertEquals(2, restored.ignoredPolygonCount)
    }

    @Test
    fun gyroCrashDetector_4StageFilter_blocksFalsePositivesAndDetectsRealRideImpact() {
        // 1. Đứng yên ở nhà / đặt máy xuống bàn (tốc độ GPS < 12 km/h) -> KHÔNG báo giả
        val stationaryDrop = com.trailcompanion.vn.safety.GyroCrashDetector.evaluateImpactCandidate(
            gForce = 8.0f,
            consecutiveHighGSamples = 3,
            hasRecentGyroTumble = true,
            msSinceUserTouch = 10_000L,
            recentPeakSpeedKmh = 2f,
            hasFreshGps = true
        )
        assertEquals(false, stationaryDrop)

        // 2. Vừa chạm màn hình (< 5 giây) -> KHÔNG báo giả
        val whileTouching = com.trailcompanion.vn.safety.GyroCrashDetector.evaluateImpactCandidate(
            gForce = 8.0f,
            consecutiveHighGSamples = 3,
            hasRecentGyroTumble = true,
            msSinceUserTouch = 2_000L,
            recentPeakSpeedKmh = 45f,
            hasFreshGps = true
        )
        assertEquals(false, whileTouching)

        // 3. Nhiễu cảm biến 1 mẫu duy nhất (1 frame) -> KHÔNG báo giả
        val singleFrameSpike = com.trailcompanion.vn.safety.GyroCrashDetector.evaluateImpactCandidate(
            gForce = 7.5f,
            consecutiveHighGSamples = 1,
            hasRecentGyroTumble = true,
            msSinceUserTouch = 10_000L,
            recentPeakSpeedKmh = 45f,
            hasFreshGps = true
        )
        assertEquals(false, singleFrameSpike)

        // 4. Sụp ổ gà nhẹ (4.5G < 6.5G) -> KHÔNG báo giả
        val mildPothole = com.trailcompanion.vn.safety.GyroCrashDetector.evaluateImpactCandidate(
            gForce = 4.5f,
            consecutiveHighGSamples = 2,
            hasRecentGyroTumble = true,
            msSinceUserTouch = 10_000L,
            recentPeakSpeedKmh = 40f,
            hasFreshGps = true
        )
        assertEquals(false, mildPothole)

        // 5. Té xe thật khi đang chạy 42 km/h (7.2G >= 6.5G, 2 mẫu liên tiếp, có xoay Gyro, không chạm máy) -> ĐÚNG
        val realCrash = com.trailcompanion.vn.safety.GyroCrashDetector.evaluateImpactCandidate(
            gForce = 7.2f,
            consecutiveHighGSamples = 2,
            hasRecentGyroTumble = true,
            msSinceUserTouch = 8_000L,
            recentPeakSpeedKmh = 42f,
            hasFreshGps = true
        )
        assertEquals(true, realCrash)

        // 6. Kiểm tra cấu hình HUD mặc định chứa đủ tất cả các ô widget
        val hud = com.trailcompanion.vn.core.model.MapHudConfig()
        com.trailcompanion.vn.core.model.HudWidgetId.entries.forEach { id ->
            val layout = hud.layoutOf(id)
            assertTrue(layout.scale in com.trailcompanion.vn.core.model.MapHudConfig.MIN_SCALE..com.trailcompanion.vn.core.model.MapHudConfig.MAX_SCALE)
        }
    }

    @Test
    fun geoMath_tripNavigationHeadingSmoothingLookAheadAndTurnHint_workCorrectly() {
        // 1. Làm mượt góc xoay qua mốc 355° -> 5° đi theo cung ngắn nhất (+10° chứ không quay ngược -350°)
        assertEquals(10f, GeoMath.shortestAngleDeltaDegrees(355f, 5f), 0.01f)
        assertEquals(-10f, GeoMath.shortestAngleDeltaDegrees(5f, 355f), 0.01f)
        val smoothed = GeoMath.smoothHeadingDegrees(355f, 5f, alpha = 0.5f)
        assertEquals(0f, GeoMath.shortestAngleDeltaDegrees(smoothed, 0f), 0.1f)

        // 2. Tính điểm look-ahead 100m về hướng Bắc (0°)
        val start = GeoPoint3D(11.9000, 108.4400, 1100.0)
        val aheadNorth = GeoMath.destinationPoint(start, bearingDegrees = 0.0, distanceMeters = 100.0)
        assertEquals(100.0, GeoMath.distanceMeters(start, aheadNorth), 1.5)
        assertTrue(aheadNorth.latitude > start.latitude)
        assertEquals(start.longitude, aheadNorth.longitude, 0.0001)

        // 3. Phân biệt góc rẽ phải (+) và rẽ trái (-)
        val mid = GeoPoint3D(11.9010, 108.4400, 1110.0)   // Đi hướng Bắc (~111m)
        val rightPt = GeoPoint3D(11.9010, 108.4410, 1110.0) // Rẽ phải sang Đông (~+90°)
        val leftPt = GeoPoint3D(11.9010, 108.4390, 1110.0)  // Rẽ trái sang Tây (~-90°)
        assertTrue(GeoMath.signedTurnAngleDegrees(start, mid, rightPt) in 80.0..100.0)
        assertTrue(GeoMath.signedTurnAngleDegrees(start, mid, leftPt) in -100.0..-80.0)

        // 4. ComputeTripNavigationHint phát hiện khúc rẽ phải sắp tới trên tuyến
        val trackRight = com.trailcompanion.vn.parser.TrailFileParser.buildTrailTrackFromSegments(
            name = "Đèo thử nghiệm",
            description = "",
            format = com.trailcompanion.vn.core.model.TrailFormat.GPX,
            segments = listOf(listOf(start, mid, rightPt)),
            waypoints = emptyList()
        )
        val progress = GeoMath.computeRideProgress(
            currentLocation = start,
            speedKmh = 36f,
            track = trackRight,
            allObstacles = emptyList()
        )
        val hint = progress.tripNavigationHint
        assertTrue(hint != null)
        assertEquals(com.trailcompanion.vn.core.model.ManeuverDirection.TURN_RIGHT, hint!!.direction)
        assertTrue(hint.distanceToManeuverMeters in 95.0..130.0)
        assertTrue(hint.routeForwardBearingDegrees != null)
        assertEquals(0f, GeoMath.shortestAngleDeltaDegrees(hint.routeForwardBearingDegrees!!, 0f), 3f)
    }

    @Test
    fun testReportFixes_offRouteDistanceFormatAndDeduplicationAndStraightLineFlag() {
        // BUG-015: Định dạng km cho khoảng cách lớn
        assertEquals("212 km", GeoMath.formatDistance(211_912.0))
        assertEquals("13.2 km", GeoMath.formatDistance(13_210.0))
        assertEquals("1.56 km", GeoMath.formatDistance(1_560.0))
        assertEquals("865 m", GeoMath.formatDistance(865.0))

        // BUG-007: Khi đứng cách tuyến ~11km, quãng đường còn lại phải tính cả đoạn quay về tuyến (không còn "Còn 205m (0p)")
        val routeA = GeoPoint3D(11.9000, 108.4400, 1100.0)
        val routeB = GeoPoint3D(11.9080, 108.4400, 1120.0) // ~890m
        val shortTrack = com.trailcompanion.vn.parser.TrailFileParser.buildTrailTrack(
            name = "Short route",
            description = "",
            format = com.trailcompanion.vn.core.model.TrailFormat.ROUTE,
            points = listOf(routeA, routeB),
            waypoints = emptyList()
        )
        val farAwayUser = GeoPoint3D(11.8000, 108.4400, 1000.0) // Cách tuyến ~11.1 km
        val progress = GeoMath.computeRideProgress(
            currentLocation = farAwayUser,
            speedKmh = 30f,
            track = shortTrack,
            allObstacles = emptyList()
        )
        assertTrue(progress.isOffRoute)
        assertTrue(progress.offRouteDistanceMeters > 10_000.0)
        assertTrue(progress.remainingDistanceMeters > 11_000.0)
        assertTrue(progress.estimatedMinutesRemaining >= 20)
        assertTrue(progress.offRouteBearingDegrees != null)

        // BUG-003: Đường chim bay giữ cờ isStraightLineFallback qua snapshot và không sinh cảnh báo cua/dốc giả
        val straightTrack = com.trailcompanion.vn.parser.TrailFileParser.buildTrailTrack(
            name = "Đường chim bay",
            description = "",
            format = com.trailcompanion.vn.core.model.TrailFormat.ROUTE,
            points = listOf(routeA, routeB),
            waypoints = emptyList(),
            isStraightLineFallback = true
        )
        assertTrue(straightTrack.isStraightLineFallback)
        assertTrue(straightTrack.predictedHazards.isEmpty())
        val map = com.trailcompanion.vn.core.model.DynamicTrailMap(
            id = "straight-1",
            title = "Đường chim bay",
            sourceFormat = com.trailcompanion.vn.core.model.TrailFormat.ROUTE,
            routes = listOf(straightTrack)
        )
        val restored = com.trailcompanion.vn.parser.TrailFileParser.fromSnapshot(
            com.trailcompanion.vn.parser.TrailFileParser.toSnapshot(map)
        )
        assertTrue(restored.routes.first().isStraightLineFallback)

        // BUG-011 / Minor: Khử trùng kết quả tìm kiếm Nominatim trùng tên & sát tọa độ
        val dupJson = """
            [
              {"place_id": "1", "lat": "11.9420", "lon": "108.4540", "name": "Ga Đà Lạt", "display_name": "Ga Đà Lạt, Lâm Đồng"},
              {"place_id": "2", "lat": "11.9421", "lon": "108.4541", "name": "Ga Đà Lạt", "display_name": "Ga Đà Lạt, Phường 10, Lâm Đồng"}
            ]
        """.trimIndent()
        val deduped = com.trailcompanion.vn.routing.PlaceSearchAndRoutingService.parseNominatimSearchJson(dupJson)
        assertEquals(1, deduped.size)

        // BUG-001: Bố cục HUD mặc định gọn thoáng (ẩn nút phụ vào Menu, giữ Ô Tốc độ góc dưới trái)
        val defaultHud = com.trailcompanion.vn.core.model.MapHudConfig()
        assertEquals(false, defaultHud.layoutOf(com.trailcompanion.vn.core.model.HudWidgetId.ROUTE_SELECTOR).visible)
        assertEquals(false, defaultHud.layoutOf(com.trailcompanion.vn.core.model.HudWidgetId.TILE_STYLE).visible)
        assertEquals(true, defaultHud.layoutOf(com.trailcompanion.vn.core.model.HudWidgetId.SPEEDOMETER).visible)
        assertTrue(defaultHud.layoutOf(com.trailcompanion.vn.core.model.HudWidgetId.SPEEDOMETER).offsetYFraction >= 0.70f)
    }

    @Test
    fun roadSpeedLimitService_infersVnMotorcycleLimitsAndTerrainSlowdown() {
        // 1. Quốc lộ đôi ngoài đô thị (maxspeed=80 cho ô tô -> tự kẹp trần 70 km/h cho xe máy theo TT 38/2024)
        val overpassHighway = """
            {"elements":[{"type":"way","tags":{"highway":"trunk","name":"Quốc lộ 1A","maxspeed":"80","oneway":"yes"}}]}
        """.trimIndent()
        val qlResult = com.trailcompanion.vn.routing.RoadSpeedLimitService.parseOverpassMotoSpeedLimit(overpassHighway)
        assertTrue(qlResult != null)
        assertEquals(70, qlResult!!.speedLimitKmh)

        // 2. Đường khu dân cư không gắn maxspeed -> tự suy luận 50 km/h
        val overpassUrban = """
            {"elements":[{"type":"way","tags":{"highway":"residential","name":"Đường Trần Phú"}}]}
        """.trimIndent()
        val urbanResult = com.trailcompanion.vn.routing.RoadSpeedLimitService.parseOverpassMotoSpeedLimit(overpassUrban)
        assertEquals(50, urbanResult!!.speedLimitKmh)

        // 3. Đường đèo dốc ("Đèo Prenn") -> tự hạ 40 km/h
        val overpassPass = """
            {"elements":[{"type":"way","tags":{"highway":"primary","name":"Đèo Prenn"}}]}
        """.trimIndent()
        val passResult = com.trailcompanion.vn.routing.RoadSpeedLimitService.parseOverpassMotoSpeedLimit(overpassPass)
        assertEquals(40, passResult!!.speedLimitKmh)

        // 4. Offline địa hình: sắp tới khúc cua gắt trong 180m -> tự hạ từ 60 xuống 40 km/h
        val sharpTurn = ObstacleAlert(
            id = "turn-1",
            type = ObstacleType.SHARP_TURN,
            title = "Khúc cua gắt (105°)",
            description = "",
            point = GeoPoint3D(11.90, 108.44, 1200.0),
            reportedBy = "Auto",
            source = ObstacleSource.AUTO_PREDICTED_FROM_MAP
        )
        val terrainOverride = com.trailcompanion.vn.routing.RoadSpeedLimitService.applyTerrainSafetyOverride(
            baseSpeedLimitKmh = 60,
            upcomingObstacle = sharpTurn,
            distanceToUpcomingMeters = 180.0
        )
        assertTrue(terrainOverride != null)
        assertEquals(40, terrainOverride!!.speedLimitKmh)
        assertTrue(terrainOverride.isTerrainSlowdown)
    }

    @Test
    fun testReport02Fixes_durationFormatAndVisibleScreenOfflineBounds() {
        // Smaller item: thời gian dài hiển thị theo giờ & phút thay vì "456 phút"
        assertEquals("7g 36p", GeoMath.formatDurationMinutes(456))
        assertEquals("7g36p", GeoMath.formatDurationMinutes(456, compact = true))
        assertEquals("2 giờ", GeoMath.formatDurationMinutes(120))
        assertEquals("45 phút", GeoMath.formatDurationMinutes(45))

        // BUG-005 & BUG-025: Tạo vùng tải bản đồ offline theo khung màn hình & độ chi tiết Z11–17
        val visible = com.trailcompanion.vn.core.model.MapVisibleBounds(
            minLat = 11.88,
            maxLat = 11.96,
            minLon = 108.40,
            maxLon = 108.48
        )
        val area = com.trailcompanion.vn.map.osmdroid.OfflineTileDownloader.boundsForVisibleScreen(
            visible = visible,
            detailLevel = com.trailcompanion.vn.core.model.OfflineDetailLevel.HIGH_DETAIL
        )
        assertEquals(17, area.maxZoom)
        assertTrue(com.trailcompanion.vn.map.osmdroid.OfflineTileDownloader.estimateTileCount(area, 1) > 0)
    }

    @Test
    fun dnTuningPacketParser_extractsFragmented53ByteFrameAndDecodesAllSensors() {
        val frame = ByteArray(53)
        frame[0] = 0xA1.toByte()
        frame[52] = 0x5E.toByte()

        frame[6] = 0x11
        frame[7] = 0x94.toByte()

        frame[1] = 128.toByte()
        frame[47] = 0x00

        frame[2] = 45
        frame[3] = 110

        frame[42] = 0x01
        frame[43] = 0x00

        frame[14] = 0x05
        frame[15] = 0xDC.toByte()

        val ignRaw = 967
        frame[28] = ((ignRaw shr 8) and 0xFF).toByte()
        frame[29] = (ignRaw and 0xFF).toByte()

        frame[46] = 0x00
        frame[50] = 0x01

        val stream = byteArrayOf(0x00, 0xFF.toByte(), 0x12) + frame + byteArrayOf(0xA1.toByte(), 0x01)
        val extracted = com.trailcompanion.vn.obd.DnTuningPacketParser.extractSensorFrames(stream)
        assertEquals(1, extracted.frames.size)
        assertEquals(2, extracted.remainingBuffer.size)

        val parsed = com.trailcompanion.vn.obd.DnTuningPacketParser.parseSensorFrame(extracted.frames.first())
        assertTrue(parsed != null)
        assertEquals(4500, parsed!!.rpm)
        assertEquals(2.5f, parsed.tpsVoltage, 0.02f)
        assertTrue(parsed.tpsPercent in 50..56)
        assertTrue(parsed.ectCelsius != null && parsed.ectCelsius!! > 60f)
        assertTrue(parsed.iatCelsius != null && parsed.iatCelsius!! in 10f..60f)
        assertEquals(13.8f, parsed.batteryVoltage, 0.1f)
        assertEquals(3.0f, parsed.injectionMs, 0.02f)
        assertEquals(20.0f, parsed.ignitionDeg, 0.2f)
        assertEquals(1, parsed.mapMode)
        assertEquals(1, parsed.flags)

        val pollMap1 = com.trailcompanion.vn.obd.DnTuningPacketParser.buildReadOnlyPollCommand(1)
        assertEquals(listOf(0x69, 0x01, 0x95, 0x6A, 0x05), pollMap1.map { it.toInt() and 0xFF })
    }

    @Test
    fun vehicleAlertEvaluator_detectsOverheatLowChargingLowFuelAndLeanLoad() {
        val cfg = com.trailcompanion.vn.obd.VehicleMonitorConfig(
            ectWarningCelsius = 98,
            ectCriticalCelsius = 106,
            batteryLowVoltage = 12.0f,
            tankCapacityLiters = 5.0f,
            avgFuelLitersPer100Km = 2.5f,
            fuelLowWarningPercent = 20
        )

        val fuel = com.trailcompanion.vn.obd.VehicleAlertEvaluator.computeFuelEstimate(
            fuelTripKm = 185f,
            config = cfg
        )
        assertTrue(fuel.remainingPercent <= 10)
        assertTrue(fuel.remainingRangeKm <= 16)

        val telemetry = com.trailcompanion.vn.obd.ObdVehicleTelemetry(
            status = com.trailcompanion.vn.obd.ObdConnectionStatus.CONNECTED,
            engineRpm = 5200,
            coolantTempCelsius = 108,
            coolantTempExact = 108.2f,
            batteryVoltage = 11.6f,
            throttlePercent = 55,
            afrRatio = 15.6f,
            fuelTripKm = 185f,
            estimatedFuelRemainingPercent = fuel.remainingPercent,
            estimatedFuelRemainingLiters = fuel.remainingLiters,
            estimatedFuelRangeKm = fuel.remainingRangeKm
        )

        val alerts = com.trailcompanion.vn.obd.VehicleAlertEvaluator.evaluateAlerts(telemetry, cfg)
        val codes = alerts.map { it.code }.toSet()
        assertTrue("ECT_CRITICAL" in codes)
        assertTrue("BAT_LOW_RUNNING" in codes)
        assertTrue("FUEL_CRITICAL" in codes)
        assertTrue("AFR_LEAN_LOAD" in codes)
        assertEquals(com.trailcompanion.vn.obd.VehicleAlertSeverity.CRITICAL, alerts.first().severity)

        val crfCfg = com.trailcompanion.vn.obd.VehicleMonitorConfig(
            tankCapacityLiters = 11.7f,
            injectorFlowCcPerMin = 200f,
            injectorDeadTimeMs = 0.5f,
            cylinderCount = 1
        )
        assertEquals(
            0f,
            com.trailcompanion.vn.obd.VehicleAlertEvaluator.computeInstantFuelFlowLitersPerHour(5000, 0f, 13.8f, crfCfg),
            0.001f
        )
        assertEquals(
            2.40f,
            com.trailcompanion.vn.obd.VehicleAlertEvaluator.computeInstantFuelFlowLitersPerHour(6000, 4.5f, 13.8f, crfCfg),
            0.05f
        )
        val calibrated = com.trailcompanion.vn.obd.VehicleAlertEvaluator.computeCalibratedInjectorFlow(200f, 6.0f, 7.2f)
        assertEquals(240f, calibrated!!, 0.5f)

        val rapidHeatTelemetry = com.trailcompanion.vn.obd.ObdVehicleTelemetry(
            status = com.trailcompanion.vn.obd.ObdConnectionStatus.CONNECTED,
            coolantTempExact = 92f,
            ectRiseRateDegPer20s = 9.0f,
            estimatedFuelRemainingPercent = 80,
            estimatedFuelRangeKm = 200
        )
        val rapidAlerts = com.trailcompanion.vn.obd.VehicleAlertEvaluator.evaluateAlerts(rapidHeatTelemetry, crfCfg)
        assertTrue(rapidAlerts.any { it.code == "ECT_RAPID_RISE" })
    }

    @Test
    fun dynamicSpeedZoomController_enforcesHoldDurationsAndHysteresisBuffer40To50Kmh() {
        val controller = com.trailcompanion.vn.map.contract.DynamicSpeedZoomController()
        assertEquals(
            com.trailcompanion.vn.map.contract.NavigationCameraConfig.ZOOM_LEVEL_DEFAULT_TRACKING,
            controller.currentTargetZoom,
            0.001
        )

        // > 50 km/h mới được 2.5 giây -> chưa Zoom Out
        assertNull(controller.onSpeedSample(55f, nowMs = 1_000L))
        assertNull(controller.onSpeedSample(58f, nowMs = 3_500L))
        // Đủ 3 giây liên tục (> 50 km/h) -> tự động Zoom Out
        val zoomedOut = controller.onSpeedSample(60f, nowMs = 4_000L)
        assertEquals(
            com.trailcompanion.vn.map.contract.NavigationCameraConfig.ZOOM_LEVEL_HIGH_SPEED_OUT,
            zoomedOut!!,
            0.001
        )

        // Giảm vào vùng đệm 40..50 km/h trong 20 giây -> giữ nguyên mức zoom, không giật nhảy
        assertNull(controller.onSpeedSample(48f, nowMs = 5_000L))
        assertNull(controller.onSpeedSample(40f, nowMs = 15_000L))
        assertNull(controller.onSpeedSample(50f, nowMs = 25_000L))
        assertEquals(
            com.trailcompanion.vn.map.contract.NavigationCameraConfig.ZOOM_LEVEL_HIGH_SPEED_OUT,
            controller.currentTargetZoom,
            0.001
        )

        // < 40 km/h được 8 giây rồi vọt lên vùng đệm 45 km/h -> reset bộ đếm 10 giây
        assertNull(controller.onSpeedSample(35f, nowMs = 30_000L))
        assertNull(controller.onSpeedSample(32f, nowMs = 38_000L))
        assertNull(controller.onSpeedSample(45f, nowMs = 39_000L))
        // Bắt đầu đếm lại từ mốc 40_000L: sau 9 giây vẫn chưa Zoom In
        assertNull(controller.onSpeedSample(30f, nowMs = 40_000L))
        assertNull(controller.onSpeedSample(25f, nowMs = 49_000L))
        // Đủ 10 giây liên tục < 40 km/h -> tự động Zoom In
        val zoomedIn = controller.onSpeedSample(28f, nowMs = 50_000L)
        assertEquals(
            com.trailcompanion.vn.map.contract.NavigationCameraConfig.ZOOM_LEVEL_LOW_SPEED_IN,
            zoomedIn!!,
            0.001
        )
    }

    @Test
    fun autoReroutingService_ranksByStrictPriorityAndDetectsNarrowAlleyAndUTurn() {
        val straightPts = listOf(
            GeoPoint3D(10.7700, 106.7000),
            GeoPoint3D(10.7850, 106.7000)
        )

        // 1. Ưu tiên 1: Tuyến ngắn hơn rõ rệt thắng ngay
        val shortCandidate = com.trailcompanion.vn.routing.ScoredRouteCandidate(
            candidate = com.trailcompanion.vn.routing.OsrmRouteCandidate(straightPts, 1_500.0, 200.0, emptyList()),
            distanceMeters = 1_500.0,
            trafficCongestionIndex = 0.9,
            easeOfRidingScore = 60.0,
            consecutiveAlleyTurnsCount = 0,
            isSingleMotoWidth = false,
            hasForestOrOvergrownRoad = false,
            sharpTurnCount = 0
        )
        val longEasyCandidate = shortCandidate.copy(
            distanceMeters = 2_400.0,
            trafficCongestionIndex = 0.1,
            easeOfRidingScore = 115.0
        )
        val p1Winner = com.trailcompanion.vn.routing.AutoReroutingService.selectBestRouteByPriority(
            listOf(longEasyCandidate, shortCandidate)
        )
        assertEquals(1_500.0, p1Winner!!.distanceMeters, 0.1)

        // 2. Ưu tiên 2: Khoảng cách xấp xỉ bằng nhau -> tuyến ít traffic hơn thắng
        val heavyTraffic = shortCandidate.copy(distanceMeters = 2_000.0, trafficCongestionIndex = 0.95, easeOfRidingScore = 110.0)
        val lightTraffic = shortCandidate.copy(distanceMeters = 2_040.0, trafficCongestionIndex = 0.20, easeOfRidingScore = 85.0)
        val p2Winner = com.trailcompanion.vn.routing.AutoReroutingService.selectBestRouteByPriority(
            listOf(heavyTraffic, lightTraffic)
        )
        assertEquals(0.20, p2Winner!!.trafficCongestionIndex, 0.001)

        // 3. Ưu tiên 3: Khoảng cách & traffic ngang nhau -> tuyến rộng, dễ đi (tránh hẻm/rừng/cỏ) thắng
        val alleyForestSteps = listOf(
            com.trailcompanion.vn.routing.OsrmRouteStepInfo("Hẻm 12", "", 80.0, 15.0, "turn", "left"),
            com.trailcompanion.vn.routing.OsrmRouteStepInfo("Hẻm 12/4", "", 65.0, 14.0, "turn", "right"),
            com.trailcompanion.vn.routing.OsrmRouteStepInfo("Hẻm 12/8", "", 70.0, 15.0, "turn", "left")
        )
        val narrowOsmTags = listOf(
            com.trailcompanion.vn.routing.OsmRoadEnvironmentTag(
                highway = "service",
                widthMeters = 1.8,
                isNarrow = true,
                service = "alley",
                surface = "grass",
                landuseTag = "forest"
            )
        )
        val wideOsmTags = listOf(
            com.trailcompanion.vn.routing.OsmRoadEnvironmentTag(
                highway = "primary",
                widthMeters = 12.0,
                lanes = 4,
                surface = "asphalt"
            )
        )
        val rawCandidate = com.trailcompanion.vn.routing.OsrmRouteCandidate(straightPts, 2_000.0, 180.0, alleyForestSteps)
        val narrowScored = com.trailcompanion.vn.routing.AutoReroutingService.analyzeRouteCandidate(rawCandidate, narrowOsmTags, "Đích")
        val wideScored = com.trailcompanion.vn.routing.AutoReroutingService.analyzeRouteCandidate(
            rawCandidate.copy(steps = emptyList()),
            wideOsmTags,
            "Đích"
        )
        assertTrue(narrowScored.isSingleMotoWidth)
        assertTrue(narrowScored.consecutiveAlleyTurnsCount >= 3)
        assertTrue(narrowScored.hasForestOrOvergrownRoad)
        assertTrue(narrowScored.narrowRoadAlert != null)
        assertNull(wideScored.narrowRoadAlert)
        assertTrue(wideScored.easeOfRidingScore > narrowScored.easeOfRidingScore)

        val p3Winner = com.trailcompanion.vn.routing.AutoReroutingService.selectBestRouteByPriority(
            listOf(
                narrowScored.copy(trafficCongestionIndex = 0.30),
                wideScored.copy(trafficCongestionIndex = 0.30)
            )
        )
        assertEquals(wideScored.easeOfRidingScore, p3Winner!!.easeOfRidingScore, 0.01)

        // 4. Tìm điểm quay đầu dễ nhất ưu tiên vòng xuyến phía trước
        val overpassUTurn = """
            {
              "elements": [
                {
                  "type": "way",
                  "tags": {"junction": "roundabout", "name": "Vòng xoay Dân Chủ"},
                  "geometry": [{"lat": 10.7715, "lon": 106.7000}]
                }
              ]
            }
        """.trimIndent()
        val uTurnSpot = com.trailcompanion.vn.routing.AutoReroutingService.parseEasiestUTurnFromOverpass(
            jsonText = overpassUTurn,
            currentLocation = GeoPoint3D(10.7700, 106.7000),
            headingDegrees = 0f
        )
        assertTrue(uTurnSpot != null)
        assertTrue(uTurnSpot!!.labelVn.contains("Vòng xuyến"))
    }

    @Test
    fun navigationOffRoute40mAndDestinationAutoStop_workAccurately() {
        // Đoạn đường thẳng dài ~1.1km theo hướng Bắc
        val start = GeoPoint3D(10.7700, 106.7000)
        val end = GeoPoint3D(10.7800, 106.7000)
        val track = com.trailcompanion.vn.parser.TrailFileParser.buildTrailTrack(
            name = "Tuyến thẳng",
            description = "",
            format = com.trailcompanion.vn.core.model.TrailFormat.ROUTE,
            points = listOf(start, end),
            waypoints = emptyList()
        )

        // Đứng ngay giữa đoạn thẳng, lệch 15m -> KHÔNG báo lệch tuyến (kiểm tra đo vuông góc tới đoạn)
        val onRoadNearMid = GeoMath.destinationPoint(GeoPoint3D(10.7750, 106.7000), 90.0, 15.0)
        val onRoadProgress = GeoMath.computeRideProgress(onRoadNearMid, 35f, track, emptyList())
        assertEquals(false, onRoadProgress.isOffRoute)

        // Lệch khỏi tuyến 55m (> 40m) -> báo isOffRoute = true
        val offRoadPoint = GeoMath.destinationPoint(GeoPoint3D(10.7750, 106.7000), 90.0, 55.0)
        val offRoadProgress = GeoMath.computeRideProgress(offRoadPoint, 35f, track, emptyList())
        assertEquals(true, offRoadProgress.isOffRoute)
        assertTrue(offRoadProgress.offRouteDistanceMeters > 40.0)

        // Auto-Stop tại Điểm cuối: 2 mẫu liên tiếp trong bán kính 30m -> trả true
        val arrivalDetector = com.trailcompanion.vn.map.contract.DestinationArrivalDetector()
        arrivalDetector.reset(track, end)
        assertEquals(false, arrivalDetector.update(GeoPoint3D(10.7750, 106.7000), 550.0))
        val nearDest = GeoMath.destinationPoint(end, 180.0, 18.0)
        assertEquals(false, arrivalDetector.update(nearDest, 18.0)) // Mẫu 1 xác nhận
        assertEquals(true, arrivalDetector.update(nearDest, 18.0))  // Mẫu 2 -> Tự động tắt điều hướng!

        // Tuyến vòng tròn (Điểm đầu ≈ Điểm cuối): chưa đi xa > 80m thì KHÔNG tắt nhầm ngay lúc xuất phát
        val loopTrack = com.trailcompanion.vn.parser.TrailFileParser.buildTrailTrack(
            name = "Vòng lặp",
            description = "",
            format = com.trailcompanion.vn.core.model.TrailFormat.GPX,
            points = listOf(start, GeoPoint3D(10.7720, 106.7000), start),
            waypoints = emptyList()
        )
        arrivalDetector.reset(loopTrack, start)
        assertEquals(false, arrivalDetector.update(start, 20.0))
        assertEquals(false, arrivalDetector.update(start, 20.0))
        // Sau khi đi xa > 80m rồi quay về đích -> Auto-Stop kích hoạt
        assertEquals(false, arrivalDetector.update(GeoPoint3D(10.7720, 106.7000), 220.0))
        assertEquals(false, arrivalDetector.update(start, 10.0))
        assertEquals(true, arrivalDetector.update(start, 10.0))
    }

    @Test
    fun obdDiagnosticsAndElm327Parser_identifiesElm327CustomBinaryAndNoResponse() {
        // 1. Giải mã phản hồi ELM327 chuẩn (chip ID, điện áp, RPM, ECT, TPS)
        val elmRaw = "ELM327 v1.5\r\n13.8V\r\n41 0C 1F 40\r\n41 05 82\r\n41 11 80\r\n>"
        assertTrue(com.trailcompanion.vn.obd.Elm327PacketParser.looksLikeElm327Text(elmRaw))
        val parsedElm = com.trailcompanion.vn.obd.Elm327PacketParser.parseResponse(elmRaw)
        assertEquals("ELM327 v1.5", parsedElm.chipIdentity)
        assertEquals(13.8f, parsedElm.batteryVoltage!!, 0.05f)
        assertEquals(2000, parsedElm.rpm)          // (0x1F40 = 8000) / 4 = 2000 RPM
        assertEquals(90.0f, parsedElm.ectCelsius!!, 0.1f) // 0x82 (130) - 40 = 90°C
        assertEquals(50, parsedElm.tpsPercent)     // 128/255 ≈ 50%

        // 2. Chẩn đoán nhận 0 byte RX khi BLE đã nối -> báo rõ nguyên nhân khóa điện / handshake ECU độ
        val silentDiag = com.trailcompanion.vn.obd.ObdDiagnosticAnalyzer.analyzeSession(
            recentRxBytes = ByteArray(0),
            dnFramesDecoded = 0,
            elmFramesDecoded = 0,
            txSentCount = 6,
            txSuccessCount = 6,
            cccdWriteSucceeded = true,
            hasWriteChar = true,
            hasNotifyChar = true
        )
        assertEquals(com.trailcompanion.vn.obd.DetectedObdProtocol.UNKNOWN, silentDiag.detectedProtocol)
        assertTrue(silentDiag.verdictVn.contains("0 byte RX"))

        // 3. Chẩn đoán luồng nhị phân từ ECU độ khác định dạng DN Tuning 53-byte
        val customBinary = byteArrayOf(0xAA.toByte(), 0x55, 0x01, 0x10, 0x00, 0xF2.toByte(), 0x0D)
        val customDiag = com.trailcompanion.vn.obd.ObdDiagnosticAnalyzer.analyzeSession(
            recentRxBytes = customBinary,
            dnFramesDecoded = 0,
            elmFramesDecoded = 0,
            txSentCount = 4,
            txSuccessCount = 4,
            cccdWriteSucceeded = true,
            hasWriteChar = true,
            hasNotifyChar = true
        )
        assertEquals(com.trailcompanion.vn.obd.DetectedObdProtocol.CUSTOM_ECU_BINARY, customDiag.detectedProtocol)
        assertTrue(customDiag.verdictVn.contains("0xAA"))
    }
}
