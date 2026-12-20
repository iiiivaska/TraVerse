import SwiftUI
import TraVerseDesignSystem

// MARK: - Step 1: Clean 2-Step Onboarding (<= 45s, Zero Tech Jargon)

public struct OnboardingWelcomeView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl + theme.metrics.spacingXs, style: .continuous)
        let ctaShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)

        ZStack(alignment: .bottom) {
            TraVerseMapViewportBackdrop(
                context: store.makeMapViewportContext(for: .coldStartFog),
                provider: store.mapViewportProvider
            )
            .ignoresSafeArea()
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                Text("Открывай город с каждой поездкой")
                    .tvTextStyle(theme.typography.titleScreen)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .fixedSize(horizontal: false, vertical: true)

                Text("Проезжай по новым улицам — туман рассеется. Всё работает офлайн и хранится только на телефоне.")
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .lineLimit(3)
                    .fixedSize(horizontal: false, vertical: true)

                Button {
                    TvHaptics.trigger(.selection)
                    store.navigate(to: .onboardingRegionPack)
                } label: {
                    Text("Продолжить")
                        .tvTextStyle(theme.typography.buttonLabel)
                        .foregroundStyle(theme.colors.inkOnAccent)
                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchHudSecondary)
                        .background(theme.colors.accentPrimary, in: ctaShape)
                }
                .buttonStyle(.plain)
                .padding(.top, theme.metrics.spacingSm)
            }
            .padding(theme.metrics.spacingXl)
            .frame(maxWidth: .infinity, alignment: .leading)
            .tvSurfaceGlass(
                role: .dock,
                cornerRadius: theme.metrics.radiusXl + theme.metrics.spacingXs,
                preference: store.surfaceGlassPreference,
                overrideReduceTransparency: store.overrideReduceTransparency
            )
            .clipShape(cardShape)
            .padding(.horizontal, theme.metrics.safeAreaSide)
            .padding(.bottom, theme.metrics.spacingLg)
        }
        .background(theme.mapFog.ground.color)
    }
}

// MARK: - Step 2: Riding Style 2x2 Grid + Quiet Offline Map Line

private struct OnboardingStyleCard: View {
    @Environment(\.tvTheme) private var theme
    let title: String
    let icon: TvIcon
    let isSelected: Bool
    let action: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)

        Button(action: action) {
            VStack(spacing: theme.metrics.spacingSm) {
                TvIconView(
                    icon,
                    size: theme.metrics.spacingXl,
                    color: isSelected ? theme.colors.accentPrimary : theme.colors.inkPrimary,
                    weight: .medium
                )
                Text(title)
                    .tvTextStyle(theme.typography.bodyPrimary)
                    .fontWeight(isSelected ? .semibold : .regular)
                    .foregroundStyle(isSelected ? theme.colors.accentPrimary : theme.colors.inkPrimary)
            }
            .frame(maxWidth: .infinity, minHeight: theme.metrics.touchHudPrimary + theme.metrics.spacingXl)
            .background(isSelected ? theme.colors.accentPrimaryTint : theme.colors.surfaceCard, in: shape)
            .overlay(
                shape.strokeBorder(
                    isSelected ? theme.colors.accentPrimary : Color.clear,
                    lineWidth: isSelected ? sizing.borderStrong : 0
                )
            )
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
    }
}

