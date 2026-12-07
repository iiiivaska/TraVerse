package com.traverse.e2e

import com.traverse.adapters.billing.RevenueCatClient
import com.traverse.adapters.billing.RevenueCatCustomerSnapshot
import com.traverse.adapters.billing.RevenueCatEntitlementAdapter
import com.traverse.adapters.healthkit.HealthKitAdapter
import com.traverse.adapters.healthkit.HealthKitFetchResult
import com.traverse.adapters.healthkit.HealthKitImportOutcome
import com.traverse.adapters.healthkit.HealthKitSourceClient
import com.traverse.adapters.healthkit.HealthKitWorkoutRecord
import com.traverse.adapters.nativebridge.NativeCircleClipperAdapter
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.dedup.MultiSourceDeduplicator
import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.ProductSku
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.privacy.PrivacyZonePolicy
import com.traverse.presentation.imports.BulkImportIntent
import com.traverse.presentation.imports.BulkImportPhase
import com.traverse.presentation.imports.BulkImportViewModel
import com.traverse.presentation.imports.ImportCandidate
import com.traverse.presentation.imports.ImportEntryOutcome
import com.traverse.presentation.paywall.PaywallIntent
import com.traverse.presentation.paywall.PaywallViewModel
import com.traverse.presentation.privacy.PrivacyZoneEffect
import com.traverse.presentation.privacy.PrivacyZoneIntent
import com.traverse.presentation.privacy.PrivacyZoneViewModel
import com.traverse.presentation.summary.PostRideSummaryEffect
import com.traverse.presentation.summary.PostRideSummaryIntent
import com.traverse.presentation.summary.PostRideSummaryViewModel
import com.traverse.storage.JvmStorageFactory
import com.traverse.storage.backup.AtlasBackupService
import com.traverse.storage.backup.JvmZipArchiveCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class E2E4BulkImportHealthKitIsolationAndPaywallGraceTest {

    @Test
    fun enforcesHealthKitIsolationAtlasBackupAnd14DayOfflineGraceZeroDataLockIn() = runTest {
        val bridge = JniTestBridge.instance
        val redactor = TraVerseRedactor()
        val clock = MutableClock(1_767_300_000_000L)
        val idGen = UuidV7Generator(clock, Random(404))
        val riderId = idGen.next()
        val startRes8 = HexId(0x881f1d4881fffffL)
        val hexMainOnly = HexId(0x8a1f1d488007fffL)
        val hexGraduated = HexId(0x8a1f1d48800ffffL)
        val hexHkOnly = HexId(0x8a1f1d488017fffL)
        val billingDiagnostics = ArrayList<String>()

        val tempRoot = Files.createTempDirectory("tv_e2e4_").toFile()
        try {
            val mainUrl = "jdbc:sqlite:${File(tempRoot, "main.sqlite").absolutePath}"
            val hkUrl = "jdbc:sqlite:${File(tempRoot, "hk.sqlite").absolutePath}"
            val cacheUrl = "jdbc:sqlite:${File(tempRoot, "unlocked_hexes.sqlite").absolutePath}"

            JvmStorageFactory.create(mainUrl, hkUrl, cacheUrl).use { storageBundle ->
                val storage = storageBundle.repository
                val deduplicator = MultiSourceDeduplicator()
                val entitlementEngine = EntitlementEngine(clock)
                val zipCodec = JvmZipArchiveCodec()
                val backupService = AtlasBackupService(storage, zipCodec, deduplicator)

                val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
                try {
                    val bulkVm = BulkImportViewModel(
                        storagePort = storage,
                        deduplicator = deduplicator,
                        clock = clock,
                        idGenerator = idGen,
                        redactor = redactor,
                        scope = scope,
                    )
                    val fitRide = Ride(
                        id = idGen.next(),
                        riderId = riderId,
                        startedAtMs = 1_767_290_000_000L,
                        endedAtMs = 1_767_291_800_000L,
                        distanceMeters = 12_400.0,
                        startH3Res8 = startRes8,
                        unlockedHexIds = setOf(hexMainOnly, hexGraduated),
                        provenance = RideProvenance(sourceProvider = SourceProvider.FILE_IMPORT_FIT),
                    )
                    val dupGpxRide = Ride(
                        id = idGen.next(),
                        riderId = riderId,
                        startedAtMs = 1_767_290_010_000L,
                        endedAtMs = 1_767_291_810_000L,
                        distanceMeters = 12_450.0,
                        startH3Res8 = startRes8,
                        unlockedHexIds = setOf(hexMainOnly, hexGraduated),
                        provenance = RideProvenance(sourceProvider = SourceProvider.FILE_IMPORT_GPX),
                    )

                    bulkVm.onIntent(
                        BulkImportIntent.StartImport(
                            listOf(
                                ImportCandidate("activities/ride_01.fit", SourceProvider.FILE_IMPORT_FIT, "zip-hash-1") {
                                    ImportEntryOutcome.Parsed(fitRide)
                                },
                                ImportCandidate("activities/ride_01_dup.gpx", SourceProvider.FILE_IMPORT_GPX, "zip-hash-1") {
                                    ImportEntryOutcome.Parsed(dupGpxRide)
                                },
                                ImportCandidate("activities/corrupt.tcx", SourceProvider.FILE_IMPORT_TCX, "zip-hash-1") {
                                    ImportEntryOutcome.Failed("Truncated TCX near 52.5150, 13.3600")
                                },
                            ),
                        ),
                    )
                    advanceUntilIdle()

                    assertEquals(BulkImportPhase.COMPLETED, bulkVm.uiState.value.phase)
                    assertEquals(1, bulkVm.uiState.value.acceptedCount)
                    assertEquals(1, bulkVm.uiState.value.duplicateCount)
                    assertEquals(1, bulkVm.uiState.value.failedCount)
                    assertFalse(
                        bulkVm.uiState.value.recentFailures.single().contains("52.5150"),
                        "Bulk import failure message must be redacted",
                    )

                    val hkAdapter = HealthKitAdapter(
                        client = object : HealthKitSourceClient {
                            override suspend fun fetchCyclingWorkouts(sinceEpochMs: Long?): HealthKitFetchResult =
                                HealthKitFetchResult.Success(
                                    listOf(
                                        HealthKitWorkoutRecord(
                                            externalWorkoutId = "hk-self-write",
                                            sourceBundleId = MultiSourceDeduplicator.DEFAULT_SELF_BUNDLE_IDS.first(),
                                            startedAtMs = 1_767_295_000_000L,
                                            endedAtMs = 1_767_296_000_000L,
                                            distanceMeters = 5_000.0,
                                            startH3Res8 = startRes8,
                                            unlockedHexIds = setOf(hexHkOnly),
                                        ),
                                        HealthKitWorkoutRecord(
                                            externalWorkoutId = "hk-apple-watch-1",
                                            sourceBundleId = "com.apple.health",
                                            startedAtMs = 1_767_298_000_000L,
                                            endedAtMs = 1_767_299_200_000L,
                                            distanceMeters = 8_200.0,
                                            startH3Res8 = startRes8,
                                            unlockedHexIds = setOf(hexGraduated, hexHkOnly),
                                        ),
                                    ),
                                )
                        },
                        storagePort = storage,
                        clock = clock,
                        uuidGenerator = idGen,
                        redactor = redactor,
                    )

                    val hkOutcome = assertIs<HealthKitImportOutcome.Completed>(
                        hkAdapter.importCyclingWorkouts(riderId),
                    )
                    assertEquals(1, hkOutcome.importedCount)
                    assertEquals(1, hkOutcome.skippedSelfWriteCount)

                    assertEquals(1, storage.getMainRidesOnly().size)
                    assertTrue(storage.getMainRidesOnly().none { it.provenance.sourceProvider.isHealthKit })
                    val hkRide = storage.getHealthKitRidesOnly().single()
                    assertFalse(hkRide.provenance.socialVisibilityEligible)

                    val liveHexes = storage.getLiveUnlockedHexes().associateBy { it.id }
                    assertEquals(setOf(hexMainOnly, hexGraduated, hexHkOnly), liveHexes.keys)
                    assertTrue(liveHexes.getValue(hexHkOnly).isHealthKitOnly)
                    assertTrue(liveHexes.getValue(hexGraduated).hasNativeOrFileWitness)

                    val summaryVm = PostRideSummaryViewModel(
                        storagePort = storage,
                        circleClipper = NativeCircleClipperAdapter(bridge.recording),
                        redactor = redactor,
                        scope = scope,
                    )
                    summaryVm.onIntent(PostRideSummaryIntent.LoadRide(hkRide.id))
                    advanceUntilIdle()
                    val blockedEffect = async { summaryVm.effects.first() }
                    summaryVm.onIntent(PostRideSummaryIntent.PrepareExportPreview(seed = 77L, forSocialShare = true))
                    advanceUntilIdle()
                    assertEquals(PostRideSummaryEffect.ShareBlockedHealthKit, blockedEffect.await())

                    val backupZip = backupService.exportBackupZip(clock.currentMs)
                    val decodedEntries = zipCodec.decode(backupZip)
                    val rawBackupText = decodedEntries.values.joinToString("\n") { it.decodeToString() }
                    assertFalse(rawBackupText.contains("APPLE_HEALTHKIT"))
                    assertFalse(rawBackupText.contains("hk-apple-watch-1"))
                    assertFalse(rawBackupText.contains(hexHkOnly.raw.toString()))

                    JvmStorageFactory.createInMemory().use { restoredBundle ->
                        val restoreService = AtlasBackupService(restoredBundle.repository, zipCodec, deduplicator)
                        val restoreSummary = restoreService.restoreBackupZip(backupZip)
                        assertEquals(1, restoreSummary.restoredRides)
                        assertEquals(0, restoredBundle.repository.getHealthKitRidesOnly().size)
                        assertEquals(
                            setOf(hexMainOnly, hexGraduated),
                            restoredBundle.repository.getLiveUnlockedHexes().map { it.id }.toSet(),
                        )
                    }

                    hkAdapter.purgeLocalHealthKitData()
                    assertTrue(storage.getHealthKitRidesOnly().isEmpty())
                    assertEquals(
                        setOf(hexMainOnly, hexGraduated),
                        storage.getLiveUnlockedHexes().map { it.id }.toSet(),
                    )
                    assertEquals(storage.rebuildUnlockedHexes(), storage.getLiveUnlockedHexes())

                    var rcSnapshot: RevenueCatCustomerSnapshot? = RevenueCatCustomerSnapshot(
                        appUserId = "anon_rider_404",
                        isFromCache = false,
                        activeProductIds = setOf(ProductSku.PRO_ANNUAL.productId),
                        paidThroughEpochMs = clock.currentMs + 5L * EntitlementEngine.DAY_MS,
                    )
                    var failNetwork = false
                    val rcAdapter = RevenueCatEntitlementAdapter(
                        client = object : RevenueCatClient {
                            override suspend fun fetchCustomerSnapshot(): RevenueCatCustomerSnapshot? {
                                if (failNetwork) {
                                    throw IllegalStateException("Offline DNS failure near 52.5150, 13.3600")
                                }
                                return rcSnapshot
                            }
                        },
                        redactor = redactor,
                        onDiagnostic = { billingDiagnostics += it },
                    )
                    val paywallVm = PaywallViewModel(
                        storagePort = storage,
                        entitlementProvider = rcAdapter,
                        billingActions = NoopBillingActionPort,
                        entitlementEngine = entitlementEngine,
                        redactor = redactor,
                        scope = scope,
                    )
                    val privacyVm = PrivacyZoneViewModel(
                        storagePort = storage,
                        entitlementEngine = entitlementEngine,
                        clock = clock,
                        idGenerator = idGen,
                        redactor = redactor,
                        scope = scope,
                        random = Random(404),
                    )

                    paywallVm.onIntent(PaywallIntent.RefreshEntitlement(isRideActive = false))
                    advanceUntilIdle()
                    assertEquals(AccessState.PRO_ACTIVE, paywallVm.uiState.value.accessState)
                    val verifiedOnlineAt = storage.getEntitlementState().lastVerifiedOnlineEpochMs
                    assertEquals(clock.currentMs, verifiedOnlineAt)

                    listOf(
                        Triple("Home", PrivacyZoneKind.HOME, 500.0),
                        Triple("Office", PrivacyZoneKind.CUSTOM, 300.0),
                        Triple("Clubhouse", PrivacyZoneKind.CUSTOM, 300.0),
                    ).forEachIndexed { idx, (name, kind, radius) ->
                        privacyVm.onIntent(
                            PrivacyZoneIntent.CreateZone(
                                name = name,
                                kind = kind,
                                centerLatDeg = 52.5100 + idx * 0.005,
                                centerLonDeg = 13.3500 + idx * 0.005,
                                radiusMeters = radius,
                            ),
                        )
                        advanceUntilIdle()
                    }
                    assertEquals(3, storage.getAllPrivacyZones().size)

                    val downloadedPacks = listOf(
                        RegionPack(
                            packId = "eu-berlin",
                            name = "Berlin",
                            packVersion = "2026.12",
                            graphEpochId = "epoch-1",
                            hexDenominatorVersion = 1,
                            valhallaTileIds = listOf("2/000/821/573.gph"),
                            totalRideableHexCount = 100L,
                            sizeBytes = 10_000_000L,
                            isDownloaded = true,
                            isHomePack = true,
                        ),
                        RegionPack(
                            packId = "eu-brandenburg",
                            name = "Brandenburg",
                            packVersion = "2026.12",
                            graphEpochId = "epoch-1",
                            hexDenominatorVersion = 1,
                            valhallaTileIds = listOf("2/000/820/133.gph"),
                            totalRideableHexCount = 200L,
                            sizeBytes = 15_000_000L,
                            isDownloaded = true,
                            isHomePack = false,
                        ),
                    )
                    downloadedPacks.forEach { storage.saveRegionPack(it) }

                    failNetwork = true
                    clock.advanceBy(10L * EntitlementEngine.DAY_MS)
                    paywallVm.onIntent(PaywallIntent.RefreshEntitlement(isRideActive = false))
                    advanceUntilIdle()
                    assertEquals(AccessState.PRO_OFFLINE_GRACE, paywallVm.uiState.value.accessState)
                    assertFalse(paywallVm.uiState.value.showOfflineRecheckBanner)
                    assertEquals(verifiedOnlineAt, storage.getEntitlementState().lastVerifiedOnlineEpochMs)
                    assertTrue(billingDiagnostics.isNotEmpty())
                    assertTrue(billingDiagnostics.none { it.contains("52.5150") })

                    clock.advanceBy(5L * EntitlementEngine.DAY_MS)
                    paywallVm.onIntent(PaywallIntent.RefreshEntitlement(isRideActive = true))
                    advanceUntilIdle()
                    assertEquals(AccessState.PRO_OFFLINE_GRACE, paywallVm.uiState.value.accessState)
                    assertTrue(paywallVm.uiState.value.activeRideDowngradeDeferred)

                    paywallVm.onIntent(PaywallIntent.SetActiveRideStatus(isRideActive = false))
                    advanceUntilIdle()
                    assertEquals(AccessState.FREE, paywallVm.uiState.value.accessState)
                    assertTrue(paywallVm.uiState.value.showOfflineRecheckBanner)
                    assertTrue(paywallVm.uiState.value.zeroDataLockInGuaranteed)

                    val zonesAfterDowngrade = storage.getAllPrivacyZones()
                    assertEquals(3, PrivacyZonePolicy.activeZonesForExport(zonesAfterDowngrade).size)
                    privacyVm.onIntent(
                        PrivacyZoneIntent.UpdateZone(
                            zoneId = zonesAfterDowngrade.first().id,
                            name = "Home Updated",
                            radiusMeters = 750.0,
                            active = true,
                        ),
                    )
                    advanceUntilIdle()
                    assertNull(privacyVm.uiState.value.errorMessage)
                    assertEquals("Home Updated", storage.getAllPrivacyZones().first { it.id == zonesAfterDowngrade.first().id }.name)

                    val paywallReqEffect = async {
                        privacyVm.effects.first { it == PrivacyZoneEffect.PaywallRequired }
                    }
                    privacyVm.onIntent(
                        PrivacyZoneIntent.CreateZone(
                            name = "FourthZone",
                            kind = PrivacyZoneKind.CUSTOM,
                            centerLatDeg = 52.5250,
                            centerLonDeg = 13.3800,
                            radiusMeters = 300.0,
                        ),
                    )
                    advanceUntilIdle()
                    assertEquals(PrivacyZoneEffect.PaywallRequired, paywallReqEffect.await())
                    assertEquals(3, storage.getAllPrivacyZones().size)

                    val storedPacks = storage.getAllRegionPacks()
                    assertEquals(2, storedPacks.size)
                    assertTrue(storedPacks.all { entitlementEngine.canViewDownloadedRegionPack(it) })
                } finally {
                    scope.cancel()
                }
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
