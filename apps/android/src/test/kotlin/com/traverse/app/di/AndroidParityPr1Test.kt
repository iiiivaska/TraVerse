package com.traverse.app.di

import com.traverse.adapters.nativebridge.NativeClipCircle
import com.traverse.adapters.nativebridge.NativeClipResult
import com.traverse.adapters.nativebridge.NativeFogCellInput
import com.traverse.adapters.nativebridge.NativeFogCorridorPoint
import com.traverse.adapters.nativebridge.NativeFogGeometry
import com.traverse.adapters.nativebridge.NativeFogPrepBridge
import com.traverse.adapters.nativebridge.NativeFogViewport
import com.traverse.adapters.nativebridge.NativeGpsFix
import com.traverse.adapters.nativebridge.NativeRecordingBridge
import com.traverse.adapters.nativebridge.NativeRouteResponse
import com.traverse.adapters.nativebridge.NativeRoutingBridge
import com.traverse.adapters.nativebridge.NativeWalRecovery
import com.traverse.adapters.nativebridge.RegionPackDemProvider
import com.traverse.adapters.nativebridge.TvFogStatus
import com.traverse.adapters.nativebridge.TvRecStatus
import com.traverse.adapters.nativebridge.TvRouteStatus
import com.traverse.app.ui.components.LiveMapCameraPolicy
import com.traverse.app.ui.components.LiveMapHost
import com.traverse.app.ui.flows.projectOnboardingDownloadCard
import com.traverse.app.ui.model.AtlasDisplayProjection
import com.traverse.app.ui.navigation.TraVerseDestination
import com.traverse.designsystem.components.TvDownloadRowState
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.presentation.atlas.AtlasMapIntent
import com.traverse.storage.JvmStorageFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.CRC32
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidParityPr1Test {

    @Test
    fun persistsRiderIdOnboardingFlagAndActiveRegionPackAcrossSessions() {
        val backingStore = InMemoryLocalPreferencesStore()
        val idGen = UuidV7Generator(Clock { 1_770_000_000_000L }, Random(42))

        val session1 = AndroidLocalPreferences(backingStore)
        assertFalse(session1.isOnboardingCompleted)
        assertEquals(AndroidLocalPreferences.DEFAULT_REGION_PACK_ID, session1.activeRegionPackId)
        val firstRiderId = session1.getOrCreateRiderId(idGen)

        assertEquals(
            TraVerseDestination.OnboardingWelcomeZeroLogin,
            TraVerseDestination.resolveInitialForColdLaunch(session1.isOnboardingCompleted),
        )

        session1.isOnboardingCompleted = true
        session1.activeRegionPackId = "de-be-berlin"
        // Unsafe pack ID must be rejected
        session1.activeRegionPackId = "../escape"

        val session2 = AndroidLocalPreferences(backingStore)
        val secondRiderId = session2.getOrCreateRiderId(idGen)
        assertEquals(firstRiderId, secondRiderId, "riderId must persist across cold launches")
        assertTrue(session2.isOnboardingCompleted)
        assertEquals("de-be-berlin", session2.activeRegionPackId)
        assertEquals(
            TraVerseDestination.MapHomeDefault,
            TraVerseDestination.resolveInitialForColdLaunch(session2.isOnboardingCompleted),
        )
        assertEquals(
            TraVerseDestination.GarageBikeDetailDefault,
            TraVerseDestination.resolveInitialForColdLaunch(
                isOnboardingCompleted = session2.isOnboardingCompleted,
                debugOverrideDestination = TraVerseDestination.GarageBikeDetailDefault,
            ),
        )
        assertFalse(session2.toString().contains(firstRiderId.value))
    }

    @Test
    fun streamsByteProgressPersistsRegionPackToSqliteAndComputesExplorationPercent() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-pr1-pack-install-test").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(7))
            val paths = TraVerseStoragePaths(
                mainDbFile = File(tempRoot, "storage/main.sqlite"),
                healthKitDbFile = File(tempRoot, "healthkit/hk.sqlite"),
                cacheDbFile = File(tempRoot, "cache/unlocked_hexes.sqlite"),
                walDirectory = File(tempRoot, "wal"),
                importCheckpointsFile = File(tempRoot, "import_checkpoints/checkpoints.tsv"),
                diagnosticsDirectory = File(tempRoot, "diagnostics"),
            )
            paths.mainDbFile.parentFile?.mkdirs()
            paths.healthKitDbFile.parentFile?.mkdirs()
            paths.cacheDbFile.parentFile?.mkdirs()
            paths.walDirectory.mkdirs()

            val bundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
            )
            val storageHandle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() }

            val hex1 = HexId(0x8a11aa688007fffL)
            val hex2 = HexId(0x8a11aa688017fffL)
            val hex3 = HexId(0x8a11aa688027fffL)
            val hex4 = HexId(0x8a11aa688037fffL)
            val basemapBytes = ByteArray(140 * 1024) { (it % 251).toByte() }
            val routingBytes = ByteArray(96 * 1024) { ((it * 3) % 241).toByte() }
            val hexIndexBytes = buildRawTvhxPayload(
                listOf(
                    hex1.raw to 140.toShort(),
                    hex2.raw to 145.toShort(),
                    hex3.raw to 150.toShort(),
                    hex4.raw to 155.toShort(),
                ),
            )
            val manifestBytes = buildFullManifestBytes(
                packId = "ru-mow-moscow-center",
                packVersion = "2026.12.19",
                graphEpochId = "epoch-mow-2026-12",
                basemap = basemapBytes,
                routing = routingBytes,
                hexIndex = hexIndexBytes,
                hexCount = 4,
            )
            val totalBytes = (basemapBytes.size + routingBytes.size + hexIndexBytes.size + manifestBytes.size).toLong()
            val catalogBytes = buildCatalogBytes(
                packId = "ru-mow-moscow-center",
                displayName = "Москва · Центр",
                manifestBytes = manifestBytes,
                totalBytes = totalBytes,
                hexCount = 4,
            )

            val failNetwork = AtomicBoolean(true)
            val transport = RegionPackHttpTransport { url, _ ->
                if (failNetwork.get() && url.endsWith("routing.tar")) {
                    throw IOException("Simulated network drop")
                }
                val payload = when {
                    url.endsWith("/catalog.json") -> catalogBytes
                    url.endsWith("/manifest.json") -> manifestBytes
                    url.endsWith("/basemap.pmtiles") -> basemapBytes
                    url.endsWith("/routing.tar") -> routingBytes
                    url.endsWith("/hex_index.bin.zst") -> hexIndexBytes
                    else -> throw IOException("Unexpected URL: $url")
                }
                RegionPackHttpResponse(200, url, emptyMap(), ByteArrayInputStream(payload))
            }

            // Record one ride unlocking 2 of 4 hexes in the pack (expected 50% exploration once pack installs)
            val riderId = idGen.next()
            bundle.repository.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    startedAtMs = 1_770_000_000_000L,
                    endedAtMs = 1_770_000_600_000L,
                    distanceMeters = 2_400.0,
                    startH3Res8 = HexId(0x8811aa6881fffffL),
                    unlockedHexIds = setOf(hex1, hex2),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )

            val graph = TraVerseAppGraph.create(
                riderId = riderId,
                storageHandle = storageHandle,
                nativeBridges = TraVerseNativeBridges(StubRecBridge, StubRouteBridge, StubFogBridge),
                clock = clock,
                idGenerator = idGen,
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
                regionPackCdnBaseUrl = "https://cdn.traverse.test",
                regionPackHttpTransport = transport,
            )

            val mapHost = LiveMapHost(graph, preview = false)
            assertNull(
                mapHost.resolveInstalledPackDir(graph.regionPackInstallCoordinator.uiState.value),
                "Before install, LiveMapHost must use fallback backdrop",
            )

            // 1. First attempt fails mid-download -> Failed state (redacted toString)
            val firstJob = graph.regionPackInstallCoordinator.startOrResume("ru-mow-moscow-center")
            advanceUntilIdle()
            firstJob.join()
            val failedState = graph.regionPackInstallCoordinator.uiState.value
            assertTrue(failedState is RegionPackDownloadUiState.Failed, "Expected Failed, got $failedState")
            assertEquals("Failed(<redacted>)", failedState.toString())

            // 2. Retry succeeds -> Installed state, RegionPack persisted in main.sqlite, AtlasMapViewModel computes 50%
            failNetwork.set(false)
            val retryJob = graph.regionPackInstallCoordinator.startOrResume("ru-mow-moscow-center")
            advanceUntilIdle()
            retryJob.join()
            advanceUntilIdle()

            val installedState = graph.regionPackInstallCoordinator.uiState.value
            assertTrue(installedState is RegionPackDownloadUiState.Installed, "Expected Installed, got $installedState")
            assertEquals("Installed(<redacted>)", installedState.toString())
            assertNotNull(installedState.bbox)
            assertEquals("RegionPackCatalogBBox(<redacted>)", installedState.bbox.toString())

            // LiveMapHost reactively resolves installed pack dir without restart
            val liveDir = assertNotNull(mapHost.resolveInstalledPackDir(installedState))
            assertTrue(File(liveDir, "basemap.pmtiles").isFile)

            // Persisted RegionPack row in main.sqlite
            val savedPacks = graph.storage.getAllRegionPacks()
            assertEquals(1, savedPacks.size)
            val savedPack = savedPacks.single()
            assertEquals("ru-mow-moscow-center", savedPack.packId)
            assertEquals("Москва · Центр", savedPack.name)
            assertEquals("2026.12.19", savedPack.packVersion)
            assertEquals("epoch-mow-2026-12", savedPack.graphEpochId)
            assertEquals(4L, savedPack.totalRideableHexCount)
            assertTrue(savedPack.isDownloaded)
            assertTrue(savedPack.isHomePack)

            // AtlasMapViewModel reloaded and wired RegionPackHexIndexPort computed 2/4 = 0.5
            graph.atlasMapViewModel.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()
            val atlasState = graph.atlasMapViewModel.uiState.value
            assertEquals("ru-mow-moscow-center", atlasState.activeRegionPackId)
            assertEquals(2, atlasState.activeRegionPackUnlockedHexCount)
            assertEquals(0.5, atlasState.explorationProgressFraction, 1e-6)

            // Also verify direct byte-level progress callback fires incrementally (>1 update for >128KB payload)
            val byteUpdates = CopyOnWriteArrayList<Pair<Long, Long>>()
            val directPacksRoot = File(tempRoot, "direct_packs")
            val directAdapter = AndroidRegionPackDownloadAdapter(
                root = directPacksRoot,
                sources = mapOf("ru-mow-moscow-center" to "https://cdn.traverse.test/packs/ru-mow-moscow-center"),
                transport = transport,
                onByteProgress = { downloaded, total -> byteUpdates.add(downloaded to total) },
            )
            val directResult = directAdapter.resumeDownload("ru-mow-moscow-center")
            assertTrue(directResult.isComplete)
            assertNotNull(directResult.installedMetadata)
            assertEquals("InstalledRegionPackMetadata(<redacted>)", directResult.installedMetadata.toString())
            assertTrue(byteUpdates.size >= 3, "Expected incremental byte progress updates, got ${byteUpdates.size}")
            val expectedArtifactBytes = (basemapBytes.size + routingBytes.size + hexIndexBytes.size).toLong()
            assertEquals(expectedArtifactBytes to expectedArtifactBytes, byteUpdates.last())

            graph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun deduplicatesConcurrentStartOrResumeAndDetectsPreinstalledPackOnColdRestart() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-pr1-coordinator-dedup-test").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(99))
            val paths = TraVerseStoragePaths(
                mainDbFile = File(tempRoot, "storage/main.sqlite"),
                healthKitDbFile = File(tempRoot, "healthkit/hk.sqlite"),
                cacheDbFile = File(tempRoot, "cache/unlocked_hexes.sqlite"),
                walDirectory = File(tempRoot, "wal"),
                importCheckpointsFile = File(tempRoot, "import_checkpoints/checkpoints.tsv"),
                diagnosticsDirectory = File(tempRoot, "diagnostics"),
            )
            paths.mainDbFile.parentFile?.mkdirs()
            paths.healthKitDbFile.parentFile?.mkdirs()
            paths.cacheDbFile.parentFile?.mkdirs()
            paths.walDirectory.mkdirs()

            val bundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
            )
            val regionPacksRoot = File(tempRoot, "region_packs")
            val catalogClient = RegionPackCatalogClient(
                baseUrl = null,
                cacheFile = File(regionPacksRoot, ".catalog-cache.json"),
            )
            val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
            var downloadCalls = 0
            var reloadCalls = 0
            val coordinator = RegionPackInstallCoordinator(
                regionPacksRoot = regionPacksRoot,
                defaultPackId = "ru-mow-moscow-center",
                catalogClient = catalogClient,
                downloadPack = { packId ->
                    downloadCalls++
                    gate.await()
                    val packDir = File(regionPacksRoot, packId).apply { mkdirs() }
                    val bm = "bm".toByteArray()
                    val rt = "rt".toByteArray()
                    val hx = buildRawTvhxPayload(listOf(0x8a11aa688007fffL to 140.toShort()))
                    val manifest = buildFullManifestBytes(
                        packId = packId,
                        packVersion = "2026.12.19",
                        graphEpochId = "epoch-dedup",
                        basemap = bm,
                        routing = rt,
                        hexIndex = hx,
                        hexCount = 1,
                    )
                    File(packDir, "basemap.pmtiles").writeBytes(bm)
                    File(packDir, "routing.tar").writeBytes(rt)
                    File(packDir, "hex_index.bin.zst").writeBytes(hx)
                    File(packDir, "manifest.json").writeBytes(manifest)
                    RegionPackDownloadResult(
                        progressFraction = 1.0,
                        isComplete = true,
                        installedMetadata = RegionPackManifestParser.parseInstalledDirectory(packDir),
                    )
                },
                storage = bundle.repository,
                clock = clock,
                redactor = com.traverse.adapters.redactor.TraVerseRedactor(),
                scope = CoroutineScope(dispatcher),
                onAtlasReload = { reloadCalls++ },
            )

            val job1 = coordinator.startOrResume("ru-mow-moscow-center")
            val job2 = coordinator.startOrResume("ru-mow-moscow-center")
            assertTrue(job1 === job2, "Concurrent startOrResume must reuse the active Job")
            assertTrue(coordinator.uiState.value is RegionPackDownloadUiState.Downloading)

            gate.complete(Unit)
            advanceUntilIdle()
            job1.join()
            assertEquals(1, downloadCalls)
            assertEquals(1, reloadCalls)
            assertTrue(coordinator.uiState.value is RegionPackDownloadUiState.Installed)

            // Cold restart against the same regionPacksRoot immediately initializes as Installed
            val restartedCoordinator = RegionPackInstallCoordinator(
                regionPacksRoot = regionPacksRoot,
                defaultPackId = "ru-mow-moscow-center",
                catalogClient = catalogClient,
                downloadPack = { error("Should not re-download preinstalled pack") },
                storage = bundle.repository,
                clock = clock,
                redactor = com.traverse.adapters.redactor.TraVerseRedactor(),
                scope = CoroutineScope(dispatcher),
                onAtlasReload = {},
            )
            val restartedState = restartedCoordinator.uiState.value
            assertTrue(restartedState is RegionPackDownloadUiState.Installed)
            assertNotNull(restartedState.bbox)

            bundle.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun deferToWifiCancelsActiveDownloadWithoutSpuriousErrorAndAllowsLaterResume() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-pr1-defer-wifi-test").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = Clock { 1_770_000_000_000L }
            val paths = TraVerseStoragePaths(
                mainDbFile = File(tempRoot, "storage/main.sqlite"),
                healthKitDbFile = File(tempRoot, "healthkit/hk.sqlite"),
                cacheDbFile = File(tempRoot, "cache/unlocked_hexes.sqlite"),
                walDirectory = File(tempRoot, "wal"),
                importCheckpointsFile = File(tempRoot, "import_checkpoints/checkpoints.tsv"),
                diagnosticsDirectory = File(tempRoot, "diagnostics"),
            )
            paths.mainDbFile.parentFile?.mkdirs()
            paths.healthKitDbFile.parentFile?.mkdirs()
            paths.cacheDbFile.parentFile?.mkdirs()
            paths.walDirectory.mkdirs()

            val bundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
            )
            val regionPacksRoot = File(tempRoot, "region_packs")
            val catalogClient = RegionPackCatalogClient(
                baseUrl = null,
                cacheFile = File(regionPacksRoot, ".catalog-cache.json"),
            )
            val firstAttemptStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
            val firstAttemptGate = kotlinx.coroutines.CompletableDeferred<Unit>()
            var attemptCount = 0
            var cancelledObserved = false
            val coordinator = RegionPackInstallCoordinator(
                regionPacksRoot = regionPacksRoot,
                defaultPackId = "ru-mow-moscow-center",
                catalogClient = catalogClient,
                downloadPack = { packId ->
                    attemptCount++
                    if (attemptCount == 1) {
                        firstAttemptStarted.complete(Unit)
                        try {
                            firstAttemptGate.await()
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            cancelledObserved = true
                            throw cancelled
                        }
                    }
                    val packDir = File(regionPacksRoot, packId).apply { mkdirs() }
                    val bm = "bm".toByteArray()
                    val rt = "rt".toByteArray()
                    val hx = buildRawTvhxPayload(listOf(0x8a11aa688007fffL to 140.toShort()))
                    val manifest = buildFullManifestBytes(
                        packId = packId,
                        packVersion = "2026.12.19",
                        graphEpochId = "epoch-wifi",
                        basemap = bm,
                        routing = rt,
                        hexIndex = hx,
                        hexCount = 1,
                    )
                    File(packDir, "basemap.pmtiles").writeBytes(bm)
                    File(packDir, "routing.tar").writeBytes(rt)
                    File(packDir, "hex_index.bin.zst").writeBytes(hx)
                    File(packDir, "manifest.json").writeBytes(manifest)
                    RegionPackDownloadResult(
                        progressFraction = 1.0,
                        isComplete = true,
                        installedMetadata = RegionPackManifestParser.parseInstalledDirectory(packDir),
                    )
                },
                storage = bundle.repository,
                clock = clock,
                redactor = com.traverse.adapters.redactor.TraVerseRedactor(),
                scope = CoroutineScope(dispatcher),
                onAtlasReload = {},
            )

            val job = coordinator.startOrResume("ru-mow-moscow-center")
            testScheduler.runCurrent()
            assertTrue(firstAttemptStarted.isCompleted)
            assertTrue(coordinator.uiState.value is RegionPackDownloadUiState.Downloading)

            coordinator.deferToWifi()
            advanceUntilIdle()

            assertTrue(job.isCancelled, "deferToWifi must cancel the active download Job")
            assertTrue(cancelledObserved, "In-flight download coroutine must receive cancellation")
            assertEquals(RegionPackDownloadUiState.Idle, coordinator.uiState.value)

            // Stale byte-progress callback after deferToWifi must not revert state from Idle to Downloading
            coordinator.onByteProgress(1024L, 4096L)
            assertEquals(RegionPackDownloadUiState.Idle, coordinator.uiState.value)

            // Later resume starts cleanly and completes installation
            val resumedJob = coordinator.startOrResume("ru-mow-moscow-center")
            advanceUntilIdle()
            resumedJob.join()
            assertEquals(2, attemptCount)
            assertTrue(coordinator.uiState.value is RegionPackDownloadUiState.Installed)

            bundle.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun manifestParserExcludesRoutingTarZstFromSizeBytesAndParsesNumericAndStringTileIds() {
        val manifestJson = """
            {
              "schema_version": 1,
              "pack_id": "ru-mow-moscow-center",
              "pack_version": "2026.12.19",
              "graph_epoch_id": "epoch-live-r2",
              "hex_denominator_version": 1,
              "owned_l2_tile_ids": [838950, 840390, "2/000/123", true, false, null, "", {"bad": 1}, [42]],
              "artifacts": {
                "basemap_pmtiles": {
                  "filename": "basemap.pmtiles",
                  "bytes": 1000,
                  "sha256": "${"a".repeat(64)}"
                },
                "routing_tar": {
                  "filename": "routing.tar",
                  "bytes": 2000,
                  "sha256": "${"b".repeat(64)}"
                },
                "hex_index_bin_zst": {
                  "filename": "hex_index.bin.zst",
                  "bytes": 300,
                  "sha256": "${"c".repeat(64)}",
                  "hex_count": 42
                },
                "routing_tar_zst": {
                  "filename": "routing.tar.zst",
                  "bytes": 999999,
                  "sha256": "${"d".repeat(64)}"
                }
              }
            }
        """.trimIndent()
        val manifestBytes = manifestJson.toByteArray(Charsets.UTF_8)
        val manifestObj = kotlinx.serialization.json.Json.parseToJsonElement(manifestJson) as kotlinx.serialization.json.JsonObject

        val metadata = RegionPackManifestParser.parseFromManifestObject(
            manifestObj = manifestObj,
            packDirectory = File("/tmp/ru-mow-moscow-center"),
            manifestByteSize = manifestBytes.size.toLong(),
        )

        assertEquals(
            listOf("838950", "840390", "2/000/123"),
            metadata.valhallaTileIds,
            "owned_l2_tile_ids must accept both numeric and string primitives while ignoring invalid items",
        )
        assertEquals(
            1000L + 2000L + 300L + manifestBytes.size.toLong(),
            metadata.sizeBytes,
            "sizeBytes must sum only downloaded artifacts + manifest, excluding un-downloaded routing_tar_zst",
        )
        assertEquals(42L, metadata.totalRideableHexCount)
    }

    @Test
    fun projectsOnboardingDownloadCardAndEnforcesPermissionGatedMapCameraPolicy() {
        val emptyAtlas = AtlasDisplayProjection(
            unlockedHexCount = 0,
            explorationPercent = 0,
            districtProgressValue = "0% · 0 ГЕКС",
            activePackName = "Нет загруженного пака",
            activePackSummary = "Загрузите Region Pack",
            activePackSizeMb = 0,
            isOffline = false,
            isColdStart = true,
            isRoutingInProgress = false,
            errorMessage = null,
        )

        val downloadingCard = projectOnboardingDownloadCard(
            atlas = emptyAtlas,
            downloadState = RegionPackDownloadUiState.Downloading(
                downloadedBytes = 12L * 1024L * 1024L,
                totalBytes = 48L * 1024L * 1024L,
                fraction = 0.25,
            ),
            catalogPackName = "Москва · Центр",
            catalogTotalBytes = 48L * 1024L * 1024L,
        )
        assertEquals(TvDownloadRowState.Downloading, downloadingCard.state)
        assertEquals("25%", downloadingCard.actionLabel)
        assertEquals("12 МБ из 48 МБ · 25%", downloadingCard.subtitle)
        assertFalse(downloadingCard.subtitle.contains("46 МБ"))
        assertFalse(downloadingCard.isActionClickable)

        val installedCard = projectOnboardingDownloadCard(
            atlas = emptyAtlas.copy(activePackName = "Москва · Центр", activePackSizeMb = 48),
            downloadState = RegionPackDownloadUiState.Installed(File("/tmp/pack"), null),
        )
        assertEquals(TvDownloadRowState.Installed, installedCard.state)
        assertEquals("Готово", installedCard.actionLabel)
        assertEquals(1f, installedCard.progress)

        val failedCard = projectOnboardingDownloadCard(
            atlas = emptyAtlas,
            downloadState = RegionPackDownloadUiState.Failed("Сеть прервана", lastFraction = 0.4),
            catalogPackName = "Москва · Центр",
        )
        assertEquals(TvDownloadRowState.OfflineError, failedCard.state)
        assertEquals("Повторить", failedCard.actionLabel)
        assertTrue(failedCard.isActionClickable)

        // Permission-gated LocationComponent policy: NEVER activate without permission
        assertFalse(LiveMapCameraPolicy.shouldActivateLocationComponent(hasLocationPermission = false, isStyleLoaded = true))
        assertFalse(LiveMapCameraPolicy.shouldActivateLocationComponent(hasLocationPermission = true, isStyleLoaded = false))
        assertTrue(LiveMapCameraPolicy.shouldActivateLocationComponent(hasLocationPermission = true, isStyleLoaded = true))

        // Recenter policy: user fix when permitted, else installed pack bbox center, else fallback
        val packBBox = RegionPackCatalogBBox(minLon = 37.4, minLat = 55.6, maxLon = 37.8, maxLat = 55.8)
        val userFix = GeoCoordinate(55.7512, 37.6184)
        assertEquals(
            userFix,
            LiveMapCameraPolicy.resolveRecenterTarget(
                hasLocationPermission = true,
                lastKnownUserLocation = userFix,
                installedPackBBox = packBBox,
            ),
        )
        val bboxCenter = LiveMapCameraPolicy.resolveRecenterTarget(
            hasLocationPermission = false,
            lastKnownUserLocation = userFix,
            installedPackBBox = packBBox,
        )
        assertEquals(55.7, bboxCenter.latDeg, 1e-6)
        assertEquals(37.6, bboxCenter.lonDeg, 1e-6)
        assertNotEquals(userFix, bboxCenter)
        assertEquals(
            LiveMapCameraPolicy.DEFAULT_FALLBACK_CENTER,
            LiveMapCameraPolicy.resolveRecenterTarget(
                hasLocationPermission = false,
                lastKnownUserLocation = null,
                installedPackBBox = null,
            ),
        )
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun buildFullManifestBytes(
        packId: String,
        packVersion: String,
        graphEpochId: String,
        basemap: ByteArray,
        routing: ByteArray,
        hexIndex: ByteArray,
        hexCount: Int,
    ): ByteArray = """
        {
          "schema_version": 1,
          "pack_id": "$packId",
          "pack_version": "$packVersion",
          "graph_epoch_id": "$graphEpochId",
          "hex_denominator_version": 1,
          "bbox": {
            "min_lon": 37.5,
            "min_lat": 55.6,
            "max_lon": 37.7,
            "max_lat": 55.8
          },
          "owned_l2_tile_ids": ["2/000/123"],
          "artifacts": {
            "basemap_pmtiles": {
              "filename": "basemap.pmtiles",
              "bytes": ${basemap.size},
              "sha256": "${sha256Hex(basemap)}"
            },
            "routing_tar": {
              "filename": "routing.tar",
              "bytes": ${routing.size},
              "sha256": "${sha256Hex(routing)}"
            },
            "hex_index_bin_zst": {
              "filename": "hex_index.bin.zst",
              "bytes": ${hexIndex.size},
              "sha256": "${sha256Hex(hexIndex)}",
              "hex_count": $hexCount
            }
          }
        }
    """.trimIndent().toByteArray(Charsets.UTF_8)

    private fun buildCatalogBytes(
        packId: String,
        displayName: String,
        manifestBytes: ByteArray,
        totalBytes: Long,
        hexCount: Int,
    ): ByteArray = """
        {
          "schema_version": 1,
          "generated_at": "2026-12-19T09:00:00Z",
          "packs": [
            {
              "pack_id": "$packId",
              "display_name": "$displayName",
              "bbox": {
                "min_lon": 37.5,
                "min_lat": 55.6,
                "max_lon": 37.7,
                "max_lat": 55.8
              },
              "total_bytes": $totalBytes,
              "hex_count": $hexCount,
              "manifest_path": "packs/$packId/2026.12.19/manifest.json",
              "manifest_sha256": "${sha256Hex(manifestBytes)}",
              "epoch": "epoch-mow-2026-12"
            }
          ]
        }
    """.trimIndent().toByteArray(Charsets.UTF_8)

    private fun buildRawTvhxPayload(entries: List<Pair<Long, Short>>): ByteArray {
        val sorted = entries.sortedWith { a, b -> java.lang.Long.compareUnsigned(a.first, b.first) }
        val body = ByteBuffer.allocate(sorted.size * 12).order(ByteOrder.LITTLE_ENDIAN)
        for ((h3, elev) in sorted) {
            body.putLong(h3)
            body.putShort(elev)
            body.put(1)
            body.put(1)
        }
        val bodyBytes = body.array()
        val crc = CRC32().apply { update(bodyBytes) }.value
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        header.put('T'.code.toByte())
        header.put('V'.code.toByte())
        header.put('H'.code.toByte())
        header.put('X'.code.toByte())
        header.putShort(1)
        header.put(10)
        header.put(0)
        header.putInt(sorted.size)
        header.putShort(140)
        header.putShort(155)
        header.putInt(14750)
        header.putInt(crc.toInt())
        return header.array() + bodyBytes
    }

    private object StubRecBridge : NativeRecordingBridge {
        override fun abiVersion(): Int = 1
        override fun h3PinMajor(): Int = 4
        override fun openWal(path: String): Long = 1L
        override fun appendFix(walHandle: Long, fix: NativeGpsFix): TvRecStatus = TvRecStatus.OK
        override fun recoverWal(path: String, gapBreakMs: Long): NativeWalRecovery =
            NativeWalRecovery(TvRecStatus.OK, emptyList(), 0, false)
        override fun closeWal(walHandle: Long): TvRecStatus = TvRecStatus.OK
        override fun clipCircles(
            points: List<NativeGpsFix>,
            circles: List<NativeClipCircle>,
            minTrimMeters: Double,
            maxTrimMeters: Double,
            seed: Long,
        ): NativeClipResult = NativeClipResult(TvRecStatus.OK, emptyList(), 0, 0.0)
    }

    private object StubRouteBridge : NativeRoutingBridge {
        override fun abiVersion(): Int = 1
        override fun openActor(tilesTarPath: String): Long = 1L
        override fun closeActor(actorHandle: Long) = Unit
        override fun workerStackSize(actorHandle: Long): Long = 16L * 1024L * 1024L
        override fun route(
            actorHandle: Long,
            waypoints: List<GeoCoordinate>,
            searchCutoffMeters: Double,
            stepsFactor: Double,
        ): NativeRouteResponse = NativeRouteResponse(
            status = TvRouteStatus.OK,
            distanceMeters = 0.0,
            durationSeconds = 0.0,
            maxSnapDistanceMeters = 0.0,
            tilesTraversed = 0,
            polyline6 = "",
        )
    }

    private object StubFogBridge : NativeFogPrepBridge {
        override fun abiVersion(): Int = 1
        override fun h3PinMajor(): Int = 4
        override fun create(): Long = 1L
        override fun destroy(handle: Long) = Unit
        override fun setExploredCells(handle: Long, cells: List<NativeFogCellInput>): TvFogStatus = TvFogStatus.OK
        override fun setCorridors(handle: Long, points: List<NativeFogCorridorPoint>): TvFogStatus = TvFogStatus.OK
        override fun submitViewport(handle: Long, viewport: NativeFogViewport): TvFogStatus = TvFogStatus.OK
        override fun acquireLatest(handle: Long): NativeFogGeometry = NativeFogGeometry(status = TvFogStatus.OK)
        override fun waitLatest(handle: Long, minGenerationId: Long, timeoutMs: Int): NativeFogGeometry =
            NativeFogGeometry(status = TvFogStatus.OK)
        override fun prepareSync(handle: Long, viewport: NativeFogViewport): NativeFogGeometry =
            NativeFogGeometry(status = TvFogStatus.OK, generationId = viewport.generationId)
        override fun releaseBuffer(handle: Long, slotIndex: Int) = Unit
    }
}
