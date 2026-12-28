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
}
