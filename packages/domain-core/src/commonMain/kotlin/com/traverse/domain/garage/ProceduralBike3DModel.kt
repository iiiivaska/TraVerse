package com.traverse.domain.garage

import com.traverse.domain.quest.BikeValhallaProfile
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class Bike3DComponentRole {
    GROUND_SHADOW,
    FRAME,
    TIRE,
    RIM,
    SPOKE,
    CONTACT_POINTS,
    CHAIN_DRIVETRAIN,
    BRAKE_CALIPERS_ROTORS,
}

enum class BikeWearSeverity {
    OK,
    DUE_SOON,
    OVERDUE,
}

enum class Bike3DCameraPreset(
    val yawRadians: Float,
    val pitchRadians: Float,
) {
    THREE_QUARTER(yawRadians = -0.52f, pitchRadians = 0.20f),
    SIDE(yawRadians = 0.0f, pitchRadians = 0.08f),
    FRONT(yawRadians = -(PI / 2.0).toFloat(), pitchRadians = 0.16f),
    DRIVE_SIDE(yawRadians = 0.36f, pitchRadians = 0.18f),
}

data class Projected3DSegment(
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
    val depthZ: Float,
    val thicknessFactor: Float,
    val normalLightFactor: Float,
    val role: Bike3DComponentRole,
)

private data class Vec3(
    val x: Float,
    val y: Float,
    val z: Float,
)

private data class Segment3D(
    val start: Vec3,
    val end: Vec3,
    val baseThickness: Float,
    val role: Bike3DComponentRole,
)

private data class BikeProfileGeometry(
    val wheelbase: Float,
    val bbXRatio: Float,
    val bbY: Float,
    val seatClusterX: Float,
    val seatClusterY: Float,
    val headTopX: Float,
    val headTopY: Float,
    val headBottomX: Float,
    val headBottomY: Float,
    val tireThickness: Float,
    val rimDepth: Float,
    val barHalfWidth: Float,
    val barDropStyle: Float,
    val barFlareRatio: Float,
    val barRise: Float,
    val barSweepBack: Float,
    val hasSuspensionFork: Float,
    val hasRearRack: Float,
    val chainringRadius: Float,
    val cassetteRadius: Float,
)

object ProceduralBike3DModel {
    const val WHEEL_RADIUS: Float = 1.0f
    const val DEFAULT_PITCH_RADIANS: Float = 0.20f
    const val TWO_PI: Float = (PI * 2.0).toFloat()

    const val WEAR_DUE_SOON_THRESHOLD: Float = 0.70f
    const val WEAR_OVERDUE_THRESHOLD: Float = 0.95f

    private const val CAMERA_DISTANCE: Float = 7.6f
    private const val FOCAL_LENGTH: Float = 2.45f
    private const val MIN_PITCH_RADIANS: Float = -1.20f
    private const val MAX_PITCH_RADIANS: Float = 1.20f
    private const val VERTICAL_CENTER_OFFSET: Float = 0.34f

    private const val REAR_DROPOUT_Z: Float = 0.16f
    private const val BB_STAY_Z: Float = 0.07f
    private const val FORK_BLADE_Z: Float = 0.13f
    private const val CRANK_ARM_Z: Float = 0.19f
    private const val PEDAL_OUTER_Z: Float = 0.27f
    private const val HUB_FLANGE_Z: Float = 0.09f
    private const val DRIVETRAIN_Z: Float = 0.11f
    private const val BRAKE_ROTOR_Z: Float = -0.10f

    private const val WHEEL_RING_SEGMENTS: Int = 24
    private const val SPOKES_PER_WHEEL: Int = 12
    private const val DRIVETRAIN_RING_SEGMENTS: Int = 12
    private const val ROTOR_RING_SEGMENTS: Int = 10
    private const val SHADOW_RING_SEGMENTS: Int = 12

    // Normalized top-front-left key light for deterministic 3D cylinder shading.
    private const val LIGHT_X: Float = -0.348f
    private const val LIGHT_Y: Float = 0.783f
    private const val LIGHT_Z: Float = 0.515f

    fun wearSeverity(wearFraction: Float): BikeWearSeverity {
        if (wearFraction.isNaN() || wearFraction < WEAR_DUE_SOON_THRESHOLD) {
            return BikeWearSeverity.OK
        }
        return if (wearFraction < WEAR_OVERDUE_THRESHOLD) {
            BikeWearSeverity.DUE_SOON
        } else {
            BikeWearSeverity.OVERDUE
        }
    }

    fun normalizeYawRadians(yawRadians: Float): Float {
        if (!yawRadians.isFinite()) return 0f
        val wrapped = yawRadians % TWO_PI
        val positive = if (wrapped < 0f) wrapped + TWO_PI else wrapped
        return if (positive >= TWO_PI) 0f else positive
    }

    fun projectPreset(
        profile: BikeValhallaProfile,
        preset: Bike3DCameraPreset,
    ): List<Projected3DSegment> = projectRig(
        profile = profile,
        yawRadians = preset.yawRadians,
        pitchRadians = preset.pitchRadians,
    )

