package com.traverse.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.traverse.app.ui.model.GarageMaintenanceComponentItem
import com.traverse.app.ui.model.GarageWearComponent
import com.traverse.designsystem.components.TvHapticCue
import com.traverse.designsystem.components.TvHaptics
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvIconView
import com.traverse.designsystem.components.TvMotion
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvColorTokens
import com.traverse.domain.garage.GarageBikeAnchorKey
import com.traverse.domain.garage.GarageBikeManifest
import com.traverse.domain.garage.GarageBikeTurntableMath
import com.traverse.domain.garage.GaragePinPresentation
import com.traverse.domain.garage.GarageWearHighlightPolicy
import com.traverse.domain.garage.PinVisibility
import com.traverse.domain.garage.ProjectedTurntableAnchor
import com.traverse.domain.quest.BikeValhallaProfile
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Immutable
data class StudioBikeWearInput(
    val anchorKey: GarageBikeAnchorKey,
    val labelRu: String,
    val wearRatio: Double,
    val remainingPercent: Int,
)

internal data class TurntableContentRect(
    val offsetX: Double,
    val offsetY: Double,
    val width: Double,
    val height: Double,
)

internal data class ProjectedStudioWearPin(
    val anchorKey: GarageBikeAnchorKey,
    val labelRu: String,
    val remainingPercent: Int,
    val wearRatio: Double,
    val projected: ProjectedTurntableAnchor,
    val presentation: GaragePinPresentation,
) {
    val pillText: String
        get() = "$labelRu · $remainingPercent%"
}

internal data class ClampedPillOrigin(
    val xPx: Int,
    val yPx: Int,
    val placedAboveDot: Boolean,
)

private class HeldTurntableFrame {
    var profile: BikeValhallaProfile? = null
    var bitmap: ImageBitmap? = null
}

internal fun GarageBikeAnchorKey.defaultLabelRu(): String = when (this) {
    GarageBikeAnchorKey.CHAIN -> "Цепь"
    GarageBikeAnchorKey.BRAKE_PADS -> "Колодки"
    GarageBikeAnchorKey.TIRES -> "Покрышки"
    GarageBikeAnchorKey.CASSETTE -> "Кассета"
    GarageBikeAnchorKey.FORK_SERVICE -> "ТО вилки"
}

internal fun GarageBikeAnchorKey.toWearComponent(): GarageWearComponent = when (this) {
    GarageBikeAnchorKey.CHAIN -> GarageWearComponent.CHAIN
    GarageBikeAnchorKey.BRAKE_PADS -> GarageWearComponent.PADS
    GarageBikeAnchorKey.TIRES -> GarageWearComponent.TIRES
    GarageBikeAnchorKey.CASSETTE -> GarageWearComponent.CASSETTE
    GarageBikeAnchorKey.FORK_SERVICE -> GarageWearComponent.FORK_SERVICE
}

internal fun GarageWearComponent.toAnchorKey(): GarageBikeAnchorKey = when (this) {
    GarageWearComponent.CHAIN -> GarageBikeAnchorKey.CHAIN
    GarageWearComponent.PADS -> GarageBikeAnchorKey.BRAKE_PADS
    GarageWearComponent.TIRES -> GarageBikeAnchorKey.TIRES
    GarageWearComponent.CASSETTE -> GarageBikeAnchorKey.CASSETTE
    GarageWearComponent.FORK_SERVICE -> GarageBikeAnchorKey.FORK_SERVICE
}

