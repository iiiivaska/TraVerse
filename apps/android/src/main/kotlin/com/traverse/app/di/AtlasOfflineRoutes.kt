package com.traverse.app.di

import com.traverse.adapters.nativebridge.BicycleArchive
import com.traverse.adapters.nativebridge.IndexedGraphState
import com.traverse.adapters.nativebridge.indexedGraphState
import com.traverse.adapters.nativebridge.RegionPackDemProvider
import com.traverse.domain.entitlements.QuestAccessDecision
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Route
import com.traverse.domain.navigation.PhoneGraphUse
import com.traverse.domain.navigation.PhoneGuidanceRoute
import com.traverse.domain.navigation.PhoneRouteAdmission
import com.traverse.domain.navigation.PhoneRouteLink
import com.traverse.domain.navigation.PhoneRoutingBinding
import com.traverse.domain.navigation.PhoneRoutingGraph
import com.traverse.domain.ports.ComputedRouteCandidates
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.quest.BicycleAccessReason
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.RouteAccess
import com.traverse.domain.quest.RouteOptimization
import com.traverse.domain.quest.RoutingPreferences
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.quest.OfflineRouteCandidate
import com.traverse.domain.quest.OfflineRouteGenerator
import com.traverse.domain.quest.OfflineRoutePack
import com.traverse.domain.quest.OfflineRouteRequest
import com.traverse.domain.quest.OfflineRouteResult
import com.traverse.domain.quest.OfflineRouteSnapshot
import com.traverse.domain.quest.RegionBBox
import com.traverse.domain.quest.RoutePreviewFailure
import com.traverse.domain.quest.RoutePreviewPolicy
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal class AtlasPlan(
    val options: List<OfflineRouteCandidate> = emptyList(),
    val notice: String? = null,
    val ready: Boolean = false,
    val offer: AtlasOffer? = null,
    val mounted: () -> Boolean = { false },
    val revalidate: suspend () -> Boolean = { false },
    val stillCurrent: () -> Boolean = { false },
    val guidanceAdmission: (OfflineRouteCandidate) -> AndroidVerifiedGuidanceRoute? = { null },
)

internal class AtlasGuidanceGraph(
    private val binding: PhoneRoutingBinding,
    private val archive: BicycleArchive,
    private val mounted: () -> Boolean,
    private val probe: (BicycleArchive, Long) -> IndexedGraphState,
    private val awaitOpen: suspend () -> Boolean,
    checkedPort: RoutingEnginePort,
) {
    fun state(): IndexedGraphState =
        if (binding.archive != archive.path || binding.epoch != archive.epoch || !mounted()) IndexedGraphState.CHANGED
        else probe(archive, binding.actorGeneration)

    suspend fun awaitCurrent(): Boolean {
        while (true) {
            currentCoroutineContext().ensureActive()
            when (state()) {
                IndexedGraphState.CURRENT -> return true
                IndexedGraphState.CHANGED -> return false
                // isOpen suspends on the same actor mutex. Only the next probe may authorize a result.
                IndexedGraphState.BUSY -> if (!withContext(Dispatchers.IO) { awaitOpen() }) return false
            }
        }
    }

    val graph = PhoneRoutingGraph(binding) { expected, compute ->
        if (expected != binding || !awaitCurrent()) PhoneGraphUse.Unknown
        else {
            val calculated = withContext(Dispatchers.IO) { compute(checkedPort) }
            // The archive can be replaced while the checked solve returns to the owner.
            if (awaitCurrent()) PhoneGraphUse.Completed(binding, calculated) else PhoneGraphUse.Unknown
        }
    }
}

