import CoreLocation
import Foundation
import TraVerseAppCore

public enum LocationAccuracyLevel: Equatable, Sendable {
    case full
    case reduced
}

public enum LocationFixRejectionReason: Equatable, Sendable {
    case invalidCoordinate
    case negativeTimestamp
    case invalidAccuracy
    case lowAccuracy
    case invalidSpeed
    case simulatedLocation
    case stationaryDrift
    case recordingPaused
    case walAppendFailed
}

public enum LocationFixEvaluation: Sendable {
    case accepted(NativeTrackPoint)
    case rejected(LocationFixRejectionReason)
}

public enum LiveCoreLocationError: Error, Equatable, Sendable {
    case permissionNotDetermined
    case permissionDenied
    case permissionRestricted
    case walOpenFailed
}

public final class LiveLocationFixFilter: @unchecked Sendable {
    public static let defaultMaxHorizontalAccuracyMeters: Double = 40.0
    public static let defaultStationaryDriftRadiusMeters: Double = 15.0
    public static let defaultStationarySpeedThresholdMps: Double = 0.5

    private let lock = NSLock()
    private let maxHorizontalAccuracyMeters: Double
    private let stationaryDriftRadiusMeters: Double
    private let stationarySpeedThresholdMps: Double
    private let allowSimulatedLocations: Bool
    private var stationaryAnchor: (lat: Double, lon: Double)?

    public init(
        maxHorizontalAccuracyMeters: Double = LiveLocationFixFilter.defaultMaxHorizontalAccuracyMeters,
        stationaryDriftRadiusMeters: Double = LiveLocationFixFilter.defaultStationaryDriftRadiusMeters,
        stationarySpeedThresholdMps: Double = LiveLocationFixFilter.defaultStationarySpeedThresholdMps,
        allowSimulatedLocations: Bool = false
    ) {
        self.maxHorizontalAccuracyMeters = maxHorizontalAccuracyMeters
        self.stationaryDriftRadiusMeters = stationaryDriftRadiusMeters
        self.stationarySpeedThresholdMps = stationarySpeedThresholdMps
        self.allowSimulatedLocations = allowSimulatedLocations
    }

    public func reset() {
        lock.withLock { stationaryAnchor = nil }
    }

    public func evaluate(location: CLLocation) -> LocationFixEvaluation {
        let isSimulated: Bool
        if #available(iOS 15.0, macOS 12.0, *) {
            isSimulated = location.sourceInformation?.isSimulatedBySoftware == true
        } else {
            isSimulated = false
        }
        let timestampMs = Int64((location.timestamp.timeIntervalSince1970 * 1_000.0).rounded())
        let altitude: Double? = location.verticalAccuracy >= 0.0 ? location.altitude : nil
        let speed: Double? = location.speed >= 0.0 ? location.speed : nil
        return evaluate(
            latitude: location.coordinate.latitude,
            longitude: location.coordinate.longitude,
            timestampMs: timestampMs,
            altitudeMeters: altitude,
            horizontalAccuracyMeters: location.horizontalAccuracy,
            speedMps: speed,
            isSimulated: isSimulated
        )
    }

    public func evaluate(
        latitude: Double,
        longitude: Double,
        timestampMs: Int64,
        altitudeMeters: Double?,
        horizontalAccuracyMeters: Double,
        speedMps: Double?,
        isSimulated: Bool = false
    ) -> LocationFixEvaluation {
        if isSimulated && !allowSimulatedLocations {
            return .rejected(.simulatedLocation)
        }
        guard latitude.isFinite, longitude.isFinite,
              (-90.0...90.0).contains(latitude),
              (-180.0...180.0).contains(longitude) else {
            return .rejected(.invalidCoordinate)
        }
        guard timestampMs >= 0 else {
            return .rejected(.negativeTimestamp)
        }
        guard horizontalAccuracyMeters.isFinite, horizontalAccuracyMeters > 0.0 else {
            return .rejected(.invalidAccuracy)
        }
        guard horizontalAccuracyMeters <= maxHorizontalAccuracyMeters else {
            return .rejected(.lowAccuracy)
        }
        if let speedMps {
            guard speedMps.isFinite, speedMps >= 0.0 else {
                return .rejected(.invalidSpeed)
            }
        }
        let cleanAltitude: Float = {
            if let altitudeMeters, altitudeMeters.isFinite {
                return Float(altitudeMeters)
            }
            return .nan
        }()
        let cleanSpeed: Float = {
            if let speedMps, speedMps.isFinite {
                return Float(speedMps)
            }
            return .nan
        }()

        let isStationaryDrift: Bool = lock.withLock {
            if let anchor = stationaryAnchor {
                let displacement = Self.haversineMeters(
                    lat1: anchor.lat, lon1: anchor.lon,
                    lat2: latitude, lon2: longitude
                )
                let reportedLowSpeed = (speedMps ?? 0.0) < stationarySpeedThresholdMps
                if reportedLowSpeed && displacement < stationaryDriftRadiusMeters {
                    return true
                }
            }
            stationaryAnchor = (latitude, longitude)
            return false
        }
        if isStationaryDrift {
            return .rejected(.stationaryDrift)
        }

        let point = NativeTrackPoint(
            timestampMs: timestampMs,
            lat: latitude,
            lon: longitude,
            altitude: cleanAltitude,
            accuracy: Float(horizontalAccuracyMeters),
            speed: cleanSpeed
        )
        return .accepted(point)
    }

    static func haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double) -> Double {
        let r = 6_371_000.0
        let dLat = (lat2 - lat1) * .pi / 180.0
        let dLon = (lon2 - lon1) * .pi / 180.0
        let rLat1 = lat1 * .pi / 180.0
        let rLat2 = lat2 * .pi / 180.0
        let sinLat = sin(dLat * 0.5)
        let sinLon = sin(dLon * 0.5)
        let a = sinLat * sinLat + cos(rLat1) * cos(rLat2) * sinLon * sinLon
        let c = 2.0 * atan2(sqrt(a), sqrt(max(0.0, 1.0 - a)))
        return r * c
    }
}

