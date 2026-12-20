import Foundation
import TraVerseAppCore
import XCTest
@testable import TraVerseAppUI

private actor SpyCyclingWorkoutWriter: CyclingWorkoutWriting {
    private(set) var writtenPayloads: [CyclingWorkoutWritePayload] = []
    private var nextError: Error?

    func setNextError(_ error: Error?) {
        nextError = error
    }

    func writeCyclingWorkout(_ payload: CyclingWorkoutWritePayload) async throws {
        if let error = nextError {
            throw error
        }
        writtenPayloads.append(payload)
    }
}

private final class SpyHealthKitWriteAuthorizationChecker: HealthKitWriteAuthorizationChecking, @unchecked Sendable {
    private let lock = NSLock()
    private var available: Bool
    private var currentStatus: HealthKitWriteAuthorizationStatus
    private var requestedStatus: HealthKitWriteAuthorizationStatus
    private var requestError: Error?
    private var _requestCount: Int = 0

    init(
        available: Bool = true,
        currentStatus: HealthKitWriteAuthorizationStatus = .notDetermined,
        requestedStatus: HealthKitWriteAuthorizationStatus = .sharingAuthorized,
        requestError: Error? = nil
    ) {
        self.available = available
        self.currentStatus = currentStatus
        self.requestedStatus = requestedStatus
        self.requestError = requestError
    }

    var requestCount: Int {
        lock.withLock { _requestCount }
    }

    func setCurrentStatus(_ status: HealthKitWriteAuthorizationStatus) {
        lock.withLock { currentStatus = status }
    }

    func isHealthDataAvailable() -> Bool {
        lock.withLock { available }
    }

    func workoutSharingAuthorizationStatus() -> HealthKitWriteAuthorizationStatus {
        lock.withLock { currentStatus }
    }

    func requestCyclingWriteAuthorization() async throws -> HealthKitWriteAuthorizationStatus {
        let (errorToThrow, nextStatus) = lock.withLock { () -> (Error?, HealthKitWriteAuthorizationStatus) in
            _requestCount += 1
            if let requestError {
                return (requestError, currentStatus)
            }
            currentStatus = requestedStatus
            return (nil, requestedStatus)
        }
        if let errorToThrow {
            throw errorToThrow
        }
        return nextStatus
    }
}

private struct StubNativeCoreForHealthKitDedup: NativeCoreBridging {
    func abiSnapshot() throws -> NativeCoreABISnapshot {
        NativeCoreABISnapshot(
            recAbiVersion: 1,
            recH3PinMajor: 4,
            routeAbiVersion: 1,
            fogAbiVersion: 1,
            fogH3PinMajor: 4
        )
    }

    func close() {}
    func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 { 0x8a1f1d4817fffff }
    func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64 { 0x871f1d481ffffff }
    func trackToCells(_ points: [NativeTrackPoint], resolution: Int32) throws -> [UInt64] { [0x8a1f1d4817fffff] }
    func trackToCells(
        _ points: [NativeTrackPoint],
        resolution: Int32,
        confirmedDescent: Bool,
        elevationProvider: NativeElevationProvider?
    ) throws -> [UInt64] { [0x8a1f1d4817fffff] }
    func classifyTrack(
        _ points: [NativeTrackPoint],
        elevationProvider: NativeElevationProvider?
    ) throws -> NativeTrackClassification {
        NativeTrackClassification(
            integrityFlag: .clean,
            segments: [
                NativeClassifiedSegment(
                    startIndex: 0,
                    endIndex: points.count,
                    classification: .clean,
                    maxSpeedKmh: 24.0,
                    avgGradePct: 0.0,
                    distanceMeters: 150.0
                ),
            ],
            pointDiscarded: [Bool](repeating: false, count: points.count),
            suspectedMotorizedCount: 0,
            teleportBreakCount: 0,
            unverifiedNoTimestampCount: 0
        )
    }
}

private actor RecordingHealthKitStorage: AtlasRideStorage {
    private(set) var ingestedExternalIDs: [String] = []
    private(set) var ingestedBundleIDs: [String?] = []

    func hasExternalWorkout(_ id: UUID) async throws -> Bool { false }

    func ingestHealthKitRide(json: String) async throws -> Int? {
        let obj = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any])
        let prov = try XCTUnwrap(obj["provenance"] as? [String: Any])
        if let extId = prov["externalSourceId"] as? String {
            ingestedExternalIDs.append(extId)
        }
        ingestedBundleIDs.append(prov["externalSourceBundleId"] as? String)
        return (obj["unlockedHexIds"] as? [NSNumber])?.count ?? 0
    }

    func exportAtlasEntries(from mainDatabase: URL) async throws -> [String: String] { [:] }
    func restoreAtlasEntries(_ entries: [String: String], into mainDatabase: URL) async throws -> Int { 0 }
}

private final class InMemoryPersistenceForBridge: AtlasRidePersistencePort, @unchecked Sendable {
    private let lock = NSLock()
    private(set) var savedRideIDs: [String] = []

    func saveMainRideSync(record: AtlasMainRideRecord) throws {
        lock.withLock { savedRideIDs.append(record.rideId) }
    }

    func ingestMainRideSync(record: AtlasMainRideRecord) throws -> String {
        lock.withLock { savedRideIDs.append(record.rideId) }
        return record.rideId
    }

