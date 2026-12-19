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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.traverse.app.ui.components.AtlasBackdropStyle
import com.traverse.app.ui.components.AtlasMapBackdrop
import com.traverse.app.ui.components.TraVerseCompactChipButton
import com.traverse.app.ui.components.hairlineBorder
import com.traverse.app.ui.components.strongBorder
import com.traverse.app.ui.io.PostcardGeometryLayout
import com.traverse.app.ui.model.HudBannerDirection
import com.traverse.app.ui.model.PostRideDisplayProjection
import com.traverse.app.ui.model.RideHudDisplayProjection
import com.traverse.domain.privacy.UnifiedExportSnapshot
import com.traverse.designsystem.components.TvAlertBanner
import com.traverse.designsystem.components.TvFloatingBarAction
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvIconView
import com.traverse.designsystem.components.TvInverseHeaderPill
import com.traverse.designsystem.components.TvLeaderRow
import com.traverse.designsystem.components.TvLeaderRowAccent
import com.traverse.designsystem.components.TvMetricAccent
import com.traverse.designsystem.components.TvMetricCell
import com.traverse.designsystem.components.TvOverlayBadge
import com.traverse.designsystem.components.TvPrimaryButton
import com.traverse.designsystem.components.TvPrimaryButtonState
import com.traverse.designsystem.components.TvRoundHudButton
import com.traverse.designsystem.components.TvRoundHudButtonRole
import com.traverse.designsystem.components.TvSecondaryButton
import com.traverse.designsystem.components.TvStatusChip
import com.traverse.designsystem.components.TvStatusChipState
import com.traverse.designsystem.components.TvTactileDock
import com.traverse.designsystem.components.TvTactileScrubber
import com.traverse.designsystem.components.TvToast
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.components.TvTopFloatingBar
import com.traverse.designsystem.components.TvWarningActionCard
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvThemeMode

@Composable
fun RideHudActiveSunlightScreen(
    hud: RideHudDisplayProjection,
    onTogglePauseResume: () -> Unit,
    onOpenGpsLostTunnel: () -> Unit,
    onFinishRide: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleNightHud: (() -> Unit)? = null,
) {
    val theme = LocalTvTheme.current
    val fontScale = LocalDensity.current.fontScale
    val isNightHud = theme.mode == TvThemeMode.AtlasDark
    var screenLocked by remember { mutableStateOf(false) }
    var voiceEnabled by remember { mutableStateOf(true) }
    val bannerIcon = when (hud.bannerDirection) {
        HudBannerDirection.TURN_RIGHT -> TvIcon.TurnRight
        HudBannerDirection.TURN_LEFT -> TvIcon.TurnLeft
        HudBannerDirection.STRAIGHT -> TvIcon.Straight
    }
    val bannerInstruction = if (hud.hasPlannedRoute && !voiceEnabled) {
        "${hud.bannerInstructionText} · БЕЗ ГОЛОСА"
    } else {
        hud.bannerInstructionText
    }
    val hudBorderColor = if (isNightHud) theme.colors.hudManeuverBg else theme.colors.borderAtlasSubtle

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceAtlasDock),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            AtlasMapBackdrop(style = AtlasBackdropStyle.SUNLIGHT_NAVIGATION)

            // Strictly opaque amber-black turn maneuver banner (>11.3:1 contrast)
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.hudManeuverBg,
                border = BorderStroke(theme.strongBorder, theme.colors.hudManeuverInk),
                shadowElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                ) {
                    Surface(
                        modifier = Modifier.size(theme.metrics.touchHudSecondary),
                        shape = RoundedCornerShape(theme.metrics.radiusMd),
                        color = theme.colors.hudManeuverInk,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            TvIconView(
                                icon = bannerIcon,
                                size = theme.metrics.spacing2xl,
                                tint = theme.colors.hudManeuverBg,
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    ) {
                        Text(
                            text = hud.bannerDistanceText,
                            style = theme.typography.displayHudManeuver.resolvedForFontScale(fontScale),
                            color = theme.colors.hudManeuverInk,
                            maxLines = 1,
                        )
                        Text(
                            text = bannerInstruction,
                            style = theme.typography.monoCapsule.textStyle,
                            color = theme.colors.hudManeuverInk,
                            maxLines = 1,
                        )
                    }
                    if (onToggleNightHud != null) {
                        TraVerseCompactChipButton(
                            label = if (isNightHud) "☀" else "☾",
                            inverted = true,
                            onClick = onToggleNightHud,
                        )
                    }
                }
            }

            TvStatusChip(
                label = hud.statusChipLabel,
                state = if (hud.isPaused) TvStatusChipState.Paused else TvStatusChipState.Active,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = theme.metrics.spacingMd + with(LocalDensity.current) {
                        theme.typography.bodyCaption.textStyle.lineHeight.toDp()
                    })
                    .clickable(onClick = onOpenGpsLostTunnel),
            )
        }

        // Strictly opaque high-contrast HUD console (>12:1, 0 glass/blur, NavigationBar hidden)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(
                topStart = theme.metrics.radiusXl,
                topEnd = theme.metrics.radiusXl,
                bottomStart = 0.dp,
                bottomEnd = 0.dp,
            ),
            color = theme.colors.surfaceAtlasDock,
            border = BorderStroke(theme.strongBorder, hudBorderColor),
            shadowElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(
                        horizontal = theme.metrics.safeAreaSide,
                        vertical = theme.metrics.spacingMd,
                    ),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            ) {
                if (hud.isMidRideEntitlementProtected) {
                    TvToast(
                        message = "Заезд защищён: смена тарифа отложена до финиша (ADR-004)",
                        tone = TvToastTone.Info,
                    )
                }

                if (!hud.errorMessage.isNullOrBlank()) {
                    TvToast(
                        message = hud.errorMessage,
                        tone = TvToastTone.Error,
                    )
                }

                // Hero 58sp Speed + 30sp Red Timer row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (screenLocked) "ЭКРАН ЗАБЛОКИРОВАН" else "СКОРОСТЬ · КМ/Ч",
                            style = theme.typography.monoCapsule.textStyle,
                            color = theme.colors.inkSecondary,
                            maxLines = 1,
                        )
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                        ) {
                            Text(
                                text = hud.speedKmhText,
                                style = theme.typography.displayHudSpeed.resolvedForFontScale(fontScale),
                                color = theme.colors.inkPrimary,
                                maxLines = 1,
                            )
                            Text(
                                text = "КМ/Ч",
                                style = theme.typography.monoLabel.textStyle.copy(fontWeight = FontWeight.Bold),
                                color = theme.colors.inkSecondary,
                                modifier = Modifier.padding(bottom = theme.metrics.spacingSm),
                                maxLines = 1,
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "ТАЙМЕР",
                            style = theme.typography.monoCapsule.textStyle,
                            color = theme.colors.inkSecondary,
                            maxLines = 1,
                        )
                        Text(
                            text = hud.elapsedText,
                            style = theme.typography.monoMetricXl.resolvedForFontScale(fontScale),
                            color = theme.colors.hudTimerRed,
                            maxLines = 1,
                        )
                        Text(
                            text = "${hud.distanceKmText} КМ",
                            style = theme.typography.monoCapsule.textStyle,
                            color = theme.colors.inkSecondary,
                            maxLines = 1,
                        )
                    }
                }

                // Separate opaque telemetry cards: До финиша квеста + Открыто гексов
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                ) {
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(theme.metrics.radiusMd),
                        color = theme.colors.surfaceAtlasCard,
                        border = BorderStroke(theme.strongBorder, hudBorderColor),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(theme.metrics.spacingMd),
                            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                        ) {
                            Text(
                                text = "ДО ФИНИША КВЕСТА",
                                style = theme.typography.monoCapsule.textStyle,
                                color = theme.colors.inkSecondary,
                                maxLines = 1,
                            )
                            Text(
                                text = "${hud.remainingQuestKmText} КМ",
                                style = theme.typography.monoMetricMd.resolvedForFontScale(fontScale),
                                color = theme.colors.inkPrimary,
                                maxLines = 1,
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(theme.metrics.radiusMd),
                        color = theme.colors.surfaceAtlasCard,
                        border = BorderStroke(theme.strongBorder, hudBorderColor),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(theme.metrics.spacingMd),
                            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                        ) {
                            Text(
                                text = "ОТКРЫТО ГЕКСОВ",
                                style = theme.typography.monoCapsule.textStyle,
                                color = theme.colors.inkSecondary,
                                maxLines = 1,
                            )
                            Text(
                                text = "+${hud.newHexesText} H3",
                                style = theme.typography.monoMetricMd.resolvedForFontScale(fontScale),
                                color = theme.colors.hudMetricAccent,
                                maxLines = 1,
                            )
                        }
                    }
                }

                TvTactileScrubber(
                    value = hud.progressFraction,
                    valueLabel = hud.questScrubberLabel,
                    onValueChange = {},
                    enabled = false,
                    contentDescription = "Прогресс квеста",
                )

                // Glove-ready controls: 52dp Lock + 64dp Pause/Play + 52dp Audio
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = theme.metrics.spacingXs),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvRoundHudButton(
                        icon = TvIcon.Lock,
                        contentDescription = if (screenLocked) "Разблокировать HUD" else "Заблокировать HUD от дождя",
                        onClick = { screenLocked = !screenLocked },
                        role = TvRoundHudButtonRole.Secondary,
                    )
                    TvRoundHudButton(
                        icon = if (hud.isPaused) TvIcon.Play else TvIcon.Pause,
                        contentDescription = if (hud.isPaused) "Продолжить запись" else "Пауза записи",
                        onClick = {
                            if (!screenLocked) onTogglePauseResume()
                        },
                        role = TvRoundHudButtonRole.Primary,
                    )
                    TvRoundHudButton(
                        icon = TvIcon.Voice,
                        contentDescription = if (voiceEnabled) "Выключить голосовые подсказки" else "Включить голосовые подсказки",
                        onClick = {
                            if (!screenLocked) {
                                voiceEnabled = !voiceEnabled
                            }
                        },
                        role = TvRoundHudButtonRole.Secondary,
                    )
                }

                if (hud.canFinishRide) {
                    TvPrimaryButton(
                        title = "ЗАВЕРШИТЬ ЗАЕЗД",
                        onClick = {
                            if (!screenLocked) onFinishRide()
                        },
                        state = if (screenLocked) TvPrimaryButtonState.Disabled else TvPrimaryButtonState.Default,
                    )
                }
            }
        }
    }
}