public struct RecoveredWalRide: Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public var description: String { "RecoveredWalRide(<redacted>)" }
    public var debugDescription: String { "RecoveredWalRide(<redacted>)" }

    public let rideId: String
    public let bikeId: String?
    public let fixes: [NativeTrackPoint]
    public let unlockedCells: [UInt64]
    public let startH3Res8: UInt64
    public let distanceMeters: Double
    public let startedAtMs: Int64
    public let endedAtMs: Int64
    public let segmentCount: UInt32
    public let gapBreakCount: UInt32
    public let droppedCorruptTail: Bool
    public let integrityFlag: NativeIntegrityFlag
    public let suspectedMotorizedCount: Int
    public let classification: NativeTrackClassification?

    public init(
        rideId: String,
        bikeId: String? = nil,
        fixes: [NativeTrackPoint],
        unlockedCells: [UInt64],
        startH3Res8: UInt64,
        distanceMeters: Double,
        startedAtMs: Int64,
        endedAtMs: Int64,
        segmentCount: UInt32,
        gapBreakCount: UInt32,
        droppedCorruptTail: Bool,
        integrityFlag: NativeIntegrityFlag,
        suspectedMotorizedCount: Int = 0,
        classification: NativeTrackClassification? = nil
    ) {
        self.rideId = rideId
        self.bikeId = bikeId
        self.fixes = fixes
        self.unlockedCells = unlockedCells
        self.startH3Res8 = startH3Res8
        self.distanceMeters = distanceMeters
        self.startedAtMs = startedAtMs
        self.endedAtMs = endedAtMs
        self.segmentCount = segmentCount
        self.gapBreakCount = gapBreakCount
        self.droppedCorruptTail = droppedCorruptTail
        self.integrityFlag = integrityFlag
        self.suspectedMotorizedCount = max(0, suspectedMotorizedCount)
        self.classification = classification
    }
}

public protocol RecoveredWalRidePersisting: Sendable {
    func hasPersistedRide(rideId: String) async throws -> Bool
    func persistRecoveredRide(_ ride: RecoveredWalRide) async throws
}

public final class LiveWalRideRecorder: @unchecked Sendable {
    public static let defaultGapBreakMs: UInt64 = 30_000
    private static let walPrefix = "active_ride_"
    private static let walExtension = "wal"

    public let walDirectoryURL: URL
    private let nativeCore: any NativeCoreBridging
    private let retainedDemProvider: RegionPackDemProvider?
    private let elevationProvider: NativeElevationProvider?
    private let lock = NSLock()
    private var activeRideId: String?
    private var activeWalHandle: UInt64 = 0
    private var checkedSnapshotsForVerification = false
    private var durableOwner: CheckedWalOwner?
    private var durableRiderID: String?
    private var durableClaim: CheckedWalOwner.Claim?
    private var durableBikeID: String?

    private struct CheckedWalInput {
        let generation: UUID
        let handle: UInt64
        var frames: [NativeTrackPoint]?
    }

    struct DurableFinish: Sendable {
        let ride: RecoveredWalRide
        let claim: CheckedWalOwner.Claim
        let owner: CheckedWalOwner
    }

    enum ClaimedFinish {
        case ordinary(RecoveredWalRide?)
        case durableEmpty
        case durable(DurableFinish)
    }

    private var checkedWalInput: CheckedWalInput?

    public init(
        walDirectoryURL: URL,
        nativeCore: any NativeCoreBridging,
        elevationProvider: NativeElevationProvider? = nil
    ) {
        self.walDirectoryURL = walDirectoryURL
        self.nativeCore = nativeCore
        self.retainedDemProvider = nil
        self.elevationProvider = elevationProvider
    }

    public init(
        walDirectoryURL: URL,
        nativeCore: any NativeCoreBridging,
        demProvider: RegionPackDemProvider
    ) {
        self.walDirectoryURL = walDirectoryURL
        self.nativeCore = nativeCore
        self.retainedDemProvider = demProvider
        // INVARIANT: retain demProvider strongly (RegionPackDemProvider.elevationProvider uses weak self).
        self.elevationProvider = { lat, lon in
            demProvider.elevationMeters(latitude: lat, longitude: lon)
        }
    }

    deinit {
        closeActiveSession()
    }

    public var currentRideId: String? {
        lock.withLock { activeRideId }
    }

    public func walFileURL(for rideId: String) -> URL {
        walDirectoryURL.appendingPathComponent("\(Self.walPrefix)\(rideId).\(Self.walExtension)", isDirectory: false)
    }

    private struct BikeSelection: Codable {
        let rideId: String
        let bikeId: String
    }

    private func selectionURL(for rideId: String) -> URL {
        walFileURL(for: rideId).appendingPathExtension("bike")
    }

    private func recordedBikeId(for rideId: String) throws -> String? {
        let data: Data
        do {
            data = try Data(contentsOf: selectionURL(for: rideId))
        } catch let error as CocoaError where error.code == .fileReadNoSuchFile {
            return nil
        }
        let selection = try JSONDecoder().decode(BikeSelection.self, from: data)
        guard selection.rideId == rideId, !selection.bikeId.isEmpty else {
            throw CocoaError(.fileReadCorruptFile)
        }
        return selection.bikeId
    }

    public func openSession(rideId: String, bikeId: String? = nil) throws {
        try openSession(rideId: rideId, bikeId: bikeId, generation: nil)
    }

    func enableCheckedSnapshotsForVerification() {
        lock.withLock {
            precondition(activeWalHandle == 0)
            checkedSnapshotsForVerification = true
        }
    }

    #if DEBUG
    // Intentionally not wired to the application composition root.
    func enableDurableCheckedWalForTesting(riderID: String) throws {
        try lock.withLock {
            guard activeWalHandle == 0, TraVerseUuidV7Generator.isValid(riderID)
            else { throw NativeCoreBridgeError.unavailable }
            durableOwner = try CheckedWalOwner(legacyDirectory: walDirectoryURL)
            durableRiderID = riderID
        }
    }
    #endif

