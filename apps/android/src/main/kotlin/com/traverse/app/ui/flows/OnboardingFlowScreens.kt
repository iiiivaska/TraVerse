package com.traverse.app.ui.flows

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.traverse.app.di.RegionPackDownloadUiState
import com.traverse.app.ui.components.AtlasBackdropStyle
import com.traverse.app.ui.components.AtlasMapBackdrop
import com.traverse.app.ui.components.hairlineBorder
import com.traverse.app.ui.components.strongBorder
import com.traverse.app.ui.model.AtlasDisplayProjection
import com.traverse.app.ui.model.PaywallDisplayProjection
import com.traverse.app.ui.model.QuestDisplayProjection
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.designsystem.components.TvDownloadRowState
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvIconView
import com.traverse.designsystem.components.TvPrimaryButton
import com.traverse.designsystem.components.TvPrimaryButtonState
import com.traverse.designsystem.components.TvSecondaryButton
import com.traverse.designsystem.components.TvSelectableTierCard
import com.traverse.designsystem.components.TvTierBadgeTone
import com.traverse.designsystem.components.TvToast
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.QuestRouteMetrics
import kotlin.math.roundToInt

internal data class OnboardingDownloadCardProjection(
    val title: String,
    val subtitle: String,
    val actionLabel: String,
    val state: TvDownloadRowState,
    val progress: Float,
    val isActionClickable: Boolean,
)

internal data class OnboardingBikeStyleOption(
    val profile: BikeValhallaProfile,
    val labelRu: String,
    val icon: TvIcon,
)

internal val ONBOARDING_BIKE_STYLE_OPTIONS: List<OnboardingBikeStyleOption> = listOf(
    OnboardingBikeStyleOption(BikeValhallaProfile.CITY, "Город", TvIcon.Bicycle),
    OnboardingBikeStyleOption(BikeValhallaProfile.ROAD, "Шоссе", TvIcon.Bolt),
    OnboardingBikeStyleOption(BikeValhallaProfile.LIGHT_GRAVEL, "Гравий", TvIcon.Cycleway),
    OnboardingBikeStyleOption(BikeValhallaProfile.MTB, "MTB", TvIcon.Elevation),
)

internal fun projectOnboardingDownloadCard(
    atlas: AtlasDisplayProjection,
    downloadState: RegionPackDownloadUiState,
    catalogPackName: String? = null,
    catalogTotalBytes: Long? = null,
): OnboardingDownloadCardProjection {
    val packTitle = catalogPackName?.takeIf { it.isNotBlank() }
        ?: atlas.activePackName.takeUnless { it == "Нет загруженного пака" }
        ?: "Москва"
    val catalogMb = catalogTotalBytes?.takeIf { it > 0L }?.let(::bytesToDisplayMb)

    return when (downloadState) {
        RegionPackDownloadUiState.Idle -> {
            val subtitle = if (catalogMb != null) {
                "Карта · $catalogMb МБ — загрузится в фоне"
            } else {
                "Карта города — загрузится в фоне"
            }
            OnboardingDownloadCardProjection(
                title = packTitle,
                subtitle = subtitle,
                actionLabel = "Скачать",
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
                "Загрузка карты — $pct%"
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
                "Карта ($sizeMb МБ) готова к работе без интернета"
            } else {
                "Карта готова к работе без интернета"
            }
            OnboardingDownloadCardProjection(
                title = packTitle,
                subtitle = subtitle,
                actionLabel = "Готово",
                state = TvDownloadRowState.Installed,
                progress = 1f,
                isActionClickable = false,
            )
        }

        is RegionPackDownloadUiState.Failed -> {
            OnboardingDownloadCardProjection(
                title = packTitle,
                subtitle = "Не удалось загрузить карту — можно повторить позже",
                actionLabel = "Повторить",
                state = TvDownloadRowState.OfflineError,
                progress = downloadState.lastFraction.toFloat().coerceIn(0f, 1f),
                isActionClickable = true,
            )
        }
    }
}

internal fun formatOnboardingMapStatusLine(
    atlas: AtlasDisplayProjection,
    downloadState: RegionPackDownloadUiState,
    catalogPackName: String? = null,
    catalogTotalBytes: Long? = null,
): String {
    val city = catalogPackName?.takeIf { it.isNotBlank() }
        ?: atlas.activePackName.takeUnless { it == "Нет загруженного пака" }
        ?: "Москва"
    val sizeMb = (catalogTotalBytes?.takeIf { it > 0L }?.let(::bytesToDisplayMb)
        ?: atlas.activePackSizeMb.takeIf { it > 0 })
    return when (downloadState) {
        is RegionPackDownloadUiState.Installed ->
            if (sizeMb != null) "Карта: $city · $sizeMb МБ — готова к работе офлайн"
            else "Карта: $city — готова к работе офлайн"

        is RegionPackDownloadUiState.Downloading -> {
            val pct = (downloadState.fraction * 100.0).roundToInt().coerceIn(0, 100)
            if (sizeMb != null) "Карта: $city · $sizeMb МБ — загружается ($pct%)"
            else "Карта: $city — загружается ($pct%)"
        }

        is RegionPackDownloadUiState.Failed ->
            "Карта: $city — загрузим в фоне при подключении к сети"

        RegionPackDownloadUiState.Idle ->
            if (sizeMb != null) "Карта: $city · $sizeMb МБ — загрузится в фоне"
            else "Карта: $city — загрузится в фоне"
    }
}

