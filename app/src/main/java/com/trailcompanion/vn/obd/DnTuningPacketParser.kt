package com.trailcompanion.vn.obd

import java.util.UUID
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Bộ giải mã gói dữ liệu cảm biến 53 byte (chỉ đọc - read-only) truyền qua
 * BLE Nordic UART Service (NUS) từ cục OBD DN Tuning.
 *
 * Nguyên tắc an toàn:
 * - CHỈ giải mã thông số cảm biến vận hành (RPM, ECT, IAT, TPS, MAP, BAT, AFR, INJ, IGN, Map Mode, Flags).
 * - KHÔNG chứa lệnh ghi/flash/remap bảng xăng hay đánh lửa xuống ECU.
 */
object DnTuningPacketParser {

    val NUS_SERVICE_UUID: UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
    val NUS_WRITE_CHAR_UUID: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
    val NUS_NOTIFY_CHAR_UUID: UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    const val SENSOR_FRAME_LENGTH = 53
    const val SENSOR_START_BYTE = 0xA1
    const val SENSOR_END_BYTE = 0x5E

    // Chỉ số byte trong gói cảm biến 53 byte (0xA1 ... 0x5E)
    const val IDX_TPS_HI = 1
    const val IDX_ECT = 2
    const val IDX_IAT = 3
    const val IDX_MAP_HI = 4
    const val IDX_MAP_LO = 5
    const val IDX_RPM_HI = 6
    const val IDX_RPM_LO = 7
    const val IDX_AFR_HI = 12
    const val IDX_AFR_LO = 13
    const val IDX_INJ_HI = 14
    const val IDX_INJ_LO = 15
    const val IDX_IGN_HI = 28
    const val IDX_IGN_LO = 29
    const val IDX_BAT_HI = 42
    const val IDX_BAT_LO = 43
    const val IDX_MAP_MODE = 46
    const val IDX_TPS_LO = 47
    const val IDX_FLAGS = 50

    /**
     * Lệnh đánh thức / kiểm tra nhịp kết nối chỉ đọc (Heartbeat).
     */
    val CMD_HEARTBEAT: ByteArray = byteArrayOf(
        0x5A,
        0x5A,
        0x4B,
        0xB4.toByte(),
        0x05
    )

    /**
     * Tạo lệnh giữ nhịp đọc cảm biến với đúng Map hiện tại đang chạy trên ECU (1..4),
     * đảm bảo không thay đổi chế độ map của xe.
     */
    fun buildReadOnlyPollCommand(currentMapMode: Int = 1): ByteArray {
        val safeMap = currentMapMode.coerceIn(1, 4)
        val delta = safeMap - 1
        val sum = (0x6A + delta) and 0xFF
        val inv = (0x95 - delta) and 0xFF
        return byteArrayOf(
            0x69,
            safeMap.toByte(),
            inv.toByte(),
            sum.toByte(),
            0x05
        )
    }

    data class ParsedSensorFrame(
        val rpm: Int,
        val tpsVoltage: Float,
        val tpsPercent: Int,
        val ectCelsius: Float?,
        val ectVoltage: Float,
        val iatCelsius: Float?,
        val iatVoltage: Float,
        val mapVoltage: Float,
        val mapKpa: Float,
        val afrVoltage: Float,
        val afrRatio: Float,
        val injectionMs: Float,
        val ignitionDeg: Float,
        val batteryVoltage: Float,
        val mapMode: Int,
        val flags: Int
    )

    data class FrameExtractionResult(
        val frames: List<ByteArray>,
        val remainingBuffer: ByteArray
    )

    /**
     * Kiểm tra một khung byte tại vị trí offset có phải gói cảm biến 53 byte hợp lệ (0xA1 ... 0x5E) không.
     */
    fun isSensor53FrameAt(buffer: ByteArray, offset: Int): Boolean {
        if (offset < 0 || offset + SENSOR_FRAME_LENGTH > buffer.size) return false
        return (buffer[offset].toInt() and 0xFF) == SENSOR_START_BYTE &&
            (buffer[offset + SENSOR_FRAME_LENGTH - 1].toInt() and 0xFF) == SENSOR_END_BYTE
    }