    fun projectRig(
        profile: BikeValhallaProfile,
        yawRadians: Float,
        pitchRadians: Float = DEFAULT_PITCH_RADIANS,
    ): List<Projected3DSegment> {
        val geometry = geometryFor(profile)
        return projectGeometry(geometry, yawRadians, pitchRadians)
    }

    fun projectMorphedRig(
        from: BikeValhallaProfile,
        to: BikeValhallaProfile,
        progress: Float,
        yawRadians: Float,
        pitchRadians: Float = DEFAULT_PITCH_RADIANS,
    ): List<Projected3DSegment> {
        val t = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
        val geometry = lerpGeometry(geometryFor(from), geometryFor(to), t)
        return projectGeometry(geometry, yawRadians, pitchRadians)
    }

    private fun projectGeometry(
        g: BikeProfileGeometry,
        yawRadians: Float,
        pitchRadians: Float,
    ): List<Projected3DSegment> {
        val safeYaw = normalizeYawRadians(yawRadians)
        val safePitch = if (pitchRadians.isFinite()) {
            pitchRadians.coerceIn(MIN_PITCH_RADIANS, MAX_PITCH_RADIANS)
        } else {
            DEFAULT_PITCH_RADIANS
        }

        val rawSegments = buildRigSegments(g)
        val cosY = cos(safeYaw)
        val sinY = sin(safeYaw)
        val cosP = cos(safePitch)
        val sinP = sin(safePitch)
        val basePerspectiveScale = FOCAL_LENGTH / CAMERA_DISTANCE

        val projected = ArrayList<Projected3DSegment>(rawSegments.size)
        for (segment in rawSegments) {
            val aCam = rotateToCamera(segment.start, cosY, sinY, cosP, sinP)
            val bCam = rotateToCamera(segment.end, cosY, sinY, cosP, sinP)

            val denomA = (CAMERA_DISTANCE - aCam.z).coerceAtLeast(1.0f)
            val denomB = (CAMERA_DISTANCE - bCam.z).coerceAtLeast(1.0f)
            val scaleA = FOCAL_LENGTH / denomA
            val scaleB = FOCAL_LENGTH / denomB

            val midZ = (aCam.z + bCam.z) * 0.5f
            val midScale = FOCAL_LENGTH / (CAMERA_DISTANCE - midZ).coerceAtLeast(1.0f)
            val perspectiveFactor = (midScale / basePerspectiveScale).coerceIn(0.45f, 1.85f)

            val lightFactor = computeCylinderLightFactor(aCam, bCam, segment.role)

            projected.add(
                Projected3DSegment(
                    startX = aCam.x * scaleA,
                    startY = -aCam.y * scaleA,
                    endX = bCam.x * scaleB,
                    endY = -bCam.y * scaleB,
                    depthZ = midZ,
                    thicknessFactor = (segment.baseThickness * perspectiveFactor).coerceAtLeast(0.25f),
                    normalLightFactor = lightFactor,
                    role = segment.role,
                ),
            )
        }

        // Painter's back-to-front depth sort: ground shadow first, then ascending camera Z (far -> near).
        projected.sortWith(
            Comparator { a, b ->
                val aGround = a.role == Bike3DComponentRole.GROUND_SHADOW
                val bGround = b.role == Bike3DComponentRole.GROUND_SHADOW
                when {
                    aGround && !bGround -> -1
                    !aGround && bGround -> 1
                    else -> a.depthZ.compareTo(b.depthZ)
                }
            },
        )
        return projected
    }

    private fun rotateToCamera(
        p: Vec3,
        cosY: Float,
        sinY: Float,
        cosP: Float,
        sinP: Float,
    ): Vec3 {
        val centeredY = p.y - VERTICAL_CENTER_OFFSET
        val x1 = p.x * cosY + p.z * sinY
        val z1 = -p.x * sinY + p.z * cosY
        val y2 = centeredY * cosP - z1 * sinP
        val z2 = centeredY * sinP + z1 * cosP
        return Vec3(x1, y2, z2)
    }

    private fun computeCylinderLightFactor(
        aCam: Vec3,
        bCam: Vec3,
        role: Bike3DComponentRole,
    ): Float {
        if (role == Bike3DComponentRole.GROUND_SHADOW) return 0.15f
        val dx = bCam.x - aCam.x
        val dy = bCam.y - aCam.y
        val dz = bCam.z - aCam.z
        val len = sqrt(dx * dx + dy * dy + dz * dz)
        if (len < 1e-4f) return 0.65f

        val tx = dx / len
        val ty = dy / len
        val tz = dz / len

        // Optimal normal on a cylinder perpendicular to tangent T pointing toward key light L.
        val tDotL = tx * LIGHT_X + ty * LIGHT_Y + tz * LIGHT_Z
        val sinThetaSq = (1f - tDotL * tDotL).coerceIn(0f, 1f)
        val diffuse = sqrt(sinThetaSq)

        // Subtle depth cue so nearer tubes catch stronger highlight than occluded far-side tubes.
        val depthBoost = ((aCam.z + bCam.z) * 0.08f).coerceIn(-0.12f, 0.12f)
        return (0.28f + 0.64f * diffuse + depthBoost).coerceIn(0f, 1f)
    }

