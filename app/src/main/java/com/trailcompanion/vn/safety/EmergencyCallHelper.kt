package com.trailcompanion.vn.safety

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import com.trailcompanion.vn.core.model.GeoPoint3D
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Thực hiện cuộc gọi điện thoại khẩn cấp tự động khi phát hiện tai nạn / người dùng không phản hồi (Yêu cầu 6):
 * - Nếu người dùng đã cấp quyền CALL_PHONE: quay số gọi thẳng ngay lập tức (ACTION_CALL).
 * - Nếu chưa cấp quyền CALL_PHONE: tự động fallback mở màn hình gọi với số khẩn cấp đã điền sẵn (ACTION_DIAL).
 * - Hỗ trợ soạn nhanh SMS khẩn cấp chứa link tọa độ GPS & cao độ.
 */
object EmergencyCallHelper {

    fun placeEmergencyCall(context: Context, emergencyPhone: String) {
        val cleanPhone = emergencyPhone.trim().ifBlank { "115" }
        val hasDirectCallPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        val action = if (hasDirectCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL
        val callIntent = Intent(action).apply {
            data = Uri.parse("tel:${Uri.encode(cleanPhone)}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        runCatching {
            context.startActivity(callIntent)
        }.onFailure {
            // Đảm bảo luôn mở được trình gọi điện kể cả khi ACTION_CALL bị hạn chế trên ROM tùy biến
            val fallbackDial = Intent(Intent.ACTION_DIAL).apply {
                data = Uri.parse("tel:${Uri.encode(cleanPhone)}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(fallbackDial) }
        }
    }

    fun buildSosCoordinateMessage(
        riderName: String,
        point: GeoPoint3D?,
        reason: String
    ): String {
        val locText = if (point != null && (point.latitude != 0.0 || point.longitude != 0.0)) {
            val latLon = String.format(Locale.US, "%.5f,%.5f", point.latitude, point.longitude)
            "Tọa độ: $latLon (Cao độ ${point.altitudeMeters.roundToInt()}m) - Bản đồ: https://maps.google.com/?q=$latLon"
        } else {
            "Chưa chốt được tọa độ GPS mới nhất"
        }
        return "[SOS KHẨN CẤP] $riderName cần hỗ trợ! Lý do: $reason. $locText"
    }
}
