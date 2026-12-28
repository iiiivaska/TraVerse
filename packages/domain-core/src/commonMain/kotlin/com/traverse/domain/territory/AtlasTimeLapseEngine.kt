package com.traverse.domain.territory

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.RideSummary
import com.traverse.domain.privacy.PrivacyZonePolicy
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

@Serializable
enum class TimeLapseScope {
    /** Personal on-device view combining native GPS, file imports, and local Apple HealthKit history. */
    PERSONAL_ALL_SOURCES,

    /** External share / 9:16 postcard scope strictly excluding HealthKit hexes, rides, and timestamps (Apple 5.1.3). */
    SHARE_SAFE_NON_HEALTHKIT,
}

@Serializable
enum class TimeLapsePlaybackSpeed(
    val multiplier: Double,
    val targetDurationSeconds: Int,
    val chipLabelRu: String,
) {
    NORMAL_1X(multiplier = 1.0, targetDurationSeconds = 10, chipLabelRu = "1×"),
    FAST_2X(multiplier = 2.0, targetDurationSeconds = 5, chipLabelRu = "2×"),
}

@Serializable
data class TimedHexUnlock(
    val hexId: HexId,
    val unlockedAtMs: Long,
) : Comparable<TimedHexUnlock> {
    init {
        require(unlockedAtMs >= 0L) { "unlockedAtMs must be non-negative" }
    }

    override fun compareTo(other: TimedHexUnlock): Int {
        val tsCmp = unlockedAtMs.compareTo(other.unlockedAtMs)
        return if (tsCmp != 0) tsCmp else hexId.compareTo(other.hexId)
    }

    // INVARIANT: ADR-006 §5.2 — prevent accidental H3 cell or unlock timestamp leaks in logs/exceptions.
    override fun toString(): String = "TimedHexUnlock(<redacted>)"
}

@Serializable
data class TimeLapseKeyframe(
    val index: Int,
    val epochMs: Long,
    val endExclusiveCellIndex: Int,
    val cumulativeHexCount: Int,
    val deltaHexCount: Int,
    val cumulativeRideCount: Int,
    val cumulativeDistanceMeters: Double,
    val cumulativeDistanceKm: Double,
    val dateLabelRu: String,
) {
    init {
        require(index >= 0) { "index must be non-negative" }
        require(epochMs >= 0L) { "epochMs must be non-negative" }
        require(endExclusiveCellIndex >= 0) { "endExclusiveCellIndex must be non-negative" }
        require(cumulativeHexCount == endExclusiveCellIndex) {
            "cumulativeHexCount ($cumulativeHexCount) must equal endExclusiveCellIndex ($endExclusiveCellIndex)"
        }
        require(deltaHexCount >= 0) { "deltaHexCount must be non-negative" }
        require(cumulativeRideCount >= 0) { "cumulativeRideCount must be non-negative" }
        require(cumulativeDistanceMeters.isFinite() && cumulativeDistanceMeters >= 0.0) {
            "cumulativeDistanceMeters must be finite and non-negative"
        }
    }

    // INVARIANT: ADR-006 §5.2 — redact ride timeline timestamps and metrics in logs/exceptions.
    override fun toString(): String = "TimeLapseKeyframe(<redacted>)"
}

