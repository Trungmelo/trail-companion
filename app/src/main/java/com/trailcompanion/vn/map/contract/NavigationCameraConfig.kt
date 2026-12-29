package com.trailcompanion.vn.map.contract

import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.TrailTrack
import com.trailcompanion.vn.core.util.GeoMath

/**
 * Cấu hình tập trung cho điều hướng và camera bản đồ (Start Navigation, Dynamic Speed Zoom,
 * Auto-Rerouting & Auto-Stop).
 *
 * Tất cả các mức zoom và ngưỡng tốc độ/thời gian được tách thành hằng số rõ ràng tại đây
 * để dễ dàng tinh chỉnh lại sau khi chạy test thực tế ngoài đường.
 */
object NavigationCameraConfig {

    // =========================================================================
    // 1. CÁC HẰNG SỐ MỨC ZOOM BẢN ĐỒ KHI DẪN ĐƯỜNG (Dễ tinh chỉnh sau test thực tế)
    // =========================================================================

    /** Mức zoom mặc định ngay khi bấm nút "Bắt đầu" điều hướng & bật bám theo vị trí GPS (tracking). */
    const val ZOOM_LEVEL_DEFAULT_TRACKING: Double = 17.0

    /** Mức zoom xa (Zoom Out) khi chạy tốc độ cao > 50 km/h liên tục đủ 3 giây để quan sát phía trước. */
    const val ZOOM_LEVEL_HIGH_SPEED_OUT: Double = 15.5

    /** Mức zoom gần (Zoom In) khi chạy chậm < 40 km/h liên tục đủ 10 giây để nhìn rõ ngã rẽ / hẻm. */
    const val ZOOM_LEVEL_LOW_SPEED_IN: Double = 17.5

    /** Thời gian chuyển đổi mượt giữa các mức zoom tự động (ms). */
    const val DYNAMIC_ZOOM_ANIMATION_MS: Long = 550L

    // =========================================================================
    // 2. NGƯỠNG TỐC ĐỘ & THỜI GIAN DUY TRÌ (HYSTERESIS) CHO DYNAMIC SPEED ZOOM
    // =========================================================================

    /** Ngưỡng tốc độ cao (> 50 km/h) để bắt đầu đếm Zoom Out. */
    const val HIGH_SPEED_THRESHOLD_KMH: Float = 50.0f

    /** Thời gian duy trì liên tục > 50 km/h trước khi tự động Zoom Out (3 giây). */
    const val HIGH_SPEED_HOLD_DURATION_MS: Long = 3_000L

    /** Ngưỡng tốc độ thấp (< 40 km/h) để bắt đầu đếm Zoom In. */
    const val LOW_SPEED_THRESHOLD_KMH: Float = 40.0f

    /** Thời gian duy trì liên tục < 40 km/h trước khi tự động Zoom In (10 giây). */
    const val LOW_SPEED_HOLD_DURATION_MS: Long = 10_000L

    // Vùng đệm (Hysteresis): 40.0 km/h <= tốc độ <= 50.0 km/h -> Giữ nguyên mức zoom hiện tại, không thay đổi.

    // =========================================================================
    // 3. NGƯỠNG LỆCH TUYẾN (AUTO-REROUTING) & TỰ ĐỘNG KẾT THÚC (AUTO-STOP)
    // =========================================================================

    /** Khoảng cách lệch khỏi tuyến đường kích hoạt tự động tìm lại tuyến mới (40m). */
    const val OFF_ROUTE_REROUTE_THRESHOLD_METERS: Double = 40.0

    /** Thời gian nghỉ tối thiểu giữa 2 lần gọi tự động tìm tuyến mới để tránh spam API (ms). */
    const val AUTO_REROUTE_COOLDOWN_MS: Long = 12_000L

    /** Bán kính tính là đã đến Điểm cuối (Destination) để tự động tắt điều hướng (m). */
    const val DESTINATION_ARRIVAL_RADIUS_METERS: Double = 30.0

