import XCTest
import TraVerseDesignSystem
@testable import TraVerseAppUI

final class GarageBike3DShowcaseTests: XCTestCase {

    private struct ProfileBounds: Equatable, Hashable {
        let sideWidthBucket: Int
        let frontBarWidthBucket: Int
        let tireThicknessBucket: Int
        let frameSegmentCount: Int
    }

    func testAllFourValhallaProfilesProduceDistinctProjectedSilhouettesAndBounds() {
        var boundsByProfile: [BikeValhallaProfile: (sideW: Float, barW: Float, tireAvg: Double, frameCount: Int)] = [:]

        for profile in BikeValhallaProfile.allCases {
            let side = ProceduralBike3DModel.projectPreset(profile: profile, preset: .side)
            let front = ProceduralBike3DModel.projectPreset(profile: profile, preset: .front)

            let tireSegs = side.filter { $0.role == .tire }
            let tireAvg = tireSegs.reduce(0.0) { $0 + Double($1.thicknessFactor) } / Double(max(1, tireSegs.count))
            let barW = horizontalSpan(front.filter { $0.role == .contactPoints })
            let sideW = horizontalSpan(side)
            let frameCount = side.filter { $0.role == .frame }.count

            boundsByProfile[profile] = (sideW: sideW, barW: barW, tireAvg: tireAvg, frameCount: frameCount)
        }

        let road = boundsByProfile[.road]!
        let gravel = boundsByProfile[.lightGravel]!
        let city = boundsByProfile[.city]!
        let mtb = boundsByProfile[.mtb]!

        XCTAssertGreaterThan(mtb.tireAvg, gravel.tireAvg, "MTB tires must be thicker than Gravel")
        XCTAssertGreaterThan(gravel.tireAvg, road.tireAvg, "Gravel tires must be thicker than Road")
        XCTAssertGreaterThan(mtb.barW, road.barW, "MTB flat bar must be wider than compact Road drop bar")
        XCTAssertGreaterThan(mtb.sideW, road.sideW, "MTB wheelbase silhouette must be wider than Road")
        XCTAssertGreaterThan(city.frameCount, road.frameCount, "City bike must include rear rack frame segments")

        let uniqueSignatures = Set(boundsByProfile.values.map {
            ProfileBounds(
                sideWidthBucket: Int(($0.sideW * 1000).rounded()),
                frontBarWidthBucket: Int(($0.barW * 1000).rounded()),
                tireThicknessBucket: Int(($0.tireAvg * 1000).rounded()),
                frameSegmentCount: $0.frameCount
            )
        })
        XCTAssertEqual(uniqueSignatures.count, 4)
    }

    func testFull360YawRotationKeepsFiniteCoordinatesAndSwapsDriveVsNonDriveDepth() {
        let steps = 36
        for i in 0...steps {
            let yaw = (ProceduralBike3DModel.twoPi * Float(i)) / Float(steps)
            let segments = ProceduralBike3DModel.projectRig(
                profile: .lightGravel,
                yawRadians: yaw,
                pitchRadians: 0.16
            )
            XCTAssertGreaterThanOrEqual(segments.count, 150)

            let firstNonShadow = segments.firstIndex(where: { $0.role != .groundShadow }) ?? 0
            XCTAssertGreaterThan(firstNonShadow, 0)

            for idx in 0..<segments.count {
                let seg = segments[idx]
                XCTAssertTrue(seg.startX.isFinite && seg.startY.isFinite)
                XCTAssertTrue(seg.endX.isFinite && seg.endY.isFinite)
                XCTAssertTrue(seg.depthZ.isFinite)
                XCTAssertTrue(seg.thicknessFactor.isFinite && seg.thicknessFactor > 0)
                XCTAssertTrue(seg.normalLightFactor.isFinite && seg.normalLightFactor >= 0 && seg.normalLightFactor <= 1)
                if idx > firstNonShadow {
                    XCTAssertLessThanOrEqual(segments[idx - 1].depthZ, seg.depthZ + 1e-5)
                }
            }
        }

        let side0 = ProceduralBike3DModel.projectRig(profile: .road, yawRadians: 0.0, pitchRadians: 0.0)
        let sidePi = ProceduralBike3DModel.projectRig(profile: .road, yawRadians: Float.pi, pitchRadians: 0.0)

        let drive0 = averageDepth(side0.filter { $0.role == .chainDrivetrain })
        let brake0 = averageDepth(side0.filter { $0.role == .brakeCalipersRotors })
        XCTAssertGreaterThan(drive0, brake0, "Drive-side chain must be nearer than non-drive rotors at yaw=0")

        let drivePi = averageDepth(sidePi.filter { $0.role == .chainDrivetrain })
        let brakePi = averageDepth(sidePi.filter { $0.role == .brakeCalipersRotors })
        XCTAssertGreaterThan(brakePi, drivePi, "Non-drive brake rotors must rotate nearer than chain at yaw=PI")
    }