data class AtlasTimeLapseTimeline(
    val scope: TimeLapseScope,
    val privacyZonesMasked: Boolean,
    val sortedHexes: List<TimedHexUnlock>,
    val keyframes: List<TimeLapseKeyframe>,
    val growthCurveNormalized: List<Double>,
    val totalHexCount: Int,
    val totalRideCount: Int,
    val totalDistanceKm: Double,
    val excludedHealthKitHexCount: Int,
    val excludedHealthKitRideCount: Int,
    val maskedPrivacyZoneHexCount: Int,
) {
    val isEmpty: Boolean
        get() = sortedHexes.isEmpty() && keyframes.isEmpty()

    /** Returns an O(1) zero-copy prefix view of unlocked cells up to [keyframeIndex]. */
    fun hexesAtKeyframe(keyframeIndex: Int): List<TimedHexUnlock> {
        if (keyframes.isEmpty() || sortedHexes.isEmpty()) return emptyList()
        val clamped = keyframeIndex.coerceIn(0, keyframes.lastIndex)
        val endExclusive = keyframes[clamped].endExclusiveCellIndex.coerceIn(0, sortedHexes.size)
        return sortedHexes.subList(0, endExclusive)
    }

    fun keyframeAtProgress(progress: Double): TimeLapseKeyframe? {
        if (keyframes.isEmpty()) return null
        val safeProgress = if (progress.isFinite()) progress.coerceIn(0.0, 1.0) else 0.0
        val idx = (safeProgress * keyframes.lastIndex.toDouble()).roundToInt().coerceIn(0, keyframes.lastIndex)
        return keyframes[idx]
    }

    fun initialKeyframeIndex(reduceMotion: Boolean): Int {
        if (keyframes.isEmpty()) return 0
        return if (reduceMotion) keyframes.lastIndex else 0
    }

    fun shouldAutoPlayOnOpen(reduceMotion: Boolean): Boolean =
        !reduceMotion && keyframes.size > 1

    fun playbackFps(reduceMotion: Boolean): Int =
        if (reduceMotion) AtlasTimeLapseEngine.REDUCE_MOTION_FPS else AtlasTimeLapseEngine.SMOOTH_FPS

    // INVARIANT: ADR-006 §5.2 — prevent accidental timeline/H3 leaks in logs/exceptions.
    override fun toString(): String = "AtlasTimeLapseTimeline(<redacted>)"
}

object AtlasTimeLapseEngine {
    const val MAX_KEYFRAMES: Int = 180
    const val GROWTH_CURVE_POINTS: Int = 48
    const val SMOOTH_FPS: Int = 15
    const val REDUCE_MOTION_FPS: Int = 2
    const val PRIVACY_EXTRA_TRIM_MIN_METERS: Double = 50.0
    const val PRIVACY_EXTRA_TRIM_MAX_METERS: Double = 150.0

    private const val MILLIS_PER_DAY: Long = 86_400_000L
    private const val MILLIS_PER_WEEK: Long = 7L * MILLIS_PER_DAY
    private const val METERS_PER_DEG_LAT: Double = 111_320.0
    private const val EARTH_RADIUS_METERS: Double = 6_371_008.8

    private val russianMonthsShortUpper: Array<String> = arrayOf(
        "ЯНВ",
        "ФЕВ",
        "МАР",
        "АПР",
        "МАЙ",
        "ИЮН",
        "ИЮЛ",
        "АВГ",
        "СЕН",
        "ОКТ",
        "НОЯ",
        "ДЕК",
    )

    private data class EffectivePrivacyMask(
        val centerLatDeg: Double,
        val centerLonDeg: Double,
        val radiusMeters: Double,
        val minLat: Double,
        val maxLat: Double,
        val minLon: Double,
        val maxLon: Double,
    )

    private data class KeyframeBucket(
        val epochMs: Long,
        val rideCount: Int,
        val distanceMeters: Double,
    )

