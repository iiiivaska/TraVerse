package com.traverse.app.di

import com.traverse.app.ui.components.offlineStyle
import com.traverse.designsystem.generated.TvTheme
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.model.Bike
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.Route
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.QuotaTransactions
import com.traverse.domain.ports.updateQuota
import com.traverse.domain.ports.StoragePort
import com.traverse.domain.dedup.DeduplicationDecision
import com.traverse.domain.dedup.MultiSourceDeduplicator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorldOverviewAndPackManagerTest {

    @Test
    fun overviewBasemapExtractorCopiesOnceAndSkipsMatchingSize() {
        val tempDir = Files.createTempDirectory("trv-overview-extract").toFile()
        try {
            val dest = OverviewBasemapExtractor.destinationFile(tempDir)
            val payload = ByteArray(1024) { (it % 251).toByte() }
            var openCount = 0

            val first = OverviewBasemapExtractor.extractAtomicallyIfNeeded(
                sourceStreamProvider = {
                    openCount++
                    ByteArrayInputStream(payload)
                },
                expectedSizeBytes = payload.size.toLong(),
                destinationFile = dest,
            )
            assertEquals(dest, first)
            assertEquals(1, openCount)
            assertEquals(payload.size.toLong(), dest.length())

            val second = OverviewBasemapExtractor.extractAtomicallyIfNeeded(
                sourceStreamProvider = {
                    openCount++
                    ByteArrayInputStream(payload)
                },
                expectedSizeBytes = payload.size.toLong(),
                destinationFile = dest,
            )
            assertEquals(dest, second)
            assertEquals(1, openCount, "Warm start with matching byte length must skip redundant extraction")
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun twoLayerOfflineStyleComposesOverviewRegionalMaskAndDetailLayersInDayAndNight() {
        val overview = File("/tmp/world-overview-z0-z6.pmtiles")
        val regional = File("/tmp/ru-mow-moscow/basemap.pmtiles")
        val bbox = RegionPackCatalogBBox(minLon = 37.30, minLat = 55.55, maxLon = 37.90, maxLat = 55.95)

        for (theme in listOf(TvTheme.AtlasLight, TvTheme.AtlasDark)) {
            val styleJson = offlineStyle(
                overviewTiles = overview,
                regionalTiles = regional,
                regionalPackBBox = bbox,
                theme = theme,
                relief = false,
            )
            val root = Json.parseToJsonElement(styleJson).jsonObject
            val sources = root["sources"]!!.jsonObject
            assertNotNull(sources["overview"])
            assertNotNull(sources["regional"])
            assertNotNull(sources["regional-mask"])
            assertTrue(
                sources["overview"]!!.jsonObject["url"]!!.jsonPrimitive.content.contains("world-overview-z0-z6.pmtiles"),
            )

            val layers = root["layers"]!!.jsonArray.map { it.jsonObject }
            val ids = layers.map { it["id"]!!.jsonPrimitive.content }

            val overviewWaterIdx = ids.indexOf("overview-water")
            val overviewRoadsIdx = ids.indexOf("overview-roads")
            val regionalGroundIdx = ids.indexOf("regional-ground")
            val regionalWaterIdx = ids.indexOf("water")
            val buildingsIdx = ids.indexOf("buildings-3d")
            val routeIdx = ids.indexOf("planned-route")
            val routeXrayIdx = ids.indexOf("planned-route-xray")

            assertTrue(overviewWaterIdx > 0 && overviewRoadsIdx > overviewWaterIdx)
            assertTrue(regionalGroundIdx > overviewRoadsIdx)
            assertTrue(regionalWaterIdx > regionalGroundIdx)
            assertTrue(routeIdx > regionalWaterIdx && routeIdx < buildingsIdx)
            assertTrue(routeXrayIdx > buildingsIdx)

            // Overview layers (including overview-places) must have NO maxzoom cap so MapLibre overzooms z6 everywhere
            // outside packBBox and when no regional pack is installed; regional place-city naturally wins inside packBBox.
            val overviewLayers = layers.filter { it["source"]?.jsonPrimitive?.content == "overview" }
            assertTrue(overviewLayers.isNotEmpty())
            assertTrue(overviewLayers.any { it["id"]!!.jsonPrimitive.content == "overview-places" })
            for (layer in overviewLayers) {
                val id = layer["id"]!!.jsonPrimitive.content
                assertNull(layer["maxzoom"], "Overview layer $id must not set maxzoom")
            }

            // regional-ground polygon must mask z6 vectors strictly inside packBBox at minzoom 7.
            val regionalGround = layers[regionalGroundIdx]
            assertEquals("fill", regionalGround["type"]!!.jsonPrimitive.content)
            assertEquals("regional-mask", regionalGround["source"]!!.jsonPrimitive.content)
            assertEquals(7, regionalGround["minzoom"]!!.jsonPrimitive.intOrNull)
            assertEquals(
                theme.mapFog.groundHex,
                regionalGround["paint"]!!.jsonObject["fill-color"]!!.jsonPrimitive.content,
            )

            // Regional detail layers must start at minzoom >= 7.
            val regionalLayers = layers.filter { it["source"]?.jsonPrimitive?.content == "regional" }
            assertTrue(regionalLayers.isNotEmpty())
            for (layer in regionalLayers) {
                val minZoom = layer["minzoom"]!!.jsonPrimitive.doubleOrNull
                assertNotNull(minZoom, "Regional layer ${layer["id"]} must define minzoom")
                assertTrue(minZoom >= 7.0, "Regional layer ${layer["id"]} minzoom ($minZoom) must be >= 7")
            }
        }
    }

    @Test
    fun overviewOnlyOfflineStyleRendersGlobalMapWithoutRegionalPack() {
        val overview = File("/tmp/world-overview-z0-z6.pmtiles")
        val styleJson = offlineStyle(
            overviewTiles = overview,
            regionalTiles = null,
            regionalPackBBox = null,
            theme = TvTheme.AtlasLight,
            relief = false,
        )
        val root = Json.parseToJsonElement(styleJson).jsonObject
        val sources = root["sources"]!!.jsonObject
        assertNotNull(sources["overview"])
        assertNull(sources["regional"])
        assertNull(sources["regional-mask"])

        val ids = root["layers"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
        assertTrue("overview-water" in ids)
        assertTrue("overview-roads" in ids)
        assertFalse("regional-ground" in ids)
        assertFalse("buildings-3d" in ids)
    }

    @Test
    fun saintPetersburgLocalizedNameAndSafeDiskDeletionWork() = runTest {
        assertEquals("Санкт-Петербург", RegionPackManifestParser.defaultDisplayNameFor("ru-spe-saint-petersburg"))
        assertEquals("Москва", RegionPackManifestParser.defaultDisplayNameFor("ru-mow-moscow"))
        assertEquals("Москва · Центр", RegionPackManifestParser.defaultDisplayNameFor("ru-mow-moscow-center"))

        val root = Files.createTempDirectory("trv-pack-delete").toFile()
        try {
            val packDir = File(root, "ru-spe-saint-petersburg").apply { mkdirs() }
            File(packDir, "basemap.pmtiles").writeBytes(byteArrayOf(1, 2, 3))
            val matchingPartial = File(root, ".partial-aaaa1111").apply { mkdirs() }
            File(matchingPartial, "manifest.json").writeText("""{"pack_id":"ru-spe-saint-petersburg"}""")
            val otherPartial = File(root, ".partial-bbbb2222").apply { mkdirs() }
            File(otherPartial, "manifest.json").writeText("""{"pack_id":"ru-mow-moscow"}""")
            val orphanedPartial = File(root, ".partial-cccc3333").apply { mkdirs() }
            File(orphanedPartial, "basemap.pmtiles.part").writeBytes(byteArrayOf(4, 5, 6))
            val adapter = AndroidRegionPackDownloadAdapter(root = root)

            assertFalse(adapter.deletePackFiles("../escape"))
            assertTrue(packDir.exists())
            assertTrue(adapter.deletePackFiles("ru-spe-saint-petersburg"))
            assertFalse(packDir.exists())
            assertFalse(matchingPartial.exists())
            assertFalse(orphanedPartial.exists())
            assertTrue(otherPartial.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun persistInstalledPackInitializesQuotaHomePackOnceAndSecondaryProgressAndCancelStayClean() = runTest {
        val root = Files.createTempDirectory("trv-coord-p1-p2").toFile()
        try {
            val pack1Dir = File(root, "ru-mow-moscow").apply { mkdirs() }
            File(pack1Dir, "basemap.pmtiles").writeBytes(byteArrayOf(1))
            File(pack1Dir, "routing.tar").writeBytes(byteArrayOf(2))
            File(pack1Dir, "hex_index.bin.zst").writeBytes(byteArrayOf(3))
            File(pack1Dir, "manifest.json").writeText("""{"pack_id":"ru-mow-moscow"}""")

            val storage = InMemoryRegionPackStorage()
            val catalogClient = RegionPackCatalogClient(
                baseUrl = null,
                cacheFile = File(root, ".catalog-cache.json"),
            )
            val coordinator = RegionPackInstallCoordinator(
                regionPacksRoot = root,
                defaultPackId = "ru-mow-moscow",
                catalogClient = catalogClient,
                downloadPack = { RegionPackDownloadResult(progressFraction = 1.0, isComplete = true) },
                storage = storage,
                clock = Clock { 1_700_000_000_000L },
                redactor = object : RedactorPort {
                    override fun redactMessage(raw: String): String = raw
                    override fun redactAttributes(attributes: Map<String, String>): Map<String, String> = attributes
                },
                scope = backgroundScope,
                onAtlasReload = {},
            )

            // P1 regression: onboarding persistInstalledPack initializes quota_state.home_region_pack_id when null.
            val meta1 = InstalledRegionPackMetadata(
                packId = "ru-mow-moscow",
                displayName = "Москва",
                packVersion = "v1",
                graphEpochId = "epoch-1",
                hexDenominatorVersion = 1,
                valhallaTileIds = emptyList(),
                totalRideableHexCount = 10_000L,
                sizeBytes = 94L * 1024L * 1024L,
                bbox = null,
                packDirectory = pack1Dir,
            )
            coordinator.persistInstalledPack(meta1)
            assertEquals("ru-mow-moscow", storage.quotaState.homeRegionPackId)
            assertTrue(coordinator.uiState.value is RegionPackDownloadUiState.Installed)

            // P2 regression: while pack #1 is Installed, byte progress for pack #2 is emitted separately without breaking Installed state.
            coordinator.onByteProgress(downloadedBytes = 25L, totalBytes = 100L)
            assertEquals(0.25, coordinator.secondaryDownloadFraction.value)
            assertTrue(coordinator.uiState.value is RegionPackDownloadUiState.Installed)

            // P2 regression: cancelPackDownload cancels cleanly without leaving isDeferredToWifi = true.
            coordinator.cancelPackDownload("ru-spe-saint-petersburg")
            assertFalse(coordinator.isDeferredToWifiState)
            assertNull(coordinator.secondaryDownloadFraction.value)

            // Subsequent progress updates after cancel MUST still flow immediately.
            coordinator.onByteProgress(downloadedBytes = 60L, totalBytes = 100L)
            assertEquals(0.60, coordinator.secondaryDownloadFraction.value)
        } finally {
            root.deleteRecursively()
        }
    }

    private class SelectionActor : RoutingActor {
        val opened = mutableListOf<String>()
        var active = false
        var opening: CompletableDeferred<Unit>? = null
        var solving: CompletableDeferred<Unit>? = null
        val route = Route(
            UuidV7("018f1234-5678-7abc-8def-0123456789ab"), "single", "polyline",
            distanceMeters = 42.0, createdAtMs = 1L,
        )

        override suspend fun isOpen() = active
        override suspend fun close() { active = false }
        override suspend fun open(path: String): Boolean {
            opened += path
            active = true
            opening?.await()
            return true
        }

        override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route {
            check(active)
            solving?.await()
            return route
        }
    }

    private fun installRoutingPack(root: File, id: String, lon: Int) {
        val dir = File(root, id).apply { mkdirs() }
        for (name in listOf("basemap.pmtiles", "routing.tar", "hex_index.bin.zst")) File(dir, name).writeText(id)
        File(dir, "manifest.json").writeText(
            """{"pack_id":"$id","graph_epoch_id":"v1","bbox":{"min_lon":$lon,"max_lon":${lon + 1},"min_lat":0,"max_lat":1}}""",
        )
    }

    private fun routing(root: File, prefs: AndroidLocalPreferences, actor: SelectionActor) = RegionPackRouting(
        packDirectoryProvider = { File(root, prefs.activeRegionPackId) },
        preferredRevision = { prefs.activeRegionPackRevision },
        cache = File(root, "cache"),
        adapter = actor,
        regionPacksRootProvider = { root },
        multiAssembler = { paths, _, _ -> paths.joinToString("+") { File(it).parentFile!!.name } },
    )

    @Test
    fun preferredAbaRevokesOpeningAndInFlightRouteEvenWithIdenticalSelection() = runTest {
        val root = Files.createTempDirectory("preferred-aba").toFile()
        try {
            installRoutingPack(root, "west", 0)
            installRoutingPack(root, "east", 1)
            val backing = InMemoryLocalPreferencesStore()
            val revocations = mutableListOf<Long>()
            lateinit var prefs: AndroidLocalPreferences
            prefs = AndroidLocalPreferences(object : LocalPreferencesBackingStore by backing {
                override fun putString(key: String, value: String) {
                    if (key == AndroidLocalPreferences.KEY_ACTIVE_REGION_PACK_ID) {
                        revocations += prefs.activeRegionPackRevision
                    }
                    backing.putString(key, value)
                }
            })
            val coordinator = RegionPackInstallCoordinator(
                regionPacksRoot = root, defaultPackId = "west",
                catalogClient = RegionPackCatalogClient(baseUrl = null, cacheFile = File(root, ".catalog-cache.json")),
                downloadPack = { error("Offline") }, storage = InMemoryRegionPackStorage(),
                clock = Clock { 1L }, scope = backgroundScope, onAtlasReload = {},
                redactor = object : RedactorPort {
                    override fun redactMessage(raw: String) = raw
                    override fun redactAttributes(attributes: Map<String, String>) = attributes
                },
                onActivePackIdChanged = { prefs.activeRegionPackId = it },
                activePackIdProvider = { prefs.activeRegionPackId },
            )
            suspend fun activate(id: String) {
                assertTrue(coordinator.activateInstalledPack(id))
                assertEquals(id, prefs.activeRegionPackId)
            }
            activate("west")
            val actor = SelectionActor()
            val routing = routing(root, prefs, actor)
            val points = listOf(GeoCoordinate(0.5, 0.2), GeoCoordinate(0.5, 1.8))
            val opening = CompletableDeferred<Unit>().also { actor.opening = it }
            val pending = async(start = CoroutineStart.UNDISPATCHED) { routing.openForWaypoints(points) }
            val queued = async(start = CoroutineStart.UNDISPATCHED) { routing.openForWaypoints(points) }
            assertEquals(listOf("east+west"), actor.opened)
            activate("east")
            activate("west")
            opening.complete(Unit)
            assertFalse(pending.await())
            assertFalse(queued.await())
            assertFalse(actor.active)

            assertTrue(routing.openForWaypoints(points))
            val solving = CompletableDeferred<Unit>().also { actor.solving = it }
            val result = async(start = CoroutineStart.UNDISPATCHED) { routing.computeRoute(points) }
            assertFalse(result.isCompleted)
            activate("east")
            activate("west")
            solving.complete(Unit)
            assertNull(result.await())
            assertFalse(actor.active)
            assertTrue(routing.openForWaypoints(points))
            activate("east")
            activate("west")
            assertTrue(routing.openForWaypoints(points))
            assertEquals(List(4) { "east+west" }, actor.opened)
            assertEquals((1L..7L).toList(), revocations)
            routing.close()
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun unchangedPreferredSinglePackReusesOpenActorAndDeliversRoute() = runTest {
        val root = Files.createTempDirectory("preferred-single").toFile()
        try {
            installRoutingPack(root, "west", 0)
            val prefs = AndroidLocalPreferences.inMemory().apply { activeRegionPackId = "west" }
            val actor = SelectionActor()
            val routing = routing(root, prefs, actor)
            assertTrue(routing.open())
            prefs.activeRegionPackId = " west "
            prefs.activeRegionPackId = "../east"
            val points = listOf(GeoCoordinate(0.5, 0.2), GeoCoordinate(0.5, 0.8))
            assertEquals(actor.route, routing.computeRoute(points))
            assertEquals(listOf("west"), actor.opened)
            routing.close()
            assertFalse(actor.active)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun replacementRollbackAndDeleteRevokeInFlightRoutesBeforeChangingFiles() = runTest {
        val root = Files.createTempDirectory("routing-mutation").toFile().canonicalFile
        try {
            val prefs = AndroidLocalPreferences.inMemory().apply { activeRegionPackId = "west" }
            val actor = SelectionActor()
            val routing = routing(root, prefs, actor)
            val live = File(root, "west/routing.tar")
            val points = listOf(GeoCoordinate(0.5, 0.2), GeoCoordinate(0.5, 0.8))
            var payload = byteArrayOf(1)
            var commits = 0
            val transport = RegionPackHttpTransport { url, _ ->
                assertNotNull(routing.currentRevision())
                val hash = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
                fun artifact(name: String) = """{"filename":"$name","bytes":1,"sha256":"$hash"}"""
                val content = if (url.endsWith("/manifest.json")) {
                    """{"schema_version":1,"pack_id":"west","graph_epoch_id":"v1","artifacts":{
                        "basemap_pmtiles":${artifact("basemap.pmtiles")},
                        "routing_tar":${artifact("routing.tar")},
                        "hex_index_bin_zst":${artifact("hex_index.bin.zst")}}}""".toByteArray()
                } else payload
                RegionPackHttpResponse(200, url, emptyMap(), ByteArrayInputStream(content))
            }
            val downloader = AndroidRegionPackDownloadAdapter(
                root, sources = mapOf("west" to "https://cdn.traverse.test/west"),
                transport = transport, ioDispatcher = StandardTestDispatcher(testScheduler),
                availableCapacity = { Long.MAX_VALUE },
                onPackInstalled = {
                    assertTrue(routing.open())
                    commits++
                },
            )
            downloader.bindRouting(routing)
            suspend fun install() = downloader.resumeDownload("west").isComplete
            assertTrue(install())
            assertEquals(1, commits)
            val preferred = prefs.activeRegionPackRevision

            suspend fun mutateDuringSolve(
                removeStaging: Boolean = false,
                change: suspend () -> Boolean,
            ): Result<Boolean> {
                val before = assertNotNull(routing.currentRevision())
                val old = live.readBytes()
                val gate = CompletableDeferred<Unit>().also { actor.solving = it }
                val route = async(start = CoroutineStart.UNDISPATCHED) { routing.computeRoute(points) }
                assertFalse(route.isCompleted)
                val queued = async(start = CoroutineStart.UNDISPATCHED) { routing.open() }
                assertFalse(queued.isCompleted)
                val writer = async { runCatching { change() } }
                testScheduler.runCurrent()
                assertFalse(writer.isCompleted)
                assertNull(routing.currentRevision())
                assertTrue(actor.active)
                assertTrue(live.readBytes().contentEquals(old))
                val late = async(start = CoroutineStart.UNDISPATCHED) { routing.computeRoute(points) }
                assertTrue(late.isCompleted)
                assertNull(late.await())
                if (removeStaging) {
                    // The installer already verified staging. Losing it here fails promotion after the backup move.
                    val staging = checkNotNull(root.listFiles()).single { it.name.startsWith(".partial-") }
                    assertTrue(File(staging, "manifest.json").isFile)
                    assertTrue(staging.deleteRecursively())
                }
                gate.complete(Unit)
                assertNull(route.await())
                assertFalse(queued.await())
                val result = writer.await()
                assertTrue(assertNotNull(routing.currentRevision()).files > before.files)
                assertEquals(preferred, prefs.activeRegionPackRevision)
                return result
            }

            payload = byteArrayOf(2)
            assertTrue(mutateDuringSolve { install() }.getOrThrow())
            assertTrue(live.readBytes().contentEquals(payload))
            assertEquals(2, commits)
            val installed = checkNotNull(live.parentFile!!.listFiles()).associateWith { it.readBytes() }
            payload = byteArrayOf(3)
            val rollback = mutateDuringSolve(removeStaging = true) { install() }
            assertTrue(rollback.exceptionOrNull() is NoSuchFileException)
            assertEquals(4, installed.size)
            for ((file, bytes) in installed) assertTrue(file.readBytes().contentEquals(bytes))
            assertTrue(checkNotNull(root.listFiles()).none { it.name.startsWith(".old-") })
            assertEquals(2, commits)
            assertEquals(actor.route, routing.computeRoute(points))
            assertTrue(mutateDuringSolve { downloader.deletePackFiles("west") }.getOrThrow())
            assertFalse(live.exists())
            assertFalse(routing.open())
            assertFalse(actor.active)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun unsupportedQuotaWriterFailsBeforeTransform() = runTest {
        val storage = InMemoryRegionPackStorage()
        val unsupported = object : StoragePort by storage {}
        var called = false
        kotlin.test.assertFailsWith<IllegalStateException> {
            unsupported.updateQuota { state, _ ->
                called = true
                state.copy(smartQuestUsageEpochMs = listOf(1L))
            }
        }
        assertFalse(called)
        assertTrue(storage.getQuotaState().smartQuestUsageEpochMs.isEmpty())
    }

    private class InMemoryRegionPackStorage : StoragePort, QuotaTransactions {
        val packs = linkedMapOf<String, RegionPack>()
        var quotaState: QuotaState = QuotaState()

        override suspend fun saveRide(ride: Ride) {}
        override suspend fun ingestRideWithDeduplication(incoming: Ride, deduplicator: MultiSourceDeduplicator): DeduplicationDecision =
            DeduplicationDecision.KeepAsDistinct(incoming)
        override suspend fun getRideById(rideId: UuidV7): Ride? = null
        override suspend fun getAllRides(): List<Ride> = emptyList()
        override suspend fun getMainRidesOnly(): List<Ride> = emptyList()
        override suspend fun getHealthKitRidesOnly(): List<Ride> = emptyList()
        override suspend fun deleteRide(rideId: UuidV7): Boolean = false
        override suspend fun saveBike(bike: Bike) {}
        override suspend fun getBikeById(bikeId: UuidV7): Bike? = null
        override suspend fun getAllBikes(): List<Bike> = emptyList()
        override suspend fun deleteBike(bikeId: UuidV7): Boolean = false
        override suspend fun savePrivacyZone(zone: PrivacyZone) {}
        override suspend fun getAllPrivacyZones(): List<PrivacyZone> = emptyList()
        override suspend fun deletePrivacyZone(zoneId: UuidV7): Boolean = false
        override suspend fun saveRegionPack(pack: RegionPack) {
            packs[pack.packId] = pack
        }
        override suspend fun getAllRegionPacks(): List<RegionPack> = packs.values.toList()
        override suspend fun saveEntitlementState(state: PersistedEntitlementState) {}
        override suspend fun getEntitlementState(): PersistedEntitlementState = PersistedEntitlementState()
        override suspend fun saveQuotaState(state: QuotaState) {
            quotaState = state
        }
        override suspend fun getQuotaState(): QuotaState = quotaState

        override fun editQuota(transform: (QuotaState, PersistedEntitlementState) -> QuotaState): QuotaState =
            transform(quotaState, PersistedEntitlementState()).also { quotaState = it }
        override suspend fun getLiveUnlockedHexes(): Set<Hex> = emptySet()
        override suspend fun rebuildUnlockedHexes(): Set<Hex> = emptySet()
        override suspend fun deleteAllHealthKitData() {}
    }
}
