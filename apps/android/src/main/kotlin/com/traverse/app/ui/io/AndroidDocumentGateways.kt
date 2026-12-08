package com.traverse.app.ui.io

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.traverse.adapters.nativebridge.NativeImportFormat
import com.traverse.adapters.nativebridge.NativeParsedTrack
import com.traverse.app.di.TraVerseAppGraph
import com.traverse.domain.model.HexId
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

data class AtlasBackupExportResult(
    val zipBytes: ByteArray,
    val sha256Hex: String,
    val byteCount: Int,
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

    suspend fun restoreBackup(
        appGraph: TraVerseAppGraph,
        zipBytes: ByteArray,
    ): AtlasRestoreSummary = appGraph.atlasBackupService.restoreBackupZip(zipBytes)

    fun readBoundedBytes(
        input: InputStream,
        maxBytes: Long = ZipEntryValidator.MAX_TOTAL_UNCOMPRESSED_BYTES,
    ): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw AtlasBackupSecurityException(
                    "Selected file exceeds maximum allowed size ($maxBytes bytes)"
                )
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

data class StagedImportBatch(val batchDir: File, val candidates: List<ImportCandidate>)

object AndroidActivityImportBuilder {
    fun canStartNewImportSelection(phase: BulkImportPhase): Boolean =
        phase != BulkImportPhase.RUNNING

    internal fun formatFor(name: String): NativeImportFormat? {
        val extension = name.lowercase(Locale.ROOT).removeSuffix(".gz").substringAfterLast('.', "")
        return NativeImportFormat.entries.find { it.name.equals(extension, ignoreCase = true) }
    }

    suspend fun prepareCandidatesFromUrisSafely(
        contentResolver: ContentResolver,
        uris: List<Uri>,
        cacheDir: File,
        appGraph: TraVerseAppGraph,
    ): Result<StagedImportBatch> =
        withContext(Dispatchers.IO) {
            stageDocuments(
                cacheDir,
                appGraph,
                uris.map { uri ->
                    val name =
                        resolveDisplayName(contentResolver, uri) ?: uri.lastPathSegment ?: "import"
                    name to { contentResolver.openInputStream(uri) ?: error("Документ недоступен") }
                },
            ) { file, format ->
                // SAF providers may return pipes. The native reader requires a bounded, seekable
                // FD.
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use {
                    descriptor ->
                    if (format == null)
                        appGraph.recordingAdapter.streamImportZipFd(descriptor.fd).tracks
                    else listOf(appGraph.recordingAdapter.parseImportTrackFd(descriptor.fd, format))
                }
            }
        }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    internal suspend fun stageDocuments(
        cacheDir: File,
        graph: TraVerseAppGraph,
        documents: List<Pair<String, () -> InputStream>>,
        maxTotalBytes: Long = ZipEntryValidator.MAX_TOTAL_UNCOMPRESSED_BYTES,
        decode: (File, NativeImportFormat?) -> List<NativeParsedTrack>,
    ): Result<StagedImportBatch> {
        val directory =
            java.nio.file.Files.createTempDirectory(cacheDir.toPath(), "import-").toFile()
        val candidates = mutableListOf<ImportCandidate>()
        var remaining = maxTotalBytes
        try {
            for ((name, open) in documents) {
                currentCoroutineContext().ensureActive()
                val isZip = name.endsWith(".zip", true)
                val format = formatFor(name)
                require(isZip || format != null) { "Неподдерживаемый формат файла" }
                val source = File(directory, "source")
                val digest = MessageDigest.getInstance("SHA-256")
                val limit = if (isZip) remaining else minOf(remaining, 32L * 1024 * 1024)
                open().use { input ->
                    DigestInputStream(input, digest).use { hashed ->
                        val trackInput =
                            if (!isZip && name.endsWith(".gz", true)) GZIPInputStream(hashed)
                            else hashed
                        trackInput.use { stream -> copyBounded(stream, source, limit) }
                    }
                }
                val names =
                    if (isZip)
                        ZipFile(source).use { zip ->
                            require(zip.size() <= ZipEntryValidator.MAX_ENTRY_COUNT) {
                                "Слишком много записей ZIP"
                            }
                            zip.entries()
                                .asSequence()
                                .mapNotNull { entry ->
                                    ZipEntryValidator.validateEntryPath(entry.name)
                                    require(
                                        entry.size in
                                            0..minOf(
                                                    remaining,
                                                    ZipEntryValidator.MAX_SINGLE_ENTRY_BYTES,
                                                ) &&
                                            (entry.size < 1024 * 1024 ||
                                                entry.size <= 100 * entry.compressedSize)
                                    ) {
                                        "Превышен лимит ZIP"
                                    }
                                    remaining -= entry.size
                                    entry.name.takeIf {
                                        !entry.isDirectory && formatFor(it) != null
                                    }
                                }
                                .toList()
                        }
                    else {
                        remaining -= source.length()
                        listOf(name)
                    }
                val hash =
                    if (isZip) digest.digest().joinToString("") { "%02x".format(it) } else null
                require(names.size == names.toSet().size) { "Повторяющиеся пути в ZIP" }
                val tracks =
                    try {
                        decode(source, format.takeUnless { isZip })
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IllegalStateException) {
                        val reason =
                            graph.redactor.redactMessage(e.message ?: "Не удалось прочитать трек")
                        candidates +=
                            ImportCandidate(name, SourceProvider.FILE_IMPORT_GPX) {
                                ImportEntryOutcome.Failed(reason)
                            }
                        source.delete()
                        continue
                    }
                require(tracks.size == names.size && tracks.isNotEmpty()) {
                    "В документе нет доступных треков"
                }
                for ((index, track) in tracks.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    val path = names[index]
                    require(track.format == formatFor(path)) { "Неверный формат записи" }
                    val provider =
                        when (track.format) {
                            NativeImportFormat.FIT -> SourceProvider.FILE_IMPORT_FIT
                            NativeImportFormat.TCX -> SourceProvider.FILE_IMPORT_TCX
                            NativeImportFormat.GPX -> SourceProvider.FILE_IMPORT_GPX
                        }
                    val staged = File(directory, "ride-${candidates.size}")
                    val ride =
                        try {
                            importRide(path, provider, track, graph)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            val reason =
                                graph.redactor.redactMessage(
                                    e.message ?: "Не удалось импортировать трек"
                                )
                            candidates +=
                                ImportCandidate(path, provider, hash) {
                                    ImportEntryOutcome.Failed(reason)
                                }
                            continue
                        }
                    staged.outputStream().buffered().use { Json.encodeToStream(ride, it) }
                    candidates +=
                        ImportCandidate(path, provider, hash) {
                            withContext(Dispatchers.IO) {
                                try {
                                    staged.inputStream().buffered().use {
                                        ImportEntryOutcome.Parsed(Json.decodeFromStream<Ride>(it))
                                    }
                                } finally {
                                    staged.delete()
                                }
                            }
                        }
                }
                source.delete()
            }
            return Result.success(StagedImportBatch(directory, candidates))
        } catch (e: CancellationException) {
            directory.deleteRecursively()
            throw e
        } catch (e: Exception) {
            directory.deleteRecursively()
            return Result.failure(
                IllegalArgumentException(
                    graph.redactor.redactMessage(e.message ?: "Не удалось импортировать трек")
                )
            )
        }
    }

    private suspend fun copyBounded(input: InputStream, target: File, limit: Long) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var size = 0L
        target.outputStream().use { output ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                size += count
                require(size <= limit) { "Превышен лимит размера файла" }
                output.write(buffer, 0, count)
            }
        }
    }

    private suspend fun importRide(
        path: String,
        provider: SourceProvider,
        parsed: NativeParsedTrack,
        graph: TraVerseAppGraph,
    ): Ride {
        require(parsed.points.isNotEmpty()) { "В треке нет GPS-точек" }
        val segments =
            parsed.points
                .groupBy { it.segmentIndex }
                .map { (index, fixes) ->
                    TrackSegment(
                        index,
                        fixes.map { fix ->
                            TrackPoint(
                                fix.latDeg,
                                fix.lonDeg,
                                fix.timestampMs,
                                fix.altitudeM.takeIf { it.isFinite() }?.toDouble(),
                                fix.horizontalAccuracyM
                                    .takeIf { it.isFinite() && it >= 0 }
                                    ?.toDouble(),
                                fix.speedMps.takeIf { it.isFinite() && it >= 0 }?.toDouble(),
                            )
                        },
                    )
                }
        val start =
            graph.startCellResolver.resolveStartH3Res8(segments.first().points.first())
                ?: error("Не удалось определить начальную ячейку")
        val id = graph.idGenerator.next()
        val track = Track(graph.idGenerator.next(), id, segments = segments)
        val cells =
            graph.nativeRecording.trackToCells(parsed.points, 10).mapTo(linkedSetOf(), ::HexId)
        return Ride(
            id = id,
            riderId = graph.riderId,
            title = path.substringAfterLast('/').substringBeforeLast('.'),
            startedAtMs = parsed.points.minOf { it.timestampMs },
            endedAtMs = parsed.points.maxOf { it.timestampMs },
            distanceMeters = computeTrackDistanceMeters(track),
            startH3Res8 = start,
            unlockedHexIds = cells,
            track = track,
            provenance =
                RideProvenance(
                    sourceProvider = provider,
                    integrityFlag = IntegrityFlag.CLEAN,
                    importedAtMs = graph.clock.nowEpochMs(),
                ),
        )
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
                contentResolver
                    .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            }
            .getOrNull()
}
