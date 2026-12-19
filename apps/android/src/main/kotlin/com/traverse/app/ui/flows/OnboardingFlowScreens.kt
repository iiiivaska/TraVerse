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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.traverse.app.di.RegionPackDownloadUiState
import com.traverse.app.ui.components.AtlasBackdropStyle
import com.traverse.app.ui.components.AtlasMapBackdrop
import com.traverse.app.ui.components.TraVerseGarageThumbSlot
import com.traverse.app.ui.components.TraVerseHeaderBadgeRow
import com.traverse.app.ui.components.hairlineBorder
import com.traverse.app.ui.components.strongBorder
import com.traverse.app.ui.model.AtlasDisplayProjection
import com.traverse.app.ui.model.PaywallDisplayProjection
import com.traverse.app.ui.model.QuestDisplayProjection
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.domain.quest.QuestRouteMetrics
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
import kotlin.math.roundToInt

internal data class OnboardingDownloadCardProjection(
    val title: String,
    val subtitle: String,
    val actionLabel: String,
    val state: TvDownloadRowState,
    val progress: Float,
    val isActionClickable: Boolean,
)

internal fun projectOnboardingDownloadCard(
    atlas: AtlasDisplayProjection,
    downloadState: RegionPackDownloadUiState,
    catalogPackName: String? = null,
    catalogTotalBytes: Long? = null,
): OnboardingDownloadCardProjection {
    val packTitle = catalogPackName?.takeIf { it.isNotBlank() }
        ?: atlas.activePackName.takeUnless { it == "Нет загруженного пака" }
        ?: "Москва · Центр"
    val catalogMb = catalogTotalBytes?.takeIf { it > 0L }?.let(::bytesToDisplayMb)

    return when (downloadState) {
        RegionPackDownloadUiState.Idle -> {
            val subtitle = if (catalogMb != null) {
                "$catalogMb МБ · Карта PMTiles + Valhalla + H3"
            } else {
                "Карта PMTiles + Valhalla + H3 Res 10"
            }
            OnboardingDownloadCardProjection(
                title = packTitle,
                subtitle = subtitle,
                actionLabel = "СКАЧАТЬ",
                state = TvDownloadRowState.Default,
                progress = 0f,
                isActionClickable = true,
            )
        }

        is RegionPackDownloadUiState.Downloading -> {
            val pct = (downloadState.fraction * 100.0).roundToInt().coerceIn(0, 100)
            val totalBytes = downloadState.totalBytes.takeIf { it > 0L } ?: catalogTotalBytes ?: 0L
            val subtitle = if (totalBytes > 0L) {
                val downloadedMb = bytesToDisplayMb(downloadState.downloadedBytes)
                val totalMb = bytesToDisplayMb(totalBytes).coerceAtLeast(1)
                "$downloadedMb МБ из $totalMb МБ · $pct%"
            } else {
                "Подготовка загрузки Region Pack · $pct%"
            }
            OnboardingDownloadCardProjection(
                title = packTitle,
                subtitle = subtitle,
                actionLabel = "$pct%",
                state = TvDownloadRowState.Downloading,
                progress = downloadState.fraction.toFloat().coerceIn(0f, 1f),
                isActionClickable = false,
            )
        }

        is RegionPackDownloadUiState.Installed -> {
            val sizeMb = atlas.activePackSizeMb.takeIf { it > 0 } ?: catalogMb
            val subtitle = if (sizeMb != null) {
                "$sizeMb МБ · Офлайн-карта, Valhalla и H3 готовы"
            } else {
                "Офлайн-карта, Valhalla и H3 готовы"
            }
            OnboardingDownloadCardProjection(
                title = packTitle,
                subtitle = subtitle,
                actionLabel = "ГОТОВ",
                state = TvDownloadRowState.Installed,
                progress = 1f,
                isActionClickable = false,
            )
        }

        is RegionPackDownloadUiState.Failed -> {
            OnboardingDownloadCardProjection(
                title = packTitle,
                subtitle = downloadState.redactedMessage,
                actionLabel = "ПОВТОРИТЬ",
                state = TvDownloadRowState.OfflineError,
                progress = downloadState.lastFraction.toFloat().coerceIn(0f, 1f),
                isActionClickable = true,
            )
        }
    }
}

