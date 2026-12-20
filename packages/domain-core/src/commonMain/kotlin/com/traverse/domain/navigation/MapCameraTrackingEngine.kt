package com.traverse.domain.navigation

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.quest.RegionBBox
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

@Serializable
enum class MapCameraTrackingMode {
    /** User panned/zoomed manually; camera will auto-recenter after 8s only during Active Ride HUD. */
    FREE_PAN,
    /** Camera centers on live rider position with North at top (bearing = 0°, pitch = 0°). */
    FOLLOW_NORTH_UP,
    /** Camera centers on live rider position rotated to travel course (bearing = smoothedCourseDeg, pitch = 28° or 0° with Reduce Motion). */
    FOLLOW_HEADING_UP,
}

@Serializable
enum class GpsSignalQuality(val badgeLabelRu: String) {
    EXCELLENT("GPS ОТЛ"),
    GOOD("GPS НОРМ"),
    WEAK("GPS СЛАБ"),
    POOR_FILTERED("GPS >40М"),
    NO_SIGNAL("НЕТ GPS"),
}

@Serializable
enum class OfflineCoverageStatus {
    /** Rider (or viewport center) is inside active downloaded Region Pack street tiles (z0–z15 + Valhalla). */
    ACTIVE_PACK_COVERED,
    /** Outside active pack, but another ALREADY downloaded local pack covers this point (1-tap switch!). */
    OTHER_DOWNLOADED_PACK_AVAILABLE,
    /** Outside all downloaded packs — rendering bundled world overview z0–z6 only; prompt download. */
    WORLD_OVERVIEW_ONLY,
    /** Zero Region Packs downloaded yet. */
    NO_PACK_INSTALLED,
}

@Serializable
enum class HeadingSource {
    GPS_COURSE,
    DISPLACEMENT_AZIMUTH,
    COMPASS,
    HELD_LAST_STABLE,
    NONE,
}

data class ResolvedHeading(
    val headingDeg: Double?,
    val source: HeadingSource,
    val smoothingAlpha: Double,
)

data class PackCoverageCandidate(
    val packId: String,
    val name: String,
    val bbox: RegionBBox,
    val isDownloaded: Boolean,
) {
    init {
        require(packId.isNotBlank()) { "packId must not be blank" }
        require(name.isNotBlank()) { "name must not be blank" }
    }

    // INVARIANT: ADR-006 §5.2 — redact pack bounds and identifiers in logs/exceptions.
    override fun toString(): String = "PackCoverageCandidate(<redacted>)"
}

data class OfflineCoverageAssessment(
    val status: OfflineCoverageStatus,
    val activePackName: String? = null,
    val suggestedPackId: String? = null,
    val suggestedPackName: String? = null,
    val badgeTextRu: String,
) {
    // INVARIANT: ADR-006 §5.2 — redact region pack location hints in logs/exceptions.
    override fun toString(): String = "OfflineCoverageAssessment(<redacted>)"
}

data class CameraTrackingSnapshot(
    val mode: MapCameraTrackingMode,
    val resumeModeAfterAutoRecenter: MapCameraTrackingMode,
    val cameraBearingDeg: Double,
    val cameraPitchDeg: Double,
    val smoothedHeadingDeg: Double?,
    val headingSource: HeadingSource,
    val freePanStartedAtMs: Long?,
    val autoRecenterRemainingSeconds: Int?,
    val shouldShowCompassRose: Boolean,
    val animateCamera: Boolean,
) {
    // INVARIANT: ADR-006 §5.2 — redact camera heading/timing telemetry in logs/exceptions.
    override fun toString(): String = "CameraTrackingSnapshot(<redacted>)"
}