    /** Số mẫu GPS liên tiếp trong bán kính đích để xác nhận đã đến nơi (chống nhảy GPS giả). */
    const val DESTINATION_ARRIVAL_CONFIRM_SAMPLES: Int = 2

    /** Nếu cung đường là vòng khép kín (Điểm đầu ≈ Điểm cuối <= 60m), cần đi xa tối thiểu 80m trước khi xét về đích. */
    const val LOOP_ROUTE_ENDPOINT_PROXIMITY_METERS: Double = 60.0
    const val LOOP_ROUTE_MIN_DEPARTURE_METERS: Double = 80.0
}

enum class DynamicSpeedZoomMode {
    DEFAULT_TRACKING,
    HIGH_SPEED_ZOOMED_OUT,
    LOW_SPEED_ZOOMED_IN
}

/**
 * Bộ điều khiển mức zoom tự động theo tốc độ (có vùng đệm Hysteresis 40–50 km/h chống giật camera):
 * - Tốc độ > 50 km/h duy trì liên tục >= 3 giây  -> trả về [NavigationCameraConfig.ZOOM_LEVEL_HIGH_SPEED_OUT]
 * - Tốc độ < 40 km/h duy trì liên tục >= 10 giây -> trả về [NavigationCameraConfig.ZOOM_LEVEL_LOW_SPEED_IN]
 * - Vùng đệm [40..50] km/h                       -> giữ nguyên mức zoom hiện tại và hủy bộ đếm
 */
class DynamicSpeedZoomController(
    private val defaultTrackingZoom: Double = NavigationCameraConfig.ZOOM_LEVEL_DEFAULT_TRACKING,
    private val highSpeedZoomOut: Double = NavigationCameraConfig.ZOOM_LEVEL_HIGH_SPEED_OUT,
    private val lowSpeedZoomIn: Double = NavigationCameraConfig.ZOOM_LEVEL_LOW_SPEED_IN,
    private val highSpeedThresholdKmh: Float = NavigationCameraConfig.HIGH_SPEED_THRESHOLD_KMH,
    private val highSpeedHoldDurationMs: Long = NavigationCameraConfig.HIGH_SPEED_HOLD_DURATION_MS,
    private val lowSpeedThresholdKmh: Float = NavigationCameraConfig.LOW_SPEED_THRESHOLD_KMH,
    private val lowSpeedHoldDurationMs: Long = NavigationCameraConfig.LOW_SPEED_HOLD_DURATION_MS
) {
    var currentMode: DynamicSpeedZoomMode = DynamicSpeedZoomMode.DEFAULT_TRACKING
        private set

    var currentTargetZoom: Double = defaultTrackingZoom
        private set

    private var highSpeedStartMs: Long? = null
    private var lowSpeedStartMs: Long? = null

    fun reset() {
        currentMode = DynamicSpeedZoomMode.DEFAULT_TRACKING
        currentTargetZoom = defaultTrackingZoom
        highSpeedStartMs = null
        lowSpeedStartMs = null
    }

    /**
     * Cập nhật mẫu tốc độ mới tại thời điểm [nowMs].
     * @return mức zoom mục tiêu MỚI nếu vừa vượt ngưỡng duy trì và cần đổi zoom; trả về `null` nếu giữ nguyên.
     */
    fun onSpeedSample(speedKmh: Float, nowMs: Long): Double? {
        return when {
            speedKmh > highSpeedThresholdKmh -> {
                lowSpeedStartMs = null
                if (currentMode == DynamicSpeedZoomMode.HIGH_SPEED_ZOOMED_OUT) {
                    highSpeedStartMs = null
                    null
                } else {
                    val start = highSpeedStartMs ?: nowMs.also { highSpeedStartMs = it }
                    if (nowMs - start >= highSpeedHoldDurationMs) {
                        currentMode = DynamicSpeedZoomMode.HIGH_SPEED_ZOOMED_OUT
                        currentTargetZoom = highSpeedZoomOut
                        highSpeedStartMs = null
                        highSpeedZoomOut
                    } else {
                        null
                    }
                }
            }

            speedKmh < lowSpeedThresholdKmh -> {
                highSpeedStartMs = null
                if (currentMode == DynamicSpeedZoomMode.LOW_SPEED_ZOOMED_IN) {
                    lowSpeedStartMs = null
                    null
                } else {
                    val start = lowSpeedStartMs ?: nowMs.also { lowSpeedStartMs = it }
                    if (nowMs - start >= lowSpeedHoldDurationMs) {
                        currentMode = DynamicSpeedZoomMode.LOW_SPEED_ZOOMED_IN
                        currentTargetZoom = lowSpeedZoomIn
                        lowSpeedStartMs = null
                        lowSpeedZoomIn
                    } else {
                        null
                    }
                }
            }

            else -> {
                // Vùng đệm 40..50 km/h: giữ nguyên mức zoom hiện tại & reset bộ đếm để tránh nhảy liên tục
                highSpeedStartMs = null
                lowSpeedStartMs = null
                null
            }
        }
    }
}

