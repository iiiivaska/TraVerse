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
import com.traverse.presentation.imports.BulkImportPhase
import com.traverse.presentation.imports.ImportCandidate
import com.traverse.presentation.imports.ImportEntryOutcome
import com.traverse.storage.backup.AtlasBackupSecurityException
import com.traverse.storage.backup.AtlasRestoreSummary
import com.traverse.storage.backup.ZipEntryValidator
import kotlinx.coroutines.CancellationException
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.ext.DefaultHandler2
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParserFactory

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

data class StagedImportBatch(
    val batchDir: File,
    val candidates: List<ImportCandidate>,
)

object AndroidActivityImportBuilder {
    private const val MAX_ZIP_COMPRESSION_RATIO: Long = 100L
    private const val RATIO_CHECK_MIN_BYTES: Long = 1024L * 1024L
    private const val IMPORT_STAGING_DIR_NAME: String = "import_staging"
    private const val MAX_XML_VALUE_CHARS: Int = 128
    const val MAX_TRACK_POINTS: Int = 250_000

    fun canStartNewImportSelection(phase: BulkImportPhase): Boolean =
        phase != BulkImportPhase.RUNNING

    fun prepareCandidatesFromUrisSafely(
        contentResolver: ContentResolver,
        uris: List<Uri>,
        cacheDir: File,
        appGraph: TraVerseAppGraph,
        maxSingleEntryBytes: Long = ZipEntryValidator.MAX_SINGLE_ENTRY_BYTES,
        maxTotalBytes: Long = ZipEntryValidator.MAX_TOTAL_UNCOMPRESSED_BYTES,
    ): Result<StagedImportBatch> {
        val batchDir = createBatchDir(cacheDir)
        return try {
            val budget = SharedByteBudget(maxSingleEntryBytes, maxTotalBytes)
            val candidates = ArrayList<ImportCandidate>()
            var fileCounter = 0
            for (uri in uris) {
                if (Thread.currentThread().isInterrupted) {
                    throw CancellationException("Import staging cancelled")
                }
                val displayName = resolveDisplayName(contentResolver, uri) ?: uri.lastPathSegment ?: "import.gpx"
                val lower = displayName.lowercase(Locale.US)
                val stream = contentResolver.openInputStream(uri)
                    ?: throw AtlasBackupSecurityException("Unable to open selected import URI")
                stream.use { input ->
                    if (lower.endsWith(".zip")) {
                        candidates += stageAndExpandZipStream(
                            displayName = displayName,
                            input = input,
                            batchDir = batchDir,
                            budget = budget,
                            nextFileId = { ++fileCounter },
                            appGraph = appGraph,
                        )
                    } else {
                        val staged = stageSingleStream(
                            input = input,
                            batchDir = batchDir,
                            fileId = ++fileCounter,
                            budget = budget,
                        )
                        candidates += stagedFileCandidate(
                            entryPath = displayName,
                            stagedFile = staged,
                            batchDir = batchDir,
                            archiveHash = null,
                            appGraph = appGraph,
                        )
                    }
                }
            }
            Result.success(StagedImportBatch(batchDir = batchDir, candidates = candidates))
        } catch (cancelled: CancellationException) {
            batchDir.deleteRecursively()
            throw cancelled
        } catch (err: Throwable) {
            batchDir.deleteRecursively()
            Result.failure(err)
        }
    }

