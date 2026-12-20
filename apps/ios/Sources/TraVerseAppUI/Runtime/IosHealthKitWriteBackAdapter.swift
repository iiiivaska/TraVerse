import Foundation
import TraVerseAppCore

public enum HealthKitWriteAuthorizationStatus: String, Equatable, Sendable {
    case unavailable
    case notDetermined
    case sharingDenied
    case sharingAuthorized
}

public enum HealthKitWriteBackError: Error, Equatable, Sendable {
    case healthDataUnavailable
    case authorizationDenied
    case databaseInaccessible
    case writeFailed
}

public enum HealthKitWriteBackToggleResult: Equatable, Sendable {
    case enabled
    case disabled
    case revertedUnavailable
    case revertedDenied
    case revertedError
}

public enum HealthKitWriteBackOutcome: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    case written(rideId: String)
    case queuedLockedDatabase(rideId: String)
    case skippedDisabled
    case skippedUnsupportedProvider
    case skippedTooShortOrInsufficientPoints
    case skippedAlreadyWritten
    case skippedUnauthorized
    case failed

    public var description: String {
        switch self {
        case .written: return "HealthKitWriteBackOutcome(written)"
        case .queuedLockedDatabase: return "HealthKitWriteBackOutcome(queuedLockedDatabase)"
        case .skippedDisabled: return "HealthKitWriteBackOutcome(skippedDisabled)"
        case .skippedUnsupportedProvider: return "HealthKitWriteBackOutcome(skippedUnsupportedProvider)"
        case .skippedTooShortOrInsufficientPoints: return "HealthKitWriteBackOutcome(skippedTooShortOrInsufficientPoints)"
        case .skippedAlreadyWritten: return "HealthKitWriteBackOutcome(skippedAlreadyWritten)"
        case .skippedUnauthorized: return "HealthKitWriteBackOutcome(skippedUnauthorized)"
        case .failed: return "HealthKitWriteBackOutcome(failed)"
        }
    }

    public var debugDescription: String { description }
}

public struct HealthKitWriteTrackPoint: Codable, Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let latDeg: Double
    public let lonDeg: Double
    public let timestampMs: Int64
    public let altitudeMeters: Double?
    public let horizontalAccuracyMeters: Double?
    public let speedMps: Double?

    public var description: String { "HealthKitWriteTrackPoint(<redacted>)" }
    public var debugDescription: String { "HealthKitWriteTrackPoint(<redacted>)" }

    public init(
        latDeg: Double,
        lonDeg: Double,
        timestampMs: Int64,
        altitudeMeters: Double? = nil,
        horizontalAccuracyMeters: Double? = nil,
        speedMps: Double? = nil
    ) {
        self.latDeg = latDeg
        self.lonDeg = lonDeg
        self.timestampMs = timestampMs
        self.altitudeMeters = altitudeMeters
        self.horizontalAccuracyMeters = horizontalAccuracyMeters
        self.speedMps = speedMps
    }
}

public struct CyclingWorkoutWritePayload: Codable, Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let rideId: String
    public let externalUUID: String
    public let startedAtMs: Int64
    public let endedAtMs: Int64
    public let cleanDistanceMeters: Double
    public let routePoints: [HealthKitWriteTrackPoint]

    public var description: String { "CyclingWorkoutWritePayload(<redacted>)" }
    public var debugDescription: String { "CyclingWorkoutWritePayload(<redacted>)" }

    public init(
        rideId: String,
        externalUUID: String,
        startedAtMs: Int64,
        endedAtMs: Int64,
        cleanDistanceMeters: Double,
        routePoints: [HealthKitWriteTrackPoint]
    ) {
        self.rideId = rideId
        self.externalUUID = externalUUID
        self.startedAtMs = startedAtMs
        self.endedAtMs = max(startedAtMs, endedAtMs)
        self.cleanDistanceMeters = cleanDistanceMeters.isFinite ? max(0.0, cleanDistanceMeters) : 0.0
        self.routePoints = routePoints
    }

    public func routePointChunks(chunkSize: Int = IosHealthKitWriteBackAdapter.routeChunkSize) -> [[HealthKitWriteTrackPoint]] {
        let clampedChunk = max(1, chunkSize)
        guard !routePoints.isEmpty else { return [] }
        var chunks: [[HealthKitWriteTrackPoint]] = []
        chunks.reserveCapacity((routePoints.count + clampedChunk - 1) / clampedChunk)
        var index = 0
        while index < routePoints.count {
            let end = min(index + clampedChunk, routePoints.count)
            chunks.append(Array(routePoints[index..<end]))
            index = end
        }
        return chunks
    }
}

