import XCTest
@testable import TraVerseDesignSystem
#if canImport(SwiftUI)
import SwiftUI
@testable import TraVerseDesignSystemCatalog
#endif

final class DesignSystemTokenTests: XCTestCase {
    func testFigmaMetadataAndVariableCount() {
        XCTAssertEqual(TvTheme.figmaFileId, "qUk9Mi2T6aDBg2O11pd6We")
        XCTAssertEqual(TvTheme.figmaChangelogRev, "rev-008")
        XCTAssertEqual(TvTheme.totalVariableCount, 235)
    }

    func testAllThreeThemePresetsMatchFigmaSpecHexValues() {
        let light = TvTheme.resolve(.atlasLight)
        XCTAssertEqual(light.rawColors.surfaceBase.hex, "#F7F8FA")
        XCTAssertEqual(light.rawColors.surfaceDock.hex, "#FFFFFF")
        XCTAssertEqual(light.rawColors.surfaceCard.hex, "#F1F3F6")
        XCTAssertEqual(light.rawColors.surfaceAtlasDock.hex, "#FCFBF8")
        XCTAssertEqual(light.rawColors.surfaceAtlasCard.hex, "#F2EEE5")
        XCTAssertEqual(light.rawColors.borderAtlasSubtle.hex, "#DDD5C5")
        XCTAssertEqual(light.rawColors.inkPrimary.hex, "#111317")
        XCTAssertEqual(light.rawColors.inkSecondary.hex, "#434B59")
        XCTAssertEqual(light.rawColors.inkMuted.hex, "#5D6675")
        XCTAssertEqual(light.rawColors.accentAmber.hex, "#F5A600")
        XCTAssertEqual(light.rawColors.hudManeuverBg.hex, "#FFB81C")
        XCTAssertEqual(light.rawColors.hudManeuverInk.hex, "#0A0C0F")
        XCTAssertEqual(light.rawColors.hudTimerRed.hex, "#D92D20")
        XCTAssertEqual(light.rawColors.hudMetricAccent.hex, "#C87D00")
        XCTAssertEqual(light.mapFog.fog.hex, "#DFD9CCC7")
        XCTAssertEqual(light.mapFog.ground.hex, "#F3EFE6")
        XCTAssertEqual(light.mapFog.frontierStroke.hex, "#D98B00")
        XCTAssertEqual(light.mapFog.frontierHalo.hex, "#F5A6002E")
        XCTAssertEqual(light.mapFog.plannedRoute.hex, "#D97706")
        XCTAssertEqual(light.mapFog.hexInteriorOpacity, 0.0)
        XCTAssertEqual(light.mapFog.privacyZone.hex, "#7C3AED38")

        let dark = TvTheme.resolve(.atlasDark)
        XCTAssertEqual(dark.rawColors.surfaceBase.hex, "#0A0C0F")
        XCTAssertEqual(dark.rawColors.surfaceDock.hex, "#16191F")
        XCTAssertEqual(dark.rawColors.surfaceCard.hex, "#1E222A")
        XCTAssertEqual(dark.rawColors.surfaceAtlasDock.hex, "#141A24")
        XCTAssertEqual(dark.rawColors.surfaceAtlasCard.hex, "#1C2432")
        XCTAssertEqual(dark.rawColors.borderAtlasSubtle.hex, "#2A3548")
        XCTAssertEqual(dark.rawColors.inkPrimary.hex, "#F7F8FA")
        XCTAssertEqual(dark.rawColors.accentAmber.hex, "#FFB81C")
        XCTAssertEqual(dark.rawColors.hudTimerRed.hex, "#FF5A4E")
        XCTAssertEqual(dark.mapFog.fog.hex, "#090D14D6")
        XCTAssertEqual(dark.mapFog.ground.hex, "#121821")
        XCTAssertEqual(dark.mapFog.frontierStroke.hex, "#FFB81C")
        XCTAssertEqual(dark.mapFog.frontierHalo.hex, "#FFB81C3D")
        XCTAssertEqual(dark.mapFog.hexInteriorOpacity, 0.0)
        XCTAssertEqual(dark.mapFog.privacyZone.hex, "#A78BFA47")

        let sunlight = TvTheme.resolve(.sunlightHud)
        XCTAssertEqual(sunlight.rawColors.surfaceBase.hex, "#FFFFFF")
        XCTAssertEqual(sunlight.rawColors.surfaceDock.hex, "#FFFFFF")
        XCTAssertEqual(sunlight.rawColors.surfaceAtlasDock.hex, "#FFFFFF")
        XCTAssertEqual(sunlight.rawColors.surfaceAtlasCard.hex, "#F2EEE5")
        XCTAssertEqual(sunlight.rawColors.inkPrimary.hex, "#0A0C0F")
        XCTAssertEqual(sunlight.rawColors.inkSecondary.hex, "#2A2F3A")
        XCTAssertEqual(sunlight.rawColors.inkMuted.hex, "#434B59")
        XCTAssertEqual(sunlight.rawColors.accentAmber.hex, "#F5A600")
        XCTAssertEqual(sunlight.mapFog.fog.hex, "#DFD9CCBD")
        XCTAssertEqual(sunlight.mapFog.hexInteriorOpacity, 0.0)
    }

