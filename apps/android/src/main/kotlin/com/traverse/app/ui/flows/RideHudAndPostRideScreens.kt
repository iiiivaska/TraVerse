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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import com.traverse.app.ui.components.AtlasBackdropStyle
import com.traverse.app.ui.components.AtlasMapBackdrop
import com.traverse.app.ui.components.hairlineBorder
import com.traverse.app.ui.model.PostRideDisplayProjection
import com.traverse.app.ui.model.RideHudDisplayProjection
import com.traverse.designsystem.components.TvAlertBanner
import com.traverse.designsystem.components.TvFloatingBarAction
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvInverseHeaderPill
import com.traverse.designsystem.components.TvLeaderRow
import com.traverse.designsystem.components.TvLeaderRowAccent
import com.traverse.designsystem.components.TvManeuverBanner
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

@Composable
fun RideHudActiveSunlightScreen(
    hud: RideHudDisplayProjection,
    onTogglePauseResume: () -> Unit,
    onOpenGpsLostTunnel: () -> Unit,
    onFinishRide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    var screenLocked by remember { mutableStateOf(false) }
    var voiceEnabled by remember { mutableStateOf(true) }
    var userScrubOverride by remember(hud.progressFraction) { mutableStateOf<Float?>(null) }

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
            AtlasMapBackdrop(style = AtlasBackdropStyle.SUNLIGHT_NAVIGATION)

            TvManeuverBanner(
                distanceText = "150 М",
                instructionText = if (voiceEnabled) "НАПРАВО · НАБЕРЕЖНАЯ" else "НАПРАВО · БЕЗ ГОЛОСА",
                icon = TvIcon.TurnRight,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
            )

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

        TvTactileDock(
            showGrabHandle = false,
            modifier = Modifier.navigationBarsPadding(),
        ) {
            TvInverseHeaderPill(
                title = if (screenLocked) "ЭКРАН ЗАБЛОКИРОВАН · ОФЛАЙН" else "АКТИВНЫЙ ЗАЕЗД · ОФЛАЙН",
                value = hud.elapsedText,
            )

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
                    value = hud.speedKmhText,
                    unit = "КМ/Ч",
                    label = "СРЕДНЯЯ",
                    accent = TvMetricAccent.Primary,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingLg),
            ) {
                TvMetricCell(
                    value = hud.newHexesText,
                    unit = "H3",
                    label = "НОВЫХ ГЕКСОВ",
                    accent = TvMetricAccent.Cobalt,
                    modifier = Modifier.weight(1f),
                )
                TvMetricCell(
                    value = hud.remainingQuestKmText,
                    unit = "КМ",
                    label = "ДО ЦЕЛИ КВЕСТА",
                    accent = TvMetricAccent.Red,
                    modifier = Modifier.weight(1f),
                )
            }

            TvTactileScrubber(
                value = userScrubOverride ?: hud.progressFraction,
                valueLabel = "60 МИН",
                onValueChange = { userScrubOverride = it },
                contentDescription = "Прогресс квеста",
            )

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
                    contentDescription = "Голосовые подсказки и финиш",
                    onClick = {
                        if (!screenLocked) {
                            voiceEnabled = !voiceEnabled
                            if (hud.isPaused) onFinishRide()
                        }
                    },
                    role = TvRoundHudButtonRole.Secondary,
                )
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
) {
    val theme = LocalTvTheme.current
    val fontScale = LocalDensity.current.fontScale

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
            value = "ДОМ СКРЫТ",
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
                    AtlasMapBackdrop(style = AtlasBackdropStyle.SHARE_POSTCARD)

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

                    TvOverlayBadge(
                        leadingText = "Privacy Zone скрыта",
                        trailingText = "© OpenStreetMap contributors",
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
                message = "Треки HealthKit / Health Connect нельзя публиковать социально (Apple 5.1.3)",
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