public protocol CyclingWorkoutWriting: Sendable {
    func writeCyclingWorkout(_ payload: CyclingWorkoutWritePayload) async throws
}

public protocol HealthKitWriteAuthorizationChecking: Sendable {
    func isHealthDataAvailable() -> Bool
    func workoutSharingAuthorizationStatus() -> HealthKitWriteAuthorizationStatus
    func requestCyclingWriteAuthorization() async throws -> HealthKitWriteAuthorizationStatus
}

public protocol TraVerseHealthKitWriteBackPort: Sendable {
    var isWriteBackEnabled: Bool { get }
    func setWriteBackEnabled(_ enabled: Bool) async -> HealthKitWriteBackToggleResult
    func enqueueOrWriteCompletedRide(_ record: AtlasMainRideRecord) async -> HealthKitWriteBackOutcome
    func flushPendingWriteBacks() async -> Int
}

public struct UnavailableCyclingWorkoutWriter: CyclingWorkoutWriting {
    public init() {}

    public func writeCyclingWorkout(_ payload: CyclingWorkoutWritePayload) async throws {
        throw HealthKitWriteBackError.healthDataUnavailable
    }
}

public struct UnavailableHealthKitWriteAuthorizationChecker: HealthKitWriteAuthorizationChecking {
    public init() {}

    public func isHealthDataAvailable() -> Bool { false }
    public func workoutSharingAuthorizationStatus() -> HealthKitWriteAuthorizationStatus { .unavailable }
    public func requestCyclingWriteAuthorization() async throws -> HealthKitWriteAuthorizationStatus { .unavailable }
}

// INVARIANT: UserDefaults is documented thread-safe by Apple Foundation; isolating it here keeps Sendable boundaries clean.
private final class HealthKitWriteBackPreferenceBox: @unchecked Sendable {
    private let userDefaults: UserDefaults
    private let key: String

    init(userDefaults: UserDefaults, key: String) {
        self.userDefaults = userDefaults
        self.key = key
    }

    var isEnabled: Bool {
        guard userDefaults.object(forKey: key) != nil else { return false }
        return userDefaults.bool(forKey: key)
    }

    func setEnabled(_ enabled: Bool) {
        userDefaults.set(enabled, forKey: key)
    }
}

