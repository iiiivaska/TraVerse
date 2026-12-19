package com.traverse.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvThemeMode

enum class TvPrimaryButtonState {
    Default,
    Pressed,
    Disabled,
    Loading,
}

@Composable
fun TvPrimaryButton(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    state: TvPrimaryButtonState = TvPrimaryButtonState.Default,
    trailingIcon: TvIcon = TvIcon.ArrowRight,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val interactionSource = remember { MutableInteractionSource() }
    val isLivePressed by interactionSource.collectIsPressedAsState()

    val isSunlight = theme.isOpaqueSurfaceRequired
    val isDisabled = state == TvPrimaryButtonState.Disabled
    val isLoading = state == TvPrimaryButtonState.Loading
    val isInteractive = state == TvPrimaryButtonState.Default || state == TvPrimaryButtonState.Pressed
    val isPressed = state == TvPrimaryButtonState.Pressed || (isLivePressed && state == TvPrimaryButtonState.Default)

    val bgColor = when {
        isDisabled -> theme.colors.surfaceElevated
        isSunlight -> theme.colors.accentAmber
        else -> theme.colors.surfaceInversePill
    }
    val titleColor = when {
        isDisabled -> theme.colors.inkMuted
        isSunlight -> theme.colors.accentAmberInk
        else -> theme.colors.inkInverse
    }
    val badgeBg = when {
        isDisabled -> theme.colors.surfaceCard
        isSunlight -> theme.colors.surfaceInversePill
        else -> theme.colors.accentAmber
    }
    val badgeInk = when {
        isDisabled -> theme.colors.inkMuted
        isSunlight -> theme.colors.inkInverse
        else -> theme.colors.accentAmberInk
    }
    val border = if (isSunlight && !isDisabled) {
        BorderStroke(sizing.borderMedium, theme.colors.borderStrong)
    } else {
        null
    }
    val alpha = when {
        isDisabled -> 0.72f
        isPressed -> 0.88f
        else -> 1f
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .alpha(alpha)
            .semantics {
                role = Role.Button
                if (isLoading) stateDescription = "Loading"
            },
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = bgColor,
        border = border,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = sizing.buttonPrimaryHeight)
                .clickable(
                    enabled = isInteractive,
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                )
                .padding(
                    start = theme.metrics.spacingXl,
                    end = sizing.spacingCompact + theme.metrics.spacingXs,
                    top = theme.metrics.spacingSm,
                    bottom = theme.metrics.spacingSm,
                ),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = theme.typography.monoLabel.textStyle.copy(fontWeight = FontWeight.Bold),
                color = titleColor,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .size(sizing.actionBadgeSize)
                    .clip(RoundedCornerShape(sizing.actionBadgeRadius))
                    .background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(sizing.iconMd),
                        color = badgeInk,
                        strokeWidth = sizing.borderStrong,
                    )
                } else {
                    TvIconView(
                        icon = trailingIcon,
                        size = sizing.iconMd,
                        tint = badgeInk,
                    )
                }
            }
        }
    }
}

enum class TvSecondaryButtonState {
    Default,
    Disabled,
}

@Composable
fun TvSecondaryButton(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    state: TvSecondaryButtonState = TvSecondaryButtonState.Default,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val isDisabled = state == TvSecondaryButtonState.Disabled
    val isSunlight = theme.isOpaqueSurfaceRequired

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (isDisabled) (if (isSunlight) 0.72f else 0.55f) else 1f)
            .semantics { role = Role.Button },
        shape = RoundedCornerShape(sizing.cardMediumRadius),
        color = theme.colors.surfaceCard,
        border = BorderStroke(
            width = if (isSunlight) sizing.borderMedium else sizing.hairline,
            color = if (isSunlight) theme.colors.borderStrong else theme.colors.borderSubtle,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = sizing.buttonSecondaryHeight)
                .clickable(enabled = !isDisabled, onClick = onClick)
                .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = title,
                style = theme.typography.monoLabel.textStyle.copy(fontWeight = FontWeight.Bold),
                color = if (isDisabled) theme.colors.inkMuted else theme.colors.inkPrimary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

enum class TvRoundHudButtonRole {
    Primary,
    Secondary,
}