class MapCameraTrackingEngine(
    initialMode: MapCameraTrackingMode = MapCameraTrackingMode.FOLLOW_NORTH_UP,
    reduceMotion: Boolean = false,
) {
    private var mode: MapCameraTrackingMode = initialMode
    private var resumeMode: MapCameraTrackingMode =
        if (initialMode == MapCameraTrackingMode.FREE_PAN) MapCameraTrackingMode.FOLLOW_HEADING_UP else initialMode
    private var manualCameraBearingDeg: Double = 0.0
    private var smoothedHeadingDeg: Double? = null
    private var lastHeadingSource: HeadingSource = HeadingSource.NONE
    private var freePanStartedAtMs: Long? = null
    private var lastDisplacementAnchor: GeoCoordinate? = null
    private var reduceMotionEnabled: Boolean = reduceMotion

    fun currentSnapshot(
        nowMs: Long = 0L,
        isActiveRideRecording: Boolean = false,
    ): CameraTrackingSnapshot = buildSnapshot(nowMs = nowMs, isActiveRideRecording = isActiveRideRecording)

    fun setReduceMotion(
        enabled: Boolean,
        nowMs: Long = 0L,
        isActiveRideRecording: Boolean = false,
    ): CameraTrackingSnapshot {
        reduceMotionEnabled = enabled
        return buildSnapshot(nowMs = nowMs, isActiveRideRecording = isActiveRideRecording)
    }

    fun setMode(
        newMode: MapCameraTrackingMode,
        nowMs: Long = 0L,
        isActiveRideRecording: Boolean = false,
    ): CameraTrackingSnapshot {
        mode = newMode
        if (newMode != MapCameraTrackingMode.FREE_PAN) {
            resumeMode = newMode
            freePanStartedAtMs = null
        } else {
            freePanStartedAtMs = nowMs
        }
        return buildSnapshot(nowMs = nowMs, isActiveRideRecording = isActiveRideRecording)
    }

    fun onUserPanOrRotateGesture(
        nowMs: Long,
        currentCameraBearingDeg: Double? = null,
        isActiveRideRecording: Boolean = false,
    ): CameraTrackingSnapshot {
        if (mode != MapCameraTrackingMode.FREE_PAN) {
            resumeMode = mode
        }
        val effectiveBearing = currentCameraBearingDeg
            ?.takeIf { it.isFinite() }
            ?.let(::normalizeDegrees)
            ?: currentCameraBearingDegInternal()
        mode = MapCameraTrackingMode.FREE_PAN
        manualCameraBearingDeg = effectiveBearing
        freePanStartedAtMs = nowMs
        return buildSnapshot(nowMs = nowMs, isActiveRideRecording = isActiveRideRecording)
    }

    fun onCycleTrackingButtonTapped(
        nowMs: Long = 0L,
        isActiveRideRecording: Boolean = false,
    ): CameraTrackingSnapshot {
        val nextMode = when (mode) {
            MapCameraTrackingMode.FREE_PAN -> MapCameraTrackingMode.FOLLOW_NORTH_UP
            MapCameraTrackingMode.FOLLOW_NORTH_UP -> MapCameraTrackingMode.FOLLOW_HEADING_UP
            MapCameraTrackingMode.FOLLOW_HEADING_UP -> MapCameraTrackingMode.FOLLOW_NORTH_UP
        }
        mode = nextMode
        resumeMode = nextMode
        freePanStartedAtMs = null
        return buildSnapshot(nowMs = nowMs, isActiveRideRecording = isActiveRideRecording)
    }

    fun onManualRecenterInHud(
        nowMs: Long = 0L,
        isActiveRideRecording: Boolean = true,
    ): CameraTrackingSnapshot {
        val target = if (resumeMode == MapCameraTrackingMode.FREE_PAN) {
            MapCameraTrackingMode.FOLLOW_HEADING_UP
        } else {
            resumeMode
        }
        mode = target
        freePanStartedAtMs = null
        return buildSnapshot(nowMs = nowMs, isActiveRideRecording = isActiveRideRecording)
    }

    fun onCompassRoseTapped(
        nowMs: Long = 0L,
        isActiveRideRecording: Boolean = false,
    ): CameraTrackingSnapshot {
        when (mode) {
            MapCameraTrackingMode.FOLLOW_HEADING_UP -> {
                mode = MapCameraTrackingMode.FOLLOW_NORTH_UP
                resumeMode = MapCameraTrackingMode.FOLLOW_NORTH_UP
                freePanStartedAtMs = null
            }

            MapCameraTrackingMode.FOLLOW_NORTH_UP -> {
                freePanStartedAtMs = null
            }

            MapCameraTrackingMode.FREE_PAN -> {
                manualCameraBearingDeg = 0.0
            }
        }
        return buildSnapshot(nowMs = nowMs, isActiveRideRecording = isActiveRideRecording)
    }

    fun onTick(
        nowMs: Long,
        isActiveRideRecording: Boolean,
    ): CameraTrackingSnapshot {
        maybeAutoRecenter(nowMs = nowMs, isActiveRideRecording = isActiveRideRecording)
        return buildSnapshot(nowMs = nowMs, isActiveRideRecording = isActiveRideRecording)
    }

    fun onLocationUpdate(
        fix: GeoCoordinate,
        speedMps: Double?,
        gpsCourseDeg: Double?,
        compassHeadingDeg: Double? = null,
        compassAccuracyDeg: Double? = null,
        nowMs: Long,
        isActiveRideRecording: Boolean = false,
    ): CameraTrackingSnapshot {
        val resolved = resolveHeadingDegrees(
            speedMps = speedMps,
            gpsCourseDeg = gpsCourseDeg,
            previousFix = lastDisplacementAnchor,
            currentFix = fix,
            compassHeadingDeg = compassHeadingDeg,
            compassAccuracyDeg = compassAccuracyDeg,
            lastStableHeadingDeg = smoothedHeadingDeg,
        )

        val anchor = lastDisplacementAnchor
        if (anchor == null ||
            resolved.source == HeadingSource.GPS_COURSE ||
            resolved.source == HeadingSource.DISPLACEMENT_AZIMUTH ||
            haversineMeters(anchor, fix) >= MIN_DISPLACEMENT_AZIMUTH_METERS
        ) {
            lastDisplacementAnchor = fix
        }

        applyResolvedHeading(resolved)
        maybeAutoRecenter(nowMs = nowMs, isActiveRideRecording = isActiveRideRecording)
        return buildSnapshot(nowMs = nowMs, isActiveRideRecording = isActiveRideRecording)
    }

    fun onCompassUpdate(
        compassHeadingDeg: Double,
        compassAccuracyDeg: Double,
        speedMps: Double?,
        nowMs: Long,
        isActiveRideRecording: Boolean = false,
    ): CameraTrackingSnapshot {
        val resolved = resolveHeadingDegrees(
            speedMps = speedMps,
            gpsCourseDeg = null,
            previousFix = null,
            currentFix = null,
            compassHeadingDeg = compassHeadingDeg,
            compassAccuracyDeg = compassAccuracyDeg,
            lastStableHeadingDeg = smoothedHeadingDeg,
        )
        applyResolvedHeading(resolved)
        maybeAutoRecenter(nowMs = nowMs, isActiveRideRecording = isActiveRideRecording)
        return buildSnapshot(nowMs = nowMs, isActiveRideRecording = isActiveRideRecording)
    }

    fun reset(
        mode: MapCameraTrackingMode = MapCameraTrackingMode.FOLLOW_NORTH_UP,
    ) {
        this.mode = mode
        this.resumeMode = if (mode == MapCameraTrackingMode.FREE_PAN) MapCameraTrackingMode.FOLLOW_HEADING_UP else mode
        this.manualCameraBearingDeg = 0.0
        this.smoothedHeadingDeg = null
        this.lastHeadingSource = HeadingSource.NONE
        this.freePanStartedAtMs = null
        this.lastDisplacementAnchor = null
    }

    private fun applyResolvedHeading(resolved: ResolvedHeading) {
        lastHeadingSource = resolved.source
        val raw = resolved.headingDeg ?: return
        if (resolved.source == HeadingSource.HELD_LAST_STABLE) {
            smoothedHeadingDeg = normalizeDegrees(raw)
            return
        }
        smoothedHeadingDeg = smoothHeadingDeg(
            previousDeg = smoothedHeadingDeg,
            rawDeg = raw,
            alpha = resolved.smoothingAlpha,
            deadbandDeg = HEADING_DEADBAND_DEG,
        )
    }

    private fun maybeAutoRecenter(nowMs: Long, isActiveRideRecording: Boolean) {
        if (mode != MapCameraTrackingMode.FREE_PAN || !isActiveRideRecording) return
        val started = freePanStartedAtMs ?: return
        val elapsed = nowMs - started
        if (elapsed >= HUD_AUTO_RECENTER_MS) {
            mode = if (resumeMode == MapCameraTrackingMode.FREE_PAN) {
                MapCameraTrackingMode.FOLLOW_HEADING_UP
            } else {
                resumeMode
            }
            freePanStartedAtMs = null
        }
    }

    private fun currentCameraBearingDegInternal(): Double = when (mode) {
        MapCameraTrackingMode.FOLLOW_NORTH_UP -> 0.0
        MapCameraTrackingMode.FOLLOW_HEADING_UP -> smoothedHeadingDeg ?: 0.0
        MapCameraTrackingMode.FREE_PAN -> manualCameraBearingDeg
    }

    private fun buildSnapshot(
        nowMs: Long,
        isActiveRideRecording: Boolean,
    ): CameraTrackingSnapshot {
        val bearing = currentCameraBearingDegInternal()
        val pitch = when {
            mode == MapCameraTrackingMode.FOLLOW_HEADING_UP && !reduceMotionEnabled -> HEADING_UP_PITCH_DEG
            else -> 0.0
        }
        val remainingSeconds = if (mode == MapCameraTrackingMode.FREE_PAN && isActiveRideRecording && freePanStartedAtMs != null) {
            val remainingMs = (HUD_AUTO_RECENTER_MS - (nowMs - freePanStartedAtMs!!)).coerceAtLeast(0L)
            if (remainingMs == 0L) null else ceil(remainingMs.toDouble() / 1_000.0).toInt().coerceIn(1, 8)
        } else {
            null
        }
        val showCompass = mode == MapCameraTrackingMode.FOLLOW_HEADING_UP ||
            abs(shortestAngularDeltaDeg(0.0, bearing)) >= COMPASS_VISIBILITY_THRESHOLD_DEG

        return CameraTrackingSnapshot(
            mode = mode,
            resumeModeAfterAutoRecenter = resumeMode,
            cameraBearingDeg = bearing,
            cameraPitchDeg = pitch,
            smoothedHeadingDeg = smoothedHeadingDeg,
            headingSource = lastHeadingSource,
            freePanStartedAtMs = freePanStartedAtMs,
            autoRecenterRemainingSeconds = remainingSeconds,
            shouldShowCompassRose = showCompass,
            animateCamera = !reduceMotionEnabled,
        )
    }

    companion object {
        const val MOVING_SPEED_THRESHOLD_MPS: Double = 1.5
        const val MIN_DISPLACEMENT_AZIMUTH_METERS: Double = 4.0
        const val MAX_COMPASS_ACCURACY_DEG: Double = 35.0
        const val HEADING_DEADBAND_DEG: Double = 2.0
        const val COMPASS_VISIBILITY_THRESHOLD_DEG: Double = 2.0
        const val ALPHA_MOVING_GPS: Double = 0.30
        const val ALPHA_COMPASS: Double = 0.16
        const val HUD_AUTO_RECENTER_MS: Long = 8_000L
        const val HEADING_UP_PITCH_DEG: Double = 28.0
        const val GPS_STALE_TIMEOUT_MS: Long = 12_000L
        const val GPS_EXCELLENT_MAX_METERS: Double = 10.0
        const val GPS_GOOD_MAX_METERS: Double = 25.0
        const val GPS_WEAK_MAX_METERS: Double = 40.0

        private const val EARTH_RADIUS_METERS: Double = 6_371_008.8

        fun normalizeDegrees(deg: Double): Double {
            if (!deg.isFinite()) return 0.0
            val wrapped = ((deg % 360.0) + 360.0) % 360.0
            return if (wrapped == 360.0 || wrapped == -0.0) 0.0 else wrapped
        }

        fun shortestAngularDeltaDeg(fromDeg: Double, toDeg: Double): Double {
            if (!fromDeg.isFinite() || !toDeg.isFinite()) return 0.0
            val wrapped = (((toDeg - fromDeg + 540.0) % 360.0) + 360.0) % 360.0 - 180.0
            return if (wrapped == -180.0) 180.0 else if (wrapped == -0.0) 0.0 else wrapped
        }

        fun smoothHeadingDeg(
            previousDeg: Double?,
            rawDeg: Double,
            alpha: Double,
            deadbandDeg: Double = HEADING_DEADBAND_DEG,
        ): Double {
            val normalizedRaw = normalizeDegrees(rawDeg)
            if (previousDeg == null || !previousDeg.isFinite()) return normalizedRaw
            val normalizedPrev = normalizeDegrees(previousDeg)
            val delta = shortestAngularDeltaDeg(normalizedPrev, normalizedRaw)
            if (abs(delta) < deadbandDeg) return normalizedPrev
            val clampedAlpha = alpha.coerceIn(0.0, 1.0)
            return normalizeDegrees(normalizedPrev + clampedAlpha * delta)
        }

        fun computeForwardAzimuthDeg(from: GeoCoordinate, to: GeoCoordinate): Double {
            val lat1 = from.latDeg * PI / 180.0
            val lat2 = to.latDeg * PI / 180.0
            val dLon = (to.lonDeg - from.lonDeg) * PI / 180.0
            val y = sin(dLon) * cos(lat2)
            val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
            return normalizeDegrees(atan2(y, x) * 180.0 / PI)
        }

        fun resolveHeadingDegrees(
            speedMps: Double?,
            gpsCourseDeg: Double?,
            previousFix: GeoCoordinate?,
            currentFix: GeoCoordinate?,
            compassHeadingDeg: Double?,
            compassAccuracyDeg: Double?,
            lastStableHeadingDeg: Double?,
        ): ResolvedHeading {
            val isMoving = speedMps != null && speedMps.isFinite() && speedMps >= MOVING_SPEED_THRESHOLD_MPS
            val hasValidGpsCourse = gpsCourseDeg != null && gpsCourseDeg.isFinite() && gpsCourseDeg in 0.0..360.0

            // Tier 1: Moving GPS course (immune to handlebar magnetic interference).
            if (isMoving && hasValidGpsCourse) {
                return ResolvedHeading(
                    headingDeg = normalizeDegrees(gpsCourseDeg!!),
                    source = HeadingSource.GPS_COURSE,
                    smoothingAlpha = ALPHA_MOVING_GPS,
                )
            }

            // Tier 2: Displacement azimuth >= 4.0 m when OS course is absent (Simulator/Emulator deterministic fallback).
            if (previousFix != null && currentFix != null &&
                haversineMeters(previousFix, currentFix) >= MIN_DISPLACEMENT_AZIMUTH_METERS
            ) {
                return ResolvedHeading(
                    headingDeg = computeForwardAzimuthDeg(previousFix, currentFix),
                    source = HeadingSource.DISPLACEMENT_AZIMUTH,
                    smoothingAlpha = ALPHA_MOVING_GPS,
                )
            }

            // Tier 3: Stationary magnetometer compass with accuracy <= 35°.
            val hasValidCompass = !isMoving &&
                compassHeadingDeg != null && compassHeadingDeg.isFinite() && compassHeadingDeg in 0.0..360.0 &&
                compassAccuracyDeg != null && compassAccuracyDeg.isFinite() &&
                compassAccuracyDeg >= 0.0 && compassAccuracyDeg <= MAX_COMPASS_ACCURACY_DEG
            if (hasValidCompass) {
                return ResolvedHeading(
                    headingDeg = normalizeDegrees(compassHeadingDeg!!),
                    source = HeadingSource.COMPASS,
                    smoothingAlpha = ALPHA_COMPASS,
                )
            }

            // Tier 4: Hold last stable heading so the map never jitters at stoplights.
            if (lastStableHeadingDeg != null && lastStableHeadingDeg.isFinite()) {
                return ResolvedHeading(
                    headingDeg = normalizeDegrees(lastStableHeadingDeg),
                    source = HeadingSource.HELD_LAST_STABLE,
                    smoothingAlpha = 0.0,
                )
            }

            return ResolvedHeading(
                headingDeg = null,
                source = HeadingSource.NONE,
                smoothingAlpha = 0.0,
            )
        }

        fun classifyGpsSignal(
            hasLocationPermission: Boolean,
            horizontalAccuracyMeters: Double?,
            fixAgeMs: Long? = 0L,
        ): GpsSignalQuality {
            if (!hasLocationPermission) return GpsSignalQuality.NO_SIGNAL
            if (fixAgeMs != null && fixAgeMs > GPS_STALE_TIMEOUT_MS) return GpsSignalQuality.NO_SIGNAL
            if (horizontalAccuracyMeters == null || !horizontalAccuracyMeters.isFinite() || horizontalAccuracyMeters <= 0.0) {
                return GpsSignalQuality.NO_SIGNAL
            }
            return when {
                horizontalAccuracyMeters <= GPS_EXCELLENT_MAX_METERS -> GpsSignalQuality.EXCELLENT
                horizontalAccuracyMeters <= GPS_GOOD_MAX_METERS -> GpsSignalQuality.GOOD
                horizontalAccuracyMeters <= GPS_WEAK_MAX_METERS -> GpsSignalQuality.WEAK
                else -> GpsSignalQuality.POOR_FILTERED
            }
        }

        fun formatGpsAccuracyPillRu(
            quality: GpsSignalQuality,
            horizontalAccuracyMeters: Double?,
        ): String {
            if (quality == GpsSignalQuality.NO_SIGNAL ||
                horizontalAccuracyMeters == null ||
                !horizontalAccuracyMeters.isFinite() ||
                horizontalAccuracyMeters <= 0.0
            ) {
                return GpsSignalQuality.NO_SIGNAL.badgeLabelRu
            }
            val meters = horizontalAccuracyMeters.roundToInt().coerceAtLeast(1)
            return when (quality) {
                GpsSignalQuality.POOR_FILTERED -> "GPS ±$meters м · СЛАБЫЙ"
                GpsSignalQuality.EXCELLENT,
                GpsSignalQuality.GOOD,
                GpsSignalQuality.WEAK,
                -> "GPS ±$meters м"

                GpsSignalQuality.NO_SIGNAL -> GpsSignalQuality.NO_SIGNAL.badgeLabelRu
            }
        }

        fun formatAutoRecenterPillRu(remainingSeconds: Int): String =
            "↺ К КУРСУ · ${remainingSeconds.coerceIn(1, 8)}с"

        fun classifyOfflineCoverage(
            targetCoordinate: GeoCoordinate?,
            activePackId: String?,
            packs: List<PackCoverageCandidate>,
        ): OfflineCoverageAssessment {
            val downloaded = packs.filter { it.isDownloaded }
            if (downloaded.isEmpty()) {
                return OfflineCoverageAssessment(
                    status = OfflineCoverageStatus.NO_PACK_INSTALLED,
                    badgeTextRu = "ОБЗОР МИРА z0–z6 · СКАЧАТЬ КАРТУ ГОРОДА",
                )
            }

            val activePack = downloaded.firstOrNull { it.packId == activePackId } ?: downloaded.first()
            if (targetCoordinate == null) {
                return OfflineCoverageAssessment(
                    status = OfflineCoverageStatus.ACTIVE_PACK_COVERED,
                    activePackName = activePack.name,
                    badgeTextRu = "${activePack.name.uppercase()} · ОФЛАЙН ✓",
                )
            }

            if (activePack.bbox.contains(targetCoordinate)) {
                return OfflineCoverageAssessment(
                    status = OfflineCoverageStatus.ACTIVE_PACK_COVERED,
                    activePackName = activePack.name,
                    badgeTextRu = "${activePack.name.uppercase()} · ОФЛАЙН ✓",
                )
            }

            val otherPack = downloaded.firstOrNull {
                it.packId != activePack.packId && it.bbox.contains(targetCoordinate)
            }
            if (otherPack != null) {
                return OfflineCoverageAssessment(
                    status = OfflineCoverageStatus.OTHER_DOWNLOADED_PACK_AVAILABLE,
                    activePackName = activePack.name,
                    suggestedPackId = otherPack.packId,
                    suggestedPackName = otherPack.name,
                    badgeTextRu = "ДОСТУПЕН ПАК «${otherPack.name.uppercase()}» · ПЕРЕКЛЮЧИТЬ",
                )
            }

            return OfflineCoverageAssessment(
                status = OfflineCoverageStatus.WORLD_OVERVIEW_ONLY,
                activePackName = activePack.name,
                badgeTextRu = "ОБЗОР МИРА z0–z6 · СКАЧАТЬ КАРТУ ГОРОДА",
            )
        }

        internal fun haversineMeters(a: GeoCoordinate, b: GeoCoordinate): Double {
            val dLat = (b.latDeg - a.latDeg) * PI / 180.0
            val dLon = (b.lonDeg - a.lonDeg) * PI / 180.0
            val lat1 = a.latDeg * PI / 180.0
            val lat2 = b.latDeg * PI / 180.0
            val sinLat = sin(dLat * 0.5)
            val sinLon = sin(dLon * 0.5)
            val h = (sinLat * sinLat + cos(lat1) * cos(lat2) * sinLon * sinLon).coerceIn(0.0, 1.0)
            return 2.0 * EARTH_RADIUS_METERS * asin(sqrt(h))
        }
    }
}
