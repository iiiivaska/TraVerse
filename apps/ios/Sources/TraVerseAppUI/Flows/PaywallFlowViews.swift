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
        let ctaTitle: String = {
            if store.paywall.accessTier.hasProAccess { return "TraVerse Pro активен" }
            if store.paywall.isPurchasePending { return "Ожидание подтверждения…" }
            switch store.paywall.selectedSku {
            case .proAnnual: return "Попробовать 14 дней · \(store.paywall.annualPriceDisplay)/год"
            case .proMonthly: return "Оформить Pro · \(store.paywall.monthlyPriceDisplay)/мес"
            case .foundingLifetime: return "Founding Lifetime · \(store.paywall.lifetimePriceDisplay)"
            }
        }()

        TraVerseScrollableColumn {
            TraVerseNavigationBackBar(
                parentLabel: store.backParentTitle,
                title: "TraVerse Pro",
                onBack: { store.navigateBack() }
            )

            headerActions(sizing: sizing, pillShape: pillShape)

            if store.isDevProUnlockActive {
                TvStatusBanner(
                    title: "Режим разработки",
                    message: "В этой сборке все функции TraVerse Pro открыты автоматически. В релизе действует стандартная подписка App Store.",
                    tone: .amber
                )
            }

            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                Text("Весь мир офлайн\nс TraVerse Pro")
                    .tvTextStyle(theme.typography.titleLarge)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .fixedSize(horizontal: false, vertical: true)

                Text("Все офлайн-карты городов, безлимит велосипедов в гараже, до 3 зон приватности и умные петли в туман. Ваши поездки и резервные копии всегда остаются с вами.")
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if store.paywall.showOfflineRecheckBanner {
                TvStatusBanner(
                    title: "Офлайн-режим",
                    message: "Статус подписки обновится при подключении к сети. Все локальные поездки и запись доступны.",
                    tone: .amber
                )
            }

            TvSelectableTierCard(
                title: "Годовая подписка",
                priceText: "\(store.paywall.annualPriceDisplay) / год",
                subtitle: "14 дней бесплатно, затем автопродление. Отмена в любой момент.",
                badgeText: "Выгоднее",
                badgeTone: .highlighted,
                isSelected: store.paywall.selectedSku == .proAnnual
            ) {
                store.selectPaywallSku(.proAnnual)
            }

            TvSelectableTierCard(
                title: "Месячная подписка",
                priceText: "\(store.paywall.monthlyPriceDisplay) / мес",
                subtitle: "Гибкое помесячное продление без долгой привязки.",
                badgeText: "Помесячно",
                badgeTone: .subtle,
                isSelected: store.paywall.selectedSku == .proMonthly
            ) {
                store.selectPaywallSku(.proMonthly)
            }

            if store.paywall.showFoundingLifetimeOffer {
                TvSelectableTierCard(
                    title: "Founding Lifetime",
                    priceText: "\(store.paywall.lifetimePriceDisplay) разово",
                    subtitle: "Разовая покупка для ранних пользователей TraVerse.",
                    badgeText: "Разово",
                    badgeTone: .accent,
                    isSelected: store.paywall.selectedSku == .foundingLifetime
                ) {
                    store.selectPaywallSku(.foundingLifetime)
                }
            }

            if store.paywall.accessTier.hasProAccess {
                TvToast(
                    message: "TraVerse Pro активен — все регионы, квесты и гараж открыты.",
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
                title: ctaTitle,
                state: store.paywall.isPurchaseInProgress ? .loading : .default
            ) {
                store.startSelectedPaywallPurchase()
            }

            TvSecondaryButton(title: "Сравнить Free и Pro") {
                store.navigate(to: .paywallProFreeComparison)
            }

            Text("14 дней бесплатно, затем автопродление \(store.paywall.annualPriceDisplay)/год. Отмена в настройках Apple ID за 24 часа до продления.")
                .tvTextStyle(theme.typography.captionMetric)
                .foregroundStyle(theme.colors.inkTertiary)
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
                .tvTextStyle(theme.typography.bodySecondary)
                .fontWeight(.medium)
                .foregroundStyle(store.paywall.isRestoreInProgress ? theme.colors.inkTertiary : theme.colors.inkSecondary)
                .padding(.horizontal, theme.metrics.spacingMd)
                .frame(minHeight: theme.metrics.touchMin)
                .background(theme.colors.surfaceCard, in: pillShape)
        }
        .buttonStyle(.plain)
        .disabled(store.paywall.isRestoreInProgress)

        let closeButton = Button(action: { store.continueFreeFromPaywall() }) {
            HStack(spacing: theme.metrics.spacingXs) {
                Text("Продолжить на Free")
                    .tvTextStyle(theme.typography.bodySecondary)
                    .fontWeight(.semibold)
                    .foregroundStyle(theme.colors.inkPrimary)
                TvIconView(.close, size: theme.metrics.spacingMd, color: theme.colors.inkSecondary, weight: .semibold)
            }
            .padding(.horizontal, theme.metrics.spacingMd)
            .frame(minHeight: theme.metrics.touchMin)
            .background(theme.colors.surfaceCard, in: pillShape)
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
                title: "Free и Pro",
                onBack: { store.navigateBack() }
            )

            Text("Сравнение тарифов")
                .tvTextStyle(theme.typography.titleLarge)
                .foregroundStyle(theme.colors.inkPrimary)
                .fixedSize(horizontal: false, vertical: true)

            VStack(spacing: 0) {
                comparisonRow(feature: "Запись поездок и туман войны", free: "Без лимита", pro: "Без лимита", sizing: sizing, showDivider: true)
                comparisonRow(feature: "Импорт GPX, FIT, TCX и архивов", free: "Без лимита", pro: "Без лимита", sizing: sizing, showDivider: true)
                comparisonRow(feature: "Резервная копия (.zip)", free: "Доступно", pro: "Доступно", sizing: sizing, showDivider: true)
                comparisonRow(feature: "Офлайн-карты городов", free: "1 город", pro: "Весь мир", sizing: sizing, showDivider: true)
                comparisonRow(feature: "Умные петли в туман", free: "3 в месяц", pro: "Без лимита", sizing: sizing, showDivider: true)
                comparisonRow(feature: "Зоны приватности", free: "1 зона", pro: "До 3 зон", sizing: sizing, showDivider: true)
                comparisonRow(feature: "Велосипеды в Гараже", free: "1 байк", pro: "Без лимита", sizing: sizing, showDivider: false)
            }
            .background(theme.colors.surfaceCard, in: cardShape)

            TvPrimaryButton(title: "Выбрать TraVerse Pro (\(store.paywall.annualPriceDisplay)/год)") {
                store.selectPaywallSku(.proAnnual)
                store.navigate(to: .paywallProOffer)
            }

            TvSecondaryButton(title: "Остаться на Free") {
                store.continueFreeFromPaywall()
            }
        }
    }

    private func comparisonRow(
        feature: String,
        free: String,
        pro: String,
        sizing: TraVerseUiLayoutMetrics,
        showDivider: Bool
    ) -> some View {
        VStack(spacing: 0) {
            HStack(spacing: theme.metrics.spacingSm) {
                Text(feature)
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Text(free)
                    .tvTextStyle(theme.typography.captionMetric)
                    .foregroundStyle(theme.colors.inkSecondary)
                Text(pro)
                    .tvTextStyle(theme.typography.captionMetric)
                    .fontWeight(.semibold)
                    .foregroundStyle(theme.colors.accentPrimary)
            }
            .padding(.horizontal, theme.metrics.spacingLg)
            .padding(.vertical, theme.metrics.spacingMd)

            if showDivider {
                Rectangle()
                    .fill(theme.colors.borderSeparator)
                    .frame(height: sizing.hairline)
                    .padding(.leading, theme.metrics.spacingLg)
            }
        }
    }
}
