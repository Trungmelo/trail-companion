package com.trailcompanion.vn.ui.components

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.EditLocationAlt
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.trailcompanion.vn.core.model.DynamicTrailMap
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.MapVisibleBounds
import com.trailcompanion.vn.core.model.OfflineCacheStatus
import com.trailcompanion.vn.core.model.OfflineDetailLevel
import com.trailcompanion.vn.core.model.PlaceSearchResult
import com.trailcompanion.vn.core.model.RoutePickTarget
import com.trailcompanion.vn.core.model.RoutePlannerState
import com.trailcompanion.vn.core.model.TrailTrack
import com.trailcompanion.vn.core.util.GeoMath
import com.trailcompanion.vn.map.osmdroid.OfflineTileDownloader
import kotlin.math.roundToInt

/**
 * Hộp thoại chọn nguồn nạp bản đồ:
 * 1. Nạp trực tiếp từ Files trong máy (hỗ trợ cả mục Google Drive trong trình chọn tệp Android).
 * 2. Dán link chia sẻ Google Drive (hoặc link HTTPS trực tiếp tới .gpx / .kml / .kmz).
 * 3. Nạp lại cung mẫu Đèo Prenn - Đà Lạt.
 */
@Composable
fun ImportMapSourceDialog(
    isImportingFromDrive: Boolean,
    savedDynamicMaps: List<DynamicTrailMap>,
    onDismiss: () -> Unit,
    onPickFromDeviceFiles: () -> Unit,
    onImportFromGoogleDriveLink: (String) -> Unit,
    onOpenSavedDynamicMap: (DynamicTrailMap) -> Unit,
    onDeleteSavedDynamicMap: (String) -> Unit,
    onReloadSampleTrack: () -> Unit
) {
    var driveLink by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!isImportingFromDrive) onDismiss() },
        title = {
            Text(
                text = "Nạp & Convert Bản đồ Động",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Nạp trực tiếp từ Files trong máy (và Google Drive tích hợp sẵn trong SAF)
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "1. Từ Files trong máy",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = Color(0xFF38BDF8)
                        )
                        Text(
                            text = "Chọn file .GPX, .KML, .KMZ từ máy hoặc Google Drive. App tự động tách từng route con, loại bỏ nối vòng loop & lưu offline.",
                            fontSize = 11.sp,
                            color = Color(0xFFCBD5E1)
                        )
                        Button(
                            onClick = {
                                onDismiss()
                                onPickFromDeviceFiles()
                            },
                            enabled = !isImportingFromDrive,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Chọn từ Files trong máy", fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                }

                // 2. Nạp trực tiếp từ Link chia sẻ Google Drive
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "2. Từ Link Google Drive",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = Color(0xFF4ADE80)
                        )
                        Text(
                            text = "Dán link chia sẻ Google Drive (bật 'Bất kỳ ai có liên kết') hoặc link HTTPS trực tiếp tới file GPX/KML/KMZ:",
                            fontSize = 11.sp,
                            color = Color(0xFFCBD5E1)
                        )
                        OutlinedTextField(
                            value = driveLink,
                            onValueChange = { driveLink = it },
                            enabled = !isImportingFromDrive,
                            label = { Text("Link Google Drive / URL file") },
                            placeholder = { Text("https://drive.google.com/file/d/.../view") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = { onImportFromGoogleDriveLink(driveLink) },
                            enabled = driveLink.isNotBlank() && !isImportingFromDrive,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A))
                        ) {
                            if (isImportingFromDrive) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Đang tải & convert...", color = Color.White, fontWeight = FontWeight.Bold)
                            } else {
                                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Tải & Nạp từ Google Drive", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // 3. Thư viện Bản đồ Động đã convert & lưu offline trên máy
                if (savedDynamicMaps.isNotEmpty()) {
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "3. Thư viện Bản đồ Động Offline (${savedDynamicMaps.size})",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = Color(0xFFC084FC)
                            )
                            savedDynamicMaps.forEach { savedMap ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(Color(0xFF0F172A), RoundedCornerShape(10.dp))
                                        .clickable {
                                            onDismiss()
                                            onOpenSavedDynamicMap(savedMap)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "[${savedMap.sourceFormat.badgeVn}] ${savedMap.title}",
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${savedMap.routes.size} tuyến con • ${savedMap.sharedWaypoints.size} điểm lưu ý",
                                            color = Color(0xFF94A3B8),
                                            fontSize = 11.sp
                                        )
                                    }
                                    IconButton(
                                        onClick = { onDeleteSavedDynamicMap(savedMap.id) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Xóa bản đồ đã lưu",
                                            tint = Color(0xFFF87171),
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 4. Cung mẫu Đèo Prenn - Đà Lạt
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onReloadSampleTrack()
                    },
                    enabled = !isImportingFromDrive,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Nạp cung mẫu Đèo Prenn – Đà Lạt")
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isImportingFromDrive
            ) {
                Text("Đóng")
            }
        }
    )
}

