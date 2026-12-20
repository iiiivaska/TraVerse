package com.traverse.designsystem.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import com.traverse.designsystem.R
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvElevationTokens
import com.traverse.designsystem.generated.TvMetricTokens
import com.traverse.designsystem.generated.TvTheme

enum class TvIcon(
    val materialSymbolName: String,
    val sfSymbolName: String,
    @DrawableRes val drawableRes: Int,
) {
    // Legacy 18 cases preserved for 100% source compatibility
    ArrowRight("arrow_forward", "arrow.right", R.drawable.tv_ic_arrow_right),
    Pause("pause", "pause.fill", R.drawable.tv_ic_pause),
    Play("play_arrow", "play.fill", R.drawable.tv_ic_play),
    Lock("lock", "lock.fill", R.drawable.tv_ic_lock),
    Voice("volume_up", "speaker.wave.2", R.drawable.tv_ic_voice),
    Plus("add", "plus", R.drawable.tv_ic_plus),
    Hexagon("hexagon", "hexagon", R.drawable.tv_ic_hexagon),
    Layers("layers", "square.3.layers.3d", R.drawable.tv_ic_layers),
    Recenter("my_location", "location.fill", R.drawable.tv_ic_recenter),
    TurnRight("turn_right", "arrow.turn.up.right", R.drawable.tv_ic_turn_right),
    TurnLeft("turn_left", "arrow.turn.up.left", R.drawable.tv_ic_turn_left),
    Straight("straight", "arrow.up", R.drawable.tv_ic_straight),
    Shield("verified_user", "shield.lefthalf.filled", R.drawable.tv_ic_shield),
    Warning("warning", "exclamationmark.triangle", R.drawable.tv_ic_warning),
    SignalLost("location_off", "location.slash", R.drawable.tv_ic_signal_lost),
    Check("check", "checkmark", R.drawable.tv_ic_check),
    Info("info", "info.circle", R.drawable.tv_ic_info),
    Refresh("refresh", "arrow.clockwise", R.drawable.tv_ic_refresh),

    // TraVerse 2.0 native icon expansion (completing all 36 spec symbols)
    Map("map", "map", R.drawable.tv_ic_map),
    Journal("auto_stories", "book.pages", R.drawable.tv_ic_journal),
    Bicycle("pedal_bike", "bicycle", R.drawable.tv_ic_bicycle),
    Settings("settings", "gearshape", R.drawable.tv_ic_settings),
    Back("arrow_back", "chevron.backward", R.drawable.tv_ic_back),
    ChevronForward("chevron_right", "chevron.forward", R.drawable.tv_ic_chevron_forward),
    Close("close", "xmark", R.drawable.tv_ic_close),
    Compass("explore", "safari", R.drawable.tv_ic_compass),
    Route("route", "point.topleft.down.to.point.bottomright.curvepath", R.drawable.tv_ic_route),
    Loop("loop", "repeat", R.drawable.tv_ic_loop),
    Undo("undo", "arrow.uturn.backward", R.drawable.tv_ic_undo),
    Trash("delete_outline", "trash", R.drawable.tv_ic_trash),
    DragHandle("drag_handle", "line.3.horizontal", R.drawable.tv_ic_drag_handle),
    FinishFlag("sports_score", "flag.checkered", R.drawable.tv_ic_finish_flag),
    RainDrop("water_drop", "drop", R.drawable.tv_ic_rain_drop),
    VoiceMuted("volume_off", "speaker.slash", R.drawable.tv_ic_voice_muted),
    Elevation("terrain", "mountain.2", R.drawable.tv_ic_elevation),
    Cycleway("directions_bike", "bicycle.circle", R.drawable.tv_ic_cycleway),
    Road("add_road", "road.lanes", R.drawable.tv_ic_road),
    Bolt("bolt", "bolt", R.drawable.tv_ic_bolt),
    FlatTerrain("trending_flat", "arrow.right", R.drawable.tv_ic_flat_terrain),
    Link("link", "link", R.drawable.tv_ic_link),
    Wrench("build", "wrench.and.screwdriver", R.drawable.tv_ic_wrench),
    Rotate3d("360", "rotate.3d", R.drawable.tv_ic_rotate_3d),
    PlayCircle("play_circle", "play.circle", R.drawable.tv_ic_play_circle),
    Share("ios_share", "square.and.arrow.up", R.drawable.tv_ic_share),
    DownloadOffline("download_for_offline", "arrow.down.circle", R.drawable.tv_ic_download_offline),
    Archive("inventory_2", "archivebox", R.drawable.tv_ic_archive),
}

