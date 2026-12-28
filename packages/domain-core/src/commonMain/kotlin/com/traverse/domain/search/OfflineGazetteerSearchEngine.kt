package com.traverse.domain.search

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.navigation.RouteManeuverExtractor
import com.traverse.domain.quest.RegionBBox
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Place category codes aligned 1:1 with `gazetteer_v1.bin` (`packages/map-fog-engine`).
 */
@Serializable
enum class GazetteerKind(val code: Int) {
    PLACE_CITY(1),
    PLACE_DISTRICT(2),
    PARK(3),
    WATER(4),
    STREET(5),
    ;

    companion object {
        fun fromCode(code: Int): GazetteerKind? =
            entries.firstOrNull { it.code == code }
    }
}

@Serializable
data class GazetteerEntry(
    val kind: GazetteerKind,
    val coordinate: GeoCoordinate,
    val nameRu: String,
    val nameAlt: String? = null,
    val regionLabel: String? = null,
    val packId: String? = null,
) {
    // INVARIANT: ADR-006 §5.2 — never leak street/place names or coordinates into logs/breadcrumbs.
    override fun toString(): String = "GazetteerEntry(<redacted>)"
}

data class GazetteerSearchResult(
    val entry: GazetteerEntry,
    val score: Double,
    val distanceFromCameraMeters: Double?,
    val isExplored: Boolean? = null,
) {
    // INVARIANT: ADR-006 §5.2 — never leak matched place names or coordinates into logs/breadcrumbs.
    override fun toString(): String = "GazetteerSearchResult(<redacted>)"
}

enum class GazetteerParseError {
    TRUNCATED_HEADER,
    INVALID_MAGIC,
    UNSUPPORTED_VERSION,
    TOO_MANY_ENTRIES,
    TRUNCATED_PAYLOAD,
    INVALID_KIND,
    INVALID_COORDINATE,
}

sealed interface GazetteerParseResult {
    data class Success(val entries: List<GazetteerEntry>) : GazetteerParseResult {
        override fun toString(): String = "GazetteerParseResult.Success(count=${entries.size})"
    }

    data class Failure(val error: GazetteerParseError) : GazetteerParseResult
}

/**
 * Exact byte-for-byte decoder/encoder for PR-21-1 `gazetteer_v1.bin` (little-endian `TVGZ` v1).
 *
 * Header (12 bytes):
 * - bytes 0..3: magic `"TVGZ"` (`0x54, 0x56, 0x47, 0x5A`)
 * - bytes 4..5: `uint16 LE` version (`1`)
 * - bytes 6..7: `uint16 LE` reserved
 * - bytes 8..11: `uint32 LE` entryCount (`<= 250_000`)
 *
 * Entry (14 bytes + UTF-8 payloads):
 * - `uint8 kind`, `uint8 reserved`, `int32 LE latE6`, `int32 LE lonE6`,
 *   `uint16 LE nameRuLen` + UTF-8 bytes, `uint16 LE nameAltLen` + UTF-8 bytes.
 */
object OfflineGazetteerParser {
    const val HEADER_SIZE_BYTES: Int = 12
    const val MIN_ENTRY_SIZE_BYTES: Int = 14
    const val FORMAT_VERSION: Int = 1
    const val MAX_ENTRIES: Int = 250_000

    private const val MAGIC_0: Byte = 0x54 // 'T'
    private const val MAGIC_1: Byte = 0x56 // 'V'
    private const val MAGIC_2: Byte = 0x47 // 'G'
    private const val MAGIC_3: Byte = 0x5A // 'Z'

    fun parse(
        bytes: ByteArray,
        packId: String? = null,
        regionLabel: String? = null,
    ): List<GazetteerEntry> =
        when (val res = parseResult(bytes, packId = packId, regionLabel = regionLabel)) {
            is GazetteerParseResult.Success -> res.entries
            is GazetteerParseResult.Failure -> emptyList()
        }

