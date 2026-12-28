package com.trailcompanion.vn.parser

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.trailcompanion.vn.core.model.GeoPoint3D
import com.trailcompanion.vn.core.model.TrailFormat
import com.trailcompanion.vn.core.model.TrailTrack
import com.trailcompanion.vn.core.model.TrailWaypoint
import com.trailcompanion.vn.core.util.GeoMath
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.math.max
import kotlin.math.min

/**
 * Bộ đọc bản đồ đa định dạng (Yêu cầu 1):
 * - .GPX (tracks <trkpt>, routes <rtept>, waypoints <wpt>, cao độ <ele>)
 * - .KML (<LineString>, <Point>, <Placemark>, <gx:Track>/<gx:coord>, tọa độ lon,lat,alt)
 * - .KMZ (Giải nén Zip an toàn tìm file .kml bên trong và parse trực tiếp trên bộ nhớ)
 */
object TrailFileParser {

    private const val MAX_KMZ_UNCOMPRESSED_BYTES = 25 * 1024 * 1024 // Giới hạn 25MB chống Zip Bomb

    fun parseFromUri(context: Context, uri: Uri): Result<TrailTrack> = runCatching {
        val fileName = resolveDisplayName(context, uri) ?: uri.lastPathSegment ?: "route.gpx"
        context.contentResolver.openInputStream(uri)?.use { rawStream ->
            parseFromStream(rawStream, fileName)
        } ?: error("Không thể mở tệp bản đồ đã chọn.")
    }

    fun loadSampleDalatTrack(context: Context): Result<TrailTrack> = runCatching {
        context.assets.open("sample_deo_prenn_dalat.gpx").use { stream ->
            parseFromStream(stream, "sample_deo_prenn_dalat.gpx")
        }
    }

