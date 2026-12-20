package com.traverse.app.ui

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.app.di.BikeWearOffsets
import com.traverse.app.di.SqliteMaintenanceScheduleStore
import com.traverse.app.ui.components.AtlasBackdropStyle
import com.traverse.app.ui.components.LiveMapOverlayPolicy
import com.traverse.app.ui.components.bikeWearColorByRemainingResource
import com.traverse.app.ui.components.bikeWearStatusBadgeByRemainingRu
import com.traverse.app.ui.components.detectBike3DComponentTap
import com.traverse.app.ui.components.rootTabDisplayLabelRu
import com.traverse.app.ui.components.rootTabTvIcon
import com.traverse.app.ui.flows.AtlasTimeLapseUiFormatter
import com.traverse.app.ui.flows.GARAGE_PROFILE_SEGMENTS
import com.traverse.app.ui.flows.JournalSegment
import com.traverse.app.ui.flows.RideDetailTrackGeoJsonBuilder
import com.traverse.app.ui.flows.RideHistoryUiFormatter
import com.traverse.app.ui.model.BikeGarageWearHelper
import com.traverse.app.ui.model.GarageWearComponent
import com.traverse.app.ui.model.PendingBikeWearDraft
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.app.ui.navigation.RootTab
import com.traverse.app.ui.navigation.TraVerseDestination
import com.traverse.app.ui.navigation.TraVerseNavigationState
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvVisualPreset
import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.garage.Bike3DCameraPreset
import com.traverse.domain.garage.Bike3DComponentRole
import com.traverse.domain.garage.ProceduralBike3DModel
import com.traverse.domain.model.Bike
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.RideSummary
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.territory.HexNeighborResolver
import com.traverse.domain.territory.TimeLapsePlaybackSpeed
import com.traverse.domain.territory.TimeLapseScope
import com.traverse.presentation.privacy.PrivacyZoneIntent
import com.traverse.presentation.privacy.PrivacyZoneUiState
import com.traverse.presentation.timelapse.AtlasTimeLapseEffect
import com.traverse.presentation.timelapse.AtlasTimeLapseIntent
import com.traverse.presentation.timelapse.AtlasTimeLapseUiState
import com.traverse.presentation.timelapse.AtlasTimeLapseViewModel
import com.traverse.storage.StorageRepository
import com.traverse.storage.db.cache.UnlockedHexCacheDatabase
import com.traverse.storage.db.hk.HealthKitDatabase
import com.traverse.storage.db.main.MainDatabase
import java.io.File
import java.nio.file.Files
import java.time.ZoneOffset
import java.util.Properties
import kotlin.math.min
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

class TraVerse20LogbookGarageSettingsTest {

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

