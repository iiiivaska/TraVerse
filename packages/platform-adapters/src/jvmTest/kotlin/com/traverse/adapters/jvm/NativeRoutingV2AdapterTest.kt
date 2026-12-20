package com.traverse.adapters.jvm

import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.adapters.nativebridge.NativeLoaderConfig
import com.traverse.adapters.nativebridge.NativeRouteCandidatesResponse
import com.traverse.adapters.nativebridge.NativeRouteOptionsV2
import com.traverse.adapters.nativebridge.NativeRouteResponse
import com.traverse.adapters.nativebridge.NativeRoutingAdapter
import com.traverse.adapters.nativebridge.NativeRoutingBridge
import com.traverse.adapters.nativebridge.RoutingCandidatesOutcome
import com.traverse.adapters.nativebridge.TvRouteCosting
import com.traverse.adapters.nativebridge.TvRouteOptimizationMode
import com.traverse.adapters.nativebridge.TvRouteRoadPreference
import com.traverse.adapters.nativebridge.TvRouteStatus
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.RoadPreference
import com.traverse.domain.quest.RouteOptimization
import com.traverse.domain.quest.RoutingPreferences
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NativeRoutingV2AdapterTest {
    private val clock = Clock { 1_735_000_000_000L }
    private val uuidGen = UuidV7Generator(clock)
    private val redactor = TraVerseRedactor()

    private class RecordingV2RoutingBridge : NativeRoutingBridge {
        var nextCandidates: NativeRouteCandidatesResponse = NativeRouteCandidatesResponse(
            status = TvRouteStatus.OK,
            primary = NativeRouteResponse(
                status = TvRouteStatus.OK,
                distanceMeters = 5_100.0,
                durationSeconds = 980.0,
                maxSnapDistanceMeters = 8.5,
                tilesTraversed = 3,
                polyline6 = "_p~iF~ps|U_ulLnnqC",
            ),
            alternates = listOf(
                NativeRouteResponse(
                    status = TvRouteStatus.OK,
                    distanceMeters = 5_450.0,
                    durationSeconds = 1_040.0,
                    maxSnapDistanceMeters = 9.0,
                    tilesTraversed = 3,
                    polyline6 = "_p~iF~ps|U_mqNvxq`@",
                ),
                NativeRouteResponse(
                    status = TvRouteStatus.OK,
                    distanceMeters = 5_820.0,
                    durationSeconds = 1_120.0,
                    maxSnapDistanceMeters = 10.0,
                    tilesTraversed = 4,
                    polyline6 = "_p~iF~ps|U_seK_ibE",
                ),
            ),
        )
        var lastOptions: NativeRouteOptionsV2? = null
        var lastWaypoints: List<GeoCoordinate>? = null
        private var openHandle: Long = 0L

        override fun abiVersion(): Int = NativeLoaderConfig.EXPECTED_ROUTE_ABI_VERSION

        override fun openActor(tilesTarPath: String): Long {
            openHandle = 42L
            return openHandle
        }

        override fun closeActor(actorHandle: Long) {
            if (actorHandle == openHandle) openHandle = 0L
        }

        override fun workerStackSize(actorHandle: Long): Long =
            if (actorHandle == openHandle && openHandle > 0L) NativeLoaderConfig.MIN_ROUTER_STACK_BYTES else 0L

        override fun route(
            actorHandle: Long,
            waypoints: List<GeoCoordinate>,
            searchCutoffMeters: Double,
            stepsFactor: Double,
        ): NativeRouteResponse = nextCandidates.primary

        override fun routeV2(
            actorHandle: Long,
            waypoints: List<GeoCoordinate>,
            options: NativeRouteOptionsV2,
        ): NativeRouteCandidatesResponse {
            if (actorHandle != openHandle || openHandle <= 0L) {
                return NativeRouteCandidatesResponse(status = TvRouteStatus.ERR_INVALID_ARG)
            }
            lastOptions = options
            lastWaypoints = waypoints
            return nextCandidates
        }
    }

    private class LegacyV1OnlyRoutingBridge : NativeRoutingBridge {
        var lastCosting: TvRouteCosting? = null
        override fun abiVersion(): Int = NativeLoaderConfig.EXPECTED_ROUTE_ABI_VERSION
        override fun openActor(tilesTarPath: String): Long = 7L
        override fun closeActor(actorHandle: Long) {}
        override fun workerStackSize(actorHandle: Long): Long = NativeLoaderConfig.MIN_ROUTER_STACK_BYTES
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
            lastCosting = costing
            return NativeRouteResponse(
                status = TvRouteStatus.OK,
                distanceMeters = 3_200.0,
                durationSeconds = 640.0,
                maxSnapDistanceMeters = 4.0,
                tilesTraversed = 1,
                polyline6 = "_p~iF~ps|U_ulLnnqC",
            )
        }
    }

    @Test
    fun validatesOptionsV2BoundsAndEnumCodeMappings() {
        assertEquals(TvRouteRoadPreference.BIKE_PATHS_QUIET, TvRouteRoadPreference.fromCode(0))
        assertEquals(TvRouteRoadPreference.FAST_ROADS, TvRouteRoadPreference.fromCode(1))
        assertEquals(TvRouteRoadPreference.MIXED_TRAILS, TvRouteRoadPreference.fromCode(2))
        assertEquals(TvRouteRoadPreference.BIKE_PATHS_QUIET, TvRouteRoadPreference.fromCode(99))

        assertEquals(TvRouteOptimizationMode.FASTEST, TvRouteOptimizationMode.fromCode(0))
        assertEquals(TvRouteOptimizationMode.FLATTEST, TvRouteOptimizationMode.fromCode(1))
        assertEquals(TvRouteOptimizationMode.MORE_FOG, TvRouteOptimizationMode.fromCode(2))
        assertEquals(TvRouteOptimizationMode.FASTEST, TvRouteOptimizationMode.fromCode(-1))

        assertFailsWith<IllegalArgumentException> { NativeRouteOptionsV2(maxAlternates = -1) }
        assertFailsWith<IllegalArgumentException> { NativeRouteOptionsV2(maxAlternates = 3) }
        assertFailsWith<IllegalArgumentException> { NativeRouteOptionsV2(searchCutoffMeters = 0.0) }
        assertFailsWith<IllegalArgumentException> { NativeRouteOptionsV2(searchCutoffMeters = 501.0) }
        assertFailsWith<IllegalArgumentException> { NativeRouteOptionsV2(stepsFactor = 0.0) }
        assertFailsWith<IllegalArgumentException> { NativeRouteOptionsV2(stepsFactor = Double.NaN) }
    }

    @Test
    fun computesPrimaryAndAlternatesWithRoutingV2OptionsAndHandlesErrors() = runTest {
        val bridge = RecordingV2RoutingBridge()
        val adapter = NativeRoutingAdapter(bridge, clock, uuidGen, redactor)
        val waypoints = listOf(GeoCoordinate(55.7510, 37.6170), GeoCoordinate(55.7640, 37.6380))

        assertIs<RoutingCandidatesOutcome.ActorClosed>(
            adapter.computeRouteCandidatesDetailed(waypoints),
        )
        assertTrue(adapter.open("/var/tmp/active_tiles_v2.tar"))

        assertIs<RoutingCandidatesOutcome.InvalidInput>(
            adapter.computeRouteCandidatesDetailed(waypoints, maxAlternates = 3),
        )
        assertIs<RoutingCandidatesOutcome.InvalidInput>(
            adapter.computeRouteCandidatesDetailed(listOf(waypoints.first())),
        )

        val detailed = adapter.computeRouteCandidatesDetailed(
            waypoints = waypoints,
            costing = TvRouteCosting.GRAVEL,
            roadPreference = TvRouteRoadPreference.MIXED_TRAILS,
            optimizationMode = TvRouteOptimizationMode.MORE_FOG,
            maxAlternates = 2,
        )
        val success = assertIs<RoutingCandidatesOutcome.Success>(detailed)
        assertEquals(5_100.0, success.primary.route.distanceMeters)
        assertEquals(980.0, success.primary.durationSeconds)
        assertEquals(2, success.alternates.size)
        assertEquals(5_450.0, success.alternates[0].route.distanceMeters)
        assertEquals(5_820.0, success.alternates[1].route.distanceMeters)
        assertNotEquals(success.primary.route.id, success.alternates[0].route.id)

        val sent = assertNotNull(bridge.lastOptions)
        assertEquals(TvRouteCosting.GRAVEL, sent.costing)
        assertEquals(TvRouteRoadPreference.MIXED_TRAILS, sent.roadPreference)
        assertEquals(TvRouteOptimizationMode.MORE_FOG, sent.optimizationMode)
        assertEquals(2, sent.maxAlternates)

        val candidates = adapter.computeRouteCandidates(
            waypoints = waypoints,
            profile = BikeValhallaProfile.ROAD,
            roadPreference = TvRouteRoadPreference.FAST_ROADS,
            optimizationMode = TvRouteOptimizationMode.FLATTEST,
            maxAlternates = 2,
        )
        assertNotNull(candidates)
        assertEquals(3, candidates.size)
        assertEquals(TvRouteCosting.ROAD, bridge.lastOptions?.costing)

        bridge.nextCandidates = NativeRouteCandidatesResponse(status = TvRouteStatus.ERR_NO_SUITABLE_EDGES)
        assertIs<RoutingCandidatesOutcome.NoSuitableEdges>(
            adapter.computeRouteCandidatesDetailed(waypoints),
        )
        assertNull(
            adapter.computeRouteCandidates(waypoints, BikeValhallaProfile.CITY),
        )
    }

    @Test
    fun legacyV1OnlyBridgeFallsBackCleanlyViaDefaultRouteV2() = runTest {
        val legacyBridge = LegacyV1OnlyRoutingBridge()
        val adapter = NativeRoutingAdapter(legacyBridge, clock, uuidGen, redactor)
        assertTrue(adapter.open("/var/tmp/legacy.tar"))

        val outcome = adapter.computeRouteCandidatesDetailed(
            waypoints = listOf(GeoCoordinate(52.5145, 13.3501), GeoCoordinate(52.5200, 13.3700)),
            costing = TvRouteCosting.MTB,
            roadPreference = TvRouteRoadPreference.MIXED_TRAILS,
            optimizationMode = TvRouteOptimizationMode.FLATTEST,
            maxAlternates = 2,
        )
        val success = assertIs<RoutingCandidatesOutcome.Success>(outcome)
        assertEquals(3_200.0, success.primary.route.distanceMeters)
        assertTrue(success.alternates.isEmpty())
        assertEquals(TvRouteCosting.MTB, legacyBridge.lastCosting)
    }

    @Test
    fun computeRouteWithPreferencesBridgesAllRoutingPreferencesViaRoutingEnginePort() = runTest {
        val bridge = RecordingV2RoutingBridge()
        val adapter = NativeRoutingAdapter(bridge, clock, uuidGen, redactor)
        val port: RoutingEnginePort = adapter
        val waypoints = listOf(GeoCoordinate(55.7510, 37.6170), GeoCoordinate(55.7640, 37.6380))

        // Closed actor returns null
        assertNull(
            port.computeRouteWithPreferences(
                waypoints = waypoints,
                profile = BikeValhallaProfile.CITY,
                preferences = RoutingPreferences.DEFAULT,
                maxAlternates = 2,
            ),
        )
        assertTrue(adapter.open("/var/tmp/active_tiles_v2.tar"))

        val cases = listOf(
            Triple(RoadPreference.BIKE_PATHS_QUIET, TvRouteRoadPreference.BIKE_PATHS_QUIET, RouteOptimization.FASTEST to TvRouteOptimizationMode.FASTEST),
            Triple(RoadPreference.ROADS_FAST, TvRouteRoadPreference.FAST_ROADS, RouteOptimization.FLATTEST to TvRouteOptimizationMode.FLATTEST),
            Triple(RoadPreference.MIXED_TRAILS, TvRouteRoadPreference.MIXED_TRAILS, RouteOptimization.MORE_FOG to TvRouteOptimizationMode.MORE_FOG),
        )
        for ((roadPref, expectedNativeRoad, optPair) in cases) {
            val (optMode, expectedNativeOpt) = optPair
            val result = port.computeRouteWithPreferences(
                waypoints = waypoints,
                profile = BikeValhallaProfile.LIGHT_GRAVEL,
                preferences = RoutingPreferences(roadPreference = roadPref, optimization = optMode),
                maxAlternates = 2,
            )
            val candidates = assertNotNull(result)
            assertEquals(5_100.0, candidates.primary.distanceMeters)
            assertEquals(2, candidates.alternates.size)
            assertEquals(5_450.0, candidates.alternates[0].distanceMeters)
            assertEquals(5_820.0, candidates.alternates[1].distanceMeters)

            val sent = assertNotNull(bridge.lastOptions)
            assertEquals(TvRouteCosting.GRAVEL, sent.costing)
            assertEquals(expectedNativeRoad, sent.roadPreference)
            assertEquals(expectedNativeOpt, sent.optimizationMode)
            assertEquals(2, sent.maxAlternates)
        }

        // Invalid maxAlternates or engine error returns null
        assertNull(
            port.computeRouteWithPreferences(
                waypoints = waypoints,
                profile = BikeValhallaProfile.ROAD,
                preferences = RoutingPreferences.DEFAULT,
                maxAlternates = 5,
            ),
        )
        bridge.nextCandidates = NativeRouteCandidatesResponse(status = TvRouteStatus.ERR_NO_SUITABLE_EDGES)
        assertNull(
            port.computeRouteWithPreferences(
                waypoints = waypoints,
                profile = BikeValhallaProfile.ROAD,
                preferences = RoutingPreferences(
                    roadPreference = RoadPreference.ROADS_FAST,
                    optimization = RouteOptimization.MORE_FOG,
                ),
                maxAlternates = 1,
            ),
        )
    }

    @Test
    fun exercisesLiveJniRoutingV2WithAlternatesWhenNativeLibraryProvided() {
        val libDir = System.getProperty("traverse.jni.lib.dir")
        val libPath = System.getProperty("traverse.jni.lib.path")
        if (libDir == null && libPath == null) return

        val bridge = if (libDir != null) {
            JvmJniNativeBridge.load()
        } else {
            JvmJniNativeBridge.loadFromAbsolutePath(File(libPath!!).absolutePath)
        }

        val tarFile = File.createTempFile("tv_route_v2_jni_", ".tar")
        try {
            writeSyntheticActiveTilesTar(tarFile)
            val actor = bridge.routing.openActor(tarFile.absolutePath)
            assertTrue(actor > 0L)
            try {
                val twoWaypoints = listOf(
                    GeoCoordinate(52.49000, 13.35010),
                    GeoCoordinate(52.51450, 13.35010),
                )
                val flattest = bridge.routing.routeV2(
                    actorHandle = actor,
                    waypoints = twoWaypoints,
                    options = NativeRouteOptionsV2(
                        costing = TvRouteCosting.GRAVEL,
                        roadPreference = TvRouteRoadPreference.BIKE_PATHS_QUIET,
                        optimizationMode = TvRouteOptimizationMode.FLATTEST,
                        maxAlternates = 2,
                    ),
                )
                assertEquals(TvRouteStatus.OK, flattest.status)
                assertTrue(flattest.primary.distanceMeters > 2_500.0)
                assertTrue(flattest.primary.polyline6.isNotBlank())
                assertEquals(2, flattest.alternates.size)
                assertNotEquals(flattest.primary.polyline6, flattest.alternates[0].polyline6)
                assertNotEquals(flattest.primary.polyline6, flattest.alternates[1].polyline6)

                val fastest = bridge.routing.routeV2(
                    actorHandle = actor,
                    waypoints = twoWaypoints,
                    options = NativeRouteOptionsV2(
                        costing = TvRouteCosting.ROAD,
                        roadPreference = TvRouteRoadPreference.FAST_ROADS,
                        optimizationMode = TvRouteOptimizationMode.FASTEST,
                        maxAlternates = 2,
                    ),
                )
                assertEquals(TvRouteStatus.OK, fastest.status)
                assertTrue(fastest.alternates.isEmpty())

                val threeWaypoints = listOf(
                    GeoCoordinate(52.48500, 13.35010),
                    GeoCoordinate(52.49500, 13.35010),
                    GeoCoordinate(52.51450, 13.35010),
                )
                val multiWp = bridge.routing.routeV2(
                    actorHandle = actor,
                    waypoints = threeWaypoints,
                    options = NativeRouteOptionsV2(
                        costing = TvRouteCosting.MTB,
                        roadPreference = TvRouteRoadPreference.MIXED_TRAILS,
                        optimizationMode = TvRouteOptimizationMode.MORE_FOG,
                        maxAlternates = 2,
                    ),
                )
                assertEquals(TvRouteStatus.OK, multiWp.status)
                assertTrue(multiWp.alternates.isEmpty())
            } finally {
                bridge.routing.closeActor(actor)
            }
        } finally {
            tarFile.delete()
        }
    }

    private fun writeSyntheticActiveTilesTar(target: File) {
        // Synthetic active_tiles tar matching Berlin seam (L0=3198, L1=51313, L2=820133 & 821573)
        val tilePayload = ByteArray(4096) { idx -> (idx * 31 and 0xFF).toByte() }
        val tileSpecs = listOf(
            Triple("0/003/198.gph", (3198 shl 3) or 0, tilePayload),
            Triple("1/051/313.gph", (51313 shl 3) or 1, tilePayload),
            Triple("2/000/820/133.gph", (820133 shl 3) or 2, tilePayload),
            Triple("2/000/821/573.gph", (821573 shl 3) or 2, tilePayload),
        )
        val indexSize = tileSpecs.size * 16
        val indexPadded = ((indexSize + 511) / 512) * 512
        val indexBuf = ByteBuffer.allocate(indexSize).order(ByteOrder.LITTLE_ENDIAN)
        var cursor = 512L + indexPadded
        for ((_, packedId, data) in tileSpecs) {
            val dataOffset = cursor + 512L
            indexBuf.putLong(dataOffset)
            indexBuf.putInt(packedId)
            indexBuf.putInt(data.size)
            val paddedData = ((data.size + 511) / 512) * 512
            cursor = dataOffset + paddedData
        }

        val out = ByteArrayOutputStream()
        fun writeMember(name: String, data: ByteArray) {
            out.write(buildUstarHeader(name, data.size.toLong()))
            out.write(data)
            val rem = data.size % 512
            if (rem != 0) out.write(ByteArray(512 - rem))
        }
        writeMember("index.bin", indexBuf.array())
        for ((name, _, data) in tileSpecs) {
            writeMember(name, data)
        }
        out.write(ByteArray(1024))
        target.writeBytes(out.toByteArray())
    }

    private fun buildUstarHeader(name: String, size: Long): ByteArray {
        val hdr = ByteArray(512)
        name.toByteArray(Charsets.US_ASCII).copyInto(hdr, 0)
        "%07o\u0000".format(0x1a4).toByteArray(Charsets.US_ASCII).copyInto(hdr, 100)
        "%07o\u0000".format(0).toByteArray(Charsets.US_ASCII).copyInto(hdr, 108)
        "%07o\u0000".format(0).toByteArray(Charsets.US_ASCII).copyInto(hdr, 116)
        "%011o\u0000".format(size).toByteArray(Charsets.US_ASCII).copyInto(hdr, 124)
        "%011o\u0000".format(0L).toByteArray(Charsets.US_ASCII).copyInto(hdr, 136)
        for (i in 148 until 156) hdr[i] = ' '.code.toByte()
        hdr[156] = '0'.code.toByte()
        "ustar\u0000".toByteArray(Charsets.US_ASCII).copyInto(hdr, 257)
        hdr[263] = '0'.code.toByte()
        hdr[264] = '0'.code.toByte()
        var sum = 0
        for (b in hdr) sum += (b.toInt() and 0xFF)
        val chk = "%06o".format(sum).toByteArray(Charsets.US_ASCII)
        chk.copyInto(hdr, 148)
        hdr[154] = 0
        hdr[155] = ' '.code.toByte()
        return hdr
    }
}
