package com.traverse.domain.garage

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt

data class ProjectedTurntableAnchor(
    val x: Double,
    val y: Double,
    val radiusPx: Double,
    val isVisible: Boolean,
) {
    init {
        require(x.isFinite() && y.isFinite()) { "Projected anchor coordinates must be finite" }
        require(radiusPx.isFinite() && radiusPx >= 0.0) { "Projected anchor radiusPx must be finite and non-negative" }
    }
}

object GarageBikeTurntableMath {
    const val DEFAULT_FRAME_COUNT: Int = 48
    const val DEFAULT_HERO_FRAME: Int = 44
    const val DEGREES_PER_FRAME: Double = 7.5
    const val DEFAULT_SENSITIVITY_DEG_PER_WIDTH: Double = 240.0
    const val DEFAULT_DAMPING_PER_SEC: Double = 4.2
    const val MIN_INERTIA_ANGULAR_VELOCITY_DEG_PER_SEC: Double = 4.0
    const val MAX_INERTIA_ANGULAR_VELOCITY_DEG_PER_SEC: Double = 1_440.0
    const val DEFAULT_MIN_HIT_RADIUS_PX: Double = 22.0

    fun normalizeAngleDeg(angleDeg: Double): Double {
        if (!angleDeg.isFinite()) return 0.0
        val mod = angleDeg % 360.0
        val positive = if (mod < 0.0) mod + 360.0 else mod
        return if (positive >= 360.0 || positive == 0.0) 0.0 else positive
    }

    fun normalizeFrameIndex(index: Int, frameCount: Int = DEFAULT_FRAME_COUNT): Int {
        if (frameCount <= 0) return 0
        val rem = index % frameCount
        return if (rem < 0) rem + frameCount else rem
    }

    fun frameIndexToAngleDeg(frameIndex: Int, frameCount: Int = DEFAULT_FRAME_COUNT): Double {
        if (frameCount <= 0) return 0.0
        val normalized = normalizeFrameIndex(frameIndex, frameCount)
        return normalizeAngleDeg(normalized * (360.0 / frameCount.toDouble()))
    }

    fun advanceAngleFromDrag(
        currentAngleDeg: Double,
        dragDeltaPx: Double,
        viewportWidthPx: Double,
        sensitivityDegPerWidth: Double = DEFAULT_SENSITIVITY_DEG_PER_WIDTH,
    ): Double {
        val base = normalizeAngleDeg(currentAngleDeg)
        if (!dragDeltaPx.isFinite() ||
            !viewportWidthPx.isFinite() ||
            viewportWidthPx <= 0.0 ||
            !sensitivityDegPerWidth.isFinite()
        ) {
            return base
        }
        val deltaDeg = (dragDeltaPx / viewportWidthPx) * sensitivityDegPerWidth
        if (!deltaDeg.isFinite()) return base
        return normalizeAngleDeg(base + deltaDeg)
    }

    fun angleToFrameIndex(angleDeg: Double, frameCount: Int = DEFAULT_FRAME_COUNT): Int {
        if (frameCount <= 0 || !angleDeg.isFinite()) return 0
        val normalized = normalizeAngleDeg(angleDeg)
        val step = 360.0 / frameCount.toDouble()
        val nearest = (normalized / step).roundToInt()
        return normalizeFrameIndex(nearest, frameCount)
    }

    fun computeInertiaVelocity(
        flingVelocityPxPerSec: Double,
        viewportWidthPx: Double,
        sensitivityDegPerWidth: Double = DEFAULT_SENSITIVITY_DEG_PER_WIDTH,
    ): Double {
        if (!flingVelocityPxPerSec.isFinite() ||
            !viewportWidthPx.isFinite() ||
            viewportWidthPx <= 0.0 ||
            !sensitivityDegPerWidth.isFinite()
        ) {
            return 0.0
        }
        val raw = (flingVelocityPxPerSec / viewportWidthPx) * sensitivityDegPerWidth
        if (!raw.isFinite()) return 0.0
        val clamped = raw.coerceIn(-MAX_INERTIA_ANGULAR_VELOCITY_DEG_PER_SEC, MAX_INERTIA_ANGULAR_VELOCITY_DEG_PER_SEC)
        return if (abs(clamped) < MIN_INERTIA_ANGULAR_VELOCITY_DEG_PER_SEC) 0.0 else clamped
    }

