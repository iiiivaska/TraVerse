package com.traverse.app.ui.flows

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.traverse.app.ui.components.TraVerseSecondaryTopBar
import com.traverse.app.ui.components.hairlineBorder
import com.traverse.app.ui.model.PaywallDisplayProjection
import com.traverse.app.ui.support.TraVerseLegalLinksRow
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvIconView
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
    val closeSize = theme.metrics.touchMin + theme.metrics.spacingXs
    val actionHeight = theme.metrics.touchHudSecondary

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingLg),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .defaultMinSize(minHeight = theme.metrics.touchMin)
                    .clickable(onClick = onRestorePurchases),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = if (paywall.isRestoreInProgress) "Восстанавливаем…" else "Восстановить покупки",
                    style = theme.typography.bodySecondary.textStyle,
                    color = theme.colors.inkSecondary,
                )
            }
            Surface(
                modifier = Modifier
                    .size(closeSize)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Продолжить бесплатно"
                    },
                shape = CircleShape,
                color = theme.colors.surfaceElevated,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(onClick = onContinueFree),
                    contentAlignment = Alignment.Center,
                ) {
                    TvIconView(
                        icon = TvIcon.Close,
                        size = theme.metrics.spacingXl,
                        tint = theme.colors.inkPrimary,
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm)) {
            Text(
                text = "TraVerse Pro",
                style = theme.typography.titleLarge.textStyle,
                color = theme.colors.inkPrimary,
            )
            Text(
                text = "Весь мир офлайн, безлимитные маршруты в туман, до 3 зон приватности и несколько велосипедов в гараже. Все ваши поездки всегда остаются у вас.",
                style = theme.typography.bodySecondary.textStyle,
                color = theme.colors.inkSecondary,
            )
        }

        if (paywall.showOfflineRecheckBanner) {
            TvStatusBanner(
                title = "Офлайн-проверка подписки",
                message = "Выйдите в сеть, чтобы обновить статус Pro. Личные поездки, открытая карта и резервная копия полностью доступны.",
                tone = TvStatusBannerTone.Amber,
            )
        }

        TvSelectableTierCard(
            title = "Годовой тариф",
            priceText = paywall.annualPriceLabel,
            subtitle = "14 дней бесплатно, затем автопродление · отмена в любой момент",
            isSelected = paywall.selectedSku == ProductSku.PRO_ANNUAL,
            onSelect = { onSelectSku(ProductSku.PRO_ANNUAL) },
            badgeText = "14 дней бесплатно",
            badgeTone = TvTierBadgeTone.Highlighted,
        )

        TvSelectableTierCard(
            title = "Месячный тариф",
            priceText = paywall.monthlyPriceLabel,
            subtitle = "Помесячное продление без долгой привязки",
            isSelected = paywall.selectedSku == ProductSku.PRO_MONTHLY,
            onSelect = { onSelectSku(ProductSku.PRO_MONTHLY) },
            badgeText = null,
            badgeTone = TvTierBadgeTone.Subtle,
        )

        if (paywall.showFoundingLifetimeOffer) {
            TvSelectableTierCard(
                title = "Навсегда",
                priceText = paywall.lifetimePriceLabel,
                subtitle = "Разовая покупка для всех офлайн-функций",
                isSelected = paywall.selectedSku == ProductSku.FOUNDING_LIFETIME,
                onSelect = { onSelectSku(ProductSku.FOUNDING_LIFETIME) },
                badgeText = null,
                badgeTone = TvTierBadgeTone.Accent,
            )
        }

        if (!paywall.errorMessage.isNullOrBlank()) {
            TvToast(message = paywall.errorMessage, tone = TvToastTone.Info)
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = actionHeight)
                .semantics { role = Role.Button },
            shape = RoundedCornerShape(theme.metrics.radiusLg),
            color = if (paywall.hasProAccess) theme.colors.surfaceElevated else theme.colors.accentPrimary,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = actionHeight)
                    .clickable(enabled = !paywall.isPurchaseInProgress && !paywall.hasProAccess, onClick = onPurchaseSelected)
                    .padding(horizontal = theme.metrics.spacingLg),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (paywall.isPurchaseInProgress) "Оформляем…" else paywall.primaryCtaLabel,
                    style = theme.typography.buttonLabel.textStyle,
                    color = if (paywall.hasProAccess) theme.colors.inkSecondary else theme.colors.inkOnAccent,
                )
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs)
                .semantics { role = Role.Button },
            shape = RoundedCornerShape(theme.metrics.radiusMd),
            color = theme.colors.surfaceElevated,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs)
                    .clickable(onClick = onOpenFreeComparison)
                    .padding(horizontal = theme.metrics.spacingLg),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Сравнить Free и Pro",
                    style = theme.typography.buttonLabel.textStyle,
                    color = theme.colors.inkPrimary,
                )
            }
        }

        Text(
            text = "14 дней бесплатно, затем автопродление ${paywall.legalDisclosurePrice}. Отмена в настройках Google Play за 24 часа до продления.",
            style = theme.typography.captionMetric.textStyle,
            color = theme.colors.inkTertiary,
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
    val rows = listOf(
        "Запись поездок и туман войны" to "Без ограничений в Free и Pro",
        "Импорт .fit, .gpx, .tcx и .zip" to "Без ограничений в Free и Pro",
        "Резервная копия (.zip)" to "Доступна в Free и Pro",
        "Умные петли в туман" to "Free: 3 в месяц · Pro: безлимит",
        "Офлайн-карты регионов" to "Free: 1 город · Pro: весь мир",
        "Экспорт маршрута в GPX" to "Free: 1 · Pro: безлимит",
        "Зоны приватности" to "Free: 1 · Pro: до 3",
        "Велосипеды в гараже" to "Free: 1 · Pro: безлимит",
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase),
    ) {
        TraVerseSecondaryTopBar(
            parentLabel = "TraVerse Pro",
            screenTitle = "Сравнение тарифов",
            onBack = onBackToOffer,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingLg),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingLg),
        ) {
            Text(
                text = "Бесплатная версия остаётся полноценной навсегда. Pro открывает поездки по всему миру.",
                style = theme.typography.bodySecondary.textStyle,
                color = theme.colors.inkSecondary,
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.surfaceCard,
                border = if (theme.isDarkAppearance) {
                    BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
                } else {
                    null
                },
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    rows.forEachIndexed { idx, (feature, value) ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
                            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                        ) {
                            Text(
                                text = feature,
                                style = theme.typography.bodyPrimary.textStyle,
                                color = theme.colors.inkPrimary,
                            )
                            Text(
                                text = value,
                                style = theme.typography.bodySecondary.textStyle,
                                color = theme.colors.inkSecondary,
                            )
                        }
                        if (idx < rows.lastIndex) {
                            HorizontalDivider(
                                thickness = theme.hairlineBorder,
                                color = theme.colors.borderSeparator,
                                modifier = Modifier.padding(horizontal = theme.metrics.spacingLg),
                            )
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = theme.metrics.touchHudSecondary)
                    .semantics { role = Role.Button },
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.accentPrimary,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = theme.metrics.touchHudSecondary)
                        .clickable(onClick = onBackToOffer)
                        .padding(horizontal = theme.metrics.spacingLg),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Выбрать тариф Pro",
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.inkOnAccent,
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs)
                    .semantics { role = Role.Button },
                shape = RoundedCornerShape(theme.metrics.radiusMd),
                color = theme.colors.surfaceElevated,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs)
                        .clickable(onClick = onStayFreeBackToAtlas)
                        .padding(horizontal = theme.metrics.spacingLg),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Остаться на Free",
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                }
            }
        }
    }
}