    func openSession(rideId: String, bikeId: String?, generation: UUID?) throws {
        try FileManager.default.createDirectory(at: walDirectoryURL, withIntermediateDirectories: true)
        // INVARIANT: ADR-003 §2.1 — CompleteUntilFirstUserAuthentication keeps 1Hz WAL writes working while iPhone is locked.
        try? FileManager.default.setAttributes(
            [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication],
            ofItemAtPath: walDirectoryURL.path
        )
        let path = walFileURL(for: rideId).path
        try lock.withLock {
            if activeRideId == rideId && activeWalHandle != 0 {
                if let claim = durableClaim {
                    guard claim.operation == generation else { throw NativeCoreBridgeError.unavailable }
                    return
                }
                if checkedSnapshotsForVerification, checkedWalInput?.generation != generation {
                    checkedWalInput = generation.map { CheckedWalInput(generation: $0, handle: activeWalHandle, frames: nil) }
                }
                return
            }
            if activeWalHandle != 0 {
                try? nativeCore.closeWal(handle: activeWalHandle)
                activeWalHandle = 0
                activeRideId = nil
            }
            checkedWalInput = nil
            durableClaim = nil
            durableBikeID = nil
            if let durableOwner, let durableRiderID, let generation {
                let claim = CheckedWalOwner.Claim(operation: generation, rideID: rideId, riderID: durableRiderID)
                let handle = try durableOwner.open(claim: claim, native: nativeCore)
                activeWalHandle = handle
                activeRideId = rideId
                durableClaim = claim
                durableBikeID = bikeId
                checkedWalInput = CheckedWalInput(generation: generation, handle: handle, frames: [])
                return
            }
            let pathWasAbsent = checkedSnapshotsForVerification && !FileManager.default.fileExists(atPath: path)
            let handle = try nativeCore.openWal(path: path)
            do {
                // Commit the selection before accepting a fix without changing the native WAL format.
                if let bikeId, try recordedBikeId(for: rideId) == nil {
                    let data = try JSONEncoder().encode(BikeSelection(rideId: rideId, bikeId: bikeId))
                    var options: Data.WritingOptions = .atomic
                    #if os(iOS)
                    options.insert(.completeFileProtectionUntilFirstUserAuthentication)
                    #endif
                    try data.write(to: selectionURL(for: rideId), options: options)
                }
            } catch {
                try? nativeCore.closeWal(handle: handle)
                throw error
            }
            activeWalHandle = handle
            activeRideId = rideId
            if checkedSnapshotsForVerification, let generation {
                checkedWalInput = CheckedWalInput(generation: generation, handle: handle, frames: pathWasAbsent ? [] : nil)
            }
        }
    }

    public func appendFix(_ point: NativeTrackPoint) throws {
        try lock.withLock {
            guard activeWalHandle != 0 else {
                throw LiveCoreLocationError.walOpenFailed
            }
            do {
                try nativeCore.appendWalFix(handle: activeWalHandle, point: point)
                if let count = checkedWalInput?.frames?.count {
                    if count < DlopenNativeCoreBridge.checkedWalSnapshotMaxFixes {
                        checkedWalInput?.frames?.append(point)
                    } else {
                        checkedWalInput?.frames = nil
                    }
                }
            } catch {
                checkedWalInput?.frames = nil
                throw error
            }
        }
    }

    public func closeActiveSession() {
        let handleToClose: UInt64 = lock.withLock {
            let h = activeWalHandle
            activeWalHandle = 0
            activeRideId = nil
            checkedWalInput = nil
            durableClaim = nil
            durableBikeID = nil
            return h
        }
        if handleToClose != 0 {
            try? nativeCore.closeWal(handle: handleToClose)
        }
    }

    enum CheckedWalFinalization {
        case stale
        case legacy(RecoveredWalRide?)
        case checked(NativeWalRecoveryResult)
    }

    func finalizeClaimedRide(rideID: String, generation: UUID) throws -> ClaimedFinish {
        let detached = try lock.withLock { () -> (CheckedWalOwner, CheckedWalOwner.Claim, UInt64, [NativeTrackPoint]?, String?)? in
            guard let claim = durableClaim, let durableOwner else { return nil }
            guard activeRideId == rideID, activeWalHandle != 0,
                  claim.rideID == rideID, claim.operation == generation,
                  let input = checkedWalInput, input.generation == generation, input.handle == activeWalHandle
            else { throw NativeCoreBridgeError.unavailable }
            let handle = activeWalHandle
            let frames = input.frames
            let bikeID = durableBikeID
            activeWalHandle = 0
            activeRideId = nil
            durableClaim = nil
            durableBikeID = nil
            checkedWalInput = nil
            return (durableOwner, claim, handle, frames, bikeID)
        }
        guard let (owner, claim, capturedHandle, frames, bikeID) = detached else {
            return .ordinary(try finalizeActiveRide())
        }
        var handle = capturedHandle
        defer {
            if handle != 0 {
                // INVARIANT: tv_rec_wal_close frees the handle even on TV_REC_ERR_IO; clear before calling.
                let remaining = handle
                handle = 0
                try? nativeCore.closeWal(handle: remaining)
            }
        }
        if let frames, frames.isEmpty {
            let emptyHandle = handle
            handle = 0
            try nativeCore.closeWal(handle: emptyHandle)
            try owner.retireEmpty(claim)
            try? owner.removeRetired(claim.operation)
            return .durableEmpty
        }
        let snapshot: NativeWalRecoveryResult
        if let frames, !frames.isEmpty,
           frames.count <= DlopenNativeCoreBridge.checkedWalSnapshotMaxFixes,
           let bridge = nativeCore as? DlopenNativeCoreBridge {
            try owner.startClosing(claim)
            guard let recovered = try bridge.closeWalCheckedSnapshot(handle: &handle, expectedFixes: frames)
            else { throw NativeCoreBridgeError.unavailable }
            snapshot = recovered
        } else {
            // INVARIANT: tv_rec_wal_close_checked_snapshot_v1 caps expected_fix_count at 65536 and rejects wal->append_failed;
            // recover unconsumed handles under CheckedWalOwner flock + dual hard-link verification without falling back after #369.
            let rawHandle = handle
            handle = 0
            guard let recovered = try owner.closeAndRecoverUnchecked(
                claim,
                consumingHandle: rawHandle,
                native: nativeCore,
                gapBreakMs: Self.defaultGapBreakMs
            ) else {
                try? owner.removeRetired(claim.operation)
                return .durableEmpty
            }
            snapshot = recovered
        }
        guard let ride = try materializeRide(rideId: rideID, recovery: snapshot, confirmedDescent: false, selection: { bikeID })
        else { throw NativeCoreBridgeError.unavailable }
        return .durable(DurableFinish(ride: ride, claim: claim, owner: owner))
    }

    func closeCheckedLiveWalForVerification(rideId: String, generation: UUID) throws -> CheckedWalFinalization {
        let scoped: CheckedWalFinalization = try lock.withLock {
            guard durableClaim == nil, activeRideId == rideId, activeWalHandle != 0,
                  let input = checkedWalInput, input.generation == generation else { return .stale }
            checkedWalInput = nil
            var handle = activeWalHandle
            defer {
                activeWalHandle = handle
                if handle == 0 { activeRideId = nil }
            }
            if let frames = input.frames, !frames.isEmpty, let bridge = nativeCore as? DlopenNativeCoreBridge,
               let snapshot = try bridge.closeWalCheckedSnapshot(handle: &handle, expectedFixes: frames) {
                return .checked(snapshot)
            }
            let legacyHandle = handle
            handle = 0
            try nativeCore.closeWal(handle: legacyHandle)
            return .legacy(nil)
        }
        if case .legacy = scoped {
            return .legacy(try recoverRide(rideId: rideId))
        }
        return scoped
    }