/**
 * Bộ phát hiện đã đến Điểm cuối (Destination) an toàn để tự động kết thúc điều hướng (Auto-Stop):
 * - Xác nhận liên tiếp [confirmSamplesRequired] mẫu nằm trong [arrivalRadiusMeters] (mặc định 30m).
 * - Tự xử lý trường hợp cung vòng tròn (Điểm đầu ≈ Điểm cuối) để không tắt nhầm ngay khi vừa bấm Bắt đầu.
 */
class DestinationArrivalDetector(
    private val arrivalRadiusMeters: Double = NavigationCameraConfig.DESTINATION_ARRIVAL_RADIUS_METERS,
    private val confirmSamplesRequired: Int = NavigationCameraConfig.DESTINATION_ARRIVAL_CONFIRM_SAMPLES
) {
    private var destinationPoint: GeoPoint3D? = null
    private var isLoopRoute: Boolean = false
    private var hasDepartedLoopOrigin: Boolean = false
    private var consecutiveInRadiusCount: Int = 0

    fun reset(track: TrailTrack?, explicitDestination: GeoPoint3D? = null) {
        destinationPoint = explicitDestination ?: track?.points?.lastOrNull()
        val startPt = track?.points?.firstOrNull()
        val endPt = destinationPoint
        isLoopRoute = startPt != null && endPt != null &&
            GeoMath.distanceMeters(startPt, endPt) <= NavigationCameraConfig.LOOP_ROUTE_ENDPOINT_PROXIMITY_METERS
        hasDepartedLoopOrigin = !isLoopRoute
        consecutiveInRadiusCount = 0
    }

    fun update(currentLocation: GeoPoint3D, remainingRouteMeters: Double = 0.0): Boolean {
        val dest = destinationPoint ?: return false
        val distToDest = GeoMath.distanceMeters(currentLocation, dest)

        if (isLoopRoute && !hasDepartedLoopOrigin) {
            if (distToDest >= NavigationCameraConfig.LOOP_ROUTE_MIN_DEPARTURE_METERS) {
                hasDepartedLoopOrigin = true
            } else {
                consecutiveInRadiusCount = 0
                return false
            }
        }

        val withinArrivalZone = distToDest <= arrivalRadiusMeters &&
            (remainingRouteMeters <= 120.0 || distToDest <= arrivalRadiusMeters * 0.75)

        if (withinArrivalZone) {
            consecutiveInRadiusCount++
            if (consecutiveInRadiusCount >= confirmSamplesRequired) {
                return true
            }
        } else {
            consecutiveInRadiusCount = 0
        }
        return false
    }
}
