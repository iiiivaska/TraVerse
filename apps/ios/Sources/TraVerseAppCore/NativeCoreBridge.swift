import Foundation
#if canImport(RecABI)
import RecABI
#endif
#if canImport(UIKit)
import UIKit
#endif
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

public struct NativeCircle: Sendable {
    public let lat: Double
    public let lon: Double
    public let radiusMeters: Double

    public init(lat: Double, lon: Double, radiusMeters: Double) {
        self.lat = lat
        self.lon = lon
        self.radiusMeters = radiusMeters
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

public typealias NativeElevationProvider = @Sendable (_ latitude: Double, _ longitude: Double) -> Double?

public enum NativeIntegrityFlag: String, Equatable, Sendable {
    case clean = "CLEAN"
    case trimmedMotorized = "TRIMMED_MOTORIZED"
    case userOverriddenDescent = "USER_OVERRIDDEN_DESCENT"
}

public enum NativeSegmentClass: Int32, Equatable, Sendable {
    case clean = 0
    case suspectedMotorized = 1
    case interpolatedGap = 2
    case breakTeleport = 3
    case driftFiltered = 4
    case unverifiedNoTimestamp = 5
}

public struct NativeClassifiedSegment: Equatable, Sendable {
    public let startIndex: Int
    public let endIndex: Int
    public let classification: NativeSegmentClass
    public let maxSpeedKmh: Double
    public let avgGradePct: Double
    public let distanceMeters: Double

    public init(
        startIndex: Int,
        endIndex: Int,
        classification: NativeSegmentClass,
        maxSpeedKmh: Double,
        avgGradePct: Double,
        distanceMeters: Double
    ) {
        self.startIndex = startIndex
        self.endIndex = endIndex
        self.classification = classification
        self.maxSpeedKmh = maxSpeedKmh
        self.avgGradePct = avgGradePct
        self.distanceMeters = distanceMeters
    }
}

public struct NativeTrackClassification: Equatable, Sendable {
    public let integrityFlag: NativeIntegrityFlag
    public let segments: [NativeClassifiedSegment]
    public let pointDiscarded: [Bool]
    public let suspectedMotorizedCount: Int
    public let teleportBreakCount: Int
    public let unverifiedNoTimestampCount: Int

    public init(
        integrityFlag: NativeIntegrityFlag,
        segments: [NativeClassifiedSegment],
        pointDiscarded: [Bool],
        suspectedMotorizedCount: Int,
        teleportBreakCount: Int,
        unverifiedNoTimestampCount: Int
    ) {
        self.integrityFlag = integrityFlag
        self.segments = segments
        self.pointDiscarded = pointDiscarded
        self.suspectedMotorizedCount = suspectedMotorizedCount
        self.teleportBreakCount = teleportBreakCount
        self.unverifiedNoTimestampCount = unverifiedNoTimestampCount
    }
}

public struct NativeWalRecoveryResult: Sendable {
    public let fixes: [NativeTrackPoint]
    public let formatVersion: UInt8
    public let droppedCorruptTail: Bool
    public let segmentCount: UInt32
    public let gapBreakCount: UInt32
    public let truncatedTailBytes: Int

    public init(
        fixes: [NativeTrackPoint],
        formatVersion: UInt8 = 1,
        droppedCorruptTail: Bool = false,
        segmentCount: UInt32 = 0,
        gapBreakCount: UInt32 = 0,
        truncatedTailBytes: Int = 0
    ) {
        self.fixes = fixes
        self.formatVersion = formatVersion
        self.droppedCorruptTail = droppedCorruptTail
        self.segmentCount = segmentCount
        self.gapBreakCount = gapBreakCount
        self.truncatedTailBytes = truncatedTailBytes
    }
}

public enum NativeBicycleRoutingProfile: Int32, Sendable, Equatable, Hashable {
    case defaultBicycle = 0
    case road = 1
    case gravel = 2
    case mtb = 3
    case city = 4

    #if canImport(RecABI)
    internal var cCosting: tv_route_costing_t {
        tv_route_costing_t(rawValue: UInt32(rawValue))
    }
    #endif
}

public enum NativeRoadPreference: Int32, Sendable, Equatable, Hashable {
    case bikePathsQuiet = 0
    case fastRoads = 1
    case mixedTrails = 2

    #if canImport(RecABI)
    internal var cRoadPref: tv_route_road_pref_t {
        tv_route_road_pref_t(rawValue: UInt32(rawValue))
    }
    #endif
}

public enum NativeRouteOptimization: Int32, Sendable, Equatable, Hashable {
    case fastest = 0
    case flattest = 1
    case moreFog = 2

    #if canImport(RecABI)
    internal var cOptMode: tv_route_opt_mode_t {
        tv_route_opt_mode_t(rawValue: UInt32(rawValue))
    }
    #endif
}

public enum NativeRouteLanguage: UInt32, Sendable, Equatable, Hashable {
    case ru = 0
    case en = 1
}

public enum NativeOdinManeuverType: Int32, Sendable, Equatable, Hashable {
    case none = 0
    case start = 1
    case startRight = 2
    case startLeft = 3
    case destination = 4
    case destinationRight = 5
    case destinationLeft = 6
    case becomes = 7
    case `continue` = 8
    case slightRight = 9
    case right = 10
    case sharpRight = 11
    case uTurnRight = 12
    case uTurnLeft = 13
    case sharpLeft = 14
    case left = 15
    case slightLeft = 16
    case rampStraight = 17
    case rampRight = 18
    case rampLeft = 19
    case exitRight = 20
    case exitLeft = 21
    case stayStraight = 22
    case stayRight = 23
    case stayLeft = 24
    case merge = 25
    case roundaboutEnter = 26
    case roundaboutExit = 27
    case ferryEnter = 28
    case ferryExit = 29
    case transit = 30
    case transitTransfer = 31
    case transitRemainOn = 32
    case transitConnectionStart = 33
    case transitConnectionTransfer = 34
    case transitConnectionDestination = 35
    case postTransitConnectionDestination = 36
    case mergeRight = 37
    case mergeLeft = 38
    case elevatorEnter = 39
    case stepsEnter = 40
    case escalatorEnter = 41
    case buildingEnter = 42
    case buildingExit = 43

    public var isDestination: Bool {
        self == .destination || self == .destinationRight || self == .destinationLeft
    }

    public var isStart: Bool {
        self == .start || self == .startRight || self == .startLeft
    }

    public var isRoundaboutEnter: Bool {
        self == .roundaboutEnter
    }

    public static func fromValhallaCode(_ code: UInt32) -> NativeOdinManeuverType {
        NativeOdinManeuverType(rawValue: Int32(code)) ?? .none
    }
}

public struct NativeOdinManeuver: Sendable, Equatable, CustomStringConvertible, CustomDebugStringConvertible {
    public let type: NativeOdinManeuverType
    public let beginShapeIndex: Int
    public let endShapeIndex: Int
    public let roundaboutExitCount: Int
    public let lengthMeters: Double
    public let timeSeconds: Double
    public let streetName: String?
    public let instruction: String?

    public init(
        type: NativeOdinManeuverType,
        beginShapeIndex: Int,
        endShapeIndex: Int,
        roundaboutExitCount: Int = 0,
        lengthMeters: Double = 0.0,
        timeSeconds: Double = 0.0,
        streetName: String? = nil,
        instruction: String? = nil
    ) {
        self.type = type
        self.beginShapeIndex = max(0, beginShapeIndex)
        self.endShapeIndex = max(max(0, beginShapeIndex), endShapeIndex)
        self.roundaboutExitCount = max(0, roundaboutExitCount)
        self.lengthMeters = lengthMeters.isFinite ? max(0.0, lengthMeters) : 0.0
        self.timeSeconds = timeSeconds.isFinite ? max(0.0, timeSeconds) : 0.0
        let cleanedStreet = streetName?.trimmingCharacters(in: .whitespacesAndNewlines)
        self.streetName = (cleanedStreet?.isEmpty == false) ? cleanedStreet : nil
        let cleanedInstruction = instruction?.trimmingCharacters(in: .whitespacesAndNewlines)
        self.instruction = (cleanedInstruction?.isEmpty == false) ? cleanedInstruction : nil
    }

    // INVARIANT: ADR-006 §5.2 — never leak street names or navigation instructions into logs/breadcrumbs.
    public var description: String { "NativeOdinManeuver(<redacted>)" }
    public var debugDescription: String { "NativeOdinManeuver(<redacted>)" }
}

public struct NativeRouteResult: Sendable, Equatable, CustomStringConvertible, CustomDebugStringConvertible {
    public let points: [RedactedGeoPoint]
    public let maneuvers: [NativeOdinManeuver]
    public let distanceMeters: Double
    public let durationSeconds: Double

    public init(
        points: [RedactedGeoPoint],
        maneuvers: [NativeOdinManeuver] = [],
        distanceMeters: Double = 0.0,
        durationSeconds: Double = 0.0
    ) {
        self.points = points
        self.maneuvers = maneuvers
        self.distanceMeters = distanceMeters.isFinite ? max(0.0, distanceMeters) : 0.0
        self.durationSeconds = durationSeconds.isFinite ? max(0.0, durationSeconds) : 0.0
    }

    public var description: String { "NativeRouteResult(points=\(points.count), maneuvers=\(maneuvers.count))" }
    public var debugDescription: String { description }
}

public struct NativeGazetteerBuildStats: Sendable, Equatable {
    public let tilesScanned: UInt32
    public let entriesWritten: UInt32
    public let elapsedMs: UInt32

    public init(tilesScanned: UInt32, entriesWritten: UInt32, elapsedMs: UInt32) {
        self.tilesScanned = tilesScanned
        self.entriesWritten = entriesWritten
        self.elapsedMs = elapsedMs
    }
}

public struct NativeRoutingPreferences: Sendable, Equatable, Hashable {
    public static let maxSupportedAlternates: Int = 2
    public static let `default` = NativeRoutingPreferences()

    public let profile: NativeBicycleRoutingProfile
    public let roadPreference: NativeRoadPreference
    public let optimization: NativeRouteOptimization
    public let maxAlternates: Int

    public init(
        profile: NativeBicycleRoutingProfile = .defaultBicycle,
        roadPreference: NativeRoadPreference = .bikePathsQuiet,
        optimization: NativeRouteOptimization = .fastest,
        maxAlternates: Int = 0
    ) {
        self.profile = profile
        self.roadPreference = roadPreference
        self.optimization = optimization
        self.maxAlternates = min(max(maxAlternates, 0), Self.maxSupportedAlternates)
    }
}

internal struct RoutingActorCacheKey: Equatable, Hashable, Sendable {
    let packDirectoryPath: String
    let routingTarPath: String
    let fileSize: UInt64
    let fileMtimeSeconds: Int64
    let fileMtimeNanoseconds: Int64
    let graphEpochId: String

    static func make(packDirectory: URL, graphEpochId: String) throws -> RoutingActorCacheKey {
        let stdPackDir = packDirectory.standardizedFileURL
        let routingTarURL = stdPackDir.appendingPathComponent("routing.tar").standardizedFileURL
        var st = stat()
        guard stat(routingTarURL.path, &st) == 0 else {
            throw NativeCoreBridgeError.nativeStatus(3)
        }
        #if canImport(Darwin)
        let mtimeSec = Int64(st.st_mtimespec.tv_sec)
        let mtimeNsec = Int64(st.st_mtimespec.tv_nsec)
        #else
        let mtimeSec = Int64(st.st_mtim.tv_sec)
        let mtimeNsec = Int64(st.st_mtim.tv_nsec)
        #endif
        return RoutingActorCacheKey(
            packDirectoryPath: stdPackDir.path,
            routingTarPath: routingTarURL.path,
            fileSize: UInt64(max(0, st.st_size)),
            fileMtimeSeconds: mtimeSec,
            fileMtimeNanoseconds: mtimeNsec,
            graphEpochId: graphEpochId
        )
    }
}

internal final class RoutingActorCache<Handle>: @unchecked Sendable {
    private let lock = NSLock()
    private var cachedKey: RoutingActorCacheKey?
    private var cachedHandle: Handle?
    private var cachedCloser: ((Handle) -> Void)?
    private var openCount = 0
    private var reuseCount = 0
    private var closeCount = 0

    deinit {
        invalidate()
    }

    var stats: (opens: Int, reuses: Int, closes: Int) {
        lock.lock()
        defer { lock.unlock() }
        return (openCount, reuseCount, closeCount)
    }

    func withActor<T>(
        key: RoutingActorCacheKey,
        open: () throws -> Handle,
        close: @escaping (Handle) -> Void,
        body: (Handle) throws -> T
    ) throws -> T {
        lock.lock()
        defer { lock.unlock() }
        if cachedKey == key, let existing = cachedHandle {
            reuseCount += 1
            return try body(existing)
        }
        closeLocked()
        let opened = try open()
        cachedKey = key
        cachedHandle = opened
        cachedCloser = close
        openCount += 1
        return try body(opened)
    }

    func invalidate() {
        lock.lock()
        defer { lock.unlock() }
        closeLocked()
    }

    private func closeLocked() {
        if let oldHandle = cachedHandle, let oldCloser = cachedCloser {
            cachedKey = nil
            cachedHandle = nil
            cachedCloser = nil
            oldCloser(oldHandle)
            closeCount += 1
        }
    }
}

public protocol NativeCoreBridging: Sendable {
    func abiSnapshot() throws -> NativeCoreABISnapshot
    func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64
    func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double)
    func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64
    func gridDiskK1(_ cell: UInt64) throws -> [UInt64]
    func decompressZstd(_ data: Data, maxOutputBytes: Int) throws -> Data
    func eligibleImportSegments(_ points: [NativeTrackPoint], elevationProvider: NativeElevationProvider?) throws -> [[NativeTrackPoint]]
    func classifyTrack(_ points: [NativeTrackPoint], elevationProvider: NativeElevationProvider?) throws -> NativeTrackClassification
    func trackToCells(_ points: [NativeTrackPoint], resolution: Int32) throws -> [UInt64]
    func trackToCells(_ points: [NativeTrackPoint], resolution: Int32, confirmedDescent: Bool, elevationProvider: NativeElevationProvider?) throws -> [UInt64]
    func parseImportTrack(fd: Int32, format: NativeImportFormat) throws -> NativeParsedTrack
    func streamImportZip(fd: Int32) throws -> [NativeParsedTrack]
    func clipCircles(_ points: [NativeTrackPoint], circles: [NativeCircle]) throws -> [NativeTrackPoint]
    func bicycleRoute(packDirectory: URL, waypoints: [RedactedGeoPoint]) throws -> [RedactedGeoPoint]
    func bicycleRoute(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        profile: NativeBicycleRoutingProfile
    ) throws -> [RedactedGeoPoint]
    func bicycleRouteCandidates(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        preferences: NativeRoutingPreferences
    ) throws -> [[RedactedGeoPoint]]
    func bicycleRouteWithManeuvers(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        preferences: NativeRoutingPreferences,
        language: NativeRouteLanguage
    ) throws -> NativeRouteResult
    func buildGazetteerFromPMTiles(pmtilesPath: String, outputBinPath: String) throws -> NativeGazetteerBuildStats
    func evictCachedRouteActor()
    func openWal(path: String) throws -> UInt64
    func appendWalFix(handle: UInt64, point: NativeTrackPoint) throws
    func recoverWal(path: String, gapBreakMs: UInt64) throws -> NativeWalRecoveryResult
    func closeWal(handle: UInt64) throws
    func close()
}

public extension NativeCoreBridging {
    func bicycleRoute(packDirectory: URL, waypoints: [RedactedGeoPoint]) throws -> [RedactedGeoPoint] { throw NativeCoreBridgeError.unavailable }
    func bicycleRoute(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        profile: NativeBicycleRoutingProfile
    ) throws -> [RedactedGeoPoint] {
        try bicycleRoute(packDirectory: packDirectory, waypoints: waypoints)
    }
    func bicycleRouteCandidates(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        preferences: NativeRoutingPreferences
    ) throws -> [[RedactedGeoPoint]] {
        [try bicycleRoute(packDirectory: packDirectory, waypoints: waypoints, profile: preferences.profile)]
    }
    func bicycleRouteWithManeuvers(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        preferences: NativeRoutingPreferences,
        language: NativeRouteLanguage
    ) throws -> NativeRouteResult {
        let candidates = try bicycleRouteCandidates(
            packDirectory: packDirectory,
            waypoints: waypoints,
            preferences: preferences
        )
        guard let primary = candidates.first else {
            throw NativeCoreBridgeError.unavailable
        }
        return NativeRouteResult(points: primary, maneuvers: [])
    }
    func buildGazetteerFromPMTiles(pmtilesPath: String, outputBinPath: String) throws -> NativeGazetteerBuildStats {
        throw NativeCoreBridgeError.unavailable
    }
    func evictCachedRouteActor() {}
    func openWal(path: String) throws -> UInt64 { throw NativeCoreBridgeError.unavailable }
    func appendWalFix(handle: UInt64, point: NativeTrackPoint) throws { throw NativeCoreBridgeError.unavailable }
    func recoverWal(path: String, gapBreakMs: UInt64) throws -> NativeWalRecoveryResult { throw NativeCoreBridgeError.unavailable }
    func closeWal(handle: UInt64) throws { throw NativeCoreBridgeError.unavailable }
    func clipCircles(_ points: [NativeTrackPoint], circles: [NativeCircle]) throws -> [NativeTrackPoint] { throw NativeCoreBridgeError.unavailable }
    func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 { throw NativeCoreBridgeError.unavailable }
    func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double) { throw NativeCoreBridgeError.unavailable }
    func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64 { throw NativeCoreBridgeError.unavailable }
    func gridDiskK1(_ cell: UInt64) throws -> [UInt64] { [cell] }
    func decompressZstd(_ data: Data, maxOutputBytes: Int) throws -> Data { throw NativeCoreBridgeError.unavailable }
    func eligibleImportSegments(_ points: [NativeTrackPoint], elevationProvider: NativeElevationProvider?) throws -> [[NativeTrackPoint]] { throw NativeCoreBridgeError.unavailable }
    func classifyTrack(_ points: [NativeTrackPoint], elevationProvider: NativeElevationProvider?) throws -> NativeTrackClassification {
        NativeTrackClassification(
            integrityFlag: .clean,
            segments: [],
            pointDiscarded: Array(repeating: false, count: points.count),
            suspectedMotorizedCount: 0,
            teleportBreakCount: 0,
            unverifiedNoTimestampCount: 0
        )
    }
    func trackToCells(_ points: [NativeTrackPoint], resolution: Int32) throws -> [UInt64] { throw NativeCoreBridgeError.unavailable }
    func trackToCells(_ points: [NativeTrackPoint], resolution: Int32, confirmedDescent: Bool, elevationProvider: NativeElevationProvider?) throws -> [UInt64] {
        try trackToCells(points, resolution: resolution)
    }
    func parseImportTrack(fd: Int32, format: NativeImportFormat) throws -> NativeParsedTrack { throw NativeCoreBridgeError.unavailable }
    func streamImportZip(fd: Int32) throws -> [NativeParsedTrack] { throw NativeCoreBridgeError.unavailable }
}