    func testWearColorTokensMapIndependentlyForChainAndPadsAcrossLightAndDarkThemes() {
        for theme in [TvTheme.atlasLight, TvTheme.atlasDark] {
            let raw = theme.colors.raw
            let colors = theme.colors

            XCTAssertEqual(Bike3DShowcaseLogic.wearRGBAForFraction(0.0, rawColors: raw), raw.accentRecordGreen)
            XCTAssertEqual(Bike3DShowcaseLogic.wearRGBAForFraction(0.69, rawColors: raw), raw.accentRecordGreen)
            XCTAssertEqual(Bike3DShowcaseLogic.wearRGBAForFraction(0.70, rawColors: raw), raw.accentAmber)
            XCTAssertEqual(Bike3DShowcaseLogic.wearRGBAForFraction(0.94, rawColors: raw), raw.accentAmber)
            XCTAssertEqual(Bike3DShowcaseLogic.wearRGBAForFraction(0.95, rawColors: raw), raw.hudTimerRed)
            XCTAssertEqual(Bike3DShowcaseLogic.wearRGBAForFraction(1.25, rawColors: raw), raw.hudTimerRed)

            let chainOverdue = Bike3DShowcaseLogic.roleBaseColor(
                .chainDrivetrain,
                colors: colors,
                chainWearFraction: 0.98,
                padsWearFraction: 0.18
            )
            let padsOk = Bike3DShowcaseLogic.roleBaseColor(
                .brakeCalipersRotors,
                colors: colors,
                chainWearFraction: 0.98,
                padsWearFraction: 0.18
            )
            XCTAssertEqual(chainOverdue, colors.hudTimerRed)
            XCTAssertEqual(padsOk, colors.accentRecordGreen)
            XCTAssertNotEqual(chainOverdue, padsOk)

            let chainOk = Bike3DShowcaseLogic.roleBaseColor(
                .chainDrivetrain,
                colors: colors,
                chainWearFraction: 0.25,
                padsWearFraction: 0.80
            )
            let padsDueSoon = Bike3DShowcaseLogic.roleBaseColor(
                .brakeCalipersRotors,
                colors: colors,
                chainWearFraction: 0.25,
                padsWearFraction: 0.80
            )
            XCTAssertEqual(chainOk, colors.accentRecordGreen)
            XCTAssertEqual(padsDueSoon, colors.accentAmber)
        }

        XCTAssertEqual(Bike3DShowcaseLogic.wearStatusLabelRu(.ok), "норма")
        XCTAssertEqual(Bike3DShowcaseLogic.wearStatusLabelRu(.dueSoon), "скоро ТО")
        XCTAssertEqual(Bike3DShowcaseLogic.wearStatusLabelRu(.overdue), "требуется замена")
    }

    func testAnglePresetsCycleDeterministicallyAndReduceMotionDisablesInertiaAndAnimation() {
        var state = Bike3DShowcaseState()
        XCTAssertEqual(state.preset, .threeQuarter)
        XCTAssertEqual(state.pillLabel, "3D · 360°")
        XCTAssertEqual(state.preset.shortLabelRu, "3/4")

        state = Bike3DShowcaseLogic.cyclePreset(state)
        XCTAssertEqual(state.preset, .side)
        XCTAssertEqual(state.pillLabel, "3D · Бок")

        state = Bike3DShowcaseLogic.cyclePreset(state)
        XCTAssertEqual(state.preset, .front)
        XCTAssertEqual(state.pillLabel, "3D · Спереди")

        state = Bike3DShowcaseLogic.cyclePreset(state)
        XCTAssertEqual(state.preset, .driveSide)
        XCTAssertEqual(state.pillLabel, "3D · Трансмиссия")

        state = Bike3DShowcaseLogic.cyclePreset(state)
        XCTAssertEqual(state.preset, .threeQuarter)
        XCTAssertEqual(state.pillLabel, "3D · 3/4")

        let dragged = Bike3DShowcaseLogic.applyHorizontalDrag(state, dragDeltaPt: 163.0, slotWidthPt: 326.0)
        XCTAssertEqual(dragged.pillLabel, "3D · 360°")
        XCTAssertGreaterThanOrEqual(dragged.yawRadians, 0.0)
        XCTAssertLessThan(dragged.yawRadians, ProceduralBike3DModel.twoPi)

        let shortDelta = Bike3DShowcaseLogic.shortestAngularDelta(from: 6.1, to: 0.1)
        XCTAssertLessThan(abs(shortDelta), 0.35)

        XCTAssertFalse(Bike3DShowcaseLogic.shouldAnimateTransition(reduceMotion: true))
        XCTAssertTrue(Bike3DShowcaseLogic.shouldAnimateTransition(reduceMotion: false))
        XCTAssertEqual(Bike3DShowcaseLogic.resolveInertiaDeltaYaw(velocityRadPerSec: 3.5, reduceMotion: true), 0.0)
        XCTAssertGreaterThan(Bike3DShowcaseLogic.resolveInertiaDeltaYaw(velocityRadPerSec: 3.5, reduceMotion: false), 0.0)
        XCTAssertEqual(Bike3DShowcaseLogic.resolveInertiaDeltaYaw(velocityRadPerSec: .nan, reduceMotion: false), 0.0)
    }

    private func horizontalSpan(_ segments: [Projected3DSegment]) -> Float {
        var minX = Float.infinity
        var maxX = -Float.infinity
        for seg in segments {
            minX = min(minX, seg.startX, seg.endX)
            maxX = max(maxX, seg.startX, seg.endX)
        }
        return maxX - minX
    }

    private func averageDepth(_ segments: [Projected3DSegment]) -> Double {
        guard !segments.isEmpty else { return 0.0 }
        return segments.reduce(0.0) { $0 + Double($1.depthZ) } / Double(segments.count)
    }
}
