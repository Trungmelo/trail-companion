package com.trailcompanion.vn.sync

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Mã hóa đầu-cuối chuẩn AES-256-GCM cho toàn bộ bản tin tọa độ, cảnh báo chướng ngại vật & SOS.
 * - Khóa 256-bit được dẫn xuất bằng PBKDF2-HMAC-SHA256 từ (Mã phòng + Mã PIN tùy chọn).
 * - Topic trên MQTT Broker cũng được băm SHA-256 để không lộ tên Mã phòng dạng rõ.
 */
object AesGcmCrypto {
    private const val PBKDF2_ITERATIONS = 32_768
    private const val KEY_LENGTH_BITS = 256
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private val secureRandom = SecureRandom()

    fun normalizeRoomCode(raw: String): String =
        raw.trim().uppercase().replace(Regex("[^A-Z0-9-]"), "")

    fun generateRandomRoomCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" // Bỏ O/0, I/1 để dễ đọc cho nhau khi đi xe
        val part = (1..6).map { alphabet[secureRandom.nextInt(alphabet.length)] }.joinToString("")
        return "VN-$part"
    }

    /**
     * Băm mã phòng thành chuỗi ẩn danh 20 ký tự hex để dùng làm đường dẫn MQTT topic.
     */
    fun deriveAnonymousTopicHash(roomCode: String): String {
        val normalized = normalizeRoomCode(roomCode)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("trailcompanion-topic::$normalized".toByteArray(Charsets.UTF_8))
        return digest.take(10).joinToString("") { "%02x".format(it) }
    }

    fun deriveRoomSecretKey(roomCode: String, roomPin: String = ""): SecretKey {
        val normalizedCode = normalizeRoomCode(roomCode)
        val cleanPin = roomPin.trim()
        val salt = MessageDigest.getInstance("SHA-256")
            .digest("trailcompanion-salt::$normalizedCode".toByteArray(Charsets.UTF_8))
            .copyOf(16)

        val passphrase = "$normalizedCode::$cleanPin".toCharArray()
        val spec = PBEKeySpec(passphrase, salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val rawKey = factory.generateSecret(spec).encoded
        return SecretKeySpec(rawKey, "AES")
    }

    fun encrypt(plainText: String, secretKey: SecretKey): String {
        val iv = ByteArray(GCM_IV_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))

        val combined = ByteArray(iv.size + cipherBytes.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
        return Base64.getEncoder().encodeToString(combined)
    }

    fun decrypt(encodedPayload: String, secretKey: SecretKey): Result<String> = runCatching {
        val combined = Base64.getDecoder().decode(encodedPayload.trim())
        require(combined.size > GCM_IV_BYTES) { "Gói tin mã hóa không hợp lệ." }
        val iv = combined.copyOfRange(0, GCM_IV_BYTES)
        val cipherBytes = combined.copyOfRange(GCM_IV_BYTES, combined.size)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plainBytes = cipher.doFinal(cipherBytes)
        String(plainBytes, Charsets.UTF_8)
    }
}