    public func discoverPendingWalRideIDs() -> [String] {
        let active = currentRideId
        guard let urls = try? FileManager.default.contentsOfDirectory(
            at: walDirectoryURL,
            includingPropertiesForKeys: [.isRegularFileKey],
            options: [.skipsHiddenFiles]
        ) else {
            return []
        }
        var ids = [String]()
        for url in urls where url.pathExtension == Self.walExtension {
            let base = url.deletingPathExtension().lastPathComponent
            guard base.hasPrefix(Self.walPrefix) else { continue }
            let rideId = String(base.dropFirst(Self.walPrefix.count))
            guard !rideId.isEmpty, rideId != active, TraVerseUuidV7Generator.isValid(rideId) else { continue }
            ids.append(rideId)
        }
        return ids.sorted()
    }

    public func recoverRide(
        rideId: String,
        gapBreakMs: UInt64 = LiveWalRideRecorder.defaultGapBreakMs,
        confirmedDescent: Bool = false
    ) throws -> RecoveredWalRide? {
        let url = walFileURL(for: rideId)
        guard FileManager.default.fileExists(atPath: url.path) else { return nil }
        let recovery = try nativeCore.recoverWal(path: url.path, gapBreakMs: gapBreakMs)
        return try materializeRide(rideId: rideId, recovery: recovery, confirmedDescent: confirmedDescent) {
            try recordedBikeId(for: rideId)
        }
    }

    private func materializeRide(
        rideId: String,
        recovery: NativeWalRecoveryResult,
        confirmedDescent: Bool,
        selection: () throws -> String?
    ) throws -> RecoveredWalRide? {
        guard let first = recovery.fixes.first, let last = recovery.fixes.last else {
            return nil
        }
        let classification = try nativeCore.classifyTrack(recovery.fixes, elevationProvider: elevationProvider)
        let unlocked = try nativeCore.trackToCells(
            recovery.fixes,
            resolution: 10,
            confirmedDescent: confirmedDescent,
            elevationProvider: elevationProvider
        ).sorted()
        let startRes8 = try nativeCore.latLngToCell(lat: first.lat, lon: first.lon, resolution: 8)
        let distanceMeters = Self.computeEligibleDistanceMeters(
            fixes: recovery.fixes,
            classification: classification,
            includeMotorized: confirmedDescent
        )
        let flag: NativeIntegrityFlag = confirmedDescent && classification.suspectedMotorizedCount > 0
            ? .userOverriddenDescent
            : classification.integrityFlag
        return RecoveredWalRide(
            rideId: rideId,
            bikeId: try selection(),
            fixes: recovery.fixes,
            unlockedCells: unlocked,
            startH3Res8: startRes8,
            distanceMeters: distanceMeters,
            startedAtMs: first.timestampMs,
            endedAtMs: max(first.timestampMs, last.timestampMs),
            segmentCount: recovery.segmentCount,
            gapBreakCount: recovery.gapBreakCount,
            droppedCorruptTail: recovery.droppedCorruptTail,
            integrityFlag: flag,
            suspectedMotorizedCount: confirmedDescent ? 0 : classification.suspectedMotorizedCount,
            classification: classification
        )
    }

    public func removeWalFile(rideId: String) {
        do {
            try FileManager.default.removeItem(at: walFileURL(for: rideId))
            try? FileManager.default.removeItem(at: selectionURL(for: rideId))
        } catch {
            // Keep the selection whenever the WAL can still be replayed.
            return
        }
    }

    public func finalizeActiveRide(
        confirmedDescent: Bool = false,
        removeWalAfterRecovery: Bool = false
    ) throws -> RecoveredWalRide? {
        if lock.withLock({ durableClaim != nil }) { throw NativeCoreBridgeError.unavailable }
        guard let rideId = currentRideId else { return nil }
        closeActiveSession()
        let recovered = try recoverRide(rideId: rideId, confirmedDescent: confirmedDescent)
        if removeWalAfterRecovery {
            removeWalFile(rideId: rideId)
        }
        return recovered
    }

    public func recoverPendingRides(
        into sink: any RecoveredWalRidePersisting,
        removeWalAfterPersist: Bool = true
    ) async throws -> [RecoveredWalRide] {
        if let owner = lock.withLock({ durableOwner }) { try? owner.reconcileRetired() }
        let pendingIds = discoverPendingWalRideIDs()
        var recoveredRides = [RecoveredWalRide]()
        for rideId in pendingIds {
            if try await sink.hasPersistedRide(rideId: rideId) {
                if removeWalAfterPersist {
                    removeWalFile(rideId: rideId)
                }
                continue
            }
            guard let recovered = try recoverRide(rideId: rideId) else {
                if removeWalAfterPersist {
                    removeWalFile(rideId: rideId)
                }
                continue
            }
            try await sink.persistRecoveredRide(recovered)
            if removeWalAfterPersist {
                removeWalFile(rideId: rideId)
            }
            recoveredRides.append(recovered)
        }
        return recoveredRides
    }

    public static func computeEligibleDistanceMeters(
        fixes: [NativeTrackPoint],
        classification: NativeTrackClassification,
        includeMotorized: Bool
    ) -> Double {
        guard fixes.count >= 2 else { return 0.0 }
        if classification.segments.isEmpty {
            var total = 0.0
            for idx in 1..<fixes.count where fixes[idx].segment == fixes[idx - 1].segment {
                total += LiveLocationFixFilter.haversineMeters(
                    lat1: fixes[idx - 1].lat, lon1: fixes[idx - 1].lon,
                    lat2: fixes[idx].lat, lon2: fixes[idx].lon
                )
            }
            return total
        }
        var total = 0.0
        for segment in classification.segments {
            let eligible = segment.classification == .clean
                || segment.classification == .interpolatedGap
                || segment.classification == .unverifiedNoTimestamp
                || (includeMotorized && segment.classification == .suspectedMotorized)
            guard eligible else { continue }
            var prev: NativeTrackPoint?
            let upper = min(segment.endIndex, fixes.count)
            for idx in segment.startIndex..<upper {
                if idx < classification.pointDiscarded.count && classification.pointDiscarded[idx] {
                    continue
                }
                let pt = fixes[idx]
                if let prev, prev.segment == pt.segment {
                    total += LiveLocationFixFilter.haversineMeters(
                        lat1: prev.lat, lon1: prev.lon,
                        lat2: pt.lat, lon2: pt.lon
                    )
                }
                prev = pt
            }
        }
        return total
    }
}

public struct LiveHeadingSample: Sendable, Equatable, CustomStringConvertible, CustomDebugStringConvertible {
    public let headingDeg: Double
    public let accuracyDeg: Double
    public let timestampMs: Int64