    fun buildTimeline(
        unlockedHexes: Collection<Hex>,
        rideSummaries: List<RideSummary>,
        scope: TimeLapseScope = TimeLapseScope.PERSONAL_ALL_SOURCES,
        activePrivacyZones: List<PrivacyZone> = emptyList(),
        maskPrivacyZones: Boolean = false,
        hexCenterResolver: ((HexId) -> GeoCoordinate?)? = null,
        privacyTrimSeed: Long = 0L,
        forExternalShare: Boolean = false,
        allowOnDeviceHealthVisualExport: Boolean = false,
    ): AtlasTimeLapseTimeline {
        // INVARIANT: Apple 5.1.3 & ADR-003 §2.5 — external share ALWAYS enforces PrivacyZone masking, and rejects HealthKit
        // unless allowOnDeviceHealthVisualExport == true after explicit user opt-in for on-device visual export (zero biometrics).
        val effectiveScope = if (forExternalShare && !allowOnDeviceHealthVisualExport) {
            TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT
        } else {
            scope
        }
        val effectiveMaskPrivacy = maskPrivacyZones || forExternalShare

        val activeZones = if (effectiveMaskPrivacy) {
            PrivacyZonePolicy.activeZonesForExport(activePrivacyZones)
        } else {
            emptyList()
        }
        if (activeZones.isNotEmpty()) {
            require(hexCenterResolver != null) {
                "hexCenterResolver is required when PrivacyZone masking is active"
            }
        }

        val privacyMasks = if (activeZones.isNotEmpty()) {
            val extraTrim = PRIVACY_EXTRA_TRIM_MIN_METERS +
                Random(privacyTrimSeed).nextDouble() * (PRIVACY_EXTRA_TRIM_MAX_METERS - PRIVACY_EXTRA_TRIM_MIN_METERS)
            activeZones.map { zone ->
                val effectiveRadius = zone.radiusMeters + extraTrim
                val latPad = effectiveRadius / METERS_PER_DEG_LAT
                val cosLat = cos(zone.effectiveCenterLatDeg * PI / 180.0).coerceAtLeast(0.01)
                val lonPad = effectiveRadius / (METERS_PER_DEG_LAT * cosLat)
                EffectivePrivacyMask(
                    centerLatDeg = zone.effectiveCenterLatDeg,
                    centerLonDeg = zone.effectiveCenterLonDeg,
                    radiusMeters = effectiveRadius,
                    minLat = zone.effectiveCenterLatDeg - latPad,
                    maxLat = zone.effectiveCenterLatDeg + latPad,
                    minLon = zone.effectiveCenterLonDeg - lonPad,
                    maxLon = zone.effectiveCenterLonDeg + lonPad,
                )
            }
        } else {
            emptyList()
        }

        var excludedHkHexCount = 0
        var maskedPrivacyCount = 0
        val earliestByHexRaw = HashMap<Long, Int>(unlockedHexes.size * 2)
        val survivingHexes = ArrayList<TimedHexUnlock>(unlockedHexes.size)

        for (hex in unlockedHexes) {
            if (effectiveScope == TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT && !hex.isSocialAndBackupEligible) {
                excludedHkHexCount++
                continue
            }
            if (privacyMasks.isNotEmpty()) {
                val center = hexCenterResolver?.invoke(hex.id)
                if (center == null || isMaskedByAnyZone(center, privacyMasks)) {
                    maskedPrivacyCount++
                    continue
                }
            }
            val existingIdx = earliestByHexRaw[hex.id.raw]
            if (existingIdx == null) {
                earliestByHexRaw[hex.id.raw] = survivingHexes.size
                survivingHexes.add(
                    TimedHexUnlock(
                        hexId = hex.id,
                        unlockedAtMs = hex.firstUnlockedAtMs,
                    ),
                )
            } else if (hex.firstUnlockedAtMs < survivingHexes[existingIdx].unlockedAtMs) {
                survivingHexes[existingIdx] = TimedHexUnlock(
                    hexId = hex.id,
                    unlockedAtMs = hex.firstUnlockedAtMs,
                )
            }
        }

        // O(N log N) deterministic chronological sort.
        survivingHexes.sort()

        var excludedHkRideCount = 0
        val survivingRides = ArrayList<RideSummary>(rideSummaries.size)
        for (ride in rideSummaries) {
            val isHkOrNonShareable = ride.provenance.sourceProvider.isHealthKit ||
                !ride.provenance.socialVisibilityEligible
            if (effectiveScope == TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT && isHkOrNonShareable) {
                excludedHkRideCount++
                continue
            }
            survivingRides.add(ride)
        }
        survivingRides.sortWith(compareBy<RideSummary> { it.endedAtMs }.thenBy { it.startedAtMs }.thenBy { it.id })

        val buckets = buildKeyframeBuckets(survivingRides, survivingHexes)
        val keyframes = materializeKeyframes(buckets, survivingHexes)
        val growthCurve = buildNormalizedGrowthCurve(keyframes, survivingHexes.size)

        val totalRideCount = keyframes.lastOrNull()?.cumulativeRideCount ?: 0
        val totalDistanceKm = keyframes.lastOrNull()?.cumulativeDistanceKm ?: 0.0

        return AtlasTimeLapseTimeline(
            scope = effectiveScope,
            privacyZonesMasked = effectiveMaskPrivacy,
            sortedHexes = survivingHexes,
            keyframes = keyframes,
            growthCurveNormalized = growthCurve,
            totalHexCount = survivingHexes.size,
            totalRideCount = totalRideCount,
            totalDistanceKm = totalDistanceKm,
            excludedHealthKitHexCount = excludedHkHexCount,
            excludedHealthKitRideCount = excludedHkRideCount,
            maskedPrivacyZoneHexCount = maskedPrivacyCount,
        )
    }