    fun parseResult(
        bytes: ByteArray,
        packId: String? = null,
        regionLabel: String? = null,
    ): GazetteerParseResult {
        if (bytes.size < HEADER_SIZE_BYTES) {
            return GazetteerParseResult.Failure(GazetteerParseError.TRUNCATED_HEADER)
        }
        if (bytes[0] != MAGIC_0 || bytes[1] != MAGIC_1 || bytes[2] != MAGIC_2 || bytes[3] != MAGIC_3) {
            return GazetteerParseResult.Failure(GazetteerParseError.INVALID_MAGIC)
        }
        val version = readUint16Le(bytes, 4)
        if (version != FORMAT_VERSION) {
            return GazetteerParseResult.Failure(GazetteerParseError.UNSUPPORTED_VERSION)
        }
        val entryCountLong = readUint32Le(bytes, 8)
        if (entryCountLong > MAX_ENTRIES.toLong()) {
            return GazetteerParseResult.Failure(GazetteerParseError.TOO_MANY_ENTRIES)
        }
        val remainingPayload = (bytes.size - HEADER_SIZE_BYTES).toLong()
        // Reject impossible counts up front so corrupt headers never over-allocate memory.
        if (entryCountLong * MIN_ENTRY_SIZE_BYTES.toLong() > remainingPayload) {
            return GazetteerParseResult.Failure(GazetteerParseError.TRUNCATED_PAYLOAD)
        }

        val entryCount = entryCountLong.toInt()
        val entries = ArrayList<GazetteerEntry>(entryCount)
        var offset = HEADER_SIZE_BYTES

        for (i in 0 until entryCount) {
            if (offset + MIN_ENTRY_SIZE_BYTES > bytes.size) {
                return GazetteerParseResult.Failure(GazetteerParseError.TRUNCATED_PAYLOAD)
            }
            val kindCode = bytes[offset].toInt() and 0xFF
            val kind = GazetteerKind.fromCode(kindCode)
                ?: return GazetteerParseResult.Failure(GazetteerParseError.INVALID_KIND)
            // byte offset + 1 is reserved
            val latE6 = readInt32Le(bytes, offset + 2)
            val lonE6 = readInt32Le(bytes, offset + 6)
            val latDeg = latE6.toDouble() / 1_000_000.0
            val lonDeg = lonE6.toDouble() / 1_000_000.0
            if (latDeg !in -90.0..90.0 || lonDeg !in -180.0..180.0) {
                return GazetteerParseResult.Failure(GazetteerParseError.INVALID_COORDINATE)
            }

            val nameRuLen = readUint16Le(bytes, offset + 10)
            offset += 12
            if (offset + nameRuLen + 2 > bytes.size) {
                return GazetteerParseResult.Failure(GazetteerParseError.TRUNCATED_PAYLOAD)
            }
            val nameRu = if (nameRuLen > 0) {
                bytes.decodeToString(startIndex = offset, endIndex = offset + nameRuLen)
            } else {
                ""
            }
            offset += nameRuLen

            val nameAltLen = readUint16Le(bytes, offset)
            offset += 2
            if (offset + nameAltLen > bytes.size) {
                return GazetteerParseResult.Failure(GazetteerParseError.TRUNCATED_PAYLOAD)
            }
            val nameAlt = if (nameAltLen > 0) {
                bytes.decodeToString(startIndex = offset, endIndex = offset + nameAltLen)
            } else {
                null
            }
            offset += nameAltLen

            entries.add(
                GazetteerEntry(
                    kind = kind,
                    coordinate = GeoCoordinate(latDeg = latDeg, lonDeg = lonDeg),
                    nameRu = nameRu,
                    nameAlt = nameAlt,
                    regionLabel = regionLabel,
                    packId = packId,
                ),
            )
        }

        return GazetteerParseResult.Success(entries)
    }

