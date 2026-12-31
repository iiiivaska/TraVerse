package com.traverse.app.ui

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.app.ui.flows.RideDetailExportHelper
import com.traverse.app.ui.flows.RideDetailTrackGeoJsonBuilder
import com.traverse.app.ui.flows.RideHistoryUiFormatter
import com.traverse.app.ui.io.AndroidShareExportGateway
import com.traverse.app.ui.navigation.RootTab
import com.traverse.app.ui.navigation.TraVerseDestination
import com.traverse.app.ui.navigation.TraVerseNavigationState
import com.traverse.designsystem.generated.TvTheme
import com.traverse.domain.dedup.MultiSourceDeduplicator
import com.traverse.domain.model.Bike
import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.ClipCircle
import com.traverse.domain.ports.ClippedTrackResult
import com.traverse.domain.ports.CircleClipperPort
import com.traverse.domain.ports.Clock
import com.traverse.presentation.history.RideDetailEffect
import com.traverse.presentation.history.RideDetailIntent
import com.traverse.presentation.history.RideDetailViewModel
import com.traverse.presentation.history.RideHistoryIntent
import com.traverse.presentation.history.RideHistoryViewModel
import com.traverse.presentation.history.RideSourceFilter
import com.traverse.storage.StorageRepository
import com.traverse.storage.db.cache.UnlockedHexCacheDatabase
import com.traverse.storage.db.hk.HealthKitDatabase
import com.traverse.storage.db.main.MainDatabase
import java.io.File
import java.nio.file.Files
import java.util.Properties
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.maplibre.geojson.LineString

class RideHistoryAndDetailScreenTest {

    private fun openTestStorage(tempRoot: File): Pair<StorageRepository, () -> Unit> {
        val mainFile = File(File(tempRoot, "main"), "main.sqlite").apply { parentFile?.mkdirs() }
        val hkFile = File(File(tempRoot, "hk"), "hk.sqlite").apply { parentFile?.mkdirs() }
        val cacheFile = File(File(tempRoot, "cache"), "cache.sqlite").apply { parentFile?.mkdirs() }
        val props = Properties().apply { setProperty("foreign_keys", "true") }

        val mainDriver = JdbcSqliteDriver("jdbc:sqlite:${mainFile.absolutePath}", props)
        MainDatabase.Schema.create(mainDriver)
        val hkDriver = JdbcSqliteDriver("jdbc:sqlite:${hkFile.absolutePath}", props)
        HealthKitDatabase.Schema.create(hkDriver)
        val cacheDriver = JdbcSqliteDriver("jdbc:sqlite:${cacheFile.absolutePath}", props)
        UnlockedHexCacheDatabase.Schema.create(cacheDriver)

        val repo = StorageRepository(
            mainDb = MainDatabase(mainDriver),
            hkDb = HealthKitDatabase(hkDriver),
            cacheDb = UnlockedHexCacheDatabase(cacheDriver),
        )
        return repo to {
            mainDriver.close()
            hkDriver.close()
            cacheDriver.close()
        }
    }

    private fun testCircleClipper(): CircleClipperPort = object : CircleClipperPort {
        override fun clipTrackAndHexes(
            track: Track,
            rideHexIds: Set<HexId>,
            circles: List<ClipCircle>,
            extraTrimMinMeters: Double,
            extraTrimMaxMeters: Double,
            seed: Long,
        ): ClippedTrackResult {
            val clippedSegments = ArrayList<TrackSegment>()
            var nextIdx = 0
            for (segment in track.segments) {
                val run = ArrayList<TrackPoint>()
                for (pt in segment.points) {
                    val inside = circles.any { c ->
                        testHaversineMeters(
                            pt.latDeg,
                            pt.lonDeg,
                            c.centerLatDeg,
                            c.centerLonDeg,
                        ) <= c.radiusMeters
                    }
                    if (inside) {
                        if (run.size >= 2) {
                            clippedSegments.add(TrackSegment(nextIdx++, run.toList(), segment.suspectedMotorized))
                        }
                        run.clear()
                    } else {
                        run.add(pt)
                    }
                }
                if (run.size >= 2) {
                    clippedSegments.add(TrackSegment(nextIdx++, run.toList(), segment.suspectedMotorized))
                }
            }
            return ClippedTrackResult(
                segments = clippedSegments,
                survivingHexIds = rideHexIds,
                appliedTrimMeters = if (circles.isNotEmpty()) 95.0 else 0.0,
            )
        }
    }

