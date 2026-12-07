package com.traverse.presentation.atlas

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.Route
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import com.traverse.presentation.testsupport.FakeRedactorPort
import com.traverse.presentation.testsupport.FakeRoutingEnginePort
import com.traverse.presentation.testsupport.FakeStoragePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AtlasMapViewModelTest {
    private val riderId = UuidV7.generate(1_700_000_000_000L)

    @Test
    fun constructionDoesNotAutoLaunchStorageReads() = runTest {
        var reads = 0
        val storage = FakeStoragePort().apply { onGetLiveUnlockedHexes = { reads++ } }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            AtlasMapViewModel(
                riderId = riderId,
                storagePort = storage,
                routingEngine = FakeRoutingEnginePort(),
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            advanceUntilIdle()
            assertEquals(0, reads)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun loadPopulatesTerritoryProgressAndSelectsHomeRegionPack() = runTest {
        val storage = FakeStoragePort()
        storage.saveRegionPack(
            RegionPack(
                packId = "eu-alps",
                name = "Alps",
                packVersion = "2026.12",
                graphEpochId = "epoch-1",
                hexDenominatorVersion = 1,
                valhallaTileIds = listOf("0/000"),
                totalRideableHexCount = 100L,
                sizeBytes = 50_000_000L,
                isDownloaded = true,
                isHomePack = true,
            ),
        )
        storage.saveRide(
            Ride(
                id = UuidV7.generate(1_700_000_001_000L),
                riderId = riderId,
                startedAtMs = 1_700_000_001_000L,
                endedAtMs = 1_700_000_061_000L,
                distanceMeters = 1_500.0,
                startH3Res8 = HexId(0x8828308281fffffL),
                unlockedHexIds = setOf(HexId(0x8a2830828107fffL), HexId(0x8a283082810ffffL)),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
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
                regionPackHexIndex = InMemoryRegionPackHexIndex(
                    mapOf("eu-alps" to setOf(HexId(0x8a2830828107fffL), HexId(0x8a283082810ffffL))),
                ),
            )

            vm.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()

            val state = vm.uiState.value
            assertFalse(state.isLoading)
            assertEquals(2, state.territory.totalHexCount)
            assertEquals(2, state.activeRegionPackUnlockedHexCount)
            assertEquals("eu-alps", state.activeRegionPackId)
            assertEquals(0.02, state.explorationProgressFraction, 1e-6)
            assertEquals(FogDisplayMode.FOG_OF_WAR, state.fogDisplayMode)
            assertTrue(state.isFogOverlayVisible)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun offlineModeBlocksSelectingUndownloadedPackButAllowsDownloadedPack() = runTest {
        val storage = FakeStoragePort()
        storage.saveRegionPack(
            RegionPack(
                packId = "pack-local",
                name = "Local",
                packVersion = "1",
                graphEpochId = "e1",
                hexDenominatorVersion = 1,
                valhallaTileIds = emptyList(),
                totalRideableHexCount = 50L,
                sizeBytes = 10_000L,
                isDownloaded = true,
                isHomePack = true,
            ),
        )
        storage.saveRegionPack(
            RegionPack(
                packId = "pack-remote",
                name = "Remote",
                packVersion = "1",
                graphEpochId = "e1",
                hexDenominatorVersion = 1,
                valhallaTileIds = emptyList(),
                totalRideableHexCount = 50L,
                sizeBytes = 10_000L,
                isDownloaded = false,
            ),
        )

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(riderId, storage, FakeRoutingEnginePort(), FakeRedactorPort(), scope)
            vm.onIntent(AtlasMapIntent.Load)
            vm.onIntent(AtlasMapIntent.SetOfflineStatus(isOffline = true))
            advanceUntilIdle()

            vm.onIntent(AtlasMapIntent.SelectRegionPack("pack-remote"))
            assertEquals("pack-local", vm.uiState.value.activeRegionPackId)
            assertTrue(vm.uiState.value.errorMessage != null)

            vm.onIntent(AtlasMapIntent.DismissError)
            vm.onIntent(AtlasMapIntent.SelectRegionPack("pack-local"))
            assertEquals("pack-local", vm.uiState.value.activeRegionPackId)
            assertNull(vm.uiState.value.errorMessage)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun calculateRouteComputesAndCancelStopsInFlightCalculation() = runTest {
        val routeGate = CompletableDeferred<Route?>()
        val expectedRoute = Route(
            id = UuidV7.generate(1_700_000_002_000L),
            name = "Frontier Loop",
            encodedPolyline = "_p~iF~ps|U_ulLnnqC",
            distanceMeters = 12_400.0,
            createdAtMs = 1_700_000_002_000L,
        )
        val routing = FakeRoutingEnginePort().apply {
            handler = { routeGate.await() }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(riderId, FakeStoragePort(), routing, FakeRedactorPort(), scope)
            val waypoints = listOf(GeoCoordinate(47.3769, 8.5417), GeoCoordinate(47.4100, 8.5900))

            val cancelEffect = async { vm.effects.first() }
            vm.onIntent(AtlasMapIntent.CalculateRoute(waypoints))
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isRoutingInProgress)

            vm.onIntent(AtlasMapIntent.CancelRouteCalculation)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isRoutingInProgress)
            assertNull(vm.uiState.value.plannedRoute)
            assertEquals(AtlasMapEffect.RouteCalculationCancelled, cancelEffect.await())

            routing.handler = { expectedRoute }
            val computedEffect = async { vm.effects.first() }
            vm.onIntent(AtlasMapIntent.CalculateRoute(waypoints))
            advanceUntilIdle()

            assertEquals(expectedRoute, vm.uiState.value.plannedRoute)
            assertEquals(AtlasMapEffect.RouteComputed(expectedRoute), computedEffect.await())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancellationExceptionIsNeverSwallowedIntoErrorMessage() = runTest {
        val storage = FakeStoragePort().apply {
            onGetLiveUnlockedHexes = { throw CancellationException("caller cancelled") }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(riderId, storage, FakeRoutingEnginePort(), FakeRedactorPort(), scope)
            vm.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()

            assertNull(vm.uiState.value.errorMessage)
            assertFalse(vm.uiState.value.isLoading)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun explorationProgressUsesOnlyActiveRegionPackIntersectionNotGlobalHexes() = runTest {
        val hexAlps1 = HexId(0x8a2830828107fffL)
        val hexAlps2 = HexId(0x8a283082810ffffL)
        val hexBerlin1 = HexId(0x8a2830828117fffL)
        val hexBerlin2 = HexId(0x8a283082811ffffL)
        val storage = FakeStoragePort()
        storage.saveRegionPack(
            RegionPack(
                packId = "eu-alps",
                name = "Alps",
                packVersion = "2026.12",
                graphEpochId = "epoch-1",
                hexDenominatorVersion = 1,
                valhallaTileIds = listOf("0/000"),
                totalRideableHexCount = 2L,
                sizeBytes = 10_000L,
                isDownloaded = true,
                isHomePack = true,
            ),
        )
        storage.saveRegionPack(
            RegionPack(
                packId = "de-berlin",
                name = "Berlin",
                packVersion = "2026.12",
                graphEpochId = "epoch-1",
                hexDenominatorVersion = 1,
                valhallaTileIds = listOf("0/001"),
                totalRideableHexCount = 2L,
                sizeBytes = 10_000L,
                isDownloaded = true,
            ),
        )
        storage.saveRide(
            Ride(
                id = UuidV7.generate(1_700_000_005_000L),
                riderId = riderId,
                startedAtMs = 1_700_000_005_000L,
                endedAtMs = 1_700_000_065_000L,
                distanceMeters = 2_000.0,
                startH3Res8 = HexId(0x8828308281fffffL),
                unlockedHexIds = setOf(hexAlps1, hexAlps2),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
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
                regionPackHexIndex = InMemoryRegionPackHexIndex(
                    mapOf(
                        "eu-alps" to setOf(hexAlps1, hexAlps2),
                        "de-berlin" to setOf(hexBerlin1, hexBerlin2),
                    ),
                ),
            )
            vm.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()

            assertEquals(2, vm.uiState.value.territory.totalHexCount)
            assertEquals(2, vm.uiState.value.activeRegionPackUnlockedHexCount)
            assertEquals(1.0, vm.uiState.value.explorationProgressFraction, 1e-6)

            vm.onIntent(AtlasMapIntent.SelectRegionPack("de-berlin"))
            assertEquals(2, vm.uiState.value.territory.totalHexCount)
            assertEquals(0, vm.uiState.value.activeRegionPackUnlockedHexCount)
            assertEquals(0.0, vm.uiState.value.explorationProgressFraction, 1e-6)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun clearRouteDuringInFlightCalculationDiscardsLateRouteResult() = runTest {
        val routeGate = CompletableDeferred<Route?>()
        val lateRoute = Route(
            id = UuidV7.generate(1_700_000_009_000L),
            name = "Late Route",
            encodedPolyline = "_p~iF~ps|U_ulLnnqC",
            distanceMeters = 9_000.0,
            createdAtMs = 1_700_000_009_000L,
        )
        val routing = FakeRoutingEnginePort().apply {
            handler = { routeGate.await() }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasMapViewModel(riderId, FakeStoragePort(), routing, FakeRedactorPort(), scope)
            val waypoints = listOf(GeoCoordinate(47.3769, 8.5417), GeoCoordinate(47.4100, 8.5900))

            vm.onIntent(AtlasMapIntent.CalculateRoute(waypoints))
            testScheduler.runCurrent()
            assertTrue(vm.uiState.value.isRoutingInProgress)

            vm.onIntent(AtlasMapIntent.ClearRoute)
            assertFalse(vm.uiState.value.isRoutingInProgress)
            assertNull(vm.uiState.value.plannedRoute)

            routeGate.complete(lateRoute)
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isRoutingInProgress)
            assertNull(vm.uiState.value.plannedRoute)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun staleRefreshTerritoryDoesNotOverwriteNewerRefreshOrLoad() = runTest {
        val hex1 = HexId(0x8a2830828007fffL)
        val hex2 = HexId(0x8a283082800ffffL)
        val pack = RegionPack(
            packId = "eu-alps",
            name = "Alps",
            packVersion = "2026.12",
            graphEpochId = "epoch-1",
            hexDenominatorVersion = 1,
            valhallaTileIds = listOf("0/000"),
            totalRideableHexCount = 2L,
            sizeBytes = 50_000_000L,
            isDownloaded = true,
            isHomePack = true,
        )
        val storage = FakeStoragePort()
        storage.saveRegionPack(pack)
        storage.saveRide(
            Ride(
                id = UuidV7.generate(1_700_000_010_000L),
                riderId = riderId,
                startedAtMs = 1_700_000_010_000L,
                endedAtMs = 1_700_000_070_000L,
                distanceMeters = 1_000.0,
                startH3Res8 = HexId(0x8828308281fffffL),
                unlockedHexIds = setOf(hex1),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            ),
        )

        val staleIndexGate = CompletableDeferred<Int?>()
        var indexCalls = 0
        val hexIndex = RegionPackHexIndexPort { _, unlocked ->
            indexCalls++
            if (indexCalls == 2) {
                staleIndexGate.await()
            } else {
                unlocked.count { it == hex1 || it == hex2 }
            }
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
            )

            vm.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.territory.totalHexCount)
            assertEquals(1, vm.uiState.value.activeRegionPackUnlockedHexCount)

            vm.onIntent(AtlasMapIntent.RefreshTerritory)
            testScheduler.runCurrent()

            storage.saveRide(
                Ride(
                    id = UuidV7.generate(1_700_000_020_000L),
                    riderId = riderId,
                    startedAtMs = 1_700_000_020_000L,
                    endedAtMs = 1_700_000_080_000L,
                    distanceMeters = 1_500.0,
                    startH3Res8 = HexId(0x8828308281fffffL),
                    unlockedHexIds = setOf(hex2),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )
            vm.onIntent(AtlasMapIntent.RefreshTerritory)
            advanceUntilIdle()
            assertEquals(2, vm.uiState.value.territory.totalHexCount)
            assertEquals(2, vm.uiState.value.activeRegionPackUnlockedHexCount)

            staleIndexGate.complete(1)
            advanceUntilIdle()
            assertEquals(2, vm.uiState.value.territory.totalHexCount)
            assertEquals(2, vm.uiState.value.activeRegionPackUnlockedHexCount)
            assertEquals(1.0, vm.uiState.value.explorationProgressFraction, 1e-6)
        } finally {
            scope.cancel()
        }
    }
}