    func testSunlightHudSurfacesAreStrictlyOpaque() {
        let sunlight = TvTheme.sunlightHud
        XCTAssertTrue(sunlight.isOpaqueSurfaceRequired)
        for surface in sunlight.rawColors.surfaceValues {
            XCTAssertEqual(
                surface.value.alpha,
                1.0,
                accuracy: 0.0001,
                "SunlightHUD surface '\(surface.name)' must be strictly opaque"
            )
        }
        XCTAssertEqual(sunlight.rawColors.accentAmber.alpha, 1.0, accuracy: 0.0001)
    }

    func testMetricsAndErgonomicMinimums() {
        let metrics = TvMetricTokens.standard
        XCTAssertEqual(metrics.spacingXs, 4.0)
        XCTAssertEqual(metrics.spacing3xl, 32.0)
        XCTAssertEqual(metrics.radiusSm, 8.0)
        XCTAssertEqual(metrics.radiusPill, 999.0)
        XCTAssertEqual(metrics.touchMin, 44.0)
        XCTAssertEqual(metrics.touchHudSecondary, 52.0)
        XCTAssertEqual(metrics.touchHudPrimary, 64.0)
        XCTAssertEqual(metrics.safeAreaTop, 59.0)
        XCTAssertEqual(metrics.safeAreaBottom, 34.0)
        XCTAssertEqual(metrics.safeAreaSide, 20.0)
    }