public struct OnboardingRegionPackDownloadingView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let ctaShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let progress = min(max(store.atlasMap.activeDownloadProgress, 0.0), 1.0)
        let progressPct = Int((progress * 100.0).rounded())
        let isInterrupted = store.atlasMap.hasOfflineDownloadInterruption && !store.isRegionPackDownloading
        let isInstalled = !isInterrupted && progress >= 1.0 && !store.isRegionPackDownloading
        let statusLine = Self.downloadSubtitle(
            store: store,
            progress: progress,
            progressPct: progressPct,
            isInterrupted: isInterrupted,
            isInstalled: isInstalled
        )
        let columns = [
            GridItem(.flexible(), spacing: theme.metrics.spacingMd),
            GridItem(.flexible(), spacing: theme.metrics.spacingMd),
        ]

        VStack(alignment: .leading, spacing: theme.metrics.spacingLg) {
            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                Text("Как вы катаетесь?")
                    .tvTextStyle(theme.typography.titleLarge)
                    .foregroundStyle(theme.colors.inkPrimary)

                Text("Подберём подходящие маршруты и скачаем карту города для работы без интернета.")
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.top, theme.metrics.spacingXl)

            LazyVGrid(columns: columns, spacing: theme.metrics.spacingMd) {
                OnboardingStyleCard(
                    title: "Город",
                    icon: .bicycle,
                    isSelected: store.selectedOnboardingRidingStyle == .city
                ) {
                    store.selectOnboardingRidingStyle(.city)
                }
                OnboardingStyleCard(
                    title: "Шоссе",
                    icon: .road,
                    isSelected: store.selectedOnboardingRidingStyle == .road
                ) {
                    store.selectOnboardingRidingStyle(.road)
                }
                OnboardingStyleCard(
                    title: "Гравий",
                    icon: .route,
                    isSelected: store.selectedOnboardingRidingStyle == .lightGravel
                ) {
                    store.selectOnboardingRidingStyle(.lightGravel)
                }
                OnboardingStyleCard(
                    title: "MTB",
                    icon: .elevation,
                    isSelected: store.selectedOnboardingRidingStyle == .mtb
                ) {
                    store.selectOnboardingRidingStyle(.mtb)
                }
            }

            Spacer(minLength: theme.metrics.spacingMd)

            VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                HStack(spacing: theme.metrics.spacingSm) {
                    TvIconView(.downloadOffline, size: theme.metrics.spacingLg, color: theme.colors.inkSecondary, weight: .medium)
                    Text(statusLine)
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .lineLimit(2)
                }

                if isInterrupted {
                    Button {
                        Task { await store.retryRegionPackDownload() }
                    } label: {
                        Text("Повторить загрузку карты")
                            .tvTextStyle(theme.typography.bodySecondary)
                            .fontWeight(.semibold)
                            .foregroundStyle(theme.colors.accentPrimary)
                    }
                    .buttonStyle(.plain)
                }

                Button {
                    TvHaptics.trigger(.selection)
                    store.completeOnboardingToAtlas()
                } label: {
                    Text("Открыть карту")
                        .tvTextStyle(theme.typography.buttonLabel)
                        .foregroundStyle(theme.colors.inkOnAccent)
                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchHudSecondary)
                        .background(theme.colors.accentPrimary, in: ctaShape)
                }
                .buttonStyle(.plain)

                Button {
                    store.navigate(to: .importLocalBulkZip)
                } label: {
                    Text("Импортировать прошлые поездки")
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, theme.metrics.safeAreaSide)
        .padding(.bottom, theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(theme.colors.surfaceBase)
    }

    internal static func downloadSubtitle(
        store: TraVerseUiStore,
        progress: Double,
        progressPct: Int,
        isInterrupted: Bool,
        isInstalled: Bool
    ) -> String {
        let cityName = store.atlasMap.activePackName.isEmpty ? "города" : store.atlasMap.activePackName
        if isInterrupted {
            return "Карта: \(cityName) · пауза на \(progressPct)% — загрузится позже"
        }
        if let totalBytes = store.activePackTotalBytes, totalBytes > 0 {
            let totalMb = max(1, Int((Double(totalBytes) / (1024.0 * 1024.0)).rounded()))
            if isInstalled {
                return "Карта: \(cityName) · \(totalMb) МБ — готова к работе офлайн"
            }
            if progress > 0.0 {
                let downloadedMb: Int
                if let downloadedBytes = store.activePackDownloadedBytes, downloadedBytes >= 0 {
                    downloadedMb = min(totalMb, Int((Double(downloadedBytes) / (1024.0 * 1024.0)).rounded()))
                } else {
                    downloadedMb = min(totalMb, Int((Double(totalMb) * progress).rounded()))
                }
                return "Карта: \(cityName) · \(downloadedMb) МБ из \(totalMb) МБ — загружается в фоне"
            }
            return "Карта: \(cityName) · \(totalMb) МБ — загрузится в фоне"
        }
        if let parsedMb = parseMegabytes(from: store.atlasMap.activePackSizeLabel) {
            let totalMb = max(1, Int(parsedMb.rounded()))
            if isInstalled {
                return "Карта: \(cityName) · \(totalMb) МБ — готова к работе офлайн"
            }
            if progress > 0.0 {
                let downloadedMb = min(totalMb, Int((parsedMb * progress).rounded()))
                return "Карта: \(cityName) · \(downloadedMb) МБ из \(totalMb) МБ — загружается в фоне"
            }
            return "Карта: \(cityName) · \(totalMb) МБ — загрузится в фоне"
        }
        if isInstalled {
            return "Карта: \(cityName) — готова к работе офлайн"
        }
        return "Карта: \(cityName) — загрузится в фоне"
    }

    internal static func parseMegabytes(from label: String) -> Double? {
        let cleaned = label.replacingOccurrences(of: ",", with: ".")
        var numberChars = ""
        var foundDigit = false
        for char in cleaned {
            if char.isNumber || (char == "." && foundDigit && !numberChars.contains(".")) {
                numberChars.append(char)
                if char.isNumber { foundDigit = true }
            } else if foundDigit {
                break
            }
        }
        guard foundDigit, let value = Double(numberChars), value > 0 else { return nil }
        return value
    }
}