public actor IosHealthKitWriteBackAdapter: TraVerseHealthKitWriteBackPort {
    public static let writeBackEnabledDefaultsKey = "traverse.healthkit.writeback.enabled.v1"
    public static let ledgerFilename = "writeback_ledger.json"
    public static let pendingQueueFilename = "pending_writeback.json"
    public static let minimumCleanDistanceMeters: Double = 50.0
    public static let minimumRoutePointCount: Int = 2
    public static let routeChunkSize: Int = 200
    public static let nativeExternalUUIDPrefix = LiveHealthKitImportAdapter.nativeExternalUUIDPrefix

    private static let healthKitErrorDomain = "com.apple.healthkit"
    private static let healthKitDatabaseInaccessibleCode = 6

    private struct WriteBackLedger: Codable {
        var version: Int = 1
        var writtenRideIds: [String]
    }

    private struct PendingWriteBackQueue: Codable {
        var version: Int = 1
        var items: [CyclingWorkoutWritePayload]
    }

    public nonisolated let ledgerFileURL: URL
    public nonisolated let pendingQueueFileURL: URL

    private let healthKitDirectoryURL: URL
    private let writer: any CyclingWorkoutWriting
    private let authorizationChecker: any HealthKitWriteAuthorizationChecking
    private let preferenceBox: HealthKitWriteBackPreferenceBox
    private var inFlightRideIds: Set<String> = []
    private var isFlushing = false

    public init(
        healthKitDirectoryURL: URL,
        writer: any CyclingWorkoutWriting,
        authorizationChecker: any HealthKitWriteAuthorizationChecking,
        userDefaults: UserDefaults = .standard
    ) {
        self.healthKitDirectoryURL = healthKitDirectoryURL.standardizedFileURL
        self.ledgerFileURL = self.healthKitDirectoryURL.appendingPathComponent(Self.ledgerFilename, isDirectory: false)
        self.pendingQueueFileURL = self.healthKitDirectoryURL.appendingPathComponent(Self.pendingQueueFilename, isDirectory: false)
        self.writer = writer
        self.authorizationChecker = authorizationChecker
        self.preferenceBox = HealthKitWriteBackPreferenceBox(
            userDefaults: userDefaults,
            key: Self.writeBackEnabledDefaultsKey
        )
    }

    public nonisolated var isWriteBackEnabled: Bool {
        preferenceBox.isEnabled
    }

    public func setWriteBackEnabled(_ enabled: Bool) async -> HealthKitWriteBackToggleResult {
        guard enabled else {
            preferenceBox.setEnabled(false)
            return .disabled
        }
        guard authorizationChecker.isHealthDataAvailable() else {
            preferenceBox.setEnabled(false)
            return .revertedUnavailable
        }
        do {
            let status = try await authorizationChecker.requestCyclingWriteAuthorization()
            switch status {
            case .sharingAuthorized:
                preferenceBox.setEnabled(true)
                _ = await flushPendingWriteBacks()
                return .enabled
            case .unavailable:
                preferenceBox.setEnabled(false)
                return .revertedUnavailable
            case .notDetermined, .sharingDenied:
                preferenceBox.setEnabled(false)
                return .revertedDenied
            }
        } catch {
            preferenceBox.setEnabled(false)
            return .revertedError
        }
    }

    public func enqueueOrWriteCompletedRide(_ record: AtlasMainRideRecord) async -> HealthKitWriteBackOutcome {
        // INVARIANT: Apple 5.1.3 & v1.2-G — Strictly NATIVE_GPS only; never write back FILE_IMPORT_* or APPLE_HEALTHKIT.
        guard record.sourceProvider == "NATIVE_GPS" else {
            return .skippedUnsupportedProvider
        }
        guard preferenceBox.isEnabled else {
            return .skippedDisabled
        }

        let rideId = record.rideId.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !rideId.isEmpty else {
            return .skippedTooShortOrInsufficientPoints
        }

        var writtenIds = loadWrittenRideIDs()
        if writtenIds.contains(rideId) || inFlightRideIds.contains(rideId) {
            return .skippedAlreadyWritten
        }

        guard let payload = Self.buildSanitizedPayload(from: record, rideId: rideId) else {
            return .skippedTooShortOrInsufficientPoints
        }

        guard authorizationChecker.isHealthDataAvailable(),
              authorizationChecker.workoutSharingAuthorizationStatus() == .sharingAuthorized else {
            return .skippedUnauthorized
        }

        inFlightRideIds.insert(rideId)
        defer { inFlightRideIds.remove(rideId) }

        do {
            try await writer.writeCyclingWorkout(payload)
            writtenIds = loadWrittenRideIDs()
            writtenIds.insert(rideId)
            persistWrittenRideIDs(writtenIds)
            removePendingPayload(rideId: rideId)
            return .written(rideId: rideId)
        } catch {
            if Self.isDatabaseInaccessibleError(error) {
                enqueuePendingPayload(payload)
                return .queuedLockedDatabase(rideId: rideId)
            }
            return .failed
        }
    }

    @discardableResult
    public func flushPendingWriteBacks() async -> Int {
        guard !isFlushing else { return 0 }
        guard preferenceBox.isEnabled else { return 0 }
        guard authorizationChecker.isHealthDataAvailable(),
              authorizationChecker.workoutSharingAuthorizationStatus() == .sharingAuthorized else {
            return 0
        }

        let snapshot = loadPendingPayloads()
        guard !snapshot.isEmpty else { return 0 }

        isFlushing = true
        defer { isFlushing = false }

        var flushedCount = 0
        var evictedRideIDs: Set<String> = []

        for payload in snapshot {
            // INVARIANT: Re-check opt-in & auth on every iteration (and across awaits) so disabling write-back mid-flush stops immediately.
            guard preferenceBox.isEnabled,
                  authorizationChecker.isHealthDataAvailable(),
                  authorizationChecker.workoutSharingAuthorizationStatus() == .sharingAuthorized else {
                break
            }

            let rideId = payload.rideId.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !rideId.isEmpty,
                  payload.cleanDistanceMeters >= Self.minimumCleanDistanceMeters,
                  payload.routePoints.count >= Self.minimumRoutePointCount,
                  LiveHealthKitImportAdapter.isSelfAuthoredExternalUUID(payload.externalUUID) else {
                if !rideId.isEmpty {
                    evictedRideIDs.insert(rideId)
                }
                removePendingPayload(rideId: payload.rideId)
                continue
            }

            // INVARIANT: Re-read fresh ledger on every iteration so concurrent writes across actor re-entrancy are never clobbered.
            if loadWrittenRideIDs().contains(rideId) {
                evictedRideIDs.insert(rideId)
                removePendingPayload(rideId: payload.rideId)
                continue
            }
            if inFlightRideIds.contains(rideId) {
                continue
            }

            inFlightRideIds.insert(rideId)
            do {
                defer { inFlightRideIds.remove(rideId) }
                try await writer.writeCyclingWorkout(payload)

                var latestWritten = loadWrittenRideIDs()
                latestWritten.insert(rideId)
                persistWrittenRideIDs(latestWritten)
                evictedRideIDs.insert(rideId)
                removePendingPayload(rideId: payload.rideId)
                flushedCount += 1
            } catch {
                if Self.isDatabaseInaccessibleError(error) || Self.isAuthorizationError(error) {
                    break
                }
            }
        }

        if !evictedRideIDs.isEmpty {
            let latestPending = loadPendingPayloads()
            let updatedPending = latestPending.filter {
                !evictedRideIDs.contains($0.rideId.trimmingCharacters(in: .whitespacesAndNewlines))
            }
            if updatedPending.count != latestPending.count {
                persistPendingPayloads(updatedPending)
            }
        }
        return flushedCount
    }

    public func pendingRideIDs() -> [String] {
        loadPendingPayloads().map(\.rideId)
    }

    public func writtenRideIDs() -> Set<String> {
        loadWrittenRideIDs()
    }

    internal static func buildSanitizedPayload(
        from record: AtlasMainRideRecord,
        rideId: String
    ) -> CyclingWorkoutWritePayload? {
        guard record.sourceProvider == "NATIVE_GPS" else { return nil }
        let track = record.buildTrack()
        let nonMotorizedSegments = track.segments.filter { !$0.suspectedMotorized }

        var cleanPoints: [HealthKitWriteTrackPoint] = []
        var cleanDistanceMeters: Double = 0.0

        for segment in nonMotorizedSegments {
            var prevPoint: PersistedTrackPoint?
            for point in segment.points {
                guard point.latDeg.isFinite, (-90.0...90.0).contains(point.latDeg),
                      point.lonDeg.isFinite, (-180.0...180.0).contains(point.lonDeg),
                      point.timestampMs >= 0 else {
                    continue
                }
                if let prev = prevPoint {
                    cleanDistanceMeters += LiveLocationFixFilter.haversineMeters(
                        lat1: prev.latDeg, lon1: prev.lonDeg,
                        lat2: point.latDeg, lon2: point.lonDeg
                    )
                }
                prevPoint = point
                cleanPoints.append(
                    HealthKitWriteTrackPoint(
                        latDeg: point.latDeg,
                        lonDeg: point.lonDeg,
                        timestampMs: point.timestampMs,
                        altitudeMeters: point.altitudeMeters,
                        horizontalAccuracyMeters: point.horizontalAccuracyMeters,
                        speedMps: point.speedMps
                    )
                )
            }
        }

        guard cleanPoints.count >= minimumRoutePointCount,
              cleanDistanceMeters.isFinite,
              cleanDistanceMeters >= minimumCleanDistanceMeters else {
            return nil
        }

        let startMs: Int64
        let endMs: Int64
        if let first = cleanPoints.first, let last = cleanPoints.last, last.timestampMs > first.timestampMs {
            startMs = first.timestampMs
            endMs = last.timestampMs
        } else {
            startMs = record.startedAtMs
            endMs = max(record.startedAtMs + 1_000, record.endedAtMs)
        }

        return CyclingWorkoutWritePayload(
            rideId: rideId,
            externalUUID: "\(nativeExternalUUIDPrefix)\(rideId)",
            startedAtMs: startMs,
            endedAtMs: endMs,
            cleanDistanceMeters: cleanDistanceMeters,
            routePoints: cleanPoints
        )
    }

    private static func isDatabaseInaccessibleError(_ error: Error) -> Bool {
        if let writeError = error as? HealthKitWriteBackError {
            return writeError == .databaseInaccessible
        }
        let nsError = error as NSError
        return nsError.domain == healthKitErrorDomain && nsError.code == healthKitDatabaseInaccessibleCode
    }

    private static func isAuthorizationError(_ error: Error) -> Bool {
        if let writeError = error as? HealthKitWriteBackError {
            return writeError == .authorizationDenied || writeError == .healthDataUnavailable
        }
        return false
    }

    private func loadWrittenRideIDs() -> Set<String> {
        guard let data = try? Data(contentsOf: ledgerFileURL),
              let ledger = try? JSONDecoder().decode(WriteBackLedger.self, from: data) else {
            return []
        }
        return Set(ledger.writtenRideIds)
    }

    private func persistWrittenRideIDs(_ ids: Set<String>) {
        let ledger = WriteBackLedger(writtenRideIds: ids.sorted())
        guard let data = try? encodedJSON(ledger) else { return }
        writeProtectedHealthKitFile(data, to: ledgerFileURL)
    }

    private func loadPendingPayloads() -> [CyclingWorkoutWritePayload] {
        guard let data = try? Data(contentsOf: pendingQueueFileURL),
              let queue = try? JSONDecoder().decode(PendingWriteBackQueue.self, from: data) else {
            return []
        }
        return queue.items
    }

    private func enqueuePendingPayload(_ payload: CyclingWorkoutWritePayload) {
        var existing = loadPendingPayloads().filter { $0.rideId != payload.rideId }
        existing.append(payload)
        persistPendingPayloads(existing)
    }

    private func removePendingPayload(rideId: String) {
        let existing = loadPendingPayloads()
        let filtered = existing.filter { $0.rideId != rideId }
        guard filtered.count != existing.count else { return }
        persistPendingPayloads(filtered)
    }

    private func persistPendingPayloads(_ payloads: [CyclingWorkoutWritePayload]) {
        let queue = PendingWriteBackQueue(items: payloads)
        guard let data = try? encodedJSON(queue) else { return }
        writeProtectedHealthKitFile(data, to: pendingQueueFileURL)
    }

    private func encodedJSON<T: Encodable>(_ value: T) throws -> Data {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        return try encoder.encode(value)
    }

    // INVARIANT: Apple 5.1.3(ii) — Exclude HealthKit ledger & pending queue files from iCloud/iTunes backup and protect until first unlock AFTER atomic write.
    private func writeProtectedHealthKitFile(_ data: Data, to fileURL: URL) {
        let fm = FileManager.default
        try? fm.createDirectory(at: healthKitDirectoryURL, withIntermediateDirectories: true)
        var dirURL = healthKitDirectoryURL
        var dirValues = URLResourceValues()
        dirValues.isExcludedFromBackup = true
        try? dirURL.setResourceValues(dirValues)
        try? fm.setAttributes(
            [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication],
            ofItemAtPath: dirURL.path
        )

        do {
            try data.write(to: fileURL, options: .atomic)
            var mutableFileURL = fileURL
            var fileValues = URLResourceValues()
            fileValues.isExcludedFromBackup = true
            try mutableFileURL.setResourceValues(fileValues)
            try fm.setAttributes(
                [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication],
                ofItemAtPath: mutableFileURL.path
            )
        } catch {
            // INVARIANT: HealthKit write-back bookkeeping must never fail or crash ride persistence.
        }
    }
}