internal class AtlasOfflineRoutes(
    private val graph: TraVerseAppGraph,
    private val quotaOwner: RouteQuotaCommit = graph.regionPackRouting,
    private val awaitActor: suspend () -> Boolean = graph.routingAdapter::isOpen,
) {
    private val sequence = AtomicLong()

    private data class Revision(
        val pack: OfflineRoutePack,
        val files: List<Pair<Long, Long>>,
        val permitted: Set<HexId>,
        val zones: Set<PrivacyZone>,
    ) {
        override fun toString() = "Revision(<redacted>)"
    }

    private fun graphFiles(dir: File) = listOf("manifest.json", "routing.tar", "routing.tar.tvba", "hex_index.bin.zst").map {
        val file = File(dir, it)
        file.lastModified() to file.length()
    }

    private suspend fun readRevision(dir: File): Revision {
        val root = Json.parseToJsonElement(File(dir, "manifest.json").readText()).jsonObject
        val bounds = root.getValue("bbox").jsonObject
        fun bound(key: String) = bounds.getValue(key).jsonPrimitive.content.toDouble()
        val pack = OfflineRoutePack(
            root.getValue("pack_id").jsonPrimitive.content,
            root.getValue("pack_version").jsonPrimitive.content,
            root.getValue("graph_epoch_id").jsonPrimitive.content,
            RegionBBox(bound("min_lat"), bound("max_lat"), bound("min_lon"), bound("max_lon")),
        )
        require(pack.packId == dir.name)
        return Revision(
            pack, graphFiles(dir),
            graph.storage.getShareSafeUnlockedHexes().mapTo(hashSetOf()) { it.id },
            graph.storage.getAllPrivacyZones().filter { it.active }.toSet(),
        )
    }

    suspend fun availability(): Pair<Boolean, String?> = withContext(Dispatchers.IO) {
        val dir = graph.regionPackDirectory
        when {
            graph.isClosed || !File(dir, "basemap.pmtiles").isFile -> false to "Нет установленной карты."
            !File(dir, "routing.tar").isFile -> false to "Карта есть, но велограф недоступен."
            !File(dir, "hex_index.bin.zst").isFile -> true to "Нет данных высоты."
            else -> true to null
        }
    }

    private val surface = Any()

    fun attach() = graph.routeAdmission.attach(surface)

    fun submit(input: OfflineRouteRequest): AtlasSubmission =
        graph.routeAdmission.submit(surface, input)

    suspend fun awaitRevocation(shown: AtlasPlan) {
        combine(
            graph.regionPackRouting.fileChanges, graph.localPreferences.packChanges,
            graph.routingAdapter.graphChanges, graph.atlasMapViewModel.uiState, graph.privacyZoneViewModel.uiState,
            graph.storage.routePolicy, graph.privacyZoneViewModel.policyGeneration, graph.routeAdmission.changes,
        ) { !shown.mounted() }.first { it }
    }

    fun cancel() {
        graph.routeAdmission.cancel(surface)
        sequence.incrementAndGet()
    }

    fun detach() = graph.routeAdmission.detach(surface)

    fun publish(input: AtlasSubmission, offer: AtlasOffer, plan: AtlasPlan, assign: () -> Boolean): Boolean =
        graph.routeAdmission.publish(surface, input, offer, plan, assign)

    suspend fun confirm(input: AtlasSubmission, id: java.util.UUID, proposal: AtlasPlan): AtlasPlan {
        val offer = requireNotNull(proposal.offer)
        return graph.routeAdmission.confirm(input, id, offer, quotaOwner)
    }

    suspend fun plan(submission: AtlasSubmission): AtlasPlan = submission.propose { compute(submission) }

    private suspend fun compute(submission: AtlasSubmission): AtlasPlan = withContext(Dispatchers.IO) {
        val input = submission.request
        if (!graph.routeAdmission.owns(submission)) return@withContext AtlasPlan()
        val ticket = sequence.incrementAndGet()
        val stale = AtlasPlan(notice = "Данные изменились. Постройте маршрут заново.")
        val policy = graph.storage.stableRoutePolicy ?: return@withContext stale
        val selection = graph.regionPackRouting.currentRevision() ?: return@withContext stale
        val dir = graph.regionPackDirectory
        if (graph.isClosed || !File(dir, "basemap.pmtiles").isFile) {
            return@withContext AtlasPlan(notice = "Нет установленной карты.")
        }
        try {
            if (!File(dir, "routing.tar").isFile || !graph.ensureRoutingOpenForPack()) {
                return@withContext AtlasPlan(notice = "Карта есть, но велограф недоступен.")
            }
            val actorRevision = graph.routingAdapter.graphRevision
            fun sameRevisions() = !graph.isClosed && graph.routingAdapter.graphRevision == actorRevision &&
                graph.regionPackRouting.currentRevision() == selection
            if (!sameRevisions()) return@withContext stale
            val privacyGeneration = graph.privacyZoneViewModel.policyGeneration.value
            val before = readRevision(dir)
            val engine = graph.entitlementEngine
            val quota = graph.storage.getQuotaState()
            val persisted = graph.storage.getEntitlementState()
            val entitlement = engine.reconcile(persisted, null, false)
            val decision = engine.canGenerateQuest(entitlement.accessState, quota, dir.name, false)
            if (decision !is QuestAccessDecision.Allowed) {
                return@withContext AtlasPlan(notice = "Проверьте домашний регион и лимит квестов.")
            }
            val index = (graph.demElevationProvider as? RegionPackDemProvider)?.rideableHexSnapshot(dir.name)
            val snapshot = OfflineRouteSnapshot(
                ticket, listOf(before.pack), graphReady = true, demAvailable = index?.isEmpty == false,
                discoveriesComplete = true, permittedDiscoveries = before.permitted, h3Resolution = 10,
                privacy = RoutePreviewPolicy.LOCAL_ONLY, rideableIndex = index,
            )
            val atlas = graph.atlasMapViewModel.uiState.value
            val privacy = graph.privacyZoneViewModel.uiState.value
            fun current() = submission.active && sameRevisions() && ticket == sequence.get() &&
                policy == graph.storage.stableRoutePolicy &&
                privacyGeneration == graph.privacyZoneViewModel.policyGeneration.value &&
                atlas.territory === graph.atlasMapViewModel.uiState.value.territory &&
                atlas.activeRegionPack == graph.atlasMapViewModel.uiState.value.activeRegionPack &&
                privacy === graph.privacyZoneViewModel.uiState.value
            if (privacy.isSaving || privacy.isLoading || privacy.errorMessage != null) {
                return@withContext AtlasPlan(notice = "Настройки приватности недоступны.")
            }
            val archive = BicycleArchive(File(dir, "routing.tar").path, before.pack.graphEpochId)
            val indexed = graph.routingAdapter.indexedRoutes(archive)
            val generator = OfflineRouteGenerator(
                indexed,
                { snapshot.takeIf { current() } },
                { point, resolution ->
                    try {
                        graph.h3.cell(point, resolution).takeIf { index?.containsCell(it.raw) == true }
                    } catch (_: IllegalArgumentException) {
                        null
                    }
                },
                graph.demElevationProvider::elevationMeters, graph::cachedHexCenter,
            )
            val result = generator.generate(input)
            fun graphState(): IndexedGraphState {
                if (!current() || dir != graph.regionPackDirectory) return IndexedGraphState.CHANGED
                val state = graph.routingAdapter.indexedGraphState(archive, actorRevision)
                return if (current()) state else IndexedGraphState.CHANGED
            }
            fun stillCurrent() = graphState() == IndexedGraphState.CURRENT
            suspend fun revalidate(): Boolean = withContext(Dispatchers.IO) {
                try {
                    current() && dir == graph.regionPackDirectory && graph.routingAdapter.isOpen() &&
                        readRevision(dir) == before && dir == graph.regionPackDirectory && current() &&
                        (result !is OfflineRouteResult.Ready ||
                            graph.routingAdapter.revalidateIndexed(archive, actorRevision) && stillCurrent())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
            }
            if (!revalidate()) return@withContext stale
            when (result) {
                is OfflineRouteResult.Incomplete -> AtlasPlan(result.candidates, stillCurrent = ::current, mounted = ::current)
                is OfflineRouteResult.Ready -> {
                    if (!stillCurrent()) return@withContext stale
                    val binding = PhoneRoutingBinding(
                        archive = archive.path,
                        epoch = archive.epoch,
                        actorGeneration = actorRevision,
                        profile = input.bikeProfile,
                        preferences = RoutingPreferences(
                            input.roadPreference,
                            if (input.elevation.maximumGainMeters != null && input.elevation.minimumGainMeters == 0.0) {
                                RouteOptimization.FLATTEST
                            } else {
                                RouteOptimization.MORE_FOG
                            },
                        ),
                    )
                    val checkedPort = object : RoutingEnginePort {
                        override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? = null

                        override suspend fun computeRouteWithPreferences(
                            waypoints: List<GeoCoordinate>,
                            profile: BikeValhallaProfile,
                            preferences: RoutingPreferences,
                            maxAlternates: Int,
                        ): ComputedRouteCandidates? = indexed.computeCheckedRoute(waypoints, profile, preferences)
                            ?.takeIf { it.evidence.verdict == RouteAccess.ALLOWED && it.evidence.reason == BicycleAccessReason.VERIFIED }
                            ?.let { ComputedRouteCandidates(it.route) }
                    }
                    val phoneGraph = AtlasGuidanceGraph(
                        binding, archive,
                        mounted = {
                            sameRevisions() && graph.regionPackDirectory == dir && graphFiles(dir) == before.files &&
                                sameRevisions()
                        },
                        probe = graph.routingAdapter::indexedGraphState,
                        awaitOpen = awaitActor,
                        checkedPort = checkedPort,
                    )
                    val route = AtlasPlan(
                        result.candidates, ready = true, revalidate = ::revalidate, stillCurrent = ::stillCurrent, mounted = ::current,
                        guidanceAdmission = { candidate ->
                            if (candidate.accessReason != BicycleAccessReason.VERIFIED ||
                                result.candidates.none { it === candidate } || !stillCurrent()
                            ) null
                            else AndroidVerifiedGuidanceRoute(
                                PhoneGuidanceRoute(
                                    candidate.route, result.revision, PhoneRouteAdmission.Verified(
                                        PhoneRouteLink(candidate.route.id, result.revision, binding),
                                    ), candidate.waypoints,
                                ),
                                phoneGraph.graph,
                                phoneGraph::state,
                                phoneGraph::awaitCurrent,
                            )
                        },
                    )
                    AtlasPlan(
                        offer = AtlasOffer(
                            submission, persisted.activeAccountId, before.zones, dir.name, selection,
                            ::graphState, ::current, route, phoneGraph::awaitCurrent,
                        ),
                        stillCurrent = ::current,
                    )
                }
                is OfflineRouteResult.Unavailable -> AtlasPlan(notice = when (result.reason) {
                    RoutePreviewFailure.STALE -> stale.notice
                    RoutePreviewFailure.INVALID_REQUEST -> "Проверьте точки и дистанцию."
                    RoutePreviewFailure.PRIVACY -> "Настройки приватности недоступны."
                    RoutePreviewFailure.OUTSIDE_COVERAGE -> "Точка вне активной карты."
                    RoutePreviewFailure.NO_GRAPH -> "Велограф недоступен."
                    RoutePreviewFailure.ACCESS_DENIED -> "На маршруте запрещён проезд. Измените точки."
                    RoutePreviewFailure.NO_MATCH -> "Измените дистанцию или набор высоты."
                    RoutePreviewFailure.NO_ROUTABLE_CANDIDATE -> "Веломаршрут не найден. Измените точки."
                })
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AtlasPlan(notice = "Не удалось проверить карту или настройки приватности.")
        }
    }
}
