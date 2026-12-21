import Foundation
import SwiftUI
import TraVerseDesignSystem
#if canImport(UIKit)
import UIKit
#endif

public enum Bike3DComponentRole: String, CaseIterable, Equatable, Hashable, Sendable {
    case groundShadow
    case frame
    case tire
    case rim
    case spoke
    case contactPoints
    case chainDrivetrain
    case brakeCalipersRotors
}

public enum BikeWearSeverity: String, CaseIterable, Equatable, Hashable, Sendable {
    case ok
    case dueSoon
    case overdue
}

public enum Bike3DCameraPreset: String, CaseIterable, Equatable, Hashable, Sendable {
    case threeQuarter
    case side
    case front
    case driveSide

    public var yawRadians: Float {
        switch self {
        case .threeQuarter: return -0.52
        case .side: return 0.0
        case .front: return -(Float.pi / 2.0)
        case .driveSide: return 0.36
        }
    }

    public var pitchRadians: Float {
        switch self {
        case .threeQuarter: return 0.20
        case .side: return 0.08
        case .front: return 0.16
        case .driveSide: return 0.18
        }
    }

    public var shortLabelRu: String {
        switch self {
        case .threeQuarter: return "3/4"
        case .side: return "Бок"
        case .front: return "Спереди"
        case .driveSide: return "Трансмиссия"
        }
    }

    public var nextPreset: Bike3DCameraPreset {
        switch self {
        case .threeQuarter: return .side
        case .side: return .front
        case .front: return .driveSide
        case .driveSide: return .threeQuarter
        }
    }
}

public struct Projected3DSegment: Equatable, Sendable {
    public let startX: Float
    public let startY: Float
    public let endX: Float
    public let endY: Float
    public let depthZ: Float
    public let thicknessFactor: Float
    public let normalLightFactor: Float
    public let role: Bike3DComponentRole
}

public struct Bike3DShowcaseState: Equatable, Sendable {
    public var preset: Bike3DCameraPreset
    public var yawRadians: Float
    public var pitchRadians: Float
    public var showPresetLabel: Bool

    public init(
        preset: Bike3DCameraPreset = .threeQuarter,
        yawRadians: Float? = nil,
        pitchRadians: Float? = nil,
        showPresetLabel: Bool = false
    ) {
        self.preset = preset
        self.yawRadians = yawRadians ?? preset.yawRadians
        self.pitchRadians = pitchRadians ?? preset.pitchRadians
        self.showPresetLabel = showPresetLabel
    }

    public var pillLabel: String {
        showPresetLabel ? "3D · \(preset.shortLabelRu)" : "3D · 360°"
    }
}

public enum Bike3DShowcaseLogic {
    public static func cyclePreset(_ state: Bike3DShowcaseState) -> Bike3DShowcaseState {
        let next = state.preset.nextPreset
        return Bike3DShowcaseState(
            preset: next,
            yawRadians: next.yawRadians,
            pitchRadians: next.pitchRadians,
            showPresetLabel: true
        )
    }

    public static func applyHorizontalDrag(
        _ state: Bike3DShowcaseState,
        dragDeltaPt: Float,
        slotWidthPt: Float
    ) -> Bike3DShowcaseState {
        let safeWidth = max(slotWidthPt, 1.0)
        let deltaYaw = (dragDeltaPt / safeWidth) * ProceduralBike3DModel.twoPi
        return Bike3DShowcaseState(
            preset: state.preset,
            yawRadians: ProceduralBike3DModel.normalizeYawRadians(state.yawRadians + deltaYaw),
            pitchRadians: state.pitchRadians,
            showPresetLabel: false
        )
    }

    public static func shortestAngularDelta(from fromRadians: Float, to toRadians: Float) -> Float {
        let twoPi = ProceduralBike3DModel.twoPi
        let raw = ((toRadians - fromRadians).truncatingRemainder(dividingBy: twoPi) + twoPi)
            .truncatingRemainder(dividingBy: twoPi)
        return raw > Float.pi ? raw - twoPi : raw
    }

    public static func shouldAnimateTransition(reduceMotion: Bool) -> Bool {
        !reduceMotion
    }

    public static func resolveInertiaDeltaYaw(velocityRadPerSec: Float, reduceMotion: Bool) -> Float {
        guard !reduceMotion, velocityRadPerSec.isFinite else { return 0.0 }
        let clamped = min(max(velocityRadPerSec, -4.5), 4.5)
        return abs(clamped) < 0.25 ? 0.0 : clamped * 0.22
    }

    public static func wearStatusLabelRu(_ severity: BikeWearSeverity) -> String {
        switch severity {
        case .ok: return "норма"
        case .dueSoon: return "скоро ТО"
        case .overdue: return "требуется замена"
        }
    }

    public static func wearSeverityRGBA(
        _ severity: BikeWearSeverity,
        rawColors: TvColorRGBATokens
    ) -> TvColorRGBA {
        switch severity {
        case .ok: return rawColors.wearOk
        case .dueSoon: return rawColors.wearSoon
        case .overdue: return rawColors.wearOverdue
        }
    }

    public static func wearRGBAForFraction(
        _ wearFraction: Float,
        rawColors: TvColorRGBATokens
    ) -> TvColorRGBA {
        wearSeverityRGBA(ProceduralBike3DModel.wearSeverity(wearFraction), rawColors: rawColors)
    }

    public static func wearSeverityColor(
        _ severity: BikeWearSeverity,
        colors: TvColorTokens
    ) -> Color {
        switch severity {
        case .ok: return colors.wearOk
        case .dueSoon: return colors.wearSoon
        case .overdue: return colors.wearOverdue
        }
    }

    public static func wearSeverityTintColor(
        _ severity: BikeWearSeverity,
        colors: TvColorTokens
    ) -> Color {
        switch severity {
        case .ok: return colors.wearOkTint
        case .dueSoon: return colors.wearSoonTint
        case .overdue: return colors.wearOverdueTint
        }
    }

    public static func hitTestWearComponent(
        tapPoint: CGPoint,
        canvasSize: CGSize,
        profile: BikeValhallaProfile,
        yawRadians: Float,
        pitchRadians: Float
    ) -> Bike3DComponentRole? {
        let w = canvasSize.width
        let h = canvasSize.height
        guard w > 1.0, h > 1.0 else { return nil }
        let drawW = w * 0.86
        let drawH = h * 0.68
        let scale = min(drawW / 1.92, drawH / 1.18)
        let centerX = w * 0.50
        let centerY = h * 0.54
        let hitThreshold: CGFloat = max(28.0, min(w, h) * 0.14)

        let segments = ProceduralBike3DModel.projectRig(
            profile: profile,
            yawRadians: yawRadians,
            pitchRadians: pitchRadians
        )
        var bestRole: Bike3DComponentRole?
        var bestDist = hitThreshold

        for seg in segments where seg.role == .chainDrivetrain || seg.role == .brakeCalipersRotors {
            let a = CGPoint(x: centerX + CGFloat(seg.startX) * scale, y: centerY + CGFloat(seg.startY) * scale)
            let b = CGPoint(x: centerX + CGFloat(seg.endX) * scale, y: centerY + CGFloat(seg.endY) * scale)
            let dist = pointToSegmentDistance(point: tapPoint, a: a, b: b)
            if dist < bestDist {
                bestDist = dist
                bestRole = seg.role
            }
        }
        return bestRole
    }