    private fun buildRigSegments(g: BikeProfileGeometry): List<Segment3D> {
        val segments = ArrayList<Segment3D>(260)
        val rearX = -g.wheelbase * 0.5f
        val frontX = g.wheelbase * 0.5f
        val bbX = rearX + g.wheelbase * g.bbXRatio
        val bbY = g.bbY
        val seatCluster = Vec3(bbX + g.seatClusterX, g.seatClusterY, 0f)
        val headTop = Vec3(bbX + g.headTopX, g.headTopY, 0f)
        val headBottom = Vec3(bbX + g.headBottomX, g.headBottomY, 0f)
        val groundY = -(WHEEL_RADIUS + 0.04f + g.tireThickness * 0.03f)

        // 1. Ground shadow under contact patches + BB span
        addGroundShadow(segments, rearX, frontX, groundY)

        // 2. Wheels: tires, rims, dished 3D spokes, and hub axles
        addWheel(segments, rearX, g.tireThickness, g.rimDepth)
        addWheel(segments, frontX, g.tireThickness, g.rimDepth)

        // 3. Frame: dual rear triangle, main diamond, dual fork (+ MTB stanchions / City rack)
        addFrameAndFork(segments, rearX, frontX, bbX, bbY, seatCluster, headTop, headBottom, g)

        // 4. Drive-side drivetrain (z = +DRIVETRAIN_Z): chainring, cassette, tangent chain spans, derailleur
        addDrivetrain(segments, rearX, bbX, bbY, g.chainringRadius, g.cassetteRadius)

        // 5. Non-drive-side disc brakes (z = BRAKE_ROTOR_Z): front & rear rotors + calipers
        addDiscBrakes(segments, rearX, frontX, headBottom)

        // 6. Contact points: saddle, profile-specific 3D handlebars, 180-deg cranks + 3D pedals
        addContactPoints(segments, bbX, bbY, seatCluster, headTop, g)

        return segments
    }

    private fun addGroundShadow(
        out: MutableList<Segment3D>,
        rearX: Float,
        frontX: Float,
        groundY: Float,
    ) {
        addHorizontalEllipse(out, rearX, groundY, radiusX = 0.58f, radiusZ = 0.24f, Bike3DComponentRole.GROUND_SHADOW)
        addHorizontalEllipse(out, frontX, groundY, radiusX = 0.58f, radiusZ = 0.24f, Bike3DComponentRole.GROUND_SHADOW)
        out.add(
            Segment3D(
                start = Vec3(rearX, groundY, 0f),
                end = Vec3(frontX, groundY, 0f),
                baseThickness = 1.6f,
                role = Bike3DComponentRole.GROUND_SHADOW,
            ),
        )
    }

    private fun addHorizontalEllipse(
        out: MutableList<Segment3D>,
        centerX: Float,
        y: Float,
        radiusX: Float,
        radiusZ: Float,
        role: Bike3DComponentRole,
    ) {
        for (i in 0 until SHADOW_RING_SEGMENTS) {
            val a0 = TWO_PI * i / SHADOW_RING_SEGMENTS
            val a1 = TWO_PI * (i + 1) / SHADOW_RING_SEGMENTS
            out.add(
                Segment3D(
                    start = Vec3(centerX + cos(a0) * radiusX, y, sin(a0) * radiusZ),
                    end = Vec3(centerX + cos(a1) * radiusX, y, sin(a1) * radiusZ),
                    baseThickness = 1.1f,
                    role = role,
                ),
            )
        }
    }