    public init(headingDeg: Double, accuracyDeg: Double, timestampMs: Int64) {
        self.headingDeg = headingDeg
        self.accuracyDeg = accuracyDeg
        self.timestampMs = timestampMs
    }

    public var description: String { "LiveHeadingSample(<redacted>)" }
    public var debugDescription: String { description }
}

public struct LiveLocationTelemetry: Sendable, Equatable, CustomStringConvertible, CustomDebugStringConvertible {
    public let point: RedactedGeoPoint
    public let horizontalAccuracyMeters: Double
    public let speedMps: Double?
    public let courseDeg: Double?
    public let altitudeMeters: Double?
    public let timestampMs: Int64

    public init(
        point: RedactedGeoPoint,
        horizontalAccuracyMeters: Double,
        speedMps: Double?,
        courseDeg: Double?,
        altitudeMeters: Double?,
        timestampMs: Int64
    ) {
        self.point = point
        self.horizontalAccuracyMeters = horizontalAccuracyMeters
        self.speedMps = speedMps
        self.courseDeg = courseDeg
        self.altitudeMeters = altitudeMeters
        self.timestampMs = timestampMs
    }

    public var description: String { "LiveLocationTelemetry(<redacted>)" }
    public var debugDescription: String { description }
}

public protocol LocationManagerControlling: AnyObject {
    var delegate: CLLocationManagerDelegate? { get set }
    var desiredAccuracy: CLLocationAccuracy { get set }
    var distanceFilter: CLLocationDistance { get set }
    var authorizationStatus: CLAuthorizationStatus { get }
    var accuracyAuthorization: CLAccuracyAuthorization { get }
    func requestWhenInUseAuthorization()
    func requestAlwaysAuthorization()
    func startUpdatingLocation()
    func stopUpdatingLocation()
    func startUpdatingHeadingIfAvailable()
    func stopUpdatingHeadingIfAvailable()
    func configureFitnessBackgroundSession(allowsBackgroundUpdates: Bool)
}

public extension LocationManagerControlling {
    func startUpdatingHeadingIfAvailable() {}
    func stopUpdatingHeadingIfAvailable() {}
}

extension CLLocationManager: LocationManagerControlling {
    public func startUpdatingHeadingIfAvailable() {
        #if os(iOS)
        if CLLocationManager.headingAvailable() {
            headingFilter = 2.0
            startUpdatingHeading()
        }
        #endif
    }

    public func stopUpdatingHeadingIfAvailable() {
        #if os(iOS)
        if CLLocationManager.headingAvailable() {
            stopUpdatingHeading()
        }
        #endif
    }

    public func configureFitnessBackgroundSession(allowsBackgroundUpdates: Bool) {
        desiredAccuracy = kCLLocationAccuracyBest
        distanceFilter = kCLDistanceFilterNone
        #if os(iOS)
        activityType = .fitness
        pausesLocationUpdatesAutomatically = false
        // INVARIANT: setting allowsBackgroundLocationUpdates=true without UIBackgroundModes: location throws NSInternalInconsistencyException;
        // disabling it outside active rides is mandatory for Apple 2.5.4 compliance.
        if allowsBackgroundUpdates {
            allowsBackgroundLocationUpdates = true
            showsBackgroundLocationIndicator = true
        } else {
            if allowsBackgroundLocationUpdates {
                allowsBackgroundLocationUpdates = false
            }
            if showsBackgroundLocationIndicator {
                showsBackgroundLocationIndicator = false
            }
        }
        #endif
    }
}

public protocol RideRecordingPauseControlling: AnyObject, Sendable {
    var isPaused: Bool { get }
    var currentSegmentIndex: UInt32 { get }
    func pauseRecording()
    func resumeRecording()
    func stopBackgroundSession()
}

public protocol ForegroundLocationSessionPort: AnyObject, Sendable {
    var latestUserLocation: RedactedGeoPoint? { get }
    func requestWhenInUseAuthorization()
    func startForegroundLocationMonitoring()
    func stopForegroundLocationMonitoring()
}

public final class LiveCoreLocationAdapter: NSObject, LocationSessionPort, ForegroundLocationSessionPort, RideRecordingPauseControlling, CLLocationManagerDelegate, @unchecked Sendable {
    public override var description: String { "LiveCoreLocationAdapter(<redacted>)" }
    public override var debugDescription: String { "LiveCoreLocationAdapter(<redacted>)" }

    private let lock = NSLock()
    // INVARIANT: ADR-003 §2.3 — isolate 1Hz WAL fsync writes onto a dedicated serial background queue so CLLocationManager callbacks never block the main thread.
    private let walQueue = DispatchQueue(label: "com.traverse.gps.wal.serial", qos: .userInitiated)
    private let walQueueKey = DispatchSpecificKey<Bool>()
    private let manager: any LocationManagerControlling
    private let bundle: Bundle
    private let filter: LiveLocationFixFilter
    public let walRecorder: LiveWalRideRecorder?
    private let bikeIdForNewRide: @Sendable () -> String?
    private let onAcceptedFix: (@Sendable (NativeTrackPoint) -> Void)?
    private let onRejectedFix: (@Sendable (LocationFixRejectionReason) -> Void)?
    private let onAuthorizationChange: (@Sendable (LocationAuthorizationStatus, LocationAccuracyLevel) -> Void)?
    private let onUserLocationUpdate: (@Sendable (RedactedGeoPoint) -> Void)?
    private let onHeadingUpdate: (@Sendable (LiveHeadingSample) -> Void)?
    private let onLocationTelemetryUpdate: (@Sendable (LiveLocationTelemetry) -> Void)?

    private var _authorizationStatus: LocationAuthorizationStatus
    private var _accuracyAuthorization: LocationAccuracyLevel
    private var _isUpdatingLocation = false
    private var _isMonitoringForegroundLocation = false
    private var _latestUserLocation: RedactedGeoPoint?
    private var _latestHorizontalAccuracyMeters: Double?
    private var _latestHeadingSample: LiveHeadingSample?
    private let _hasBackgroundLocationCapability: Bool
    private var _backgroundLocationEnabled = false
    struct RecordingSession: Equatable, Sendable {
        let rideId: String
        let generation = UUID()
    }

    private var _recordingSession: RecordingSession?
    private var _finalizingSession: RecordingSession?
    private var _permissionStop: (session: RecordingSession, reported: Bool)?
    private var _isPaused = false
    private var _currentSegmentIndex: UInt32 = 0
    private var _hasRecordedFixInCurrentSegment = false
    #if os(iOS)
    private var backgroundActivitySession: AnyObject?
    #endif

