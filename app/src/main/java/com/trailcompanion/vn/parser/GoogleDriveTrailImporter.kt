package com.trailcompanion.vn.parser

import com.trailcompanion.vn.core.model.DynamicTrailMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import kotlin.math.min

/**
 * Hỗ trợ tải & convert trực tiếp file bản đồ GPX / KML / KMZ sang DynamicTrailMap từ:
 * - Link chia sẻ Google Drive (drive.google.com/file/d/<ID>/view, open?id=<ID>, uc?id=<ID>, drive.usercontent.google.com)
 * - Mã File ID của Google Drive
 * - Đường dẫn HTTPS trực tiếp tới file .gpx / .kml / .kmz
 */
object GoogleDriveTrailImporter {

    private const val MAX_DOWNLOAD_BYTES = 20 * 1024 * 1024 // Giới hạn 20MB an toàn bộ nhớ
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 20_000

    private val DRIVE_FILE_D_REGEX = Regex("drive\\.google\\.com/file/d/([a-zA-Z0-9_-]{10,})")
    private val DRIVE_QUERY_ID_REGEX = Regex("[?&]id=([a-zA-Z0-9_-]{10,})")
    private val RAW_DRIVE_ID_REGEX = Regex("^[a-zA-Z0-9_-]{20,}$")
    private val CONTENT_DISPOSITION_FILENAME_REGEX =
        Regex("filename\\*?=(?:UTF-8''|\"?)([^\";\\r\\n]+)", RegexOption.IGNORE_CASE)

    /**
     * Trích xuất Google Drive File ID từ các dạng link chia sẻ phổ biến hoặc ID thuần.
     */
    fun extractGoogleDriveFileId(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null

        DRIVE_FILE_D_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }

        if (trimmed.contains("drive.google.com", ignoreCase = true) ||
            trimmed.contains("drive.usercontent.google.com", ignoreCase = true)
        ) {
            DRIVE_QUERY_ID_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
        }

        if (RAW_DRIVE_ID_REGEX.matches(trimmed)) {
            return trimmed
        }
        return null
    }

    /**
     * Trả về danh sách URL tải trực tiếp theo thứ tự ưu tiên.
     */
    fun buildDownloadCandidateUrls(rawInput: String): List<String> {
        val trimmed = rawInput.trim()
        val fileId = extractGoogleDriveFileId(trimmed)
        if (fileId != null) {
            return listOf(
                "https://drive.usercontent.google.com/download?id=$fileId&export=download&confirm=t",
                "https://drive.google.com/uc?export=download&id=$fileId&confirm=t"
            )
        }
        if (trimmed.startsWith("https://", ignoreCase = true)) {
            return listOf(trimmed)
        }
        return emptyList()
    }

    suspend fun downloadAndConvertToDynamicMap(rawInput: String): Result<DynamicTrailMap> = withContext(Dispatchers.IO) {
        runCatching {
            val candidates = buildDownloadCandidateUrls(rawInput)
            if (candidates.isEmpty()) {
                error("Đường dẫn không hợp lệ. Hãy dán link Google Drive hoặc link HTTPS (.gpx / .kml / .kmz).")
            }

            var lastError: Throwable? = null
            for (urlString in candidates) {
                val attempt = runCatching { fetchBytesAndFileName(urlString) }
                if (attempt.isSuccess) {
                    val (bytes, fileName) = attempt.getOrThrow()
                    if (isGoogleHtmlInterstitialOrLogin(bytes)) {
                        lastError = IllegalStateException(
                            "Không tải được tệp từ Google Drive. Hãy chắc chắn file đã bật chia sẻ 'Bất kỳ ai có đường liên kết đều xem được'."
                        )
                        continue
                    }
                    return@runCatching TrailFileParser.parseToDynamicMapFromStream(
                        ByteArrayInputStream(bytes),
                        fileName
                    )
                } else {
                    lastError = attempt.exceptionOrNull()
                }
            }

            throw lastError ?: IllegalStateException("Không thể tải tệp bản đồ từ đường dẫn đã nhập.")
        }
    }

    private fun fetchBytesAndFileName(urlString: String): Pair<ByteArray, String> {
        var currentUrl = urlString
        var redirects = 0
        while (redirects < 6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", "TrailCompanionVN/1.0 (Android)")
            }

            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) error("Chuyển hướng Google Drive thiếu địa chỉ đích.")
                currentUrl = URL(URL(currentUrl), location).toString()
                redirects++
                continue
            }

            if (code !in 200..299) {
                conn.disconnect()
                error("Máy chủ trả về mã lỗi HTTP $code.")
            }

            val disposition = conn.getHeaderField("Content-Disposition")
            val resolvedName = extractFileName(disposition, currentUrl)
            val bytes = conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                var count: Int
                while (input.read(buffer).also { count = it } != -1) {
                    total += count
                    if (total > MAX_DOWNLOAD_BYTES) {
                        error("Tệp vượt quá giới hạn tải an toàn 20MB.")
                    }
                    out.write(buffer, 0, count)
                }
                out.toByteArray()
            }
            conn.disconnect()
            if (bytes.isEmpty()) error("Tệp tải về bị rỗng.")
            return bytes to resolvedName
        }
        error("Quá nhiều lượt chuyển hướng khi tải tệp từ Google Drive.")
    }

    private fun extractFileName(contentDisposition: String?, urlString: String): String {
        if (!contentDisposition.isNullOrBlank()) {
            val match = CONTENT_DISPOSITION_FILENAME_REGEX.find(contentDisposition)
            val rawName = match?.groupValues?.getOrNull(1)?.trim()?.trim('"')
            if (!rawName.isNullOrBlank()) {
                return runCatching { URLDecoder.decode(rawName, "UTF-8") }.getOrDefault(rawName)
            }
        }
        val pathSegment = runCatching { URL(urlString).path.substringAfterLast('/') }.getOrDefault("")
        return if (pathSegment.contains('.')) pathSegment else "google_drive_route.gpx"
    }

    private fun isGoogleHtmlInterstitialOrLogin(bytes: ByteArray): Boolean {
        // File KMZ bắt đầu bằng PK\x03\x04 thì không phải HTML
        if (bytes.size >= 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
            return false
        }
        val preview = String(bytes, 0, min(bytes.size, 600), Charsets.UTF_8).trim().lowercase()
        val looksHtml = preview.startsWith("<!doctype html") ||
            preview.startsWith("<html") ||
            ("<html" in preview && "<gpx" !in preview && "<kml" !in preview)
        return looksHtml
    }
}
