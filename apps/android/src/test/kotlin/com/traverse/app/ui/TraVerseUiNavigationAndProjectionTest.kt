package com.traverse.app.ui

import com.traverse.app.ui.model.PrivacyZoneChooserAction
import com.traverse.app.ui.model.PrivacyZoneEditorCoordinator
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.app.ui.navigation.TraVerseDestination
import com.traverse.app.ui.navigation.TraVerseFlow
import com.traverse.app.ui.navigation.TraVerseNavigationState
import com.traverse.app.ui.support.TraVerseLegalLinks
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.ProductSku
import com.traverse.domain.model.Bike
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.GeoCoordinate
import com.traverse.presentation.privacy.PrivacyZoneIntent
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Territory
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.presentation.atlas.AtlasMapUiState
import com.traverse.presentation.garage.BikeGarageItem
import com.traverse.presentation.garage.BikeGarageUiState
import com.traverse.presentation.garage.MaintenanceDueStatus
import com.traverse.presentation.garage.MaintenanceScheduleStatus
import com.traverse.presentation.imports.BulkImportPhase
import com.traverse.presentation.imports.BulkImportUiState
import com.traverse.presentation.paywall.PaywallUiState
import com.traverse.presentation.privacy.PrivacyZoneUiState
import com.traverse.presentation.ride.ActiveRideHudEffect
import com.traverse.presentation.ride.ActiveRideHudUiState
import com.traverse.presentation.ride.RideRecordingPhase
import com.traverse.presentation.summary.PostRideSummaryUiState
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TraVerseUiNavigationAndProjectionTest {

    private val idGen = UuidV7Generator(Clock { 1_770_000_000_000L }, Random(102))

    @Test
    fun coversAllFiveFlowsAndCanonicalFigmaScreensIncludingV11() {
        assertEquals(26, TraVerseDestination.entries.size)
        val countsByFlow = TraVerseDestination.entries.groupingBy { it.flow }.eachCount()
        assertEquals(4, countsByFlow[TraVerseFlow.ONBOARDING])
        assertEquals(5, countsByFlow[TraVerseFlow.ATLAS_MAP])
        assertEquals(5, countsByFlow[TraVerseFlow.RIDE_HUD_AND_POST_RIDE])
        assertEquals(10, countsByFlow[TraVerseFlow.IMPORT_PRIVACY_GARAGE_BACKUP])
        assertEquals(2, countsByFlow[TraVerseFlow.PAYWALL])

        val figmaNodeIds = TraVerseDestination.entries.map { it.figmaNodeId }.toSet()
        assertEquals(26, figmaNodeIds.size)
        assertNotNull(TraVerseDestination.fromRouteName("Map/Home/Dark"))
        assertEquals(TraVerseDestination.MapHomeDark, TraVerseDestination.fromRouteName("MapHomeDark"))
        assertEquals(TraVerseDestination.DataHub, TraVerseDestination.fromRouteName("DataHub"))
        assertEquals(TraVerseDestination.DataMilestoneShareCard, TraVerseDestination.fromRouteName("DataMilestoneShareCard"))
        assertEquals(TraVerseDestination.RideDetail, TraVerseDestination.fromRouteName("RideDetail"))
        assertEquals(TraVerseDestination.AtlasTimeLapse, TraVerseDestination.fromRouteName("AtlasTimeLapse"))
        assertEquals(TraVerseDestination.SettingsHub, TraVerseDestination.fromRouteName("SettingsHub"))
        assertEquals(TraVerseDestination.GarageEditBike, TraVerseDestination.fromRouteName("GarageEditBike"))
        assertEquals(TraVerseDestination.RideHudActiveNight, TraVerseDestination.fromRouteName("RideHudActiveNight"))
        assertNull(TraVerseDestination.fromRouteName("UnknownScreen"))
    }

    @Test
    fun enforcesThemeResolutionAndBackStackTransitions() {
        var nav = TraVerseNavigationState()
        assertEquals(TraVerseDestination.OnboardingWelcomeZeroLogin, nav.current)
        assertFalse(nav.canGoBack)
        assertEquals(TvThemeMode.AtlasLight, nav.resolveThemeMode())

        nav = nav.navigateTo(TraVerseDestination.MapHomeDark)
        assertTrue(nav.canGoBack)
        assertEquals(TvThemeMode.AtlasDark, nav.resolveThemeMode(overrideMode = TvThemeMode.AtlasLight))

        // SunlightHUD must never lose opaque high-contrast mode during handlebar ride screens
        nav = nav.navigateTo(TraVerseDestination.RideHudActiveSunlight)
        assertEquals(TvThemeMode.SunlightHud, nav.resolveThemeMode(overrideMode = TvThemeMode.AtlasDark))
        nav = nav.navigateTo(TraVerseDestination.RideHudGpsLostTunnel)
        assertEquals(TvThemeMode.SunlightHud, nav.resolveThemeMode(overrideMode = TvThemeMode.AtlasLight))

        nav = nav.navigateTo(TraVerseDestination.PostRideShareCardPrivacyZone)
        assertEquals(TvThemeMode.AtlasDark, nav.resolveThemeMode())

        nav = nav.popBack()
        assertEquals(TraVerseDestination.RideHudGpsLostTunnel, nav.current)

        nav = nav.resetTo(TraVerseDestination.MapHomeDefault)
        assertFalse(nav.canGoBack)
        assertEquals(TvThemeMode.AtlasLight, nav.resolveThemeMode(overrideMode = TvThemeMode.AtlasDark))
    }

    @Test
    fun projectsAtlasAndActiveRideHudMetricsFromKmpViewModelStates() {
        val riderId = idGen.next()
        val pack = RegionPack(
            packId = "nl-amsterdam",
            name = "Амстердам",
            packVersion = "v2026.12",
            graphEpochId = "epoch-1",
            hexDenominatorVersion = 1,
            valhallaTileIds = listOf("0/003/196"),
            totalRideableHexCount = 1000L,
            sizeBytes = 72L * 1024L * 1024L,
            isDownloaded = true,
            isHomePack = true,
        )
        val hexes = (0 until 250).map { idx ->
            Hex(
                id = HexId(0x8a1f1d488007fffL + idx.toLong()),
                firstUnlockedAtMs = 1_770_000_000_000L,
                provenanceBitmask = Hex.PROVENANCE_NATIVE_GPS,
            )
        }.toSet()

        val atlasProj = TraVerseUiProjector.projectAtlas(
            AtlasMapUiState(
                territory = Territory(riderId = riderId, unlockedHexes = hexes),
                regionPacks = listOf(pack),
                activeRegionPackId = pack.packId,
                unlockedHexCountByPackId = mapOf(pack.packId to 250),
                isOffline = true,
            ),
        )
        assertEquals(250, atlasProj.unlockedHexCount)
        assertEquals(25, atlasProj.explorationPercent)
        assertEquals("25% · 250 ГЕКС", atlasProj.districtProgressValue)
        assertEquals(72, atlasProj.activePackSizeMb)
        assertTrue(atlasProj.isOffline)
        assertFalse(atlasProj.isColdStart)

        val hudProj = TraVerseUiProjector.projectRideHud(
            ActiveRideHudUiState(
                phase = RideRecordingPhase.RECORDING,
                distanceMeters = 12_340.0,
                currentSpeedMps = 7.5,
                elapsedActiveMs = 1_505_000L,
                confirmedFixCount = 1505,
                newHexCount = 19,
                isMidRideEntitlementProtected = true,
            ),
        )
        assertEquals("12.34", hudProj.distanceKmText)
        assertEquals("27.0", hudProj.speedKmhText)
        assertEquals("019", hudProj.newHexesText)
        assertEquals("25:05", hudProj.elapsedText)
        assertEquals("1 505", hudProj.confirmedFixCountText)
        assertTrue(hudProj.isMidRideEntitlementProtected)
        assertFalse(hudProj.isPaused)
    }

    @Test
    fun projectsPostRideHealthKitIsolationAndPrivacyZoneMinRadius() {
        val riderId = idGen.next()
        val hkRide = Ride(
            id = idGen.next(),
            riderId = riderId,
            title = "HealthKit Ride",
            startedAtMs = 1_770_000_000_000L,
            endedAtMs = 1_770_003_600_000L,
            distanceMeters = 15_200.0,
            startH3Res8 = HexId(0x881f1d4881fffffL),
            unlockedHexIds = setOf(HexId(0x8a1f1d488007fffL)),
            provenance = RideProvenance(
                sourceProvider = SourceProvider.APPLE_HEALTHKIT,
                integrityFlag = IntegrityFlag.CLEAN,
                socialVisibilityEligible = false,
            ),
        )
        val postProj = TraVerseUiProjector.projectPostRide(
            PostRideSummaryUiState(
                ride = hkRide,
                integrityFlag = IntegrityFlag.CLEAN,
                isSocialShareEligible = false,
                activePrivacyZoneCount = 1,
            ),
            fallbackOverridden = false,
        )
        // INVARIANT: Apple 5.1.3 blocks social sharing of HealthKit-sourced Rides.
        assertFalse(postProj.isSocialShareEligible)
        assertEquals("15.2", postProj.distanceKmText)

        // Privacy Zone scrubber enforces hard 500 m minimum floor up to 3 km (TraVerse 2.0 spec §5.6)
        assertEquals(PrivacyZone.HOME_MIN_RADIUS_METERS, TraVerseUiProjector.fractionToRadiusMeters(0f))
        assertEquals(3000.0, TraVerseUiProjector.fractionToRadiusMeters(1f))
        assertEquals("500 м", TraVerseUiProjector.formatRadiusMeters(500.0))
        assertEquals("1 км", TraVerseUiProjector.formatRadiusMeters(1000.0))
        assertEquals("1,5 км", TraVerseUiProjector.formatRadiusMeters(1500.0))
        assertEquals("3 км", TraVerseUiProjector.formatRadiusMeters(3000.0))

        val pzProj = TraVerseUiProjector.projectPrivacyZone(
            PrivacyZoneUiState(accessState = AccessState.FREE),
            sliderFractionOverride = 0f,
            selectedCenter = null,
        )
        assertEquals(500.0, pzProj.radiusMeters)
        assertEquals("0 ЗОН (FREE)", pzProj.zoneBadgeValue)
        assertFalse(pzProj.canSave)
        assertFalse(pzProj.hasConfirmedCenter)

        val userCenter = assertNotNull(TraVerseUiProjector.parseUserCoordinates("48.1351", "11.5820"))
        val pzReady = TraVerseUiProjector.projectPrivacyZone(
            PrivacyZoneUiState(accessState = AccessState.FREE),
            sliderFractionOverride = 0.5f,
            selectedCenter = userCenter,
        )
        assertTrue(pzReady.canSave)
        assertTrue(pzReady.hasConfirmedCenter)
        assertEquals(1800.0, pzReady.radiusMeters)
        assertNull(TraVerseUiProjector.parseUserCoordinates("95.0", "11.0"))
        assertNull(TraVerseUiProjector.parseUserCoordinates("", ""))
    }

    @Test
    fun privacyEditorUpdatesOnlyTheSelectedZoneAndCreatesWithNoSelection() {
        val home = PrivacyZone(idGen.next(), "Дом", PrivacyZoneKind.HOME,
            55.72, 37.58, 500.0, 0.0, 0.0, 0L)
        val work = home.copy(id = idGen.next(), name = "Работа", radiusMeters = 875.0)
        val state = PrivacyZoneUiState(zones = listOf(home, work))
        val edit = TraVerseUiProjector.projectPrivacyZone(state, null, null, work.id.value)
        assertEquals(work.name, edit.activeZoneName)
        assertEquals(work.radiusMeters, edit.radiusMeters)
        assertEquals(work.id, (edit.saveIntent as PrivacyZoneIntent.UpdateZone).zoneId)
        val new = TraVerseUiProjector.projectPrivacyZone(state, null, GeoCoordinate(55.73, 37.59), null)
        assertTrue(new.saveIntent is PrivacyZoneIntent.CreateZone)
        assertFalse(new.hasExistingZone)
    }

    @Test
    fun neverSubstitutesDemoFixturesForZeroLiveRideOrEmptyStatesInProduction() {
        val freshRideHud = TraVerseUiProjector.projectRideHud(
            ActiveRideHudUiState(phase = RideRecordingPhase.RECORDING, confirmedFixCount = 0),
        )
        assertTrue(freshRideHud.isAwaitingGps)
        assertEquals("0.00", freshRideHud.distanceKmText)
        assertEquals("0.0", freshRideHud.speedKmhText)
        assertEquals("000", freshRideHud.newHexesText)
        assertEquals("00:00", freshRideHud.elapsedText)
        assertEquals("0", freshRideHud.confirmedFixCountText)
        assertTrue(freshRideHud.statusChipLabel.contains("ОЖИДАНИЕ GPS"))

        val emptyAtlas = TraVerseUiProjector.projectAtlas(
            AtlasMapUiState(territory = Territory(riderId = idGen.next(), unlockedHexes = emptySet())),
        )
        assertEquals(0, emptyAtlas.unlockedHexCount)
        assertEquals(0, emptyAtlas.explorationPercent)
        assertEquals("0% · 0 ГЕКС", emptyAtlas.districtProgressValue)

        val emptyImport = TraVerseUiProjector.projectBulkImport(BulkImportUiState())
        assertEquals(0f, emptyImport.progressFraction)
        assertEquals("0%", emptyImport.progressBadgeText)
        assertEquals("0 поездок", emptyImport.newlyUnlockedHexesText)

        val emptyGarage = TraVerseUiProjector.projectGarage(BikeGarageUiState(), chainSliderOverride = null)
        assertEquals("0 КМ", emptyGarage.bikeOdometerText)
        assertEquals("3D-ГАРАЖ · 0 BIKE (FREE)", emptyGarage.topBarTitle)
        assertEquals(0, emptyGarage.rideCount)
    }

    @Test
    fun postRideProjectionHidesQuarantineForCleanRideAndUsesActualTelemetryWhenQuarantined() {
        val rideId = idGen.next()
        val riderId = idGen.next()
        val startCell = HexId(0x881f1d4a89fffffL)
        val cleanRide = Ride(
            id = rideId,
            riderId = riderId,
            bikeId = null,
            questId = null,
            title = "Clean Loop",
            startedAtMs = 1_760_000_000_000L,
            endedAtMs = 1_760_001_800_000L,
            distanceMeters = 10_400.0,
            startH3Res8 = startCell,
            unlockedHexIds = setOf(HexId(0x8a1f1d4a8907fffL)),
            track = Track(
                id = idGen.next(),
                rideId = rideId,
                segments = listOf(
                    TrackSegment(
                        index = 0,
                        points = listOf(
                            TrackPoint(48.1372, 11.5756, 1_760_000_000_000L, 520.0, 5.0, 6.0),
                            TrackPoint(48.1472, 11.5856, 1_760_000_180_000L, 522.0, 5.0, 6.0),
                        ),
                        suspectedMotorized = false,
                    ),
                ),
            ),
            provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS, integrityFlag = IntegrityFlag.CLEAN),
        )
        val cleanProjection = TraVerseUiProjector.projectPostRide(
            state = PostRideSummaryUiState(
                ride = cleanRide,
                integrityFlag = IntegrityFlag.CLEAN,
                quarantinedSegmentCount = 0,
                isSocialShareEligible = true,
            ),
            fallbackOverridden = false,
        )
        assertFalse(cleanProjection.hasQuarantinedTail)
        assertEquals("", cleanProjection.quarantinedMessage)
        assertEquals("0 КМ · ЧИСТЫЙ ТРЕК", cleanProjection.quarantinedTailValue)

        val quarantinedRide = cleanRide.copy(
            track = Track(
                id = idGen.next(),
                rideId = rideId,
                segments = listOf(
                    TrackSegment(
                        index = 0,
                        points = listOf(
                            TrackPoint(48.1372, 11.5756, 1_760_000_000_000L, 520.0, 5.0, 6.0),
                            TrackPoint(48.1400, 11.5780, 1_760_000_060_000L, 520.0, 5.0, 6.0),
                        ),
                        suspectedMotorized = false,
                    ),
                    TrackSegment(
                        index = 1,
                        points = listOf(
                            TrackPoint(48.1400, 11.5780, 1_760_000_060_000L, 520.0, 5.0, 18.5),
                            TrackPoint(48.1500, 11.5780, 1_760_000_120_000L, 520.0, 5.0, 18.5),
                        ),
                        suspectedMotorized = true,
                    ),
                ),
            ),
            provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS, integrityFlag = IntegrityFlag.TRIMMED_MOTORIZED),
        )
        val quarantinedProjection = TraVerseUiProjector.projectPostRide(
            state = PostRideSummaryUiState(
                ride = quarantinedRide,
                integrityFlag = IntegrityFlag.TRIMMED_MOTORIZED,
                quarantinedSegmentCount = 1,
                isSocialShareEligible = true,
            ),
            fallbackOverridden = false,
        )
        assertTrue(quarantinedProjection.hasQuarantinedTail)
        assertTrue(quarantinedProjection.quarantinedMessage.contains("1.1 км"))
        assertFalse(quarantinedProjection.quarantinedMessage.contains("4.2 км"))
        assertTrue(quarantinedProjection.quarantinedTailValue.contains("1.1 КМ"))
    }

    @Test
    fun activeRideEffectsDrivePostRideOrAtlasNavigationWithoutEagerFinish() {
        val rideId = idGen.next()
        val ride = Ride(
            id = rideId,
            riderId = idGen.next(),
            bikeId = null,
            questId = null,
            title = "Finished Ride",
            startedAtMs = 1_760_000_000_000L,
            endedAtMs = 1_760_000_600_000L,
            distanceMeters = 5_000.0,
            startH3Res8 = HexId(0x881f1d4a89fffffL),
            unlockedHexIds = emptySet(),
            track = null,
            provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS, integrityFlag = IntegrityFlag.CLEAN),
        )
        val inHud = TraVerseNavigationState(
            backStack = listOf(TraVerseDestination.MapHomeDefault, TraVerseDestination.RideHudActiveSunlight),
        )
        assertEquals(
            TraVerseDestination.PostRideAntiCheatQuarantine,
            inHud.applyActiveRideEffect(ActiveRideHudEffect.RideFinalized(ride)).current,
        )
        assertEquals(
            TraVerseDestination.MapHomeDefault,
            inHud.applyActiveRideEffect(ActiveRideHudEffect.EmptyRideDiscarded(rideId)).current,
        )
        assertEquals(
            TraVerseDestination.RideHudActiveSunlight,
            inHud.applyActiveRideEffect(ActiveRideHudEffect.WalAppendRejected(1_760_000_000_000L)).current,
        )
    }

    @Test
    fun navigationStateSaverRoundTripsBackStackAndRestoresActiveRideOnLaunch() {
        val original = TraVerseNavigationState(
            backStack = listOf(
                TraVerseDestination.MapHomeDefault,
                TraVerseDestination.RideHudActiveSunlight,
                TraVerseDestination.RideHudGpsLostTunnel,
            ),
        )
        val encoded = TraVerseNavigationState.encodeBackStack(original)
        val restored = TraVerseNavigationState.decodeBackStack(encoded)
        assertEquals(original, restored)

        val fallbackRestored = TraVerseNavigationState.decodeBackStack(
            saved = listOf("NonExistentRoute"),
            fallback = TraVerseDestination.MapHomeDefault,
        )
        assertEquals(TraVerseDestination.MapHomeDefault, fallbackRestored.current)

        val activeLaunch = TraVerseNavigationState.initialForLaunch(
            initialDestination = TraVerseDestination.OnboardingWelcomeZeroLogin,
            isRideActive = true,
        )
        assertEquals(TraVerseDestination.RideHudActiveSunlight, activeLaunch.current)
        assertTrue(activeLaunch.canGoBack)
        assertEquals(TraVerseDestination.MapHomeDefault, activeLaunch.popBack().current)

        val idleLaunch = TraVerseNavigationState.initialForLaunch(
            initialDestination = TraVerseDestination.OnboardingWelcomeZeroLogin,
            isRideActive = false,
        )
        assertEquals(TraVerseDestination.OnboardingWelcomeZeroLogin, idleLaunch.current)
    }

    @Test
    fun projectsBulkImportGarageAndPaywallStates() {
        val importProj = TraVerseUiProjector.projectBulkImport(
            BulkImportUiState(
                phase = BulkImportPhase.COMPLETED,
                totalCount = 10,
                processedCount = 10,
                acceptedCount = 8,
                duplicateCount = 2,
            ),
        )
        assertEquals("ГОТОВ", importProj.progressBadgeText)
        assertTrue(importProj.dedupToastText.contains("2"))

        val bikeId = idGen.next()
        val bike = Bike(
            id = bikeId,
            name = "Canyon Grizl CF 7",
            isPrimary = true,
            cumulativeDistanceMeters = 2_450_000.0,
            createdAtMs = 1_770_000_000_000L,
        )
        val schedule = MaintenanceSchedule(
            id = idGen.next(),
            bikeId = bikeId,
            componentName = "Chain",
            intervalMeters = 300_000.0,
        )
        val garageProj = TraVerseUiProjector.projectGarage(
            BikeGarageUiState(
                bikes = listOf(
                    BikeGarageItem(
                        bike = bike,
                        rideCount = 42,
                        computedDistanceMeters = 2_450_000.0,
                        maintenanceStatuses = listOf(
                            MaintenanceScheduleStatus(schedule, 240_000.0, 0.80, MaintenanceDueStatus.DUE_SOON),
                        ),
                    ),
                ),
                activeBikeId = bikeId,
                canManageSecondaryBikes = false,
            ),
            chainSliderOverride = null,
        )
        assertEquals("2 450 КМ", garageProj.bikeOdometerText)
        assertEquals("3D-ГАРАЖ · 1 BIKE (FREE)", garageProj.topBarTitle)
        assertEquals("80%", garageProj.chainPercentText)

        val paywallProj = TraVerseUiProjector.projectPaywall(
            PaywallUiState(
                selectedSku = ProductSku.PRO_MONTHLY,
                accessState = AccessState.FREE,
                remainingFreeSmartQuests = 3,
            ),
        )
        assertEquals("Начать Pro · $4.99/мес", paywallProj.primaryCtaLabel)
        assertFalse(paywallProj.hasProAccess)
    }

    @Test
    fun privacyZoneCoordinatorSyncsSavedIdBlocksDoubleTapAndDefersChooseWhileLoading() {
        val proZone = PrivacyZone(
            id = idGen.next(),
            name = "Дом",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = 55.7539,
            centerLonDeg = 37.6208,
            radiusMeters = PrivacyZone.DEFAULT_HOME_RADIUS_METERS,
            jitterLatDeg = 0.0008,
            jitterLonDeg = -0.0008,
            active = true,
            createdAtMs = 1_770_000_000_000L,
        )

        // 1) choosePrivacyZone while loading or before first load completes must defer cleanly
        val loadingState = PrivacyZoneUiState(isLoading = true, hasLoaded = false, zones = emptyList())
        val (deferred, initialAction) = PrivacyZoneEditorCoordinator().requestChoose(loadingState)
        assertEquals(PrivacyZoneChooserAction.NONE, initialAction)
        assertTrue(deferred.pendingChoosePrivacyZone)
        assertFalse(deferred.choosingPrivacyZone)

        // When load finishes with existing zones, chooser opens instead of creating a new zone
        val loadedWithZones = PrivacyZoneUiState(
            isLoading = false,
            hasLoaded = true,
            zones = listOf(proZone),
            accessState = AccessState.PRO_ACTIVE,
        )
        val (resolvedChooser, chooserAction) = deferred.onStateChanged(loadedWithZones)
        assertEquals(PrivacyZoneChooserAction.OPEN_CHOOSER, chooserAction)
        assertTrue(resolvedChooser.choosingPrivacyZone)
        assertFalse(resolvedChooser.pendingChoosePrivacyZone)

        // When load finishes with 0 zones, new editor opens
        val loadedEmpty = PrivacyZoneUiState(isLoading = false, hasLoaded = true, zones = emptyList())
        val (resolvedEmpty, emptyAction) = deferred.onStateChanged(loadedEmpty)
        assertEquals(PrivacyZoneChooserAction.OPEN_NEW_EDITOR, emptyAction)
        assertNull(resolvedEmpty.editingPrivacyZoneId)
        assertFalse(resolvedEmpty.choosingPrivacyZone)

        // 2) Create -> rapid double-tap Save is blocked -> ZoneSaved syncs editingPrivacyZoneId so next Save updates
        val editor = PrivacyZoneEditorCoordinator().openEditor(null)
        val initialProjection = TraVerseUiProjector.projectPrivacyZone(
            state = loadedEmpty.copy(accessState = AccessState.PRO_ACTIVE),
            sliderFractionOverride = null,
            selectedCenter = GeoCoordinate(55.7539, 37.6208),
            editingPrivacyZoneId = editor.editingPrivacyZoneId,
        )
        assertTrue(initialProjection.saveIntent is PrivacyZoneIntent.CreateZone)

        val (savingCoord, firstTapAllowed) = editor.tryBeginSave(initialProjection.canSave)
        assertTrue(firstTapAllowed)
        assertTrue(savingCoord.isSaveInFlight)
        val (_, secondTapAllowed) = savingCoord.tryBeginSave(initialProjection.canSave)
        assertFalse(secondTapAllowed, "Rapid double-tap during CreateZone must be rejected")

        val afterSaved = savingCoord.onZoneSaved(proZone.id.value)
        assertEquals(proZone.id.value, afterSaved.editingPrivacyZoneId)
        assertFalse(afterSaved.isSaveInFlight)

        val postSaveProjection = TraVerseUiProjector.projectPrivacyZone(
            state = loadedWithZones,
            sliderFractionOverride = 0.5f,
            selectedCenter = null,
            editingPrivacyZoneId = afterSaved.editingPrivacyZoneId,
        )
        assertTrue(
            postSaveProjection.saveIntent is PrivacyZoneIntent.UpdateZone,
            "Re-saving after ZoneSaved must emit UpdateZone instead of duplicating CreateZone on Pro",
        )
        assertEquals(proZone.id, (postSaveProjection.saveIntent as PrivacyZoneIntent.UpdateZone).zoneId)

        // 3) BulkImport projection surfaces quarantined rides count
        val quarantinedImport = TraVerseUiProjector.projectBulkImport(
            BulkImportUiState(
                phase = BulkImportPhase.COMPLETED,
                totalCount = 2,
                processedCount = 2,
                acceptedCount = 2,
                quarantinedRideIds = listOf(idGen.next()),
            ),
        )
        assertEquals("1 на проверке", quarantinedImport.quarantinedCountText)
    }

    @Test
    fun legalLinksDefaultToCanonicalHttpsUrlsAndFallbackOnInvalidOverride() {
        assertEquals("https://traverse-bike.pages.dev/privacy", TraVerseLegalLinks.DEFAULT_PRIVACY_POLICY_URL)
        assertEquals("https://traverse-bike.pages.dev/terms", TraVerseLegalLinks.DEFAULT_TERMS_OF_USE_URL)
        assertEquals("https://traverse-bike.pages.dev/privacy", TraVerseLegalLinks.resolvePrivacyPolicyUrl(null))
        assertEquals("https://traverse-bike.pages.dev/terms", TraVerseLegalLinks.resolveTermsOfUseUrl(null))
        assertTrue(TraVerseLegalLinks.privacyPolicyUrl.startsWith("https://"))
        assertTrue(TraVerseLegalLinks.termsOfUseUrl.startsWith("https://"))
        assertEquals(
            TraVerseLegalLinks.resolvePrivacyPolicyUrl(com.traverse.app.BuildConfig.TRAVERSE_PRIVACY_POLICY_URL),
            TraVerseLegalLinks.privacyPolicyUrl,
        )
        assertEquals(
            TraVerseLegalLinks.resolveTermsOfUseUrl(com.traverse.app.BuildConfig.TRAVERSE_TERMS_OF_USE_URL),
            TraVerseLegalLinks.termsOfUseUrl,
        )
        assertEquals(
            "https://traverse.bike/privacy",
            TraVerseLegalLinks.resolvePrivacyPolicyUrl("https://traverse.bike/privacy"),
        )
        assertEquals(
            "https://traverse.bike/terms",
            TraVerseLegalLinks.resolveTermsOfUseUrl("https://traverse.bike/terms"),
        )
        assertEquals(
            "https://traverse-bike.pages.dev/privacy",
            TraVerseLegalLinks.resolvePrivacyPolicyUrl("http://traverse.bike/privacy"),
        )
        assertEquals(
            "https://traverse-bike.pages.dev/privacy",
            TraVerseLegalLinks.resolvePrivacyPolicyUrl("javascript:alert(1)"),
        )
        assertEquals(
            "https://traverse-bike.pages.dev/terms",
            TraVerseLegalLinks.resolveTermsOfUseUrl("   "),
        )
        assertEquals(
            "https://traverse-bike.pages.dev/terms",
            TraVerseLegalLinks.resolveTermsOfUseUrl("https://"),
        )
    }
}
