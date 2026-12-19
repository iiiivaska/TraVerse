package com.traverse.domain.navigation

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Route
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

enum class RouteManeuverType {
    TURN_LEFT,
    TURN_RIGHT,
    KEEP_LEFT,
    KEEP_RIGHT,
    U_TURN,
    ARRIVE_GOAL,
}

data class RouteManeuver(
    val id: Int,
    val type: RouteManeuverType,
    val alongRouteMeters: Double,
    val lat: Double,
    val lon: Double,
    val turnAngleDeg: Double,
) {
    // INVARIANT: ADR-006 §5.2 — never leak GPS coordinates into logs or crash breadcrumbs.
    override fun toString(): String = "RouteManeuver(<redacted>)"
}

data class RouteProgress(
    val alongRouteMeters: Double,
    val crossTrackMeters: Double,
    val remainingRouteMeters: Double,
    val totalRouteMeters: Double,
    val nextManeuver: RouteManeuver?,
    val distanceToNextManeuverMeters: Double?,
)

object RouteManeuverExtractor {
    const val HEADING_WINDOW_METERS: Double = 25.0
    const val MIN_TURN_ANGLE_DEG: Double = 32.0
    const val SHARP_TURN_ANGLE_DEG: Double = 55.0
    const val U_TURN_ANGLE_DEG: Double = 145.0
    const val MERGE_CURVE_DISTANCE_METERS: Double = 40.0
    const val LOCAL_SEARCH_BACK_METERS: Double = 80.0
    const val LOCAL_SEARCH_FORWARD_METERS: Double = 250.0
    const val CLOSED_LOOP_ENDPOINT_THRESHOLD_METERS: Double = 80.0
    const val LOOP_START_WINDOW_METERS: Double = 250.0

    private const val EARTH_RADIUS_METERS: Double = 6_371_008.8
    private const val METERS_PER_DEG_LAT: Double = 111_320.0
    private const val MIN_ROUTE_LENGTH_METERS: Double = 1.0
    private const val MIN_HEADING_LEG_METERS: Double = 3.0

    private data class ProjectionMatch(
        val alongRouteMeters: Double,
        val crossTrackMeters: Double,
    )

    private data class TurnCandidate(
        val vertexIndex: Int,
        val alongRouteMeters: Double,
        val deltaDeg: Double,
    )

    fun extract(route: Route): List<RouteManeuver> {
        val points = QuestRouteMetricsCalculator.decodePolyline(
            encoded = route.encodedPolyline,
            precision = route.polylinePrecision,
        )
        return extractFromPoints(points)
    }