#if canImport(HealthKit) && os(iOS)
import CoreLocation
import HealthKit

public struct LiveHealthKitWriteAuthorizationChecker: HealthKitWriteAuthorizationChecking {
    public init() {}

    public func isHealthDataAvailable() -> Bool {
        HKHealthStore.isHealthDataAvailable()
    }

    public func workoutSharingAuthorizationStatus() -> HealthKitWriteAuthorizationStatus {
        guard HKHealthStore.isHealthDataAvailable() else { return .unavailable }
        return Self.mapStatus(HKHealthStore().authorizationStatus(for: HKObjectType.workoutType()))
    }

    public func requestCyclingWriteAuthorization() async throws -> HealthKitWriteAuthorizationStatus {
        guard HKHealthStore.isHealthDataAvailable() else { return .unavailable }
        let store = HKHealthStore()
        var shareTypes: Set<HKSampleType> = [
            HKObjectType.workoutType(),
            HKSeriesType.workoutRoute(),
        ]
        if let distanceType = HKObjectType.quantityType(forIdentifier: .distanceCycling) {
            shareTypes.insert(distanceType)
        }
        // INVARIANT: Apple 5.1.1(iv) / 5.1.3 — Least privilege: write-back opt-in requests share-only permissions; read is requested solely on explicit HealthKit import.
        try await store.requestAuthorization(toShare: shareTypes, read: [])
        return Self.mapStatus(store.authorizationStatus(for: HKObjectType.workoutType()))
    }