public final class DlopenNativeCoreBridge: NativeCoreBridging, @unchecked Sendable {
    private typealias Uint32Fn = @convention(c) () -> UInt32

    // INVARIANT: ADR-003 §2.3 — readers-writer lock lets concurrent 1Hz WAL fsync, Valhalla routing, and ZIP imports run without mutual exclusion while close() waits for in-flight calls.
    private let rwLock: UnsafeMutablePointer<pthread_rwlock_t>
    private var handle: UnsafeMutableRawPointer?
    // INVARIANT: Lock ordering is strictly rwLock -> routeActorCache.lock; close() invalidates cached actor before dlclose().
    private let routeActorCache = RoutingActorCache<OpaquePointer>()
    private var memoryWarningObserver: NSObjectProtocol?
    internal var allowRouteV2Symbol: Bool = true
    internal var allowRouteV3Symbol: Bool = true

    internal var routeActorCacheStats: (opens: Int, reuses: Int, closes: Int) {
        routeActorCache.stats
    }

    public func evictCachedRouteActor() {
        invalidateCachedRouteActor()
    }

    public func invalidateCachedRouteActor() {
        pthread_rwlock_rdlock(rwLock)
        defer { pthread_rwlock_unlock(rwLock) }
        guard handle != nil else { return }
        routeActorCache.invalidate()
    }