    fun extractFromPoints(points: List<GeoCoordinate>): List<RouteManeuver> {
        val valid = filterValidPoints(points)
        if (valid.size < 2) return emptyList()

        val cumDist = buildCumulativeDistances(valid)
        val totalDistance = cumDist.last()
        if (totalDistance < MIN_ROUTE_LENGTH_METERS) return emptyList()

        val candidates = ArrayList<TurnCandidate>()
        for (idx in 1 until valid.lastIndex) {
            val dHere = cumDist[idx]
            val dBefore = (dHere - HEADING_WINDOW_METERS).coerceAtLeast(0.0)
            val dAfter = (dHere + HEADING_WINDOW_METERS).coerceAtMost(totalDistance)
            if (dHere - dBefore < MIN_HEADING_LEG_METERS || dAfter - dHere < MIN_HEADING_LEG_METERS) {
                continue
            }

            val ptBefore = interpolateAtDistance(valid, cumDist, dBefore)
            val ptHere = valid[idx]
            val ptAfter = interpolateAtDistance(valid, cumDist, dAfter)

            val inBearing = bearingDegrees(ptBefore, ptHere)
            val outBearing = bearingDegrees(ptHere, ptAfter)
            val deltaDeg = normalizeSignedAngleDeg(outBearing - inBearing)

            if (abs(deltaDeg) >= MIN_TURN_ANGLE_DEG) {
                candidates.add(
                    TurnCandidate(
                        vertexIndex = idx,
                        alongRouteMeters = dHere,
                        deltaDeg = deltaDeg,
                    ),
                )
            }
        }

        val maneuvers = ArrayList<RouteManeuver>(candidates.size + 1)
        var nextId = 0

        // Merge consecutive curve vertices within MERGE_CURVE_DISTANCE_METERS into a single maneuver.
        var clusterStart = 0
        while (clusterStart < candidates.size) {
            var clusterEnd = clusterStart
            while (
                clusterEnd + 1 < candidates.size &&
                candidates[clusterEnd + 1].alongRouteMeters - candidates[clusterEnd].alongRouteMeters <=
                MERGE_CURVE_DISTANCE_METERS
            ) {
                clusterEnd++
            }

            var peak = candidates[clusterStart]
            var allSameSign = true
            val firstSign = peak.deltaDeg >= 0.0
            for (k in (clusterStart + 1)..clusterEnd) {
                val cand = candidates[k]
                if ((cand.deltaDeg >= 0.0) != firstSign) {
                    allSameSign = false
                }
                if (abs(cand.deltaDeg) > abs(peak.deltaDeg)) {
                    peak = cand
                }
            }

            var resolvedDelta = peak.deltaDeg
            if (clusterEnd > clusterStart && allSameSign) {
                val firstAlong = candidates[clusterStart].alongRouteMeters
                val lastAlong = candidates[clusterEnd].alongRouteMeters
                val entryBefore = (firstAlong - HEADING_WINDOW_METERS).coerceAtLeast(0.0)
                val exitAfter = (lastAlong + HEADING_WINDOW_METERS).coerceAtMost(totalDistance)
                if (firstAlong - entryBefore >= MIN_HEADING_LEG_METERS &&
                    exitAfter - lastAlong >= MIN_HEADING_LEG_METERS
                ) {
                    val entryBearing = bearingDegrees(
                        interpolateAtDistance(valid, cumDist, entryBefore),
                        valid[candidates[clusterStart].vertexIndex],
                    )
                    val exitBearing = bearingDegrees(
                        valid[candidates[clusterEnd].vertexIndex],
                        interpolateAtDistance(valid, cumDist, exitAfter),
                    )
                    val netDelta = normalizeSignedAngleDeg(exitBearing - entryBearing)
                    if ((netDelta >= 0.0) == firstSign && abs(netDelta) > abs(resolvedDelta)) {
                        resolvedDelta = netDelta
                    }
                }
            }

            val maneuverType = classifyTurn(resolvedDelta)
            if (maneuverType != null) {
                val pt = valid[peak.vertexIndex]
                maneuvers.add(
                    RouteManeuver(
                        id = nextId++,
                        type = maneuverType,
                        alongRouteMeters = peak.alongRouteMeters,
                        lat = pt.latDeg,
                        lon = pt.lonDeg,
                        turnAngleDeg = resolvedDelta,
                    ),
                )
            }
            clusterStart = clusterEnd + 1
        }

        val goal = valid.last()
        maneuvers.add(
            RouteManeuver(
                id = nextId,
                type = RouteManeuverType.ARRIVE_GOAL,
                alongRouteMeters = totalDistance,
                lat = goal.latDeg,
                lon = goal.lonDeg,
                turnAngleDeg = 0.0,
            ),
        )
        return maneuvers
    }

    fun computeProgress(
        location: GeoCoordinate,
        routePoints: List<GeoCoordinate>,
        maneuvers: List<RouteManeuver> = emptyList(),
        previousAlongRouteMeters: Double? = null,
    ): RouteProgress? = computeProgress(
        latDeg = location.latDeg,
        lonDeg = location.lonDeg,
        routePoints = routePoints,
        maneuvers = maneuvers,
        previousAlongRouteMeters = previousAlongRouteMeters,
    )

