package com.traverse.domain.navigation

import com.traverse.domain.quest.BikeValhallaProfile
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@Serializable
enum class LiveRidePhaseBadge {
    RECORDING,
    PAUSED,
    FINALIZING,
}

@Serializable
enum class LiveManeuverSymbol {
    STRAIGHT,
    SLIGHT_LEFT,
    TURN_LEFT,
    SHARP_LEFT,
    SLIGHT_RIGHT,
    TURN_RIGHT,
    SHARP_RIGHT,
    U_TURN,
    ARRIVE,
    FREE_RIDE,
}

/**
 * Privacy-hardened lock-screen projection (ADR-003 & ADR-006).
 * Strictly contains aggregate scalar metrics and generic turn directions —
 * ZERO coordinates, ZERO H3 cell IDs, ZERO street names, ZERO HealthKit PHI.
 */
@Serializable
data class RideLiveTelemetrySnapshot(
    val phase: LiveRidePhaseBadge,
    val elapsedActiveMs: Long,
    /** Epoch ms anchor `nowEpochMs - elapsedActiveMs` used by OS native chronometers while RECORDING. */
    val chronometerBaseEpochMs: Long,
    val elapsedStaticText: String,
    val distanceKmText: String,
    val speedKmhText: String,
    val newHexCount: Int,
    val maneuverSymbol: LiveManeuverSymbol,
    val maneuverDistanceText: String,
    val maneuverInstructionRu: String,
    val bikeProfileTagRu: String,
) {
    // INVARIANT: ADR-006 §5.2 — never dump telemetry metrics into crash breadcrumbs or logs.
    override fun toString(): String = "RideLiveTelemetrySnapshot(<redacted>)"
}

object LiveTelemetryUpdatePolicy {
    const val CRUISE_MIN_UPDATE_INTERVAL_MS: Long = 5_000L
    const val MIN_DISTANCE_UPDATE_INTERVAL_MS: Long = 2_000L
    const val MIN_DISTANCE_DELTA_METERS: Double = 50.0
    const val MIN_SPEED_DELTA_KMH: Double = 2.0

    fun shouldPushUpdate(
        previous: RideLiveTelemetrySnapshot?,
        next: RideLiveTelemetrySnapshot,
        previousDistanceMeters: Double,
        nextDistanceMeters: Double,
        elapsedSinceLastPushMs: Long,
    ): Boolean {
        if (previous == null) return true
        if (previous.phase != next.phase) return true
        if (previous.newHexCount != next.newHexCount) return true
        if (previous.maneuverSymbol != next.maneuverSymbol) return true
        if (elapsedSinceLastPushMs >= CRUISE_MIN_UPDATE_INTERVAL_MS) return true
        if (previousDistanceMeters.isFinite() &&
            nextDistanceMeters.isFinite() &&
            abs(nextDistanceMeters - previousDistanceMeters) >= MIN_DISTANCE_DELTA_METERS &&
            elapsedSinceLastPushMs >= MIN_DISTANCE_UPDATE_INTERVAL_MS
        ) {
            return true
        }
        return false
    }
}

object RideLiveTelemetryFormatter {
    private const val SHARP_TURN_THRESHOLD_DEG: Double = 115.0
    private const val MPS_TO_KMH: Double = 3.6
    private const val METERS_PER_KM: Double = 1_000.0

    fun format(
        phase: LiveRidePhaseBadge,
        elapsedActiveMs: Long,
        nowEpochMs: Long,
        distanceMeters: Double,
        speedMps: Double,
        newHexCount: Int,
        nextManeuver: RouteManeuver? = null,
        distanceToNextManeuverMeters: Double? = null,
        bikeProfile: BikeValhallaProfile = BikeValhallaProfile.CITY,
    ): RideLiveTelemetrySnapshot {
        val safeElapsedMs = elapsedActiveMs.coerceAtLeast(0L)
        val safeNowMs = nowEpochMs.coerceAtLeast(0L)
        val chronometerBaseMs = (safeNowMs - safeElapsedMs).coerceAtLeast(0L)

        val safeDistanceMeters = if (distanceMeters.isFinite() && distanceMeters >= 0.0) distanceMeters else 0.0
        val safeSpeedKmh = if (speedMps.isFinite() && speedMps >= 0.0) speedMps * MPS_TO_KMH else 0.0
        val safeHexCount = newHexCount.coerceAtLeast(0)

        val symbol = mapManeuverSymbol(nextManeuver)
        val maneuverDistanceText = if (nextManeuver != null) {
            formatManeuverDistanceRu(distanceToNextManeuverMeters)
        } else {
            ""
        }

        return RideLiveTelemetrySnapshot(
            phase = phase,
            elapsedActiveMs = safeElapsedMs,
            chronometerBaseEpochMs = chronometerBaseMs,
            elapsedStaticText = formatElapsedDuration(safeElapsedMs),
            distanceKmText = "${formatOneDecimal(safeDistanceMeters / METERS_PER_KM)} КМ",
            speedKmhText = "${formatOneDecimal(safeSpeedKmh)} КМ/Ч",
            newHexCount = safeHexCount,
            maneuverSymbol = symbol,
            maneuverDistanceText = maneuverDistanceText,
            maneuverInstructionRu = formatInstructionRu(phase, symbol),
            bikeProfileTagRu = bikeProfile.upperTagRu,
        )
    }

