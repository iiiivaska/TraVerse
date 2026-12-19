package com.traverse.app.ui.flows

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.traverse.app.ui.components.AtlasBackdropStyle
import com.traverse.app.ui.components.AtlasMapBackdrop
import com.traverse.app.ui.components.TraVerseCompactChipButton
import com.traverse.app.ui.components.TraVerseDockActionChip
import com.traverse.app.ui.components.TraVerseElevationChart
import com.traverse.app.ui.components.TraVerseGarageThumbSlot
import com.traverse.app.ui.model.AtlasDisplayProjection
import com.traverse.app.ui.model.QuestDisplayProjection
import com.traverse.designsystem.components.TvDownloadRowCard
import com.traverse.designsystem.components.TvDownloadRowState
import com.traverse.designsystem.components.TvEmptyStateCard
import com.traverse.designsystem.components.TvFloatingBarAction
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvInverseHeaderPill
import com.traverse.designsystem.components.TvLeaderRow
import com.traverse.designsystem.components.TvLeaderRowAccent
import com.traverse.designsystem.components.TvMediaSummaryCard
import com.traverse.designsystem.components.TvMediaSummaryStatus
import com.traverse.designsystem.components.TvPillSelection
import com.traverse.designsystem.components.TvPillSwitcher
import com.traverse.designsystem.components.TvPrimaryButton
import com.traverse.designsystem.components.TvPrimaryButtonState
import com.traverse.designsystem.components.TvSecondaryButton
import com.traverse.designsystem.components.TvSecondaryButtonState
import com.traverse.designsystem.components.TvStatusBanner
import com.traverse.designsystem.components.TvStatusBannerTone
import com.traverse.designsystem.components.TvTactileDock
import com.traverse.designsystem.components.TvToast
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.components.TvTopFloatingBar
import com.traverse.designsystem.generated.LocalTvTheme

