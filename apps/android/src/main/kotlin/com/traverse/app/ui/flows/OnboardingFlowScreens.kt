package com.traverse.app.ui.flows

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.traverse.app.ui.components.AtlasBackdropStyle
import com.traverse.app.ui.components.AtlasMapBackdrop
import com.traverse.app.ui.components.TraVerseGarageThumbSlot
import com.traverse.app.ui.components.TraVerseHeaderBadgeRow
import com.traverse.app.ui.components.hairlineBorder
import com.traverse.app.ui.components.strongBorder
import com.traverse.app.ui.model.AtlasDisplayProjection
import com.traverse.app.ui.model.PaywallDisplayProjection
import com.traverse.designsystem.components.TvDownloadRowCard
import com.traverse.designsystem.components.TvDownloadRowState
import com.traverse.designsystem.components.TvEmptyStateCard
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvInverseHeaderPill
import com.traverse.designsystem.components.TvLeaderRow
import com.traverse.designsystem.components.TvLeaderRowAccent
import com.traverse.designsystem.components.TvMediaSummaryCard
import com.traverse.designsystem.components.TvMediaSummaryStatus
import com.traverse.designsystem.components.TvOverlayBadge
import com.traverse.designsystem.components.TvPrimaryButton
import com.traverse.designsystem.components.TvPrimaryButtonState
import com.traverse.designsystem.components.TvSecondaryButton
import com.traverse.designsystem.components.TvSelectableTierCard
import com.traverse.designsystem.components.TvStatusBanner
import com.traverse.designsystem.components.TvStatusBannerTone
import com.traverse.designsystem.components.TvTactileDock
import com.traverse.designsystem.components.TvTierBadgeTone
import com.traverse.designsystem.components.TvToast
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.generated.LocalTvTheme

@Composable
fun OnboardingWelcomeZeroLoginScreen(
    onOpenAtlas: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            AtlasMapBackdrop(style = AtlasBackdropStyle.STANDARD_QUEST)
            TvOverlayBadge(
                leadingText = "0 ЛОГИНОВ · 100% LOCAL-FIRST",
                trailingText = "traverse.bike",
                icon = TvIcon.Hexagon,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
            )
        }

        TvTactileDock(
            modifier = Modifier.navigationBarsPadding(),
        ) {
            TvInverseHeaderPill(
                title = "TRAVERSE · ВЕЛО-АТЛАС",
                value = "H3 RES 10",
            )
            Text(
                text = "Открывай свой мир\nс каждого выезда",
                style = theme.typography.headingH1.textStyle.copy(fontWeight = FontWeight.Bold),
                color = theme.colors.inkPrimary,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "Туман войны рассеивается там, где проехало твоё колесо. За 10 секунд проложим безопасный офлайн-квест в неизведанные улицы рядом.",
                style = theme.typography.bodyRegular.textStyle,
                color = theme.colors.inkSecondary,
                modifier = Modifier.fillMaxWidth(),
            )
            TvLeaderRow(
                label = "ОФЛАЙН-РОУТИНГ",
                value = "ON-DEVICE VALHALLA",
                accent = TvLeaderRowAccent.Cobalt,
            )
            TvLeaderRow(
                label = "ЗАПИСЬ ТРЕКА",
                value = "WAL 1 ГЦ · 0 ПОТЕРЬ",
                accent = TvLeaderRowAccent.Default,
            )
            TvPrimaryButton(
                title = "ОТКРЫТЬ МОЙ АТЛАС",
                onClick = onOpenAtlas,
            )
        }
    }
}