internal fun buildStudioBikeWearInputs(
    components: List<GarageMaintenanceComponentItem>,
    fallbackChainWearFraction: Float,
    fallbackPadsWearFraction: Float,
): List<StudioBikeWearInput> {
    if (components.isEmpty()) {
        val chainWear = fallbackChainWearFraction.toDouble().takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
        val padsWear = fallbackPadsWearFraction.toDouble().takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
        return listOf(
            StudioBikeWearInput(
                anchorKey = GarageBikeAnchorKey.CHAIN,
                labelRu = GarageBikeAnchorKey.CHAIN.defaultLabelRu(),
                wearRatio = chainWear,
                remainingPercent = ((1.0 - chainWear.coerceIn(0.0, 1.0)) * 100.0).roundToInt().coerceIn(0, 100),
            ),
            StudioBikeWearInput(
                anchorKey = GarageBikeAnchorKey.BRAKE_PADS,
                labelRu = GarageBikeAnchorKey.BRAKE_PADS.defaultLabelRu(),
                wearRatio = padsWear,
                remainingPercent = ((1.0 - padsWear.coerceIn(0.0, 1.0)) * 100.0).roundToInt().coerceIn(0, 100),
            ),
        )
    }

    val byAnchor = LinkedHashMap<GarageBikeAnchorKey, StudioBikeWearInput>()
    for (item in components) {
        val anchorKey = GarageBikeAnchorKey.fromPreset(item.preset) ?: continue
        val effectiveWear = if (item.isOverdue || item.remainingPercent == 0) {
            maxOf(item.wearFraction.toDouble(), GarageWearHighlightPolicy.OVERDUE_WEAR_RATIO)
        } else {
            item.wearFraction.toDouble().takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
        }
        val candidate = StudioBikeWearInput(
            anchorKey = anchorKey,
            labelRu = item.title.trim().ifEmpty { anchorKey.defaultLabelRu() },
            wearRatio = effectiveWear,
            remainingPercent = item.remainingPercent.coerceIn(0, 100),
        )
        val existing = byAnchor[anchorKey]
        if (existing == null || candidate.wearRatio > existing.wearRatio) {
            byAnchor[anchorKey] = candidate
        }
    }
    return byAnchor.values.toList()
}

internal fun computeTurntableContentRect(
    stageWidthPx: Double,
    stageHeightPx: Double,
    frameWidth: Int = 800,
    frameHeight: Int = 480,
): TurntableContentRect {
    if (!stageWidthPx.isFinite() || !stageHeightPx.isFinite() ||
        stageWidthPx <= 0.0 || stageHeightPx <= 0.0 ||
        frameWidth <= 0 || frameHeight <= 0
    ) {
        return TurntableContentRect(0.0, 0.0, 0.0, 0.0)
    }
    val scale = min(stageWidthPx / frameWidth.toDouble(), stageHeightPx / frameHeight.toDouble())
    val drawW = frameWidth.toDouble() * scale
    val drawH = frameHeight.toDouble() * scale
    val offsetX = (stageWidthPx - drawW) * 0.5
    val offsetY = (stageHeightPx - drawH) * 0.5
    return TurntableContentRect(
        offsetX = offsetX,
        offsetY = offsetY,
        width = drawW,
        height = drawH,
    )
}

internal fun resolveStudioWearPins(
    manifest: GarageBikeManifest?,
    profile: BikeValhallaProfile,
    frameIndex: Int,
    wearInputs: List<StudioBikeWearInput>,
    selectedAnchorKey: GarageBikeAnchorKey?,
    contentRect: TurntableContentRect,
): List<ProjectedStudioWearPin> {
    if (manifest == null || contentRect.width <= 0.0 || contentRect.height <= 0.0) {
        return emptyList()
    }
    val resolved = ArrayList<ProjectedStudioWearPin>(wearInputs.size)
    for (input in wearInputs) {
        val presentation = GarageWearHighlightPolicy.evaluatePin(
            wearRatio = input.wearRatio,
            isSelected = input.anchorKey == selectedAnchorKey,
        )
        if (presentation.visibility == PinVisibility.HIDDEN) continue
        val anchor = manifest.anchorFor(profile, frameIndex, input.anchorKey) ?: continue
        val projected = GarageBikeTurntableMath.projectAnchorToViewport(
            anchor = anchor,
            contentRectWidth = contentRect.width,
            contentRectHeight = contentRect.height,
            contentOffsetX = contentRect.offsetX,
            contentOffsetY = contentRect.offsetY,
        ) ?: continue
        resolved.add(
            ProjectedStudioWearPin(
                anchorKey = input.anchorKey,
                labelRu = input.labelRu,
                remainingPercent = input.remainingPercent,
                wearRatio = input.wearRatio,
                projected = projected,
                presentation = presentation,
            ),
        )
    }
    return resolved
}

