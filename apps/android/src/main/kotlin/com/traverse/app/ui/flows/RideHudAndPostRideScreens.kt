package com.traverse.app.ui.flows

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.traverse.app.ui.components.AtlasBackdropStyle
import com.traverse.app.ui.components.AtlasMapBackdrop
import com.traverse.app.ui.components.hairlineBorder
import com.traverse.app.ui.components.strongBorder
import com.traverse.app.ui.io.PostcardGeometryLayout
import com.traverse.app.ui.model.HudBannerDirection
import com.traverse.app.ui.model.MapSignalHudProjection
import com.traverse.app.ui.model.PostRideDisplayProjection
import com.traverse.app.ui.model.RideHudDisplayProjection
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.designsystem.components.TvHapticCue
import com.traverse.designsystem.components.TvHaptics
import com.traverse.designsystem.components.TvHoldActionButton
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvIconView
import com.traverse.designsystem.components.TvLeaderRow
import com.traverse.designsystem.components.TvLeaderRowAccent
import com.traverse.designsystem.components.TvMotion
import com.traverse.designsystem.components.TvOverlayBadge
import com.traverse.designsystem.components.TvPrimaryButton
import com.traverse.designsystem.components.TvPrimaryButtonState
import com.traverse.designsystem.components.TvSecondaryButton
import com.traverse.designsystem.components.TvToast
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.components.TvWarningActionCard
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvColorTokens
import com.traverse.designsystem.generated.TvTheme
import com.traverse.domain.privacy.UnifiedExportSnapshot
import kotlinx.coroutines.delay

internal object ActiveRideHudPolicy {
    const val RAIN_LOCK_UNLOCK_HOLD_MS: Int = 1_000
    const val FINISH_HOLD_MS: Int = 1_500
    const val FINISH_UNDO_WINDOW_SECONDS: Int = 5
    const val FINISH_BUTTON_LABEL_RU: String = "Финиш · 1,5с"
    const val HERO_SPEED_SCALE_MULTIPLIER: Float = 1.25f

    fun resolvePauseButtonColors(theme: TvTheme): Pair<Color, Color> =
        if (theme.isDarkAppearance) {
            theme.colors.surfaceElevated to theme.colors.inkPrimary
        } else {
            theme.colors.inkPrimary to theme.colors.inkInverse
        }

    fun resolveClimbColor(gradePercent: Double, colors: TvColorTokens): Color = when {
        gradePercent >= 8.0 -> colors.hudClimbHigh
        gradePercent >= 4.0 -> colors.hudClimbMed
        else -> colors.hudClimbLow
    }

    fun formatClimbSummaryRu(gradePercent: Double, remainingMeters: Int?): String {
        val gradeText = TraVerseUiProjector.formatDecimalCommaRu(gradePercent, 1)
        return if (remainingMeters != null && remainingMeters > 0) {
            "Подъём · +$gradeText% · осталось $remainingMeters м"
        } else {
            "Подъём · +$gradeText%"
        }
    }
}

/**
 * TraVerse 2.0 0.4s Glance Active Ride HUD:
 * - 100% Opaque surfaces (surfaceHudBase / surfaceHudCard, ZERO glass/blur!)
 * - Tab Bar hidden
 * - 64sp Oswald Bold tabular speed + 30sp Oswald Bold maneuver banner
 * - Contextual GPS weak-signal bar (ONLY when GPS lost > 5s)
 * - Contextual Climb card (ONLY when grade >= 3%)
 * - Glove-sized 64dp Pause/Resume + 1.5s Hold-to-Finish with 5s Undo + Rain Lock (1s hold-to-unlock)
 */
