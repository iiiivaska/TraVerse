package com.traverse.app.ui.flows

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.traverse.app.ui.components.TraVerseCompactChipButton
import com.traverse.app.ui.components.TraVerseTintedInfoCard
import com.traverse.app.ui.components.hairlineBorder
import com.traverse.app.ui.model.PaywallDisplayProjection
import com.traverse.app.ui.support.TraVerseLegalLinksRow
import com.traverse.designsystem.components.TvInverseHeaderPill
import com.traverse.designsystem.components.TvLeaderRow
import com.traverse.designsystem.components.TvLeaderRowAccent
import com.traverse.designsystem.components.TvPrimaryButton
import com.traverse.designsystem.components.TvPrimaryButtonState
import com.traverse.designsystem.components.TvSecondaryButton
import com.traverse.designsystem.components.TvSelectableTierCard
import com.traverse.designsystem.components.TvStatusBanner
import com.traverse.designsystem.components.TvStatusBannerTone
import com.traverse.designsystem.components.TvTierBadgeTone
import com.traverse.designsystem.components.TvToast
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.domain.entitlements.ProductSku

@Composable
fun PaywallProOfferScreen(
    paywall: PaywallDisplayProjection,
    onSelectSku: (ProductSku) -> Unit,
    onPurchaseSelected: () -> Unit,
    onRestorePurchases: () -> Unit,
    onContinueFree: () -> Unit,
    onOpenFreeComparison: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TraVerseCompactChipButton(
                label = if (paywall.isRestoreInProgress) "Восстановление…" else "Восстановить покупки",
                onClick = onRestorePurchases,
            )
            TraVerseCompactChipButton(
                label = "Продолжить бесплатно ×",
                onClick = onContinueFree,
            )
        }

        Text(
            text = "Весь мир офлайн\nс TraVerse Pro",
            style = theme.typography.headingH1.textStyle.copy(fontWeight = FontWeight.Bold),
            color = theme.colors.inkPrimary,
        )

        TvStatusBanner(
            title = "ZERO DATA LOCK-IN · НАПОМИНАНИЕ ЗА 3 ДНЯ ДО ОПЛАТЫ",
            message = "После отмены все твои гексы, треки и .zip бэкап остаются навсегда. Без скрытых списаний и фальшивых таймеров.",
            tone = TvStatusBannerTone.Success,
        )

        if (paywall.showOfflineRecheckBanner) {
            TvStatusBanner(
                title = "ОФЛАЙН-ПРОВЕРКА ПОДПИСКИ",
                message = "Выйди в сеть, чтобы обновить статус Pro. Личные гексы, треки и .zip бэкап полностью доступны.",
                tone = TvStatusBannerTone.Amber,
            )
        }

        TvSelectableTierCard(
            title = "TraVerse Pro · Годовой",
            priceText = paywall.annualPriceLabel,
            subtitle = "Автопродление, отмена в любой момент · 14 дней бесплатно",
            isSelected = paywall.selectedSku == ProductSku.PRO_ANNUAL,
            onSelect = { onSelectSku(ProductSku.PRO_ANNUAL) },
            badgeText = "14 ДНЕЙ БЕСПЛАТНО · ЛУЧШИЙ ВЫБОР",
            badgeTone = TvTierBadgeTone.Highlighted,
        )

        TvSelectableTierCard(
            title = "TraVerse Pro · Месячный",
            priceText = paywall.monthlyPriceLabel,
            subtitle = "Помесячное продление · Без долгой привязки",
            isSelected = paywall.selectedSku == ProductSku.PRO_MONTHLY,
            onSelect = { onSelectSku(ProductSku.PRO_MONTHLY) },
            badgeText = "ГИБКИЙ СЕЗОННЫЙ",
            badgeTone = TvTierBadgeTone.Subtle,
        )

        if (paywall.showFoundingLifetimeOffer) {
            TvSelectableTierCard(
                title = "Founding Lifetime",
                priceText = paywall.lifetimePriceLabel,
                subtitle = "Разовая покупка · Весь Solo Pro + базовый Post-MVP",
                isSelected = paywall.selectedSku == ProductSku.FOUNDING_LIFETIME,
                onSelect = { onSelectSku(ProductSku.FOUNDING_LIFETIME) },
                badgeText = "ОКНО ЗАПУСКА V1.0",
                badgeTone = TvTierBadgeTone.Accent,
            )
        }

        if (!paywall.errorMessage.isNullOrBlank()) {
            TvToast(message = paywall.errorMessage, tone = TvToastTone.Info)
        }

        TvPrimaryButton(
            title = paywall.primaryCtaLabel,
            onClick = onPurchaseSelected,
            state = when {
                paywall.isPurchaseInProgress -> TvPrimaryButtonState.Loading
                paywall.hasProAccess -> TvPrimaryButtonState.Disabled
                else -> TvPrimaryButtonState.Default
            },
        )

        TvSecondaryButton(
            title = "СРАВНИТЬ FREE VS PRO (БЕЗ МАНИПУЛЯЦИЙ)",
            onClick = onOpenFreeComparison,
        )

        Text(
            text = "14 дней бесплатно, затем автопродление ${paywall.legalDisclosurePrice}.\nОтмена в настройках Google Play за 24 ч до продления.",
            style = theme.typography.bodyCaption.textStyle,
            color = theme.colors.inkMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )

        TraVerseLegalLinksRow()
    }
}