    private static func pointToSegmentDistance(point: CGPoint, a: CGPoint, b: CGPoint) -> CGFloat {
        let dx = b.x - a.x
        let dy = b.y - a.y
        let lenSq = dx * dx + dy * dy
        guard lenSq > 1e-6 else {
            return hypot(point.x - a.x, point.y - a.y)
        }
        let t = min(max(((point.x - a.x) * dx + (point.y - a.y) * dy) / lenSq, 0.0), 1.0)
        let projX = a.x + t * dx
        let projY = a.y + t * dy
        return hypot(point.x - projX, point.y - projY)
    }

    public static func wearColorForFraction(
        _ wearFraction: Float,
        colors: TvColorTokens
    ) -> Color {
        wearSeverityColor(ProceduralBike3DModel.wearSeverity(wearFraction), colors: colors)
    }

    public static func roleBaseColor(
        _ role: Bike3DComponentRole,
        colors: TvColorTokens,
        chainWearFraction: Float,
        padsWearFraction: Float
    ) -> Color {
        switch role {
        case .groundShadow: return colors.borderAtlasSubtle
        case .frame: return colors.inkPrimary
        case .tire: return colors.inkPrimary
        case .rim: return colors.inkSecondary
        case .spoke: return colors.inkMuted
        case .contactPoints: return colors.inkSecondary
        case .chainDrivetrain: return wearColorForFraction(chainWearFraction, colors: colors)
        case .brakeCalipersRotors: return wearColorForFraction(padsWearFraction, colors: colors)
        }
    }
}

private struct BikeVec3 {
    let x: Float
    let y: Float
    let z: Float
}

private struct BikeSegment3D {
    let start: BikeVec3
    let end: BikeVec3
    let baseThickness: Float
    let role: Bike3DComponentRole
}

private struct BikeProfileGeometry3D {
    let wheelbase: Float
    let bbXRatio: Float
    let bbY: Float
    let seatClusterX: Float
    let seatClusterY: Float
    let headTopX: Float
    let headTopY: Float
    let headBottomX: Float
    let headBottomY: Float
    let tireThickness: Float
    let rimDepth: Float
    let barHalfWidth: Float
    let barDropStyle: Float
    let barFlareRatio: Float
    let barRise: Float
    let barSweepBack: Float
    let hasSuspensionFork: Float
    let hasRearRack: Float
    let chainringRadius: Float
    let cassetteRadius: Float
}

// INVARIANT: 1:1 mirror of packages/domain-core/.../garage/ProceduralBike3DModel.kt for SwiftPM TraVerseAppUI.
public enum ProceduralBike3DModel {
    public static let wheelRadius: Float = 1.0
    public static let defaultPitchRadians: Float = 0.20
    public static let twoPi: Float = Float.pi * 2.0

    // INVARIANT: TraVerse 2.0 §2.2 & §5.5 wear remaining bands: > 40% ok (< 0.60 worn), 16–40% dueSoon (0.60..<0.85), <= 15% overdue (>= 0.85).
    public static let wearDueSoonThreshold: Float = 0.60
    public static let wearOverdueThreshold: Float = 0.85

    private static let cameraDistance: Float = 7.6
    private static let focalLength: Float = 2.45
    private static let minPitchRadians: Float = -1.20
    private static let maxPitchRadians: Float = 1.20
    private static let verticalCenterOffset: Float = 0.34

    private static let rearDropoutZ: Float = 0.16
    private static let bbStayZ: Float = 0.07
    private static let forkBladeZ: Float = 0.13
    private static let crankArmZ: Float = 0.19
    private static let pedalOuterZ: Float = 0.27
    private static let hubFlangeZ: Float = 0.09
    private static let drivetrainZ: Float = 0.11
    private static let brakeRotorZ: Float = -0.10

    private static let wheelRingSegments: Int = 24
    private static let spokesPerWheel: Int = 12
    private static let drivetrainRingSegments: Int = 12
    private static let rotorRingSegments: Int = 10
    private static let shadowRingSegments: Int = 12

    private static let lightX: Float = -0.348
    private static let lightY: Float = 0.783
    private static let lightZ: Float = 0.515

    public static func wearSeverity(_ wearFraction: Float) -> BikeWearSeverity {
        if wearFraction.isNaN || wearFraction < wearDueSoonThreshold {
            return .ok
        }
        return wearFraction < wearOverdueThreshold ? .dueSoon : .overdue
    }

    public static func normalizeYawRadians(_ yawRadians: Float) -> Float {
        guard yawRadians.isFinite else { return 0.0 }
        let wrapped = yawRadians.truncatingRemainder(dividingBy: twoPi)
        let positive = wrapped < 0.0 ? wrapped + twoPi : wrapped
        return positive >= twoPi ? 0.0 : positive
    }

    public static func projectPreset(
        profile: BikeValhallaProfile,
        preset: Bike3DCameraPreset
    ) -> [Projected3DSegment] {
        projectRig(profile: profile, yawRadians: preset.yawRadians, pitchRadians: preset.pitchRadians)
    }

    public static func projectRig(
        profile: BikeValhallaProfile,
        yawRadians: Float,
        pitchRadians: Float = defaultPitchRadians
    ) -> [Projected3DSegment] {
        projectGeometry(geometryFor(profile), yawRadians: yawRadians, pitchRadians: pitchRadians)
    }

    public static func projectMorphedRig(
        from: BikeValhallaProfile,
        to: BikeValhallaProfile,
        progress: Float,
        yawRadians: Float,
        pitchRadians: Float = defaultPitchRadians
    ) -> [Projected3DSegment] {
        let t: Float = progress.isFinite ? min(max(progress, 0.0), 1.0) : 0.0
        let geometry = lerpGeometry(geometryFor(from), geometryFor(to), t: t)
        return projectGeometry(geometry, yawRadians: yawRadians, pitchRadians: pitchRadians)
    }