@Immutable
internal data class TvComponentSizing(
    val metrics: TvMetricTokens,
    val elevation: TvElevationTokens,
) {
    constructor(theme: TvTheme) : this(theme.metrics, theme.elevation)

    val hairline: Dp get() = elevation.cardSubtle.sunlightBorderWidth
    val borderMedium: Dp get() = (elevation.cardSubtle.sunlightBorderWidth + elevation.dock.sunlightBorderWidth) / 2f
    val borderStrong: Dp get() = elevation.dock.sunlightBorderWidth

    val buttonPrimaryHeight: Dp get() = metrics.touchHudSecondary + borderStrong
    val buttonSecondaryHeight: Dp get() = metrics.touchMin + metrics.spacingXs
    val floatingButtonSize: Dp get() = metrics.touchMin + metrics.spacingXs
    val actionBadgeSize: Dp get() = metrics.spacing3xl + metrics.spacingXs
    val actionBadgeRadius: Dp get() = metrics.radiusSm + borderStrong
    val cardMediumRadius: Dp get() = metrics.radiusMd + borderStrong
    val cardLargeRadius: Dp get() = metrics.radiusLg + borderStrong
    val maneuverRadius: Dp get() = metrics.radiusLg + metrics.spacingXs

    val spacingCompact: Dp get() = metrics.spacingXs + borderStrong
    val spacingMediumPlus: Dp get() = metrics.spacingMd + borderStrong
    val spacingTight: Dp get() = borderStrong

    val iconSm: Dp get() = metrics.spacingMd + borderStrong
    val iconMd: Dp get() = metrics.spacingLg + borderStrong
    val iconLg: Dp get() = metrics.spacingXl
    val iconXl: Dp get() = metrics.spacing2xl
    val iconHud: Dp get() = metrics.spacing2xl + metrics.spacingXs

    val maneuverIconBox: Dp get() = metrics.touchHudSecondary + metrics.spacingXs
    val alertIconBox: Dp get() = metrics.spacing3xl + metrics.spacingSm
    val mediaSlotSize: Dp get() = metrics.touchHudPrimary + metrics.spacingXs + borderStrong
    val progressHeight: Dp get() = metrics.spacingXs + borderStrong
    val grabHandleWidth: Dp get() = metrics.spacing3xl + metrics.spacingSm
    val grabHandleHeight: Dp get() = metrics.spacingXs
    val statusDotSize: Dp get() = metrics.spacingSm + hairline
    val radioSize: Dp get() = metrics.spacingLg + borderStrong
    val radioInnerDot: Dp get() = metrics.spacingXs + borderStrong
    val inversePillHeight: Dp get() = metrics.safeAreaBottom
    val scrubberThumbSize: Dp get() = metrics.spacingLg + borderStrong
    val scrubberTickSize: Dp get() = borderStrong + hairline / 2f
    val skeletonRadius: Dp get() = metrics.spacingXs + borderStrong
    val skeletonLineSm: Dp get() = metrics.spacingSm + borderStrong
    val skeletonLineMd: Dp get() = metrics.spacingMd
    val skeletonLineLg: Dp get() = metrics.spacingXl
    val sheetPeekMinHeight: Dp get() = metrics.touchHudPrimary + metrics.touchHudSecondary
    val sheetCornerRadius: Dp get() = metrics.radiusXl + metrics.spacingXs
}

internal const val TV_ACCESSIBILITY_FONT_SCALE_THRESHOLD: Float = 1.6f

@Composable
fun TvIconView(
    icon: TvIcon,
    size: Dp,
    tint: Color,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    Icon(
        painter = painterResource(id = icon.drawableRes),
        contentDescription = contentDescription,
        modifier = modifier.size(size),
        tint = tint,
    )
}

@Composable
internal fun TvActionPairLayout(
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val isLargeFont = LocalDensity.current.fontScale >= TV_ACCESSIBILITY_FONT_SCALE_THRESHOLD

    if (isLargeFont) {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        ) {
            first(Modifier.fillMaxWidth())
            second(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        ) {
            Box(modifier = Modifier.weight(1f)) { first(Modifier.fillMaxWidth()) }
            Box(modifier = Modifier.weight(1f)) { second(Modifier.fillMaxWidth()) }
        }
    }
}