    func testTypographyAndHudDynamicTypeCap() {
        let typo = TvTypographyTokens.standard
        XCTAssertEqual(typo.fontFamilyDisplay, "Oswald")
        XCTAssertEqual(typo.fontFamilyMono, "JetBrains Mono")
        XCTAssertEqual(typo.fontFamilyUi, "Inter")
        XCTAssertEqual(typo.displayHudManeuver.hudDynamicTypeMaxScale, 1.30)
        XCTAssertEqual(typo.displayHudSpeed.fontSize, 58.0)
        XCTAssertEqual(typo.displayHudSpeed.lineHeight, 60.0)
        XCTAssertEqual(typo.displayHudSpeed.hudDynamicTypeMaxScale, 1.25)
        XCTAssertTrue(typo.displayHudSpeed.tabularNums)
        XCTAssertEqual(typo.displayHero.hudDynamicTypeMaxScale, 1.35)
        XCTAssertEqual(typo.monoMetricXl.hudDynamicTypeMaxScale, 1.35)
        XCTAssertEqual(typo.monoMetricMd.hudDynamicTypeMaxScale, 1.40)
        XCTAssertNil(typo.bodyRegular.hudDynamicTypeMaxScale)
        XCTAssertTrue(typo.monoMetricXl.tabularNums)
        XCTAssertTrue(typo.monoMetricXl.slashedZero)

        #if canImport(SwiftUI)
        // Behavioral verification: each HUD style enforces its exact numeric cap
        // 1) Display/HUDManeuver (36pt, cap 1.30): capped already at .xxxLarge (1.35 -> 1.30 = 46.8pt)
        XCTAssertEqual(Double(typo.displayHudManeuver.effectiveFontSize(for: .large)), 36.0, accuracy: 0.01)
        XCTAssertEqual(Double(typo.displayHudManeuver.effectiveFontSize(for: .xxxLarge)), 36.0 * 1.30, accuracy: 0.01)
        XCTAssertEqual(Double(typo.displayHudManeuver.effectiveFontSize(for: .accessibility3)), 36.0 * 1.30, accuracy: 0.01)

        // 2) Display/Hero (42pt, cap 1.35): scales to 1.35 at .xxxLarge and stays capped at .accessibility3 (2.00)
        XCTAssertEqual(Double(typo.displayHero.effectiveFontSize(for: .xxxLarge)), 42.0 * 1.35, accuracy: 0.01)
        XCTAssertEqual(Double(typo.displayHero.effectiveFontSize(for: .accessibility3)), 42.0 * 1.35, accuracy: 0.01)

        // 3) Mono/MetricMD (20pt, cap 1.40): still scales freely at .xxxLarge (1.35 -> 27.0pt), caps at 1.40 (28.0pt) under 200%
        XCTAssertEqual(Double(typo.monoMetricMd.effectiveFontSize(for: .xxxLarge)), 20.0 * 1.35, accuracy: 0.01)
        XCTAssertEqual(Double(typo.monoMetricMd.effectiveFontSize(for: .accessibility3)), 20.0 * 1.40, accuracy: 0.01)

        // 4) Body/Regular (14pt, uncapped): scales cleanly to 200% (28.0pt)
        XCTAssertEqual(Double(typo.bodyRegular.effectiveFontSize(for: .accessibility3)), 14.0 * 2.00, accuracy: 0.01)

        // 5) Mutating hudDynamicTypeMaxScale changes the resulting capped size directly
        let tighterCap = TvTextStyleToken(
            figmaStyle: "Display/HUDManeuver",
            fontFamily: "Oswald",
            fontWeight: 700,
            fontSize: 36.0,
            lineHeight: 38.0,
            letterSpacing: 0.0,
            tabularNums: true,
            slashedZero: false,
            uppercase: true,
            relativeStyle: .title,
            hudDynamicTypeMaxScale: 1.15
        )
        XCTAssertEqual(Double(tighterCap.effectiveFontSize(for: .accessibility3)), 36.0 * 1.15, accuracy: 0.01)
        #endif
    }

    func testSurfaceGlassRecipeEnforcesOpaqueFallbackForSunlightAndReduceTransparency() {
        let sunlightGlass = TvGlassSurfaceRecipe.resolve(
            themeMode: .sunlightHud,
            preference: .ios26Glass,
            reduceTransparency: false
        )
        XCTAssertEqual(sunlightGlass.resolvedMode, .opaqueFallback)
        XCTAssertTrue(sunlightGlass.requiresOpaqueBacking)

        let reduceTrans = TvGlassSurfaceRecipe.resolve(
            themeMode: .atlasLight,
            preference: .ios26Glass,
            reduceTransparency: true
        )
        XCTAssertEqual(reduceTrans.resolvedMode, .opaqueFallback)
        XCTAssertTrue(reduceTrans.requiresOpaqueBacking)

        let normalGlass = TvGlassSurfaceRecipe.resolve(
            themeMode: .atlasDark,
            preference: .ios26Glass,
            reduceTransparency: false
        )
        XCTAssertEqual(normalGlass.resolvedMode, .ios26Glass)
        XCTAssertFalse(normalGlass.requiresOpaqueBacking)

        let legacyMaterial = TvGlassSurfaceRecipe.resolve(
            themeMode: .atlasLight,
            preference: .iosLegacyMaterial,
            reduceTransparency: false
        )
        XCTAssertEqual(legacyMaterial.resolvedMode, .iosLegacyMaterial)
        XCTAssertFalse(legacyMaterial.requiresOpaqueBacking)
    }

