package com.traverse.adapters.nativebridge

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.TrackSegment

class NativeH3Resolver(private val bridge: NativeRecordingBridge) {
    fun cell(coordinate: GeoCoordinate, resolution: Int): HexId =
        HexId(bridge.latLngToCell(coordinate.latDeg, coordinate.lonDeg, resolution))

    fun center(cell: HexId): GeoCoordinate? = try {
        bridge.cellToLatLng(cell.raw)
    } catch (_: IllegalArgumentException) {
        null
    }

    fun parent(cell: HexId, resolution: Int): HexId = HexId(bridge.cellToParent(cell.raw, resolution))

    fun trackCells(segments: List<TrackSegment>): Set<HexId> {
        val points = segments.flatMapIndexed { index, segment -> segment.points.map { it.toNativeGpsFix(index) } }
        return bridge.trackToCells(points, 10).mapTo(linkedSetOf(), ::HexId)
    }
}