@Composable
fun MapHomeDefaultScreen(
    atlas: AtlasDisplayProjection,
    quest: QuestDisplayProjection,
    onOpenDarkTheme: () -> Unit,
    onOpenReliefMode: () -> Unit,
    onRecenter: () -> Unit,
    onStartQuest: () -> Unit,
    onGenerateNewQuest: () -> Unit,
    onOpenGarage: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenPaywall: () -> Unit,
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
            AtlasMapBackdrop(
                style = AtlasBackdropStyle.STANDARD_QUEST,
                overlayLabel = atlas.privacyOverlayLabel,
            )

            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = theme.metrics.spacingMd),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TvTopFloatingBar(
                    title = "TRAVERSE · ЦЕНТР",
                    actions = listOf(
                        TvFloatingBarAction("layers", TvIcon.Layers, "Рельеф", onOpenReliefMode),
                        TvFloatingBarAction("recenter", TvIcon.Recenter, "Обновить атлас", onRecenter),
                    ),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.safeAreaSide),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvPillSwitcher(
                        leftTitle = "АТЛАС",
                        rightTitle = "РЕЛЬЕФ",
                        selection = TvPillSelection.Left,
                        onSelect = { selection ->
                            if (selection == TvPillSelection.Right) onOpenReliefMode()
                        },
                        modifier = Modifier.weight(1f),
                    )
                    TraVerseCompactChipButton(
                        label = "НОЧЬ ☾",
                        inverted = true,
                        onClick = onOpenDarkTheme,
                    )
                }
            }
        }

        TvTactileDock(
            modifier = Modifier.navigationBarsPadding(),
        ) {
            TvInverseHeaderPill(
                title = "ОТКРЫТО РАЙОНА",
                value = atlas.districtProgressValue,
            )
            TvMediaSummaryCard(
                eyebrow = quest.eyebrowLabel,
                title = quest.questTitle,
                subtitle = quest.questSubtitle,
                primaryMeta = quest.primaryMeta,
                secondaryMeta = quest.secondaryMeta,
                status = if (atlas.isRoutingInProgress) TvMediaSummaryStatus.Downloading else TvMediaSummaryStatus.Ready,
                mediaTag = "Гараж ›",
                mediaSlot = { TraVerseGarageThumbSlot() },
                modifier = Modifier.clickable(onClick = onOpenGarage),
            )
            TvPrimaryButton(
                title = quest.startButtonLabel,
                onClick = onStartQuest,
                state = if (atlas.isRoutingInProgress) TvPrimaryButtonState.Loading else TvPrimaryButtonState.Default,
            )
            TvSecondaryButton(
                title = "НОВЫЙ КВЕСТ В ТУМАН",
                onClick = onGenerateNewQuest,
                state = if (atlas.isRoutingInProgress) TvSecondaryButtonState.Disabled else TvSecondaryButtonState.Default,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TraVerseDockActionChip("ИМПОРТ", onOpenImport, Modifier.weight(1f))
                TraVerseDockActionChip("ПРИВАТНОСТЬ", onOpenPrivacy, Modifier.weight(1f))
                TraVerseDockActionChip("PRO", onOpenPaywall, Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun MapHomeDarkScreen(
    atlas: AtlasDisplayProjection,
    quest: QuestDisplayProjection,
    onOpenLightTheme: () -> Unit,
    onOpenReliefMode: () -> Unit,
    onRecenter: () -> Unit,
    onStartEveningQuest: () -> Unit,
    onGenerateNewQuest: () -> Unit,
    onOpenOffline: () -> Unit,
    onOpenColdStartFog: () -> Unit,
    onOpenGarage: () -> Unit,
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
            AtlasMapBackdrop(
                style = AtlasBackdropStyle.STANDARD_QUEST,
                overlayLabel = atlas.privacyOverlayLabel,
            )

            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = theme.metrics.spacingMd),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TvTopFloatingBar(
                    title = "TRAVERSE · ЦЕНТР",
                    actions = listOf(
                        TvFloatingBarAction("layers", TvIcon.Layers, "Рельеф", onOpenReliefMode),
                        TvFloatingBarAction("recenter", TvIcon.Recenter, "Обновить атлас", onRecenter),
                    ),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.safeAreaSide),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvPillSwitcher(
                        leftTitle = "АТЛАС",
                        rightTitle = "РЕЛЬЕФ",
                        selection = TvPillSelection.Left,
                        onSelect = { selection ->
                            if (selection == TvPillSelection.Right) onOpenReliefMode()
                        },
                        modifier = Modifier.weight(1f),
                    )
                    TraVerseCompactChipButton(
                        label = "ДЕНЬ ☀",
                        inverted = true,
                        onClick = onOpenLightTheme,
                    )
                }
            }
        }

        TvTactileDock(
            modifier = Modifier.navigationBarsPadding(),
        ) {
            TvInverseHeaderPill(
                title = "НОЧНОЙ АТЛАС · ЦЕНТР",
                value = atlas.districtProgressValue,
            )
            TvMediaSummaryCard(
                eyebrow = quest.eyebrowLabel,
                title = quest.questTitle,
                subtitle = quest.questSubtitle,
                primaryMeta = quest.primaryMeta,
                secondaryMeta = quest.secondaryMeta,
                status = if (atlas.isRoutingInProgress) TvMediaSummaryStatus.Downloading else TvMediaSummaryStatus.Ready,
                mediaTag = "Гараж ›",
                mediaSlot = { TraVerseGarageThumbSlot() },
                modifier = Modifier.clickable(onClick = onOpenGarage),
            )
            TvPrimaryButton(
                title = quest.startButtonLabel,
                onClick = onStartEveningQuest,
                state = if (atlas.isRoutingInProgress) TvPrimaryButtonState.Loading else TvPrimaryButtonState.Default,
            )
            TvSecondaryButton(
                title = "НОВЫЙ КВЕСТ В ТУМАН",
                onClick = onGenerateNewQuest,
                state = if (atlas.isRoutingInProgress) TvSecondaryButtonState.Disabled else TvSecondaryButtonState.Default,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TraVerseDockActionChip("ОФЛАЙН", onOpenOffline, Modifier.weight(1f))
                TraVerseDockActionChip("0% ТУМАН", onOpenColdStartFog, Modifier.weight(1f))
                TraVerseDockActionChip("ГАРАЖ", onOpenGarage, Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun MapHomeOfflineScreen(
    atlas: AtlasDisplayProjection,
    quest: QuestDisplayProjection,
    questExportStatusMessage: String?,
    questExportStatusTone: TvToastTone,
    onBackToOnlineMap: () -> Unit,
    onStartOfflineRide: () -> Unit,
    onExportQuestGpx: () -> Unit,
    onRecenter: () -> Unit,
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
            AtlasMapBackdrop(
                style = AtlasBackdropStyle.STANDARD_QUEST,
                overlayLabel = atlas.privacyOverlayLabel,
            )

            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = theme.metrics.spacingMd),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TvTopFloatingBar(
                    title = "АВИАРЕЖИМ · ОФЛАЙН",
                    onChipClick = onBackToOnlineMap,
                    actions = listOf(
                        TvFloatingBarAction("layers", TvIcon.Layers, "К карте", onBackToOnlineMap),
                        TvFloatingBarAction("recenter", TvIcon.Recenter, "Обновить", onRecenter),
                    ),
                )
                TvStatusBanner(
                    title = "ОФЛАЙН-РЕЖИМ · ЛОКАЛЬНЫЙ VALHALLA АКТИВЕН",
                    message = "Region Pack «${atlas.activePackName}» на устройстве: квесты, туман и запись GPS работают на 100% без сети.",
                    tone = TvStatusBannerTone.Amber,
                    modifier = Modifier.padding(horizontal = theme.metrics.safeAreaSide),
                )
            }
        }

        TvTactileDock(
            modifier = Modifier.navigationBarsPadding(),
        ) {
            TvInverseHeaderPill(
                title = "VALHALLA ON-DEVICE",
                value = if (atlas.activePackSizeMb > 0) "ПАК ${atlas.activePackSizeMb} МБ ГОТОВ" else "ПАК НЕ ЗАГРУЖЕН",
            )
            TvDownloadRowCard(
                title = atlas.activePackName,
                subtitle = atlas.activePackSummary,
                actionLabel = if (atlas.activePackSizeMb > 0) "ГОТОВ" else "НЕТ",
                state = if (atlas.activePackSizeMb > 0) TvDownloadRowState.Installed else TvDownloadRowState.Default,
            )
            TvLeaderRow(
                label = "АКТИВНЫЙ КВЕСТ",
                value = if (quest.hasRoute) "${quest.primaryMeta} · 0 КБ СЕТИ" else "0 КБ СЕТИ · ОФЛАЙН ГОТОВ",
                accent = TvLeaderRowAccent.Cobalt,
            )
            TvLeaderRow(
                label = "ПРОФИЛЬ VALHALLA",
                value = quest.profile.upperTagRu,
                accent = TvLeaderRowAccent.Default,
            )
            if (!questExportStatusMessage.isNullOrBlank()) {
                TvToast(
                    message = questExportStatusMessage,
                    tone = questExportStatusTone,
                )
            }
            TvPrimaryButton(
                title = "ПОЕХАЛИ ОФЛАЙН",
                onClick = onStartOfflineRide,
            )
            TvSecondaryButton(
                title = "ЭКСПОРТ КВЕСТА В .GPX (GARMIN / WAHOO)",
                onClick = onExportQuestGpx,
                state = if (quest.hasRoute) TvSecondaryButtonState.Default else TvSecondaryButtonState.Disabled,
            )
        }
    }
}

