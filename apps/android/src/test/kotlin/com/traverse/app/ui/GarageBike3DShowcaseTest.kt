package com.traverse.app.ui

import com.traverse.app.ui.components.StudioBikeAssetSource
import com.traverse.app.ui.components.StudioBikeFrameDecoder
import com.traverse.app.ui.components.StudioBikeTurntableFrameLoader
import com.traverse.app.ui.components.StudioBikeWearInput
import com.traverse.app.ui.components.bikeWearColorByRemainingResource
import com.traverse.app.ui.components.bikeWearStatusBadgeByRemainingRu
import com.traverse.app.ui.components.bikeWearTintByRemainingResource
import com.traverse.app.ui.components.buildStudioBikeWearInputs
import com.traverse.app.ui.components.computeClampedPillOrigin
import com.traverse.app.ui.components.computeTurntableContentRect
import com.traverse.app.ui.components.hitTestStudioWearPins
import com.traverse.app.ui.components.resolveStudioWearPins
import com.traverse.app.ui.components.studioWearPinColor
import com.traverse.app.ui.components.toAnchorKey
import com.traverse.app.ui.components.toWearComponent
import com.traverse.app.ui.model.GarageMaintenanceComponentItem
import com.traverse.app.ui.model.GarageWearComponent
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvVisualPreset
import com.traverse.domain.garage.GarageBikeAnchorKey
import com.traverse.domain.garage.GarageBikeManifest
import com.traverse.domain.garage.GarageBikeProfileKey
import com.traverse.domain.garage.GarageBikeTurntableMath
import com.traverse.domain.garage.GarageWearHighlightPolicy
import com.traverse.domain.garage.MaintenanceComponentPreset
import com.traverse.domain.garage.PinVisibility
import com.traverse.domain.model.UuidV7
import com.traverse.domain.quest.BikeValhallaProfile
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest

class GarageBike3DShowcaseTest {

    private fun resolveStudioBikesAssetRoot(): File {
        val cwd = File(".").canonicalFile
        val candidates = listOf(
            File(cwd, "assets/garage-bikes"),
            File(cwd, "../../assets/garage-bikes").canonicalFile,
        )
        return candidates.firstOrNull { it.isDirectory && File(it, "manifest.json").isFile }
            ?: error("Unable to locate repo assets/garage-bikes from ${cwd.absolutePath}")
    }

    private fun fileBackedAssetSource(root: File): StudioBikeAssetSource = object : StudioBikeAssetSource {
        override fun openAsset(assetPath: String): InputStream? {
            val prefix = "${StudioBikeTurntableFrameLoader.ASSET_ROOT_DIR}/"
            if (!assetPath.startsWith(prefix)) return null
            val rel = assetPath.removePrefix(prefix)
            val file = File(root, rel)
            return if (file.isFile) FileInputStream(file) else null
        }
    }