    fun frameDelayMs(
        keyframeCount: Int,
        speed: TimeLapsePlaybackSpeed,
        reduceMotion: Boolean,
    ): Long {
        if (reduceMotion) return 1_000L / REDUCE_MOTION_FPS.toLong()
        val safeCount = keyframeCount.coerceAtLeast(1)
        val idealDelay = (speed.targetDurationSeconds.toLong() * 1_000L) / safeCount.toLong()
        return idealDelay.coerceIn(50L, 500L)
    }

    /** Pure KMP UTC civil date formatter returning Russian short uppercase labels like `"12 ИЮН 2025"`. */
    fun formatUtcDateRu(epochMs: Long): String {
        val safeMs = epochMs.coerceAtLeast(0L)
        val epochDay = safeMs / MILLIS_PER_DAY
        val z = epochDay + 719_468L
        val era = (if (z >= 0L) z else z - 146_096L) / 146_097L
        val doe = z - era * 146_097L
        val yoe = (doe - doe / 1_460L + doe / 36_524L - doe / 146_096L) / 365L
        val y = yoe + era * 400L
        val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
        val mp = (5L * doy + 2L) / 153L
        val day = (doy - (153L * mp + 2L) / 5L + 1L).toInt()
        val month = (mp + if (mp < 10L) 3L else -9L).toInt()
        val year = (y + if (month <= 2) 1L else 0L).toInt()
        val monthLabel = russianMonthsShortUpper[(month - 1).coerceIn(0, 11)]
        return "$day $monthLabel $year"
    }

    private fun buildKeyframeBuckets(
        sortedRides: List<RideSummary>,
        sortedHexes: List<TimedHexUnlock>,
    ): List<KeyframeBucket> {
        if (sortedRides.isEmpty()) {
            if (sortedHexes.isEmpty()) return emptyList()
            return buildHexOnlyBuckets(sortedHexes)
        }

        val baseBuckets = when {
            sortedRides.size <= MAX_KEYFRAMES -> sortedRides.map { ride ->
                KeyframeBucket(
                    epochMs = ride.endedAtMs,
                    rideCount = 1,
                    distanceMeters = ride.distanceMeters,
                )
            }

            else -> {
                val daily = coalesceRidesByInterval(sortedRides, MILLIS_PER_DAY)
                when {
                    daily.size <= MAX_KEYFRAMES -> daily
                    else -> {
                        val weekly = coalesceRidesByInterval(sortedRides, MILLIS_PER_WEEK)
                        if (weekly.size <= MAX_KEYFRAMES) {
                            weekly
                        } else {
                            coalesceBucketsToCap(weekly, MAX_KEYFRAMES)
                        }
                    }
                }
            }
        }

        val lastHexTs = sortedHexes.lastOrNull()?.unlockedAtMs ?: return baseBuckets
        val lastBucket = baseBuckets.last()
        if (lastBucket.epochMs >= lastHexTs) return baseBuckets

        val mutable = baseBuckets.toMutableList()
        if (mutable.size < MAX_KEYFRAMES) {
            mutable.add(KeyframeBucket(epochMs = lastHexTs, rideCount = 0, distanceMeters = 0.0))
        } else {
            mutable[mutable.lastIndex] = lastBucket.copy(epochMs = lastHexTs)
        }
        return mutable
    }

