package com.traverse.domain.model

import com.traverse.domain.ports.Clock
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UuidV7Test {
    @Test
    fun generateProducesValidRfc9562UuidV7WithRoundTripTimestamp() {
        val ts = 1_765_094_400_123L
        val id = UuidV7.generate(timestampMs = ts, random = Random(42))

        assertTrue(UuidV7.isValid(id.value), "Generated UUIDv7 must be valid: ${id.value}")
        assertEquals(36, id.value.length)
        assertEquals('7', id.value[14], "Version nibble must be 7")
        assertTrue(id.value[19] in setOf('8', '9', 'a', 'b'), "Variant nibble must be RFC 9562 (8/9/a/b)")
        assertEquals(ts, id.timestampMs())
        assertEquals(id, UuidV7.parse(id.value.uppercase()))
    }

    @Test
    fun generatorMaintainsStrictMonotonicOrderingUnderSameMillisecondBurstAndClockRollback() {
        var nowMs = 1_765_094_400_000L
        val generator = UuidV7Generator(clock = Clock { nowMs }, random = Random(7))

        val ids = mutableListOf<UuidV7>()
        repeat(50) {
            ids += generator.next()
        }
        // Roll clock backward by 10 seconds — monotonic ordering must still hold.
        nowMs -= 10_000L
        repeat(10) {
            ids += generator.next()
        }

        for (i in 1 until ids.size) {
            assertTrue(
                ids[i] > ids[i - 1],
                "UUIDv7 must remain strictly monotonic at index $i: ${ids[i - 1]} vs ${ids[i]}",
            )
            assertNotEquals(ids[i], ids[i - 1])
        }
    }

    @Test
    fun validationRejectsMalformedUuidAndNonV7Versions() {
        // Valid UUIDv4 (version = 4) must be rejected.
        val uuidV4 = "550e8400-e29b-41d4-a716-446655440000"
        assertFalse(UuidV7.isValid(uuidV4))
        assertNull(UuidV7.parseOrNull(uuidV4))
        assertFailsWith<IllegalArgumentException> { UuidV7(uuidV4) }

        // Wrong variant nibble ('c' instead of 8/9/a/b).
        val badVariant = "0193a8b0-1234-7000-c000-000000000001"
        assertFalse(UuidV7.isValid(badVariant))
        assertFailsWith<IllegalArgumentException> { UuidV7(badVariant) }

        // Too short / non-hex.
        assertFalse(UuidV7.isValid("not-a-uuid"))
        assertFailsWith<IllegalArgumentException> { UuidV7.generate(timestampMs = -1L) }
    }
}