    fun computeProgress(
        latDeg: Double,
        lonDeg: Double,
        routePoints: List<GeoCoordinate>,
        maneuvers: List<RouteManeuver> = emptyList(),
        previousAlongRouteMeters: Double? = null,
    ): RouteProgress? {
        if (!latDeg.isFinite() || !lonDeg.isFinite() || latDeg !in -90.0..90.0 || lonDeg !in -180.0..180.0) {
            return null
        }
        val valid = filterValidPoints(routePoints)
        if (valid.size < 2) return null

        val cumDist = buildCumulativeDistances(valid)
        val totalDistance = cumDist.last()
        val cosLat = cos(latDeg * PI / 180.0).coerceAtLeast(1e-6)
        val metersPerDegLon = METERS_PER_DEG_LAT * cosLat

        fun findBestInRange(windowMin: Double, windowMax: Double): ProjectionMatch? {
            var bestCrossTrack = Double.POSITIVE_INFINITY
            var bestAlong = 0.0
            var found = false

            for (i in 0 until valid.lastIndex) {
                val segStart = cumDist[i]
                val segEnd = cumDist[i + 1]
                if (segEnd < windowMin || segStart > windowMax) continue

                val a = valid[i]
                val b = valid[i + 1]
                val segMeters = segEnd - segStart

                val ax = (a.lonDeg - lonDeg) * metersPerDegLon
                val ay = (a.latDeg - latDeg) * METERS_PER_DEG_LAT
                val bx = (b.lonDeg - lonDeg) * metersPerDegLon
                val by = (b.latDeg - latDeg) * METERS_PER_DEG_LAT

                val dx = bx - ax
                val dy = by - ay
                val lenSq = dx * dx + dy * dy
                val rawT = if (lenSq > 1e-9) {
                    (((-ax) * dx + (-ay) * dy) / lenSq).coerceIn(0.0, 1.0)
                } else {
                    0.0
                }
                val t = if (segMeters > 1e-9) {
                    val tMin = ((windowMin - segStart) / segMeters).coerceIn(0.0, 1.0)
                    val tMax = ((windowMax - segStart) / segMeters).coerceIn(0.0, 1.0)
                    rawT.coerceIn(tMin, tMax)
                } else {
                    rawT
                }

                val projLat = a.latDeg + (b.latDeg - a.latDeg) * t
                val projLon = a.lonDeg + (b.lonDeg - a.lonDeg) * t
                val crossTrack = haversineMeters(latDeg, lonDeg, projLat, projLon)
                if (crossTrack < bestCrossTrack) {
                    bestCrossTrack = crossTrack
                    bestAlong = segStart + segMeters * t
                    found = true
                }
            }
            return if (found) {
                ProjectionMatch(alongRouteMeters = bestAlong, crossTrackMeters = bestCrossTrack)
            } else {
                null
            }
        }

        // Prefer continuous local window on self-intersecting routes & early start segments on closed loops.
        val preferredMatch: ProjectionMatch? = when {
            previousAlongRouteMeters != null && previousAlongRouteMeters.isFinite() -> {
                val prevClamped = previousAlongRouteMeters.coerceIn(0.0, totalDistance)
                val windowMin = (prevClamped - LOCAL_SEARCH_BACK_METERS).coerceAtLeast(0.0)
                val windowMax = (prevClamped + LOCAL_SEARCH_FORWARD_METERS).coerceAtMost(totalDistance)
                findBestInRange(windowMin, windowMax)?.takeIf {
                    it.crossTrackMeters <= RideVoiceCueEngine.MAX_ON_ROUTE_CROSS_TRACK_METERS
                }
            }

            else -> {
                val startToEndMeters = haversineMeters(
                    valid.first().latDeg,
                    valid.first().lonDeg,
                    valid.last().latDeg,
                    valid.last().lonDeg,
                )
                val isClosedLoop = totalDistance > CLOSED_LOOP_ENDPOINT_THRESHOLD_METERS * 2.0 &&
                    startToEndMeters <= CLOSED_LOOP_ENDPOINT_THRESHOLD_METERS
                if (isClosedLoop) {
                    val startWindowMax = minOf(LOOP_START_WINDOW_METERS, totalDistance * 0.45)
                    findBestInRange(0.0, startWindowMax)?.takeIf {
                        it.crossTrackMeters <= RideVoiceCueEngine.MAX_ON_ROUTE_CROSS_TRACK_METERS
                    }
                } else {
                    null
                }
            }
        }

        val resolved = preferredMatch
            ?: findBestInRange(0.0, totalDistance)
            ?: ProjectionMatch(alongRouteMeters = 0.0, crossTrackMeters = 0.0)

        val clampedAlong = resolved.alongRouteMeters.coerceIn(0.0, totalDistance)
        val nextManeuver = maneuvers.firstOrNull { it.alongRouteMeters >= clampedAlong }
        val distanceToNext = nextManeuver?.let { (it.alongRouteMeters - clampedAlong).coerceAtLeast(0.0) }

        return RouteProgress(
            alongRouteMeters = clampedAlong,
            crossTrackMeters = if (resolved.crossTrackMeters.isFinite()) resolved.crossTrackMeters else 0.0,
            remainingRouteMeters = (totalDistance - clampedAlong).coerceAtLeast(0.0),
            totalRouteMeters = totalDistance,
            nextManeuver = nextManeuver,
            distanceToNextManeuverMeters = distanceToNext,
        )
    }

