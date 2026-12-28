package com.trailcompanion.vn.camera

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.trailcompanion.vn.core.model.CapturedPhotoRecord
import com.trailcompanion.vn.core.model.GeoPoint3D
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Quản lý chụp ảnh hành trình (Yêu cầu 4):
 * 1. Chụp ảnh qua CameraX.
 * 2. Ghi thông tin tọa độ GPS + Cao độ vào EXIF chuẩn quốc tế.
 * 3. Chạy AI nhận diện sơ bộ các vật thể có trong ảnh.
 * 4. Đóng dấu dải thông tin (Tọa độ, Thời gian, Cao độ, Vật thể dự đoán) trực tiếp lên ảnh lưu trữ.
 */
object TrailCameraManager {

    private val timeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss", Locale("vi", "VN"))
            .withZone(ZoneId.systemDefault())

    suspend fun captureAndAnalyzePhoto(
        context: Context,
        imageCapture: ImageCapture,
        currentLocation: GeoPoint3D?
    ): Result<CapturedPhotoRecord> = runCatching {
        val photosDir = File(context.filesDir, "photos").apply { mkdirs() }
        val photoId = UUID.randomUUID().toString()
        val rawFile = File(photosDir, "TC_${System.currentTimeMillis()}.jpg")

        takePictureSuspend(context, imageCapture, rawFile)

        val nowMs = System.currentTimeMillis()
        val formattedTime = timeFormatter.format(Instant.ofEpochMilli(nowMs))
        val locationPoint = currentLocation ?: GeoPoint3D(
            latitude = 0.0,
            longitude = 0.0,
            altitudeMeters = 0.0,
            timestampEpochMs = nowMs
        )

        // 1. Phân tích AI dự đoán vật thể trên ảnh gốc sắc nét
        val detectedTags = PhotoObjectAnalyzer.analyzePhotoFile(context, rawFile)
        val summaryText = PhotoObjectAnalyzer.formatSummaryVn(detectedTags)

        // 2. Vẽ dải thông tin (Vị trí + Thời gian + Cao độ + Vật thể dự đoán) và ghi EXIF GPS
        stampMetadataAndExif(
            imageFile = rawFile,
            point = locationPoint,
            formattedTime = formattedTime,
            summaryText = summaryText
        )

        CapturedPhotoRecord(
            id = photoId,
            filePath = rawFile.absolutePath,
            point = locationPoint,
            capturedAtMs = nowMs,
            formattedTime = formattedTime,
            detectedObjects = detectedTags,
            summaryTextVn = summaryText
        )
    }

    fun shareCapturedPhoto(context: Context, record: CapturedPhotoRecord) {
        val file = File(record.filePath)
        if (!file.exists()) return
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val caption = buildString {
            appendLine("📸 Ảnh hành trình TrailCompanion VN")
            appendLine("• Thời gian: ${record.formattedTime}")
            appendLine(
                "• Vị trí: ${String.format(Locale.US, "%.5f, %.5f", record.point.latitude, record.point.longitude)}"
            )
            appendLine("• Cao độ: ${record.point.altitudeMeters.roundToInt()} m")
            append("• Dự đoán vật thể: ${record.summaryTextVn}")
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, caption)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Chia sẻ ảnh chụp & thông tin vị trí").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(chooser) }
    }

    private suspend fun takePictureSuspend(
        context: Context,
        imageCapture: ImageCapture,
        outputFile: File
    ) = suspendCancellableCoroutine<Unit> { cont ->
        val outputOptions = ImageCapture.OutputFileOptions.Builder(outputFile).build()
        imageCapture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    if (cont.isActive) cont.resume(Unit)
                }

                override fun onError(exception: ImageCaptureException) {
                    if (cont.isActive) cont.resumeWithException(exception)
                }
            }
        )
    }

    private suspend fun stampMetadataAndExif(
        imageFile: File,
        point: GeoPoint3D,
        formattedTime: String,
        summaryText: String
    ) = withContext(Dispatchers.IO) {
        val exifBefore = ExifInterface(imageFile)
        val rotationDegrees = when (
            exifBefore.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        ) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }

        // Giải mã kích thước vừa đủ (tối đa ~1600px cạnh dài) để không tràn RAM trên máy Android yếu
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(imageFile.absolutePath, boundsOpts)
        var sampleSize = 1
        while (max(boundsOpts.outWidth, boundsOpts.outHeight) / sampleSize > 1600) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inMutable = true
        }
        val rawBitmap = BitmapFactory.decodeFile(imageFile.absolutePath, decodeOpts) ?: return@withContext

        val workingBitmap = if (rotationDegrees != 0f) {
            val matrix = Matrix().apply { postRotate(rotationDegrees) }
            val rotated = Bitmap.createBitmap(
                rawBitmap,
                0,
                0,
                rawBitmap.width,
                rawBitmap.height,
                matrix,
                true
            )
            if (rotated !== rawBitmap) rawBitmap.recycle()
            rotated.copy(Bitmap.Config.ARGB_8888, true).also {
                if (it !== rotated) rotated.recycle()
            }
        } else if (!rawBitmap.isMutable) {
            rawBitmap.copy(Bitmap.Config.ARGB_8888, true).also { rawBitmap.recycle() }
        } else {
            rawBitmap
        }

        val canvas = Canvas(workingBitmap)
        val w = workingBitmap.width.toFloat()
        val h = workingBitmap.height.toFloat()
        val textSize = (w * 0.028f).coerceIn(22f, 42f)
        val lineGap = textSize * 1.38f
        val barHeight = lineGap * 3.6f

        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(190, 15, 23, 42)
            style = Paint.Style.FILL
        }
        canvas.drawRect(0f, h - barHeight, w, h, barPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            this.textSize = textSize
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val accentPaint = Paint(textPaint).apply {
            color = Color.rgb(250, 204, 21)
        }

        val coordStr = if (point.latitude == 0.0 && point.longitude == 0.0) {
            "Đang lấy tín hiệu GPS..."
        } else {
            String.format(Locale.US, "%.5f, %.5f", point.latitude, point.longitude)
        }
        val line1 = "Vị trí: $coordStr  |  Cao độ: ${point.altitudeMeters.roundToInt()} m"
        val line2 = "Thời gian: $formattedTime"
        val line3 = "AI nhận diện: $summaryText"

        val startX = w * 0.03f
        val baseY = h - barHeight + lineGap
        canvas.drawText(line1, startX, baseY, accentPaint)
        canvas.drawText(line2, startX, baseY + lineGap, textPaint)
        canvas.drawText(line3, startX, baseY + lineGap * 2f, textPaint)

        FileOutputStream(imageFile).use { out ->
            workingBitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        workingBitmap.recycle()

        // Ghi thẻ EXIF GPS & Cao độ chuẩn sau khi nén lại ảnh
        val exifAfter = ExifInterface(imageFile)
        exifAfter.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
        if (point.latitude != 0.0 || point.longitude != 0.0) {
            exifAfter.setLatLong(point.latitude, point.longitude)
            exifAfter.setAltitude(abs(point.altitudeMeters))
        }
        exifAfter.saveAttributes()
    }
}
