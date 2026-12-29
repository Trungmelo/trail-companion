package com.trailcompanion.vn.obd

import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

enum class DetectedObdProtocol(val labelVn: String) {
    UNKNOWN("Chưa xác định"),
    DN_TUNING_BINARY("DN Tuning ECU (53-byte nhị phân)"),
    ELM327_ASCII("OBD-II chuẩn ELM327 (ASCII AT)"),
    CUSTOM_ECU_BINARY("ECU độ (Luồng nhị phân tùy biến)"),
    CUSTOM_ECU_ASCII("ECU độ (Luồng ASCII tùy biến)")
}

data class ObdGattCharSummary(
    val uuid: String,
    val propertiesText: String,
    val isSelectedWrite: Boolean = false,
    val isSelectedNotify: Boolean = false
)

data class ObdGattServiceSummary(
    val uuid: String,
    val knownLabel: String,
    val characteristics: List<ObdGattCharSummary>
)

data class ObdDiagnosticLogEntry(
    val timestampText: String,
    val tag: String, // "BLE", "TX", "RX", "PROBE", "WARN"
    val message: String,
    val hexBytes: String? = null,
    val asciiPreview: String? = null
)

data class ObdDiagnosticState(
    val isProbing: Boolean = false,
    val detectedProtocol: DetectedObdProtocol = DetectedObdProtocol.UNKNOWN,
    val selectedTransportProfile: String = "--",
    val negotiatedMtu: Int = 23,
    val notifyMode: String = "--",
    val cccdWriteStatus: String = "--",
    val txSentCount: Int = 0,
    val txSuccessCount: Int = 0,
    val txFailCount: Int = 0,
    val rxChunkCount: Int = 0,
    val rxTotalBytes: Int = 0,
    val validFramesCount: Int = 0,
    val elmChipIdentity: String? = null,
    val elmProtocolName: String? = null,
    val discoveredServices: List<ObdGattServiceSummary> = emptyList(),
    val lastRawHexPreview: String = "",
    val lastRawAsciiPreview: String = "",
    val diagnosisVerdictVn: String = "Kết nối cục OBD rồi bấm 'Tự dò loại OBD & Test lỗi' để kiểm tra giao thức và bắt log thô.",
    val diagnosisSuggestionsVn: List<String> = emptyList(),
    val logs: List<ObdDiagnosticLogEntry> = emptyList()
) {
    fun buildShareableReportText(deviceName: String, macAddress: String?): String = buildString {
        appendLine("=== TRAILCOMPANION OBD BLE DIAGNOSTIC REPORT ===")
        appendLine("Device: $deviceName (${macAddress ?: "N/A"})")
        appendLine("Detected Protocol: ${detectedProtocol.labelVn}")
        appendLine("Transport Profile: $selectedTransportProfile | MTU: $negotiatedMtu")
        appendLine("Notify Mode: $notifyMode | CCCD: $cccdWriteStatus")
        appendLine("TX: sent=$txSentCount ok=$txSuccessCount fail=$txFailCount")
        appendLine("RX: chunks=$rxChunkCount totalBytes=$rxTotalBytes validFrames=$validFramesCount")
        elmChipIdentity?.let { appendLine("ELM Chip: $it") }
        elmProtocolName?.let { appendLine("ELM Bus Protocol: $it") }
        appendLine("Verdict: $diagnosisVerdictVn")
        if (diagnosisSuggestionsVn.isNotEmpty()) {
            appendLine("Suggestions:")
            diagnosisSuggestionsVn.forEach { appendLine("  - $it") }
        }
        appendLine()
        appendLine("--- GATT SERVICES (${discoveredServices.size}) ---")
        discoveredServices.forEach { svc ->
            appendLine("Service: ${svc.uuid} (${svc.knownLabel})")
            svc.characteristics.forEach { ch ->
                val mark = buildString {
                    if (ch.isSelectedWrite) append(" [SELECTED_TX]")
                    if (ch.isSelectedNotify) append(" [SELECTED_RX]")
                }
                appendLine("  Char: ${ch.uuid} [${ch.propertiesText}]$mark")
            }
        }
        if (lastRawHexPreview.isNotBlank()) {
            appendLine()
            appendLine("--- LAST RAW RX ---")
            appendLine("HEX: $lastRawHexPreview")
            appendLine("ASCII: $lastRawAsciiPreview")
        }
        appendLine()
        appendLine("--- LOGS (last ${logs.size}) ---")
        logs.takeLast(60).forEach { entry ->
            append("[${entry.timestampText}][${entry.tag}] ${entry.message}")
            if (!entry.hexBytes.isNullOrBlank()) append(" | HEX: ${entry.hexBytes}")
            if (!entry.asciiPreview.isNullOrBlank()) append(" | ASCII: ${entry.asciiPreview}")
            appendLine()
        }
    }
}