    private fun classifyTurn(deltaDeg: Double): RouteManeuverType? {
        val absDelta = abs(deltaDeg)
        if (absDelta < MIN_TURN_ANGLE_DEG) return null
        return when {
            absDelta >= U_TURN_ANGLE_DEG -> RouteManeuverType.U_TURN
            deltaDeg >= SHARP_TURN_ANGLE_DEG -> RouteManeuverType.TURN_RIGHT
            deltaDeg <= -SHARP_TURN_ANGLE_DEG -> RouteManeuverType.TURN_LEFT
            deltaDeg > 0.0 -> RouteManeuverType.KEEP_RIGHT
            else -> RouteManeuverType.KEEP_LEFT
        }
    }

    private fun filterValidPoints(points: List<GeoCoordinate>): List<GeoCoordinate> =
        points.filter {
            it.latDeg.isFinite() && it.lonDeg.isFinite() &&
                it.latDeg in -90.0..90.0 && it.lonDeg in -180.0..180.0
        }

    private fun buildCumulativeDistances(points: List<GeoCoordinate>): DoubleArray {
        val cumDist = DoubleArray(points.size)
        var acc = 0.0
        for (i in 1 until points.size) {
            val seg = haversineMeters(
                points[i - 1].latDeg,
                points[i - 1].lonDeg,
                points[i].latDeg,
                points[i].lonDeg,
            )
            acc += if (seg.isFinite() && seg > 0.0) seg else 0.0
            cumDist[i] = acc
        }
        return cumDist
    }

