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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.traverse.app.ui.components.AtlasBackdropStyle
import com.traverse.app.ui.components.AtlasMapBackdrop
import com.traverse.app.ui.components.TraVerseCompactChipButton
import com.traverse.app.ui.components.TraVerseDockActionChip
import com.traverse.app.ui.components.TraVerseElevationChart
import com.traverse.app.ui.components.TraVerseGarageThumbSlot
import com.traverse.app.ui.model.AtlasDisplayProjection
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
import com.traverse.designsystem.components.TvOverlayBadge
import com.traverse.designsystem.components.TvPillSelection
import com.traverse.designsystem.components.TvPillSwitcher
import com.traverse.designsystem.components.TvPrimaryButton
import com.traverse.designsystem.components.TvPrimaryButtonState
import com.traverse.designsystem.components.TvSecondaryButton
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
    onOpenDarkTheme: () -> Unit,
    onOpenReliefMode: () -> Unit,
    onRecenter: () -> Unit,
    onStartQuest: () -> Unit,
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
            AtlasMapBackdrop(style = AtlasBackdropStyle.STANDARD_QUEST)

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

            TvOverlayBadge(
                leadingText = "Privacy Zone скрыта",
                trailingText = "© OpenStreetMap contributors",
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
            )
        }

        TvTactileDock(
            modifier = Modifier.navigationBarsPadding(),
        ) {
            TvInverseHeaderPill(
                title = "ОТКРЫТО РАЙОНА",
                value = atlas.districtProgressValue,
            )
            TvMediaSummaryCard(
                eyebrow = "ВЕЛОКВЕСТ · 20 МИН · ОФЛАЙН ОК",
                title = "Ботанический квартал",
                subtitle = "Утренний коридор к кромке тумана",
                primaryMeta = "6.8 КМ · +15 ГЕКСОВ H3",
                secondaryMeta = "VALHALLA · ГОРОД",
                status = TvMediaSummaryStatus.Ready,
                mediaTag = "Гараж ›",
                mediaSlot = { TraVerseGarageThumbSlot() },
                modifier = Modifier.clickable(onClick = onOpenGarage),
            )
            TvPrimaryButton(
                title = "НАЧАТЬ КВЕСТ · 20 МИН",
                onClick = onStartQuest,
                state = if (atlas.isRoutingInProgress) TvPrimaryButtonState.Loading else TvPrimaryButtonState.Default,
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
    onOpenLightTheme: () -> Unit,
    onOpenReliefMode: () -> Unit,
    onRecenter: () -> Unit,
    onStartEveningQuest: () -> Unit,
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
            AtlasMapBackdrop(style = AtlasBackdropStyle.STANDARD_QUEST)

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

            TvOverlayBadge(
                leadingText = "Privacy Zone скрыта",
                trailingText = "© OpenStreetMap contributors",
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
            )
        }

        TvTactileDock(
            modifier = Modifier.navigationBarsPadding(),
        ) {
            TvInverseHeaderPill(
                title = "НОЧНОЙ АТЛАС · ЦЕНТР",
                value = atlas.districtProgressValue,
            )
            TvMediaSummaryCard(
                eyebrow = "ВЕЧЕРНИЙ · 30 МИН",
                title = "Набережная и старый шлюз",
                subtitle = "Освещённые велодорожки в туман",
                primaryMeta = "10.4 КМ · +24 ГЕКСА H3",
                secondaryMeta = "VALHALLA · ГОРОД",
                status = TvMediaSummaryStatus.Ready,
                mediaTag = "Гараж ›",
                mediaSlot = { TraVerseGarageThumbSlot() },
                modifier = Modifier.clickable(onClick = onOpenGarage),
            )
            TvPrimaryButton(
                title = "НАЧАТЬ КВЕСТ · 30 МИН",
                onClick = onStartEveningQuest,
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
    onBackToOnlineMap: () -> Unit,
    onStartOfflineRide: () -> Unit,
    onRecenter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    var gpxExported by remember { mutableStateOf(false) }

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

            TvOverlayBadge(
                leadingText = "Privacy Zone скрыта",
                trailingText = "© OpenStreetMap contributors",
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
            )
        }

        TvTactileDock(
            modifier = Modifier.navigationBarsPadding(),
        ) {
            TvInverseHeaderPill(
                title = "VALHALLA ON-DEVICE",
                value = "ПАК ${atlas.activePackSizeMb} МБ ГОТОВ",
            )
            TvDownloadRowCard(
                title = atlas.activePackName,
                subtitle = atlas.activePackSummary,
                actionLabel = "ГОТОВ",
                state = TvDownloadRowState.Installed,
            )
            TvLeaderRow(
                label = "МАРШРУТ A→B / КВЕСТ",
                value = "РАСЧЁТ 210 МС · 0 КБ СЕТИ",
                accent = TvLeaderRowAccent.Cobalt,
            )
            TvLeaderRow(
                label = "ПЕРЕРАСЧЁТ ПРИ СХОДЕ",
                value = "100% АВТОНОМНО",
                accent = TvLeaderRowAccent.Default,
            )
            if (gpxExported) {
                TvToast(
                    message = "Квест сохранён локально в .gpx для Garmin / Wahoo",
                    tone = TvToastTone.Success,
                )
            }
            TvPrimaryButton(
                title = "ПОЕХАЛИ ОФЛАЙН",
                onClick = onStartOfflineRide,
            )
            TvSecondaryButton(
                title = "ЭКСПОРТ КВЕСТА В .GPX (GARMIN / WAHOO)",
                onClick = { gpxExported = true },
            )
        }
    }
}

@Composable
fun MapHomeColdStartFogScreen(
    onStartFirstQuestRide: () -> Unit,
    onOpenImport: () -> Unit,
    onBuildFirstQuest: () -> Unit,
    onOpenDefaultMap: () -> Unit,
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
                message = "Раскрой прошлые поездки из Health / ZIP или выезжай на короткий 15-минутный квест прямо от дома.",
                primaryActionLabel = "Квест 15 мин (+8 гексов)",
                secondaryActionLabel = "Импорт треков",
                onPrimaryAction = onStartFirstQuestRide,
                onSecondaryAction = onOpenImport,
            )
            TvPrimaryButton(
                title = "СОБРАТЬ ПЕРВЫЙ КВЕСТ · 15 МИН",
                onClick = onBuildFirstQuest,
            )
        }
    }
}

@Composable
fun MapReliefModeToggleScreen(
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
            AtlasMapBackdrop(style = AtlasBackdropStyle.RELIEF_HILLSHADE)

            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = theme.metrics.spacingMd),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TvTopFloatingBar(
                    title = "СЛОЙ РЕЛЬЕФА · HILLSHADE",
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

            TvOverlayBadge(
                leadingText = "relief.pmtiles · SRTM",
                trailingText = "© OpenStreetMap contributors",
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
            )
        }

        TvTactileDock(
            modifier = Modifier.navigationBarsPadding(),
        ) {
            TvInverseHeaderPill(
                title = "ПРОФИЛЬ ВЫСОТ КВЕСТА",
                value = "+142 М · МАКС 5.4%",
            )
            TraVerseElevationChart(peakLabel = "118 М · ПИК")
            TvLeaderRow(
                label = "НАБОР ВЫСОТЫ / ПОКРЫТИЕ",
                value = "+142 М · 82% АСФАЛЬТ",
                accent = TvLeaderRowAccent.Amber,
            )
            TvPrimaryButton(
                title = "ПОЕХАЛИ ПО РЕЛЬЕФУ",
                onClick = onStartReliefRide,
            )
        }
    }
}