data class DiagnosticAnalysisResult(
    val detectedProtocol: DetectedObdProtocol,
    val verdictVn: String,
    val suggestionsVn: List<String>
)

/**
 * Bộ phân tích gói tin thô (RAW HEX / ASCII) để tự động nhận diện loại cục OBD / giao thức ECU độ
 * và đưa ra kết luận bắt bệnh bằng tiếng Việt.
 */
object ObdDiagnosticAnalyzer {

    // Các chuẩn BLE Serial / OBD-II phổ biến nhất hiện nay
    val HM10_SERVICE_UUID: UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
    val HM10_CHAR_UUID: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")

    val ELM_FFF0_SERVICE_UUID: UUID = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb")
    val ELM_FFF1_NOTIFY_UUID: UUID = UUID.fromString("0000fff1-0000-1000-8000-00805f9b34fb")
    val ELM_FFF2_WRITE_UUID: UUID = UUID.fromString("0000fff2-0000-1000-8000-00805f9b34fb")

    val VEEPEAK_18F0_SERVICE_UUID: UUID = UUID.fromString("000018f0-0000-1000-8000-00805f9b34fb")
    val VEEPEAK_2AF0_NOTIFY_UUID: UUID = UUID.fromString("00002af0-0000-1000-8000-00805f9b34fb")
    val VEEPEAK_2AF1_WRITE_UUID: UUID = UUID.fromString("00002af1-0000-1000-8000-00805f9b34fb")

    val STANDARD_GENERIC_SKIP_PREFIXES = setOf("00001800", "00001801", "0000180a")

    fun knownServiceLabel(uuid: UUID): String {
        val lower = uuid.toString().lowercase(Locale.US)
        return when {
            lower == DnTuningPacketParser.NUS_SERVICE_UUID.toString() -> "Nordic UART (DN Tuning / nRF)"
            lower.startsWith("0000ffe0") -> "HM-10 / CC2541 BLE Serial"
            lower.startsWith("0000fff0") -> "ELM327 / Vgate BLE Serial"
            lower.startsWith("000018f0") -> "Veepeak / OBDLink BLE"
            lower.startsWith("00001800") -> "Generic Access (Hệ thống)"
            lower.startsWith("00001801") -> "Generic Attribute (Hệ thống)"
            lower.startsWith("0000180a") -> "Device Information"
            else -> "Dịch vụ tùy biến (Custom ECU)"
        }
    }

    fun formatHex(bytes: ByteArray, maxBytes: Int = 64): String {
        if (bytes.isEmpty()) return ""
        val takeCount = minOf(bytes.size, maxBytes)
        val sb = StringBuilder(takeCount * 3)
        for (i in 0 until takeCount) {
            if (i > 0) sb.append(' ')
            sb.append(String.format(Locale.US, "%02X", bytes[i].toInt() and 0xFF))
        }
        if (bytes.size > maxBytes) sb.append(" ...(+${bytes.size - maxBytes}B)")
        return sb.toString()
    }

    fun formatSafeAscii(bytes: ByteArray, maxChars: Int = 80): String {
        if (bytes.isEmpty()) return ""
        val sb = StringBuilder()
        for (b in bytes.take(maxChars)) {
            val c = b.toInt() and 0xFF
            when {
                c in 32..126 -> sb.append(c.toChar())
                c == 13 -> sb.append("\\r")
                c == 10 -> sb.append("\\n")
                else -> sb.append('.')
            }
        }
        return sb.toString()
    }