    @Test
    fun allFourBikeProfilesAndAll192WebpFramesLoadFromCanonicalManifest() = runTest {
        val assetRoot = resolveStudioBikesAssetRoot()
        val loader = StudioBikeTurntableFrameLoader(
            assetSource = fileBackedAssetSource(assetRoot),
            frameDecoder = StudioBikeFrameDecoder { stream -> stream.readBytes() },
            ioDispatcher = Dispatchers.Unconfined,
        )

        val manifest = assertNotNull(loader.loadManifest(), "manifest.json must parse cleanly")
        assertEquals(GarageBikeManifest.SUPPORTED_VERSION, manifest.version)
        assertEquals(48, manifest.frameCount)
        assertEquals(800, manifest.width)
        assertEquals(480, manifest.height)
        assertEquals(44, manifest.defaultHeroFrame)

        // All 4 Valhalla profiles map cleanly to gravel/road/city/mtb and all 192 WebP files have RIFF+WEBP headers.
        val expectedMapping = mapOf(
            BikeValhallaProfile.LIGHT_GRAVEL to "gravel",
            BikeValhallaProfile.ROAD to "road",
            BikeValhallaProfile.CITY to "city",
            BikeValhallaProfile.MTB to "mtb",
        )
        var verifiedWebpCount = 0
        for ((valhallaProfile, manifestKey) in expectedMapping) {
            assertEquals(manifestKey, GarageBikeProfileKey.fromValhallaProfile(valhallaProfile).manifestKey)
            assertNotNull(manifest.profile(valhallaProfile))
            for (frameIdx in 0 until manifest.frameCount) {
                val path = StudioBikeTurntableFrameLoader.frameAssetPath(valhallaProfile, frameIdx, manifest.frameCount)
                assertEquals("garage-bikes/$manifestKey/frame_${frameIdx.toString().padStart(2, '0')}.webp", path)
                val bytes = assertNotNull(loader.loadFrame(valhallaProfile, frameIdx, manifest.frameCount))
                assertTrue(bytes.size >= 12, "WebP frame $path must be non-empty")
                assertEquals("RIFF", bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII))
                assertEquals("WEBP", bytes.copyOfRange(8, 12).toString(Charsets.US_ASCII))
                verifiedWebpCount += 1
            }
        }
        assertEquals(192, verifiedWebpCount)
        assertTrue(loader.cachedFrameCount() <= StudioBikeTurntableFrameLoader.DEFAULT_FRAME_CACHE_CAPACITY)
    }

    @Test
    fun slidingLruCache12BoundsRamDuring48FrameSpinAndPrefetchesAcrossWrapBoundary() = runTest {
        val assetRoot = resolveStudioBikesAssetRoot()
        val decodeCount = AtomicInteger(0)
        val loader = StudioBikeTurntableFrameLoader(
            assetSource = fileBackedAssetSource(assetRoot),
            frameDecoder = StudioBikeFrameDecoder { stream ->
                decodeCount.incrementAndGet()
                stream.readBytes().size
            },
            cacheCapacity = StudioBikeTurntableFrameLoader.DEFAULT_FRAME_CACHE_CAPACITY,
            ioDispatcher = Dispatchers.Unconfined,
        )
        assertEquals(12, loader.cacheCapacity)

        // Verify +-2 wraparound prefetch indices around 0 and 47 boundaries.
        assertEquals(listOf(0, 1, 47, 2, 46), StudioBikeTurntableFrameLoader.buildPrefetchIndices(0, 48, 2))
        assertEquals(listOf(47, 0, 46, 1, 45), StudioBikeTurntableFrameLoader.buildPrefetchIndices(47, 48, 2))
        assertEquals(listOf(44, 45, 43, 46, 42), StudioBikeTurntableFrameLoader.buildPrefetchIndices(44, 48, 2))

        // Prefetch hero frame 44 +-2 populates exactly 5 frames.
        loader.prefetchWindow(BikeValhallaProfile.LIGHT_GRAVEL, centerFrameIndex = 44, frameCount = 48, radius = 2)
        assertEquals(5, loader.cachedFrameCount())
        val decodesAfterHeroPrefetch = decodeCount.get()
        assertEquals(5, decodesAfterHeroPrefetch)

        // Re-reading cached hero + neighbors hits LRU with zero extra decodes.
        for (idx in listOf(42, 43, 44, 45, 46)) {
            assertNotNull(loader.getCachedFrame(BikeValhallaProfile.LIGHT_GRAVEL, idx, 48))
            assertNotNull(loader.loadFrame(BikeValhallaProfile.LIGHT_GRAVEL, idx, 48))
        }
        assertEquals(decodesAfterHeroPrefetch, decodeCount.get())

        // Spinning through all 48 frames + wraparound indices NEVER exceeds LruCache(12).
        for (idx in -3..50) {
            assertNotNull(loader.loadFrame(BikeValhallaProfile.ROAD, idx, 48))
            assertTrue(
                loader.cachedFrameCount() <= 12,
                "LRU cache must stay strictly <= 12 frames at idx=$idx, got ${loader.cachedFrameCount()}",
            )
        }
        assertEquals(12, loader.cachedFrameCount())

        // Disposing Garage clears all cached bitmaps back to 0.
        loader.clearFrames()
        assertEquals(0, loader.cachedFrameCount())
    }

    @Test
    fun refCountedRetainReleasePreservesCacheAcrossPagerSwitchesAndClearsAtZero() = runTest {
        val assetRoot = resolveStudioBikesAssetRoot()
        val loader = StudioBikeTurntableFrameLoader(
            assetSource = fileBackedAssetSource(assetRoot),
            frameDecoder = StudioBikeFrameDecoder { stream -> stream.readBytes().size },
            cacheCapacity = StudioBikeTurntableFrameLoader.DEFAULT_FRAME_CACHE_CAPACITY,
            ioDispatcher = Dispatchers.Unconfined,
        )

        assertEquals(0, loader.activeConsumerCount())
        assertEquals(1, loader.retain())
        assertEquals(2, loader.retain())
        assertNotNull(loader.loadFrame(BikeValhallaProfile.LIGHT_GRAVEL, 44, 48))
        assertTrue(loader.cachedFrameCount() > 0)

        // First consumer disposes (e.g. previous HorizontalPager page): cache MUST stay warm for active bike.
        assertEquals(1, loader.release())
        assertTrue(loader.cachedFrameCount() > 0, "Cache must remain populated while another consumer holds a reference")

        // Last consumer disposes (leaving Garage): cache clears back to 0 MiB.
        assertEquals(0, loader.release())
        assertEquals(0, loader.cachedFrameCount())

        // Extra release calls clamp safely at 0 and never go negative.
        assertEquals(0, loader.release())
        assertEquals(0, loader.activeConsumerCount())
    }

    @Test
    fun missingOrCorruptManifestFailsGracefullyWithoutCrashing() = runTest {
        val missingSource = object : StudioBikeAssetSource {
            override fun openAsset(assetPath: String): InputStream? = null
        }
        val missingLoader = StudioBikeTurntableFrameLoader(
            assetSource = missingSource,
            frameDecoder = StudioBikeFrameDecoder { ByteArray(0) },
            ioDispatcher = Dispatchers.Unconfined,
        )
        assertNull(missingLoader.loadManifest())
        assertNull(missingLoader.loadFrame(BikeValhallaProfile.LIGHT_GRAVEL, 44, 48))

        val corruptSource = object : StudioBikeAssetSource {
            override fun openAsset(assetPath: String): InputStream? =
                if (assetPath == StudioBikeTurntableFrameLoader.MANIFEST_ASSET_PATH) {
                    ByteArrayInputStream("{broken json".toByteArray(Charsets.UTF_8))
                } else {
                    null
                }
        }
        val corruptLoader = StudioBikeTurntableFrameLoader(
            assetSource = corruptSource,
            frameDecoder = StudioBikeFrameDecoder { ByteArray(0) },
            ioDispatcher = Dispatchers.Unconfined,
        )
        assertNull(corruptLoader.loadManifest())
    }

    @Test
    fun compactWearPinPolicyHidesHealthyPartsAndProjectsAndOccludesByAngle() = runTest {
        val assetRoot = resolveStudioBikesAssetRoot()
        val loader = StudioBikeTurntableFrameLoader(
            assetSource = fileBackedAssetSource(assetRoot),
            frameDecoder = StudioBikeFrameDecoder { ByteArray(0) },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val manifest = assertNotNull(loader.loadManifest())
        val contentRect = computeTurntableContentRect(stageWidthPx = 900.0, stageHeightPx = 550.0, frameWidth = 800, frameHeight = 480)
        assertTrue(contentRect.width > 0.0 && contentRect.height > 0.0)

        // 1. Healthy (>40% remaining, wear < 0.60): ZERO visible pins, ZERO green paint on bike!
        val healthyInputs = listOf(
            StudioBikeWearInput(GarageBikeAnchorKey.CHAIN, "Цепь", wearRatio = 0.0, remainingPercent = 100),
            StudioBikeWearInput(GarageBikeAnchorKey.BRAKE_PADS, "Колодки", wearRatio = 0.46, remainingPercent = 54),
            StudioBikeWearInput(GarageBikeAnchorKey.TIRES, "Покрышки", wearRatio = 0.59, remainingPercent = 41),
        )
        val healthyPins = resolveStudioWearPins(
            manifest = manifest,
            profile = BikeValhallaProfile.LIGHT_GRAVEL,
            frameIndex = manifest.defaultHeroFrame,
            wearInputs = healthyInputs,
            selectedAnchorKey = GarageBikeAnchorKey.CHAIN,
            contentRect = contentRect,
        )
        assertTrue(healthyPins.isEmpty(), "Healthy parts (>40% remaining) must produce 0 wear dots on clean 3D bike")

        // 2. Hero frame 44 (drive-side 3/4): overdue chain (0%) is visible with critical halo, due-soon brakePads (28%) is occluded!
        val mixedInputs = listOf(
            StudioBikeWearInput(GarageBikeAnchorKey.CHAIN, "Цепь", wearRatio = 1.08, remainingPercent = 0),
            StudioBikeWearInput(GarageBikeAnchorKey.BRAKE_PADS, "Колодки", wearRatio = 0.72, remainingPercent = 28),
            StudioBikeWearInput(GarageBikeAnchorKey.TIRES, "Покрышки", wearRatio = 0.22, remainingPercent = 78),
        )
        val heroPins = resolveStudioWearPins(
            manifest = manifest,
            profile = BikeValhallaProfile.LIGHT_GRAVEL,
            frameIndex = 44,
            wearInputs = mixedInputs,
            selectedAnchorKey = GarageBikeAnchorKey.CHAIN,
            contentRect = contentRect,
        )
        assertEquals(1, heroPins.size, "Only non-occluded worn chain pin should appear on drive-side hero frame 44")
        val chainPin = heroPins.single()
        assertEquals(GarageBikeAnchorKey.CHAIN, chainPin.anchorKey)
        assertEquals(PinVisibility.COMPACT_DOT_CRITICAL, chainPin.presentation.visibility)
        assertTrue(chainPin.presentation.showSoftHalo)
        assertTrue(chainPin.presentation.showExpandedPill)
        assertTrue(chainPin.presentation.isOverdue)
        assertEquals("Цепь · 0%", chainPin.pillText)

        // Tap within 44dp hit target hits chain pin; tapping far away returns null.
        assertEquals(
            GarageBikeAnchorKey.CHAIN,
            hitTestStudioWearPins(
                tapX = chainPin.projected.x + 12.0,
                tapY = chainPin.projected.y - 8.0,
                pins = heroPins,
                minHitRadiusPx = 44.0,
            ),
        )
        assertNull(hitTestStudioWearPins(tapX = 8.0, tapY = 8.0, pins = heroPins, minHitRadiusPx = 22.0))

        // 3. Opposite non-drive side (frame 20, ~150 deg): brakePads IS visible (amber dot, no halo), chain IS occluded!
        val nonDrivePins = resolveStudioWearPins(
            manifest = manifest,
            profile = BikeValhallaProfile.ROAD,
            frameIndex = 20,
            wearInputs = mixedInputs,
            selectedAnchorKey = GarageBikeAnchorKey.BRAKE_PADS,
            contentRect = contentRect,
        )
        assertEquals(1, nonDrivePins.size, "Only non-occluded worn brakePads pin should appear on non-drive frame 20")
        val padsPin = nonDrivePins.single()
        assertEquals(GarageBikeAnchorKey.BRAKE_PADS, padsPin.anchorKey)
        assertEquals(PinVisibility.COMPACT_DOT_AMBER, padsPin.presentation.visibility)
        assertFalse(padsPin.presentation.showSoftHalo)
        assertTrue(padsPin.presentation.showExpandedPill)
        assertFalse(padsPin.presentation.isOverdue)
        assertEquals("Колодки · 28%", padsPin.pillText)
    }

    @Test
    fun unifiedWearThresholds060And085MapCleanlyAcrossAllThreeThemes() {
        for (preset in TvVisualPreset.entries) {
            val colors = TvTheme.resolve(preset).colors
            assertEquals(colors.wearOk, bikeWearColorByRemainingResource(0.0f, colors))
            assertEquals(colors.wearOk, bikeWearColorByRemainingResource(0.59f, colors))
            assertEquals(colors.wearSoon, bikeWearColorByRemainingResource(0.60f, colors))
            assertEquals(colors.wearSoon, bikeWearColorByRemainingResource(0.84f, colors))
            assertEquals(colors.wearOverdue, bikeWearColorByRemainingResource(0.85f, colors))
            assertEquals(colors.wearOverdue, bikeWearColorByRemainingResource(1.10f, colors))

            assertEquals(colors.wearOkTint, bikeWearTintByRemainingResource(0.30f, colors))
            assertEquals(colors.wearSoonTint, bikeWearTintByRemainingResource(0.70f, colors))
            assertEquals(colors.wearOverdueTint, bikeWearTintByRemainingResource(0.90f, colors))

            assertEquals(colors.wearSoon, studioWearPinColor(PinVisibility.COMPACT_DOT_AMBER, colors))
            assertEquals(colors.wearOverdue, studioWearPinColor(PinVisibility.COMPACT_DOT_CRITICAL, colors))
        }

        assertEquals("41%", bikeWearStatusBadgeByRemainingRu(0.59f))
        assertEquals("Скоро ТО", bikeWearStatusBadgeByRemainingRu(0.60f))
        assertEquals("Пора на ТО", bikeWearStatusBadgeByRemainingRu(0.85f))

        // Bidirectional mapping covers all 5 projected 3D anchors.
        for (anchor in GarageBikeAnchorKey.entries) {
            assertEquals(anchor, anchor.toWearComponent().toAnchorKey())
        }
        val components = listOf(
            GarageMaintenanceComponentItem(
                scheduleId = UuidV7("01900000-0000-7000-8000-000000000001"),
                title = "Цепь",
                preset = MaintenanceComponentPreset.CHAIN,
                actionLabel = "Смазал",
                remainingPercent = 0,
                wearFraction = 1.0f,
                isOverdue = true,
                subtitleRu = "Пробег превышен на 40 км",
                highlightTarget = GarageWearComponent.CHAIN,
            ),
            GarageMaintenanceComponentItem(
                scheduleId = UuidV7("01900000-0000-7000-8000-000000000002"),
                title = "Колодки",
                preset = MaintenanceComponentPreset.BRAKE_PADS,
                actionLabel = "Заменил",
                remainingPercent = 54,
                wearFraction = 0.46f,
                isOverdue = false,
                subtitleRu = "Осталось 810 км",
                highlightTarget = GarageWearComponent.PADS,
            ),
        )
        val built = buildStudioBikeWearInputs(components, fallbackChainWearFraction = 0f, fallbackPadsWearFraction = 0f)
        assertEquals(2, built.size)
        assertTrue(GarageWearHighlightPolicy.evaluatePin(built.first().wearRatio).isOverdue)
        assertEquals(PinVisibility.HIDDEN, GarageWearHighlightPolicy.pinVisibility(built.last().wearRatio))
    }

    @Test
    fun expandedPillClampsSafelyInsideStageBoundsAtAllFourCorners() {
        val stageW = 900
        val stageH = 550
        val pillW = 220
        val pillH = 68
        val clearance = 24
        val pad = 16

        val corners = listOf(
            0f to 0f,
            stageW.toFloat() to 0f,
            0f to stageH.toFloat(),
            stageW.toFloat() to stageH.toFloat(),
            450f to 275f,
        )
        for ((ax, ay) in corners) {
            val origin = computeClampedPillOrigin(
                anchorXPx = ax,
                anchorYPx = ay,
                pillWidthPx = pillW,
                pillHeightPx = pillH,
                stageWidthPx = stageW,
                stageHeightPx = stageH,
                dotClearancePx = clearance,
                edgePaddingPx = pad,
            )
            assertTrue(origin.xPx >= pad, "xPx=${origin.xPx} clipped left for anchor ($ax,$ay)")
            assertTrue(origin.xPx + pillW <= stageW - pad, "xPx+w clipped right for anchor ($ax,$ay)")
            assertTrue(origin.yPx >= pad, "yPx=${origin.yPx} clipped top for anchor ($ax,$ay)")
            assertTrue(origin.yPx + pillH <= stageH - pad, "yPx+h clipped bottom for anchor ($ax,$ay)")
        }

        // Top anchor flips cleanly below the dot instead of clipping off the top edge.
        val topAnchor = computeClampedPillOrigin(
            anchorXPx = 450f,
            anchorYPx = 20f,
            pillWidthPx = pillW,
            pillHeightPx = pillH,
            stageWidthPx = stageW,
            stageHeightPx = stageH,
            dotClearancePx = clearance,
            edgePaddingPx = pad,
        )
        assertFalse(topAnchor.placedAboveDot)
        assertTrue(topAnchor.yPx >= pad)
    }

    @Test
    fun turntableDragInertiaAndHeroDoubleTapResetFollowKmpMath() {
        val heroAngle = GarageBikeTurntableMath.frameIndexToAngleDeg(44, 48)
        assertEquals(330.0, heroAngle, 1e-6)

        // Dragging full width advances by DEFAULT_SENSITIVITY_DEG_PER_WIDTH (240 deg) and wraps cleanly.
        val afterDrag = GarageBikeTurntableMath.advanceAngleFromDrag(heroAngle, dragDeltaPx = 400.0, viewportWidthPx = 400.0)
        assertEquals(210.0, afterDrag, 1e-6)
        assertEquals(28, GarageBikeTurntableMath.angleToFrameIndex(afterDrag, 48))

        // Shortest-arc hero snap from 15 deg crosses 0 deg to -30 deg (330 deg), NOT +315 deg.
        val snapTarget = GarageBikeTurntableMath.nearestHeroSnapTarget(currentAngleDeg = 15.0, heroFrame = 44, frameCount = 48)
        assertTrue(abs(snapTarget - (-30.0)) < 1e-6, "Expected -30 deg shortest arc, got $snapTarget")

        // Inertia decays smoothly to rest (0.0 deg/s).
        var angle = 330.0
        var velocity = GarageBikeTurntableMath.computeInertiaVelocity(flingVelocityPxPerSec = 1800.0, viewportWidthPx = 400.0)
        assertTrue(velocity > 0.0)
        repeat(180) {
            val (nextA, nextV) = GarageBikeTurntableMath.stepInertia(angle, velocity, dtSec = 1.0 / 60.0)
            angle = nextA
            velocity = nextV
        }
        assertEquals(0.0, velocity, 1e-6)
        assertTrue(angle in 0.0..<360.0)
    }
}