    /** Encodes [entries] into the exact `gazetteer_v1.bin` little-endian binary format. */
    fun encode(entries: List<GazetteerEntry>): ByteArray {
        require(entries.size <= MAX_ENTRIES) { "Gazetteer entry count exceeds $MAX_ENTRIES" }
        val encodedRu = Array(entries.size) { entries[it].nameRu.encodeToByteArray() }
        val encodedAlt = Array(entries.size) { entries[it].nameAlt?.encodeToByteArray() ?: ByteArray(0) }

        var totalBytes = HEADER_SIZE_BYTES
        for (i in entries.indices) {
            require(encodedRu[i].size <= 0xFFFF && encodedAlt[i].size <= 0xFFFF) {
                "Gazetteer entry name exceeds uint16 UTF-8 length limit"
            }
            totalBytes += MIN_ENTRY_SIZE_BYTES + encodedRu[i].size + encodedAlt[i].size
        }

        val out = ByteArray(totalBytes)
        out[0] = MAGIC_0
        out[1] = MAGIC_1
        out[2] = MAGIC_2
        out[3] = MAGIC_3
        writeUint16Le(out, 4, FORMAT_VERSION)
        writeUint16Le(out, 6, 0)
        writeInt32Le(out, 8, entries.size)

        var offset = HEADER_SIZE_BYTES
        for (i in entries.indices) {
            val e = entries[i]
            val ruBytes = encodedRu[i]
            val altBytes = encodedAlt[i]
            out[offset] = e.kind.code.toByte()
            out[offset + 1] = 0
            writeInt32Le(out, offset + 2, (e.coordinate.latDeg * 1_000_000.0).roundToInt())
            writeInt32Le(out, offset + 6, (e.coordinate.lonDeg * 1_000_000.0).roundToInt())
            writeUint16Le(out, offset + 10, ruBytes.size)
            offset += 12
            ruBytes.copyInto(out, destinationOffset = offset)
            offset += ruBytes.size
            writeUint16Le(out, offset, altBytes.size)
            offset += 2
            altBytes.copyInto(out, destinationOffset = offset)
            offset += altBytes.size
        }
        return out
    }

    private fun readUint16Le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun readInt32Le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun readUint32Le(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)