internal fun hitTestStudioWearPins(
    tapX: Double,
    tapY: Double,
    pins: List<ProjectedStudioWearPin>,
    minHitRadiusPx: Double,
): GarageBikeAnchorKey? {
    if (pins.isEmpty()) return null
    val map = LinkedHashMap<GarageBikeAnchorKey, ProjectedTurntableAnchor>(pins.size)
    for (pin in pins) {
        map[pin.anchorKey] = pin.projected
    }
    return GarageBikeTurntableMath.hitTestAnchors(
        tapX = tapX,
        tapY = tapY,
        projectedAnchors = map,
        minHitRadiusPx = minHitRadiusPx,
    )
}

internal fun studioWearPinColor(
    visibility: PinVisibility,
    colors: TvColorTokens,
): Color = when (visibility) {
    PinVisibility.HIDDEN -> Color.Transparent
    PinVisibility.COMPACT_DOT_AMBER -> colors.wearSoon
    PinVisibility.COMPACT_DOT_CRITICAL -> colors.wearOverdue
}

internal fun computeClampedPillOrigin(
    anchorXPx: Float,
    anchorYPx: Float,
    pillWidthPx: Int,
    pillHeightPx: Int,
    stageWidthPx: Int,
    stageHeightPx: Int,
    dotClearancePx: Int,
    edgePaddingPx: Int,
): ClampedPillOrigin {
    val safePad = edgePaddingPx.coerceAtLeast(0)
    val maxX = (stageWidthPx - pillWidthPx - safePad).coerceAtLeast(safePad)
    val maxY = (stageHeightPx - pillHeightPx - safePad).coerceAtLeast(safePad)

    val rawX = (anchorXPx - pillWidthPx * 0.5f).roundToInt()
    val clampedX = rawX.coerceIn(safePad, maxX)

    val preferredAboveY = (anchorYPx - dotClearancePx - pillHeightPx).roundToInt()
    val fallbackBelowY = (anchorYPx + dotClearancePx).roundToInt()
    val placedAbove = preferredAboveY >= safePad
    val chosenY = (if (placedAbove) preferredAboveY else fallbackBelowY).coerceIn(safePad, maxY)

    return ClampedPillOrigin(
        xPx = clampedX,
        yPx = chosenY,
        placedAboveDot = placedAbove,
    )
}