    private fun addWheel(
        out: MutableList<Segment3D>,
        centerX: Float,
        tireThickness: Float,
        rimDepth: Float,
    ) {
        val rimRadius = (WHEEL_RADIUS - rimDepth).coerceIn(0.68f, 0.94f)
        val tireStroke = 1.55f * tireThickness
        val rimStroke = 0.95f + rimDepth * 2.2f

        for (i in 0 until WHEEL_RING_SEGMENTS) {
            val a0 = TWO_PI * i / WHEEL_RING_SEGMENTS
            val a1 = TWO_PI * (i + 1) / WHEEL_RING_SEGMENTS
            val c0 = cos(a0)
            val s0 = sin(a0)
            val c1 = cos(a1)
            val s1 = sin(a1)

            out.add(
                Segment3D(
                    start = Vec3(centerX + c0 * WHEEL_RADIUS, s0 * WHEEL_RADIUS, 0f),
                    end = Vec3(centerX + c1 * WHEEL_RADIUS, s1 * WHEEL_RADIUS, 0f),
                    baseThickness = tireStroke,
                    role = Bike3DComponentRole.TIRE,
                ),
            )
            out.add(
                Segment3D(
                    start = Vec3(centerX + c0 * rimRadius, s0 * rimRadius, 0f),
                    end = Vec3(centerX + c1 * rimRadius, s1 * rimRadius, 0f),
                    baseThickness = rimStroke,
                    role = Bike3DComponentRole.RIM,
                ),
            )
        }

        // Dished 3D spoke cones alternating from ±HUB_FLANGE_Z out to rim plane z = 0
        for (i in 0 until SPOKES_PER_WHEEL) {
            val angle = TWO_PI * i / SPOKES_PER_WHEEL
            val flangeZ = if (i % 2 == 0) HUB_FLANGE_Z else -HUB_FLANGE_Z
            out.add(
                Segment3D(
                    start = Vec3(centerX, 0f, flangeZ),
                    end = Vec3(centerX + cos(angle) * rimRadius, sin(angle) * rimRadius, 0f),
                    baseThickness = 0.42f,
                    role = Bike3DComponentRole.SPOKE,
                ),
            )
        }

        // Hub axle barrel across both flanges
        out.add(
            Segment3D(
                start = Vec3(centerX, 0f, -HUB_FLANGE_Z * 1.35f),
                end = Vec3(centerX, 0f, HUB_FLANGE_Z * 1.35f),
                baseThickness = 1.25f,
                role = Bike3DComponentRole.RIM,
            ),
        )
    }

    private fun addFrameAndFork(
        out: MutableList<Segment3D>,
        rearX: Float,
        frontX: Float,
        bbX: Float,
        bbY: Float,
        seatCluster: Vec3,
        headTop: Vec3,
        headBottom: Vec3,
        g: BikeProfileGeometry,
    ) {
        val bbCenter = Vec3(bbX, bbY, 0f)
        val sideSigns = floatArrayOf(-1f, 1f)

        // Rear dropouts + dual chainstays & seatstays converging from ±0.16 to ±0.07
        for (sign in sideSigns) {
            val dropout = Vec3(rearX, 0f, sign * REAR_DROPOUT_Z)
            val bbSide = Vec3(bbX, bbY, sign * BB_STAY_Z)
            val seatStayTop = Vec3(seatCluster.x, seatCluster.y - 0.08f, sign * BB_STAY_Z)
            out.add(Segment3D(dropout, bbSide, baseThickness = 1.20f, role = Bike3DComponentRole.FRAME))
            out.add(Segment3D(dropout, seatStayTop, baseThickness = 0.95f, role = Bike3DComponentRole.FRAME))
        }
        // Rear stay bridge + BB shell barrel
        out.add(
            Segment3D(
                start = Vec3(bbX, bbY, -0.095f),
                end = Vec3(bbX, bbY, 0.095f),
                baseThickness = 1.65f,
                role = Bike3DComponentRole.FRAME,
            ),
        )

        // Main frame triangle + head tube
        out.add(Segment3D(bbCenter, seatCluster, baseThickness = 1.55f, role = Bike3DComponentRole.FRAME))
        out.add(Segment3D(bbCenter, headBottom, baseThickness = 1.85f, role = Bike3DComponentRole.FRAME))
        out.add(Segment3D(seatCluster, headTop, baseThickness = 1.45f, role = Bike3DComponentRole.FRAME))
        out.add(Segment3D(headBottom, headTop, baseThickness = 1.75f, role = Bike3DComponentRole.FRAME))

        // Dual fork blades (z = ±0.13) + MTB suspension crown/stanchions
        val crownLeft = Vec3(headBottom.x + 0.04f, headBottom.y - 0.06f, -FORK_BLADE_Z)
        val crownRight = Vec3(headBottom.x + 0.04f, headBottom.y - 0.06f, FORK_BLADE_Z)
        out.add(Segment3D(crownLeft, crownRight, baseThickness = 1.55f, role = Bike3DComponentRole.FRAME))

        val midForkT = 0.44f
        for (sign in sideSigns) {
            val crown = Vec3(headBottom.x + 0.04f, headBottom.y - 0.06f, sign * FORK_BLADE_Z)
            val frontDropout = Vec3(frontX, 0f, sign * FORK_BLADE_Z)
            if (g.hasSuspensionFork > 0.35f) {
                val stanchionEnd = lerpVec3(crown, frontDropout, midForkT)
                // Upper telescoping stanchion + thicker lower slider
                out.add(Segment3D(crown, stanchionEnd, baseThickness = 1.25f, role = Bike3DComponentRole.CONTACT_POINTS))
                out.add(Segment3D(stanchionEnd, frontDropout, baseThickness = 1.70f, role = Bike3DComponentRole.FRAME))
            } else {
                out.add(Segment3D(crown, frontDropout, baseThickness = 1.30f, role = Bike3DComponentRole.FRAME))
            }
        }
        if (g.hasSuspensionFork > 0.35f) {
            val archLeft = lerpVec3(crownLeft, Vec3(frontX, 0f, -FORK_BLADE_Z), midForkT)
            val archRight = lerpVec3(crownRight, Vec3(frontX, 0f, FORK_BLADE_Z), midForkT)
            out.add(Segment3D(archLeft, archRight, baseThickness = 1.35f, role = Bike3DComponentRole.FRAME))
        }

        // City commuter rear rack silhouette
        if (g.hasRearRack > 0.35f) {
            val rackY = WHEEL_RADIUS + 0.22f
            val rackFrontX = seatCluster.x - 0.10f
            val rackBackX = rearX - 0.52f
            val rackZ = 0.18f
            for (sign in sideSigns) {
                val rFront = Vec3(rackFrontX, rackY, sign * rackZ)
                val rBack = Vec3(rackBackX, rackY, sign * rackZ)
                val rDrop = Vec3(rearX, 0.04f, sign * REAR_DROPOUT_Z)
                out.add(Segment3D(rFront, rBack, baseThickness = 0.85f, role = Bike3DComponentRole.FRAME))
                out.add(Segment3D(rBack, rDrop, baseThickness = 0.78f, role = Bike3DComponentRole.FRAME))
                out.add(
                    Segment3D(
                        start = rFront,
                        end = Vec3(seatCluster.x, seatCluster.y - 0.12f, sign * BB_STAY_Z),
                        baseThickness = 0.75f,
                        role = Bike3DComponentRole.FRAME,
                    ),
                )
            }
            out.add(
                Segment3D(
                    start = Vec3(rackBackX, rackY, -rackZ),
                    end = Vec3(rackBackX, rackY, rackZ),
                    baseThickness = 0.85f,
                    role = Bike3DComponentRole.FRAME,
                ),
            )
            out.add(
                Segment3D(
                    start = Vec3(rackFrontX, rackY, -rackZ),
                    end = Vec3(rackFrontX, rackY, rackZ),
                    baseThickness = 0.85f,
                    role = Bike3DComponentRole.FRAME,
                ),
            )
        }
    }