@Composable
fun PaywallProFreeComparisonScreen(
    onBackToOffer: () -> Unit,
    onStayFreeBackToAtlas: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingLg),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
    ) {
        TvInverseHeaderPill(
            title = "ЧЕСТНОЕ СРАВНЕНИЕ",
            value = "FREE · PRO · LIFETIME",
        )
        Text(
            text = "Щедрый Free навсегда.\nPro — для новых горизонтов.",
            style = theme.typography.headingH1.textStyle.copy(fontWeight = FontWeight.Bold),
            color = theme.colors.inkPrimary,
        )

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusLg),
            color = theme.colors.surfaceDock,
            border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacingLg),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            ) {
                TvLeaderRow("GPS + FOG + H3", "FREE ∞ · PRO ∞", accent = TvLeaderRowAccent.Default)
                TvLeaderRow("ИМПОРТ ZIP / .FIT", "FREE ∞ · PRO ∞", accent = TvLeaderRowAccent.Default)
                TvLeaderRow("РУЧНОЙ .ZIP БЭКАП", "FREE ДА · PRO ДА", accent = TvLeaderRowAccent.Default)
                TvLeaderRow("QUEST-Ы В ТУМАН", "FREE 3/М · PRO ∞", accent = TvLeaderRowAccent.Cobalt)
                TvLeaderRow("REGION PACK-И", "FREE 1 · PRO МИР", accent = TvLeaderRowAccent.Cobalt)
                TvLeaderRow("ЭКСПОРТ .GPX", "FREE 1 · PRO ∞", accent = TvLeaderRowAccent.Cobalt)
                TvLeaderRow("PRIVACY ZONE", "FREE 1 · PRO ДО 3", accent = TvLeaderRowAccent.Amber)
                TvLeaderRow("ВЕЛОГАРАЖ (BIKE)", "FREE 1 · PRO ∞", accent = TvLeaderRowAccent.Amber)
            }
        }

        TraVerseTintedInfoCard(
            eyebrow = "ЧЕСТНЫЕ ГРАНИЦЫ FOUNDING LIFETIME ($79.99)",
            body = "Покрывает весь Solo Pro и базовый Post-MVP (облачный синк, Friend-сравнение, async Group Ride). Не включает будущие платные серверные аддоны (live-радар/AI). Офлайн-кэш статуса 7–14 дней.",
            isBlueInfo = false,
        )

        TvPrimaryButton(
            title = "ВЫБРАТЬ ТАРИФ PRO ($29.99/ГОД)",
            onClick = onBackToOffer,
        )
        TvSecondaryButton(
            title = "ОСТАТЬСЯ НА FREE · В АТЛАС",
            onClick = onStayFreeBackToAtlas,
        )
    }
}
