package com.traverse.adapters.nativebridge

import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.OdinManeuverType
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.RoadPreference
import com.traverse.domain.quest.RouteOptimization
import com.traverse.domain.quest.RoutingPreferences
import com.traverse.domain.search.GazetteerEntry
import com.traverse.domain.search.GazetteerKind
import com.traverse.domain.search.OfflineGazetteerParser
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NativeRoutingV3AndGazetteerTest {
    private val clock = Clock { 1_760_000_000_000L }
    private val uuidGen = UuidV7Generator(clock)
    private val redactor = TraVerseRedactor()

    private class FakeV3RoutingBridge : NativeRoutingBridge {
        var lastV3Options: NativeRouteOptionsV3? = null
        var v3CallCount: Int = 0
        var v2CallCount: Int = 0
        var v3Response: NativeRouteResponse? = NativeRouteResponse(
            status = TvRouteStatus.OK,
            distanceMeters = 3_420.0,
            durationSeconds = 720.0,
            maxSnapDistanceMeters = 4.2,
            tilesTraversed = 2,
            polyline6 = "_p~iF~ps|U_ulLnnqC",
            maneuvers = listOf(
                NativeRouteManeuver(
                    typeCode = OdinManeuverType.START.valhallaCode,
                    beginShapeIndex = 0,
                    endShapeIndex = 1,
                    roundaboutExitCount = 0,
                    lengthMeters = 1_200.0,
                    timeSeconds = 240.0,
                    streetName = "проспект Независимости",
                    instruction = "Начните движение на восток по проспект Независимости.",
                ),
                NativeRouteManeuver(
                    typeCode = OdinManeuverType.ROUNDABOUT_ENTER.valhallaCode,
                    beginShapeIndex = 1,
                    endShapeIndex = 1,
                    roundaboutExitCount = 2,
                    lengthMeters = 2_220.0,
                    timeSeconds = 480.0,
                    streetName = "улица Немига",
                    instruction = "На кольце выберите 2-й съезд на улица Немига.",
                ),
                NativeRouteManeuver(
                    typeCode = OdinManeuverType.DESTINATION.valhallaCode,
                    beginShapeIndex = 1,
                    endShapeIndex = 1,
                    roundaboutExitCount = 0,
                    lengthMeters = 0.0,
                    timeSeconds = 0.0,
                    streetName = "",
                    instruction = "Вы прибыли в пункт назначения.",
                ),
            ),
        )

        override fun abiVersion(): Int = NativeLoaderConfig.EXPECTED_ROUTE_ABI_VERSION
        override fun openActor(tilesTarPath: String): Long = 101L
        override fun closeActor(actorHandle: Long) {}
        override fun workerStackSize(actorHandle: Long): Long = NativeLoaderConfig.MIN_ROUTER_STACK_BYTES
        override fun route(
            actorHandle: Long,
            waypoints: List<GeoCoordinate>,
            searchCutoffMeters: Double,
            stepsFactor: Double,
        ): NativeRouteResponse = v3Response ?: NativeRouteResponse(status = TvRouteStatus.ERR_NO_PATH)

        override fun routeV2(
            actorHandle: Long,
            waypoints: List<GeoCoordinate>,
            options: NativeRouteOptionsV2,
        ): NativeRouteCandidatesResponse {
            v2CallCount++
            val primary = NativeRouteResponse(
                status = TvRouteStatus.OK,
                distanceMeters = 3_420.0,
                durationSeconds = 720.0,
                maxSnapDistanceMeters = 4.2,
                tilesTraversed = 2,
                polyline6 = "_p~iF~ps|U_ulLnnqC",
            )
            return NativeRouteCandidatesResponse(
                status = TvRouteStatus.OK,
                primary = primary,
                alternates = if (options.maxAlternates > 0) listOf(primary.copy(distanceMeters = 3_900.0)) else emptyList(),
            )
        }

        override fun routeV3(
            actorHandle: Long,
            waypoints: List<GeoCoordinate>,
            options: NativeRouteOptionsV3,
        ): NativeRouteResponse? {
            v3CallCount++
            lastV3Options = options
            return v3Response
        }
    }

    @Test
    fun computeRouteWithPreferencesMapsOdinV3ManeuversAndLanguage() = runTest {
        val bridge = FakeV3RoutingBridge()
        val adapter = NativeRoutingAdapter(bridge, clock, uuidGen, redactor)
        assertTrue(adapter.open("/tmp/minsk_tiles.tar"))

        val wps = listOf(GeoCoordinate(53.9006, 27.5590), GeoCoordinate(53.9120, 27.5810))
        val candidates = adapter.computeRouteWithPreferences(
            waypoints = wps,
            profile = BikeValhallaProfile.CITY,
            preferences = RoutingPreferences(
                roadPreference = RoadPreference.BIKE_PATHS_QUIET,
                optimization = RouteOptimization.FASTEST,
            ),
            maxAlternates = 0,
            language = "ru",
        )
        assertNotNull(candidates)
        assertEquals(1, bridge.v3CallCount)
        assertEquals(0, bridge.v2CallCount)
        assertEquals(TvRouteLanguage.RU, bridge.lastV3Options?.language)

        val maneuvers = candidates.primary.maneuvers
        assertEquals(3, maneuvers.size)
        assertEquals(OdinManeuverType.START, maneuvers[0].type)
        assertEquals("проспект Независимости", maneuvers[0].streetName)
        assertEquals(1_200.0, maneuvers[0].lengthMeters)
        assertEquals(240.0, maneuvers[0].timeSeconds)
        assertEquals(OdinManeuverType.ROUNDABOUT_ENTER, maneuvers[1].type)
        assertEquals(2, maneuvers[1].roundaboutExitCount)
        assertEquals("улица Немига", maneuvers[1].streetName)
        assertEquals(OdinManeuverType.DESTINATION, maneuvers[2].type)

        // Privacy redaction check (ADR-006)
        assertFalse(maneuvers[0].toString().contains("Независимости"))
        assertFalse(bridge.v3Response!!.maneuvers[0].toString().contains("Независимости"))

        // Language switch to EN
        val enRes = adapter.computeRouteWithPreferences(
            waypoints = wps,
            profile = BikeValhallaProfile.ROAD,
            preferences = RoutingPreferences.DEFAULT,
            language = "en-US",
        )
        assertNotNull(enRes)
        assertEquals(TvRouteLanguage.EN, bridge.lastV3Options?.language)
    }

    @Test
    fun fallsBackGracefullyToV2WhenBridgeReturnsNullForV3() = runTest {
        val bridge = FakeV3RoutingBridge().apply { v3Response = null }
        val adapter = NativeRoutingAdapter(bridge, clock, uuidGen, redactor)
        assertTrue(adapter.open("/tmp/minsk_tiles.tar"))

        val wps = listOf(GeoCoordinate(53.9006, 27.5590), GeoCoordinate(53.9120, 27.5810))
        val outcome = adapter.computeRouteCandidatesDetailed(waypoints = wps, maxAlternates = 0)
        val success = assertIs<RoutingCandidatesOutcome.Success>(outcome)
        assertEquals(1, bridge.v3CallCount)
        assertEquals(1, bridge.v2CallCount)
        assertTrue(success.primary.route.maneuvers.isEmpty())
    }

    @Test
    fun nativeGazetteerBuilderBuildsAndParsesTvgzV1RoundTrip() = runTest {
        val files = linkedMapOf<String, ByteArray>()
        val entries = listOf(
            GazetteerEntry(GazetteerKind.PLACE_CITY, GeoCoordinate(53.9006, 27.5590), "Минск", "Minsk"),
            GazetteerEntry(GazetteerKind.PARK, GeoCoordinate(53.9045, 27.5740), "Парк Горького", "Gorky Park"),
            GazetteerEntry(GazetteerKind.STREET, GeoCoordinate(53.9056, 27.5540), "улица Немига", "Nemiga St"),
        )
        var nativeBuilds = 0
        val bridge = object : NativeGazetteerBridge {
            override fun buildFromPmtiles(pmtilesPath: String, outputBinPath: String): NativeGazetteerBuildOutcome {
                nativeBuilds++
                files[outputBinPath] = OfflineGazetteerParser.encode(entries)
                return NativeGazetteerBuildOutcome(
                    status = TvGazetteerStatus.OK,
                    stats = GazetteerBuildStats(tilesScanned = 12, entriesWritten = entries.size, elapsedMs = 45L),
                )
            }
        }
        val builder = NativeGazetteerBuilder(
            bridge = bridge,
            fileReader = { path -> files[path] },
            fileExists = { path -> path in files },
            redactor = redactor,
        )

        val stats = builder.ensureBuilt("/packs/by-hm-minsk", "/packs/by-hm-minsk/basemap.pmtiles")
        assertNotNull(stats)
        assertEquals(12, stats.tilesScanned)
        assertEquals(3, stats.entriesWritten)
        assertEquals(1, nativeBuilds)

        // Second ensureBuilt uses cached gazetteer_v1.bin without re-scanning PMTiles
        val cachedStats = builder.ensureBuilt("/packs/by-hm-minsk", "/packs/by-hm-minsk/basemap.pmtiles")
        assertNotNull(cachedStats)
        assertEquals(3, cachedStats.entriesWritten)
        assertEquals(1, nativeBuilds)

        val loaded = builder.loadEntries("/packs/by-hm-minsk")
        assertEquals(3, loaded.size)
        assertEquals("Минск", loaded[0].nameRu)
        assertEquals("Парк Горького", loaded[1].nameRu)
        assertEquals("улица Немига", loaded[2].nameRu)

        // Blank paths return null cleanly
        assertNull(builder.buildFromPmtiles("", "/tmp/out.bin"))
        assertTrue(builder.loadEntries("").isEmpty())
    }
}