@Composable
fun OnboardingRegionPackDownloadingScreen(
    atlas: AtlasDisplayProjection,
    onContinueToImport: () -> Unit,
    onDeferToWifi: () -> Unit,
    onRetryOfflinePack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    var retryConfirmed by remember { mutableStateOf(false) }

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
            title = "ШАГ 1 ИЗ 3 · ПРЕВЬЮ 45 С",
            value = "REGION PACK",
        )
        Text(
            text = "Готовим офлайн-карту\nтвоего города",
            style = theme.typography.headingH1.textStyle.copy(fontWeight = FontWeight.Bold),
            color = theme.colors.inkPrimary,
        )
        Text(
            text = "Один компактный Region Pack объединяет векторную карту PMTiles, велограф Valhalla и индекс проезжаемых гексов H3 Res 10.",
            style = theme.typography.bodyRegular.textStyle,
            color = theme.colors.inkSecondary,
        )
        TvDownloadRowCard(
            title = atlas.activePackName,
            subtitle = "46 МБ из ${atlas.activePackSizeMb} МБ · Карта + Valhalla + H3",
            actionLabel = "68%",
            state = TvDownloadRowState.Downloading,
            progress = 0.68f,
        )
        Text(
            text = "ЕСЛИ СЕТЬ ПРЕРВАЛАСЬ (ОФЛАЙН-ВОССТАНОВЛЕНИЕ):",
            style = theme.typography.monoCapsule.textStyle,
            color = theme.colors.inkMuted,
        )
        TvDownloadRowCard(
            title = atlas.activePackName,
            subtitle = if (retryConfirmed) {
                "Возобновлено с 68% · Прогресс сохранён"
            } else {
                "Сеть прервана на 68% · Прогресс сохранён"
            },
            actionLabel = if (retryConfirmed) "68%" else "ПОВТОРИТЬ",
            state = if (retryConfirmed) TvDownloadRowState.Downloading else TvDownloadRowState.OfflineError,
            progress = 0.68f,
            onActionClick = {
                retryConfirmed = true
                onRetryOfflinePack()
            },
        )
        TvStatusBanner(
            title = "ЗАПИСЬ GPS РАБОТАЕТ СРАЗУ БЕЗ ПАКА",
            message = "Базовый обзорный слой мира z0–z6 уже вшит в приложение. Докачку можно отложить до Wi-Fi.",
            tone = TvStatusBannerTone.Amber,
        )
        TvToast(
            message = "Резерв 150 МБ под WAL GPS защищён от ENOSPC",
            tone = TvToastTone.Info,
            showIcon = false,
        )
        TvPrimaryButton(
            title = "ДАЛЕЕ · ПОКА КАЧАЕТСЯ",
            onClick = onContinueToImport,
        )
        TvSecondaryButton(
            title = "ДОКАЧАТЬ ПО WI-FI ПОЗЖЕ",
            onClick = onDeferToWifi,
        )
    }
}

@Composable
fun OnboardingImportHealthOneTapScreen(
    healthImportStatus: String?,
    onConnectHealth: () -> Unit,
    onStartFirstQuestCold: () -> Unit,
    onOpenBulkZipImport: () -> Unit,
    onSkipToTrial: () -> Unit,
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
            title = "ШАГ 2 ИЗ 3 · ИСТОРИЯ ЗАЕЗДОВ",
            value = "IOS / ANDROID",
        )
        Text(
            text = "Раскрой прошлые\nпоездки за 1 тап",
            style = theme.typography.headingH1.textStyle.copy(fontWeight = FontWeight.Bold),
            color = theme.colors.inkPrimary,
        )

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusLg),
            color = theme.colors.surfaceDock,
            border = BorderStroke(theme.strongBorder, theme.colors.borderStrong),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacingLg),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                Text(
                    text = "HEALTH CONNECT / HEALTHKIT · ТОЛЬКО ЧТЕНИЕ",
                    style = theme.typography.monoCapsule.textStyle,
                    color = theme.colors.accentCorridor,
                )
                Text(
                    text = "Найдём вело-треки из часов и фитнес-приложений",
                    style = theme.typography.headingH2.textStyle.copy(fontWeight = FontWeight.Bold),
                    color = theme.colors.inkPrimary,
                )
                Text(
                    text = "Хранится изолированно в hk.sqlite без облачного бэкапа (Apple 5.1.3 / PHI-изоляция). Ни один байт не уходит на сервер.",
                    style = theme.typography.bodyCaption.textStyle,
                    color = theme.colors.inkSecondary,
                )
                TvPrimaryButton(
                    title = "РАСКРЫТЬ ИЗ HEALTH",
                    onClick = onConnectHealth,
                )
            }
        }

        if (!healthImportStatus.isNullOrBlank()) {
            TvToast(
                message = healthImportStatus,
                tone = TvToastTone.Info,
            )
        }

        TvEmptyStateCard(
            eyebrow = "0 ТРЕКОВ В HEALTH / ANDROID / GARMIN",
            title = "Начнём с чистого листа — без ошибок",
            message = "Владельцам Android и Garmin Edge сразу доступен готовый Первый квест от дома или импорт .fit/.gpx/ZIP.",
            primaryActionLabel = "Квест 15 мин (+8 гексов)",
            secondaryActionLabel = "Импорт треков",
            onPrimaryAction = onStartFirstQuestCold,
            onSecondaryAction = onOpenBulkZipImport,
        )

        TvSecondaryButton(
            title = "ИМПОРТ .FIT / .GPX / STRAVA ZIP",
            onClick = onOpenBulkZipImport,
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = theme.metrics.touchMin)
                .clickable(onClick = onSkipToTrial)
                .semantics { role = Role.Button },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Пропустить и перейти к Первому квесту →",
                style = theme.typography.bodyMedium.textStyle.copy(fontWeight = FontWeight.SemiBold),
                color = theme.colors.accentCorridor,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
