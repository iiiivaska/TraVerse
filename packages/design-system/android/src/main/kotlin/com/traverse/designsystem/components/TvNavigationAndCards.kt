package com.traverse.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.traverse.designsystem.TvGlassSurfaceRecipe
import com.traverse.designsystem.TvSurfaceContainer
import com.traverse.designsystem.TvSurfaceMode
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvThemeMode

@Immutable
data class TvFloatingBarAction(
    val id: String,
    val icon: TvIcon,
    val contentDescription: String,
    val onClick: () -> Unit,
)

@Composable
fun TvTopFloatingBar(
    title: String,
    modifier: Modifier = Modifier,
    leadingIcon: TvIcon = TvIcon.Hexagon,
    actions: List<TvFloatingBarAction> = emptyList(),
    horizontalPadding: Dp? = null,
    preferredMode: TvSurfaceMode = TvSurfaceMode.Glass,
    reduceTransparency: Boolean = false,
    onChipClick: (() -> Unit)? = null,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding ?: theme.metrics.safeAreaSide),
        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TvSurfaceContainer(
            modifier = Modifier.weight(1f, fill = false),
            cornerRadius = theme.metrics.radiusPill,
            preferredMode = preferredMode,
            reduceTransparency = reduceTransparency,
        ) {
            Row(
                modifier = Modifier
                    .defaultMinSize(minWidth = theme.metrics.touchMin, minHeight = theme.metrics.touchMin)
                    .then(if (onChipClick != null) Modifier.clickable(onClick = onChipClick) else Modifier)
                    .padding(
                        start = sizing.spacingMediumPlus,
                        end = theme.metrics.spacingLg,
                        top = theme.metrics.spacingMd,
                        bottom = theme.metrics.spacingMd,
                    ),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvIconView(
                    icon = leadingIcon,
                    size = theme.metrics.spacingLg,
                    tint = theme.colors.accentCorridor,
                )
                Text(
                    text = title,
                    style = theme.typography.monoCapsule.textStyle,
                    color = theme.colors.inkPrimary,
                    maxLines = 2,
                )
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        Row(horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm)) {
            actions.forEach { action ->
                TvSurfaceContainer(
                    modifier = Modifier
                        .size(sizing.floatingButtonSize)
                        .semantics {
                            contentDescription = action.contentDescription
                            role = Role.Button
                        },
                    cornerRadius = sizing.cardMediumRadius,
                    preferredMode = preferredMode,
                    reduceTransparency = reduceTransparency,
                ) {
                    Box(
                        modifier = Modifier
                            .size(sizing.floatingButtonSize)
                            .clickable(onClick = action.onClick),
                        contentAlignment = Alignment.Center,
                    ) {
                        TvIconView(
                            icon = action.icon,
                            size = sizing.iconLg,
                            tint = theme.colors.inkPrimary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TvTactileDock(
    modifier: Modifier = Modifier,
    showGrabHandle: Boolean = true,
    preferredMode: TvSurfaceMode = TvSurfaceMode.Glass,
    reduceTransparency: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val recipe = TvGlassSurfaceRecipe.resolve(
        themeMode = theme.mode,
        preferredMode = preferredMode,
        reduceTransparency = reduceTransparency,
    )
    val isSunlight = theme.isOpaqueSurfaceRequired
    val shape = RoundedCornerShape(
        topStart = theme.metrics.radiusXl,
        topEnd = theme.metrics.radiusXl,
        bottomStart = 0.dp,
        bottomEnd = 0.dp,
    )

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = theme.colors.surfaceDock.copy(alpha = recipe.surfaceAlpha),
        border = BorderStroke(
            width = if (isSunlight) theme.elevation.dock.sunlightBorderWidth else sizing.hairline,
            color = if (isSunlight) theme.colors.borderStrong else theme.colors.borderSubtle,
        ),
        shadowElevation = if (isSunlight) 0.dp else theme.elevation.dock.elevation,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = theme.metrics.safeAreaSide,
                    end = theme.metrics.safeAreaSide,
                    top = sizing.spacingCompact + theme.metrics.spacingXs,
                    bottom = theme.metrics.spacing2xl,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            if (showGrabHandle) {
                Box(
                    modifier = Modifier
                        .size(width = sizing.grabHandleWidth, height = sizing.grabHandleHeight)
                        .clip(RoundedCornerShape(theme.metrics.radiusPill))
                        .background(theme.colors.borderSubtle),
                )
            }
            content()
        }
    }
}

enum class TvMediaSummaryStatus {
    Ready,
    Downloading,
}

// INVARIANT: Amber eyebrow on light surfaceCard fails WCAG AA (1.83:1); use accentAmberInk on accentAmberTint in light/sunlight.
internal fun resolveMediaSummaryEyebrowColor(status: TvMediaSummaryStatus, theme: TvTheme): Color = when (status) {
    TvMediaSummaryStatus.Ready -> theme.colors.accentCorridor
    TvMediaSummaryStatus.Downloading -> if (theme.mode == TvThemeMode.AtlasDark) theme.colors.accentAmber else theme.colors.accentAmberInk
}

@Composable
fun TvMediaSummaryCard(
    eyebrow: String,
    title: String,
    subtitle: String,
    primaryMeta: String,
    secondaryMeta: String,
    modifier: Modifier = Modifier,
    status: TvMediaSummaryStatus = TvMediaSummaryStatus.Ready,
    mediaTag: String? = null,
    mediaSlot: @Composable BoxScope.() -> Unit = {
        val theme = LocalTvTheme.current
        val sizing = TvComponentSizing(theme)
        Box(
            modifier = Modifier
                .size(sizing.mediaSlotSize)
                .background(theme.colors.surfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            TvIconView(icon = TvIcon.Layers, size = sizing.iconXl, tint = theme.colors.inkMuted)
        }
    },
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val isSunlight = theme.isOpaqueSurfaceRequired
    val eyebrowColor = resolveMediaSummaryEyebrowColor(status, theme)
    val usesAmberHighlight = status == TvMediaSummaryStatus.Downloading && theme.mode != TvThemeMode.AtlasDark
    val mediaShape = RoundedCornerShape(sizing.cardMediumRadius)

    Surface(
        modifier = modifier.fillMaxWidth(),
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                ) {
                    if (usesAmberHighlight) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(sizing.skeletonRadius))
                                .background(theme.colors.accentAmberTint)
                                .padding(horizontal = sizing.spacingCompact, vertical = sizing.spacingTight),
                        ) {
                            Text(
                                text = eyebrow,
                                style = theme.typography.monoCapsule.textStyle,
                                color = eyebrowColor,
                            )
                        }
                    } else {
                        Text(
                            text = eyebrow,
                            style = theme.typography.monoCapsule.textStyle,
                            color = eyebrowColor,
                        )
                    }
                    Text(
                        text = title,
                        style = theme.typography.headingH2.textStyle.copy(fontWeight = FontWeight.Bold),
                        color = theme.colors.inkPrimary,
                    )
                    Text(
                        text = subtitle,
                        style = theme.typography.bodyRegular.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                }

                Box(
                    modifier = Modifier
                        .size(sizing.mediaSlotSize)
                        .clip(mediaShape)
                        .border(
                            width = sizing.hairline,
                            color = if (isSunlight) theme.colors.borderStrong else theme.colors.borderSubtle,
                            shape = mediaShape,
                        ),
                ) {
                    mediaSlot()
                    if (mediaTag != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(sizing.spacingCompact)
                                .clip(RoundedCornerShape(sizing.skeletonRadius))
                                .background(theme.colors.surfaceInversePill.copy(alpha = if (isSunlight) 1f else 0.86f))
                                .padding(horizontal = sizing.spacingCompact, vertical = sizing.spacingTight),
                        ) {
                            Text(
                                text = mediaTag,
                                style = theme.typography.bodyCaption.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                color = theme.colors.inkInverse,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = primaryMeta,
                    style = theme.typography.monoCapsule.textStyle,
                    color = theme.colors.accentCorridor,
                )
                Spacer(modifier = Modifier.size(theme.metrics.spacingSm))
                Text(
                    text = secondaryMeta,
                    style = theme.typography.monoCapsule.textStyle,
                    color = theme.colors.inkMuted,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

enum class TvProfileMetricTone {
    Neutral,
    Amber,
    Green,
    Cobalt,
    Red,
}

@Immutable
data class TvProfileMetricItem(
    val id: String,
    val label: String,
    val value: String,
    val progress: Float? = null,
    val tone: TvProfileMetricTone = TvProfileMetricTone.Neutral,
)

@Composable
fun TvProfileSummaryCard(
    title: String,
    subtitle: String,
    badgeText: String,
    metrics: List<TvProfileMetricItem>,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val isSunlight = theme.isOpaqueSurfaceRequired
    val isLargeFont = LocalDensity.current.fontScale >= TV_ACCESSIBILITY_FONT_SCALE_THRESHOLD

    Surface(
        modifier = modifier.fillMaxWidth(),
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(sizing.spacingTight),
                ) {
                    Text(
                        text = title,
                        style = theme.typography.headingH2.textStyle.copy(fontWeight = FontWeight.Bold),
                        color = theme.colors.inkPrimary,
                    )
                    Text(
                        text = subtitle,
                        style = theme.typography.bodyCaption.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(theme.metrics.radiusPill))
                        .background(theme.colors.surfaceInversePill)
                        .padding(
                            horizontal = sizing.spacingCompact + theme.metrics.spacingXs,
                            vertical = sizing.spacingCompact,
                        ),
                ) {
                    Text(
                        text = badgeText,
                        style = theme.typography.monoCapsule.textStyle,
                        color = theme.colors.inkInverse,
                    )
                }
            }

            if (metrics.isNotEmpty()) {
                if (isLargeFont) {
                    Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm)) {
                        metrics.forEach { item ->
                            ProfileMetricTile(item = item, modifier = Modifier.fillMaxWidth())
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                    ) {
                        metrics.forEach { item ->
                            ProfileMetricTile(item = item, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

// INVARIANT: Amber text on white dock fails WCAG AA (2.03:1); use accentAmberInk on accentAmberTint for light/sunlight.
internal fun resolveProfileMetricTextColor(tone: TvProfileMetricTone, theme: TvTheme): Color = when (tone) {
    TvProfileMetricTone.Neutral -> theme.colors.inkPrimary
    TvProfileMetricTone.Amber -> if (theme.mode == TvThemeMode.AtlasDark) theme.colors.accentAmber else theme.colors.accentAmberInk
    TvProfileMetricTone.Green -> theme.colors.accentRecordGreen
    TvProfileMetricTone.Cobalt -> theme.colors.accentCorridor
    TvProfileMetricTone.Red -> theme.colors.accentTimerRed
}

@Composable
private fun ProfileMetricTile(
    item: TvProfileMetricItem,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val barAccent = when (item.tone) {
        TvProfileMetricTone.Neutral -> theme.colors.inkPrimary
        TvProfileMetricTone.Amber -> theme.colors.accentAmber
        TvProfileMetricTone.Green -> theme.colors.accentRecordGreen
        TvProfileMetricTone.Cobalt -> theme.colors.accentCorridor
        TvProfileMetricTone.Red -> theme.colors.accentTimerRed
    }
    val textColor = resolveProfileMetricTextColor(item.tone, theme)
    val usesAmberHighlight = item.tone == TvProfileMetricTone.Amber && theme.mode != TvThemeMode.AtlasDark

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(sizing.actionBadgeRadius))
            .background(theme.colors.surfaceDock)
            .padding(
                horizontal = sizing.spacingCompact + theme.metrics.spacingXs,
                vertical = theme.metrics.spacingSm,
            ),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
    ) {
        Text(
            text = item.label,
            style = theme.typography.monoCapsule.textStyle,
            color = theme.colors.inkMuted,
        )
        if (usesAmberHighlight) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(sizing.skeletonRadius))
                    .background(theme.colors.accentAmberTint)
                    .padding(horizontal = sizing.spacingCompact, vertical = sizing.spacingTight),
            ) {
                Text(
                    text = item.value,
                    style = theme.typography.monoLabel.textStyle.copy(fontWeight = FontWeight.Bold),
                    color = textColor,
                )
            }
        } else {
            Text(
                text = item.value,
                style = theme.typography.monoLabel.textStyle.copy(fontWeight = FontWeight.Bold),
                color = textColor,
            )
        }
        if (item.progress != null) {
            val fraction = item.progress.coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(theme.metrics.spacingXs)
                    .clip(RoundedCornerShape(theme.metrics.radiusPill))
                    .background(theme.colors.surfaceElevated),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(theme.metrics.spacingXs)
                        .clip(RoundedCornerShape(theme.metrics.radiusPill))
                        .background(barAccent),
                )
            }
        }
    }
}

enum class TvDownloadRowState {
    Default,
    Downloading,
    OfflineError,
    Installed,
}

@Composable
fun TvDownloadRowCard(
    title: String,
    subtitle: String,
    actionLabel: String,
    modifier: Modifier = Modifier,
    state: TvDownloadRowState = TvDownloadRowState.Default,
    progress: Float = 0f,
    onActionClick: (() -> Unit)? = null,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val isSunlight = theme.isOpaqueSurfaceRequired
    val isError = state == TvDownloadRowState.OfflineError
    val showsProgress = state == TvDownloadRowState.Downloading || isError
    val clamped = progress.coerceIn(0f, 1f)

    val bgColor = if (isError) theme.colors.accentTimerRedTint else theme.colors.surfaceCard
    val borderColor = when {
        isError -> theme.colors.accentTimerRed
        isSunlight -> theme.colors.borderStrong
        else -> theme.colors.borderSubtle
    }
    val borderWidth = if (isError || isSunlight) sizing.borderMedium else sizing.hairline

    val pillBg = when (state) {
        TvDownloadRowState.Default -> theme.colors.surfaceInversePill
        TvDownloadRowState.Downloading -> theme.colors.accentCobaltTint
        TvDownloadRowState.OfflineError -> theme.colors.accentTimerRed
        TvDownloadRowState.Installed -> theme.colors.accentRecordGreenTint
    }
    val pillInk = when (state) {
        TvDownloadRowState.Default -> theme.colors.inkInverse
        TvDownloadRowState.Downloading -> theme.colors.accentCorridor
        TvDownloadRowState.OfflineError -> theme.colors.inkOnAccent
        TvDownloadRowState.Installed -> theme.colors.accentRecordGreen
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(sizing.cardMediumRadius),
        color = bgColor,
        border = BorderStroke(borderWidth, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = sizing.spacingMediumPlus, vertical = theme.metrics.spacingMd),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(sizing.spacingTight),
                ) {
                    Text(
                        text = title,
                        style = theme.typography.bodyMedium.textStyle.copy(fontWeight = FontWeight.SemiBold),
                        color = theme.colors.inkPrimary,
                    )
                    Text(
                        text = subtitle,
                        style = theme.typography.bodyCaption.textStyle,
                        color = if (isError) theme.colors.accentTimerRed else theme.colors.inkSecondary,
                    )
                }

                Box(
                    modifier = Modifier
                        .then(
                            if (onActionClick != null) {
                                Modifier
                                    .defaultMinSize(minWidth = theme.metrics.touchMin, minHeight = theme.metrics.touchMin)
                                    .clickable(onClick = onActionClick)
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = "$title, $actionLabel"
                                    }
                            } else {
                                Modifier
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(theme.metrics.radiusPill))
                            .background(pillBg)
                            .padding(
                                horizontal = sizing.spacingCompact + theme.metrics.spacingXs,
                                vertical = sizing.spacingCompact,
                            ),
                    ) {
                        Text(
                            text = actionLabel,
                            style = theme.typography.monoCapsule.textStyle,
                            color = pillInk,
                        )
                    }
                }
            }

            if (showsProgress) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(sizing.progressHeight)
                        .clip(RoundedCornerShape(theme.metrics.radiusPill))
                        .background(theme.colors.surfaceElevated),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(clamped)
                            .height(sizing.progressHeight)
                            .clip(RoundedCornerShape(theme.metrics.radiusPill))
                            .background(if (isError) theme.colors.accentTimerRed else theme.colors.accentCorridor),
                    )
                }
            }
        }
    }
}

