package com.traverse.presentation.packs

import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.model.RegionPack
import com.traverse.presentation.testsupport.FakeClock
import com.traverse.presentation.testsupport.FakeRedactorPort
import com.traverse.presentation.testsupport.FakeStoragePort
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RegionPackManagerViewModelTest {

    private class FakeTransferPort(
        var catalog: List<RegionPackCatalogDescriptor> = defaultCatalog(),
    ) : RegionPackTransferPort {
        val downloadRequests = mutableListOf<String>()
        val cancelledPackIds = mutableListOf<String>()
        val activatedPackIds = mutableListOf<String>()
        val deletedPackIds = mutableListOf<String>()

        var downloadHandler: suspend (String, (Double) -> Unit) -> RegionPackDownloadOutcome = { packId, onProgress ->
            onProgress(0.5)
            onProgress(1.0)
            val descriptor = catalog.firstOrNull { it.packId == packId }
            RegionPackDownloadOutcome.Installed(
                RegionPack(
                    packId = packId,
                    name = descriptor?.displayName ?: packId,
                    packVersion = descriptor?.packVersion ?: "v1",
                    graphEpochId = descriptor?.graphEpochId ?: "epoch-2026",
                    hexDenominatorVersion = 1,
                    valhallaTileIds = emptyList(),
                    totalRideableHexCount = descriptor?.totalRideableHexCount ?: 10_000L,
                    sizeBytes = descriptor?.sizeBytes ?: (50L * 1024L * 1024L),
                    isDownloaded = true,
                    isHomePack = false,
                    downloadedAtMs = 1_700_000_000_000L,
                ),
            )
        }

        override suspend fun loadCatalog(): List<RegionPackCatalogDescriptor> = catalog

        override suspend fun downloadPack(
            packId: String,
            onProgress: (Double) -> Unit,
        ): RegionPackDownloadOutcome {
            downloadRequests += packId
            return downloadHandler(packId, onProgress)
        }

        override fun cancelDownload(packId: String) {
            cancelledPackIds += packId
        }

        override suspend fun activatePack(packId: String): Boolean {
            activatedPackIds += packId
            return true
        }

        override suspend fun deletePackFiles(packId: String): Boolean {
            deletedPackIds += packId
            return true
        }
    }

    private fun createVm(
        scope: TestScope,
        storage: FakeStoragePort = FakeStoragePort(),
        transfer: FakeTransferPort = FakeTransferPort(),
        clock: FakeClock = FakeClock(1_700_000_000_000L),
    ): RegionPackManagerViewModel = RegionPackManagerViewModel(
        storagePort = storage,
        transferPort = transfer,
        entitlementEngine = EntitlementEngine(clock),
        redactor = FakeRedactorPort(),
        scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scope.testScheduler)),
    )

    @Test
    fun loadPopulatesLocalizedCatalogPacksIncludingMoscowSpbAndCustomRegion() = runTest {
        val transfer = FakeTransferPort(
            catalog = defaultCatalog() + RegionPackCatalogDescriptor(
                packId = "nl-nh-amsterdam",
                displayName = "Amsterdam",
                sizeBytes = 68L * 1024L * 1024L,
                totalRideableHexCount = 42_000L,
            ),
        )
        val vm = createVm(this, transfer = transfer)

        vm.onIntent(RegionPackManagerIntent.Load())
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isLoading)
        assertEquals(4, state.packs.size)
        assertEquals("Москва", state.packs[0].displayName)
        assertEquals("Москва · Центр", state.packs[1].displayName)
        assertEquals("Санкт-Петербург", state.packs[2].displayName)
        assertEquals("Amsterdam", state.packs[3].displayName)
    }

    @Test
    fun freeTierAllowsFirstPackAndBlocksSecondPackWithPaywallEffect() = runTest {
        val storage = FakeStoragePort()
        val transfer = FakeTransferPort()
        val vm = createVm(this, storage = storage, transfer = transfer)
        val effects = mutableListOf<RegionPackManagerEffect>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.effects.collect { effects += it }
        }

        vm.onIntent(RegionPackManagerIntent.Load())
        advanceUntilIdle()

        vm.onIntent(RegionPackManagerIntent.DownloadPack("ru-mow-moscow"))
        advanceUntilIdle()

        assertEquals(1, vm.uiState.value.downloadedPackCount)
        assertEquals("ru-mow-moscow", vm.uiState.value.activePackId)
        assertEquals("ru-mow-moscow", storage.quotaState.homeRegionPackId)
        assertTrue(effects.contains(RegionPackManagerEffect.PackInstalled("ru-mow-moscow")))

        vm.onIntent(RegionPackManagerIntent.DownloadPack("ru-spe-saint-petersburg"))
        advanceUntilIdle()

        assertEquals(listOf("ru-mow-moscow"), transfer.downloadRequests)
        assertTrue(
            effects.any {
                it is RegionPackManagerEffect.PaywallRequired &&
                    it.reason == RegionPackPaywallReason.FREE_PACK_LIMIT_REACHED
            },
        )
        assertNotNull(vm.uiState.value.freeLimitBannerMessage)
        collectJob.cancel()
    }

    @Test
    fun deletingPackPreservesQuotaHomePackAndEnforces30DayCooldownAgainstAbuse() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val transfer = FakeTransferPort()
        val vm = createVm(this, storage = storage, transfer = transfer, clock = clock)
        val effects = mutableListOf<RegionPackManagerEffect>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.effects.collect { effects += it }
        }

        vm.onIntent(RegionPackManagerIntent.Load())
        advanceUntilIdle()

        // Step 1: Install initial home pack (Moscow).
        vm.onIntent(RegionPackManagerIntent.DownloadPack("ru-mow-moscow"))
        advanceUntilIdle()
        assertEquals("ru-mow-moscow", storage.quotaState.homeRegionPackId)
        assertNull(storage.quotaState.lastHomePackSwitchEpochMs)

        // Step 2: Delete Moscow from disk -> isDownloaded=false, but homeRegionPackId stays "ru-mow-moscow".
        vm.onIntent(RegionPackManagerIntent.DeletePack("ru-mow-moscow"))
        advanceUntilIdle()
        assertEquals(false, storage.regionPacks["ru-mow-moscow"]?.isDownloaded)
        assertNull(storage.regionPacks["ru-mow-moscow"]?.downloadedAtMs)
        assertEquals("ru-mow-moscow", storage.quotaState.homeRegionPackId)
        assertEquals(0, vm.uiState.value.downloadedPackCount)

        // Step 3: Switch home pack to Saint Petersburg -> allowed once, starts 30-day cooldown.
        vm.onIntent(RegionPackManagerIntent.DownloadPack("ru-spe-saint-petersburg"))
        advanceUntilIdle()
        assertEquals("ru-spe-saint-petersburg", storage.quotaState.homeRegionPackId)
        assertEquals(clock.currentMs, storage.quotaState.lastHomePackSwitchEpochMs)

        // Step 4: Delete SPb -> anti-abuse: quota_state still remembers SPb + switch timestamp!
        vm.onIntent(RegionPackManagerIntent.DeletePack("ru-spe-saint-petersburg"))
        advanceUntilIdle()
        assertEquals(false, storage.regionPacks["ru-spe-saint-petersburg"]?.isDownloaded)
        assertEquals("ru-spe-saint-petersburg", storage.quotaState.homeRegionPackId)
        assertEquals(clock.currentMs, storage.quotaState.lastHomePackSwitchEpochMs)

        // Step 5: Advance 5 days (and even try rolling clock back) -> switching back to Moscow MUST be blocked!
        clock.advanceBy(5L * EntitlementEngine.DAY_MS)
        vm.onIntent(RegionPackManagerIntent.DownloadPack("ru-mow-moscow"))
        advanceUntilIdle()
        assertEquals(2, transfer.downloadRequests.size)
        val cooldownEffect = effects.filterIsInstance<RegionPackManagerEffect.PaywallRequired>()
            .lastOrNull { it.reason == RegionPackPaywallReason.HOME_PACK_SWITCH_COOLDOWN }
        assertNotNull(cooldownEffect)
        assertEquals(25, cooldownEffect.remainingCooldownDays)

        // Step 6: Re-downloading rider's current home pack (SPb) during cooldown IS allowed!
        vm.onIntent(RegionPackManagerIntent.DownloadPack("ru-spe-saint-petersburg"))
        advanceUntilIdle()
        assertEquals(3, transfer.downloadRequests.size)
        assertEquals(1, vm.uiState.value.downloadedPackCount)
        assertEquals("ru-spe-saint-petersburg", vm.uiState.value.activePackId)

        // Step 7: Delete SPb, advance past 30-day cooldown -> switching to Moscow is allowed again.
        vm.onIntent(RegionPackManagerIntent.DeletePack("ru-spe-saint-petersburg"))
        advanceUntilIdle()
        clock.advanceBy(26L * EntitlementEngine.DAY_MS)
        vm.onIntent(RegionPackManagerIntent.DownloadPack("ru-mow-moscow"))
        advanceUntilIdle()
        assertEquals(4, transfer.downloadRequests.size)
        assertEquals("ru-mow-moscow", storage.quotaState.homeRegionPackId)
        collectJob.cancel()
    }

    @Test
    fun onboardingPackWithoutQuotaStateStarts30DayCooldownOnFirstSwitchAndBlocksSecondSwitch() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort().apply {
            // Simulates onboarding install where region_packs.isHomePack=true was saved before quota_state.homeRegionPackId.
            regionPacks["ru-mow-moscow"] = RegionPack(
                packId = "ru-mow-moscow",
                name = "Москва",
                packVersion = "v1",
                graphEpochId = "epoch-2026",
                hexDenominatorVersion = 1,
                valhallaTileIds = emptyList(),
                totalRideableHexCount = 72_000L,
                sizeBytes = 94L * 1024L * 1024L,
                isDownloaded = true,
                isHomePack = true,
                downloadedAtMs = clock.currentMs,
            )
            quotaState = QuotaState(
                homeRegionPackId = null,
                lastHomePackSwitchEpochMs = null,
                maxSeenWallClockMs = clock.currentMs,
            )
        }
        val transfer = FakeTransferPort()
        val vm = createVm(this, storage = storage, transfer = transfer, clock = clock)
        val effects = mutableListOf<RegionPackManagerEffect>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.effects.collect { effects += it }
        }

        vm.onIntent(RegionPackManagerIntent.Load())
        advanceUntilIdle()

        // Delete onboarding pack from disk; isHomePack remains true on stored record.
        vm.onIntent(RegionPackManagerIntent.DeletePack("ru-mow-moscow"))
        advanceUntilIdle()
        assertEquals(false, storage.regionPacks["ru-mow-moscow"]?.isDownloaded)
        assertEquals(true, storage.regionPacks["ru-mow-moscow"]?.isHomePack)

        // First switch (Moscow -> SPb) must record lastHomePackSwitchEpochMs and start 30-day cooldown.
        vm.onIntent(RegionPackManagerIntent.DownloadPack("ru-spe-saint-petersburg"))
        advanceUntilIdle()
        assertEquals("ru-spe-saint-petersburg", storage.quotaState.homeRegionPackId)
        assertEquals(clock.currentMs, storage.quotaState.lastHomePackSwitchEpochMs)
        assertEquals(1, transfer.downloadRequests.size)

        // Deleting SPb and immediately trying a 2nd switch (SPb -> Moscow) MUST be blocked by 30d cooldown.
        vm.onIntent(RegionPackManagerIntent.DeletePack("ru-spe-saint-petersburg"))
        advanceUntilIdle()
        vm.onIntent(RegionPackManagerIntent.DownloadPack("ru-mow-moscow"))
        advanceUntilIdle()

        assertEquals(1, transfer.downloadRequests.size, "Second switch right after onboarding switch must be blocked")
        val cooldown = effects.filterIsInstance<RegionPackManagerEffect.PaywallRequired>()
            .lastOrNull { it.reason == RegionPackPaywallReason.HOME_PACK_SWITCH_COOLDOWN }
        assertNotNull(cooldown)
        assertEquals(30, cooldown.remainingCooldownDays)
        collectJob.cancel()
    }

    @Test
    fun proAndDevProUnlockUnlimitedMultiPackDownloadsAndActiveSwitching() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort().apply {
            entitlementState = PersistedEntitlementState(
                planType = PlanType.PRO_ANNUAL,
                paidThroughEpochMs = clock.currentMs + 365L * EntitlementEngine.DAY_MS,
                lastVerifiedOnlineEpochMs = clock.currentMs,
                maxSeenWallClockMs = clock.currentMs,
            )
        }
        val transfer = FakeTransferPort()
        val vm = createVm(this, storage = storage, transfer = transfer, clock = clock)

        vm.onIntent(RegionPackManagerIntent.Load())
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isProUnlocked)
        assertEquals(AccessState.PRO_OFFLINE_GRACE, vm.uiState.value.accessState)

        vm.onIntent(RegionPackManagerIntent.DownloadPack("ru-mow-moscow"))
        advanceUntilIdle()
        vm.onIntent(RegionPackManagerIntent.DownloadPack("ru-spe-saint-petersburg"))
        advanceUntilIdle()

        assertEquals(2, vm.uiState.value.downloadedPackCount)
        assertEquals("ru-spe-saint-petersburg", vm.uiState.value.activePackId)

        // Switch active back to Moscow.
        vm.onIntent(RegionPackManagerIntent.ActivatePack("ru-mow-moscow"))
        advanceUntilIdle()
        assertEquals("ru-mow-moscow", vm.uiState.value.activePackId)
        assertTrue(vm.uiState.value.packs.first { it.packId == "ru-mow-moscow" }.isActive)
        assertFalse(vm.uiState.value.packs.first { it.packId == "ru-spe-saint-petersburg" }.isActive)

        // Zero Data Lock-In: downgrade to Free while keeping both packs on disk -> switching still works!
        storage.entitlementState = PersistedEntitlementState()
        vm.onIntent(RegionPackManagerIntent.Load())
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isProUnlocked)
        vm.onIntent(RegionPackManagerIntent.ActivatePack("ru-spe-saint-petersburg"))
        advanceUntilIdle()
        assertEquals("ru-spe-saint-petersburg", vm.uiState.value.activePackId)

        // DevPro override unlocks unlimited packs even when persisted entitlement is FREE.
        vm.onIntent(RegionPackManagerIntent.UpdateDevProOverride(devProUnlocked = true))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isProUnlocked)
        vm.onIntent(RegionPackManagerIntent.DownloadPack("ru-mow-moscow-center"))
        advanceUntilIdle()
        assertEquals(3, vm.uiState.value.downloadedPackCount)
    }

    @Test
    fun cancelDownloadDoesNotConsumeHomePackCooldownAndClearsProgress() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort().apply {
            quotaState = QuotaState(
                homeRegionPackId = "ru-mow-moscow",
                lastHomePackSwitchEpochMs = null,
                maxSeenWallClockMs = clock.currentMs,
            )
        }
        val startedGate = CompletableDeferred<Unit>()
        val neverFinish = CompletableDeferred<RegionPackDownloadOutcome>()
        val transfer = FakeTransferPort().apply {
            downloadHandler = { _, onProgress ->
                onProgress(0.35)
                startedGate.complete(Unit)
                neverFinish.await()
            }
        }
        val vm = createVm(this, storage = storage, transfer = transfer, clock = clock)

        vm.onIntent(RegionPackManagerIntent.Load())
        advanceUntilIdle()

        vm.onIntent(RegionPackManagerIntent.DownloadPack("ru-spe-saint-petersburg"))
        startedGate.await()
        assertEquals("ru-spe-saint-petersburg", vm.uiState.value.downloadingPackId)
        assertEquals(
            RegionPackItemStatus.DOWNLOADING,
            vm.uiState.value.packs.first { it.packId == "ru-spe-saint-petersburg" }.status,
        )

        vm.onIntent(RegionPackManagerIntent.CancelDownload("ru-spe-saint-petersburg"))
        advanceUntilIdle()

        assertEquals(listOf("ru-spe-saint-petersburg"), transfer.cancelledPackIds)
        assertNull(vm.uiState.value.downloadingPackId)
        assertEquals("ru-mow-moscow", storage.quotaState.homeRegionPackId)
        assertNull(storage.quotaState.lastHomePackSwitchEpochMs)
    }

    @Test
    fun deletingActivePackAutoActivatesRemainingInstalledPack() = runTest {
        val storage = FakeStoragePort()
        val transfer = FakeTransferPort()
        val vm = createVm(this, storage = storage, transfer = transfer)

        vm.onIntent(RegionPackManagerIntent.Load(devProUnlocked = true))
        advanceUntilIdle()
        vm.onIntent(RegionPackManagerIntent.DownloadPack("ru-mow-moscow"))
        advanceUntilIdle()
        vm.onIntent(RegionPackManagerIntent.DownloadPack("ru-spe-saint-petersburg"))
        advanceUntilIdle()
        assertEquals("ru-spe-saint-petersburg", vm.uiState.value.activePackId)

        vm.onIntent(RegionPackManagerIntent.DeletePack("ru-spe-saint-petersburg"))
        advanceUntilIdle()
        assertEquals("ru-mow-moscow", vm.uiState.value.activePackId)

        vm.onIntent(RegionPackManagerIntent.DeletePack("ru-mow-moscow"))
        advanceUntilIdle()
        assertNull(vm.uiState.value.activePackId)
    }

    private companion object {
        fun defaultCatalog(): List<RegionPackCatalogDescriptor> = listOf(
            RegionPackCatalogDescriptor(
                packId = "ru-mow-moscow",
                displayName = "Moscow",
                sizeBytes = 94L * 1024L * 1024L,
                totalRideableHexCount = 72_000L,
            ),
            RegionPackCatalogDescriptor(
                packId = "ru-mow-moscow-center",
                displayName = "Moscow Center",
                sizeBytes = 20L * 1024L * 1024L,
                totalRideableHexCount = 15_000L,
            ),
            RegionPackCatalogDescriptor(
                packId = "ru-spe-saint-petersburg",
                displayName = "Saint Petersburg",
                sizeBytes = 98L * 1024L * 1024L,
                totalRideableHexCount = 54_000L,
            ),
        )
    }
}