    public init(libraryPath: String) throws {
        guard !libraryPath.isEmpty else {
            throw NativeCoreBridgeError.libraryOpenFailed("Empty library path")
        }
        guard let opened = dlopen(libraryPath, RTLD_NOW | RTLD_LOCAL) else {
            let reason = dlerror().map { String(cString: $0) } ?? "unknown dlopen error"
            throw NativeCoreBridgeError.libraryOpenFailed(reason)
        }
        let lockPtr = UnsafeMutablePointer<pthread_rwlock_t>.allocate(capacity: 1)
        guard pthread_rwlock_init(lockPtr, nil) == 0 else {
            lockPtr.deallocate()
            dlclose(opened)
            throw NativeCoreBridgeError.unavailable
        }
        self.rwLock = lockPtr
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
        #if canImport(UIKit)
        // INVARIANT: Single-pack 16 MiB Valhalla pthread stack eviction on iOS memory pressure.
        self.memoryWarningObserver = NotificationCenter.default.addObserver(
            forName: UIApplication.didReceiveMemoryWarningNotification,
            object: nil,
            queue: nil
        ) { [weak self] _ in
            self?.invalidateCachedRouteActor()
        }
        #endif
    }

    deinit {
        if let memoryWarningObserver {
            NotificationCenter.default.removeObserver(memoryWarningObserver)
        }
        close()
        pthread_rwlock_destroy(rwLock)
        rwLock.deallocate()
    }