/**
 * Hộp thoại chọn Route con bên trong gói DynamicTrailMap đã convert từ KMZ/KML/GPX:
 * - Tách riêng từng cung nhỏ (Folder / Placemark), không nối loop.
 * - Bật/tắt chế độ xem tổng quan tất cả các tuyến cùng lúc.
 * - Bổ sung cao độ 4 màu (nếu file KMZ thiếu cao độ) & đẩy sang Trình lập lộ trình để thêm điểm dừng.
 */
@Composable
fun DynamicRouteSelectorDialog(
    dynamicMap: DynamicTrailMap,
    selectedRouteIndex: Int,
    showAllRoutesOverview: Boolean,
    isEnrichingElevation: Boolean,
    onDismiss: () -> Unit,
    onSelectRoute: (Int) -> Unit,
    onToggleShowAllOverview: (Boolean) -> Unit,
    onEnrichSelectedElevation: () -> Unit,
    onSendSelectedToRoutePlanner: () -> Unit
) {
    val selectedRoute = dynamicMap.routes.getOrNull(selectedRouteIndex)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 660.dp),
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.AltRoute,
                        contentDescription = null,
                        tint = Color(0xFFC084FC)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = dynamicMap.title,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 15.sp,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val polyInfo = if (dynamicMap.ignoredPolygonCount > 0) {
                            " • Đã lọc bỏ ${dynamicMap.ignoredPolygonCount} vùng vòng lặp"
                        } else {
                            ""
                        }
                        Text(
                            text = "Bản đồ Động (${dynamicMap.sourceFormat.badgeVn}) • ${dynamicMap.routes.size} tuyến tách riêng$polyInfo",
                            fontSize = 11.sp,
                            color = Color(0xFF94A3B8)
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Đóng", tint = Color.White)
                    }
                }

                if (dynamicMap.routes.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF1E293B), RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Xem tổng quan tất cả các tuyến",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Vẽ từng nhánh bằng màu riêng, không nối điểm đầu-cuối giữa các tuyến",
                                color = Color(0xFF94A3B8),
                                fontSize = 10.sp
                            )
                        }
                        Switch(
                            checked = showAllRoutesOverview,
                            onCheckedChange = onToggleShowAllOverview
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(dynamicMap.routes.indices.toList()) { idx ->
                        val route = dynamicMap.routes[idx]
                        val isSelected = idx == selectedRouteIndex
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectRoute(idx)
                                    onDismiss()
                                },
                            shape = RoundedCornerShape(12.dp),
                            border = if (isSelected) BorderStroke(1.5.dp, Color(0xFFC084FC)) else null,
                            colors = CardDefaults.cardColors(
                                containerColor = if (isSelected) Color(0xFF3B1D5E) else Color(0xFF1E293B)
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .background(
                                            if (isSelected) Color(0xFFA855F7) else Color(0xFF334155),
                                            CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${idx + 1}",
                                        color = Color.White,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 12.sp
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    if (route.folderName.isNotBlank()) {
                                        Text(
                                            text = "📁 ${route.folderName}",
                                            color = Color(0xFF38BDF8),
                                            fontSize = 10.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = route.name,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val altText = if (route.hasElevationData) {
                                        "Cao nhất ${route.maxAltitudeMeters.roundToInt()}m"
                                    } else {
                                        "Chưa có cao độ"
                                    }
                                    val segText = if (route.segments.size > 1) {
                                        " • ${route.segments.size} đoạn rời"
                                    } else {
                                        ""
                                    }
                                    Text(
                                        text = "${GeoMath.formatDistance(route.totalDistanceMeters)} • $altText$segText • ${route.predictedHazards.size} cảnh báo",
                                        color = Color(0xFFCBD5E1),
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = Color(0xFF334155))

                // Hành động cho tuyến đang chọn: Nạp cao độ 4 màu + Chỉnh sửa động trong Route Planner
                if (selectedRoute != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!selectedRoute.hasElevationData) {
                            OutlinedButton(
                                onClick = onEnrichSelectedElevation,
                                enabled = !isEnrichingElevation,
                                modifier = Modifier.weight(1f)
                            ) {
                                if (isEnrichingElevation) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Đang nạp...", fontSize = 11.sp)
                                } else {
                                    Icon(Icons.Default.Terrain, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Nạp cao độ", fontSize = 11.sp)
                                }
                            }
                        }

                        Button(
                            onClick = {
                                onSendSelectedToRoutePlanner()
                                onDismiss()
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                        ) {
                            Icon(Icons.Default.EditLocationAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Sửa điểm trên tuyến", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Trình tìm kiếm địa điểm & lập lộ trình nhiều điểm dừng tương tự Google Maps:
 * - Chọn Điểm bắt đầu (A) (tìm kiếm / vị trí GPS hiện tại / chấm trực tiếp lên bản đồ).
 * - Gắn thêm nhiều Điểm dừng ở giữa (1, 2, 3...) có nút lên/xuống đổi thứ tự & nút xóa.
 * - Chọn Điểm kết thúc (Đích) và đảo chiều lộ trình nhanh.
 */
@Composable
fun RoutePlannerDialog(
    state: RoutePlannerState,
    onDismiss: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onRunSearch: () -> Unit,
    onSelectTarget: (RoutePickTarget, Int?) -> Unit,
    onSelectSearchResult: (PlaceSearchResult) -> Unit,
    onUseMyLocationAsStart: () -> Unit,
    onAddIntermediateStopClick: () -> Unit,
    onRemoveIntermediateStop: (Int) -> Unit,
    onMoveIntermediateStop: (Int, Int) -> Unit,
    onSwapStartAndDestination: () -> Unit,
    onPickOnMapForTarget: (RoutePickTarget, Int?) -> Unit,
    onClearAllStops: () -> Unit,
    onBuildRoute: () -> Unit,
    onBuildOfflineStraightLineRoute: () -> Unit = {}
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val dialogView = LocalView.current

    // BUG-012: Dùng trực tiếp InputMethodManager trên Window token của chính Dialog
    // để đảm bảo bàn phím luôn đóng triệt để trên Android 12+ (tránh lỗi Dialog khác Window của Activity)
    val dismissDialogKeyboard = {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        val imm = dialogView.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(dialogView.windowToken, 0)
    }
    val hideKeyboardAndSearch = {
        dismissDialogKeyboard()
        onRunSearch()
    }

    LaunchedEffect(state.searchResults) {
        if (state.searchResults.isNotEmpty()) {
            dismissDialogKeyboard()
        }
    }
    Dialog(
        onDismissRequest = { if (!state.isBuildingRoute) onDismiss() },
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
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Directions,
                        contentDescription = null,
                        tint = Color(0xFF38BDF8)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Tìm địa điểm & Lập lộ trình",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 16.sp,
                        color = Color.White,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onSwapStartAndDestination) {
                        Icon(
                            imageVector = Icons.Default.SwapVert,
                            contentDescription = "Đảo chiều điểm đầu và điểm cuối",
                            tint = Color(0xFF38BDF8)
                        )
                    }
                    IconButton(onClick = onClearAllStops) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = "Xóa toàn bộ điểm đã chọn",
                            tint = Color(0xFF94A3B8)
                        )
                    }
                    IconButton(onClick = onDismiss, enabled = !state.isBuildingRoute) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Đóng",
                            tint = Color.White
                        )
                    }
                }

                // Danh sách điểm đầu -> các điểm ở giữa -> điểm cuối
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Điểm đầu (A)
                    StopSlotCard(
                        badgeText = "A",
                        badgeColor = Color(0xFF16A34A),
                        label = "Điểm bắt đầu",
                        valueText = state.start?.name,
                        placeholder = "Chạm để tìm hoặc chọn vị trí hiện tại...",
                        isSelected = state.activeTarget == RoutePickTarget.START,
                        onClick = { onSelectTarget(RoutePickTarget.START, null) },
                        trailingActions = {
                            IconButton(
                                onClick = onUseMyLocationAsStart,
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MyLocation,
                                    contentDescription = "Dùng vị trí hiện tại",
                                    tint = Color(0xFF38BDF8),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = { onPickOnMapForTarget(RoutePickTarget.START, null) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AddLocationAlt,
                                    contentDescription = "Chấm điểm bắt đầu trên bản đồ",
                                    tint = Color(0xFF4ADE80),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    )

                    // Các điểm dừng ở giữa (1, 2, ...)
                    state.intermediates.forEachIndexed { idx, stop ->
                        val isEditingThis =
                            state.activeTarget == RoutePickTarget.INTERMEDIATE &&
                                state.activeIntermediateIndex == idx
                        StopSlotCard(
                            badgeText = "${idx + 1}",
                            badgeColor = Color(0xFF0284C7),
                            label = "Điểm dừng ở giữa #${idx + 1}",
                            valueText = stop.name,
                            placeholder = "Chọn điểm dừng...",
                            isSelected = isEditingThis,
                            onClick = { onSelectTarget(RoutePickTarget.INTERMEDIATE, idx) },
                            trailingActions = {
                                if (idx > 0) {
                                    IconButton(
                                        onClick = { onMoveIntermediateStop(idx, idx - 1) },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.KeyboardArrowUp,
                                            contentDescription = "Đưa lên trước",
                                            tint = Color(0xFFCBD5E1),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                if (idx < state.intermediates.lastIndex) {
                                    IconButton(
                                        onClick = { onMoveIntermediateStop(idx, idx + 1) },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.KeyboardArrowDown,
                                            contentDescription = "Đưa xuống sau",
                                            tint = Color(0xFFCBD5E1),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { onRemoveIntermediateStop(idx) },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Xóa điểm giữa này",
                                        tint = Color(0xFFF87171),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        )
                    }

                    // Nút thêm điểm dừng ở giữa (giống Google Maps "Add stop")
                    val isAddingNewMid =
                        state.activeTarget == RoutePickTarget.INTERMEDIATE &&
                            state.activeIntermediateIndex == null
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = onAddIntermediateStopClick,
                            border = BorderStroke(
                                width = if (isAddingNewMid) 1.5.dp else 1.dp,
                                color = if (isAddingNewMid) Color(0xFF38BDF8) else Color(0xFF475569)
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = null,
                                tint = Color(0xFF38BDF8),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Thêm điểm ở giữa",
                                fontSize = 12.sp,
                                color = if (isAddingNewMid) Color(0xFF38BDF8) else Color.White,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        OutlinedButton(
                            onClick = { onPickOnMapForTarget(RoutePickTarget.INTERMEDIATE, null) },
                            border = BorderStroke(1.dp, Color(0xFF475569))
                        ) {
                            Icon(
                                imageVector = Icons.Default.AddLocationAlt,
                                contentDescription = "Chấm điểm giữa trên bản đồ",
                                tint = Color(0xFF38BDF8),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Chấm map", fontSize = 11.sp, color = Color(0xFFCBD5E1))
                        }
                    }

                    // Điểm cuối (Đích)
                    StopSlotCard(
                        badgeText = "B",
                        badgeColor = Color(0xFFDC2626),
                        label = "Điểm kết thúc (Đích)",
                        valueText = state.destination?.name,
                        placeholder = "Chạm để tìm điểm đến...",
                        isSelected = state.activeTarget == RoutePickTarget.DESTINATION,
                        onClick = { onSelectTarget(RoutePickTarget.DESTINATION, null) },
                        trailingActions = {
                            IconButton(
                                onClick = { onPickOnMapForTarget(RoutePickTarget.DESTINATION, null) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AddLocationAlt,
                                    contentDescription = "Chấm điểm cuối trên bản đồ",
                                    tint = Color(0xFFF87171),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    )
                }

                HorizontalDivider(color = Color(0xFF334155))

                // Ô tìm kiếm địa điểm cho ô đang chọn
                val activeTargetLabel = when (state.activeTarget) {
                    RoutePickTarget.START -> "Điểm bắt đầu (A)"
                    RoutePickTarget.DESTINATION -> "Điểm kết thúc (Đích)"
                    RoutePickTarget.INTERMEDIATE -> {
                        val idx = state.activeIntermediateIndex
                        if (idx != null) "Điểm dừng ở giữa #${idx + 1}" else "Điểm dừng ở giữa mới"
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = state.searchQuery,
                        onValueChange = onSearchQueryChange,
                        label = { Text("Tìm địa điểm cho: $activeTargetLabel", fontSize = 12.sp) },
                        placeholder = { Text("VD: Đèo Prenn, Hồ Xuân Hương, 11.94, 108.45") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { hideKeyboardAndSearch() }),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = hideKeyboardAndSearch,
                        enabled = !state.isSearching,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7)),
                        modifier = Modifier.height(54.dp)
                    ) {
                        if (state.isSearching) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                        } else {
                            Icon(Icons.Default.Search, contentDescription = "Tìm kiếm", tint = Color.White)
                        }
                    }
                }

                // Thông báo lỗi nếu có
                state.errorMessage?.let { err ->
                    Text(
                        text = err,
                        color = Color(0xFFFDE047),
                        fontSize = 12.sp
                    )
                }

                // Danh sách kết quả tìm kiếm (BUG-012: ẩn bàn phím ngay khi chọn kết quả)
                if (state.searchResults.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 190.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(state.searchResults, key = { it.id }) { place ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        dismissDialogKeyboard()
                                        onSelectSearchResult(place)
                                    },
                                shape = RoundedCornerShape(10.dp),
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Place,
                                        contentDescription = null,
                                        tint = Color(0xFF38BDF8),
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = place.name,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = place.displayAddress,
                                            color = Color(0xFF94A3B8),
                                            fontSize = 11.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Nút xác nhận vẽ lộ trình
                val canBuild = state.start != null && state.destination != null && !state.isBuildingRoute
                val stopCount = state.allOrderedStops.size

                // BUG-003: Khi mất mạng không tính được đường bộ, hiện nút riêng để người dùng chủ động chọn vẽ Đường chim bay (nét đứt)
                if (state.canDrawOfflineStraightLine && canBuild) {
                    OutlinedButton(
                        onClick = {
                            dismissDialogKeyboard()
                            onBuildOfflineStraightLineRoute()
                        },
                        border = BorderStroke(1.5.dp, Color(0xFFEC4899)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                    ) {
                        Text(
                            text = "✈ Vẽ Đường chim bay (Offline — nét đứt)",
                            color = Color(0xFFF472B6),
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 13.sp
                        )
                    }
                }

                Button(
                    onClick = {
                        dismissDialogKeyboard()
                        onBuildRoute()
                    },
                    enabled = canBuild,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A))
                ) {
                    if (state.isBuildingRoute) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Đang tính lộ trình & cao độ...", color = Color.White, fontWeight = FontWeight.Bold)
                    } else {
                        Icon(Icons.Default.Directions, contentDescription = null, tint = Color.White)
                        Spacer(modifier = Modifier.width(8.dp))
                        val label = if (stopCount >= 2) {
                            "Vẽ lộ trình ($stopCount điểm)"
                        } else {
                            "Chọn Điểm đầu & Điểm cuối để vẽ"
                        }
                        Text(label, color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun StopSlotCard(
    badgeText: String,
    badgeColor: Color,
    label: String,
    valueText: String?,
    placeholder: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    trailingActions: @Composable () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        border = if (isSelected) BorderStroke(1.5.dp, Color(0xFF38BDF8)) else null,
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) Color(0xFF1E3A5F) else Color(0xFF1E293B)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .background(badgeColor, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = badgeText,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    fontSize = 10.sp,
                    color = Color(0xFF94A3B8)
                )
                Text(
                    text = valueText ?: placeholder,
                    fontSize = 13.sp,
                    fontWeight = if (valueText != null) FontWeight.Bold else FontWeight.Normal,
                    color = if (valueText != null) Color.White else Color(0xFF64748B),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            trailingActions()
        }
    }
}

/**
 * Hộp thoại tải & quản lý bản đồ Offline (SUG-002, BUG-005 & BUG-025):
 * - Hỗ trợ tự chọn BẤT KỲ vùng nào bằng cách kéo/zoom bản đồ tới vùng đó rồi bấm "Vùng đang xem trên màn hình".
 * - Cho chọn mức chi tiết (Z11–15 / Z11–16 chạy xe / Z11–17 siêu nét đọc rõ tên đường) kèm dung lượng MB ước tính.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OfflineMapDownloadDialog(
    activeTrack: TrailTrack?,
    myLocation: GeoPoint3D?,
    visibleMapBounds: MapVisibleBounds?,
    hasNetworkConnection: Boolean,
    status: OfflineCacheStatus,
    onDismiss: () -> Unit,
    onDownloadArea: (OfflineTileDownloader.OfflineAreaBounds, Boolean) -> Unit,
    onCancelDownload: () -> Unit,
    onClearCache: () -> Unit
) {
    var includeBothStyles by remember { mutableStateOf(true) }
    var selectedDetail by remember { mutableStateOf(OfflineDetailLevel.RIDING) }
    val stylesMultiplier = if (includeBothStyles) 2 else 1

    val quickAreas = remember(
        activeTrack?.id,
        myLocation?.latitude,
        myLocation?.longitude,
        visibleMapBounds,
        selectedDetail
    ) {
        buildList {
            visibleMapBounds?.let { vis ->
                add(OfflineTileDownloader.boundsForVisibleScreen(vis, selectedDetail))
            }
            activeTrack?.let { track ->
                OfflineTileDownloader.boundsForTrack(track, selectedDetail)?.let { add(it) }
            }
            myLocation?.let { loc ->
                add(OfflineTileDownloader.boundsAroundPoint(loc, detailLevel = selectedDetail))
            }
            addAll(OfflineTileDownloader.presetRegionsVn.map { it.copy(maxZoom = selectedDetail.maxZoom) })
        }
    }

    Dialog(
        onDismissRequest = { if (!status.isDownloading) onDismiss() },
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudDownload,
                        contentDescription = null,
                        tint = Color(0xFF38BDF8)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Bản đồ Offline",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 16.sp,
                            color = Color.White
                        )
                        Text(
                            text = "Bộ đệm hiện lưu: ${String.format("%.1f", status.cacheSizeMb)} MB / 250 MB",
                            fontSize = 11.sp,
                            color = Color(0xFF94A3B8)
                        )
                    }
                    IconButton(onClick = onDismiss, enabled = !status.isDownloading) {
                        Icon(Icons.Default.Close, contentDescription = "Đóng", tint = Color.White)
                    }
                }

                if (!hasNetworkConnection) {
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF7C2D12))
                    ) {
                        Text(
                            text = "⚠ Thiết bị đang Offline: chỉ những vùng bạn đã xem qua hoặc đã tải sẵn mới hiển thị chi tiết. Vùng chưa tải sẽ hiện ô lưới trống cho tới khi có mạng.",
                            color = Color(0xFFFDE047),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF1E293B), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Tải cả 2 lớp (Đường phố + Địa hình Topo)",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Mức chi tiết Z11–${selectedDetail.maxZoom}, xem mượt cả 2 lớp khi mất sóng",
                            color = Color(0xFF94A3B8),
                            fontSize = 10.sp
                        )
                    }
                    Switch(
                        checked = includeBothStyles,
                        enabled = !status.isDownloading,
                        onCheckedChange = { includeBothStyles = it }
                    )
                }

                // Chọn mức độ chi tiết Zoom (BUG-025) để đọc rõ tên đường khi zoom gần lúc offline
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Độ nét bản đồ tải về (kéo map tới bất kỳ vùng nào để tải tự do):",
                        color = Color(0xFFCBD5E1),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OfflineDetailLevel.entries.forEach { level ->
                            val isSelected = selectedDetail == level
                            Button(
                                onClick = { selectedDetail = level },
                                enabled = !status.isDownloading,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isSelected) Color(0xFF0284C7) else Color(0xFF334155)
                                )
                            ) {
                                Text(
                                    text = level.titleVn,
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                if (status.isDownloading) {
                    val progressFrac = if (status.progressTotal > 0) {
                        (status.progressCurrent.toFloat() / status.progressTotal.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E3A5F))
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = status.statusMessage.ifBlank { "Đang tải ô bản đồ..." },
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            LinearProgressIndicator(
                                progress = { progressFrac },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${status.progressCurrent} / ${status.progressTotal} ô bản đồ (${(progressFrac * 100).roundToInt()}%)",
                                    color = Color(0xFFBAE6FD),
                                    fontSize = 11.sp
                                )
                                TextButton(onClick = onCancelDownload) {
                                    Text("Dừng tải", color = Color(0xFFFCA5A5), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                } else if (status.statusMessage.isNotBlank()) {
                    Text(
                        text = status.statusMessage,
                        color = Color(0xFF4ADE80),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 310.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(quickAreas) { area ->
                        val tiles = OfflineTileDownloader.estimateTileCount(area, stylesMultiplier)
                        val estMb = OfflineTileDownloader.estimateDownloadMb(tiles)
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = area.labelVn,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Zoom ${area.minZoom}–${area.maxZoom} • ~${String.format("%.1f", estMb)} MB ($tiles ô)",
                                        color = Color(0xFF94A3B8),
                                        fontSize = 11.sp
                                    )
                                }
                                Button(
                                    onClick = { onDownloadArea(area, includeBothStyles) },
                                    enabled = !status.isDownloading && hasNetworkConnection,
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                                ) {
                                    Text("Tải", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = Color(0xFF334155))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onClearCache,
                        enabled = !status.isDownloading && status.cacheSizeMb > 0.05,
                        border = BorderStroke(1.dp, Color(0xFFEF4444))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = null,
                            tint = Color(0xFFF87171),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Xóa bộ đệm", color = Color(0xFFF87171), fontSize = 12.sp)
                    }
                    TextButton(onClick = onDismiss, enabled = !status.isDownloading) {
                        Text("Đóng", color = Color.White)
                    }
                }
            }
        }
    }
}
