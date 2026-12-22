package com.traverse.domain.routing

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Route
import com.traverse.domain.navigation.RouteManeuverExtractor
import com.traverse.domain.navigation.VoiceLocale
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class GpxGeometrySource {
    ROUTE,
    TRACK,
    WAYPOINTS,
}

enum class GpxImportError {
    EMPTY_INPUT,
    FILE_TOO_LARGE,
    MALFORMED_XML,
    TOO_MANY_POINTS,
    INSUFFICIENT_POINTS,
    INVALID_COORDINATE,
}

data class ImportedGpxRouteDraft(
    val title: String,
    val points: List<GeoCoordinate>,
    val elevationsMeters: List<Double?>,
    val encodedPolyline6: String,
    val waypoints: List<GeoCoordinate>,
    val distanceMeters: Double,
    val elevationGainMeters: Double,
    val estimatedMinutes: Int,
    val isLoop: Boolean,
    val sourceTag: GpxGeometrySource,
) {
    // INVARIANT: ADR-006 §5.2 — never leak route title, polyline, or GPS coordinates in logs.
    override fun toString(): String = "ImportedGpxRouteDraft(<redacted>)"
}

sealed interface GpxRouteImportResult {
    data class Success(val draft: ImportedGpxRouteDraft) : GpxRouteImportResult {
        override fun toString(): String = "GpxRouteImportResult.Success(<redacted>)"
    }

    data class Failure(val error: GpxImportError) : GpxRouteImportResult
}

/**
 * Pure-KMP universal GPX 1.0 / 1.1 planned-route importer (`<rtept>` -> `<trkpt>` -> `<wpt>`).
 *
 * Produces a pure route draft without touching recorded Rides or unlocked Hexes.
 */
object GpxRouteImporter {
    const val MAX_FILE_SIZE_BYTES: Int = 10 * 1024 * 1024
    const val MAX_POINTS: Int = 50_000
    const val MAX_REPRESENTATIVE_WAYPOINTS: Int = 8
    const val LOOP_CLOSURE_THRESHOLD_METERS: Double = 150.0
    const val MIN_LOOP_DISTANCE_METERS: Double = 300.0

    private const val DEFAULT_TITLE_RU: String = "Импортированный маршрут"
    private const val DEFAULT_TITLE_EN: String = "Imported Route"
    private const val METERS_PER_DEG_LAT: Double = 111_320.0
    private const val MIN_WAYPOINT_DEDUP_METERS: Double = 5.0

    private data class RawGpxPoint(
        val coordinate: GeoCoordinate,
        val elevationMeters: Double?,
    )

    private data class NamedPointGroup(
        var name: String? = null,
        val points: MutableList<RawGpxPoint> = ArrayList(),
    )

    fun parse(
        bytes: ByteArray,
        defaultLocale: VoiceLocale = VoiceLocale.RU,
    ): GpxRouteImportResult {
        if (bytes.isEmpty()) return GpxRouteImportResult.Failure(GpxImportError.EMPTY_INPUT)
        if (bytes.size > MAX_FILE_SIZE_BYTES) return GpxRouteImportResult.Failure(GpxImportError.FILE_TOO_LARGE)
        val xml = bytes.decodeToString()
        return parseInternal(xml, defaultLocale)
    }

    fun parse(
        xml: String,
        defaultLocale: VoiceLocale = VoiceLocale.RU,
    ): GpxRouteImportResult {
        if (xml.isBlank()) return GpxRouteImportResult.Failure(GpxImportError.EMPTY_INPUT)
        // Quick UTF-8 upper-bound check before byte conversion to avoid unnecessary allocations.
        if (xml.length > MAX_FILE_SIZE_BYTES || xml.encodeToByteArray().size > MAX_FILE_SIZE_BYTES) {
            return GpxRouteImportResult.Failure(GpxImportError.FILE_TOO_LARGE)
        }
        return parseInternal(xml, defaultLocale)
    }