    public func abiSnapshot() throws -> NativeCoreABISnapshot {
        try withLibrary { lib in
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
    }

    private func withLibrary<T>(_ body: (UnsafeMutableRawPointer) throws -> T) throws -> T {
        pthread_rwlock_rdlock(rwLock)
        defer { pthread_rwlock_unlock(rwLock) }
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

    public func gridDiskK1(_ cell: UInt64) throws -> [UInt64] {
        typealias Fn = @convention(c) (UInt64, UnsafeMutablePointer<UInt64>, Int, UnsafeMutablePointer<Int>) -> Int32
        return try withLibrary { lib in
            var cells = [UInt64](repeating: 0, count: 7)
            var count = 0
            let disk = try symbol(lib, "tv_rec_grid_disk_k1", as: Fn.self)
            try cells.withUnsafeMutableBufferPointer { buf in
                try check(disk(cell, buf.baseAddress!, 7, &count))
            }
            return Array(cells.prefix(min(count, 7)))
        }
    }

    #if canImport(RecABI)
    public func decompressZstd(_ data: Data, maxOutputBytes: Int) throws -> Data {
        typealias Fn = @convention(c) (UnsafePointer<UInt8>?, Int, Int, UnsafeMutablePointer<tv_rec_buffer_t>) -> tv_rec_status_t
        typealias Free = @convention(c) (UnsafeMutablePointer<tv_rec_buffer_t>) -> Void
        guard data.count >= 4, maxOutputBytes > 0, maxOutputBytes <= 64 * 1024 * 1024 else {
            throw NativeCoreBridgeError.nativeStatus(1)
        }
        return try withLibrary { lib in
            let decompress = try symbol(lib, "tv_rec_zstd_decompress", as: Fn.self)
            let free = try symbol(lib, "tv_rec_buffer_free", as: Free.self)
            var out = tv_rec_buffer_t()
            defer { free(&out) }
            let status: tv_rec_status_t = data.withUnsafeBytes { raw in
                let ptr = raw.bindMemory(to: UInt8.self).baseAddress
                return decompress(ptr, data.count, maxOutputBytes, &out)
            }
            try check(Int32(status.rawValue))
            guard let ptr = out.data, out.len > 0 else { return Data() }
            return Data(bytes: ptr, count: out.len)
        }
    }
    #endif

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

    #if canImport(RecABI)
    private func preSampleElevations(
        _ points: [NativeTrackPoint],
        elevationProvider: NativeElevationProvider?
    ) -> [SIMD2<Double>: Double] {
        // INVARIANT: Region Pack DEM lookup may call back into this bridge for H3; sample before acquiring library lock.
        var elevations = [SIMD2<Double>: Double]()
        guard let elevationProvider else { return elevations }
        for point in points {
            let key = SIMD2(point.lat, point.lon)
            if elevations[key] == nil, let height = elevationProvider(point.lat, point.lon), height.isFinite {
                elevations[key] = height
            }
        }
        return elevations
    }

    public func trackToCells(
        _ points: [NativeTrackPoint],
        resolution: Int32,
        confirmedDescent: Bool,
        elevationProvider: NativeElevationProvider?
    ) throws -> [UInt64] {
        typealias Fn = @convention(c) (
            UnsafePointer<tv_rec_gps_fix_t>?, Int, Int32, Int32,
            tv_rec_elevation_fn?, UnsafeMutableRawPointer?,
            UnsafeMutablePointer<UnsafeMutablePointer<UInt64>?>, UnsafeMutablePointer<Int>
        ) -> tv_rec_status_t
        typealias Free = @convention(c) (UnsafeMutablePointer<UInt64>?) -> Void
        guard points.count <= 250_000 else { throw NativeCoreBridgeError.nativeStatus(1) }
        if points.isEmpty { return [] }
        var elevations = preSampleElevations(points, elevationProvider: elevationProvider)
        let hasDem = !elevations.isEmpty
        let lookup: tv_rec_elevation_fn = { lat, lon, context, out in
            guard let context, let out,
                  let height = context.assumingMemoryBound(to: [SIMD2<Double>: Double].self).pointee[SIMD2(lat, lon)]
            else { return 0 }
            out.pointee = height
            return 1
        }
        return try withLibrary { lib in
            let convert = try symbol(lib, "tv_rec_track_to_cells_with_elevation", as: Fn.self)
            let free = try symbol(lib, "tv_rec_cellset_free", as: Free.self)
            var cells: UnsafeMutablePointer<UInt64>?
            var count = 0
            let status = withUnsafeMutablePointer(to: &elevations) { context in
                convert(
                    points.map(\.gpsFix),
                    points.count,
                    resolution,
                    confirmedDescent ? 1 : 0,
                    hasDem ? lookup : nil,
                    hasDem ? context : nil,
                    &cells,
                    &count
                )
            }
            defer { free(cells) }
            try check(Int32(status.rawValue))
            return Array(UnsafeBufferPointer(start: cells, count: count))
        }
    }

    public func classifyTrack(
        _ points: [NativeTrackPoint],
        elevationProvider: NativeElevationProvider?
    ) throws -> NativeTrackClassification {
        typealias Classify = @convention(c) (
            UnsafePointer<tv_rec_gps_fix_t>?, Int, tv_rec_elevation_fn?,
            UnsafeMutableRawPointer?, UnsafeMutablePointer<tv_rec_anticheat_result_t>
        ) -> tv_rec_status_t
        typealias Free = @convention(c) (UnsafeMutablePointer<tv_rec_anticheat_result_t>) -> Void
        guard points.count <= 250_000 else { throw NativeCoreBridgeError.nativeStatus(1) }
        if points.isEmpty {
            return NativeTrackClassification(
                integrityFlag: .clean,
                segments: [],
                pointDiscarded: [],
                suspectedMotorizedCount: 0,
                teleportBreakCount: 0,
                unverifiedNoTimestampCount: 0
            )
        }
        var elevations = preSampleElevations(points, elevationProvider: elevationProvider)
        let hasDem = !elevations.isEmpty
        let lookup: tv_rec_elevation_fn = { lat, lon, context, out in
            guard let context, let out,
                  let height = context.assumingMemoryBound(to: [SIMD2<Double>: Double].self).pointee[SIMD2(lat, lon)]
            else { return 0 }
            out.pointee = height
            return 1
        }
        return try withLibrary { lib in
            let classify = try symbol(lib, "tv_rec_classify_segments", as: Classify.self)
            let free = try symbol(lib, "tv_rec_anticheat_result_free", as: Free.self)
            var output = tv_rec_anticheat_result_t()
            defer { free(&output) }
            let status = withUnsafeMutablePointer(to: &elevations) { context in
                classify(points.map(\.gpsFix), points.count, hasDem ? lookup : nil, hasDem ? context : nil, &output)
            }
            try check(Int32(status.rawValue))
            let discarded = UnsafeBufferPointer(start: output.point_discarded, count: output.point_count).map { $0 != 0 }
            var unverifiedNoTs = 0
            let segments: [NativeClassifiedSegment] = UnsafeBufferPointer(start: output.segments, count: output.segment_count).map { seg in
                let cls = NativeSegmentClass(rawValue: Int32(seg.classification.rawValue)) ?? .clean
                if cls == .unverifiedNoTimestamp { unverifiedNoTs += 1 }
                return NativeClassifiedSegment(
                    startIndex: seg.start_index,
                    endIndex: seg.end_index,
                    classification: cls,
                    maxSpeedKmh: seg.max_speed_kmh,
                    avgGradePct: seg.avg_grade_pct,
                    distanceMeters: seg.distance_m
                )
            }
            let flag: NativeIntegrityFlag = output.suspected_motorized_count > 0 ? .trimmedMotorized : .clean
            return NativeTrackClassification(
                integrityFlag: flag,
                segments: segments,
                pointDiscarded: discarded,
                suspectedMotorizedCount: Int(output.suspected_motorized_count),
                teleportBreakCount: Int(output.teleport_break_count),
                unverifiedNoTimestampCount: unverifiedNoTs
            )
        }
    }

    public func eligibleImportSegments(_ points: [NativeTrackPoint], elevationProvider: NativeElevationProvider?) throws -> [[NativeTrackPoint]] {
        let classification = try classifyTrack(points, elevationProvider: elevationProvider)
        var batches = [[NativeTrackPoint]]()
        var batch = [NativeTrackPoint]()
        var previousIndex: Int?
        for segment in classification.segments {
            guard segment.classification == .clean ||
                    segment.classification == .interpolatedGap ||
                    segment.classification == .unverifiedNoTimestamp else { continue }
            if previousIndex != segment.startIndex, !batch.isEmpty {
                batches.append(batch)
                batch = []
            }
            for i in segment.startIndex..<segment.endIndex where !classification.pointDiscarded[i] && i != previousIndex {
                batch.append(points[i])
                previousIndex = i
            }
        }
        if !batch.isEmpty { batches.append(batch) }
        return batches
    }

    public func bicycleRoute(packDirectory: URL, waypoints: [RedactedGeoPoint]) throws -> [RedactedGeoPoint] {
        try bicycleRoute(packDirectory: packDirectory, waypoints: waypoints, profile: .defaultBicycle)
    }

    public func bicycleRoute(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        profile: NativeBicycleRoutingProfile
    ) throws -> [RedactedGeoPoint] {
        let candidates = try bicycleRouteCandidates(
            packDirectory: packDirectory,
            waypoints: waypoints,
            preferences: NativeRoutingPreferences(profile: profile)
        )
        guard let primary = candidates.first else {
            throw NativeCoreBridgeError.unavailable
        }
        return primary
    }

    public func bicycleRouteCandidates(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        preferences: NativeRoutingPreferences
    ) throws -> [[RedactedGeoPoint]] {
        struct Metadata: Decodable { let graph_epoch_id: String }
        let metadata = try JSONDecoder().decode(
            Metadata.self,
            from: Data(contentsOf: packDirectory.appendingPathComponent("manifest.json"))
        )
        let cacheKey = try RoutingActorCacheKey.make(
            packDirectory: packDirectory,
            graphEpochId: metadata.graph_epoch_id
        )
        let destination = packDirectory.appendingPathComponent("routing")
        try FileManager.default.createDirectory(at: destination, withIntermediateDirectories: true)

        return try withLibrary { lib in
            typealias Assemble = @convention(c) (
                UnsafePointer<tv_route_pack_input_t>, Int, UnsafePointer<CChar>, UInt64, UInt64,
                UnsafeMutablePointer<tv_route_assembly_result_t>
            ) -> tv_route_status_t
            typealias Open = @convention(c) (UnsafePointer<CChar>, UnsafeMutablePointer<OpaquePointer?>) -> tv_route_status_t
            typealias Close = @convention(c) (OpaquePointer) -> Void
            typealias RouteV1 = @convention(c) (
                OpaquePointer, UnsafePointer<tv_route_request_t>, UnsafeMutablePointer<tv_route_response_t>
            ) -> tv_route_status_t
            typealias RouteV2 = @convention(c) (
                OpaquePointer, UnsafePointer<tv_route_coord_t>?, Int, UnsafePointer<tv_route_options_v2_t>?,
                UnsafeMutablePointer<tv_route_response_t>?, UnsafeMutablePointer<tv_route_response_t>?,
                UnsafeMutablePointer<UInt32>?
            ) -> tv_route_status_t
            typealias Free = @convention(c) (UnsafeMutablePointer<tv_route_response_t>) -> Void

            let assemble = try symbol(lib, "tv_route_assemble_packs", as: Assemble.self)
            let openActor = try symbol(lib, "tv_route_actor_open", as: Open.self)
            let closeActor = try symbol(lib, "tv_route_actor_close", as: Close.self)
            let freeResp = try symbol(lib, "tv_route_response_free", as: Free.self)

            return try routeActorCache.withActor(
                key: cacheKey,
                open: {
                    var output = tv_route_assembly_result_t()
                    try cacheKey.routingTarPath.withCString { path in
                        try metadata.graph_epoch_id.withCString { epoch in
                            var pack = tv_route_pack_input_t(tar_path: path, graph_epoch_id: epoch)
                            try self.check(Int32(assemble(&pack, 1, destination.path, 0, 0, &output).rawValue))
                        }
                    }
                    var opened: OpaquePointer?
                    try withUnsafeBytes(of: &output.combined_tar_path) {
                        try self.check(Int32(openActor($0.bindMemory(to: CChar.self).baseAddress!, &opened).rawValue))
                    }
                    guard let opened else { throw NativeCoreBridgeError.unavailable }
                    return opened
                },
                close: { actor in
                    closeActor(actor)
                },
                body: { actor in
                    let coords = waypoints.map { tv_route_coord_t(lat: $0.latDeg, lon: $0.lonDeg) }
                    if allowRouteV2Symbol, let rawV2 = dlsym(lib, "tv_route_actor_route_v2") {
                        let routeV2 = unsafeBitCast(rawV2, to: RouteV2.self)
                        var primary = tv_route_response_t()
                        var alternates = [tv_route_response_t](
                            repeating: tv_route_response_t(),
                            count: NativeRoutingPreferences.maxSupportedAlternates
                        )
                        var altCount: UInt32 = 0
                        defer {
                            freeResp(&primary)
                            for idx in alternates.indices {
                                freeResp(&alternates[idx])
                            }
                        }
                        var opts = tv_route_options_v2_t(
                            struct_size: UInt32(MemoryLayout<tv_route_options_v2_t>.size),
                            bike_costing: preferences.profile.cCosting,
                            road_pref: preferences.roadPreference.cRoadPref,
                            opt_mode: preferences.optimization.cOptMode,
                            search_cutoff_m: 500,
                            steps_factor: 50,
                            max_alternates: UInt32(preferences.maxAlternates),
                            flags: 0
                        )
                        try coords.withUnsafeBufferPointer { coordBuf in
                            try alternates.withUnsafeMutableBufferPointer { altBuf in
                                try withUnsafeMutablePointer(to: &altCount) { altCountPtr in
                                    let status = Int32(routeV2(
                                        actor,
                                        coordBuf.baseAddress,
                                        coordBuf.count,
                                        &opts,
                                        &primary,
                                        preferences.maxAlternates > 0 ? altBuf.baseAddress : nil,
                                        preferences.maxAlternates > 0 ? altCountPtr : nil
                                    ).rawValue)
                                    try self.check(status)
                                }
                            }
                        }
                        var routes: [[RedactedGeoPoint]] = []
                        routes.reserveCapacity(1 + Int(min(altCount, UInt32(NativeRoutingPreferences.maxSupportedAlternates))))
                        let primaryPts = UnsafeBufferPointer(start: primary.geometry_points, count: Int(primary.point_count)).map {
                            RedactedGeoPoint(latDeg: $0.lat, lonDeg: $0.lon)
                        }
                        routes.append(primaryPts)
                        let validAltCount = Int(min(altCount, UInt32(NativeRoutingPreferences.maxSupportedAlternates)))
                        for idx in 0..<validAltCount where alternates[idx].point_count > 0 {
                            let altPts = UnsafeBufferPointer(
                                start: alternates[idx].geometry_points,
                                count: Int(alternates[idx].point_count)
                            ).map { RedactedGeoPoint(latDeg: $0.lat, lonDeg: $0.lon) }
                            routes.append(altPts)
                        }
                        return routes
                    }

                    // INVARIANT: Graceful fallback to v1 tv_route_actor_route on older TraVerseNativeCore binaries.
                    let routeV1 = try self.symbol(lib, "tv_route_actor_route", as: RouteV1.self)
                    var result = tv_route_response_t()
                    defer { freeResp(&result) }
                    try coords.withUnsafeBufferPointer {
                        var request = tv_route_request_t(
                            waypoints: $0.baseAddress,
                            waypoint_count: $0.count,
                            costing: preferences.profile.cCosting,
                            search_cutoff_m: 500,
                            steps_factor: 50
                        )
                        var status = Int32(routeV1(actor, &request, &result).rawValue)
                        if status == Int32(TV_ROUTE_ERR_INVALID_ARG.rawValue), preferences.profile != .defaultBicycle {
                            request.costing = TV_ROUTE_COSTING_BICYCLE
                            status = Int32(routeV1(actor, &request, &result).rawValue)
                        }
                        try self.check(status)
                    }
                    let primaryPts = UnsafeBufferPointer(start: result.geometry_points, count: Int(result.point_count)).map {
                        RedactedGeoPoint(latDeg: $0.lat, lonDeg: $0.lon)
                    }
                    return [primaryPts]
                }
            )
        }
    }

    public func bicycleRouteWithManeuvers(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        preferences: NativeRoutingPreferences,
        language: NativeRouteLanguage = .ru
    ) throws -> NativeRouteResult {
        struct Metadata: Decodable { let graph_epoch_id: String }
        let metadata = try JSONDecoder().decode(
            Metadata.self,
            from: Data(contentsOf: packDirectory.appendingPathComponent("manifest.json"))
        )
        let cacheKey = try RoutingActorCacheKey.make(
            packDirectory: packDirectory,
            graphEpochId: metadata.graph_epoch_id
        )
        let destination = packDirectory.appendingPathComponent("routing")
        try FileManager.default.createDirectory(at: destination, withIntermediateDirectories: true)

        let v3Result: NativeRouteResult? = try withLibrary { lib in
            guard allowRouteV3Symbol,
                  let rawV3 = dlsym(lib, "tv_route_actor_route_v3"),
                  let rawFreeV3 = dlsym(lib, "tv_route_response_v3_free") else {
                return nil
            }
            typealias Assemble = @convention(c) (
                UnsafePointer<tv_route_pack_input_t>, Int, UnsafePointer<CChar>, UInt64, UInt64,
                UnsafeMutablePointer<tv_route_assembly_result_t>
            ) -> tv_route_status_t
            typealias Open = @convention(c) (UnsafePointer<CChar>, UnsafeMutablePointer<OpaquePointer?>) -> tv_route_status_t
            typealias Close = @convention(c) (OpaquePointer) -> Void
            typealias RouteV3 = @convention(c) (
                OpaquePointer, UnsafePointer<tv_route_request_t>?, UnsafePointer<tv_route_options_v3_t>?,
                UnsafeMutablePointer<tv_route_response_v3_t>?
            ) -> tv_route_status_t
            typealias FreeV3 = @convention(c) (UnsafeMutablePointer<tv_route_response_v3_t>?) -> Void

            let assemble = try symbol(lib, "tv_route_assemble_packs", as: Assemble.self)
            let openActor = try symbol(lib, "tv_route_actor_open", as: Open.self)
            let closeActor = try symbol(lib, "tv_route_actor_close", as: Close.self)
            let routeV3 = unsafeBitCast(rawV3, to: RouteV3.self)
            let freeV3 = unsafeBitCast(rawFreeV3, to: FreeV3.self)

            return try routeActorCache.withActor(
                key: cacheKey,
                open: {
                    var output = tv_route_assembly_result_t()
                    try cacheKey.routingTarPath.withCString { path in
                        try metadata.graph_epoch_id.withCString { epoch in
                            var pack = tv_route_pack_input_t(tar_path: path, graph_epoch_id: epoch)
                            try self.check(Int32(assemble(&pack, 1, destination.path, 0, 0, &output).rawValue))
                        }
                    }
                    var opened: OpaquePointer?
                    try withUnsafeBytes(of: &output.combined_tar_path) {
                        try self.check(Int32(openActor($0.bindMemory(to: CChar.self).baseAddress!, &opened).rawValue))
                    }
                    guard let opened else { throw NativeCoreBridgeError.unavailable }
                    return opened
                },
                close: { actor in
                    closeActor(actor)
                },
                body: { actor in
                    let coords = waypoints.map { tv_route_coord_t(lat: $0.latDeg, lon: $0.lonDeg) }
                    var outResp = tv_route_response_v3_t()
                    defer { freeV3(&outResp) }

                    var optsV3 = tv_route_options_v3_t(
                        base: tv_route_options_v2_t(
                            struct_size: UInt32(MemoryLayout<tv_route_options_v2_t>.size),
                            bike_costing: preferences.profile.cCosting,
                            road_pref: preferences.roadPreference.cRoadPref,
                            opt_mode: preferences.optimization.cOptMode,
                            search_cutoff_m: 500,
                            steps_factor: 50,
                            max_alternates: 0,
                            flags: 0
                        ),
                        language: language.rawValue,
                        reserved: (0, 0, 0)
                    )

                    try coords.withUnsafeBufferPointer { coordBuf in
                        var req = tv_route_request_t(
                            waypoints: coordBuf.baseAddress,
                            waypoint_count: coordBuf.count,
                            costing: preferences.profile.cCosting,
                            search_cutoff_m: 500,
                            steps_factor: 50
                        )
                        try self.check(Int32(routeV3(actor, &req, &optsV3, &outResp).rawValue))
                    }

                    let points: [RedactedGeoPoint]
                    if let ptr = outResp.base.geometry_points, outResp.base.point_count > 0 {
                        points = UnsafeBufferPointer(start: ptr, count: Int(outResp.base.point_count)).map {
                            RedactedGeoPoint(latDeg: $0.lat, lonDeg: $0.lon)
                        }
                    } else {
                        points = []
                    }

                    var maneuvers: [NativeOdinManeuver] = []
                    if let mPtr = outResp.maneuvers, outResp.maneuver_count > 0 {
                        let safeCount = min(outResp.maneuver_count, Int(TV_ROUTE_MAX_MANEUVERS))
                        maneuvers.reserveCapacity(safeCount)
                        let buf = UnsafeBufferPointer(start: mPtr, count: safeCount)
                        for item in buf {
                            var streetTuple = item.street_name
                            let street = Self.decodeFixedUtf8CString(&streetTuple, maxBytes: MemoryLayout.size(ofValue: streetTuple))
                            var instrTuple = item.instruction
                            let instruction = Self.decodeFixedUtf8CString(&instrTuple, maxBytes: MemoryLayout.size(ofValue: instrTuple))
                            maneuvers.append(
                                NativeOdinManeuver(
                                    type: NativeOdinManeuverType.fromValhallaCode(item.type),
                                    beginShapeIndex: Int(item.begin_shape_index),
                                    endShapeIndex: Int(item.end_shape_index),
                                    roundaboutExitCount: Int(item.roundabout_exit_count),
                                    lengthMeters: item.length_m,
                                    timeSeconds: item.time_s,
                                    streetName: street,
                                    instruction: instruction
                                )
                            )
                        }
                    }

                    return NativeRouteResult(
                        points: points,
                        maneuvers: maneuvers,
                        distanceMeters: outResp.base.distance_m,
                        durationSeconds: outResp.base.duration_s
                    )
                }
            )
        }

        if let v3Result {
            return v3Result
        }

        // INVARIANT: Graceful fallback to v2/v1 when tv_route_actor_route_v3 is unavailable in mock/older binaries.
        let fallbackCandidates = try bicycleRouteCandidates(
            packDirectory: packDirectory,
            waypoints: waypoints,
            preferences: preferences
        )
        guard let primary = fallbackCandidates.first else {
            throw NativeCoreBridgeError.unavailable
        }
        return NativeRouteResult(points: primary, maneuvers: [])
    }

    public func buildGazetteerFromPMTiles(pmtilesPath: String, outputBinPath: String) throws -> NativeGazetteerBuildStats {
        guard !pmtilesPath.isEmpty, !outputBinPath.isEmpty else {
            throw NativeCoreBridgeError.nativeStatus(1)
        }
        typealias BuildFn = @convention(c) (
            UnsafePointer<CChar>?, UnsafePointer<CChar>?, UnsafeMutablePointer<tv_gazetteer_stats_t>?
        ) -> Int32

        let stats = try withLibrary { lib -> NativeGazetteerBuildStats in
            let buildFn = try symbol(lib, "tv_gazetteer_build_from_pmtiles", as: BuildFn.self)
            var outStats = tv_gazetteer_stats_t()
            let status: Int32 = pmtilesPath.withCString { cPmtiles in
                outputBinPath.withCString { cOutput in
                    buildFn(cPmtiles, cOutput, &outStats)
                }
            }
            try check(status)
            return NativeGazetteerBuildStats(
                tilesScanned: outStats.tiles_scanned,
                entriesWritten: outStats.entries_written,
                elapsedMs: outStats.elapsed_ms
            )
        }
        var outputURL = URL(fileURLWithPath: outputBinPath)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? outputURL.setResourceValues(values)
        return stats
    }

    private static func decodeFixedUtf8CString<T>(_ tuple: inout T, maxBytes: Int) -> String? {
        withUnsafeBytes(of: &tuple) { raw -> String? in
            let bytes = raw.bindMemory(to: UInt8.self)
            let count = min(bytes.count, maxBytes)
            var len = 0
            while len < count && bytes[len] != 0 {
                len += 1
            }
            guard len > 0 else { return nil }
            let slice = UnsafeBufferPointer(start: bytes.baseAddress, count: len)
            return String(decoding: slice, as: UTF8.self)
        }
    }

    public func clipCircles(_ points: [NativeTrackPoint], circles: [NativeCircle]) throws -> [NativeTrackPoint] {
        typealias Clip = @convention(c) (UnsafePointer<tv_rec_gps_fix_t>?, Int, UnsafePointer<tv_rec_circle_t>?, Int,
            UnsafePointer<tv_rec_clip_config_t>?, UnsafeMutablePointer<tv_rec_clipped_track_t>) -> tv_rec_status_t
        typealias Free = @convention(c) (UnsafeMutablePointer<tv_rec_clipped_track_t>) -> Void
        return try withLibrary { lib in
            let clip = try symbol(lib, "tv_rec_clip_circles", as: Clip.self)
            let free = try symbol(lib, "tv_rec_clipped_track_free", as: Free.self)
            let fixes = points.map(\.gpsFix)
            let zones = circles.map { tv_rec_circle_t(center_lat_deg: $0.lat, center_lon_deg: $0.lon, radius_m: $0.radiusMeters) }
            guard zones.allSatisfy({ $0.radius_m.isFinite && $0.radius_m > 0 && (-90...90).contains($0.center_lat_deg)
                && (-180...180).contains($0.center_lon_deg) }) else { throw NativeCoreBridgeError.nativeStatus(1) }
            var config = tv_rec_clip_config_t(seed: UInt64.random(in: 1...UInt64.max), min_trim_m: 50, max_trim_m: 150)
            var output = tv_rec_clipped_track_t()
            defer { free(&output) }
            try check(Int32(clip(fixes, fixes.count, zones, zones.count, &config, &output).rawValue))
            return UnsafeBufferPointer(start: output.points, count: output.point_count).map {
                NativeTrackPoint(timestampMs: $0.timestamp_ms, lat: $0.lat_deg, lon: $0.lon_deg, altitude: $0.altitude_m,
                    accuracy: $0.horizontal_accuracy_m, speed: $0.speed_mps, segment: $0.segment_index, flags: $0.flags)
            }
        }
    }

    public func openWal(path: String) throws -> UInt64 {
        typealias Open = @convention(c) (UnsafePointer<CChar>?, UnsafeMutablePointer<OpaquePointer?>?) -> tv_rec_status_t
        guard !path.isEmpty else { throw NativeCoreBridgeError.nativeStatus(1) }
        return try withLibrary { lib in
            let open = try symbol(lib, "tv_rec_wal_open", as: Open.self)
            var wal: OpaquePointer?
            try path.withCString { cPath in
                try check(Int32(open(cPath, &wal).rawValue))
            }
            guard let wal else { throw NativeCoreBridgeError.unavailable }
            return UInt64(UInt(bitPattern: wal))
        }
    }

    public func appendWalFix(handle: UInt64, point: NativeTrackPoint) throws {
        typealias Append = @convention(c) (OpaquePointer?, UnsafePointer<tv_rec_gps_fix_t>?) -> tv_rec_status_t
        guard handle != 0, let wal = OpaquePointer(bitPattern: UInt(truncatingIfNeeded: handle)) else {
            throw NativeCoreBridgeError.nativeStatus(1)
        }
        try withLibrary { lib in
            let append = try symbol(lib, "tv_rec_wal_append_fix", as: Append.self)
            var fix = point.gpsFix
            try check(Int32(append(wal, &fix).rawValue))
        }
    }

    public func recoverWal(path: String, gapBreakMs: UInt64 = 30_000) throws -> NativeWalRecoveryResult {
        typealias Recover = @convention(c) (UnsafePointer<CChar>?, UInt64, UnsafeMutablePointer<tv_rec_wal_recovery_t>?) -> tv_rec_status_t
        typealias Free = @convention(c) (UnsafeMutablePointer<tv_rec_wal_recovery_t>?) -> Void
        guard !path.isEmpty else { throw NativeCoreBridgeError.nativeStatus(1) }
        return try withLibrary { lib in
            let recover = try symbol(lib, "tv_rec_wal_recover", as: Recover.self)
            let free = try symbol(lib, "tv_rec_wal_recovery_free", as: Free.self)
            var out = tv_rec_wal_recovery_t()
            defer { free(&out) }
            try path.withCString { cPath in
                try check(Int32(recover(cPath, gapBreakMs, &out).rawValue))
            }
            let fixes: [NativeTrackPoint]
            if let ptr = out.fixes, out.fix_count > 0 {
                fixes = UnsafeBufferPointer(start: ptr, count: out.fix_count).map {
                    NativeTrackPoint(
                        timestampMs: $0.timestamp_ms,
                        lat: $0.lat_deg,
                        lon: $0.lon_deg,
                        altitude: $0.altitude_m,
                        accuracy: $0.horizontal_accuracy_m,
                        speed: $0.speed_mps,
                        segment: $0.segment_index,
                        flags: $0.flags
                    )
                }
            } else {
                fixes = []
            }
            return NativeWalRecoveryResult(
                fixes: fixes,
                formatVersion: out.format_version,
                droppedCorruptTail: out.dropped_corrupt_tail != 0,
                segmentCount: out.segment_count,
                gapBreakCount: out.gap_break_count,
                truncatedTailBytes: out.truncated_tail_bytes
            )
        }
    }

    public func closeWal(handle: UInt64) throws {
        typealias Close = @convention(c) (OpaquePointer?) -> tv_rec_status_t
        guard handle != 0, let wal = OpaquePointer(bitPattern: UInt(truncatingIfNeeded: handle)) else { return }
        try withLibrary { lib in
            let close = try symbol(lib, "tv_rec_wal_close", as: Close.self)
            try check(Int32(close(wal).rawValue))
        }
    }
    #endif

    public func close() {
        pthread_rwlock_wrlock(rwLock)
        // INVARIANT: close any cached tv_route_actor_t BEFORE dlclose() unmaps the native library.
        routeActorCache.invalidate()
        let current = handle
        handle = nil
        pthread_rwlock_unlock(rwLock)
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

#if canImport(RecABI)
private extension NativeTrackPoint {
    var gpsFix: tv_rec_gps_fix_t {
        tv_rec_gps_fix_t(timestamp_ms: timestampMs, lat_deg: lat, lon_deg: lon, altitude_m: altitude,
            horizontal_accuracy_m: accuracy, speed_mps: speed, segment_index: segment, flags: flags)
    }
}
#endif
