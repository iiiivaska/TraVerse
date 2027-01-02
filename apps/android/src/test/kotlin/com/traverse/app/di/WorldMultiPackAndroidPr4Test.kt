package com.traverse.app.di

import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.adapters.nativebridge.NativeWorldPackEntry
import com.traverse.adapters.nativebridge.NativeWorldSetPacksResult
import com.traverse.adapters.nativebridge.NativeWorldTileResult
import com.traverse.adapters.nativebridge.NativeWorldTileRouterBridge
import com.traverse.adapters.nativebridge.TvWorldTileStatus
import com.traverse.app.BuildConfig
import com.traverse.app.ui.components.Cartography35Assets
import com.traverse.app.ui.components.offlineWorldStyle
import com.traverse.app.ui.flows.deduplicateGazetteerResults
import com.traverse.app.ui.generateAndroidSmartLoop
import com.traverse.app.ui.loadRegionPacks
import com.traverse.app.ui.model.InlineRegionDownloadOfferPolicy
import com.traverse.app.ui.model.ManualRoutePackChangePolicy
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.designsystem.generated.TvTheme
import com.traverse.domain.dedup.DeduplicationDecision
import com.traverse.domain.dedup.MultiSourceDeduplicator
import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.model.Bike
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.Route
import com.traverse.domain.model.Territory
import com.traverse.domain.model.UuidV7
import com.traverse.domain.navigation.CameraTrackingSnapshot
import com.traverse.domain.navigation.HeadingSource
import com.traverse.domain.navigation.MapCameraTrackingMode
import com.traverse.domain.navigation.OfflineCoverageAssessment
import com.traverse.domain.navigation.OfflineCoverageStatus
import com.traverse.domain.packs.CameraRegionContext
import com.traverse.domain.packs.RegionGroup
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.ports.QuotaTransactions
import com.traverse.domain.ports.StoragePort
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import com.traverse.domain.quest.RegionBBox
import com.traverse.domain.search.GazetteerEntry
import com.traverse.domain.search.GazetteerKind
import com.traverse.domain.search.GazetteerSearchResult
import com.traverse.domain.search.MultiPackGazetteerMerger
import com.traverse.domain.search.PackGazetteerSource
import com.traverse.presentation.atlas.AtlasMapIntent
import com.traverse.presentation.atlas.AtlasMapUiState
import com.traverse.presentation.atlas.AtlasMapViewModel
import com.traverse.presentation.packs.RegionPackCatalogDescriptor
import com.traverse.presentation.packs.RegionPackDisplayNames
import com.traverse.presentation.packs.RegionPackDownloadOutcome
import com.traverse.presentation.packs.RegionPackManagerEffect
import com.traverse.presentation.packs.RegionPackManagerIntent
import com.traverse.presentation.packs.RegionPackManagerViewModel
import com.traverse.presentation.packs.RegionPackTransferPort
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPOutputStream
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.sinh
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WorldMultiPackAndroidPr4Test {

    @Test
    fun pathCanonicalizerEnforcesStrictRegionPacksRootAndRejectsTraversalAndSymlinks() {
        val tempRoot = Files.createTempDirectory("tv-world-canon").toFile()
        val outsideDir = Files.createTempDirectory("tv-outside-secret").toFile()
        try {
            val regionPacksRoot = File(tempRoot, "region_packs").apply { mkdirs() }
            val validPackDir = File(regionPacksRoot, "ru-mow-moscow").apply { mkdirs() }
            val validPmtiles = File(validPackDir, "basemap.pmtiles").apply {
                writeBytes(byteArrayOf(0x50, 0x4D, 0x54, 0x69, 0x6C, 0x65, 0x73))
            }
            val validRouting = File(validPackDir, "routing.tar").apply {
                writeBytes(ByteArray(512) { 1 })
            }

            assertEquals(
                validPmtiles.canonicalFile,
                WorldPackPathCanonicalizer.canonicalizeBasemapPmtiles(regionPacksRoot, "ru-mow-moscow"),
            )
            assertEquals(
                validRouting.canonicalFile,
                WorldPackPathCanonicalizer.canonicalizeRoutingTar(regionPacksRoot, "ru-mow-moscow"),
            )

            // Reject traversal, invalid pack IDs, and empty 0-byte files
            assertNull(WorldPackPathCanonicalizer.canonicalizeBasemapPmtiles(regionPacksRoot, "../escape"))
            assertNull(WorldPackPathCanonicalizer.canonicalizeBasemapPmtiles(regionPacksRoot, "ru-mow-moscow/../escape"))
            assertNull(WorldPackPathCanonicalizer.canonicalizeBasemapPmtiles(regionPacksRoot, "UPPER_CASE"))
            assertNull(WorldPackPathCanonicalizer.canonicalizeBasemapPmtiles(regionPacksRoot, ".hidden-pack"))

            val emptyPackDir = File(regionPacksRoot, "ru-lip-oblast").apply { mkdirs() }
            File(emptyPackDir, "basemap.pmtiles").writeBytes(ByteArray(0))
            assertNull(WorldPackPathCanonicalizer.canonicalizeBasemapPmtiles(regionPacksRoot, "ru-lip-oblast"))

            // Reject symlinked file and symlinked pack directory escaping regionPacksRoot
            val secretOutsideFile = File(outsideDir, "secret.pmtiles").apply {
                writeBytes(byteArrayOf(1, 2, 3, 4, 5))
            }
            val symlinkFilePackDir = File(regionPacksRoot, "ru-vor-oblast").apply { mkdirs() }
            val symlinkArtifact = File(symlinkFilePackDir, "basemap.pmtiles")
            val createdFileLink = runCatching {
                Files.createSymbolicLink(symlinkArtifact.toPath(), secretOutsideFile.toPath())
                true
            }.getOrDefault(false)
            if (createdFileLink) {
                assertNull(
                    WorldPackPathCanonicalizer.canonicalizeBasemapPmtiles(regionPacksRoot, "ru-vor-oblast"),
                    "Symlinked basemap.pmtiles escaping regionPacksRoot MUST be rejected",
                )
            }

            val outsidePackDir = File(outsideDir, "escaped-dir").apply { mkdirs() }
            File(outsidePackDir, "basemap.pmtiles").writeBytes(byteArrayOf(9, 8, 7))
            val symlinkDir = File(regionPacksRoot, "ru-tul-oblast")
            val createdDirLink = runCatching {
                Files.createSymbolicLink(symlinkDir.toPath(), outsidePackDir.toPath())
                true
            }.getOrDefault(false)
            if (createdDirLink) {
                assertNull(
                    WorldPackPathCanonicalizer.canonicalizeBasemapPmtiles(regionPacksRoot, "ru-tul-oblast"),
                    "Symlinked pack directory escaping regionPacksRoot MUST be rejected",
                )
            }
        } finally {
            tempRoot.deleteRecursively()
            outsideDir.deleteRecursively()
        }
    }

    @Test
    fun worldTileCallFactoryServesOfflineTilesGunzipsSinglePackAndBlocksAllExternalTraffic() {
        val rawMvtPayload = byteArrayOf(0x1A, 0x0C, 0x0A, 0x08, 0x62, 0x75, 0x69, 0x6C, 0x64, 0x69, 0x6E, 0x67, 0x78, 0x02)
        val gzippedMvtPayload = ByteArrayOutputStream().use { bos ->
            GZIPOutputStream(bos).use { gz -> gz.write(rawMvtPayload) }
            bos.toByteArray()
        }
        val mergedMvtPayload = byteArrayOf(0x1A, 0x07, 0x0A, 0x05, 0x77, 0x61, 0x74, 0x65, 0x72)

        val factory = TraVerseWorldTileCallFactory(
            tileProvider = { z, x, y ->
                when {
                    z == 10 && x == 618 && y == 320 -> NativeWorldTileResult(
                        status = TvWorldTileStatus.OK,
                        bytes = gzippedMvtPayload,
                        generation = 3L,
                        isGzipped = true,
                        wasMerged = false,
                        sourcePackCount = 1,
                    )
                    z == 10 && x == 619 && y == 320 -> NativeWorldTileResult(
                        status = TvWorldTileStatus.OK,
                        bytes = mergedMvtPayload,
                        generation = 3L,
                        isGzipped = false,
                        wasMerged = true,
                        sourcePackCount = 2,
                    )
                    z == 10 && x == 620 && y == 320 -> NativeWorldTileResult(
                        status = TvWorldTileStatus.OK,
                        bytes = byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0x00, 0xFF.toByte()),
                        generation = 3L,
                        isGzipped = true,
                    )
                    else -> NativeWorldTileResult(
                        status = TvWorldTileStatus.NOT_FOUND,
                        generation = 3L,
                    )
                }
            },
        )

        // 1. Single-pack gzipped tile via async enqueue (exact path used by MapLibre HttpRequestImpl in Airplane Mode)
        val asyncRespRef = AtomicReference<Response?>(null)
        val asyncErrRef = AtomicReference<IOException?>(null)
        val latch = CountDownLatch(1)
        val interiorReq = Request.Builder()
            .url("https://world.traverse.local/v3/tiles/10/618/320.pbf")
            .get()
            .build()
        factory.newCall(interiorReq).enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    asyncErrRef.set(e)
                    latch.countDown()
                }

                override fun onResponse(call: Call, response: Response) {
                    asyncRespRef.set(response)
                    latch.countDown()
                }
            },
        )
        assertTrue(latch.await(3, TimeUnit.SECONDS))
        assertNull(asyncErrRef.get())
        asyncRespRef.get()!!.use { resp ->
            assertEquals(200, resp.code)
            assertEquals("application/x-protobuf", resp.header("Content-Type"))
            assertEquals("no-store, max-age=0", resp.header("Cache-Control"))
            val body = assertNotNull(resp.body)
            assertContentEquals(rawMvtPayload, body.bytes())
        }

        // 2. Merged border tile passes raw uncompressed MVT bytes untouched
        val borderReq = Request.Builder()
            .url("https://world.traverse.local/v3/tiles/10/619/320.pbf")
            .get()
            .build()
        factory.newCall(borderReq).execute().use { resp ->
            assertEquals(200, resp.code)
            assertContentEquals(mergedMvtPayload, assertNotNull(resp.body).bytes())
        }

        // 3. Outside installed packs -> HTTP 204 with NON-NULL empty ResponseBody (MapLibre OkHttpCallback invariant!)
        val missReq = Request.Builder()
            .url("https://world.traverse.local/v3/tiles/10/100/100.pbf")
            .get()
            .build()
        factory.newCall(missReq).execute().use { resp ->
            assertEquals(204, resp.code)
            val body = assertNotNull(resp.body, "ResponseBody must NEVER be null even on HTTP 204")
            assertEquals(0, body.bytes().size)
        }

        // 4. Corrupt gzip slice fails gracefully to HTTP 204 non-null empty body
        val corruptReq = Request.Builder()
            .url("https://world.traverse.local/v3/tiles/10/620/320.pbf")
            .get()
            .build()
        factory.newCall(corruptReq).execute().use { resp ->
            assertEquals(204, resp.code)
            assertEquals(0, assertNotNull(resp.body).bytes().size)
        }

        // 5. Strict fail-closed HTTP 403 on ALL external URLs, insecure http://, custom ports, and non-GET methods
        val forbiddenRequests = listOf(
            Request.Builder().url("https://demotiles.maplibre.org/tiles/10/618/320.pbf").get().build(),
            Request.Builder().url("https://api.mapbox.com/v4/mapbox.streets/10/618/320.vector.pbf").get().build(),
            Request.Builder().url("http://world.traverse.local/v3/tiles/10/618/320.pbf").get().build(),
            Request.Builder().url("https://world.traverse.local:8443/v3/tiles/10/618/320.pbf").get().build(),
            Request.Builder()
                .url("https://world.traverse.local/v3/tiles/10/618/320.pbf")
                .method("POST", ByteArray(0).toRequestBody(null))
                .build(),
        )
        for (forbidden in forbiddenRequests) {
            factory.newCall(forbidden).execute().use { resp ->
                assertEquals(403, resp.code, "External or unsafe request must fail closed with 403: ${forbidden.url}")
                assertNotNull(resp.body)
            }
        }
        assertEquals(4L, factory.interceptedTileRequestCount)
        assertEquals(forbiddenRequests.size.toLong(), factory.blockedExternalRequestCount)
    }

    @Test
    fun worldCoordinatorMountsCanonicalPacksAndServesMergedTilesViaLiveJni() {
        val libPath = System.getProperty("traverse.jni.lib.path") ?: return
        val libFile = File(libPath)
        if (!libFile.isFile) return
        val bridge = JvmJniNativeBridge.loadFromAbsolutePath(libFile.absolutePath)

        val tempDir = Files.createTempDirectory("tv-world-coord-jni").toFile()
        try {
            val packsRoot = File(tempDir, "region_packs").apply { mkdirs() }
            val z = 10
            val xBorder = 619
            val yBorder = 320
            val xInterior = 618
            val yInterior = 320
            val (bMinLon, bMinLat, bMaxLon, bMaxLat) = tileToLonLatBBox(z, xBorder, yBorder)
            val (iMinLon, iMinLat, _, iMaxLat) = tileToLonLatBBox(z, xInterior, yInterior)
            val midLon = 0.5 * (bMinLon + bMaxLon)

            fun writePack(packId: String, name: String, bbox: RegionPackCatalogBBox, tiles: List<Pair<Long, ByteArray>>, gzipTiles: Boolean) {
                val dir = File(packsRoot, packId).apply { mkdirs() }
                writeSyntheticPmTiles(File(dir, "basemap.pmtiles"), tiles, gzipTiles = gzipTiles)
                File(dir, "manifest.json").writeText(
                    """
                    {
                      "schema_version": 1,
                      "pack_id": "$packId",
                      "display_name": "$name",
                      "graph_epoch_id": "2026-12",
                      "bbox": {
                        "min_lon": ${bbox.minLon},
                        "min_lat": ${bbox.minLat},
                        "max_lon": ${bbox.maxLon},
                        "max_lat": ${bbox.maxLat}
                      }
                    }
                    """.trimIndent(),
                )
            }

            writePack(
                packId = "ru-mow-moscow",
                name = "Москва",
                bbox = RegionPackCatalogBBox(iMinLon, iMinLat, midLon, iMaxLat),
                tiles = listOf(
                    zxyToTileId(z, xInterior, yInterior) to encodeSingleLayerMvt("building", 101L),
                    zxyToTileId(z, xBorder, yBorder) to encodeSingleLayerMvt("transportation", 201L),
                ),
                gzipTiles = true,
            )
            writePack(
                packId = "ru-tul-oblast",
                name = "Тульская область",
                bbox = RegionPackCatalogBBox(midLon - 0.02, bMinLat, bMaxLon + 0.4, bMaxLat),
                tiles = listOf(
                    zxyToTileId(z, xBorder, yBorder) to encodeSingleLayerMvt("transportation", 202L),
                ),
                gzipTiles = true,
            )

            WorldTileRouterCoordinator(
                regionPacksRoot = packsRoot,
                routerBridge = bridge.worldTileRouter,
                bindGlobalCallFactory = false,
            ).use { coordinator ->
                val snap = coordinator.state.value
                assertEquals(2, snap.mountedPacks.size)
                // ADR-006 redaction check
                for (mp in snap.mountedPacks) {
                    assertFalse(mp.toString().contains("basemap.pmtiles"))
                    assertFalse(mp.toString().contains("Москва"))
                }

                val callFactory = TraVerseWorldTileCallFactory(tileProvider = coordinator::getTile)
                val urlInterior = TraVerseWorldTileCallFactory.tileUrlTemplate(snap.generation)
                    .replace("{z}", "$z").replace("{x}", "$xInterior").replace("{y}", "$yInterior")
                callFactory.newCall(Request.Builder().url(urlInterior).get().build()).execute().use { resp ->
                    assertEquals(200, resp.code)
                    val bytes = assertNotNull(resp.body).bytes()
                    assertFalse(TraVerseWorldTileCallFactory.hasGzipMagic(bytes), "Single-pack gzipped tile must be gunzipped for MapLibre")
                    assertTrue(bytes.isNotEmpty())
                }

                val urlBorder = TraVerseWorldTileCallFactory.tileUrlTemplate(snap.generation)
                    .replace("{z}", "$z").replace("{x}", "$xBorder").replace("{y}", "$yBorder")
                callFactory.newCall(Request.Builder().url(urlBorder).get().build()).execute().use { resp ->
                    assertEquals(200, resp.code)
                    val bytes = assertNotNull(resp.body).bytes()
                    assertTrue(bytes.isNotEmpty())
                }
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun offlineWorldStyleMaintainsConstantLayerBudgetAcrossTwentyFiveMountedPacks() {
        val overview = File("/tmp/world-overview-z0-z6.pmtiles")
        val oneBox = listOf(RegionPackCatalogBBox(37.32, 55.57, 37.88, 55.92))
        val twentyFiveBoxes = (0 until 25).map { idx ->
            val lon0 = 30.0 + idx * 0.6
            RegionPackCatalogBBox(lon0, 50.0, lon0 + 0.5, 51.0)
        }

        val style1Json = offlineWorldStyle(
            overviewTiles = overview,
            worldTileGeneration = 2L,
            installedPackBBoxes = oneBox,
            theme = TvTheme.Alabaster,
            relief = false,
        )
        val style25Json = offlineWorldStyle(
            overviewTiles = overview,
            worldTileGeneration = 9L,
            installedPackBBoxes = twentyFiveBoxes,
            theme = TvTheme.Alabaster,
            relief = false,
        )

        val root1 = Json.parseToJsonElement(style1Json).jsonObject
        val root25 = Json.parseToJsonElement(style25Json).jsonObject
        val layers1 = root1["layers"]!!.jsonArray
        val layers25 = root25["layers"]!!.jsonArray

        assertEquals(
            layers1.size,
            layers25.size,
            "Layer count MUST stay strictly constant regardless of 1 or 25 installed packs",
        )
        val sources25 = root25["sources"]!!.jsonObject
        assertNotNull(sources25["overview"])
        val worldRegional = assertNotNull(sources25["world-regional"]).jsonObject
        val tileUrl = worldRegional["tiles"]!!.jsonArray[0].jsonPrimitive.content
        assertEquals("https://world.traverse.local/v9/tiles/{z}/{x}/{y}.pbf", tileUrl)
        val maskGeomType = sources25["regional-mask"]!!.jsonObject["data"]!!
            .jsonObject["geometry"]!!.jsonObject["type"]!!.jsonPrimitive.content
        assertEquals("MultiPolygon", maskGeomType)
    }

    @Test
    fun cameraContextProjectionAndInlineDownloadChipEnforceZoom85AndZeroSinglePackNagging() {
        val moscowPack = RegionPack(
            packId = "ru-mow-moscow",
            name = "Москва",
            packVersion = "v1",
            graphEpochId = "2026-12",
            hexDenominatorVersion = 1,
            valhallaTileIds = emptyList(),
            totalRideableHexCount = 1_000L,
            sizeBytes = 94L * 1024L * 1024L,
            isDownloaded = true,
            isHomePack = true,
        )
        val minskPack = RegionPack(
            packId = "by-hm-minsk",
            name = "Минск",
            packVersion = "v1",
            graphEpochId = "2026-12",
            hexDenominatorVersion = 1,
            valhallaTileIds = emptyList(),
            totalRideableHexCount = 600L,
            sizeBytes = 61L * 1024L * 1024L,
            isDownloaded = true,
            isHomePack = false,
        )
        val globalHexes = (1L..800L).mapTo(LinkedHashSet<Hex>()) {
            Hex(id = HexId(it), firstUnlockedAtMs = 1_000L, provenanceBitmask = 1)
        }

        // 1. Installed region context uses per-pack unlockedFraction (50/1000 = 5,0%), NOT global 800/1000 = 80%!
        val installedState = AtlasMapUiState(
            territory = Territory(riderId = UuidV7("018f1234-5678-7abc-8def-0123456789ab"), unlockedHexes = globalHexes),
            regionPacks = listOf(moscowPack, minskPack),
            activeRegionPackId = "ru-mow-moscow",
            unlockedHexCountByPackId = mapOf("ru-mow-moscow" to 50, "by-hm-minsk" to 750),
            cameraContext = CameraRegionContext.InstalledRegion(
                packId = "ru-mow-moscow",
                displayName = "Москва",
                unlockedHexCountInPack = 50,
                totalRideableHexCount = 1_000L,
                unlockedFraction = 0.05,
            ),
        )
        val installedProj = TraVerseUiProjector.projectAtlas(installedState, cameraZoom = 12.0)
        assertEquals("Москва", installedProj.topPillTitleRu)
        assertEquals("5,0%", installedProj.topPillMetricRu)
        assertNull(installedProj.inlinePackOffer)
        assertEquals("2 региона на карте · 155 МБ", installedProj.offlineSettingsSummaryRu)

        // 2. Undownloaded catalog region: hidden at zoom 8.2 (< 8.5), visible at zoom 8.5+, supports progress & dismiss!
        val undownloadedState = installedState.copy(
            cameraContext = CameraRegionContext.UndownloadedCatalogRegion(
                packId = "ru-vor-oblast",
                displayName = "Воронежская область",
                sizeBytes = 48L * 1024L * 1024L,
            ),
        )
        val projBelowThreshold = TraVerseUiProjector.projectAtlas(undownloadedState, cameraZoom = 8.2)
        assertEquals("Воронежская область", projBelowThreshold.topPillTitleRu)
        assertEquals("обзор", projBelowThreshold.topPillMetricRu)
        assertNull(projBelowThreshold.inlinePackOffer, "Inline download chip must stay hidden below zoom 8.5")

        val projAtThreshold = TraVerseUiProjector.projectAtlas(
            state = undownloadedState,
            cameraZoom = InlineRegionDownloadOfferPolicy.MIN_ZOOM,
        )
        val offer = assertNotNull(projAtThreshold.inlinePackOffer)
        assertEquals("ru-vor-oblast", offer.packId)
        assertEquals("Воронежская область", offer.displayName)
        assertEquals("48 МБ", offer.sizeLabelRu)
        assertFalse(offer.isDownloading)
        assertFalse(offer.toString().contains("Воронежская"))

        val projDownloading = TraVerseUiProjector.projectAtlas(
            state = undownloadedState,
            cameraZoom = 10.5,
            downloadingPackId = "ru-vor-oblast",
            downloadingFraction = 0.42,
        )
        val dlOffer = assertNotNull(projDownloading.inlinePackOffer)
        assertTrue(dlOffer.isDownloading)
        assertEquals(0.42, dlOffer.downloadFraction, 1e-6)

        val projDismissed = TraVerseUiProjector.projectAtlas(
            state = undownloadedState.copy(dismissedInlinePackOfferIds = setOf("ru-vor-oblast")),
            cameraZoom = 10.5,
        )
        assertNull(projDismissed.inlinePackOffer)

        // 3. MapSignalHudProjection never emits single-pack "Открыть <пак>" or "Скачать карту города" prompts
        val snap = CameraTrackingSnapshot(
            mode = MapCameraTrackingMode.FREE_PAN,
            resumeModeAfterAutoRecenter = MapCameraTrackingMode.FOLLOW_NORTH_UP,
            cameraBearingDeg = 0.0,
            cameraPitchDeg = 0.0,
            smoothedHeadingDeg = null,
            headingSource = HeadingSource.NONE,
            freePanStartedAtMs = null,
            autoRecenterRemainingSeconds = null,
            shouldShowCompassRose = false,
            animateCamera = true,
        )
        val hudOtherPack = TraVerseUiProjector.projectMapSignalHud(
            hasLocationPermission = true,
            horizontalAccuracyMeters = 6.0,
            fixAgeMs = 500L,
            cameraSnapshot = snap,
            coverageAssessment = OfflineCoverageAssessment(
                status = OfflineCoverageStatus.OTHER_DOWNLOADED_PACK_AVAILABLE,
                suggestedPackId = "by-hm-minsk",
                suggestedPackName = "Минск",
                badgeTextRu = "Открыть Минск",
            ),
            isOffline = true,
        )
        assertNull(hudOtherPack.degradedPillText)
    }

    @Test
    fun multiPackSearchRoutingAndViewportDemSelectionWorkAcrossSimultaneousRegions() {
        // 1. Multi-pack gazetteer search & cross-city deduplication preservation
        val moscowSource = PackGazetteerSource(
            packId = "ru-mow-moscow",
            regionLabel = "Москва",
            bbox = RegionBBox(minLat = 55.57, maxLat = 55.92, minLon = 37.32, maxLon = 37.88),
            entries = listOf(
                GazetteerEntry(GazetteerKind.STREET, GeoCoordinate(55.7510, 37.6120), "улица Ленина"),
                GazetteerEntry(GazetteerKind.STREET, GeoCoordinate(55.7515, 37.6128), "улица Ленина"),
                GazetteerEntry(GazetteerKind.PARK, GeoCoordinate(55.7298, 37.6012), "Парк Горького"),
            ),
        )
        val voronezhSource = PackGazetteerSource(
            packId = "ru-vor-oblast",
            regionLabel = "Воронежская область",
            bbox = RegionBBox(minLat = 49.55, maxLat = 52.10, minLon = 38.15, maxLon = 42.95),
            entries = listOf(
                GazetteerEntry(GazetteerKind.STREET, GeoCoordinate(51.6750, 39.2080), "улица Ленина"),
                GazetteerEntry(GazetteerKind.PLACE_CITY, GeoCoordinate(51.6608, 39.2003), "Воронеж"),
            ),
        )
        val rawResults = MultiPackGazetteerMerger.search(
            query = "Ленина",
            packs = listOf(moscowSource, voronezhSource),
            cameraCenter = GeoCoordinate(55.75, 37.61),
        )
        val deduped = deduplicateGazetteerResults(rawResults)
        assertEquals(2, deduped.size, "Streets with identical names in DIFFERENT packs must both survive deduplication")
        assertEquals(setOf("ru-mow-moscow", "ru-vor-oblast"), deduped.mapNotNull { it.entry.packId }.toSet())

        // 2. Multi-pack routing selection: compact city pack vs cross-pack same-epoch assembly vs epoch isolation
        val fakeFile = File("/tmp/routing.tar")
        val moscowCand = InstalledRoutingPackCandidate(
            packId = "ru-mow-moscow",
            canonicalTarFile = fakeFile,
            graphEpochId = "2026-12",
            bbox = RegionPackCatalogBBox(37.32, 55.57, 37.88, 55.92),
            manifestText = "m1",
        )
        val mosRegionCand = InstalledRoutingPackCandidate(
            packId = "ru-mos-region",
            canonicalTarFile = fakeFile,
            graphEpochId = "2026-12",
            bbox = RegionPackCatalogBBox(35.15, 54.25, 40.25, 56.95),
            manifestText = "m2",
        )
        val tulaCand = InstalledRoutingPackCandidate(
            packId = "ru-tul-oblast",
            canonicalTarFile = fakeFile,
            graphEpochId = "2026-12",
            bbox = RegionPackCatalogBBox(35.80, 52.90, 38.95, 54.85),
            manifestText = "m3",
        )
        val staleEpochCand = InstalledRoutingPackCandidate(
            packId = "ru-klu-oblast",
            canonicalTarFile = fakeFile,
            graphEpochId = "2025-01",
            bbox = RegionPackCatalogBBox(33.40, 53.50, 37.10, 55.35),
            manifestText = "m4",
        )
        val allCands = listOf(moscowCand, mosRegionCand, tulaCand, staleEpochCand)

        val intraCity = RegionPackRouting.selectCoveringPacks(
            candidates = allCands,
            waypoints = listOf(GeoCoordinate(55.74, 37.58), GeoCoordinate(55.76, 37.63)),
        )
        assertEquals(listOf("ru-mow-moscow"), intraCity.map { it.packId })

        val crossOblast = RegionPackRouting.selectCoveringPacks(
            candidates = allCands,
            waypoints = listOf(GeoCoordinate(55.74, 37.58), GeoCoordinate(54.19, 37.61)),
        )
        assertEquals(
            listOf("ru-mos-region", "ru-tul-oblast"),
            crossOblast.map { it.packId },
            "Cross-oblast route must assemble same-epoch enclosing oblast packs and drop nested city pack & stale epoch pack",
        )

        // 3. Multi-pack viewport DEM slot selection & contour FeatureCollection merge
        val mountedPacks = listOf(
            MountedWorldPack(
                packId = "ru-mow-moscow",
                displayName = "Москва",
                canonicalPackDir = File("/tmp/mow"),
                canonicalPmtilesFile = File("/tmp/mow/basemap.pmtiles"),
                bbox = RegionPackCatalogBBox(37.32, 55.57, 37.88, 55.92),
                graphEpochId = "2026-12",
                priorityRank = 500,
                isClippedPoly = false,
            ),
            MountedWorldPack(
                packId = "ru-mos-region",
                displayName = "Москва и Подмосковье",
                canonicalPackDir = File("/tmp/mos"),
                canonicalPmtilesFile = File("/tmp/mos/basemap.pmtiles"),
                bbox = RegionPackCatalogBBox(35.15, 54.25, 40.25, 56.95),
                graphEpochId = "2026-12",
                priorityRank = 40,
                isClippedPoly = true,
            ),
            MountedWorldPack(
                packId = "ru-tul-oblast",
                displayName = "Тульская область",
                canonicalPackDir = File("/tmp/tul"),
                canonicalPmtilesFile = File("/tmp/tul/basemap.pmtiles"),
                bbox = RegionPackCatalogBBox(35.80, 52.90, 38.95, 54.85),
                graphEpochId = "2026-12",
                priorityRank = 60,
                isClippedPoly = true,
            ),
        )
        assertTrue(
            Cartography35Assets.selectViewportDemPacks(mountedPacks, 54.0, 56.0, 37.0, 38.0, zoom = 6.5).isEmpty(),
        )
        val selectedDem = Cartography35Assets.selectViewportDemPacks(
            mountedPacks = mountedPacks,
            minLat = 54.4,
            maxLat = 55.9,
            minLon = 37.1,
            maxLon = 38.0,
            zoom = 11.0,
        )
        assertEquals(
            listOf("ru-mos-region", "ru-tul-oblast"),
            selectedDem.map { it.packId },
            "Viewport DEM selector must suppress nested ru-mow-moscow when enclosing ru-mos-region is visible",
        )
        val mergedContours = Cartography35Assets.mergeDemContourFeatureCollections(
            listOf(
                """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{"ele":160,"major":1},"geometry":{"type":"LineString","coordinates":[[37.4,55.7],[37.5,55.8]]}}]}""",
                """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{"ele":200,"major":1},"geometry":{"type":"LineString","coordinates":[[37.6,54.2],[37.7,54.3]]}}]}""",
            ),
        )
        assertEquals(2, Json.parseToJsonElement(mergedContours).jsonObject["features"]!!.jsonArray.size)
    }

    @Test
    fun packManagerGroupsByFederalDistrictFiltersCyrillicYoAndEmitsFlyToRegionWithoutClearingRoute() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val storage = FakePackStorage().apply {
            saveRegionPack(
                RegionPack(
                    packId = "ru-mow-moscow",
                    name = "Москва",
                    packVersion = "v1",
                    graphEpochId = "2026-12",
                    hexDenominatorVersion = 1,
                    valhallaTileIds = emptyList(),
                    totalRideableHexCount = 1_000L,
                    sizeBytes = 94L * 1024L * 1024L,
                    isDownloaded = true,
                    isHomePack = true,
                ),
            )
        }
        val catalog = listOf(
            RegionPackCatalogDescriptor(
                packId = "ru-mow-moscow",
                displayName = "Москва",
                sizeBytes = 94L * 1024L * 1024L,
                totalRideableHexCount = 1_000L,
                minLatDeg = 55.57,
                maxLatDeg = 55.92,
                minLonDeg = 37.32,
                maxLonDeg = 37.88,
                regionGroup = "cfo",
            ),
            RegionPackCatalogDescriptor(
                packId = "ru-orl-oblast",
                displayName = "Орловская область · Орёл",
                sizeBytes = 34L * 1024L * 1024L,
                totalRideableHexCount = 8_000L,
                minLatDeg = 52.05,
                maxLatDeg = 53.60,
                minLonDeg = 34.80,
                maxLonDeg = 37.95,
            ),
            RegionPackCatalogDescriptor(
                packId = "ru-spe-saint-petersburg",
                displayName = "Санкт-Петербург",
                sizeBytes = 98L * 1024L * 1024L,
                totalRideableHexCount = 1_200L,
                minLatDeg = 59.78,
                maxLatDeg = 60.13,
                minLonDeg = 29.62,
                maxLonDeg = 30.63,
            ),
            RegionPackCatalogDescriptor(
                packId = "by-hm-minsk",
                displayName = "Минск",
                sizeBytes = 61L * 1024L * 1024L,
                totalRideableHexCount = 700L,
                minLatDeg = 53.80,
                maxLatDeg = 53.99,
                minLonDeg = 27.32,
                maxLonDeg = 27.74,
            ),
        )
        val vm = RegionPackManagerViewModel(
            storagePort = storage,
            transferPort = object : RegionPackTransferPort {
                override suspend fun loadCatalog(): List<RegionPackCatalogDescriptor> = catalog
                override suspend fun downloadPack(packId: String, onProgress: (Double) -> Unit): RegionPackDownloadOutcome =
                    RegionPackDownloadOutcome.Cancelled
                override suspend fun deletePackFiles(packId: String): Boolean = true
            },
            entitlementEngine = EntitlementEngine(Clock { 1_700_000_000_000L }),
            redactor = object : RedactorPort {
                override fun redactMessage(raw: String): String = raw
                override fun redactAttributes(attributes: Map<String, String>): Map<String, String> = attributes
            },
            scope = kotlinx.coroutines.CoroutineScope(dispatcher),
        )

        vm.onIntent(
            RegionPackManagerIntent.Load(
                catalogPacks = catalog,
                devProUnlocked = true,
                referenceCoordinate = GeoCoordinate(55.75, 37.61),
                unlockedHexCountByPackId = mapOf("ru-mow-moscow" to 125),
            ),
        )
        advanceUntilIdle()

        val initial = vm.uiState.value
        assertEquals(listOf("ru-mow-moscow"), initial.downloadedPacks.map { it.packId })
        assertEquals(0.125, initial.downloadedPacks.single().unlockedFraction, 1e-6)
        assertEquals(
            listOf(RegionGroup.CFO, RegionGroup.SZFO, RegionGroup.BELARUS),
            initial.groupedAvailablePacks.map { it.group },
        )
        assertTrue(initial.nearbyAvailablePacks.isNotEmpty())

        // Cyrillic ё -> е live search ("орел" matches "Орловская область · Орёл")
        vm.onIntent(RegionPackManagerIntent.UpdateSearchQuery("орел"))
        val filtered = vm.uiState.value
        assertEquals(0, filtered.downloadedPacks.size)
        assertEquals(listOf("ru-orl-oblast"), filtered.groupedAvailablePacks.flatMap { it.packs }.map { it.packId })

        // Zero-match Cyrillic search produces empty downloadedPacks and groupedAvailablePacks while raw packs remain available
        vm.onIntent(RegionPackManagerIntent.UpdateSearchQuery("камчатка"))
        val emptySearch = vm.uiState.value
        assertEquals(0, emptySearch.downloadedPacks.size)
        assertEquals(0, emptySearch.groupedAvailablePacks.size)

        // ADR-006 §5.2 PII redaction on RegionPackCatalogEntry and AtlasDisplayProjection
        val catalogEntry = RegionPackCatalogEntry(
            packId = "ru-mow-moscow",
            displayName = "Москва",
            bbox = RegionPackCatalogBBox(37.32, 55.57, 37.88, 55.92),
            totalBytes = 94L * 1024L * 1024L,
            hexCount = 80547,
            manifestPath = "packs/ru-mow-moscow/manifest.json",
            manifestSha256 = "0".repeat(64),
            epoch = "2026-12",
        )
        assertFalse(catalogEntry.toString().contains("Москва"))
        assertFalse(catalogEntry.toString().contains("ru-mow-moscow"))
        val proj = TraVerseUiProjector.projectAtlas(
            AtlasMapUiState(
                territory = Territory(
                    riderId = UuidV7("018f1234-5678-7abc-8def-0123456789ab"),
                    unlockedHexes = emptySet(),
                ),
            ),
            cameraZoom = 11.0,
        )
        assertFalse(proj.toString().contains(proj.topPillTitleRu))

        // Tapping a downloaded pack emits FlyToRegion(packId, bbox) and does NOT clear planned routes
        val effectDeferred = async(dispatcher) { vm.effects.first() }
        advanceUntilIdle()
        vm.onIntent(RegionPackManagerIntent.FocusRegionOnMap("ru-mow-moscow"))
        advanceUntilIdle()
        val effect = effectDeferred.await()
        assertTrue(effect is RegionPackManagerEffect.FlyToRegion)
        assertEquals("ru-mow-moscow", effect.packId)
        assertNotNull(effect.bbox)
        assertFalse(ManualRoutePackChangePolicy.shouldClearManualRoute(effect))
    }

    @Test
    fun recreatedPackManagerReconcilesExpiryRevocationAndOfflineGraceWithoutPromotingPro() = runTest {
        val storage = FakePackStorage()
        val start = 1_700_000_000_000L
        var now = start
        val vm = RegionPackManagerViewModel(
            storagePort = storage,
            transferPort = object : RegionPackTransferPort {
                override suspend fun loadCatalog() = emptyList<RegionPackCatalogDescriptor>()
                override suspend fun downloadPack(packId: String, onProgress: (Double) -> Unit) =
                    RegionPackDownloadOutcome.Cancelled
                override suspend fun deletePackFiles(packId: String) = true
            },
            entitlementEngine = EntitlementEngine(Clock { now }),
            redactor = object : RedactorPort {
                override fun redactMessage(raw: String) = raw
                override fun redactAttributes(attributes: Map<String, String>) = attributes
            },
            scope = this,
        )
        val annual = PersistedEntitlementState(
            planType = PlanType.PRO_ANNUAL,
            paidThroughEpochMs = start + 365 * EntitlementEngine.DAY_MS,
            lastVerifiedOnlineEpochMs = start,
            maxSeenWallClockMs = start,
        )
        suspend fun recreateWhilePro(state: PersistedEntitlementState) {
            storage.saveEntitlementState(state)
            repeat(2) {
                vm.loadRegionPacks(null, debugProOverride = false)
                advanceUntilIdle()
                assertTrue(vm.uiState.value.isProUnlocked)
            }
        }
        fun refresh() {
            vm.onIntent(RegionPackManagerIntent.RefreshCatalog(emptyList()))
            advanceUntilIdle()
        }

        recreateWhilePro(annual)
        storage.saveEntitlementState(PersistedEntitlementState())
        refresh()
        assertFalse(vm.uiState.value.isProUnlocked, "Revoked subscription")

        recreateWhilePro(annual.copy(paidThroughEpochMs = start + EntitlementEngine.DAY_MS))
        now += 14 * EntitlementEngine.DAY_MS
        refresh()
        assertTrue(vm.uiState.value.isProUnlocked)
        now++
        refresh()
        assertFalse(vm.uiState.value.isProUnlocked, "Offline grace elapsed")

        recreateWhilePro(annual)
        now = annual.paidThroughEpochMs!! + 1
        refresh()
        assertFalse(vm.uiState.value.isProUnlocked, "Paid period elapsed")
        vm.loadRegionPacks(null, debugProOverride = true)
        advanceUntilIdle()
        assertEquals(BuildConfig.DEBUG, vm.uiState.value.isProUnlocked)
        vm.loadRegionPacks(null, debugProOverride = false)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isProUnlocked)
    }

    @Test
    fun smartLoopChecksTheRidersPackBeforeRoutingAfterDowngrade() = runTest {
        val now = 1_765_100_000_000L
        val clock = Clock { now }
        val home = RegionPack(
            "ru-mow-moscow", "Москва", "v1", "epoch", 1, emptyList(), 500, 1000,
            isDownloaded = true, isHomePack = true,
        )
        val minsk = home.copy(packId = "by-hm-minsk", name = "Минск", isHomePack = false)
        val quota = QuotaState(homeRegionPackId = home.packId)
        val annual = PersistedEntitlementState(
            planType = PlanType.PRO_ANNUAL,
            paidThroughEpochMs = now + EntitlementEngine.DAY_MS,
            lastVerifiedOnlineEpochMs = now,
            maxSeenWallClockMs = now,
        )
        val storage = FakePackStorage().apply {
            saveRegionPack(home)
            saveRegionPack(minsk)
            saveQuotaState(quota)
            saveEntitlementState(annual)
        }
        val calls = mutableListOf<List<GeoCoordinate>>()
        val snapshots = mutableListOf<String>()
        val engine = EntitlementEngine(clock)
        val vm = loopViewModel(storage, clock, calls, snapshots)
        vm.onIntent(AtlasMapIntent.Load)
        advanceUntilIdle()
        assertNull(vm.uiState.value.remainingFreeSmartQuests)
        storage.saveEntitlementState(PersistedEntitlementState())
        vm.onIntent(AtlasMapIntent.Load)
        advanceUntilIdle()
        assertEquals(home.packId, vm.uiState.value.activeRegionPackId)
        assertEquals(2, vm.uiState.value.installedPackBBoxes.size)
        assertEquals(3, vm.uiState.value.remainingFreeSmartQuests)
        val bounds = mapOf(
            home.packId to RegionBBox(55.60, 55.90, 37.35, 37.85),
            minsk.packId to RegionBBox(53.75, 54.05, 27.30, 27.85),
        )
        assertTrue(vm.generateAndroidSmartLoop(GeoCoordinate(53.90, 27.56), shuffle = true, bounds, storage, engine))
        advanceUntilIdle()
        assertEquals(0, calls.size, "Remaining quota: ${vm.uiState.value.remainingFreeSmartQuests}")
        assertTrue(snapshots.isEmpty())
        assertTrue(vm.uiState.value.smartLoopPaywallRequired)
        assertNull(vm.uiState.value.plannedRoute)
        assertEquals(quota, storage.getQuotaState())
        assertEquals(3, vm.uiState.value.remainingFreeSmartQuests)
        assertEquals(minsk.packId, vm.uiState.value.activeRegionPackId)
        assertEquals(home.name, TraVerseUiProjector.postRideRegionName(vm.uiState.value))

        assertTrue(vm.generateAndroidSmartLoop(GeoCoordinate(55.75, 37.62), shuffle = false, bounds, storage, engine))
        advanceUntilIdle()
        assertEquals(listOf(home.packId), snapshots)
        assertTrue(calls.isNotEmpty())
        assertNotNull(vm.uiState.value.plannedRoute)
        assertEquals(2, vm.uiState.value.remainingFreeSmartQuests)
        assertTrue(calls.flatten().all(bounds.getValue(home.packId)::contains))
        calls.clear()
        storage.saveEntitlementState(annual)
        val afterFreeLoop = storage.getQuotaState()
        assertTrue(vm.generateAndroidSmartLoop(GeoCoordinate(53.90, 27.56), shuffle = false, bounds, storage, engine))
        advanceUntilIdle()
        assertEquals(listOf(home.packId, minsk.packId), snapshots)
        assertTrue(calls.isNotEmpty())
        assertTrue(calls.flatten().all(bounds.getValue(minsk.packId)::contains))
        assertEquals(afterFreeLoop, storage.getQuotaState())
    }

    @Test
    fun freeLoopUsesHomeInsideLargerRegionWithHomeFirst() = runTest {
        verifyNestedLoop(homeFirst = true, downgrade = false)
    }

    @Test
    fun freeLoopUsesHomeInsideLargerRegionWithHomeLast() = runTest {
        verifyNestedLoop(homeFirst = false, downgrade = false)
    }

    @Test
    fun downgradeUsesCurrentHomeWithHomeFirstAndStaleProUi() = runTest {
        verifyNestedLoop(homeFirst = true, downgrade = true)
    }

    @Test
    fun downgradeUsesCurrentHomeWithHomeLastAndStaleProUi() = runTest {
        verifyNestedLoop(homeFirst = false, downgrade = true)
    }

    private suspend fun TestScope.verifyNestedLoop(homeFirst: Boolean, downgrade: Boolean) {
        var now = 1_765_100_000_000L
        val clock = Clock { now }
        val engine = EntitlementEngine(clock)
        val home = RegionPack(
            "ru-mow-moscow", "Москва", "v1", "epoch", 1, emptyList(), 500, 1000,
            isDownloaded = true, isHomePack = !downgrade,
        )
        val outer = home.copy(packId = "ru-mos-region", name = "Region", isHomePack = downgrade)
        val packs = if (homeFirst) listOf(home, outer) else listOf(outer, home)
        val bounds = packs.associate { it.packId to assertNotNull(RegionPackDisplayNames.knownBBoxOrNull(it.packId)) }
        val city = bounds.getValue(home.packId)
        val region = bounds.getValue(outer.packId)
        val inside = GeoCoordinate(city.maxLat - 0.0001, city.maxLon - 0.0001)
        val outside = GeoCoordinate(city.maxLat + 0.0001, inside.lonDeg)
        assertTrue(city.contains(inside) && !city.contains(outside) && region.contains(outside))
        val quota = QuotaState(homeRegionPackId = home.packId, lastHomePackSwitchEpochMs = now - 1000)
        val annual = PersistedEntitlementState(
            planType = PlanType.PRO_ANNUAL,
            paidThroughEpochMs = now + EntitlementEngine.DAY_MS,
            lastVerifiedOnlineEpochMs = now,
            maxSeenWallClockMs = now,
        )
        val storage = FakePackStorage().apply {
            packs.forEach { saveRegionPack(it) }
            saveQuotaState(quota)
            if (downgrade) saveEntitlementState(annual)
        }
        val calls = mutableListOf<List<GeoCoordinate>>()
        val snapshots = mutableListOf<String>()
        val vm = loopViewModel(storage, clock, calls, snapshots)
        vm.onIntent(AtlasMapIntent.Load)
        advanceUntilIdle()
        assertEquals(packs.map { it.packId }, vm.uiState.value.regionPacks.map { it.packId })
        assertEquals(setOf(city, region), vm.uiState.value.installedPackBBoxes.toSet())
        if (downgrade) {
            assertNull(vm.uiState.value.remainingFreeSmartQuests)
            storage.saveEntitlementState(PersistedEntitlementState())
        }

        suspend fun generate(origin: GeoCoordinate) {
            assertTrue(vm.generateAndroidSmartLoop(origin, shuffle = false, bounds, storage, engine))
            advanceUntilIdle()
        }
        suspend fun assertOutsideDenied(expected: QuotaState) {
            generate(outside)
            assertEquals(outer.packId, vm.uiState.value.activeRegionPackId)
            assertTrue(vm.uiState.value.smartLoopPaywallRequired)
            assertNull(vm.uiState.value.plannedRoute)
            assertTrue(calls.isEmpty())
            assertTrue(snapshots.isEmpty())
            assertEquals(expected, storage.getQuotaState())
        }
        if (!downgrade) assertOutsideDenied(quota)
        generate(inside)
        assertEquals(home.packId, vm.uiState.value.activeRegionPackId)
        assertFalse(vm.uiState.value.smartLoopPaywallRequired)
        assertNotNull(vm.uiState.value.plannedRoute)
        assertEquals(listOf(home.packId), snapshots)
        assertTrue(calls.isNotEmpty())
        assertTrue(calls.all { it.first() == inside && it.last() == inside && it.all(city::contains) })
        assertEquals(2, vm.uiState.value.remainingFreeSmartQuests)
        val spent = storage.getQuotaState()
        assertEquals(quota.copy(smartQuestUsageEpochMs = listOf(now), maxSeenWallClockMs = now), spent)

        snapshots.clear()
        calls.clear()
        assertOutsideDenied(spent)

        storage.saveEntitlementState(annual)
        generate(inside)
        assertEquals(outer.packId, vm.uiState.value.activeRegionPackId)
        assertEquals(listOf(outer.packId), snapshots)
        assertTrue(calls.flatten().all(region::contains))
        assertTrue(calls.flatten().any { !city.contains(it) })
        assertEquals(spent, storage.getQuotaState())

        now += EntitlementEngine.OFFLINE_GRACE_DURATION_MS
        calls.clear()
        snapshots.clear()
        generate(outside)
        assertEquals(listOf(outer.packId), snapshots)
        assertTrue(calls.isNotEmpty() && calls.all { it.first() == outside && it.all(region::contains) })
        assertEquals(spent, storage.getQuotaState())

        now++
        calls.clear()
        snapshots.clear()
        assertOutsideDenied(spent)
        generate(inside)
        assertEquals(listOf(home.packId), snapshots)
        assertTrue(calls.isNotEmpty() && calls.flatten().all(city::contains))
        assertEquals(1, vm.uiState.value.remainingFreeSmartQuests)
        assertEquals(home.packId, storage.getQuotaState().homeRegionPackId)
        assertEquals(quota.lastHomePackSwitchEpochMs, storage.getQuotaState().lastHomePackSwitchEpochMs)
        assertEquals(packs, storage.getAllRegionPacks())
    }

    @Test
    fun freeOriginOutsideCoverageIsNotClampedIntoHome() = runTest {
        val now = 1_765_100_000_000L
        val home = RegionPack(
            "ru-mow-moscow", "Москва", "v1", "epoch", 1, emptyList(), 500, 1000,
            isDownloaded = true, isHomePack = true,
        )
        val quota = QuotaState(homeRegionPackId = home.packId)
        val storage = FakePackStorage().apply {
            saveRegionPack(home)
            saveQuotaState(quota)
        }
        val calls = mutableListOf<List<GeoCoordinate>>()
        val snapshots = mutableListOf<String>()
        val clock = Clock { now }
        val vm = loopViewModel(storage, clock, calls, snapshots)
        vm.onIntent(AtlasMapIntent.Load)
        advanceUntilIdle()
        val box = assertNotNull(RegionPackDisplayNames.knownBBoxOrNull(home.packId))
        assertFalse(
            vm.generateAndroidSmartLoop(
                origin = GeoCoordinate(box.maxLat + 0.0001, box.center.lonDeg),
                shuffle = false,
                bounds = mapOf(home.packId to box),
                storage = storage,
                entitlementEngine = EntitlementEngine(clock),
            ),
        )
        advanceUntilIdle()
        assertTrue(snapshots.isEmpty() && calls.isEmpty())
        assertNull(vm.uiState.value.plannedRoute)
        assertEquals(quota, storage.getQuotaState())
    }

    private fun TestScope.loopViewModel(
        storage: StoragePort,
        clock: Clock,
        calls: MutableList<List<GeoCoordinate>>,
        snapshots: MutableList<String>,
    ): AtlasMapViewModel {
        val now = clock.nowEpochMs()
        return AtlasMapViewModel(
            riderId = UuidV7.generate(now),
            storagePort = storage,
            routingEngine = object : RoutingEnginePort {
                override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route {
                    calls.add(waypoints)
                    return Route(
                        id = UuidV7.generate(now + calls.size),
                        name = "Loop",
                        encodedPolyline = QuestRouteMetricsCalculator.encodePolyline(waypoints, 6),
                        polylinePrecision = 6,
                        distanceMeters = 15_200.0,
                        createdAtMs = now,
                    )
                }
            },
            redactor = object : RedactorPort {
                override fun redactMessage(raw: String) = raw
                override fun redactAttributes(attributes: Map<String, String>) = attributes
            },
            scope = this,
            clock = clock,
            entitlementEngine = EntitlementEngine(clock),
            rideableHexSnapshotProvider = {
                snapshots.add(it)
                null
            },
        )
    }

    private fun writeWorldFixture(root: File, id: String, x: Int, feature: Long): File {
        val dir = File(root, id).apply { mkdirs() }
        val tileFile = File(dir, "basemap.pmtiles")
        writeSyntheticPmTiles(tileFile, listOf(zxyToTileId(10, x, 320) to encodeSingleLayerMvt("test", feature)), false)
        val (left, bottom, right, top) = tileToLonLatBBox(10, x, 320)
        File(dir, "manifest.json").writeText(
            """{"pack_id":"$id","graph_epoch_id":"v1","bbox":{"min_lon":$left,"min_lat":$bottom,"max_lon":$right,"max_lat":$top}}""",
        )
        return tileFile
    }

    private class RejectNextMount(
        val native: NativeWorldTileRouterBridge,
    ) : NativeWorldTileRouterBridge by native {
        var reject = false
        var fatal: Error? = null
        var reads = 0

        override fun setPacks(handle: Long, packs: List<NativeWorldPackEntry>): NativeWorldSetPacksResult {
            fatal?.let { throw it }
            if (!reject) return native.setPacks(handle, packs)
            reject = false
            return native.setPacks(handle, packs + packs.first())
        }

        override fun getTile(handle: Long, z: Int, x: Int, y: Int): NativeWorldTileResult {
            reads++
            return native.getTile(handle, z, x, y)
        }
    }

    @Test
    fun firstRejectedMountDoesNotConsumeFirstStyleGeneration() {
        val root = Files.createTempDirectory("first-mount").toFile()
        try {
            val bridge = RejectNextMount(JvmJniNativeBridge.loadFromAbsolutePath(checkNotNull(System.getProperty("traverse.jni.lib.path"))).worldTileRouter)
            writeWorldFixture(root, "west", 618, 11)
            bridge.reject = true
            WorldTileRouterCoordinator(root, bridge, bindGlobalCallFactory = false).use { coordinator ->
                val failed = coordinator.state.value
                assertEquals(0L, failed.generation)
                assertTrue(failed.mountedPacks.isEmpty())
                assertNull(coordinator.getTile(10, 618, 320).bytes)
                val retry = coordinator.refreshFromDisk()
                assertEquals(1L, retry.generation)
                assertContentEquals(encodeSingleLayerMvt("test", 11), coordinator.getTile(10, 618, 320).bytes)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun failedWithdrawalBlocksDirectAndMapLibreReadsUntilRetry() = verifyFailedWithdrawal(overflow = false)

    @Test
    fun nativePackLimitCannotRestoreARevokedPath() = verifyFailedWithdrawal(overflow = true)

    @Test
    fun allocationErrorDuringWithdrawalPropagatesWithoutReopeningRejectedTiles() =
        verifyFailedWithdrawal(overflow = false, fatal = OutOfMemoryError("Synthetic JNI failure"))

    private fun verifyFailedWithdrawal(overflow: Boolean, fatal: Error? = null) {
        val temp = Files.createTempDirectory("withdrawal").toFile()
        try {
            val root = File(temp, "packs")
            val bridge = RejectNextMount(JvmJniNativeBridge.loadFromAbsolutePath(checkNotNull(System.getProperty("traverse.jni.lib.path"))).worldTileRouter)
            val west = writeWorldFixture(root, "west", 618, 11)
            writeWorldFixture(root, "east", 623, 22)
            val control = writeWorldFixture(temp, "outside", 618, 33)
            val oldUrl = "https://world.traverse.local/v1/tiles/10/618/320.pbf"
            val request = Request.Builder().url(oldUrl).build()
            WorldTileRouterCoordinator(root, bridge).use { coordinator ->
                assertEquals(2, coordinator.state.value.mountedPacks.size)
                Files.delete(west.toPath())
                Files.createSymbolicLink(west.toPath(), control.toPath())
                assertNull(WorldPackPathCanonicalizer.canonicalizeBasemapPmtiles(root, "west"))
                if (overflow) {
                    repeat(NativeWorldTileRouterBridge.MAX_PACK_COUNT) { writeWorldFixture(root, "other-$it", 623, 44) }
                } else if (fatal != null) {
                    bridge.fatal = fatal
                } else {
                    bridge.reject = true
                }
                val rejected = if (fatal == null) {
                    coordinator.refreshFromDisk()
                } else {
                    assertSame(fatal, assertFailsWith<Error> { coordinator.refreshFromDisk() })
                    bridge.fatal = null
                    coordinator.state.value
                }
                assertEquals(0L, rejected.generation)
                assertNull(coordinator.getTile(10, 618, 320).bytes)
                TraVerseWorldTileCallFactory.shared.newCall(request).execute().use { assertEquals(204, it.code) }
                assertEquals(0, bridge.reads)
                assertTrue(rejected.mountedPacks.isEmpty())
                if (overflow) root.listFiles()!!.filter { it.name.startsWith("other-") }.forEach { it.deleteRecursively() }
                val recovered = coordinator.refreshFromDisk()
                assertEquals(2L, recovered.generation)
                assertEquals(listOf("east"), recovered.mountedPacks.map { it.packId })
                assertNull(coordinator.getTile(10, 618, 320).bytes)
                assertContentEquals(encodeSingleLayerMvt("test", 22), coordinator.getTile(10, 623, 320).bytes)
            }
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test
    fun failedMountKeepsLastSnapshotAndRetriesUnchangedFiles() {
        val root = Files.createTempDirectory("mount-retry").toFile()
        val bridge = object : NativeWorldTileRouterBridge {
            var calls = 0
            var mounted = emptyList<String>()
            override fun create(maxOpenFiles: Int) = 1L
            override fun destroy(handle: Long) = Unit
            override fun openFdCount(handle: Long) = 0
            override fun generation(handle: Long) = 1L
            override fun getTile(handle: Long, z: Int, x: Int, y: Int) =
                NativeWorldTileResult(status = TvWorldTileStatus.NOT_FOUND)

            override fun setPacks(handle: Long, packs: List<NativeWorldPackEntry>): NativeWorldSetPacksResult {
                calls++
                if (calls == 2 || calls == 4) return NativeWorldSetPacksResult(status = TvWorldTileStatus.ERR_OOM)
                mounted = packs.map { it.packId }
                return NativeWorldSetPacksResult(status = TvWorldTileStatus.OK, generation = calls.toLong())
            }
        }
        fun add(id: String) {
            val dir = File(root, id).apply { mkdir() }
            File(dir, "basemap.pmtiles").writeText("fixture")
            File(dir, "manifest.json").writeText(
                """{"pack_id":"$id","graph_epoch_id":"one","bbox":{"min_lon":0,"max_lon":1,"min_lat":0,"max_lat":1}}""",
            )
        }
        try {
            add("west")
            WorldTileRouterCoordinator(root, bridge, bindGlobalCallFactory = false).use { coordinator ->
                val before = coordinator.state.value
                assertEquals(listOf("west"), bridge.mounted)
                add("east")
                assertEquals(before, coordinator.refreshFromDisk())
                assertEquals(before, coordinator.state.value)
                assertEquals(listOf("west"), bridge.mounted)
                val retried = coordinator.refreshFromDisk()
                assertEquals(3L, retried.generation)
                assertEquals(listOf("east", "west"), bridge.mounted)
                assertEquals(bridge.mounted, retried.mountedPacks.map { it.packId })
                assertEquals(retried, coordinator.refreshFromDisk())
                assertEquals(3, bridge.calls)
                assertEquals(retried, coordinator.refreshFromDisk(force = true))
                assertEquals(5L, coordinator.refreshFromDisk().generation)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    private class FakePackStorage : StoragePort, QuotaTransactions {
        private val packs = linkedMapOf<String, RegionPack>()
        private var entitlement = PersistedEntitlementState()
        private var quota = QuotaState()

        override suspend fun saveRide(ride: Ride) {}
        override suspend fun ingestRideWithDeduplication(incoming: Ride, deduplicator: MultiSourceDeduplicator): DeduplicationDecision =
            DeduplicationDecision.KeepAsDistinct(incoming)
        override suspend fun getRideById(rideId: UuidV7): Ride? = null
        override suspend fun getAllRides(): List<Ride> = emptyList()
        override suspend fun getMainRidesOnly(): List<Ride> = emptyList()
        override suspend fun getHealthKitRidesOnly(): List<Ride> = emptyList()
        override suspend fun deleteRide(rideId: UuidV7): Boolean = false
        override suspend fun saveBike(bike: Bike) {}
        override suspend fun getBikeById(bikeId: UuidV7): Bike? = null
        override suspend fun getAllBikes(): List<Bike> = emptyList()
        override suspend fun deleteBike(bikeId: UuidV7): Boolean = false
        override suspend fun savePrivacyZone(zone: PrivacyZone) {}
        override suspend fun getAllPrivacyZones(): List<PrivacyZone> = emptyList()
        override suspend fun deletePrivacyZone(zoneId: UuidV7): Boolean = false
        override suspend fun saveRegionPack(pack: RegionPack) { packs[pack.packId] = pack }
        override suspend fun getAllRegionPacks(): List<RegionPack> = packs.values.toList()
        override suspend fun saveEntitlementState(state: PersistedEntitlementState) { entitlement = state }
        override suspend fun getEntitlementState(): PersistedEntitlementState = entitlement
        override suspend fun saveQuotaState(state: QuotaState) { quota = state }
        override suspend fun getQuotaState(): QuotaState = quota

        override fun editQuota(transform: (QuotaState, PersistedEntitlementState) -> QuotaState): QuotaState =
            transform(quota, entitlement).also { quota = it }
        override suspend fun getLiveUnlockedHexes(): Set<Hex> = emptySet()
        override suspend fun rebuildUnlockedHexes(): Set<Hex> = emptySet()
        override suspend fun deleteAllHealthKitData() {}
    }

    private fun tileToLonLatBBox(z: Int, x: Int, y: Int): DoubleArray {
        val n = (1L shl z).toDouble()
        val minLon = (x / n) * 360.0 - 180.0
        val maxLon = ((x + 1) / n) * 360.0 - 180.0
        val maxLat = atan(sinh(PI * (1.0 - 2.0 * y / n))) * 180.0 / PI
        val minLat = atan(sinh(PI * (1.0 - 2.0 * (y + 1) / n))) * 180.0 / PI
        return doubleArrayOf(minLon, minLat, maxLon, maxLat)
    }

    private fun zxyToTileId(z: Int, x: Int, y: Int): Long {
        if (z == 0) return 0L
        val n = 1L shl z
        val base = ((1L shl (2 * z)) - 1L) / 3L
        var tx = x.toLong()
        var ty = y.toLong()
        var d = 0L
        var s = n ushr 1
        while (s > 0L) {
            val rx = if ((tx and s) != 0L) 1L else 0L
            val ry = if ((ty and s) != 0L) 1L else 0L
            d += s * s * ((3L * rx) xor ry)
            if (ry == 0L) {
                if (rx == 1L) {
                    tx = (n - 1L) - tx
                    ty = (n - 1L) - ty
                }
                val tmp = tx
                tx = ty
                ty = tmp
            }
            s = s ushr 1
        }
        return base + d
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while ((v and -128L) != 0L) {
            out.write(((v.toInt() and 0x7F) or 0x80))
            v = v ushr 7
        }
        out.write(v.toInt() and 0x7F)
    }

    private fun encodeSingleLayerMvt(layerName: String, featureId: Long): ByteArray {
        val feat = ByteArrayOutputStream().apply {
            write(0x08); writeVarint(this, featureId)
            write(0x18); writeVarint(this, 1L)
            write(0x22); writeVarint(this, 3L); write(9); write(10); write(10)
        }.toByteArray()
        val nameBytes = layerName.encodeToByteArray()
        val layer = ByteArrayOutputStream().apply {
            write(0x78); writeVarint(this, 2L)
            write(0x0A); writeVarint(this, nameBytes.size.toLong()); write(nameBytes)
            write(0x12); writeVarint(this, feat.size.toLong()); write(feat)
            write(0x28); writeVarint(this, 4096L)
        }.toByteArray()
        return ByteArrayOutputStream().apply {
            write(0x1A); writeVarint(this, layer.size.toLong()); write(layer)
        }.toByteArray()
    }

    private fun writeSyntheticPmTiles(
        file: File,
        tiles: List<Pair<Long, ByteArray>>,
        gzipTiles: Boolean,
    ) {
        val sorted = tiles.sortedBy { it.first }
        val offsets = LongArray(sorted.size)
        val lengths = LongArray(sorted.size)
        val blobOut = ByteArrayOutputStream()
        sorted.forEachIndexed { idx, (_, raw) ->
            val stored = if (gzipTiles) {
                ByteArrayOutputStream().use { bos ->
                    GZIPOutputStream(bos).use { gz -> gz.write(raw) }
                    bos.toByteArray()
                }
            } else {
                raw
            }
            offsets[idx] = blobOut.size().toLong()
            lengths[idx] = stored.size.toLong()
            blobOut.write(stored)
        }
        val dirOut = ByteArrayOutputStream()
        writeVarint(dirOut, sorted.size.toLong())
        var prevId = 0L
        for ((tileId, _) in sorted) {
            writeVarint(dirOut, tileId - prevId)
            prevId = tileId
        }
        for (i in sorted.indices) {
            writeVarint(dirOut, 1L)
        }
        for (len in lengths) {
            writeVarint(dirOut, len)
        }
        for (i in sorted.indices) {
            if (i > 0 && offsets[i] == offsets[i - 1] + lengths[i - 1]) {
                writeVarint(dirOut, 0L)
            } else {
                writeVarint(dirOut, offsets[i] + 1L)
            }
        }
        val rootDirBytes = dirOut.toByteArray()
        val blobBytes = blobOut.toByteArray()
        val headerSize = 127
        val rootDirOffset = headerSize.toLong()
        val tileDataOffset = rootDirOffset + rootDirBytes.size.toLong()
        val totalTileBytes = blobBytes.size.toLong()

        val header = ByteBuffer.allocate(headerSize).order(ByteOrder.LITTLE_ENDIAN)
        header.put("PMTiles".encodeToByteArray())
        header.put(3.toByte())
        header.putLong(rootDirOffset)
        header.putLong(rootDirBytes.size.toLong())
        header.putLong(tileDataOffset)
        header.putLong(0L)
        header.putLong(tileDataOffset)
        header.putLong(0L)
        header.putLong(tileDataOffset)
        header.putLong(totalTileBytes)
        header.putLong(sorted.size.toLong())
        header.putLong(sorted.size.toLong())
        header.putLong(sorted.size.toLong())
        header.put(1.toByte()) // clustered = 1
        header.put(1.toByte()) // internal compression = NONE (1)
        header.put((if (gzipTiles) 2 else 1).toByte()) // tile compression: 2 = GZIP, 1 = NONE
        header.put(1.toByte()) // tile type = MVT (1)
        header.put(7.toByte()) // min zoom
        header.put(14.toByte()) // max zoom
        while (header.position() < headerSize) {
            header.put(0.toByte())
        }

        val fullOut = ByteArrayOutputStream()
        fullOut.write(header.array())
        fullOut.write(rootDirBytes)
        fullOut.write(blobBytes)
        file.writeBytes(fullOut.toByteArray())
    }
}