    private fun addDrivetrain(
        out: MutableList<Segment3D>,
        rearX: Float,
        bbX: Float,
        bbY: Float,
        chainringR: Float,
        cassetteR: Float,
    ) {
        addVerticalRing(
            out = out,
            centerX = bbX,
            centerY = bbY,
            z = DRIVETRAIN_Z,
            radius = chainringR,
            segments = DRIVETRAIN_RING_SEGMENTS,
            thickness = 1.15f,
            role = Bike3DComponentRole.CHAIN_DRIVETRAIN,
        )
        addVerticalRing(
            out = out,
            centerX = rearX,
            centerY = 0f,
            z = DRIVETRAIN_Z,
            radius = cassetteR,
            segments = 10,
            thickness = 1.05f,
            role = Bike3DComponentRole.CHAIN_DRIVETRAIN,
        )

        // Exact external tangent spans between front chainring and rear cassette
        val dx = bbX - rearX
        val dy = bbY - 0f
        val dist = sqrt(dx * dx + dy * dy).coerceAtLeast(0.1f)
        val baseAngle = atan2(dy, dx)
        val cosAlpha = ((cassetteR - chainringR) / dist).coerceIn(-0.98f, 0.98f)
        val alpha = acos(cosAlpha)

        val upperNormalAngle = baseAngle + alpha
        val lowerNormalAngle = baseAngle - alpha

        val rearTop = Vec3(rearX + cos(upperNormalAngle) * cassetteR, sin(upperNormalAngle) * cassetteR, DRIVETRAIN_Z)
        val frontTop = Vec3(bbX + cos(upperNormalAngle) * chainringR, bbY + sin(upperNormalAngle) * chainringR, DRIVETRAIN_Z)

        val rearBottom = Vec3(rearX + cos(lowerNormalAngle) * cassetteR, sin(lowerNormalAngle) * cassetteR, DRIVETRAIN_Z)
        val frontBottom = Vec3(bbX + cos(lowerNormalAngle) * chainringR, bbY + sin(lowerNormalAngle) * chainringR, DRIVETRAIN_Z)

        out.add(Segment3D(rearTop, frontTop, baseThickness = 0.92f, role = Bike3DComponentRole.CHAIN_DRIVETRAIN))
        out.add(Segment3D(rearBottom, frontBottom, baseThickness = 0.88f, role = Bike3DComponentRole.CHAIN_DRIVETRAIN))

        // Rear derailleur cage drop
        val cageBottom = Vec3(rearX + 0.08f, -cassetteR - 0.16f, DRIVETRAIN_Z + 0.02f)
        out.add(Segment3D(Vec3(rearX, -0.04f, DRIVETRAIN_Z + 0.02f), cageBottom, baseThickness = 0.85f, role = Bike3DComponentRole.CHAIN_DRIVETRAIN))
    }

