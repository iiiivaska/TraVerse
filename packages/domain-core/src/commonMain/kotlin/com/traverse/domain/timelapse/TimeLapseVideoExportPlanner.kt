package com.traverse.domain.timelapse

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.RideSummary
import com.traverse.domain.ports.ClipCircle
import com.traverse.domain.privacy.PrivacyZonePolicy
import com.traverse.domain.territory.AtlasTimeLapseEngine
import com.traverse.domain.territory.AtlasTimeLapseTimeline
import com.traverse.domain.territory.TimeLapseScope
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.random.Random

@Serializable
enum class TimeLapseVideoResolution(
    val widthPx: Int,
    val heightPx: Int,
    val bitrateBps: Int,
    val safeTopPx: Int,
    val safeBottomPx: Int,
    val safeSidePx: Int,
) {
    HD_1080P(
        widthPx = 1080,
        heightPx = 1920,
        bitrateBps = 6_000_000,
        safeTopPx = 120,
        safeBottomPx = 140,
        safeSidePx = 48,
    ),
    HD_720P(
        widthPx = 720,
        heightPx = 1280,
        bitrateBps = 3_500_000,
        safeTopPx = 80,
        safeBottomPx = 93,
        safeSidePx = 32,
    ),
    ;

    companion object {
        fun negotiate(
            supports1080p: Boolean,
            isLowRamDevice: Boolean = false,
        ): TimeLapseVideoResolution =
            if (supports1080p && !isLowRamDevice) HD_1080P else HD_720P
    }
}

@Serializable
enum class TimeLapseVideoPhase {
    OPENING_HOLD,
    GROWTH,
    FINAL_HOLD,
}

@Serializable
enum class TimeLapseVideoExportRejectionReason {
    NO_SHAREABLE_DATA,
}

data class TimeLapseVideoFrameSpec(
    val frameIndex: Int,
    val presentationTimeNs: Long,
    val phase: TimeLapseVideoPhase,
    val keyframeIndex: Int,
    val revealedHexCount: Int,
    val cumulativeDistanceMeters: Double,
    val cityPercentTenths: Int,
    val epochTimestampMs: Long,
    val activeRideHighlightCoord: GeoCoordinate?,
    val contourDirty: Boolean,
    val scaleFactor: Double,
    val openingPillAlpha: Double,
    val footerFadeAlpha: Double,
) {
    init {
        require(frameIndex >= 0) { "frameIndex must be non-negative" }
        require(presentationTimeNs >= 0L) { "presentationTimeNs must be non-negative" }
        require(keyframeIndex >= 0) { "keyframeIndex must be non-negative" }
        require(revealedHexCount >= 0) { "revealedHexCount must be non-negative" }
        require(cumulativeDistanceMeters.isFinite() && cumulativeDistanceMeters >= 0.0) {
            "cumulativeDistanceMeters must be finite and non-negative"
        }
        require(cityPercentTenths in 0..1_000) { "cityPercentTenths must be in 0..1000" }
        require(epochTimestampMs >= 0L) { "epochTimestampMs must be non-negative" }
        require(scaleFactor.isFinite() && scaleFactor > 0.0) { "scaleFactor must be finite and positive" }
        require(openingPillAlpha.isFinite() && openingPillAlpha in 0.0..1.0) {
            "openingPillAlpha must be in [0, 1]"
        }
        require(footerFadeAlpha.isFinite() && footerFadeAlpha in 0.0..1.0) {
            "footerFadeAlpha must be in [0, 1]"
        }
    }

    // INVARIANT: ADR-006 §5.2 — never leak active ride highlight coordinates or ride timeline metrics in logs.
    override fun toString(): String = "TimeLapseVideoFrameSpec(<redacted>)"
}