    private static func projectGeometry(
        _ g: BikeProfileGeometry3D,
        yawRadians: Float,
        pitchRadians: Float
    ) -> [Projected3DSegment] {
        let safeYaw = normalizeYawRadians(yawRadians)
        let safePitch: Float = pitchRadians.isFinite
            ? min(max(pitchRadians, minPitchRadians), maxPitchRadians)
            : defaultPitchRadians

        let rawSegments = buildRigSegments(g)
        let cosY = cosf(safeYaw)
        let sinY = sinf(safeYaw)
        let cosP = cosf(safePitch)
        let sinP = sinf(safePitch)
        let basePerspectiveScale = focalLength / cameraDistance

        var projected: [Projected3DSegment] = []
        projected.reserveCapacity(rawSegments.count)

        for segment in rawSegments {
            let aCam = rotateToCamera(segment.start, cosY: cosY, sinY: sinY, cosP: cosP, sinP: sinP)
            let bCam = rotateToCamera(segment.end, cosY: cosY, sinY: sinY, cosP: cosP, sinP: sinP)

            let denomA = max(cameraDistance - aCam.z, 1.0)
            let denomB = max(cameraDistance - bCam.z, 1.0)
            let scaleA = focalLength / denomA
            let scaleB = focalLength / denomB

            let midZ = (aCam.z + bCam.z) * 0.5
            let midScale = focalLength / max(cameraDistance - midZ, 1.0)
            let perspectiveFactor = min(max(midScale / basePerspectiveScale, 0.45), 1.85)
            let lightFactor = computeCylinderLightFactor(aCam: aCam, bCam: bCam, role: segment.role)

            projected.append(
                Projected3DSegment(
                    startX: aCam.x * scaleA,
                    startY: -aCam.y * scaleA,
                    endX: bCam.x * scaleB,
                    endY: -bCam.y * scaleB,
                    depthZ: midZ,
                    thicknessFactor: max(segment.baseThickness * perspectiveFactor, 0.25),
                    normalLightFactor: lightFactor,
                    role: segment.role
                )
            )
        }

        projected.sort { a, b in
            let aGround = a.role == .groundShadow
            let bGround = b.role == .groundShadow
            if aGround != bGround {
                return aGround
            }
            return a.depthZ < b.depthZ
        }
        return projected
    }

    private static func rotateToCamera(
        _ p: BikeVec3,
        cosY: Float,
        sinY: Float,
        cosP: Float,
        sinP: Float
    ) -> BikeVec3 {
        let centeredY = p.y - verticalCenterOffset
        let x1 = p.x * cosY + p.z * sinY
        let z1 = -p.x * sinY + p.z * cosY
        let y2 = centeredY * cosP - z1 * sinP
        let z2 = centeredY * sinP + z1 * cosP
        return BikeVec3(x: x1, y: y2, z: z2)
    }

    private static func computeCylinderLightFactor(
        aCam: BikeVec3,
        bCam: BikeVec3,
        role: Bike3DComponentRole
    ) -> Float {
        if role == .groundShadow { return 0.15 }
        let dx = bCam.x - aCam.x
        let dy = bCam.y - aCam.y
        let dz = bCam.z - aCam.z
        let len = sqrtf(dx * dx + dy * dy + dz * dz)
        if len < 1e-4 { return 0.65 }

        let tx = dx / len
        let ty = dy / len
        let tz = dz / len

        let tDotL = tx * lightX + ty * lightY + tz * lightZ
        let sinThetaSq = min(max(1.0 - tDotL * tDotL, 0.0), 1.0)
        let diffuse = sqrtf(sinThetaSq)
        let depthBoost = min(max((aCam.z + bCam.z) * 0.08, -0.12), 0.12)
        return min(max(0.28 + 0.64 * diffuse + depthBoost, 0.0), 1.0)
    }

    private static func buildRigSegments(_ g: BikeProfileGeometry3D) -> [BikeSegment3D] {
        var segments: [BikeSegment3D] = []
        segments.reserveCapacity(260)

        let rearX = -g.wheelbase * 0.5
        let frontX = g.wheelbase * 0.5
        let bbX = rearX + g.wheelbase * g.bbXRatio
        let bbY = g.bbY
        let seatCluster = BikeVec3(x: bbX + g.seatClusterX, y: g.seatClusterY, z: 0.0)
        let headTop = BikeVec3(x: bbX + g.headTopX, y: g.headTopY, z: 0.0)
        let headBottom = BikeVec3(x: bbX + g.headBottomX, y: g.headBottomY, z: 0.0)
        let groundY = -(wheelRadius + 0.04 + g.tireThickness * 0.03)

        addGroundShadow(&segments, rearX: rearX, frontX: frontX, groundY: groundY)
        addWheel(&segments, centerX: rearX, tireThickness: g.tireThickness, rimDepth: g.rimDepth)
        addWheel(&segments, centerX: frontX, tireThickness: g.tireThickness, rimDepth: g.rimDepth)
        addFrameAndFork(
            &segments,
            rearX: rearX,
            frontX: frontX,
            bbX: bbX,
            bbY: bbY,
            seatCluster: seatCluster,
            headTop: headTop,
            headBottom: headBottom,
            g: g
        )
        addDrivetrain(
            &segments,
            rearX: rearX,
            bbX: bbX,
            bbY: bbY,
            chainringR: g.chainringRadius,
            cassetteR: g.cassetteRadius
        )
        addDiscBrakes(&segments, rearX: rearX, frontX: frontX, headBottom: headBottom)
        addContactPoints(&segments, bbX: bbX, bbY: bbY, seatCluster: seatCluster, headTop: headTop, g: g)

        return segments
    }

    private static func addGroundShadow(
        _ out: inout [BikeSegment3D],
        rearX: Float,
        frontX: Float,
        groundY: Float
    ) {
        addHorizontalEllipse(&out, centerX: rearX, y: groundY, radiusX: 0.58, radiusZ: 0.24, role: .groundShadow)
        addHorizontalEllipse(&out, centerX: frontX, y: groundY, radiusX: 0.58, radiusZ: 0.24, role: .groundShadow)
        out.append(
            BikeSegment3D(
                start: BikeVec3(x: rearX, y: groundY, z: 0.0),
                end: BikeVec3(x: frontX, y: groundY, z: 0.0),
                baseThickness: 1.6,
                role: .groundShadow
            )
        )
    }

    private static func addHorizontalEllipse(
        _ out: inout [BikeSegment3D],
        centerX: Float,
        y: Float,
        radiusX: Float,
        radiusZ: Float,
        role: Bike3DComponentRole
    ) {
        for i in 0..<shadowRingSegments {
            let a0 = twoPi * Float(i) / Float(shadowRingSegments)
            let a1 = twoPi * Float(i + 1) / Float(shadowRingSegments)
            out.append(
                BikeSegment3D(
                    start: BikeVec3(x: centerX + cosf(a0) * radiusX, y: y, z: sinf(a0) * radiusZ),
                    end: BikeVec3(x: centerX + cosf(a1) * radiusX, y: y, z: sinf(a1) * radiusZ),
                    baseThickness: 1.1,
                    role: role
                )
            )
        }
    }

