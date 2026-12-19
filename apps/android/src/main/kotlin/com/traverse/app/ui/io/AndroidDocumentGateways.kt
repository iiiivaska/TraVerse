package com.traverse.app.ui.io

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.traverse.adapters.nativebridge.DemElevationProvider
import com.traverse.adapters.nativebridge.NativeImportFormat
import com.traverse.adapters.nativebridge.NativeParsedTrack
import com.traverse.adapters.nativebridge.TrackClassificationMapper
import com.traverse.app.di.TraVerseAppGraph
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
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

data class StagedImportBatch(
    val batchDir: File,
    val candidates: List<ImportCandidate>,
    val displayLabel: String? = null,
)

internal object AndroidImportArchive {
    private external fun extractNative(fd: Int, directory: String, limit: Long): Int

    fun extract(source: File, directory: File, limit: Long): List<String> {
        System.loadLibrary(
            com.traverse.adapters.nativebridge.NativeLoaderConfig.UNIFIED_LIBRARY_NAME
        )
        val status =
            ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use {
                extractNative(it.fd, directory.path, limit)
            }
        check(status == 0) { "Не удалось открыть ZIP (код $status)" }
        return File(directory, "names").readText().removeSuffix("\u0000").split('\u0000')

    }
}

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

    internal suspend fun stageDocuments(
        cacheDir: File,
        graph: TraVerseAppGraph,
        documents: List<Pair<String, () -> InputStream>>,
        maxTotalBytes: Long = ZipEntryValidator.MAX_TOTAL_UNCOMPRESSED_BYTES,
        extractArchive: (File, File, Long) -> List<String> = AndroidImportArchive::extract,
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
                val inputFile = File(directory, "document-${candidates.size}")
                if (!isZip) {
                    remaining -= source.length()
                    java.nio.file.Files.move(source.toPath(), inputFile.toPath())
                    candidates += fileCandidate(name, inputFile, format, null, graph, decode)
                    continue
                }

                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                val entries =
                    ZipFile(source).use { zip ->
                        require(zip.size() <= ZipEntryValidator.MAX_ENTRY_COUNT) {
                            "Слишком много записей ZIP"
                        }
                        zip.entries().asSequence().filterNot { it.isDirectory }.toList()
                    }
                var declaredBytes = 0L
                for (entry in entries) {
                    ZipEntryValidator.validateEntryPath(entry.name)
                    require(
                        entry.size in
                            0..minOf(
                                    ZipEntryValidator.MAX_TOTAL_UNCOMPRESSED_BYTES - declaredBytes,
                                    ZipEntryValidator.MAX_SINGLE_ENTRY_BYTES,
                                ) &&
                            entry.compressedSize >= 0 &&
                            entry.size <= 100L * entry.compressedSize
                    ) {
                        "Превышен лимит ZIP"
                    }
                    declaredBytes += entry.size
                }
                require(entries.map { it.name }.distinct().size == entries.size) {
                    "Повторяющиеся пути в ZIP"
                }
                val activities = entries.filter { formatFor(it.name) != null }
                val activityBytes = activities.sumOf { it.size }
                require(activityBytes <= remaining) { "Превышен лимит ZIP" }
                require(activities.isNotEmpty()) { "В документе нет доступных треков" }
                if (entries.size == 1 && !entries.single().name.endsWith(".gz", true)) {
                    java.nio.file.Files.move(source.toPath(), inputFile.toPath())
                    candidates +=
                        fileCandidate(entries.single().name, inputFile, null, hash, graph, decode)
                    remaining -= activityBytes
                    continue
                }

                // #107 caps a JNI return at 250k fixes. Validate the archive once, then parse each
                // activity independently.
                val expanded =
                    java.nio.file.Files.createTempDirectory(directory.toPath(), "zip-").toFile()
                val nativeNames = extractArchive(source, expanded, remaining)
                require(nativeNames.size == activities.size && nativeNames.toSet() == activities.map { it.name }.toSet()) {
                    "Несовпадение каталога ZIP"
                }
                val ordinalByName = nativeNames.withIndex().associate { it.value to it.index }
                remaining -= activityBytes
                for (entry in activities) {
                    val index = ordinalByName.getValue(entry.name)
                    val raw = File(expanded, "entry-$index")
                    require(raw.isFile && raw.length() == entry.size) { "Повреждён ZIP" }
                    val target = File(directory, "track-${candidates.size}")
                    if (entry.name.endsWith(".gz", true)) {
                        val retained =
                            entry.size +
                                if (entry.method == java.util.zip.ZipEntry.STORED) 0
                                else entry.compressedSize
                        val maxExpanded =
                            minOf(
                                remaining + entry.size,
                                32L * 1024 * 1024 - retained,
                                100L * minOf(entry.size, entry.compressedSize),
                            )
                        try {
                            raw.inputStream().buffered().use { input ->
                                GZIPInputStream(input).use { copyBounded(it, target, maxExpanded) }
                            }
                        } catch (e: IllegalArgumentException) {
                            target.delete()
                            candidates += failedEntry(entry.name, hash)
                            continue
                        } catch (e: java.util.zip.ZipException) {
                            target.delete()
                            candidates += failedEntry(entry.name, hash)
                            continue
                        } catch (e: java.io.EOFException) {
                            target.delete()
                            candidates += failedEntry(entry.name, hash)
                            continue
                        }
                        remaining -= (target.length() - entry.size).coerceAtLeast(0)
                    } else {
                        java.nio.file.Files.move(raw.toPath(), target.toPath())
                    }
                    candidates +=
                        fileCandidate(
                            entry.name,
                            target,
                            formatFor(entry.name),
                            hash,
                            graph,
                            decode,
                        )
                }
                expanded.deleteRecursively()
                source.delete()
            }
            val displayLabel = when {
                documents.isEmpty() -> null
                documents.size == 1 -> documents.single().first.substringAfterLast('/').substringAfterLast('\\')
                else -> "${documents.size} файла (.fit/.gpx/.tcx/.zip)"
            }
            return Result.success(StagedImportBatch(directory, candidates, displayLabel = displayLabel))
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

    private fun providerFor(path: String) =
        when (formatFor(path)) {
            NativeImportFormat.FIT -> SourceProvider.FILE_IMPORT_FIT
            NativeImportFormat.TCX -> SourceProvider.FILE_IMPORT_TCX
            else -> SourceProvider.FILE_IMPORT_GPX
        }

    private fun failedEntry(path: String, hash: String) =
        ImportCandidate(path, providerFor(path), hash) {
            ImportEntryOutcome.Failed("Повреждён сжатый трек")
        }

    private fun fileCandidate(
        path: String,
        file: File,
        format: NativeImportFormat?,
        hash: String?,
        graph: TraVerseAppGraph,
        decode: (File, NativeImportFormat?) -> List<NativeParsedTrack>,
    ): ImportCandidate {
        val provider = providerFor(path)
        return ImportCandidate(path, provider, hash) {
            withContext(Dispatchers.IO) {
                try {
                    val track = decode(file, format).single()
                    require(track.format == formatFor(path)) { "Неверный формат записи" }
                    ImportEntryOutcome.Parsed(importRide(path, provider, track, graph))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ImportEntryOutcome.Failed(
                        graph.redactor.redactMessage(e.message ?: "Не удалось импортировать трек")
                    )
                } finally {
                    file.delete()
                }
            }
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
        // Memoize DEM lookups once per unique coordinate so classifySegments and trackToCells share one sampling pass.
        val demMemo = HashMap<Pair<Long, Long>, Double?>(parsed.points.size)
        val cachedDem = DemElevationProvider { lat, lon ->
            demMemo.getOrPut(lat.toRawBits() to lon.toRawBits()) {
                graph.demElevationProvider.elevationMeters(lat, lon)
            }
        }
        val classification =
            graph.nativeRecording.classifySegments(parsed.points, cachedDem)
        val segments =
            TrackClassificationMapper.buildSegments(
                fixes = parsed.points,
                classification = classification,
                dropDiscardedFixes = false,
            )
        require(segments.isNotEmpty() && segments.first().points.isNotEmpty()) {
            "В треке нет корректных GPS-точек"
        }
        val start =
            graph.startCellResolver.resolveStartH3Res8(segments.first().points.first())
                ?: error("Не удалось определить начальную ячейку")
        val id = graph.idGenerator.next()
        val track = Track(graph.idGenerator.next(), id, segments = segments)
        val cells =
            graph.nativeRecording
                .trackToCells(parsed.points, 10, cachedDem)
                .mapTo(linkedSetOf(), ::HexId)
        val res7Cells =
            cells.mapNotNull { hex -> runCatching { graph.h3.parent(hex, 7) }.getOrNull() }
                .toCollection(linkedSetOf())
        val integrityFlag = TrackClassificationMapper.integrityFlagFor(classification)
        return Ride(
            id = id,
            riderId = graph.riderId,
            title = path.substringAfterLast('/').substringBeforeLast('.'),
            startedAtMs = parsed.points.minOf { it.timestampMs },
            endedAtMs = parsed.points.maxOf { it.timestampMs },
            distanceMeters = computeTrackDistanceMeters(track),
            startH3Res8 = start,
            unlockedHexIds = cells,
            res7FilterHexIds = res7Cells,
            track = track,
            provenance =
                RideProvenance(
                    sourceProvider = provider,
                    integrityFlag = integrityFlag,
                    importedAtMs = graph.clock.nowEpochMs(),
                ),
        )
    }

    private fun computeTrackDistanceMeters(track: Track): Double {
        var total = 0.0
        for (segment in track.segments) {
            if (segment.suspectedMotorized) continue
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
