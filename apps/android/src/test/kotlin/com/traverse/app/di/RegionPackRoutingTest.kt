package com.traverse.app.di

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Route
import com.traverse.domain.ports.ComputedRouteCandidates
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.RoutingPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RegionPackRoutingTest {
    private val west = listOf(GeoCoordinate(0.5, 0.1), GeoCoordinate(0.5, 0.9))
    private val east = listOf(GeoCoordinate(0.5, 2.1), GeoCoordinate(0.5, 2.9))

    private class PausingActor : RoutingActor {
        val events = mutableListOf<String>()
        val resume = CompletableDeferred<Unit>()
        var pauseOnOpen = false
        private var graph: String? = null

        override suspend fun isOpen() = graph != null
        override suspend fun open(path: String): Boolean {
            graph = path
            events += "open:$path"
            if (pauseOnOpen) resume.await()
            return true
        }

        override suspend fun close() {
            graph = null
        }

        override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? {
            resume.await()
            events += "basic:$graph"
            return null
        }

        override suspend fun computeRouteForProfile(
            waypoints: List<GeoCoordinate>,
            profile: BikeValhallaProfile,
        ): Route? {
            resume.await()
            events += "profile:$graph:$profile"
            return null
        }

        override suspend fun computeRouteWithPreferences(
            waypoints: List<GeoCoordinate>,
            profile: BikeValhallaProfile,
            preferences: RoutingPreferences,
            maxAlternates: Int,
        ): ComputedRouteCandidates? {
            resume.await()
            events += "preferences:$graph:$profile:$maxAlternates"
            return null
        }
    }

    private suspend fun withInstalledPacks(block: suspend (RegionPackRouting, PausingActor) -> Unit) {
        val root = createTempDirectory("routing").toFile()
        try {
            for ((id, lon) in listOf("west" to 0, "east" to 2)) {
                val dir = File(root, id).apply { mkdir() }
                File(dir, "routing.tar").writeBytes(byteArrayOf(1))
                File(dir, "manifest.json").writeText(
                    """{"graph_epoch_id":"v1","bbox":{"min_lon":$lon,"max_lon":${lon + 1},"min_lat":0,"max_lat":1}}""",
                )
            }
            val actor = PausingActor()
            val routing = RegionPackRouting(
                packDirectoryProvider = { File(root, "west") },
                cache = File(root, "cache"),
                adapter = actor,
                regionPacksRootProvider = { root },
                multiAssembler = { paths, _, _ -> paths.joinToString { File(it).parentFile!!.name } },
            )
            block(routing, actor)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun repeatedMovesInNonPreferredPackReuseGraphUntilVersionOrRegionChanges() = runTest {
        val root = createTempDirectory("routing-moves").toFile()
        fun install(id: String, lon: Int, epoch: String) {
            val dir = File(root, id).apply { mkdirs() }
            File(dir, "routing.tar").writeText(epoch)
            File(dir, "manifest.json").writeText(
                """{"graph_epoch_id":"$epoch","bbox":{"min_lon":$lon,"max_lon":${lon + 1},"min_lat":0,"max_lat":1}}""",
            )
        }
        try {
            install("west", 0, "v1")
            install("east", 2, "v1")
            val actor = PausingActor().apply { resume.complete(Unit) }
            val routing = RegionPackRouting(
                packDirectoryProvider = { File(root, "west") },
                cache = File(root, "cache"),
                adapter = actor,
                regionPacksRootProvider = { root },
                multiAssembler = { paths, epochs, _ -> File(paths.single()).parentFile!!.name + epochs.single() },
            )
            repeat(8) { i ->
                val moved = listOf(east.first(), GeoCoordinate(0.5 + i * 0.01, 2.9))
                routing.computeRouteWithPreferences(moved, BikeValhallaProfile.CITY, RoutingPreferences.DEFAULT, 0)
            }
            assertEquals(listOf("open:eastv1") + List(8) { "preferences:eastv1:CITY:0" }, actor.events)
            install("east", 2, "v2")
            routing.computeRoute(east)
            routing.computeRoute(west)
            assertEquals(listOf("open:eastv2", "basic:eastv2", "open:westv1", "basic:westv1"), actor.events.takeLast(4))
            routing.close()
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun concurrentAtlasAndHudKeepTheirOwnGraphAcrossAllPortMethods() = runTest {
        withInstalledPacks { routing, actor ->
            val atlas = async(start = CoroutineStart.UNDISPATCHED) {
                routing.computeRouteWithPreferences(west, BikeValhallaProfile.ROAD, RoutingPreferences.DEFAULT, 2)
            }
            val hud = async(start = CoroutineStart.UNDISPATCHED) {
                routing.computeRouteForProfile(east, BikeValhallaProfile.MTB)
            }
            val basic = async(start = CoroutineStart.UNDISPATCHED) { routing.computeRoute(west) }
            actor.resume.complete(Unit)
            atlas.await()
            hud.await()
            basic.await()
            assertEquals(
                listOf("open:west", "preferences:west:ROAD:2", "open:east", "profile:east:MTB", "open:west", "basic:west"),
                actor.events,
            )
        }
    }

    @Test
    fun cancelledWaiterNeverMountsAndCancelledComputationReleasesActor() = runTest {
        withInstalledPacks { routing, actor ->
            val owner = async(start = CoroutineStart.UNDISPATCHED) { routing.computeRoute(west) }
            val waiter = async(start = CoroutineStart.UNDISPATCHED) { routing.computeRoute(east) }
            waiter.cancelAndJoin()
            assertEquals(listOf("open:west"), actor.events)
            owner.cancelAndJoin()
            actor.resume.complete(Unit)
            routing.computeRoute(east)
            assertEquals(listOf("open:west", "open:east", "basic:east"), actor.events)
        }
    }

    @Test
    fun cancellationDuringMountDoesNotDispatchComputation() = runTest {
        withInstalledPacks { routing, actor ->
            actor.pauseOnOpen = true
            val owner = async(start = CoroutineStart.UNDISPATCHED) { routing.computeRoute(west) }
            actor.resume.complete(Unit)
            owner.cancelAndJoin()
            assertTrue(owner.isCancelled)
            routing.computeRoute(east)
            assertEquals(listOf("open:west", "open:east", "basic:east"), actor.events)
        }
    }

    private fun pack(
        id: String,
        left: Double,
        right: Double,
        bottom: Double = 0.0,
        top: Double = 1.0,
        epoch: String = "current",
    ) = InstalledRoutingPackCandidate(
        id, File(id, "routing.tar"), epoch, RegionPackCatalogBBox(left, bottom, right, top), id,
    )

    @Test
    fun boundPreservesAlphabeticallyLastEndpointIntermediateWaypointAndConnector() {
        val points = listOf(GeoCoordinate(0.5, 0.1), GeoCoordinate(1.5, 1.5), GeoCoordinate(0.5, 3.9))
        val required = listOf(
            pack("w-start", 0.0, 1.0), pack("x-connector", 1.0, 3.0),
            pack("y-via", 1.2, 1.8, 1.0, 2.0), pack("z-end", 3.0, 4.0),
        )
        val distractors = (0..8).map { pack("a-$it", it / 12.0, it / 12.0 + 0.1, 1.1, 1.6) }
        val candidates = distractors + required
        val chosen = RegionPackRouting.selectCoveringPacks(candidates, points)
        assertTrue(chosen.size <= 8)
        assertTrue(chosen.containsAll(required))
        assertEquals(chosen, RegionPackRouting.selectCoveringPacks(candidates.reversed(), points))
    }

    @Test
    fun boundRejectsNineRequiredPacksAndTriesAnotherEpochWithoutMixing() {
        val chain = (0..8).map { pack("a-$it", it.toDouble(), it + 1.0) }
        val endpoints = listOf(GeoCoordinate(0.5, 0.1), GeoCoordinate(0.5, 8.9))
        val alternative = listOf(
            pack("b-west", 0.0, 4.5, epoch = "previous"),
            pack("b-east", 4.5, 9.0, epoch = "previous"),
        )
        assertTrue(RegionPackRouting.selectCoveringPacks(chain, endpoints).isEmpty())
        assertTrue(RegionPackRouting.selectCoveringPacks(chain.dropLast(1) + alternative.last(), endpoints).isEmpty())
        assertEquals(alternative.toSet(), RegionPackRouting.selectCoveringPacks(chain + alternative, endpoints).toSet())
        val eight = chain.take(8)
        assertEquals(eight, RegionPackRouting.selectCoveringPacks(eight, endpoints.take(1) + GeoCoordinate(0.5, 7.9)))
    }

    @Test
    fun detourCanUseAConnectorOutsideThePaddedCorridor() {
        val detour = listOf(
            pack("left", 0.0, 1.0, top = 2.0),
            pack("right", 2.0, 3.0, top = 2.0),
            pack("upper", 0.5, 2.5, 1.5, 2.5),
        )
        val points = listOf(west.first(), east.last())
        assertEquals(detour, RegionPackRouting.selectCoveringPacks(detour, points))
        assertTrue(RegionPackRouting.selectCoveringPacks(detour.take(1), points).isEmpty())
    }

    @Test
    fun infeasibleRouteCannotUsePreviouslyMountedActor() = runTest {
        withInstalledPacks { routing, actor ->
            actor.resume.complete(Unit)
            routing.computeRoute(west)
            assertNull(routing.computeRoute(listOf(west.first(), east.last())))
            assertEquals(listOf("open:west", "basic:west"), actor.events)
        }
    }
}
