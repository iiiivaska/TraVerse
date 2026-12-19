package com.traverse.app.ui.flows

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.traverse.app.ui.components.AtlasBackdropStyle
import com.traverse.app.ui.components.AtlasMapBackdrop
import com.traverse.app.ui.components.TraVerseCompactChipButton
import com.traverse.app.ui.components.TraVerseElevationChart
import com.traverse.app.ui.components.TraVerseSecondaryTopBar
import com.traverse.app.ui.components.hairlineBorder
import com.traverse.app.ui.model.AtlasDisplayProjection
import com.traverse.app.ui.model.ManualRouteBuilderProjection
import com.traverse.app.ui.model.QuestDisplayProjection
import com.traverse.domain.model.HexId
import com.traverse.presentation.packs.RegionPackItemUiModel
import com.traverse.presentation.packs.RegionPackManagerUiState
import java.util.Locale
import kotlin.math.roundToInt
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
    manualRoute: ManualRouteBuilderProjection,
    onStartQuest: () -> Unit,
    onGenerateNewQuest: () -> Unit,
    onToggleManualRouteBuilder: () -> Unit,
    onRemoveManualRouteHex: (HexId) -> Unit,
    onToggleManualRouteLoop: () -> Unit,
    onClearManualRoute: () -> Unit,
    onStartManualRouteRide: () -> Unit,
    onExportManualRouteGpx: () -> Unit,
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
        if (manualRoute.isActive) {
            AtlasManualRouteBuilderDockContent(
                manualRoute = manualRoute,
                onCloseBuilder = onToggleManualRouteBuilder,
                onRemoveHex = onRemoveManualRouteHex,
                onToggleLoop = onToggleManualRouteLoop,
                onClear = onClearManualRoute,
                onStartRide = onStartManualRouteRide,
                onExportGpx = onExportManualRouteGpx,
            )
        } else {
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
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = quest.questTitle,
                            style = theme.typography.headingH2.textStyle.copy(fontWeight = FontWeight.Bold),
                            color = theme.colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = quest.questSubtitle,
                            style = theme.typography.bodyCaption.textStyle,
                            color = theme.colors.inkSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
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
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = quest.secondaryMeta,
                                style = theme.typography.monoCapsule.textStyle,
                                color = theme.colors.inkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                TvPrimaryButton(
                    title = quest.startButtonLabel,
                    onClick = onStartQuest,
                    state = if (atlas.isRoutingInProgress) TvPrimaryButtonState.Loading else TvPrimaryButtonState.Default,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                ) {
                    TvSecondaryButton(
                        title = "НОВЫЙ КВЕСТ",
                        onClick = onGenerateNewQuest,
                        state = if (atlas.isRoutingInProgress) TvSecondaryButtonState.Disabled else TvSecondaryButtonState.Default,
                        modifier = Modifier.weight(1f),
                    )
                    TvSecondaryButton(
                        title = "КОНСТРУКТОР",
                        onClick = onToggleManualRouteBuilder,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun AtlasManualRouteBuilderDockContent(
    manualRoute: ManualRouteBuilderProjection,
    onCloseBuilder: () -> Unit,
    onRemoveHex: (HexId) -> Unit,
    onToggleLoop: () -> Unit,
    onClear: () -> Unit,
    onStartRide: () -> Unit,
    onExportGpx: () -> Unit,
) {
    val theme = LocalTvTheme.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = theme.metrics.safeAreaSide,
                vertical = theme.metrics.spacingMd,
            ),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvInverseHeaderPill(
                title = "КОНСТРУКТОР",
                value = "${manualRoute.selectedHexes.size}/${manualRoute.maxHexes} ГЕКСОВ",
                modifier = Modifier.weight(1f),
            )
            TraVerseCompactChipButton(
                label = "ЗАКРЫТЬ",
                inverted = false,
                onClick = onCloseBuilder,
            )
        }

        if (!manualRoute.toastMessage.isNullOrBlank()) {
            TvToast(
                message = manualRoute.toastMessage,
                tone = manualRoute.toastTone,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (manualRoute.selectedHexes.isEmpty()) {
                Text(
                    text = "Тапните 1–5 гексов на карте",
                    style = theme.typography.bodyCaption.textStyle,
                    color = theme.colors.inkSecondary,
                    maxLines = 1,
                )
            } else {
                manualRoute.selectedHexes.forEach { chip ->
                    ManualHexOrderChip(
                        number = chip.number,
                        onClick = { onRemoveHex(chip.hexId) },
                    )
                }
            }

            Spacer(modifier = Modifier.padding(horizontal = theme.metrics.spacingXs))

            ManualBuilderToggleChip(
                label = if (manualRoute.returnToOrigin) "↺ ПЕТЛЯ ✓" else "↺ ПЕТЛЯ",
                selected = manualRoute.returnToOrigin,
                onClick = onToggleLoop,
            )

            if (manualRoute.selectedHexes.isNotEmpty()) {
                TraVerseCompactChipButton(
                    label = "СБРОСИТЬ",
                    inverted = false,
                    onClick = onClear,
                )
            }
        }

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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (manualRoute.returnToOrigin) "РУЧНАЯ ПЕТЛЯ · ОФЛАЙН" else "РУЧНОЙ МАРШРУТ · ОФЛАЙН",
                        style = theme.typography.monoCapsule.textStyle,
                        color = theme.colors.hudMetricAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = manualRoute.profileTag,
                        style = theme.typography.monoCapsule.textStyle,
                        color = theme.colors.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = manualRoute.metricsHeadline,
                    style = theme.typography.monoLabel.textStyle.copy(fontWeight = FontWeight.Bold),
                    color = theme.colors.inkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val primaryState = when {
                manualRoute.isRoutingInProgress -> TvPrimaryButtonState.Loading
                manualRoute.hasComputedRoute -> TvPrimaryButtonState.Default
                else -> TvPrimaryButtonState.Disabled
            }
            TvPrimaryButton(
                title = "ПОЕХАТЬ",
                onClick = onStartRide,
                state = primaryState,
                modifier = Modifier.weight(1.4f),
            )
            TvSecondaryButton(
                title = "ЭКСПОРТ .GPX",
                onClick = onExportGpx,
                state = if (manualRoute.hasComputedRoute && !manualRoute.isRoutingInProgress) {
                    TvSecondaryButtonState.Default
                } else {
                    TvSecondaryButtonState.Disabled
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ManualHexOrderChip(
    number: Int,
    onClick: () -> Unit,
) {
    val theme = LocalTvTheme.current
    Surface(
        modifier = Modifier
            .defaultMinSize(minWidth = theme.metrics.touchMin, minHeight = theme.metrics.touchMin)
            .semantics { role = Role.Button },
        shape = RoundedCornerShape(theme.metrics.radiusPill),
        color = theme.colors.accentAmber,
        border = BorderStroke(theme.hairlineBorder, theme.colors.accentAmberBorder),
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = theme.metrics.touchMin, minHeight = theme.metrics.touchMin)
                .clickable(onClick = onClick)
                .padding(horizontal = theme.metrics.spacingSm, vertical = theme.metrics.spacingXs),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "$number ×",
                style = theme.typography.monoCapsule.textStyle.copy(fontWeight = FontWeight.Bold),
                color = theme.colors.hudManeuverInk,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ManualBuilderToggleChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val theme = LocalTvTheme.current
    val bgColor = if (selected) theme.colors.accentAmber else theme.colors.surfaceAtlasCard
    val fgColor = if (selected) theme.colors.hudManeuverInk else theme.colors.inkPrimary
    val borderColor = if (selected) theme.colors.accentAmberBorder else theme.colors.borderAtlasSubtle
    Surface(
        modifier = Modifier
            .defaultMinSize(minWidth = theme.metrics.touchMin, minHeight = theme.metrics.touchMin)
            .semantics { role = Role.Button },
        shape = RoundedCornerShape(theme.metrics.radiusPill),
        color = bgColor,
        border = BorderStroke(theme.hairlineBorder, borderColor),
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = theme.metrics.touchMin, minHeight = theme.metrics.touchMin)
                .clickable(onClick = onClick)
                .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingXs),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = theme.typography.monoCapsule.textStyle.copy(fontWeight = FontWeight.Bold),
                color = fgColor,
                maxLines = 1,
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
    manualRoute: ManualRouteBuilderProjection = ManualRouteBuilderProjection(),
    onToggleManualRouteBuilder: () -> Unit = {},
    onRemoveManualRouteHex: (HexId) -> Unit = {},
    onToggleManualRouteLoop: () -> Unit = {},
    onClearManualRoute: () -> Unit = {},
    onStartManualRouteRide: () -> Unit = onStartQuest,
    onExportManualRouteGpx: () -> Unit = {},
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
            manualRoute = manualRoute,
            onStartQuest = onStartQuest,
            onGenerateNewQuest = onGenerateNewQuest,
            onToggleManualRouteBuilder = onToggleManualRouteBuilder,
            onRemoveManualRouteHex = onRemoveManualRouteHex,
            onToggleManualRouteLoop = onToggleManualRouteLoop,
            onClearManualRoute = onClearManualRoute,
            onStartManualRouteRide = onStartManualRouteRide,
            onExportManualRouteGpx = onExportManualRouteGpx,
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
    manualRoute: ManualRouteBuilderProjection = ManualRouteBuilderProjection(),
    onToggleManualRouteBuilder: () -> Unit = {},
    onRemoveManualRouteHex: (HexId) -> Unit = {},
    onToggleManualRouteLoop: () -> Unit = {},
    onClearManualRoute: () -> Unit = {},
    onStartManualRouteRide: () -> Unit = onStartEveningQuest,
    onExportManualRouteGpx: () -> Unit = {},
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
            manualRoute = manualRoute,
            onStartQuest = onStartEveningQuest,
            onGenerateNewQuest = onGenerateNewQuest,
            onToggleManualRouteBuilder = onToggleManualRouteBuilder,
            onRemoveManualRouteHex = onRemoveManualRouteHex,
            onToggleManualRouteLoop = onToggleManualRouteLoop,
            onClearManualRoute = onClearManualRoute,
            onStartManualRouteRide = onStartManualRouteRide,
            onExportManualRouteGpx = onExportManualRouteGpx,
        )
    }
}

@Composable
fun MapHomeOfflineScreen(
    atlas: AtlasDisplayProjection,
    quest: QuestDisplayProjection,
    packManager: RegionPackManagerUiState = RegionPackManagerUiState(),
    questExportStatusMessage: String?,
    questExportStatusTone: TvToastTone,
    onBackToOnlineMap: () -> Unit,
    onStartOfflineRide: () -> Unit,
    onExportQuestGpx: () -> Unit,
    onRecenter: () -> Unit,
    onDownloadPack: (String) -> Unit = {},
    onCancelDownload: (String) -> Unit = {},
    onActivatePack: (String) -> Unit = {},
    onDeletePack: (String) -> Unit = {},
    onOpenPaywall: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    var pendingDeletePack by remember { mutableStateOf<RegionPackItemUiModel?>(null) }

    pendingDeletePack?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeletePack = null },
            title = {
                Text(
                    text = "Удалить «${target.displayName}» с диска?",
                    style = theme.typography.headingH2.textStyle.copy(fontWeight = FontWeight.Bold),
                    color = theme.colors.inkPrimary,
                )
            },
            text = {
                Text(
                    text = "Файлы карты и роутинга (${formatPackSizeMiB(target.sizeMiB)}) будут удалены с устройства. Ваши заезды и открытые гексы H3 сохранятся. На Free домашний регион и 30-дневное окно смены сохраняются.",
                    style = theme.typography.bodyRegular.textStyle,
                    color = theme.colors.inkSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeletePack = null
                        onDeletePack(target.packId)
                    },
                ) {
                    Text(
                        text = "Удалить",
                        style = theme.typography.monoLabel.textStyle.copy(fontWeight = FontWeight.Bold),
                        color = theme.colors.accentTimerRed,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePack = null }) {
                    Text(
                        text = "Отмена",
                        style = theme.typography.monoLabel.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                }
            },
        )
    }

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

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            TvInverseHeaderPill(
                title = "ОФЛАЙН-ПАКИ · VALHALLA ON-DEVICE",
                value = if (packManager.isProUnlocked) {
                    "PRO · БЕЗЛИМИТ"
                } else {
                    "FREE · ${packManager.downloadedPackCount}/${packManager.freeMaxDownloadedPacks} ПАК"
                },
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.surfaceAtlasCard,
                border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(theme.metrics.spacingMd),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                ) {
                    TvLeaderRow(
                        label = "ГЛОБАЛЬНАЯ КАРТА Z0–Z6",
                        value = "ВСТРОЕНА · 2.2 МБ",
                        accent = TvLeaderRowAccent.Cobalt,
                    )
                    Text(
                        text = "Весь мир виден офлайн на любом масштабе. Скачайте региональный пак для детальных улиц, велодорожек и офлайн-роутинга Valhalla.",
                        style = theme.typography.bodyCaption.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                }
            }

            if (!packManager.isProUnlocked && !packManager.freeLimitBannerMessage.isNullOrBlank()) {
                TvStatusBanner(
                    title = if (packManager.homePackCooldownDaysRemaining != null) {
                        "ОГРАНИЧЕНИЕ FREE · COOLDOWN ${packManager.homePackCooldownDaysRemaining} ДН."
                    } else {
                        "ЛИМИТ FREE · 1 СКАЧАННЫЙ РЕГИОН"
                    },
                    message = packManager.freeLimitBannerMessage.orEmpty(),
                    tone = TvStatusBannerTone.Amber,
                )
                TvSecondaryButton(
                    title = "ОТКРЫТЬ БЕЗЛИМИТ РЕГИОНОВ В TRAVERSE PRO",
                    onClick = onOpenPaywall,
                )
            }

            if (!packManager.errorMessage.isNullOrBlank()) {
                TvToast(
                    message = packManager.errorMessage.orEmpty(),
                    tone = TvToastTone.Error,
                )
            }

            Text(
                text = "ДОСТУПНЫЕ РЕГИОНЫ (${packManager.packs.size})",
                style = theme.typography.monoCapsule.textStyle,
                color = theme.colors.inkMuted,
            )

            if (packManager.packs.isEmpty()) {
                TvDownloadRowCard(
                    title = atlas.activePackName,
                    subtitle = atlas.activePackSummary,
                    actionLabel = if (atlas.activePackSizeMb > 0) "ГОТОВ" else "НЕТ",
                    state = if (atlas.activePackSizeMb > 0) TvDownloadRowState.Installed else TvDownloadRowState.Default,
                    onActionClick = onRecenter,
                )
            } else {
                packManager.packs.forEach { pack ->
                    RegionPackManagerItemCard(
                        pack = pack,
                        showHomeBadge = !packManager.isProUnlocked && pack.isHomePack,
                        onDownload = { onDownloadPack(pack.packId) },
                        onCancel = { onCancelDownload(pack.packId) },
                        onActivate = { onActivatePack(pack.packId) },
                        onRequestDelete = { pendingDeletePack = pack },
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.surfaceAtlasDock,
                border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(theme.metrics.spacingMd),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                ) {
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
    }
}

@Composable
private fun RegionPackManagerItemCard(
    pack: RegionPackItemUiModel,
    showHomeBadge: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onActivate: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    val theme = LocalTvTheme.current
    val sizeText = formatPackSizeMiB(pack.sizeMiB)
    val hexText = if (pack.totalRideableHexCount > 0L) " · ${pack.totalRideableHexCount} гексов" else ""

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = if (pack.isActive) theme.colors.surfaceAtlasDock else theme.colors.surfaceAtlasCard,
        border = BorderStroke(
            theme.hairlineBorder,
            if (pack.isActive) theme.colors.borderStrong else theme.colors.borderAtlasSubtle,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(theme.metrics.spacingMd),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = pack.displayName,
                        style = theme.typography.headingH2.textStyle.copy(fontWeight = FontWeight.Bold),
                        color = theme.colors.inkPrimary,
                    )
                    Text(
                        text = "$sizeText$hexText · ${pack.packId}",
                        style = theme.typography.bodyCaption.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs)) {
                    if (pack.isActive) {
                        TraVerseCompactChipButton(
                            label = "АКТИВНЫЙ",
                            inverted = true,
                            onClick = {},
                        )
                    } else if (pack.isDownloaded) {
                        TraVerseCompactChipButton(
                            label = "УСТАНОВЛЕН",
                            inverted = false,
                            onClick = onActivate,
                        )
                    } else if (showHomeBadge) {
                        TraVerseCompactChipButton(
                            label = "ДОМАШНИЙ",
                            inverted = false,
                            onClick = onDownload,
                        )
                    }
                }
            }

            if (pack.isDownloading) {
                val pct = (pack.downloadFraction * 100.0).roundToInt().coerceIn(0, 100)
                LinearProgressIndicator(
                    progress = { pack.downloadFraction.toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = theme.colors.accentCorridor,
                    trackColor = theme.colors.borderAtlasSubtle,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Загрузка офлайн-пака… $pct%",
                        style = theme.typography.monoCapsule.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                    TraVerseCompactChipButton(
                        label = "ОТМЕНИТЬ",
                        inverted = false,
                        onClick = onCancel,
                    )
                }
            } else if (pack.isDownloaded) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                ) {
                    if (!pack.isActive) {
                        TvPrimaryButton(
                            title = "СДЕЛАТЬ АКТИВНЫМ",
                            onClick = onActivate,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    TvSecondaryButton(
                        title = "УДАЛИТЬ С ДИСКА",
                        onClick = onRequestDelete,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                TvPrimaryButton(
                    title = "СКАЧАТЬ · $sizeText",
                    onClick = onDownload,
                )
            }
        }
    }
}

private fun formatPackSizeMiB(sizeMiB: Double): String {
    if (!sizeMiB.isFinite() || sizeMiB <= 0.0) return "—"
    return if (sizeMiB >= 10.0) {
        "${sizeMiB.roundToInt()} МБ"
    } else {
        String.format(Locale.US, "%.1f МБ", sizeMiB)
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