    private fun buildHexOnlyBuckets(sortedHexes: List<TimedHexUnlock>): List<KeyframeBucket> {
        val daily = coalesceHexesByInterval(sortedHexes, MILLIS_PER_DAY)
        if (daily.size <= MAX_KEYFRAMES) return daily
        val weekly = coalesceHexesByInterval(sortedHexes, MILLIS_PER_WEEK)
        if (weekly.size <= MAX_KEYFRAMES) return weekly
        return coalesceBucketsToCap(weekly, MAX_KEYFRAMES)
    }

    private fun coalesceHexesByInterval(
        sortedHexes: List<TimedHexUnlock>,
        intervalMs: Long,
    ): List<KeyframeBucket> {
        val result = ArrayList<KeyframeBucket>()
        var currentKey = sortedHexes.first().unlockedAtMs / intervalMs
        var maxEpoch = sortedHexes.first().unlockedAtMs
        for (i in 1 until sortedHexes.size) {
            val ts = sortedHexes[i].unlockedAtMs
            val key = ts / intervalMs
            if (key == currentKey) {
                if (ts > maxEpoch) maxEpoch = ts
            } else {
                result.add(KeyframeBucket(epochMs = maxEpoch, rideCount = 0, distanceMeters = 0.0))
                currentKey = key
                maxEpoch = ts
            }
        }
        result.add(KeyframeBucket(epochMs = maxEpoch, rideCount = 0, distanceMeters = 0.0))
        return result
    }

    private fun coalesceRidesByInterval(
        sortedRides: List<RideSummary>,
        intervalMs: Long,
    ): List<KeyframeBucket> {
        val result = ArrayList<KeyframeBucket>()
        var currentKey = sortedRides.first().endedAtMs / intervalMs
        var maxEpoch = sortedRides.first().endedAtMs
        var rideCount = 1
        var distMeters = sortedRides.first().distanceMeters

        for (i in 1 until sortedRides.size) {
            val ride = sortedRides[i]
            val key = ride.endedAtMs / intervalMs
            if (key == currentKey) {
                if (ride.endedAtMs > maxEpoch) maxEpoch = ride.endedAtMs
                rideCount += 1
                distMeters += ride.distanceMeters
            } else {
                result.add(KeyframeBucket(epochMs = maxEpoch, rideCount = rideCount, distanceMeters = distMeters))
                currentKey = key
                maxEpoch = ride.endedAtMs
                rideCount = 1
                distMeters = ride.distanceMeters
            }
        }
        result.add(KeyframeBucket(epochMs = maxEpoch, rideCount = rideCount, distanceMeters = distMeters))
        return result
    }

    private fun coalesceBucketsToCap(
        buckets: List<KeyframeBucket>,
        maxCount: Int,
    ): List<KeyframeBucket> {
        if (buckets.size <= maxCount) return buckets
        val result = ArrayList<KeyframeBucket>(maxCount)
        val n = buckets.size
        for (slot in 0 until maxCount) {
            val startIdx = (slot * n) / maxCount
            val endExclusive = ((slot + 1) * n) / maxCount
            var maxEpoch = buckets[startIdx].epochMs
            var rides = 0
            var dist = 0.0
            for (idx in startIdx until endExclusive) {
                val b = buckets[idx]
                if (b.epochMs > maxEpoch) maxEpoch = b.epochMs
                rides += b.rideCount
                dist += b.distanceMeters
            }
            result.add(KeyframeBucket(epochMs = maxEpoch, rideCount = rides, distanceMeters = dist))
        }
        return result
    }