    /**
     * Phân tích tổng hợp luồng RX/TX để kết luận loại OBD & hướng xử lý chính xác.
     */
    fun analyzeSession(
        recentRxBytes: ByteArray,
        dnFramesDecoded: Int,
        elmFramesDecoded: Int,
        txSentCount: Int,
        txSuccessCount: Int,
        cccdWriteSucceeded: Boolean,
        hasWriteChar: Boolean,
        hasNotifyChar: Boolean,
        elmChipIdentity: String? = null
    ): DiagnosticAnalysisResult {
        if (!hasNotifyChar || !hasWriteChar) {
            return DiagnosticAnalysisResult(
                detectedProtocol = DetectedObdProtocol.UNKNOWN,
                verdictVn = "Thiết bị BLE này thiếu kênh truyền dữ liệu UART (Write hoặc Notify).",
                suggestionsVn = listOf(
                    "Kiểm tra danh sách GATT Services bên dưới xem có đúng cục OBD không (tránh nhầm tai nghe/đồng hồ).",
                    "Nếu cục OBD là loại Bluetooth Classic (SPP 2.0/3.0 đời cũ như ELM327 thường), cần kết nối qua Bluetooth Classic thay vì BLE."
                )
            )
        }

        if (!cccdWriteSucceeded) {
            return DiagnosticAnalysisResult(
                detectedProtocol = DetectedObdProtocol.UNKNOWN,
                verdictVn = "Không bật được kênh nhận dữ liệu (Notify/Indicate CCCD bị từ chối).",
                suggestionsVn = listOf(
                    "Tắt/bật lại Bluetooth điện thoại, rút cục OBD ra cắm lại rồi thử kết nối lại.",
                    "Nếu vẫn lỗi CCCD, hãy bấm 'Sao chép Log chẩn đoán' gửi Cốm xem danh sách GATT Characteristics."
                )
            )
        }

        if (dnFramesDecoded > 0) {
            return DiagnosticAnalysisResult(
                detectedProtocol = DetectedObdProtocol.DN_TUNING_BINARY,
                verdictVn = "Đã nhận diện đúng chuẩn DN Tuning ECU (gói 53 byte 0xA1..0x5E) — đang đọc thông số bình thường!",
                suggestionsVn = emptyList()
            )
        }

        if (elmFramesDecoded > 0) {
            return DiagnosticAnalysisResult(
                detectedProtocol = DetectedObdProtocol.ELM327_ASCII,
                verdictVn = "Đã nhận diện chuẩn ELM327 OBD-II (${elmChipIdentity ?: "AT/PID"}) — đang tự động đọc thông số!",
                suggestionsVn = emptyList()
            )
        }

        if (recentRxBytes.isEmpty()) {
            val txFailNote = if (txSentCount > 0 && txSuccessCount == 0) {
                "Gửi lệnh TX bị lỗi toàn bộ ($txSentCount lệnh thất bại)."
            } else {
                "Đã gửi $txSentCount lệnh dò (TX OK: $txSuccessCount) nhưng cục OBD KHÔNG trả về byte nào (0 byte RX)."
            }
            return DiagnosticAnalysisResult(
                detectedProtocol = DetectedObdProtocol.UNKNOWN,
                verdictVn = "BLE đã nối thành công nhưng chưa có phản hồi từ ECU độ. $txFailNote",
                suggestionsVn = listOf(
                    "1. Kiểm tra khóa điện xe đã bật ON (hoặc nổ máy garanti) chưa — nhiều ECU độ chỉ xuất dữ liệu khi có điện sau khóa.",
                    "2. Đóng hoàn toàn app hãng của ECU độ (nếu đang mở chạy nền) để tránh tranh chấp phiên giao tiếp.",
                    "3. Nếu khóa đã ON mà RX vẫn = 0 byte: cục ECU độ này cần chuỗi lệnh đánh thức (handshake) riêng của hãng ECU (VD: ARacer, RedLeo, Apitech, Uma, Yuminashi, Juken...). Hãy sao chép Log GATT gửi Cốm kiểm tra UUID chip BLE!"
                )
            )
        }

        // Có dữ liệu RX trả về nhưng chưa giải mã được -> phân loại ASCII (ELM327 / text) hay Nhị phân ECU độ
        val rawAscii = String(recentRxBytes, Charsets.US_ASCII)
        val printableRatio = recentRxBytes.count { b ->
            val v = b.toInt() and 0xFF
            v in 32..126 || v == 10 || v == 13
        }.toFloat() / recentRxBytes.size.toFloat()

        if (Elm327PacketParser.looksLikeElm327Text(rawAscii) || elmChipIdentity != null) {
            val hasBusError = rawAscii.contains("UNABLE TO CONNECT", ignoreCase = true) ||
                rawAscii.contains("NO DATA", ignoreCase = true) ||
                rawAscii.contains("ERROR", ignoreCase = true)
            val verdict = if (hasBusError) {
                "Phát hiện chip ELM327 (${elmChipIdentity ?: "OBD-II"}), nhưng cục ELM327 báo không bắt tay được với ECU độ (NO DATA / UNABLE TO CONNECT)."
            } else {
                "Phát hiện phản hồi chuẩn ELM327 (${elmChipIdentity ?: "ASCII AT"}), đang chờ ECU trả lời PID."
            }
            return DiagnosticAnalysisResult(
                detectedProtocol = DetectedObdProtocol.ELM327_ASCII,
                verdictVn = verdict,
                suggestionsVn = listOf(
                    "Cục Bluetooth sống và là chuẩn ELM327, nhưng ECU độ có thể dùng giao thức riêng hoặc K-Line Honda không chuẩn OBD-II.",
                    "Bấm 'Sao chép Log chẩn đoán' gửi Cốm để xem chính xác phản hồi AT & thử lệnh K-Line phù hợp."
                )
            )
        }

        if (printableRatio >= 0.78f) {
            return DiagnosticAnalysisResult(
                detectedProtocol = DetectedObdProtocol.CUSTOM_ECU_ASCII,
                verdictVn = "Đã nhận được ${recentRxBytes.size} byte dạng văn bản ASCII từ ECU độ nhưng khác chuẩn ELM327!",
                suggestionsVn = listOf(
                    "Tin vui: Đường truyền BLE ↔ ECU độ hoạt động tốt, chỉ cần viết đúng bộ giải mã cho định dạng chuỗi này.",
                    "Hãy bấm 'Sao chép Log chẩn đoán' và dán vào chat cho Cốm để Cốm hỗ trợ đúng ECU của bạn."
                )
            )
        }

        // Nhị phân tùy biến của ECU độ (không phải DN Tuning 53-byte 0xA1..0x5E)
        val headerHint = detectDominantHeaderByte(recentRxBytes)
        return DiagnosticAnalysisResult(
            detectedProtocol = DetectedObdProtocol.CUSTOM_ECU_BINARY,
            verdictVn = "Đã nhận được ${recentRxBytes.size} byte NHỊ PHÂN từ ECU độ nhưng khác gói DN Tuning 53-byte (0xA1..0x5E)$headerHint!",
            suggestionsVn = listOf(
                "Tin vui: Cục Bluetooth và ECU độ ĐÃ giao tiếp thành công với app!",
                "Chỉ cần bấm 'Sao chép Log chẩn đoán' (nên nổ máy + vặn nhẹ ga 2–3 giây để log có sự thay đổi RPM/TPS) rồi gửi cho Cốm để Cốm giải mã đúng cấu trúc gói tin của ECU độ này."
            )
        )
    }