    private fun parseInternal(
        xml: String,
        defaultLocale: VoiceLocale,
    ): GpxRouteImportResult {
        var sawGpxRoot = false
        var closedGpxRoot = false
        var metadataName: String? = null

        val openTagStack = ArrayList<String>()
        val routes = ArrayList<NamedPointGroup>()
        val tracks = ArrayList<NamedPointGroup>()
        val standaloneWaypoints = ArrayList<RawGpxPoint>()

        var inMetadata = false
        var currentRoute: NamedPointGroup? = null
        var currentTrack: NamedPointGroup? = null
        var inTrackSeg = false

        var activePointKind: GpxGeometrySource? = null
        var activePointCoord: GeoCoordinate? = null
        var activePointEle: Double? = null

        var totalPointsRead = 0
        val length = xml.length
        var i = 0

        fun finishActivePoint() {
            val kind = activePointKind ?: return
            val coord = activePointCoord ?: return
            val raw = RawGpxPoint(coord, activePointEle)
            when (kind) {
                GpxGeometrySource.ROUTE -> currentRoute?.points?.add(raw)
                GpxGeometrySource.TRACK -> currentTrack?.points?.add(raw)
                GpxGeometrySource.WAYPOINTS -> standaloneWaypoints.add(raw)
            }
            activePointKind = null
            activePointCoord = null
            activePointEle = null
        }

        while (i < length) {
            val lt = xml.indexOf('<', i)
            if (lt < 0) {
                if (closedGpxRoot && hasNonWhitespace(xml, i, length)) {
                    return GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML)
                }
                break
            }
            if (closedGpxRoot && hasNonWhitespace(xml, i, lt)) {
                return GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML)
            }