enum class TvTierBadgeTone {
    Highlighted,
    Subtle,
    Accent,
}

@Composable
fun TvSelectableTierCard(
    title: String,
    priceText: String,
    subtitle: String,
    isSelected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    badgeTone: TvTierBadgeTone = TvTierBadgeTone.Highlighted,
) {
    val theme = LocalTvTheme.current
    val sizing = TvComponentSizing(theme)
    val isSunlight = theme.isOpaqueSurfaceRequired
    val isLargeFont = LocalDensity.current.fontScale >= TV_ACCESSIBILITY_FONT_SCALE_THRESHOLD

    val badgeBg = when (badgeTone) {
        TvTierBadgeTone.Highlighted -> theme.colors.accentAmber
        TvTierBadgeTone.Subtle -> theme.colors.surfaceElevated
        TvTierBadgeTone.Accent -> theme.colors.accentCobaltTint
    }
    val badgeFg = when (badgeTone) {
        TvTierBadgeTone.Highlighted -> theme.colors.accentAmberInk
        TvTierBadgeTone.Subtle -> theme.colors.inkSecondary
        TvTierBadgeTone.Accent -> theme.colors.accentCorridor
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                role = Role.RadioButton
                selected = isSelected
            },
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = if (isSelected) theme.colors.surfaceDock else theme.colors.surfaceCard,
        border = BorderStroke(
            width = when {
                isSelected -> sizing.borderStrong
                isSunlight -> sizing.borderMedium
                else -> sizing.hairline
            },
            color = if (isSelected || isSunlight) theme.colors.borderStrong else theme.colors.borderSubtle,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = theme.metrics.touchMin)
                .clickable(onClick = onSelect)
                .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
            verticalArrangement = Arrangement.spacedBy(sizing.spacingCompact),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (badgeText != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(sizing.skeletonRadius))
                            .background(badgeBg)
                            .padding(horizontal = theme.metrics.spacingSm, vertical = theme.metrics.spacingXs),
                    ) {
                        Text(
                            text = badgeText,
                            style = theme.typography.monoCapsule.textStyle,
                            color = badgeFg,
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.size(0.dp))
                }

                Box(
                    modifier = Modifier
                        .size(sizing.radioSize)
                        .clip(CircleShape)
                        .then(
                            if (isSelected) {
                                Modifier.background(theme.colors.surfaceInversePill)
                            } else {
                                Modifier.border(sizing.borderStrong, theme.colors.borderSubtle, CircleShape)
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) {
                        Box(
                            modifier = Modifier
                                .size(sizing.radioInnerDot)
                                .clip(CircleShape)
                                .background(theme.colors.inkInverse),
                        )
                    }
                }
            }

            if (isLargeFont) {
                Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs)) {
                    Text(
                        text = title,
                        style = theme.typography.bodyMedium.textStyle.copy(fontWeight = FontWeight.Bold),
                        color = theme.colors.inkPrimary,
                    )
                    Text(
                        text = priceText,
                        style = theme.typography.monoLabel.textStyle.copy(fontWeight = FontWeight.Bold),
                        color = theme.colors.inkPrimary,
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
                        style = theme.typography.bodyMedium.textStyle.copy(fontWeight = FontWeight.Bold),
                        color = theme.colors.inkPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.size(theme.metrics.spacingSm))
                    Text(
                        text = priceText,
                        style = theme.typography.monoLabel.textStyle.copy(fontWeight = FontWeight.Bold),
                        color = theme.colors.inkPrimary,
                        textAlign = TextAlign.End,
                    )
                }
            }

            Text(
                text = subtitle,
                style = theme.typography.bodyCaption.textStyle,
                color = theme.colors.inkSecondary,
            )
        }
    }
}
