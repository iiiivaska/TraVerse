package com.traverse.designsystem.components

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp

@Immutable
data class TvSpringSpec(
    val dampingRatio: Float,
    val stiffness: Float,
) {
    fun <T> toSpringSpec(): SpringSpec<T> = spring(
        dampingRatio = dampingRatio,
        stiffness = stiffness,
    )
}

@Immutable
data class TvTimingSpec(
    val durationMillis: Int,
) {
    val durationSeconds: Double get() = durationMillis / 1000.0

    fun <T> toTweenSpec(): TweenSpec<T> = tween(
        durationMillis = durationMillis,
        easing = FastOutSlowInEasing,
    )
}

enum class TvHapticCue {
    LightImpact,
    MediumImpact,
    HeavyImpact,
    Selection,
    Success,
    Warning,
}

object TvMotion {
    // 12 canonical Operate Mode motion parameters (160ms - 400ms, Reduce Motion -> 150ms crossfade).
    val reduceMotionCrossfade = TvTimingSpec(durationMillis = 150)

    // 1. Sheet detent transition (Peek <-> Half <-> Full)
    val sheetDetent = TvSpringSpec(dampingRatio = 0.85f, stiffness = 380f)
    // 2. Route mode entry (Tab Bar hide + compact sheet)
    val routeModeTransition = TvSpringSpec(dampingRatio = 0.85f, stiffness = 420f)
    // 3. Waypoint pin drop / lift
    val waypointPin = TvSpringSpec(dampingRatio = 0.70f, stiffness = 600f)
    // 4. Active telemetry HUD entry
    val activeHudEnter = TvSpringSpec(dampingRatio = 0.88f, stiffness = 240f)
    // 5. Pause / Resume 64dp button tap
    val hudPauseToggle = TvSpringSpec(dampingRatio = 0.80f, stiffness = 700f)
    // 6. Hold 1.5s confirmation duration & progressive haptic milestones (0.5s, 1.0s, 1.5s)
    val holdConfirm = TvTimingSpec(durationMillis = 1500)
    val holdTickThresholds: List<Float> = listOf(1f / 3f, 2f / 3f, 1f)
    // 7. Fog alpha reveal dissolve
    val fogReveal = TvTimingSpec(durationMillis = 360)
    // 8. Elevation profile direct scrubbing (0ms immediate tracking)
    val elevationScrub = TvTimingSpec(durationMillis = 0)
    // 9. Tab bar switch
    val tabSwitch = TvTimingSpec(durationMillis = 160)
    // 10. Vehicle profile morph
    val profileMorph = TvSpringSpec(dampingRatio = 0.82f, stiffness = 380f)
    // 11. Maintenance reset fill
    val maintenanceReset = TvSpringSpec(dampingRatio = 0.85f, stiffness = 350f)
    // 12. Theme preset crossfade (Cube <-> Horizon <-> Vice)
    val themeCrossfade = TvTimingSpec(durationMillis = 240)

    val allSpringSpecs: List<TvSpringSpec> = listOf(
        sheetDetent,
        routeModeTransition,
        waypointPin,
        activeHudEnter,
        hudPauseToggle,
        profileMorph,
        maintenanceReset,
    )

    fun resolvedDurationMillis(spec: TvTimingSpec, reduceMotion: Boolean): Int {
        val clamped = spec.durationMillis.coerceAtLeast(0)
        return if (reduceMotion) minOf(clamped, reduceMotionCrossfade.durationMillis) else clamped
    }

    fun resolvedFloatSpec(spec: TvSpringSpec, reduceMotion: Boolean): AnimationSpec<Float> =
        if (reduceMotion) reduceMotionCrossfade.toTweenSpec() else spec.toSpringSpec()

    fun resolvedDpSpec(spec: TvSpringSpec, reduceMotion: Boolean): AnimationSpec<Dp> =
        if (reduceMotion) reduceMotionCrossfade.toTweenSpec() else spec.toSpringSpec()

    fun resolvedTimingSpec(spec: TvTimingSpec, reduceMotion: Boolean): TweenSpec<Float> =
        TvTimingSpec(durationMillis = resolvedDurationMillis(spec, reduceMotion)).toTweenSpec()
}

object TvHaptics {
    fun perform(view: View?, cue: TvHapticCue) {
        if (view == null) return
        val constant = when (cue) {
            TvHapticCue.LightImpact -> HapticFeedbackConstants.CLOCK_TICK
            TvHapticCue.MediumImpact -> HapticFeedbackConstants.CONTEXT_CLICK
            TvHapticCue.HeavyImpact -> HapticFeedbackConstants.LONG_PRESS
            TvHapticCue.Selection -> HapticFeedbackConstants.CLOCK_TICK
            TvHapticCue.Success -> HapticFeedbackConstants.CONTEXT_CLICK
            TvHapticCue.Warning -> HapticFeedbackConstants.LONG_PRESS
        }
        view.performHapticFeedback(constant)
    }
}
