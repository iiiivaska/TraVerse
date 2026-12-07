package com.traverse.designsystem.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.traverse.designsystem.generated.LocalTvTheme

enum class TvStatusBannerTone {
    Amber,
    Info,
    Success,
}

@Composable
fun TvStatusBanner(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    tone: TvStatusBannerTone = TvStatusBannerTone.Amber,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)

    val bgColor = when (tone) {
        TvStatusBannerTone.Amber -> theme.colors.accentAmberTint
        TvStatusBannerTone.Info -> theme.colors.accentCobaltTint
        TvStatusBannerTone.Success -> theme.colors.accentRecordGreenTint
    }
    val borderColor = when (tone) {
        TvStatusBannerTone.Amber -> theme.colors.accentAmber
        TvStatusBannerTone.Info -> theme.colors.accentCorridor
        TvStatusBannerTone.Success -> theme.colors.accentRecordGreen
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
        shape = RoundedCornerShape(sizing.cardMediumRadius),
        color = bgColor,
        border = BorderStroke(sizing.borderMedium, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = sizing.spacingMediumPlus, vertical = theme.metrics.spacingMd),
            verticalArrangement = Arrangement.spacedBy(sizing.spacingTight),
        ) {
            Text(
                text = title,
                style = theme.typography.monoCapsule.textStyle,
                color = theme.colors.inkPrimary,
            )
            Text(
                text = message,
                style = theme.typography.bodyCaption.textStyle,
                color = theme.colors.inkSecondary,
            )
        }
    }
}

@Composable
fun TvAlertBanner(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    icon: TvIcon = TvIcon.SignalLost,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = theme.colors.accentTimerRedTint,
        border = BorderStroke(sizing.borderStrong, theme.colors.accentTimerRed),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = sizing.spacingMediumPlus, vertical = theme.metrics.spacingMd),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(sizing.alertIconBox)
                    .clip(RoundedCornerShape(theme.metrics.radiusMd))
                    .background(theme.colors.accentTimerRed),
                contentAlignment = Alignment.Center,
            ) {
                TvIconView(icon = icon, size = sizing.iconLg, tint = theme.colors.inkOnAccent)
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(sizing.spacingTight),
            ) {
                Text(
                    text = title,
                    style = theme.typography.monoCapsule.textStyle,
                    color = theme.colors.accentTimerRed,
                )
                Text(
                    text = message,
                    style = theme.typography.bodyCaption.textStyle,
                    color = theme.colors.inkPrimary,
                )
            }
        }
    }
}