data class TimeLapseVideoExportPlan(
    val resolution: TimeLapseVideoResolution,
    val fps: Int,
    val totalFrames: Int,
    val durationSeconds: Double,
    val cameraFrame: WebMercatorCameraFrame,
    val timeline: AtlasTimeLapseTimeline,
    val frames: List<TimeLapseVideoFrameSpec>,
    val appliedPrivacyCircles: List<ClipCircle>,
    val hasActivePrivacyZone: Boolean,
    val privacyBadgeTextRu: String?,
    val footerBrandText: String,
    val attributionText: String,
    val cityNameRu: String?,
    val periodLabelRu: String?,
    val contourRebuildFrameCount: Int,
) {
    // INVARIANT: ADR-006 §5.2 — redact camera bounds, privacy circles, city name, and frame timeline.
    override fun toString(): String = "TimeLapseVideoExportPlan(<redacted>)"
}

sealed interface TimeLapseVideoExportPlanResult {
    data class Ready(val plan: TimeLapseVideoExportPlan) : TimeLapseVideoExportPlanResult {
        override fun toString(): String = "TimeLapseVideoExportPlanResult.Ready(<redacted>)"
    }

    data class Rejected(
        val reason: TimeLapseVideoExportRejectionReason,
        val messageRu: String,
        val excludedHealthKitHexCount: Int = 0,
        val maskedPrivacyZoneHexCount: Int = 0,
    ) : TimeLapseVideoExportPlanResult {
        override fun toString(): String = "TimeLapseVideoExportPlanResult.Rejected(reason=$reason)"
    }
}

object TimeLapseVideoExportPlanner {
    const val FPS: Int = 30
    const val TOTAL_FRAMES: Int = 210
    const val DURATION_SECONDS: Double = 7.0
    const val OPENING_HOLD_START_FRAME: Int = 0
    const val OPENING_HOLD_END_FRAME: Int = 23
    const val GROWTH_START_FRAME: Int = 24
    const val GROWTH_END_FRAME: Int = 173
    const val FINAL_HOLD_START_FRAME: Int = 174
    const val FINAL_HOLD_END_FRAME: Int = 209
    const val FINAL_HOLD_MIN_SCALE_FACTOR: Double = 0.96
    const val MIN_CAMERA_SPAN_METERS: Double = 2_500.0
    const val FOOTER_BRAND_TEXT: String = "TraVerse · traverse.bike"
    const val ATTRIBUTION_TEXT: String = "© OpenStreetMap contributors"

    private const val NANOS_PER_SECOND: Long = 1_000_000_000L