    /**
     * Tách toàn bộ gói cảm biến 53 byte hoàn chỉnh từ luồng chunk BLE Notify (có thể bị phân mảnh theo MTU 20 byte).
     */
    fun extractSensorFrames(accumulatedBuffer: ByteArray): FrameExtractionResult {
        if (accumulatedBuffer.isEmpty()) {
            return FrameExtractionResult(emptyList(), ByteArray(0))
        }

        val frames = mutableListOf<ByteArray>()
        var cursor = 0
        val size = accumulatedBuffer.size

        while (cursor < size) {
            if ((accumulatedBuffer[cursor].toInt() and 0xFF) != SENSOR_START_BYTE) {
                cursor++
                continue
            }

            // Chưa đủ 53 byte -> giữ lại phần đuôi chờ chunk BLE tiếp theo
            if (cursor + SENSOR_FRAME_LENGTH > size) {
                break
            }

            if ((accumulatedBuffer[cursor + SENSOR_FRAME_LENGTH - 1].toInt() and 0xFF) == SENSOR_END_BYTE) {
                frames.add(accumulatedBuffer.copyOfRange(cursor, cursor + SENSOR_FRAME_LENGTH))
                cursor += SENSOR_FRAME_LENGTH
            } else {
                // Byte 0xA1 nằm trong payload nhiễu -> bỏ qua 1 byte để dò khung tiếp theo
                cursor++
            }
        }

        val remaining = if (cursor < size) {
            val tail = accumulatedBuffer.copyOfRange(cursor, size)
            // Tránh phình bộ đệm nếu nhận quá nhiều byte nhiễu không có khung 0xA1
            if (tail.size > 512) tail.copyOfRange(tail.size - 128, tail.size) else tail
        } else {
            ByteArray(0)
        }

        return FrameExtractionResult(frames = frames, remainingBuffer = remaining)
    }

    /**
     * Giải mã gói cảm biến 53 byte sang các giá trị vật lý (°C, V, %, RPM, ms, độ, AFR, kPa).
     */
    fun parseSensorFrame(
        frame: ByteArray,
        config: VehicleMonitorConfig = VehicleMonitorConfig()
    ): ParsedSensorFrame? {
        if (!isSensor53FrameAt(frame, 0)) return null

        val rpm = readUInt16Be(frame, IDX_RPM_HI, IDX_RPM_LO)

        // TPS 10-bit ADC: byte[1] << 2 | (byte[47] & 0x03)
        val tpsRaw10 = ((frame[IDX_TPS_HI].toInt() and 0xFF) shl 2) or (frame[IDX_TPS_LO].toInt() and 0x03)
        val tpsVoltage = round2(tpsRaw10 * 5.0f / 1024.0f)
        val tpsPercent = computeTpsPercent(tpsVoltage, config.tpsMinVolt, config.tpsMaxVolt)

        // ECT & IAT (8-bit ADC -> NTC Steinhart-Hart)
        val ectRaw = frame[IDX_ECT].toInt() and 0xFF
        val ectVoltage = round2(ectRaw * 5.0f / 255.0f)
        val ectCelsius = computeNtcTempCelsius(ectRaw, pullupOhm = 4795.0, beta = 3437.0)

        val iatRaw = frame[IDX_IAT].toInt() and 0xFF
        val iatVoltage = round2(iatRaw * 5.0f / 255.0f)
        val iatCelsius = computeNtcTempCelsius(iatRaw, pullupOhm = 12933.6, beta = 3325.5)

        // MAP (10-bit/16-bit ADC -> Volt & kPa ước lượng tuyến tính 0..5V ~ 0..120 kPa)
        val mapRaw = readUInt16Be(frame, IDX_MAP_HI, IDX_MAP_LO)
        val mapVoltage = round2(mapRaw * 5.0f / 1024.0f)
        val mapKpa = round1((mapVoltage / 5.0f * 120.0f).coerceIn(0f, 120f))

        // AFR / O2 Sensor
        val afrRaw = readUInt16Be(frame, IDX_AFR_HI, IDX_AFR_LO)
        val afrVoltage = round2(afrRaw * 5.0f / 1024.0f)
        val afrRatio = computeAfr(afrVoltage, config.afrSensorMode)

        // Injection time (ms) & Ignition advance (degrees)
        val injRaw = readUInt16Be(frame, IDX_INJ_HI, IDX_INJ_LO)
        val injectionMs = round2(injRaw * 0.002f)

        val ignRaw = readUInt16Be(frame, IDX_IGN_HI, IDX_IGN_LO)
        val ignitionDeg = round1((ignRaw - 512) * 0.0439453125f)

        // Battery Voltage
        val batRaw = readUInt16Be(frame, IDX_BAT_HI, IDX_BAT_LO)
        val batteryVoltage = round1(batRaw * 55.0f / 1024.0f)

        val mapMode = (frame[IDX_MAP_MODE].toInt() and 0xFF) + 1
        val flags = frame[IDX_FLAGS].toInt() and 0xFF

        return ParsedSensorFrame(
            rpm = rpm,
            tpsVoltage = tpsVoltage,
            tpsPercent = tpsPercent,
            ectCelsius = ectCelsius,
            ectVoltage = ectVoltage,
            iatCelsius = iatCelsius,
            iatVoltage = iatVoltage,
            mapVoltage = mapVoltage,
            mapKpa = mapKpa,
            afrVoltage = afrVoltage,
            afrRatio = afrRatio,
            injectionMs = injectionMs,
            ignitionDeg = ignitionDeg,
            batteryVoltage = batteryVoltage,
            mapMode = mapMode,
            flags = flags
        )
    }