    private fun addDiscBrakes(
        out: MutableList<Segment3D>,
        rearX: Float,
        frontX: Float,
        headBottom: Vec3,
    ) {
        val rotorRadius = 0.25f
        addVerticalRing(
            out = out,
            centerX = rearX,
            centerY = 0f,
            z = BRAKE_ROTOR_Z,
            radius = rotorRadius,
            segments = ROTOR_RING_SEGMENTS,
            thickness = 0.95f,
            role = Bike3DComponentRole.BRAKE_CALIPERS_ROTORS,
        )
        addVerticalRing(
            out = out,
            centerX = frontX,
            centerY = 0f,
            z = BRAKE_ROTOR_Z,
            radius = rotorRadius,
            segments = ROTOR_RING_SEGMENTS,
            thickness = 0.95f,
            role = Bike3DComponentRole.BRAKE_CALIPERS_ROTORS,
        )

        // Rear stay caliper block + front fork-mount caliper block on non-drive side
        val caliperZ = BRAKE_ROTOR_Z - 0.015f
        out.add(
            Segment3D(
                start = Vec3(rearX + 0.10f, 0.22f, caliperZ),
                end = Vec3(rearX + 0.26f, 0.14f, caliperZ),
                baseThickness = 1.65f,
                role = Bike3DComponentRole.BRAKE_CALIPERS_ROTORS,
            ),
        )
        val forkDirX = headBottom.x - frontX
        val forkDirY = headBottom.y
        val forkLen = sqrt(forkDirX * forkDirX + forkDirY * forkDirY).coerceAtLeast(0.1f)
        val ux = forkDirX / forkLen
        val uy = forkDirY / forkLen
        out.add(
            Segment3D(
                start = Vec3(frontX + ux * 0.18f, uy * 0.18f, caliperZ),
                end = Vec3(frontX + ux * 0.34f, uy * 0.34f, caliperZ),
                baseThickness = 1.65f,
                role = Bike3DComponentRole.BRAKE_CALIPERS_ROTORS,
            ),
        )
    }

