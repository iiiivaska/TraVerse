package com.traverse.storage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlin.test.assertFailsWith

class AtlasRouteInteropTest {
    private val a = AtlasRoutePoint(0.0, 0.0)
    private val b = AtlasRoutePoint(0.0, 0.01)
    private val via = AtlasRoutePoint(0.003, 0.005)
    private var current = true
    private var calls = 0
    private var h3Samples = 0
    private var demSamples = 0
    private var path: AtlasRoutePath? = null
    private var loop = false
    private var evidence = listOf(0, 0, 0, 0)
    private var alternate: AtlasRoutePath? = null
    private var afterCall: () -> Unit = {}

    private val source = object : AtlasRouteSource {
        override fun isCurrent() = current
        override fun route(points: List<AtlasRoutePoint>, flat: Boolean): AtlasRoutePath? {
            calls++
            assertTrue(flat)
            assertEquals(0.0, points.first().lat)
            assertEquals(if (loop) 0.0 else 0.01, points.last().lon)
            afterCall()
            return when (calls) { 1 -> path; 2 -> alternate; else -> null }
        }
        override fun cell(lat: Double, lon: Double): Long {
            h3Samples++
            return 0x8a11aa688007fffL
        }
        override fun center(raw: Long) = null
        override fun elevation(lat: Double, lon: Double): Double {
            demSamples++
            return 100 + lat * 10_000
        }
    }

    private fun generate(allowed: Boolean = true, dem: Boolean = true): AtlasRouteOutput {
        val points = if (loop) listOf(a, via, b, a) else listOf(a, via, b)
        val meters = if (loop) 2410.0 else 1300.0
        path = AtlasRoutePath(
            points,
            listOf(AtlasRouteTurn(1, 0, points.lastIndex), AtlasRouteTurn(4, points.lastIndex, points.lastIndex)),
            meters, evidence[0], evidence[1], evidence[2], evidence[3],
        )
        return AtlasRouteInterop().preview(
            source, 17, "local", "v2", "e1", AtlasRoutePoint(-1.0, -1.0), AtlasRoutePoint(1.0, 1.0),
            listOf("8a11aa688007fff"), emptyList(), dem, allowed, a, if (loop) null else b,
            meters, "MTB", "MIXED_TRAILS", 0.0, 100.0,
        )
    }

    @Test
    fun keepsNativePathAndManeuversButCannotCertifyAccess() {
        val option = generate().options.single()
        assertSame(path, option.path)
        assertEquals(2, option.path.turns.size)
        assertEquals(listOf("ACCESS"), option.gaps)
        assertNull(option.newCount)
        assertEquals(30.0, option.gain)
        assertTrue(h3Samples > 3 && demSamples > 3)
        assertTrue(option.profile.isNotEmpty())
        assertFalse(option.toString().contains("0.003"))
    }

    @Test
    fun noDemLoopStillReturnsIncompletePreviewWithoutHeight() {
        loop = true
        val option = generate(dem = false).options.single()
        assertTrue("ACCESS" in option.gaps && "DEM" in option.gaps)
        assertNull(option.gain)
        assertTrue(option.profile.isEmpty())
        assertEquals(0, demSamples)
        assertTrue(calls in 1..6)
    }

    @Test
    fun policyAndClosedSourceFailBeforeRouting() {
        assertEquals("PRIVACY", generate(allowed = false).failure)
        current = false
        assertTrue(generate().options.isEmpty())
        assertEquals(0, calls)
    }

    @Test
    fun revisionReplacementDuringNativeCallDropsEverything() {
        afterCall = { current = false }
        val result = generate()
        assertEquals("STALE", result.failure)
        assertTrue(result.options.isEmpty())
        assertEquals(1, calls)
        assertEquals(0, h3Samples)
    }

    @Test
    fun cancellationIsNotConvertedToAnEmptyRoute() {
        afterCall = { throw CancellationException() }
        assertFailsWith<CancellationException> { generate() }
        assertEquals(1, calls)
        assertEquals(0, demSamples)
    }

    @Test
    fun rejectsKnownProhibitionAndDoesNotTransferPermissionAcrossCoincidentWays() {
        evidence = listOf(1, 1, 4, 2)
        afterCall = {
            if (calls == 1) {
                val original = checkNotNull(path)
                alternate = AtlasRoutePath(original.points, original.turns, original.meters, 1, 0, 3, 2)
            }
        }
        val only = generate().options.single()
        assertSame(alternate, only.path)
        assertNull(only.newCount)
        assertEquals(listOf("ACCESS"), only.gaps)
    }

    @Test
    fun independentlyVerifiedCoincidentRouteSupersedesUnknownWithItsOwnProof() {
        afterCall = {
            if (calls == 1) {
                val original = checkNotNull(path)
                alternate = AtlasRoutePath(original.points, original.turns, original.meters, 1, 2, 9, 2)
            }
        }
        val only = generate().options.single()
        assertSame(alternate, only.path)
        assertEquals(0, only.newCount)
        assertTrue(only.gaps.isEmpty())
    }

    @Test
    fun malformedOldAndConditionalVerdictsStayUnverified() {
        for (binding in listOf(listOf(0, 2, 9, 1), listOf(2, 2, 9, 1), listOf(1, 2, 3, 5),
            listOf(1, 2, 9, 0), listOf(1, 0, 3, 3))) {
            calls = 0
            evidence = binding
            val only = generate().options.single()
            assertNull(only.newCount)
            assertTrue("ACCESS" in only.gaps)
        }
    }

    @Test
    fun aBannedTurnCannotReachPreview() {
        evidence = listOf(1, 1, 7, 2)
        assertEquals("ACCESS_DENIED", generate().failure)
        assertEquals(0, h3Samples)
    }
}