@Composable
fun MapHomeColdStartFogScreen(
    quest: QuestDisplayProjection,
    onStartFirstQuestRide: () -> Unit,
    onOpenImport: () -> Unit,
    onBuildFirstQuest: () -> Unit,
    onOpenDefaultMap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val primaryAction = if (quest.hasRoute) {
        "Квест ${quest.estimatedMinutes} мин (+${quest.newHexCount} гексов)"
    } else {
        "Первый квест в туман"
    }
    val ctaTitle = if (quest.hasRoute) {
        "СОБРАТЬ ПЕРВЫЙ КВЕСТ · ${quest.estimatedMinutes} МИН"
    } else {
        "СОБРАТЬ ПЕРВЫЙ КВЕСТ В ТУМАН"
    }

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
            AtlasMapBackdrop(style = AtlasBackdropStyle.COLD_START_FOG)
            TvTopFloatingBar(
                title = "0% ОТКРЫТО · СТАРТ",
                onChipClick = onOpenDefaultMap,
                actions = listOf(
                    TvFloatingBarAction("layers", TvIcon.Layers, "К атласу", onOpenDefaultMap),
                    TvFloatingBarAction("recenter", TvIcon.Recenter, "Центр", onOpenDefaultMap),
                ),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = theme.metrics.spacingMd),
            )
        }

        TvTactileDock(
            modifier = Modifier.navigationBarsPadding(),
        ) {
            TvInverseHeaderPill(
                title = "ЛИЧНЫЙ АТЛАС · 0 ГЕКСОВ",
                value = "ГОТОВ К СТАРТУ",
            )
            TvEmptyStateCard(
                eyebrow = "ХОЛОДНЫЙ СТАРТ · 0% ОТКРЫТО",
                title = "Твой мир ждёт первого открытия",
                message = "Раскрой прошлые поездки из .FIT / .GPX / .ZIP или выезжай на первый офлайн-квест прямо от текущей точки.",
                primaryActionLabel = primaryAction,
                secondaryActionLabel = "Импорт треков",
                onPrimaryAction = onStartFirstQuestRide,
                onSecondaryAction = onOpenImport,
            )
            TvPrimaryButton(
                title = ctaTitle,
                onClick = onBuildFirstQuest,
            )
        }
    }
}

