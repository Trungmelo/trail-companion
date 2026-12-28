package com.trailcompanion.vn

import com.trailcompanion.vn.core.model.ElevationBand
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.ObstacleType
import com.trailcompanion.vn.core.util.GeoMath
import com.trailcompanion.vn.sync.AesGcmCrypto
import org.junit.Assert.assertEquals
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
}