    private static func addWheel(
        _ out: inout [BikeSegment3D],
        centerX: Float,
        tireThickness: Float,
        rimDepth: Float
    ) {
        let rimRadius = min(max(wheelRadius - rimDepth, 0.68), 0.94)
        let tireStroke = 1.55 * tireThickness
        let rimStroke = 0.95 + rimDepth * 2.2

        for i in 0..<wheelRingSegments {
            let a0 = twoPi * Float(i) / Float(wheelRingSegments)
            let a1 = twoPi * Float(i + 1) / Float(wheelRingSegments)
            let c0 = cosf(a0)
            let s0 = sinf(a0)
            let c1 = cosf(a1)
            let s1 = sinf(a1)

            out.append(
                BikeSegment3D(
                    start: BikeVec3(x: centerX + c0 * wheelRadius, y: s0 * wheelRadius, z: 0.0),
                    end: BikeVec3(x: centerX + c1 * wheelRadius, y: s1 * wheelRadius, z: 0.0),
                    baseThickness: tireStroke,
                    role: .tire
                )
            )
            out.append(
                BikeSegment3D(
                    start: BikeVec3(x: centerX + c0 * rimRadius, y: s0 * rimRadius, z: 0.0),
                    end: BikeVec3(x: centerX + c1 * rimRadius, y: s1 * rimRadius, z: 0.0),
                    baseThickness: rimStroke,
                    role: .rim
                )
            )
        }

        for i in 0..<spokesPerWheel {
            let angle = twoPi * Float(i) / Float(spokesPerWheel)
            let flangeZ: Float = i % 2 == 0 ? hubFlangeZ : -hubFlangeZ
            out.append(
                BikeSegment3D(
                    start: BikeVec3(x: centerX, y: 0.0, z: flangeZ),
                    end: BikeVec3(x: centerX + cosf(angle) * rimRadius, y: sinf(angle) * rimRadius, z: 0.0),
                    baseThickness: 0.42,
                    role: .spoke
                )
            )
        }

        out.append(
            BikeSegment3D(
                start: BikeVec3(x: centerX, y: 0.0, z: -hubFlangeZ * 1.35),
                end: BikeVec3(x: centerX, y: 0.0, z: hubFlangeZ * 1.35),
                baseThickness: 1.25,
                role: .rim
            )
        )
    }

    private static func addFrameAndFork(
        _ out: inout [BikeSegment3D],
        rearX: Float,
        frontX: Float,
        bbX: Float,
        bbY: Float,
        seatCluster: BikeVec3,
        headTop: BikeVec3,
        headBottom: BikeVec3,
        g: BikeProfileGeometry3D
    ) {
        let bbCenter = BikeVec3(x: bbX, y: bbY, z: 0.0)
        let sideSigns: [Float] = [-1.0, 1.0]

        for sign in sideSigns {
            let dropout = BikeVec3(x: rearX, y: 0.0, z: sign * rearDropoutZ)
            let bbSide = BikeVec3(x: bbX, y: bbY, z: sign * bbStayZ)
            let seatStayTop = BikeVec3(x: seatCluster.x, y: seatCluster.y - 0.08, z: sign * bbStayZ)
            out.append(BikeSegment3D(start: dropout, end: bbSide, baseThickness: 1.20, role: .frame))
            out.append(BikeSegment3D(start: dropout, end: seatStayTop, baseThickness: 0.95, role: .frame))
        }

        out.append(
            BikeSegment3D(
                start: BikeVec3(x: bbX, y: bbY, z: -0.095),
                end: BikeVec3(x: bbX, y: bbY, z: 0.095),
                baseThickness: 1.65,
                role: .frame
            )
        )

        out.append(BikeSegment3D(start: bbCenter, end: seatCluster, baseThickness: 1.55, role: .frame))
        out.append(BikeSegment3D(start: bbCenter, end: headBottom, baseThickness: 1.85, role: .frame))
        out.append(BikeSegment3D(start: seatCluster, end: headTop, baseThickness: 1.45, role: .frame))
        out.append(BikeSegment3D(start: headBottom, end: headTop, baseThickness: 1.75, role: .frame))

        let crownLeft = BikeVec3(x: headBottom.x + 0.04, y: headBottom.y - 0.06, z: -forkBladeZ)
        let crownRight = BikeVec3(x: headBottom.x + 0.04, y: headBottom.y - 0.06, z: forkBladeZ)
        out.append(BikeSegment3D(start: crownLeft, end: crownRight, baseThickness: 1.55, role: .frame))

        let midForkT: Float = 0.44
        for sign in sideSigns {
            let crown = BikeVec3(x: headBottom.x + 0.04, y: headBottom.y - 0.06, z: sign * forkBladeZ)
            let frontDropout = BikeVec3(x: frontX, y: 0.0, z: sign * forkBladeZ)
            if g.hasSuspensionFork > 0.35 {
                let stanchionEnd = lerpVec3(crown, frontDropout, t: midForkT)
                out.append(BikeSegment3D(start: crown, end: stanchionEnd, baseThickness: 1.25, role: .contactPoints))
                out.append(BikeSegment3D(start: stanchionEnd, end: frontDropout, baseThickness: 1.70, role: .frame))
            } else {
                out.append(BikeSegment3D(start: crown, end: frontDropout, baseThickness: 1.30, role: .frame))
            }
        }
        if g.hasSuspensionFork > 0.35 {
            let archLeft = lerpVec3(crownLeft, BikeVec3(x: frontX, y: 0.0, z: -forkBladeZ), t: midForkT)
            let archRight = lerpVec3(crownRight, BikeVec3(x: frontX, y: 0.0, z: forkBladeZ), t: midForkT)
            out.append(BikeSegment3D(start: archLeft, end: archRight, baseThickness: 1.35, role: .frame))
        }

        if g.hasRearRack > 0.35 {
            let rackY = wheelRadius + 0.22
            let rackFrontX = seatCluster.x - 0.10
            let rackBackX = rearX - 0.52
            let rackZ: Float = 0.18
            for sign in sideSigns {
                let rFront = BikeVec3(x: rackFrontX, y: rackY, z: sign * rackZ)
                let rBack = BikeVec3(x: rackBackX, y: rackY, z: sign * rackZ)
                let rDrop = BikeVec3(x: rearX, y: 0.04, z: sign * rearDropoutZ)
                out.append(BikeSegment3D(start: rFront, end: rBack, baseThickness: 0.85, role: .frame))
                out.append(BikeSegment3D(start: rBack, end: rDrop, baseThickness: 0.78, role: .frame))
                out.append(
                    BikeSegment3D(
                        start: rFront,
                        end: BikeVec3(x: seatCluster.x, y: seatCluster.y - 0.12, z: sign * bbStayZ),
                        baseThickness: 0.75,
                        role: .frame
                    )
                )
            }
            out.append(
                BikeSegment3D(
                    start: BikeVec3(x: rackBackX, y: rackY, z: -rackZ),
                    end: BikeVec3(x: rackBackX, y: rackY, z: rackZ),
                    baseThickness: 0.85,
                    role: .frame
                )
            )
            out.append(
                BikeSegment3D(
                    start: BikeVec3(x: rackFrontX, y: rackY, z: -rackZ),
                    end: BikeVec3(x: rackFrontX, y: rackY, z: rackZ),
                    baseThickness: 0.85,
                    role: .frame
                )
            )
        }
    }