@Composable
fun MapReliefModeToggleScreen(
    quest: QuestDisplayProjection,
    onSwitchToAtlas: () -> Unit,
    onStartReliefRide: () -> Unit,
    onRecenter: () -> Unit,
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
            AtlasMapBackdrop(style = AtlasBackdropStyle.RELIEF_HILLSHADE, overlayLabel = "relief · DEM")

            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = theme.metrics.spacingMd),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TvTopFloatingBar(
                    title = "РЕЛЬЕФ",
                    actions = listOf(
                        TvFloatingBarAction("layers", TvIcon.Layers, "Атлас", onSwitchToAtlas),
                        TvFloatingBarAction("recenter", TvIcon.Recenter, "Обновить", onRecenter),
                    ),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.safeAreaSide),
                ) {
                    TvPillSwitcher(
                        leftTitle = "АТЛАС",
                        rightTitle = "РЕЛЬЕФ",
                        selection = TvPillSelection.Right,
                        onSelect = { selection ->
                            if (selection == TvPillSelection.Left) onSwitchToAtlas()
                        },
                        modifier = Modifier.weight(0.65f),
                    )
                    Spacer(modifier = Modifier.weight(0.35f))
                }
            }
        }

        TvTactileDock(
            modifier = Modifier.navigationBarsPadding(),
        ) {
            TvInverseHeaderPill(
                title = "ПРОФИЛЬ ВЫСОТ КВЕСТА",
                value = quest.reliefHeaderValue,
            )
            TraVerseElevationChart(
                peakLabel = quest.reliefPeakLabel,
                elevationProfileMeters = quest.elevationProfileMeters,
            )
            TvLeaderRow(
                label = "НАБОР ВЫСОТЫ / ПРОФИЛЬ",
                value = quest.reliefLeaderValue,
                accent = TvLeaderRowAccent.Amber,
            )
            TvPrimaryButton(
                title = "ПОЕХАЛИ ПО РЕЛЬЕФУ",
                onClick = onStartReliefRide,
            )
        }
    }
}