@Composable
fun RideHudActiveSunlightScreen(
    hud: RideHudDisplayProjection,
    onTogglePauseResume: () -> Unit,
    onOpenGpsLostTunnel: () -> Unit,
    onFinishRide: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleNightHud: (() -> Unit)? = null,
    onToggleVoiceGuidance: () -> Unit = {},
    signalHud: MapSignalHudProjection = MapSignalHudProjection(),
    onRecenterInHud: () -> Unit = {},
) {
    val theme = LocalTvTheme.current
    val fontScale = LocalDensity.current.fontScale
    val view = LocalView.current
    var rainLocked by remember { mutableStateOf(false) }
    var showMapOverlay by remember { mutableStateOf(false) }
    var finishUndoRemainingSec by remember { mutableIntStateOf(0) }

    BackHandler(enabled = rainLocked) {
        // Swallow wet-screen back gestures while Rain Lock is enabled.
    }

    LaunchedEffect(finishUndoRemainingSec) {
        if (finishUndoRemainingSec <= 0) return@LaunchedEffect
        var remaining = finishUndoRemainingSec
        while (remaining > 0) {
            delay(1_000L)
            remaining -= 1
            if (remaining <= 0) {
                finishUndoRemainingSec = 0
                onFinishRide()
            } else {
                finishUndoRemainingSec = remaining
            }
        }
    }

    val bannerIcon = when (hud.bannerDirection) {
        HudBannerDirection.TURN_RIGHT -> TvIcon.TurnRight
        HudBannerDirection.TURN_LEFT -> TvIcon.TurnLeft
        HudBannerDirection.STRAIGHT -> TvIcon.Straight
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceHudBase)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
    ) {
        // 1. Top Maneuver Banner (guided) OR quiet Recording Strip (free ride)
        if (hud.hasPlannedRoute) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = theme.metrics.touchHudPrimary + theme.metrics.spacingMd),
                shape = RoundedCornerShape(theme.metrics.radiusXl),
                color = theme.colors.hudManeuverBg,
                shadowElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                ) {
                    TvIconView(
                        icon = bannerIcon,
                        size = theme.metrics.spacing2xl + theme.metrics.spacingXs,
                        tint = theme.colors.hudManeuverArrow,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    ) {
                        Text(
                            text = hud.hudManeuverCleanDistanceText,
                            style = theme.typography.hudManeuverDistance.resolvedForFontScale(fontScale),
                            color = theme.colors.hudManeuverInk,
                            maxLines = 1,
                        )
                        Text(
                            text = hud.hudManeuverCleanInstructionText,
                            style = theme.typography.bodySecondary.textStyle,
                            color = theme.colors.hudManeuverInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    HudMapToggleButton(
                        isMapVisible = showMapOverlay,
                        enabled = !rainLocked,
                        onClick = { showMapOverlay = !showMapOverlay },
                        onDarkBanner = true,
                    )
                }
            }
        } else {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.surfaceHudCard,
                shadowElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingSm),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(theme.metrics.spacingSm)
                                .clip(CircleShape)
                                .background(if (hud.isPaused) theme.colors.wearSoon else theme.colors.wearOk),
                        )
                        Text(
                            text = if (hud.isPaused) "Пауза" else "Запись идёт",
                            style = theme.typography.bodySecondary.textStyle,
                            color = theme.colors.inkPrimary,
                        )
                    }
                    HudMapToggleButton(
                        isMapVisible = showMapOverlay,
                        enabled = !rainLocked,
                        onClick = { showMapOverlay = !showMapOverlay },
                        onDarkBanner = false,
                    )
                }
            }
        }

        // Optional split live MapLibre preview panel (with Heading-Up + 8s Auto-Recenter pill)
        AnimatedVisibility(visible = showMapOverlay) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(theme.metrics.touchHudPrimary * 3 + theme.metrics.spacingXl)
                    .clip(RoundedCornerShape(theme.metrics.radiusXl)),
            ) {
                AtlasMapBackdrop(style = AtlasBackdropStyle.SUNLIGHT_NAVIGATION)
                val autoRecenterText = signalHud.autoRecenterPillText
                if (!autoRecenterText.isNullOrBlank()) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = theme.metrics.spacingMd)
                            .semantics { role = Role.Button },
                        shape = RoundedCornerShape(theme.metrics.radiusPill),
                        color = theme.colors.hudManeuverBg,
                    ) {
                        Row(
                            modifier = Modifier
                                .clickable(enabled = !rainLocked, onClick = onRecenterInHud)
                                .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingSm),
                            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TvIconView(
                                icon = TvIcon.Compass,
                                size = theme.metrics.spacingLg,
                                tint = theme.colors.hudManeuverArrow,
                            )
                            Text(
                                text = autoRecenterText,
                                style = theme.typography.captionMetric.textStyle,
                                color = theme.colors.hudManeuverInk,
                            )
                        }
                    }
                }
            }
        }

        // 2. Contextual GPS weak-signal bar (ONLY shown when GPS lost > 5s)
        if (hud.isGpsWeakOrLost) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !rainLocked, onClick = onOpenGpsLostTunnel),
                shape = RoundedCornerShape(theme.metrics.radiusMd),
                color = theme.colors.surfaceHudCard,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvIconView(
                        icon = TvIcon.SignalLost,
                        size = theme.metrics.spacingLg,
                        tint = theme.colors.accentTimerRed,
                    )
                    Text(
                        text = "Слабый сигнал GPS — запись продолжится на выезде",
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.inkPrimary,
                        maxLines = 2,
                    )
                }
            }
        }

        if (!hud.errorMessage.isNullOrBlank()) {
            TvToast(message = hud.errorMessage, tone = TvToastTone.Error)
        }

        // 3. Hero Speed Card (80sp Oswald Bold tabular + moving timer, balanced compact cycling-computer proportions)
        val baseHeroSpeedStyle = theme.typography.hudSpeedHero.resolvedForFontScale(fontScale)
        val scaledHeroSpeedStyle = baseHeroSpeedStyle.copy(
            fontSize = baseHeroSpeedStyle.fontSize * ActiveRideHudPolicy.HERO_SPEED_SCALE_MULTIPLIER,
            lineHeight = baseHeroSpeedStyle.lineHeight * ActiveRideHudPolicy.HERO_SPEED_SCALE_MULTIPLIER,
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusXl),
            color = theme.colors.surfaceHudCard,
            shadowElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = theme.metrics.spacingXl, vertical = theme.metrics.spacing3xl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm, Alignment.CenterVertically),
            ) {
                Text(
                    text = if (rainLocked) "Защита от дождя" else "Скорость, км/ч",
                    style = theme.typography.captionMetric.textStyle,
                    color = theme.colors.inkSecondary,
                )
                Text(
                    text = hud.hudSpeedCleanText,
                    style = scaledHeroSpeedStyle,
                    color = theme.colors.inkPrimary,
                    maxLines = 1,
                    softWrap = false,
                )
                Text(
                    text = hud.hudElapsedCleanText,
                    style = theme.typography.metricLarge.resolvedForFontScale(fontScale),
                    color = theme.colors.hudTimerRed,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        // 4. Contextual Climb Card (ONLY shown when grade >= 3%)
        val climbGrade = hud.activeClimbGradePercent
        if (climbGrade != null && climbGrade >= 3.0) {
            val climbColor = ActiveRideHudPolicy.resolveClimbColor(climbGrade, theme.colors)
            val barFill = ((climbGrade / 12.0).toFloat()).coerceIn(0.15f, 1f)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.surfaceHudCard,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvIconView(icon = TvIcon.Elevation, size = theme.metrics.spacingLg, tint = climbColor)
                        Text(
                            text = ActiveRideHudPolicy.formatClimbSummaryRu(climbGrade, hud.activeClimbRemainingMeters),
                            style = theme.typography.bodySecondary.textStyle,
                            color = theme.colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(theme.metrics.spacingXs + theme.strongBorder)
                            .clip(RoundedCornerShape(theme.metrics.radiusPill))
                            .background(theme.colors.surfaceElevated),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(barFill)
                                .height(theme.metrics.spacingXs + theme.strongBorder)
                                .clip(RoundedCornerShape(theme.metrics.radiusPill))
                                .background(climbColor),
                        )
                    }
                }
            }
        }

        // 5. Two Calm Opaque Metric Cards (Дистанция + Новые участки, strictly matched height)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(theme.metrics.radiusXl),
                color = theme.colors.surfaceHudCard,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingXl),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                ) {
                    Text(
                        text = "Дистанция",
                        style = theme.typography.captionMetric.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                    Text(
                        text = hud.hudDistanceCleanText,
                        style = theme.typography.metricLarge.resolvedForFontScale(fontScale),
                        color = theme.colors.inkPrimary,
                        maxLines = 1,
                    )
                    Text(
                        text = hud.hudRemainingCleanText ?: "Пройдено за поездку",
                        style = theme.typography.captionMetric.textStyle,
                        color = theme.colors.inkSecondary,
                        maxLines = 1,
                    )
                }
            }
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(theme.metrics.radiusXl),
                color = theme.colors.surfaceHudCard,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingXl),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                ) {
                    Text(
                        text = "Новые участки",
                        style = theme.typography.captionMetric.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                    Text(
                        text = hud.hudNewHexesCleanText,
                        style = theme.typography.metricLarge.resolvedForFontScale(fontScale),
                        color = theme.colors.accentPrimary,
                        maxLines = 1,
                    )
                    Text(
                        text = "Открыто за поездку",
                        style = theme.typography.captionMetric.textStyle,
                        color = theme.colors.inkSecondary,
                        maxLines = 1,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        // Pending 5s Undo Finish banner
        if (finishUndoRemainingSec > 0) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.hudManeuverBg,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Завершаем заезд (${finishUndoRemainingSec} с)",
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.hudManeuverInk,
                    )
                    Text(
                        text = "Отменить завершение",
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.hudManeuverArrow,
                        modifier = Modifier
                            .clickable {
                                TvHaptics.perform(view, TvHapticCue.LightImpact)
                                finishUndoRemainingSec = 0
                            }
                            .padding(vertical = theme.metrics.spacingXs),
                    )
                }
            }
        }

        // 6. Bottom Thumb Zone: Rain Lock + Voice row above 64dp Pause & Hold-to-Finish
        if (rainLocked) {
            TvHoldActionButton(
                title = "Удерживайте · Разблокировать",
                holdingTitle = "Разблокировка…",
                icon = TvIcon.Lock,
                holdDurationMillis = ActiveRideHudPolicy.RAIN_LOCK_UNLOCK_HOLD_MS,
                onConfirm = { rainLocked = false },
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            ) {
                HudUtilityButton(
                    icon = TvIcon.RainDrop,
                    label = "Защита от дождя",
                    active = false,
                    onClick = {
                        TvHaptics.perform(view, TvHapticCue.MediumImpact)
                        rainLocked = true
                    },
                    modifier = Modifier.weight(1f),
                )
                HudUtilityButton(
                    icon = if (hud.isVoiceEnabled) TvIcon.Voice else TvIcon.VoiceMuted,
                    label = if (hud.isVoiceEnabled) "Голос вкл." else "Голос выкл.",
                    active = hud.isVoiceEnabled,
                    onClick = {
                        TvHaptics.perform(view, TvHapticCue.Selection)
                        onToggleVoiceGuidance()
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HudPauseResumeButton(
                    isPaused = hud.isPaused,
                    onClick = {
                        TvHaptics.perform(view, TvHapticCue.MediumImpact)
                        onTogglePauseResume()
                    },
                    modifier = Modifier.weight(1f),
                )
                if (hud.canFinishRide) {
                    TvHoldActionButton(
                        title = ActiveRideHudPolicy.FINISH_BUTTON_LABEL_RU,
                        holdingTitle = "Завершаем…",
                        icon = TvIcon.FinishFlag,
                        holdDurationMillis = ActiveRideHudPolicy.FINISH_HOLD_MS,
                        enabled = finishUndoRemainingSec == 0,
                        onConfirm = {
                            finishUndoRemainingSec = ActiveRideHudPolicy.FINISH_UNDO_WINDOW_SECONDS
                        },
                        modifier = Modifier.weight(1.45f),
                    )
                }
            }
        }
    }
}