    private fun testHaversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = kotlin.math.sin(dLat / 2) * kotlin.math.sin(dLat / 2) +
            kotlin.math.cos(Math.toRadians(lat1)) * kotlin.math.cos(Math.toRadians(lat2)) *
            kotlin.math.sin(dLon / 2) * kotlin.math.sin(dLon / 2)
        return 2.0 * r * kotlin.math.atan2(kotlin.math.sqrt(a), kotlin.math.sqrt(1.0 - a))
    }

    private suspend fun awaitUntil(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            delay(15L)
        }
        assertTrue(predicate(), "Condition did not become true within ${timeoutMs}ms")
    }

    @Test
    fun rideHistoryFiltersComputeExactAggregatedTotalsForSourceAndBike() = runBlocking {
        val tempRoot = Files.createTempDirectory("trv-history-filters-").toFile()
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(11))
            val (repo, closeDb) = openTestStorage(tempRoot)
            try {
                val riderId = idGen.next()
                val bikeA = Bike(idGen.next(), "Canyon Grizl", "LIGHT_GRAVEL", isPrimary = true, createdAtMs = 1L)
                val bikeB = Bike(idGen.next(), "Tarmac SL7", "ROAD", isPrimary = false, createdAtMs = 2L)
                repo.saveBike(bikeA)
                repo.saveBike(bikeB)

                val hex1 = HexId(0x8a1f1d488007fffL)
                val hex2 = HexId(0x8a1f1d48800ffffL)
                val hex3 = HexId(0x8a1f1d488017fffL)
                val startRes8 = HexId(0x881f1d4881fffffL)

                repo.saveRide(
                    Ride(
                        id = idGen.next(),
                        riderId = riderId,
                        bikeId = bikeA.id,
                        title = "Утренний GPS",
                        startedAtMs = 1_770_000_000_000L,
                        endedAtMs = 1_770_003_600_000L, // 60 min
                        distanceMeters = 20_000.0,
                        startH3Res8 = startRes8,
                        unlockedHexIds = setOf(hex1, hex2),
                        provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS, integrityFlag = IntegrityFlag.CLEAN),
                    ),
                )
                repo.saveRide(
                    Ride(
                        id = idGen.next(),
                        riderId = riderId,
                        bikeId = bikeB.id,
                        title = "Импорт GPX",
                        startedAtMs = 1_770_010_000_000L,
                        endedAtMs = 1_770_015_400_000L, // 90 min
                        distanceMeters = 35_000.0,
                        startH3Res8 = startRes8,
                        unlockedHexIds = setOf(hex1, hex2, hex3),
                        provenance = RideProvenance(sourceProvider = SourceProvider.FILE_IMPORT_GPX, integrityFlag = IntegrityFlag.CLEAN),
                    ),
                )
                repo.saveRide(
                    Ride(
                        id = idGen.next(),
                        riderId = riderId,
                        bikeId = bikeA.id,
                        title = "Вечерний GPS",
                        startedAtMs = 1_770_020_000_000L,
                        endedAtMs = 1_770_021_800_000L, // 30 min
                        distanceMeters = 12_500.0,
                        startH3Res8 = startRes8,
                        unlockedHexIds = setOf(hex3),
                        provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS, integrityFlag = IntegrityFlag.CLEAN),
                    ),
                )

                val vm = RideHistoryViewModel(repo, TraVerseRedactor(), vmScope)
                vm.onIntent(RideHistoryIntent.Refresh)
                awaitUntil { !vm.uiState.value.isLoading && vm.uiState.value.allSummaries.size == 3 }

                // ALL + all bikes
                assertEquals(3, vm.uiState.value.totalRidesCount)
                assertEquals(67.5, vm.uiState.value.totalDistanceKm, 0.001)
                assertEquals(180L * 60_000L, vm.uiState.value.totalDurationMs)
                assertEquals(6, vm.uiState.value.totalUnlockedHexes)

                // GPS filter only
                vm.onIntent(RideHistoryIntent.SetSourceFilter(RideSourceFilter.NATIVE_GPS))
                assertEquals(2, vm.uiState.value.totalRidesCount)
                assertEquals(32.5, vm.uiState.value.totalDistanceKm, 0.001)
                assertEquals(90L * 60_000L, vm.uiState.value.totalDurationMs)
                assertEquals(3, vm.uiState.value.totalUnlockedHexes)

                // FILE_IMPORT filter only
                vm.onIntent(RideHistoryIntent.SetSourceFilter(RideSourceFilter.FILE_IMPORT))
                assertEquals(1, vm.uiState.value.totalRidesCount)
                assertEquals(35.0, vm.uiState.value.totalDistanceKm, 0.001)
                assertEquals(3, vm.uiState.value.totalUnlockedHexes)

                // Combined FILE_IMPORT + Bike A -> empty filtered result
                vm.onIntent(RideHistoryIntent.SetBikeFilter(bikeA.id))
                assertEquals(0, vm.uiState.value.totalRidesCount)
                assertEquals(0.0, vm.uiState.value.totalDistanceKm, 0.001)
                assertTrue(vm.uiState.value.filteredSummaries.isEmpty())

                // Reset source to ALL + Bike A -> 2 rides
                vm.onIntent(RideHistoryIntent.SetSourceFilter(RideSourceFilter.ALL))
                assertEquals(2, vm.uiState.value.totalRidesCount)
                assertEquals(32.5, vm.uiState.value.totalDistanceKm, 0.001)
            } finally {
                closeDb()
            }
        } finally {
            vmScope.cancel()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun deletedBikeFallbackAllowsSafeTitleRenameWithNullBikeId() = runBlocking {
        val tempRoot = Files.createTempDirectory("trv-deleted-bike-rename-").toFile()
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(22))
            val (repo, closeDb) = openTestStorage(tempRoot)
            try {
                val riderId = idGen.next()
                val deletedBikeId = idGen.next()
                val activeBike = Bike(idGen.next(), "Active Gravel", "LIGHT_GRAVEL", isPrimary = true, createdAtMs = 1L)
                repo.saveBike(activeBike)

                // Save a historical ride referencing a bikeId that is no longer present in bikes table (deleted bike scenario)
                val rideId = idGen.next()
                repo.saveRide(
                    Ride(
                        id = rideId,
                        riderId = riderId,
                        bikeId = deletedBikeId,
                        title = "Старый заезд",
                        startedAtMs = 1_770_000_000_000L,
                        endedAtMs = 1_770_003_600_000L,
                        distanceMeters = 18_000.0,
                        startH3Res8 = HexId(0x881f1d4881fffffL),
                        unlockedHexIds = setOf(HexId(0x8a1f1d488007fffL)),
                        provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS, integrityFlag = IntegrityFlag.CLEAN),
                    ),
                )

                val detailVm = RideDetailViewModel(
                    storagePort = repo,
                    circleClipper = testCircleClipper(),
                    redactor = TraVerseRedactor(),
                    scope = vmScope,
                )
                detailVm.onIntent(RideDetailIntent.Load(rideId))
                awaitUntil { !detailVm.uiState.value.isLoading && detailVm.uiState.value.ride != null }

                val loaded = detailVm.uiState.value
                assertTrue(RideHistoryUiFormatter.isRideBikeDeleted(loaded.ride?.bikeId, loaded.bikes))
                assertEquals(
                    RideHistoryUiFormatter.DELETED_BIKE_LABEL_RU,
                    RideHistoryUiFormatter.resolveRideBikeDisplayLabel(loaded.ride?.bikeId, loaded.bikes),
                )
                val safeBikeId = RideHistoryUiFormatter.resolveEditableBikeId(loaded.ride?.bikeId, loaded.bikes)
                assertNull(safeBikeId, "Deleted bikeId must coerce to null before SaveMetadata")

                val savedEffect = async { detailVm.effects.first() }
                detailVm.onIntent(RideDetailIntent.SaveMetadata(title = "Переименованный заезд", bikeId = safeBikeId))
                val effect = savedEffect.await()
                assertTrue(effect is RideDetailEffect.MetadataSaved)
                assertEquals("Переименованный заезд", detailVm.uiState.value.ride?.title)
                assertNull(detailVm.uiState.value.ride?.bikeId)
                assertNull(detailVm.uiState.value.errorMessage)
            } finally {
                closeDb()
            }
        } finally {
            vmScope.cancel()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun bikeReassignmentAndRideDeletionUpdateOdometerAndHexCacheAtomically() = runBlocking {
        val tempRoot = Files.createTempDirectory("trv-odometer-delete-").toFile()
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(33))
            val (repo, closeDb) = openTestStorage(tempRoot)
            try {
                val riderId = idGen.next()
                val bikeA = Bike(idGen.next(), "Bike A", "LIGHT_GRAVEL", isPrimary = true, createdAtMs = 1L)
                val bikeB = Bike(idGen.next(), "Bike B", "ROAD", isPrimary = false, createdAtMs = 2L)
                repo.saveBike(bikeA)
                repo.saveBike(bikeB)

                val uniqueHex = HexId(0x8a1f1d488007fffL)
                val rideId = idGen.next()
                repo.ingestRideWithDeduplication(
                    incoming = Ride(
                        id = rideId,
                        riderId = riderId,
                        bikeId = bikeA.id,
                        title = "Заезд для переноса",
                        startedAtMs = 1_770_000_000_000L,
                        endedAtMs = 1_770_003_600_000L,
                        distanceMeters = 25_000.0,
                        startH3Res8 = HexId(0x881f1d4881fffffL),
                        unlockedHexIds = setOf(uniqueHex),
                        provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS, integrityFlag = IntegrityFlag.CLEAN),
                    ),
                    deduplicator = MultiSourceDeduplicator(),
                )
                assertEquals(25_000.0, repo.getBikeById(bikeA.id)!!.cumulativeDistanceMeters, 0.01)
                assertEquals(0.0, repo.getBikeById(bikeB.id)!!.cumulativeDistanceMeters, 0.01)
                assertEquals(1, repo.getLiveUnlockedHexes().size)

                val detailVm = RideDetailViewModel(repo, testCircleClipper(), TraVerseRedactor(), vmScope)
                detailVm.onIntent(RideDetailIntent.Load(rideId))
                awaitUntil { !detailVm.uiState.value.isLoading && detailVm.uiState.value.ride != null }

                // Reassign ride from Bike A -> Bike B
                val savedEffect = async { detailVm.effects.first() }
                detailVm.onIntent(RideDetailIntent.SaveMetadata(title = "Перенесено на Bike B", bikeId = bikeB.id))
                assertTrue(savedEffect.await() is RideDetailEffect.MetadataSaved)

                assertEquals(0.0, repo.getBikeById(bikeA.id)!!.cumulativeDistanceMeters, 0.01)
                assertEquals(25_000.0, repo.getBikeById(bikeB.id)!!.cumulativeDistanceMeters, 0.01)

                // Delete ride -> Bike B odometer drops back to 0 and unique hex disappears from cache
                val deletedEffect = async { detailVm.effects.first() }
                detailVm.onIntent(RideDetailIntent.DeleteRide)
                assertTrue(deletedEffect.await() is RideDetailEffect.RideDeleted)

                assertEquals(0.0, repo.getBikeById(bikeB.id)!!.cumulativeDistanceMeters, 0.01)
                assertTrue(repo.getLiveUnlockedHexes().isEmpty())
                assertTrue(repo.getAllRideSummaries().isEmpty())
            } finally {
                closeDb()
            }
        } finally {
            vmScope.cancel()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun multiSegmentGeoJsonEmitsIndependentLineStringsWithZeroCrossZoneChordsAndExportAlwaysMasks() = runBlocking {
        val tempRoot = Files.createTempDirectory("trv-geojson-export-").toFile()
        val cacheDir = Files.createTempDirectory("trv-export-cache-").toFile()
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(44))
            val (repo, closeDb) = openTestStorage(tempRoot)
            try {
                val riderId = idGen.next()
                // Active Privacy Zone centered around midpoint (55.7500, 37.6200) radius 500 m
                repo.savePrivacyZone(
                    PrivacyZone(
                        id = idGen.next(),
                        name = "Дом",
                        kind = PrivacyZoneKind.HOME,
                        centerLatDeg = 55.7500,
                        centerLonDeg = 37.6200,
                        radiusMeters = 500.0,
                        jitterLatDeg = 0.0,
                        jitterLonDeg = 0.0,
                        createdAtMs = 1L,
                        active = true,
                    ),
                )

                val rideId = idGen.next()
                // Single track passing straight through the Privacy Zone -> must split into 2 independent segments!
                val points = listOf(
                    TrackPoint(55.7350, 37.6000, 1_770_000_000_000L),
                    TrackPoint(55.7410, 37.6080, 1_770_000_060_000L),
                    TrackPoint(55.7500, 37.6200, 1_770_000_120_000L), // inside Privacy Zone
                    TrackPoint(55.7590, 37.6320, 1_770_000_180_000L),
                    TrackPoint(55.7660, 37.6420, 1_770_000_240_000L),
                )
                repo.saveRide(
                    Ride(
                        id = rideId,
                        riderId = riderId,
                        title = "Трек через Privacy Zone",
                        startedAtMs = 1_770_000_000_000L,
                        endedAtMs = 1_770_000_240_000L,
                        distanceMeters = 4_800.0,
                        startH3Res8 = HexId(0x881f1d4881fffffL),
                        unlockedHexIds = setOf(HexId(0x8a1f1d488007fffL)),
                        track = Track(
                            id = idGen.next(),
                            rideId = rideId,
                            segments = listOf(TrackSegment(index = 0, points = points)),
                        ),
                        provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS, integrityFlag = IntegrityFlag.CLEAN),
                    ),
                )

                // Verify DEM fallback populates elevation when GPS altitude is null
                val detailVm = RideDetailViewModel(
                    storagePort = repo,
                    circleClipper = testCircleClipper(),
                    redactor = TraVerseRedactor(),
                    scope = vmScope,
                    elevationResolver = { lat, _ -> 120.0 + (lat - 55.7350) * 1_000.0 },
                )
                detailVm.onIntent(RideDetailIntent.Load(rideId))
                awaitUntil { !detailVm.uiState.value.isLoading && detailVm.uiState.value.ride != null }

                val maskedState = detailVm.uiState.value
                assertTrue(maskedState.isMaskPrivacyZonesOnPreview)
                assertTrue(maskedState.hasElevationData)
                assertTrue(maskedState.elevationGainMeters > 0.0)
                assertEquals(2, maskedState.displaySegments.size)

                // Build GeoJSON: must produce 2 separate LineStrings, NEVER a single LineString bridging across Privacy Zone
                val fc = RideDetailTrackGeoJsonBuilder.buildSegmentsFeatureCollection(maskedState.displaySegments)
                val features = fc.features().orEmpty()
                assertEquals(2, features.size)
                val line0 = features[0].geometry() as LineString
                val line1 = features[1].geometry() as LineString
                assertEquals(2, line0.coordinates().size)
                assertEquals(2, line1.coordinates().size)
                assertFalse(line0.coordinates().any { it.latitude() == 55.7500 })
                assertFalse(line1.coordinates().any { it.latitude() == 55.7500 })

                val bounds = assertNotNull(RideDetailTrackGeoJsonBuilder.computeBounds(maskedState.displaySegments))
                assertEquals(55.7350, bounds.minLat, 1e-6)
                assertEquals(55.7660, bounds.maxLat, 1e-6)

                // Even after toggling on-device preview to show full track, external GPX & 9:16 export MUST stay masked!
                detailVm.onIntent(RideDetailIntent.ToggleOnDevicePrivacyPreview)
                assertFalse(detailVm.uiState.value.isMaskPrivacyZonesOnPreview)
                assertEquals(1, detailVm.uiState.value.displaySegments.size)

                val gpxEffectDeferred = async { detailVm.effects.first() }
                detailVm.onIntent(RideDetailIntent.ExportGpx(seed = 42L))
                val gpxEffect = gpxEffectDeferred.await() as RideDetailEffect.GpxExportReady
                val gpxFile = RideDetailExportHelper.prepareMaskedGpxFile(
                    cacheDir = cacheDir,
                    rideTitle = "Трек через Privacy Zone",
                    snapshot = gpxEffect.snapshot,
                )
                val gpxXml = gpxFile.readText(Charsets.UTF_8)
                assertEquals(2, "<trkseg>".toRegex().findAll(gpxXml).count(), "Exported GPX must split into 2 <trkseg>")
                assertFalse(gpxXml.contains("55.750000"), "Privacy Zone point must NEVER leak into exported GPX")

                val shareEffectDeferred = async { detailVm.effects.first() }
                detailVm.onIntent(RideDetailIntent.PrepareShareExport(seed = 43L))
                val shareEffect = shareEffectDeferred.await() as RideDetailEffect.ShareExportReady
                val artifact = AndroidShareExportGateway.prepareArtifact(
                    cacheDir = cacheDir,
                    rideTitle = "Трек через Privacy Zone",
                    distanceKmText = "4.8",
                    snapshot = shareEffect.snapshot,
                    theme = TvTheme.AtlasDark,
                    activePrivacyZoneCount = 1,
                    confirmedNewHexCount = 1,
                )
                assertTrue(artifact.gpxFile.isFile)
                assertTrue(artifact.trimmedMeters > 0)
                assertTrue(artifact.summaryText.contains("Privacy Zone"))
            } finally {
                closeDb()
            }
        } finally {
            vmScope.cancel()
            tempRoot.deleteRecursively()
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun rideDetailRouteHidesBottomBarAndPreservesRideIdInNavigationState() {
        var nav = TraVerseNavigationState(backStack = listOf(TraVerseDestination.DataHub))
        assertTrue(nav.isTabBarVisible)
        assertEquals(RootTab.DATA, nav.activeRootTab)

        val sampleId = "01950000-0000-7000-8000-000000000001"
        nav = nav.openRideDetail(sampleId)
        assertEquals(TraVerseDestination.RideDetail, nav.current)
        assertFalse(nav.isTabBarVisible, "RideDetail must auto-hide bottom NavigationBar per Flow 6")
        assertEquals(RootTab.DATA, nav.activeRootTab)
        assertEquals(sampleId, nav.activeRideDetailId)

        val encoded = TraVerseNavigationState.encodeBackStack(nav)
        val restored = TraVerseNavigationState.decodeBackStack(encoded, fallback = TraVerseDestination.DataHub)
        assertEquals(TraVerseDestination.RideDetail, restored.current)
        assertEquals(sampleId, restored.activeRideDetailId)

        val popped = restored.popBack()
        assertEquals(TraVerseDestination.DataHub, popped.current)
        assertTrue(popped.isTabBarVisible)
        assertNull(popped.activeRideDetailId)
    }

    @Test
    fun healthKitRideBlocksExternalShareExport() = runBlocking {
        val tempRoot = Files.createTempDirectory("trv-hk-block-").toFile()
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(55))
            val (repo, closeDb) = openTestStorage(tempRoot)
            try {
                val riderId = idGen.next()
                val rideId = idGen.next()
                repo.saveRide(
                    Ride(
                        id = rideId,
                        riderId = riderId,
                        title = "Apple Health Ride",
                        startedAtMs = 1_770_000_000_000L,
                        endedAtMs = 1_770_003_600_000L,
                        distanceMeters = 15_000.0,
                        startH3Res8 = HexId(0x881f1d4881fffffL),
                        unlockedHexIds = setOf(HexId(0x8a1f1d488007fffL)),
                        provenance = RideProvenance(
                            sourceProvider = SourceProvider.APPLE_HEALTHKIT,
                            integrityFlag = IntegrityFlag.CLEAN,
                            socialVisibilityEligible = false,
                        ),
                    ),
                )

                val detailVm = RideDetailViewModel(repo, testCircleClipper(), TraVerseRedactor(), vmScope)
                detailVm.onIntent(RideDetailIntent.Load(rideId))
                awaitUntil { !detailVm.uiState.value.isLoading && detailVm.uiState.value.ride != null }

                assertFalse(detailVm.uiState.value.isExternalShareAllowed)
                assertNotNull(detailVm.uiState.value.shareBlockedReason)

                val blockedDeferred = async { detailVm.effects.first() }
                detailVm.onIntent(RideDetailIntent.PrepareShareExport(seed = 1L))
                assertTrue(blockedDeferred.await() is RideDetailEffect.ShareBlockedHealthKit)
            } finally {
                closeDb()
            }
        } finally {
            vmScope.cancel()
            tempRoot.deleteRecursively()
        }
    }
}