    func hasPersistedRideSync(rideId: String) throws -> Bool {
        lock.withLock { savedRideIDs.contains(rideId) }
    }

    func unlockedCellIDsSync() throws -> [UInt64] { [] }
    func shareableUnlockedCellIDsSync() throws -> [UInt64] { [] }
    func completedQuestsCountSync() throws -> Int { 0 }
    func savePrivacyZoneSync(_ zone: PersistedPrivacyZone) throws {}
    func deletePrivacyZoneSync(zoneId: String) throws -> Bool { false }
    func activePrivacyZonesSync() throws -> [PersistedPrivacyZone] { [] }
    func saveBikeSync(_ bike: PersistedBike) throws {}
    func deleteBikeSync(bikeId: String) throws -> Bool { false }
    func listBikesSync() throws -> [PersistedBike] { [] }
    func listBikesWithMileageSync() throws -> [PersistedBikeWithMileage] { [] }
}

final class HealthKitWriteBackTests: XCTestCase {
    private var tempRoot: URL!
    private var storagePaths: TraVerseStoragePaths!
    private var defaultsSuiteName: String!
    private var defaults: UserDefaults!

    override func setUpWithError() throws {
        try super.setUpWithError()
        tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("traverse-hk-writeback-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tempRoot, withIntermediateDirectories: true)
        storagePaths = try TraVerseStoragePaths.defaultContainer(baseDirectory: tempRoot)
        defaultsSuiteName = "com.traverse.tests.hkwriteback.\(UUID().uuidString)"
        defaults = try XCTUnwrap(UserDefaults(suiteName: defaultsSuiteName))
    }

    override func tearDownWithError() throws {
        defaults?.removePersistentDomain(forName: defaultsSuiteName)
        if let tempRoot {
            try? FileManager.default.removeItem(at: tempRoot)
        }
        try super.tearDownWithError()
    }

    private func makeCleanNativeRide(
        rideId: String = TraVerseUuidV7Generator.generate(),
        sourceProvider: String = "NATIVE_GPS",
        pointCount: Int = 6,
        stepLatDeg: Double = 0.0005
    ) -> AtlasMainRideRecord {
        let baseMs: Int64 = 1_760_000_000_000
        let fixes: [NativeTrackPoint] = (0..<pointCount).map { idx in
            NativeTrackPoint(
                timestampMs: baseMs + Int64(idx) * 2_000,
                lat: 55.7500 + Double(idx) * stepLatDeg,
                lon: 37.6173,
                altitude: 145.0,
                accuracy: 4.0,
                speed: 6.5,
                segment: 0
            )
        }
        return AtlasMainRideRecord(
            rideId: rideId,
            riderId: TraVerseUuidV7Generator.generate(),
            startedAtMs: baseMs,
            endedAtMs: baseMs + Int64(max(1, pointCount - 1)) * 2_000,
            distanceMeters: 250.0,
            startH3Res8: 0x881f1d4817fffff,
            unlockedHexIds: [0x8a1f1d4817fffff],
            res7FilterHexIds: [0x871f1d481ffffff],
            sourceProvider: sourceProvider,
            integrityFlag: .clean,
            fixes: fixes
        )
    }

    @MainActor
    func testDefaultPreferenceIsOffAndNeverPromptsOnBootstrap() async {
        let writer = SpyCyclingWorkoutWriter()
        let auth = SpyHealthKitWriteAuthorizationChecker(
            available: true,
            currentStatus: .notDetermined,
            requestedStatus: .sharingAuthorized
        )
        let adapter = IosHealthKitWriteBackAdapter(
            healthKitDirectoryURL: storagePaths.healthKitDirectoryURL,
            writer: writer,
            authorizationChecker: auth,
            userDefaults: defaults
        )
        let store = TraVerseUiStore(
            userDefaults: defaults,
            healthKitWriteBackPort: adapter
        )

        XCTAssertFalse(adapter.isWriteBackEnabled)
        XCTAssertFalse(store.healthKitWriteBack.isEnabled)
        XCTAssertEqual(auth.requestCount, 0)

        store.handleAppDidBecomeActive()
        let outcome = await adapter.enqueueOrWriteCompletedRide(makeCleanNativeRide())
        XCTAssertEqual(outcome, .skippedDisabled)
        let written = await writer.writtenPayloads
        XCTAssertTrue(written.isEmpty)
        XCTAssertEqual(auth.requestCount, 0)
    }

    @MainActor
    func testToggleOnDeniedOrUnavailableRevertsToOffWithInlineStatus() async {
        let writer = SpyCyclingWorkoutWriter()
        let deniedAuth = SpyHealthKitWriteAuthorizationChecker(
            available: true,
            currentStatus: .notDetermined,
            requestedStatus: .sharingDenied
        )
        let deniedAdapter = IosHealthKitWriteBackAdapter(
            healthKitDirectoryURL: storagePaths.healthKitDirectoryURL,
            writer: writer,
            authorizationChecker: deniedAuth,
            userDefaults: defaults
        )
        let store = TraVerseUiStore(
            userDefaults: defaults,
            healthKitWriteBackPort: deniedAdapter
        )

        await store.setHealthKitWriteBackEnabled(true)

        XCTAssertEqual(deniedAuth.requestCount, 1)
        XCTAssertFalse(store.healthKitWriteBack.isEnabled)
        XCTAssertFalse(deniedAdapter.isWriteBackEnabled)
        XCTAssertFalse(defaults.bool(forKey: IosHealthKitWriteBackAdapter.writeBackEnabledDefaultsKey))
        XCTAssertNotNil(store.healthKitWriteBack.statusMessage)

        let unavailableAuth = SpyHealthKitWriteAuthorizationChecker(available: false)
        let unavailableAdapter = IosHealthKitWriteBackAdapter(
            healthKitDirectoryURL: storagePaths.healthKitDirectoryURL,
            writer: writer,
            authorizationChecker: unavailableAuth,
            userDefaults: defaults
        )
        store.attachHealthKitWriteBack(unavailableAdapter)

        await store.setHealthKitWriteBackEnabled(true)

        XCTAssertEqual(unavailableAuth.requestCount, 0)
        XCTAssertFalse(store.healthKitWriteBack.isEnabled)
        XCTAssertNotNil(store.healthKitWriteBack.statusMessage)
    }

    @MainActor
    func testNativeGpsWritesDistanceAnd200PointChunksWithExternalUuidAndZeroFakeCalories() async throws {
        let writer = SpyCyclingWorkoutWriter()
        let auth = SpyHealthKitWriteAuthorizationChecker(
            available: true,
            currentStatus: .notDetermined,
            requestedStatus: .sharingAuthorized
        )
        let adapter = IosHealthKitWriteBackAdapter(
            healthKitDirectoryURL: storagePaths.healthKitDirectoryURL,
            writer: writer,
            authorizationChecker: auth,
            userDefaults: defaults
        )
        let store = TraVerseUiStore(
            userDefaults: defaults,
            healthKitWriteBackPort: adapter
        )

        await store.setHealthKitWriteBackEnabled(true)
        XCTAssertTrue(store.healthKitWriteBack.isEnabled)
        XCTAssertTrue(defaults.bool(forKey: IosHealthKitWriteBackAdapter.writeBackEnabledDefaultsKey))
        XCTAssertEqual(auth.requestCount, 1)

        let rideId = TraVerseUuidV7Generator.generate()
        let record = makeCleanNativeRide(rideId: rideId, sourceProvider: "NATIVE_GPS", pointCount: 450, stepLatDeg: 0.0001)
        let outcome = await adapter.enqueueOrWriteCompletedRide(record)
        XCTAssertEqual(outcome, .written(rideId: rideId))

        let written = await writer.writtenPayloads
        XCTAssertEqual(written.count, 1)
        let payload = try XCTUnwrap(written.first)
        XCTAssertEqual(payload.rideId, rideId)
        XCTAssertEqual(payload.externalUUID, "traverse:native:\(rideId)")
        XCTAssertEqual(payload.routePoints.count, 450)
        XCTAssertGreaterThan(payload.cleanDistanceMeters, 4_500.0)

        let chunks = payload.routePointChunks(chunkSize: 200)
        XCTAssertEqual(chunks.map(\.count), [200, 200, 50])

        // Zero fake calories: verify serialized payload contains no energy/kcal keys.
        let encoded = String(decoding: try JSONEncoder().encode(payload), as: UTF8.self).lowercased()
        XCTAssertFalse(encoded.contains("calorie"))
        XCTAssertFalse(encoded.contains("kcal"))
        XCTAssertFalse(encoded.contains("energy"))

        // Gate 9: redacted descriptions must never expose coordinates, distances, or rideId.
        XCTAssertEqual(payload.description, "CyclingWorkoutWritePayload(<redacted>)")
        XCTAssertFalse(payload.description.contains(rideId))
        XCTAssertEqual(payload.routePoints[0].description, "HealthKitWriteTrackPoint(<redacted>)")
        XCTAssertFalse(outcome.description.contains(rideId))

        // Too-short rides (< 50 m or < 2 points) must be skipped.
        let shortRide = makeCleanNativeRide(pointCount: 2, stepLatDeg: 0.0001) // ~11 m
        let shortOutcome = await adapter.enqueueOrWriteCompletedRide(shortRide)
        XCTAssertEqual(shortOutcome, .skippedTooShortOrInsufficientPoints)

        let singlePointRide = makeCleanNativeRide(pointCount: 1, stepLatDeg: 0.001)
        let singleOutcome = await adapter.enqueueOrWriteCompletedRide(singlePointRide)
        XCTAssertEqual(singleOutcome, .skippedTooShortOrInsufficientPoints)
        let finalCount = await writer.writtenPayloads.count
        XCTAssertEqual(finalCount, 1)
    }

    func testFileImportsAndHealthKitRidesAreNeverWrittenBack() async {
        let writer = SpyCyclingWorkoutWriter()
        let auth = SpyHealthKitWriteAuthorizationChecker(
            available: true,
            currentStatus: .sharingAuthorized,
            requestedStatus: .sharingAuthorized
        )
        let adapter = IosHealthKitWriteBackAdapter(
            healthKitDirectoryURL: storagePaths.healthKitDirectoryURL,
            writer: writer,
            authorizationChecker: auth,
            userDefaults: defaults
        )
        let toggle = await adapter.setWriteBackEnabled(true)
        XCTAssertEqual(toggle, .enabled)

        for provider in ["FILE_IMPORT_FIT", "FILE_IMPORT_GPX", "FILE_IMPORT_TCX", "APPLE_HEALTHKIT"] {
            let record = makeCleanNativeRide(sourceProvider: provider)
            let outcome = await adapter.enqueueOrWriteCompletedRide(record)
            XCTAssertEqual(outcome, .skippedUnsupportedProvider, "Provider \(provider) must never be written back")
        }

        let written = await writer.writtenPayloads
        XCTAssertTrue(written.isEmpty)
    }

    func testQuarantinedMotorizedPointsExcludedFromRouteAndDistance() async throws {
        let writer = SpyCyclingWorkoutWriter()
        let auth = SpyHealthKitWriteAuthorizationChecker(
            available: true,
            currentStatus: .sharingAuthorized,
            requestedStatus: .sharingAuthorized
        )
        let adapter = IosHealthKitWriteBackAdapter(
            healthKitDirectoryURL: storagePaths.healthKitDirectoryURL,
            writer: writer,
            authorizationChecker: auth,
            userDefaults: defaults
        )
        _ = await adapter.setWriteBackEnabled(true)

        let baseMs: Int64 = 1_760_100_000_000
        // 4 clean cycling points (~334 m total) + 3 motorized car points (~3,339 m)
        let cleanFixes = [
            NativeTrackPoint(timestampMs: baseMs, lat: 55.7500, lon: 37.6100, segment: 0),
            NativeTrackPoint(timestampMs: baseMs + 10_000, lat: 55.7510, lon: 37.6100, segment: 0),
            NativeTrackPoint(timestampMs: baseMs + 20_000, lat: 55.7520, lon: 37.6100, segment: 0),
            NativeTrackPoint(timestampMs: baseMs + 30_000, lat: 55.7530, lon: 37.6100, segment: 0),
        ]
        let motorizedFixes = [
            NativeTrackPoint(timestampMs: baseMs + 40_000, lat: 55.7630, lon: 37.6100, segment: 0),
            NativeTrackPoint(timestampMs: baseMs + 50_000, lat: 55.7730, lon: 37.6100, segment: 0),
            NativeTrackPoint(timestampMs: baseMs + 60_000, lat: 55.7830, lon: 37.6100, segment: 0),
        ]
        let allFixes = cleanFixes + motorizedFixes
        let classification = NativeTrackClassification(
            integrityFlag: .trimmedMotorized,
            segments: [
                NativeClassifiedSegment(startIndex: 0, endIndex: 4, classification: .clean, maxSpeedKmh: 24.0, avgGradePct: 0.0, distanceMeters: 334.0),
                NativeClassifiedSegment(startIndex: 4, endIndex: 7, classification: .suspectedMotorized, maxSpeedKmh: 72.0, avgGradePct: 0.0, distanceMeters: 3_339.0),
            ],
            pointDiscarded: [Bool](repeating: false, count: allFixes.count),
            suspectedMotorizedCount: 1,
            teleportBreakCount: 0,
            unverifiedNoTimestampCount: 0
        )

        let rideId = TraVerseUuidV7Generator.generate()
        let record = AtlasMainRideRecord(
            rideId: rideId,
            riderId: TraVerseUuidV7Generator.generate(),
            startedAtMs: baseMs,
            endedAtMs: baseMs + 60_000,
            distanceMeters: 3_673.0,
            startH3Res8: 0x881f1d4817fffff,
            unlockedHexIds: [0x8a1f1d4817fffff],
            res7FilterHexIds: [0x871f1d481ffffff],
            sourceProvider: "NATIVE_GPS",
            integrityFlag: .trimmedMotorized,
            fixes: allFixes,
            classification: classification
        )

        let outcome = await adapter.enqueueOrWriteCompletedRide(record)
        XCTAssertEqual(outcome, .written(rideId: rideId))

        let writtenAfterQuarantine = await writer.writtenPayloads
        let payload = try XCTUnwrap(writtenAfterQuarantine.first)
        XCTAssertEqual(payload.routePoints.count, 4)
        XCTAssertTrue(payload.routePoints.allSatisfy { $0.latDeg <= 55.7531 })
        XCTAssertLessThan(payload.cleanDistanceMeters, 400.0)
        XCTAssertGreaterThan(payload.cleanDistanceMeters, 300.0)
        XCTAssertEqual(payload.endedAtMs, baseMs + 30_000)

        // Fully motorized ride must produce 0 writes.
        let fullyMotorizedClassification = NativeTrackClassification(
            integrityFlag: .trimmedMotorized,
            segments: [
                NativeClassifiedSegment(startIndex: 0, endIndex: motorizedFixes.count, classification: .suspectedMotorized, maxSpeedKmh: 75.0, avgGradePct: 0.0, distanceMeters: 2_200.0),
            ],
            pointDiscarded: [Bool](repeating: false, count: motorizedFixes.count),
            suspectedMotorizedCount: 1,
            teleportBreakCount: 0,
            unverifiedNoTimestampCount: 0
        )
        let fullyMotorizedRecord = AtlasMainRideRecord(
            rideId: TraVerseUuidV7Generator.generate(),
            riderId: TraVerseUuidV7Generator.generate(),
            startedAtMs: baseMs,
            endedAtMs: baseMs + 30_000,
            distanceMeters: 2_200.0,
            startH3Res8: 0x881f1d4817fffff,
            unlockedHexIds: [],
            res7FilterHexIds: [],
            sourceProvider: "NATIVE_GPS",
            integrityFlag: .trimmedMotorized,
            fixes: motorizedFixes,
            classification: fullyMotorizedClassification
        )
        let rejectedOutcome = await adapter.enqueueOrWriteCompletedRide(fullyMotorizedRecord)
        XCTAssertEqual(rejectedOutcome, .skippedTooShortOrInsufficientPoints)
        let totalWrites = await writer.writtenPayloads.count
        XCTAssertEqual(totalWrites, 1)
    }

    func testIdempotencyLedgerPreventsDuplicatesAndExcludesFilesFromBackup() async throws {
        let writer = SpyCyclingWorkoutWriter()
        let auth = SpyHealthKitWriteAuthorizationChecker(
            available: true,
            currentStatus: .sharingAuthorized,
            requestedStatus: .sharingAuthorized
        )
        let adapter = IosHealthKitWriteBackAdapter(
            healthKitDirectoryURL: storagePaths.healthKitDirectoryURL,
            writer: writer,
            authorizationChecker: auth,
            userDefaults: defaults
        )
        _ = await adapter.setWriteBackEnabled(true)

        let rideId = TraVerseUuidV7Generator.generate()
        let record = makeCleanNativeRide(rideId: rideId)

        let first = await adapter.enqueueOrWriteCompletedRide(record)
        let second = await adapter.enqueueOrWriteCompletedRide(record)
        XCTAssertEqual(first, .written(rideId: rideId))
        XCTAssertEqual(second, .skippedAlreadyWritten)

        let ledgerExcluded = try adapter.ledgerFileURL.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup
        XCTAssertEqual(ledgerExcluded, true)

        // Fresh adapter instance reading persisted ledger on disk must still skip the same rideId.
        let reloadedAdapter = IosHealthKitWriteBackAdapter(
            healthKitDirectoryURL: storagePaths.healthKitDirectoryURL,
            writer: writer,
            authorizationChecker: auth,
            userDefaults: defaults
        )
        let third = await reloadedAdapter.enqueueOrWriteCompletedRide(record)
        XCTAssertEqual(third, .skippedAlreadyWritten)

        let writtenCount = await writer.writtenPayloads.count
        XCTAssertEqual(writtenCount, 1)
    }

    func testDatabaseInaccessibleQueuesPendingWriteWithoutBlockingMainSqliteAndFlushesOnUnlock() async throws {
        let writer = SpyCyclingWorkoutWriter()
        let auth = SpyHealthKitWriteAuthorizationChecker(
            available: true,
            currentStatus: .sharingAuthorized,
            requestedStatus: .sharingAuthorized
        )
        let adapter = IosHealthKitWriteBackAdapter(
            healthKitDirectoryURL: storagePaths.healthKitDirectoryURL,
            writer: writer,
            authorizationChecker: auth,
            userDefaults: defaults
        )
        _ = await adapter.setWriteBackEnabled(true)

        // Simulate passcode-locked iPhone (HKError.Code.errorDatabaseInaccessible = code 6 in com.apple.healthkit).
        await writer.setNextError(NSError(domain: "com.apple.healthkit", code: 6))

        let persistence = InMemoryPersistenceForBridge()
        let stubCore = StubNativeCoreForHealthKitDedup()
        let walRecorder = LiveWalRideRecorder(
            walDirectoryURL: storagePaths.walDirectoryURL,
            nativeCore: stubCore
        )
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: persistence,
            riderID: TraVerseUuidV7Generator.generate(),
            nativeCore: stubCore,
            walRecorder: walRecorder,
            healthKitWriteBackPort: adapter
        )

        let rideId = TraVerseUuidV7Generator.generate()
        let baseMs: Int64 = 1_760_200_000_000
        let fixes = [
            NativeTrackPoint(timestampMs: baseMs, lat: 55.7500, lon: 37.6173, segment: 0),
            NativeTrackPoint(timestampMs: baseMs + 5_000, lat: 55.7510, lon: 37.6173, segment: 0),
            NativeTrackPoint(timestampMs: baseMs + 10_000, lat: 55.7520, lon: 37.6173, segment: 0),
        ]
        let recovered = RecoveredWalRide(
            rideId: rideId,
            fixes: fixes,
            unlockedCells: [0x8a1f1d4817fffff],
            startH3Res8: 0x881f1d4817fffff,
            distanceMeters: 222.0,
            startedAtMs: baseMs,
            endedAtMs: baseMs + 10_000,
            segmentCount: 1,
            gapBreakCount: 0,
            droppedCorruptTail: false,
            integrityFlag: .clean
        )

        // Saving to main.sqlite MUST succeed synchronously without blocking or throwing.
        _ = try bridge.persistRecoveredRideSync(recovered, title: "Карманный заезд")
        XCTAssertEqual(persistence.savedRideIDs, [rideId])

        // Wait briefly for the async utility write-back task to queue the locked-DB payload.
        for _ in 0..<40 {
            let pending = await adapter.pendingRideIDs()
            if pending.contains(rideId) { break }
            try await Task.sleep(nanoseconds: 25_000_000)
        }

        let pendingWhileLocked = await adapter.pendingRideIDs()
        XCTAssertEqual(pendingWhileLocked, [rideId])
        let pendingExcluded = try adapter.pendingQueueFileURL.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup
        XCTAssertEqual(pendingExcluded, true)
        let writesWhileLocked = await writer.writtenPayloads.count
        XCTAssertEqual(writesWhileLocked, 0)

        // If user turns toggle OFF before unlock, flush must honor isWriteBackEnabled and write nothing.
        await writer.setNextError(nil)
        _ = await adapter.setWriteBackEnabled(false)
        let flushedWhileOff = await adapter.flushPendingWriteBacks()
        XCTAssertEqual(flushedWhileOff, 0)
        let writesWhileOff = await writer.writtenPayloads.count
        XCTAssertEqual(writesWhileOff, 0)

        // Re-enable toggle (which flushes pending queue cleanly) or explicit flush when unlocked.
        _ = await adapter.setWriteBackEnabled(true)
        let writesAfterUnlock = await writer.writtenPayloads
        XCTAssertEqual(writesAfterUnlock.count, 1)
        XCTAssertEqual(writesAfterUnlock.first?.rideId, rideId)
        XCTAssertEqual(writesAfterUnlock.first?.externalUUID, "traverse:native:\(rideId)")

        let pendingAfterFlush = await adapter.pendingRideIDs()
        XCTAssertTrue(pendingAfterFlush.isEmpty)
        let writtenIds = await adapter.writtenRideIDs()
        XCTAssertTrue(writtenIds.contains(rideId))

        // Second flush is idempotent.
        let flushedAgain = await adapter.flushPendingWriteBacks()
        XCTAssertEqual(flushedAgain, 0)
        let totalWritesAfterSecondFlush = await writer.writtenPayloads.count
        XCTAssertEqual(totalWritesAfterSecondFlush, 1)
    }