@Composable
fun StudioBike3DTurntableCanvas(
    bikeName: String,
    profile: BikeValhallaProfile,
    wearInputs: List<StudioBikeWearInput>,
    modifier: Modifier = Modifier,
    selectedAnchorKey: GarageBikeAnchorKey? = null,
    onSelectedAnchorChanged: ((GarageBikeAnchorKey?) -> Unit)? = null,
    onWearPinTapped: ((GarageBikeAnchorKey) -> Unit)? = null,
    reduceMotionOverride: Boolean? = null,
    assetLoaderOverride: StudioBikeTurntableAssetLoader? = null,
) {
    val theme = LocalTvTheme.current
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val reduceMotion = rememberAndroidReduceMotion(reduceMotionOverride)
    val coroutineScope = rememberCoroutineScope()

    val assetLoader = remember(context, assetLoaderOverride) {
        assetLoaderOverride ?: StudioBikeTurntableAssetLoader.getInstance(context)
    }

    // 220dp airy studio showroom stage (64*3 + 20 + 8 = 220dp, 100% DesignTokens).
    val slotHeight = theme.metrics.touchHudPrimary * 3 + theme.metrics.spacingXl + theme.metrics.spacingSm

    var manifest by remember(assetLoader) { mutableStateOf(assetLoader.currentManifestOrNull()) }
    val frameCount = manifest?.frameCount ?: GarageBikeTurntableMath.DEFAULT_FRAME_COUNT
    val heroFrame = manifest?.defaultHeroFrame ?: GarageBikeTurntableMath.DEFAULT_HERO_FRAME
    val heroAngleDeg = remember(heroFrame, frameCount) {
        GarageBikeTurntableMath.frameIndexToAngleDeg(heroFrame, frameCount)
    }

    var angleDeg by remember(heroAngleDeg) { mutableDoubleStateOf(heroAngleDeg) }
    var stageSize by remember { mutableStateOf(IntSize.Zero) }
    var internalSelectedAnchor by remember { mutableStateOf<GarageBikeAnchorKey?>(selectedAnchorKey) }
    val activeSelectedAnchor = if (onSelectedAnchorChanged != null) selectedAnchorKey else internalSelectedAnchor

    var activeMotionJob by remember { mutableStateOf<Job?>(null) }
    var frameRevision by remember { mutableIntStateOf(0) }
    val heldFrame = remember { HeldTurntableFrame() }
    var activeRenderedProfile by remember { mutableStateOf(profile) }
    val profileTransitionAnim = remember { Animatable(1f) }

    val latestWearInputs by rememberUpdatedState(wearInputs)
    val latestManifest by rememberUpdatedState(manifest)
    val latestProfile by rememberUpdatedState(profile)
    val latestSelectedAnchor by rememberUpdatedState(activeSelectedAnchor)
    val latestOnSelectedChanged by rememberUpdatedState(onSelectedAnchorChanged)
    val latestOnWearPinTapped by rememberUpdatedState(onWearPinTapped)

    fun updateSelection(next: GarageBikeAnchorKey?) {
        if (latestOnSelectedChanged != null) {
            latestOnSelectedChanged?.invoke(next)
        } else {
            internalSelectedAnchor = next
        }
    }

    fun animateAngleTo(targetUnwrappedDeg: Double) {
        activeMotionJob?.cancel()
        if (reduceMotion) {
            angleDeg = GarageBikeTurntableMath.normalizeAngleDeg(targetUnwrappedDeg)
            return
        }
        val startAngle = angleDeg
        activeMotionJob = coroutineScope.launch {
            val anim = Animatable(startAngle.toFloat())
            anim.animateTo(
                targetValue = targetUnwrappedDeg.toFloat(),
                animationSpec = TvMotion.profileMorph.toSpringSpec(),
            ) {
                angleDeg = GarageBikeTurntableMath.normalizeAngleDeg(value.toDouble())
            }
            angleDeg = GarageBikeTurntableMath.normalizeAngleDeg(targetUnwrappedDeg)
        }
    }

    LaunchedEffect(assetLoader) {
        val loaded = assetLoader.loadManifest()
        if (loaded != null) {
            manifest = loaded
        }
    }

    // Smoothly orient the bike toward the optimal inspection angle when a component is focused externally.
    LaunchedEffect(selectedAnchorKey, reduceMotion) {
        if (selectedAnchorKey != null) {
            val targetAngle = GarageBikeTurntableMath.nearestTargetAngleDeg(
                currentAngleDeg = angleDeg,
                targetAngleDeg = selectedAnchorKey.preferredViewingAngleDeg,
            )
            if (kotlin.math.abs(targetAngle - angleDeg) > 1.0) {
                animateAngleTo(targetAngle)
            }
        }
    }

    // Subtle micro-scale + fade when switching bike profiles while preserving the user's current angle.
    LaunchedEffect(profile, reduceMotion) {
        if (profile != activeRenderedProfile) {
            activeRenderedProfile = profile
            if (!reduceMotion) {
                profileTransitionAnim.snapTo(0.97f)
                profileTransitionAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = TvMotion.profileMorph.toSpringSpec(),
                )
            } else {
                profileTransitionAnim.snapTo(1f)
            }
        }
    }

    val currentFrameIndex = GarageBikeTurntableMath.angleToFrameIndex(angleDeg, frameCount)

    // Synchronous O(1) LruCache lookup + background decode and +-2 neighbor prefetch.
    val cachedNow = remember(profile, currentFrameIndex, frameCount, frameRevision) {
        assetLoader.getCachedFrame(profile, currentFrameIndex, frameCount)
    }
    val displayBitmap = cachedNow ?: heldFrame.bitmap.takeIf { heldFrame.profile == profile }

    SideEffect {
        if (cachedNow != null) {
            heldFrame.profile = profile
            heldFrame.bitmap = cachedNow
        } else if (heldFrame.profile != profile) {
            heldFrame.profile = profile
            heldFrame.bitmap = null
        }
    }

    LaunchedEffect(assetLoader, profile, currentFrameIndex, frameCount) {
        val loaded = assetLoader.loadFrame(profile, currentFrameIndex, frameCount)
        if (loaded != null) {
            heldFrame.profile = profile
            heldFrame.bitmap = loaded
            frameRevision += 1
        } else if (heldFrame.profile != profile) {
            heldFrame.profile = profile
            heldFrame.bitmap = null
            frameRevision += 1
        }
        assetLoader.prefetchWindow(
            profile = profile,
            centerFrameIndex = currentFrameIndex,
            frameCount = frameCount,
            radius = StudioBikeTurntableFrameLoader.DEFAULT_PREFETCH_RADIUS,
        )
    }

    // Ref-counted retention keeps LruCache warm across HorizontalPager page transitions and clears to 0 MiB when Garage exits.
    DisposableEffect(assetLoader) {
        assetLoader.retain()
        onDispose {
            activeMotionJob?.cancel()
            assetLoader.release()
        }
    }

    val contentRect = remember(stageSize, manifest) {
        computeTurntableContentRect(
            stageWidthPx = stageSize.width.toDouble(),
            stageHeightPx = stageSize.height.toDouble(),
            frameWidth = manifest?.width ?: 800,
            frameHeight = manifest?.height ?: 480,
        )
    }

    val visiblePins = remember(
        manifest,
        profile,
        currentFrameIndex,
        wearInputs,
        activeSelectedAnchor,
        contentRect,
    ) {
        resolveStudioWearPins(
            manifest = manifest,
            profile = profile,
            frameIndex = currentFrameIndex,
            wearInputs = wearInputs,
            selectedAnchorKey = activeSelectedAnchor,
            contentRect = contentRect,
        )
    }

    val expandedPin = remember(visiblePins) {
        visiblePins.firstOrNull { it.presentation.showExpandedPill }
    }

    val hasCriticalHalo = remember(visiblePins) {
        visiblePins.any { it.presentation.showSoftHalo }
    }

    val haloPulseProgress = if (hasCriticalHalo && !reduceMotion) {
        val infiniteTransition = rememberInfiniteTransition(label = "wearPinCriticalHalo")
        val animated by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2_200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "wearPinHaloPulse",
        )
        animated
    } else {
        0.5f
    }

    val minHitRadiusPx = with(density) { (theme.metrics.touchMin / 2f).toPx().toDouble() }
    val dotRadiusPx = with(density) { (theme.metrics.spacingSm / 2f).toPx() }
    val dotRingStrokePx = with(density) { theme.strongBorder.toPx() }
    val haloMinRadiusPx = with(density) { (theme.metrics.spacingSm + theme.strongBorder).toPx() }
    val haloMaxRadiusPx = with(density) { (theme.metrics.spacingLg).toPx() }
    val pillEdgePaddingPx = with(density) { theme.metrics.spacingSm.roundToPx() }
    val pillDotClearancePx = with(density) { (theme.metrics.spacingSm + theme.metrics.spacingXs).roundToPx() }

    val frameAlpha by animateFloatAsState(
        targetValue = if (displayBitmap != null) 1f else 0f,
        animationSpec = TvMotion.resolvedTimingSpec(TvMotion.reduceMotionCrossfade, reduceMotion),
        label = "turntableFrameReveal",
    )

    val sceneDescription = "Студийная 3D-модель велосипеда $bikeName. " +
        "Проведите горизонтально для вращения на 360 градусов, " +
        "дважды коснитесь для возврата в исходный ракурс."

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(slotHeight)
            .semantics { contentDescription = sceneDescription },
        shape = RoundedCornerShape(theme.metrics.radiusXl),
        color = theme.colors.surfaceCard,
        border = if (theme.isDarkAppearance) {
            BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
        } else {
            null
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { stageSize = it }
                .pointerInput(reduceMotion, frameCount, heroFrame) {
                    detectTapGestures(
                        onDoubleTap = {
                            TvHaptics.perform(view, TvHapticCue.LightImpact)
                            updateSelection(null)
                            val target = GarageBikeTurntableMath.nearestHeroSnapTarget(
                                currentAngleDeg = angleDeg,
                                heroFrame = heroFrame,
                                frameCount = frameCount,
                            )
                            animateAngleTo(target)
                        },
                        onTap = { tapOffset ->
                            val currentRect = computeTurntableContentRect(
                                stageWidthPx = size.width.toDouble(),
                                stageHeightPx = size.height.toDouble(),
                                frameWidth = latestManifest?.width ?: 800,
                                frameHeight = latestManifest?.height ?: 480,
                            )
                            val currentFrame = GarageBikeTurntableMath.angleToFrameIndex(angleDeg, frameCount)
                            val pins = resolveStudioWearPins(
                                manifest = latestManifest,
                                profile = latestProfile,
                                frameIndex = currentFrame,
                                wearInputs = latestWearInputs,
                                selectedAnchorKey = latestSelectedAnchor,
                                contentRect = currentRect,
                            )
                            val hit = hitTestStudioWearPins(
                                tapX = tapOffset.x.toDouble(),
                                tapY = tapOffset.y.toDouble(),
                                pins = pins,
                                minHitRadiusPx = minHitRadiusPx,
                            )
                            if (hit != null) {
                                TvHaptics.perform(view, TvHapticCue.Selection)
                                val next = if (hit == latestSelectedAnchor) null else hit
                                updateSelection(next)
                                if (next != null) {
                                    latestOnWearPinTapped?.invoke(next)
                                }
                            } else if (latestSelectedAnchor != null) {
                                updateSelection(null)
                            }
                        },
                    )
                }
                .pointerInput(reduceMotion) {
                    val velocityTracker = VelocityTracker()
                    detectHorizontalDragGestures(
                        onDragStart = {
                            activeMotionJob?.cancel()
                            velocityTracker.resetTracking()
                            if (latestSelectedAnchor != null) {
                                updateSelection(null)
                            }
                        },
                        onDragEnd = {
                            val vxPxPerSec = velocityTracker.calculateVelocity().x.toDouble()
                            val widthPx = size.width.toDouble().coerceAtLeast(1.0)
                            val initialAngularVelocity = if (reduceMotion) {
                                0.0
                            } else {
                                GarageBikeTurntableMath.computeInertiaVelocity(
                                    flingVelocityPxPerSec = vxPxPerSec,
                                    viewportWidthPx = widthPx,
                                )
                            }
                            if (initialAngularVelocity != 0.0) {
                                activeMotionJob?.cancel()
                                activeMotionJob = coroutineScope.launch {
                                    var velocity = initialAngularVelocity
                                    var lastFrameNanos = 0L
                                    while (isActive && velocity != 0.0) {
                                        withFrameNanos { frameNanos ->
                                            if (lastFrameNanos > 0L) {
                                                val dtSec = ((frameNanos - lastFrameNanos) / 1_000_000_000.0)
                                                    .coerceIn(0.0, 0.05)
                                                val (nextAngle, nextVel) = GarageBikeTurntableMath.stepInertia(
                                                    angleDeg = angleDeg,
                                                    angularVelocityDegPerSec = velocity,
                                                    dtSec = dtSec,
                                                )
                                                angleDeg = nextAngle
                                                velocity = nextVel
                                            }
                                            lastFrameNanos = frameNanos
                                        }
                                    }
                                }
                            }
                        },
                        onDragCancel = {
                            velocityTracker.resetTracking()
                        },
                    ) { change, dragAmount ->
                        change.consume()
                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        val widthPx = size.width.toDouble().coerceAtLeast(1.0)
                        angleDeg = GarageBikeTurntableMath.advanceAngleFromDrag(
                            currentAngleDeg = angleDeg,
                            dragDeltaPx = dragAmount.toDouble(),
                            viewportWidthPx = widthPx,
                        )
                    }
                },
        ) {
            val isDark = theme.isDarkAppearance
            val colors = theme.colors

            // Studio showroom backdrop + high-quality WebP Cycles frame + compact 3D wear dots
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val s = profileTransitionAnim.value
                        scaleX = s
                        scaleY = s
                    },
            ) {
                val w = size.width
                val h = size.height
                if (w <= 1f || h <= 1f) return@Canvas

                // Seamless Apple Product Studio x Canyon Showroom subtle radial studio light (zero box rectangle).
                if (isDark) {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                colors.inkPrimary.copy(alpha = 0.09f),
                                colors.accentPrimary.copy(alpha = 0.035f),
                                Color.Transparent,
                            ),
                            center = Offset(w * 0.50f, h * 0.46f),
                            radius = maxOf(w, h) * 0.56f,
                        ),
                    )
                    drawOval(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                colors.inkPrimary.copy(alpha = 0.06f),
                                Color.Transparent,
                            ),
                            center = Offset(w * 0.50f, h * 0.80f),
                            radius = w * 0.36f,
                        ),
                        topLeft = Offset(w * 0.14f, h * 0.72f),
                        size = Size(w * 0.72f, h * 0.18f),
                    )
                } else {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                colors.surfaceElevated.copy(alpha = 0.45f),
                                Color.Transparent,
                            ),
                            center = Offset(w * 0.50f, h * 0.34f),
                            radius = maxOf(w, h) * 0.55f,
                        ),
                    )
                }

                // Draw active Blender Cycles studio WebP frame into exact aspect-fit contentRect.
                val bmp = displayBitmap
                if (bmp != null && contentRect.width > 0.0 && contentRect.height > 0.0) {
                    drawImage(
                        image = bmp,
                        dstOffset = IntOffset(
                            x = contentRect.offsetX.roundToInt(),
                            y = contentRect.offsetY.roundToInt(),
                        ),
                        dstSize = IntSize(
                            width = contentRect.width.roundToInt().coerceAtLeast(1),
                            height = contentRect.height.roundToInt().coerceAtLeast(1),
                        ),
                        alpha = frameAlpha,
                        filterQuality = FilterQuality.High,
                    )
                }

                // Designer 10/10 Compact Wear Dots (ZERO green paint on healthy parts!).
                val ringColor = if (isDark) colors.surfaceElevated else colors.surfaceCard
                for (pin in visiblePins) {
                    val center = Offset(pin.projected.x.toFloat(), pin.projected.y.toFloat())
                    val dotColor = studioWearPinColor(pin.presentation.visibility, colors)

                    if (pin.presentation.showSoftHalo) {
                        val haloRadius = haloMinRadiusPx + (haloMaxRadiusPx - haloMinRadiusPx) * haloPulseProgress
                        val haloAlpha = 0.30f - 0.16f * haloPulseProgress
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    dotColor.copy(alpha = haloAlpha),
                                    dotColor.copy(alpha = 0f),
                                ),
                                center = center,
                                radius = haloRadius,
                            ),
                            radius = haloRadius,
                            center = center,
                        )
                    }

                    // Crisp hairline ring + compact 8dp dot.
                    drawCircle(
                        color = ringColor,
                        radius = dotRadiusPx + dotRingStrokePx * 0.75f,
                        center = center,
                    )
                    drawCircle(
                        color = dotColor,
                        radius = dotRadiusPx,
                        center = center,
                    )
                    if (pin.presentation.showExpandedPill) {
                        drawCircle(
                            color = dotColor.copy(alpha = 0.45f),
                            radius = dotRadiusPx + dotRingStrokePx * 1.4f,
                            center = center,
                            style = Stroke(width = dotRingStrokePx * 0.75f),
                        )
                    }
                }
            }

            // Single expanded compact surface pill clamped strictly inside stage bounds (0 clipped labels).
            if (expandedPin != null) {
                val pillColor = studioWearPinColor(expandedPin.presentation.visibility, colors)
                val pillBg = if (isDark) {
                    colors.surfaceElevated.copy(alpha = 0.94f)
                } else {
                    colors.surfaceCard.copy(alpha = 0.96f)
                }
                Layout(
                    modifier = Modifier.fillMaxSize(),
                    content = {
                        Surface(
                            shape = RoundedCornerShape(theme.metrics.radiusPill),
                            color = pillBg,
                            border = BorderStroke(theme.hairlineBorder, pillColor.copy(alpha = 0.45f)),
                            shadowElevation = if (isDark) 0.dp else theme.elevation.cardSubtle.elevation,
                        ) {
                            Row(
                                modifier = Modifier.padding(
                                    horizontal = theme.metrics.spacingMd,
                                    vertical = theme.metrics.spacingXs + theme.strongBorder,
                                ),
                                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs + theme.strongBorder),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(theme.metrics.spacingXs + theme.strongBorder)
                                        .clip(CircleShape)
                                        .background(pillColor),
                                )
                                Text(
                                    text = expandedPin.pillText,
                                    style = theme.typography.captionMetric.textStyle.copy(
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    color = colors.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    },
                ) { measurables, constraints ->
                    val loose = constraints.copy(minWidth = 0, minHeight = 0)
                    val placeable = measurables.first().measure(loose)
                    val origin = computeClampedPillOrigin(
                        anchorXPx = expandedPin.projected.x.toFloat(),
                        anchorYPx = expandedPin.projected.y.toFloat(),
                        pillWidthPx = placeable.width,
                        pillHeightPx = placeable.height,
                        stageWidthPx = constraints.maxWidth,
                        stageHeightPx = constraints.maxHeight,
                        dotClearancePx = pillDotClearancePx,
                        edgePaddingPx = pillEdgePaddingPx,
                    )
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.placeRelative(origin.xPx, origin.yPx)
                    }
                }
            }

            // Quiet top-right 360° step-rotate control (44dp accessible hit target, subtle visual icon).
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(theme.metrics.spacingXs)
                    .size(theme.metrics.touchMin)
                    .clip(CircleShape)
                    .clickable {
                        TvHaptics.perform(view, TvHapticCue.Selection)
                        updateSelection(null)
                        val target = GarageBikeTurntableMath.nearestTargetAngleDeg(
                            currentAngleDeg = angleDeg,
                            targetAngleDeg = angleDeg + 90.0,
                        )
                        animateAngleTo(target)
                    }
                    .semantics {
                        role = Role.Button
                        contentDescription = "Повернуть велосипед на 90 градусов"
                    },
                contentAlignment = Alignment.Center,
            ) {
                TvIconView(
                    icon = TvIcon.Rotate3d,
                    size = theme.metrics.spacingXl,
                    tint = colors.inkTertiary,
                    modifier = Modifier.alpha(0.68f),
                )
            }
        }
    }
}
