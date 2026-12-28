package com.trailcompanion.vn.ui.components

import android.media.AudioManager
import android.media.ToneGenerator
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.trailcompanion.vn.core.model.HudWidgetId
import com.trailcompanion.vn.core.model.HudWidgetLayout
import com.trailcompanion.vn.core.model.MapHudConfig
import com.trailcompanion.vn.core.model.MotionSafetyState
import com.trailcompanion.vn.core.model.ObstacleVisibilityMode
import com.trailcompanion.vn.core.model.RideProgressStats
import com.trailcompanion.vn.core.model.RoutePlannerState
import com.trailcompanion.vn.core.model.SystemHealthState
import com.trailcompanion.vn.core.model.VnMotoSpeedPreset
import com.trailcompanion.vn.core.util.GeoMath
import com.trailcompanion.vn.map.contract.RideMapRenderState
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Lớp phủ các ô HUD (widgets) có thể bật/tắt, kéo di chuyển tự do và phóng to/thu nhỏ trên màn hình bản đồ:
 * - Chọn tuyến (Dynamic Map)
 * - Tìm đường / Lập lộ trình
 * - Lớp bản đồ (Đường phố / Topo)
 * - Cảnh báo trên đường
 * - Báo Pin • Sóng • Độ rung
 * - Ô Tốc độ lớn kèm báo động giới hạn tốc độ xe máy tại Việt Nam (luôn hỗ trợ kéo vị trí & kéo góc phóng to/thu nhỏ).
 */
