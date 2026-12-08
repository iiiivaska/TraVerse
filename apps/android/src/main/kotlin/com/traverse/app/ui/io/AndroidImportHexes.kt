package com.traverse.app.ui.io

import com.traverse.adapters.nativebridge.NativeGpsFix
import com.traverse.adapters.nativebridge.NativeRecordingBridge
import com.traverse.domain.model.HexId

internal object AndroidImportHexes {
    private const val FIX_WORDS = 8
    private const val EDGE_WORDS = 4
    private const val SUSPECTED_MOTORIZED = 1

    fun withoutDem(points: List<NativeGpsFix>, bridge: NativeRecordingBridge): Set<HexId> {
        require(points.size in 1..250_000)
        val cells = bridge.trackToCells(points, 10).mapTo(linkedSetOf(), ::HexId)
        val words = LongArray(points.size * FIX_WORDS)
        points.forEachIndexed { index, fix ->
            val offset = index * FIX_WORDS
            words[offset] = fix.timestampMs
            words[offset + 1] = fix.latDeg.toRawBits()
            words[offset + 2] = fix.lonDeg.toRawBits()
            words[offset + 3] = fix.altitudeM.toRawBits().toLong()
            words[offset + 4] = fix.horizontalAccuracyM.toRawBits().toLong()
            words[offset + 5] = fix.speedMps.toRawBits().toLong()
            words[offset + 6] = fix.segmentIndex.toLong()
            words[offset + 7] = fix.flags.toLong()
        }
        val edges = quarantinedEdgesNative(words)
        val batch = ArrayList<NativeGpsFix>()
        fun indexBatch() {
            if (batch.isEmpty()) return
            bridge.trackToCells(batch, 10).mapTo(cells, ::HexId)
            batch.clear()
        }
        for (i in edges.indices step EDGE_WORDS) {
            val classification = edges[i + 2].toInt()
            val maxSpeedKmh = Double.fromBits(edges[i + 3])
            if (classification != SUSPECTED_MOTORIZED || maxSpeedKmh > 75.0) continue
            // Without DEM the sustained-speed rule cannot establish grade. Keep each eligible edge independent.
            val segment = batch.size / 2
            batch += points[edges[i].toInt()].copy(segmentIndex = segment)
            batch += points[edges[i + 1].toInt()].copy(segmentIndex = segment)
            if (batch.size == 4096) indexBatch()
        }
        indexBatch()
        return cells
    }

    private external fun quarantinedEdgesNative(words: LongArray): LongArray
}
