package com.trailcompanion.vn.camera

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.trailcompanion.vn.core.model.DetectedObjectTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * Dự đoán sơ bộ các vật thể / khung cảnh có trong hình chụp bằng Google ML Kit On-Device Image Labeling.
 * Hoạt động 100% offline trên điện thoại (không cần kết nối Internet khi đang đi rừng/đèo).
 */
object PhotoObjectAnalyzer {

    private val vietnameseLabelMap = mapOf(
        "mountain" to "Núi / Đèo cao",
        "hill" to "Đồi dốc",
        "valley" to "Thung lũng",
        "cliff" to "Vách đá",
        "rock" to "Đá / Sỏi đá",
        "road" to "Đường bộ",
        "asphalt" to "Mặt đường nhựa",
        "trail" to "Đường mòn",
        "dirt road" to "Đường đất",
        "highway" to "Quốc lộ / Cao tốc",
        "bridge" to "Cầu",
        "motorcycle" to "Xe máy / Mô tô",
        "motorbike" to "Xe máy",
        "scooter" to "Xe tay ga",
        "bicycle" to "Xe đạp",
        "car" to "Ô tô",
        "truck" to "Xe tải",
        "vehicle" to "Phương tiện giao thông",
        "helmet" to "Mũ bảo hiểm",
        "wheel" to "Bánh xe",
        "tire" to "Lốp xe",
        "tree" to "Cây cối",
        "forest" to "Rừng cây",
        "jungle" to "Rừng rậm",
        "plant" to "Thực vật / Cây xanh",
        "grass" to "Thảm cỏ",
        "flower" to "Hoa",
        "sky" to "Bầu trời",
        "cloud" to "Mây",
        "fog" to "Sương mù",
        "mist" to "Sương mờ",
        "sunset" to "Hoàng hôn",
        "sunrise" to "Bình minh",
        "water" to "Mặt nước",
        "river" to "Sông / Suối",
        "stream" to "Khe suối",
        "waterfall" to "Thác nước",
        "lake" to "Hồ nước",
        "sea" to "Biển",
        "beach" to "Bãi biển",
        "rain" to "Mưa",
        "mud" to "Bùn lầy",
        "person" to "Con người",
        "people" to "Nhóm người",
        "building" to "Nhà cửa / Công trình",
        "house" to "Nhà dân",
        "sign" to "Biển báo",
        "signage" to "Biển chỉ dẫn",
        "dog" to "Chó",
        "cattle" to "Gia súc (Bò/Trâu)",
        "bird" to "Chim",
        "animal" to "Động vật",
        "food" to "Đồ ăn",
        "tent" to "Lều cắm trại",
        "camping" to "Khu cắm trại",
        "backpack" to "Balo hành lý"
    )

    suspend fun analyzePhotoFile(context: Context, imageFile: File): List<DetectedObjectTag> =
        withContext(Dispatchers.Default) {
            runCatching {
                val inputImage = InputImage.fromFilePath(context, Uri.fromFile(imageFile))
                val options = ImageLabelerOptions.Builder()
                    .setConfidenceThreshold(0.45f)
                    .build()
                val labeler = ImageLabeling.getClient(options)
                val labels = labeler.process(inputImage).await()
                labeler.close()

                labels
                    .sortedByDescending { it.confidence }
                    .take(5)
                    .map { item ->
                        val rawEn = item.text.trim()
                        val vn = translateLabelToVietnamese(rawEn)
                        DetectedObjectTag(
                            labelEn = rawEn,
                            labelVn = vn,
                            confidencePercent = (item.confidence * 100f).roundToInt().coerceIn(1, 100)
                        )
                    }
            }.getOrDefault(emptyList())
        }

    fun formatSummaryVn(tags: List<DetectedObjectTag>): String {
        if (tags.isEmpty()) {
            return "Chưa nhận diện rõ vật thể đặc trưng"
        }
        return tags.joinToString(", ") { "${it.labelVn} (${it.confidencePercent}%)" }
    }

    private fun translateLabelToVietnamese(enLabel: String): String {
        val key = enLabel.lowercase().trim()
        vietnameseLabelMap[key]?.let { return it }
        // Khớp một phần từ khóa nếu ML Kit trả về cụm từ ghép
        vietnameseLabelMap.entries.firstOrNull { (k, _) -> key.contains(k) }?.let {
            return it.value
        }
        return enLabel
    }
}
