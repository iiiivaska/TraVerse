import XCTest
@testable import TraVerseDesignSystem
#if canImport(SwiftUI)
import SwiftUI
@testable import TraVerseDesignSystemCatalog
#endif

final class DesignSystemTokenTests: XCTestCase {
    func testFigmaMetadataAndVariableCount() {
        XCTAssertEqual(TvTheme.figmaFileId, "qUk9Mi2T6aDBg2O11pd6We")
        XCTAssertEqual(TvTheme.figmaChangelogRev, "rev-009")
        XCTAssertEqual(TvTheme.totalVariableCount, 298)
    }

    func testAllThreeThemePresetsMatchFigmaSpecHexValues() {
        let light = TvTheme.resolve(.atlasLight)
        XCTAssertEqual(light.rawColors.canvas.hex, "#F5F7FA")
        XCTAssertEqual(light.rawColors.surfacePrimary.hex, "#FFFFFF")
        XCTAssertEqual(light.rawColors.surfaceSunken.hex, "#EBF0F5")
        XCTAssertEqual(light.rawColors.inkPrimary.hex, "#0D1117")
        XCTAssertEqual(light.rawColors.inkSecondary.hex, "#475467")
        XCTAssertEqual(light.rawColors.inkTertiary.hex, "#636D7E")
        XCTAssertEqual(light.rawColors.accentPrimary.hex, "#0052E6")
        XCTAssertEqual(light.rawColors.accentSecondary.hex, "#C94612")
        XCTAssertEqual(light.rawColors.statusOk.hex, "#0E7A55")
        XCTAssertEqual(light.rawColors.statusWarn.hex, "#B25E09")
        XCTAssertEqual(light.rawColors.statusDanger.hex, "#C81E32")
        XCTAssertEqual(light.mapFog.fog.hex, "#D8E4F438")
        XCTAssertEqual(light.mapFog.land.hex, "#F5F3EE")
        XCTAssertEqual(light.mapFog.fogFrontier.hex, "#D9531EDB")
        XCTAssertEqual(light.mapFog.fogGlow.hex, "#E05A2233")
        XCTAssertEqual(light.mapFog.fogCloudMacro.hex, "#FFFFFFF5")
        XCTAssertEqual(light.mapFog.fogCloudWisp.hex, "#F4F8FDB8")
        XCTAssertEqual(light.mapFog.fogCloudRim.hex, "#FFFFFF57")
        XCTAssertEqual(light.mapFog.fogCloudSunlitCrest.hex, "#FFFFFF")
        XCTAssertEqual(light.mapFog.fogCloudMidtoneBody.hex, "#EEF4FC")
        XCTAssertEqual(light.mapFog.fogCloudShadedUnderbelly.hex, "#C2D3E8")
        XCTAssertEqual(light.mapFog.buildingLow.hex, "#EAE5DA")
        XCTAssertEqual(light.mapFog.buildingMid.hex, "#E2DDD3")
        XCTAssertEqual(light.mapFog.buildingHigh.hex, "#F1EEE8")
        XCTAssertEqual(light.mapFog.lightSun.hex, "#FFF9EE")
        XCTAssertEqual(light.mapFog.reliefTerrace.hex, "#E6E1D5")
        XCTAssertEqual(light.mapFog.skyHorizonTop.hex, "#EAF0F8D9")
        XCTAssertEqual(light.mapFog.frontierWidthZ10, 0.70, accuracy: 0.001)
        XCTAssertEqual(light.mapFog.frontierWidthZ17, 1.40, accuracy: 0.001)
        XCTAssertEqual(light.mapFog.hexFacetOpacity, 0.075, accuracy: 0.0001)
        XCTAssertEqual(light.mapFog.plannedRoute.hex, "#0052E6")
        XCTAssertEqual(light.mapFog.hexInteriorOpacity, 0.0)

        let dark = TvTheme.resolve(.atlasDark)
        XCTAssertEqual(dark.rawColors.canvas.hex, "#090B10")
        XCTAssertEqual(dark.rawColors.surfacePrimary.hex, "#11151E")
        XCTAssertEqual(dark.rawColors.surfaceElevated.hex, "#181E2A")
        XCTAssertEqual(dark.rawColors.inkPrimary.hex, "#F3F6FA")
        XCTAssertEqual(dark.rawColors.inkOnAccent.hex, "#061021")
        XCTAssertEqual(dark.rawColors.accentPrimary.hex, "#4F95FF")
        XCTAssertEqual(dark.rawColors.accentSecondary.hex, "#2DD4BF")
        XCTAssertEqual(dark.rawColors.statusDanger.hex, "#FB7185")
        XCTAssertEqual(dark.mapFog.fog.hex, "#0509145C")
        XCTAssertEqual(dark.mapFog.fogCloudMacro.hex, "#7492C4ED")
        XCTAssertEqual(dark.mapFog.fogCloudWisp.hex, "#5272A8AD")
        XCTAssertEqual(dark.mapFog.fogCloudRim.hex, "#46618F52")
        XCTAssertEqual(dark.mapFog.fogCloudSunlitCrest.hex, "#35496E")
        XCTAssertEqual(dark.mapFog.fogCloudMidtoneBody.hex, "#17233B")
        XCTAssertEqual(dark.mapFog.fogCloudShadedUnderbelly.hex, "#0D1528")
        XCTAssertEqual(dark.mapFog.land.hex, "#0D121D")
        XCTAssertEqual(dark.mapFog.fogFrontier.hex, "#2DD4BFE0")
        XCTAssertEqual(dark.mapFog.fogGlow.hex, "#2DD4BF3D")
        XCTAssertEqual(dark.mapFog.lightSun.hex, "#8AB4F8")
        XCTAssertEqual(dark.mapFog.hexInteriorOpacity, 0.0)

        let sunlight = TvTheme.resolve(.sunlightHud)
        XCTAssertEqual(sunlight.rawColors.canvas.hex, "#FFFFFF")
        XCTAssertEqual(sunlight.rawColors.surfacePrimary.hex, "#FFFFFF")
        XCTAssertEqual(sunlight.rawColors.surfaceElevated.hex, "#F2F4F8")
        XCTAssertEqual(sunlight.rawColors.surfaceGlass.hex, "#FFFFFFFA")
        XCTAssertEqual(sunlight.rawColors.inkPrimary.hex, "#000000")
        XCTAssertEqual(sunlight.rawColors.inkSecondary.hex, "#1E242E")
        XCTAssertEqual(sunlight.rawColors.inkTertiary.hex, "#2D3542")
        XCTAssertEqual(sunlight.rawColors.accentPrimary.hex, "#002A80")
        XCTAssertEqual(sunlight.mapFog.fog.hex, "#D5DCE694")
        XCTAssertEqual(sunlight.mapFog.fogFrontier.hex, "#002A80")
        XCTAssertEqual(sunlight.mapFog.fogCloudMacro.alpha, 0.0, accuracy: 0.0001)
        XCTAssertEqual(sunlight.mapFog.fogCloudSunlitCrest.alpha, 0.0, accuracy: 0.0001)
        XCTAssertEqual(sunlight.mapFog.fogCloudMidtoneBody.alpha, 0.0, accuracy: 0.0001)
        XCTAssertEqual(sunlight.mapFog.fogCloudShadedUnderbelly.alpha, 0.0, accuracy: 0.0001)
        XCTAssertEqual(sunlight.mapFog.buildingShadow.alpha, 0.0, accuracy: 0.0001)
        XCTAssertEqual(sunlight.mapFog.skyHorizonTop.alpha, 0.0, accuracy: 0.0001)
        XCTAssertEqual(sunlight.mapFog.reliefTerrace.alpha, 0.0, accuracy: 0.0001)
        XCTAssertEqual(sunlight.mapFog.frontierWidthZ10, 1.35, accuracy: 0.001)
        XCTAssertEqual(sunlight.mapFog.frontierWidthZ17, 1.75, accuracy: 0.001)
        XCTAssertEqual(sunlight.mapFog.hexFacetOpacity, 0.0, accuracy: 0.0001)
        XCTAssertEqual(sunlight.mapFog.hexInteriorOpacity, 0.0)
        XCTAssertEqual(sunlight.mapFog.cloudParallaxLayers, 0)
        XCTAssertEqual(sunlight.mapFog.cloudShadowOpacityScale, 0.0, accuracy: 0.0001)
        XCTAssertEqual(sunlight.mapFog.cloudDeckBaseHeightM, 0.0, accuracy: 0.0001)
        XCTAssertEqual(sunlight.mapFog.cloudDeckThicknessM, 0.0, accuracy: 0.0001)
        XCTAssertEqual(sunlight.mapFog.buildingMaxHeightM, 54.0, accuracy: 0.0001)
        XCTAssertEqual(sunlight.mapFog.cloudAmphitheaterInsetMacroM, 0.0, accuracy: 0.0001)
        XCTAssertEqual(sunlight.mapFog.cloudAmphitheaterInsetUpperM, 0.0, accuracy: 0.0001)
        XCTAssertEqual(sunlight.mapFog.cloudCollar3dOpacityRatio, 0.0, accuracy: 0.0001)
        XCTAssertEqual(sunlight.mapFog.cloudCrownOpacity, 0.0, accuracy: 0.0001)
        XCTAssertEqual(sunlight.mapFog.routeXrayOpacity, 1.0, accuracy: 0.0001)
        XCTAssertEqual(sunlight.mapFog.lightSun.hex, "#FFFFFF")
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
        XCTAssertEqual(metrics.space1, 4.0)
        XCTAssertEqual(metrics.space2, 8.0)
        XCTAssertEqual(metrics.space3, 12.0)
        XCTAssertEqual(metrics.space4, 16.0)
        XCTAssertEqual(metrics.space5, 20.0)
        XCTAssertEqual(metrics.space6, 24.0)
        XCTAssertEqual(metrics.space8, 32.0)
        XCTAssertEqual(metrics.radiusSheet, 32.0)
        XCTAssertEqual(metrics.radiusDock, 28.0)
        XCTAssertEqual(metrics.radiusDockPill, 24.0)
        XCTAssertEqual(metrics.radiusCard, 22.0)
        XCTAssertEqual(metrics.radiusInnerCard, 16.0)
        XCTAssertEqual(metrics.radiusButtonLg, 16.0)
        XCTAssertEqual(metrics.radiusButtonMd, 12.0)
        XCTAssertEqual(metrics.radiusChip, 12.0)
        XCTAssertEqual(metrics.radiusBadgeSm, 8.0)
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
        XCTAssertEqual(TvVisualPreset.allCases, [.alabaster, .alpine, .obsidian])
        // Backward-compatible TraVerse 2.0 preset aliases & persisted code migration
        XCTAssertEqual(TvVisualPreset.cube, .alabaster)
        XCTAssertEqual(TvVisualPreset.horizon, .alpine)
        XCTAssertEqual(TvVisualPreset.vice, .obsidian)
        XCTAssertEqual(TvVisualPreset.fromStorageCode("CUBE"), .alabaster)
        XCTAssertEqual(TvVisualPreset.fromStorageCode("horizon"), .alpine)
        XCTAssertEqual(TvVisualPreset.fromStorageCode("Vice"), .obsidian)

        let alabaster = TvTheme.resolve(preset: .alabaster, mode: .atlasLight)
        XCTAssertEqual(alabaster.preset, .alabaster)
        XCTAssertEqual(alabaster.mode, .atlasLight)
        XCTAssertFalse(alabaster.isDarkAppearance)
        XCTAssertEqual(alabaster.rawColors.canvas.hex, "#F5F7FA")
        XCTAssertEqual(alabaster.rawColors.inkPrimary.hex, "#0D1117")
        XCTAssertEqual(alabaster.rawColors.accentPrimary.hex, "#0052E6")
        XCTAssertEqual(alabaster.mapFog.plannedRoute.hex, "#0052E6")
        XCTAssertEqual(alabaster.mapFog.routeCasing.hex, "#FFFFFFF2")
        XCTAssertTrue(alabaster.mapFog.routeSolid)
        XCTAssertEqual(alabaster.mapFog.hexInteriorOpacity, 0.0)
        XCTAssertEqual(alabaster.rawColors.statusOk.hex, "#0E7A55")
        XCTAssertEqual(alabaster.rawColors.statusWarn.hex, "#B25E09")
        XCTAssertEqual(alabaster.rawColors.statusDanger.hex, "#C81E32")

        let alpine = TvTheme.resolve(preset: .alpine, mode: .atlasLight)
        XCTAssertEqual(alpine.rawColors.canvas.hex, "#EEF2EE")
        XCTAssertEqual(alpine.rawColors.inkPrimary.hex, "#101C17")
        XCTAssertEqual(alpine.mapFog.plannedRoute.hex, "#0B7553")
        XCTAssertEqual(alpine.mapFog.routeCasing.hex, "#FAFBF9F2")
        XCTAssertEqual(alpine.mapFog.fogFrontier.hex, "#C85A17E0")
        XCTAssertEqual(alpine.mapFog.fog.hex, "#D6E2D936")
        XCTAssertEqual(alpine.mapFog.fogCloudMacro.hex, "#FFFDF7F2")
        XCTAssertEqual(alpine.mapFog.fogCloudWisp.hex, "#F0F5EEB3")
        XCTAssertEqual(alpine.mapFog.fogCloudRim.hex, "#F7FAF552")
        XCTAssertEqual(alpine.mapFog.fogCloudSunlitCrest.hex, "#FFFDF7")
        XCTAssertEqual(alpine.mapFog.fogCloudMidtoneBody.hex, "#EEF3EC")
        XCTAssertEqual(alpine.mapFog.fogCloudShadedUnderbelly.hex, "#B8CBC1")
        XCTAssertEqual(alpine.mapFog.lightSun.hex, "#FFF9EE")
        XCTAssertEqual(alabaster.mapFog.lightSun.hex, "#FFF9EE")

        let obsidian = TvTheme.resolve(preset: .obsidian, mode: .atlasDark)
        XCTAssertTrue(obsidian.isDarkAppearance)
        XCTAssertEqual(obsidian.rawColors.canvas.hex, "#090B10")
        XCTAssertEqual(obsidian.rawColors.accentPrimary.hex, "#4F95FF")
        XCTAssertEqual(obsidian.rawColors.inkOnAccent.hex, "#061021")
        XCTAssertEqual(obsidian.mapFog.plannedRoute.hex, "#5CA0FF")
        XCTAssertEqual(obsidian.mapFog.routeCasing.hex, "#090B10F2")
        XCTAssertEqual(obsidian.mapFog.fogFrontier.hex, "#2DD4BFE0")
        XCTAssertEqual(obsidian.mapFog.lightSun.hex, "#8AB4F8")

        // Cartography 3.5++ developer cloud tuning & translucent route X-ray tokens
        for nonSunlight in [alabaster, alpine, obsidian] {
            XCTAssertEqual(nonSunlight.mapFog.cloudParallaxLayers, 3)
            XCTAssertEqual(nonSunlight.mapFog.cloudClearingThreshold, 0.34, accuracy: 0.0001)
            XCTAssertEqual(nonSunlight.mapFog.cloudClearingSoftness, 0.30, accuracy: 0.0001)
            XCTAssertEqual(nonSunlight.mapFog.cloudCoverageBias, 0.022, accuracy: 0.0001)
            XCTAssertEqual(nonSunlight.mapFog.cloudTroughAlphaFloor, 0.22, accuracy: 0.0001)
            XCTAssertEqual(nonSunlight.mapFog.cloudPuffRadiusScale, 1.03, accuracy: 0.0001)
            XCTAssertEqual(nonSunlight.mapFog.cloudCanopySaturationH, 0.78, accuracy: 0.0001)
            XCTAssertEqual(nonSunlight.mapFog.cloudPuffContrast, 1.08, accuracy: 0.0001)
            XCTAssertEqual(nonSunlight.mapFog.cloudUnderbellyStrength, 1.12, accuracy: 0.0001)
            XCTAssertEqual(nonSunlight.mapFog.cloudLightingGain, 1.12, accuracy: 0.0001)
            XCTAssertEqual(nonSunlight.mapFog.cloudShadowOpacityScale, 1.35, accuracy: 0.0001)
            XCTAssertEqual(nonSunlight.mapFog.cloudShadowOffsetCells, 3.5, accuracy: 0.0001)
            XCTAssertEqual(nonSunlight.mapFog.cloudCrownHeightThreshold, 0.74, accuracy: 0.0001)
            XCTAssertEqual(nonSunlight.mapFog.cloudDeckBaseHeightM, 58.0, accuracy: 0.0001)
            XCTAssertEqual(nonSunlight.mapFog.cloudDeckThicknessM, 24.0, accuracy: 0.0001)
            XCTAssertEqual(nonSunlight.mapFog.buildingMaxHeightM, 54.0, accuracy: 0.0001)
            XCTAssertGreaterThanOrEqual(nonSunlight.mapFog.cloudDeckBaseHeightM, nonSunlight.mapFog.buildingMaxHeightM + 4.0)
            XCTAssertEqual(nonSunlight.mapFog.cloudAmphitheaterInsetMacroM, 68.0, accuracy: 0.0001)
            XCTAssertEqual(nonSunlight.mapFog.cloudAmphitheaterInsetUpperM, 96.0, accuracy: 0.0001)
            XCTAssertEqual(nonSunlight.mapFog.cloudCollar3dOpacityRatio, 0.25, accuracy: 0.0001)
            XCTAssertEqual(nonSunlight.mapFog.cloudCrownOpacity, 0.90, accuracy: 0.0001)
            XCTAssertEqual(nonSunlight.mapFog.routeXrayOpacity, 0.38, accuracy: 0.0001)
        }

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
                    XCTAssertGreaterThanOrEqual(resolved.rawColors.surfaceGlass.alpha, 0.98)
                    XCTAssertEqual(resolved.mapFog.cloudParallaxLayers, 0)
                    XCTAssertEqual(resolved.mapFog.cloudCrownOpacity, 0.0, accuracy: 0.0001)
                    XCTAssertEqual(resolved.mapFog.cloudShadowOpacityScale, 0.0, accuracy: 0.0001)
                    XCTAssertEqual(resolved.mapFog.cloudDeckBaseHeightM, 0.0, accuracy: 0.0001)
                    XCTAssertEqual(resolved.mapFog.cloudDeckThicknessM, 0.0, accuracy: 0.0001)
                    XCTAssertEqual(resolved.mapFog.buildingMaxHeightM, 54.0, accuracy: 0.0001)
                    XCTAssertEqual(resolved.mapFog.cloudAmphitheaterInsetMacroM, 0.0, accuracy: 0.0001)
                    XCTAssertEqual(resolved.mapFog.cloudAmphitheaterInsetUpperM, 0.0, accuracy: 0.0001)
                    XCTAssertEqual(resolved.mapFog.cloudCollar3dOpacityRatio, 0.0, accuracy: 0.0001)
                    XCTAssertEqual(resolved.mapFog.routeXrayOpacity, 1.0, accuracy: 0.0001)
                    XCTAssertEqual(resolved.mapFog.lightSun.hex, "#FFFFFF")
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