    func testImportAdapterSkipsSelfBundleIDsAndNativeExternalUuidBeforeReadingRoute() async throws {
        actor RouteSpyStore: CyclingWorkoutReading {
            private(set) var routeReadIDs: [UUID] = []
            let selfBundleWorkoutID = UUID()
            let uppercaseSelfBundleWorkoutID = UUID()
            let selfExternalUuidWorkoutID = UUID()
            let uppercaseExternalUuidWorkoutID = UUID()
            let thirdPartyEmptyPrefixWorkoutID = UUID()
            let thirdPartyWorkoutID = UUID()

            func authorizedCyclingWorkouts() async throws -> [CyclingWorkout] {
                let samplePoints = [
                    NativeTrackPoint(timestampMs: 1_760_000_000_000, lat: 55.7500, lon: 37.6173),
                    NativeTrackPoint(timestampMs: 1_760_000_010_000, lat: 55.7510, lon: 37.6173),
                ]
                return [
                    CyclingWorkout(
                        id: selfBundleWorkoutID,
                        startMs: 1_760_000_000_000,
                        endMs: 1_760_000_010_000,
                        distance: 150,
                        sourceBundleID: "com.iiiivaska.TraVerse",
                        externalUUID: nil
                    ) { [self] in
                        await self.recordRouteRead(selfBundleWorkoutID)
                        return samplePoints
                    },
                    CyclingWorkout(
                        id: uppercaseSelfBundleWorkoutID,
                        startMs: 1_760_000_020_000,
                        endMs: 1_760_000_030_000,
                        distance: 150,
                        sourceBundleID: "COM.IIIIVASKA.TRAVERSE",
                        externalUUID: nil
                    ) { [self] in
                        await self.recordRouteRead(uppercaseSelfBundleWorkoutID)
                        return samplePoints
                    },
                    CyclingWorkout(
                        id: selfExternalUuidWorkoutID,
                        startMs: 1_760_000_040_000,
                        endMs: 1_760_000_050_000,
                        distance: 150,
                        sourceBundleID: "com.apple.health",
                        externalUUID: "traverse:native:\(TraVerseUuidV7Generator.generate())"
                    ) { [self] in
                        await self.recordRouteRead(selfExternalUuidWorkoutID)
                        return samplePoints
                    },
                    CyclingWorkout(
                        id: uppercaseExternalUuidWorkoutID,
                        startMs: 1_760_000_060_000,
                        endMs: 1_760_000_070_000,
                        distance: 150,
                        sourceBundleID: "com.other.app",
                        externalUUID: "TRAVERSE:NATIVE:\(TraVerseUuidV7Generator.generate())"
                    ) { [self] in
                        await self.recordRouteRead(uppercaseExternalUuidWorkoutID)
                        return samplePoints
                    },
                    CyclingWorkout(
                        id: thirdPartyEmptyPrefixWorkoutID,
                        startMs: 1_760_000_080_000,
                        endMs: 1_760_000_090_000,
                        distance: 150,
                        sourceBundleID: "com.strava.stravaride",
                        externalUUID: "traverse:native:"
                    ) { [self] in
                        await self.recordRouteRead(thirdPartyEmptyPrefixWorkoutID)
                        return samplePoints
                    },
                    CyclingWorkout(
                        id: thirdPartyWorkoutID,
                        startMs: 1_760_000_100_000,
                        endMs: 1_760_000_110_000,
                        distance: 150,
                        sourceBundleID: "com.apple.workout",
                        externalUUID: "apple-watch-workout-123"
                    ) { [self] in
                        await self.recordRouteRead(thirdPartyWorkoutID)
                        return samplePoints
                    },
                ]
            }

            private func recordRouteRead(_ id: UUID) {
                routeReadIDs.append(id)
            }
        }

        let hkStore = RouteSpyStore()
        let storage = RecordingHealthKitStorage()
        let adapter = LiveHealthKitImportAdapter(
            store: hkStore,
            storage: storage,
            nativeCore: StubNativeCoreForHealthKitDedup(),
            riderID: TraVerseUuidV7Generator.generate()
        )

        let result = try await adapter.requestAuthorizationAndImportRides()
        XCTAssertEqual(result.importedRideCount, 2)

        let readIDs = await hkStore.routeReadIDs
        XCTAssertEqual(readIDs, [hkStore.thirdPartyEmptyPrefixWorkoutID, hkStore.thirdPartyWorkoutID])
        XCTAssertFalse(readIDs.contains(hkStore.selfBundleWorkoutID))
        XCTAssertFalse(readIDs.contains(hkStore.uppercaseSelfBundleWorkoutID))
        XCTAssertFalse(readIDs.contains(hkStore.selfExternalUuidWorkoutID))
        XCTAssertFalse(readIDs.contains(hkStore.uppercaseExternalUuidWorkoutID))

        let ingested = await storage.ingestedExternalIDs
        XCTAssertEqual(
            ingested,
            [hkStore.thirdPartyEmptyPrefixWorkoutID.uuidString, hkStore.thirdPartyWorkoutID.uuidString]
        )
    }

