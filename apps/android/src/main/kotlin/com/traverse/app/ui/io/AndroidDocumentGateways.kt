package com.traverse.app.ui.io

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import com.traverse.app.di.TraVerseAppGraph
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.presentation.imports.ImportCandidate
import com.traverse.presentation.imports.ImportEntryOutcome
import com.traverse.storage.backup.AtlasBackupSecurityException
import com.traverse.storage.backup.AtlasRestoreSummary
import com.traverse.storage.backup.ZipEntryValidator
import kotlinx.coroutines.CancellationException
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

data class AtlasBackupExportResult(
    val zipBytes: ByteArray,
    val sha256Hex: String,
    val byteCount: Int,
)

data class RawImportDocument(
    val displayName: String,
    val bytes: ByteArray,
)

object AndroidAtlasBackupGateway {
    suspend fun exportBackup(appGraph: TraVerseAppGraph): AtlasBackupExportResult {
        val zipBytes = appGraph.atlasBackupService.exportBackupZip(appGraph.clock.nowEpochMs())
        val sha256 = sha256Hex(zipBytes)
        return AtlasBackupExportResult(
            zipBytes = zipBytes,
            sha256Hex = sha256,
            byteCount = zipBytes.size,
        )
    }

    suspend fun restoreBackup(appGraph: TraVerseAppGraph, zipBytes: ByteArray): AtlasRestoreSummary =
        appGraph.atlasBackupService.restoreBackupZip(zipBytes)

    fun readBoundedBytes(input: InputStream, maxBytes: Long = ZipEntryValidator.MAX_TOTAL_UNCOMPRESSED_BYTES): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw AtlasBackupSecurityException("Selected file exceeds maximum allowed size ($maxBytes bytes)")
            }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format(Locale.US, "%02x", b))
        }
        return sb.toString()
    }
}