@Composable
fun TvRoundHudButton(
    icon: TvIcon,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    role: TvRoundHudButtonRole = TvRoundHudButtonRole.Primary,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val isPrimary = role == TvRoundHudButtonRole.Primary
    val isSunlight = theme.isOpaqueSurfaceRequired

    val diameter = if (isPrimary) theme.metrics.touchHudPrimary else theme.metrics.touchHudSecondary
    val iconSize = if (isPrimary) sizing.iconXl else sizing.iconLg
    val fill = if (isPrimary) theme.colors.accentAmber else theme.colors.surfaceElevated
    val tint = if (isPrimary) theme.colors.accentAmberInk else theme.colors.inkPrimary
    val borderColor = if (isPrimary || isSunlight) theme.colors.borderStrong else theme.colors.borderSubtle
    val borderWidth = if (isSunlight) {
        if (isPrimary) sizing.borderStrong else sizing.borderMedium
    } else {
        sizing.hairline
    }
    val elevation = if (isPrimary && !isSunlight) theme.elevation.floatingControl.elevation else 0.dp

    Surface(
        modifier = modifier
            .size(diameter)
            .semantics {
                this.contentDescription = contentDescription
                this.role = Role.Button
            },
        shape = CircleShape,
        color = fill,
        border = BorderStroke(borderWidth, borderColor),
        shadowElevation = elevation,
    ) {
        Box(
            modifier = Modifier
                .size(diameter)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            TvIconView(icon = icon, size = iconSize, tint = tint)
        }
    }
}

enum class TvPillSelection {
    Left,
    Right,
}

