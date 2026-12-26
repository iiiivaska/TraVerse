import XCTest
@testable import TraVerseDesignSystem
#if canImport(SwiftUI)
import SwiftUI
@testable import TraVerseDesignSystemCatalog
#endif
#if canImport(AppKit) && canImport(ImageIO)
import AppKit
import ImageIO
#endif

final class DesignSystemComponentTests: XCTestCase {
    #if canImport(SwiftUI)
    func testAll23ComponentsInstantiateAcrossAllThreeThemes() {
        for mode in TvThemeMode.allCases {
            let theme = TvTheme.resolve(mode)

            for state in TvPrimaryButtonState.allCases {
                let button = TvPrimaryButton(title: "Start", state: state)
                XCTAssertNotNil(button.body)
            }
            for state in TvSecondaryButtonState.allCases {
                let button = TvSecondaryButton(title: "Export", state: state)
                XCTAssertNotNil(button.body)
            }
            for role in TvRoundHudButtonRole.allCases {
                let button = TvRoundHudButton(icon: .pause, role: role, accessibilityLabel: "Action")
                XCTAssertNotNil(button.body)
            }
            for selection in TvPillSelection.allCases {
                let switcher = TvPillSwitcher(leftTitle: "A", rightTitle: "B", selection: selection)
                XCTAssertNotNil(switcher.body)
            }
            let scrubber = TvTactileScrubber(value: 0.5, valueLabel: "45 MIN")
            XCTAssertNotNil(scrubber.body)

            let headerPill = TvInverseHeaderPill(title: "EXPLORED", value: "49%")
            XCTAssertNotNil(headerPill.body)

            for accent in TvLeaderRowAccent.allCases {
                let row = TvLeaderRow(label: "DISTANCE", value: "18.4 KM", accent: accent)
                XCTAssertNotNil(row.body)
            }

            let bar = TvTopFloatingBar(
                title: "CENTER",
                actions: [
                    TvFloatingBarAction(id: "layers", icon: .layers, accessibilityLabel: "Layers"),
                    TvFloatingBarAction(id: "recenter", icon: .recenter, accessibilityLabel: "Recenter")
                ]
            )
            XCTAssertNotNil(bar.body)

            let dock = TvTactileDock {
                Text("Slot")
            }
            XCTAssertNotNil(dock.body)

            for status in TvMediaSummaryStatus.allCases {
                let card = TvMediaSummaryCard(
                    eyebrow: "READY",
                    title: "North Loop",
                    subtitle: "Morning corridor",
                    primaryMeta: "6.8 KM",
                    secondaryMeta: "CITY",
                    status: status,
                    mediaTag: "View"
                )
                XCTAssertNotNil(card.body)
            }

            let profileCard = TvProfileSummaryCard(
                title: "Gravel CF 7",
                subtitle: "Default profile",
                badgeText: "1 428 KM",
                metrics: [
                    TvProfileMetricItem(id: "a", label: "CHAIN", value: "80%", progress: 0.8, tone: .amber),
                    TvProfileMetricItem(id: "b", label: "PADS", value: "73%", progress: 0.73, tone: .green)
                ]
            )
            XCTAssertNotNil(profileCard.body)

            for state in TvDownloadRowState.allCases {
                let row = TvDownloadRowCard(
                    title: "North Sector",
                    subtitle: "68 MB",
                    actionLabel: "GO",
                    state: state,
                    progress: 0.68
                )
                XCTAssertNotNil(row.body)
            }

            for tone in TvTierBadgeTone.allCases {
                let tier = TvSelectableTierCard(
                    title: "Annual",
                    priceText: "$29.99 / yr",
                    subtitle: "Cancel anytime",
                    badgeText: "BEST",
                    badgeTone: tone,
                    isSelected: tone == .highlighted
                )
                XCTAssertNotNil(tier.body)
            }

            let maneuver = TvManeuverBanner(distanceText: "150 M", instructionText: "TURN RIGHT")
            XCTAssertNotNil(maneuver.body)

            for accent in TvMetricAccent.allCases {
                let cell = TvMetricCell(value: "14.20", unit: "KM", label: "DISTANCE", accent: accent)
                XCTAssertNotNil(cell.body)
            }

            for state in TvStatusChipState.allCases {
                let chip = TvStatusChip(label: "RECORDING", state: state)
                XCTAssertNotNil(chip.body)
            }

            let overlay = TvOverlayBadge(leadingText: "MASKED", trailingText: "© OpenStreetMap contributors")
            XCTAssertNotNil(overlay.body)

            let warning = TvWarningActionCard(
                title: "SEGMENT FLAGGED",
                message: "Tail excluded.",
                primaryActionLabel: "Keep trim",
                secondaryActionLabel: "Override"
            )
            XCTAssertNotNil(warning.body)

            for tone in TvStatusBannerTone.allCases {
                let banner = TvStatusBanner(title: "OFFLINE", message: "Local data active.", tone: tone)
                XCTAssertNotNil(banner.body)
            }

            let alert = TvAlertBanner(title: "WEAK GPS", message: "WAL active.")
            XCTAssertNotNil(alert.body)

            let empty = TvEmptyStateCard(
                eyebrow: "COLD START",
                title: "Ready to explore",
                message: "Import or start a short route.",
                primaryActionLabel: "Start",
                secondaryActionLabel: "Import"
            )
            XCTAssertNotNil(empty.body)

            for tone in TvToastTone.allCases {
                let toast = TvToast(message: "Saved locally", tone: tone)
                XCTAssertNotNil(toast.body)
            }

            let skeleton = TvLoadingSkeleton(lineCount: 4, overrideReduceMotion: true)
            XCTAssertTrue(skeleton.isMotionReduced)
            XCTAssertEqual(theme.mode, mode)
        }
    }

