package com.traverse.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.traverse.designsystem.TvSurfaceContainer
import com.traverse.designsystem.TvSurfaceMode
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvThemeMode

@Composable
fun TvManeuverBanner(
    distanceText: String,
    instructionText: String,
    modifier: Modifier = Modifier,
    icon: TvIcon = TvIcon.TurnRight,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val fontScale = LocalDensity.current.fontScale
    val isDark = theme.mode == TvThemeMode.AtlasDark
    val isSunlight = theme.isOpaqueSurfaceRequired

    val bgColor = if (isDark) theme.colors.surfaceDock else theme.colors.accentAmber
    val borderColor = if (isDark) theme.colors.accentAmber else theme.colors.borderStrong
    val boxBg = if (isDark) theme.colors.accentAmber else theme.colors.surfaceInversePill
    val boxInk = if (isDark) theme.colors.accentAmberInk else theme.colors.inkInverse
    val distanceColor = if (isDark) theme.colors.inkPrimary else theme.colors.accentAmberInk
    val instructionColor = if (isDark) theme.colors.accentAmber else theme.colors.accentAmberInk

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
        shape = RoundedCornerShape(sizing.maneuverRadius),
        color = bgColor,
        border = BorderStroke(sizing.borderStrong, borderColor),
        shadowElevation = if (isSunlight) 0.dp else theme.elevation.floatingControl.elevation,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = sizing.spacingMediumPlus,
                    end = theme.metrics.spacingLg + sizing.spacingTight,
                    top = theme.metrics.spacingMd,
                    bottom = theme.metrics.spacingMd,
                ),
            horizontalArrangement = Arrangement.spacedBy(sizing.spacingMediumPlus),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(sizing.maneuverIconBox)
                    .clip(RoundedCornerShape(sizing.cardMediumRadius))
                    .background(boxBg),
                contentAlignment = Alignment.Center,
            ) {
                TvIconView(icon = icon, size = sizing.iconHud, tint = boxInk)
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(sizing.spacingTight),
            ) {
                Text(
                    text = distanceText,
                    style = theme.typography.displayHudManeuver.resolvedForFontScale(fontScale),
                    color = distanceColor,
                )
                Text(
                    text = instructionText,
                    style = theme.typography.monoCapsule.textStyle,
                    color = instructionColor,
                )
            }
        }
    }
}

enum class TvMetricAccent {
    Primary,
    Cobalt,
    Red,
}

internal const val TV_METRIC_MIN_SCALE: Float = 0.55f
internal const val TV_METRIC_SCALE_STEP: Float = 0.90f

internal fun nextMetricScaleFactor(current: Float, hasOverflow: Boolean): Float {
    if (!hasOverflow || current <= TV_METRIC_MIN_SCALE) return current
    return (current * TV_METRIC_SCALE_STEP).coerceAtLeast(TV_METRIC_MIN_SCALE)
}

@Composable
fun TvMetricCell(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    unit: String? = null,
    accent: TvMetricAccent = TvMetricAccent.Primary,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val fontScale = LocalDensity.current.fontScale
    val baseValueStyle = theme.typography.monoMetricXl.resolvedForFontScale(fontScale)
    var scaleFactor by remember(value, unit, fontScale) { mutableFloatStateOf(1f) }
    val scaledValueStyle = if (scaleFactor < 1f) {
        baseValueStyle.copy(
            fontSize = baseValueStyle.fontSize * scaleFactor,
            lineHeight = baseValueStyle.lineHeight * scaleFactor,
        )
    } else {
        baseValueStyle
    }

    val valueColor = when (accent) {
        TvMetricAccent.Primary -> theme.colors.inkPrimary
        TvMetricAccent.Cobalt -> theme.colors.accentCorridor
        TvMetricAccent.Red -> theme.colors.accentTimerRed
    }
    val labelColor = if (accent == TvMetricAccent.Red) theme.colors.accentTimerRed else theme.colors.inkSecondary

    Column(
        modifier = modifier.semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(sizing.spacingTight),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                text = value,
                style = scaledValueStyle,
                color = valueColor,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f, fill = false),
                onTextLayout = { result ->
                    val next = nextMetricScaleFactor(scaleFactor, result.hasVisualOverflow)
                    if (next < scaleFactor) {
                        scaleFactor = next
                    }
                },
            )
            if (!unit.isNullOrEmpty()) {
                Text(
                    text = unit,
                    style = theme.typography.monoCapsule.textStyle,
                    color = theme.colors.inkMuted,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(bottom = theme.metrics.spacingXs),
                )
            }
        }
        Text(
            text = label,
            style = theme.typography.monoCapsule.textStyle,
            color = labelColor,
        )
    }
}

enum class TvStatusChipState {
    Active,
    Paused,
    SignalLost,
}