    private fun detectDominantHeaderByte(bytes: ByteArray): String {
        if (bytes.size < 4) return ""
        val firstHex = String.format(Locale.US, "0x%02X", bytes[0].toInt() and 0xFF)
        val lastHex = String.format(Locale.US, "0x%02X", bytes[bytes.lastIndex].toInt() and 0xFF)
        return " (mẫu bắt đầu $firstHex, kết thúc $lastHex)"
    }
}

/**
 * Bộ giải mã OBD-II chuẩn ELM327 (100% chỉ đọc - Read-Only AT & Mode 01 PIDs).
 * Tự động kích hoạt nếu bộ Auto-Probe nhận diện cục Bluetooth là chip ELM327 / STN1110.
 */
object Elm327PacketParser {

    val PROBE_COMMANDS: List<String> = listOf(
        "ATI\r",
        "ATE0\r",
        "ATL0\r",
        "ATRV\r",
        "ATDP\r",
        "0100\r"
    )

    val LIVE_POLL_COMMANDS: List<String> = listOf(
        "010C\r", // RPM
        "0105\r", // Coolant Temp (ECT)
        "0111\r", // Throttle Position (TPS)
        "010F\r", // Intake Air Temp (IAT)
        "010B\r", // Intake MAP (kPa)
        "010E\r", // Timing Advance (IGN)
        "010D\r", // Vehicle Speed
        "ATRV\r"  // Battery Voltage
    )

    data class Elm327ParsedValues(
        val chipIdentity: String? = null,
        val protocolName: String? = null,
        val batteryVoltage: Float? = null,
        val rpm: Int? = null,
        val ectCelsius: Float? = null,
        val iatCelsius: Float? = null,
        val tpsPercent: Int? = null,
        val mapKpa: Float? = null,
        val ignitionDeg: Float? = null,
        val vehicleSpeedKmh: Int? = null
    ) {
        val hasAnyLiveMetric: Boolean
            get() = batteryVoltage != null || rpm != null || ectCelsius != null ||
                iatCelsius != null || tpsPercent != null || mapKpa != null ||
                ignitionDeg != null || vehicleSpeedKmh != null
    }

    private val VOLTAGE_REGEX = Regex("\\b(\\d{1,2}\\.\\d)\\s*V\\b", RegexOption.IGNORE_CASE)
    private val ELM_ID_REGEX = Regex("(ELM327[^\\r\\n>]*|STN\\d+[^\\r\\n>]*|OBDII[^\\r\\n>]*)", RegexOption.IGNORE_CASE)