// MARK: - Preserved Legacy Onboarding Routes (Zero Breaking API Churn for Router & Tests)

public struct OnboardingImportHealthKitView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)

        TraVerseScrollableColumn {
            Text("Импорт прошлых поездок")
                .tvTextStyle(theme.typography.titleLarge)
                .foregroundStyle(theme.colors.inkPrimary)

            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                Text("Apple Health")
                    .tvTextStyle(theme.typography.sectionTitle)
                    .foregroundStyle(theme.colors.inkPrimary)

                Text("Загрузим велопоездки с Apple Watch и приложений. Данные остаются только на устройстве.")
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(theme.colors.inkSecondary)

                TvPrimaryButton(
                    title: "Открыть из Apple Health",
                    state: store.healthKitOnboarding.isImporting ? .loading : .default
                ) {
                    Task { await store.requestHealthKitImport() }
                }
                .padding(.top, theme.metrics.spacingXs)

                if let errorMessage = store.healthKitOnboarding.errorMessage {
                    TvToast(message: errorMessage, tone: .error)
                } else if let statusMessage = store.healthKitOnboarding.statusMessage {
                    TvToast(message: statusMessage, tone: .success)
                }
            }
            .padding(theme.metrics.spacingLg)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceCard, in: cardShape)

            TvSecondaryButton(title: "Выбрать файлы GPX, FIT или ZIP") {
                store.navigate(to: .importLocalBulkZip)
            }

            Button {
                store.completeOnboardingToAtlas()
            } label: {
                Text("Перейти на карту")
                    .tvTextStyle(theme.typography.bodyPrimary)
                    .foregroundStyle(theme.colors.accentPrimary)
                    .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
            }
            .buttonStyle(.plain)
        }
    }
}

public struct OnboardingTrialSoftSkipView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        TraVerseScrollableColumn {
            HStack {
                Text("TraVerse Pro")
                    .tvTextStyle(theme.typography.titleLarge)
                    .foregroundStyle(theme.colors.inkPrimary)
                Spacer()
                Button {
                    store.continueFreeFromPaywall()
                } label: {
                    TvIconView(.close, size: theme.metrics.spacingLg, color: theme.colors.inkSecondary, weight: .semibold)
                        .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                        .background(theme.colors.surfaceElevated, in: Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Продолжить бесплатно")
            }

            Text("14 дней бесплатно, затем $29.99 в год. Отмена в любой момент.")
                .tvTextStyle(theme.typography.bodySecondary)
                .foregroundStyle(theme.colors.inkSecondary)

            if let errorMessage = store.paywall.errorMessage, !errorMessage.isEmpty {
                TvToast(message: Self.friendlyPaywallError(errorMessage), tone: .error)
            }

            if store.isDevProUnlockActive {
                TvPrimaryButton(title: "Открыть карту") {
                    store.navigate(to: store.preferredAtlasRoute)
                }
            } else {
                TvPrimaryButton(
                    title: "Попробовать 14 дней бесплатно",
                    state: store.paywall.isPurchaseInProgress ? .loading : .default
                ) {
                    store.startSelectedPaywallPurchase()
                }

                TvSecondaryButton(title: "Продолжить бесплатно") {
                    store.continueFreeFromPaywall()
                }
            }
        }
        .onChange(of: store.paywall.accessTier) { tier in
            if tier.hasProAccess {
                store.navigate(to: store.preferredAtlasRoute)
            }
        }
    }

    internal static func friendlyPaywallError(_ raw: String) -> String {
        if raw.localizedCaseInsensitiveContains("not configured")
            || raw.localizedCaseInsensitiveContains("no active store offering") {
            return "Покупки пока не подключены в этой сборке — нажмите «Продолжить бесплатно» ниже."
        }
        return raw
    }
}