    public init(
        manager: (any LocationManagerControlling)? = nil,
        bundle: Bundle = .main,
        filter: LiveLocationFixFilter = LiveLocationFixFilter(),
        walRecorder: LiveWalRideRecorder? = nil,
        bikeIdForNewRide: @escaping @Sendable () -> String? = { nil },
        onAcceptedFix: (@Sendable (NativeTrackPoint) -> Void)? = nil,
        onRejectedFix: (@Sendable (LocationFixRejectionReason) -> Void)? = nil,
        onAuthorizationChange: (@Sendable (LocationAuthorizationStatus, LocationAccuracyLevel) -> Void)? = nil,
        onUserLocationUpdate: (@Sendable (RedactedGeoPoint) -> Void)? = nil,
        onHeadingUpdate: (@Sendable (LiveHeadingSample) -> Void)? = nil,
        onLocationTelemetryUpdate: (@Sendable (LiveLocationTelemetry) -> Void)? = nil
    ) {
        let resolvedManager = manager ?? CLLocationManager()
        self.manager = resolvedManager
        self.bundle = bundle
        self.filter = filter
        self.walRecorder = walRecorder
        self.bikeIdForNewRide = bikeIdForNewRide
        self.onAcceptedFix = onAcceptedFix
        self.onRejectedFix = onRejectedFix
        self.onAuthorizationChange = onAuthorizationChange
        self.onUserLocationUpdate = onUserLocationUpdate
        self.onHeadingUpdate = onHeadingUpdate
        self.onLocationTelemetryUpdate = onLocationTelemetryUpdate
        self._authorizationStatus = Self.mapAuthorizationStatus(resolvedManager.authorizationStatus)
        self._accuracyAuthorization = Self.mapAccuracyAuthorization(resolvedManager.accuracyAuthorization)
        self._hasBackgroundLocationCapability = Self.hasLocationBackgroundMode(in: bundle)
        super.init()
        walQueue.setSpecific(key: walQueueKey, value: true)

        // INVARIANT: Apple 2.5.4 — keep background GPS + blue indicator OFF by default and during passive Atlas monitoring; enable ONLY inside startBackgroundSession() for an active ride.
        resolvedManager.delegate = self
        resolvedManager.configureFitnessBackgroundSession(allowsBackgroundUpdates: false)
        self._backgroundLocationEnabled = false
    }

    public static func hasLocationBackgroundMode(in bundle: Bundle = .main) -> Bool {
        guard let modes = bundle.object(forInfoDictionaryKey: "UIBackgroundModes") as? [String] else {
            return false
        }
        return modes.contains("location")
    }

    public static func mapAuthorizationStatus(_ status: CLAuthorizationStatus) -> LocationAuthorizationStatus {
        switch status {
        case .notDetermined:
            return .notDetermined
        case .restricted:
            return .restricted
        case .denied:
            return .denied
        case .authorizedAlways:
            return .authorizedAlways
        case .authorizedWhenInUse:
            return .authorizedWhenInUse
        @unknown default:
            return .denied
        }
    }

    public static func mapAccuracyAuthorization(_ accuracy: CLAccuracyAuthorization) -> LocationAccuracyLevel {
        switch accuracy {
        case .fullAccuracy:
            return .full
        case .reducedAccuracy:
            return .reduced
        @unknown default:
            return .reduced
        }
    }

    public var authorizationStatus: LocationAuthorizationStatus {
        lock.withLock { _authorizationStatus }
    }

    public var accuracyAuthorization: LocationAccuracyLevel {
        lock.withLock { _accuracyAuthorization }
    }

    public var isReducedAccuracy: Bool {
        accuracyAuthorization == .reduced
    }

    public var isBackgroundLocationEnabled: Bool {
        lock.withLock { _backgroundLocationEnabled }
    }

    public var isUpdatingLocation: Bool {
        lock.withLock { _isUpdatingLocation }
    }

    public var isMonitoringForegroundLocation: Bool {
        lock.withLock { _isMonitoringForegroundLocation }
    }

    public var latestUserLocation: RedactedGeoPoint? {
        lock.withLock { _latestUserLocation }
    }

    public var latestHorizontalAccuracyMeters: Double? {
        lock.withLock { _latestHorizontalAccuracyMeters }
    }

    public var latestHeadingSample: LiveHeadingSample? {
        lock.withLock { _latestHeadingSample }
    }

    public var isPaused: Bool {
        lock.withLock { _isPaused }
    }

    public var currentSegmentIndex: UInt32 {
        lock.withLock { _currentSegmentIndex }
    }

    public func pauseRecording() {
        walQueue.sync {
            lock.withLock {
                guard _recordingSession != nil || _isUpdatingLocation else { return }
                _isPaused = true
            }
            filter.reset()
        }
    }

    public func resumeRecording() {
        walQueue.sync {
            lock.withLock {
                guard _isPaused else { return }
                _isPaused = false
                if _hasRecordedFixInCurrentSegment {
                    _currentSegmentIndex &+= 1
                    _hasRecordedFixInCurrentSegment = false
                }
            }
            filter.reset()
        }
    }

    public func requestWhenInUseAuthorization() {
        manager.requestWhenInUseAuthorization()
    }

    public func requestAlwaysAuthorization() {
        manager.requestAlwaysAuthorization()
    }

    public func startForegroundLocationMonitoring() {
        let currentStatus = refreshAuthorizationFromManager()
        switch currentStatus {
        case .notDetermined:
            lock.withLock { _isMonitoringForegroundLocation = true }
            manager.requestWhenInUseAuthorization()
        case .authorizedWhenInUse, .authorizedAlways:
            let shouldStart = lock.withLock { () -> Bool in
                let alreadyActive = _isMonitoringForegroundLocation || _isUpdatingLocation
                _isMonitoringForegroundLocation = true
                return !alreadyActive
            }
            if shouldStart {
                manager.configureFitnessBackgroundSession(allowsBackgroundUpdates: false)
                manager.startUpdatingLocation()
                manager.startUpdatingHeadingIfAvailable()
            }
        case .denied, .restricted:
            lock.withLock { _isMonitoringForegroundLocation = false }
        }
    }

    public func stopForegroundLocationMonitoring() {
        let shouldStop = lock.withLock { () -> Bool in
            let wasMonitoring = _isMonitoringForegroundLocation
            _isMonitoringForegroundLocation = false
            return wasMonitoring && !_isUpdatingLocation
        }
        if shouldStop {
            manager.stopUpdatingLocation()
            manager.stopUpdatingHeadingIfAvailable()
        }
    }

    public func requestAuthorizationIfNeeded() {
        switch authorizationStatus {
        case .notDetermined:
            manager.requestWhenInUseAuthorization()
        case .authorizedWhenInUse where _hasBackgroundLocationCapability:
            manager.requestAlwaysAuthorization()
        default:
            break
        }
    }