    private fun addContactPoints(
        out: MutableList<Segment3D>,
        bbX: Float,
        bbY: Float,
        seatCluster: Vec3,
        headTop: Vec3,
        g: BikeProfileGeometry,
    ) {
        // Seatpost + 3D contoured saddle
        val seatPostTop = Vec3(seatCluster.x - 0.09f, seatCluster.y + 0.36f, 0f)
        out.add(Segment3D(seatCluster, seatPostTop, baseThickness = 1.15f, role = Bike3DComponentRole.CONTACT_POINTS))
        val saddleNose = Vec3(seatPostTop.x + 0.30f, seatPostTop.y + 0.03f, 0f)
        val saddleRearLeft = Vec3(seatPostTop.x - 0.26f, seatPostTop.y + 0.05f, -0.14f)
        val saddleRearRight = Vec3(seatPostTop.x - 0.26f, seatPostTop.y + 0.05f, 0.14f)
        out.add(Segment3D(saddleNose, saddleRearLeft, baseThickness = 1.35f, role = Bike3DComponentRole.CONTACT_POINTS))
        out.add(Segment3D(saddleNose, saddleRearRight, baseThickness = 1.35f, role = Bike3DComponentRole.CONTACT_POINTS))
        out.add(Segment3D(saddleRearLeft, saddleRearRight, baseThickness = 1.45f, role = Bike3DComponentRole.CONTACT_POINTS))

        // Stem + profile-specific 3D handlebars
        val stemTop = Vec3(headTop.x + 0.02f, headTop.y + 0.16f + g.barRise * 0.45f, 0f)
        val barCenter = Vec3(stemTop.x + 0.22f - g.barSweepBack * 0.25f, stemTop.y + 0.06f + g.barRise * 0.55f, 0f)
        out.add(Segment3D(headTop, stemTop, baseThickness = 1.20f, role = Bike3DComponentRole.CONTACT_POINTS))
        out.add(Segment3D(stemTop, barCenter, baseThickness = 1.25f, role = Bike3DComponentRole.CONTACT_POINTS))

        val sideSigns = floatArrayOf(-1f, 1f)
        val topHalfWidth = g.barHalfWidth * (1f - g.barFlareRatio * 0.18f)
        for (sign in sideSigns) {
            val shoulder = Vec3(
                x = barCenter.x - g.barSweepBack * 0.25f,
                y = barCenter.y + g.barRise * 0.18f,
                z = sign * topHalfWidth,
            )
            out.add(Segment3D(barCenter, shoulder, baseThickness = 1.20f, role = Bike3DComponentRole.CONTACT_POINTS))

            if (g.barDropStyle >= 0.35f) {
                // Aero Road or 16-deg Flared Gravel Drop Bar
                val dropScale = g.barDropStyle
                val flareZ = sign * g.barHalfWidth * (1f + g.barFlareRatio * 0.16f)
                val hood = Vec3(shoulder.x + 0.22f * dropScale, shoulder.y - 0.02f, sign * topHalfWidth)
                val curveMid = Vec3(hood.x + 0.08f * dropScale, hood.y - 0.18f * dropScale, (sign * topHalfWidth + flareZ) * 0.5f)
                val dropEnd = Vec3(shoulder.x - 0.06f * dropScale, hood.y - 0.31f * dropScale, flareZ)
                out.add(Segment3D(shoulder, hood, baseThickness = 1.15f, role = Bike3DComponentRole.CONTACT_POINTS))
                out.add(Segment3D(hood, curveMid, baseThickness = 1.10f, role = Bike3DComponentRole.CONTACT_POINTS))
                out.add(Segment3D(curveMid, dropEnd, baseThickness = 1.10f, role = Bike3DComponentRole.CONTACT_POINTS))
            } else {
                // City swept-back riser or wide MTB trail flat bar grip
                val gripEnd = Vec3(
                    x = shoulder.x - g.barSweepBack,
                    y = shoulder.y + g.barRise * 0.22f,
                    z = sign * g.barHalfWidth,
                )
                out.add(Segment3D(shoulder, gripEnd, baseThickness = 1.35f, role = Bike3DComponentRole.CONTACT_POINTS))
            }
        }

        // Opposed 180-degree crank arms (z = ±0.19) + 3D pedal platforms (z = ±0.27)
        val crankLen = 0.44f
        val crankAngle = -0.58f
        val dx = cos(crankAngle) * crankLen
        val dy = sin(crankAngle) * crankLen

        val driveCrankRoot = Vec3(bbX, bbY, CRANK_ARM_Z)
        val driveCrankTip = Vec3(bbX + dx, bbY + dy, CRANK_ARM_Z)
        val drivePedalOuter = Vec3(driveCrankTip.x, driveCrankTip.y, PEDAL_OUTER_Z)
        out.add(Segment3D(driveCrankRoot, driveCrankTip, baseThickness = 1.25f, role = Bike3DComponentRole.CONTACT_POINTS))
        out.add(Segment3D(driveCrankTip, drivePedalOuter, baseThickness = 1.10f, role = Bike3DComponentRole.CONTACT_POINTS))
        out.add(
            Segment3D(
                start = Vec3(driveCrankTip.x - 0.09f, driveCrankTip.y, (CRANK_ARM_Z + PEDAL_OUTER_Z) * 0.5f),
                end = Vec3(driveCrankTip.x + 0.09f, driveCrankTip.y, (CRANK_ARM_Z + PEDAL_OUTER_Z) * 0.5f),
                baseThickness = 1.25f,
                role = Bike3DComponentRole.CONTACT_POINTS,
            ),
        )

        val nonDriveCrankRoot = Vec3(bbX, bbY, -CRANK_ARM_Z)
        val nonDriveCrankTip = Vec3(bbX - dx, bbY - dy, -CRANK_ARM_Z)
        val nonDrivePedalOuter = Vec3(nonDriveCrankTip.x, nonDriveCrankTip.y, -PEDAL_OUTER_Z)
        out.add(Segment3D(nonDriveCrankRoot, nonDriveCrankTip, baseThickness = 1.25f, role = Bike3DComponentRole.CONTACT_POINTS))
        out.add(Segment3D(nonDriveCrankTip, nonDrivePedalOuter, baseThickness = 1.10f, role = Bike3DComponentRole.CONTACT_POINTS))
        out.add(
            Segment3D(
                start = Vec3(nonDriveCrankTip.x - 0.09f, nonDriveCrankTip.y, -(CRANK_ARM_Z + PEDAL_OUTER_Z) * 0.5f),
                end = Vec3(nonDriveCrankTip.x + 0.09f, nonDriveCrankTip.y, -(CRANK_ARM_Z + PEDAL_OUTER_Z) * 0.5f),
                baseThickness = 1.25f,
                role = Bike3DComponentRole.CONTACT_POINTS,
            ),
        )
    }

    private fun addVerticalRing(
        out: MutableList<Segment3D>,
        centerX: Float,
        centerY: Float,
        z: Float,
        radius: Float,
        segments: Int,
        thickness: Float,
        role: Bike3DComponentRole,
    ) {
        for (i in 0 until segments) {
            val a0 = TWO_PI * i / segments
            val a1 = TWO_PI * (i + 1) / segments
            out.add(
                Segment3D(
                    start = Vec3(centerX + cos(a0) * radius, centerY + sin(a0) * radius, z),
                    end = Vec3(centerX + cos(a1) * radius, centerY + sin(a1) * radius, z),
                    baseThickness = thickness,
                    role = role,
                ),
            )
        }
    }