    fun buildPlan(
        shareSafeUnlockedHexes: Collection<Hex>,
        rideSummaries: List<RideSummary>,
        activePrivacyZones: List<PrivacyZone>,
        hexCenterResolver: (HexId) -> GeoCoordinate?,
        privacyTrimSeed: Long,
        resolution: TimeLapseVideoResolution = TimeLapseVideoResolution.HD_1080P,
        totalRideableHexCount: Long? = null,
        cityNameRu: String? = null,
        periodLabelRu: String? = null,
        allowOnDeviceHealthVisualExport: Boolean = false,
    ): TimeLapseVideoExportPlanResult {
        // INVARIANT: Apple 5.1.3 — external 9:16 MP4 video export rejects HealthKit-only data by default unless
        // allowOnDeviceHealthVisualExport == true after explicit user opt-in (100% on-device, zero biometrics, PrivacyZone mandatory).
        val eligibleHexes = if (allowOnDeviceHealthVisualExport) {
            shareSafeUnlockedHexes.toList()
        } else {
            shareSafeUnlockedHexes.filter { it.isSocialAndBackupEligible }
        }
        val preFilteredHkHexCount = shareSafeUnlockedHexes.size - eligibleHexes.size
        if (eligibleHexes.isEmpty()) {
            return TimeLapseVideoExportPlanResult.Rejected(
                reason = TimeLapseVideoExportRejectionReason.NO_SHAREABLE_DATA,
                messageRu = "Нет поездок, доступных для видео. Данные Apple Health не экспортируются.",
                excludedHealthKitHexCount = preFilteredHkHexCount,
                maskedPrivacyZoneHexCount = 0,
            )
        }

        val activeZones = PrivacyZonePolicy.activeZonesForExport(activePrivacyZones)
        val extraTrimMeters = if (activeZones.isNotEmpty()) {
            AtlasTimeLapseEngine.PRIVACY_EXTRA_TRIM_MIN_METERS +
                Random(privacyTrimSeed).nextDouble() *
                (AtlasTimeLapseEngine.PRIVACY_EXTRA_TRIM_MAX_METERS - AtlasTimeLapseEngine.PRIVACY_EXTRA_TRIM_MIN_METERS)
        } else {
            0.0
        }
        val appliedPrivacyCircles = activeZones.map { zone ->
            ClipCircle(
                centerLatDeg = zone.effectiveCenterLatDeg,
                centerLonDeg = zone.effectiveCenterLonDeg,
                radiusMeters = zone.radiusMeters + extraTrimMeters,
            )
        }

        // INVARIANT: ADR-003 §2.5 & Apple 5.1.3 — mask PrivacyZone (effectiveCenter + 50..150 m trim) BEFORE computing camera bbox.
        val timeline = AtlasTimeLapseEngine.buildTimeline(
            unlockedHexes = eligibleHexes,
            rideSummaries = rideSummaries,
            scope = if (allowOnDeviceHealthVisualExport) {
                TimeLapseScope.PERSONAL_ALL_SOURCES
            } else {
                TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT
            },
            activePrivacyZones = activeZones,
            maskPrivacyZones = true,
            hexCenterResolver = hexCenterResolver,
            privacyTrimSeed = privacyTrimSeed,
            forExternalShare = true,
            allowOnDeviceHealthVisualExport = allowOnDeviceHealthVisualExport,
        )

        val totalExcludedHk = preFilteredHkHexCount + timeline.excludedHealthKitHexCount
        if (timeline.sortedHexes.isEmpty() || timeline.keyframes.isEmpty()) {
            return TimeLapseVideoExportPlanResult.Rejected(
                reason = TimeLapseVideoExportRejectionReason.NO_SHAREABLE_DATA,
                messageRu = "Нет открытых гексов вне зон приватности для экспорта видео.",
                excludedHealthKitHexCount = totalExcludedHk,
                maskedPrivacyZoneHexCount = timeline.maskedPrivacyZoneHexCount,
            )
        }

        val resolvedCoordByHex = HashMap<HexId, GeoCoordinate>(timeline.sortedHexes.size * 2)
        val survivingCoords = ArrayList<GeoCoordinate>(timeline.sortedHexes.size)
        for (timedHex in timeline.sortedHexes) {
            val coord = hexCenterResolver(timedHex.hexId) ?: continue
            resolvedCoordByHex[timedHex.hexId] = coord
            survivingCoords.add(coord)
        }
        if (survivingCoords.isEmpty()) {
            return TimeLapseVideoExportPlanResult.Rejected(
                reason = TimeLapseVideoExportRejectionReason.NO_SHAREABLE_DATA,
                messageRu = "Не удалось определить координаты открытых гексов для видео.",
                excludedHealthKitHexCount = totalExcludedHk,
                maskedPrivacyZoneHexCount = timeline.maskedPrivacyZoneHexCount,
            )
        }

        val postMaskBounds = computeMinimalGeoBounds(survivingCoords)
        val cameraFrame = WebMercatorFrameProjector.fitToGeoBounds(
            minLat = postMaskBounds.minLat,
            maxLat = postMaskBounds.maxLat,
            minLon = postMaskBounds.minLon,
            maxLon = postMaskBounds.maxLon,
            viewportWidthPx = resolution.widthPx,
            viewportHeightPx = resolution.heightPx,
            safeTopPx = resolution.safeTopPx,
            safeBottomPx = resolution.safeBottomPx,
            safeSidePx = resolution.safeSidePx,
            minSpanMeters = MIN_CAMERA_SPAN_METERS,
        )

        val frames = buildFrameSchedule(
            timeline = timeline,
            resolvedCoordByHex = resolvedCoordByHex,
            totalRideableHexCount = totalRideableHexCount,
        )
        val contourRebuildCount = frames.count { it.contourDirty }
        val hasActivePrivacyZone = activeZones.isNotEmpty()
        val privacyBadgeTextRu = if (hasActivePrivacyZone) {
            val homeZones = activeZones.filter { it.kind == PrivacyZoneKind.HOME }
            if (homeZones.isNotEmpty()) {
                val badgeRadiusMeters = homeZones.maxOf { it.radiusMeters }.roundToInt()
                "Дом скрыт · $badgeRadiusMeters м"
            } else {
                val badgeRadiusMeters = activeZones.maxOf { it.radiusMeters }.roundToInt()
                "Зона скрыта · $badgeRadiusMeters м"
            }
        } else {
            null
        }

        return TimeLapseVideoExportPlanResult.Ready(
            plan = TimeLapseVideoExportPlan(
                resolution = resolution,
                fps = FPS,
                totalFrames = TOTAL_FRAMES,
                durationSeconds = DURATION_SECONDS,
                cameraFrame = cameraFrame,
                timeline = timeline,
                frames = frames,
                appliedPrivacyCircles = appliedPrivacyCircles,
                hasActivePrivacyZone = hasActivePrivacyZone,
                privacyBadgeTextRu = privacyBadgeTextRu,
                footerBrandText = FOOTER_BRAND_TEXT,
                attributionText = ATTRIBUTION_TEXT,
                cityNameRu = cityNameRu?.trim()?.takeIf { it.isNotEmpty() },
                periodLabelRu = periodLabelRu?.trim()?.takeIf { it.isNotEmpty() },
                contourRebuildFrameCount = contourRebuildCount,
            ),
        )
    }