    public func startBackgroundSession(rideId: String) throws {
        let currentStatus = refreshAuthorizationFromManager()
        switch currentStatus {
        case .denied:
            throw LiveCoreLocationError.permissionDenied
        case .restricted:
            throw LiveCoreLocationError.permissionRestricted
        case .notDetermined:
            manager.requestWhenInUseAuthorization()
            throw LiveCoreLocationError.permissionNotDetermined
        case .authorizedWhenInUse, .authorizedAlways:
            break
        }

        let session = RecordingSession(rideId: rideId)
        let bikeId = walRecorder == nil ? nil : bikeIdForNewRide()
        do {
            try walQueue.sync {
                try walRecorder?.openSession(rideId: session.rideId, bikeId: bikeId, generation: session.generation)
                filter.reset()
                lock.withLock {
                    _recordingSession = session
                    _finalizingSession = nil
                    _permissionStop = nil
                    _isUpdatingLocation = false
                }
            }
        } catch {
            throw LiveCoreLocationError.walOpenFailed
        }

        let allowBg = Self.hasLocationBackgroundMode(in: bundle)
        manager.configureFitnessBackgroundSession(allowsBackgroundUpdates: allowBg)
        let activated = lock.withLock {
            guard _recordingSession == session else { return false }
            _backgroundLocationEnabled = allowBg
            _isUpdatingLocation = true
            _isPaused = false
            _currentSegmentIndex = 0
            _hasRecordedFixInCurrentSegment = false
            return true
        }
        guard activated else { return }
        #if os(iOS)
        if allowBg, #available(iOS 17.0, *) {
            let session = CLBackgroundActivitySession()
            lock.withLock { backgroundActivitySession = session }
        }
        #endif
        manager.startUpdatingLocation()
        manager.startUpdatingHeadingIfAvailable()
    }

    public func stopBackgroundSession() {
        stopBackgroundSession(finalizing: nil, removeWal: false)
    }

    enum WalFinalizationClaim {
        case active(RecordingSession)
        case stoppedForPermission(RecordingSession)
        case inFlight
        case unavailable
    }

    func claimWalFinalization() -> WalFinalizationClaim {
        guard DispatchQueue.getSpecific(key: walQueueKey) == nil else { return .unavailable }
        return lock.withLock {
            if _finalizingSession != nil { return .inFlight }
            if _isUpdatingLocation, let session = _recordingSession {
                _isUpdatingLocation = false
                _finalizingSession = session
                return .active(session)
            }
            if _recordingSession == nil, let stop = _permissionStop, !stop.reported {
                _permissionStop = (stop.session, true)
                return .stoppedForPermission(stop.session)
            }
            return .unavailable
        }
    }

    func isCurrentPermissionStop(_ session: RecordingSession) -> Bool {
        lock.withLock { _recordingSession == nil && _permissionStop?.session == session }
    }

    enum WalFinalizationError: Error { case superseded }

    func recoverFinalizingWal(_ session: RecordingSession) throws -> LiveWalRideRecorder.ClaimedFinish {
        guard DispatchQueue.getSpecific(key: walQueueKey) == nil else { throw WalFinalizationError.superseded }
        return try walQueue.sync {
            guard lock.withLock({ _recordingSession == session && _finalizingSession == session }),
                  let walRecorder, walRecorder.currentRideId == session.rideId
            else { throw WalFinalizationError.superseded }
            return try walRecorder.finalizeClaimedRide(rideID: session.rideId, generation: session.generation)
        }
    }

    func closeCheckedFinalizingWalForVerification(
        _ session: RecordingSession
    ) throws -> LiveWalRideRecorder.CheckedWalFinalization {
        guard DispatchQueue.getSpecific(key: walQueueKey) == nil else { return .stale }
        return try walQueue.sync {
            guard lock.withLock({ _recordingSession == session && _finalizingSession == session }),
                  let walRecorder else { return .stale }
            return try walRecorder.closeCheckedLiveWalForVerification(
                rideId: session.rideId, generation: session.generation
            )
        }
    }

    func completeWalFinalization(_ session: RecordingSession, removeWal: Bool) {
        stopBackgroundSession(finalizing: session, removeWal: removeWal)
    }

    private func stopBackgroundSession(finalizing: RecordingSession?, removeWal: Bool, permissionRevoked: Bool = false) {
        let stopping = lock.withLock { () -> (Bool, Bool, RecordingSession?)? in
            if permissionRevoked, _finalizingSession != nil { return nil }
            if let finalizing {
                guard _recordingSession == finalizing, _finalizingSession == finalizing else { return nil }
            }
            let prevUpdating = _isUpdatingLocation || _finalizingSession != nil
            let prevBackground = _backgroundLocationEnabled
            _isUpdatingLocation = false
            // INVARIANT: Reset _isMonitoringForegroundLocation when stopping CLLocationManager so post-ride Atlas can restart live blue-dot updates.
            _isMonitoringForegroundLocation = false
            _backgroundLocationEnabled = false
            return (prevUpdating, prevBackground, _recordingSession)
        }
        guard let (wasUpdating, wasBackgroundEnabled, closingSession) = stopping else { return }
        if wasUpdating {
            manager.stopUpdatingLocation()
            manager.stopUpdatingHeadingIfAvailable()
        }
        if wasUpdating || wasBackgroundEnabled {
            manager.configureFitnessBackgroundSession(allowsBackgroundUpdates: false)
        }
        #if os(iOS)
        if #available(iOS 17.0, *) {
            let session: CLBackgroundActivitySession? = lock.withLock {
                let s = backgroundActivitySession as? CLBackgroundActivitySession
                backgroundActivitySession = nil
                return s
            }
            session?.invalidate()
        }
        #endif
        walQueue.sync {
            // Admitted batches are ahead of this barrier, even after location updates stop.
            let shouldClose = lock.withLock {
                guard _recordingSession == closingSession, !_isUpdatingLocation else { return false }
                _recordingSession = nil
                _finalizingSession = nil
                _isPaused = false
                _currentSegmentIndex = 0
                _hasRecordedFixInCurrentSegment = false
                return true
            }
            guard shouldClose else { return }
            if let finalizing {
                if removeWal { walRecorder?.removeWalFile(rideId: finalizing.rideId) }
            } else {
                walRecorder?.closeActiveSession()
                if permissionRevoked, let closingSession {
                    lock.withLock { _permissionStop = (closingSession, false) }
                }
            }
            filter.reset()
        }
    }

    public func flushWalQueue() {
        walQueue.sync {}
    }

    @discardableResult
    public func ingestLocation(_ location: CLLocation) -> LocationFixEvaluation {
        walQueue.sync {
            processLocationOnWalQueue(location)
        }
    }

    private func processLocationOnWalQueue(_ location: CLLocation) -> LocationFixEvaluation {
        let (paused, segment) = lock.withLock { (_isPaused, _currentSegmentIndex) }
        if paused {
            onRejectedFix?(.recordingPaused)
            return .rejected(.recordingPaused)
        }
        let evaluation = filter.evaluate(location: location)
        switch evaluation {
        case .accepted(var point):
            point.segment = segment
            if let walRecorder, lock.withLock({ _recordingSession != nil }) {
                do {
                    try walRecorder.appendFix(point)
                } catch {
                    onRejectedFix?(.walAppendFailed)
                    return .rejected(.walAppendFailed)
                }
            }
            lock.withLock { _hasRecordedFixInCurrentSegment = true }
            onAcceptedFix?(point)
            return .accepted(point)
        case .rejected(let reason):
            onRejectedFix?(reason)
            return evaluation
        }
    }

    public func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        handleAuthorizationChange(
            status: manager.authorizationStatus,
            accuracy: manager.accuracyAuthorization
        )
    }

    public func handleAuthorizationChange(
        status: CLAuthorizationStatus,
        accuracy: CLAccuracyAuthorization
    ) {
        let mappedStatus = Self.mapAuthorizationStatus(status)
        let mappedAccuracy = Self.mapAccuracyAuthorization(accuracy)
        let (shouldStop, shouldStopForegroundOnly, shouldStartForeground) = lock.withLock { () -> (Bool, Bool, Bool) in
            _authorizationStatus = mappedStatus
            _accuracyAuthorization = mappedAccuracy
            if mappedStatus == .denied || mappedStatus == .restricted {
                let wasRecording = _isUpdatingLocation
                let wasForeground = _isMonitoringForegroundLocation
                _isMonitoringForegroundLocation = false
                return (wasRecording, !wasRecording && wasForeground, false)
            }
            let canStartFg = (mappedStatus == .authorizedWhenInUse || mappedStatus == .authorizedAlways)
                && _isMonitoringForegroundLocation
                && !_isUpdatingLocation
            return (false, false, canStartFg)
        }
        if shouldStop {
            // INVARIANT: ADR-003 §2.3 — stop active GPS updates cleanly on mid-ride permission revocation while preserving confirmed WAL frames.
            stopBackgroundSession(finalizing: nil, removeWal: false, permissionRevoked: true)
        } else if shouldStopForegroundOnly {
            manager.stopUpdatingLocation()
            manager.stopUpdatingHeadingIfAvailable()
        } else if shouldStartForeground {
            manager.configureFitnessBackgroundSession(allowsBackgroundUpdates: false)
            manager.startUpdatingLocation()
            manager.startUpdatingHeadingIfAvailable()
        }
        onAuthorizationChange?(mappedStatus, mappedAccuracy)
    }

    public func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard !locations.isEmpty else { return }
        let (session, isMonitoring) = lock.withLock {
            (_isUpdatingLocation ? _recordingSession : nil, _isMonitoringForegroundLocation)
        }
        guard session != nil || isMonitoring else { return }

        if let best = locations.reversed().first(where: { loc in
            loc.horizontalAccuracy > 0
                && loc.coordinate.latitude.isFinite
                && loc.coordinate.longitude.isFinite
                && (-90.0...90.0).contains(loc.coordinate.latitude)
                && (-180.0...180.0).contains(loc.coordinate.longitude)
                && !(loc.coordinate.latitude == 0 && loc.coordinate.longitude == 0)
        }) {
            let point = RedactedGeoPoint(latDeg: best.coordinate.latitude, lonDeg: best.coordinate.longitude)
            let speedMps: Double? = (best.speed >= 0 && best.speed.isFinite) ? best.speed : nil
            let courseDeg: Double? = (best.course >= 0 && best.course <= 360 && best.course.isFinite) ? best.course : nil
            let altMeters: Double? = (best.verticalAccuracy >= 0 && best.altitude.isFinite) ? best.altitude : nil
            let tsMs = Int64((best.timestamp.timeIntervalSince1970 * 1_000.0).rounded())
            let telemetry = LiveLocationTelemetry(
                point: point,
                horizontalAccuracyMeters: best.horizontalAccuracy,
                speedMps: speedMps,
                courseDeg: courseDeg,
                altitudeMeters: altMeters,
                timestampMs: tsMs
            )
            lock.withLock {
                _latestUserLocation = point
                _latestHorizontalAccuracyMeters = best.horizontalAccuracy
            }
            onUserLocationUpdate?(point)
            onLocationTelemetryUpdate?(telemetry)
        }

        guard let session else { return }
        lock.withLock {
            guard _isUpdatingLocation, _recordingSession == session else { return }
            walQueue.async { [weak self] in
                guard let self, self.lock.withLock({ self._recordingSession == session }) else { return }
                for location in locations {
                    _ = self.processLocationOnWalQueue(location)
                }
            }
        }
    }

    public func ingestHeadingSample(_ sample: LiveHeadingSample) {
        guard sample.headingDeg.isFinite,
              (0.0...360.0).contains(sample.headingDeg),
              sample.accuracyDeg.isFinite,
              sample.accuracyDeg >= 0 else {
            return
        }
        lock.withLock { _latestHeadingSample = sample }
        onHeadingUpdate?(sample)
    }

    #if os(iOS)
    public func locationManager(_ manager: CLLocationManager, didUpdateHeading newHeading: CLHeading) {
        guard newHeading.headingAccuracy >= 0 else { return }
        let rawHeading = newHeading.trueHeading >= 0 ? newHeading.trueHeading : newHeading.magneticHeading
        guard rawHeading.isFinite, (0.0...360.0).contains(rawHeading) else { return }
        let sample = LiveHeadingSample(
            headingDeg: rawHeading,
            accuracyDeg: newHeading.headingAccuracy,
            timestampMs: Int64((newHeading.timestamp.timeIntervalSince1970 * 1_000.0).rounded())
        )
        ingestHeadingSample(sample)
    }
    #endif

    public func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        guard let clError = error as? CLError else { return }
        if clError.code == .denied {
            handleAuthorizationChange(status: .denied, accuracy: manager.accuracyAuthorization)
        }
    }

    @discardableResult
    private func refreshAuthorizationFromManager() -> LocationAuthorizationStatus {
        let mappedStatus = Self.mapAuthorizationStatus(manager.authorizationStatus)
        let mappedAccuracy = Self.mapAccuracyAuthorization(manager.accuracyAuthorization)
        lock.withLock {
            _authorizationStatus = mappedStatus
            _accuracyAuthorization = mappedAccuracy
        }
        return mappedStatus
    }
}