    func testFlushReentrancyPreservesConcurrentPendingAndLedgerWritesAndPreventsInFlightDuplicate() async throws {
        actor GatedCyclingWorkoutWriter: CyclingWorkoutWriting {
            private(set) var writtenRideIDs: [String] = []
            private var errorByRideID: [String: Error] = [:]
            private var pausedRideID: String?
            private var pauseEnteredContinuation: CheckedContinuation<Void, Never>?
            private var pauseReleaseContinuation: CheckedContinuation<Void, Never>?
            private var hasEnteredPause = false

            func setError(_ error: Error?, for rideId: String) {
                errorByRideID[rideId] = error
            }

            func armPause(for rideId: String) {
                pausedRideID = rideId
                hasEnteredPause = false
            }

            func waitUntilPaused() async {
                if hasEnteredPause { return }
                await withCheckedContinuation { continuation in
                    pauseEnteredContinuation = continuation
                }
            }

            func resumePausedWrite() {
                pauseReleaseContinuation?.resume()
                pauseReleaseContinuation = nil
            }

            func writeCyclingWorkout(_ payload: CyclingWorkoutWritePayload) async throws {
                if let error = errorByRideID[payload.rideId] {
                    throw error
                }
                if pausedRideID == payload.rideId {
                    pausedRideID = nil
                    hasEnteredPause = true
                    pauseEnteredContinuation?.resume()
                    pauseEnteredContinuation = nil
                    await withCheckedContinuation { continuation in
                        pauseReleaseContinuation = continuation
                    }
                }
                writtenRideIDs.append(payload.rideId)
            }
        }

        let writer = GatedCyclingWorkoutWriter()
        let auth = SpyHealthKitWriteAuthorizationChecker(
            available: true,
            currentStatus: .sharingAuthorized,
            requestedStatus: .sharingAuthorized
        )
        let adapter = IosHealthKitWriteBackAdapter(
            healthKitDirectoryURL: storagePaths.healthKitDirectoryURL,
            writer: writer,
            authorizationChecker: auth,
            userDefaults: defaults
        )
        _ = await adapter.setWriteBackEnabled(true)

        let rideA = TraVerseUuidV7Generator.generate()
        let rideB = TraVerseUuidV7Generator.generate()
        let rideC = TraVerseUuidV7Generator.generate()

        let recordA = makeCleanNativeRide(rideId: rideA)
        let recordB = makeCleanNativeRide(rideId: rideB)
        let recordC = makeCleanNativeRide(rideId: rideC)

        // Seed Ride_A into pending_writeback.json via databaseInaccessible.
        await writer.setError(HealthKitWriteBackError.databaseInaccessible, for: rideA)
        let seededA = await adapter.enqueueOrWriteCompletedRide(recordA)
        XCTAssertEqual(seededA, .queuedLockedDatabase(rideId: rideA))

        // Arm Ride_A to suspend inside flushPendingWriteBacks(), Ride_B to fail locked, Ride_C to succeed.
        await writer.setError(nil, for: rideA)
        await writer.setError(HealthKitWriteBackError.databaseInaccessible, for: rideB)
        await writer.armPause(for: rideA)

        let flushTask = Task {
            await adapter.flushPendingWriteBacks()
        }
        await writer.waitUntilPaused()

        // While flush is suspended on Ride_A:
        // 1. Concurrent write for Ride_A must be rejected as already in-flight.
        let duplicateA = await adapter.enqueueOrWriteCompletedRide(recordA)
        XCTAssertEqual(duplicateA, .skippedAlreadyWritten)

        // 2. Concurrent Ride_B hitting databaseInaccessible must persist to pending_writeback.json.
        let outcomeB = await adapter.enqueueOrWriteCompletedRide(recordB)
        XCTAssertEqual(outcomeB, .queuedLockedDatabase(rideId: rideB))

        // 3. Concurrent Ride_C succeeding must persist to writeback_ledger.json.
        let outcomeC = await adapter.enqueueOrWriteCompletedRide(recordC)
        XCTAssertEqual(outcomeC, .written(rideId: rideC))

        // Resume Ride_A flush and wait for flush completion.
        await writer.resumePausedWrite()
        let flushedCount = await flushTask.value
        XCTAssertEqual(flushedCount, 1)

        // Verify disk state via a fresh adapter: Ride_B is preserved in pending, Ride_C & Ride_A are both in ledger.
        let reloaded = IosHealthKitWriteBackAdapter(
            healthKitDirectoryURL: storagePaths.healthKitDirectoryURL,
            writer: writer,
            authorizationChecker: auth,
            userDefaults: defaults
        )
        let pendingOnDisk = await reloaded.pendingRideIDs()
        let writtenOnDisk = await reloaded.writtenRideIDs()
        XCTAssertEqual(pendingOnDisk, [rideB])
        XCTAssertEqual(writtenOnDisk, Set([rideA, rideC]))

        let writerCalls = await writer.writtenRideIDs
        XCTAssertEqual(writerCalls.filter { $0 == rideA }.count, 1)
        XCTAssertEqual(writerCalls.filter { $0 == rideC }.count, 1)
        XCTAssertFalse(writerCalls.contains(rideB))
    }