    fun parseFromStream(inputStream: InputStream, fileName: String): TrailTrack {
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
            isZipKmz -> parseKmzStream(buffered, fileName)
            lowerName.endsWith(".kml") -> parseKmlStream(buffered, fileName, TrailFormat.KML)
            lowerName.endsWith(".gpx") -> parseGpxStream(buffered, fileName)
            else -> {
                // Tự động nhận diện nội dung XML nếu mở từ URI không rõ đuôi file
                val allBytes = buffered.readBytes()
                val preview = String(allBytes, 0, min(allBytes.size, 512), Charsets.UTF_8).lowercase()
                if ("<kml" in preview) {
                    parseKmlStream(ByteArrayInputStream(allBytes), fileName, TrailFormat.KML)
                } else {
                    parseGpxStream(ByteArrayInputStream(allBytes), fileName)
                }
            }
        }
    }

    private fun parseKmzStream(inputStream: InputStream, fileName: String): TrailTrack {
        val zis = ZipInputStream(inputStream)
        var kmlBytes: ByteArray? = null
        var entry = zis.nextEntry

        while (entry != null) {
            val entryName = entry.name ?: ""
            // Chống Zip-Slip & chỉ đọc file .kml chính bên trong gói .kmz
            if (!entry.isDirectory && !entryName.contains("..") && entryName.lowercase().endsWith(".kml")) {
                val buffer = ByteArray(8192)
                var total = 0
                val out = java.io.ByteArrayOutputStream()
                var count: Int
                while (zis.read(buffer).also { count = it } != -1) {
                    total += count
                    if (total > MAX_KMZ_UNCOMPRESSED_BYTES) {
                        error("Tệp KMZ vượt quá dung lượng giải nén an toàn (25MB).")
                    }
                    out.write(buffer, 0, count)
                }
                kmlBytes = out.toByteArray()
                // Ưu tiên doc.kml nếu có, nếu không dùng file .kml đầu tiên tìm thấy
                if (entryName.lowercase().endsWith("doc.kml")) break
            }
            zis.closeEntry()
            entry = zis.nextEntry
        }

        val validKml = kmlBytes ?: error("Không tìm thấy dữ liệu bản đồ .kml bên trong tệp KMZ.")
        return parseKmlStream(ByteArrayInputStream(validKml), fileName, TrailFormat.KMZ)
    }

    fun parseGpxStream(inputStream: InputStream, fallbackName: String): TrailTrack {
        val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }
        val parser = factory.newPullParser()
        parser.setInput(inputStream, "UTF-8")

        var trackName = ""
        var trackDesc = ""
        val trackPoints = mutableListOf<GeoPoint3D>()
        val routePoints = mutableListOf<GeoPoint3D>()
        val waypoints = mutableListOf<TrailWaypoint>()

        var currentTagContext = "" // "trkpt", "rtept", "wpt", "metadata", "trk"
        var tempLat = 0.0
        var tempLon = 0.0
        var tempEle = 0.0
        var tempWptName = ""
        var tempWptDesc = ""

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (val tag = parser.name.lowercase()) {
                        "metadata", "trk", "rte" -> {
                            if (currentTagContext.isEmpty()) currentTagContext = tag
                        }
                        "trkpt", "rtept", "wpt" -> {
                            currentTagContext = tag
                            tempLat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull() ?: 0.0
                            tempLon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull() ?: 0.0
                            tempEle = 0.0
                            tempWptName = ""
                            tempWptDesc = ""
                        }
                        "ele" -> {
                            val eleText = parser.nextText().trim()
                            tempEle = eleText.toDoubleOrNull() ?: 0.0
                        }
                        "name" -> {
                            val txt = parser.nextText().trim()
                            if (currentTagContext == "wpt") {
                                tempWptName = txt
                            } else if (trackName.isBlank()) {
                                trackName = txt
                            }
                        }
                        "desc", "cmt" -> {
                            val txt = parser.nextText().trim()
                            if (currentTagContext == "wpt") {
                                if (tempWptDesc.isBlank()) tempWptDesc = txt
                            } else if (trackDesc.isBlank()) {
                                trackDesc = txt
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name.lowercase()) {
                        "trkpt" -> {
                            trackPoints.add(GeoPoint3D(tempLat, tempLon, tempEle))
                            currentTagContext = "trk"
                        }
                        "rtept" -> {
                            routePoints.add(GeoPoint3D(tempLat, tempLon, tempEle))
                            currentTagContext = "rte"
                        }
                        "wpt" -> {
                            waypoints.add(
                                TrailWaypoint(
                                    name = tempWptName.ifBlank { "Điểm đánh dấu" },
                                    description = tempWptDesc,
                                    point = GeoPoint3D(tempLat, tempLon, tempEle)
                                )
                            )
                            currentTagContext = ""
                        }
                        "metadata", "trk", "rte" -> currentTagContext = ""
                    }
                }
            }
            eventType = parser.next()
        }

        val finalPoints = when {
            trackPoints.isNotEmpty() -> trackPoints
            routePoints.isNotEmpty() -> routePoints
            waypoints.size >= 2 -> waypoints.map { it.point }
            else -> error("File GPX không chứa tọa độ đường đi (<trkpt> hoặc <rtept>).")
        }

        return buildTrailTrack(
            name = trackName.ifBlank { fallbackName.substringBeforeLast('.') },
            description = trackDesc,
            format = TrailFormat.GPX,
            points = finalPoints,
            waypoints = waypoints
        )
    }

    fun parseKmlStream(
        inputStream: InputStream,
        fallbackName: String,
        format: TrailFormat = TrailFormat.KML
    ): TrailTrack {
        val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }
        val parser = factory.newPullParser()
        parser.setInput(inputStream, "UTF-8")

        var docName = ""
        var docDesc = ""
        val linePoints = mutableListOf<GeoPoint3D>()
        val gxTrackPoints = mutableListOf<GeoPoint3D>()
        val waypoints = mutableListOf<TrailWaypoint>()

        var inPlacemark = false
        var inPointGeometry = false
        var inLineGeometry = false
        var pmName = ""
        var pmDesc = ""

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.lowercase()) {
                        "placemark" -> {
                            inPlacemark = true
                            inPointGeometry = false
                            inLineGeometry = false
                            pmName = ""
                            pmDesc = ""
                        }
                        "point" -> if (inPlacemark) inPointGeometry = true
                        "linestring", "linearring" -> if (inPlacemark) inLineGeometry = true
                        "name" -> {
                            val txt = parser.nextText().trim()
                            if (inPlacemark) pmName = txt else if (docName.isBlank()) docName = txt
                        }
                        "description" -> {
                            val txt = stripHtmlTags(parser.nextText().trim())
                            if (inPlacemark) pmDesc = txt else if (docDesc.isBlank()) docDesc = txt
                        }
                        "coordinates" -> {
                            val rawCoords = parser.nextText().trim()
                            val parsedCoords = parseKmlCoordinateTuples(rawCoords)
                            if (inPointGeometry && parsedCoords.isNotEmpty()) {
                                waypoints.add(
                                    TrailWaypoint(
                                        name = pmName.ifBlank { "Điểm KML" },
                                        description = pmDesc,
                                        point = parsedCoords.first()
                                    )
                                )
                            } else if (inLineGeometry || parsedCoords.size > 1) {
                                linePoints.addAll(parsedCoords)
                            }
                        }
                        "coord" -> {
                            // Hỗ trợ chuẩn mở rộng Google Earth <gx:Track><gx:coord>lon lat alt</gx:coord>
                            val parts = parser.nextText().trim().split(Regex("\\s+"))
                            if (parts.size >= 2) {
                                val lon = parts[0].toDoubleOrNull()
                                val lat = parts[1].toDoubleOrNull()
                                val alt = parts.getOrNull(2)?.toDoubleOrNull() ?: 0.0
                                if (lat != null && lon != null) {
                                    gxTrackPoints.add(GeoPoint3D(lat, lon, alt))
                                }
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name.lowercase()) {
                        "point" -> inPointGeometry = false
                        "linestring", "linearring" -> inLineGeometry = false
                        "placemark" -> inPlacemark = false
                    }
                }
            }
            eventType = parser.next()
        }

        val finalPoints = when {
            linePoints.isNotEmpty() -> linePoints
            gxTrackPoints.isNotEmpty() -> gxTrackPoints
            waypoints.isNotEmpty() -> waypoints.map { it.point }
            else -> error("File ${format.name} không chứa tọa độ đường đi hay điểm đánh dấu hợp lệ.")
        }

        return buildTrailTrack(
            name = docName.ifBlank { fallbackName.substringBeforeLast('.') },
            description = docDesc,
            format = format,
            points = finalPoints,
            waypoints = waypoints
        )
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
                if (lat != null && lon != null) {
                    list.add(GeoPoint3D(latitude = lat, longitude = lon, altitudeMeters = alt))
                }
            }
        }
        return list
    }

    private fun buildTrailTrack(
        name: String,
        description: String,
        format: TrailFormat,
        points: List<GeoPoint3D>,
        waypoints: List<TrailWaypoint>
    ): TrailTrack {
        var totalDist = 0.0
        var minAlt = Double.MAX_VALUE
        var maxAlt = -Double.MAX_VALUE
        var ascent = 0.0
        var descent = 0.0

        points.forEachIndexed { idx, pt ->
            minAlt = min(minAlt, pt.altitudeMeters)
            maxAlt = max(maxAlt, pt.altitudeMeters)
            if (idx > 0) {
                val prev = points[idx - 1]
                totalDist += GeoMath.distanceMeters(prev, pt)
                val diff = pt.altitudeMeters - prev.altitudeMeters
                if (diff > 0) ascent += diff else descent += -diff
            }
        }

        if (minAlt == Double.MAX_VALUE) minAlt = 0.0
        if (maxAlt == -Double.MAX_VALUE) maxAlt = 0.0

        val coloredSegments = GeoMath.buildElevationColoredSegments(points)
        val hazards = GeoMath.predictRouteHazards(points, waypoints)

        return TrailTrack(
            id = UUID.randomUUID().toString(),
            name = name,
            description = description,
            format = format,
            points = points,
            waypoints = waypoints,
            coloredSegments = coloredSegments,
            predictedHazards = hazards,
            totalDistanceMeters = totalDist,
            minAltitudeMeters = minAlt,
            maxAltitudeMeters = maxAlt,
            totalAscentMeters = ascent,
            totalDescentMeters = descent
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