@Composable
private fun HudMapToggleButton(
    isMapVisible: Boolean,
    onClick: () -> Unit,
    onDarkBanner: Boolean,
    enabled: Boolean = true,
) {
    val theme = LocalTvTheme.current
    val bgColor = if (onDarkBanner) {
        theme.colors.hudManeuverInk.copy(alpha = 0.14f)
    } else {
        theme.colors.surfaceElevated
    }
    val fgColor = if (onDarkBanner) theme.colors.hudManeuverInk else theme.colors.inkPrimary

    Surface(
        modifier = Modifier
            .heightIn(min = theme.metrics.touchMin)
            .semantics {
                role = Role.Button
                contentDescription = if (isMapVisible) "Скрыть карту" else "Показать карту"
            },
        shape = RoundedCornerShape(theme.metrics.radiusPill),
        color = bgColor,
    ) {
        Row(
            modifier = Modifier
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvIconView(icon = TvIcon.Map, size = theme.metrics.spacingLg, tint = fgColor)
            Text(
                text = if (isMapVisible) "Скрыть" else "Карта",
                style = theme.typography.captionMetric.textStyle,
                color = fgColor,
            )
        }
    }
}

@Composable
private fun HudUtilityButton(
    icon: TvIcon,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    Surface(
        modifier = modifier
            .heightIn(min = theme.metrics.touchMin)
            .semantics { role = Role.Button },
        shape = RoundedCornerShape(theme.metrics.radiusMd),
        color = theme.colors.surfaceHudCard,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = theme.metrics.touchMin)
                .clickable(onClick = onClick)
                .padding(horizontal = theme.metrics.spacingMd),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvIconView(
                icon = icon,
                size = theme.metrics.spacingLg + theme.strongBorder,
                tint = if (active) theme.colors.accentPrimary else theme.colors.inkSecondary,
            )
            Text(
                text = label,
                style = theme.typography.bodySecondary.textStyle,
                color = theme.colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HudPauseResumeButton(
    isPaused: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val (buttonBg, buttonFg) = ActiveRideHudPolicy.resolvePauseButtonColors(theme)
    val buttonBorder = if (theme.isDarkAppearance) {
        BorderStroke(theme.hairlineBorder, theme.colors.borderControl)
    } else {
        null
    }
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = TvMotion.hudPauseToggle.toSpringSpec(),
        label = "hudPauseScale",
    )

    Surface(
        modifier = modifier
            .heightIn(min = theme.metrics.touchHudPrimary)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .semantics { role = Role.Button },
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = buttonBg,
        border = buttonBorder,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = theme.metrics.touchHudPrimary)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                )
                .padding(horizontal = theme.metrics.spacingMd),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvIconView(
                icon = if (isPaused) TvIcon.Play else TvIcon.Pause,
                size = theme.metrics.spacing2xl,
                tint = buttonFg,
            )
            Text(
                text = if (isPaused) "Продолжить" else "Пауза",
                style = theme.typography.buttonLabel.textStyle,
                color = buttonFg,
                maxLines = 1,
                softWrap = false,
            )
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
            .background(theme.colors.surfaceHudBase)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusLg),
            color = theme.colors.surfaceHudCard,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacingLg),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvIconView(
                    icon = TvIcon.SignalLost,
                    size = theme.metrics.spacing2xl,
                    tint = theme.colors.accentTimerRed,
                )
                Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs)) {
                    Text(
                        text = "Слабый сигнал GPS",
                        style = theme.typography.sectionTitle.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                    Text(
                        text = "Поездка не прерывается — трек автоматически продолжится на выезде из тоннеля.",
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(theme.metrics.radiusXl)),
        ) {
            AtlasMapBackdrop(style = AtlasBackdropStyle.GPS_LOST_TUNNEL)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            TvSecondaryButton(
                title = "Назад к экрану",
                onClick = onReturnToActiveHud,
                modifier = Modifier.weight(1f),
            )
            TvPrimaryButton(
                title = "Завершить",
                onClick = onFinishRide,
                modifier = Modifier.weight(1f),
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

            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
                shape = RoundedCornerShape(theme.metrics.radiusPill),
                color = theme.colors.surfaceGlass,
                border = BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassStroke),
            ) {
                Row(
                    modifier = Modifier
                        .clickable(onClick = onBackToAtlas)
                        .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvIconView(icon = TvIcon.Back, size = theme.metrics.spacingLg, tint = theme.colors.inkPrimary)
                    Text(
                        text = "На карту",
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(
                topStart = theme.metrics.radiusXl + theme.metrics.spacingXs,
                topEnd = theme.metrics.radiusXl + theme.metrics.spacingXs,
                bottomStart = 0.dp,
                bottomEnd = 0.dp,
            ),
            color = theme.colors.surfaceCard,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(theme.metrics.spacingLg),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            ) {
                Text(
                    text = "Итог поездки",
                    style = theme.typography.titleScreen.textStyle,
                    color = theme.colors.inkPrimary,
                )
                Text(
                    text = "${summary.distanceKmText.replace('.', ',')} км · +${summary.unlockedHexCount} новых участков",
                    style = theme.typography.metricInline.textStyle,
                    color = theme.colors.inkSecondary,
                )

                if (summary.hasQuarantinedTail) {
                    TvWarningActionCard(
                        title = "Найден быстрый участок трека",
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
                        message = "Поездка сохранена — все новые улицы открыты на карте",
                        tone = TvToastTone.Success,
                    )
                }

                if (summary.hasQuarantinedTail && trimConfirmed) {
                    TvToast(
                        message = "Обрезка сохранена — быстрый участок исключён",
                        tone = TvToastTone.Success,
                    )
                } else if (summary.isDescentOverridden) {
                    TvToast(
                        message = "Спуск подтверждён — участки восстановлены на карте",
                        tone = TvToastTone.Info,
                    )
                }

                if (!summary.errorMessage.isNullOrBlank()) {
                    TvToast(message = summary.errorMessage, tone = TvToastTone.Error)
                }

                TvPrimaryButton(
                    title = "Открытка 9:16",
                    onClick = onSaveAndOpenShareCard,
                    state = if (summary.isPreparingExport) TvPrimaryButtonState.Loading else TvPrimaryButtonState.Default,
                )
            }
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
            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
    ) {
        Text(
            text = "Открытка 9:16",
            style = theme.typography.titleScreen.textStyle,
            color = theme.colors.inkPrimary,
        )

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(theme.metrics.radiusXl),
            color = theme.colors.surfaceCard,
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

                    TvOverlayBadge(
                        leadingText = if (hasActivePrivacyZone) "Дом скрыт" else "Зона дома не задана",
                        trailingText = PostcardGeometryLayout.OSM_ATTRIBUTION_TEXT,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingMd),
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(theme.colors.surfaceCard)
                        .padding(theme.metrics.spacingLg),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                ) {
                    Text(
                        text = summary.shareHeroText,
                        style = theme.typography.metricLarge.resolvedForFontScale(fontScale),
                        color = theme.colors.accentPrimary,
                        maxLines = 1,
                    )
                    Text(
                        text = summary.rideTitle,
                        style = theme.typography.sectionTitle.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                    TvLeaderRow(
                        label = "TraVerse",
                        value = summary.privacySummaryText,
                        accent = TvLeaderRowAccent.Default,
                    )
                }
            }
        }

        if (!summary.isSocialShareEligible) {
            TvToast(
                message = "Треки из изолированного хранилища здоровья нельзя публиковать",
                tone = TvToastTone.Error,
            )
        } else if (!shareStatusMessage.isNullOrBlank()) {
            TvToast(message = shareStatusMessage, tone = shareStatusTone)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvPrimaryButton(
                title = "Поделиться",
                onClick = onSharePostcard,
                state = when {
                    summary.isPreparingExport -> TvPrimaryButtonState.Loading
                    summary.isSocialShareEligible && summary.hasExportPreview -> TvPrimaryButtonState.Default
                    else -> TvPrimaryButtonState.Disabled
                },
                modifier = Modifier.weight(2f),
            )
            TvSecondaryButton(
                title = "На карту",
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
            .background(theme.mapFog.ground)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val hairlinePx = theme.hairlineBorder.toPx()
                val strongPx = theme.strongBorder.toPx()
                val spacingSmPx = theme.metrics.spacingSm.toPx()
                // Dashed ring used strictly for Privacy Zone boundary; route track itself is 100% solid 2-layer cased.
                val privacyDashEffect = PathEffect.dashPathEffect(floatArrayOf(spacingSmPx * 1.4f, spacingSmPx), 0f)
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
                val gridColor = theme.colors.borderSeparator
                val casingColor = theme.mapFog.routeCasing
                val routeColor = theme.mapFog.plannedRoute
                val pinFill = theme.mapFog.pinFill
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
                                style = Stroke(width = strongPx, pathEffect = privacyDashEffect),
                            )
                        }
                    }

                    // INVARIANT: draw each clipped <trkseg> as an independent solid 2-layer Path — zero chords bridging Privacy Zone gaps.
                    val casingStroke = Stroke(width = strongPx * 4.0f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val trackStroke = Stroke(width = strongPx * 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    for (path in segmentPaths) {
                        drawPath(path = path, color = casingColor, style = casingStroke)
                        drawPath(path = path, color = routeColor, style = trackStroke)
                    }
                    for (pt in singlePoints) {
                        drawCircle(color = routeColor, radius = spacingSmPx, center = Offset(pt.x, pt.y))
                    }
                    if (firstPoint != null) {
                        val start = Offset(firstPoint.x, firstPoint.y)
                        drawCircle(color = casingColor, radius = spacingSmPx * 1.4f, center = start)
                        drawCircle(color = pinFill, radius = spacingSmPx * 0.9f, center = start)
                    }
                    if (lastPoint != null) {
                        val end = Offset(lastPoint.x, lastPoint.y)
                        drawCircle(color = casingColor, radius = spacingSmPx * 1.5f, center = end)
                        drawCircle(color = routeColor, radius = spacingSmPx, center = end)
                    }
                }
            },
    )
}