    private fun writeUint16Le(out: ByteArray, offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun writeInt32Le(out: ByteArray, offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        out[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        out[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }
}

/**
 * In-memory offline gazetteer search engine built for sub-2ms queries over 15,000+ entries.
 *
 * Supports Cyrillic/Latin normalization (`ё -> е`, punctuation stripping), prefix/word-boundary/
 * substring ranking, category boosts for short queries, and proximity-to-camera tie-breaking.
 */
class OfflineGazetteerSearchEngine(
    entries: List<GazetteerEntry> = emptyList(),
) {
    private val entryArray: Array<GazetteerEntry> = entries.toTypedArray()
    private val normRuArray: Array<String> = Array(entries.size) { normalize(entries[it].nameRu) }
    private val normAltArray: Array<String> = Array(entries.size) {
        entries[it].nameAlt?.let(::normalize) ?: ""
    }
    private val latArray: DoubleArray = DoubleArray(entries.size) { entries[it].coordinate.latDeg }
    private val lonArray: DoubleArray = DoubleArray(entries.size) { entries[it].coordinate.lonDeg }
    private val kindCodeArray: IntArray = IntArray(entries.size) { entries[it].kind.code }

    val entryCount: Int
        get() = entryArray.size

    fun search(
        query: String,
        cameraCenter: GeoCoordinate? = null,
        limit: Int = DEFAULT_MAX_RESULTS,
        exploredResolver: ((GeoCoordinate) -> Boolean?)? = null,
    ): List<GazetteerSearchResult> {
        val normQuery = normalize(query)
        if (normQuery.isEmpty() || entryArray.isEmpty()) return emptyList()

        val maxResults = limit.coerceIn(1, DEFAULT_MAX_RESULTS)
        val isShortQuery = normQuery.length <= SHORT_QUERY_MAX_LEN
        val hasCamera = cameraCenter != null
        val camLat = cameraCenter?.latDeg ?: 0.0
        val camLon = cameraCenter?.lonDeg ?: 0.0
        val metersPerDegLon = if (hasCamera) {
            METERS_PER_DEG_LAT * cos(camLat * PI / 180.0).coerceAtLeast(1e-6)
        } else {
            0.0
        }

        // Bounded insertion-sorted top-K arrays keep allocations near zero across 15k+ items.
        val topIndices = IntArray(maxResults)
        val topScores = DoubleArray(maxResults)
        var topCount = 0

        val n = entryArray.size
        for (i in 0 until n) {
            val ruScore = matchTextScore(normRuArray[i], normQuery)
            val altName = normAltArray[i]
            val altScore = if (altName.isNotEmpty()) matchTextScore(altName, normQuery) else 0.0
            val textScore = if (ruScore >= altScore) {
                if (ruScore > 0.0) ruScore + PRIMARY_RU_TIE_BONUS else 0.0
            } else {
                altScore
            }
            if (textScore <= 0.0) continue

            val categoryBoost = categoryBoost(kindCodeArray[i], isShortQuery)
            val proximityBonus = if (hasCamera) {
                val dy = (latArray[i] - camLat) * METERS_PER_DEG_LAT
                var dLon = lonArray[i] - camLon
                if (dLon > 180.0) dLon -= 360.0 else if (dLon < -180.0) dLon += 360.0
                val dx = dLon * metersPerDegLon
                val planarDist = sqrt(dx * dx + dy * dy)
                PROXIMITY_MAX_BONUS / (1.0 + planarDist / PROXIMITY_HALF_DECAY_METERS)
            } else {
                0.0
            }

            val totalScore = textScore + categoryBoost + proximityBonus
            if (topCount < maxResults || totalScore > topScores[topCount - 1]) {
                var insertPos = if (topCount < maxResults) topCount else maxResults - 1
                if (topCount < maxResults) topCount++
                while (insertPos > 0 && totalScore > topScores[insertPos - 1]) {
                    topScores[insertPos] = topScores[insertPos - 1]
                    topIndices[insertPos] = topIndices[insertPos - 1]
                    insertPos--
                }
                topScores[insertPos] = totalScore
                topIndices[insertPos] = i
            }
        }

        if (topCount == 0) return emptyList()

        val results = ArrayList<GazetteerSearchResult>(topCount)
        for (k in 0 until topCount) {
            val entry = entryArray[topIndices[k]]
            val exactDist = if (cameraCenter != null) {
                RouteManeuverExtractor.haversineMeters(
                    cameraCenter.latDeg,
                    cameraCenter.lonDeg,
                    entry.coordinate.latDeg,
                    entry.coordinate.lonDeg,
                )
            } else {
                null
            }
            val explored = exploredResolver?.invoke(entry.coordinate)
            results.add(
                GazetteerSearchResult(
                    entry = entry,
                    score = topScores[k],
                    distanceFromCameraMeters = exactDist,
                    isExplored = explored,
                ),
            )
        }
        return results
    }

    private fun matchTextScore(normalizedName: String, normalizedQuery: String): Double {
        if (normalizedName.isEmpty()) return 0.0
        val idx = normalizedName.indexOf(normalizedQuery)
        if (idx < 0) return 0.0
        return when {
            idx == 0 && normalizedName.length == normalizedQuery.length -> SCORE_EXACT_MATCH
            idx == 0 -> SCORE_PREFIX_MATCH
            normalizedName[idx - 1] == ' ' -> SCORE_WORD_PREFIX_MATCH
            else -> SCORE_SUBSTRING_MATCH
        }
    }

    private fun categoryBoost(kindCode: Int, isShortQuery: Boolean): Double =
        if (isShortQuery) {
            when (kindCode) {
                1 -> 120.0 // PLACE_CITY
                2 -> 100.0 // PLACE_DISTRICT
                3 -> 90.0  // PARK
                4 -> 40.0  // WATER
                else -> 0.0
            }
        } else {
            when (kindCode) {
                1 -> 40.0
                2 -> 35.0
                3 -> 30.0
                4 -> 15.0
                else -> 0.0
            }
        }

    companion object {
        const val DEFAULT_MAX_RESULTS: Int = 20

        private const val SHORT_QUERY_MAX_LEN: Int = 4
        private const val SCORE_EXACT_MATCH: Double = 1_000.0
        private const val SCORE_PREFIX_MATCH: Double = 800.0
        private const val SCORE_WORD_PREFIX_MATCH: Double = 600.0
        private const val SCORE_SUBSTRING_MATCH: Double = 350.0
        private const val PRIMARY_RU_TIE_BONUS: Double = 5.0
        private const val PROXIMITY_MAX_BONUS: Double = 50.0
        private const val PROXIMITY_HALF_DECAY_METERS: Double = 2_000.0
        private const val METERS_PER_DEG_LAT: Double = 111_320.0

        fun fromBinary(bytes: ByteArray): OfflineGazetteerSearchEngine =
            OfflineGazetteerSearchEngine(OfflineGazetteerParser.parse(bytes))

        fun normalize(raw: String): String {
            if (raw.isEmpty()) return ""
            val sb = StringBuilder(raw.length)
            var lastWasSpace = true
            for (i in raw.indices) {
                val ch = raw[i]
                val mapped = normalizeChar(ch)
                if (mapped != '\u0000') {
                    sb.append(mapped)
                    lastWasSpace = false
                } else if (!lastWasSpace) {
                    sb.append(' ')
                    lastWasSpace = true
                }
            }
            if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
                sb.setLength(sb.length - 1)
            }
            return sb.toString()
        }

        private fun normalizeChar(ch: Char): Char {
            if (ch in 'a'..'z' || ch in '0'..'9') return ch
            if (ch in 'A'..'Z') return (ch.code + 32).toChar()
            if (ch == 'ё' || ch == 'Ё') return 'е'
            if (ch in 'а'..'я') return ch
            if (ch in 'А'..'Я') return (ch.code + 32).toChar()
            val lowered = ch.lowercaseChar()
            if (lowered.isLetterOrDigit()) return lowered
            return '\u0000'
        }
    }
}

data class PackGazetteerSource(
    val packId: String,
    val regionLabel: String,
    val bbox: RegionBBox,
    val entries: List<GazetteerEntry>,
) {
    // INVARIANT: ADR-006 §5.2 — never leak pack labels, bounding boxes, or street/place entries in logs.
    override fun toString(): String = "PackGazetteerSource(<redacted>)"
}

/**
 * Two-tier multi-pack offline gazetteer merger (Spec §3.3):
 * - Tier 1: Global `PLACE_CITY` & `PLACE_DISTRICT` across ALL installed packs.
 * - Tier 2: Local `STREET`, `PARK`, `WATER` from the nearest `<= MAX_LOCAL_PACKS` (8) packs to [cameraCenter].
 * Preserves proximity ranking and `ё -> е` normalization via [OfflineGazetteerSearchEngine].
 */
object MultiPackGazetteerMerger {
    const val MAX_LOCAL_PACKS: Int = 8

    private val GLOBAL_PLACE_KINDS: Set<GazetteerKind> = setOf(
        GazetteerKind.PLACE_CITY,
        GazetteerKind.PLACE_DISTRICT,
    )

    fun isGlobalTierKind(kind: GazetteerKind): Boolean = kind in GLOBAL_PLACE_KINDS

    fun selectNearestPackIds(
        packs: List<PackGazetteerSource>,
        cameraCenter: GeoCoordinate?,
        maxLocalPacks: Int = MAX_LOCAL_PACKS,
    ): List<String> {
        if (packs.isEmpty() || maxLocalPacks <= 0) return emptyList()
        return orderPacksByProximity(packs, cameraCenter)
            .take(maxLocalPacks)
            .map { it.packId }
    }

    fun mergeEntries(
        packs: List<PackGazetteerSource>,
        cameraCenter: GeoCoordinate? = null,
        maxLocalPacks: Int = MAX_LOCAL_PACKS,
    ): List<GazetteerEntry> {
        if (packs.isEmpty()) return emptyList()
        val orderedPacks = orderPacksByProximity(packs, cameraCenter)
        val localPackIds = orderedPacks
            .take(maxLocalPacks.coerceAtLeast(0))
            .mapTo(HashSet()) { it.packId }

        val merged = ArrayList<GazetteerEntry>()
        val seenKeys = HashSet<String>()

        for (source in orderedPacks) {
            val includeLocalTier = source.packId in localPackIds
            for (rawEntry in source.entries) {
                val isGlobal = isGlobalTierKind(rawEntry.kind)
                if (!isGlobal && !includeLocalTier) continue

                val tagged = if (rawEntry.packId != null && rawEntry.regionLabel != null) {
                    rawEntry
                } else {
                    rawEntry.copy(
                        packId = rawEntry.packId ?: source.packId,
                        regionLabel = rawEntry.regionLabel ?: source.regionLabel,
                    )
                }
                val dedupKey = dedupKeyFor(tagged)
                if (seenKeys.add(dedupKey)) {
                    merged.add(tagged)
                }
            }
        }
        return merged
    }

    fun buildEngine(
        packs: List<PackGazetteerSource>,
        cameraCenter: GeoCoordinate? = null,
        maxLocalPacks: Int = MAX_LOCAL_PACKS,
    ): OfflineGazetteerSearchEngine = OfflineGazetteerSearchEngine(
        mergeEntries(
            packs = packs,
            cameraCenter = cameraCenter,
            maxLocalPacks = maxLocalPacks,
        ),
    )

    fun search(
        query: String,
        packs: List<PackGazetteerSource>,
        cameraCenter: GeoCoordinate? = null,
        limit: Int = OfflineGazetteerSearchEngine.DEFAULT_MAX_RESULTS,
        maxLocalPacks: Int = MAX_LOCAL_PACKS,
        exploredResolver: ((GeoCoordinate) -> Boolean?)? = null,
    ): List<GazetteerSearchResult> {
        if (packs.isEmpty() || OfflineGazetteerSearchEngine.normalize(query).isEmpty()) return emptyList()
        return buildEngine(
            packs = packs,
            cameraCenter = cameraCenter,
            maxLocalPacks = maxLocalPacks,
        ).search(
            query = query,
            cameraCenter = cameraCenter,
            limit = limit,
            exploredResolver = exploredResolver,
        )
    }

    private fun orderPacksByProximity(
        packs: List<PackGazetteerSource>,
        cameraCenter: GeoCoordinate?,
    ): List<PackGazetteerSource> {
        if (cameraCenter == null) {
            return packs.sortedWith(
                compareBy<PackGazetteerSource> { it.bbox.areaDeg2 }
                    .thenBy { it.packId },
            )
        }
        return packs.sortedWith(
            compareBy<PackGazetteerSource> { distanceToBBoxMeters(cameraCenter, it.bbox) }
                .thenBy { it.bbox.areaDeg2 }
                .thenBy {
                    RouteManeuverExtractor.haversineMeters(
                        cameraCenter.latDeg,
                        cameraCenter.lonDeg,
                        it.bbox.center.latDeg,
                        it.bbox.center.lonDeg,
                    )
                }
                .thenBy { it.packId },
        )
    }

    private fun distanceToBBoxMeters(point: GeoCoordinate, bbox: RegionBBox): Double {
        if (bbox.contains(point)) return 0.0
        val clamped = bbox.clamp(point)
        return RouteManeuverExtractor.haversineMeters(
            point.latDeg,
            point.lonDeg,
            clamped.latDeg,
            clamped.lonDeg,
        )
    }

    private fun dedupKeyFor(entry: GazetteerEntry): String {
        val normName = OfflineGazetteerSearchEngine.normalize(entry.nameRu)
        val latBucket = (entry.coordinate.latDeg * 10_000.0).roundToInt()
        val lonBucket = (entry.coordinate.lonDeg * 10_000.0).roundToInt()
        return "${entry.kind.code}|$normName|$latBucket|$lonBucket"
    }
}
