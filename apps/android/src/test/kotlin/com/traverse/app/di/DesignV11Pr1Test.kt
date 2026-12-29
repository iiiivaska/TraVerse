package com.traverse.app.di

import com.traverse.adapters.nativebridge.NativeRouteResponse
import com.traverse.adapters.nativebridge.NativeRoutingAdapter
import com.traverse.adapters.nativebridge.NativeRoutingBridge
import com.traverse.adapters.nativebridge.TvRouteCosting
import com.traverse.adapters.nativebridge.TvRouteStatus
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.app.ui.components.offlineStyle
import com.traverse.app.ui.model.BikeProfileRouteSyncPolicy
import com.traverse.app.ui.navigation.RootTab
import com.traverse.app.ui.navigation.TraVerseDestination
import com.traverse.app.ui.navigation.TraVerseNavigationState
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.presentation.atlas.AtlasMapIntent
import com.traverse.presentation.atlas.AtlasMapViewModel
import com.traverse.storage.JvmStorageFactory
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class DesignV11Pr1Test {

    @Test
    fun regionPackRoutingClosesOldAdapterBeforeSwitchingPacksAndReturnsAccurateBoolean() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-v11-pack-routing").toFile()
        try {
            val packA = File(tempRoot, "pack-a").apply { mkdirs() }
            File(packA, "routing.tar").writeBytes(byteArrayOf(1, 2, 3))
            File(packA, "manifest.json").writeText("""{"graph_epoch_id":"epoch-a"}""")

            val packB = File(tempRoot, "pack-b").apply { mkdirs() }
            File(packB, "routing.tar").writeBytes(byteArrayOf(4, 5, 6))
            File(packB, "manifest.json").writeText("""{"graph_epoch_id":"epoch-b"}""")

            val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
            val assembledA = File(cacheDir, "routing/a.tar").apply {
                parentFile?.mkdirs()
                writeBytes(byteArrayOf(1))
            }
            val assembledB = File(cacheDir, "routing/b.tar").apply {
                writeBytes(byteArrayOf(2))
            }

            val events = mutableListOf<String>()
            val nextHandle = AtomicInteger(10)
            val bridge = object : NativeRoutingBridge {
                override fun abiVersion(): Int = 1
                override fun openActor(tilesTarPath: String): Long {
                    events += "open:${File(tilesTarPath).name}"
                    return nextHandle.getAndIncrement().toLong()
                }
                override fun closeActor(actorHandle: Long) {
                    events += "close:$actorHandle"
                }
                override fun workerStackSize(actorHandle: Long): Long = 16L * 1024L * 1024L
                override fun route(
                    actorHandle: Long,
                    waypoints: List<GeoCoordinate>,
                    searchCutoffMeters: Double,
                    stepsFactor: Double,
                ): NativeRouteResponse = NativeRouteResponse(TvRouteStatus.ERR_INVALID_ARG, 0.0, 0.0, 0.0, 0, "")
            }

            val clock = Clock { 1_770_600_000_000L }
            val adapter = NativeRoutingAdapter(
                bridge = bridge,
                clock = clock,
                uuidGenerator = UuidV7Generator(clock, Random(11)),
                redactor = TraVerseRedactor(),
            )

            var activePack = packA
            var failAssembly = false
            val routing = RegionPackRouting(
                packDirectoryProvider = { activePack },
                cache = cacheDir,
                adapter = NativeRoutingActor(adapter),
                assembler = { _, epoch, _ ->
                    events += "assemble:$epoch"
                    if (failAssembly) null
                    else if (epoch == "epoch-a") assembledA.absolutePath else assembledB.absolutePath
                },
            )

            // 1. Open pack A succeeds and caches open handle
            assertTrue(routing.open())
            assertTrue(adapter.isOpen())
            assertEquals(listOf("assemble:epoch-a", "open:a.tar"), events)

            // 2. Repeated open on same pack A is a no-op returning true
            assertTrue(routing.open())
            assertEquals(listOf("assemble:epoch-a", "open:a.tar"), events)

            // 3. Switching to pack B closes pack A's adapter BEFORE assembling/opening pack B!
            activePack = packB
            assertTrue(routing.open())
            assertTrue(adapter.isOpen())
            assertEquals(
                listOf("assemble:epoch-a", "open:a.tar", "close:10", "assemble:epoch-b", "open:b.tar"),
                events,
            )

            // 4. Switching back to pack A when assembly fails still closes pack B and returns false
            activePack = packA
            failAssembly = true
            assertFalse(routing.open())
            assertFalse(adapter.isOpen())
            assertEquals(
                listOf(
                    "assemble:epoch-a",
                    "open:a.tar",
                    "close:10",
                    "assemble:epoch-b",
                    "open:b.tar",
                    "close:11",
                    "assemble:epoch-a",
                ),
                events,
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun activeBikeProfileChangeTriggersPlannedRouteRecomputationWithNewValhallaCosting() = runTest {
        assertFalse(
            BikeProfileRouteSyncPolicy.shouldRecomputePlannedRoute(
                previousProfile = null,
                currentProfile = BikeValhallaProfile.CITY,
                hasPlannedRoute = true,
                isRoutingInProgress = false,
            ),
        )
        assertFalse(
            BikeProfileRouteSyncPolicy.shouldRecomputePlannedRoute(
                previousProfile = BikeValhallaProfile.CITY,
                currentProfile = BikeValhallaProfile.CITY,
                hasPlannedRoute = true,
                isRoutingInProgress = false,
            ),
        )
        assertFalse(
            BikeProfileRouteSyncPolicy.shouldRecomputePlannedRoute(
                previousProfile = BikeValhallaProfile.CITY,
                currentProfile = BikeValhallaProfile.MTB,
                hasPlannedRoute = false,
                isRoutingInProgress = false,
            ),
        )
        assertTrue(
            BikeProfileRouteSyncPolicy.shouldRecomputePlannedRoute(
                previousProfile = BikeValhallaProfile.CITY,
                currentProfile = BikeValhallaProfile.MTB,
                hasPlannedRoute = true,
                isRoutingInProgress = false,
            ),
        )

        val dispatcher = StandardTestDispatcher(testScheduler)
        val clock = Clock { 1_770_600_000_000L }
        val idGen = UuidV7Generator(clock, Random(12))
        val bundle = JvmStorageFactory.createInMemory()
        try {
            val recordedCostings = mutableListOf<TvRouteCosting>()
            val routingAdapter = NativeRoutingAdapter(
                bridge = object : NativeRoutingBridge {
                    override fun abiVersion(): Int = 1
                    override fun openActor(tilesTarPath: String): Long = 42L
                    override fun closeActor(actorHandle: Long) = Unit
                    override fun workerStackSize(actorHandle: Long): Long = 16L * 1024L * 1024L
                    override fun route(
                        actorHandle: Long,
                        waypoints: List<GeoCoordinate>,
                        searchCutoffMeters: Double,
                        stepsFactor: Double,
                    ): NativeRouteResponse = route(actorHandle, waypoints, searchCutoffMeters, stepsFactor, TvRouteCosting.BICYCLE)

                    override fun route(
                        actorHandle: Long,
                        waypoints: List<GeoCoordinate>,
                        searchCutoffMeters: Double,
                        stepsFactor: Double,
                        costing: TvRouteCosting,
                    ): NativeRouteResponse {
                        recordedCostings += costing
                        val poly = if (costing == TvRouteCosting.MTB) "_p~iF~ps|U_ulLnnqC_mqNvxq`@" else "_p~iF~ps|U_ulLnnqC"
                        return NativeRouteResponse(
                            status = TvRouteStatus.OK,
                            distanceMeters = if (costing == TvRouteCosting.MTB) 4800.0 else 3600.0,
                            durationSeconds = 900.0,
                            maxSnapDistanceMeters = 8.0,
                            tilesTraversed = 1,
                            polyline6 = poly,
                        )
                    }
                },
                clock = clock,
                uuidGenerator = idGen,
                redactor = TraVerseRedactor(),
            )
            assertTrue(routingAdapter.open("/tmp/test.tar"))

            val atlasVm = AtlasMapViewModel(
                riderId = idGen.next(),
                storagePort = bundle.repository,
                routingEngine = routingAdapter,
                redactor = TraVerseRedactor(),
                scope = CoroutineScope(dispatcher),
            )
            val waypoints = listOf(GeoCoordinate(55.7510, 37.6170), GeoCoordinate(55.7620, 37.6320))
            var lastProfile: BikeValhallaProfile? = BikeValhallaProfile.CITY
            routingAdapter.setDefaultBikeProfile(BikeValhallaProfile.CITY)
            atlasVm.onIntent(AtlasMapIntent.CalculateRoute(waypoints))
            advanceUntilIdle()
            val cityRoute = atlasVm.uiState.value.plannedRoute
            assertTrue(cityRoute != null)

            // Switch active bike profile CITY -> MTB -> policy triggers automatic recomputation
            val nextProfile = BikeValhallaProfile.MTB
            routingAdapter.setDefaultBikeProfile(nextProfile)
            if (BikeProfileRouteSyncPolicy.shouldRecomputePlannedRoute(
                    previousProfile = lastProfile,
                    currentProfile = nextProfile,
                    hasPlannedRoute = atlasVm.uiState.value.plannedRoute != null,
                    isRoutingInProgress = atlasVm.uiState.value.isRoutingInProgress,
                )
            ) {
                lastProfile = nextProfile
                atlasVm.onIntent(AtlasMapIntent.CalculateRoute(waypoints))
            }
            advanceUntilIdle()

            val mtbRoute = atlasVm.uiState.value.plannedRoute
            assertTrue(mtbRoute != null)
            assertNotEquals(cityRoute.encodedPolyline, mtbRoute.encodedPolyline)
            assertEquals(listOf(TvRouteCosting.CITY, TvRouteCosting.MTB), recordedCostings)
        } finally {
            bundle.close()
        }
    }

    @Test
    fun unifiedFourTabNavigationEnforcesTabBarVisibilityAndThemeRules() {
        var nav = TraVerseNavigationState(backStack = listOf(TraVerseDestination.MapHomeDefault))
        assertTrue(nav.isTabBarVisible)
        assertEquals(RootTab.ATLAS, nav.activeRootTab)

        nav = nav.selectRootTab(RootTab.GARAGE, isDarkTheme = true)
        assertEquals(TraVerseDestination.GarageBikeDetailDefault, nav.current)
        assertTrue(nav.isTabBarVisible)
        assertEquals(RootTab.GARAGE, nav.activeRootTab)
        assertEquals(TvThemeMode.AtlasDark, nav.resolveThemeMode(TvThemeMode.AtlasDark))

        // Pushing secondary EditBike hides NavigationBar and supports popBack()
        nav = nav.navigateTo(TraVerseDestination.GarageEditBike)
        assertFalse(nav.isTabBarVisible)
        assertTrue(nav.canGoBack)
        assertEquals(TraVerseDestination.GarageBikeDetailDefault, nav.popBack().current)

        nav = nav.selectRootTab(RootTab.DATA)
        assertEquals(TraVerseDestination.DataHub, nav.current)
        assertTrue(nav.isTabBarVisible)
        assertFalse(nav.navigateTo(TraVerseDestination.ImportLocalBulkZip).isTabBarVisible)
        assertFalse(nav.navigateTo(TraVerseDestination.SettingsBackupManualZip).isTabBarVisible)

        nav = nav.selectRootTab(RootTab.SETTINGS)
        assertEquals(TraVerseDestination.SettingsHub, nav.current)
        assertTrue(nav.isTabBarVisible)
        assertFalse(nav.navigateTo(TraVerseDestination.SettingsPrivacyZoneEdit).isTabBarVisible)
        assertFalse(nav.navigateTo(TraVerseDestination.MapHomeOffline).isTabBarVisible)
        assertFalse(nav.navigateTo(TraVerseDestination.PaywallProOffer).isTabBarVisible)

        // Onboarding and Active Ride HUD (Sunlight & Night) strictly hide NavigationBar
        assertFalse(TraVerseDestination.OnboardingWelcomeZeroLogin.isTabBarVisible)
        assertFalse(TraVerseDestination.RideHudActiveSunlight.isTabBarVisible)
        assertFalse(TraVerseDestination.RideHudActiveNight.isTabBarVisible)
        assertEquals(
            TvThemeMode.AtlasDark,
            TraVerseNavigationState(listOf(TraVerseDestination.RideHudActiveNight))
                .resolveThemeMode(TvThemeMode.AtlasLight),
        )
    }

    @Test
    fun offlineAtlasStyleUsesCartography30MineralTokensInLightAndDark() {
        val fakeTiles = File("/tmp/basemap.pmtiles")
        val dayTheme = TvTheme.Alabaster.mapFog
        val dayJson = offlineStyle(fakeTiles, TvTheme.Alabaster, relief = false)
        assertTrue(dayJson.contains(dayTheme.landHex))
        assertTrue(dayJson.contains(dayTheme.parkHex))
        assertTrue(dayJson.contains(dayTheme.forestHex))
        assertTrue(dayJson.contains(dayTheme.waterHex))
        assertTrue(dayJson.contains(dayTheme.roadMotorwayCasingHex))
        assertTrue(dayJson.contains(dayTheme.cyclewayHex))
        assertTrue(dayJson.contains(dayTheme.plannedRouteHex))
        assertTrue(dayJson.contains("© OpenStreetMap contributors"))

        val nightTheme = TvTheme.Obsidian.mapFog
        val nightJson = offlineStyle(fakeTiles, TvTheme.Obsidian, relief = false)
        assertTrue(nightJson.contains(nightTheme.landHex))
        assertTrue(nightJson.contains(nightTheme.parkHex))
        assertTrue(nightJson.contains(nightTheme.forestHex))
        assertTrue(nightJson.contains(nightTheme.waterHex))
        assertTrue(nightJson.contains(nightTheme.waterStrokeHex))
        assertTrue(nightJson.contains(nightTheme.roadMajorHex))
        assertTrue(nightJson.contains(nightTheme.frontierStrokeHex))
    }

    @Test
    fun padsWearScrubberPersistsSignedOffsetsOnZeroKmBike() {
        val tempDir = Files.createTempDirectory("traverse-v11-pads-store").toFile()
        try {
            val file = File(tempDir, AndroidFileMaintenanceStore.DEFAULT_FILENAME)
            val idGen = UuidV7Generator(Clock { 1_770_600_000_000L }, Random(13))
            val bikeId = idGen.next()
            val store1 = AndroidFileMaintenanceStore(file)
            store1.setPadsWearFraction(bikeId = bikeId, bikeTotalKm = 0.0, wearFraction = 0.60f)

            val store2 = AndroidFileMaintenanceStore(file)
            val reloaded = store2.getWearOffsets(bikeId)
            assertEquals(0.60f, reloaded.padsWearFraction(0.0), 0.01f)
            assertEquals(900.0, reloaded.padsCurrentKm(0.0), 1.0)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun bikeProfileSyncDoesNotOverwriteLastRoutedProfileWhileRoutingInProgress() {
        // 1. Before any planned route exists, evaluate MUST preserve previousProfile (null -> null, CITY -> CITY).
        val noRouteInitial = BikeProfileRouteSyncPolicy.evaluate(
            previousProfile = null,
            currentProfile = BikeValhallaProfile.CITY,
            hasPlannedRoute = false,
            isRoutingInProgress = false,
        )
        assertEquals(null, noRouteInitial.nextLastRoutedProfile)
        assertFalse(noRouteInitial.shouldRecompute)

        val noRoutePreservePrevious = BikeProfileRouteSyncPolicy.evaluate(
            previousProfile = BikeValhallaProfile.CITY,
            currentProfile = BikeValhallaProfile.MTB,
            hasPlannedRoute = false,
            isRoutingInProgress = false,
        )
        assertEquals(BikeValhallaProfile.CITY, noRoutePreservePrevious.nextLastRoutedProfile)
        assertFalse(noRoutePreservePrevious.shouldRecompute)

        // 2. Once a planned route exists, initial baseline records CITY without redundant recompute.
        val initDecision = BikeProfileRouteSyncPolicy.evaluate(
            previousProfile = null,
            currentProfile = BikeValhallaProfile.CITY,
            hasPlannedRoute = true,
            isRoutingInProgress = false,
        )
        assertEquals(BikeValhallaProfile.CITY, initDecision.nextLastRoutedProfile)
        assertFalse(initDecision.shouldRecompute)

        // 3. User rapidly switches CITY -> ROAD -> MTB while routing is in progress:
        //    lastRoutedBikeProfile MUST remain CITY and must NOT be overwritten.
        var lastRouted = initDecision.nextLastRoutedProfile
        val midFlightRoad = BikeProfileRouteSyncPolicy.evaluate(
            previousProfile = lastRouted,
            currentProfile = BikeValhallaProfile.ROAD,
            hasPlannedRoute = true,
            isRoutingInProgress = true,
        )
        assertEquals(BikeValhallaProfile.CITY, midFlightRoad.nextLastRoutedProfile)
        assertFalse(midFlightRoad.shouldRecompute)
        lastRouted = midFlightRoad.nextLastRoutedProfile

        val midFlightMtb = BikeProfileRouteSyncPolicy.evaluate(
            previousProfile = lastRouted,
            currentProfile = BikeValhallaProfile.MTB,
            hasPlannedRoute = true,
            isRoutingInProgress = true,
        )
        assertEquals(BikeValhallaProfile.CITY, midFlightMtb.nextLastRoutedProfile)
        assertFalse(midFlightMtb.shouldRecompute)
        lastRouted = midFlightMtb.nextLastRoutedProfile

        // 4. Once in-flight routing finishes (isRoutingInProgress -> false), policy MUST
        //    recompute for MTB and advance lastRoutedBikeProfile to MTB.
        val settledMtb = BikeProfileRouteSyncPolicy.evaluate(
            previousProfile = lastRouted,
            currentProfile = BikeValhallaProfile.MTB,
            hasPlannedRoute = true,
            isRoutingInProgress = false,
        )
        assertEquals(BikeValhallaProfile.MTB, settledMtb.nextLastRoutedProfile)
        assertTrue(settledMtb.shouldRecompute)
    }

    @Test
    fun paywallDismissAndEmptyRideDiscardPreserveDarkThemeOnAtlasReturn() {
        val idGen = UuidV7Generator(Clock { 1_770_600_000_000L }, Random(14))
        val rideId = idGen.next()

        // EmptyRideDiscarded from Night HUD with Dark theme enabled returns to MapHomeDark
        val nightHud = TraVerseNavigationState(
            backStack = listOf(TraVerseDestination.MapHomeDark, TraVerseDestination.RideHudActiveNight),
        )
        val afterDiscardDark = nightHud.applyActiveRideEffect(
            effect = com.traverse.presentation.ride.ActiveRideHudEffect.EmptyRideDiscarded(rideId),
            isDarkTheme = true,
        )
        assertEquals(TraVerseDestination.MapHomeDark, afterDiscardDark.current)
        assertEquals(TvThemeMode.AtlasDark, afterDiscardDark.resolveThemeMode(TvThemeMode.AtlasDark))

        // EmptyRideDiscarded with Light theme enabled returns to MapHomeDefault
        val afterDiscardLight = nightHud.applyActiveRideEffect(
            effect = com.traverse.presentation.ride.ActiveRideHudEffect.EmptyRideDiscarded(rideId),
            isDarkTheme = false,
        )
        assertEquals(TraVerseDestination.MapHomeDefault, afterDiscardLight.current)
        assertEquals(TvThemeMode.AtlasLight, afterDiscardLight.resolveThemeMode(TvThemeMode.AtlasLight))

        // PaywallEffect.Dismissed via selectRootTab(RootTab.ATLAS, isDarkTheme = true) preserves Dark theme
        val onPaywall = TraVerseNavigationState(
            backStack = listOf(TraVerseDestination.SettingsHub, TraVerseDestination.PaywallProOffer),
        )
        val afterPaywallDismissDark = onPaywall.selectRootTab(RootTab.ATLAS, isDarkTheme = true)
        assertEquals(TraVerseDestination.MapHomeDark, afterPaywallDismissDark.current)
        assertEquals(TvThemeMode.AtlasDark, afterPaywallDismissDark.resolveThemeMode(TvThemeMode.AtlasDark))

        val afterPaywallDismissLight = onPaywall.selectRootTab(RootTab.ATLAS, isDarkTheme = false)
        assertEquals(TraVerseDestination.MapHomeDefault, afterPaywallDismissLight.current)
        assertEquals(TvThemeMode.AtlasLight, afterPaywallDismissLight.resolveThemeMode(TvThemeMode.AtlasLight))
    }
}
