package com.traverse.storage

import com.traverse.domain.model.HexId

internal object OpeningDeltaBlobCodec {
    fun encode(hexes: Set<HexId>): ByteArray {
        if (hexes.isEmpty()) return ByteArray(0)
        val sorted = hexes.map { it.raw }.sorted()
        val bytes = ByteArray(sorted.size * 8)
        for (index in sorted.indices) {
            val value = sorted[index]
            val offset = index * 8
            bytes[offset] = (value and 0xFFL).toByte()
            bytes[offset + 1] = ((value ushr 8) and 0xFFL).toByte()
            bytes[offset + 2] = ((value ushr 16) and 0xFFL).toByte()
            bytes[offset + 3] = ((value ushr 24) and 0xFFL).toByte()
            bytes[offset + 4] = ((value ushr 32) and 0xFFL).toByte()
            bytes[offset + 5] = ((value ushr 40) and 0xFFL).toByte()
            bytes[offset + 6] = ((value ushr 48) and 0xFFL).toByte()
            bytes[offset + 7] = ((value ushr 56) and 0xFFL).toByte()
        }
        return bytes
    }

    fun decodeOrNull(blob: ByteArray, expectedCount: Long): Set<HexId>? {
        if (expectedCount < 0L || expectedCount > Int.MAX_VALUE / 8) return null
        val count = expectedCount.toInt()
        if (blob.size != count * 8) return null
        if (count == 0) return emptySet()
        val result = LinkedHashSet<HexId>(count)
        var previous = 0L
        for (index in 0 until count) {
            val offset = index * 8
            val value = (blob[offset].toLong() and 0xFFL) or
                ((blob[offset + 1].toLong() and 0xFFL) shl 8) or
                ((blob[offset + 2].toLong() and 0xFFL) shl 16) or
                ((blob[offset + 3].toLong() and 0xFFL) shl 24) or
                ((blob[offset + 4].toLong() and 0xFFL) shl 32) or
                ((blob[offset + 5].toLong() and 0xFFL) shl 40) or
                ((blob[offset + 6].toLong() and 0xFFL) shl 48) or
                ((blob[offset + 7].toLong() and 0xFFL) shl 56)
            if (index > 0 && value <= previous) return null
            previous = value
            result.add(HexId(value))
        }
        return result
    }
}
