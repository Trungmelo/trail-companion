package com.trailcompanion.vn.obd

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.trailcompanion.vn.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Cửa sổ nổi toàn hệ thống (Floating Window / System Overlay) hiển thị thông số ECU xe trực tiếp
 * đè lên Google Maps, Vietmap, màn hình chính hoặc bất kỳ ứng dụng nào khi đang lái xe.
 *
 * - Kéo thả tự do mọi vị trí trên màn hình (tự nhớ vị trí X/Y).
 * - Chạm tiêu đề để chuyển nhanh giữa chế độ Thu gọn (Pill nhỏ gọn) và Mở rộng (Bảng đủ thông số).
 * - Đổi viền đỏ/vàng nổi bật ngay lập tức khi có cảnh báo Quá nhiệt nước mát / Sạc yếu / Sắp hết xăng.
 */
class VehicleFloatingWindowService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null

    private lateinit var windowManager: WindowManager
    private lateinit var layoutParams: WindowManager.LayoutParams
    private var rootView: LinearLayout? = null

    private var isExpanded = true

    // References to HUD views
    private lateinit var cardBg: GradientDrawable
    private lateinit var headerTitleTv: TextView
    private lateinit var toggleSizeBtn: TextView
    private lateinit var compactRowTv: TextView
    private lateinit var expandedContainer: LinearLayout
    private lateinit var rpmSpeedTv: TextView
    private lateinit var rpmBar: ProgressBar
    private lateinit var ectTv: TextView
    private lateinit var batTv: TextView
    private lateinit var tpsTv: TextView
    private lateinit var fuelTv: TextView
    private lateinit var subMetricsTv: TextView
    private lateinit var alertBannerTv: TextView

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        if (!canDrawOverlays(this)) {
            VehicleTelemetryHub.setFloatingWindowActive(false)
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundNotification()
        if (rootView == null) {
            attachFloatingView()
            observeTelemetry()
        }
        VehicleTelemetryHub.setFloatingWindowActive(true)
        return START_STICKY
    }

    private fun startForegroundNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Cửa sổ nổi thông số xe ECU",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Hiển thị cửa sổ nổi thông số động cơ & cảnh báo khi chạy xe"
            }
            manager.createNotificationChannel(channel)
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_VEHICLE_ECU)
        }
        val openPending = PendingIntent.getActivity(
            this,
            201,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, VehicleFloatingWindowService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            202,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Cửa sổ nổi ECU đang hiển thị")
            .setContentText("Theo dõi RPM, nhiệt nước mát, ắc-quy & mức xăng trực tiếp")
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Tắt cửa sổ nổi", stopPending)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun attachFloatingView() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedX = prefs.getInt(KEY_POS_X, dp(14))
        val savedY = prefs.getInt(KEY_POS_Y, dp(120))
        isExpanded = prefs.getBoolean(KEY_EXPANDED, true)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedX
            y = savedY
        }

        cardBg = GradientDrawable().apply {
            setColor(Color.parseColor("#E80F172A"))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(2), Color.parseColor("#38BDF8"))
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            setPadding(dp(10), dp(8), dp(10), dp(8))
            elevation = dp(8).toFloat()
        }

        // 1. Thanh tiêu đề kéo thả + Thu gọn/Mở rộng + Mở app + Đóng
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        headerTitleTv = TextView(this).apply {
            text = "🏍 ECU"
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, dp(8), 0)
        }

        toggleSizeBtn = createActionChip(if (isExpanded) "Thu nhỏ" else "Mở rộng", "#1E293B", "#E2E8F0") {
            isExpanded = !isExpanded
            prefs.edit().putBoolean(KEY_EXPANDED, isExpanded).apply()
            applyExpandedVisibility()
        }

        val openAppBtn = createActionChip("App", "#0C4A6E", "#7DD3FC") {
            val openIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_VEHICLE_ECU)
            }
            startActivity(openIntent)
        }

        val closeBtn = createActionChip("✕", "#7F1D1D", "#FCA5A5") {
            stopSelfCleanly()
        }

        headerRow.addView(headerTitleTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(toggleSizeBtn, marginEndParams(dp(4)))
        headerRow.addView(openAppBtn, marginEndParams(dp(4)))
        headerRow.addView(closeBtn)
        container.addView(headerRow)

        // 2. Dòng thu gọn (Compact Pill)
        compactRowTv = TextView(this).apply {
            text = "0 RPM • --°C • --V • 100%"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(0, dp(4), 0, 0)
        }
        container.addView(compactRowTv)

        // 3. Khối mở rộng (Expanded Dashboard)
        expandedContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, 0)
        }

        rpmSpeedTv = TextView(this).apply {
            text = "0 RPM   |   0 km/h"
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        }
        expandedContainer.addView(rpmSpeedTv)

        rpmBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 11_000
            progress = 0
        }
        expandedContainer.addView(
            rpmBar,
            LinearLayout.LayoutParams(dp(220), dp(8)).apply {
                topMargin = dp(3)
                bottomMargin = dp(6)
            }
        )

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        ectTv = createMetricBox("Nước: --°C", "#4ADE80")
        batTv = createMetricBox("Bình: --V", "#38BDF8")
        row1.addView(ectTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        row1.addView(batTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        expandedContainer.addView(row1, LinearLayout.LayoutParams(dp(220), LinearLayout.LayoutParams.WRAP_CONTENT))

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tpsTv = createMetricBox("Ga: --%", "#FACC15")
        fuelTv = createMetricBox("Xăng: 100%", "#A7F3D0")
        row2.addView(tpsTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        row2.addView(fuelTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        expandedContainer.addView(
            row2,
            LinearLayout.LayoutParams(dp(220), LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) }
        )

        subMetricsTv = TextView(this).apply {
            text = "IAT --°C • AFR -- • INJ --ms • IGN --°"
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setPadding(0, dp(5), 0, 0)
        }
        expandedContainer.addView(subMetricsTv)

        container.addView(expandedContainer)

        // 4. Thanh cảnh báo nổi (hiện ở cả chế độ Thu gọn & Mở rộng khi có cảnh báo)
        alertBannerTv = TextView(this).apply {
            visibility = View.GONE
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#DC2626"))
                cornerRadius = dp(8).toFloat()
            }
        }
        container.addView(
            alertBannerTv,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(5)
            }
        )

        // Gắn thao tác kéo thả mượt trên toàn khung cửa sổ nổi
        attachDragListener(container, prefs)
        applyExpandedVisibility()

        rootView = container
        runCatching {
            windowManager.addView(container, layoutParams)
        }.onFailure {
            rootView = null
            stopSelfCleanly()
        }
    }

    private fun applyExpandedVisibility() {
        expandedContainer.visibility = if (isExpanded) View.VISIBLE else View.GONE
        compactRowTv.visibility = if (isExpanded) View.GONE else View.VISIBLE
        toggleSizeBtn.text = if (isExpanded) "Thu nhỏ" else "Mở rộng"
    }

    private fun attachDragListener(target: View, prefs: android.content.SharedPreferences) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false

        target.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).roundToInt()
                    val dy = (event.rawY - initialTouchY).roundToInt()
                    if (abs(dx) > 6 || abs(dy) > 6) moved = true
                    layoutParams.x = initialX + dx
                    layoutParams.y = initialY + dy
                    runCatching { windowManager.updateViewLayout(target, layoutParams) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        prefs.edit()
                            .putInt(KEY_POS_X, layoutParams.x)
                            .putInt(KEY_POS_Y, layoutParams.y)
                            .apply()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun observeTelemetry() {
        val module = VehicleTelemetryHub.getOrCreateModule(applicationContext)
        collectJob?.cancel()
        collectJob = serviceScope.launch {
            module.telemetryState.collect { t ->
                renderTelemetry(t)
            }
        }
    }

    private fun renderTelemetry(t: ObdVehicleTelemetry) {
        if (rootView == null) return

        val rpmText = t.engineRpm?.toString() ?: "--"
        val ectVal = t.coolantTempExact?.roundToInt() ?: t.coolantTempCelsius
        val ectText = ectVal?.let { "${it}°C" } ?: "--°C"
        val batText = t.batteryVoltage?.let { String.format("%.1fV", it) } ?: "--V"
        val tpsText = t.throttlePercent?.let { "$it%" } ?: "--%"
        val iatText = t.intakeAirTempCelsius?.let { "${it.roundToInt()}°C" } ?: "--"
        val afrText = t.afrRatio?.let { String.format("%.1f", it) } ?: "--"
        val injText = t.injectionTimeMs?.let { String.format("%.1f", it) } ?: "--"
        val ignText = t.ignitionAdvanceDeg?.let { String.format("%.0f°", it) } ?: "--"
        val fuelText = "${t.estimatedFuelRemainingPercent}% (~${t.estimatedFuelRangeKm}km)"

        val statusDot = when (t.status) {
            ObdConnectionStatus.CONNECTED -> "🟢 ECU"
            ObdConnectionStatus.DEMO_SIMULATION -> "🟡 DEMO"
            ObdConnectionStatus.CONNECTING, ObdConnectionStatus.SCANNING -> "🔵 DÒ..."
            else -> "⚪ ECU"
        }
        headerTitleTv.text = statusDot

        compactRowTv.text = "$rpmText RPM • $ectText • $batText • ⛽${t.estimatedFuelRemainingPercent}%"
        rpmSpeedTv.text = "$rpmText RPM  |  ${t.gpsSpeedKmh} km/h"
        rpmBar.progress = (t.engineRpm ?: 0).coerceIn(0, rpmBar.max)

        ectTv.text = "Nước: $ectText"
        ectTv.setTextColor(
            when {
                ectVal == null -> Color.parseColor("#CBD5E1")
                ectVal >= 106 -> Color.parseColor("#FCA5A5")
                ectVal >= 98 -> Color.parseColor("#FDE047")
                else -> Color.parseColor("#4ADE80")
            }
        )

        batTv.text = "Bình: $batText"
        batTv.setTextColor(
            when {
                t.batteryVoltage == null -> Color.parseColor("#CBD5E1")
                t.batteryVoltage < 12.0f || t.batteryVoltage > 14.9f -> Color.parseColor("#FCA5A5")
                else -> Color.parseColor("#38BDF8")
            }
        )

        tpsTv.text = "Ga: $tpsText"
        fuelTv.text = "⛽ $fuelText"
        fuelTv.setTextColor(
            if (t.estimatedFuelRemainingPercent <= 20) Color.parseColor("#FDE047")
            else Color.parseColor("#A7F3D0")
        )

        val rateText = when {
            t.instantFuelLitersPer100Km != null -> "${String.format("%.1f", t.instantFuelLitersPer100Km)}L/100"
            t.instantFuelFlowLitersPerHour != null -> "${String.format("%.1f", t.instantFuelFlowLitersPerHour)}L/h"
            else -> "INJ ${injText}ms"
        }
        subMetricsTv.text = "IAT $iatText • AFR $afrText • $rateText • IGN $ignText"

        val topAlert = t.activeAlerts.firstOrNull()
        if (topAlert != null) {
            alertBannerTv.visibility = View.VISIBLE
            alertBannerTv.text = "⚠ ${topAlert.titleVn}"
            val bannerColor = when (topAlert.severity) {
                VehicleAlertSeverity.CRITICAL -> Color.parseColor("#DC2626")
                VehicleAlertSeverity.WARNING -> Color.parseColor("#D97706")
                VehicleAlertSeverity.INFO -> Color.parseColor("#0284C7")
            }
            (alertBannerTv.background as? GradientDrawable)?.setColor(bannerColor)
            cardBg.setStroke(dp(2), bannerColor)
        } else {
            alertBannerTv.visibility = View.GONE
            cardBg.setStroke(dp(2), Color.parseColor("#38BDF8"))
        }
    }

    private fun createMetricBox(initial: String, hexColor: String): TextView {
        return TextView(this).apply {
            text = initial
            setTextColor(Color.parseColor(hexColor))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(7), dp(4), dp(7), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B"))
                cornerRadius = dp(8).toFloat()
            }
        }
    }

    private fun createActionChip(
        label: String,
        bgHex: String,
        textHex: String,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.parseColor(textHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(7), dp(3), dp(7), dp(3))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(7).toFloat()
            }
            setOnClickListener { onClick() }
        }
    }

    private fun marginEndParams(marginEndPx: Int): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = marginEndPx }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun stopSelfCleanly() {
        collectJob?.cancel()
        rootView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        rootView = null
        VehicleTelemetryHub.setFloatingWindowActive(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        collectJob?.cancel()
        serviceScope.cancel()
        rootView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        rootView = null
        VehicleTelemetryHub.setFloatingWindowActive(false)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "vehicle_floating_window_channel"
        private const val NOTIFICATION_ID = 1002
        private const val PREFS_NAME = "vehicle_floating_window_prefs"
        private const val KEY_POS_X = "pos_x"
        private const val KEY_POS_Y = "pos_y"
        private const val KEY_EXPANDED = "expanded"

        const val ACTION_START = "com.trailcompanion.vn.action.START_VEHICLE_FLOATING"
        const val ACTION_STOP = "com.trailcompanion.vn.action.STOP_VEHICLE_FLOATING"

        fun canDrawOverlays(context: Context): Boolean {
            return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
        }

        fun start(context: Context): Boolean {
            if (!canDrawOverlays(context)) return false
            val intent = Intent(context, VehicleFloatingWindowService::class.java).apply {
                action = ACTION_START
            }
            return runCatching {
                ContextCompat.startForegroundService(context, intent)
                true
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            val intent = Intent(context, VehicleFloatingWindowService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
