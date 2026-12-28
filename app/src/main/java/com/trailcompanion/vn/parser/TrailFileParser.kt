package com.trailcompanion.vn.parser

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.trailcompanion.vn.core.model.DynamicRouteSnapshot
import com.trailcompanion.vn.core.model.DynamicTrailMap
import com.trailcompanion.vn.core.model.DynamicTrailMapSnapshot
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.TrailFormat
import com.trailcompanion.vn.core.model.TrailTrack
import com.trailcompanion.vn.core.model.TrailWaypoint
import com.trailcompanion.vn.core.util.GeoMath
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Bộ đọc & chuyển đổi bản đồ đa định dạng sang **DynamicTrailMap** (gói bản đồ động chuẩn của app):
 * - .GPX: Tách riêng từng <trk> / <rte> thành từng route nhỏ để chọn, giữ nguyên từng <trkseg> rời nhau.
 * - .KML / .KMZ:
 *   + Đọc đúng cấu trúc <Folder> -> <Placemark>, tách thành từng route nhỏ độc lập để chọn.
 *   + Tuyệt đối BỎ QUA <Polygon> và <LinearRing> (ranh giới vùng khép kín) để không tạo vòng loop giả.
 *   + Giữ riêng từng <LineString> / <gx:Track> trong <MultiGeometry> và cắt điểm đóng vòng giả nếu có.
 *   + Tối ưu điểm & hỗ trợ chuyển đổi sang Snapshot lưu offline cực nhanh.
 */
object TrailFileParser {

    private const val MAX_KMZ_UNCOMPRESSED_BYTES = 25 * 1024 * 1024 // Giới hạn 25MB chống Zip Bomb
    private const val WAYPOINT_MATCH_RADIUS_METERS = 2_500.0

    fun parseToDynamicMapFromUri(context: Context, uri: Uri): Result<DynamicTrailMap> = runCatching {
        val fileName = resolveDisplayName(context, uri) ?: uri.lastPathSegment ?: "route.gpx"
        context.contentResolver.openInputStream(uri)?.use { rawStream ->
            parseToDynamicMapFromStream(rawStream, fileName)
        } ?: error("Không thể mở tệp bản đồ đã chọn.")
    }

    fun loadSampleDalatDynamicMap(context: Context): Result<DynamicTrailMap> = runCatching {
        context.assets.open("sample_deo_prenn_dalat.gpx").use { stream ->
            parseToDynamicMapFromStream(stream, "sample_deo_prenn_dalat.gpx")
        }
    }

    fun parseToDynamicMapFromStream(inputStream: InputStream, fileName: String): DynamicTrailMap {
        val lowerName = fileName.lowercase()
        val buffered = BufferedInputStream(inputStream)
        buffered.mark(8)
        val header = ByteArray(4)
        val readBytes = buffered.read(header)
        buffered.reset()

        // Nhận diện file nén KMZ (magic bytes PK\x03\x04 hoặc đuôi .kmz)
        val isZipKmz = lowerName.endsWith(".kmz") ||
            (readBytes >= 4 && header[0] == 0x50.toByte() && header[1] == 0x4B.toByte())

        return when {
            isZipKmz -> parseKmzToDynamicMap(buffered, fileName)
            lowerName.endsWith(".kml") -> parseKmlToDynamicMap(buffered, fileName, TrailFormat.KML)
            lowerName.endsWith(".gpx") -> parseGpxToDynamicMap(buffered, fileName)
            else -> {
                val allBytes = buffered.readBytes()
                val preview = String(allBytes, 0, min(allBytes.size, 512), Charsets.UTF_8).lowercase()
                if ("<kml" in preview) {
                    parseKmlToDynamicMap(ByteArrayInputStream(allBytes), fileName, TrailFormat.KML)
                } else {
                    parseGpxToDynamicMap(ByteArrayInputStream(allBytes), fileName)
                }
            }
        }
    }