@Composable
fun RideHudGpsLostTunnelScreen(
    hud: RideHudDisplayProjection,
    onFinishRide: () -> Unit,
    onReturnToActiveHud: () -> Unit,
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
            AtlasMapBackdrop(style = AtlasBackdropStyle.GPS_LOST_TUNNEL)

            TvAlertBanner(
                title = "СЛАБЫЙ GPS · ТОННЕЛЬ (< 300 М)",
                message = "WAL-журнал сохранён. Трек восстановится автоматически на выезде без телепортаций.",
                icon = TvIcon.SignalLost,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
            )

            TvStatusChip(
                label = "НЕТ GPS · ТОННЕЛЬ · WAL ОК",
                state = TvStatusChipState.SignalLost,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = theme.metrics.spacingMd + with(LocalDensity.current) {
                        theme.typography.bodyCaption.textStyle.lineHeight.toDp()
                    })
                    .clickable(onClick = onReturnToActiveHud),
            )
        }

        TvTactileDock(
            showGrabHandle = false,
            modifier = Modifier.navigationBarsPadding(),
        ) {
            TvInverseHeaderPill(
                title = "WAL 1 ГЦ · ТОННЕЛЬ 140 М",
                value = hud.elapsedText,
            )

            if (!hud.errorMessage.isNullOrBlank()) {
                TvToast(
                    message = hud.errorMessage,
                    tone = TvToastTone.Error,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingLg),
            ) {
                TvMetricCell(
                    value = hud.distanceKmText,
                    unit = "КМ",
                    label = "ДИСТАНЦИЯ",
                    accent = TvMetricAccent.Primary,
                    modifier = Modifier.weight(1f),
                )
                TvMetricCell(
                    value = ">40",
                    unit = "М",
                    label = "ДРЕЙФ ОТСЕЯН",
                    accent = TvMetricAccent.Red,
                    modifier = Modifier.weight(1f),
                )
            }

            TvLeaderRow(
                label = "СОХРАНЕНО НА ДИСК",
                value = "${hud.confirmedFixCountText} ТОЧЕК · FSYNC OK",
                accent = TvLeaderRowAccent.Default,
            )
            TvLeaderRow(
                label = "АВТО-ВОССТАНОВЛЕНИЕ",
                value = "GRIDPATH < 300 М",
                accent = TvLeaderRowAccent.Cobalt,
            )
            TvPrimaryButton(
                title = "ЗАВЕРШИТЬ ЗАЕЗД",
                onClick = onFinishRide,
            )
        }
    }
}

