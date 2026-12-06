import XCTest
@testable import TraVerseDesignSystem
#if canImport(SwiftUI)
import SwiftUI
@testable import TraVerseDesignSystemCatalog
#endif

final class DesignSystemTokenTests: XCTestCase {
    func testFigmaMetadataAndVariableCount() {
        XCTAssertEqual(TvTheme.figmaFileId, "qUk9Mi2T6aDBg2O11pd6We")
        XCTAssertEqual(TvTheme.figmaChangelogRev, "rev-004")
        XCTAssertEqual(TvTheme.totalVariableCount, 147)
    }

    func testAllThreeThemePresetsMatchFigmaSpecHexValues() {
        let light = TvTheme.resolve(.atlasLight)
        XCTAssertEqual(light.rawColors.surfaceBase.hex, "#F7F8FA")
        XCTAssertEqual(light.rawColors.surfaceDock.hex, "#FFFFFF")
        XCTAssertEqual(light.rawColors.surfaceCard.hex, "#F1F3F6")
        XCTAssertEqual(light.rawColors.inkPrimary.hex, "#111317")
        XCTAssertEqual(light.rawColors.inkSecondary.hex, "#434B59")
        XCTAssertEqual(light.rawColors.inkMuted.hex, "#5D6675")
        XCTAssertEqual(light.rawColors.accentAmber.hex, "#F5A600")
        XCTAssertEqual(light.mapFog.fog.hex, "#D6DCE6C7")
        XCTAssertEqual(light.mapFog.privacyZone.hex, "#7C3AED38")

        let dark = TvTheme.resolve(.atlasDark)
        XCTAssertEqual(dark.rawColors.surfaceBase.hex, "#0A0C0F")
        XCTAssertEqual(dark.rawColors.surfaceDock.hex, "#16191F")
        XCTAssertEqual(dark.rawColors.surfaceCard.hex, "#1E222A")
        XCTAssertEqual(dark.rawColors.inkPrimary.hex, "#F7F8FA")
        XCTAssertEqual(dark.rawColors.accentAmber.hex, "#FFB81C")
        XCTAssertEqual(dark.mapFog.fog.hex, "#0B0E14CC")
        XCTAssertEqual(dark.mapFog.privacyZone.hex, "#A78BFA47")

        let sunlight = TvTheme.resolve(.sunlightHud)
        XCTAssertEqual(sunlight.rawColors.surfaceBase.hex, "#FFFFFF")
        XCTAssertEqual(sunlight.rawColors.surfaceDock.hex, "#FFFFFF")
        XCTAssertEqual(sunlight.rawColors.inkPrimary.hex, "#0A0C0F")
        XCTAssertEqual(sunlight.rawColors.inkSecondary.hex, "#2A2F3A")
        XCTAssertEqual(sunlight.rawColors.inkMuted.hex, "#434B59")
        XCTAssertEqual(sunlight.rawColors.accentAmber.hex, "#F5A600")
        XCTAssertEqual(sunlight.mapFog.fog.hex, "#C8D0DCB8")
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
        XCTAssertNotNil(typo.displayHero.hudDynamicTypeMaxScale)
        XCTAssertNotNil(typo.displayHudManeuver.hudDynamicTypeMaxScale)
        XCTAssertNotNil(typo.monoMetricXl.hudDynamicTypeMaxScale)
        XCTAssertNil(typo.bodyRegular.hudDynamicTypeMaxScale)
        XCTAssertTrue(typo.monoMetricXl.tabularNums)
        XCTAssertTrue(typo.monoMetricXl.slashedZero)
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
}
