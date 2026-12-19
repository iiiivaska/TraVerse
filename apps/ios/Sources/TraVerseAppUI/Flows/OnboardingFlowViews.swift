import SwiftUI
import TraVerseDesignSystem

public struct OnboardingWelcomeView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)

        ZStack(alignment: .bottom) {
            VStack(spacing: 0) {
                TraVerseMapViewportBackdrop(
                    context: store.makeMapViewportContext(for: .atlasCorridor),
                    provider: store.mapViewportProvider
                )
                    .frame(maxWidth: .infinity, minHeight: sizing.mapHeroHeight)
                    .overlay(alignment: .top) {
                        TvOverlayBadge(
                            leadingText: "0 ЛОГИНОВ · 100% LOCAL-FIRST",
                            trailingText: "traverse.bike",
                            icon: .hexagon,
                            surfacePreference: store.surfaceGlassPreference,
                            overrideReduceTransparency: store.overrideReduceTransparency
                        )
                        .padding(.horizontal, theme.metrics.safeAreaSide)
                        .padding(.top, theme.metrics.spacingLg)
                    }
                Spacer(minLength: 0)
            }
            .background(theme.colors.surfaceBase)

            TvTactileDock(
                showGrabHandle: true,
                surfacePreference: store.surfaceGlassPreference,
                overrideReduceTransparency: store.overrideReduceTransparency
            ) {
                VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                    TvInverseHeaderPill(title: "TRAVERSE · ВЕЛО-АТЛАС", value: "H3 RES 10")

                    Text("Открывай свой мир\nс каждого выезда")
                        .tvTextStyle(theme.typography.headingH1)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .fixedSize(horizontal: false, vertical: true)

                    Text("Туман войны рассеивается там, где проехало твоё колесо. За 10 секунд проложим безопасный офлайн-квест в неизведанные улицы рядом.")
                        .tvTextStyle(theme.typography.bodyRegular)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .fixedSize(horizontal: false, vertical: true)

                    TvLeaderRow(label: "ОФЛАЙН-РОУТИНГ", value: "ON-DEVICE VALHALLA", accent: .cobalt)
                    TvLeaderRow(label: "ЗАПИСЬ ТРЕКА", value: "WAL 1 ГЦ · 0 ПОТЕРЬ", accent: .default)

                    TvPrimaryButton(title: "ОТКРЫТЬ МОЙ АТЛАС") {
                        store.navigate(to: .onboardingRegionPack)
                    }
                }
            }
        }
        .background(theme.colors.surfaceBase)
    }
}

