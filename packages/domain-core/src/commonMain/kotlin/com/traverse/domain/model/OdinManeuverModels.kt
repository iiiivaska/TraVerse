package com.traverse.domain.model

import kotlinx.serialization.Serializable

/**
 * Valhalla Odin maneuver type codes aligned 1:1 with `TripLeg::Maneuver::Type`
 * and C11 ABI v3 (`packages/offline-routing-core`).
 */
@Serializable
enum class OdinManeuverType(val valhallaCode: Int) {
    NONE(0),
    START(1),
    START_RIGHT(2),
    START_LEFT(3),
    DESTINATION(4),
    DESTINATION_RIGHT(5),
    DESTINATION_LEFT(6),
    BECOMES(7),
    CONTINUE(8),
    SLIGHT_RIGHT(9),
    RIGHT(10),
    SHARP_RIGHT(11),
    U_TURN_RIGHT(12),
    U_TURN_LEFT(13),
    SHARP_LEFT(14),
    LEFT(15),
    SLIGHT_LEFT(16),
    RAMP_STRAIGHT(17),
    RAMP_RIGHT(18),
    RAMP_LEFT(19),
    EXIT_RIGHT(20),
    EXIT_LEFT(21),
    STAY_STRAIGHT(22),
    STAY_RIGHT(23),
    STAY_LEFT(24),
    MERGE(25),
    ROUNDABOUT_ENTER(26),
    ROUNDABOUT_EXIT(27),
    FERRY_ENTER(28),
    FERRY_EXIT(29),
    TRANSIT(30),
    TRANSIT_TRANSFER(31),
    TRANSIT_REMAIN_ON(32),
    TRANSIT_CONNECTION_START(33),
    TRANSIT_CONNECTION_TRANSFER(34),
    TRANSIT_CONNECTION_DESTINATION(35),
    POST_TRANSIT_CONNECTION_DESTINATION(36),
    MERGE_RIGHT(37),
    MERGE_LEFT(38),
    ELEVATOR_ENTER(39),
    STEPS_ENTER(40),
    ESCALATOR_ENTER(41),
    BUILDING_ENTER(42),
    BUILDING_EXIT(43),
    ;

    val isDestination: Boolean
        get() = this == DESTINATION || this == DESTINATION_RIGHT || this == DESTINATION_LEFT

    val isStart: Boolean
        get() = this == START || this == START_RIGHT || this == START_LEFT

    val isRoundaboutEnter: Boolean
        get() = this == ROUNDABOUT_ENTER

    companion object {
        fun fromValhallaCode(code: Int): OdinManeuverType =
            entries.firstOrNull { it.valhallaCode == code } ?: NONE
    }
}

/**
 * Structured Valhalla Odin maneuver attached to a domain [Route].
 * Street names, verbal instructions, and coordinates are strictly redacted in [toString].
 */
@Serializable
data class RouteManeuver(
    val type: OdinManeuverType,
    val beginShapeIndex: Int,
    val endShapeIndex: Int,
    val roundaboutExitCount: Int = 0,
    val lengthMeters: Double = 0.0,
    val timeSeconds: Double = 0.0,
    val streetName: String? = null,
    val verbalInstruction: String? = null,
    val coordinate: GeoCoordinate? = null,
) {
    init {
        require(beginShapeIndex >= 0) { "beginShapeIndex must be non-negative" }
        require(endShapeIndex >= beginShapeIndex) {
            "endShapeIndex ($endShapeIndex) must be >= beginShapeIndex ($beginShapeIndex)"
        }
        require(roundaboutExitCount >= 0) { "roundaboutExitCount must be non-negative" }
        require(lengthMeters.isFinite() && lengthMeters >= 0.0) {
            "lengthMeters must be finite and non-negative"
        }
        require(timeSeconds.isFinite() && timeSeconds >= 0.0) {
            "timeSeconds must be finite and non-negative"
        }
    }

    // INVARIANT: ADR-006 §5.2 — never leak street names, instructions, or GPS coordinates in logs.
    override fun toString(): String = "RouteManeuver(<redacted>)"
}
