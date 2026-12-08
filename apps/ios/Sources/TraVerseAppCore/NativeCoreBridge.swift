import Foundation
#if canImport(Darwin)
import Darwin
#elseif canImport(Glibc)
import Glibc
#endif

public struct NativeCoreABISnapshot: Equatable, Sendable {
    public let recAbiVersion: UInt32
    public let recH3PinMajor: UInt32
    public let routeAbiVersion: UInt32
    public let fogAbiVersion: UInt32
    public let fogH3PinMajor: UInt32

    public static let expectedRecAbiVersion: UInt32 = 1
    public static let expectedRouteAbiVersion: UInt32 = 1
    public static let expectedFogAbiVersion: UInt32 = 1
    public static let expectedH3PinMajor: UInt32 = 4

    public init(
        recAbiVersion: UInt32,
        recH3PinMajor: UInt32,
        routeAbiVersion: UInt32,
        fogAbiVersion: UInt32,
        fogH3PinMajor: UInt32
    ) {
        self.recAbiVersion = recAbiVersion
        self.recH3PinMajor = recH3PinMajor
        self.routeAbiVersion = routeAbiVersion
        self.fogAbiVersion = fogAbiVersion
        self.fogH3PinMajor = fogH3PinMajor
    }

    public var isCompatible: Bool {
        recAbiVersion == Self.expectedRecAbiVersion &&
            routeAbiVersion == Self.expectedRouteAbiVersion &&
            fogAbiVersion == Self.expectedFogAbiVersion &&
            recH3PinMajor == Self.expectedH3PinMajor &&
            fogH3PinMajor == Self.expectedH3PinMajor
    }
}

public struct NativeTrackPoint: Sendable, CustomStringConvertible {
    public var description: String { "NativeTrackPoint(<redacted>)" }
    public var timestampMs: Int64
    public var lat, lon: Double
    public var altitude, accuracy, speed: Float
    public var segment, flags: UInt32

    public init(timestampMs: Int64, lat: Double, lon: Double, altitude: Float = .nan,
                accuracy: Float = 0, speed: Float = .nan, segment: UInt32 = 0, flags: UInt32 = 0) {
        self.timestampMs = timestampMs
        self.lat = lat
        self.lon = lon
        self.altitude = altitude
        self.accuracy = accuracy
        self.speed = speed
        self.segment = segment
        self.flags = flags
    }

    fileprivate func appendWords(to words: inout [Int64]) {
        words.append(contentsOf: [timestampMs, Int64(bitPattern: lat.bitPattern), Int64(bitPattern: lon.bitPattern),
            Int64(altitude.bitPattern), Int64(accuracy.bitPattern), Int64(speed.bitPattern), Int64(segment), Int64(flags)])
    }
}

public enum NativeImportFormat: Int32, Sendable {
    case fit = 1, gpx, tcx
}

public struct NativeParsedTrack: Sendable {
    public let format: NativeImportFormat
    public let points: [NativeTrackPoint]
}

public enum NativeCoreBridgeError: Error, Equatable, Sendable {
    case libraryOpenFailed(String)
    case missingSymbol(String)
    case incompatibleABI(NativeCoreABISnapshot)
    case nativeStatus(Int32)
    case unavailable
    case bridgeClosed
}

public protocol NativeCoreBridging: Sendable {
    func abiSnapshot() throws -> NativeCoreABISnapshot
    func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64
    func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double)
    func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64
    func trackToCells(_ points: [NativeTrackPoint], resolution: Int32) throws -> [UInt64]
    func parseImportTrack(fd: Int32, format: NativeImportFormat) throws -> NativeParsedTrack
    func streamImportZip(fd: Int32) throws -> [NativeParsedTrack]
    func close()
}

