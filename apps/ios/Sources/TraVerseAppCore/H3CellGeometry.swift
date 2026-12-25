import Foundation
#if canImport(CH3Boundary)
import CH3Boundary
#endif

// INVARIANT: Uses pinned vendored Uber H3 v4 C library (CH3Boundary) for exact cellToBoundary geometry without synthetic re-quantization.
public enum H3CellGeometry {
    public static func isValidCell(_ cell: UInt64) -> Bool {
        #if canImport(CH3Boundary)
        return tv_h3_is_valid_cell(cell) != 0
        #else
        return false
        #endif
    }

    public static func latLngToCell(lat: Double, lon: Double, resolution: Int32 = 10) -> UInt64? {
        #if canImport(CH3Boundary)
        var outCell: UInt64 = 0
        guard tv_h3_lat_lng_to_cell(lat, lon, resolution, &outCell) == 0, outCell != 0 else {
            return nil
        }
        return outCell
        #else
        return nil
        #endif
    }

    public static func cellToLatLng(_ cell: UInt64) -> RedactedGeoPoint? {
        #if canImport(CH3Boundary)
        var lat = 0.0
        var lon = 0.0
        guard tv_h3_cell_to_lat_lng(cell, &lat, &lon) == 0 else {
            return nil
        }
        return RedactedGeoPoint(latDeg: lat, lonDeg: lon)
        #else
        return nil
        #endif
    }

    public static func cellToBoundary(_ cell: UInt64) -> [RedactedGeoPoint]? {
        #if canImport(CH3Boundary)
        var lats = [Double](repeating: 0.0, count: Int(TV_H3_MAX_BOUNDARY_VERTS))
        var lons = [Double](repeating: 0.0, count: Int(TV_H3_MAX_BOUNDARY_VERTS))
        var count: Int32 = 0
        let status = lats.withUnsafeMutableBufferPointer { latBuf in
            lons.withUnsafeMutableBufferPointer { lonBuf in
                tv_h3_cell_to_boundary(cell, latBuf.baseAddress, lonBuf.baseAddress, &count)
            }
        }
        guard status == 0, count >= 3, count <= TV_H3_MAX_BOUNDARY_VERTS else {
            return nil
        }
        var result: [RedactedGeoPoint] = []
        result.reserveCapacity(Int(count))
        for i in 0..<Int(count) {
            result.append(RedactedGeoPoint(latDeg: lats[i], lonDeg: lons[i]))
        }
        return result
        #else
        return nil
        #endif
    }

    public static func gridDiskK1(_ originCell: UInt64) -> [UInt64] {
        #if canImport(CH3Boundary)
        var cells = [UInt64](repeating: 0, count: 7)
        var count: Int32 = 0
        let status = cells.withUnsafeMutableBufferPointer { buf in
            tv_h3_grid_disk_k1(originCell, buf.baseAddress, &count)
        }
        guard status == 0, count > 0 else {
            return []
        }
        return Array(cells.prefix(min(Int(count), 7)))
        #else
        return []
        #endif
    }
}