    private static func addDrivetrain(
        _ out: inout [BikeSegment3D],
        rearX: Float,
        bbX: Float,
        bbY: Float,
        chainringR: Float,
        cassetteR: Float
    ) {
        addVerticalRing(
            &out,
            centerX: bbX,
            centerY: bbY,
            z: drivetrainZ,
            radius: chainringR,
            segments: drivetrainRingSegments,
            thickness: 1.15,
            role: .chainDrivetrain
        )
        addVerticalRing(
            &out,
            centerX: rearX,
            centerY: 0.0,
            z: drivetrainZ,
            radius: cassetteR,
            segments: 10,
            thickness: 1.05,
            role: .chainDrivetrain
        )

        let dx = bbX - rearX
        let dy = bbY
        let dist = max(sqrtf(dx * dx + dy * dy), 0.1)
        let baseAngle = atan2f(dy, dx)
        let cosAlpha = min(max((cassetteR - chainringR) / dist, -0.98), 0.98)
        let alpha = acosf(cosAlpha)

        let upperNormalAngle = baseAngle + alpha
        let lowerNormalAngle = baseAngle - alpha

        let rearTop = BikeVec3(x: rearX + cosf(upperNormalAngle) * cassetteR, y: sinf(upperNormalAngle) * cassetteR, z: drivetrainZ)
        let frontTop = BikeVec3(x: bbX + cosf(upperNormalAngle) * chainringR, y: bbY + sinf(upperNormalAngle) * chainringR, z: drivetrainZ)

        let rearBottom = BikeVec3(x: rearX + cosf(lowerNormalAngle) * cassetteR, y: sinf(lowerNormalAngle) * cassetteR, z: drivetrainZ)
        let frontBottom = BikeVec3(x: bbX + cosf(lowerNormalAngle) * chainringR, y: bbY + sinf(lowerNormalAngle) * chainringR, z: drivetrainZ)

        out.append(BikeSegment3D(start: rearTop, end: frontTop, baseThickness: 0.92, role: .chainDrivetrain))
        out.append(BikeSegment3D(start: rearBottom, end: frontBottom, baseThickness: 0.88, role: .chainDrivetrain))

        let cageBottom = BikeVec3(x: rearX + 0.08, y: -cassetteR - 0.16, z: drivetrainZ + 0.02)
        out.append(
            BikeSegment3D(
                start: BikeVec3(x: rearX, y: -0.04, z: drivetrainZ + 0.02),
                end: cageBottom,
                baseThickness: 0.85,
                role: .chainDrivetrain
            )
        )
    }

    private static func addDiscBrakes(
        _ out: inout [BikeSegment3D],
        rearX: Float,
        frontX: Float,
        headBottom: BikeVec3
    ) {
        let rotorRadius: Float = 0.25
        addVerticalRing(
            &out,
            centerX: rearX,
            centerY: 0.0,
            z: brakeRotorZ,
            radius: rotorRadius,
            segments: rotorRingSegments,
            thickness: 0.95,
            role: .brakeCalipersRotors
        )
        addVerticalRing(
            &out,
            centerX: frontX,
            centerY: 0.0,
            z: brakeRotorZ,
            radius: rotorRadius,
            segments: rotorRingSegments,
            thickness: 0.95,
            role: .brakeCalipersRotors
        )

        let caliperZ = brakeRotorZ - 0.015
        out.append(
            BikeSegment3D(
                start: BikeVec3(x: rearX + 0.10, y: 0.22, z: caliperZ),
                end: BikeVec3(x: rearX + 0.26, y: 0.14, z: caliperZ),
                baseThickness: 1.65,
                role: .brakeCalipersRotors
            )
        )
        let forkDirX = headBottom.x - frontX
        let forkDirY = headBottom.y
        let forkLen = max(sqrtf(forkDirX * forkDirX + forkDirY * forkDirY), 0.1)
        let ux = forkDirX / forkLen
        let uy = forkDirY / forkLen
        out.append(
            BikeSegment3D(
                start: BikeVec3(x: frontX + ux * 0.18, y: uy * 0.18, z: caliperZ),
                end: BikeVec3(x: frontX + ux * 0.34, y: uy * 0.34, z: caliperZ),
                baseThickness: 1.65,
                role: .brakeCalipersRotors
            )
        )
    }