@Composable
fun TvPillSwitcher(
    leftTitle: String,
    rightTitle: String,
    selection: TvPillSelection,
    onSelect: (TvPillSelection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val isSunlight = theme.isOpaqueSurfaceRequired
    val pillShape = RoundedCornerShape(theme.metrics.radiusPill)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = theme.metrics.touchMin)
            .clip(pillShape)
            .background(theme.colors.surfaceCard)
            .border(
                width = if (isSunlight) sizing.borderMedium else sizing.hairline,
                color = if (isSunlight) theme.colors.borderStrong else theme.colors.borderSubtle,
                shape = pillShape,
            )
            .padding(theme.metrics.spacingXs),
        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PillSegment(
            title = leftTitle,
            active = selection == TvPillSelection.Left,
            onClick = { onSelect(TvPillSelection.Left) },
            modifier = Modifier.weight(1f),
        )
        PillSegment(
            title = rightTitle,
            active = selection == TvPillSelection.Right,
            onClick = { onSelect(TvPillSelection.Right) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PillSegment(
    title: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val pillShape = RoundedCornerShape(theme.metrics.radiusPill)

    Box(
        modifier = modifier
            .heightIn(min = theme.metrics.touchMin)
            .clip(pillShape)
            .background(if (active) theme.colors.surfaceInversePill else Color.Transparent)
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Tab
                selected = active
            }
            .padding(horizontal = theme.metrics.spacingSm, vertical = theme.metrics.spacingSm),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            style = theme.typography.monoCapsule.textStyle,
            color = if (active) theme.colors.inkInverse else theme.colors.inkSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

internal fun clampScrubberValue(value: Float): Float =
    if (value.isFinite()) value.coerceIn(0f, 1f) else 0f

@Composable
fun TvTactileScrubber(
    value: Float,
    valueLabel: String,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    tickCount: Int = 11,
    contentDescription: String = "Scrubber",
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val clamped = clampScrubberValue(value)
    val safeTicks = tickCount.coerceAtLeast(2)
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)

    val trackBg = theme.colors.surfaceElevated
    val trackActive = theme.colors.surfaceInversePill
    val activeTickColor = theme.colors.inkInverse
    val inactiveTickColor = theme.colors.inkMuted
    val thumbRingColor = theme.colors.surfaceDock

    val canvasInteractionModifier = if (!enabled) {
        Modifier
    } else {
        Modifier
            .pointerInput(enabled) {
                detectTapGestures { offset ->
                    val next = clampScrubberValue(offset.x / size.width.coerceAtLeast(1))
                    latestOnValueChange(next)
                    latestOnValueChangeFinished?.invoke()
                }
            }
            .pointerInput(enabled) {
                detectHorizontalDragGestures(
                    onDragEnd = { latestOnValueChangeFinished?.invoke() },
                    onDragCancel = { latestOnValueChangeFinished?.invoke() },
                ) { change, _ ->
                    change.consume()
                    val next = clampScrubberValue(change.position.x / size.width.coerceAtLeast(1))
                    latestOnValueChange(next)
                }
            }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                this.contentDescription = "$contentDescription, $valueLabel"
                progressBarRangeInfo = ProgressBarRangeInfo(clamped, 0f..1f)
                if (enabled) {
                    setProgress { target ->
                        latestOnValueChange(clampScrubberValue(target))
                        latestOnValueChangeFinished?.invoke()
                        true
                    }
                }
            },
        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(theme.metrics.touchMin)
                .then(canvasInteractionModifier),
        ) {
            val midY = size.height / 2f
            val trackH = sizing.progressHeight.toPx()
            val thumbR = sizing.scrubberThumbSize.toPx() / 2f
            val usableW = (size.width - thumbR * 2f).coerceAtLeast(1f)
            val thumbCenterX = thumbR + usableW * clamped

            drawRoundRect(
                color = trackBg,
                topLeft = Offset(0f, midY - trackH / 2f),
                size = Size(size.width, trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
            )
            drawRoundRect(
                color = trackActive,
                topLeft = Offset(0f, midY - trackH / 2f),
                size = Size(thumbCenterX.coerceAtMost(size.width), trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
            )

            val tickR = sizing.scrubberTickSize.toPx() / 2f
            for (idx in 0 until safeTicks) {
                val fraction = idx.toFloat() / (safeTicks - 1).coerceAtLeast(1)
                val x = thumbR + usableW * fraction
                drawCircle(
                    color = if (fraction <= clamped) activeTickColor else inactiveTickColor,
                    radius = tickR,
                    center = Offset(x, midY),
                )
            }

            drawCircle(
                color = thumbRingColor,
                radius = thumbR,
                center = Offset(thumbCenterX, midY),
            )
            drawCircle(
                color = trackActive,
                radius = (thumbR - sizing.borderStrong.toPx()).coerceAtLeast(tickR),
                center = Offset(thumbCenterX, midY),
            )
        }

        Text(
            text = valueLabel,
            style = theme.typography.monoCapsule.textStyle,
            color = theme.colors.inkSecondary,
        )
    }
}

@Composable
fun TvInverseHeaderPill(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val isLargeFont = LocalDensity.current.fontScale >= TV_ACCESSIBILITY_FONT_SCALE_THRESHOLD
    val shape = RoundedCornerShape(theme.metrics.radiusPill)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = sizing.inversePillHeight)
            .clip(shape)
            .background(theme.colors.surfaceInversePill)
            .padding(horizontal = sizing.spacingMediumPlus, vertical = theme.metrics.spacingSm),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (isLargeFont) {
            Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs)) {
                Text(
                    text = title,
                    style = theme.typography.monoCapsule.textStyle,
                    color = theme.colors.inkInverse,
                )
                Text(
                    text = value,
                    style = theme.typography.monoCapsule.textStyle,
                    color = theme.colors.inkInverse,
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = theme.typography.monoCapsule.textStyle,
                    color = theme.colors.inkInverse,
                )
                Spacer(modifier = Modifier.size(theme.metrics.spacingSm))
                Text(
                    text = value,
                    style = theme.typography.monoCapsule.textStyle,
                    color = theme.colors.inkInverse,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

enum class TvLeaderRowAccent {
    Default,
    Cobalt,
    Amber,
    Red,
}

// INVARIANT: Amber on light/sunlight surfaces fails WCAG AA (2.03:1); use high-contrast amberInk text on amberTint badge.
internal fun resolveLeaderRowValueColor(accent: TvLeaderRowAccent, theme: TvTheme): Color = when (accent) {
    TvLeaderRowAccent.Default -> theme.colors.inkPrimary
    TvLeaderRowAccent.Cobalt -> theme.colors.accentCorridor
    TvLeaderRowAccent.Amber -> if (theme.mode == TvThemeMode.AtlasDark) theme.colors.accentAmber else theme.colors.accentAmberInk
    TvLeaderRowAccent.Red -> theme.colors.accentTimerRed
}

@Composable
fun TvLeaderRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    accent: TvLeaderRowAccent = TvLeaderRowAccent.Default,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val isLargeFont = LocalDensity.current.fontScale >= TV_ACCESSIBILITY_FONT_SCALE_THRESHOLD
    val valueColor = resolveLeaderRowValueColor(accent, theme)
    val usesAmberBadge = accent == TvLeaderRowAccent.Amber && theme.mode != TvThemeMode.AtlasDark

    val renderValue: @Composable () -> Unit = {
        if (usesAmberBadge) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(sizing.skeletonRadius))
                    .background(theme.colors.accentAmberTint)
                    .padding(horizontal = sizing.spacingCompact, vertical = sizing.spacingTight),
            ) {
                Text(
                    text = value,
                    style = theme.typography.monoLabel.textStyle.copy(fontWeight = FontWeight.Bold),
                    color = valueColor,
                    textAlign = TextAlign.End,
                )
            }
        } else {
            Text(
                text = value,
                style = theme.typography.monoLabel.textStyle.copy(fontWeight = FontWeight.Bold),
                color = valueColor,
                textAlign = TextAlign.End,
            )
        }
    }

    if (isLargeFont) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
        ) {
            Text(
                text = label,
                style = theme.typography.monoLabel.textStyle,
                color = theme.colors.inkMuted,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(sizing.hairline)
                    .background(theme.colors.borderSubtle),
            )
            renderValue()
        }
    } else {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(sizing.spacingCompact + theme.metrics.spacingXs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = theme.typography.monoLabel.textStyle,
                color = theme.colors.inkMuted,
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .widthIn(min = theme.metrics.spacingLg)
                    .height(sizing.hairline)
                    .background(theme.colors.borderSubtle),
            )
            renderValue()
        }
    }
}