@Composable
fun TvStatusChip(
    label: String,
    modifier: Modifier = Modifier,
    state: TvStatusChipState = TvStatusChipState.Active,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val isSunlight = theme.isOpaqueSurfaceRequired

    val bgColor = when (state) {
        TvStatusChipState.Active -> theme.colors.surfaceDock
        TvStatusChipState.Paused -> theme.colors.accentAmberTint
        TvStatusChipState.SignalLost -> theme.colors.accentTimerRedTint
    }
    val borderColor = when (state) {
        TvStatusChipState.Active -> theme.colors.borderStrong
        TvStatusChipState.Paused -> theme.colors.accentAmberBorder
        TvStatusChipState.SignalLost -> theme.colors.accentTimerRed
    }
    val dotColor = when (state) {
        TvStatusChipState.Active -> theme.colors.accentRecordGreen
        TvStatusChipState.Paused -> theme.colors.accentAmber
        TvStatusChipState.SignalLost -> theme.colors.accentTimerRed
    }
    val textColor = if (state == TvStatusChipState.SignalLost) theme.colors.accentTimerRed else theme.colors.inkPrimary

    Surface(
        modifier = modifier.semantics(mergeDescendants = true) {},
        shape = RoundedCornerShape(theme.metrics.radiusPill),
        color = bgColor,
        border = BorderStroke(sizing.borderMedium, borderColor),
        shadowElevation = if (isSunlight) 0.dp else theme.elevation.floatingControl.elevation,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = sizing.spacingMediumPlus, vertical = theme.metrics.spacingSm),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(sizing.statusDotSize)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = label,
                style = theme.typography.monoCapsule.textStyle,
                color = textColor,
            )
        }
    }
}

@Composable
fun TvOverlayBadge(
    leadingText: String,
    modifier: Modifier = Modifier,
    trailingText: String? = null,
    icon: TvIcon? = TvIcon.Shield,
    preferredMode: TvSurfaceMode = TvSurfaceMode.Glass,
    reduceTransparency: Boolean = false,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val isLargeFont = LocalDensity.current.fontScale >= TV_ACCESSIBILITY_FONT_SCALE_THRESHOLD

    TvSurfaceContainer(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
        cornerRadius = sizing.actionBadgeRadius,
        preferredMode = preferredMode,
        reduceTransparency = reduceTransparency,
    ) {
        if (isLargeFont && !trailingText.isNullOrEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = sizing.spacingCompact + theme.metrics.spacingXs,
                        vertical = sizing.spacingCompact,
                    ),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
            ) {
                OverlayLeadingCluster(leadingText = leadingText, icon = icon)
                Text(
                    text = trailingText,
                    style = theme.typography.bodyCaption.textStyle,
                    color = theme.colors.inkMuted,
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = sizing.spacingCompact + theme.metrics.spacingXs,
                        vertical = sizing.spacingCompact,
                    ),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OverlayLeadingCluster(leadingText = leadingText, icon = icon)
                if (!trailingText.isNullOrEmpty()) {
                    Spacer(modifier = Modifier.size(theme.metrics.spacingSm))
                    Text(
                        text = trailingText,
                        style = theme.typography.bodyCaption.textStyle,
                        color = theme.colors.inkMuted,
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
}

@Composable
private fun OverlayLeadingCluster(
    leadingText: String,
    icon: TvIcon?,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    Row(
        horizontalArrangement = Arrangement.spacedBy(sizing.spacingCompact),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            TvIconView(icon = icon, size = sizing.iconSm, tint = theme.colors.accentCorridor)
        }
        Text(
            text = leadingText,
            style = theme.typography.monoCapsule.textStyle,
            color = theme.colors.inkPrimary,
        )
    }
}

@Composable
fun TvWarningActionCard(
    title: String,
    message: String,
    primaryActionLabel: String,
    secondaryActionLabel: String,
    onPrimaryAction: () -> Unit,
    onSecondaryAction: () -> Unit,
    modifier: Modifier = Modifier,
    icon: TvIcon = TvIcon.Warning,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val buttonShape = RoundedCornerShape(theme.metrics.radiusMd)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = theme.colors.accentTimerRedTint,
        border = BorderStroke(sizing.borderMedium, theme.colors.accentTimerRed),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = theme.metrics.spacingLg, vertical = sizing.spacingMediumPlus),
            verticalArrangement = Arrangement.spacedBy(sizing.spacingCompact + theme.metrics.spacingXs),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvIconView(icon = icon, size = sizing.iconMd, tint = theme.colors.accentTimerRed)
                Text(
                    text = title,
                    style = theme.typography.monoCapsule.textStyle,
                    color = theme.colors.accentTimerRed,
                )
            }

            Text(
                text = message,
                style = theme.typography.bodyCaption.textStyle,
                color = theme.colors.inkPrimary,
            )

            TvActionPairLayout(
                first = { itemModifier ->
                    Surface(
                        modifier = itemModifier.semantics { role = Role.Button },
                        shape = buttonShape,
                        color = theme.colors.surfaceInversePill,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = theme.metrics.touchMin)
                                .clickable(onClick = onPrimaryAction)
                                .padding(
                                    horizontal = sizing.spacingCompact + theme.metrics.spacingXs,
                                    vertical = theme.metrics.spacingMd,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = primaryActionLabel,
                                style = theme.typography.bodyCaption.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                color = theme.colors.inkInverse,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                },
                second = { itemModifier ->
                    Surface(
                        modifier = itemModifier.semantics { role = Role.Button },
                        shape = buttonShape,
                        color = theme.colors.surfaceDock,
                        border = BorderStroke(sizing.hairline, theme.colors.borderStrong),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = theme.metrics.touchMin)
                                .clickable(onClick = onSecondaryAction)
                                .padding(
                                    horizontal = sizing.spacingCompact + theme.metrics.spacingXs,
                                    vertical = theme.metrics.spacingMd,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = secondaryActionLabel,
                                style = theme.typography.bodyCaption.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                color = theme.colors.inkPrimary,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                },
            )
        }
    }
}