public struct OnboardingRegionPackDownloadingView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let progress = min(max(store.atlasMap.activeDownloadProgress, 0.0), 1.0)
        let progressPct = Int((progress * 100.0).rounded())
        let isInterrupted = store.atlasMap.hasOfflineDownloadInterruption && !store.isRegionPackDownloading
        let isInstalled = !isInterrupted && progress >= 1.0 && !store.isRegionPackDownloading
        let rowState: TvDownloadRowState = {
            if isInterrupted { return .offlineError }
            if isInstalled { return .installed }
            return .downloading
        }()
        let rowActionLabel: String = {
            if isInterrupted { return "ПОВТОРИТЬ" }
            if isInstalled { return "ГОТОВ" }
            return "\(progressPct)%"
        }()
        let rowSubtitle = Self.downloadSubtitle(
            store: store,
            progress: progress,
            progressPct: progressPct,
            isInterrupted: isInterrupted,
            isInstalled: isInstalled
        )

        TraVerseScrollableColumn {
            TvInverseHeaderPill(title: "ШАГ 1 ИЗ 3 · ПРЕВЬЮ 45 С", value: "REGION PACK")

                Text("Готовим офлайн-карту\nтвоего города")
                    .tvTextStyle(theme.typography.headingH1)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .fixedSize(horizontal: false, vertical: true)

                Text("Один компактный Region Pack объединяет векторную карту PMTiles, велограф Valhalla и индекс проезжаемых гексов H3 Res 10.")
                    .tvTextStyle(theme.typography.bodyRegular)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .fixedSize(horizontal: false, vertical: true)

                TvDownloadRowCard(
                    title: store.atlasMap.activePackName,
                    subtitle: rowSubtitle,
                    actionLabel: rowActionLabel,
                    state: rowState,
                    progress: progress,
                    onAction: isInterrupted ? {
                        Task {
                            await store.retryRegionPackDownload()
                        }
                    } : nil
                )

                if let errorMessage = store.atlasMap.errorMessage {
                    TvToast(message: errorMessage, tone: .error)
                }

                TvStatusBanner(
                    title: "ЗАПИСЬ GPS РАБОТАЕТ СРАЗУ БЕЗ ПАКА",
                    message: "Базовый обзорный слой мира z0–z6 уже вшит в приложение. Докачку можно отложить до Wi-Fi.",
                    tone: .amber
                )

                TvToast(
                    message: "Резерв 150 МБ под WAL GPS защищён от ENOSPC",
                    tone: .info,
                    showIcon: false
                )

                TvPrimaryButton(title: isInstalled ? "ДАЛЕЕ · ПАК ГОТОВ" : "ДАЛЕЕ · ПОКА КАЧАЕТСЯ") {
                    store.navigate(to: .onboardingImportHealthKit)
                }

                if !isInstalled {
                    TvSecondaryButton(title: "ДОКАЧАТЬ ПО WI-FI ПОЗЖЕ") {
                        store.navigate(to: .onboardingImportHealthKit)
                    }
                }
        }
    }

    internal static func downloadSubtitle(
        store: TraVerseUiStore,
        progress: Double,
        progressPct: Int,
        isInterrupted: Bool,
        isInstalled: Bool
    ) -> String {
        if isInterrupted {
            return "Сеть прервана на \(progressPct)% · Прогресс сохранён"
        }
        if let totalBytes = store.activePackTotalBytes, totalBytes > 0 {
            let totalMb = max(1, Int((Double(totalBytes) / (1024.0 * 1024.0)).rounded()))
            if isInstalled {
                return "\(totalMb) МБ · Карта + Valhalla + H3 готовы офлайн"
            }
            let downloadedMb: Int
            if let downloadedBytes = store.activePackDownloadedBytes, downloadedBytes >= 0 {
                downloadedMb = min(totalMb, Int((Double(downloadedBytes) / (1024.0 * 1024.0)).rounded()))
            } else {
                downloadedMb = min(totalMb, Int((Double(totalMb) * progress).rounded()))
            }
            return "\(downloadedMb) МБ из \(totalMb) МБ · Карта + Valhalla + H3"
        }
        if let parsedMb = parseMegabytes(from: store.atlasMap.activePackSizeLabel) {
            let totalMb = max(1, Int(parsedMb.rounded()))
            if isInstalled {
                return "\(store.atlasMap.activePackSizeLabel) · Карта + Valhalla + H3 готовы офлайн"
            }
            let downloadedMb = min(totalMb, Int((parsedMb * progress).rounded()))
            return "\(downloadedMb) МБ из \(store.atlasMap.activePackSizeLabel) · Карта + Valhalla + H3"
        }
        if isInstalled {
            return "Карта + Valhalla + H3 готовы офлайн"
        }
        return "Подготовка загрузки · Карта + Valhalla + H3"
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

public struct OnboardingImportHealthKitView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)

        TraVerseScrollableColumn {
            TvInverseHeaderPill(title: "ШАГ 2 ИЗ 3 · ИСТОРИЯ ЗАЕЗДОВ", value: "APPLE HEALTH")

                Text("Раскрой прошлые\nпоездки за 1 тап")
                    .tvTextStyle(theme.typography.headingH1)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .fixedSize(horizontal: false, vertical: true)

                // INVARIANT: Apple 5.1.3(i) — explicitly communicate isolated hk.sqlite storage with zero cloud/backup upload.
                VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                    Text("iOS · APPLE HEALTHKIT (ТОЛЬКО ЧТЕНИЕ)")
                        .tvTextStyle(theme.typography.monoCapsule)
                        .foregroundStyle(theme.colors.accentCorridor)
                        .fixedSize(horizontal: false, vertical: true)

                    Text("Найдём вело-треки с Apple Watch и приложений")
                        .tvTextStyle(theme.typography.headingH2)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .fixedSize(horizontal: false, vertical: true)

                    Text("Хранится изолированно в hk.sqlite без iCloud-бэкапа (Apple 5.1.3). Ни один байт не уходит на сервер.")
                        .tvTextStyle(theme.typography.bodyCaption)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .fixedSize(horizontal: false, vertical: true)

                    TvPrimaryButton(
                        title: "РАСКРЫТЬ ИЗ APPLE HEALTH",
                        state: store.healthKitOnboarding.isImporting ? .loading : .default
                    ) {
                        Task {
                            await store.requestHealthKitImport()
                        }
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
                .background(theme.colors.surfaceDock, in: cardShape)
                .overlay(cardShape.strokeBorder(theme.colors.borderStrong, lineWidth: sizing.borderMedium))

                TvEmptyStateCard(
                    eyebrow: "0 ТРЕКОВ В HEALTH / GARMIN",
                    title: "Начнём с чистого листа — без ошибок",
                    message: "Даже без истории в Apple Health или с велокомпьютером Garmin Edge сразу доступен Первый квест от дома или импорт .fit/.gpx/ZIP.",
                    primaryActionLabel: "Квест 15 мин (+8 гексов)",
                    secondaryActionLabel: "Импорт треков",
                    onPrimaryAction: { store.navigate(to: .mapHomeColdStartFog) },
                    onSecondaryAction: { store.navigate(to: .importLocalBulkZip) }
                )

                TvSecondaryButton(title: "ИМПОРТ .FIT / .GPX / STRAVA ZIP") {
                    store.navigate(to: .importLocalBulkZip)
                }

            Button(action: { store.navigate(to: .onboardingTrialSoftSkip) }) {
                Text("Пропустить и перейти к Первому квесту →")
                    .tvTextStyle(theme.typography.bodyMedium)
                    .foregroundStyle(theme.colors.accentCorridor)
                    .multilineTextAlignment(.center)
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
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)

        TraVerseScrollableColumn {
            HStack(spacing: theme.metrics.spacingSm) {
                    Text("ШАГ 3 ИЗ 3 · 14Д ТРИАЛ")
                        .tvTextStyle(theme.typography.monoCapsule)
                        .foregroundStyle(theme.colors.inkMuted)
                        .fixedSize(horizontal: false, vertical: true)

                    Spacer(minLength: theme.metrics.spacingSm)

                    Button(action: { store.continueFreeFromPaywall() }) {
                        Text("Бесплатно ×")
                            .tvTextStyle(theme.typography.bodyCaption)
                            .fontWeight(.semibold)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .padding(.horizontal, sizing.mediumGap)
                            .frame(minHeight: theme.metrics.touchMin)
                            .background(theme.colors.surfaceCard, in: pillShape)
                            .overlay(pillShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
                    }
                    .buttonStyle(.plain)
                }

                Text("Первый квест готов!\nПопробуй TraVerse Pro")
                    .tvTextStyle(theme.typography.headingH1)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .fixedSize(horizontal: false, vertical: true)

                TvMediaSummaryCard(
                    eyebrow: "ТВОЙ ПЕРВЫЙ КВЕСТ · 15 МИН · ГОТОВ",
                    title: "Парковый круг от дома",
                    subtitle: "Безопасный старт в ближайший туман",
                    primaryMeta: "5.2 КМ · +11 НОВЫХ ГЕКСОВ",
                    secondaryMeta: "VALHALLA · ГОРОД",
                    status: .ready,
                    mediaTag: "Гараж ›"
                ) {
                    TraVerseMiniGarageThumbnail()
                }

                VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                    Text("ЧЕСТНЫЙ 14-ДНЕВНЫЙ ТРИАЛ · НАПОМИНАНИЕ ЗА 3 ДНЯ")
                        .tvTextStyle(theme.typography.monoCapsule)
                        .foregroundStyle(theme.colors.accentAmberInk)
                        .fixedSize(horizontal: false, vertical: true)

                    TvLeaderRow(label: "ДЕНЬ 1 · СЕГОДНЯ", value: "$0 · Весь мир и квесты")
                    TvLeaderRow(label: "ДЕНЬ 11 · ПУШ", value: "Напоминание за 3 дня")
                    TvLeaderRow(label: "ДЕНЬ 14", value: "$29.99/год · Отмена 1 тап")
                }
                .padding(theme.metrics.spacingLg)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(theme.colors.accentAmberTint, in: cardShape)
                .overlay(cardShape.strokeBorder(theme.colors.accentAmberBorder, lineWidth: sizing.borderMedium))

                TvSelectableTierCard(
                    title: "TraVerse Pro · Годовой",
                    priceText: "$29.99 / год",
                    subtitle: "~$2.50 / мес · Автопродление, отмена в любой момент",
                    badgeText: "14 ДНЕЙ БЕСПЛАТНО · ЛУЧШИЙ ВЫБОР",
                    badgeTone: .highlighted,
                    isSelected: true
                ) {
                    store.selectPaywallSku(.proAnnual)
                }

                if let errorMessage = store.paywall.errorMessage, !errorMessage.isEmpty {
                    TvToast(
                        message: Self.friendlyPaywallError(errorMessage),
                        tone: .error
                    )
                }

                if store.isDevProUnlockActive {
                    TvStatusBanner(
                        title: "DEV PRO АКТИВЕН (DEBUG-СБОРКА)",
                        message: "В Debug-сборке все функции TraVerse Pro уже открыты — можно сразу переходить к Атласу.",
                        tone: .amber
                    )

                    TvPrimaryButton(title: "ОТКРЫТЬ АТЛАС (DEV PRO)") {
                        store.navigate(to: store.preferredAtlasRoute)
                    }
                } else {
                    TvPrimaryButton(
                        title: "НАЧАТЬ 14 ДНЕЙ БЕСПЛАТНО",
                        state: store.paywall.isPurchaseInProgress ? .loading : .default
                    ) {
                        store.startSelectedPaywallPurchase()
                    }

                    TvSecondaryButton(title: "ПРОДОЛЖИТЬ БЕСПЛАТНО (3 КВЕСТА/МЕС)") {
                        store.continueFreeFromPaywall()
                    }
                }

            Text("Zero Data Lock-In: твои гексы и треки всегда остаются с тобой.\nАвтопродление $29.99/год после триала. Восстановить покупки · Условия · Приватность.")
                .tvTextStyle(theme.typography.bodyCaption)
                .foregroundStyle(theme.colors.inkMuted)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity)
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