    func testComponentSizingMatchesFigmaDesignMetrics() {
        let sizing = TvComponentSizing(theme: .atlasLight)
        XCTAssertEqual(Double(sizing.borderMedium), 1.5, accuracy: 0.01)
        XCTAssertEqual(Double(sizing.buttonPrimaryHeight), 54.0, accuracy: 0.01)
        XCTAssertEqual(Double(sizing.buttonSecondaryHeight), 48.0, accuracy: 0.01)
        XCTAssertEqual(Double(sizing.floatingButtonSize), 48.0, accuracy: 0.01)
        XCTAssertEqual(Double(sizing.maneuverIconBox), 56.0, accuracy: 0.01)
        XCTAssertEqual(Double(sizing.alertIconBox), 40.0, accuracy: 0.01)
        XCTAssertEqual(Double(sizing.mediaSlotSize), 70.0, accuracy: 0.01)
        XCTAssertEqual(Double(sizing.grabHandleWidth), 40.0, accuracy: 0.01)
        XCTAssertEqual(Double(sizing.grabHandleHeight), 4.0, accuracy: 0.01)
        XCTAssertEqual(Double(sizing.inversePillHeight), 34.0, accuracy: 0.01)
        XCTAssertEqual(Double(sizing.progressHeight), 6.0, accuracy: 0.01)
        XCTAssertEqual(Double(sizing.sheetPeekMinHeight), 116.0, accuracy: 0.01)
        XCTAssertEqual(TvIcon.allCases.count, 46)
        for icon in TvIcon.allCases {
            XCTAssertFalse(icon.sfSymbolName.isEmpty, "Missing SF Symbol for \(icon.rawValue)")
            XCTAssertFalse(icon.sfSymbolName(filled: true).isEmpty)
            XCTAssertFalse(icon.materialSymbolName.isEmpty, "Missing Material Symbol for \(icon.rawValue)")
        }
    }