    private fun parseKmzToDynamicMap(inputStream: InputStream, fileName: String): DynamicTrailMap {
        val zis = ZipInputStream(inputStream)
        val kmlEntries = mutableListOf<Pair<String, ByteArray>>()
        var totalUncompressed = 0
        var entry = zis.nextEntry

        while (entry != null) {
            val entryName = entry.name ?: ""
            // Chống Zip-Slip & đọc các file .kml bên trong gói .kmz
            if (!entry.isDirectory && !entryName.contains("..") && entryName.lowercase().endsWith(".kml")) {
                val buffer = ByteArray(8192)
                val out = ByteArrayOutputStream()
                var count: Int
                while (zis.read(buffer).also { count = it } != -1) {
                    totalUncompressed += count
                    if (totalUncompressed > MAX_KMZ_UNCOMPRESSED_BYTES) {
                        error("Tệp KMZ vượt quá dung lượng giải nén an toàn (25MB).")
                    }
                    out.write(buffer, 0, count)
                }
                kmlEntries.add(entryName to out.toByteArray())
            }
            zis.closeEntry()
            entry = zis.nextEntry
        }

        if (kmlEntries.isEmpty()) {
            error("Không tìm thấy dữ liệu bản đồ .kml bên trong tệp KMZ.")
        }

        // Ưu tiên doc.kml nếu chỉ có 1 file; nếu có nhiều file .kml con (NetworkLink KMZ), gộp tất cả các route con
        val orderedEntries = kmlEntries.sortedBy { if (it.first.lowercase().endsWith("doc.kml")) 0 else 1 }
        if (orderedEntries.size == 1) {
            return parseKmlToDynamicMap(
                ByteArrayInputStream(orderedEntries.first().second),
                fileName,
                TrailFormat.KMZ
            )
        }

        val combinedRoutes = mutableListOf<TrailTrack>()
        val combinedWaypoints = mutableListOf<TrailWaypoint>()
        var totalIgnoredPolygons = 0
        var resolvedTitle = ""

        orderedEntries.forEach { (entryName, bytes) ->
            runCatching {
                parseKmlToDynamicMap(
                    ByteArrayInputStream(bytes),
                    entryName.substringAfterLast('/'),
                    TrailFormat.KMZ
                )
            }.onSuccess { subMap ->
                if (resolvedTitle.isBlank()) resolvedTitle = subMap.title
                combinedRoutes.addAll(subMap.routes)
                combinedWaypoints.addAll(subMap.sharedWaypoints)
                totalIgnoredPolygons += subMap.ignoredPolygonCount
            }
        }

        if (combinedRoutes.isEmpty()) {
            error("Không tìm thấy tuyến đường hợp lệ nào trong tệp KMZ.")
        }

        return DynamicTrailMap(
            id = UUID.randomUUID().toString(),
            title = resolvedTitle.ifBlank { fileName.substringBeforeLast('.') },
            sourceFormat = TrailFormat.KMZ,
            routes = combinedRoutes,
            sharedWaypoints = combinedWaypoints,
            ignoredPolygonCount = totalIgnoredPolygons
        )
    }

    private data class RawRouteCandidate(
        val name: String,
        val description: String,
        val folderName: String,
        val segments: List<List<GeoPoint3D>>
    )

    fun parseGpxToDynamicMap(inputStream: InputStream, fallbackName: String): DynamicTrailMap {
        val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }
        val parser = factory.newPullParser()
        parser.setInput(inputStream, "UTF-8")

        var docName = ""
        val routeCandidates = mutableListOf<RawRouteCandidate>()
        val waypoints = mutableListOf<TrailWaypoint>()

        var inMetadata = false
        var inTrk = false
        var inTrkSeg = false
        var inRte = false
        var inWpt = false
        var inPointTag = false

        var currentItemName = ""
        var currentItemDesc = ""
        var currentSegments = mutableListOf<MutableList<GeoPoint3D>>()
        var currentSegPoints = mutableListOf<GeoPoint3D>()

