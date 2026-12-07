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
        XCTAssertEqual(TvIcon.allCases.count, 18)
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