public extension NativeCoreBridging {
    func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 { throw NativeCoreBridgeError.unavailable }
    func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double) { throw NativeCoreBridgeError.unavailable }
    func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64 { throw NativeCoreBridgeError.unavailable }
    func trackToCells(_ points: [NativeTrackPoint], resolution: Int32) throws -> [UInt64] { throw NativeCoreBridgeError.unavailable }
    func parseImportTrack(fd: Int32, format: NativeImportFormat) throws -> NativeParsedTrack { throw NativeCoreBridgeError.unavailable }
    func streamImportZip(fd: Int32) throws -> [NativeParsedTrack] { throw NativeCoreBridgeError.unavailable }
}

public final class DlopenNativeCoreBridge: NativeCoreBridging, @unchecked Sendable {
    private typealias Uint32Fn = @convention(c) () -> UInt32

    private let lock = NSLock()
    private var handle: UnsafeMutableRawPointer?

    public init(libraryPath: String) throws {
        guard !libraryPath.isEmpty else {
            throw NativeCoreBridgeError.libraryOpenFailed("Empty library path")
        }
        guard let opened = dlopen(libraryPath, RTLD_NOW | RTLD_LOCAL) else {
            let reason = dlerror().map { String(cString: $0) } ?? "unknown dlopen error"
            throw NativeCoreBridgeError.libraryOpenFailed(reason)
        }
        self.handle = opened
        do {
            let snap = try abiSnapshot()
            if !snap.isCompatible {
                close()
                throw NativeCoreBridgeError.incompatibleABI(snap)
            }
        } catch {
            close()
            throw error
        }
    }

    deinit {
        close()
    }

    public func abiSnapshot() throws -> NativeCoreABISnapshot {
        lock.lock()
        defer { lock.unlock() }
        guard let lib = handle else {
            throw NativeCoreBridgeError.bridgeClosed
        }
        let recAbi = try resolveUint32(lib, symbol: "tv_rec_abi_version")
        let recH3 = try resolveUint32(lib, symbol: "tv_rec_h3_pin_major")
        let routeAbi = try resolveUint32(lib, symbol: "tv_route_abi_version")
        let fogAbi = try resolveUint32(lib, symbol: "tv_fog_abi_version")
        let fogH3 = try resolveUint32(lib, symbol: "tv_fog_h3_pin_major")
        return NativeCoreABISnapshot(
            recAbiVersion: recAbi,
            recH3PinMajor: recH3,
            routeAbiVersion: routeAbi,
            fogAbiVersion: fogAbi,
            fogH3PinMajor: fogH3
        )
    }

    private func withLibrary<T>(_ body: (UnsafeMutableRawPointer) throws -> T) throws -> T {
        lock.lock()
        defer { lock.unlock() }
        guard let handle else { throw NativeCoreBridgeError.bridgeClosed }
        return try body(handle)
    }

    private func symbol<T>(_ library: UnsafeMutableRawPointer, _ name: String, as type: T.Type) throws -> T {
        guard let address = dlsym(library, name) else { throw NativeCoreBridgeError.missingSymbol(name) }
        return unsafeBitCast(address, to: T.self)
    }

    private func check(_ status: Int32) throws {
        if status != 0 { throw NativeCoreBridgeError.nativeStatus(status) }
    }

    public func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 {
        typealias Fn = @convention(c) (Double, Double, Int32, UnsafeMutablePointer<UInt64>) -> Int32
        return try withLibrary { lib in
            var cell: UInt64 = 0
            let convert = try symbol(lib, "tv_rec_lat_lng_to_cell", as: Fn.self)
            try check(convert(lat, lon, resolution, &cell))
            return cell
        }
    }

