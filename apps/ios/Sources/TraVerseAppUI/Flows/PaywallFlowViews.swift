import SwiftUI
import TraVerseDesignSystem

public struct PaywallProOfferView: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)

        TraVerseScrollableColumn {
            TraVerseNavigationBackBar(
                parentLabel: store.backParentTitle,
                title: "TraVerse Pro",
                trailingBadge: store.isDevProUnlockActive ? "DEV PRO" : nil,
                onBack: { store.navigateBack() }
            )

            headerActions(sizing: sizing, pillShape: pillShape)

                if store.isDevProUnlockActive {
                    TvStatusBanner(
                        title: "DEV PRO · DEBUG-СБОРКА",
                        message: "В этой Debug-сборке все функции TraVerse Pro (квесты, гараж, зоны приватности, экспорт) разблокированы автоматически. В Release/TestFlight действует стандартный App Store Paywall.",
                        tone: .amber
                    )
                }

                Text("Весь мир офлайн\nс TraVerse Pro")
                    .tvTextStyle(theme.typography.headingH1)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .fixedSize(horizontal: false, vertical: true)

                TvStatusBanner(
                    title: "ZERO DATA LOCK-IN · НАПОМИНАНИЕ ЗА 3 ДНЯ ДО ОПЛАТЫ",
                    message: "После отмены все твои гексы, треки и .zip бэкап остаются навсегда. Без скрытых списаний и фальшивых таймеров.",
                    tone: .success
                )

                if store.paywall.showOfflineRecheckBanner {
                    TvStatusBanner(
                        title: "ОФЛАЙН-КЭШ СТАТУСА (14 ДНЕЙ)",
                        message: "Проверка подписки выполнится автоматически при появлении сети. Все локальные данные и запись заезда доступны.",
                        tone: .amber
                    )
                }

                TvSelectableTierCard(
                    title: "TraVerse Pro · Годовой",
                    priceText: "\(store.paywall.annualPriceDisplay) / год",
                    subtitle: "Автопродление, отмена в любой момент · 14 дней бесплатно",
                    badgeText: "14 ДНЕЙ БЕСПЛАТНО · ЛУЧШИЙ ВЫБОР",
                    badgeTone: .highlighted,
                    isSelected: store.paywall.selectedSku == .proAnnual
                ) {
                    store.selectPaywallSku(.proAnnual)
                }

                TvSelectableTierCard(
                    title: "TraVerse Pro · Месячный",
                    priceText: "\(store.paywall.monthlyPriceDisplay) / мес",
                    subtitle: "Помесячное продление · Без долгой привязки",
                    badgeText: "ГИБКИЙ СЕЗОННЫЙ",
                    badgeTone: .subtle,
                    isSelected: store.paywall.selectedSku == .proMonthly
                ) {
                    store.selectPaywallSku(.proMonthly)
                }

                if store.paywall.showFoundingLifetimeOffer {
                    TvSelectableTierCard(
                        title: "Founding Lifetime",
                        priceText: "\(store.paywall.lifetimePriceDisplay) разово",
                        subtitle: "Разовая покупка · Весь Solo Pro + базовый Post-MVP",
                        badgeText: "ОКНО ЗАПУСКА v1.0",
                        badgeTone: .accent,
                        isSelected: store.paywall.selectedSku == .foundingLifetime
                    ) {
                        store.selectPaywallSku(.foundingLifetime)
                    }
                }

                if store.paywall.accessTier.hasProAccess {
                    TvToast(
                        message: "TRAVERSE PRO АКТИВЕН · Все офлайн-функции, регионы и квесты разблокированы.",
                        tone: .success
                    )
                }

                if let errorMessage = store.paywall.errorMessage {
                    TvToast(
                        message: Self.localizedBillingError(errorMessage),
                        tone: .error
                    )
                }

                TvPrimaryButton(
                    title: store.paywall.primaryCtaTitle,
                    state: store.paywall.isPurchaseInProgress ? .loading : .default
                ) {
                    store.startSelectedPaywallPurchase()
                }

                TvSecondaryButton(title: "СРАВНИТЬ FREE VS PRO (БЕЗ МАНИПУЛЯЦИЙ)") {
                    store.navigate(to: .paywallProFreeComparison)
                }

            Text("14 дней бесплатно, затем автопродление \(store.paywall.annualPriceDisplay)/год.\nОтмена в настройках Apple ID за 24 ч до продления.")
                .tvTextStyle(theme.typography.bodyCaption)
                .foregroundStyle(theme.colors.inkMuted)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity)

            TraVerseLegalLinksRow()
        }
    }

    public static func localizedBillingError(_ rawMessage: String) -> String {
        let trimmed = rawMessage.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            return "Не удалось выполнить операцию с App Store. Повторите попытку позже."
        }
        let lowercased = trimmed.lowercased()
        if lowercased.contains("billing sdk not configured")
            || lowercased.contains("no active store offering")
            || lowercased.contains("is unavailable in current offering") {
            return "Покупки в этой сборке ещё не подключены к App Store — весь базовый функционал Free уже доступен."
        }
        if lowercased.contains("founding lifetime") && lowercased.contains("unavailable") {
            return "Предложение Founding Lifetime сейчас недоступно — выберите годовой или месячный тариф Pro."
        }
        return trimmed
    }

    @ViewBuilder
    private func headerActions(sizing: TraVerseUiLayoutMetrics, pillShape: RoundedRectangle) -> some View {
        let restoreTitle = store.paywall.isRestoreInProgress ? "Восстанавливаем…" : "Восстановить покупки"
        let restoreButton = Button(action: { store.restorePaywallPurchases() }) {
            Text(restoreTitle)
                .tvTextStyle(theme.typography.bodyCaption)
                .fontWeight(.medium)
                .foregroundStyle(store.paywall.isRestoreInProgress ? theme.colors.inkMuted : theme.colors.inkSecondary)
                .padding(.horizontal, theme.metrics.spacingMd)
                .frame(minHeight: theme.metrics.touchMin)
                .background(theme.colors.surfaceCard, in: pillShape)
        }
        .buttonStyle(.plain)
        .disabled(store.paywall.isRestoreInProgress)

        let closeButton = Button(action: { store.continueFreeFromPaywall() }) {
            Text("Продолжить бесплатно ×")
                .tvTextStyle(theme.typography.bodyCaption)
                .fontWeight(.semibold)
                .foregroundStyle(theme.colors.inkPrimary)
                .padding(.horizontal, sizing.mediumGap)
                .frame(minHeight: theme.metrics.touchMin)
                .background(theme.colors.surfaceDock, in: pillShape)
                .overlay(pillShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
        }
        .buttonStyle(.plain)

        if dynamicTypeSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                closeButton
                restoreButton
            }
        } else {
            HStack(spacing: theme.metrics.spacingSm) {
                restoreButton
                Spacer(minLength: theme.metrics.spacingXs)
                closeButton
            }
        }
    }
}