        var tempLat = 0.0
        var tempLon = 0.0
        var tempEle = 0.0
        var tempWptName = ""
        var tempWptDesc = ""

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.lowercase()) {
                        "metadata" -> inMetadata = true
                        "trk" -> {
                            inTrk = true
                            currentItemName = ""
                            currentItemDesc = ""
                            currentSegments = mutableListOf()
                        }
                        "trkseg" -> {
                            if (inTrk) {
                                inTrkSeg = true
                                currentSegPoints = mutableListOf()
                            }
                        }
                        "rte" -> {
                            inRte = true
                            currentItemName = ""
                            currentItemDesc = ""
                            currentSegPoints = mutableListOf()
                        }
                        "trkpt", "rtept" -> {
                            inPointTag = true
                            tempLat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull() ?: 0.0
                            tempLon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull() ?: 0.0
                            tempEle = 0.0
                        }
                        "wpt" -> {
                            inWpt = true
                            inPointTag = true
                            tempLat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull() ?: 0.0
                            tempLon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull() ?: 0.0
                            tempEle = 0.0
                            tempWptName = ""
                            tempWptDesc = ""
                        }
                        "ele" -> {
                            tempEle = parser.nextText().trim().toDoubleOrNull() ?: 0.0
                        }
                        "name" -> {
                            val txt = parser.nextText().trim()
                            when {
                                inWpt -> tempWptName = txt
                                (inTrk || inRte) && !inPointTag -> if (currentItemName.isBlank()) currentItemName = txt
                                inMetadata -> if (docName.isBlank()) docName = txt
                                else -> if (docName.isBlank()) docName = txt
                            }
                        }
                        "desc", "cmt" -> {
                            val txt = parser.nextText().trim()
                            when {
                                inWpt -> if (tempWptDesc.isBlank()) tempWptDesc = txt
                                (inTrk || inRte) && !inPointTag -> if (currentItemDesc.isBlank()) currentItemDesc = txt
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name.lowercase()) {
                        "metadata" -> inMetadata = false
                        "trkpt" -> {
                            if (inTrkSeg) currentSegPoints.add(GeoPoint3D(tempLat, tempLon, tempEle))
                            inPointTag = false
                        }
                        "rtept" -> {
                            if (inRte) currentSegPoints.add(GeoPoint3D(tempLat, tempLon, tempEle))
                            inPointTag = false
                        }
                        "trkseg" -> {
                            if (currentSegPoints.size >= 2) {
                                currentSegments.add(currentSegPoints.toMutableList())
                            }
                            currentSegPoints = mutableListOf()
                            inTrkSeg = false
                        }
                        "trk" -> {
                            if (currentSegments.isNotEmpty()) {
                                routeCandidates.add(
                                    RawRouteCandidate(
                                        name = currentItemName.ifBlank { "Tuyến GPX #${routeCandidates.size + 1}" },
                                        description = currentItemDesc,
                                        folderName = "",
                                        segments = currentSegments.map { it.toList() }
                                    )
                                )
                            }
                            inTrk = false
                        }
                        "rte" -> {
                            if (currentSegPoints.size >= 2) {
                                routeCandidates.add(
                                    RawRouteCandidate(
                                        name = currentItemName.ifBlank { "Lộ trình GPX #${routeCandidates.size + 1}" },
                                        description = currentItemDesc,
                                        folderName = "",
                                        segments = listOf(currentSegPoints.toList())
                                    )
                                )
                            }
                            inRte = false
                        }
                        "wpt" -> {
                            waypoints.add(
                                TrailWaypoint(
                                    name = tempWptName.ifBlank { "Điểm đánh dấu" },
                                    description = tempWptDesc,
                                    point = GeoPoint3D(tempLat, tempLon, tempEle)
                                )
                            )
                            inWpt = false
                            inPointTag = false
                        }
                    }
                }
            }
            eventType = parser.next()
        }

        val defaultTitle = docName.ifBlank { fallbackName.substringBeforeLast('.') }
        if (routeCandidates.isEmpty()) {
            if (waypoints.size >= 2) {
                routeCandidates.add(
                    RawRouteCandidate(
                        name = defaultTitle,
                        description = "Lộ trình tạo từ danh sách Waypoint GPX",
                        folderName = "",
                        segments = listOf(waypoints.map { it.point })
                    )
                )
            } else {
                error("File GPX không chứa tọa độ đường đi (<trkpt> hoặc <rtept>).")
            }
        }

        return assembleDynamicTrailMap(
            title = defaultTitle,
            sourceFormat = TrailFormat.GPX,
            candidates = routeCandidates,
            sharedWaypoints = waypoints,
            ignoredPolygonCount = 0
        )
    }

    fun parseKmlToDynamicMap(
        inputStream: InputStream,
        fallbackName: String,
        format: TrailFormat = TrailFormat.KML
    ): DynamicTrailMap {
        val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }
        val parser = factory.newPullParser()
        parser.setInput(inputStream, "UTF-8")

        var docName = ""
        val folderStack = ArrayDeque<String>()
        var expectingFolderName = false
        var expectingDocumentName = false

        var inPlacemark = false
        var pmName = ""
        var pmDesc = ""
        var pmLineSegments = mutableListOf<List<GeoPoint3D>>()
        var pmGxCurrentSeg = mutableListOf<GeoPoint3D>()
        var pmPointCoords = mutableListOf<GeoPoint3D>()

        var inPointGeometry = false
        var inLineString = false
        var inGxTrack = false
        var polygonDepth = 0
        var inLinearRing = false
        var ignoredPolygonCount = 0

        val routeCandidates = mutableListOf<RawRouteCandidate>()
        val sharedWaypoints = mutableListOf<TrailWaypoint>()

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.lowercase()) {
                        "document" -> expectingDocumentName = true
                        "folder" -> {
                            folderStack.addLast("")
                            expectingFolderName = true
                        }
                        "placemark" -> {
                            expectingFolderName = false
                            expectingDocumentName = false
                            inPlacemark = true
                            pmName = ""
                            pmDesc = ""
                            pmLineSegments = mutableListOf()
                            pmGxCurrentSeg = mutableListOf()
                            pmPointCoords = mutableListOf()
                            inPointGeometry = false
                            inLineString = false
                            inGxTrack = false
                            polygonDepth = 0
                            inLinearRing = false
                        }
                        "point" -> if (inPlacemark) inPointGeometry = true
                        "linestring" -> if (inPlacemark && polygonDepth == 0) inLineString = true
                        "polygon" -> if (inPlacemark) {
                            polygonDepth++
                            ignoredPolygonCount++
                        }
                        "linearring" -> if (inPlacemark) {
                            inLinearRing = true
                            if (polygonDepth == 0) ignoredPolygonCount++
                        }
                        "track" -> if (inPlacemark) {
                            inGxTrack = true
                            pmGxCurrentSeg = mutableListOf()
                        }
                        "name" -> {
                            val txt = parser.nextText().trim()
                            when {
                                inPlacemark -> if (pmName.isBlank()) pmName = txt
                                expectingFolderName && folderStack.isNotEmpty() -> {
                                    folderStack.removeLast()
                                    folderStack.addLast(txt)
                                    expectingFolderName = false
                                }
                                expectingDocumentName -> {
                                    if (docName.isBlank()) docName = txt
                                    expectingDocumentName = false
                                }
                                docName.isBlank() -> docName = txt
                            }
                        }
                        "description" -> {
                            val txt = stripHtmlTags(parser.nextText().trim())
                            if (inPlacemark && pmDesc.isBlank()) pmDesc = txt
                        }
                        "coordinates" -> {
                            val rawCoords = parser.nextText().trim()
                            val parsedCoords = parseKmlCoordinateTuples(rawCoords)
                            if (!inPlacemark || parsedCoords.isEmpty()) {
                                // Bỏ qua tọa độ ngoài Placemark
                            } else if (polygonDepth > 0 || inLinearRing) {
                                // TUYỆT ĐỐI KHÔNG đọc Polygon / LinearRing thành đường chạy xe (tránh lỗi loop khép kín)
                            } else if (inPointGeometry) {
                                pmPointCoords.add(parsedCoords.first())
                            } else if (inLineString && parsedCoords.size >= 2) {
                                pmLineSegments.add(parsedCoords)
                            }
                        }
                        "coord" -> {
                            if (inPlacemark && inGxTrack && polygonDepth == 0) {
                                val parts = parser.nextText().trim().split(Regex("\\s+"))
                                if (parts.size >= 2) {
                                    val lon = parts[0].toDoubleOrNull()
                                    val lat = parts[1].toDoubleOrNull()
                                    val alt = parts.getOrNull(2)?.toDoubleOrNull() ?: 0.0
                                    if (lat != null && lon != null) {
                                        pmGxCurrentSeg.add(GeoPoint3D(lat, lon, alt))
                                    }
                                }
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name.lowercase()) {
                        "folder" -> {
                            if (folderStack.isNotEmpty()) folderStack.removeLast()
                            expectingFolderName = false
                        }
                        "document" -> expectingDocumentName = false
                        "point" -> inPointGeometry = false
                        "linestring" -> inLineString = false
                        "polygon" -> if (polygonDepth > 0) polygonDepth--
                        "linearring" -> inLinearRing = false
                        "track" -> {
                            if (pmGxCurrentSeg.size >= 2) {
                                pmLineSegments.add(pmGxCurrentSeg.toList())
                            }
                            pmGxCurrentSeg = mutableListOf()
                            inGxTrack = false
                        }
                        "placemark" -> {
                            val folderPath = folderStack.filter { it.isNotBlank() }.joinToString(" / ")
                            if (pmLineSegments.isNotEmpty()) {
                                routeCandidates.add(
                                    RawRouteCandidate(
                                        name = pmName.ifBlank {
                                            if (folderPath.isNotBlank()) {
                                                "$folderPath #${routeCandidates.size + 1}"
                                            } else {
                                                "Tuyến #${routeCandidates.size + 1}"
                                            }
                                        },
                                        description = pmDesc,
                                        folderName = folderPath,
                                        segments = pmLineSegments.toList()
                                    )
                                )
                            }
                            pmPointCoords.forEach { pt ->
                                sharedWaypoints.add(
                                    TrailWaypoint(
                                        name = pmName.ifBlank { "Điểm đánh dấu" },
                                        description = pmDesc.ifBlank { folderPath },
                                        point = pt
                                    )
                                )
                            }
                            inPlacemark = false
                        }
                    }
                }
            }
            eventType = parser.next()
        }

        val defaultTitle = docName.ifBlank { fallbackName.substringBeforeLast('.') }
        if (routeCandidates.isEmpty()) {
            if (sharedWaypoints.size >= 2) {
                routeCandidates.add(
                    RawRouteCandidate(
                        name = defaultTitle,
                        description = "Lộ trình tạo từ các điểm đánh dấu (${sharedWaypoints.size} điểm)",
                        folderName = "",
                        segments = listOf(sharedWaypoints.map { it.point })
                    )
                )
            } else {
                val extraHint = if (ignoredPolygonCount > 0) {
                    " (File chỉ chứa $ignoredPolygonCount vùng Polygon/biên giới, không có tuyến đường LineString.)"
                } else {
                    ""
                }
                error("File ${format.name} không chứa tuyến đường hợp lệ.$extraHint")
            }
        }

        return assembleDynamicTrailMap(
            title = defaultTitle,
            sourceFormat = format,
            candidates = routeCandidates,
            sharedWaypoints = sharedWaypoints,
            ignoredPolygonCount = ignoredPolygonCount
        )
    }

    private fun assembleDynamicTrailMap(
        title: String,
        sourceFormat: TrailFormat,
        candidates: List<RawRouteCandidate>,
        sharedWaypoints: List<TrailWaypoint>,
        ignoredPolygonCount: Int
    ): DynamicTrailMap {
        val routes = candidates.mapNotNull { candidate ->
            val sanitizedSegments = candidate.segments
                .map { GeoMath.sanitizeAndOptimizeSegment(it) }
                .filter { it.size >= 2 }
            if (sanitizedSegments.isEmpty()) return@mapNotNull null

            val routeWaypoints = if (candidates.size == 1) {
                sharedWaypoints
            } else {
                filterWaypointsNearSegments(sharedWaypoints, sanitizedSegments)
            }

            buildTrailTrackFromSegments(
                name = candidate.name,
                description = candidate.description,
                folderName = candidate.folderName,
                format = sourceFormat,
                segments = sanitizedSegments,
                waypoints = routeWaypoints
            )
        }

        if (routes.isEmpty()) {
            error("Không trích xuất được tuyến đường hợp lệ nào từ tệp $title.")
        }

        return DynamicTrailMap(
            id = UUID.randomUUID().toString(),
            title = title,
            sourceFormat = sourceFormat,
            routes = routes,
            sharedWaypoints = sharedWaypoints,
            ignoredPolygonCount = ignoredPolygonCount
        )
    }

    private fun filterWaypointsNearSegments(
        waypoints: List<TrailWaypoint>,
        segments: List<List<GeoPoint3D>>
    ): List<TrailWaypoint> {
        if (waypoints.isEmpty()) return emptyList()
        val allPts = segments.flatten()
        if (allPts.isEmpty()) return emptyList()
        val step = max(1, allPts.size / 60)
        val sampled = buildList {
            for (i in allPts.indices step step) add(allPts[i])
            if (allPts.last() != lastOrNull()) add(allPts.last())
        }
        return waypoints.filter { wpt ->
            sampled.any { pt -> GeoMath.distanceMeters(wpt.point, pt) <= WAYPOINT_MATCH_RADIUS_METERS }
        }
    }

    /**
     * KML lưu tọa độ theo thứ tự: kinh_độ,vĩ_độ[,cao_độ] ngăn cách bằng khoảng trắng hoặc xuống dòng.
     */
    private fun parseKmlCoordinateTuples(raw: String): List<GeoPoint3D> {
        if (raw.isBlank()) return emptyList()
        val list = mutableListOf<GeoPoint3D>()
        raw.trim().split(Regex("\\s+")).forEach { token ->
            val parts = token.split(',')
            if (parts.size >= 2) {
                val lon = parts[0].toDoubleOrNull()
                val lat = parts[1].toDoubleOrNull()
                val alt = parts.getOrNull(2)?.toDoubleOrNull() ?: 0.0
                if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
                    list.add(GeoPoint3D(latitude = lat, longitude = lon, altitudeMeters = alt))
                }
            }
        }
        return list
    }

    internal fun buildTrailTrack(
        name: String,
        description: String,
        format: TrailFormat,
        points: List<GeoPoint3D>,
        waypoints: List<TrailWaypoint>,
        isStraightLineFallback: Boolean = false
    ): TrailTrack = buildTrailTrackFromSegments(
        name = name,
        description = description,
        folderName = "",
        format = format,
        segments = if (points.size >= 2) listOf(points) else emptyList(),
        waypoints = waypoints,
        isStraightLineFallback = isStraightLineFallback
    )

    internal fun buildTrailTrackFromSegments(
        id: String = UUID.randomUUID().toString(),
        name: String,
        description: String,
        folderName: String = "",
        format: TrailFormat,
        segments: List<List<GeoPoint3D>>,
        waypoints: List<TrailWaypoint>,
        isStraightLineFallback: Boolean = false
    ): TrailTrack {
        val validSegments = segments.filter { it.size >= 2 }
        val flatPoints = validSegments.flatten()

        var totalDist = 0.0
        var minAlt = Double.MAX_VALUE
        var maxAlt = -Double.MAX_VALUE
        var ascent = 0.0
        var descent = 0.0

        validSegments.forEach { seg ->
            seg.forEachIndexed { idx, pt ->
                minAlt = min(minAlt, pt.altitudeMeters)
                maxAlt = max(maxAlt, pt.altitudeMeters)
                if (idx > 0) {
                    val prev = seg[idx - 1]
                    totalDist += GeoMath.distanceMeters(prev, pt)
                    val diff = pt.altitudeMeters - prev.altitudeMeters
                    if (diff > 0) ascent += diff else descent += -diff
                }
            }
        }

        if (minAlt == Double.MAX_VALUE) minAlt = 0.0
        if (maxAlt == -Double.MAX_VALUE) maxAlt = 0.0

        val hasElevation = flatPoints.any { abs(it.altitudeMeters) > 0.5 }
        val coloredSegments = GeoMath.buildElevationColoredSegmentsForSegments(validSegments)
        val hazards = if (isStraightLineFallback) {
            emptyList()
        } else {
            GeoMath.predictRouteHazardsForSegments(validSegments, waypoints)
        }

        return TrailTrack(
            id = id,
            name = name,
            description = description,
            folderName = folderName,
            format = format,
            points = flatPoints,
            segments = validSegments,
            waypoints = waypoints,
            coloredSegments = coloredSegments,
            predictedHazards = hazards,
            totalDistanceMeters = totalDist,
            minAltitudeMeters = minAlt,
            maxAltitudeMeters = maxAlt,
            totalAscentMeters = ascent,
            totalDescentMeters = descent,
            hasElevationData = hasElevation,
            isStraightLineFallback = isStraightLineFallback
        )
    }

    fun toSnapshot(map: DynamicTrailMap): DynamicTrailMapSnapshot {
        return DynamicTrailMapSnapshot(
            id = map.id,
            title = map.title,
            sourceFormatName = map.sourceFormat.name,
            routes = map.routes.map { route ->
                DynamicRouteSnapshot(
                    id = route.id,
                    name = route.name,
                    description = route.description,
                    folderName = route.folderName,
                    segments = route.segments,
                    waypoints = route.waypoints,
                    isStraightLineFallback = route.isStraightLineFallback
                )
            },
            sharedWaypoints = map.sharedWaypoints,
            ignoredPolygonCount = map.ignoredPolygonCount,
            createdAtMs = map.createdAtMs
        )
    }

    fun fromSnapshot(snapshot: DynamicTrailMapSnapshot): DynamicTrailMap {
        val format = TrailFormat.entries.firstOrNull { it.name == snapshot.sourceFormatName }
            ?: TrailFormat.KMZ
        val routes = snapshot.routes.map { r ->
            buildTrailTrackFromSegments(
                id = r.id,
                name = r.name,
                description = r.description,
                folderName = r.folderName,
                format = format,
                segments = r.segments,
                waypoints = r.waypoints,
                isStraightLineFallback = r.isStraightLineFallback
            )
        }
        return DynamicTrailMap(
            id = snapshot.id,
            title = snapshot.title,
            sourceFormat = format,
            routes = routes,
            sharedWaypoints = snapshot.sharedWaypoints,
            ignoredPolygonCount = snapshot.ignoredPolygonCount,
            createdAtMs = snapshot.createdAtMs
        )
    }

    private fun stripHtmlTags(text: String): String =
        text.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()

    private fun resolveDisplayName(context: Context, uri: Uri): String? {
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) {
                    return cursor.getString(idx)
                }
            }
        }
        return uri.lastPathSegment
    }
}