@Composable
fun MapHudFloatingCanvas(
    hudConfig: MapHudConfig,
    mapState: RideMapRenderState,
    rideProgress: RideProgressStats,
    safetyState: MotionSafetyState,
    healthState: SystemHealthState,
    routePlannerState: RoutePlannerState,
    onMoveWidget: (HudWidgetId, Float, Float) -> Unit,
    onScaleWidget: (HudWidgetId, Float) -> Unit,
    onOpenRouteSelector: () -> Unit,
    onOpenRoutePlanner: () -> Unit,
    onToggleTileStyle: () -> Unit,
    onOpenAlertVisibilityDialog: () -> Unit,
    onCycleSpeedLimit: () -> Unit,
    onOpenHudWindowManager: () -> Unit,
    modifier: Modifier = Modifier
) {
    val speedKmh = rideProgress.currentSpeedKmh.roundToInt()
    val isAutoSpeedActive = hudConfig.autoSpeedLimitEnabled
    val speedLimit = if (isAutoSpeedActive && rideProgress.autoSpeedLimitKmh != null) {
        rideProgress.autoSpeedLimitKmh
    } else {
        hudConfig.speedLimitKmh
    }
    val isOverSpeed = speedKmh > speedLimit
    val isNearLimit = !isOverSpeed && speedKmh >= (speedLimit - 5).coerceAtLeast(10)

    // Phát tiếng bíp cảnh báo nhẹ (cooldown 4 giây) khi vượt quá giới hạn tốc độ xe máy VN
    var lastBeepMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(isOverSpeed, hudConfig.speedAlertSoundEnabled) {
        if (isOverSpeed && hudConfig.speedAlertSoundEnabled) {
            while (true) {
                val now = System.currentTimeMillis()
                if (now - lastBeepMs >= 4_000L) {
                    lastBeepMs = now
                    runCatching {
                        val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90)
                        tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 260)
                        delay(320L)
                        tg.release()
                    }
                }
                delay(1_000L)
            }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val maxWidthPx = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
        val maxHeightPx = with(density) { maxHeight.toPx().coerceAtLeast(1f) }

        // 1. Chọn tuyến (Dynamic Map)
        val routeSelectorLayout = hudConfig.layoutOf(HudWidgetId.ROUTE_SELECTOR)
        val dynMap = mapState.activeDynamicMap
        if (routeSelectorLayout.visible && dynMap != null) {
            val multi = dynMap.routes.size > 1
            DraggableResizableHudSlot(
                widgetId = HudWidgetId.ROUTE_SELECTOR,
                layout = routeSelectorLayout,
                maxWidthPx = maxWidthPx,
                maxHeightPx = maxHeightPx,
                isEditMode = hudConfig.isEditLayoutMode,
                alwaysAllowDirectManipulation = false,
                onMove = onMoveWidget,
                onScale = onScaleWidget
            ) {
                HudPillChip(
                    icon = Icons.AutoMirrored.Filled.AltRoute,
                    iconTint = Color(0xFFD8B4FE),
                    backgroundColor = Color(0xFF581C87).copy(alpha = 0.92f),
                    text = if (multi) "Tuyến ${mapState.selectedRouteIndex + 1}/${dynMap.routes.size}" else "Tùy chọn tuyến",
                    onClick = if (hudConfig.isEditLayoutMode) onOpenHudWindowManager else onOpenRouteSelector
                )
            }
        }

        // 2. Tìm đường / Lập lộ trình
        val plannerLayout = hudConfig.layoutOf(HudWidgetId.ROUTE_PLANNER)
        if (plannerLayout.visible) {
            val plannedCount = routePlannerState.allOrderedStops.size
            DraggableResizableHudSlot(
                widgetId = HudWidgetId.ROUTE_PLANNER,
                layout = plannerLayout,
                maxWidthPx = maxWidthPx,
                maxHeightPx = maxHeightPx,
                isEditMode = hudConfig.isEditLayoutMode,
                alwaysAllowDirectManipulation = false,
                onMove = onMoveWidget,
                onScale = onScaleWidget
            ) {
                HudPillChip(
                    icon = Icons.Default.Directions,
                    iconTint = Color(0xFF4ADE80),
                    backgroundColor = Color(0xFF14532D).copy(alpha = 0.92f),
                    text = if (plannedCount > 0) "Lộ trình ($plannedCount)" else "Tìm đường",
                    onClick = if (hudConfig.isEditLayoutMode) onOpenHudWindowManager else onOpenRoutePlanner
                )
            }
        }

        // 3. Lớp bản đồ (Đường phố / Địa hình Topo)
        val tileLayout = hudConfig.layoutOf(HudWidgetId.TILE_STYLE)
        if (tileLayout.visible) {
            DraggableResizableHudSlot(
                widgetId = HudWidgetId.TILE_STYLE,
                layout = tileLayout,
                maxWidthPx = maxWidthPx,
                maxHeightPx = maxHeightPx,
                isEditMode = hudConfig.isEditLayoutMode,
                alwaysAllowDirectManipulation = false,
                onMove = onMoveWidget,
                onScale = onScaleWidget
            ) {
                val shortTileName = if (mapState.tileStyle.name.contains("TOPO")) "Địa hình Topo" else "Đường phố"
                HudPillChip(
                    icon = Icons.Default.Layers,
                    iconTint = Color(0xFF38BDF8),
                    backgroundColor = Color(0xFF1E293B).copy(alpha = 0.92f),
                    text = shortTileName,
                    onClick = if (hudConfig.isEditLayoutMode) onOpenHudWindowManager else onToggleTileStyle
                )
            }
        }

        // 4. Cảnh báo trên đường
        val alertLayout = hudConfig.layoutOf(HudWidgetId.ROAD_ALERTS)
        if (alertLayout.visible) {
            val alertLabel = when (mapState.obstacleVisibilityMode) {
                ObstacleVisibilityMode.DYNAMIC_NEARBY ->
                    "Động ≤${GeoMath.formatShortRadius(mapState.dynamicAlertRadiusMeters)} (${mapState.obstacles.size}/${mapState.totalObstacleCount})"
                ObstacleVisibilityMode.SHOW_ALL -> "Cảnh báo (${mapState.obstacles.size})"
                ObstacleVisibilityMode.OFF -> "Cảnh báo: Tắt"
            }
            val alertIcon = when (mapState.obstacleVisibilityMode) {
                ObstacleVisibilityMode.DYNAMIC_NEARBY -> Icons.Default.NearMe
                ObstacleVisibilityMode.SHOW_ALL -> Icons.Default.NotificationsActive
                ObstacleVisibilityMode.OFF -> Icons.Default.NotificationsOff
            }
            val alertTint = when (mapState.obstacleVisibilityMode) {
                ObstacleVisibilityMode.DYNAMIC_NEARBY -> Color(0xFF38BDF8)
                ObstacleVisibilityMode.SHOW_ALL -> Color(0xFFFB923C)
                ObstacleVisibilityMode.OFF -> Color(0xFF94A3B8)
            }
            val alertBg = when (mapState.obstacleVisibilityMode) {
                ObstacleVisibilityMode.DYNAMIC_NEARBY -> Color(0xFF0C4A6E).copy(alpha = 0.94f)
                ObstacleVisibilityMode.SHOW_ALL -> Color(0xFF7C2D12).copy(alpha = 0.94f)
                ObstacleVisibilityMode.OFF -> Color(0xFF1E293B).copy(alpha = 0.92f)
            }

            DraggableResizableHudSlot(
                widgetId = HudWidgetId.ROAD_ALERTS,
                layout = alertLayout,
                maxWidthPx = maxWidthPx,
                maxHeightPx = maxHeightPx,
                isEditMode = hudConfig.isEditLayoutMode,
                alwaysAllowDirectManipulation = false,
                onMove = onMoveWidget,
                onScale = onScaleWidget
            ) {
                HudPillChip(
                    icon = alertIcon,
                    iconTint = alertTint,
                    backgroundColor = alertBg,
                    text = alertLabel,
                    onClick = if (hudConfig.isEditLayoutMode) onOpenHudWindowManager else onOpenAlertVisibilityDialog
                )
            }
        }

        // 5. Báo Pin • Sóng • Độ rung
        val statusLayout = hudConfig.layoutOf(HudWidgetId.SYSTEM_STATUS)
        if (statusLayout.visible) {
            DraggableResizableHudSlot(
                widgetId = HudWidgetId.SYSTEM_STATUS,
                layout = statusLayout,
                maxWidthPx = maxWidthPx,
                maxHeightPx = maxHeightPx,
                isEditMode = hudConfig.isEditLayoutMode,
                alwaysAllowDirectManipulation = false,
                onMove = onMoveWidget,
                onScale = onScaleWidget
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF0F172A).copy(alpha = 0.90f),
                    border = BorderStroke(1.dp, Color(0xFF334155))
                ) {
                    Text(
                        text = "${safetyState.vibrationLevel.labelVn} • Pin ${healthState.batteryPercent}% • Sóng ${healthState.cellularSignalLevel}/4",
                        color = Color(0xFFFDE047),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // 6. Ô Tốc độ + Báo động tốc độ xe máy tại Việt Nam
        // BUG-017: Chỉ cho phép kéo di chuyển / chỉnh cỡ khi bật chế độ chỉnh bố cục để tránh chạm nhầm khi chạy xe!
        val speedLayout = hudConfig.layoutOf(HudWidgetId.SPEEDOMETER)
        if (speedLayout.visible) {
            DraggableResizableHudSlot(
                widgetId = HudWidgetId.SPEEDOMETER,
                layout = speedLayout,
                maxWidthPx = maxWidthPx,
                maxHeightPx = maxHeightPx,
                isEditMode = hudConfig.isEditLayoutMode,
                alwaysAllowDirectManipulation = false,
                onMove = onMoveWidget,
                onScale = onScaleWidget
            ) {
                VietnamMotoSpeedometerCard(
                    speedKmh = speedKmh,
                    speedLimitKmh = speedLimit,
                    isOverSpeed = isOverSpeed,
                    isNearLimit = isNearLimit,
                    isAutoSpeedActive = isAutoSpeedActive,
                    isTerrainSlowdown = rideProgress.isTerrainSpeedSlowdown,
                    onTapLimitSign = onCycleSpeedLimit
                )
            }
        }
    }
}

@Composable
private fun VietnamMotoSpeedometerCard(
    speedKmh: Int,
    speedLimitKmh: Int,
    isOverSpeed: Boolean,
    isNearLimit: Boolean,
    isAutoSpeedActive: Boolean,
    isTerrainSlowdown: Boolean,
    onTapLimitSign: () -> Unit
) {
    var flashToggle by remember { mutableStateOf(false) }
    LaunchedEffect(isOverSpeed) {
        if (isOverSpeed) {
            while (true) {
                flashToggle = !flashToggle
                delay(450L)
            }
        } else {
            flashToggle = false
        }
    }

    val cardBg by animateColorAsState(
        targetValue = when {
            isOverSpeed && flashToggle -> Color(0xFFDC2626)
            isOverSpeed -> Color(0xFF991B1B)
            isNearLimit -> Color(0xFF713F12).copy(alpha = 0.94f)
            else -> Color(0xFF0F172A).copy(alpha = 0.92f)
        },
        label = "speed_bg"
    )
    val borderColor = when {
        isOverSpeed -> Color(0xFFFDE047)
        isNearLimit -> Color(0xFFFACC15)
        else -> Color(0xFF38BDF8).copy(alpha = 0.7f)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = BorderStroke(if (isOverSpeed) 2.dp else 1.2.dp, borderColor),
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "$speedKmh",
                    color = if (isOverSpeed) Color.White else if (isNearLimit) Color(0xFFFDE047) else Color(0xFF38BDF8),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                    lineHeight = 24.sp
                )
                Text(
                    text = if (isOverSpeed) "QUÁ TỐC!" else "km/h",
                    color = if (isOverSpeed) Color(0xFFFDE047) else Color(0xFFCBD5E1),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            // Biển tròn giới hạn tốc độ kiểu Việt Nam (bấm 1 chạm đổi nhanh tay 40 -> 50 -> 60 -> 70 km/h)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .background(Color.White, CircleShape)
                        .border(3.5.dp, Color(0xFFDC2626), CircleShape)
                        .clickable(onClick = onTapLimitSign),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "$speedLimitKmh",
                        color = Color(0xFF0F172A),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                if (isAutoSpeedActive) {
                    Text(
                        text = if (isTerrainSlowdown) "ĐÈO/CUA" else "AUTO",
                        color = if (isTerrainSlowdown) Color(0xFFFDE047) else Color(0xFF4ADE80),
                        fontSize = 7.5.sp,
                        fontWeight = FontWeight.Black,
                        lineHeight = 8.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun HudPillChip(
    icon: ImageVector,
    iconTint: Color,
    backgroundColor: Color,
    text: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = backgroundColor,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
        shadowElevation = 3.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = text,
                tint = iconTint,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = text,
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DraggableResizableHudSlot(
    widgetId: HudWidgetId,
    layout: HudWidgetLayout,
    maxWidthPx: Float,
    maxHeightPx: Float,
    isEditMode: Boolean,
    alwaysAllowDirectManipulation: Boolean,
    onMove: (HudWidgetId, Float, Float) -> Unit,
    onScale: (HudWidgetId, Float) -> Unit,
    content: @Composable () -> Unit
) {
    val canManipulate = isEditMode || alwaysAllowDirectManipulation
    var localXFrac by remember(widgetId, layout.offsetXFraction) { mutableFloatStateOf(layout.offsetXFraction) }
    var localYFrac by remember(widgetId, layout.offsetYFraction) { mutableFloatStateOf(layout.offsetYFraction) }
    var localScale by remember(widgetId, layout.scale) { mutableFloatStateOf(layout.scale) }

    // BUG-017: Đọc localXFrac/localYFrac/localScale BÊN TRONG lambda offset {} & graphicsLayer {}
    // để việc kéo chỉ chạy ở pha layout/draw (60fps), tuyệt đối KHÔNG kích hoạt recompose bản đồ osmdroid!
    Box(
        modifier = Modifier
            .offset {
                IntOffset(
                    x = (localXFrac * maxWidthPx).roundToInt(),
                    y = (localYFrac * maxHeightPx).roundToInt()
                )
            }
            .graphicsLayer {
                scaleX = localScale
                scaleY = localScale
                transformOrigin = TransformOrigin(0f, 0f)
            }
            .then(
                if (isEditMode) {
                    Modifier.border(
                        width = 1.5.dp,
                        color = Color(0xFF38BDF8),
                        shape = RoundedCornerShape(13.dp)
                    )
                } else {
                    Modifier
                }
            )
            .then(
                if (canManipulate) {
                    Modifier.pointerInput(widgetId, canManipulate, maxWidthPx, maxHeightPx) {
                        detectDragGestures(
                            onDragEnd = { onMove(widgetId, localXFrac, localYFrac) },
                            onDragCancel = { onMove(widgetId, localXFrac, localYFrac) }
                        ) { change, dragAmount ->
                            change.consume()
                            localXFrac = (localXFrac + (dragAmount.x * localScale) / maxWidthPx).coerceIn(0f, 0.84f)
                            localYFrac = (localYFrac + (dragAmount.y * localScale) / maxHeightPx).coerceIn(0f, 0.84f)
                        }
                    }
                } else {
                    Modifier
                }
            )
    ) {
        content()

        // Tay nắm kéo phóng to / thu nhỏ ở góc phải dưới (luôn hiện trên Ô Tốc độ & hiện trên mọi ô khi ở chế độ chỉnh bố cục)
        if (canManipulate) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 6.dp, y = 6.dp)
                    .size(20.dp)
                    .background(
                        if (isEditMode) Color(0xFF0284C7) else Color(0xFF334155).copy(alpha = 0.88f),
                        CircleShape
                    )
                    .border(1.dp, Color.White.copy(alpha = 0.85f), CircleShape)
                    .pointerInput(widgetId, canManipulate) {
                        detectDragGestures(
                            onDragEnd = { onScale(widgetId, localScale) },
                            onDragCancel = { onScale(widgetId, localScale) }
                        ) { change, dragAmount ->
                            change.consume()
                            val delta = (dragAmount.x + dragAmount.y) / 220f
                            localScale = (localScale + delta).coerceIn(MapHudConfig.MIN_SCALE, MapHudConfig.MAX_SCALE)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.ZoomOutMap,
                    contentDescription = "Kéo để phóng to / thu nhỏ ô",
                    tint = Color.White,
                    modifier = Modifier.size(11.dp)
                )
            }
        }
    }
}

/**
 * Cửa sổ quản lý toàn bộ HUD (Windows Control Panel):
 * - Bật / tắt từng ô chức năng (Chọn tuyến, Lộ trình, Đường phố, Cảnh báo, Pin/Sóng, Ô Tốc độ).
 * - Tăng giảm kích thước từng ô bằng thanh trượt hoặc nút +/- (75% - 180%).
 * - Bật chế độ kéo thả trực tiếp vị trí & kích thước từng ô ngay trên màn hình bản đồ.
 * - Cấu hình Báo động tốc độ xe máy tại Việt Nam (40 / 50 / 60 / 70 km/h hoặc tùy chỉnh).
 * - Nút Reset mặc định toàn bộ cửa sổ & bố cục.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HudWindowManagerDialog(
    hudConfig: MapHudConfig,
    autoSpeedNoteVn: String = "",
    activeAutoSpeedLimitKmh: Int? = null,
    onDismiss: () -> Unit,
    onToggleEditLayoutMode: (Boolean) -> Unit,
    onToggleShowTopHeaderBar: (Boolean) -> Unit,
    onToggleAutoSpeedLimit: (Boolean) -> Unit,
    onSetMapButtonScale: (Float) -> Unit,
    onSetMapButtonOpacity: (Float) -> Unit,
    onToggleWidgetVisible: (HudWidgetId, Boolean) -> Unit,
    onScaleWidget: (HudWidgetId, Float) -> Unit,
    onSetSpeedLimitKmh: (Int) -> Unit,
    onToggleSpeedAlertSound: (Boolean) -> Unit,
    onResetDefault: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 680.dp),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF0F172A),
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Header + Nút Reset mặc định
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        tint = Color(0xFF38BDF8)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Cửa sổ Tùy biến HUD",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.sp,
                        color = Color.White,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = onResetDefault,
                        border = BorderStroke(1.dp, Color(0xFFF59E0B))
                    ) {
                        Icon(
                            imageVector = Icons.Default.RestartAlt,
                            contentDescription = "Reset mặc định",
                            tint = Color(0xFFFACC15),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Reset", fontSize = 11.sp, color = Color(0xFFFACC15), fontWeight = FontWeight.Bold)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Đóng", tint = Color.White)
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 1. Nút bật chế độ Kéo thả / Phóng to trực tiếp trên bản đồ
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E3A5F))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.OpenWith,
                                contentDescription = null,
                                tint = Color(0xFF38BDF8),
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Kéo di chuyển & phóng to trên bản đồ",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Bật để tự do kéo vị trí và kéo góc phóng to/thu nhỏ từng ô ngay trên map",
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 10.sp
                                )
                            }
                            Switch(
                                checked = hudConfig.isEditLayoutMode,
                                onCheckedChange = { enabled ->
                                    onToggleEditLayoutMode(enabled)
                                    if (enabled) onDismiss()
                                }
                            )
                        }
                    }

                    // 1b. Tùy chọn Ẩn / Hiện Thanh tiêu đề trên cùng (BUG-001)
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Hiển thị thanh tiêu đề phía trên",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Tắt để bản đồ thoáng tối đa (vẫn mở được mọi chức năng qua nút Menu ☰)",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 10.sp
                                )
                            }
                            Switch(
                                checked = hudConfig.showTopHeaderBar,
                                onCheckedChange = onToggleShowTopHeaderBar
                            )
                        }
                    }

                    // 1c. Chỉnh kích thước & độ trong suốt các nút điều khiển bản đồ (BUG-021)
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Nút điều khiển bản đồ (Cỡ & Độ mờ)",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Cỡ nút: ${(hudConfig.mapButtonScale * 100).roundToInt()}%",
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 11.sp,
                                    modifier = Modifier.width(86.dp)
                                )
                                Slider(
                                    value = hudConfig.mapButtonScale,
                                    onValueChange = onSetMapButtonScale,
                                    valueRange = MapHudConfig.MIN_BUTTON_SCALE..MapHudConfig.MAX_BUTTON_SCALE,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Độ rõ: ${(hudConfig.mapButtonOpacity * 100).roundToInt()}%",
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 11.sp,
                                    modifier = Modifier.width(86.dp)
                                )
                                Slider(
                                    value = hudConfig.mapButtonOpacity,
                                    onValueChange = onSetMapButtonOpacity,
                                    valueRange = MapHudConfig.MIN_BUTTON_OPACITY..MapHudConfig.MAX_BUTTON_OPACITY,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    // 2. Cấu hình Báo động tốc độ xe máy tại Việt Nam
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Speed,
                                    contentDescription = null,
                                    tint = Color(0xFFFB923C),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Báo động tốc độ xe máy (Việt Nam)",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                val displayLimit = if (hudConfig.autoSpeedLimitEnabled && activeAutoSpeedLimitKmh != null) {
                                    activeAutoSpeedLimitKmh
                                } else {
                                    hudConfig.speedLimitKmh
                                }
                                Text(
                                    text = if (hudConfig.autoSpeedLimitEnabled) "AUTO $displayLimit km/h" else "$displayLimit km/h",
                                    color = if (hudConfig.autoSpeedLimitEnabled) Color(0xFF4ADE80) else Color(0xFFFACC15),
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 13.sp
                                )
                            }

                            // Công tắc Tự động nhảy giới hạn tốc độ theo tuyến đường cho xe máy VN
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFF0F172A), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Tự động nhảy theo tuyến đường (Xe máy)",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = if (hudConfig.autoSpeedLimitEnabled && autoSpeedNoteVn.isNotBlank()) {
                                            "$autoSpeedNoteVn • Luôn ưu tiên biển báo thực tế"
                                        } else {
                                            "Tự đổi 40/50/60/70 km/h theo Quốc lộ, Nội đô & hạ 40 km/h trước cua gắt"
                                        },
                                        color = Color(0xFF94A3B8),
                                        fontSize = 10.sp
                                    )
                                }
                                Switch(
                                    checked = hudConfig.autoSpeedLimitEnabled,
                                    onCheckedChange = onToggleAutoSpeedLimit
                                )
                            }

                            Text(
                                text = "Hoặc bấm chọn tay theo Thông tư 38/2024/TT-BGTVT (chạm sẽ chuyển sang chỉnh tay):",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp
                            )

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                VnMotoSpeedPreset.entries.forEach { preset ->
                                    val selected = hudConfig.speedLimitKmh == preset.speedKmh
                                    Button(
                                        onClick = { onSetSpeedLimitKmh(preset.speedKmh) },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (selected) Color(0xFFDC2626) else Color(0xFF334155)
                                        )
                                    ) {
                                        Text(
                                            text = preset.shortLabelVn,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                    }
                                }
                            }

                            val activePresetDesc = VnMotoSpeedPreset.entries
                                .firstOrNull { it.speedKmh == hudConfig.speedLimitKmh }?.detailVn
                                ?: "Ngưỡng tốc độ tùy chỉnh (${hudConfig.speedLimitKmh} km/h)"
                            Text(
                                text = "• $activePresetDesc",
                                color = Color(0xFF38BDF8),
                                fontSize = 11.sp
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OutlinedButton(onClick = { onSetSpeedLimitKmh(hudConfig.speedLimitKmh - 5) }) {
                                        Text("-5", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                    OutlinedButton(onClick = { onSetSpeedLimitKmh(hudConfig.speedLimitKmh + 5) }) {
                                        Text("+5", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Còi bíp", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Switch(
                                        checked = hudConfig.speedAlertSoundEnabled,
                                        onCheckedChange = onToggleSpeedAlertSound
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = Color(0xFF334155))

                    // 3. Danh sách bật/tắt & chỉnh kích thước từng ô widget
                    Text(
                        text = "Bật / Tắt & Độ lớn từng ô hiển thị",
                        color = Color(0xFFCBD5E1),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )

                    HudWidgetId.entries.forEach { widgetId ->
                        val layout = hudConfig.layoutOf(widgetId)
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = widgetId.titleVn,
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = widgetId.subtitleVn,
                                            color = Color(0xFF94A3B8),
                                            fontSize = 10.sp
                                        )
                                    }
                                    Switch(
                                        checked = layout.visible,
                                        onCheckedChange = { onToggleWidgetVisible(widgetId, it) }
                                    )
                                }

                                if (layout.visible) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        IconButton(
                                            onClick = { onScaleWidget(widgetId, layout.scale - 0.1f) },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.Remove,
                                                contentDescription = "Thu nhỏ ô",
                                                tint = Color(0xFFCBD5E1),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        Slider(
                                            value = layout.scale,
                                            onValueChange = { onScaleWidget(widgetId, it) },
                                            valueRange = MapHudConfig.MIN_SCALE..MapHudConfig.MAX_SCALE,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = { onScaleWidget(widgetId, layout.scale + 0.1f) },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.Add,
                                                contentDescription = "Phóng to ô",
                                                tint = Color(0xFFCBD5E1),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        Text(
                                            text = "${(layout.scale * 100).roundToInt()}%",
                                            color = Color(0xFF38BDF8),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.width(38.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                ) {
                    Text("Xong", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
