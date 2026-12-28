package com.trailcompanion.vn.core.util

import android.app.ActivityManager
import android.content.Context

data class DeviceMapProfile(
    val totalRamMb: Long,
    val cpuCores: Int,
    val openGlEsVersion: String,
    val isHighEndForMapLibre3D: Boolean,
    val recommendationVn: String
)

/**
 * Đánh giá năng lực phần cứng thiết bị Android thực tế để cân đối giữa
 * osmdroid (2D nhẹ, tiết kiệm pin/RAM cho máy yếu-tầm trung) và MapLibre 3D Vector.
 */
object DeviceCapabilityChecker {

    fun inspect(context: Context): DeviceMapProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val totalRamMb = memInfo.totalMem / (1024L * 1024L)
        val cores = Runtime.getRuntime().availableProcessors()
        val glEs = am.deviceConfigurationInfo?.glEsVersion ?: "2.0"

        val isHighEnd = totalRamMb >= 5500 && cores >= 8 && !am.isLowRamDevice

        val advice = if (isHighEnd) {
            "Máy cấu hình khá/mạnh (${totalRamMb}MB RAM, $cores nhân, OpenGL ES $glEs): Chạy mượt cả osmdroid 2D lẫn nâng cấp module MapLibre 3D."
        } else {
            "Máy cấu hình tiết kiệm/tầm trung (${totalRamMb}MB RAM, $cores nhân): Khuyên dùng osmdroid 2D + phân màu cao độ để tiết kiệm pin và không nóng máy khi bật GPS dài giờ."
        }

        return DeviceMapProfile(
            totalRamMb = totalRamMb,
            cpuCores = cores,
            openGlEsVersion = glEs,
            isHighEndForMapLibre3D = isHighEnd,
            recommendationVn = advice
        )
    }
}