    private static func addContactPoints(
        _ out: inout [BikeSegment3D],
        bbX: Float,
        bbY: Float,
        seatCluster: BikeVec3,
        headTop: BikeVec3,
        g: BikeProfileGeometry3D
    ) {
        let seatPostTop = BikeVec3(x: seatCluster.x - 0.09, y: seatCluster.y + 0.36, z: 0.0)
        out.append(BikeSegment3D(start: seatCluster, end: seatPostTop, baseThickness: 1.15, role: .contactPoints))
        let saddleNose = BikeVec3(x: seatPostTop.x + 0.30, y: seatPostTop.y + 0.03, z: 0.0)
        let saddleRearLeft = BikeVec3(x: seatPostTop.x - 0.26, y: seatPostTop.y + 0.05, z: -0.14)
        let saddleRearRight = BikeVec3(x: seatPostTop.x - 0.26, y: seatPostTop.y + 0.05, z: 0.14)
        out.append(BikeSegment3D(start: saddleNose, end: saddleRearLeft, baseThickness: 1.35, role: .contactPoints))
        out.append(BikeSegment3D(start: saddleNose, end: saddleRearRight, baseThickness: 1.35, role: .contactPoints))
        out.append(BikeSegment3D(start: saddleRearLeft, end: saddleRearRight, baseThickness: 1.45, role: .contactPoints))

        let stemTop = BikeVec3(x: headTop.x + 0.02, y: headTop.y + 0.16 + g.barRise * 0.45, z: 0.0)
        let barCenter = BikeVec3(x: stemTop.x + 0.22 - g.barSweepBack * 0.25, y: stemTop.y + 0.06 + g.barRise * 0.55, z: 0.0)
        out.append(BikeSegment3D(start: headTop, end: stemTop, baseThickness: 1.20, role: .contactPoints))
        out.append(BikeSegment3D(start: stemTop, end: barCenter, baseThickness: 1.25, role: .contactPoints))

        let sideSigns: [Float] = [-1.0, 1.0]
        let topHalfWidth = g.barHalfWidth * (1.0 - g.barFlareRatio * 0.18)
        for sign in sideSigns {
            let shoulder = BikeVec3(
                x: barCenter.x - g.barSweepBack * 0.25,
                y: barCenter.y + g.barRise * 0.18,
                z: sign * topHalfWidth
            )
            out.append(BikeSegment3D(start: barCenter, end: shoulder, baseThickness: 1.20, role: .contactPoints))

            if g.barDropStyle >= 0.35 {
                let dropScale = g.barDropStyle
                let flareZ = sign * g.barHalfWidth * (1.0 + g.barFlareRatio * 0.16)
                let hood = BikeVec3(x: shoulder.x + 0.22 * dropScale, y: shoulder.y - 0.02, z: sign * topHalfWidth)
                let curveMid = BikeVec3(
                    x: hood.x + 0.08 * dropScale,
                    y: hood.y - 0.18 * dropScale,
                    z: (sign * topHalfWidth + flareZ) * 0.5
                )
                let dropEnd = BikeVec3(x: shoulder.x - 0.06 * dropScale, y: hood.y - 0.31 * dropScale, z: flareZ)
                out.append(BikeSegment3D(start: shoulder, end: hood, baseThickness: 1.15, role: .contactPoints))
                out.append(BikeSegment3D(start: hood, end: curveMid, baseThickness: 1.10, role: .contactPoints))
                out.append(BikeSegment3D(start: curveMid, end: dropEnd, baseThickness: 1.10, role: .contactPoints))
            } else {
                let gripEnd = BikeVec3(
                    x: shoulder.x - g.barSweepBack,
                    y: shoulder.y + g.barRise * 0.22,
                    z: sign * g.barHalfWidth
                )
                out.append(BikeSegment3D(start: shoulder, end: gripEnd, baseThickness: 1.35, role: .contactPoints))
            }
        }

        let crankLen: Float = 0.44
        let crankAngle: Float = -0.58
        let dx = cosf(crankAngle) * crankLen
        let dy = sinf(crankAngle) * crankLen

        let driveCrankRoot = BikeVec3(x: bbX, y: bbY, z: crankArmZ)
        let driveCrankTip = BikeVec3(x: bbX + dx, y: bbY + dy, z: crankArmZ)
        let drivePedalOuter = BikeVec3(x: driveCrankTip.x, y: driveCrankTip.y, z: pedalOuterZ)
        out.append(BikeSegment3D(start: driveCrankRoot, end: driveCrankTip, baseThickness: 1.25, role: .contactPoints))
        out.append(BikeSegment3D(start: driveCrankTip, end: drivePedalOuter, baseThickness: 1.10, role: .contactPoints))
        out.append(
            BikeSegment3D(
                start: BikeVec3(x: driveCrankTip.x - 0.09, y: driveCrankTip.y, z: (crankArmZ + pedalOuterZ) * 0.5),
                end: BikeVec3(x: driveCrankTip.x + 0.09, y: driveCrankTip.y, z: (crankArmZ + pedalOuterZ) * 0.5),
                baseThickness: 1.25,
                role: .contactPoints
            )
        )

        let nonDriveCrankRoot = BikeVec3(x: bbX, y: bbY, z: -crankArmZ)
        let nonDriveCrankTip = BikeVec3(x: bbX - dx, y: bbY - dy, z: -crankArmZ)
        let nonDrivePedalOuter = BikeVec3(x: nonDriveCrankTip.x, y: nonDriveCrankTip.y, z: -pedalOuterZ)
        out.append(BikeSegment3D(start: nonDriveCrankRoot, end: nonDriveCrankTip, baseThickness: 1.25, role: .contactPoints))
        out.append(BikeSegment3D(start: nonDriveCrankTip, end: nonDrivePedalOuter, baseThickness: 1.10, role: .contactPoints))
        out.append(
            BikeSegment3D(
                start: BikeVec3(x: nonDriveCrankTip.x - 0.09, y: nonDriveCrankTip.y, z: -(crankArmZ + pedalOuterZ) * 0.5),
                end: BikeVec3(x: nonDriveCrankTip.x + 0.09, y: nonDriveCrankTip.y, z: -(crankArmZ + pedalOuterZ) * 0.5),
                baseThickness: 1.25,
                role: .contactPoints
            )
        )
    }

    private static func addVerticalRing(
        _ out: inout [BikeSegment3D],
        centerX: Float,
        centerY: Float,
        z: Float,
        radius: Float,
        segments: Int,
        thickness: Float,
        role: Bike3DComponentRole
    ) {
        for i in 0..<segments {
            let a0 = twoPi * Float(i) / Float(segments)
            let a1 = twoPi * Float(i + 1) / Float(segments)
            out.append(
                BikeSegment3D(
                    start: BikeVec3(x: centerX + cosf(a0) * radius, y: centerY + sinf(a0) * radius, z: z),
                    end: BikeVec3(x: centerX + cosf(a1) * radius, y: centerY + sinf(a1) * radius, z: z),
                    baseThickness: thickness,
                    role: role
                )
            )
        }
    }