    func testMotionSpecsHoldButtonAndDetentSheetPhysics() {
        XCTAssertEqual(TvMotion.allSpringSpecs.count, 7)
        XCTAssertEqual(TvMotion.holdConfirm.durationMilliseconds, 1500)
        XCTAssertEqual(TvMotion.reduceMotionCrossfade.durationMilliseconds, 150)
        XCTAssertEqual(TvMotion.fogReveal.durationMilliseconds, 360)
        XCTAssertEqual(TvMotion.elevationScrub.durationMilliseconds, 0)
        XCTAssertEqual(TvMotion.tabSwitch.durationMilliseconds, 160)
        XCTAssertEqual(TvMotion.themeCrossfade.durationMilliseconds, 240)

        // Reduce Motion uses min(spec.duration, 150ms) so 0ms elevationScrub stays 0ms
        XCTAssertEqual(TvMotion.resolvedDurationSeconds(TvMotion.elevationScrub, reduceMotion: false), 0.0, accuracy: 0.0001)
        XCTAssertEqual(TvMotion.resolvedDurationSeconds(TvMotion.elevationScrub, reduceMotion: true), 0.0, accuracy: 0.0001)
        XCTAssertEqual(TvMotion.resolvedDurationSeconds(TvMotion.fogReveal, reduceMotion: false), 0.36, accuracy: 0.0001)
        XCTAssertEqual(TvMotion.resolvedDurationSeconds(TvMotion.fogReveal, reduceMotion: true), 0.15, accuracy: 0.0001)
        XCTAssertEqual(TvMotion.resolvedDurationSeconds(TvMotion.tabSwitch, reduceMotion: true), 0.15, accuracy: 0.0001)
        XCTAssertEqual(TvMotion.resolvedDurationSeconds(TvTimingSpec(durationSeconds: 0.08), reduceMotion: true), 0.08, accuracy: 0.0001)
        XCTAssertEqual(TvMotion.resolvedDurationSeconds(TvTimingSpec(durationSeconds: -0.1), reduceMotion: true), 0.0, accuracy: 0.0001)

        // Hold button progress, bounds exit, system cancellation, and milestone haptics
        XCTAssertEqual(TvHoldActionMath.borderOpacity(isActivelyHolding: false), 0.45, accuracy: 0.001)
        XCTAssertEqual(TvHoldActionMath.borderOpacity(isActivelyHolding: true), 1.0, accuracy: 0.001)
        XCTAssertEqual(Double(TvHoldActionMath.minimumLabelScaleFactor), 0.85, accuracy: 0.001)
        XCTAssertEqual(TvHoldActionMath.progress(elapsedSeconds: -1.0, durationSeconds: 1.5), 0.0)
        XCTAssertEqual(TvHoldActionMath.progress(elapsedSeconds: 0.75, durationSeconds: 1.5), 0.5, accuracy: 0.001)
        XCTAssertEqual(TvHoldActionMath.progress(elapsedSeconds: 2.0, durationSeconds: 1.5), 1.0)
        XCTAssertEqual(TvHoldActionMath.hapticMilestone(previousProgress: 0.30, currentProgress: 0.34), .lightImpact)
        XCTAssertEqual(TvHoldActionMath.hapticMilestone(previousProgress: 0.65, currentProgress: 0.68), .mediumImpact)
        XCTAssertEqual(TvHoldActionMath.hapticMilestone(previousProgress: 0.98, currentProgress: 1.00), .success)
        XCTAssertNil(TvHoldActionMath.hapticMilestone(previousProgress: 0.40, currentProgress: 0.50))
        XCTAssertEqual(TvHoldActionMath.discreteProgress(for: 0.2), 0.0)
        XCTAssertEqual(TvHoldActionMath.discreteProgress(for: 0.5), 1.0 / 3.0, accuracy: 0.001)

        let holdBounds = CGSize(width: 320, height: 64)
        XCTAssertTrue(TvHoldActionMath.isPointWithinHoldBounds(location: CGPoint(x: 160, y: 32), size: holdBounds))
        XCTAssertTrue(TvHoldActionMath.isPointWithinHoldBounds(location: CGPoint(x: 0, y: 0), size: holdBounds))
        XCTAssertFalse(TvHoldActionMath.isPointWithinHoldBounds(location: CGPoint(x: -1, y: 32), size: holdBounds))
        XCTAssertFalse(TvHoldActionMath.isPointWithinHoldBounds(location: CGPoint(x: 321, y: 32), size: holdBounds))
        XCTAssertFalse(TvHoldActionMath.isPointWithinHoldBounds(location: CGPoint(x: 160, y: 65), size: holdBounds))
        XCTAssertFalse(TvHoldActionMath.isPointWithinHoldBounds(location: CGPoint(x: 10, y: 10), size: .zero))
        XCTAssertTrue(TvHoldActionMath.isPointWithinHoldBounds(location: CGPoint(x: -4, y: 32), size: holdBounds, slop: 8))

        XCTAssertEqual(
            TvHoldActionMath.resolveGesturePhase(isGestureActive: false, location: CGPoint(x: 160, y: 32), boundsSize: holdBounds),
            .idle
        )
        XCTAssertEqual(
            TvHoldActionMath.resolveGesturePhase(isGestureActive: true, location: CGPoint(x: 160, y: 32), boundsSize: holdBounds),
            .insideBounds
        )
        XCTAssertEqual(
            TvHoldActionMath.resolveGesturePhase(isGestureActive: true, location: CGPoint(x: 160, y: 90), boundsSize: holdBounds),
            .outsideBounds
        )

        XCTAssertTrue(
            TvHoldActionMath.shouldContinueHold(
                isGestureActive: true,
                enabled: true,
                hasConfirmedCurrentGesture: false,
                location: CGPoint(x: 160, y: 32),
                boundsSize: holdBounds
            )
        )
        // System cancellation resets active state -> hold must stop
        XCTAssertFalse(
            TvHoldActionMath.shouldContinueHold(
                isGestureActive: false,
                enabled: true,
                hasConfirmedCurrentGesture: false,
                location: CGPoint(x: 160, y: 32),
                boundsSize: holdBounds
            )
        )
        // Dragging finger outside button bounds -> hold must cancel immediately
        XCTAssertFalse(
            TvHoldActionMath.shouldContinueHold(
                isGestureActive: true,
                enabled: true,
                hasConfirmedCurrentGesture: false,
                location: CGPoint(x: 160, y: -12),
                boundsSize: holdBounds
            )
        )
        // Disabling button mid-hold -> hold must cancel immediately
        XCTAssertFalse(
            TvHoldActionMath.shouldContinueHold(
                isGestureActive: true,
                enabled: false,
                hasConfirmedCurrentGesture: false,
                location: CGPoint(x: 160, y: 32),
                boundsSize: holdBounds
            )
        )
        // Keeping finger down after confirmation -> must not re-trigger
        XCTAssertFalse(
            TvHoldActionMath.shouldContinueHold(
                isGestureActive: true,
                enabled: true,
                hasConfirmedCurrentGesture: true,
                location: CGPoint(x: 160, y: 32),
                boundsSize: holdBounds
            )
        )

        // 3-detent map sheet height & velocity snap physics
        let container = 844.0
        let peekMin = 116.0
        let peekH = TvMapDetentMetrics.height(for: .peek, containerHeight: container, peekMinHeight: peekMin)
        let halfH = TvMapDetentMetrics.height(for: .half, containerHeight: container, peekMinHeight: peekMin)
        let fullH = TvMapDetentMetrics.height(for: .full, containerHeight: container, peekMinHeight: peekMin)
        XCTAssertGreaterThanOrEqual(peekH, peekMin)
        XCTAssertLessThan(peekH, halfH)
        XCTAssertLessThan(halfH, fullH)
        XCTAssertEqual(
            TvMapDetentMetrics.bottomMapPadding(for: .full, containerHeight: container, peekMinHeight: peekMin),
            halfH,
            accuracy: 0.01
        )
        XCTAssertEqual(
            TvMapDetentMetrics.resolveNextDetent(current: .peek, dragTranslationY: -20, velocityY: -600, containerHeight: container, peekMinHeight: peekMin),
            .half
        )
        XCTAssertEqual(
            TvMapDetentMetrics.resolveNextDetent(current: .full, dragTranslationY: 20, velocityY: 600, containerHeight: container, peekMinHeight: peekMin),
            .half
        )
        XCTAssertEqual(
            TvMapDetentMetrics.resolveNextDetent(current: .peek, dragTranslationY: -300, velocityY: 0, containerHeight: container, peekMinHeight: peekMin),
            .half
        )

        // Instantiate new components across all 9 preset x mode themes (enabled and disabled)
        for preset in TvVisualPreset.allCases {
            for mode in TvThemeMode.allCases {
                let theme = TvTheme.resolve(preset: preset, mode: mode)
                let hold = TvHoldActionButton(title: "Hold to finish", overrideReduceMotion: true)
                XCTAssertTrue(hold.isMotionReduced)
                XCTAssertNotNil(hold.body)
                let disabledHold = TvHoldActionButton(title: "Hold to finish", enabled: false)
                XCTAssertNotNil(disabledHold.body)
                let sheet = TvMapDetentSheet(detent: .constant(.peek), containerHeight: 844) { _ in
                    Text("Sheet")
                }
                XCTAssertNotNil(sheet.body)
                XCTAssertEqual(theme.preset, preset)
                if mode == .atlasDark {
                    XCTAssertEqual(theme.rawColors.inkOnAccent.hex, "#061021")
                } else {
                    XCTAssertEqual(theme.rawColors.inkOnAccent.hex, "#FFFFFF")
                }
                if preset == .obsidian && mode == .atlasDark {
                    XCTAssertEqual(theme.rawColors.accentPrimary.hex, "#4F95FF")
                    XCTAssertEqual(theme.rawColors.accentPrimaryPressed.hex, "#3A80EB")
                    XCTAssertEqual(theme.mapFog.land.hex, "#0D121D")
                    XCTAssertEqual(theme.mapFog.forest.hex, "#0D1F1A")
                    XCTAssertEqual(theme.mapFog.roadMotorway.hex, "#33415C")
                    XCTAssertEqual(theme.mapFog.roadPrimary.hex, "#28344B")
                    XCTAssertEqual(theme.mapFog.roadMajor.hex, "#212C40")
                    XCTAssertEqual(theme.mapFog.water.hex, "#0C2038")
                    XCTAssertEqual(theme.mapFog.waterStroke.hex, "#245180")
                    XCTAssertEqual(theme.mapFog.labelPrimary.hex, "#E6ECF5")
                    XCTAssertEqual(theme.mapFog.labelWater.hex, "#76BCEF")
                    XCTAssertEqual(theme.mapFog.labelHalo.hex, "#090B10EB")
                    XCTAssertEqual(theme.mapFog.fogFill.hex, "#0509145C")
                    XCTAssertEqual(theme.mapFog.fogCloudMacro.hex, "#7492C4ED")
                    XCTAssertEqual(theme.mapFog.fogCloudWisp.hex, "#5272A8AD")
                    XCTAssertEqual(theme.mapFog.fogCloudRim.hex, "#46618F52")
                    XCTAssertEqual(theme.mapFog.fogFrontier.hex, "#2DD4BFE0")
                    XCTAssertEqual(theme.mapFog.fogGlow.hex, "#2DD4BF3D")
                    XCTAssertEqual(theme.mapFog.routePrimary.hex, "#5CA0FF")
                }
                if preset == .alabaster && mode == .atlasLight {
                    XCTAssertEqual(theme.mapFog.land.hex, "#F5F3EE")
                    XCTAssertEqual(theme.mapFog.forest.hex, "#B8D8BD")
                    XCTAssertEqual(theme.mapFog.roadMotorway.hex, "#F9E5B7")
                    XCTAssertEqual(theme.mapFog.roadMotorwayCasing.hex, "#D6BC85")
                    XCTAssertEqual(theme.mapFog.labelPrimary.hex, "#161E29")
                    XCTAssertEqual(theme.mapFog.fogFill.hex, "#D8E4F438")
                    XCTAssertEqual(theme.mapFog.fogCloudMacro.hex, "#FFFFFFF5")
                    XCTAssertEqual(theme.mapFog.fogCloudWisp.hex, "#F4F8FDB8")
                    XCTAssertEqual(theme.mapFog.fogCloudRim.hex, "#FFFFFF57")
                    XCTAssertEqual(theme.mapFog.fogFrontier.hex, "#D9531EDB")
                    XCTAssertEqual(theme.mapFog.fogGlow.hex, "#E05A2233")
                }
                if preset == .alpine && mode == .atlasLight {
                    XCTAssertEqual(theme.mapFog.land.hex, "#F2EFE5")
                    XCTAssertEqual(theme.mapFog.forest.hex, "#A6CBA3")
                    XCTAssertEqual(theme.mapFog.water.hex, "#98C9DF")
                    XCTAssertEqual(theme.mapFog.roadMotorwayCasing.hex, "#CEAF6B")
                    XCTAssertEqual(theme.mapFog.labelPrimary.hex, "#101C17")
                    XCTAssertEqual(theme.mapFog.fogFill.hex, "#D6E2D936")
                    XCTAssertEqual(theme.mapFog.fogCloudMacro.hex, "#FFFDF7F2")
                    XCTAssertEqual(theme.mapFog.fogCloudWisp.hex, "#F0F5EEB3")
                    XCTAssertEqual(theme.mapFog.fogCloudRim.hex, "#F7FAF552")
                    XCTAssertEqual(theme.mapFog.fogFrontier.hex, "#C85A17E0")
                    XCTAssertEqual(theme.mapFog.fogGlow.hex, "#D4652238")
                }
                if mode == .sunlightHud {
                    XCTAssertEqual(theme.rawColors.canvas.hex, "#FFFFFF")
                    XCTAssertEqual(theme.rawColors.inkPrimary.hex, "#000000")
                    XCTAssertEqual(theme.rawColors.accentPrimary.hex, "#002A80")
                    XCTAssertEqual(theme.mapFog.land.hex, "#FFFFFF")
                    XCTAssertEqual(theme.mapFog.fogFill.hex, "#D5DCE694")
                    XCTAssertEqual(theme.mapFog.fogFrontier.hex, "#002A80")
                }
            }
        }
    }