    public func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double) {
        typealias Fn = @convention(c) (UInt64, UnsafeMutablePointer<Double>, UnsafeMutablePointer<Double>) -> Int32
        return try withLibrary { lib in
            var lat = 0.0, lon = 0.0
            let center = try symbol(lib, "tv_rec_cell_to_lat_lng", as: Fn.self)
            try check(center(cell, &lat, &lon))
            return (lat, lon)
        }
    }

    public func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64 {
        typealias Fn = @convention(c) (UInt64, Int32, UnsafeMutablePointer<UInt64>) -> Int32
        return try withLibrary { lib in
            var parent: UInt64 = 0
            let convert = try symbol(lib, "tv_rec_cell_to_parent", as: Fn.self)
            try check(convert(cell, resolution, &parent))
            return parent
        }
    }

    public func trackToCells(_ points: [NativeTrackPoint], resolution: Int32) throws -> [UInt64] {
        typealias Fn = @convention(c) (UnsafePointer<Int64>?, Int, Int32, Int32,
            UnsafeMutablePointer<UnsafeMutablePointer<UInt64>?>, UnsafeMutablePointer<Int>) -> Int32
        typealias Free = @convention(c) (UnsafeMutablePointer<UInt64>?) -> Void
        guard points.count <= 250_000 else { throw NativeCoreBridgeError.nativeStatus(1) }
        var words = [Int64]()
        words.reserveCapacity(points.count * 8)
        for point in points { point.appendWords(to: &words) }
        return try withLibrary { lib in
            let convert = try symbol(lib, "tv_rec_track_words_to_cells", as: Fn.self)
            let free = try symbol(lib, "tv_rec_cellset_free", as: Free.self)
            var cells: UnsafeMutablePointer<UInt64>?
            var count = 0
            try check(convert(words, words.count, resolution, 0, &cells, &count))
            defer { free(cells) }
            return Array(UnsafeBufferPointer(start: cells, count: count))
        }
    }

    private func importTracks(fd: Int32, format: Int32) throws -> [NativeParsedTrack] {
        typealias Callback = @convention(c) (Int32, UnsafePointer<Int64>?, Int, UnsafeMutableRawPointer?) -> Int32
        typealias Fn = @convention(c) (Int32, Int32, Callback, UnsafeMutableRawPointer?) -> Int32
        return try withLibrary { lib in
            let read = try symbol(lib, "tv_rec_import_track_words_fd", as: Fn.self)
            var tracks = [NativeParsedTrack]()
            let status = withUnsafeMutablePointer(to: &tracks) { result in
                read(fd, format, { code, words, count, context in
                    guard let context, let format = NativeImportFormat(rawValue: code),
                          count >= 0, count % 8 == 0, count == 0 || words != nil else { return 4 }
                    let data = UnsafeBufferPointer(start: words, count: count)
                    let points = stride(from: 0, to: count, by: 8).map { i in
                        NativeTrackPoint(timestampMs: data[i], lat: Double(bitPattern: UInt64(bitPattern: data[i+1])),
                            lon: Double(bitPattern: UInt64(bitPattern: data[i+2])),
                            altitude: Float(bitPattern: UInt32(truncatingIfNeeded: data[i+3])),
                            accuracy: Float(bitPattern: UInt32(truncatingIfNeeded: data[i+4])),
                            speed: Float(bitPattern: UInt32(truncatingIfNeeded: data[i+5])),
                            segment: UInt32(truncatingIfNeeded: data[i+6]), flags: UInt32(truncatingIfNeeded: data[i+7]))
                    }
                    context.assumingMemoryBound(to: [NativeParsedTrack].self).pointee.append(
                        NativeParsedTrack(format: format, points: points))
                    return 0
                }, result)
            }
            try check(status)
            return tracks
        }
    }

    public func parseImportTrack(fd: Int32, format: NativeImportFormat) throws -> NativeParsedTrack {
        let tracks = try importTracks(fd: fd, format: format.rawValue)
        guard tracks.count == 1 else { throw NativeCoreBridgeError.nativeStatus(4) }
        return tracks[0]
    }

    public func streamImportZip(fd: Int32) throws -> [NativeParsedTrack] {
        try importTracks(fd: fd, format: 0)
    }

    public func close() {
        lock.lock()
        let current = handle
        handle = nil
        lock.unlock()
        if let current {
            dlclose(current)
        }
    }

    private func resolveUint32(_ lib: UnsafeMutableRawPointer, symbol: String) throws -> UInt32 {
        guard let rawSym = dlsym(lib, symbol) else {
            throw NativeCoreBridgeError.missingSymbol(symbol)
        }
        let fn = unsafeBitCast(rawSym, to: Uint32Fn.self)
        return fn()
    }
}