    private static func geometryFor(_ profile: BikeValhallaProfile) -> BikeProfileGeometry3D {
        switch profile {
        case .road:
            return BikeProfileGeometry3D(
                wheelbase: 2.92,
                bbXRatio: 0.42,
                bbY: -0.18,
                seatClusterX: -0.34,
                seatClusterY: 1.28,
                headTopX: 1.18,
                headTopY: 1.32,
                headBottomX: 1.30,
                headBottomY: 0.94,
                tireThickness: 1.00,
                rimDepth: 0.16,
                barHalfWidth: 0.42,
                barDropStyle: 1.0,
                barFlareRatio: 0.0,
                barRise: 0.0,
                barSweepBack: 0.0,
                hasSuspensionFork: 0.0,
                hasRearRack: 0.0,
                chainringRadius: 0.36,
                cassetteRadius: 0.18
            )
        case .lightGravel:
            return BikeProfileGeometry3D(
                wheelbase: 3.08,
                bbXRatio: 0.43,
                bbY: -0.17,
                seatClusterX: -0.36,
                seatClusterY: 1.16,
                headTopX: 1.20,
                headTopY: 1.34,
                headBottomX: 1.34,
                headBottomY: 0.94,
                tireThickness: 1.38,
                rimDepth: 0.10,
                barHalfWidth: 0.48,
                barDropStyle: 1.0,
                barFlareRatio: 1.0,
                barRise: 0.04,
                barSweepBack: 0.02,
                hasSuspensionFork: 0.0,
                hasRearRack: 0.0,
                chainringRadius: 0.32,
                cassetteRadius: 0.22
            )
        case .city:
            return BikeProfileGeometry3D(
                wheelbase: 3.16,
                bbXRatio: 0.44,
                bbY: -0.16,
                seatClusterX: -0.38,
                seatClusterY: 1.10,
                headTopX: 1.12,
                headTopY: 1.46,
                headBottomX: 1.26,
                headBottomY: 1.00,
                tireThickness: 1.24,
                rimDepth: 0.09,
                barHalfWidth: 0.50,
                barDropStyle: 0.0,
                barFlareRatio: 0.0,
                barRise: 0.24,
                barSweepBack: 0.30,
                hasSuspensionFork: 0.0,
                hasRearRack: 1.0,
                chainringRadius: 0.31,
                cassetteRadius: 0.20
            )
        case .mtb:
            return BikeProfileGeometry3D(
                wheelbase: 3.36,
                bbXRatio: 0.41,
                bbY: -0.14,
                seatClusterX: -0.34,
                seatClusterY: 1.04,
                headTopX: 1.24,
                headTopY: 1.42,
                headBottomX: 1.42,
                headBottomY: 1.04,
                tireThickness: 1.85,
                rimDepth: 0.08,
                barHalfWidth: 0.58,
                barDropStyle: 0.0,
                barFlareRatio: 0.0,
                barRise: 0.12,
                barSweepBack: 0.10,
                hasSuspensionFork: 1.0,
                hasRearRack: 0.0,
                chainringRadius: 0.27,
                cassetteRadius: 0.26
            )
        }
    }

    private static func lerpGeometry(
        _ a: BikeProfileGeometry3D,
        _ b: BikeProfileGeometry3D,
        t: Float
    ) -> BikeProfileGeometry3D {
        BikeProfileGeometry3D(
            wheelbase: lerp(a.wheelbase, b.wheelbase, t),
            bbXRatio: lerp(a.bbXRatio, b.bbXRatio, t),
            bbY: lerp(a.bbY, b.bbY, t),
            seatClusterX: lerp(a.seatClusterX, b.seatClusterX, t),
            seatClusterY: lerp(a.seatClusterY, b.seatClusterY, t),
            headTopX: lerp(a.headTopX, b.headTopX, t),
            headTopY: lerp(a.headTopY, b.headTopY, t),
            headBottomX: lerp(a.headBottomX, b.headBottomX, t),
            headBottomY: lerp(a.headBottomY, b.headBottomY, t),
            tireThickness: lerp(a.tireThickness, b.tireThickness, t),
            rimDepth: lerp(a.rimDepth, b.rimDepth, t),
            barHalfWidth: lerp(a.barHalfWidth, b.barHalfWidth, t),
            barDropStyle: lerp(a.barDropStyle, b.barDropStyle, t),
            barFlareRatio: lerp(a.barFlareRatio, b.barFlareRatio, t),
            barRise: lerp(a.barRise, b.barRise, t),
            barSweepBack: lerp(a.barSweepBack, b.barSweepBack, t),
            hasSuspensionFork: lerp(a.hasSuspensionFork, b.hasSuspensionFork, t),
            hasRearRack: lerp(a.hasRearRack, b.hasRearRack, t),
            chainringRadius: lerp(a.chainringRadius, b.chainringRadius, t),
            cassetteRadius: lerp(a.cassetteRadius, b.cassetteRadius, t)
        )
    }

    private static func lerp(_ a: Float, _ b: Float, _ t: Float) -> Float {
        a + (b - a) * t
    }

    private static func lerpVec3(_ a: BikeVec3, _ b: BikeVec3, t: Float) -> BikeVec3 {
        BikeVec3(
            x: lerp(a.x, b.x, t),
            y: lerp(a.y, b.y, t),
            z: lerp(a.z, b.z, t)
        )
    }
}

struct ProceduralBike3DCanvas: View, Animatable {
    let fromProfile: BikeValhallaProfile
    let targetProfile: BikeValhallaProfile
    var morphProgress: Double
    var yawRadians: Double
    var pitchRadians: Double
    let chainWearFraction: Float
    let padsWearFraction: Float
    let theme: TvTheme

    var animatableData: AnimatablePair<Double, AnimatablePair<Double, Double>> {
        get {
            AnimatablePair(yawRadians, AnimatablePair(pitchRadians, morphProgress))
        }
        set {
            yawRadians = newValue.first
            pitchRadians = newValue.second.first
            morphProgress = newValue.second.second
        }
    }