    fun readUInt16Be(bytes: ByteArray, hiIdx: Int, loIdx: Int): Int {
        return ((bytes[hiIdx].toInt() and 0xFF) shl 8) or (bytes[loIdx].toInt() and 0xFF)
    }

    fun computeTpsPercent(tpsVolt: Float, minVolt: Float, maxVolt: Float): Int {
        val span = maxVolt - minVolt
        if (span <= 0.05f) return 0
        val pct = ((tpsVolt - minVolt) * 100f / span).coerceIn(0f, 100f)
        return pct.roundToInt()
    }

    /**
     * Quy đổi giá trị ADC 8-bit cảm biến nhiệt NTC theo phương trình Beta Steinhart-Hart:
     * R_ntc = R_pullup * V / (5 - V)
     * 1/T = 1/298.15 + ln(R_ntc / 10000) / Beta
     */
    fun computeNtcTempCelsius(rawByte: Int, pullupOhm: Double, beta: Double): Float? {
        if (rawByte <= 1 || rawByte >= 254) return null
        val v = (rawByte / 255.0) * 5.0
        val denom = 5.0 - v
        if (denom <= 1e-9) return null
        val resistance = pullupOhm * v / denom
        if (resistance <= 0.0) return null
        val invT = 0.0033540164346805303 + (1.0 / beta) * ln(resistance / 10_000.0)
        val tempC = (1.0 / invT) - 273.15
        if (tempC.isNaN() || tempC.isInfinite()) return null
        return round1(tempC.toFloat())
    }

    fun computeAfr(voltage: Float, mode: AfrSensorMode): Float {
        val raw = when (mode) {
            AfrSensorMode.OEM_NARROWBAND -> {
                val clampedV = voltage.coerceIn(0f, 1f)
                19.7f - 10.0f * clampedV
            }
            AfrSensorMode.WIDEBAND_0_5V -> {
                val clampedV = voltage.coerceIn(0f, 5f)
                10.0f + 2.0f * clampedV
            }
        }
        return round1(raw.coerceIn(8.0f, 22.0f))
    }

    private fun round1(v: Float): Float = (v * 10f).roundToInt() / 10f
    private fun round2(v: Float): Float = (v * 100f).roundToInt() / 100f
}