    func testHoldButtonAndPresetWcagContrastAcrossAllNineThemes() {
        func linearize(_ channel: Double) -> Double {
            channel <= 0.03928 ? channel / 12.92 : pow((channel + 0.055) / 1.055, 2.4)
        }
        func luminance(_ c: TvColorRGBA) -> Double {
            0.2126 * linearize(c.red) + 0.7152 * linearize(c.green) + 0.0722 * linearize(c.blue)
        }
        func composite(_ fg: TvColorRGBA, over bg: TvColorRGBA) -> TvColorRGBA {
            let a = fg.alpha
            return TvColorRGBA(
                red: fg.red * a + bg.red * (1.0 - a),
                green: fg.green * a + bg.green * (1.0 - a),
                blue: fg.blue * a + bg.blue * (1.0 - a),
                alpha: 1.0,
                hex: "#COMPOSITED"
            )
        }
        func contrast(_ a: TvColorRGBA, _ b: TvColorRGBA) -> Double {
            let l1 = max(luminance(a), luminance(b))
            let l2 = min(luminance(a), luminance(b))
            return (l1 + 0.05) / (l2 + 0.05)
        }

        for preset in TvVisualPreset.allCases {
            for mode in TvThemeMode.allCases {
                let theme = TvTheme.resolve(preset: preset, mode: mode)
                let restingBg = composite(theme.rawColors.accentPrimaryTint, over: theme.rawColors.surfaceHudBase)
                let restingRatio = contrast(theme.rawColors.inkPrimary, restingBg)
                XCTAssertGreaterThanOrEqual(
                    restingRatio,
                    10.0,
                    "Resting TvHoldActionButton contrast failed for \(preset.rawValue)/\(mode.rawValue)"
                )

                let onAccentMin = mode == .sunlightHud ? 12.0 : 4.8
                let onAccentPressedMin = mode == .sunlightHud ? 12.0 : 4.5
                let onAccentRatio = contrast(theme.rawColors.inkOnAccent, theme.rawColors.accentPrimary)
                XCTAssertGreaterThanOrEqual(
                    onAccentRatio,
                    onAccentMin,
                    "TvPrimaryButton/TvRoundHudButton/TvTierBadge inkOnAccent on accentPrimary failed for \(preset.rawValue)/\(mode.rawValue)"
                )
                XCTAssertGreaterThanOrEqual(
                    contrast(theme.rawColors.inkOnAccent, theme.rawColors.accentPrimaryPressed),
                    onAccentPressedMin,
                    "TvPrimaryButton pressed inkOnAccent on accentPrimaryPressed failed for \(preset.rawValue)/\(mode.rawValue)"
                )
                XCTAssertGreaterThanOrEqual(
                    contrast(theme.rawColors.hudManeuverInk, theme.rawColors.hudManeuverBg),
                    onAccentMin,
                    "TvManeuverBanner hudManeuverInk on hudManeuverBg failed for \(preset.rawValue)/\(mode.rawValue)"
                )
                XCTAssertGreaterThanOrEqual(
                    contrast(theme.rawColors.hudManeuverArrow, theme.rawColors.hudManeuverBg),
                    onAccentMin,
                    "TvManeuverBanner hudManeuverArrow on hudManeuverBg failed for \(preset.rawValue)/\(mode.rawValue)"
                )
                if mode == .atlasDark {
                    XCTAssertGreaterThanOrEqual(
                        contrast(theme.rawColors.accentAmber, theme.rawColors.surfacePrimary),
                        7.0,
                        "Dark accentAmber on surfacePrimary failed for \(preset.rawValue)/\(mode.rawValue)"
                    )
                } else {
                    XCTAssertGreaterThanOrEqual(
                        contrast(theme.rawColors.accentAmberInk, theme.rawColors.accentAmberTint),
                        12.0,
                        "accentAmberInk on accentAmberTint failed for \(preset.rawValue)/\(mode.rawValue)"
                    )
                }

                let secondaryMin = mode == .sunlightHud ? 12.0 : 7.0
                XCTAssertGreaterThanOrEqual(
                    contrast(theme.rawColors.inkSecondary, theme.rawColors.surfaceBase),
                    secondaryMin,
                    "inkSecondary on surfaceBase failed for \(preset.rawValue)/\(mode.rawValue)"
                )

                let labelHaloBg = composite(theme.mapFog.labelHalo, over: theme.mapFog.ground)
                XCTAssertGreaterThanOrEqual(
                    contrast(theme.mapFog.labelPrimary, labelHaloBg),
                    7.0,
                    "map.labelPrimary vs map.labelHalo failed for \(preset.rawValue)/\(mode.rawValue)"
                )
                XCTAssertGreaterThanOrEqual(
                    contrast(theme.mapFog.labelSecondary, labelHaloBg),
                    4.5,
                    "map.labelSecondary vs map.labelHalo failed for \(preset.rawValue)/\(mode.rawValue)"
                )
                XCTAssertGreaterThanOrEqual(
                    contrast(theme.mapFog.labelWater, labelHaloBg),
                    4.5,
                    "map.labelWater vs map.labelHalo failed for \(preset.rawValue)/\(mode.rawValue)"
                )
                XCTAssertGreaterThanOrEqual(
                    contrast(theme.mapFog.labelPark, labelHaloBg),
                    4.5,
                    "map.labelPark vs map.labelHalo failed for \(preset.rawValue)/\(mode.rawValue)"
                )
                XCTAssertGreaterThanOrEqual(
                    contrast(theme.mapFog.labelTransit, labelHaloBg),
                    4.5,
                    "map.labelTransit vs map.labelHalo failed for \(preset.rawValue)/\(mode.rawValue)"
                )
            }
        }
        XCTAssertEqual(MemoryLayout<TvTheme>.size, MemoryLayout<AnyObject>.size)
        XCTAssertEqual(MemoryLayout<TvMapFogTokens>.size, MemoryLayout<AnyObject>.size)
    }

