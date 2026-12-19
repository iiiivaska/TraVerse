package com.traverse.app.ui.flows

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.traverse.app.ui.components.AtlasBackdropStyle
import com.traverse.app.ui.components.AtlasMapBackdrop
import com.traverse.app.ui.components.TraVerseCompactChipButton
import com.traverse.app.ui.components.TraVerseElevationChart
import com.traverse.app.ui.components.TraVerseSecondaryTopBar
import com.traverse.app.ui.components.hairlineBorder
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
private fun AtlasCompactQuestDock(
    headerTitle: String,
    atlas: AtlasDisplayProjection,
    quest: QuestDisplayProjection,
    onStartQuest: () -> Unit,
    onGenerateNewQuest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(
            topStart = theme.metrics.radiusXl,
            topEnd = theme.metrics.radiusXl,
            bottomStart = 0.dp,
            bottomEnd = 0.dp,
        ),
        color = theme.colors.surfaceAtlasDock,
        border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = theme.metrics.safeAreaSide,
                    vertical = theme.metrics.spacingMd,
                ),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        ) {
            TvInverseHeaderPill(
                title = headerTitle,
                value = atlas.districtProgressValue,
            )
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusMd),
                color = theme.colors.surfaceAtlasCard,
                border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(theme.metrics.spacingMd),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                ) {
                    Text(
                        text = quest.eyebrowLabel,
                        style = theme.typography.monoCapsule.textStyle,
                        color = theme.colors.hudMetricAccent,
                        maxLines = 1,
                    )
                    Text(
                        text = quest.questTitle,
                        style = theme.typography.headingH2.textStyle.copy(fontWeight = FontWeight.Bold),
                        color = theme.colors.inkPrimary,
                        maxLines = 1,
                    )
                    Text(
                        text = quest.questSubtitle,
                        style = theme.typography.bodyCaption.textStyle,
                        color = theme.colors.inkSecondary,
                        maxLines = 2,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = quest.primaryMeta,
                            style = theme.typography.monoLabel.textStyle.copy(fontWeight = FontWeight.Bold),
                            color = theme.colors.inkPrimary,
                            maxLines = 1,
                        )
                        Text(
                            text = quest.secondaryMeta,
                            style = theme.typography.monoCapsule.textStyle,
                            color = theme.colors.inkMuted,
                            maxLines = 1,
                        )
                    }
                }
            }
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
        }
    }
}

@Composable
fun MapHomeDefaultScreen(
    atlas: AtlasDisplayProjection,
    quest: QuestDisplayProjection,
    onOpenDarkTheme: () -> Unit,
    onOpenReliefMode: () -> Unit,
    onRecenter: () -> Unit,
    onStartQuest: () -> Unit,
    onGenerateNewQuest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.mapFog.ground),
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
                    title = "TRAVERSE",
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

        AtlasCompactQuestDock(
            headerTitle = "ОТКРЫТО РАЙОНА",
            atlas = atlas,
            quest = quest,
            onStartQuest = onStartQuest,
            onGenerateNewQuest = onGenerateNewQuest,
        )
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
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.mapFog.ground),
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
                    title = "TRAVERSE",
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

        AtlasCompactQuestDock(
            headerTitle = "ОТКРЫТО РАЙОНА",
            atlas = atlas,
            quest = quest,
            onStartQuest = onStartEveningQuest,
            onGenerateNewQuest = onGenerateNewQuest,
        )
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
        TraVerseSecondaryTopBar(
            parentLabel = "Настройки",
            screenTitle = "Офлайн-паки",
            onBack = onBackToOnlineMap,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            AtlasMapBackdrop(
                style = AtlasBackdropStyle.STANDARD_QUEST,
                overlayLabel = atlas.privacyOverlayLabel,
            )

            TvStatusBanner(
                title = "ОФЛАЙН-РЕЖИМ · ЛОКАЛЬНЫЙ VALHALLA АКТИВЕН",
                message = "Region Pack «${atlas.activePackName}» на устройстве: квесты, туман и запись GPS работают на 100% без сети.",
                tone = TvStatusBannerTone.Amber,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
            )
        }

        TvTactileDock(
            showGrabHandle = false,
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
                onActionClick = onRecenter,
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
            .background(theme.mapFog.ground),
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

        TvTactileDock {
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
            .background(theme.mapFog.ground),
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

        TvTactileDock {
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
