package com.traverse.adapters.nativebridge

import com.traverse.domain.model.HexId
import com.traverse.domain.quest.RideableHexSnapshot
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt

class PackDemSamples(
    val sampleLatLons: DoubleArray,
    val sampleElevationsMeters: ShortArray,
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
    val hexIndexSizeBytes: Long,
    val hexIndexModifiedMs: Long,
) {
    val sampleCount: Int
        get() = sampleElevationsMeters.size

    // INVARIANT: ADR-006 — redact coordinates/bounds from logs.
    override fun toString(): String = "PackDemSamples(count=$sampleCount)"
}

class RegionPackDemProvider(
    private val regionPacksRoot: File,
    private val bridge: NativeRecordingBridge,
    private val onDiagnostic: ((String) -> Unit)? = null,
) : DemElevationProvider {

    private data class FileFingerprint(
        val path: String,
        val lastModifiedMs: Long,
        val byteLength: Long,
        val fileKey: Any?,
    )

    private class HexDemTable(
        val h3Ids: LongArray,
        val elevations: ShortArray,
    ) {
        val snapshot: RideableHexSnapshot = RideableHexSnapshot(
            sortedH3Ids = h3Ids,
            elevationsMeters = elevations,
        )

        fun containsCell(cellId: Long): Boolean {
            var lo = 0
            var hi = h3Ids.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val cmp = java.lang.Long.compareUnsigned(h3Ids[mid], cellId)
                when {
                    cmp < 0 -> lo = mid + 1
                    cmp > 0 -> hi = mid - 1
                    else -> return true
                }
            }
            return false
        }

        fun lookupValidElevation(cellId: Long): Int? {
            var lo = 0
            var hi = h3Ids.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val cmp = java.lang.Long.compareUnsigned(h3Ids[mid], cellId)
                when {
                    cmp < 0 -> lo = mid + 1
                    cmp > 0 -> hi = mid - 1
                    else -> {
                        val raw = elevations[mid].toInt()
                        return if (isValidElevationMeters(raw)) raw else null
                    }
                }
            }
            return null
        }
    }

    private class DemSnapshot(
        val fingerprints: List<FileFingerprint>,
        val tables: List<HexDemTable>,
        val tablesByPackId: Map<String, HexDemTable>,
    ) {
        fun lookupValidElevation(cellId: Long): Int? {
            for (table in tables) {
                val elev = table.lookupValidElevation(cellId)
                if (elev != null) return elev
            }
            return null
        }
    }

    private val reloadLock = Any()
    private val reloadCounter = AtomicInteger(0)
    private val fileReadCounter = AtomicInteger(0)

    @Volatile
    private var cachedSnapshot: DemSnapshot = DemSnapshot(emptyList(), emptyList(), emptyMap())

    val reloadCount: Int
        get() = reloadCounter.get()

    val fileReadCount: Int
        get() = fileReadCounter.get()

    override fun elevationMeters(latDeg: Double, lonDeg: Double): Double? {
        if (!latDeg.isFinite() || !lonDeg.isFinite() || latDeg !in -90.0..90.0 || lonDeg !in -180.0..180.0) {
            return null
        }
        val snapshot = loadSnapshotIfNeeded()
        if (snapshot.tables.isEmpty()) return null

        val originCell = try {
            bridge.latLngToCell(latDeg, lonDeg, H3_RES_10)
        } catch (_: IllegalArgumentException) {
            return null
        }

        val originElev = snapshot.lookupValidElevation(originCell)
        val ringCells = try {
            bridge.gridDiskK1(originCell)
        } catch (_: IllegalArgumentException) {
            longArrayOf(originCell)
        }

        val cosLat = cos(Math.toRadians(latDeg)).coerceAtLeast(1e-6)
        val xs = DoubleArray(ringCells.size)
        val ys = DoubleArray(ringCells.size)
        val zs = DoubleArray(ringCells.size)
        var count = 0
        var minZ = Double.POSITIVE_INFINITY
        var maxZ = Double.NEGATIVE_INFINITY
        var minDist = Double.POSITIVE_INFINITY

        for (cell in ringCells) {
            val elev = snapshot.lookupValidElevation(cell) ?: continue
            val center = try {
                bridge.cellToLatLng(cell)
            } catch (_: IllegalArgumentException) {
                continue
            }
            val dx = (center.lonDeg - lonDeg) * METERS_PER_DEG_LAT * cosLat
            val dy = (center.latDeg - latDeg) * METERS_PER_DEG_LAT
            val z = elev.toDouble()
            xs[count] = dx
            ys[count] = dy
            zs[count] = z
            count++
            if (z < minZ) minZ = z
            if (z > maxZ) maxZ = z
            val d = hypot(dx, dy)
            if (d < minDist) minDist = d
        }

        if (count == 0) return null
        if (count == 1) {
            return if (originElev != null || minDist <= BOUNDARY_NEIGHBOR_MAX_METERS) zs[0] else null
        }

        // INVARIANT: ADR-002/003 — local tangent-plane fit over 1-ring H3 Res 10 centers preserves continuous slope inside ~132 m hexes and across hex boundaries while staying exact on flat terrain.
        val fitted = solveLocalLinearElevation(xs, ys, zs, count)
        return fitted.coerceIn(minZ, maxZ)
    }

    fun loadedHexCount(): Int = loadSnapshotIfNeeded().tables.sumOf { it.h3Ids.size }

    fun countUnlockedHexesInPack(packId: String, unlockedHexIds: Set<HexId>): Int? {
        if (!isSafePackLookupId(packId)) return null
        val table = loadSnapshotIfNeeded().tablesByPackId[packId] ?: return null
        var matched = 0
        for (hex in unlockedHexIds) {
            if (table.containsCell(hex.raw)) {
                matched++
            }
        }
        return matched
    }

    fun totalRideableHexCount(packId: String): Long? {
        if (!isSafePackLookupId(packId)) return null
        return loadSnapshotIfNeeded().tablesByPackId[packId]?.h3Ids?.size?.toLong()
    }

    fun rideableHexSnapshot(packId: String): RideableHexSnapshot? {
        if (!isSafePackLookupId(packId)) return null
        return loadSnapshotIfNeeded().tablesByPackId[packId]?.snapshot
    }

    fun extractDemSamplesForPack(packId: String, maxSamples: Int = 250_000): PackDemSamples? {
        if (!isSafePackLookupId(packId) || maxSamples <= 0) return null
        val snapshot = loadSnapshotIfNeeded()
        val table = snapshot.tablesByPackId[packId] ?: return null
        val fp = snapshot.fingerprints.firstOrNull { File(it.path).parentFile?.name == packId }
        return extractDemSamplesFromTable(
            table = table,
            maxSamples = maxSamples,
            hexIndexSizeBytes = fp?.byteLength ?: 0L,
            hexIndexModifiedMs = fp?.lastModifiedMs ?: 0L,
        )
    }

    fun extractDemSamplesFromPackDir(packDir: File, maxSamples: Int = 250_000): PackDemSamples? {
        if (maxSamples <= 0) return null
        val hexFile = File(packDir, HEX_INDEX_FILENAME)
        if (!hexFile.isFile) return null
        val parsed = readAndParseWithRetry(hexFile) ?: return null
        return extractDemSamplesFromTable(
            table = parsed.first,
            maxSamples = maxSamples,
            hexIndexSizeBytes = parsed.second.byteLength,
            hexIndexModifiedMs = parsed.second.lastModifiedMs,
        )
    }

    private fun extractDemSamplesFromTable(
        table: HexDemTable,
        maxSamples: Int,
        hexIndexSizeBytes: Long,
        hexIndexModifiedMs: Long,
    ): PackDemSamples? {
        val total = table.h3Ids.size
        if (total == 0) return null
        val stride = ((total + maxSamples - 1) / maxSamples).coerceAtLeast(1)
        val estimatedCap = ((total + stride - 1) / stride).coerceAtMost(maxSamples)
        val latLons = DoubleArray(estimatedCap * 2)
        val elevs = ShortArray(estimatedCap)
        var count = 0
        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLon = Double.POSITIVE_INFINITY
        var maxLon = Double.NEGATIVE_INFINITY

        var i = 0
        while (i < total && count < estimatedCap) {
            val rawElev = table.elevations[i].toInt()
            if (isValidElevationMeters(rawElev)) {
                val center = try {
                    bridge.cellToLatLng(table.h3Ids[i])
                } catch (_: IllegalArgumentException) {
                    null
                }
                if (center != null &&
                    center.latDeg.isFinite() &&
                    center.lonDeg.isFinite() &&
                    center.latDeg in -90.0..90.0 &&
                    center.lonDeg in -180.0..180.0
                ) {
                    latLons[count * 2] = center.latDeg
                    latLons[count * 2 + 1] = center.lonDeg
                    elevs[count] = rawElev.toShort()
                    if (center.latDeg < minLat) minLat = center.latDeg
                    if (center.latDeg > maxLat) maxLat = center.latDeg
                    if (center.lonDeg < minLon) minLon = center.lonDeg
                    if (center.lonDeg > maxLon) maxLon = center.lonDeg
                    count++
                }
            }
            i += stride
        }
        if (count < 4 || minLat >= maxLat || minLon >= maxLon) return null
        return PackDemSamples(
            sampleLatLons = if (count == estimatedCap) latLons else latLons.copyOf(count * 2),
            sampleElevationsMeters = if (count == estimatedCap) elevs else elevs.copyOf(count),
            minLat = minLat,
            maxLat = maxLat,
            minLon = minLon,
            maxLon = maxLon,
            hexIndexSizeBytes = hexIndexSizeBytes,
            hexIndexModifiedMs = hexIndexModifiedMs,
        )
    }

    private fun isSafePackLookupId(packId: String): Boolean =
        packId.isNotBlank() &&
            !packId.contains('/') &&
            !packId.contains('\\') &&
            packId != "." &&
            packId != ".."

    private fun loadSnapshotIfNeeded(): DemSnapshot {
        val currentFiles = discoverHexIndexFiles()
        val currentFingerprints = currentFiles.map { file ->
            fingerprintFor(file)
        }
        val existing = cachedSnapshot
        if (existing.fingerprints == currentFingerprints) {
            return existing
        }

        synchronized(reloadLock) {
            val latestFiles = discoverHexIndexFiles()
            val latestFingerprints = latestFiles.map(::fingerprintFor)
            val recheck = cachedSnapshot
            if (recheck.fingerprints == latestFingerprints) {
                return recheck
            }
            reloadCounter.incrementAndGet()
            val loadedTables = ArrayList<HexDemTable>(latestFiles.size)
            val tablesByPackId = LinkedHashMap<String, HexDemTable>(latestFiles.size)
            val resolvedFingerprints = ArrayList<FileFingerprint>(latestFiles.size)
            for (idx in latestFiles.indices) {
                val file = latestFiles[idx]
                val observedFp = latestFingerprints[idx]
                val parsed = readAndParseWithRetry(file)
                if (parsed != null) {
                    loadedTables.add(parsed.first)
                    file.parentFile?.name?.let { packName ->
                        tablesByPackId[packName] = parsed.first
                    }
                    resolvedFingerprints.add(parsed.second)
                } else if (file.exists()) {
                    // INVARIANT: negative-cache unreadable/corrupt pack fingerprint so repeated lookups never thrash disk/CPU until the file changes.
                    resolvedFingerprints.add(observedFp)
                }
            }
            val next = DemSnapshot(
                fingerprints = resolvedFingerprints,
                tables = loadedTables,
                tablesByPackId = tablesByPackId,
            )
            cachedSnapshot = next
            return next
        }
    }

    private fun discoverHexIndexFiles(): List<File> {
        if (!regionPacksRoot.exists()) return emptyList()
        if (regionPacksRoot.isFile && regionPacksRoot.name == HEX_INDEX_FILENAME) {
            return listOf(regionPacksRoot)
        }
        val direct = File(regionPacksRoot, HEX_INDEX_FILENAME)
        if (direct.isFile) {
            return listOf(direct)
        }
        val children = regionPacksRoot.listFiles() ?: return emptyList()
        val found = ArrayList<File>()
        for (child in children) {
            val name = child.name
            if (!child.isDirectory) continue
            if (name.startsWith(".") || name.endsWith(".tmp") || name.endsWith(".partial")) continue
            val candidate = File(child, HEX_INDEX_FILENAME)
            if (candidate.isFile) {
                found.add(candidate)
            }
        }
        found.sortBy { it.path }
        return found
    }

    private fun fingerprintFor(file: File): FileFingerprint = try {
        val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
        FileFingerprint(
            path = file.path,
            lastModifiedMs = attrs.lastModifiedTime().toMillis(),
            byteLength = attrs.size(),
            fileKey = attrs.fileKey(),
        )
    } catch (_: IOException) {
        FileFingerprint(
            path = file.path,
            lastModifiedMs = file.lastModified(),
            byteLength = file.length(),
            fileKey = null,
        )
    }

    private fun readAndParseWithRetry(file: File): Pair<HexDemTable, FileFingerprint>? {
        repeat(2) { attempt ->
            try {
                val fp = fingerprintFor(file)
                if (fp.byteLength <= 0L || fp.byteLength > MAX_COMPRESSED_BYTES) {
                    onDiagnostic?.invoke("DEM hex_index skipped: file length out of bounds")
                    return null
                }
                val raw = Files.readAllBytes(file.toPath())
                fileReadCounter.incrementAndGet()
                val decompressed = decompressPayload(raw) ?: run {
                    onDiagnostic?.invoke("DEM hex_index decompression failed")
                    return null
                }
                val table = parseTvhx(decompressed) ?: run {
                    onDiagnostic?.invoke("DEM hex_index TVHX header/CRC invalid")
                    return null
                }
                return table to fp.copy(byteLength = raw.size.toLong())
            } catch (_: NoSuchFileException) {
                if (attempt == 1) return null
            } catch (_: IOException) {
                if (attempt == 1) {
                    onDiagnostic?.invoke("DEM hex_index read failed after retry")
                    return null
                }
            } catch (_: IllegalArgumentException) {
                onDiagnostic?.invoke("DEM hex_index corrupt or unsupported")
                return null
            }
        }
        return null
    }

    private fun decompressPayload(raw: ByteArray): ByteArray? {
        if (raw.size < 4) return null
        // Zstandard magic: 28 B5 2F FD
        if (raw[0] == 0x28.toByte() && raw[1] == 0xB5.toByte() && raw[2] == 0x2F.toByte() && raw[3] == 0xFD.toByte()) {
            return bridge.decompressZstd(raw, MAX_DECOMPRESSED_BYTES)
        }
        // Fallback TVZ1 codec: "TVZ1" + uint32_le uncompressed_len + RFC 1950 zlib stream
        if (raw.size >= 8 &&
            raw[0] == 'T'.code.toByte() &&
            raw[1] == 'V'.code.toByte() &&
            raw[2] == 'Z'.code.toByte() &&
            raw[3] == '1'.code.toByte()
        ) {
            val expectedLen = ByteBuffer.wrap(raw, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            if (expectedLen <= 0L || expectedLen > MAX_DECOMPRESSED_BYTES) return null
            val inflater = Inflater()
            try {
                inflater.setInput(raw, 8, raw.size - 8)
                val out = ByteArrayOutputStream(expectedLen.toInt().coerceAtMost(1 shl 20))
                val buf = ByteArray(8192)
                var total = 0L
                while (!inflater.finished()) {
                    val produced = inflater.inflate(buf)
                    if (produced == 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) return null
                        break
                    }
                    total += produced
                    if (total > expectedLen) return null
                    out.write(buf, 0, produced)
                }
                if (total != expectedLen) return null
                return out.toByteArray()
            } catch (_: DataFormatException) {
                return null
            } finally {
                inflater.end()
            }
        }
        // Uncompressed raw TVHX (for direct diagnostics / synthetic fixtures if needed)
        if (raw[0] == 'T'.code.toByte() &&
            raw[1] == 'V'.code.toByte() &&
            raw[2] == 'H'.code.toByte() &&
            raw[3] == 'X'.code.toByte()
        ) {
            return raw
        }
        return null
    }

    private fun parseTvhx(payload: ByteArray): HexDemTable? {
        if (payload.size < HEADER_BYTES) return null
        if (payload[0] != 'T'.code.toByte() ||
            payload[1] != 'V'.code.toByte() ||
            payload[2] != 'H'.code.toByte() ||
            payload[3] != 'X'.code.toByte()
        ) {
            return null
        }
        val header = ByteBuffer.wrap(payload, 0, HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        header.position(4)
        val version = header.short.toInt() and 0xFFFF
        val h3Res = header.get().toInt() and 0xFF
        header.get() // flags
        val recordCountLong = header.int.toLong() and 0xFFFFFFFFL
        header.short // min_elev
        header.short // max_elev
        header.int // mean_elev_cm
        val expectedCrc = header.int.toLong() and 0xFFFFFFFFL

        if (version != TVHX_VERSION || h3Res != H3_RES_10) return null
        if (recordCountLong > MAX_RECORDS) return null
        val recordCount = recordCountLong.toInt()
        if (HEADER_BYTES + recordCountLong * RECORD_BYTES != payload.size.toLong()) return null

        val crc = CRC32()
        crc.update(payload, HEADER_BYTES, payload.size - HEADER_BYTES)
        if (crc.value != expectedCrc) return null

        val h3Ids = LongArray(recordCount)
        val elevations = ShortArray(recordCount)
        val body = ByteBuffer.wrap(payload, HEADER_BYTES, payload.size - HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until recordCount) {
            val h3 = body.long
            val elev = body.short
            body.get() // surface_class
            body.get() // rideable_flags
            if (i > 0 && java.lang.Long.compareUnsigned(h3Ids[i - 1], h3) >= 0) {
                return null
            }
            h3Ids[i] = h3
            elevations[i] = elev
        }
        return HexDemTable(h3Ids, elevations)
    }

    private fun solveLocalLinearElevation(
        xs: DoubleArray,
        ys: DoubleArray,
        zs: DoubleArray,
        count: Int,
    ): Double {
        var s1 = 0.0
        var sx = 0.0
        var sy = 0.0
        var sxx = 0.0
        var sxy = 0.0
        var syy = 0.0
        var sz = 0.0
        var sxz = 0.0
        var syz = 0.0

        for (i in 0 until count) {
            val x = xs[i]
            val y = ys[i]
            val z = zs[i]
            val w = 1.0 / (x * x + y * y + WEIGHT_SMOOTHING_M2)
            s1 += w
            sx += w * x
            sy += w * y
            sxx += w * x * x
            sxy += w * x * y
            syy += w * y * y
            sz += w * z
            sxz += w * x * z
            syz += w * y * z
        }

        if (count >= 3) {
            val det = det3(
                s1, sx, sy,
                sx, sxx, sxy,
                sy, sxy, syy,
            )
            val scale = s1 * sxx * syy
            if (scale > 0.0 && abs(det) > 1e-6 * scale) {
                val detA = det3(
                    sz, sx, sy,
                    sxz, sxx, sxy,
                    syz, sxy, syy,
                )
                val z0 = detA / det
                if (z0.isFinite()) return z0
            }
        }

        // 1D collinear fallback (e.g., 2 adjacent road hexes along a narrow corridor)
        val meanX = sx / s1
        val meanY = sy / s1
        var cxx = 0.0
        var cxy = 0.0
        var cyy = 0.0
        for (i in 0 until count) {
            val dx = xs[i] - meanX
            val dy = ys[i] - meanY
            val w = 1.0 / (xs[i] * xs[i] + ys[i] * ys[i] + WEIGHT_SMOOTHING_M2)
            cxx += w * dx * dx
            cxy += w * dx * dy
            cyy += w * dy * dy
        }
        val trace = cxx + cyy
        if (trace > 1e-6) {
            val diff = cxx - cyy
            val lambda = 0.5 * (trace + sqrt(diff * diff + 4.0 * cxy * cxy))
            var ux = cxy
            var uy = lambda - cxx
            if (hypot(ux, uy) < 1e-9) {
                ux = lambda - cyy
                uy = cxy
            }
            val norm = hypot(ux, uy)
            if (norm > 1e-9) {
                ux /= norm
                uy /= norm
                var st = 0.0
                var stt = 0.0
                var stz = 0.0
                for (i in 0 until count) {
                    val t = xs[i] * ux + ys[i] * uy
                    val w = 1.0 / (xs[i] * xs[i] + ys[i] * ys[i] + WEIGHT_SMOOTHING_M2)
                    st += w * t
                    stt += w * t * t
                    stz += w * t * zs[i]
                }
                val det2 = s1 * stt - st * st
                if (abs(det2) > 1e-6 * s1 * stt) {
                    val z0 = (sz * stt - st * stz) / det2
                    if (z0.isFinite()) return z0
                }
            }
        }

        return sz / s1
    }

    private fun det3(
        a: Double, b: Double, c: Double,
        d: Double, e: Double, f: Double,
        g: Double, h: Double, i: Double,
    ): Double = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)

    companion object {
        const val HEX_INDEX_FILENAME: String = "hex_index.bin.zst"
        const val SRTM_VOID_ELEVATION_M: Int = -32768
        private const val MIN_VALID_ELEVATION_M: Int = -500
        private const val MAX_VALID_ELEVATION_M: Int = 9000
        private const val H3_RES_10: Int = 10
        private const val TVHX_VERSION: Int = 1
        private const val HEADER_BYTES: Int = 24
        private const val RECORD_BYTES: Int = 12
        private const val MAX_RECORDS: Long = 4_000_000L
        private const val MAX_COMPRESSED_BYTES: Long = 64L * 1024L * 1024L
        private const val MAX_DECOMPRESSED_BYTES: Int = 64 * 1024 * 1024
        private const val METERS_PER_DEG_LAT: Double = 111_320.0
        private const val WEIGHT_SMOOTHING_M2: Double = 400.0
        private const val BOUNDARY_NEIGHBOR_MAX_METERS: Double = 140.0

        internal fun isValidElevationMeters(elevationMeters: Int): Boolean =
            elevationMeters != SRTM_VOID_ELEVATION_M &&
                elevationMeters in MIN_VALID_ELEVATION_M..MAX_VALID_ELEVATION_M
    }
}