fun OnboardingTrialSoftSkipScreen(
    paywall: PaywallDisplayProjection,
    onStart14DayTrial: () -> Unit,
    onContinueFree: () -> Unit,
    onOpenGarage: () -> Unit,
    onRestorePurchases: () -> Unit,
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
        TraVerseHeaderBadgeRow(
            leftText = "ШАГ 3 ИЗ 3 · 14Д ТРИАЛ",
            rightButtonLabel = "Бесплатно ×",
            onRightButtonClick = onContinueFree,
        )
        Text(
            text = "Первый квест готов!\nПопробуй TraVerse Pro",
            style = theme.typography.headingH1.textStyle.copy(fontWeight = FontWeight.Bold),
            color = theme.colors.inkPrimary,
        )
        TvMediaSummaryCard(
            eyebrow = "ТВОЙ ПЕРВЫЙ КВЕСТ · 15 МИН · ГОТОВ",
            title = "Парковый круг от дома",
            subtitle = "Безопасный старт в ближайший туман",
            primaryMeta = "5.2 КМ · +11 НОВЫХ ГЕКСОВ",
            secondaryMeta = "VALHALLA · ГОРОД",
            status = TvMediaSummaryStatus.Ready,
            mediaTag = "Гараж ›",
            mediaSlot = { TraVerseGarageThumbSlot() },
            modifier = Modifier.clickable(onClick = onOpenGarage),
        )

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusMd),
            color = theme.colors.accentAmberTint,
            border = BorderStroke(theme.hairlineBorder, theme.colors.accentAmber),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacingLg),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                Text(
                    text = "ЧЕСТНЫЙ 14-ДНЕВНЫЙ ТРИАЛ · НАПОМИНАНИЕ ЗА 3 ДНЯ",
                    style = theme.typography.monoCapsule.textStyle,
                    color = theme.colors.accentAmberInk,
                )
                TvLeaderRow(label = "ДЕНЬ 1 · СЕГОДНЯ", value = "$0 · Весь мир и квесты")
                TvLeaderRow(label = "ДЕНЬ 11 · ПУШ", value = "Напоминание за 3 дня")
                TvLeaderRow(label = "ДЕНЬ 14", value = "$29.99/год · Отмена 1 тап")
            }
        }

        TvSelectableTierCard(
            title = "TraVerse Pro · Годовой",
            priceText = "$29.99 / год",
            subtitle = "~$2.50 / мес · Автопродление, отмена в любой момент",
            isSelected = true,
            onSelect = {},
            badgeText = "14 ДНЕЙ БЕСПЛАТНО · ЛУЧШИЙ ВЫБОР",
            badgeTone = TvTierBadgeTone.Highlighted,
        )

        if (!paywall.errorMessage.isNullOrBlank()) {
            TvToast(message = paywall.errorMessage, tone = TvToastTone.Info)
        }

        TvPrimaryButton(
            title = "НАЧАТЬ 14 ДНЕЙ БЕСПЛАТНО",
            onClick = onStart14DayTrial,
            state = if (paywall.isPurchaseInProgress) TvPrimaryButtonState.Loading else TvPrimaryButtonState.Default,
        )
        TvSecondaryButton(
            title = "ПРОДОЛЖИТЬ БЕСПЛАТНО (${paywall.remainingFreeSmartQuests} КВЕСТА/МЕС)",
            onClick = onContinueFree,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = theme.metrics.touchMin)
                .clickable(onClick = onRestorePurchases),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Zero Data Lock-In: твои гексы и треки всегда остаются с тобой.\nАвтопродление $29.99/год после триала. Восстановить покупки · Условия · Приватность.",
                style = theme.typography.bodyCaption.textStyle,
                color = theme.colors.inkMuted,
                textAlign = TextAlign.Center,
            )
        }
    }
}