    private suspend fun awaitUntil(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            delay(15L)
        }
        assertTrue(predicate(), "Condition did not become true within ${timeoutMs}ms")
    }

    @Test
    fun cleanFourTabNavigationOrderIconsAndSettingsDataMigration() {
        assertEquals(
            listOf(RootTab.ATLAS, RootTab.DATA, RootTab.GARAGE, RootTab.SETTINGS),
            RootTab.entries,
        )
        assertEquals(
            listOf("Карта", "Журнал", "Гараж", "Настройки"),
            RootTab.entries.map(::rootTabDisplayLabelRu),
        )
        assertEquals(
            listOf(TvIcon.Map, TvIcon.Journal, TvIcon.Bicycle, TvIcon.Settings),
            RootTab.entries.map(::rootTabTvIcon),
        )
        assertEquals(listOf("Поездки", "Прогресс"), JournalSegment.entries.map { it.labelRu })

        // Disbanded Data junk drawer: Import & Backup now belong strictly to Settings tab!
        assertEquals(RootTab.SETTINGS, TraVerseDestination.ImportLocalBulkZip.rootTab)
        assertEquals(RootTab.SETTINGS, TraVerseDestination.SettingsBackupManualZip.rootTab)
        assertEquals(RootTab.SETTINGS, TraVerseDestination.SettingsPrivacyZoneEdit.rootTab)
        assertEquals(RootTab.SETTINGS, TraVerseDestination.MapHomeOffline.rootTab)

        // AtlasTimeLapse belongs to Journal (DATA) and runs full-screen without bottom tab bar
        assertEquals(RootTab.DATA, TraVerseDestination.AtlasTimeLapse.rootTab)
        assertFalse(TraVerseDestination.AtlasTimeLapse.isTabBarVisible)

        var nav = TraVerseNavigationState(backStack = listOf(TraVerseDestination.DataHub))
        assertTrue(nav.isTabBarVisible)
        nav = nav.navigateTo(TraVerseDestination.AtlasTimeLapse)
        assertFalse(nav.isTabBarVisible)
        assertTrue(nav.canGoBack)
        assertEquals(TraVerseDestination.DataHub, nav.popBack().current)
    }

    @Test
    fun journalMonthGroupingAndRideDetailElevationScrubGeoJsonWorkCleanly() {
        val clock = Clock { 1_770_000_000_000L }
        val idGen = UuidV7Generator(clock, Random(71))
        val riderId = idGen.next()
        val decRide = RideSummary(
            id = idGen.next(),
            riderId = riderId,
            bikeId = null,
            questId = null,
            title = "Зимний выезд",
            startedAtMs = 1_797_321_600_000L, // 2026-12-15T08:00:00Z
            endedAtMs = 1_797_324_840_000L,
            distanceMeters = 18_400.0,
            unlockedHexCount = 14,
            provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS, integrityFlag = IntegrityFlag.CLEAN),
        )
        val novRide = RideSummary(
            id = idGen.next(),
            riderId = riderId,
            bikeId = null,
            questId = null,
            title = "Ноябрьский гравий",
            startedAtMs = 1_794_729_600_000L, // 2026-11-15T08:00:00Z
            endedAtMs = 1_794_733_200_000L,
            distanceMeters = 31_200.0,
            unlockedHexCount = 21,
            provenance = RideProvenance(sourceProvider = SourceProvider.FILE_IMPORT_GPX, integrityFlag = IntegrityFlag.CLEAN),
        )

        val groups = RideHistoryUiFormatter.groupSummariesByMonth(
            summaries = listOf(decRide, novRide),
            zoneId = ZoneOffset.UTC,
        )
        assertEquals(2, groups.size)
        assertEquals("2026-12", groups[0].monthKey)
        assertEquals("2026-11", groups[1].monthKey)
        assertEquals(1, groups[0].rides.size)
        assertEquals("54 мин", RideHistoryUiFormatter.formatDurationHuman(54L * 60_000L))
        assertEquals("+14 новых гексов", RideHistoryUiFormatter.formatNewHexesStripRu(14))
        assertEquals("+1 новый гекс", RideHistoryUiFormatter.formatNewHexesStripRu(1))
        assertEquals("+3 новых гекса", RideHistoryUiFormatter.formatNewHexesStripRu(3))

        val segs = listOf(
            TrackSegment(
                index = 0,
                points = listOf(
                    TrackPoint(55.7500, 37.6100, 1_000L, altitudeMeters = 120.0),
                    TrackPoint(55.7600, 37.6200, 2_000L, altitudeMeters = 155.0),
                ),
            ),
        )
        val flat = RideDetailTrackGeoJsonBuilder.flattenCoordinates(segs)
        assertEquals(2, flat.size)
        assertEquals(1, RideDetailTrackGeoJsonBuilder.buildScrubPointFeatureCollection(flat.first()).features()?.size)
        assertEquals(0, RideDetailTrackGeoJsonBuilder.buildScrubPointFeatureCollection(null).features()?.size)
    }

    @Test
    fun timeLapseRespectsReduceMotionPrivacyZoneMaskingAndShareSafeEraPostcard() = runBlocking {
        val tempRoot = Files.createTempDirectory("trv-pr7a-timelapse-").toFile()
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(72))
            val (repo, closeDb) = openTestStorage(tempRoot)
            try {
                val riderId = idGen.next()
                val homeHex = HexId(0x8a1f1d488007fffL)
                val parkHex = HexId(0x8a1f1d48800ffffL)
                val hkHex = HexId(0x8a1f1d488017fffL)
                val startRes8 = HexId(0x881f1d4881fffffL)

                val coords = mapOf(
                    homeHex to GeoCoordinate(55.7500, 37.6100), // inside home privacy zone
                    parkHex to GeoCoordinate(55.7850, 37.6500), // outside privacy zone (~4.5 km away)
                    hkHex to GeoCoordinate(55.7920, 37.6600), // HealthKit-only -> must be excluded from share snapshot!
                )
                repo.savePrivacyZone(
                    PrivacyZone(
                        id = idGen.next(),
                        name = "Дом",
                        kind = PrivacyZoneKind.HOME,
                        centerLatDeg = 55.7500,
                        centerLonDeg = 37.6100,
                        radiusMeters = 500.0,
                        jitterLatDeg = 0.0,
                        jitterLonDeg = 0.0,
                        createdAtMs = 1_770_000_000_000L,
                        active = true,
                    ),
                )
                repo.saveRide(
                    Ride(
                        id = idGen.next(),
                        riderId = riderId,
                        title = "Первый выезд",
                        startedAtMs = 1_770_000_000_000L,
                        endedAtMs = 1_770_003_600_000L,
                        distanceMeters = 12_400.0,
                        startH3Res8 = startRes8,
                        unlockedHexIds = setOf(homeHex, parkHex),
                        provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS, integrityFlag = IntegrityFlag.CLEAN),
                    ),
                )
                repo.saveRide(
                    Ride(
                        id = idGen.next(),
                        riderId = riderId,
                        title = "Apple Health Ride",
                        startedAtMs = 1_770_086_400_000L,
                        endedAtMs = 1_770_090_000_000L,
                        distanceMeters = 15_000.0,
                        startH3Res8 = startRes8,
                        unlockedHexIds = setOf(hkHex),
                        provenance = RideProvenance(
                            sourceProvider = SourceProvider.APPLE_HEALTHKIT,
                            integrityFlag = IntegrityFlag.CLEAN,
                            socialVisibilityEligible = false,
                        ),
                    ),
                )

                val vm = AtlasTimeLapseViewModel(
                    storagePort = repo,
                    redactor = TraVerseRedactor(),
                    scope = vmScope,
                    hexCenterResolver = { coords[it] },
                    privacyTrimSeed = 42L,
                    maskPrivacyZonesByDefault = true,
                )

                // Reduce Motion ON: autoPlay = false, 2 Hz (500ms), Privacy Zone masking ON by default!
                vm.onIntent(AtlasTimeLapseIntent.Load(reduceMotionEnabled = true))
                awaitUntil { !vm.uiState.value.isLoading && vm.uiState.value.timeline != null }

                val loaded = vm.uiState.value
                assertTrue(loaded.maskPrivacyZones, "Privacy Zone masking MUST be ON by default")
                assertFalse(loaded.isPlaying, "Reduce Motion MUST disable auto-play on open")
                assertEquals(AtlasTimeLapseUiState.REDUCE_MOTION_FRAME_DELAY_MS, loaded.frameDelayMs)
                assertFalse(loaded.visibleHexes.any { it.hexId == homeHex }, "Home Privacy Zone hex must be masked out")
                assertTrue(loaded.visibleHexes.any { it.hexId == parkHex })

                // Speed toggle cycles 1x <-> 2x cleanly
                assertEquals(TimeLapsePlaybackSpeed.FAST_2X, AtlasTimeLapseUiFormatter.nextSpeed(TimeLapsePlaybackSpeed.NORMAL_1X))
                assertEquals(TimeLapsePlaybackSpeed.NORMAL_1X, AtlasTimeLapseUiFormatter.nextSpeed(TimeLapsePlaybackSpeed.FAST_2X))

                // PrepareShareSnapshot enforces SHARE_SAFE_NON_HEALTHKIT + privacyZonesMasked = true
                val shareDeferred = async { vm.effects.first { it is AtlasTimeLapseEffect.ShareSnapshotReady } }
                vm.onIntent(AtlasTimeLapseIntent.PrepareShareSnapshot)
                val ready = shareDeferred.await() as AtlasTimeLapseEffect.ShareSnapshotReady
                assertEquals(TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT, ready.snapshot.scope)
                assertTrue(ready.snapshot.privacyZonesMasked)
                assertFalse(ready.snapshot.visibleHexes.any { it.hexId == hkHex }, "HealthKit hex must NEVER leak to 9:16 Era Postcard")
                assertFalse(ready.snapshot.visibleHexes.any { it.hexId == homeHex }, "Privacy Zone hex must NEVER leak to 9:16 Era Postcard")

                val eraSpec = AtlasTimeLapseUiFormatter.buildEraPostcardSpec(
                    regionName = "Москва",
                    snapshot = ready.snapshot,
                    activePrivacyZones = repo.getAllPrivacyZones(),
                    hexCenterResolver = { coords[it] },
                    neighborResolver = HexNeighborResolver { listOf(it) },
                )
                assertTrue(eraSpec.showPrivacyZoneChip)
                assertEquals("ДОМ СКРЫТ", eraSpec.headerBadgeText)
                assertTrue(eraSpec.headlineText.startsWith("Москва"))
                assertTrue(eraSpec.islandStatText.contains("12,4 км"))
            } finally {
                closeDb()
            }
        } finally {
            vmScope.cancel()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun garageInitialChainKmPersistsAcrossRestartAndElevatedWearTapFocusWorks() = runBlocking {
        val tempRoot = Files.createTempDirectory("trv-pr7a-garage-p1-3-").toFile()
        try {
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(73))
            val (repo, closeDb) = openTestStorage(tempRoot)
            try {
                // P1-3 regression: new bike with 0 km total odometer and initialChainKm = 185 (limit 500 km), initialPadsKm = 600 (limit 2500 km)
                val bikeId = idGen.next()
                repo.saveBike(
                    Bike(
                        id = bikeId,
                        name = "Canyon Grail CF SL 7",
                        brand = BikeValhallaProfile.LIGHT_GRAVEL.storageCode,
                        isPrimary = true,
                        cumulativeDistanceMeters = 0.0,
                        createdAtMs = clock.nowEpochMs(),
                    ),
                )
                val draft = PendingBikeWearDraft(
                    initialChainKm = 185.0,
                    chainLimitKm = 500.0,
                    initialPadsKm = 600.0,
                    padsLimitKm = 2500.0,
                )
                val offsets = BikeGarageWearHelper.buildOffsetsForDraft(bikeTotalKm = 0.0, draft = draft)
                val store1 = SqliteMaintenanceScheduleStore(repo, idGen, clock)
                store1.setWearOffsets(bikeId, offsets)

                // Reopen fresh store (simulates process restart / screen re-entry) -> MUST NOT reset to 0!
                val store2 = SqliteMaintenanceScheduleStore(repo, idGen, clock)
                val reloaded = store2.getWearOffsets(bikeId)
                assertEquals(185.0, reloaded.chainCurrentKm(bikeTotalKm = 0.0), 0.1)
                assertEquals(500.0, reloaded.chainLimitKm, 0.1)
                assertEquals(600.0, reloaded.padsCurrentKm(bikeTotalKm = 0.0), 0.1)
                assertEquals(2500.0, reloaded.padsLimitKm, 0.1)

                // After riding 45 km, chain advances cleanly to 230 km (185 + 45)
                assertEquals(230.0, reloaded.chainCurrentKm(bikeTotalKm = 45.0), 0.1)
                assertEquals(645.0, reloaded.padsCurrentKm(bikeTotalKm = 45.0), 0.1)
            } finally {
                closeDb()
            }
        } finally {
            tempRoot.deleteRecursively()
        }

        // Verify TraVerse 2.0 elevated wear color thresholds (>40% ok, 16-40% soon, <=15% overdue) across all 3 themes
        for (preset in TvVisualPreset.entries) {
            val colors = TvTheme.resolve(preset).colors
            assertEquals(colors.wearOk, bikeWearColorByRemainingResource(wearFraction = 0.18f, colors = colors)) // 82% remaining
            assertEquals(colors.wearSoon, bikeWearColorByRemainingResource(wearFraction = 0.70f, colors = colors)) // 30% remaining
            assertEquals(colors.wearOverdue, bikeWearColorByRemainingResource(wearFraction = 0.88f, colors = colors)) // 12% remaining
        }
        assertEquals("82%", bikeWearStatusBadgeByRemainingRu(0.18f))
        assertEquals("Скоро ТО", bikeWearStatusBadgeByRemainingRu(0.70f))
        assertEquals("Пора на ТО", bikeWearStatusBadgeByRemainingRu(0.88f))
        assertEquals(listOf("Гравел", "Шоссе", "Город", "MTB"), GARAGE_PROFILE_SEGMENTS.map { it.second })

        // Verify tap-to-focus hit-test on 3D bike chain vs brake rotors
        val segments = ProceduralBike3DModel.projectRig(
            profile = BikeValhallaProfile.LIGHT_GRAVEL,
            yawRadians = Bike3DCameraPreset.THREE_QUARTER.yawRadians,
            pitchRadians = Bike3DCameraPreset.THREE_QUARTER.pitchRadians,
        )
        val width = 800f
        val height = 440f
        val scale = min((width * 0.86f) / 1.92f, (height * 0.72f) / 1.18f)
        val cx = width * 0.50f
        val cy = height * 0.54f

        val chainSeg = assertNotNull(segments.firstOrNull { it.role == Bike3DComponentRole.CHAIN_DRIVETRAIN })
        val chainTapX = cx + ((chainSeg.startX + chainSeg.endX) * 0.5f) * scale
        val chainTapY = cy + ((chainSeg.startY + chainSeg.endY) * 0.5f) * scale
        assertEquals(
            GarageWearComponent.CHAIN,
            detectBike3DComponentTap(chainTapX, chainTapY, width, height, segments),
        )

        val brakeSeg = assertNotNull(segments.firstOrNull { it.role == Bike3DComponentRole.BRAKE_CALIPERS_ROTORS })
        val brakeTapX = cx + ((brakeSeg.startX + brakeSeg.endX) * 0.5f) * scale
        val brakeTapY = cy + ((brakeSeg.startY + brakeSeg.endY) * 0.5f) * scale
        assertEquals(
            GarageWearComponent.PADS,
            detectBike3DComponentTap(brakeTapX, brakeTapY, width, height, segments),
        )
        assertNull(detectBike3DComponentTap(10f, 10f, width, height, segments))
    }

    @Test
    fun privacyZoneLiveMapEditorWorksWithoutManualLatLonAndHumanRussianCopyGuardPasses() {
        // Live map center directly enables saving Privacy Zone without manual lat/lon text fields (500 m .. 3 km)
        val mapCenter = GeoCoordinate(55.7558, 37.6173)
        val projected = TraVerseUiProjector.projectPrivacyZone(
            state = PrivacyZoneUiState(accessState = AccessState.FREE, hasLoaded = true),
            sliderFractionOverride = 1.0f,
            selectedCenter = mapCenter,
            editingPrivacyZoneId = null,
        )
        assertTrue(projected.canSave)
        assertEquals(3000.0, projected.radiusMeters)
        assertEquals("3 км", projected.radiusLabel)
        assertTrue(projected.saveIntent is PrivacyZoneIntent.CreateZone)
        assertFalse(
            LiveMapOverlayPolicy.shouldRenderPlannedRoute(
                backdrop = AtlasBackdropStyle.PRIVACY_ZONE_EDIT,
                isManualRouteBuilderActive = false,
                isExactRouteBuilderActive = false,
                hasPlannedRoute = true,
            ),
        )

        // Source-level Anti-Slop Law #8 & #9 guard across PR-20-7a UI screens
        val repoRoot = File(".").canonicalFile
        val screensDir = if (File(repoRoot, "src/main/kotlin/com/traverse/app/ui/flows").isDirectory) {
            File(repoRoot, "src/main/kotlin/com/traverse/app/ui/flows")
        } else {
            File(repoRoot, "apps/android/src/main/kotlin/com/traverse/app/ui/flows")
        }
        val checkedFiles = listOf(
            "ImportPrivacyGarageBackupScreens.kt",
            "RideHistoryAndDetailScreens.kt",
            "AtlasTimeLapseScreen.kt",
            "PaywallFlowScreens.kt",
        )
        val bannedTokens = listOf(
            "Широта (lat)",
            "Долгота (lon)",
            "ПЕРЕСЧИТАТЬ ПРОБЕГ",
            "main.sqlite",
            "SHA-256",
            "persisted jitter",
            "БЕЗ МАНИПУЛЯЦИЙ",
            "[-90..90]",
            "<trkseg>",
            "ZIP-SLIP",
            "★",
            "Продолжить бесплатно ×",
        )
        for (fileName in checkedFiles) {
            val file = File(screensDir, fileName)
            assertTrue(file.isFile, "Expected UI file to exist: ${file.absolutePath}")
            val content = file.readText(Charsets.UTF_8)
            for (banned in bannedTokens) {
                assertFalse(
                    content.contains(banned),
                    "Anti-Slop violation: found banned token '$banned' in $fileName",
                )
            }
        }
    }
}