object AndroidActivityImportBuilder {
    fun prepareCandidatesSafely(
        readDocuments: () -> List<RawImportDocument>,
        appGraph: TraVerseAppGraph,
    ): Result<List<ImportCandidate>> =
        try {
            val rawDocs = readDocuments()
            Result.success(buildCandidates(rawDocs, appGraph))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (err: Throwable) {
            Result.failure(err)
        }

    fun readDocumentsFromUris(
        contentResolver: ContentResolver,
        uris: List<Uri>,
    ): List<RawImportDocument> = uris.mapNotNull { uri ->
        val name = resolveDisplayName(contentResolver, uri) ?: uri.lastPathSegment ?: "import.gpx"
        val bytes = contentResolver.openInputStream(uri)?.use { stream ->
            AndroidAtlasBackupGateway.readBoundedBytes(stream, ZipEntryValidator.MAX_SINGLE_ENTRY_BYTES)
        } ?: return@mapNotNull null
        RawImportDocument(displayName = name, bytes = bytes)
    }

    fun buildCandidates(
        documents: List<RawImportDocument>,
        appGraph: TraVerseAppGraph,
    ): List<ImportCandidate> {
        val candidates = ArrayList<ImportCandidate>()
        for (doc in documents) {
            val lower = doc.displayName.lowercase(Locale.US)
            if (lower.endsWith(".zip")) {
                candidates += expandZipCandidates(doc, appGraph)
            } else {
                candidates += singleFileCandidate(
                    entryPath = doc.displayName,
                    bytes = doc.bytes,
                    archiveHash = null,
                    appGraph = appGraph,
                )
            }
        }
        return candidates
    }

    private const val MAX_ZIP_COMPRESSION_RATIO: Long = 100L
    private const val RATIO_CHECK_MIN_BYTES: Long = 1024L * 1024L

    private fun expandZipCandidates(
        doc: RawImportDocument,
        appGraph: TraVerseAppGraph,
    ): List<ImportCandidate> {
        val archiveHash = AndroidAtlasBackupGateway.sha256Hex(doc.bytes)
        val results = ArrayList<ImportCandidate>()
        var entryCount = 0
        var totalUncompressed = 0L
        val buffer = ByteArray(8_192)

        try {
            ZipInputStream(ByteArrayInputStream(doc.bytes)).use { zis ->
                while (true) {
                    if (Thread.currentThread().isInterrupted) {
                        throw CancellationException("ZIP expansion cancelled")
                    }
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    if (entryCount > ZipEntryValidator.MAX_ENTRY_COUNT) {
                        throw AtlasBackupSecurityException("ZIP archive exceeds maximum entry count")
                    }
                    ZipEntryValidator.validateEntryPath(entry.name)
                    val lowerName = entry.name.lowercase(Locale.US)
                    val isSupportedTrack = !entry.isDirectory &&
                        (lowerName.endsWith(".gpx") || lowerName.endsWith(".tcx") || lowerName.endsWith(".fit"))
                    val entryOut = if (isSupportedTrack) ByteArrayOutputStream() else null
                    var entrySize = 0L
                    val declaredCompressed = entry.compressedSize
                    // INVARIANT: ADR-003 §2.4 — drain ALL entries (including skipped non-track entries) through bounded caps; never call closeEntry() on an unread stream.
                    while (true) {
                        if (Thread.currentThread().isInterrupted) {
                            throw CancellationException("ZIP expansion cancelled")
                        }
                        val read = zis.read(buffer)
                        if (read <= 0) break
                        entrySize += read
                        totalUncompressed += read
                        if (entrySize > ZipEntryValidator.MAX_SINGLE_ENTRY_BYTES ||
                            totalUncompressed > ZipEntryValidator.MAX_TOTAL_UNCOMPRESSED_BYTES
                        ) {
                            throw AtlasBackupSecurityException("ZIP entry exceeds decompression size cap")
                        }
                        if (declaredCompressed > 0L &&
                            entrySize >= RATIO_CHECK_MIN_BYTES &&
                            entrySize > declaredCompressed * MAX_ZIP_COMPRESSION_RATIO
                        ) {
                            throw AtlasBackupSecurityException("ZIP entry exceeds maximum compression ratio (100:1)")
                        }
                        entryOut?.write(buffer, 0, read)
                    }
                    zis.closeEntry()
                    if (entryOut != null) {
                        results += singleFileCandidate(
                            entryPath = entry.name,
                            bytes = entryOut.toByteArray(),
                            archiveHash = archiveHash,
                            appGraph = appGraph,
                        )
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (err: Exception) {
            val safeReason = appGraph.redactor.redactMessage(err.message ?: "Invalid ZIP archive")
            return listOf(
                ImportCandidate(
                    entryPath = doc.displayName,
                    sourceProvider = SourceProvider.FILE_IMPORT_GPX,
                    archiveHash = archiveHash,
                    parse = { ImportEntryOutcome.Failed(safeReason) },
                ),
            )
        }
        return results
    }

    private fun singleFileCandidate(
        entryPath: String,
        bytes: ByteArray,
        archiveHash: String?,
        appGraph: TraVerseAppGraph,
    ): ImportCandidate {
        val lower = entryPath.lowercase(Locale.US)
        val provider = when {
            lower.endsWith(".fit") -> SourceProvider.FILE_IMPORT_FIT
            lower.endsWith(".tcx") -> SourceProvider.FILE_IMPORT_TCX
            else -> SourceProvider.FILE_IMPORT_GPX
        }
        return ImportCandidate(
            entryPath = entryPath,
            sourceProvider = provider,
            archiveHash = archiveHash,
            parse = { parseActivityBytes(entryPath, provider, bytes, appGraph) },
        )
    }

    internal suspend fun parseActivityBytes(
        entryPath: String,
        provider: SourceProvider,
        bytes: ByteArray,
        appGraph: TraVerseAppGraph,
    ): ImportEntryOutcome {
        if (bytes.isEmpty()) {
            return ImportEntryOutcome.Failed("Empty activity file")
        }
        if (provider == SourceProvider.FILE_IMPORT_FIT) {
            return ImportEntryOutcome.Failed("Binary .fit decoding requires native FIT JNI binding")
        }
        val segments = when (provider) {
            SourceProvider.FILE_IMPORT_GPX -> parseGpxSegments(bytes)
            SourceProvider.FILE_IMPORT_TCX -> parseTcxSegments(bytes)
            else -> emptyList()
        }
        val allPoints = segments.flatMap { it.points }
        if (allPoints.isEmpty()) {
            return ImportEntryOutcome.Failed("No valid GPS trackpoints found")
        }
        // INVARIANT: ADR-001 §5 — never fabricate placeholder H3 cells in Kotlin; require L0-backed StartCellResolverPort.
        val startCell = appGraph.startCellResolver.resolveStartH3Res8(allPoints.first())
            ?: return ImportEntryOutcome.Failed("H3 start cell resolver unavailable for imported Track")

        val rideId = appGraph.idGenerator.next()
        val track = Track(
            id = appGraph.idGenerator.next(),
            rideId = rideId,
            segments = segments,
        )
        val startedAtMs = allPoints.minOf { it.timestampMs }
        val endedAtMs = maxOf(startedAtMs, allPoints.maxOf { it.timestampMs })
        val distanceMeters = computeTrackDistanceMeters(track)
        val importedAtMs = appGraph.clock.nowEpochMs().coerceAtLeast(0L)
        val title = entryPath.substringAfterLast('/').substringBeforeLast('.').ifBlank { "Imported Ride" }

        val ride = Ride(
            id = rideId,
            riderId = appGraph.riderId,
            title = title,
            startedAtMs = startedAtMs,
            endedAtMs = endedAtMs,
            distanceMeters = distanceMeters,
            startH3Res8 = startCell,
            unlockedHexIds = emptySet(),
            track = track,
            provenance = RideProvenance(
                sourceProvider = provider,
                integrityFlag = IntegrityFlag.CLEAN,
                importedAtMs = importedAtMs,
            ),
        )
        return ImportEntryOutcome.Parsed(ride)
    }

    private fun parseGpxSegments(bytes: ByteArray): List<TrackSegment> {
        val doc = newHardenedXmlFactory().newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        val trksegNodes = doc.getElementsByTagName("trkseg")
        val segments = ArrayList<TrackSegment>()
        if (trksegNodes.length > 0) {
            for (s in 0 until trksegNodes.length) {
                val segEl = trksegNodes.item(s) as? Element ?: continue
                val pts = extractGpxPoints(segEl, fallbackBaseMs = s.toLong() * 60_000L)
                if (pts.isNotEmpty()) {
                    segments += TrackSegment(index = segments.size, points = pts)
                }
            }
        } else {
            val pts = extractGpxPoints(doc.documentElement, fallbackBaseMs = 0L)
            if (pts.isNotEmpty()) {
                segments += TrackSegment(index = 0, points = pts)
            }
        }
        return segments
    }

    private fun extractGpxPoints(parent: Element, fallbackBaseMs: Long): List<TrackPoint> {
        val nodes = parent.getElementsByTagName("trkpt")
        val points = ArrayList<TrackPoint>(nodes.length)
        for (i in 0 until nodes.length) {
            val ptEl = nodes.item(i) as? Element ?: continue
            val lat = ptEl.getAttribute("lat").toDoubleOrNull() ?: continue
            val lon = ptEl.getAttribute("lon").toDoubleOrNull() ?: continue
            if (!lat.isFinite() || lat !in -90.0..90.0 || !lon.isFinite() || lon !in -180.0..180.0) continue
            val ele = childText(ptEl, "ele")?.toDoubleOrNull()?.takeIf { it.isFinite() }
            val timeMs = parseIsoTimestampMs(childText(ptEl, "time")) ?: (fallbackBaseMs + i * 1_000L)
            points += TrackPoint(
                latDeg = lat,
                lonDeg = lon,
                timestampMs = timeMs,
                altitudeMeters = ele,
            )
        }
        return points
    }

    private fun parseTcxSegments(bytes: ByteArray): List<TrackSegment> {
        val doc = newHardenedXmlFactory().newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        val trackNodes = doc.getElementsByTagName("Track")
        val segments = ArrayList<TrackSegment>()
        for (t in 0 until trackNodes.length) {
            val trackEl = trackNodes.item(t) as? Element ?: continue
            val tpNodes = trackEl.getElementsByTagName("Trackpoint")
            val pts = ArrayList<TrackPoint>(tpNodes.length)
            for (i in 0 until tpNodes.length) {
                val tpEl = tpNodes.item(i) as? Element ?: continue
                val lat = childText(tpEl, "LatitudeDegrees")?.toDoubleOrNull() ?: continue
                val lon = childText(tpEl, "LongitudeDegrees")?.toDoubleOrNull() ?: continue
                if (!lat.isFinite() || lat !in -90.0..90.0 || !lon.isFinite() || lon !in -180.0..180.0) continue
                val alt = childText(tpEl, "AltitudeMeters")?.toDoubleOrNull()?.takeIf { it.isFinite() }
                val timeMs = parseIsoTimestampMs(childText(tpEl, "Time")) ?: (i * 1_000L)
                pts += TrackPoint(
                    latDeg = lat,
                    lonDeg = lon,
                    timestampMs = timeMs,
                    altitudeMeters = alt,
                )
            }
            if (pts.isNotEmpty()) {
                segments += TrackSegment(index = segments.size, points = pts)
            }
        }
        return segments
    }

    private fun childText(parent: Element, tagName: String): String? {
        val nodes = parent.getElementsByTagName(tagName)
        if (nodes.length == 0) return null
        return nodes.item(0)?.textContent?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun parseIsoTimestampMs(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        return runCatching { Instant.parse(raw).toEpochMilli().coerceAtLeast(0L) }.getOrNull()
    }

    private fun newHardenedXmlFactory(): DocumentBuilderFactory =
        DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isXIncludeAware = false
            isExpandEntityReferences = false
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }

    private fun computeTrackDistanceMeters(track: Track): Double {
        var total = 0.0
        for (segment in track.segments) {
            val pts = segment.points
            for (i in 1 until pts.size) {
                total += haversineMeters(pts[i - 1], pts[i])
            }
        }
        return total
    }

    private fun haversineMeters(a: TrackPoint, b: TrackPoint): Double {
        val dLat = Math.toRadians(b.latDeg - a.latDeg)
        val dLon = Math.toRadians(b.lonDeg - a.lonDeg)
        val lat1 = Math.toRadians(a.latDeg)
        val lat2 = Math.toRadians(b.latDeg)
        val sinLat = kotlin.math.sin(dLat / 2.0)
        val sinLon = kotlin.math.sin(dLon / 2.0)
        val h = sinLat * sinLat + kotlin.math.cos(lat1) * kotlin.math.cos(lat2) * sinLon * sinLon
        return 2.0 * 6_371_008.8 * kotlin.math.asin(kotlin.math.sqrt(h.coerceIn(0.0, 1.0)))
    }

    private fun resolveDisplayName(contentResolver: ContentResolver, uri: Uri): String? =
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
}
