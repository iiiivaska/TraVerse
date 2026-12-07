package com.traverse.domain.model

import com.traverse.domain.ports.Clock
import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline
import kotlin.random.Random

/**
 * RFC 9562 time-ordered UUIDv7 for zero-collision offline entity identifiers (ADR-003 §2.2).
 *
 * Layout (128 bits, canonical lowercase 8-4-4-4-12 hyphenated hex):
 * - bits 0..47: 48-bit big-endian Unix timestamp in milliseconds
 * - bits 48..51: version = 0b0111 (7)
 * - bits 52..63: 12-bit monotonic sequence / rand_a
 * - bits 64..65: variant = 0b10 (RFC 9562)
 * - bits 66..127: 62-bit rand_b
 */
@JvmInline
@Serializable
value class UuidV7(val value: String) : Comparable<UuidV7> {
    init {
        require(isValid(value)) { "Invalid RFC 9562 UUIDv7 string: '$value'" }
    }

    /** Extracts the 48-bit Unix epoch millisecond timestamp encoded in this UUIDv7. */
    fun timestampMs(): Long {
        val hex12 = value.substring(0, 8) + value.substring(9, 13)
        return hex12.toLong(16)
    }

    override fun compareTo(other: UuidV7): Int = value.compareTo(other.value)

    override fun toString(): String = value

    companion object {
        private const val HEX_CHARS = "0123456789abcdef"
        private const val MAX_TIMESTAMP_MS = (1L shl 48) - 1L
        private const val MAX_RAND_A = 0xFFF

        fun parse(raw: String): UuidV7 = UuidV7(raw.trim().lowercase())

        fun parseOrNull(raw: String): UuidV7? {
            val normalized = raw.trim().lowercase()
            return if (isValid(normalized)) UuidV7(normalized) else null
        }

        fun isValid(raw: String): Boolean {
            if (raw.length != 36) return false
            if (raw[8] != '-' || raw[13] != '-' || raw[18] != '-' || raw[23] != '-') return false
            for (i in raw.indices) {
                if (i == 8 || i == 13 || i == 18 || i == 23) continue
                val c = raw[i]
                val isLowerHex = (c in '0'..'9') || (c in 'a'..'f')
                if (!isLowerHex) return false
            }
            if (raw[14] != '7') return false
            val variant = raw[19]
            return variant == '8' || variant == '9' || variant == 'a' || variant == 'b'
        }

        fun generate(
            timestampMs: Long,
            random: Random = Random.Default,
            sequence12Bit: Int? = null,
        ): UuidV7 {
            require(timestampMs in 0L..MAX_TIMESTAMP_MS) {
                "UUIDv7 timestamp must be in 0..$MAX_TIMESTAMP_MS, got $timestampMs"
            }
            val randA = if (sequence12Bit != null) {
                require(sequence12Bit in 0..MAX_RAND_A) {
                    "sequence12Bit must be in 0..$MAX_RAND_A, got $sequence12Bit"
                }
                sequence12Bit
            } else {
                random.nextInt(MAX_RAND_A + 1)
            }

            val bytes = ByteArray(16)
            // 48-bit big-endian unix_ts_ms
            bytes[0] = ((timestampMs ushr 40) and 0xFF).toByte()
            bytes[1] = ((timestampMs ushr 32) and 0xFF).toByte()
            bytes[2] = ((timestampMs ushr 24) and 0xFF).toByte()
            bytes[3] = ((timestampMs ushr 16) and 0xFF).toByte()
            bytes[4] = ((timestampMs ushr 8) and 0xFF).toByte()
            bytes[5] = (timestampMs and 0xFF).toByte()

            // 4-bit version (0x7) + 12-bit rand_a
            bytes[6] = (0x70 or ((randA ushr 8) and 0x0F)).toByte()
            bytes[7] = (randA and 0xFF).toByte()

            // 64 random bits for bytes 8..15, then stamp RFC 9562 variant (0b10xx)
            val tail = random.nextBytes(8)
            tail.copyInto(bytes, destinationOffset = 8)
            bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()

            return UuidV7(formatCanonical(bytes))
        }

        private fun formatCanonical(bytes: ByteArray): String {
            val out = CharArray(36)
            var outIdx = 0
            for (i in 0 until 16) {
                if (i == 4 || i == 6 || i == 8 || i == 10) {
                    out[outIdx++] = '-'
                }
                val b = bytes[i].toInt() and 0xFF
                out[outIdx++] = HEX_CHARS[b ushr 4]
                out[outIdx++] = HEX_CHARS[b and 0x0F]
            }
            return out.concatToString()
        }
    }
}

/**
 * Stateful monotonic UUIDv7 generator using an injectable [Clock] and [Random].
 * Guarantees strictly increasing lexicographical ordering even under burst generation
 * within the same millisecond or backward wall-clock drift.
 */
class UuidV7Generator(
    private val clock: Clock,
    private val random: Random = Random.Default,
) {
    private var lastTimestampMs: Long = -1L
    private var lastSequence: Int = 0

    fun next(): UuidV7 {
        val now = clock.nowEpochMs().coerceAtLeast(0L)
        if (now > lastTimestampMs) {
            lastTimestampMs = now
            // Seed sequence in lower 11 bits so burst increments have headroom before rollover.
            lastSequence = random.nextInt(0x0800)
        } else {
            lastSequence += 1
            if (lastSequence > 0x0FFF) {
                lastTimestampMs += 1L
                lastSequence = 0
            }
        }
        return UuidV7.generate(
            timestampMs = lastTimestampMs,
            random = random,
            sequence12Bit = lastSequence,
        )
    }
}