private fun bytesToDisplayMb(bytes: Long): Int =
    (bytes.coerceAtLeast(0L).toDouble() / (1024.0 * 1024.0)).roundToInt()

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
    downloadState: RegionPackDownloadUiState,
    onContinueToImport: () -> Unit,
    onDeferToWifi: () -> Unit,
    onRetryOfflinePack: () -> Unit,
    modifier: Modifier = Modifier,
    catalogPackName: String? = null,
    catalogTotalBytes: Long? = null,
) {
    val theme = LocalTvTheme.current
    val card = projectOnboardingDownloadCard(
        atlas = atlas,
        downloadState = downloadState,
        catalogPackName = catalogPackName,
        catalogTotalBytes = catalogTotalBytes,
    )
    val isInstalled = downloadState is RegionPackDownloadUiState.Installed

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
            title = "ШАГ 1 ИЗ 3 · ОФЛАЙН-АТЛАС",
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
            title = card.title,
            subtitle = card.subtitle,
            actionLabel = card.actionLabel,
            state = card.state,
            progress = card.progress,
            onActionClick = if (card.isActionClickable) onRetryOfflinePack else null,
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
            title = if (isInstalled) "ДАЛЕЕ" else "ДАЛЕЕ · ПОКА КАЧАЕТСЯ",
            onClick = onContinueToImport,
        )
        if (!isInstalled) {
            TvSecondaryButton(
                title = "ДОКАЧАТЬ ПО WI-FI ПОЗЖЕ",
                onClick = onDeferToWifi,
            )
        }
    }
}

@Composable
fun OnboardingImportHealthOneTapScreen(
    onPickLocalImport: () -> Unit,
    onStartFirstQuestCold: () -> Unit,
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
            title = "ШАГ 2 ИЗ 3 · ИСТОРИЯ ЗАЕЗДОВ · ANDROID",
            value = "LOCAL-FIRST",
        )
        Text(
            text = "Раскрой прошлые\nпоездки с устройства",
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
                    text = "ЛОКАЛЬНЫЙ ИМПОРТ · ANDROID SAF",
                    style = theme.typography.monoCapsule.textStyle,
                    color = theme.colors.accentCorridor,
                )
                Text(
                    text = "Импортируй треки из Strava, Garmin или файлов",
                    style = theme.typography.headingH2.textStyle.copy(fontWeight = FontWeight.Bold),
                    color = theme.colors.inkPrimary,
                )
                Text(
                    text = "Поддерживаются .FIT, .GPX, .TCX и архивы .ZIP. Файлы обрабатываются 100% на устройстве с автоматической дедупликацией гексов H3.",
                    style = theme.typography.bodyCaption.textStyle,
                    color = theme.colors.inkSecondary,
                )
                TvPrimaryButton(
                    title = "ИМПОРТ .FIT / .GPX / STRAVA ZIP",
                    onClick = onPickLocalImport,
                )
            }
        }

        TvEmptyStateCard(
            eyebrow = "СТАРТ С ЧИСТОГО ЛИСТА",
            title = "Готовый офлайн-квест прямо от точки старта",
            message = "Если прошлых архивов под рукой нет, начни с короткого 15-минутного велоквеста и открой первые гексы рядом.",
            primaryActionLabel = "Первый квест 15 мин",
            secondaryActionLabel = "Импорт треков",
            onPrimaryAction = onStartFirstQuestCold,
            onSecondaryAction = onPickLocalImport,
        )

        TvSecondaryButton(
            title = "Первый квест 15 мин",
            onClick = onStartFirstQuestCold,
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
                text = "Пропустить и перейти дальше →",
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
    quest: QuestDisplayProjection = TraVerseUiProjector.projectQuest(QuestRouteMetrics.empty()),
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
            eyebrow = quest.eyebrowLabel,
            title = quest.questTitle,
            subtitle = quest.questSubtitle,
            primaryMeta = quest.primaryMeta,
            secondaryMeta = quest.secondaryMeta,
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