    #if canImport(SwiftUI)
    func testCatalogViewInstantiatesAcrossAllThemesAndAccessibilityModes() {
        for mode in TvThemeMode.allCases {
            for pref in TvSurfaceGlassPreference.allCases {
                let catalog = TvDesignSystemCatalogView(
                    initialMode: mode,
                    initialSurfacePreference: pref,
                    forceReduceTransparency: mode == .sunlightHud,
                    initialDynamicTypePreset: .accessibility200
                )
                XCTAssertEqual(catalog.activeTheme.mode, mode)
                if mode == .sunlightHud {
                    XCTAssertTrue(catalog.resolvedGlassRecipe.requiresOpaqueBacking)
                }
            }
        }
    }
    #endif

    func testTokenAggregatesStayPointerSizedToPreventIosDebugStackOverflow() {
        let pointerSize = MemoryLayout<AnyObject>.size
        XCTAssertEqual(MemoryLayout<TvTheme>.size, pointerSize)
        XCTAssertEqual(MemoryLayout<TvColorRGBATokens>.size, pointerSize)
        XCTAssertEqual(MemoryLayout<TvMetricTokens>.size, pointerSize)
        XCTAssertEqual(MemoryLayout<TvTypographyTokens>.size, pointerSize)
        XCTAssertEqual(MemoryLayout<TvElevationTokens>.size, pointerSize)
        XCTAssertEqual(MemoryLayout<TvMapFogTokens>.size, pointerSize)
        #if canImport(SwiftUI)
        XCTAssertEqual(MemoryLayout<TvColorTokens>.size, pointerSize)
        #endif

        let reconstructed = TvTheme(
            mode: .atlasLight,
            rawColors: TvTheme.atlasLight.rawColors,
            metrics: .standard,
            typography: .standard,
            elevation: TvTheme.atlasLight.elevation
        )
        XCTAssertEqual(reconstructed, TvTheme.atlasLight)
        XCTAssertNotEqual(TvTheme.atlasLight, TvTheme.atlasDark)
        XCTAssertNotEqual(TvTheme.atlasDark, TvTheme.sunlightHud)
        XCTAssertEqual(Set([TvMetricTokens.standard, TvTheme.atlasLight.metrics]).count, 1)
        XCTAssertEqual(Set([TvTypographyTokens.standard, TvTheme.atlasDark.typography]).count, 1)
    }