    fun mapManeuverSymbol(maneuver: RouteManeuver?): LiveManeuverSymbol {
        if (maneuver == null) return LiveManeuverSymbol.FREE_RIDE
        val absAngle = if (maneuver.turnAngleDeg.isFinite()) abs(maneuver.turnAngleDeg) else 0.0
        return when (maneuver.type) {
            RouteManeuverType.KEEP_LEFT -> LiveManeuverSymbol.SLIGHT_LEFT
            RouteManeuverType.KEEP_RIGHT -> LiveManeuverSymbol.SLIGHT_RIGHT
            RouteManeuverType.TURN_LEFT -> if (absAngle >= SHARP_TURN_THRESHOLD_DEG) {
                LiveManeuverSymbol.SHARP_LEFT
            } else {
                LiveManeuverSymbol.TURN_LEFT
            }

            RouteManeuverType.TURN_RIGHT -> if (absAngle >= SHARP_TURN_THRESHOLD_DEG) {
                LiveManeuverSymbol.SHARP_RIGHT
            } else {
                LiveManeuverSymbol.TURN_RIGHT
            }

            RouteManeuverType.U_TURN -> LiveManeuverSymbol.U_TURN
            RouteManeuverType.ARRIVE_GOAL -> LiveManeuverSymbol.ARRIVE
        }
    }

    fun formatNotificationTitle(snapshot: RideLiveTelemetrySnapshot): String = when (snapshot.phase) {
        LiveRidePhaseBadge.PAUSED -> "Пауза · ${snapshot.elapsedStaticText}"
        LiveRidePhaseBadge.FINALIZING -> "Сохранение заезда · ${snapshot.elapsedStaticText}"
        LiveRidePhaseBadge.RECORDING -> when {
            snapshot.maneuverSymbol == LiveManeuverSymbol.FREE_RIDE -> "TraVerse · Запись заезда"
            snapshot.maneuverDistanceText.isNotEmpty() ->
                "${snapshot.maneuverDistanceText} · ${snapshot.maneuverInstructionRu}"
            else -> snapshot.maneuverInstructionRu
        }
    }

    fun formatNotificationMetricsLine(snapshot: RideLiveTelemetrySnapshot): String =
        "${snapshot.distanceKmText} · ${snapshot.speedKmhText} · +${snapshot.newHexCount} H3"

    fun formatElapsedDuration(elapsedMs: Long): String {
        val totalSeconds = (elapsedMs.coerceAtLeast(0L)) / 1_000L
        val hours = totalSeconds / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        val mm = minutes.toString().padStart(2, '0')
        val ss = seconds.toString().padStart(2, '0')
        return if (hours > 0L) "$hours:$mm:$ss" else "$mm:$ss"
    }

    fun formatManeuverDistanceRu(distanceMeters: Double?): String {
        if (distanceMeters == null || !distanceMeters.isFinite() || distanceMeters < 0.0) return ""
        return if (distanceMeters >= METERS_PER_KM) {
            "${formatOneDecimal(distanceMeters / METERS_PER_KM)} КМ"
        } else {
            val rounded = if (distanceMeters >= 100.0) {
                ((distanceMeters / 10.0).roundToInt() * 10).coerceAtLeast(10)
            } else {
                ((distanceMeters / 5.0).roundToInt() * 5).coerceAtLeast(0)
            }
            if (rounded >= 1_000) "1.0 КМ" else "$rounded М"
        }
    }

    private fun formatInstructionRu(
        phase: LiveRidePhaseBadge,
        symbol: LiveManeuverSymbol,
    ): String = when (phase) {
        LiveRidePhaseBadge.PAUSED -> "ПАУЗА"
        LiveRidePhaseBadge.FINALIZING -> "СОХРАНЕНИЕ ЗАЕЗДА"
        LiveRidePhaseBadge.RECORDING -> when (symbol) {
            LiveManeuverSymbol.FREE_RIDE -> "ЗАПИСЬ В ТУМАН"
            LiveManeuverSymbol.STRAIGHT -> "ПРЯМО"
            LiveManeuverSymbol.SLIGHT_LEFT -> "ДЕРЖИТЕСЬ ЛЕВЕЕ"
            LiveManeuverSymbol.TURN_LEFT -> "НАЛЕВО"
            LiveManeuverSymbol.SHARP_LEFT -> "РЕЗКО НАЛЕВО"
            LiveManeuverSymbol.SLIGHT_RIGHT -> "ДЕРЖИТЕСЬ ПРАВЕЕ"
            LiveManeuverSymbol.TURN_RIGHT -> "НАПРАВО"
            LiveManeuverSymbol.SHARP_RIGHT -> "РЕЗКО НАПРАВО"
            LiveManeuverSymbol.U_TURN -> "РАЗВОРОТ"
            LiveManeuverSymbol.ARRIVE -> "ФИНИШ МАРШРУТА"
        }
    }

    private fun formatOneDecimal(value: Double): String {
        val clamped = value.coerceIn(0.0, 999_999.9)
        val tenths = (clamped * 10.0).roundToLong().coerceAtLeast(0L)
        val whole = tenths / 10L
        val frac = tenths % 10L
        return "$whole.$frac"
    }
}
