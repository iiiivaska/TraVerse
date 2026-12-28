package com.traverse.presentation.packs

import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SavedRoute
import com.traverse.domain.model.SavedRouteSource
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import com.traverse.domain.packs.CameraRegionContext
import com.traverse.domain.packs.RegionGroup
import com.traverse.domain.quest.ExactWaypointRoutePlanner
import com.traverse.domain.quest.RegionBBox
import com.traverse.domain.quest.WaypointEditOutcome
import com.traverse.domain.search.GazetteerEntry
import com.traverse.domain.search.GazetteerKind
import com.traverse.domain.search.PackGazetteerSource
import com.traverse.presentation.atlas.AtlasMapIntent
import com.traverse.presentation.atlas.AtlasMapViewModel
import com.traverse.presentation.atlas.InMemoryRegionPackHexIndex
import com.traverse.presentation.atlas.InMemorySavedRouteLibraryPort
import com.traverse.presentation.atlas.MultiPackGazetteerPort
import com.traverse.presentation.testsupport.FakeClock
import com.traverse.presentation.testsupport.FakeRedactorPort
import com.traverse.presentation.testsupport.FakeRoutingEnginePort
import com.traverse.presentation.testsupport.FakeStoragePort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WorldMultiPackPresentationJvmTest {
    private val moscowBBox = RegionBBox(minLat = 55.57, maxLat = 55.92, minLon = 37.32, maxLon = 37.88)
    private val moscowRegionBBox = RegionBBox(minLat = 54.25, maxLat = 56.95, minLon = 35.15, maxLon = 40.25)
    private val kazanBBox = RegionBBox(minLat = 54.75, maxLat = 56.50, minLon = 48.25, maxLon = 53.50)
    private val belgorodOrelBBox = RegionBBox(minLat = 50.20, maxLat = 53.50, minLon = 33.50, maxLon = 39.20)
    private val minskBBox = RegionBBox(minLat = 53.80, maxLat = 53.99, minLon = 27.32, maxLon = 27.74)

    private fun multiRegionCatalog(): List<RegionPackCatalogDescriptor> = listOf(
        RegionPackCatalogDescriptor(
            packId = "ru-mow-moscow",
            displayName = "Москва",
            sizeBytes = 96_000_000L,
            totalRideableHexCount = 80_000L,
            minLatDeg = moscowBBox.minLat,
            maxLatDeg = moscowBBox.maxLat,
            minLonDeg = moscowBBox.minLon,
            maxLonDeg = moscowBBox.maxLon,
        ),
        RegionPackCatalogDescriptor(
            packId = "ru-mos-region",
            displayName = "Москва и Подмосковье",
            sizeBytes = 333_000_000L,
            totalRideableHexCount = 400_000L,
            minLatDeg = moscowRegionBBox.minLat,
            maxLatDeg = moscowRegionBBox.maxLat,
            minLonDeg = moscowRegionBBox.minLon,
            maxLonDeg = moscowRegionBBox.maxLon,
        ),
        RegionPackCatalogDescriptor(
            packId = "ru-bel-kursk-bryansk",
            displayName = "Белгород, Курск, Брянск и Орёл",
            sizeBytes = 120_000_000L,
            totalRideableHexCount = 110_000L,
            minLatDeg = belgorodOrelBBox.minLat,
            maxLatDeg = belgorodOrelBBox.maxLat,
            minLonDeg = belgorodOrelBBox.minLon,
            maxLonDeg = belgorodOrelBBox.maxLon,
        ),
        RegionPackCatalogDescriptor(
            packId = "ru-ta-kazan",
            displayName = "Казань и Татарстан",
            sizeBytes = 156_000_000L,
            totalRideableHexCount = 140_000L,
            minLatDeg = kazanBBox.minLat,
            maxLatDeg = kazanBBox.maxLat,
            minLonDeg = kazanBBox.minLon,
            maxLonDeg = kazanBBox.maxLon,
        ),
        RegionPackCatalogDescriptor(
            packId = "by-hm-minsk",
            displayName = "Минск",
            sizeBytes = 63_000_000L,
            totalRideableHexCount = 31_646L,
            minLatDeg = minskBBox.minLat,
            maxLatDeg = minskBBox.maxLat,
            minLonDeg = minskBBox.minLon,
            maxLonDeg = minskBBox.maxLon,
        ),
    )

    private fun fakeTransferPort(catalog: List<RegionPackCatalogDescriptor>): RegionPackTransferPort =
        object : RegionPackTransferPort {
            override suspend fun loadCatalog(): List<RegionPackCatalogDescriptor> = catalog
            override suspend fun downloadPack(
                packId: String,
                onProgress: (Double) -> Unit,
            ): RegionPackDownloadOutcome {
                onProgress(1.0)
                val desc = catalog.first { it.packId == packId }
                return RegionPackDownloadOutcome.Installed(
                    RegionPack(
                        packId = desc.packId,
                        name = desc.displayName,
                        packVersion = desc.packVersion,
                        graphEpochId = desc.graphEpochId,
                        hexDenominatorVersion = 1,
                        valhallaTileIds = emptyList(),
                        totalRideableHexCount = desc.totalRideableHexCount,
                        sizeBytes = desc.sizeBytes,
                        isDownloaded = true,
                        downloadedAtMs = 1_760_000_000_000L,
                    ),
                )
            }

            override suspend fun deletePackFiles(packId: String): Boolean = true
        }

    @Test
    fun packManagerSupportsSearchYoNormalizationGroupingNearbyFocusFlyToAndNestedHint() = runTest {
        val clock = FakeClock(1_760_000_000_000L)
        val storage = FakeStoragePort().apply {
            entitlementState = PersistedEntitlementState(
                planType = PlanType.PRO_ANNUAL,
                paidThroughEpochMs = clock.currentMs + 365L * EntitlementEngine.DAY_MS,
                lastVerifiedOnlineEpochMs = clock.currentMs,
                maxSeenWallClockMs = clock.currentMs,
            )
        }
        val catalog = multiRegionCatalog()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = RegionPackManagerViewModel(
                storagePort = storage,
                transferPort = fakeTransferPort(catalog),
                entitlementEngine = EntitlementEngine(clock),
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            val effects = mutableListOf<RegionPackManagerEffect>()
            val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.effects.collect { effects += it }
            }

            vm.onIntent(
                RegionPackManagerIntent.Load(
                    catalogPacks = catalog,
                    referenceCoordinate = GeoCoordinate(latDeg = 55.7558, lonDeg = 37.6173),
                ),
            )
            advanceUntilIdle()

            // Before downloading, groupedAvailablePacks contains CFO, PFO, BELARUS in canonical order.
            assertEquals(
                listOf(RegionGroup.CFO, RegionGroup.PFO, RegionGroup.BELARUS),
                vm.uiState.value.groupedAvailablePacks.map { it.group },
            )
            // Nearby section surfaces packs near Moscow (<= 3), starting with Moscow city (0 km).
            assertTrue(vm.uiState.value.nearbyAvailablePacks.isNotEmpty())
            assertEquals("ru-mow-moscow", vm.uiState.value.nearbyAvailablePacks.first().packId)

            // Install both ru-mow-moscow and ru-mos-region (Pro unlimited).
            vm.onIntent(RegionPackManagerIntent.DownloadPack("ru-mow-moscow"))
            advanceUntilIdle()
            vm.onIntent(RegionPackManagerIntent.DownloadPack("ru-mos-region"))
            advanceUntilIdle()

            assertEquals(2, vm.uiState.value.downloadedPacks.size)
            assertEquals(96_000_000L + 333_000_000L, vm.uiState.value.downloadedTotalSizeBytes)

            // Smart nested space-saving hint: ru-mow-moscow is completely covered by ru-mos-region!
            val moscowItem = vm.uiState.value.downloadedPacks.first { it.packId == "ru-mow-moscow" }
            val mosRegionItem = vm.uiState.value.downloadedPacks.first { it.packId == "ru-mos-region" }
            assertEquals("Москва и Подмосковье", moscowItem.coveredByPackName)
            assertNull(mosRegionItem.coveredByPackName)

            // Search ё -> е normalization: "орел" matches "Белгород, Курск, Брянск и Орёл".
            vm.onIntent(RegionPackManagerIntent.UpdateSearchQuery("орел"))
            assertEquals(1, vm.uiState.value.groupedAvailablePacks.size)
            assertEquals("ru-bel-kursk-bryansk", vm.uiState.value.groupedAvailablePacks[0].packs[0].packId)

            // Search by Federal District title: "приволжский" matches Kazan (PFO).
            vm.onIntent(RegionPackManagerIntent.UpdateSearchQuery("приволжский"))
            assertEquals(listOf(RegionGroup.PFO), vm.uiState.value.groupedAvailablePacks.map { it.group })
            assertEquals("ru-ta-kazan", vm.uiState.value.groupedAvailablePacks[0].packs[0].packId)

            // Clear search restores all available groups.
            vm.onIntent(RegionPackManagerIntent.UpdateSearchQuery(""))
            assertEquals(3, vm.uiState.value.groupedAvailablePacks.size)

            // FocusRegionOnMap emits FlyToRegion with packId and bbox.
            vm.onIntent(RegionPackManagerIntent.FocusRegionOnMap("ru-mow-moscow"))
            advanceUntilIdle()
            val flyEffect = effects.filterIsInstance<RegionPackManagerEffect.FlyToRegion>().lastOrNull()
            assertNotNull(flyEffect)
            assertEquals("ru-mow-moscow", flyEffect.packId)
            assertEquals(moscowBBox, flyEffect.bbox)

            // ADR-006 redacted toString checks on presentation models and search intents.
            val stateStr = vm.uiState.value.toString()
            assertFalse(stateStr.contains("55.7558"))
            assertFalse(flyEffect.toString().contains("55.57"))
            assertFalse(moscowItem.toString().contains("Москва"))
            assertFalse(catalog.first().toString().contains("55.57"))
            val packSearchIntent = RegionPackManagerIntent.UpdateSearchQuery("мой домашний адрес")
            assertEquals("RegionPackManagerIntent.UpdateSearchQuery(<redacted>)", packSearchIntent.toString())
            assertFalse(packSearchIntent.toString().contains("домашний"))
            val atlasSearchIntent = AtlasMapIntent.UpdateSearchQuery(
                query = "мой домашний адрес",
                cameraCenter = GeoCoordinate(55.7558, 37.6173),
            )
            assertEquals("AtlasMapIntent.UpdateSearchQuery(<redacted>)", atlasSearchIntent.toString())
            assertFalse(atlasSearchIntent.toString().contains("домашний"))
            assertFalse(atlasSearchIntent.toString().contains("55.7558"))

            collectJob.cancel()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun canonicalMoscowCenterFallbackBBoxRejectsOutsideCoordinateOfflineWithoutCatalog() = runTest {
        val clock = FakeClock(1_760_000_000_000L)
        val rng = Random(123)
        val riderId = UuidV7.generate(clock.currentMs, rng)
        val storage = FakeStoragePort().apply {
            regionPacks["ru-mow-moscow-center"] = RegionPack(
                packId = "ru-mow-moscow-center",
                name = "Москва · Центр",
                packVersion = "v1",
                graphEpochId = "epoch-moscow-center",
                hexDenominatorVersion = 1,
                valhallaTileIds = emptyList(),
                totalRideableHexCount = 6_730L,
                sizeBytes = 21_271_447L,
                isDownloaded = true,
                isHomePack = true,
            )
        }
        val outsideCenterCoord = GeoCoordinate(latDeg = 55.80, lonDeg = 37.70)
        val centerBBox = assertNotNull(RegionPackDisplayNames.knownBBoxOrNull("ru-mow-moscow-center"))
        assertEquals(RegionBBox(minLat = 55.70, maxLat = 55.79, minLon = 37.52, maxLon = 37.68), centerBBox)
        assertEquals(
            RegionBBox(minLat = 55.57, maxLat = 55.92, minLon = 37.32, maxLon = 37.88),
            RegionPackDisplayNames.knownBBoxOrNull("ru-mow-moscow"),
        )
        assertEquals(
            WaypointEditOutcome.OutsideRegionPack,
            ExactWaypointRoutePlanner.tapMap(
                tap = outsideCenterCoord,
                current = emptyList(),
                installedPackBBoxes = listOf(centerBBox),
                nextId = { UuidV7.generate(clock.currentMs + 1, rng) },
            ),
        )

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(
                riderId = riderId,
                storagePort = storage,
                routingEngine = FakeRoutingEnginePort(),
                redactor = FakeRedactorPort(),
                scope = scope,
                clock = clock,
            )
            // Offline boot with NO UpdateCatalogPacks call -> relies strictly on canonical knownBBoxOrNull!
            vm.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()

            // (55.80, 37.70) is outside canonical moscow-center [55.70..55.79, 37.52..37.68] -> WorldOverview!
            vm.onIntent(AtlasMapIntent.UpdateViewportContext(55.80, 37.70, zoom = 11.0))
            assertIs<CameraRegionContext.WorldOverview>(vm.uiState.value.cameraContext)

            // Route planner also rejects (55.80, 37.70) as OutsideRegionPack!
            vm.onIntent(AtlasMapIntent.EnterExactRouteBuilder)
            vm.onIntent(AtlasMapIntent.TapMapForExactWaypoint(coordinate = outsideCenterCoord))
            assertTrue(vm.uiState.value.exactWaypoints.isEmpty())
            assertEquals(
                com.traverse.presentation.atlas.ManualRouteBuilderStatus.OUTSIDE_REGION_PACK,
                vm.uiState.value.manualRouteBuilderStatus,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun multiPackGazetteerCacheInvalidatesOnPackInstallAndDeleteOnNextOpenSearch() = runTest {
        val clock = FakeClock(1_760_000_000_000L)
        val rng = Random(321)
        val riderId = UuidV7.generate(clock.currentMs, rng)
        val storage = FakeStoragePort().apply {
            regionPacks["ru-mow-moscow"] = RegionPack(
                packId = "ru-mow-moscow",
                name = "Москва",
                packVersion = "v1",
                graphEpochId = "epoch-cfo",
                hexDenominatorVersion = 1,
                valhallaTileIds = emptyList(),
                totalRideableHexCount = 80_547L,
                sizeBytes = 96_000_000L,
                isDownloaded = true,
                isHomePack = true,
            )
        }
        val sourcesByPackId = mapOf(
            "ru-mow-moscow" to PackGazetteerSource(
                packId = "ru-mow-moscow",
                regionLabel = "Москва",
                bbox = moscowBBox,
                entries = listOf(
                    GazetteerEntry(GazetteerKind.PLACE_CITY, GeoCoordinate(55.7558, 37.6173), "Москва"),
                ),
            ),
            "by-hm-minsk" to PackGazetteerSource(
                packId = "by-hm-minsk",
                regionLabel = "Минск",
                bbox = minskBBox,
                entries = listOf(
                    GazetteerEntry(GazetteerKind.PLACE_CITY, GeoCoordinate(53.9006, 27.5590), "Минск"),
                ),
            ),
        )
        var loadCalls = 0
        val dynamicPort = MultiPackGazetteerPort { downloadedIds, _ ->
            loadCalls++
            downloadedIds.mapNotNull { sourcesByPackId[it] }
        }

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(
                riderId = riderId,
                storagePort = storage,
                routingEngine = FakeRoutingEnginePort(),
                redactor = FakeRedactorPort(),
                scope = scope,
                clock = clock,
                multiPackGazetteerPort = dynamicPort,
            )
            vm.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()

            // 1. Initial OpenSearch with only Moscow installed.
            vm.onIntent(AtlasMapIntent.OpenSearch)
            advanceUntilIdle()
            assertEquals(1, loadCalls)
            assertEquals(1, vm.uiState.value.searchableRegionCount)
            vm.onIntent(AtlasMapIntent.UpdateSearchQuery("Минск"))
            assertTrue(vm.uiState.value.searchResults.isEmpty())

            // Re-opening search with unchanged pack set uses cache (0 extra port calls).
            vm.onIntent(AtlasMapIntent.CloseSearch)
            vm.onIntent(AtlasMapIntent.OpenSearch)
            advanceUntilIdle()
            assertEquals(1, loadCalls)

            // 2. Install Minsk -> Load -> next OpenSearch reloads and finds Minsk!
            storage.regionPacks["by-hm-minsk"] = RegionPack(
                packId = "by-hm-minsk",
                name = "Минск",
                packVersion = "v1",
                graphEpochId = "epoch-by",
                hexDenominatorVersion = 1,
                valhallaTileIds = emptyList(),
                totalRideableHexCount = 31_646L,
                sizeBytes = 63_000_000L,
                isDownloaded = true,
            )
            vm.onIntent(AtlasMapIntent.CloseSearch)
            vm.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()
            vm.onIntent(AtlasMapIntent.OpenSearch)
            advanceUntilIdle()
            assertEquals(2, loadCalls)
            assertEquals(2, vm.uiState.value.searchableRegionCount)
            vm.onIntent(AtlasMapIntent.UpdateSearchQuery("Минск"))
            assertEquals(1, vm.uiState.value.searchResults.size)

            // 3. Delete Moscow -> Load -> next OpenSearch drops Moscow while keeping Minsk!
            storage.regionPacks["ru-mow-moscow"] = storage.regionPacks["ru-mow-moscow"]!!.copy(isDownloaded = false)
            vm.onIntent(AtlasMapIntent.CloseSearch)
            vm.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()
            vm.onIntent(AtlasMapIntent.OpenSearch)
            advanceUntilIdle()
            assertEquals(3, loadCalls)
            assertEquals(1, vm.uiState.value.searchableRegionCount)
            vm.onIntent(AtlasMapIntent.UpdateSearchQuery("Москва"))
            assertTrue(vm.uiState.value.searchResults.isEmpty())
            vm.onIntent(AtlasMapIntent.UpdateSearchQuery("Минск"))
            assertEquals(1, vm.uiState.value.searchResults.size)

            // 4. Delete last remaining pack (Minsk) -> OpenSearch clears cache cleanly!
            storage.regionPacks["by-hm-minsk"] = storage.regionPacks["by-hm-minsk"]!!.copy(isDownloaded = false)
            vm.onIntent(AtlasMapIntent.CloseSearch)
            vm.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()
            vm.onIntent(AtlasMapIntent.OpenSearch)
            advanceUntilIdle()
            assertEquals(0, vm.uiState.value.searchableRegionCount)
            vm.onIntent(AtlasMapIntent.UpdateSearchQuery("Минск"))
            assertTrue(vm.uiState.value.searchResults.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun atlasMapViewModelResolvesCameraContextDismissesOfferSearchesMultiPackAndListsGlobalSavedRoutes() = runTest {
        val clock = FakeClock(1_760_000_000_000L)
        val rng = Random(99)
        val riderId = UuidV7.generate(clock.currentMs, rng)
        val moscowHex1 = HexId(0x8a11aa000000011L)
        val moscowHex2 = HexId(0x8a11aa000000012L)
        val minskHex1 = HexId(0x8a11aa000000021L)

        val rideId = UuidV7.generate(clock.currentMs, rng)
        val storage = FakeStoragePort().apply {
            rides[rideId] = Ride(
                id = rideId,
                riderId = riderId,
                title = "Multi-pack test ride",
                startedAtMs = clock.currentMs - 10_000L,
                endedAtMs = clock.currentMs,
                distanceMeters = 10_000.0,
                startH3Res8 = moscowHex1,
                unlockedHexIds = setOf(moscowHex1, moscowHex2, minskHex1),
                provenance = RideProvenance(SourceProvider.NATIVE_GPS),
            )
            regionPacks["ru-mow-moscow"] = RegionPack(
                packId = "ru-mow-moscow",
                name = "Москва",
                packVersion = "v1",
                graphEpochId = "epoch-cfo",
                hexDenominatorVersion = 1,
                valhallaTileIds = emptyList(),
                totalRideableHexCount = 100L,
                sizeBytes = 96_000_000L,
                isDownloaded = true,
                isHomePack = true,
            )
            regionPacks["by-hm-minsk"] = RegionPack(
                packId = "by-hm-minsk",
                name = "Минск",
                packVersion = "v1",
                graphEpochId = "epoch-by",
                hexDenominatorVersion = 1,
                valhallaTileIds = emptyList(),
                totalRideableHexCount = 50L,
                sizeBytes = 63_000_000L,
                isDownloaded = true,
            )
        }

        val savedLib = InMemorySavedRouteLibraryPort().apply {
            saveRoute(
                SavedRoute(
                    id = UuidV7.generate(clock.currentMs + 1, rng),
                    title = "Москва Набережные",
                    regionPackId = "ru-mow-moscow",
                    encodedPolyline6 = "_p~iF~ps|U_ulLnnqC",
                    waypoints = listOf(GeoCoordinate(55.75, 37.61), GeoCoordinate(55.76, 37.63)),
                    distanceMeters = 12_000.0,
                    elevationGainMeters = 80.0,
                    estimatedMinutes = 40,
                    source = SavedRouteSource.MANUAL,
                    createdAtMs = clock.currentMs + 1,
                ),
            )
            saveRoute(
                SavedRoute(
                    id = UuidV7.generate(clock.currentMs + 2, rng),
                    title = "Минск Свислочь",
                    regionPackId = "by-hm-minsk",
                    encodedPolyline6 = "_p~iF~ps|U_ulLnnqC",
                    waypoints = listOf(GeoCoordinate(53.90, 27.55), GeoCoordinate(53.91, 27.57)),
                    distanceMeters = 14_000.0,
                    elevationGainMeters = 60.0,
                    estimatedMinutes = 45,
                    source = SavedRouteSource.MANUAL,
                    createdAtMs = clock.currentMs + 2,
                ),
            )
        }

        val hexIndex = InMemoryRegionPackHexIndex(
            mapOf(
                "ru-mow-moscow" to setOf(moscowHex1, moscowHex2),
                "by-hm-minsk" to setOf(minskHex1),
            ),
        )

        val multiPackGazetteer = MultiPackGazetteerPort { _, _ ->
            listOf(
                PackGazetteerSource(
                    packId = "ru-mow-moscow",
                    regionLabel = "Москва",
                    bbox = moscowBBox,
                    entries = listOf(
                        GazetteerEntry(GazetteerKind.PLACE_CITY, GeoCoordinate(55.7558, 37.6173), "Москва"),
                        GazetteerEntry(GazetteerKind.PARK, GeoCoordinate(55.7298, 37.6010), "Парк Горького"),
                    ),
                ),
                PackGazetteerSource(
                    packId = "by-hm-minsk",
                    regionLabel = "Минск",
                    bbox = minskBBox,
                    entries = listOf(
                        GazetteerEntry(GazetteerKind.PLACE_CITY, GeoCoordinate(53.9006, 27.5590), "Минск"),
                    ),
                ),
            )
        }

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(
                riderId = riderId,
                storagePort = storage,
                routingEngine = FakeRoutingEnginePort(),
                redactor = FakeRedactorPort(),
                scope = scope,
                regionPackHexIndex = hexIndex,
                clock = clock,
                savedRouteLibrary = savedLib,
                multiPackGazetteerPort = multiPackGazetteer,
            )

            vm.onIntent(AtlasMapIntent.Load)
            vm.onIntent(AtlasMapIntent.UpdateCatalogPacks(multiRegionCatalog()))
            advanceUntilIdle()

            // Global savedRoutes includes routes from BOTH Moscow and Minsk regardless of activeRegionPackId!
            assertEquals(2, vm.uiState.value.savedRoutes.size)
            assertEquals(setOf("ru-mow-moscow", "by-hm-minsk"), vm.uiState.value.savedRoutes.map { it.regionPackId }.toSet())

            // z=4.0 -> WorldOverview with 3 global unlocked hexes and 2 downloaded packs.
            vm.onIntent(AtlasMapIntent.UpdateViewportContext(55.7558, 37.6173, zoom = 4.0))
            val overview = assertIs<CameraRegionContext.WorldOverview>(vm.uiState.value.cameraContext)
            assertEquals(3, overview.totalGlobalUnlockedHexCount)
            assertEquals(2, overview.downloadedPackCount)

            // z=10.5 over Moscow -> InstalledRegion with exact per-pack 2/100 = 2% (NOT 3/100!).
            vm.onIntent(AtlasMapIntent.UpdateViewportContext(55.7558, 37.6173, zoom = 10.5))
            val moscowCtx = assertIs<CameraRegionContext.InstalledRegion>(vm.uiState.value.cameraContext)
            assertEquals("ru-mow-moscow", moscowCtx.packId)
            assertEquals(2, moscowCtx.unlockedHexCountInPack)
            assertEquals(0.02, moscowCtx.unlockedFraction, 1e-6)

            // Hysteresis at z=6.8 after InstalledRegion keeps InstalledRegion.
            vm.onIntent(AtlasMapIntent.UpdateViewportContext(55.7558, 37.6173, zoom = 6.8))
            assertIs<CameraRegionContext.InstalledRegion>(vm.uiState.value.cameraContext)

            // Pan over undownloaded Kazan at z=9.5 -> UndownloadedCatalogRegion + activeInlinePackOffer!
            vm.onIntent(AtlasMapIntent.UpdateViewportContext(55.7961, 49.1064, zoom = 9.5))
            val kazanOffer = assertIs<CameraRegionContext.UndownloadedCatalogRegion>(vm.uiState.value.cameraContext)
            assertEquals("ru-ta-kazan", kazanOffer.packId)
            assertEquals(kazanOffer, vm.uiState.value.activeInlinePackOffer)

            // DismissInlinePackOffer hides inline chip for this session while keeping cameraContext intact.
            vm.onIntent(AtlasMapIntent.DismissInlinePackOffer("ru-ta-kazan"))
            assertNull(vm.uiState.value.activeInlinePackOffer)
            assertIs<CameraRegionContext.UndownloadedCatalogRegion>(vm.uiState.value.cameraContext)

            // Multi-pack gazetteer search finds Minsk from Moscow camera center!
            vm.onIntent(AtlasMapIntent.OpenSearch)
            advanceUntilIdle()
            assertEquals(2, vm.uiState.value.searchableRegionCount)
            vm.onIntent(AtlasMapIntent.UpdateSearchQuery("Минск", cameraCenter = GeoCoordinate(55.7558, 37.6173)))
            assertEquals(1, vm.uiState.value.searchResults.size)
            assertEquals("Минск", vm.uiState.value.searchResults[0].entry.regionLabel)

            // ADR-006 redacted toString checks on AtlasMap intents and state.
            val viewportIntent = AtlasMapIntent.UpdateViewportContext(55.7558, 37.6173, 12.0)
            assertFalse(viewportIntent.toString().contains("55.7558"))
            assertFalse(vm.uiState.value.toString().contains("55.7558"))
            assertFalse(vm.uiState.value.toString().contains("Минск"))
        } finally {
            scope.cancel()
        }
    }
}