    func testSunlightAndReduceTransparencyForceOpaqueDockAndFloatingSurfaces() {
        let sunlightRecipe = TvGlassSurfaceRecipe.resolve(
            themeMode: .sunlightHud,
            preference: .ios26Glass,
            reduceTransparency: false
        )
        XCTAssertTrue(sunlightRecipe.requiresOpaqueBacking)
        XCTAssertEqual(sunlightRecipe.tintOpacity, 1.0, accuracy: 0.001)

        let reduceRecipe = TvGlassSurfaceRecipe.resolve(
            themeMode: .atlasDark,
            preference: .ios26Glass,
            reduceTransparency: true
        )
        XCTAssertTrue(reduceRecipe.requiresOpaqueBacking)
        XCTAssertEqual(reduceRecipe.tintOpacity, 1.0, accuracy: 0.001)
    }

    func testAmberMetricAndLeaderRowTextMeetsHighContrastAcrossAllThemes() {
        func linearize(_ channel: Double) -> Double {
            channel <= 0.03928 ? channel / 12.92 : pow((channel + 0.055) / 1.055, 2.4)
        }
        func luminance(_ c: TvColorRGBA) -> Double {
            0.2126 * linearize(c.red) + 0.7152 * linearize(c.green) + 0.0722 * linearize(c.blue)
        }
        func contrast(_ a: TvColorRGBA, _ b: TvColorRGBA) -> Double {
            let l1 = max(luminance(a), luminance(b))
            let l2 = min(luminance(a), luminance(b))
            return (l1 + 0.05) / (l2 + 0.05)
        }

        for mode in TvThemeMode.allCases {
            let theme = TvTheme.resolve(mode)
            let metricText = TvProfileSummaryCard.resolvedMetricTextColor(for: .amber, theme: theme)
            let leaderText = TvLeaderRow.resolvedValueColor(for: .amber, theme: theme)
            let mediaEyebrow = TvMediaSummaryCard<TvDefaultMediaPlaceholder>.resolvedEyebrowColor(for: .downloading, theme: theme)
            let backing = mode == .atlasDark ? theme.rawColors.surfaceDock : theme.rawColors.accentAmberTint
            let mediaBacking = mode == .atlasDark ? theme.rawColors.surfaceCard : theme.rawColors.accentAmberTint

            XCTAssertGreaterThanOrEqual(
                contrast(metricText, backing),
                7.0,
                "Amber profile metric text contrast failed in \(mode.rawValue)"
            )
            XCTAssertGreaterThanOrEqual(
                contrast(leaderText, backing),
                7.0,
                "Amber leader row value contrast failed in \(mode.rawValue)"
            )
            XCTAssertGreaterThanOrEqual(
                contrast(mediaEyebrow, mediaBacking),
                7.0,
                "Amber downloading eyebrow contrast failed in \(mode.rawValue)"
            )
        }
    }