    fun prepareCandidatesSafely(
        readDocuments: () -> List<RawImportDocument>,
        appGraph: TraVerseAppGraph,
        stagingRootDir: File = defaultStagingRoot(appGraph),
        maxSingleEntryBytes: Long = ZipEntryValidator.MAX_SINGLE_ENTRY_BYTES,
        maxTotalBytes: Long = ZipEntryValidator.MAX_TOTAL_UNCOMPRESSED_BYTES,
    ): Result<List<ImportCandidate>> =
        try {
            val rawDocs = readDocuments()
            Result.success(
                buildCandidates(
                    documents = rawDocs,
                    appGraph = appGraph,
                    stagingRootDir = stagingRootDir,
                    maxSingleEntryBytes = maxSingleEntryBytes,
                    maxTotalBytes = maxTotalBytes,
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (err: Throwable) {
            Result.failure(err)
        }

    fun buildCandidates(
        documents: List<RawImportDocument>,
        appGraph: TraVerseAppGraph,
        stagingRootDir: File = defaultStagingRoot(appGraph),
        maxSingleEntryBytes: Long = ZipEntryValidator.MAX_SINGLE_ENTRY_BYTES,
        maxTotalBytes: Long = ZipEntryValidator.MAX_TOTAL_UNCOMPRESSED_BYTES,
    ): List<ImportCandidate> {
        val batchDir = createBatchDir(stagingRootDir)
        val budget = SharedByteBudget(maxSingleEntryBytes, maxTotalBytes)
        val candidates = ArrayList<ImportCandidate>()
        var fileCounter = 0
        try {
            for (doc in documents) {
                val lower = doc.displayName.lowercase(Locale.US)
                if (lower.endsWith(".zip")) {
                    ByteArrayInputStream(doc.bytes).use { input ->
                        candidates += stageAndExpandZipStream(
                            displayName = doc.displayName,
                            input = input,
                            batchDir = batchDir,
                            budget = budget,
                            nextFileId = { ++fileCounter },
                            appGraph = appGraph,
                        )
                    }
                } else {
                    ByteArrayInputStream(doc.bytes).use { input ->
                        val staged = stageSingleStream(
                            input = input,
                            batchDir = batchDir,
                            fileId = ++fileCounter,
                            budget = budget,
                        )
                        candidates += stagedFileCandidate(
                            entryPath = doc.displayName,
                            stagedFile = staged,
                            batchDir = batchDir,
                            archiveHash = null,
                            appGraph = appGraph,
                        )
                    }
                }
            }
            if (candidates.isEmpty()) {
                batchDir.deleteRecursively()
            }
            return candidates
        } catch (cancelled: CancellationException) {
            batchDir.deleteRecursively()
            throw cancelled
        } catch (err: Throwable) {
            batchDir.deleteRecursively()
            throw err
        }
    }

    private class SharedByteBudget(
        val maxSingleEntryBytes: Long,
        val maxTotalBytes: Long,
    ) {
        var totalBytes: Long = 0L

        fun accountTotal(bytes: Long) {
            totalBytes += bytes
            if (totalBytes > maxTotalBytes) {
                throw AtlasBackupSecurityException("Selected import files exceed shared size cap ($maxTotalBytes bytes)")
            }
        }
    }

    private fun defaultStagingRoot(appGraph: TraVerseAppGraph): File =
        File(
            appGraph.storagePaths.cacheDbFile.parentFile ?: File(System.getProperty("java.io.tmpdir") ?: "."),
            IMPORT_STAGING_DIR_NAME,
        )

    private fun createBatchDir(stagingRoot: File): File {
        val root = File(stagingRoot, IMPORT_STAGING_DIR_NAME)
        val batch = File(root, "batch-${UUID.randomUUID()}")
        batch.mkdirs()
        return batch
    }

    private fun stageSingleStream(
        input: InputStream,
        batchDir: File,
        fileId: Int,
        budget: SharedByteBudget,
    ): File {
        val target = File(batchDir, "entry-$fileId.bin")
        val buffer = ByteArray(8_192)
        var entrySize = 0L
        FileOutputStream(target).use { out ->
            while (true) {
                if (Thread.currentThread().isInterrupted) {
                    throw CancellationException("Import staging cancelled")
                }
                val read = input.read(buffer)
                if (read <= 0) break
                entrySize += read
                if (entrySize > budget.maxSingleEntryBytes) {
                    throw AtlasBackupSecurityException("Selected file exceeds maximum allowed size (${budget.maxSingleEntryBytes} bytes)")
                }
                budget.accountTotal(read.toLong())
                out.write(buffer, 0, read)
            }
        }
        return target
    }

    private fun stageAndExpandZipStream(
        displayName: String,
        input: InputStream,
        batchDir: File,
        budget: SharedByteBudget,
        nextFileId: () -> Int,
        appGraph: TraVerseAppGraph,
    ): List<ImportCandidate> {
        val archiveFile = File(batchDir, "archive-${nextFileId()}.zip")
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8_192)
        var compressedBytes = 0L
        val stagedFiles = ArrayList<File>()
        try {
            FileOutputStream(archiveFile).use { out ->
                while (true) {
                    if (Thread.currentThread().isInterrupted) {
                        throw CancellationException("ZIP staging cancelled")
                    }
                    val read = input.read(buffer)
                    if (read <= 0) break
                    compressedBytes += read
                    if (compressedBytes > budget.maxTotalBytes) {
                        throw AtlasBackupSecurityException("ZIP archive exceeds maximum allowed size")
                    }
                    digest.update(buffer, 0, read)
                    out.write(buffer, 0, read)
                }
            }
            val archiveHash = digest.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
            val results = ArrayList<ImportCandidate>()
            var entryCount = 0

            ZipInputStream(FileInputStream(archiveFile)).use { zis ->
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
                    val stagedTarget = if (isSupportedTrack) {
                        File(batchDir, "entry-${nextFileId()}.bin").also { stagedFiles += it }
                    } else {
                        null
                    }
                    var entrySize = 0L
                    val declaredCompressed = entry.compressedSize
                    // INVARIANT: ADR-003 §2.4 — stream entries to disk staging under shared caps and drain skipped entries before closeEntry() so zero ByteArrays accumulate on heap.
                    val outStream = stagedTarget?.let { FileOutputStream(it) }
                    try {
                        while (true) {
                            if (Thread.currentThread().isInterrupted) {
                                throw CancellationException("ZIP expansion cancelled")
                            }
                            val read = zis.read(buffer)
                            if (read <= 0) break
                            entrySize += read
                            if (entrySize > budget.maxSingleEntryBytes) {
                                throw AtlasBackupSecurityException("ZIP entry exceeds decompression size cap")
                            }
                            budget.accountTotal(read.toLong())
                            if (declaredCompressed > 0L &&
                                entrySize >= RATIO_CHECK_MIN_BYTES &&
                                entrySize > declaredCompressed * MAX_ZIP_COMPRESSION_RATIO
                            ) {
                                throw AtlasBackupSecurityException("ZIP entry exceeds maximum compression ratio (100:1)")
                            }
                            outStream?.write(buffer, 0, read)
                        }
                    } finally {
                        outStream?.close()
                    }
                    zis.closeEntry()
                    if (stagedTarget != null) {
                        results += stagedFileCandidate(
                            entryPath = entry.name,
                            stagedFile = stagedTarget,
                            batchDir = batchDir,
                            archiveHash = archiveHash,
                            appGraph = appGraph,
                        )
                    }
                }
            }
            return results
        } catch (cancelled: CancellationException) {
            stagedFiles.forEach { it.delete() }
            throw cancelled
        } catch (err: Exception) {
            stagedFiles.forEach { it.delete() }
            val safeReason = appGraph.redactor.redactMessage(err.message ?: "Invalid ZIP archive")
            return listOf(
                ImportCandidate(
                    entryPath = displayName,
                    sourceProvider = SourceProvider.FILE_IMPORT_GPX,
                    archiveHash = null,
                    parse = { ImportEntryOutcome.Failed(safeReason) },
                ),
            )
        } finally {
            archiveFile.delete()
        }
    }

    private fun stagedFileCandidate(
        entryPath: String,
        stagedFile: File,
        batchDir: File,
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
            parse = {
                try {
                    if (!stagedFile.exists()) {
                        ImportEntryOutcome.Failed("Staged import file unavailable")
                    } else {
                        parseActivityFile(entryPath, provider, stagedFile, appGraph)
                    }
                } finally {
                    stagedFile.delete()
                    if (batchDir.listFiles().isNullOrEmpty()) {
                        batchDir.delete()
                    }
                }
            },
        )
    }