    private fun interpolateAtDistance(
        points: List<GeoCoordinate>,
        cumDist: DoubleArray,
        targetMeters: Double,
    ): GeoCoordinate {
        if (targetMeters <= 0.0) return points.first()
        val total = cumDist.last()
        if (targetMeters >= total) return points.last()

        var lo = 0
        var hi = cumDist.lastIndex
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (cumDist[mid] <= targetMeters) lo = mid else hi = mid
        }
        val segLen = cumDist[hi] - cumDist[lo]
        if (segLen <= 1e-9) return points[lo]
        val t = ((targetMeters - cumDist[lo]) / segLen).coerceIn(0.0, 1.0)
        val a = points[lo]
        val b = points[hi]
        return GeoCoordinate(
            latDeg = (a.latDeg + (b.latDeg - a.latDeg) * t).coerceIn(-90.0, 90.0),
            lonDeg = (a.lonDeg + (b.lonDeg - a.lonDeg) * t).coerceIn(-180.0, 180.0),
        )
    }

    private fun bearingDegrees(from: GeoCoordinate, to: GeoCoordinate): Double {
        val lat1 = from.latDeg * PI / 180.0
        val lat2 = to.latDeg * PI / 180.0
        val dLon = (to.lonDeg - from.lonDeg) * PI / 180.0
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        val deg = atan2(y, x) * 180.0 / PI
        return (deg + 360.0) % 360.0
    }

    private fun normalizeSignedAngleDeg(deltaDeg: Double): Double {
        val wrapped = ((deltaDeg + 540.0) % 360.0) - 180.0
        return if (wrapped == -180.0) 180.0 else wrapped
    }

    internal fun haversineMeters(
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

enum class VoiceLocale {
    RU,
    EN,
}

data class RideVoiceUtterance(
    val text: String,
    val interruptCurrent: Boolean,
)

class RideVoiceCueEngine(
    var locale: VoiceLocale = VoiceLocale.RU,
) {
    private val announcedPreTurnManeuverIds: MutableSet<Int> = LinkedHashSet()
    private val announcedTurnNowManeuverIds: MutableSet<Int> = LinkedHashSet()
    private val announcedHexMilestones: MutableSet<Int> = LinkedHashSet()
    private var lastTurnCueAtMs: Long? = null
    private var maxConfirmedMidRouteAlongMeters: Double = 0.0

    fun reset() {
        announcedPreTurnManeuverIds.clear()
        announcedTurnNowManeuverIds.clear()
        announcedHexMilestones.clear()
        lastTurnCueAtMs = null
        maxConfirmedMidRouteAlongMeters = 0.0
    }

    fun onRideStarted(): RideVoiceUtterance = RideVoiceUtterance(
        text = when (locale) {
            VoiceLocale.RU -> "Поездка начата. Хорошей дороги."
            VoiceLocale.EN -> "Ride started. Have a great ride."
        },
        interruptCurrent = false,
    )

    fun onRidePaused(): RideVoiceUtterance = RideVoiceUtterance(
        text = when (locale) {
            VoiceLocale.RU -> "Запись на паузе."
            VoiceLocale.EN -> "Ride paused."
        },
        interruptCurrent = false,
    )

    fun onRideResumed(): RideVoiceUtterance = RideVoiceUtterance(
        text = when (locale) {
            VoiceLocale.RU -> "Запись продолжена."
            VoiceLocale.EN -> "Ride resumed."
        },
        interruptCurrent = false,
    )

    fun onRideFinished(distanceKm: Double, newHexCount: Int): RideVoiceUtterance {
        val safeKm = if (distanceKm.isFinite() && distanceKm >= 0.0) distanceKm else 0.0
        val safeHexes = newHexCount.coerceAtLeast(0)
        val text = when (locale) {
            VoiceLocale.RU -> {
                val distText = formatOneDecimal(safeKm, decimalSeparator = ',')
                if (safeHexes > 0) {
                    val verb = russianUnlockedVerb(safeHexes)
                    "Поездка завершена. Дистанция $distText км. $verb ${formatRussianNewHexes(safeHexes)}."
                } else {
                    "Поездка завершена. Дистанция $distText км."
                }
            }

            VoiceLocale.EN -> {
                val distText = formatOneDecimal(safeKm, decimalSeparator = '.')
                if (safeHexes > 0) {
                    "Ride finished. Distance $distText kilometers. Unlocked ${formatEnglishNewHexes(safeHexes)}."
                } else {
                    "Ride finished. Distance $distText kilometers."
                }
            }
        }
        return RideVoiceUtterance(text = text, interruptCurrent = false)
    }

    fun evaluateTick(
        alongRouteMeters: Double,
        crossTrackMeters: Double,
        maneuvers: List<RouteManeuver>,
        newHexCount: Int,
        nowMs: Long,
    ): RideVoiceUtterance? {
        val canEvaluateTurns = alongRouteMeters.isFinite() &&
            crossTrackMeters.isFinite() &&
            crossTrackMeters in 0.0..MAX_ON_ROUTE_CROSS_TRACK_METERS &&
            maneuvers.isNotEmpty()

        if (canEvaluateTurns) {
            val arrivalGoal = maneuvers.lastOrNull { it.type == RouteManeuverType.ARRIVE_GOAL }
            val inArrivalTriggerZone = arrivalGoal != null &&
                (arrivalGoal.alongRouteMeters - alongRouteMeters) in -PAST_MANEUVER_GRACE_METERS..TURN_NOW_TRIGGER_METERS
            if (!inArrivalTriggerZone && alongRouteMeters > maxConfirmedMidRouteAlongMeters) {
                maxConfirmedMidRouteAlongMeters = alongRouteMeters
            }

            // 1. Immediate turn-now cue (<= 35 m) takes priority and interrupts current TTS.
            for (maneuver in maneuvers) {
                if (maneuver.id in announcedTurnNowManeuverIds) continue
                val distanceToManeuver = maneuver.alongRouteMeters - alongRouteMeters
                if (distanceToManeuver >= -PAST_MANEUVER_GRACE_METERS &&
                    distanceToManeuver <= TURN_NOW_TRIGGER_METERS
                ) {
                    // Guard closed loops against false ARRIVE_GOAL at ride start before leaving start zone.
                    if (maneuver.type == RouteManeuverType.ARRIVE_GOAL &&
                        maneuver.alongRouteMeters > MIN_ROUTE_FOR_START_GUARD_METERS &&
                        maxConfirmedMidRouteAlongMeters < START_DEPARTURE_METERS
                    ) {
                        continue
                    }
                    announcedTurnNowManeuverIds.add(maneuver.id)
                    announcedPreTurnManeuverIds.add(maneuver.id)
                    lastTurnCueAtMs = nowMs
                    return RideVoiceUtterance(
                        text = formatTurnNow(maneuver.type),
                        interruptCurrent = true,
                    )
                }
            }

            // 2. Pre-turn advance warning (90..165 m).
            for (maneuver in maneuvers) {
                if (maneuver.id in announcedPreTurnManeuverIds || maneuver.id in announcedTurnNowManeuverIds) {
                    continue
                }
                val distanceToManeuver = maneuver.alongRouteMeters - alongRouteMeters
                if (distanceToManeuver in PRE_TURN_MIN_METERS..PRE_TURN_MAX_METERS) {
                    announcedPreTurnManeuverIds.add(maneuver.id)
                    lastTurnCueAtMs = nowMs
                    return RideVoiceUtterance(
                        text = formatPreTurn(maneuver.type),
                        interruptCurrent = false,
                    )
                }
            }
        }

        // 3. Session hex discovery milestones (+10, +25, +50, +100), deferred during 6s turn cooldown.
        val unannouncedReached = HEX_MILESTONES.filter { it <= newHexCount && it !in announcedHexMilestones }
        if (unannouncedReached.isNotEmpty()) {
            val lastTurn = lastTurnCueAtMs
            val inTurnCooldown = lastTurn != null &&
                nowMs >= lastTurn &&
                (nowMs - lastTurn) < TURN_MILESTONE_COOLDOWN_MS
            if (inTurnCooldown) {
                return null
            }

            val highestMilestone = unannouncedReached.last()
            for (milestone in unannouncedReached) {
                announcedHexMilestones.add(milestone)
            }
            return RideVoiceUtterance(
                text = formatHexMilestone(highestMilestone),
                interruptCurrent = false,
            )
        }

        return null
    }

    private fun formatPreTurn(type: RouteManeuverType): String = when (locale) {
        VoiceLocale.RU -> when (type) {
            RouteManeuverType.TURN_LEFT -> "Через 150 метров поверните налево"
            RouteManeuverType.TURN_RIGHT -> "Через 150 метров поверните направо"
            RouteManeuverType.KEEP_LEFT -> "Через 150 метров держитесь левее"
            RouteManeuverType.KEEP_RIGHT -> "Через 150 метров держитесь правее"
            RouteManeuverType.U_TURN -> "Через 150 метров выполните разворот"
            RouteManeuverType.ARRIVE_GOAL -> "Через 150 метров финиш маршрута"
        }

        VoiceLocale.EN -> when (type) {
            RouteManeuverType.TURN_LEFT -> "In 150 meters, turn left"
            RouteManeuverType.TURN_RIGHT -> "In 150 meters, turn right"
            RouteManeuverType.KEEP_LEFT -> "In 150 meters, keep left"
            RouteManeuverType.KEEP_RIGHT -> "In 150 meters, keep right"
            RouteManeuverType.U_TURN -> "In 150 meters, make a U-turn"
            RouteManeuverType.ARRIVE_GOAL -> "In 150 meters, arrive at destination"
        }
    }

    private fun formatTurnNow(type: RouteManeuverType): String = when (locale) {
        VoiceLocale.RU -> when (type) {
            RouteManeuverType.TURN_LEFT -> "Поверните налево"
            RouteManeuverType.TURN_RIGHT -> "Поверните направо"
            RouteManeuverType.KEEP_LEFT -> "Держитесь левее"
            RouteManeuverType.KEEP_RIGHT -> "Держитесь правее"
            RouteManeuverType.U_TURN -> "Выполните разворот"
            RouteManeuverType.ARRIVE_GOAL -> "Вы прибыли к финишу маршрута"
        }

        VoiceLocale.EN -> when (type) {
            RouteManeuverType.TURN_LEFT -> "Turn left now"
            RouteManeuverType.TURN_RIGHT -> "Turn right now"
            RouteManeuverType.KEEP_LEFT -> "Keep left"
            RouteManeuverType.KEEP_RIGHT -> "Keep right"
            RouteManeuverType.U_TURN -> "Make a U-turn now"
            RouteManeuverType.ARRIVE_GOAL -> "You have arrived at your destination"
        }
    }

    private fun formatHexMilestone(milestone: Int): String = when (locale) {
        VoiceLocale.RU -> "Открыто ${formatRussianNewHexes(milestone)}"
        VoiceLocale.EN -> "Unlocked ${formatEnglishNewHexes(milestone)}"
    }

    companion object {
        const val PRE_TURN_MIN_METERS: Double = 90.0
        const val PRE_TURN_MAX_METERS: Double = 165.0
        const val TURN_NOW_TRIGGER_METERS: Double = 35.0
        const val MAX_ON_ROUTE_CROSS_TRACK_METERS: Double = 60.0
        const val TURN_MILESTONE_COOLDOWN_MS: Long = 6_000L
        const val MIN_ROUTE_FOR_START_GUARD_METERS: Double = 120.0
        const val START_DEPARTURE_METERS: Double = 60.0
        private const val PAST_MANEUVER_GRACE_METERS: Double = 10.0

        val HEX_MILESTONES: List<Int> = listOf(10, 25, 50, 100)

        fun russianUnlockedVerb(count: Int): String {
            val safe = count.coerceAtLeast(0)
            return if (safe % 10 == 1 && safe % 100 != 11) "Открыт" else "Открыто"
        }

        fun formatRussianNewHexes(count: Int): String {
            val safe = count.coerceAtLeast(0)
            val mod100 = safe % 100
            val mod10 = safe % 10
            val phrase = when {
                mod100 in 11..14 -> "новых гексов"
                mod10 == 1 -> "новый гекс"
                mod10 in 2..4 -> "новых гекса"
                else -> "новых гексов"
            }
            return "$safe $phrase"
        }

        fun formatEnglishNewHexes(count: Int): String {
            val safe = count.coerceAtLeast(0)
            val noun = if (safe == 1) "new hex" else "new hexes"
            return "$safe $noun"
        }

        private fun formatOneDecimal(value: Double, decimalSeparator: Char): String {
            val clamped = value.coerceIn(0.0, 999_999.9)
            val tenths = (clamped * 10.0).roundToLong().coerceAtLeast(0L)
            val whole = tenths / 10L
            val frac = tenths % 10L
            return "$whole$decimalSeparator$frac"
        }
    }
}
