package com.traverse.presentation.atlas

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Route
import com.traverse.domain.model.SavedRoute
import com.traverse.domain.model.SavedRouteSource
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import com.traverse.domain.quest.RoadPreference
import com.traverse.domain.quest.RouteOptimization
import com.traverse.domain.quest.RoutingPreferences
import com.traverse.presentation.testsupport.FakeClock
import com.traverse.presentation.testsupport.FakeRedactorPort
import com.traverse.presentation.testsupport.FakeRoutingEnginePort
import com.traverse.presentation.testsupport.FakeStoragePort
import com.traverse.storage.SavedRouteRecord
import com.traverse.storage.SavedRouteStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SavedRouteLibraryBridgeJvmTest {

    private class FileBackedSavedRouteStoragePort(
        private val backingFile: File,
    ) : FakeStoragePort(), SavedRouteStorage {

        private fun readAll(): MutableMap<String, SavedRouteRecord> {
            val map = linkedMapOf<String, SavedRouteRecord>()
            if (!backingFile.exists()) return map
            for (line in backingFile.readLines()) {
                if (line.isBlank()) continue
                val parts = line.split("\t")
                if (parts.size < 16) continue
                val rec = SavedRouteRecord(
                    id = parts[0],
                    title = parts[1],
                    regionPackId = parts[2],
                    encodedPolyline6 = parts[3],
                    waypointsJson = parts[4],
                    distanceMeters = parts[5].toDouble(),
                    elevationGainMeters = parts[6].toDouble(),
                    estimatedMinutes = parts[7].toInt(),
                    bikeProfile = parts[8],
                    roadPreference = parts[9],
                    routeOptimization = parts[10],
                    isLoop = parts[11].toBoolean(),
                    isFavorite = parts[12].toBoolean(),
                    sourceKind = parts[13],
                    createdAtMs = parts[14].toLong(),
                    lastUsedAtMs = parts[15].toLong(),
                )
                map[rec.id] = rec
            }
            return map
        }

        private fun writeAll(records: Map<String, SavedRouteRecord>) {
            val text = records.values.joinToString("\n") { r ->
                listOf(
                    r.id,
                    r.title,
                    r.regionPackId,
                    r.encodedPolyline6,
                    r.waypointsJson,
                    r.distanceMeters.toString(),
                    r.elevationGainMeters.toString(),
                    r.estimatedMinutes.toString(),
                    r.bikeProfile,
                    r.roadPreference,
                    r.routeOptimization,
                    r.isLoop.toString(),
                    r.isFavorite.toString(),
                    r.sourceKind,
                    r.createdAtMs.toString(),
                    r.lastUsedAtMs.toString(),
                ).joinToString("\t")
            }
            backingFile.writeText(text)
        }

        override suspend fun saveSavedRoute(record: SavedRouteRecord, originSource: String) {
            require(!originSource.uppercase().contains("HEALTHKIT")) {
                "Apple 5.1.3 violation: saved routes cannot originate from APPLE_HEALTHKIT"
            }
            val map = readAll()
            map[record.id] = record
            writeAll(map)
        }

        override suspend fun listSavedRoutes(regionPackId: String?): List<SavedRouteRecord> =
            readAll().values
                .filter { regionPackId == null || it.regionPackId == regionPackId }
                .sortedWith(
                    compareByDescending<SavedRouteRecord> { it.isFavorite }
                        .thenByDescending { it.lastUsedAtMs }
                        .thenByDescending { it.createdAtMs },
                )

        override suspend fun getSavedRoute(id: String): SavedRouteRecord? = readAll()[id]

        override suspend fun setSavedRouteFavorite(id: String, isFavorite: Boolean): Boolean {
            val map = readAll()
            val existing = map[id] ?: return false
            map[id] = existing.copy(isFavorite = isFavorite)
            writeAll(map)
            return true
        }

        override suspend fun touchSavedRouteUsed(id: String, usedAtMs: Long): Boolean {
            val map = readAll()
            val existing = map[id] ?: return false
            map[id] = existing.copy(lastUsedAtMs = usedAtMs)
            writeAll(map)
            return true
        }

        override suspend fun renameSavedRoute(id: String, title: String): Boolean {
            val map = readAll()
            val existing = map[id] ?: return false
            map[id] = existing.copy(title = title)
            writeAll(map)
            return true
        }

        override suspend fun deleteSavedRoute(id: String): Boolean {
            val map = readAll()
            val removed = map.remove(id) != null
            if (removed) writeAll(map)
            return removed
        }
    }

    @Test
    fun savedRoutePersistsAcrossAtlasMapViewModelRecreationViaSavedRouteStorageBridge() = runTest {
        val tempDir = Files.createTempDirectory("traverse-saved-routes-bridge").toFile()
        val dbFile = File(tempDir, "saved_routes.tsv")
        val riderId = UuidV7.generate(1_760_000_000_000L)
        val clock = FakeClock(1_760_100_000_000L)
        val moscowPack = RegionPack(
            packId = "ru-mow-moscow",
            name = "Москва",
            packVersion = "v1",
            graphEpochId = "epoch-msk",
            hexDenominatorVersion = 1,
            valhallaTileIds = listOf("2/000/820/133"),
            sizeBytes = 90L * 1024L * 1024L,
            isDownloaded = true,
            isHomePack = true,
            totalRideableHexCount = 1_000L,
        )
        val wp1 = GeoCoordinate(55.7558, 37.6173)
        val wp2 = GeoCoordinate(55.7620, 37.6300)
        val routing = FakeRoutingEnginePort().apply {
            handler = { wps ->
                Route(
                    id = UuidV7.generate(clock.currentMs),
                    name = "Route",
                    encodedPolyline = QuestRouteMetricsCalculator.encodePolyline(wps, 6),
                    distanceMeters = 1_450.0,
                    createdAtMs = clock.currentMs,
                )
            }
        }

        try {
            // Session 1: AtlasMapViewModel created WITHOUT explicit savedRouteLibrary (same signature as TraVerseAppGraph)
            val storage1 = FileBackedSavedRouteStoragePort(dbFile).apply { saveRegionPack(moscowPack) }
            val scope1 = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            val savedRouteId: String
            try {
                val vm1 = AtlasMapViewModel(
                    riderId = riderId,
                    storagePort = storage1,
                    routingEngine = routing,
                    redactor = FakeRedactorPort(),
                    scope = scope1,
                    clock = clock,
                )
                vm1.onIntent(AtlasMapIntent.Load)
                advanceUntilIdle()
                vm1.onIntent(AtlasMapIntent.SetActiveBikeProfile(BikeValhallaProfile.LIGHT_GRAVEL))
                vm1.onIntent(
                    AtlasMapIntent.SetRoutingPreferences(
                        RoutingPreferences(
                            roadPreference = RoadPreference.MIXED_TRAILS,
                            optimization = RouteOptimization.MORE_FOG,
                        ),
                    ),
                )
                vm1.onIntent(AtlasMapIntent.CalculateRoute(listOf(wp1, wp2)))
                advanceUntilIdle()

                vm1.saveCurrentPlannedRoute("Гревел по Москве")
                advanceUntilIdle()
                assertEquals(1, vm1.uiState.value.savedRoutes.size)
                savedRouteId = vm1.uiState.value.savedRoutes[0].id

                vm1.toggleSavedRouteFavorite(savedRouteId)
                advanceUntilIdle()
                assertTrue(vm1.uiState.value.savedRoutes[0].isFavorite)
            } finally {
                scope1.cancel()
            }

            // Session 2: brand new StoragePort handle + brand new AtlasMapViewModel reading the same file
            clock.advanceBy(60_000L)
            val storage2 = FileBackedSavedRouteStoragePort(dbFile).apply { saveRegionPack(moscowPack) }
            val scope2 = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val vm2 = AtlasMapViewModel(
                    riderId = riderId,
                    storagePort = storage2,
                    routingEngine = routing,
                    redactor = FakeRedactorPort(),
                    scope = scope2,
                    clock = clock,
                )
                vm2.onIntent(AtlasMapIntent.Load)
                advanceUntilIdle()

                assertEquals(1, vm2.uiState.value.savedRoutes.size)
                val restored = vm2.uiState.value.savedRoutes[0]
                assertEquals(savedRouteId, restored.id)
                assertEquals("Гревел по Москве", restored.title)
                assertEquals("ru-mow-moscow", restored.regionPackId)
                assertTrue(restored.isFavorite)
                assertEquals(BikeValhallaProfile.LIGHT_GRAVEL, restored.bikeProfile)
                assertEquals(RoadPreference.MIXED_TRAILS, restored.roadPreference)
                assertEquals(RouteOptimization.MORE_FOG, restored.routeOptimization)
                assertEquals(2, restored.waypoints.size)
                assertEquals(wp1.latDeg, restored.waypoints[0].latDeg, 1e-4)
                assertEquals(wp2.lonDeg, restored.waypoints[1].lonDeg, 1e-4)

                // Loading updates lastUsedAtMs persistently
                vm2.loadSavedRouteForNavigation(savedRouteId)
                advanceUntilIdle()
                assertNotNull(vm2.uiState.value.plannedRoute)
                assertEquals(clock.currentMs, vm2.uiState.value.savedRoutes[0].lastUsedAtMs)

                // Deleting persists across further recreation
                vm2.deleteSavedRoute(savedRouteId)
                advanceUntilIdle()
                assertTrue(vm2.uiState.value.savedRoutes.isEmpty())
            } finally {
                scope2.cancel()
            }

            // Session 3: verify deletion persisted and Apple 5.1.3 rejects APPLE_HEALTHKIT
            val storage3 = FileBackedSavedRouteStoragePort(dbFile).apply { saveRegionPack(moscowPack) }
            val bridged = assertNotNull(resolvePlatformSavedRouteLibrary(storage3))
            assertTrue(bridged.listRoutes().isEmpty())
            assertFailsWith<IllegalArgumentException> {
                bridged.saveRoute(
                    route = SavedRoute(
                        id = UuidV7.generate(clock.currentMs),
                        title = "Blocked HK",
                        regionPackId = "ru-mow-moscow",
                        encodedPolyline6 = QuestRouteMetricsCalculator.encodePolyline(listOf(wp1, wp2), 6),
                        waypoints = listOf(wp1, wp2),
                        distanceMeters = 500.0,
                        source = SavedRouteSource.PAST_RIDE,
                        createdAtMs = clock.currentMs,
                    ),
                    originSource = SourceProvider.APPLE_HEALTHKIT,
                )
            }
            assertFalse(bridged.listRoutes().any { it.title == "Blocked HK" })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun presentationCorePacksR8ProguardRulesInMetaInfForSavedRouteReflectionBridge() {
        val stream = assertNotNull(
            javaClass.classLoader.getResourceAsStream("META-INF/proguard/traverse-presentation-core.pro"),
            "META-INF/proguard/traverse-presentation-core.pro must be packaged on JVM classpath/JAR for R8",
        )
        val rules = stream.bufferedReader().use { it.readText() }
        assertTrue(rules.contains("-keep interface com.traverse.storage.SavedRouteStorage"))
        assertTrue(rules.contains("-keep class com.traverse.storage.SavedRouteRecord"))
        assertTrue(rules.contains("saveSavedRoute"))
        assertTrue(rules.contains("deleteSavedRoute"))
    }
}
