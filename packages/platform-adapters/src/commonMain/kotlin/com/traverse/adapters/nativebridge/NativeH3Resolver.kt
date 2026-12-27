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

    fun gridDiskK1(cell: HexId): List<HexId> = bridge.gridDiskK1(cell.raw).map(::HexId)

    fun batchResolveFogInputs(cellIds: LongArray): NativeBatchFogCellsResolved =
        bridge.cellsToFogInputsBatch(cellIds)

    fun trackCells(
        segments: List<TrackSegment>,
        elevationProvider: DemElevationProvider? = null,
    ): Set<HexId> = bridge.trackToCells(fixes(segments), 10, elevationProvider).mapTo(linkedSetOf(), ::HexId)

    fun confirmedDescentCells(segments: List<TrackSegment>): Set<HexId> {
        require(segments.all { it.suspectedMotorized })
        return bridge.confirmedDescentToCells(fixes(segments), 10).mapTo(linkedSetOf(), ::HexId)
    }

    private fun fixes(segments: List<TrackSegment>) =
        segments.flatMapIndexed { index, segment -> segment.points.map { it.toNativeGpsFix(index) } }
}