    private fun buildFrameSchedule(
        timeline: AtlasTimeLapseTimeline,
        resolvedCoordByHex: Map<HexId, GeoCoordinate>,
        totalRideableHexCount: Long?,
    ): List<TimeLapseVideoFrameSpec> {
        val frames = ArrayList<TimeLapseVideoFrameSpec>(TOTAL_FRAMES)
        val keyframes = timeline.keyframes
        val lastKeyframeIdx = keyframes.lastIndex
        val firstEpochMs = keyframes.first().epochMs
        val lastKeyframe = keyframes.last()
        var previousRevealedHexCount = -1

        for (frameIndex in 0 until TOTAL_FRAMES) {
            val ptsNs = (frameIndex.toLong() * NANOS_PER_SECOND) / FPS.toLong()
            val spec = when (frameIndex) {
                in OPENING_HOLD_START_FRAME..OPENING_HOLD_END_FRAME -> {
                    val revealed = 0
                    val dirty = frameIndex == 0 || revealed != previousRevealedHexCount
                    previousRevealedHexCount = revealed
                    TimeLapseVideoFrameSpec(
                        frameIndex = frameIndex,
                        presentationTimeNs = ptsNs,
                        phase = TimeLapseVideoPhase.OPENING_HOLD,
                        keyframeIndex = 0,
                        revealedHexCount = revealed,
                        cumulativeDistanceMeters = 0.0,
                        cityPercentTenths = 0,
                        epochTimestampMs = firstEpochMs,
                        activeRideHighlightCoord = null,
                        contourDirty = dirty,
                        scaleFactor = 1.0,
                        openingPillAlpha = 1.0,
                        footerFadeAlpha = 0.0,
                    )
                }

                in GROWTH_START_FRAME..GROWTH_END_FRAME -> {
                    val linearProgress = (frameIndex - GROWTH_START_FRAME).toDouble() /
                        (GROWTH_END_FRAME - GROWTH_START_FRAME).toDouble()
                    val eased = easeInOutCosine(linearProgress)
                    val kfIndex = (eased * lastKeyframeIdx.toDouble()).roundToInt().coerceIn(0, lastKeyframeIdx)
                    val kf = keyframes[kfIndex]
                    val revealed = kf.cumulativeHexCount
                    val dirty = revealed != previousRevealedHexCount
                    previousRevealedHexCount = revealed
                    val highlightCoord = if (kf.endExclusiveCellIndex > 0) {
                        val newestHex = timeline.sortedHexes[kf.endExclusiveCellIndex - 1].hexId
                        resolvedCoordByHex[newestHex]
                    } else {
                        null
                    }
                    TimeLapseVideoFrameSpec(
                        frameIndex = frameIndex,
                        presentationTimeNs = ptsNs,
                        phase = TimeLapseVideoPhase.GROWTH,
                        keyframeIndex = kfIndex,
                        revealedHexCount = revealed,
                        cumulativeDistanceMeters = kf.cumulativeDistanceMeters,
                        cityPercentTenths = computeCityPercentTenths(revealed, totalRideableHexCount),
                        epochTimestampMs = kf.epochMs,
                        activeRideHighlightCoord = highlightCoord,
                        contourDirty = dirty,
                        scaleFactor = 1.0,
                        openingPillAlpha = 0.0,
                        footerFadeAlpha = 0.0,
                    )
                }

                else -> {
                    val holdProgress = (frameIndex - FINAL_HOLD_START_FRAME).toDouble() /
                        (FINAL_HOLD_END_FRAME - FINAL_HOLD_START_FRAME).toDouble()
                    val easedHold = easeInOutCosine(holdProgress)
                    val revealed = lastKeyframe.cumulativeHexCount
                    val dirty = revealed != previousRevealedHexCount
                    previousRevealedHexCount = revealed
                    val scaleFactor = 1.0 - (1.0 - FINAL_HOLD_MIN_SCALE_FACTOR) * easedHold
                    TimeLapseVideoFrameSpec(
                        frameIndex = frameIndex,
                        presentationTimeNs = ptsNs,
                        phase = TimeLapseVideoPhase.FINAL_HOLD,
                        keyframeIndex = lastKeyframeIdx,
                        revealedHexCount = revealed,
                        cumulativeDistanceMeters = lastKeyframe.cumulativeDistanceMeters,
                        cityPercentTenths = computeCityPercentTenths(revealed, totalRideableHexCount),
                        epochTimestampMs = lastKeyframe.epochMs,
                        activeRideHighlightCoord = null,
                        contourDirty = dirty,
                        scaleFactor = scaleFactor,
                        openingPillAlpha = 0.0,
                        footerFadeAlpha = easedHold.coerceIn(0.0, 1.0),
                    )
                }
            }
            frames.add(spec)
        }
        return frames
    }