    func testVisualPresetsResolveAllNineCombinationsWithValidHexAndOpaqueSunlightHud() {
        XCTAssertEqual(TvVisualPreset.allCases, [.cube, .horizon, .vice])

        let cubeDay = TvTheme.resolve(preset: .cube, mode: .atlasLight)
        XCTAssertEqual(cubeDay.preset, .cube)
        XCTAssertEqual(cubeDay.mode, .atlasLight)
        XCTAssertFalse(cubeDay.isDarkAppearance)
        XCTAssertEqual(cubeDay.rawColors.surfaceBase.hex, "#F5F4EF")
        XCTAssertEqual(cubeDay.rawColors.inkPrimary.hex, "#141619")
        XCTAssertEqual(cubeDay.rawColors.accentPrimary.hex, "#D92D20")
        XCTAssertEqual(cubeDay.mapFog.plannedRoute.hex, "#D92D20")
        XCTAssertEqual(cubeDay.mapFog.routeCasing.hex, "#FFFFFF")
        XCTAssertTrue(cubeDay.mapFog.routeSolid)
        XCTAssertEqual(cubeDay.mapFog.hexInteriorOpacity, 0.0)
        XCTAssertEqual(cubeDay.rawColors.wearOk.hex, "#16A34A")
        XCTAssertEqual(cubeDay.rawColors.wearSoon.hex, "#D97706")
        XCTAssertEqual(cubeDay.rawColors.wearOverdue.hex, "#D92D20")

        let horizonDay = TvTheme.resolve(preset: .horizon, mode: .atlasLight)
        XCTAssertEqual(horizonDay.rawColors.surfaceBase.hex, "#F7F5EE")
        XCTAssertEqual(horizonDay.rawColors.inkPrimary.hex, "#16201C")
        XCTAssertEqual(horizonDay.mapFog.plannedRoute.hex, "#0F62FE")
        XCTAssertEqual(horizonDay.mapFog.routeCasing.hex, "#FFFFFF")
        XCTAssertEqual(horizonDay.mapFog.frontierStroke.hex, "#D95D39")

        let viceDark = TvTheme.resolve(preset: .vice, mode: .atlasDark)
        XCTAssertTrue(viceDark.isDarkAppearance)
        XCTAssertEqual(viceDark.rawColors.surfaceBase.hex, "#0D111A")
        XCTAssertEqual(viceDark.mapFog.plannedRoute.hex, "#FF3B8B")
        XCTAssertEqual(viceDark.mapFog.routeCasing.hex, "#0A0D14")
        XCTAssertEqual(viceDark.mapFog.frontierStroke.hex, "#F5A623")

        for preset in TvVisualPreset.allCases {
            for mode in TvThemeMode.allCases {
                let resolved = TvTheme.resolve(preset: preset, mode: mode)
                XCTAssertEqual(resolved.preset, preset)
                XCTAssertEqual(resolved.mode, mode)
                XCTAssertEqual(resolved.mapFog.hexInteriorOpacity, 0.0)
                XCTAssertTrue(resolved.mapFog.routeSolid)
                XCTAssertEqual(resolved.rawColors.surfaceHudBase.alpha, 1.0, accuracy: 0.0001)
                XCTAssertEqual(resolved.rawColors.surfaceHudCard.alpha, 1.0, accuracy: 0.0001)
                if mode == .sunlightHud {
                    XCTAssertTrue(resolved.isOpaqueSurfaceRequired)
                    for surface in resolved.rawColors.surfaceValues {
                        XCTAssertEqual(
                            surface.value.alpha,
                            1.0,
                            accuracy: 0.0001,
                            "SunlightHUD surface '\(surface.name)' in \(preset.rawValue) must be opaque"
                        )
                    }
                }
            }
        }
    }

    func testTypographyV2SentenceCaseAndHudRoles() {
        let typo = TvTypographyTokens.standard
        XCTAssertEqual(typo.buttonLabel.fontSize, 16.0)
        XCTAssertEqual(typo.buttonLabel.fontWeight, 600)
        XCTAssertFalse(typo.buttonLabel.uppercase)
        XCTAssertEqual(typo.sectionTitle.fontSize, 17.0)
        XCTAssertFalse(typo.sectionTitle.uppercase)
        XCTAssertEqual(typo.captionMetric.fontSize, 12.0)
        XCTAssertTrue(typo.captionMetric.tabularNums)
        XCTAssertEqual(typo.hudSpeedHero.fontSize, 64.0)
        XCTAssertTrue(typo.hudSpeedHero.tabularNums)
        XCTAssertEqual(typo.hudSpeedHero.hudDynamicTypeMaxScale, 1.25)
        XCTAssertEqual(typo.hudManeuverDistance.fontSize, 30.0)
        XCTAssertTrue(typo.hudManeuverDistance.tabularNums)
        XCTAssertEqual(typo.hudManeuverDistance.hudDynamicTypeMaxScale, 1.30)
    }
}