@Composable
fun PostRideAntiCheatQuarantineScreen(
    summary: PostRideDisplayProjection,
    onKeepTrim: () -> Unit,
    onOverrideDescent: () -> Unit,
    onSaveAndOpenShareCard: () -> Unit,
    onBackToAtlas: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    var trimConfirmed by remember { mutableStateOf(false) }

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
            AtlasMapBackdrop(style = AtlasBackdropStyle.QUARANTINE_TAIL)

            TvTopFloatingBar(
                title = "ФИНИШ · ПРОВЕРКА ТРЕКА",
                onChipClick = onBackToAtlas,
                actions = listOf(
                    TvFloatingBarAction("layers", TvIcon.Layers, "К атласу", onBackToAtlas),
                    TvFloatingBarAction("recenter", TvIcon.Recenter, "Фокус на трек", {}),
                ),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = theme.metrics.spacingMd),
            )
        }

        TvTactileDock(
            showGrabHandle = false,
            modifier = Modifier.navigationBarsPadding(),
        ) {
            TvInverseHeaderPill(
                title = "ЗАСЧИТАНО В АТЛАС",
                value = summary.headerMetricValue,
            )

            if (summary.hasQuarantinedTail) {
                TvWarningActionCard(
                    title = "КАРАНТИН СЕГМЕНТА · SUSPECTED_MOTORIZED",
                    message = summary.quarantinedMessage,
                    primaryActionLabel = "Оставить обрезку",
                    secondaryActionLabel = "Это был спуск",
                    onPrimaryAction = {
                        trimConfirmed = true
                        onKeepTrim()
                    },
                    onSecondaryAction = {
                        trimConfirmed = false
                        onOverrideDescent()
                    },
                )
            } else if (!summary.isDescentOverridden) {
                TvToast(
                    message = "Трек чистый (CLEAN): аномальных сегментов не обнаружено, все гексы засчитаны в Атлас",
                    tone = TvToastTone.Success,
                )
            }

            if (summary.hasQuarantinedTail && trimConfirmed) {
                TvToast(
                    message = "Обрезка сохранена: гексы авто-хвоста исключены из Атласа",
                    tone = TvToastTone.Success,
                )
            } else if (summary.isDescentOverridden) {
                TvToast(
                    message = "Спуск подтверждён (USER_OVERRIDDEN_DESCENT): гексы восстановлены",
                    tone = TvToastTone.Info,
                )
            }

            if (!summary.errorMessage.isNullOrBlank()) {
                TvToast(message = summary.errorMessage, tone = TvToastTone.Error)
            }

            TvLeaderRow(
                label = "ОТКРЫТО НОВЫХ ГЕКСОВ",
                value = "+${summary.unlockedHexCount} H3 RES 10",
                accent = TvLeaderRowAccent.Cobalt,
            )
            TvLeaderRow(
                label = "ХВОСТ В КАРАНТИНЕ",
                value = summary.quarantinedTailValue,
                accent = TvLeaderRowAccent.Red,
            )
            TvPrimaryButton(
                title = "СОХРАНИТЬ И ОТКРЫТКА 9:16",
                onClick = onSaveAndOpenShareCard,
                state = if (summary.isPreparingExport) TvPrimaryButtonState.Loading else TvPrimaryButtonState.Default,
            )
        }
    }
}