    private fun easeInOutCosine(t: Double): Double {
        val clamped = t.coerceIn(0.0, 1.0)
        return 0.5 - 0.5 * cos(PI * clamped)
    }

    private fun computeCityPercentTenths(
        revealedHexCount: Int,
        totalRideableHexCount: Long?,
    ): Int {
        if (totalRideableHexCount == null || totalRideableHexCount <= 0L || revealedHexCount <= 0) return 0
        return ((revealedHexCount.toDouble() / totalRideableHexCount.toDouble()) * 1_000.0)
            .roundToInt()
            .coerceIn(0, 1_000)
    }

    private data class MinimalGeoBounds(
        val minLat: Double,
        val maxLat: Double,
        val minLon: Double,
        val maxLon: Double,
    )

    private fun computeMinimalGeoBounds(coords: List<GeoCoordinate>): MinimalGeoBounds {
        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        val sortedLons = DoubleArray(coords.size)
        for (i in coords.indices) {
            val c = coords[i]
            if (c.latDeg < minLat) minLat = c.latDeg
            if (c.latDeg > maxLat) maxLat = c.latDeg
            sortedLons[i] = WebMercatorFrameProjector.normalizeLonDeg(c.lonDeg)
        }
        sortedLons.sort()

        if (sortedLons.size == 1) {
            return MinimalGeoBounds(minLat, maxLat, sortedLons[0], sortedLons[0])
        }

        // Complement of the largest longitudinal gap gives the minimal arc (antimeridian-safe).
        var maxGap = (sortedLons[0] + 360.0) - sortedLons[sortedLons.lastIndex]
        var gapAfterIndex = sortedLons.lastIndex
        for (i in 0 until sortedLons.lastIndex) {
            val gap = sortedLons[i + 1] - sortedLons[i]
            if (gap > maxGap) {
                maxGap = gap
                gapAfterIndex = i
            }
        }
        val minLon = sortedLons[(gapAfterIndex + 1) % sortedLons.size]
        val maxLon = sortedLons[gapAfterIndex]
        return MinimalGeoBounds(minLat = minLat, maxLat = maxLat, minLon = minLon, maxLon = maxLon)
    }
}