    func testHudTypographyClampsUnder200PercentDynamicType() {
        let typo = TvTypographyTokens.standard
        XCTAssertEqual(
            Double(typo.displayHudManeuver.effectiveFontSize(for: .accessibility3)),
            36.0 * 1.30,
            accuracy: 0.01
        )
        XCTAssertEqual(
            Double(typo.monoMetricXl.effectiveFontSize(for: .accessibility3)),
            30.0 * 1.35,
            accuracy: 0.01
        )
        XCTAssertGreaterThan(
            Double(typo.bodyRegular.effectiveFontSize(for: .accessibility3)),
            Double(typo.bodyRegular.fontSize) * 1.9
        )
    }

    #if os(macOS) && canImport(AppKit) && canImport(ImageIO)
    @MainActor
    func testExportCatalogSnapshotsWhenEnabled() throws {
        guard let dirPath = ProcessInfo.processInfo.environment["TV_EXPORT_CATALOG_SNAPSHOTS_DIR"],
              !dirPath.isEmpty else {
            return
        }

        let outputDir = URL(fileURLWithPath: dirPath, isDirectory: true)
        try FileManager.default.createDirectory(at: outputDir, withIntermediateDirectories: true)

        let presets: [(String, TvThemeMode, TvCatalogLocalePreset, DynamicTypeSize, String)] = [
            ("atlas-light.png", .atlasLight, .ru, .large, "ATLAS LIGHT · 100% · 23 TV* COMPONENTS"),
            ("atlas-dark.png", .atlasDark, .ru, .large, "ATLAS DARK · 100% · 23 TV* COMPONENTS"),
            ("sunlight-hud.png", .sunlightHud, .ru, .large, "SUNLIGHT HUD · OPAQUE · 23 TV* COMPONENTS"),
            ("ru-de-200pct.png", .atlasLight, .ruDeStress, .accessibility3, "RU/DE STRESS · 200% DYNAMIC TYPE")
        ]

        for (filename, mode, locale, dynamicType, banner) in presets {
            let theme = TvTheme.resolve(mode)
            let board = TvDesignSystemShowcaseBoard(
                mode: mode,
                surfacePreference: .opaqueFallback,
                reduceTransparency: mode == .sunlightHud,
                localePreset: locale
            )
            let snapshotView = VStack(alignment: .leading, spacing: theme.metrics.spacingXl) {
                TvInverseHeaderPill(title: banner, value: "V0.2.0")
                board.twoColumnBody
            }
            .padding(theme.metrics.safeAreaSide)
            .background(theme.colors.surfaceBase)
            .tvTheme(theme)
            .dynamicTypeSize(dynamicType)
            .transaction { transaction in
                transaction.disablesAnimations = true
            }

            let renderer = ImageRenderer(content: snapshotView)
            renderer.proposedSize = ProposedViewSize(width: CGFloat(840), height: nil)
            renderer.scale = 2.0

            guard let cgImage = renderer.cgImage else {
                XCTFail("Failed to render snapshot \(filename)")
                continue
            }

            let destinationURL = outputDir.appendingPathComponent(filename)
            guard let destination = CGImageDestinationCreateWithURL(
                destinationURL as CFURL,
                "public.png" as CFString,
                1,
                nil
            ) else {
                XCTFail("Failed to create PNG destination for \(filename)")
                continue
            }
            CGImageDestinationAddImage(destination, cgImage, nil)
            XCTAssertTrue(CGImageDestinationFinalize(destination), "Failed to write \(filename)")
        }
    }
    #endif
    #endif
}