    var body: some View {
        let isDark = theme.mode == .atlasDark
        let highlightToken = isDark ? theme.colors.surfaceInversePill : theme.colors.inkInverse

        Canvas { context, size in
            let w = size.width
            let h = size.height
            guard w > 1.0, h > 1.0 else { return }

            let drawW = w * 0.86
            let drawH = h * 0.68
            let scale = min(drawW / 1.92, drawH / 1.18)
            let centerX = w * 0.50
            let centerY = h * 0.54
            let unitStroke = min(max(scale * 0.0175, 1.3), 3.4)

            let segments: [Projected3DSegment]
            if fromProfile == targetProfile || morphProgress >= 0.999 {
                segments = ProceduralBike3DModel.projectRig(
                    profile: targetProfile,
                    yawRadians: Float(yawRadians),
                    pitchRadians: Float(pitchRadians)
                )
            } else {
                segments = ProceduralBike3DModel.projectMorphedRig(
                    from: fromProfile,
                    to: targetProfile,
                    progress: Float(morphProgress),
                    yawRadians: Float(yawRadians),
                    pitchRadians: Float(pitchRadians)
                )
            }

            var shadowMinX = CGFloat.infinity
            var shadowMaxX = -CGFloat.infinity
            var shadowMinY = CGFloat.infinity
            var shadowMaxY = -CGFloat.infinity
            for seg in segments {
                if seg.role != .groundShadow { break }
                let sx = centerX + CGFloat(seg.startX) * scale
                let sy = centerY + CGFloat(seg.startY) * scale
                let ex = centerX + CGFloat(seg.endX) * scale
                let ey = centerY + CGFloat(seg.endY) * scale
                shadowMinX = min(shadowMinX, min(sx, ex))
                shadowMaxX = max(shadowMaxX, max(sx, ex))
                shadowMinY = min(shadowMinY, min(sy, ey))
                shadowMaxY = max(shadowMaxY, max(sy, ey))
            }

            if shadowMinX.isFinite, shadowMaxX > shadowMinX {
                let padX = (shadowMaxX - shadowMinX) * 0.08
                let ovalW = (shadowMaxX - shadowMinX) + padX * 2.0
                let ovalH = max((shadowMaxY - shadowMinY) + unitStroke * 4.5, unitStroke * 5.5)
                let ovalRect = CGRect(
                    x: shadowMinX - padX,
                    y: (shadowMinY + shadowMaxY) * 0.5 - ovalH * 0.5,
                    width: ovalW,
                    height: ovalH
                )
                context.fill(Path(ellipseIn: ovalRect), with: .color(theme.colors.inkPrimary.opacity(0.08)))
                let innerRect = CGRect(
                    x: ovalRect.minX + ovalW * 0.14,
                    y: ovalRect.minY + ovalH * 0.18,
                    width: ovalW * 0.72,
                    height: ovalH * 0.64
                )
                context.fill(Path(ellipseIn: innerRect), with: .color(theme.colors.inkPrimary.opacity(0.06)))
            }

            for seg in segments {
                let start = CGPoint(x: centerX + CGFloat(seg.startX) * scale, y: centerY + CGFloat(seg.startY) * scale)
                let end = CGPoint(x: centerX + CGFloat(seg.endX) * scale, y: centerY + CGFloat(seg.endY) * scale)
                let strokeWidth = max(unitStroke * CGFloat(seg.thicknessFactor), 0.75)
                let light = Double(seg.normalLightFactor)
                let baseColor = Bike3DShowcaseLogic.roleBaseColor(
                    seg.role,
                    colors: theme.colors,
                    chainWearFraction: chainWearFraction,
                    padsWearFraction: padsWearFraction
                )

                var line = Path()
                line.move(to: start)
                line.addLine(to: end)

                switch seg.role {
                case .groundShadow:
                    context.stroke(
                        line,
                        with: .color(baseColor.opacity(0.42)),
                        style: StrokeStyle(lineWidth: max(strokeWidth * 0.65, 0.8), lineCap: .round)
                    )
                case .spoke:
                    context.stroke(
                        line,
                        with: .color(baseColor.opacity(0.34 + 0.30 * light)),
                        style: StrokeStyle(lineWidth: strokeWidth, lineCap: .round)
                    )
                case .chainDrivetrain, .brakeCalipersRotors:
                    context.stroke(
                        line,
                        with: .color(baseColor.opacity(0.26)),
                        style: StrokeStyle(lineWidth: strokeWidth * 2.05, lineCap: .round)
                    )
                    context.stroke(
                        line,
                        with: .color(baseColor.opacity(0.80 + 0.20 * light)),
                        style: StrokeStyle(lineWidth: strokeWidth * 1.15, lineCap: .round)
                    )
                    let shift = strokeWidth * 0.16
                    var ridge = Path()
                    ridge.move(to: CGPoint(x: start.x - shift, y: start.y - shift))
                    ridge.addLine(to: CGPoint(x: end.x - shift, y: end.y - shift))
                    context.stroke(
                        ridge,
                        with: .color(highlightToken.opacity(0.18 + 0.22 * light)),
                        style: StrokeStyle(lineWidth: max(strokeWidth * 0.34, 0.6), lineCap: .round)
                    )
                case .frame, .tire, .rim, .contactPoints:
                    context.stroke(
                        line,
                        with: .color(baseColor.opacity(0.64 + 0.36 * light)),
                        style: StrokeStyle(lineWidth: strokeWidth, lineCap: .round)
                    )
                    let shift = strokeWidth * 0.16
                    let ridgeAlpha = isDark ? (0.18 + 0.36 * light) : (0.12 + 0.26 * light)
                    var ridge = Path()
                    ridge.move(to: CGPoint(x: start.x - shift, y: start.y - shift))
                    ridge.addLine(to: CGPoint(x: end.x - shift, y: end.y - shift))
                    context.stroke(
                        ridge,
                        with: .color(highlightToken.opacity(ridgeAlpha)),
                        style: StrokeStyle(lineWidth: max(strokeWidth * 0.34, 0.6), lineCap: .round)
                    )
                }
            }
        }
    }
}

#if canImport(UIKit)
struct Bike3DHorizontalPanOverlay: UIViewRepresentable {
    let onDragStart: () -> Void
    let onDragChanged: (_ translationX: CGFloat, _ width: CGFloat) -> Void
    let onDragEnded: (_ velocityX: CGFloat, _ width: CGFloat) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(
            onDragStart: onDragStart,
            onDragChanged: onDragChanged,
            onDragEnded: onDragEnded
        )
    }

    func makeUIView(context: Context) -> UIView {
        let view = UIView(frame: .zero)
        view.backgroundColor = .clear
        let pan = UIPanGestureRecognizer(
            target: context.coordinator,
            action: #selector(Coordinator.handlePan(_:))
        )
        pan.delegate = context.coordinator
        pan.maximumNumberOfTouches = 1
        pan.cancelsTouchesInView = false
        view.addGestureRecognizer(pan)
        return view
    }

    func updateUIView(_ uiView: UIView, context: Context) {
        context.coordinator.onDragStart = onDragStart
        context.coordinator.onDragChanged = onDragChanged
        context.coordinator.onDragEnded = onDragEnded
    }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var onDragStart: () -> Void
        var onDragChanged: (_ translationX: CGFloat, _ width: CGFloat) -> Void
        var onDragEnded: (_ velocityX: CGFloat, _ width: CGFloat) -> Void

        init(
            onDragStart: @escaping () -> Void,
            onDragChanged: @escaping (_ translationX: CGFloat, _ width: CGFloat) -> Void,
            onDragEnded: @escaping (_ velocityX: CGFloat, _ width: CGFloat) -> Void
        ) {
            self.onDragStart = onDragStart
            self.onDragChanged = onDragChanged
            self.onDragEnded = onDragEnded
        }

        // INVARIANT: Only begin on horizontal gestures so vertical swipes pass untouched to ScrollView.
        func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
            guard let pan = gestureRecognizer as? UIPanGestureRecognizer,
                  let view = pan.view else {
                return false
            }
            let velocity = pan.velocity(in: view)
            return abs(velocity.x) >= abs(velocity.y) * 1.15
        }

        @objc func handlePan(_ pan: UIPanGestureRecognizer) {
            guard let view = pan.view else { return }
            let width = max(view.bounds.width, 1.0)
            switch pan.state {
            case .began:
                onDragStart()
                onDragChanged(pan.translation(in: view).x, width)
            case .changed:
                onDragChanged(pan.translation(in: view).x, width)
            case .ended, .cancelled, .failed:
                onDragEnded(pan.velocity(in: view).x, width)
            default:
                break
            }
        }
    }
}
#endif