private fun bytesToDisplayMb(bytes: Long): Int =
    (bytes.coerceAtLeast(0L).toDouble() / (1024.0 * 1024.0)).roundToInt()

/**
 * Step 1 of 2 (TraVerse 2.0): Live fogged MapLibre canvas + clean frosted glass card.
 * Zero badges, zero technical jargon, zero system prompts before entering the map.
 */
@Composable
fun OnboardingWelcomeZeroLoginScreen(
    onOpenAtlas: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val cardCorner = theme.metrics.radiusXl + theme.metrics.spacingXs

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(theme.mapFog.ground),
    ) {
        AtlasMapBackdrop(style = AtlasBackdropStyle.COLD_START_FOG)

        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingLg),
            shape = RoundedCornerShape(cardCorner),
            color = theme.colors.surfaceCard.copy(alpha = 0.98f),
            border = BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator),
            shadowElevation = theme.elevation.dock.elevation,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacing2xl),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            ) {
                Text(
                    text = "Открывай город с каждой поездкой",
                    style = theme.typography.titleScreen.textStyle,
                    color = theme.colors.inkPrimary,
                )
                Text(
                    text = "Проезжай по новым улицам — туман рассеется. Всё работает офлайн и хранится только на телефоне.",
                    style = theme.typography.bodySecondary.textStyle,
                    color = theme.colors.inkSecondary,
                )
                Spacer(modifier = Modifier.height(theme.metrics.spacingXs))
                OnboardingAccentButton(
                    title = "Продолжить",
                    onClick = onOpenAtlas,
                )
            }
        }
    }
}

