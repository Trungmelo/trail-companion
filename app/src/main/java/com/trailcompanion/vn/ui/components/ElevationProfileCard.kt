package com.trailcompanion.vn.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trailcompanion.vn.core.model.ElevationBand
import com.trailcompanion.vn.core.model.RideProgressStats
import com.trailcompanion.vn.core.model.TrailTrack
import com.trailcompanion.vn.core.util.GeoMath
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Thẻ hiển thị cao độ & tiến độ lộ trình có thể KÉO LÊN / VUỐT XUỐNG (collapsible bottom bar):
 * - Vuốt xuống hoặc chạm thanh kéo để thu gọn thành 1 dòng gọn gàng, trả tối đa không gian bản đồ.
 * - Vuốt lên hoặc chạm để mở đầy đủ: 4 chỉ số lớn, biểu đồ lát cắt cao độ & chú thích 4 bậc màu.
 */
@Composable
fun ElevationProfileCard(
    track: TrailTrack?,
    progress: RideProgressStats,
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    isTripNavigationActive: Boolean = false,
    modifier: Modifier = Modifier
) {
    var dragAccumulator by remember { mutableFloatStateOf(0f) }
    val etaClockText = remember(progress.estimatedMinutesRemaining, track?.id) {
        if (track == null) {
            "--"
        } else {
            val arrivalMs = System.currentTimeMillis() + progress.estimatedMinutesRemaining * 60_000L
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(arrivalMs))
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize()
            .pointerInput(isExpanded) {
                detectVerticalDragGestures(
                    onDragStart = { dragAccumulator = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        dragAccumulator += dragAmount
                        if (dragAccumulator > 28f && isExpanded) {
                            onExpandedChange(false)
                            dragAccumulator = 0f
                        } else if (dragAccumulator < -28f && !isExpanded) {
                            onExpandedChange(true)
                            dragAccumulator = 0f
                        }
                    },
                    onDragEnd = { dragAccumulator = 0f },
                    onDragCancel = { dragAccumulator = 0f }
                )
            },
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A).copy(alpha = 0.95f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            // Thanh kéo (Drag Handle) + Tóm tắt 1 dòng khi đang thu gọn
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onExpandedChange(!isExpanded) }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!isExpanded) {
                    val summaryLine = if (track != null && progress.isOffRoute) {
                        val dirStr = progress.offRouteBearingDegrees?.let { " (${GeoMath.compassCardinalVn(it)})" }.orEmpty()
                        "${progress.currentSpeedKmh.roundToInt()} km/h • Về tuyến ${GeoMath.formatDistance(progress.offRouteDistanceMeters)}$dirStr"
                    } else {
                        val remainText = if (track != null) GeoMath.formatDistance(progress.remainingDistanceMeters) else "--"
                        val durationText = if (track != null) {
                            GeoMath.formatDurationMinutes(progress.estimatedMinutesRemaining, compact = true)
                        } else {
                            "--"
                        }
                        val etaText = if (track != null && isTripNavigationActive) {
                            "$durationText • Đến $etaClockText"
                        } else {
                            durationText
                        }
                        "${progress.currentSpeedKmh.roundToInt()} km/h • ${progress.currentAltitudeMeters.roundToInt()}m • Còn $remainText ($etaText)"
                    }
                    Text(
                        text = summaryLine,
                        color = Color(0xFFE2E8F0),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .width(42.dp)
                            .height(4.dp)
                            .background(Color(0xFF475569), RoundedCornerShape(50))
                    )
                    Spacer(modifier = Modifier.weight(1f))
                }

                Icon(
                    imageVector = if (isExpanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                    contentDescription = if (isExpanded) "Vuốt xuống để thu gọn" else "Vuốt lên để mở rộng",
                    tint = Color(0xFF94A3B8),
                    modifier = Modifier.size(20.dp)
                )
            }

            // Băng cảnh báo Đường chim bay (BUG-003) / Chướng ngại vật / Lệch tuyến (BUG-007 & BUG-015)
            val upcoming = progress.nearestUpcomingObstacle
            val upcomingDist = progress.distanceToUpcomingObstacleMeters
            if (track?.isStraightLineFallback == true) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF831843), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "✈ ĐƯỜNG CHIM BAY (Offline) — Chỉ tham khảo hướng, không phải đường bộ!",
                        color = Color(0xFFFBCFE8),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else if (upcoming != null && upcomingDist != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF7C2D12), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "⚠ Cách ${GeoMath.formatDistance(upcomingDist)}: ${upcoming.title}",
                        color = Color(0xFFFDE047),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else if (progress.isOffRoute && !isTripNavigationActive) {
                Spacer(modifier = Modifier.height(4.dp))
                val dirLabel = progress.offRouteBearingDegrees?.let {
                    " • hướng ${GeoMath.compassCardinalVn(it)}"
                }.orEmpty()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF991B1B), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "⚠ Lệch tuyến ${GeoMath.formatDistance(progress.offRouteDistanceMeters)}$dirLabel",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)) {
                    // Bốn ô thông số hành trình lớn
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
                            label = if (track != null && progress.isOffRoute) "Về tuyến" else "Còn lại",
                            value = when {
                                track == null -> "--"
                                progress.isOffRoute -> GeoMath.formatDistance(progress.offRouteDistanceMeters)
                                else -> GeoMath.formatDistance(progress.remainingDistanceMeters)
                            },
                            valueColor = if (progress.isOffRoute) Color(0xFFFCA5A5) else Color(0xFF4ADE80)
                        )
                        StatItem(
                            label = if (isTripNavigationActive) "Đến lúc $etaClockText" else "Dự kiến",
                            value = if (track != null) GeoMath.formatDurationMinutes(progress.estimatedMinutesRemaining) else "--",
                            valueColor = if (isTripNavigationActive) Color(0xFF4ADE80) else Color(0xFFF8FAFC)
                        )
                    }

                    if (track != null && track.points.size >= 2) {
                        Spacer(modifier = Modifier.height(8.dp))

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
                                .height(44.dp)
                        )

                        Spacer(modifier = Modifier.height(5.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            ElevationBand.entries.forEach { band ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .background(Color(band.colorArgb), CircleShape)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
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
            fontSize = 15.sp,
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
