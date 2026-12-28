package com.trailcompanion.vn.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trailcompanion.vn.core.model.ElevationBand
import com.trailcompanion.vn.core.model.RideProgressStats
import com.trailcompanion.vn.core.model.TrailTrack
import com.trailcompanion.vn.core.util.GeoMath
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Thẻ hiển thị cao độ & tiến độ lộ trình theo phương án ĐƠN GIẢN - DỄ NHÌN NHANH:
 * - Chú thích 4 bậc màu cao độ khớp với vạch đường trên bản đồ osmdroid.
 * - Biểu đồ mặt cắt cao độ tối giản có chấm xanh chỉ vị trí hiện tại trên đèo.
 * - 4 chỉ số lớn: Cao độ hiện tại, Quãng đường còn lại, Dự kiến thời gian (ETA) và Cảnh báo chướng ngại vật sắp tới.
 */
@Composable
fun ElevationProfileCard(
    track: TrailTrack?,
    progress: RideProgressStats,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A).copy(alpha = 0.95f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            // 1. Băng cảnh báo chướng ngại vật phía trước (nếu có trong bán kính 2.5km)
            val upcoming = progress.nearestUpcomingObstacle
            val upcomingDist = progress.distanceToUpcomingObstacleMeters
            if (upcoming != null && upcomingDist != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF7C2D12), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "⚠ Cách ${GeoMath.formatDistance(upcomingDist)}: ${upcoming.title}",
                        color = Color(0xFFFDE047),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
            } else if (progress.isOffRoute) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF991B1B), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "⚠ Bạn đang lệch khỏi lộ trình ${progress.offRouteDistanceMeters.roundToInt()} m!",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            // 2. Bốn ô thông số hành trình lớn (Yêu cầu 3)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                StatItem(
                    label = "Tốc độ",
                    value = "${progress.currentSpeedKmh.roundToInt()} km/h",
                    valueColor = Color(0xFF38BDF8)
                )
                StatItem(
                    label = "Cao độ",
                    value = "${progress.currentAltitudeMeters.roundToInt()} m",
                    valueColor = Color(0xFFFACC15)
                )
                StatItem(
                    label = "Còn lại",
                    value = if (track != null) GeoMath.formatDistance(progress.remainingDistanceMeters) else "--",
                    valueColor = Color(0xFF4ADE80)
                )
                StatItem(
                    label = "Dự kiến",
                    value = if (track != null) "${progress.estimatedMinutesRemaining} phút" else "--",
                    valueColor = Color(0xFFF8FAFC)
                )
            }

            if (track != null && track.points.size >= 2) {
                Spacer(modifier = Modifier.height(10.dp))

                // 3. Biểu đồ lát cắt cao độ đơn giản
                val ratio = if (track.totalDistanceMeters > 1.0) {
                    (progress.traveledDistanceMeters / track.totalDistanceMeters).toFloat().coerceIn(0f, 1f)
                } else {
                    0f
                }

                SimpleElevationSparkline(
                    track = track,
                    progressRatio = ratio,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                )

                Spacer(modifier = Modifier.height(6.dp))

                // 4. Chú thích 4 bậc màu cao độ đơn giản
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    ElevationBand.entries.forEach { band ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .background(Color(band.colorArgb), CircleShape)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = band.rangeText,
                                fontSize = 10.sp,
                                color = Color(0xFFCBD5E1)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatItem(label: String, value: String, valueColor: Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFF94A3B8)
        )
        Text(
            text = value,
            fontSize = 16.sp,
            fontWeight = FontWeight.ExtraBold,
            color = valueColor
        )
    }
}

@Composable
private fun SimpleElevationSparkline(
    track: TrailTrack,
    progressRatio: Float,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val pts = track.points
        if (pts.size < 2) return@Canvas

        val minAlt = track.minAltitudeMeters
        val altSpan = max(30.0, track.maxAltitudeMeters - minAlt)
        val w = size.width
        val h = size.height

        val fillPath = Path()
        fillPath.moveTo(0f, h)

        for (i in pts.indices) {
            val x = (i.toFloat() / (pts.size - 1).toFloat()) * w
            val normY = ((pts[i].altitudeMeters - minAlt) / altSpan).toFloat().coerceIn(0f, 1f)
            val y = h - (normY * (h - 8f)) - 4f
            fillPath.lineTo(x, y)

            if (i > 0) {
                val prevX = ((i - 1).toFloat() / (pts.size - 1).toFloat()) * w
                val prevNormY = ((pts[i - 1].altitudeMeters - minAlt) / altSpan).toFloat().coerceIn(0f, 1f)
                val prevY = h - (prevNormY * (h - 8f)) - 4f
                val band = ElevationBand.fromAltitudeAndSlope(
                    (pts[i - 1].altitudeMeters + pts[i].altitudeMeters) / 2.0
                )
                drawLine(
                    color = Color(band.colorArgb),
                    start = Offset(prevX, prevY),
                    end = Offset(x, y),
                    strokeWidth = 5f
                )
            }
        }

        fillPath.lineTo(w, h)
        fillPath.close()
        drawPath(path = fillPath, color = Color(0xFF38BDF8).copy(alpha = 0.14f))

        // Chấm vị trí hiện tại của người lái trên lát cắt cao độ
        val targetIdx = (progressRatio * (pts.size - 1)).roundToInt().coerceIn(0, pts.size - 1)
        val dotX = progressRatio * w
        val dotNormY = ((pts[targetIdx].altitudeMeters - minAlt) / altSpan).toFloat().coerceIn(0f, 1f)
        val dotY = h - (dotNormY * (h - 8f)) - 4f
        drawCircle(color = Color.White, radius = 7f, center = Offset(dotX, dotY))
        drawCircle(
            color = Color(0xFF0284C7),
            radius = 7f,
            center = Offset(dotX, dotY),
            style = Stroke(width = 3f)
        )
    }
}