    internal suspend fun parseActivityFile(
        entryPath: String,
        provider: SourceProvider,
        stagedFile: File,
        appGraph: TraVerseAppGraph,
        maxTrackPoints: Int = MAX_TRACK_POINTS,
    ): ImportEntryOutcome {
        if (!stagedFile.exists() || stagedFile.length() <= 0L) {
            return ImportEntryOutcome.Failed("Empty activity file")
        }
        if (provider == SourceProvider.FILE_IMPORT_FIT) {
            return ImportEntryOutcome.Failed("Binary .fit decoding requires native FIT JNI binding")
        }
        val segments = try {
            BufferedInputStream(FileInputStream(stagedFile)).use { stream ->
                when (provider) {
                    SourceProvider.FILE_IMPORT_GPX -> parseGpxSegments(stream, maxTrackPoints)
                    SourceProvider.FILE_IMPORT_TCX -> parseTcxSegments(stream, maxTrackPoints)
                    else -> emptyList()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (err: Exception) {
            return ImportEntryOutcome.Failed(appGraph.redactor.redactMessage(err.message ?: "Malformed activity XML"))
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

    // INVARIANT: ADR-003 §2.4 — stream GPX/TCX via XXE-hardened SAX directly from disk without loading ByteArray or DOM trees into heap.
    internal fun parseGpxSegments(
        input: InputStream,
        maxTrackPoints: Int = MAX_TRACK_POINTS,
    ): List<TrackSegment> {
        val segments = ArrayList<TrackSegment>()
        val handler = object : HardenedSaxHandler() {
            private var inTrkseg = false
            private var inTrkpt = false
            private var currentSegmentPoints = ArrayList<TrackPoint>()
            private var loosePoints = ArrayList<TrackPoint>()
            private var currentLat: Double? = null
            private var currentLon: Double? = null
            private var currentEle: Double? = null
            private var currentTimeMs: Long? = null
            private var captureField: String? = null
            private val textBuf = StringBuilder(64)
            private var totalPoints = 0

            override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                val tag = normalizeTag(localName, qName)
                when (tag) {
                    "trkseg" -> {
                        inTrkseg = true
                        currentSegmentPoints = ArrayList()
                    }
                    "trkpt" -> {
                        inTrkpt = true
                        currentLat = attributes?.getValue("lat")?.toDoubleOrNull()
                        currentLon = attributes?.getValue("lon")?.toDoubleOrNull()
                        currentEle = null
                        currentTimeMs = null
                    }
                    "ele", "time" -> if (inTrkpt) {
                        captureField = tag
                        textBuf.setLength(0)
                    }
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (captureField != null && textBuf.length < MAX_XML_VALUE_CHARS) {
                    val remaining = MAX_XML_VALUE_CHARS - textBuf.length
                    textBuf.append(ch, start, minOf(length, remaining))
                }
            }

            override fun endElement(uri: String?, localName: String?, qName: String?) {
                val tag = normalizeTag(localName, qName)
                when (tag) {
                    "ele" -> if (captureField == "ele") {
                        currentEle = textBuf.toString().trim().toDoubleOrNull()?.takeIf { it.isFinite() }
                        captureField = null
                    }
                    "time" -> if (captureField == "time") {
                        currentTimeMs = parseIsoTimestampMs(textBuf.toString().trim())
                        captureField = null
                    }
                    "trkpt" -> {
                        if (inTrkpt) {
                            val lat = currentLat
                            val lon = currentLon
                            if (lat != null && lon != null &&
                                lat.isFinite() && lat in -90.0..90.0 &&
                                lon.isFinite() && lon in -180.0..180.0
                            ) {
                                totalPoints++
                                if (totalPoints > maxTrackPoints) {
                                    throw AtlasBackupSecurityException("Trackpoint count exceeds cap ($maxTrackPoints)")
                                }
                                if (totalPoints % 1024 == 0 && Thread.currentThread().isInterrupted) {
                                    throw CancellationException("GPX parsing cancelled")
                                }
                                val target = if (inTrkseg) currentSegmentPoints else loosePoints
                                val fallbackMs = segments.size.toLong() * 60_000L + target.size * 1_000L
                                target += TrackPoint(
                                    latDeg = lat,
                                    lonDeg = lon,
                                    timestampMs = currentTimeMs ?: fallbackMs,
                                    altitudeMeters = currentEle,
                                )
                            }
                        }
                        inTrkpt = false
                        captureField = null
                    }
                    "trkseg" -> {
                        if (currentSegmentPoints.isNotEmpty()) {
                            segments += TrackSegment(index = segments.size, points = currentSegmentPoints)
                        }
                        currentSegmentPoints = ArrayList()
                        inTrkseg = false
                    }
                }
            }

            fun finish(): List<TrackSegment> {
                if (segments.isEmpty() && loosePoints.isNotEmpty()) {
                    segments += TrackSegment(index = 0, points = loosePoints)
                }
                return segments
            }
        }
        parseWithHardenedSax(input, handler)
        return handler.finish()
    }

    internal fun parseTcxSegments(
        input: InputStream,
        maxTrackPoints: Int = MAX_TRACK_POINTS,
    ): List<TrackSegment> {
        val segments = ArrayList<TrackSegment>()
        val handler = object : HardenedSaxHandler() {
            private var inTrack = false
            private var inTrackpoint = false
            private var currentSegmentPoints = ArrayList<TrackPoint>()
            private var currentLat: Double? = null
            private var currentLon: Double? = null
            private var currentAlt: Double? = null
            private var currentTimeMs: Long? = null
            private var captureField: String? = null
            private val textBuf = StringBuilder(64)
            private var totalPoints = 0

            override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                val tag = normalizeTag(localName, qName)
                when (tag) {
                    "Track" -> {
                        inTrack = true
                        currentSegmentPoints = ArrayList()
                    }
                    "Trackpoint" -> if (inTrack) {
                        inTrackpoint = true
                        currentLat = null
                        currentLon = null
                        currentAlt = null
                        currentTimeMs = null
                    }
                    "LatitudeDegrees", "LongitudeDegrees", "AltitudeMeters", "Time" -> if (inTrackpoint) {
                        captureField = tag
                        textBuf.setLength(0)
                    }
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (captureField != null && textBuf.length < MAX_XML_VALUE_CHARS) {
                    val remaining = MAX_XML_VALUE_CHARS - textBuf.length
                    textBuf.append(ch, start, minOf(length, remaining))
                }
            }

            override fun endElement(uri: String?, localName: String?, qName: String?) {
                val tag = normalizeTag(localName, qName)
                when (tag) {
                    "LatitudeDegrees" -> if (captureField == "LatitudeDegrees") {
                        currentLat = textBuf.toString().trim().toDoubleOrNull()
                        captureField = null
                    }
                    "LongitudeDegrees" -> if (captureField == "LongitudeDegrees") {
                        currentLon = textBuf.toString().trim().toDoubleOrNull()
                        captureField = null
                    }
                    "AltitudeMeters" -> if (captureField == "AltitudeMeters") {
                        currentAlt = textBuf.toString().trim().toDoubleOrNull()?.takeIf { it.isFinite() }
                        captureField = null
                    }
                    "Time" -> if (captureField == "Time") {
                        currentTimeMs = parseIsoTimestampMs(textBuf.toString().trim())
                        captureField = null
                    }
                    "Trackpoint" -> {
                        if (inTrackpoint) {
                            val lat = currentLat
                            val lon = currentLon
                            if (lat != null && lon != null &&
                                lat.isFinite() && lat in -90.0..90.0 &&
                                lon.isFinite() && lon in -180.0..180.0
                            ) {
                                totalPoints++
                                if (totalPoints > maxTrackPoints) {
                                    throw AtlasBackupSecurityException("Trackpoint count exceeds cap ($maxTrackPoints)")
                                }
                                if (totalPoints % 1024 == 0 && Thread.currentThread().isInterrupted) {
                                    throw CancellationException("TCX parsing cancelled")
                                }
                                val fallbackMs = currentSegmentPoints.size * 1_000L
                                currentSegmentPoints += TrackPoint(
                                    latDeg = lat,
                                    lonDeg = lon,
                                    timestampMs = currentTimeMs ?: fallbackMs,
                                    altitudeMeters = currentAlt,
                                )
                            }
                        }
                        inTrackpoint = false
                        captureField = null
                    }
                    "Track" -> {
                        if (currentSegmentPoints.isNotEmpty()) {
                            segments += TrackSegment(index = segments.size, points = currentSegmentPoints)
                        }
                        currentSegmentPoints = ArrayList()
                        inTrack = false
                    }
                }
            }
        }
        parseWithHardenedSax(input, handler)
        return segments
    }

    private abstract class HardenedSaxHandler : DefaultHandler2() {
        override fun startDTD(name: String?, publicId: String?, systemId: String?) {
            throw SAXException("DOCTYPE declarations are forbidden")
        }

        override fun resolveEntity(name: String?, publicId: String?, baseURI: String?, systemId: String?): InputSource {
            throw SAXException("External XML entities are forbidden")
        }

        override fun resolveEntity(publicId: String?, systemId: String?): InputSource {
            throw SAXException("External XML entities are forbidden")
        }

        override fun unparsedEntityDecl(name: String?, publicId: String?, systemId: String?, notationName: String?) {
            throw SAXException("XML entity declarations are forbidden")
        }
    }

    private fun parseWithHardenedSax(input: InputStream, handler: HardenedSaxHandler) {
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = false
            isValidating = false
            isXIncludeAware = false
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }
        val parser = factory.newSAXParser()
        val reader = parser.xmlReader
        reader.contentHandler = handler
        reader.entityResolver = handler
        reader.dtdHandler = handler
        runCatching { reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler) }
        reader.parse(InputSource(input))
    }

    private fun normalizeTag(localName: String?, qName: String?): String {
        val raw = if (!localName.isNullOrEmpty()) localName else qName.orEmpty()
        val idx = raw.lastIndexOf(':')
        return if (idx >= 0) raw.substring(idx + 1) else raw
    }

    private fun parseIsoTimestampMs(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        return runCatching { Instant.parse(raw).toEpochMilli().coerceAtLeast(0L) }.getOrNull()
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