    private static func mapStatus(_ status: HKAuthorizationStatus) -> HealthKitWriteAuthorizationStatus {
        switch status {
        case .notDetermined: return .notDetermined
        case .sharingDenied: return .sharingDenied
        case .sharingAuthorized: return .sharingAuthorized
        @unknown default: return .sharingDenied
        }
    }
}

public struct LiveHealthKitCyclingWorkoutWriter: CyclingWorkoutWriting {
    public init() {}

    public func writeCyclingWorkout(_ payload: CyclingWorkoutWritePayload) async throws {
        guard HKHealthStore.isHealthDataAvailable() else {
            throw HealthKitWriteBackError.healthDataUnavailable
        }
        let store = HKHealthStore()
        guard store.authorizationStatus(for: HKObjectType.workoutType()) == .sharingAuthorized else {
            throw HealthKitWriteBackError.authorizationDenied
        }

        let startDate = Date(timeIntervalSince1970: Double(payload.startedAtMs) / 1_000.0)
        let endDate = Date(timeIntervalSince1970: Double(max(payload.startedAtMs + 1_000, payload.endedAtMs)) / 1_000.0)

        let configuration = HKWorkoutConfiguration()
        configuration.activityType = .cycling
        configuration.locationType = .outdoor

        let builder = HKWorkoutBuilder(healthStore: store, configuration: configuration, device: .local())
        do {
            try await builder.beginCollection(at: startDate)

            // INVARIANT: Zero fake calories — write strictly verified cycling distance only (never synthetic activeEnergyBurned).
            if payload.cleanDistanceMeters > 0,
               let distanceType = HKObjectType.quantityType(forIdentifier: .distanceCycling),
               store.authorizationStatus(for: distanceType) == .sharingAuthorized {
                let distanceQuantity = HKQuantity(unit: .meter(), doubleValue: payload.cleanDistanceMeters)
                let distanceSample = HKQuantitySample(
                    type: distanceType,
                    quantity: distanceQuantity,
                    start: startDate,
                    end: endDate
                )
                try await builder.addSamples([distanceSample])
            }

            try await builder.addMetadata([
                HKMetadataKeyExternalUUID: payload.externalUUID,
                HKMetadataKeyIndoorWorkout: false,
            ])

            try await builder.endCollection(at: endDate)
            guard let workout = try await builder.finishWorkout() else {
                throw HealthKitWriteBackError.writeFailed
            }

            if store.authorizationStatus(for: HKSeriesType.workoutRoute()) == .sharingAuthorized {
                let chunks = payload.routePointChunks(chunkSize: IosHealthKitWriteBackAdapter.routeChunkSize)
                if !chunks.isEmpty {
                    let routeBuilder = HKWorkoutRouteBuilder(healthStore: store, device: .local())
                    // INVARIANT: Workout is already committed; route-attachment errors must not trigger a duplicate workout write.
                    do {
                        for chunk in chunks {
                            let locations = chunk.map { pt -> CLLocation in
                                let coordinate = CLLocationCoordinate2D(latitude: pt.latDeg, longitude: pt.lonDeg)
                                let altitude = pt.altitudeMeters ?? 0.0
                                let horizontalAccuracy = pt.horizontalAccuracyMeters ?? 5.0
                                let verticalAccuracy = pt.altitudeMeters != nil ? 10.0 : -1.0
                                let speed = pt.speedMps ?? -1.0
                                let timestamp = Date(timeIntervalSince1970: Double(pt.timestampMs) / 1_000.0)
                                return CLLocation(
                                    coordinate: coordinate,
                                    altitude: altitude,
                                    horizontalAccuracy: horizontalAccuracy,
                                    verticalAccuracy: verticalAccuracy,
                                    course: -1.0,
                                    speed: speed,
                                    timestamp: timestamp
                                )
                            }
                            try await routeBuilder.insertRouteData(locations)
                        }
                        try await routeBuilder.finishRoute(with: workout, metadata: nil)
                    } catch {
                        // Workout already persisted; swallow route attachment failure to preserve idempotency.
                    }
                }
            }
        } catch let error as HealthKitWriteBackError {
            throw error
        } catch {
            throw Self.mapHealthKitError(error)
        }
    }

    private static func mapHealthKitError(_ error: Error) -> HealthKitWriteBackError {
        let nsError = error as NSError
        if nsError.domain == HKErrorDomain {
            switch nsError.code {
            case HKError.Code.errorDatabaseInaccessible.rawValue:
                return .databaseInaccessible
            case HKError.Code.errorAuthorizationDenied.rawValue,
                 HKError.Code.errorAuthorizationNotDetermined.rawValue:
                return .authorizationDenied
            case HKError.Code.errorHealthDataUnavailable.rawValue:
                return .healthDataUnavailable
            default:
                return .writeFailed
            }
        }
        return .writeFailed
    }
}
#endif