    fun stepInertia(
        angleDeg: Double,
        angularVelocityDegPerSec: Double,
        dtSec: Double,
        dampingPerSec: Double = DEFAULT_DAMPING_PER_SEC,
    ): Pair<Double, Double> {
        val safeAngle = normalizeAngleDeg(angleDeg)
        if (!angularVelocityDegPerSec.isFinite() || !dtSec.isFinite() || !dampingPerSec.isFinite()) {
            return safeAngle to 0.0
        }
        if (abs(angularVelocityDegPerSec) < MIN_INERTIA_ANGULAR_VELOCITY_DEG_PER_SEC) {
            return safeAngle to 0.0
        }
        if (dtSec <= 0.0) {
            return safeAngle to angularVelocityDegPerSec
        }
        val k = dampingPerSec.coerceAtLeast(0.0)
        val deltaDeg: Double
        val nextVelocity: Double
        if (k == 0.0) {
            deltaDeg = angularVelocityDegPerSec * dtSec
            nextVelocity = angularVelocityDegPerSec
        } else {
            val decay = exp(-k * dtSec)
            deltaDeg = angularVelocityDegPerSec * (1.0 - decay) / k
            nextVelocity = angularVelocityDegPerSec * decay
        }
        if (!deltaDeg.isFinite() || !nextVelocity.isFinite()) {
            return safeAngle to 0.0
        }
        val settledVelocity = if (abs(nextVelocity) < MIN_INERTIA_ANGULAR_VELOCITY_DEG_PER_SEC) 0.0 else nextVelocity
        return normalizeAngleDeg(safeAngle + deltaDeg) to settledVelocity
    }

    fun shortestAngularDeltaDeg(fromAngleDeg: Double, toAngleDeg: Double): Double {
        if (!fromAngleDeg.isFinite() || !toAngleDeg.isFinite()) return 0.0
        val from = normalizeAngleDeg(fromAngleDeg)
        val to = normalizeAngleDeg(toAngleDeg)
        var delta = (to - from) % 360.0
        if (delta > 180.0) delta -= 360.0
        if (delta <= -180.0) delta += 360.0
        return if (delta == 0.0) 0.0 else delta
    }

    fun nearestTargetAngleDeg(currentAngleDeg: Double, targetAngleDeg: Double): Double {
        val safeTarget = normalizeAngleDeg(targetAngleDeg)
        if (!currentAngleDeg.isFinite()) return safeTarget
        return currentAngleDeg + shortestAngularDeltaDeg(currentAngleDeg, safeTarget)
    }

    fun nearestHeroSnapTarget(
        currentAngleDeg: Double,
        heroFrame: Int = DEFAULT_HERO_FRAME,
        frameCount: Int = DEFAULT_FRAME_COUNT,
    ): Double {
        val heroAngle = frameIndexToAngleDeg(heroFrame, frameCount)
        return nearestTargetAngleDeg(currentAngleDeg, heroAngle)
    }

    fun projectAnchorToViewport(
        u: Double,
        v: Double,
        r: Double,
        occluded: Boolean,
        contentRectWidth: Double,
        contentRectHeight: Double,
        contentOffsetX: Double = 0.0,
        contentOffsetY: Double = 0.0,
    ): ProjectedTurntableAnchor? {
        if (occluded) return null
        if (!u.isFinite() ||
            !v.isFinite() ||
            !r.isFinite() ||
            !contentRectWidth.isFinite() ||
            !contentRectHeight.isFinite() ||
            !contentOffsetX.isFinite() ||
            !contentOffsetY.isFinite()
        ) {
            return null
        }
        if (contentRectWidth <= 0.0 || contentRectHeight <= 0.0) return null
        if (u !in 0.0..1.0 || v !in 0.0..1.0 || r !in 0.0..1.0) return null

        val x = contentOffsetX + u * contentRectWidth
        val y = contentOffsetY + v * contentRectHeight
        val radiusPx = r * minOf(contentRectWidth, contentRectHeight)
        if (!x.isFinite() || !y.isFinite() || !radiusPx.isFinite()) return null
        return ProjectedTurntableAnchor(
            x = x,
            y = y,
            radiusPx = radiusPx,
            isVisible = true,
        )
    }

    fun projectAnchorToViewport(
        anchor: GarageBikeAnchor,
        contentRectWidth: Double,
        contentRectHeight: Double,
        contentOffsetX: Double = 0.0,
        contentOffsetY: Double = 0.0,
    ): ProjectedTurntableAnchor? = projectAnchorToViewport(
        u = anchor.u,
        v = anchor.v,
        r = anchor.radius,
        occluded = anchor.occluded,
        contentRectWidth = contentRectWidth,
        contentRectHeight = contentRectHeight,
        contentOffsetX = contentOffsetX,
        contentOffsetY = contentOffsetY,
    )

    fun hitTestAnchors(
        tapX: Double,
        tapY: Double,
        projectedAnchors: Map<GarageBikeAnchorKey, ProjectedTurntableAnchor>,
        minHitRadiusPx: Double = DEFAULT_MIN_HIT_RADIUS_PX,
    ): GarageBikeAnchorKey? {
        if (!tapX.isFinite() || !tapY.isFinite()) return null
        val safeMinRadius = if (minHitRadiusPx.isFinite() && minHitRadiusPx >= 0.0) minHitRadiusPx else 0.0
        var bestKey: GarageBikeAnchorKey? = null
        var bestDistance = Double.POSITIVE_INFINITY
        for ((key, anchor) in projectedAnchors) {
            if (!anchor.isVisible) continue
            val hitRadius = maxOf(anchor.radiusPx, safeMinRadius)
            val dist = hypot(tapX - anchor.x, tapY - anchor.y)
            if (dist <= hitRadius && (dist < bestDistance || (dist == bestDistance && (bestKey == null || key.ordinal < bestKey.ordinal)))) {
                bestDistance = dist
                bestKey = key
            }
        }
        return bestKey
    }
}