/**
 * Step 2 of 2 (TraVerse 2.0): Riding style 2x2 selector + calm offline map status + Open Map.
 * Zero ENOSPC/WAL/paywall/tech jargon.
 */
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
    selectedStyle: BikeValhallaProfile = BikeValhallaProfile.CITY,
    onSelectStyle: (BikeValhallaProfile) -> Unit = {},
    onOpenMap: () -> Unit = onContinueToImport,
    onImportPastRides: () -> Unit = onContinueToImport,
) {
    val theme = LocalTvTheme.current
    val mapStatusLine = formatOnboardingMapStatusLine(
        atlas = atlas,
        downloadState = downloadState,
        catalogPackName = catalogPackName,
        catalogTotalBytes = catalogTotalBytes,
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacing2xl),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingLg),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingLg),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm)) {
                Text(
                    text = "Как вы катаетесь?",
                    style = theme.typography.titleLarge.textStyle,
                    color = theme.colors.inkPrimary,
                )
                Text(
                    text = "Подберём подходящие маршруты и скачаем карту города для работы без интернета.",
                    style = theme.typography.bodySecondary.textStyle,
                    color = theme.colors.inkSecondary,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                ) {
                    OnboardingBikeStyleCard(
                        option = ONBOARDING_BIKE_STYLE_OPTIONS[0],
                        isSelected = selectedStyle == ONBOARDING_BIKE_STYLE_OPTIONS[0].profile,
                        onClick = { onSelectStyle(ONBOARDING_BIKE_STYLE_OPTIONS[0].profile) },
                        modifier = Modifier.weight(1f),
                    )
                    OnboardingBikeStyleCard(
                        option = ONBOARDING_BIKE_STYLE_OPTIONS[1],
                        isSelected = selectedStyle == ONBOARDING_BIKE_STYLE_OPTIONS[1].profile,
                        onClick = { onSelectStyle(ONBOARDING_BIKE_STYLE_OPTIONS[1].profile) },
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                ) {
                    OnboardingBikeStyleCard(
                        option = ONBOARDING_BIKE_STYLE_OPTIONS[2],
                        isSelected = selectedStyle == ONBOARDING_BIKE_STYLE_OPTIONS[2].profile,
                        onClick = { onSelectStyle(ONBOARDING_BIKE_STYLE_OPTIONS[2].profile) },
                        modifier = Modifier.weight(1f),
                    )
                    OnboardingBikeStyleCard(
                        option = ONBOARDING_BIKE_STYLE_OPTIONS[3],
                        isSelected = selectedStyle == ONBOARDING_BIKE_STYLE_OPTIONS[3].profile,
                        onClick = { onSelectStyle(ONBOARDING_BIKE_STYLE_OPTIONS[3].profile) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (downloadState is RegionPackDownloadUiState.Failed) {
                            Modifier.clickable(onClick = onRetryOfflinePack)
                        } else {
                            Modifier
                        },
                    ),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvIconView(
                    icon = if (downloadState is RegionPackDownloadUiState.Installed) TvIcon.Check else TvIcon.DownloadOffline,
                    size = theme.metrics.spacingLg,
                    tint = theme.colors.inkSecondary,
                )
                Text(
                    text = mapStatusLine,
                    style = theme.typography.bodySecondary.textStyle,
                    color = theme.colors.inkSecondary,
                    textAlign = TextAlign.Center,
                )
            }

            OnboardingAccentButton(
                title = "Открыть карту",
                onClick = onOpenMap,
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = theme.metrics.touchMin)
                    .clickable(onClick = onImportPastRides)
                    .semantics { role = Role.Button },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Импортировать прошлые поездки",
                    style = theme.typography.bodySecondary.textStyle,
                    color = theme.colors.inkSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun OnboardingBikeStyleCard(
    option: OnboardingBikeStyleOption,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val cardHeight = theme.metrics.touchHudPrimary + theme.metrics.spacing2xl
    val bgColor = if (isSelected) theme.colors.accentPrimaryTint else theme.colors.surfaceCard
    val border = if (isSelected) {
        BorderStroke(theme.strongBorder, theme.colors.accentPrimary)
    } else {
        null
    }
    val iconTint = if (isSelected) theme.colors.accentPrimary else theme.colors.inkPrimary

    Surface(
        modifier = modifier
            .height(cardHeight)
            .semantics {
                role = Role.RadioButton
                selected = isSelected
            },
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = bgColor,
        border = border,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .clickable(onClick = onClick)
                .padding(theme.metrics.spacingLg),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm, Alignment.CenterVertically),
            horizontalAlignment = Alignment.Start,
        ) {
            TvIconView(
                icon = option.icon,
                size = theme.metrics.spacing2xl,
                tint = iconTint,
            )
            Text(
                text = option.labelRu,
                style = theme.typography.sectionTitle.textStyle,
                color = theme.colors.inkPrimary,
            )
        }
    }
}

@Composable
private fun OnboardingAccentButton(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics { role = Role.Button },
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = theme.colors.accentPrimary,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = theme.metrics.touchHudSecondary)
                .clickable(onClick = onClick)
                .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = title,
                style = theme.typography.buttonLabel.textStyle,
                color = theme.colors.inkOnAccent,
                textAlign = TextAlign.Center,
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
            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacing2xl),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingLg),
    ) {
        Text(
            text = "Импортировать прошлые поездки",
            style = theme.typography.titleLarge.textStyle,
            color = theme.colors.inkPrimary,
        )
        Text(
            text = "Поддерживаются файлы .fit, .gpx, .tcx и архивы .zip. Поездки обрабатываются прямо на телефоне.",
            style = theme.typography.bodySecondary.textStyle,
            color = theme.colors.inkSecondary,
        )
        OnboardingAccentButton(
            title = "Выбрать файлы",
            onClick = onPickLocalImport,
        )
        TvSecondaryButton(
            title = "Открыть карту",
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
                text = "Пропустить",
                style = theme.typography.bodySecondary.textStyle,
                color = theme.colors.inkSecondary,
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
            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacing2xl),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
    ) {
        Text(
            text = "TraVerse Pro",
            style = theme.typography.titleLarge.textStyle,
            color = theme.colors.inkPrimary,
        )
        Text(
            text = "14 дней бесплатно. Безлимит офлайн-карт и умных петель в туман, отмена в любой момент.",
            style = theme.typography.bodySecondary.textStyle,
            color = theme.colors.inkSecondary,
        )
        TvSelectableTierCard(
            title = "Годовой тариф",
            priceText = paywall.annualPriceLabel,
            subtitle = "14 дней бесплатно, затем продление раз в год",
            isSelected = true,
            onSelect = {},
            badgeText = "14 дней бесплатно",
            badgeTone = TvTierBadgeTone.Highlighted,
        )
        if (!paywall.errorMessage.isNullOrBlank()) {
            TvToast(message = paywall.errorMessage, tone = TvToastTone.Info)
        }
        TvPrimaryButton(
            title = "Попробовать 14 дней бесплатно",
            onClick = onStart14DayTrial,
            state = if (paywall.isPurchaseInProgress) TvPrimaryButtonState.Loading else TvPrimaryButtonState.Default,
        )
        TvSecondaryButton(
            title = "Продолжить бесплатно",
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
                text = "Восстановить покупки",
                style = theme.typography.bodySecondary.textStyle,
                color = theme.colors.inkSecondary,
                textAlign = TextAlign.Center,
            )
        }
    }
}