    private fun materializeKeyframes(
        buckets: List<KeyframeBucket>,
        sortedHexes: List<TimedHexUnlock>,
    ): List<TimeLapseKeyframe> {
        if (buckets.isEmpty()) return emptyList()
        val keyframes = ArrayList<TimeLapseKeyframe>(buckets.size)
        var prevEndExclusive = 0
        var cumulativeRides = 0
        var cumulativeDistanceMeters = 0.0

        for (idx in buckets.indices) {
            val bucket = buckets[idx]
            cumulativeRides += bucket.rideCount
            cumulativeDistanceMeters += bucket.distanceMeters

            val endExclusive = upperBoundByTimestamp(sortedHexes, bucket.epochMs)
            val delta = (endExclusive - prevEndExclusive).coerceAtLeast(0)
            prevEndExclusive = endExclusive

            keyframes.add(
                TimeLapseKeyframe(
                    index = idx,
                    epochMs = bucket.epochMs,
                    endExclusiveCellIndex = endExclusive,
                    cumulativeHexCount = endExclusive,
                    deltaHexCount = delta,
                    cumulativeRideCount = cumulativeRides,
                    cumulativeDistanceMeters = cumulativeDistanceMeters,
                    cumulativeDistanceKm = cumulativeDistanceMeters / 1_000.0,
                    dateLabelRu = formatUtcDateRu(bucket.epochMs),
                ),
            )
        }
        return keyframes
    }

    private fun upperBoundByTimestamp(
        sortedHexes: List<TimedHexUnlock>,
        targetEpochMs: Long,
    ): Int {
        var lo = 0
        var hi = sortedHexes.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (sortedHexes[mid].unlockedAtMs <= targetEpochMs) {
                lo = mid + 1
            } else {
                hi = mid
            }
        }
        return lo
    }

    private fun buildNormalizedGrowthCurve(
        keyframes: List<TimeLapseKeyframe>,
        totalHexCount: Int,
    ): List<Double> {
        if (keyframes.isEmpty()) return emptyList()
        val denom = maxOf(1, totalHexCount).toDouble()
        val lastIdx = keyframes.lastIndex
        val result = ArrayList<Double>(GROWTH_CURVE_POINTS)
        for (i in 0 until GROWTH_CURVE_POINTS) {
            val kfIdx = if (lastIdx == 0) {
                0
            } else {
                ((i.toDouble() / (GROWTH_CURVE_POINTS - 1).toDouble()) * lastIdx.toDouble())
                    .roundToInt()
                    .coerceIn(0, lastIdx)
            }
            val normalized = (keyframes[kfIdx].cumulativeHexCount.toDouble() / denom).coerceIn(0.0, 1.0)
            result.add(normalized)
        }
        return result
    }

    private fun isMaskedByAnyZone(
        point: GeoCoordinate,
        masks: List<EffectivePrivacyMask>,
    ): Boolean {
        val lat = point.latDeg
        val lon = point.lonDeg
        for (mask in masks) {
            if (lat < mask.minLat || lat > mask.maxLat) continue
            val wrapsAntimeridian = mask.minLon < -180.0 || mask.maxLon > 180.0
            if (!wrapsAntimeridian && (lon < mask.minLon || lon > mask.maxLon)) continue
            if (haversineMeters(lat, lon, mask.centerLatDeg, mask.centerLonDeg) <= mask.radiusMeters) {
                return true
            }
        }
        return false
    }

    private fun haversineMeters(
        lat1Deg: Double,
        lon1Deg: Double,
        lat2Deg: Double,
        lon2Deg: Double,
    ): Double {
        val dLat = (lat2Deg - lat1Deg) * PI / 180.0
        val dLon = (lon2Deg - lon1Deg) * PI / 180.0
        val lat1 = lat1Deg * PI / 180.0
        val lat2 = lat2Deg * PI / 180.0
        val sinLat = sin(dLat * 0.5)
        val sinLon = sin(dLon * 0.5)
        val h = (sinLat * sinLat + cos(lat1) * cos(lat2) * sinLon * sinLon).coerceIn(0.0, 1.0)
        return 2.0 * EARTH_RADIUS_METERS * asin(sqrt(h))
    }
}
