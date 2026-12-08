import SwiftUI
import TraVerseDesignSystem

public struct OnboardingWelcomeZeroLoginView: View {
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
        let progressPct = Int((store.atlasMap.activeDownloadProgress * 100.0).rounded())
        let downloadedMb = Int((68.0 * store.atlasMap.activeDownloadProgress).rounded())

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
                    subtitle: "\(downloadedMb) МБ из \(store.atlasMap.activePackSizeLabel) · Карта + Valhalla + H3",
                    actionLabel: "\(progressPct)%",
                    state: .downloading,
                    progress: store.atlasMap.activeDownloadProgress
                )

                Text("ЕСЛИ СЕТЬ ПРЕРВАЛАСЬ (ГИПОТЕЗА БАГА №2):")
                    .tvTextStyle(theme.typography.monoCapsule)
                    .foregroundStyle(theme.colors.inkMuted)
                    .fixedSize(horizontal: false, vertical: true)

                TvDownloadRowCard(
                    title: store.atlasMap.activePackName,
                    subtitle: "Сеть прервана на \(progressPct)% · Прогресс сохранён",
                    actionLabel: "ПОВТОРИТЬ",
                    state: store.atlasMap.hasOfflineDownloadInterruption ? .offlineError : .downloading,
                    progress: store.atlasMap.activeDownloadProgress,
                    onAction: {
                        Task {
                            await store.retryRegionPackDownload()
                        }
                    }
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

                TvPrimaryButton(title: "ДАЛЕЕ · ПОКА КАЧАЕТСЯ") {
                    store.navigate(to: .onboardingImportHealthKit)
                }

            TvSecondaryButton(title: "ДОКАЧАТЬ ПО WI-FI ПОЗЖЕ") {
                store.navigate(to: .onboardingImportHealthKit)
            }
        }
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
            TvInverseHeaderPill(title: "ШАГ 2 ИЗ 3 · ИСТОРИЯ ЗАЕЗДОВ", value: "iOS / ANDROID")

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
                    eyebrow: "0 ТРЕКОВ В HEALTH / ANDROID / GARMIN",
                    title: "Начнём с чистого листа — без ошибок",
                    message: "Владельцам Android и Garmin Edge сразу доступен готовый Первый квест от дома или импорт .fit/.gpx/ZIP.",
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

                TvPrimaryButton(
                    title: "НАЧАТЬ 14 ДНЕЙ БЕСПЛАТНО",
                    state: store.paywall.isPurchaseInProgress ? .loading : .default
                ) {
                    store.startSelectedPaywallPurchase()
                    store.navigate(to: .mapHomeDefault)
                }

                TvSecondaryButton(title: "ПРОДОЛЖИТЬ БЕСПЛАТНО (3 КВЕСТА/МЕС)") {
                    store.continueFreeFromPaywall()
                }

            Text("Zero Data Lock-In: твои гексы и треки всегда остаются с тобой.\nАвтопродление $29.99/год после триала. Восстановить покупки · Условия · Приватность.")
                .tvTextStyle(theme.typography.bodyCaption)
                .foregroundStyle(theme.colors.inkMuted)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity)
        }
    }
}