    func testFlushStopsImmediatelyWhenWriteBackDisabledDuringMultiItemAwait() async throws {
        actor MultiItemGatedWriter: CyclingWorkoutWriting {
            private(set) var writtenRideIDs: [String] = []
            private var failAllLocked = true
            private var pauseRideID: String?
            private var enteredPause = false
            private var enteredContinuation: CheckedContinuation<Void, Never>?
            private var releaseContinuation: CheckedContinuation<Void, Never>?

            func setFailAllLocked(_ locked: Bool) {
                failAllLocked = locked
            }

            func armPause(for rideId: String) {
                pauseRideID = rideId
                enteredPause = false
            }

            func waitUntilPaused() async {
                if enteredPause { return }
                await withCheckedContinuation { continuation in
                    enteredContinuation = continuation
                }
            }

            func resumePausedWrite() {
                releaseContinuation?.resume()
                releaseContinuation = nil
            }

            func writeCyclingWorkout(_ payload: CyclingWorkoutWritePayload) async throws {
                if failAllLocked {
                    throw HealthKitWriteBackError.databaseInaccessible
                }
                if pauseRideID == payload.rideId {
                    pauseRideID = nil
                    enteredPause = true
                    enteredContinuation?.resume()
                    enteredContinuation = nil
                    await withCheckedContinuation { continuation in
                        releaseContinuation = continuation
                    }
                }
                writtenRideIDs.append(payload.rideId)
            }
        }

        let writer = MultiItemGatedWriter()
        let auth = SpyHealthKitWriteAuthorizationChecker(
            available: true,
            currentStatus: .sharingAuthorized,
            requestedStatus: .sharingAuthorized
        )
        let adapter = IosHealthKitWriteBackAdapter(
            healthKitDirectoryURL: storagePaths.healthKitDirectoryURL,
            writer: writer,
            authorizationChecker: auth,
            userDefaults: defaults
        )
        _ = await adapter.setWriteBackEnabled(true)

        let ride1 = TraVerseUuidV7Generator.generate()
        let ride2 = TraVerseUuidV7Generator.generate()
        let q1 = await adapter.enqueueOrWriteCompletedRide(makeCleanNativeRide(rideId: ride1))
        let q2 = await adapter.enqueueOrWriteCompletedRide(makeCleanNativeRide(rideId: ride2))
        XCTAssertEqual(q1, .queuedLockedDatabase(rideId: ride1))
        XCTAssertEqual(q2, .queuedLockedDatabase(rideId: ride2))

        await writer.setFailAllLocked(false)
        await writer.armPause(for: ride1)

        let flushTask = Task {
            await adapter.flushPendingWriteBacks()
        }
        await writer.waitUntilPaused()

        // User disables write-back while Ride_1 is mid-await.
        let toggleOff = await adapter.setWriteBackEnabled(false)
        XCTAssertEqual(toggleOff, .disabled)

        await writer.resumePausedWrite()
        let flushedCount = await flushTask.value
        XCTAssertEqual(flushedCount, 1)

        // Ride_1 completed and was recorded; Ride_2 must NOT be written and remains queued.
        let writerCalls = await writer.writtenRideIDs
        XCTAssertEqual(writerCalls, [ride1])
        let remainingPending = await adapter.pendingRideIDs()
        XCTAssertEqual(remainingPending, [ride2])
        let writtenLedger = await adapter.writtenRideIDs()
        XCTAssertEqual(writtenLedger, [ride1])
    }
}
