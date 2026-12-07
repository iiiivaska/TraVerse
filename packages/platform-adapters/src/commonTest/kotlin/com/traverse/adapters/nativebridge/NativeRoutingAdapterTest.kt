package com.traverse.adapters.nativebridge

import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NativeRoutingAdapterTest {
    private val clock = Clock { 1_730_000_000_000L }
    private val uuidGen = UuidV7Generator(clock)
    private val redactor = TraVerseRedactor()

    @Test
    fun opensActorVerifiesStackComputesRouteAndClosesOnce() = runTest {
        val bridge = FakeNativeRoutingBridge()
        val adapter = NativeRoutingAdapter(
            bridge = bridge,
            clock = clock,
            uuidGenerator = uuidGen,
            redactor = redactor,
        )

        assertTrue(adapter.open("/var/tmp/active_tiles_abc123.tar"))
        assertTrue(adapter.isOpen())

        val route = adapter.computeRoute(
            listOf(GeoCoordinate(52.5145, 13.3501), GeoCoordinate(52.5200, 13.3700)),
        )
        assertNotNull(route)
        assertEquals(4200.0, route.distanceMeters)
        assertEquals("_p~iF~ps|U_ulLnnqC", route.encodedPolyline)
        assertEquals(6, route.polylinePrecision)
        assertEquals(500.0, bridge.lastSearchCutoff)
        assertEquals(50.0, bridge.lastStepsFactor)

        adapter.close()
        adapter.close()
        assertFalse(adapter.isOpen())
        assertEquals(1, bridge.closeCount)
    }

    @Test
    fun handlesError171EnospcAndEpochMismatchWithoutThrowing() = runTest {
        val bridge = FakeNativeRoutingBridge()
        val adapter = NativeRoutingAdapter(
            bridge = bridge,
            clock = clock,
            uuidGenerator = uuidGen,
            redactor = redactor,
        )
        assertTrue(adapter.open("/var/tmp/active_tiles_abc123.tar"))
        val waypoints = listOf(GeoCoordinate(52.5145, 13.3501), GeoCoordinate(52.5200, 13.3700))

        bridge.nextResponse = NativeRouteResponse(status = TvRouteStatus.ERR_NO_SUITABLE_EDGES)
        assertIs<RoutingOutcome.NoSuitableEdges>(adapter.computeRouteDetailed(waypoints))
        assertNull(adapter.computeRoute(waypoints))

        bridge.nextResponse = NativeRouteResponse(status = TvRouteStatus.ERR_ENOSPC)
        assertIs<RoutingOutcome.OutOfSpace>(adapter.computeRouteDetailed(waypoints))

        bridge.nextResponse = NativeRouteResponse(status = TvRouteStatus.ERR_EPOCH_MISMATCH)
        assertIs<RoutingOutcome.EpochMismatch>(adapter.computeRouteDetailed(waypoints))
    }

    @Test
    fun rejectsActorWithInsufficientWorkerStackSize() = runTest {
        val bridge = FakeNativeRoutingBridge().apply {
            stackSizeBytes = 512L * 1024L
        }
        val adapter = NativeRoutingAdapter(
            bridge = bridge,
            clock = clock,
            uuidGenerator = uuidGen,
            redactor = redactor,
        )

        assertFalse(adapter.open("/var/tmp/active_tiles_abc123.tar"))
        assertFalse(adapter.isOpen())
        assertEquals(1, bridge.closeCount)
    }
}