@Composable
fun PostRideShareCardPrivacyZoneScreen(
    summary: PostRideDisplayProjection,
    shareStatusMessage: String?,
    shareStatusTone: TvToastTone,
    onSharePostcard: () -> Unit,
    onBackToAtlas: () -> Unit,
    modifier: Modifier = Modifier,
    exportPreview: UnifiedExportSnapshot? = null,
) {
    val theme = LocalTvTheme.current
    val fontScale = LocalDensity.current.fontScale
    val hasActivePrivacyZone = summary.activePrivacyZoneCount > 0 ||
        (exportPreview != null && exportPreview.appliedZoneIds.isNotEmpty())

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
    ) {
        TvInverseHeaderPill(
            title = "ОТКРЫТКА ФИНИША · 9:16",
            value = if (hasActivePrivacyZone) "ДОМ СКРЫТ" else "ЗОНА НЕ ЗАДАНА",
        )

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(theme.metrics.radiusXl),
            color = theme.colors.surfaceCard,
            border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    if (exportPreview != null) {
                        PostcardMaskedTrackCanvas(
                            snapshot = exportPreview,
                            showPrivacyZoneIndicator = hasActivePrivacyZone,
                        )
                    } else {
                        AtlasMapBackdrop(style = AtlasBackdropStyle.SHARE_POSTCARD)
                    }

                    if (hasActivePrivacyZone) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(
                                    start = theme.metrics.spacing3xl,
                                    bottom = theme.metrics.touchHudPrimary + theme.metrics.touchHudPrimary,
                                )
                                .clip(RoundedCornerShape(theme.metrics.radiusSm))
                                .background(theme.colors.borderFocus)
                                .padding(horizontal = theme.metrics.spacingSm, vertical = theme.metrics.spacingXs),
                        ) {
                            Text(
                                text = "PRIVACY ZONE",
                                style = theme.typography.monoCapsule.textStyle,
                                color = theme.colors.inkOnAccent,
                            )
                        }
                    }

                    TvOverlayBadge(
                        leadingText = if (hasActivePrivacyZone) "Privacy Zone скрыта" else "Privacy Zone не задана",
                        trailingText = PostcardGeometryLayout.OSM_ATTRIBUTION_TEXT,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingMd),
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(theme.colors.surfaceDock)
                        .padding(theme.metrics.spacingLg),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                ) {
                    Text(
                        text = summary.shareHeroText,
                        style = theme.typography.monoMetricXl.resolvedForFontScale(fontScale),
                        color = theme.colors.accentAmber,
                        maxLines = 1,
                    )
                    Text(
                        text = summary.rideTitle,
                        style = theme.typography.headingH2.textStyle.copy(fontWeight = FontWeight.SemiBold),
                        color = theme.colors.inkPrimary,
                    )
                    TvLeaderRow(
                        label = "TRAVERSE · TRAVERSE.BIKE",
                        value = "H3 RES 10 ATLAS",
                        accent = TvLeaderRowAccent.Cobalt,
                    )
                    Text(
                        text = summary.privacySummaryText,
                        style = theme.typography.bodyCaption.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                }
            }
        }

        if (!summary.isSocialShareEligible) {
            TvToast(
                message = "Треки из изолированного хранилища здоровья нельзя публиковать социально",
                tone = TvToastTone.Error,
            )
        } else if (!shareStatusMessage.isNullOrBlank()) {
            TvToast(
                message = shareStatusMessage,
                tone = shareStatusTone,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvPrimaryButton(
                title = "ПОДЕЛИТЬСЯ",
                onClick = onSharePostcard,
                state = when {
                    summary.isPreparingExport -> TvPrimaryButtonState.Loading
                    summary.isSocialShareEligible && summary.hasExportPreview -> TvPrimaryButtonState.Default
                    else -> TvPrimaryButtonState.Disabled
                },
                modifier = Modifier.weight(2f),
            )
            TvSecondaryButton(
                title = "В АТЛАС",
                onClick = onBackToAtlas,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PostcardMaskedTrackCanvas(
    snapshot: UnifiedExportSnapshot,
    showPrivacyZoneIndicator: Boolean,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceCard)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val hairlinePx = theme.hairlineBorder.toPx()
                val strongPx = theme.strongBorder.toPx()
                val spacingSmPx = theme.metrics.spacingSm.toPx()
                val dashEffect = PathEffect.dashPathEffect(floatArrayOf(spacingSmPx * 1.4f, spacingSmPx), 0f)
                val geometry = PostcardGeometryLayout.projectMaskedTrack(
                    snapshot = snapshot,
                    left = 0f,
                    top = 0f,
                    width = w,
                    height = h,
                    paddingRatio = 0.14f,
                )
                val segmentPaths = geometry.segments.mapNotNull { seg ->
                    if (seg.size < 2) {
                        null
                    } else {
                        Path().apply {
                            moveTo(seg[0].x, seg[0].y)
                            for (idx in 1 until seg.size) {
                                lineTo(seg[idx].x, seg[idx].y)
                            }
                        }
                    }
                }
                val singlePoints = geometry.segments.filter { it.size == 1 }.map { it.first() }
                val firstPoint = geometry.segments.firstOrNull()?.firstOrNull()
                val lastPoint = geometry.segments.lastOrNull()?.lastOrNull()
                val gridColor = theme.colors.borderSubtle
                val haloColor = theme.colors.inkInverse
                val corridorColor = theme.mapFog.corridorStroke
                val amberColor = theme.colors.accentAmber
                val privacyFill = theme.mapFog.privacyZone
                val privacyStroke = theme.colors.borderFocus

                onDrawBehind {
                    val cols = 6
                    val rows = 6
                    for (c in 1 until cols) {
                        val x = w * (c.toFloat() / cols.toFloat())
                        drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = hairlinePx)
                    }
                    for (r in 1 until rows) {
                        val y = h * (r.toFloat() / rows.toFloat())
                        drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = hairlinePx)
                    }

                    if (showPrivacyZoneIndicator) {
                        val zoneMarkers = geometry.gapMarkers.ifEmpty {
                            listOf(com.traverse.app.ui.io.PostcardCanvasPoint(w * 0.28f, h * 0.66f))
                        }
                        val zoneRadius = minOf(w, h) * 0.14f
                        for (pt in zoneMarkers) {
                            val center = Offset(pt.x, pt.y)
                            drawCircle(color = privacyFill, radius = zoneRadius, center = center)
                            drawCircle(
                                color = privacyStroke,
                                radius = zoneRadius,
                                center = center,
                                style = Stroke(width = strongPx, pathEffect = dashEffect),
                            )
                        }
                    }

                    // INVARIANT: draw each clipped <trkseg> as an independent Path — zero chords bridging Privacy Zone gaps.
                    val haloStroke = Stroke(width = strongPx * 3.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val trackStroke = Stroke(width = strongPx * 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    for (path in segmentPaths) {
                        drawPath(path = path, color = haloColor, style = haloStroke)
                        drawPath(path = path, color = corridorColor, style = trackStroke)
                    }
                    for (pt in singlePoints) {
                        drawCircle(color = corridorColor, radius = spacingSmPx, center = Offset(pt.x, pt.y))
                    }
                    if (firstPoint != null) {
                        val start = Offset(firstPoint.x, firstPoint.y)
                        drawCircle(color = haloColor, radius = spacingSmPx * 1.4f, center = start)
                        drawCircle(color = corridorColor, radius = spacingSmPx * 0.9f, center = start)
                    }
                    if (lastPoint != null) {
                        val end = Offset(lastPoint.x, lastPoint.y)
                        drawCircle(color = haloColor, radius = spacingSmPx * 1.5f, center = end)
                        drawCircle(color = amberColor, radius = spacingSmPx, center = end)
                    }
                }
            },
    )
}
