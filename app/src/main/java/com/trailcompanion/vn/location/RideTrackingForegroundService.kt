package com.trailcompanion.vn.location

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.trailcompanion.vn.MainActivity
import com.trailcompanion.vn.R

/**
 * Foreground Service giữ tiến trình định vị GPS và chia sẻ tọa độ nhóm không bị Android đóng
 * khi người lái khóa màn hình bỏ điện thoại vào túi chống nước / giá đỡ xe.
 */
class RideTrackingForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        ensureChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_STICKY
    }

    private fun ensureChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.tracking_notification_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Giữ kết nối GPS và bảo vệ tai nạn khi đang chạy cung đường"
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingOpen = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("TrailCompanion VN đang theo dõi hành trình")
            .setContentText("Đang ghi GPS, cao độ, đồng bộ phòng & giám sát an toàn")
            .setContentIntent(pendingOpen)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "trail_tracking_channel"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.trailcompanion.vn.action.START_TRACKING"
        const val ACTION_STOP = "com.trailcompanion.vn.action.STOP_TRACKING"

        fun start(context: Context) {
            val intent = Intent(context, RideTrackingForegroundService::class.java).apply {
                action = ACTION_START
            }
            runCatching {
                ContextCompatStarter.startForeground(context, intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, RideTrackingForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}

private object ContextCompatStarter {
    fun startForeground(context: Context, intent: Intent) {
        androidx.core.content.ContextCompat.startForegroundService(context, intent)
    }
}