            // Skip XML comments <!-- ... -->
            if (xml.startsWith("<!--", lt)) {
                val endComment = xml.indexOf("-->", lt + 4)
                if (endComment < 0) return GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML)
                i = endComment + 3
                continue
            }
            // Skip XML processing instructions <? ... ?>
            if (xml.startsWith("<?", lt)) {
                val endPi = xml.indexOf("?>", lt + 2)
                if (endPi < 0) return GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML)
                i = endPi + 2
                continue
            }
            // Skip CDATA blocks outside text readers
            if (xml.startsWith("<![CDATA[", lt)) {
                val endCdata = xml.indexOf("]]>", lt + 9)
                if (endCdata < 0) return GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML)
                i = endCdata + 3
                continue
            }

            val gt = findTagClose(xml, lt + 1)
            if (gt < 0) return GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML)

            val rawInside = xml.substring(lt + 1, gt).trim()
            if (rawInside.isEmpty() || rawInside.startsWith('!')) {
                return GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML)
            }

            val isClosing = rawInside.startsWith('/')
            val isSelfClosing = !isClosing && rawInside.endsWith('/')
            val body = when {
                isClosing -> rawInside.substring(1).trim()
                isSelfClosing -> rawInside.substring(0, rawInside.length - 1).trim()
                else -> rawInside
            }

            val spaceIdx = body.indexOfFirst { it.isWhitespace() }
            val fullTagName = if (spaceIdx >= 0) body.substring(0, spaceIdx) else body
            val tag = localName(fullTagName)
            if (tag.isEmpty()) return GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML)
            val attrsPart = if (spaceIdx >= 0) body.substring(spaceIdx + 1) else ""

            i = gt + 1

            if (isClosing) {
                if (attrsPart.isNotEmpty() || openTagStack.isEmpty() || openTagStack.last() != tag) {
                    return GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML)
                }
                openTagStack.removeAt(openTagStack.lastIndex)
                if (tag == "gpx" && openTagStack.isEmpty()) {
                    closedGpxRoot = true
                }
                when (tag) {
                    "metadata" -> inMetadata = false
                    "rte" -> {
                        finishActivePoint()
                        currentRoute = null
                    }

                    "trk" -> {
                        finishActivePoint()
                        inTrackSeg = false
                        currentTrack = null
                    }

                    "trkseg" -> {
                        finishActivePoint()
                        inTrackSeg = false
                    }

                    "rtept", "trkpt", "wpt" -> finishActivePoint()
                }
                continue
            }

            if (closedGpxRoot) {
                return GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML)
            }

            var consumedClosingTag = false
            when (tag) {
                "gpx" -> {
                    sawGpxRoot = true
                    if (isSelfClosing) closedGpxRoot = true
                }

                "metadata" -> if (!isSelfClosing) inMetadata = true
                "rte" -> if (!isSelfClosing) {
                    val grp = NamedPointGroup()
                    routes.add(grp)
                    currentRoute = grp
                }

                "trk" -> if (!isSelfClosing) {
                    val grp = NamedPointGroup()
                    tracks.add(grp)
                    currentTrack = grp
                }

                "trkseg" -> if (!isSelfClosing && currentTrack != null) {
                    inTrackSeg = true
                }

                "rtept" -> if (currentRoute != null) {
                    val coord = parseCoordinateAttributes(attrsPart)
                        ?: return GpxRouteImportResult.Failure(GpxImportError.INVALID_COORDINATE)
                    totalPointsRead++
                    if (totalPointsRead > MAX_POINTS) {
                        return GpxRouteImportResult.Failure(GpxImportError.TOO_MANY_POINTS)
                    }
                    if (isSelfClosing) {
                        currentRoute.points.add(RawGpxPoint(coord, null))
                    } else {
                        activePointKind = GpxGeometrySource.ROUTE
                        activePointCoord = coord
                        activePointEle = null
                    }
                }

                "trkpt" -> if (currentTrack != null && inTrackSeg) {
                    val coord = parseCoordinateAttributes(attrsPart)
                        ?: return GpxRouteImportResult.Failure(GpxImportError.INVALID_COORDINATE)
                    totalPointsRead++
                    if (totalPointsRead > MAX_POINTS) {
                        return GpxRouteImportResult.Failure(GpxImportError.TOO_MANY_POINTS)
                    }
                    if (isSelfClosing) {
                        currentTrack.points.add(RawGpxPoint(coord, null))
                    } else {
                        activePointKind = GpxGeometrySource.TRACK
                        activePointCoord = coord
                        activePointEle = null
                    }
                }

                "wpt" -> if (currentRoute == null && currentTrack == null) {
                    val coord = parseCoordinateAttributes(attrsPart)
                        ?: return GpxRouteImportResult.Failure(GpxImportError.INVALID_COORDINATE)
                    totalPointsRead++
                    if (totalPointsRead > MAX_POINTS) {
                        return GpxRouteImportResult.Failure(GpxImportError.TOO_MANY_POINTS)
                    }
                    if (isSelfClosing) {
                        standaloneWaypoints.add(RawGpxPoint(coord, null))
                    } else {
                        activePointKind = GpxGeometrySource.WAYPOINTS
                        activePointCoord = coord
                        activePointEle = null
                    }
                }

                "ele" -> if (!isSelfClosing && activePointKind != null) {
                    val (text, nextPos) = readElementText(xml, i, fullTagName)
                        ?: return GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML)
                    i = nextPos
                    consumedClosingTag = true
                    val parsedEle = text.trim().toDoubleOrNull()
                    if (parsedEle != null && parsedEle.isFinite()) {
                        activePointEle = parsedEle
                    }
                }

                "name" -> if (!isSelfClosing && activePointKind == null) {
                    val (text, nextPos) = readElementText(xml, i, fullTagName)
                        ?: return GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML)
                    i = nextPos
                    consumedClosingTag = true
                    val cleaned = decodeXmlEntities(text).trim().takeIf { it.isNotEmpty() }
                    if (cleaned != null) {
                        when {
                            currentRoute != null && currentRoute.name == null -> currentRoute.name = cleaned
                            currentTrack != null && currentTrack.name == null -> currentTrack.name = cleaned
                            inMetadata && metadataName == null -> metadataName = cleaned
                            metadataName == null && currentRoute == null && currentTrack == null ->
                                metadataName = cleaned
                        }
                    }
                }
            }

            if (!isSelfClosing && !consumedClosingTag) {
                openTagStack.add(tag)
            }
        }

        if (!sawGpxRoot || !closedGpxRoot || openTagStack.isNotEmpty() || activePointKind != null) {
            return GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML)
        }

        // Priority order: <rte><rtept> -> <trk><trkseg><trkpt> -> <wpt>.
        val selectedRoute = routes.firstOrNull { it.points.size >= 2 }
        val selectedTrack = tracks.firstOrNull { it.points.size >= 2 }

        val (sourceTag, chosenName, rawPoints) = when {
            selectedRoute != null -> Triple(GpxGeometrySource.ROUTE, selectedRoute.name, selectedRoute.points)
            selectedTrack != null -> Triple(GpxGeometrySource.TRACK, selectedTrack.name, selectedTrack.points)
            standaloneWaypoints.size >= 2 -> Triple(GpxGeometrySource.WAYPOINTS, null, standaloneWaypoints)
            else -> return GpxRouteImportResult.Failure(GpxImportError.INSUFFICIENT_POINTS)
        }

        val fallbackTitle = when (defaultLocale) {
            VoiceLocale.RU -> DEFAULT_TITLE_RU
            VoiceLocale.EN -> DEFAULT_TITLE_EN
        }
        val title = chosenName ?: metadataName ?: fallbackTitle

        val points = rawPoints.map { it.coordinate }
        val elevations = rawPoints.map { it.elevationMeters }

        var distanceMeters = 0.0
        for (idx in 1 until points.size) {
            val seg = RouteManeuverExtractor.haversineMeters(
                points[idx - 1].latDeg,
                points[idx - 1].lonDeg,
                points[idx].latDeg,
                points[idx].lonDeg,
            )
            if (seg.isFinite() && seg > 0.0) {
                distanceMeters += seg
            }
        }

        var elevationGainMeters = 0.0
        var lastValidEle: Double? = null
        for (ele in elevations) {
            if (ele != null && ele.isFinite()) {
                val prev = lastValidEle
                if (prev != null && ele > prev) {
                    elevationGainMeters += (ele - prev)
                }
                lastValidEle = ele
            }
        }

        val estimatedMinutes = if (distanceMeters > 0.0) {
            maxOf(1, ((distanceMeters / 1000.0) / QuestRouteMetricsCalculator.AVERAGE_CYCLING_SPEED_KMH * 60.0).roundToInt())
        } else {
            0
        }

        val startEndGap = RouteManeuverExtractor.haversineMeters(
            points.first().latDeg,
            points.first().lonDeg,
            points.last().latDeg,
            points.last().lonDeg,
        )
        val isLoop = distanceMeters >= MIN_LOOP_DISTANCE_METERS && startEndGap <= LOOP_CLOSURE_THRESHOLD_METERS
        val encodedPolyline6 = QuestRouteMetricsCalculator.encodePolyline(points, Route.DEFAULT_POLYLINE_PRECISION)
        val waypoints = selectRepresentativeWaypoints(points, MAX_REPRESENTATIVE_WAYPOINTS)

        return GpxRouteImportResult.Success(
            ImportedGpxRouteDraft(
                title = title,
                points = points,
                elevationsMeters = elevations,
                encodedPolyline6 = encodedPolyline6,
                waypoints = waypoints,
                distanceMeters = distanceMeters,
                elevationGainMeters = elevationGainMeters,
                estimatedMinutes = estimatedMinutes,
                isLoop = isLoop,
                sourceTag = sourceTag,
            ),
        )
    }

    /**
     * Selects up to [maxWaypoints] (default 8) representative coordinates along [points]
     * preserving start, end, and the highest-prominence turns / loop apexes in monotonic order.
     */
    internal fun selectRepresentativeWaypoints(
        points: List<GeoCoordinate>,
        maxWaypoints: Int = MAX_REPRESENTATIVE_WAYPOINTS,
    ): List<GeoCoordinate> {
        if (points.size <= 2 || maxWaypoints <= 2) {
            return if (points.size <= 2) points.toList() else listOf(points.first(), points.last())
        }

        val target = maxWaypoints.coerceAtLeast(2)
        if (points.size <= target) {
            val deduped = ArrayList<GeoCoordinate>(points.size)
            deduped.add(points.first())
            for (idx in 1 until points.lastIndex) {
                val cand = points[idx]
                val prev = deduped.last()
                if (RouteManeuverExtractor.haversineMeters(prev.latDeg, prev.lonDeg, cand.latDeg, cand.lonDeg) >=
                    MIN_WAYPOINT_DEDUP_METERS
                ) {
                    deduped.add(cand)
                }
            }
            deduped.add(points.last())
            return deduped
        }

        // Greedy Ramer-Douglas-Peucker vertex selection: picks loop apexes and sharpest corners first.
        val chosenIndices = ArrayList<Int>(target)
        chosenIndices.add(0)
        chosenIndices.add(points.lastIndex)

        while (chosenIndices.size < target) {
            var bestIndex = -1
            var bestDeviation = -1.0

            for (span in 0 until chosenIndices.lastIndex) {
                val startIdx = chosenIndices[span]
                val endIdx = chosenIndices[span + 1]
                if (endIdx - startIdx <= 1) continue

                val a = points[startIdx]
                val b = points[endIdx]
                for (candidateIdx in (startIdx + 1) until endIdx) {
                    val dev = perpendicularDistanceMeters(points[candidateIdx], a, b)
                    if (dev > bestDeviation) {
                        bestDeviation = dev
                        bestIndex = candidateIdx
                    }
                }
            }

            if (bestIndex < 0) break

            // Straight-line fallback: pick midpoint of longest index span so equidistant pins remain balanced.
            if (bestDeviation < 1.0) {
                var widestSpanStart = 0
                var widestSpanEnd = 0
                for (span in 0 until chosenIndices.lastIndex) {
                    val s = chosenIndices[span]
                    val e = chosenIndices[span + 1]
                    if (e - s > widestSpanEnd - widestSpanStart) {
                        widestSpanStart = s
                        widestSpanEnd = e
                    }
                }
                if (widestSpanEnd - widestSpanStart <= 1) break
                bestIndex = (widestSpanStart + widestSpanEnd) / 2
            }

            chosenIndices.add(bestIndex)
            chosenIndices.sort()
        }

        return chosenIndices.map { points[it] }
    }

    private fun perpendicularDistanceMeters(
        point: GeoCoordinate,
        segStart: GeoCoordinate,
        segEnd: GeoCoordinate,
    ): Double {
        val midLat = (segStart.latDeg + segEnd.latDeg) * 0.5
        val metersPerDegLon = METERS_PER_DEG_LAT * cos(midLat * PI / 180.0).coerceAtLeast(1e-6)
        val ax = normalizeDeltaLonDeg(segStart.lonDeg - point.lonDeg) * metersPerDegLon
        val ay = (segStart.latDeg - point.latDeg) * METERS_PER_DEG_LAT
        val bx = normalizeDeltaLonDeg(segEnd.lonDeg - point.lonDeg) * metersPerDegLon
        val by = (segEnd.latDeg - point.latDeg) * METERS_PER_DEG_LAT
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-6) {
            return sqrt(ax * ax + ay * ay)
        }
        val t = (((-ax) * dx + (-ay) * dy) / lenSq).coerceIn(0.0, 1.0)
        val px = ax + dx * t
        val py = ay + dy * t
        return sqrt(px * px + py * py)
    }

    private fun normalizeDeltaLonDeg(deltaLon: Double): Double {
        var d = deltaLon
        if (d > 180.0) d -= 360.0 else if (d < -180.0) d += 360.0
        return d
    }

    private fun hasNonWhitespace(xml: String, start: Int, end: Int): Boolean {
        for (idx in start until end) {
            if (!xml[idx].isWhitespace()) return true
        }
        return false
    }

    private fun findTagClose(xml: String, startIndex: Int): Int {
        var inQuote: Char = '\u0000'
        var idx = startIndex
        while (idx < xml.length) {
            val ch = xml[idx]
            if (inQuote != '\u0000') {
                if (ch == inQuote) inQuote = '\u0000'
            } else {
                when (ch) {
                    '"', '\'' -> inQuote = ch
                    '>' -> return idx
                    '<' -> return -1
                }
            }
            idx++
        }
        return -1
    }

    private fun readElementText(xml: String, contentStart: Int, fullTagName: String): Pair<String, Int>? {
        val local = localName(fullTagName)
        val sb = StringBuilder()
        var pos = contentStart
        while (pos < xml.length) {
            val lt = xml.indexOf('<', pos)
            if (lt < 0) return null
            sb.append(xml, pos, lt)
            if (xml.startsWith("<![CDATA[", lt)) {
                val endCdata = xml.indexOf("]]>", lt + 9)
                if (endCdata < 0) return null
                sb.append(xml, lt + 9, endCdata)
                pos = endCdata + 3
                continue
            }
            if (xml.startsWith("<!--", lt)) {
                val endComment = xml.indexOf("-->", lt + 4)
                if (endComment < 0) return null
                pos = endComment + 3
                continue
            }
            val gt = findTagClose(xml, lt + 1)
            if (gt < 0) return null
            val inside = xml.substring(lt + 1, gt).trim()
            if (inside.startsWith('/')) {
                val closeTag = localName(inside.substring(1).trim())
                if (closeTag == local) {
                    return sb.toString() to (gt + 1)
                }
            }
            return null
        }
        return null
    }

    private fun parseCoordinateAttributes(attrs: String): GeoCoordinate? {
        var latStr: String? = null
        var lonStr: String? = null
        var idx = 0
        val len = attrs.length
        while (idx < len) {
            while (idx < len && attrs[idx].isWhitespace()) idx++
            if (idx >= len) break
            val nameStart = idx
            while (idx < len && !attrs[idx].isWhitespace() && attrs[idx] != '=') idx++
            val attrName = localName(attrs.substring(nameStart, idx))
            while (idx < len && attrs[idx].isWhitespace()) idx++
            if (idx >= len || attrs[idx] != '=') return null
            idx++
            while (idx < len && attrs[idx].isWhitespace()) idx++
            if (idx >= len) return null
            val quote = attrs[idx]
            if (quote != '"' && quote != '\'') return null
            idx++
            val valStart = idx
            while (idx < len && attrs[idx] != quote) idx++
            if (idx >= len) return null
            val value = attrs.substring(valStart, idx).trim()
            idx++
            when (attrName) {
                "lat" -> latStr = value
                "lon" -> lonStr = value
            }
        }
        val lat = latStr?.toDoubleOrNull() ?: return null
        val lon = lonStr?.toDoubleOrNull() ?: return null
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
            return null
        }
        return GeoCoordinate(latDeg = lat, lonDeg = lon)
    }

    private fun localName(rawName: String): String {
        val colon = rawName.lastIndexOf(':')
        val base = if (colon >= 0) rawName.substring(colon + 1) else rawName
        return base.lowercase()
    }

    private fun decodeXmlEntities(raw: String): String {
        if ('&' !in raw) return raw
        val out = StringBuilder(raw.length)
        var idx = 0
        while (idx < raw.length) {
            val ch = raw[idx]
            if (ch == '&') {
                val semi = raw.indexOf(';', idx + 1)
                if (semi > idx + 1 && semi - idx <= 12) {
                    val entity = raw.substring(idx + 1, semi)
                    val decoded = when {
                        entity == "amp" -> "&"
                        entity == "lt" -> "<"
                        entity == "gt" -> ">"
                        entity == "quot" -> "\""
                        entity == "apos" -> "'"
                        entity.startsWith("#x") || entity.startsWith("#X") ->
                            entity.substring(2).toIntOrNull(16)?.takeIf { it in 1..0xFFFF }?.toChar()?.toString()

                        entity.startsWith("#") ->
                            entity.substring(1).toIntOrNull(10)?.takeIf { it in 1..0xFFFF }?.toChar()?.toString()

                        else -> null
                    }
                    if (decoded != null) {
                        out.append(decoded)
                        idx = semi + 1
                        continue
                    }
                }
            }
            out.append(ch)
            idx++
        }
        return out.toString()
    }
}
