package com.traverse.adapters.nativebridge

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class NativeFogPrepAdapterTest {
    @Test
    fun enforcesMonotonicGenerationAndAlwaysReleasesBufferEvenOnConsumerException() = runTest {
        val bridge = FakeNativeFogPrepBridge()
        val adapter = NativeFogPrepAdapter(bridge = bridge)
        assertTrue(adapter.open())

        assertEquals(
            TvFogStatus.OK,
            adapter.setExploredCells(
                listOf(NativeFogCellInput(0x8a1f1d48a25ffffL, 0x871f1d48affffffL, 52.5145, 13.3501, 65f)),
            ),
        )

        val vp1 = NativeFogViewport(52.50, 52.53, 13.33, 13.38, zoom = 12.0, pitchDeg = 45f, padRatio = 0.15f, generationId = 10L)
        assertEquals(TvFogStatus.OK, adapter.submitViewport(vp1))

        val staleVp = vp1.copy(generationId = 10L)
        assertEquals(TvFogStatus.ERR_STALE_GENERATION, adapter.submitViewport(staleVp))
        assertEquals(TvFogStatus.ERR_STALE_GENERATION, adapter.submitViewport(vp1.copy(generationId = 5L)))

        val outcome = adapter.withLatestFrame { frame ->
            assertEquals(10L, frame.generationId)
            assertEquals(TvFogLodMode.DETAIL, frame.lodMode)
            frame.culledCellCount
        }
        assertIs<FogFrameOutcome.Ready<Int>>(outcome)
        assertEquals(1, outcome.value)
        assertEquals(bridge.acquiredSlots, bridge.releasedSlots)

        val vp2 = vp1.copy(generationId = 11L, pitchDeg = 90f)
        assertFailsWith<IllegalStateException> {
            adapter.withSyncFrame(vp2) {
                throw IllegalStateException("Simulated GPU upload abort")
            }
        }
        assertEquals(bridge.acquiredSlots, bridge.releasedSlots)
        assertEquals(60f, bridge.lastSubmittedViewport?.pitchDeg)

        adapter.close()
        adapter.close()
        assertEquals(1, bridge.destroyCount)
    }

    @Test
    fun rejectsNonFiniteViewportAndCellInputsBeforeNativeCall() = runTest {
        val bridge = FakeNativeFogPrepBridge()
        val adapter = NativeFogPrepAdapter(bridge = bridge)
        assertTrue(adapter.open())

        val badViewport = NativeFogViewport(Double.NaN, 52.53, 13.33, 13.38, 12.0, 0f, 0.15f, 1L)
        assertEquals(TvFogStatus.ERR_INVALID_ARG, adapter.submitViewport(badViewport))

        val badCell = NativeFogCellInput(0x8a1f1d48a25ffffL, 0x871f1d48affffffL, 52.5145, Double.POSITIVE_INFINITY, 65f)
        assertEquals(TvFogStatus.ERR_INVALID_ARG, adapter.setExploredCells(listOf(badCell)))
    }
}