    fun looksLikeElm327Text(raw: String): Boolean {
        if (raw.isBlank()) return false
        val upper = raw.uppercase(Locale.US)
        return upper.contains("ELM327") ||
            upper.contains("STN11") ||
            upper.contains("STN21") ||
            upper.contains("SEARCHING...") ||
            upper.contains("UNABLE TO CONNECT") ||
            upper.contains("NO DATA") ||
            upper.contains("AUTO,") ||
            upper.contains("ISO 9141") ||
            upper.contains("ISO 14230") ||
            upper.contains("ISO 15765") ||
            VOLTAGE_REGEX.containsMatchIn(raw) ||
            (upper.contains("OK") && upper.contains(">")) ||
            Regex("\\b41\\s*0[05BCDEF1]").containsMatchIn(upper)
    }

    fun parseResponse(rawText: String): Elm327ParsedValues {
        if (rawText.isBlank()) return Elm327ParsedValues()

        val chipId = ELM_ID_REGEX.find(rawText)?.groupValues?.getOrNull(1)?.trim()
        val protocolLine = rawText.lines()
            .map { it.trim().replace(">", "").trim() }
            .firstOrNull { line ->
                line.startsWith("AUTO", ignoreCase = true) ||
                    line.startsWith("ISO", ignoreCase = true) ||
                    line.startsWith("SAE", ignoreCase = true)
            }
        val batteryVoltage = VOLTAGE_REGEX.find(rawText)?.groupValues?.getOrNull(1)?.toFloatOrNull()
            ?.takeIf { it in 5.0f..20.0f }

        // Trích các byte HEX từ dòng trả lời Mode 01 (41 <PID> <A> [B])
        val hexBytes = extractMode01PayloadBytes(rawText)
        var rpm: Int? = null
        var ect: Float? = null
        var iat: Float? = null
        var tps: Int? = null
        var mapKpa: Float? = null
        var ign: Float? = null
        var speed: Int? = null

        var i = 0
        while (i + 2 < hexBytes.size) {
            if (hexBytes[i] == 0x41) {
                val pid = hexBytes[i + 1]
                when (pid) {
                    0x0C -> if (i + 3 < hexBytes.size) {
                        rpm = ((hexBytes[i + 2] * 256) + hexBytes[i + 3]) / 4
                        i += 4
                        continue
                    }
                    0x05 -> {
                        ect = (hexBytes[i + 2] - 40).toFloat()
                        i += 3
                        continue
                    }
                    0x0F -> {
                        iat = (hexBytes[i + 2] - 40).toFloat()
                        i += 3
                        continue
                    }
                    0x11 -> {
                        tps = ((hexBytes[i + 2] * 100f) / 255f).roundToInt().coerceIn(0, 100)
                        i += 3
                        continue
                    }
                    0x0B -> {
                        mapKpa = hexBytes[i + 2].toFloat()
                        i += 3
                        continue
                    }
                    0x0E -> {
                        ign = ((hexBytes[i + 2] / 2.0f) - 64.0f)
                        i += 3
                        continue
                    }
                    0x0D -> {
                        speed = hexBytes[i + 2]
                        i += 3
                        continue
                    }
                }
            }
            i++
        }

        return Elm327ParsedValues(
            chipIdentity = chipId,
            protocolName = protocolLine,
            batteryVoltage = batteryVoltage,
            rpm = rpm,
            ectCelsius = ect,
            iatCelsius = iat,
            tpsPercent = tps,
            mapKpa = mapKpa,
            ignitionDeg = ign,
            vehicleSpeedKmh = speed
        )
    }

    private fun extractMode01PayloadBytes(rawText: String): List<Int> {
        val result = mutableListOf<Int>()
        rawText.replace('\r', '\n').lines().forEach { rawLine ->
            val cleaned = rawLine.replace(">", "").trim().uppercase(Locale.US)
            if (cleaned.length < 6) return@forEach
            val compact = cleaned.replace(" ", "")
            // Chỉ nhận dòng thuần ký tự HEX bắt đầu bằng 41 (hoặc có header CAN như 7E8 04 41 ...)
            if (!compact.all { it in '0'..'9' || it in 'A'..'F' } || compact.length % 2 != 0) {
                return@forEach
            }
            for (idx in compact.indices step 2) {
                val byteVal = compact.substring(idx, idx + 2).toIntOrNull(16) ?: continue
                result.add(byteVal)
            }
        }
        return result
    }
}
