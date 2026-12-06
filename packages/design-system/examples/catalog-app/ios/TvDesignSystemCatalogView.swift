#if canImport(SwiftUI)
import SwiftUI
import TraVerseDesignSystem

public enum TvCatalogDynamicTypePreset: String, CaseIterable, Sendable, Equatable, Identifiable {
    case standard = "100%"
    case large = "135%"
    case accessibility200 = "200%"

    public var id: String { rawValue }

    public var dynamicTypeSize: DynamicTypeSize {
        switch self {
        case .standard: return .large
        case .large: return .xxxLarge
        case .accessibility200: return .accessibility3
        }
    }
}

public struct TvDesignSystemCatalogView: View {
    @State private var selectedMode: TvThemeMode
    @State private var surfacePreference: TvSurfaceGlassPreference
    @State private var forceReduceTransparency: Bool
    @State private var dynamicTypePreset: TvCatalogDynamicTypePreset

    public init(
        initialMode: TvThemeMode = .atlasLight,
        initialSurfacePreference: TvSurfaceGlassPreference = .ios26Glass,
        forceReduceTransparency: Bool = false,
        initialDynamicTypePreset: TvCatalogDynamicTypePreset = .standard
    ) {
        self._selectedMode = State(initialValue: initialMode)
        self._surfacePreference = State(initialValue: initialSurfacePreference)
        self._forceReduceTransparency = State(initialValue: forceReduceTransparency)
        self._dynamicTypePreset = State(initialValue: initialDynamicTypePreset)
    }

    public var activeTheme: TvTheme {
        TvTheme.resolve(selectedMode)
    }

    public var resolvedGlassRecipe: TvGlassSurfaceRecipe {
        TvGlassSurfaceRecipe.resolve(
            themeMode: selectedMode,
            preference: surfacePreference,
            reduceTransparency: forceReduceTransparency
        )
    }

    public var body: some View {
        let theme = activeTheme
        ScrollView {
            VStack(alignment: .leading, spacing: theme.metrics.spacing2xl) {
                headerSection(theme: theme)
                controlsSection(theme: theme)
                colorSwatchesSection(theme: theme)
                typographySection(theme: theme)
                ruDeStressSection(theme: theme)
                metricsSection(theme: theme)
                elevationAndGlassSection(theme: theme)
            }
            .padding(.horizontal, theme.metrics.safeAreaSide)
            .padding(.top, theme.metrics.spacingLg)
            .padding(.bottom, theme.metrics.safeAreaBottom)
        }
        .background(theme.colors.surfaceBase)
        .tvTheme(theme)
        .dynamicTypeSize(dynamicTypePreset.dynamicTypeSize)
    }