@Composable
fun TvEmptyStateCard(
    eyebrow: String,
    title: String,
    message: String,
    primaryActionLabel: String,
    secondaryActionLabel: String,
    onPrimaryAction: () -> Unit,
    onSecondaryAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val isSunlight = theme.isOpaqueSurfaceRequired
    val buttonShape = RoundedCornerShape(theme.metrics.radiusMd)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(sizing.cardLargeRadius),
        color = theme.colors.surfaceDock,
        border = BorderStroke(
            width = if (isSunlight) sizing.borderMedium else sizing.hairline,
            color = if (isSunlight) theme.colors.borderStrong else theme.colors.borderSubtle,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(theme.metrics.spacingLg),
            verticalArrangement = Arrangement.spacedBy(sizing.spacingCompact + theme.metrics.spacingXs),
        ) {
            Text(
                text = eyebrow,
                style = theme.typography.monoCapsule.textStyle,
                color = theme.colors.accentCorridor,
            )
            Text(
                text = title,
                style = theme.typography.headingH2.textStyle.copy(fontWeight = FontWeight.Bold),
                color = theme.colors.inkPrimary,
            )
            Text(
                text = message,
                style = theme.typography.bodyCaption.textStyle,
                color = theme.colors.inkSecondary,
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
                                .padding(theme.metrics.spacingMd),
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
                        color = theme.colors.surfaceCard,
                        border = BorderStroke(
                            width = if (isSunlight) sizing.borderMedium else sizing.hairline,
                            color = if (isSunlight) theme.colors.borderStrong else theme.colors.borderSubtle,
                        ),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = theme.metrics.touchMin)
                                .clickable(onClick = onSecondaryAction)
                                .padding(theme.metrics.spacingMd),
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

enum class TvToastTone {
    Error,
    Success,
    Info,
}

@Composable
fun TvToast(
    message: String,
    modifier: Modifier = Modifier,
    tone: TvToastTone = TvToastTone.Error,
    showIcon: Boolean = true,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val isSunlight = theme.isOpaqueSurfaceRequired

    val bgColor = when (tone) {
        TvToastTone.Error -> theme.colors.accentTimerRedTint
        TvToastTone.Success -> theme.colors.accentRecordGreenTint
        TvToastTone.Info -> theme.colors.accentCobaltTint
    }
    val accentColor = when (tone) {
        TvToastTone.Error -> theme.colors.accentTimerRed
        TvToastTone.Success -> theme.colors.accentRecordGreen
        TvToastTone.Info -> theme.colors.accentCorridor
    }
    val icon = when (tone) {
        TvToastTone.Error -> TvIcon.Warning
        TvToastTone.Success -> TvIcon.Check
        TvToastTone.Info -> TvIcon.Info
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
        shape = RoundedCornerShape(theme.metrics.radiusMd),
        color = bgColor,
        border = BorderStroke(
            width = if (isSunlight) sizing.borderStrong else sizing.hairline,
            color = accentColor,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = theme.metrics.touchMin)
                .padding(
                    horizontal = sizing.spacingMediumPlus,
                    vertical = sizing.spacingCompact + theme.metrics.spacingXs,
                ),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showIcon) {
                TvIconView(icon = icon, size = theme.metrics.spacingLg, tint = accentColor)
            }
            Text(
                text = message,
                style = theme.typography.bodyCaption.textStyle.copy(fontWeight = FontWeight.Medium),
                color = accentColor,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
fun TvLoadingSkeleton(
    modifier: Modifier = Modifier,
    lineCount: Int = 4,
    reduceMotion: Boolean = false,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val isSunlight = theme.isOpaqueSurfaceRequired
    val isStatic = reduceMotion || isSunlight
    val safeLines = lineCount.coerceIn(1, 6)

    val pulseAlpha: () -> Float = if (isStatic) {
        { 1f }
    } else {
        val transition = rememberInfiniteTransition(label = "tvSkeletonPulse")
        val animatedState = transition.animateFloat(
            initialValue = 1f,
            targetValue = 0.55f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1100),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "tvSkeletonAlpha",
        )
        val provider: () -> Float = { animatedState.value }
        provider
    }

    val widthFractions = floatArrayOf(0.38f, 0.72f, 1.0f, 0.62f, 0.85f, 0.48f)
    val barHeights = listOf(
        sizing.skeletonLineSm,
        sizing.skeletonLineLg,
        sizing.skeletonLineMd,
        sizing.skeletonLineMd,
        sizing.skeletonLineMd,
        sizing.skeletonLineSm,
    )
    val barShape = RoundedCornerShape(sizing.skeletonRadius)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = "Loading" },
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = theme.colors.surfaceCard,
        border = BorderStroke(
            width = if (isSunlight) sizing.borderMedium else sizing.hairline,
            color = if (isSunlight) theme.colors.borderStrong else theme.colors.borderSubtle,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = theme.metrics.spacingLg, vertical = sizing.spacingMediumPlus),
            verticalArrangement = Arrangement.spacedBy(sizing.spacingCompact + theme.metrics.spacingXs),
        ) {
            for (idx in 0 until safeLines) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(widthFractions[idx])
                        .height(barHeights[idx])
                        .graphicsLayer { alpha = pulseAlpha() }
                        .clip(barShape)
                        .background(theme.colors.surfaceElevated),
                )
            }
        }
    }
}