public struct PaywallProFreeComparisonView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)

        TraVerseScrollableColumn {
            TraVerseNavigationBackBar(
                parentLabel: store.backParentTitle,
                title: "Free vs Pro",
                trailingBadge: store.isDevProUnlockActive ? "DEV PRO" : nil,
                onBack: { store.navigateBack() }
            )

            TvInverseHeaderPill(title: "ЧЕСТНОЕ СРАВНЕНИЕ", value: "FREE · PRO · LIFETIME")

                Text("Щедрый Free навсегда.\nPro — для новых горизонтов.")
                    .tvTextStyle(theme.typography.headingH1)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .fixedSize(horizontal: false, vertical: true)

                VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                    TvLeaderRow(label: "GPS + FOG + H3", value: "FREE ∞ · PRO ∞")
                    TvLeaderRow(label: "ИМПОРТ ZIP / .FIT", value: "FREE ∞ · PRO ∞")
                    TvLeaderRow(label: "РУЧНОЙ .ZIP БЭКАП", value: "FREE ДА · PRO ДА")
                    TvLeaderRow(label: "QUEST-Ы В ТУМАН", value: "FREE 3/М · PRO ∞", accent: .cobalt)
                    TvLeaderRow(label: "REGION PACK-И", value: "FREE 1 · PRO МИР", accent: .cobalt)
                    TvLeaderRow(label: "ЭКСПОРТ .GPX", value: "FREE 1 · PRO ∞", accent: .cobalt)
                    TvLeaderRow(label: "PRIVACY ZONE", value: "FREE 1 · PRO ДО 3", accent: .amber)
                    TvLeaderRow(label: "ВЕЛОГАРАЖ (BIKE)", value: "FREE 1 · PRO ∞", accent: .amber)
                }
                .padding(theme.metrics.spacingLg)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(theme.colors.surfaceCard, in: cardShape)
                .overlay(cardShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))

                VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                    Text("ЧЕСТНЫЕ ГРАНИЦЫ FOUNDING LIFETIME (\(store.paywall.lifetimePriceDisplay))")
                        .tvTextStyle(theme.typography.monoCapsule)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .fixedSize(horizontal: false, vertical: true)

                    Text("Покрывает весь Solo Pro и базовый Post-MVP (облачный синк, Friend-сравнение, async Group Ride). Не включает будущие платные серверные аддоны (live-радар/AI). Офлайн-кэш статуса 7–14 дней.")
                        .tvTextStyle(theme.typography.bodyCaption)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(theme.metrics.spacingLg)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(theme.colors.surfaceCard, in: cardShape)
                .overlay(cardShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))

                TvPrimaryButton(title: "ВЫБРАТЬ ТАРИФ PRO (\(store.paywall.annualPriceDisplay)/ГОД)") {
                    store.selectPaywallSku(.proAnnual)
                    store.navigate(to: .paywallProOffer)
                }

            TvSecondaryButton(title: "ОСТАТЬСЯ НА FREE · В АТЛАС") {
                store.continueFreeFromPaywall()
            }
        }
    }
}