    private func headerSection(theme: TvTheme) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            Text("TOKEN SSOT · REV-004 · 147 VARIABLES")
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkInverse)
                .padding(.horizontal, theme.metrics.spacingMd)
                .padding(.vertical, theme.metrics.spacingXs)
                .background(
                    theme.colors.surfaceInversePill,
                    in: RoundedRectangle(cornerRadius: theme.metrics.radiusPill)
                )

            Text("TraVerse Design System Catalog")
                .tvTextStyle(theme.typography.headingH1)
                .foregroundStyle(theme.colors.inkPrimary)

            Text("Phase 1 token, theme, typography, RU/DE wrap, Dynamic Type, and surface glass verification harness.")
                .tvTextStyle(theme.typography.bodyRegular)
                .foregroundStyle(theme.colors.inkSecondary)
        }
    }

    private func controlsSection(theme: TvTheme) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            Text("THEME MODE")
                .tvTextStyle(theme.typography.monoLabel)
                .foregroundStyle(theme.colors.inkMuted)

            HStack(spacing: theme.metrics.spacingSm) {
                ForEach(TvThemeMode.allCases) { mode in
                    Button(action: { selectedMode = mode }) {
                        Text(mode.displayName)
                            .tvTextStyle(theme.typography.monoCapsule)
                            .foregroundStyle(
                                selectedMode == mode ? theme.colors.inkInverse : theme.colors.inkPrimary
                            )
                            .frame(minHeight: theme.metrics.touchMin)
                            .frame(maxWidth: .infinity)
                            .background(
                                selectedMode == mode ? theme.colors.surfaceInversePill : theme.colors.surfaceCard,
                                in: RoundedRectangle(cornerRadius: theme.metrics.radiusMd)
                            )
                    }
                    .buttonStyle(.plain)
                }
            }

            Text("SURFACE RECIPE & ACCESSIBILITY")
                .tvTextStyle(theme.typography.monoLabel)
                .foregroundStyle(theme.colors.inkMuted)

            HStack(spacing: theme.metrics.spacingSm) {
                ForEach(TvSurfaceGlassPreference.allCases) { pref in
                    Button(action: { surfacePreference = pref }) {
                        Text(pref.displayName)
                            .tvTextStyle(theme.typography.bodyCaption)
                            .foregroundStyle(
                                surfacePreference == pref ? theme.colors.inkOnAccent : theme.colors.inkPrimary
                            )
                            .frame(minHeight: theme.metrics.touchMin)
                            .frame(maxWidth: .infinity)
                            .background(
                                surfacePreference == pref ? theme.colors.accentCorridor : theme.colors.surfaceCard,
                                in: RoundedRectangle(cornerRadius: theme.metrics.radiusMd)
                            )
                    }
                    .buttonStyle(.plain)
                }
            }

            Toggle(isOn: $forceReduceTransparency) {
                Text("Simulate Reduce Transparency")
                    .tvTextStyle(theme.typography.bodyMedium)
                    .foregroundStyle(theme.colors.inkPrimary)
            }
            .tint(theme.colors.accentCorridor)

            HStack(spacing: theme.metrics.spacingSm) {
                ForEach(TvCatalogDynamicTypePreset.allCases) { preset in
                    Button(action: { dynamicTypePreset = preset }) {
                        Text("Scale \(preset.rawValue)")
                            .tvTextStyle(theme.typography.monoCapsule)
                            .foregroundStyle(
                                dynamicTypePreset == preset ? theme.colors.inkInverse : theme.colors.inkPrimary
                            )
                            .frame(minHeight: theme.metrics.touchMin)
                            .frame(maxWidth: .infinity)
                            .background(
                                dynamicTypePreset == preset ? theme.colors.surfaceInversePill : theme.colors.surfaceCard,
                                in: RoundedRectangle(cornerRadius: theme.metrics.radiusMd)
                            )
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .padding(theme.metrics.spacingLg)
        .tvSurfaceGlass(
            role: .dock,
            cornerRadius: theme.metrics.radiusXl,
            preference: surfacePreference,
            overrideReduceTransparency: forceReduceTransparency
        )
    }

    private func colorSwatchesSection(theme: TvTheme) -> some View {
        let items: [(String, TvColorRGBA)] = [
            ("surface/base", theme.rawColors.surfaceBase),
            ("surface/dock", theme.rawColors.surfaceDock),
            ("surface/card", theme.rawColors.surfaceCard),
            ("surface/elevated", theme.rawColors.surfaceElevated),
            ("surface/inverse-pill", theme.rawColors.surfaceInversePill),
            ("ink/primary", theme.rawColors.inkPrimary),
            ("ink/secondary", theme.rawColors.inkSecondary),
            ("ink/muted", theme.rawColors.inkMuted),
            ("accent/amber", theme.rawColors.accentAmber),
            ("accent/corridor", theme.rawColors.accentCorridor),
            ("accent/record-green", theme.rawColors.accentRecordGreen),
            ("accent/timer-red", theme.rawColors.accentTimerRed),
            ("map/fog", theme.mapFog.fog),
            ("map/privacy-zone", theme.mapFog.privacyZone),
            ("map/route-highlight", theme.mapFog.routeHighlight)
        ]

        return VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            Text("SEMANTIC PALETTE & MAP TOKENS")
                .tvTextStyle(theme.typography.monoLabel)
                .foregroundStyle(theme.colors.inkMuted)

            VStack(spacing: theme.metrics.spacingSm) {
                ForEach(items, id: \.0) { item in
                    HStack(spacing: theme.metrics.spacingMd) {
                        RoundedRectangle(cornerRadius: theme.metrics.radiusSm)
                            .fill(item.1.color)
                            .frame(width: theme.metrics.spacing3xl, height: theme.metrics.spacing3xl)
                            .overlay(
                                RoundedRectangle(cornerRadius: theme.metrics.radiusSm)
                                    .strokeBorder(
                                        theme.colors.borderSubtle,
                                        lineWidth: theme.elevation.cardSubtle.sunlightBorderWidth
                                    )
                            )

                        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                            Text(item.0)
                                .tvTextStyle(theme.typography.bodyMedium)
                                .foregroundStyle(theme.colors.inkPrimary)
                            Text(item.1.hex)
                                .tvTextStyle(theme.typography.monoLabel)
                                .foregroundStyle(theme.colors.inkMuted)
                        }

                        Spacer()
                    }
                    .padding(theme.metrics.spacingMd)
                    .background(
                        theme.colors.surfaceCard,
                        in: RoundedRectangle(cornerRadius: theme.metrics.radiusMd)
                    )
                }
            }
        }
    }

    private func typographySection(theme: TvTheme) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            Text("TYPOGRAPHY · CYRILLIC + TABULAR-NUMS + HUD CAP")
                .tvTextStyle(theme.typography.monoLabel)
                .foregroundStyle(theme.colors.inkMuted)

            VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                Text("150 M · +24 ГЕКСА")
                    .tvTextStyle(theme.typography.displayHero)
                    .foregroundStyle(theme.colors.inkPrimary)

                Text("НАПРАВО · НАБЕРЕЖНАЯ")
                    .tvTextStyle(theme.typography.displayHudManeuver)
                    .foregroundStyle(theme.colors.accentAmberInk)
                    .padding(theme.metrics.spacingMd)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        theme.colors.accentAmber,
                        in: RoundedRectangle(cornerRadius: theme.metrics.radiusLg)
                    )

                Text("018 H3   14.20 KM   38:04")
                    .tvTextStyle(theme.typography.monoMetricXl)
                    .foregroundStyle(theme.colors.inkPrimary)

                Text("Ботанический квартал и кромка тумана")
                    .tvTextStyle(theme.typography.headingH1)
                    .foregroundStyle(theme.colors.inkPrimary)

                Text("Локальная запись WAL 1 Гц работает в полном авиарежиме без потери точек.")
                    .tvTextStyle(theme.typography.bodyRegular)
                    .foregroundStyle(theme.colors.inkSecondary)
            }
            .padding(theme.metrics.spacingLg)
            .background(
                theme.colors.surfaceCard,
                in: RoundedRectangle(cornerRadius: theme.metrics.radiusLg)
            )
        }
    }

    private func ruDeStressSection(theme: TvTheme) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            Text("RU / DE LONG-STRING & 200% DYNAMIC TYPE STRESS")
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkPrimary)

            Text("RU: «ОСТАВИТЬ ОБРЕЗКУ СЕГМЕНТА» · «ПРОДОЛЖИТЬ БЕСПЛАТНО» · «ВОССТАНОВИТЬ ПОКУПКИ»")
                .tvTextStyle(theme.typography.bodyRegular)
                .foregroundStyle(theme.colors.inkPrimary)
                .fixedSize(horizontal: false, vertical: true)

            Text("DE: «AUFZEICHNUNG · OFFLINE» · «PRIVATSPHÄRE-ZONE SCHÜTZEN» · «KOSTENLOS FORTFAHREN»")
                .tvTextStyle(theme.typography.bodyRegular)
                .foregroundStyle(theme.colors.inkPrimary)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            theme.colors.accentAmberTint,
            in: RoundedRectangle(cornerRadius: theme.metrics.radiusLg)
        )
        .overlay(
            RoundedRectangle(cornerRadius: theme.metrics.radiusLg)
                .strokeBorder(
                    theme.colors.accentAmberBorder,
                    lineWidth: theme.elevation.cardSubtle.sunlightBorderWidth
                )
        )
    }

    private func metricsSection(theme: TvTheme) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            Text("TOUCH TARGETS (44 / 52 / 64 PT) & SAFE AREAS (59 / 34 / 20 PT)")
                .tvTextStyle(theme.typography.monoLabel)
                .foregroundStyle(theme.colors.inkMuted)

            HStack(spacing: theme.metrics.spacingLg) {
                touchTargetCircle(
                    label: "44",
                    diameter: theme.metrics.touchMin,
                    fill: theme.colors.surfaceCard,
                    ink: theme.colors.inkPrimary,
                    theme: theme
                )
                touchTargetCircle(
                    label: "52",
                    diameter: theme.metrics.touchHudSecondary,
                    fill: theme.colors.surfaceElevated,
                    ink: theme.colors.inkPrimary,
                    theme: theme
                )
                touchTargetCircle(
                    label: "64",
                    diameter: theme.metrics.touchHudPrimary,
                    fill: theme.colors.accentAmber,
                    ink: theme.colors.accentAmberInk,
                    theme: theme
                )
            }
            .padding(theme.metrics.spacingLg)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                theme.colors.surfaceCard,
                in: RoundedRectangle(cornerRadius: theme.metrics.radiusLg)
            )
        }
    }

    private func touchTargetCircle(
        label: String,
        diameter: TvDimension,
        fill: Color,
        ink: Color,
        theme: TvTheme
    ) -> some View {
        Text(label)
            .tvTextStyle(theme.typography.monoLabel)
            .foregroundStyle(ink)
            .frame(width: diameter, height: diameter)
            .background(fill, in: Circle())
            .overlay(
                Circle().strokeBorder(
                    theme.colors.borderStrong,
                    lineWidth: theme.elevation.dock.sunlightBorderWidth
                )
            )
    }

    private func elevationAndGlassSection(theme: TvTheme) -> some View {
        let recipe = resolvedGlassRecipe
        return VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            Text("SURFACE GLASS / MATERIAL / REDUCE TRANSPARENCY")
                .tvTextStyle(theme.typography.monoLabel)
                .foregroundStyle(theme.colors.inkMuted)

            Text("Resolved mode: \(recipe.resolvedMode.displayName)")
                .tvTextStyle(theme.typography.headingH2)
                .foregroundStyle(theme.colors.inkPrimary)

            Text(
                recipe.requiresOpaqueBacking
                    ? "Opaque surface enforced (Sunlight HUD or Reduce Transparency active)."
                    : "Translucent surface active with tokenized tint opacity."
            )
            .tvTextStyle(theme.typography.bodyRegular)
            .foregroundStyle(theme.colors.inkSecondary)
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .tvSurfaceGlass(
            role: .floatingControl,
            cornerRadius: theme.metrics.radiusXl,
            preference: surfacePreference,
            overrideReduceTransparency: forceReduceTransparency
        )
    }
}
#endif
