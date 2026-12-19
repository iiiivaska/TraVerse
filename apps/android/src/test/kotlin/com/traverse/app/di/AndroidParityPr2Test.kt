package com.traverse.app.di

import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.app.ui.io.AndroidShareExportGateway
import com.traverse.app.ui.model.PrivacyZoneEditorCoordinator
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Territory
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import com.traverse.presentation.atlas.AtlasMapUiState
import com.traverse.presentation.garage.BikeGarageEffect
import com.traverse.presentation.garage.BikeGarageIntent
import com.traverse.presentation.garage.BikeGarageViewModel
import com.traverse.presentation.imports.BulkImportUiState
import com.traverse.storage.AtlasDatabaseSummary
import com.traverse.storage.JvmStorageFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidParityPr2Test {

    @Test
    fun recoversRiderIdFromStorageMirrorWhenSharedPreferencesAreWiped() {
        val tempRoot = Files.createTempDirectory("traverse-pr2-rider-mirror").toFile()
        try {
            val mirrorFile = File(tempRoot, "storage/${AndroidLocalPreferences.RIDER_PROFILE_MIRROR_FILENAME}")
            val idGen1 = UuidV7Generator(Clock { 1_770_000_000_000L }, Random(11))
            val idGen2 = UuidV7Generator(Clock { 1_770_000_999_000L }, Random(99))

            // 1. Fresh install creates riderId and mirrors it atomically to files/storage/rider_profile_v1.json
            val firstStore = InMemoryLocalPreferencesStore()
            val firstPrefs = AndroidLocalPreferences(firstStore, mirrorFile)
            val originalRiderId = firstPrefs.getOrCreateRiderId(idGen1)
            assertTrue(mirrorFile.isFile, "Mirror file must be written on initial riderId creation")
            assertEquals(originalRiderId.value, firstStore.getString(AndroidLocalPreferences.KEY_RIDER_ID))

            // 2. Simulate Auto Backup restore: SharedPreferences wiped/empty, files/storage/ preserved
            val restoredStore = InMemoryLocalPreferencesStore()
            assertNull(restoredStore.getString(AndroidLocalPreferences.KEY_RIDER_ID))
            val restoredPrefs = AndroidLocalPreferences(restoredStore, mirrorFile)
            val recoveredRiderId = restoredPrefs.getOrCreateRiderId(idGen2)

            assertEquals(originalRiderId, recoveredRiderId, "Must recover exact riderId from files/storage/ mirror")
            assertEquals(
                originalRiderId.value,
                restoredStore.getString(AndroidLocalPreferences.KEY_RIDER_ID),
                "Recovered riderId must be committed back into SharedPreferences",
            )

            // 3. Pre-existing PR-1 install (present in SharedPreferences, missing mirror file) backfills mirror
            assertTrue(mirrorFile.delete())
            assertFalse(mirrorFile.exists())
            val syncedId = restoredPrefs.getOrCreateRiderId(idGen2)
            assertEquals(originalRiderId, syncedId)
            assertTrue(mirrorFile.isFile, "Existing SharedPreferences riderId must backfill missing mirror file")
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun fileMaintenanceStorePersistsSignedNegativeChainOffsetsAcrossRestartAndResetsCleanly() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-pr2-maintenance").toFile()
        try {
            val storeFile = File(tempRoot, "storage/${AndroidFileMaintenanceStore.DEFAULT_FILENAME}")
            val idGen = UuidV7Generator(Clock { 1_770_100_000_000L }, Random(23))
            val bikeId = idGen.next()
            val schedule = MaintenanceSchedule(
                id = idGen.next(),
                bikeId = bikeId,
                componentName = "Chain",
                intervalMeters = 300_000.0,
            )

            val store1 = AndroidFileMaintenanceStore(storeFile)
            store1.save(schedule)
            // Set 60% chain wear (180/300 km) on a brand-new 0 km bike -> signed offset MUST be -180.0 (no >= 0 clamp!)
            val savedOffsets = store1.setChainWearFraction(bikeId = bikeId, bikeTotalKm = 0.0, wearFraction = 0.60f)
            assertEquals(-180.0, savedOffsets.chainKmOffset, 1e-4)
            assertEquals(180.0, savedOffsets.chainCurrentKm(bikeTotalKm = 0.0), 1e-4)
            assertEquals(0.60f, savedOffsets.chainWearFraction(bikeTotalKm = 0.0), 1e-4f)

            // Cold restart: re-open from disk and verify signed negative offset survives without snapping back to 0 km
            val store2 = AndroidFileMaintenanceStore(storeFile)
            assertEquals(1, store2.getAll().size)
            val reloaded = store2.getWearOffsets(bikeId)
            assertEquals(-180.0, reloaded.chainKmOffset, 1e-4)
            assertEquals(180.0, reloaded.chainCurrentKm(bikeTotalKm = 0.0), 1e-4)
            assertEquals(0.60f, reloaded.chainWearFraction(bikeTotalKm = 0.0), 1e-4f)

            // Quick reset "СМАЗАНО · СБРОСИТЬ 0 КМ" on a 42.5 km bike sets chainKmOffset = 42.5 -> 0 km wear
            val resetOffsets = store2.resetChainLubrication(bikeId = bikeId, bikeTotalKm = 42.5)
            assertEquals(42.5, resetOffsets.chainKmOffset, 1e-4)
            assertEquals(0.0, resetOffsets.chainCurrentKm(bikeTotalKm = 42.5), 1e-4)

            val store3 = AndroidFileMaintenanceStore(storeFile)
            assertEquals(42.5, store3.getWearOffsets(bikeId).chainKmOffset, 1e-4)

            // Deleting bike purges both schedules and wear offsets from disk
            store3.deleteForBike(bikeId)
            val store4 = AndroidFileMaintenanceStore(storeFile)
            assertTrue(store4.getAll().isEmpty())
            assertEquals(0.0, store4.getWearOffsets(bikeId).chainKmOffset, 1e-6)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun garageCrudPersistsValhallaProfileBindsUnownedRidesAndEnforcesFreePaywallGate() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-pr2-garage-crud").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = Clock { 1_770_200_000_000L }
            val idGen = UuidV7Generator(clock, Random(31))
            val maintenanceStore = AndroidFileMaintenanceStore(File(tempRoot, "storage/garage_maintenance_v1.json"))
            val bundle = JvmStorageFactory.createInMemory()
            try {
                val riderId = idGen.next()
                // Save an unowned Ride before first bike exists
                val unownedRide = Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = null,
                    title = "Pre-Garage Commute",
                    startedAtMs = 1_770_200_000_000L,
                    endedAtMs = 1_770_201_200_000L,
                    distanceMeters = 12_500.0,
                    startH3Res8 = HexId(0x8811aa6881fffffL),
                    unlockedHexIds = setOf(HexId(0x8a11aa688007fffL)),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                )
                bundle.repository.saveRide(unownedRide)

                val vm = BikeGarageViewModel(
                    storagePort = bundle.repository,
                    scheduleStore = maintenanceStore,
                    entitlementEngine = EntitlementEngine(clock),
                    clock = clock,
                    idGenerator = idGen,
                    redactor = TraVerseRedactor(),
                    scope = CoroutineScope(dispatcher),
                )
                val effects = mutableListOf<BikeGarageEffect>()
                val collectJob = launch(dispatcher) { vm.effects.collect { effects.add(it) } }

                vm.onIntent(BikeGarageIntent.Load)
                advanceUntilIdle()
                assertTrue(vm.uiState.value.bikes.isEmpty())

                // Create first bike with LIGHT_GRAVEL encoded in Bike.brand
                vm.onIntent(
                    BikeGarageIntent.AddBike(
                        name = "Gravel One",
                        brand = BikeValhallaProfile.LIGHT_GRAVEL.storageCode,
                        makePrimary = true,
                    ),
                )
                advanceUntilIdle()

                val savedEffect = effects.filterIsInstance<BikeGarageEffect.BikeSaved>().single()
                val assigned = bundle.repository.assignUnownedMainRidesToBike(savedEffect.bikeId)
                assertEquals(1, assigned)

                vm.onIntent(BikeGarageIntent.Load)
                advanceUntilIdle()

                // Set persistent chain wear to 180/300 km
                maintenanceStore.setChainWearFraction(savedEffect.bikeId, bikeTotalKm = 12.5, wearFraction = 0.60f)
                val projected = TraVerseUiProjector.projectGarage(
                    state = vm.uiState.value,
                    chainSliderOverride = null,
                    wearOffsetsByBikeId = maintenanceStore.wearOffsets.value,
                )
                assertEquals("Gravel One", projected.bikeName)
                assertEquals(BikeValhallaProfile.LIGHT_GRAVEL, projected.activeBikeProfile)
                assertEquals("13 КМ", projected.bikeOdometerText)
                assertEquals(1, projected.rideCount)
                assertEquals("ЦЕПЬ: 180/300 КМ", projected.chainLabel)
                assertEquals("60%", projected.chainPercentText)
                assertTrue(projected.hasBikes)

                // Edit bike name & profile to ROAD
                vm.onIntent(
                    BikeGarageIntent.UpdateBike(
                        bikeId = savedEffect.bikeId,
                        name = "Road Carbon",
                        brand = BikeValhallaProfile.ROAD.storageCode,
                    ),
                )
                advanceUntilIdle()
                val updatedProjected = TraVerseUiProjector.projectGarage(
                    state = vm.uiState.value,
                    chainSliderOverride = null,
                    wearOffsetsByBikeId = maintenanceStore.wearOffsets.value,
                )
                assertEquals("Road Carbon", updatedProjected.bikeName)
                assertEquals(BikeValhallaProfile.ROAD, updatedProjected.activeBikeProfile)

                // Adding a second bike on Free tier triggers PaywallRequired
                vm.onIntent(
                    BikeGarageIntent.AddBike(
                        name = "MTB Trail",
                        brand = BikeValhallaProfile.MTB.storageCode,
                        makePrimary = false,
                    ),
                )
                advanceUntilIdle()
                assertTrue(effects.any { it is BikeGarageEffect.PaywallRequired })

                // Delete bike removes bike + wear offsets while preserving main Ride
                vm.onIntent(BikeGarageIntent.DeleteBike(savedEffect.bikeId))
                advanceUntilIdle()
                assertTrue(vm.uiState.value.bikes.isEmpty())
                assertEquals(1, bundle.repository.getMainRidesOnly().size)

                collectJob.cancel()
            } finally {
                bundle.close()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun privacyZoneBadgeIsStrictlyConditionalAndSaveStaysOnEditor() {
        val idGen = UuidV7Generator(Clock { 1_770_300_000_000L }, Random(41))
        val emptyState = AtlasMapUiState(
            territory = Territory(riderId = idGen.next(), unlockedHexes = emptySet()),
        )

        val atlasNoZones = TraVerseUiProjector.projectAtlas(emptyState, activePrivacyZoneCount = 0)
        assertNull(atlasNoZones.privacyOverlayLabel, "Must hide Privacy Zone badge when 0 active zones exist")

        val atlasWithZones = TraVerseUiProjector.projectAtlas(emptyState, activePrivacyZoneCount = 1)
        assertEquals("Privacy Zone скрыта", atlasWithZones.privacyOverlayLabel)

        val zoneId = idGen.next().value
        val afterSave = PrivacyZoneEditorCoordinator(isSaveInFlight = true).onZoneSaved(zoneId)
        assertEquals(zoneId, afterSave.editingPrivacyZoneId)
        assertFalse(afterSave.isSaveInFlight)
        assertFalse(afterSave.choosingPrivacyZone)
    }

    @Test
    fun projectsLiveQuestMetricsAndSerializesRealPlannedRouteGpx() {
        val tempRoot = Files.createTempDirectory("traverse-pr2-quest-gpx").toFile()
        try {
            val points = listOf(
                GeoCoordinate(55.7510, 37.6170),
                GeoCoordinate(55.7560, 37.6240),
                GeoCoordinate(55.7620, 37.6320),
            )
            val metrics = QuestRouteMetricsCalculator.compute(
                routePoints = points,
                alreadyUnlockedHexIds = emptySet(),
                cellResolver = { lat, lon ->
                    val hash = ((lat * 1000).toLong() shl 20) xor (lon * 1000).toLong()
                    HexId(if (hash == 0L) 1L else hash)
                },
                elevationResolver = { lat, _ -> 125.0 + (lat - 55.7510) * 3_500.0 },
                profile = BikeValhallaProfile.LIGHT_GRAVEL,
                regionName = "Москва · Центр",
                sectorTitle = "Северо-восточный коридор",
            )
            val projection = TraVerseUiProjector.projectQuest(metrics)
            assertTrue(projection.hasRoute)
            assertTrue(projection.hasDemData)
            assertEquals("Северо-восточный коридор · Москва · Центр", projection.questTitle)
            assertEquals("VALHALLA · ЛЁГКИЙ ГРЕВЕЛ", projection.secondaryMeta)
            assertTrue(projection.reliefHeaderValue.startsWith("+"))
            assertTrue(projection.reliefPeakLabel.endsWith("М · ПИК"))
            assertEquals(3, projection.elevationProfileMeters.size)

            val gpxFile = AndroidShareExportGateway.preparePlannedRouteGpx(
                cacheDir = tempRoot,
                questTitle = "Квест <Москва & Центр>",
                routePoints = points,
            )
            assertTrue(gpxFile.isFile)
            val xml = gpxFile.readText(Charsets.UTF_8)
            assertTrue(xml.contains("<gpx version=\"1.1\""))
            assertTrue(xml.contains("<name>Квест &lt;Москва &amp; Центр&gt;</name>"))
            assertTrue(xml.contains("<rtept lat=\"55.751000\" lon=\"37.617000\" />"))
            assertTrue(xml.contains("<trkpt lat=\"55.762000\" lon=\"37.632000\" />"))

            assertFailsWith<IllegalArgumentException> {
                AndroidShareExportGateway.preparePlannedRouteGpx(
                    cacheDir = tempRoot,
                    questTitle = "Empty",
                    routePoints = listOf(points.first()),
                )
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun formatsCleanEmptyImportStateAndLiveDatabaseSummary() {
        val emptyImport = TraVerseUiProjector.projectBulkImport(BulkImportUiState())
        assertEquals("Архив не выбран", emptyImport.archiveTitleText)
        assertFalse(emptyImport.archiveTitleText.contains("export_strava_2026.zip"))

        val selectedImport = TraVerseUiProjector.projectBulkImport(
            state = BulkImportUiState(),
            selectedArchiveName = "morning_rides.zip",
            activeBikeName = "Gravel One",
        )
        assertEquals("morning_rides.zip", selectedImport.archiveTitleText)
        assertEquals("Gravel One", selectedImport.detectedBikeText)

        assertEquals("0 Б", TraVerseUiProjector.formatDatabaseSize(0L))
        assertEquals("128 КБ", TraVerseUiProjector.formatDatabaseSize(128L * 1024L))
        assertEquals("2.5 МБ", TraVerseUiProjector.formatDatabaseSize((2.5 * 1024.0 * 1024.0).toLong()))

        val summary = AtlasDatabaseSummary(
            mainRideCount = 4,
            totalRideCount = 4,
            unlockedHexCount = 120,
            activePrivacyZoneCount = 1,
            bikeCount = 2,
            mainDatabaseSizeBytes = 256L * 1024L,
        )
        assertEquals("256 КБ · 4 ЗАЕЗДОВ", TraVerseUiProjector.formatImportStorageRow(summary))
    }
}