    private fun geometryFor(profile: BikeValhallaProfile): BikeProfileGeometry = when (profile) {
        BikeValhallaProfile.ROAD -> BikeProfileGeometry(
            wheelbase = 2.92f,
            bbXRatio = 0.42f,
            bbY = -0.18f,
            seatClusterX = -0.34f,
            seatClusterY = 1.28f,
            headTopX = 1.18f,
            headTopY = 1.32f,
            headBottomX = 1.30f,
            headBottomY = 0.94f,
            tireThickness = 1.00f,
            rimDepth = 0.16f,
            barHalfWidth = 0.42f,
            barDropStyle = 1.0f,
            barFlareRatio = 0.0f,
            barRise = 0.0f,
            barSweepBack = 0.0f,
            hasSuspensionFork = 0.0f,
            hasRearRack = 0.0f,
            chainringRadius = 0.36f,
            cassetteRadius = 0.18f,
        )

        BikeValhallaProfile.LIGHT_GRAVEL -> BikeProfileGeometry(
            wheelbase = 3.08f,
            bbXRatio = 0.43f,
            bbY = -0.17f,
            seatClusterX = -0.36f,
            seatClusterY = 1.16f,
            headTopX = 1.20f,
            headTopY = 1.34f,
            headBottomX = 1.34f,
            headBottomY = 0.94f,
            tireThickness = 1.38f,
            rimDepth = 0.10f,
            barHalfWidth = 0.48f,
            barDropStyle = 1.0f,
            barFlareRatio = 1.0f,
            barRise = 0.04f,
            barSweepBack = 0.02f,
            hasSuspensionFork = 0.0f,
            hasRearRack = 0.0f,
            chainringRadius = 0.32f,
            cassetteRadius = 0.22f,
        )

        BikeValhallaProfile.CITY -> BikeProfileGeometry(
            wheelbase = 3.16f,
            bbXRatio = 0.44f,
            bbY = -0.16f,
            seatClusterX = -0.38f,
            seatClusterY = 1.10f,
            headTopX = 1.12f,
            headTopY = 1.46f,
            headBottomX = 1.26f,
            headBottomY = 1.00f,
            tireThickness = 1.24f,
            rimDepth = 0.09f,
            barHalfWidth = 0.50f,
            barDropStyle = 0.0f,
            barFlareRatio = 0.0f,
            barRise = 0.24f,
            barSweepBack = 0.30f,
            hasSuspensionFork = 0.0f,
            hasRearRack = 1.0f,
            chainringRadius = 0.31f,
            cassetteRadius = 0.20f,
        )

        BikeValhallaProfile.MTB -> BikeProfileGeometry(
            wheelbase = 3.36f,
            bbXRatio = 0.41f,
            bbY = -0.14f,
            seatClusterX = -0.34f,
            seatClusterY = 1.04f,
            headTopX = 1.24f,
            headTopY = 1.42f,
            headBottomX = 1.42f,
            headBottomY = 1.04f,
            tireThickness = 1.85f,
            rimDepth = 0.08f,
            barHalfWidth = 0.58f,
            barDropStyle = 0.0f,
            barFlareRatio = 0.0f,
            barRise = 0.12f,
            barSweepBack = 0.10f,
            hasSuspensionFork = 1.0f,
            hasRearRack = 0.0f,
            chainringRadius = 0.27f,
            cassetteRadius = 0.26f,
        )
    }

    private fun lerpGeometry(
        a: BikeProfileGeometry,
        b: BikeProfileGeometry,
        t: Float,
    ): BikeProfileGeometry = BikeProfileGeometry(
        wheelbase = lerp(a.wheelbase, b.wheelbase, t),
        bbXRatio = lerp(a.bbXRatio, b.bbXRatio, t),
        bbY = lerp(a.bbY, b.bbY, t),
        seatClusterX = lerp(a.seatClusterX, b.seatClusterX, t),
        seatClusterY = lerp(a.seatClusterY, b.seatClusterY, t),
        headTopX = lerp(a.headTopX, b.headTopX, t),
        headTopY = lerp(a.headTopY, b.headTopY, t),
        headBottomX = lerp(a.headBottomX, b.headBottomX, t),
        headBottomY = lerp(a.headBottomY, b.headBottomY, t),
        tireThickness = lerp(a.tireThickness, b.tireThickness, t),
        rimDepth = lerp(a.rimDepth, b.rimDepth, t),
        barHalfWidth = lerp(a.barHalfWidth, b.barHalfWidth, t),
        barDropStyle = lerp(a.barDropStyle, b.barDropStyle, t),
        barFlareRatio = lerp(a.barFlareRatio, b.barFlareRatio, t),
        barRise = lerp(a.barRise, b.barRise, t),
        barSweepBack = lerp(a.barSweepBack, b.barSweepBack, t),
        hasSuspensionFork = lerp(a.hasSuspensionFork, b.hasSuspensionFork, t),
        hasRearRack = lerp(a.hasRearRack, b.hasRearRack, t),
        chainringRadius = lerp(a.chainringRadius, b.chainringRadius, t),
        cassetteRadius = lerp(a.cassetteRadius, b.cassetteRadius, t),
    )

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun lerpVec3(a: Vec3, b: Vec3, t: Float): Vec3 = Vec3(
        x = lerp(a.x, b.x, t),
        y = lerp(a.y, b.y, t),
        z = lerp(a.z, b.z, t),
    )
}
