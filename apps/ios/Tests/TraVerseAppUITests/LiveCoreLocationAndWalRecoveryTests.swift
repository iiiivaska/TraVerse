import Compression
import CoreLocation
import Foundation
import SQLite3
import TraVerseAppCore
import XCTest
@testable import TraVerseAppUI

private final class StubBundleWithBackgroundModes: Bundle, @unchecked Sendable {
    private let modes: [String]?

    init(modes: [String]?) {
        self.modes = modes
        super.init()
    }

    override func object(forInfoDictionaryKey key: String) -> Any? {
        if key == "UIBackgroundModes" {
            return modes
        }
        return nil
    }
}

private final class SpyLocationManager: LocationManagerControlling, @unchecked Sendable {
    weak var delegate: CLLocationManagerDelegate?
    var desiredAccuracy: CLLocationAccuracy = 0
    var distanceFilter: CLLocationDistance = 0
    var authorizationStatus: CLAuthorizationStatus
    var accuracyAuthorization: CLAccuracyAuthorization
    private(set) var whenInUseRequests = 0
    private(set) var alwaysRequests = 0
    private(set) var startCalls = 0
    private(set) var stopCalls = 0
    var onStop: (() -> Void)?
    private(set) var configuredAllowsBackground: [Bool] = []

    init(
        authorizationStatus: CLAuthorizationStatus = .authorizedAlways,
        accuracyAuthorization: CLAccuracyAuthorization = .fullAccuracy
    ) {
        self.authorizationStatus = authorizationStatus
        self.accuracyAuthorization = accuracyAuthorization
    }

    func requestWhenInUseAuthorization() { whenInUseRequests += 1 }
    func requestAlwaysAuthorization() { alwaysRequests += 1 }
    func startUpdatingLocation() { startCalls += 1 }
    func stopUpdatingLocation() {
        stopCalls += 1
        onStop?()
    }

    func configureFitnessBackgroundSession(allowsBackgroundUpdates: Bool) {
        desiredAccuracy = kCLLocationAccuracyBest
        distanceFilter = kCLDistanceFilterNone
        configuredAllowsBackground.append(allowsBackgroundUpdates)
    }
}

private actor InMemoryRecoveredRideStore: RecoveredWalRidePersisting {
    private(set) var ridesById: [String: RecoveredWalRide] = [:]
    private(set) var bikeCumulativeDistanceMeters: Double = 0
    private(set) var unlockedCells = Set<UInt64>()

    func hasPersistedRide(rideId: String) async throws -> Bool {
        ridesById[rideId] != nil
    }

    func persistRecoveredRide(_ ride: RecoveredWalRide) async throws {
        guard ridesById[ride.rideId] == nil else { return }
        ridesById[ride.rideId] = ride
        bikeCumulativeDistanceMeters += ride.distanceMeters
        unlockedCells.formUnion(ride.unlockedCells)
    }

    func snapshot() -> (rideCount: Int, bikeDistance: Double, hexCount: Int) {
        (ridesById.count, bikeCumulativeDistanceMeters, unlockedCells.count)
    }
}

private final class RecordingSessionProbe: NativeCoreBridging, @unchecked Sendable {
    struct Frame: Equatable {
        let handle: UInt64
        let timestamp: Int64
    }

    private let lock = NSLock()
    private var nextHandle: UInt64 = 0
    private var storedFrames: [Frame] = []
    private let beforeAppend: @Sendable (NativeTrackPoint) throws -> Void

    init(beforeAppend: @escaping @Sendable (NativeTrackPoint) throws -> Void = { _ in }) {
        self.beforeAppend = beforeAppend
    }

    var frames: [Frame] { lock.withLock { storedFrames } }

    func abiSnapshot() throws -> NativeCoreABISnapshot {
        NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
    }

    func openWal(path: String) throws -> UInt64 {
        lock.withLock {
            nextHandle += 1
            return nextHandle
        }
    }

    func appendWalFix(handle: UInt64, point: NativeTrackPoint) throws {
        try beforeAppend(point)
        lock.withLock { storedFrames.append(Frame(handle: handle, timestamp: point.timestampMs)) }
    }

    func closeWal(handle: UInt64) throws {}
    func close() {}
}

private final class RuntimeFinalizeWalProbe: NativeCoreBridging, @unchecked Sendable {
    enum Event: Equatable { case append(Int64), close, recover }
    private let lock = NSLock()
    private var recorded: [NativeTrackPoint] = []
    private var trace: [Event] = []
    var events: [Event] { lock.withLock { trace } }

    func abiSnapshot() throws -> NativeCoreABISnapshot {
        NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
    }

    func openWal(path: String) throws -> UInt64 {
        try Data().write(to: URL(fileURLWithPath: path))
        return 42
    }

    func appendWalFix(handle: UInt64, point: NativeTrackPoint) throws {
        lock.withLock {
            recorded.append(point)
            trace.append(.append(point.timestampMs))
        }
    }

    func closeWal(handle: UInt64) throws { lock.withLock { trace.append(.close) } }

    func recoverWal(path: String, gapBreakMs: UInt64) throws -> NativeWalRecoveryResult {
        lock.withLock {
            trace.append(.recover)
            return NativeWalRecoveryResult(fixes: recorded, segmentCount: 1)
        }
    }

    func trackToCells(_ points: [NativeTrackPoint], resolution: Int32) throws -> [UInt64] {
        [0x8a283082800ffff]
    }

    func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 {
        0x8828308281fffff
    }

    func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64 {
        0x872830828ffffff
    }

    func close() {}
}

final class LiveCoreLocationAndWalRecoveryTests: XCTestCase {
    private func nativeBridge() throws -> DlopenNativeCoreBridge {
        guard let path = ProcessInfo.processInfo.environment["TRAVERSE_NATIVE_CORE_DYLIB"] else {
            throw XCTSkip("Set TRAVERSE_NATIVE_CORE_DYLIB to run native WAL crash-recovery E2E")
        }
        return try DlopenNativeCoreBridge(libraryPath: path)
    }

    func testBackgroundUpdatesGuardPreventsExceptionWithoutUIBackgroundModesLocation() {
        let missingModesBundle = StubBundleWithBackgroundModes(modes: nil)
        let audioOnlyBundle = StubBundleWithBackgroundModes(modes: ["audio"])
        let locationBundle = StubBundleWithBackgroundModes(modes: ["location", "fetch"])

        XCTAssertFalse(LiveCoreLocationAdapter.hasLocationBackgroundMode(in: missingModesBundle))
        XCTAssertFalse(LiveCoreLocationAdapter.hasLocationBackgroundMode(in: audioOnlyBundle))
        XCTAssertTrue(LiveCoreLocationAdapter.hasLocationBackgroundMode(in: locationBundle))

        // Real CLLocationManager in SwiftPM test host (no UIBackgroundModes) must never crash.
        let hostAdapter = LiveCoreLocationAdapter(bundle: missingModesBundle)
        XCTAssertFalse(hostAdapter.isBackgroundLocationEnabled)
        XCTAssertEqual(hostAdapter.description, "LiveCoreLocationAdapter(<redacted>)")
        XCTAssertEqual(hostAdapter.debugDescription, "LiveCoreLocationAdapter(<redacted>)")
        XCTAssertEqual(String(reflecting: hostAdapter), "LiveCoreLocationAdapter(<redacted>)")

        let spyNoBg = SpyLocationManager(authorizationStatus: .authorizedAlways)
        let adapterNoBg = LiveCoreLocationAdapter(manager: spyNoBg, bundle: missingModesBundle)
        XCTAssertFalse(adapterNoBg.isBackgroundLocationEnabled)
        XCTAssertEqual(spyNoBg.configuredAllowsBackground, [false])
        XCTAssertEqual(spyNoBg.desiredAccuracy, kCLLocationAccuracyBest)

        let spyWithBg = SpyLocationManager(authorizationStatus: .authorizedAlways)
        let adapterWithBg = LiveCoreLocationAdapter(manager: spyWithBg, bundle: locationBundle)
        // INVARIANT: Apple 2.5.4 — background updates stay OFF at init and turn ON only during an active ride session.
        XCTAssertFalse(adapterWithBg.isBackgroundLocationEnabled)
        XCTAssertEqual(spyWithBg.configuredAllowsBackground, [false])

        XCTAssertNoThrow(try adapterWithBg.startBackgroundSession(rideId: TraVerseUuidV7Generator.generate()))
        XCTAssertTrue(adapterWithBg.isBackgroundLocationEnabled)
        XCTAssertEqual(spyWithBg.configuredAllowsBackground, [false, true])

        adapterWithBg.stopBackgroundSession()
        XCTAssertFalse(adapterWithBg.isBackgroundLocationEnabled)
        XCTAssertEqual(spyWithBg.configuredAllowsBackground, [false, true, false])
    }

    func testAuthorizationAndAccuracyMappingAndGracefulPermissionDegradation() throws {
        XCTAssertEqual(LiveCoreLocationAdapter.mapAuthorizationStatus(.notDetermined), .notDetermined)
        XCTAssertEqual(LiveCoreLocationAdapter.mapAuthorizationStatus(.restricted), .restricted)
        XCTAssertEqual(LiveCoreLocationAdapter.mapAuthorizationStatus(.denied), .denied)
        #if os(iOS)
        let whenInUseStatus: CLAuthorizationStatus = .authorizedWhenInUse
        #else
        let whenInUseStatus = try XCTUnwrap(CLAuthorizationStatus(rawValue: 4))
        #endif
        XCTAssertEqual(LiveCoreLocationAdapter.mapAuthorizationStatus(whenInUseStatus), .authorizedWhenInUse)
        XCTAssertEqual(LiveCoreLocationAdapter.mapAuthorizationStatus(.authorizedAlways), .authorizedAlways)
        XCTAssertEqual(LiveCoreLocationAdapter.mapAccuracyAuthorization(.fullAccuracy), .full)
        XCTAssertEqual(LiveCoreLocationAdapter.mapAccuracyAuthorization(.reducedAccuracy), .reduced)

        let notDeterminedManager = SpyLocationManager(authorizationStatus: .notDetermined)
        let notDeterminedAdapter = LiveCoreLocationAdapter(manager: notDeterminedManager, bundle: StubBundleWithBackgroundModes(modes: nil))
        XCTAssertThrowsError(try notDeterminedAdapter.startBackgroundSession(rideId: TraVerseUuidV7Generator.generate())) { error in
            XCTAssertEqual(error as? LiveCoreLocationError, .permissionNotDetermined)
        }
        XCTAssertEqual(notDeterminedManager.whenInUseRequests, 1)
        XCTAssertEqual(notDeterminedManager.startCalls, 0)

        let deniedManager = SpyLocationManager(authorizationStatus: .denied)
        let deniedAdapter = LiveCoreLocationAdapter(manager: deniedManager, bundle: StubBundleWithBackgroundModes(modes: nil))
        XCTAssertThrowsError(try deniedAdapter.startBackgroundSession(rideId: TraVerseUuidV7Generator.generate())) { error in
            XCTAssertEqual(error as? LiveCoreLocationError, .permissionDenied)
        }
        XCTAssertEqual(deniedManager.startCalls, 0)

        let restrictedManager = SpyLocationManager(authorizationStatus: .restricted)
        let restrictedAdapter = LiveCoreLocationAdapter(manager: restrictedManager, bundle: StubBundleWithBackgroundModes(modes: nil))
        XCTAssertThrowsError(try restrictedAdapter.startBackgroundSession(rideId: TraVerseUuidV7Generator.generate())) { error in
            XCTAssertEqual(error as? LiveCoreLocationError, .permissionRestricted)
        }

        let reducedManager = SpyLocationManager(authorizationStatus: whenInUseStatus, accuracyAuthorization: .reducedAccuracy)
        let reducedAdapter = LiveCoreLocationAdapter(manager: reducedManager, bundle: StubBundleWithBackgroundModes(modes: ["location"]))
        XCTAssertTrue(reducedAdapter.isReducedAccuracy)
        reducedAdapter.requestAuthorizationIfNeeded()
        XCTAssertEqual(reducedManager.alwaysRequests, 1)

        // Mid-ride permission revocation stops updates gracefully without crashing
        XCTAssertNoThrow(try reducedAdapter.startBackgroundSession(rideId: TraVerseUuidV7Generator.generate()))
        XCTAssertTrue(reducedAdapter.isUpdatingLocation)
        reducedAdapter.handleAuthorizationChange(status: .denied, accuracy: .reducedAccuracy)
        XCTAssertFalse(reducedAdapter.isUpdatingLocation)
        XCTAssertEqual(reducedManager.stopCalls, 1)
        XCTAssertEqual(reducedAdapter.authorizationStatus, .denied)
    }

    func testFilterRejectsInvalidAccuracyNaNMockAndStationaryDriftBeforeWal() {
        let filter = LiveLocationFixFilter(allowSimulatedLocations: false)
        let baseTs: Int64 = 1_770_000_000_000

        // horizontalAccuracy <= 0
        if case .rejected(let reason) = filter.evaluate(
            latitude: 55.7500, longitude: 37.6000, timestampMs: baseTs,
            altitudeMeters: 150, horizontalAccuracyMeters: -1.0, speedMps: 5.0
        ) {
            XCTAssertEqual(reason, .invalidAccuracy)
        } else {
            XCTFail("Must reject negative horizontalAccuracy")
        }

        if case .rejected(let reason) = filter.evaluate(
            latitude: 55.7500, longitude: 37.6000, timestampMs: baseTs,
            altitudeMeters: 150, horizontalAccuracyMeters: 0.0, speedMps: 5.0
        ) {
            XCTAssertEqual(reason, .invalidAccuracy)
        } else {
            XCTFail("Must reject zero horizontalAccuracy")
        }

        // horizontalAccuracy > 50m (and > 40m ADR-003 threshold)
        if case .rejected(let reason) = filter.evaluate(
            latitude: 55.7500, longitude: 37.6000, timestampMs: baseTs,
            altitudeMeters: 150, horizontalAccuracyMeters: 55.0, speedMps: 5.0
        ) {
            XCTAssertEqual(reason, .lowAccuracy)
        } else {
            XCTFail("Must reject > 50m horizontalAccuracy")
        }

        // NaN coordinate & NaN accuracy
        if case .rejected(let reason) = filter.evaluate(
            latitude: .nan, longitude: 37.6000, timestampMs: baseTs,
            altitudeMeters: 150, horizontalAccuracyMeters: 5.0, speedMps: 5.0
        ) {
            XCTAssertEqual(reason, .invalidCoordinate)
        } else {
            XCTFail("Must reject NaN latitude")
        }

        if case .rejected(let reason) = filter.evaluate(
            latitude: 55.7500, longitude: 37.6000, timestampMs: baseTs,
            altitudeMeters: 150, horizontalAccuracyMeters: .nan, speedMps: 5.0
        ) {
            XCTAssertEqual(reason, .invalidAccuracy)
        } else {
            XCTFail("Must reject NaN horizontalAccuracy")
        }

        // Mock / simulated location rejected by default
        if case .rejected(let reason) = filter.evaluate(
            latitude: 55.7500, longitude: 37.6000, timestampMs: baseTs,
            altitudeMeters: 150, horizontalAccuracyMeters: 5.0, speedMps: 5.0,
            isSimulated: true
        ) {
            XCTAssertEqual(reason, .simulatedLocation)
        } else {
            XCTFail("Must reject simulated location when allowSimulatedLocations == false")
        }

        // Valid anchor accepted
        if case .accepted(let first) = filter.evaluate(
            latitude: 55.7500, longitude: 37.6000, timestampMs: baseTs,
            altitudeMeters: 150, horizontalAccuracyMeters: 6.0, speedMps: 0.2
        ) {
            XCTAssertEqual(first.timestampMs, baseTs)
        } else {
            XCTFail("First valid point must be accepted")
        }

        // Stationary drift (< 15 m at near-zero speed) rejected
        if case .rejected(let reason) = filter.evaluate(
            latitude: 55.75003, longitude: 37.60003, timestampMs: baseTs + 1_000,
            altitudeMeters: 150, horizontalAccuracyMeters: 8.0, speedMps: 0.1
        ) {
            XCTAssertEqual(reason, .stationaryDrift)
        } else {
            XCTFail("Stationary jitter inside 15 m radius must be rejected")
        }

        // Real cycling movement (> 15 m or speed >= 0.5 m/s) accepted
        if case .accepted(let moving) = filter.evaluate(
            latitude: 55.7502, longitude: 37.6000, timestampMs: baseTs + 2_000,
            altitudeMeters: 150, horizontalAccuracyMeters: 6.0, speedMps: 6.2
        ) {
            XCTAssertEqual(moving.timestampMs, baseTs + 2_000)
        } else {
            XCTFail("Valid moving point must be accepted")
        }
    }

    @MainActor
    func testFinishFailuresPreserveSelectedBikeAcrossColdWalRecovery() async throws {
        let core = try nativeBridge()
        enum Finish { case normal, unreadableWal, rejectedInsert, legacy }
        for scenario in [Finish.normal, .unreadableWal, .rejectedInsert, .legacy] {
            let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
            defer { try? FileManager.default.removeItem(at: root) }
            try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
            let db = root.appendingPathComponent("main.sqlite")
            let directory = root.appendingPathComponent("wal")
            let primary = PersistedBike(name: "Bike A")
            let selected = PersistedBike(name: "Bike B", isDefault: false)
            let expected = scenario == .legacy ? primary : selected
            let other = scenario == .legacy ? selected : primary
            let rider = TraVerseUuidV7Generator.generate()
            let ride = TraVerseUuidV7Generator.generate()
            let store = try SqliteAtlasMainStore(mainSqliteURL: db)
            try store.saveBikeSync(primary)
            try store.saveBikeSync(selected)
            for bike in [primary, selected] {
                try store.saveMaintenanceScheduleSync(PersistedMaintenanceSchedule(
                    bikeId: bike.id, componentName: "\(bike.name) Chain", intervalMeters: 500_000,
                    lastServicedAtMs: 1_760_000_000_000,
                    lastServicedOdometerMeters: bike.id == selected.id ? -424_999 : -499_000
                ))
            }

            func makeUi(_ bridge: TraVerseLiveRuntimeBridge) -> TraVerseUiStore {
                let ui = TraVerseUiStore(
                    initialRoute: .rideHudActiveSunlight, intentForwarder: bridge,
                    atlasMap: .liveEmpty, activeRide: .liveEmpty
                )
                bridge.attach(store: ui)
                ui.onSelectActiveGarageBike = { bridge.setSelectedBikeId($0) }
                ui.onLoadSmartGarageForBike = { bridge.loadSmartGarageData(forBikeId: $0) }
                ui.onStampMaintenanceAlertCycleTokens = { bridge.stampMaintenanceAlertCycleTokens($0) }
                ui.applyGarageBikes(bridge.persistedBikesWithMileageSnapshot())
                ui.selectGarageBike(id: primary.id)
                return ui
            }

            func checkSummary(_ ui: TraVerseUiStore) throws {
                XCTAssertEqual(ui.postRide.completedRideId, ride)
                XCTAssertEqual(ui.bikeGarage.selectedBikeId, primary.id)
                XCTAssertEqual(ui.postRide.selectedBikeId, expected.id)
                let banner = try XCTUnwrap(ui.postRide.overdueMaintenanceMessage)
                XCTAssertTrue(banner.contains("\(expected.name) Chain"))
                XCTAssertFalse(banner.contains("\(other.name) Chain"))
            }
            var handle: OpaquePointer?
            XCTAssertEqual(sqlite3_open(db.path, &handle), SQLITE_OK)
            let sql = try XCTUnwrap(handle)
            defer { sqlite3_close(sql) }
            XCTAssertEqual(sqlite3_exec(sql, """
                CREATE TABLE commits (ride TEXT);
                CREATE TRIGGER count_commits AFTER INSERT ON rides
                BEGIN INSERT INTO commits VALUES (NEW.id); END;
                """, nil, nil, nil), SQLITE_OK)

            let wal = LiveWalRideRecorder(walDirectoryURL: directory, nativeCore: core)
            let bridge = TraVerseLiveRuntimeBridge(persistence: store, riderID: rider, nativeCore: core, walRecorder: wal)
            let ui = makeUi(bridge)
            ui.selectGarageBike(id: selected.id)
            let location = LiveCoreLocationAdapter(
                manager: SpyLocationManager(), walRecorder: wal,
                bikeIdForNewRide: { bridge.selectedBikeIdSnapshot() }
            )
            if scenario == .legacy {
                try wal.openSession(rideId: ride)
            } else {
                try location.startBackgroundSession(rideId: ride)
                XCTAssertTrue(bridge.startRide(title: nil))
                ui.selectGarageBike(id: primary.id)
            }
            for i in 0...20 {
                try wal.appendFix(NativeTrackPoint(
                    timestampMs: 1_760_000_000_000 + Int64(i) * 1_000,
                    lat: 55.7558, lon: 37.6173 + 0.0001 * Double(i), segment: 0
                ))
            }
            let url = wal.walFileURL(for: ride)
            switch scenario {
            case .normal:
                ui.activeRide.phase = .recording
                XCTAssertEqual(bridge.finalizeActiveRideFromWal()?.rideId, ride)
                for _ in 0..<50 where ui.postRide.completedRideId != ride { await Task.yield() }
                try checkSummary(ui)
            case .legacy:
                wal.closeActiveSession()
            case .unreadableWal:
                let mode = try XCTUnwrap(FileManager.default.attributesOfItem(atPath: url.path)[.posixPermissions])
                try FileManager.default.setAttributes([.posixPermissions: 0], ofItemAtPath: url.path)
                XCTAssertThrowsError(try Data(contentsOf: url))
                XCTAssertNil(bridge.finalizeActiveRideFromWal())
                try FileManager.default.setAttributes([.posixPermissions: mode], ofItemAtPath: url.path)
            case .rejectedInsert:
                XCTAssertEqual(sqlite3_exec(sql, """
                    CREATE TRIGGER reject_ride BEFORE INSERT ON rides
                    BEGIN SELECT RAISE(ABORT, 'synthetic write failure'); END;
                    """, nil, nil, nil), SQLITE_OK)
                XCTAssertNil(bridge.finalizeActiveRideFromWal())
                XCTAssertEqual(sqlite3_exec(sql, "DROP TRIGGER reject_ride", nil, nil, nil), SQLITE_OK)
            }
            location.stopBackgroundSession()
            if scenario != .normal {
                XCTAssertTrue(try store.allRideSummariesSync().isEmpty)
                XCTAssertEqual(wal.discoverPendingWalRideIDs(), [ride])
            }
            store.close()

            for pass in 0...1 {
                let fresh = try SqliteAtlasMainStore(mainSqliteURL: db)
                defer { fresh.close() }
                let recorder = LiveWalRideRecorder(walDirectoryURL: directory, nativeCore: core)
                let cold = TraVerseLiveRuntimeBridge(persistence: fresh, riderID: rider, nativeCore: core, walRecorder: recorder)
                try cold.loadPersistedState()
                let recoveredUi = makeUi(cold)
                // Model a second crash between commit and unlink in the INSERT failure case.
                let remove = scenario != .rejectedInsert || pass == 1
                let restored = try await recorder.recoverPendingRides(into: cold, removeWalAfterPersist: remove)
                XCTAssertEqual(restored.map(\.rideId), pass == 0 && scenario != .normal ? [ride] : [])
                if let recovered = restored.first {
                    XCTAssertEqual(recovered.bikeId, scenario == .legacy ? nil : selected.id)
                    cold.applyRecoveredRideSummary(recovered, to: recoveredUi)
                    try checkSummary(recoveredUi)
                }
                let rows = try fresh.allRideSummariesSync()
                XCTAssertEqual(rows.map(\.id), [ride])
                let row = try XCTUnwrap(rows.first)
                XCTAssertEqual(row.bikeId, expected.id, "\(scenario), pass \(pass)")
                XCTAssertGreaterThan(row.distanceMeters, 0)
                let bikes = try fresh.listBikesWithMileageSync()
                XCTAssertEqual(bikes.count, 2)
                for bike in bikes {
                    XCTAssertEqual(bike.totalDistanceMeters, bike.id == expected.id ? row.distanceMeters : 0, accuracy: 0.001)
                }
                let expectedTokens = try fresh.listMaintenanceScheduleMetaSync(bikeId: expected.id).compactMap(\.lastAlertedCycleToken)
                let unexpectedTokens = try fresh.listMaintenanceScheduleMetaSync(bikeId: other.id).compactMap(\.lastAlertedCycleToken)
                XCTAssertEqual(expectedTokens.count, 1)
                XCTAssertTrue(unexpectedTokens.isEmpty)
                var count: OpaquePointer?
                XCTAssertEqual(sqlite3_prepare_v2(sql, "SELECT COUNT(*) FROM commits", -1, &count, nil), SQLITE_OK)
                defer { sqlite3_finalize(count) }
                XCTAssertEqual(sqlite3_step(count), SQLITE_ROW)
                XCTAssertEqual(sqlite3_column_int(count, 0), 1)
            }
            XCTAssertTrue(try FileManager.default.contentsOfDirectory(atPath: directory.path).isEmpty)
        }
    }

    @MainActor
    func testRecoveredSummaryWithoutConfirmedBikeKeepsGarageSelection() {
        let ui = TraVerseUiStore(initialRoute: .mapHomeDefault)
        let primary = PersistedBike(name: "Bike A")
        let current = PersistedBike(name: "Bike B", isDefault: false)
        ui.applyGarageBikes([primary, current].map {
            PersistedBikeWithMileage(bike: $0, totalDistanceMeters: 0, rideCount: 0)
        })
        ui.selectGarageBike(id: current.id)
        let ride = RecoveredWalRide(
            rideId: TraVerseUuidV7Generator.generate(),
            fixes: [],
            unlockedCells: [],
            startH3Res8: 0,
            distanceMeters: 0,
            startedAtMs: 0,
            endedAtMs: 0,
            segmentCount: 0,
            gapBreakCount: 0,
            droppedCorruptTail: false,
            integrityFlag: .clean
        )
        ui.applyRecoveredWalRide(ride)
        XCTAssertEqual(ui.postRide.completedRideId, ride.rideId)
        XCTAssertEqual(ui.postRide.selectedBikeId, current.id)
    }

    func testOneHzWalCrashRecoveryE2ERecoversRideAndHexesIdempotentlyWithoutDuplicates() async throws {
        let core = try nativeBridge()
        let baseDir = FileManager.default.temporaryDirectory.appendingPathComponent("tv-ios-wal-e2e-\(UUID().uuidString)")
        let walDir = baseDir.appendingPathComponent("wal", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: baseDir) }

        let rideId = TraVerseUuidV7Generator.generate()
        let spyManager = SpyLocationManager(authorizationStatus: .authorizedAlways, accuracyAuthorization: .fullAccuracy)
        let firstRecorder = LiveWalRideRecorder(walDirectoryURL: walDir, nativeCore: core)
        let adapter = LiveCoreLocationAdapter(
            manager: spyManager,
            bundle: StubBundleWithBackgroundModes(modes: ["location"]),
            filter: LiveLocationFixFilter(allowSimulatedLocations: false),
            walRecorder: firstRecorder
        )

        try adapter.startBackgroundSession(rideId: rideId)
        let baseTs: Int64 = 1_770_000_000_000
        let cosLat = cos(55.7500 * .pi / 180.0)
        let stepLon = 7.0 / (111_320.0 * cosLat) // ~25.2 km/h cycling at 1 Hz

        // Record 40 valid 1Hz fixes interspersed with invalid/noisy/stationary points
        for sec in 0..<40 {
            let loc = CLLocation(
                coordinate: CLLocationCoordinate2D(latitude: 55.7500, longitude: 37.6000 + Double(sec) * stepLon),
                altitude: 145.0,
                horizontalAccuracy: 5.0,
                verticalAccuracy: 4.0,
                course: 90.0,
                speed: 7.0,
                timestamp: Date(timeIntervalSince1970: Double(baseTs + Int64(sec) * 1_000) / 1_000.0)
            )
            if case .rejected(let reason) = adapter.ingestLocation(loc) {
                XCTFail("Valid 1Hz fix #\(sec) unexpectedly rejected: \(reason)")
            }
            if sec == 10 {
                let badAccuracy = CLLocation(
                    coordinate: CLLocationCoordinate2D(latitude: 55.7500, longitude: 37.6050),
                    altitude: 145.0,
                    horizontalAccuracy: 75.0,
                    verticalAccuracy: 4.0,
                    course: 90.0,
                    speed: 7.0,
                    timestamp: Date(timeIntervalSince1970: Double(baseTs + 10_500) / 1_000.0)
                )
                if case .accepted = adapter.ingestLocation(badAccuracy) {
                    XCTFail("Fix with horizontalAccuracy=75m must never enter WAL")
                }
            }
        }

        // Simulate abrupt crash WITHOUT finishRide: release fd/inode lock leaving durable WAL on disk,
        // and append a torn 19-byte partial frame simulating power loss mid-write.
        firstRecorder.closeActiveSession()
        let walFile = firstRecorder.walFileURL(for: rideId)
        XCTAssertTrue(FileManager.default.fileExists(atPath: walFile.path))
        let handle = try FileHandle(forUpdating: walFile)
        try handle.seekToEnd()
        try handle.write(contentsOf: Data(repeating: 0xAA, count: 19))
        try handle.close()

        // Cold restart #1: brand-new recorder discovers WAL, recovers Ride/Track/Hexes with 0 lost points
        let persistedStore = InMemoryRecoveredRideStore()
        let restartedRecorder1 = LiveWalRideRecorder(walDirectoryURL: walDir, nativeCore: core)
        XCTAssertEqual(restartedRecorder1.discoverPendingWalRideIDs(), [rideId])

        let recoveredFirst = try await restartedRecorder1.recoverPendingRides(
            into: persistedStore,
            removeWalAfterPersist: false // Simulate second crash right before WAL unlink!
        )
        XCTAssertEqual(recoveredFirst.count, 1)
        let ride = try XCTUnwrap(recoveredFirst.first)
        XCTAssertEqual(ride.rideId, rideId)
        XCTAssertEqual(ride.fixes.count, 40)
        XCTAssertTrue(ride.droppedCorruptTail)
        XCTAssertEqual(ride.integrityFlag, .clean)
        XCTAssertGreaterThanOrEqual(ride.unlockedCells.count, 2)
        XCTAssertGreaterThan(ride.distanceMeters, 250.0)
        XCTAssertEqual(ride.startH3Res8, try core.latLngToCell(lat: 55.7500, lon: 37.6000, resolution: 8))

        let snapAfterFirst = await persistedStore.snapshot()
        XCTAssertEqual(snapAfterFirst.rideCount, 1)
        XCTAssertEqual(snapAfterFirst.bikeDistance, ride.distanceMeters, accuracy: 0.01)
        XCTAssertEqual(snapAfterFirst.hexCount, ride.unlockedCells.count)

        // Cold restart #2 with the exact same WAL still present on disk: must NOT duplicate Ride or double Bike mileage!
        let restartedRecorder2 = LiveWalRideRecorder(walDirectoryURL: walDir, nativeCore: core)
        let recoveredSecond = try await restartedRecorder2.recoverPendingRides(
            into: persistedStore,
            removeWalAfterPersist: true
        )
        XCTAssertTrue(recoveredSecond.isEmpty)
        XCTAssertFalse(FileManager.default.fileExists(atPath: walFile.path))

        let snapAfterSecond = await persistedStore.snapshot()
        XCTAssertEqual(snapAfterSecond.rideCount, 1)
        XCTAssertEqual(snapAfterSecond.bikeDistance, snapAfterFirst.bikeDistance, accuracy: 0.001)
        XCTAssertEqual(snapAfterSecond.hexCount, snapAfterFirst.hexCount)
    }

    @MainActor
    func testUiStoreSurfacesPermissionDenialAndRecoveredWalRideSummary() throws {
        let baseDir = FileManager.default.temporaryDirectory.appendingPathComponent("tv-ios-store-gps-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: baseDir) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: baseDir)
        let spyManager = SpyLocationManager(authorizationStatus: .denied, accuracyAuthorization: .reducedAccuracy)
        let adapter = LiveCoreLocationAdapter(manager: spyManager, bundle: StubBundleWithBackgroundModes(modes: nil))

        struct StubCore: NativeCoreBridging {
            func abiSnapshot() throws -> NativeCoreABISnapshot {
                NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
            }
            func close() {}
        }
        struct StubHk: HealthKitPort { func purgeAllHealthKitData() {} }
        struct StubRc: RevenueCatEntitlementPort { func fetchRemoteCustomerIdIfOnline() async -> String? { nil } }
        struct StubRedactor: RedactorPort { func redactMessage(_ raw: String) -> String { raw } }
        final class StubScreen: AtlasMapScreenPort, ActiveRideHudScreenPort, PostRideSummaryScreenPort,
            BulkImportScreenPort, PrivacyZoneScreenPort, BikeGarageScreenPort, PaywallScreenPort, @unchecked Sendable {
            let screenIdentifier = "Stub"
            let isCleared = false
            func clear() {}
            func loadAtlas() {}
            func refreshTerritory() {}
            func clearRoute() {}
            func pauseRide() {}
            func resumeRide() {}
            func finishRide() {}
            func confirmExport() {}
            func clearExportPreview() {}
            func cancelImport() {}
            func reset() {}
            func loadZones() {}
            func loadGarage() {}
            func recalculateMileage() {}
            func load(isRideActive: Bool) {}
            func refreshEntitlement(isRideActive: Bool) {}
            func restorePurchases() {}
        }
        let s = StubScreen()
        let graph = try TraVerseAppGraph(
            storagePaths: paths,
            nativeCore: StubCore(),
            locationSession: adapter,
            healthKit: StubHk(),
            entitlements: StubRc(),
            redactor: StubRedactor(),
            screens: PresentationScreenBundle(
                atlasMap: s, activeRideHud: s, postRideSummary: s,
                bulkImport: s, privacyZone: s, bikeGarage: s, paywall: s
            )
        )
        defer { graph.close() }

        let store = TraVerseUiStore(appGraph: graph, initialRoute: .mapHomeDefault)
        store.startQuestRide(questTitle: "Утренний круг")
        XCTAssertEqual(store.currentRoute, .mapHomeDefault)
        XCTAssertEqual(store.atlasMap.locationAuthorization, .denied)
        XCTAssertNotNil(store.atlasMap.errorMessage)

        let recovered = RecoveredWalRide(
            rideId: TraVerseUuidV7Generator.generate(),
            fixes: [NativeTrackPoint(timestampMs: 1_000, lat: 55.75, lon: 37.60)],
            unlockedCells: [0x8a11aa630007fff, 0x8a11aa630017fff],
            startH3Res8: 0x8811aa6301fffff,
            distanceMeters: 2_400.0,
            startedAtMs: 1_000,
            endedAtMs: 400_000,
            segmentCount: 1,
            gapBreakCount: 0,
            droppedCorruptTail: false,
            integrityFlag: .clean
        )
        store.applyRecoveredWalRide(recovered)
        XCTAssertEqual(store.postRide.acceptedDistanceKm, "2.4")
        XCTAssertEqual(store.postRide.acceptedHexCount, 2)
        XCTAssertEqual(store.postRide.integrity, .clean)
        XCTAssertEqual(recovered.debugDescription, "RecoveredWalRide(<redacted>)")
        XCTAssertEqual(String(reflecting: recovered), "RecoveredWalRide(<redacted>)")

        // [P2] Quarantined segment count must reflect suspectedMotorizedCount, not total segmentCount.
        let quarantined = RecoveredWalRide(
            rideId: TraVerseUuidV7Generator.generate(),
            fixes: [NativeTrackPoint(timestampMs: 1_000, lat: 55.75, lon: 37.60)],
            unlockedCells: [0x8a11aa630007fff],
            startH3Res8: 0x8811aa6301fffff,
            distanceMeters: 4_800.0,
            startedAtMs: 1_000,
            endedAtMs: 600_000,
            segmentCount: 4,
            gapBreakCount: 1,
            droppedCorruptTail: false,
            integrityFlag: .trimmedMotorized,
            suspectedMotorizedCount: 1
        )
        store.applyRecoveredWalRide(quarantined)
        XCTAssertEqual(store.postRide.integrity, .trimmedMotorized)
        XCTAssertEqual(store.postRide.quarantinedSegmentCount, 1)
        XCTAssertTrue(store.postRide.canOverrideDescent)
    }

    @MainActor
    func testRuntimeFinalizeDrainsAdmittedBatchBeforeCloseAndPreservesRetry() async throws {
        let manager = CLLocationManager()
        let first: Int64 = 1_770_000_000_000
        let last = first + 1_000
        func location(_ timestamp: Int64, longitude: Double) -> CLLocation {
            CLLocation(
                coordinate: CLLocationCoordinate2D(latitude: 55.75, longitude: longitude),
                altitude: 145, horizontalAccuracy: 5, verticalAccuracy: 4,
                course: 90, speed: 6.5, timestamp: Date(timeIntervalSince1970: Double(timestamp) / 1_000)
            )
        }

        for (attached, rejectSave) in [(false, false), (true, false), (true, true)] {
            let directory = FileManager.default.temporaryDirectory.appendingPathComponent("tv-runtime-finalize-\(UUID().uuidString)")
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            defer { try? FileManager.default.removeItem(at: directory) }
            let db = directory.appendingPathComponent("main.sqlite")
            let store = try SqliteAtlasMainStore(mainSqliteURL: db)
            defer { store.close() }
            func exec(_ sql: String) throws {
                try SqliteAtlasMainStore.withReadWriteDatabase(at: db) { db in
                    guard sqlite3_exec(db, sql, nil, nil, nil) == SQLITE_OK else {
                        throw CocoaError(.fileWriteUnknown)
                    }
                }
            }
            if rejectSave {
                try exec("""
                    CREATE TRIGGER reject_test_ride BEFORE INSERT ON rides
                    BEGIN SELECT RAISE(ABORT, 'fixture save'); END
                    """)
            }
            let accepted = DispatchSemaphore(value: 0)
            let release = DispatchSemaphore(value: 0)
            let probe = RuntimeFinalizeWalProbe()
            let recorder = LiveWalRideRecorder(walDirectoryURL: directory, nativeCore: probe)
            let adapter = LiveCoreLocationAdapter(
                manager: SpyLocationManager(), walRecorder: recorder,
                onAcceptedFix: { point in
                    guard point.timestampMs == first else { return }
                    accepted.signal()
                    _ = release.wait(timeout: .now() + 10)
                }
            )
            let bridge = TraVerseLiveRuntimeBridge(
                persistence: store, riderID: TraVerseUuidV7Generator.generate(),
                nativeCore: probe, walRecorder: recorder, pauseController: attached ? adapter : nil
            )
            let id = TraVerseUuidV7Generator.generate()
            try adapter.startBackgroundSession(rideId: id)
            defer { adapter.stopBackgroundSession() }
            defer { release.signal() }
            let walURL = recorder.walFileURL(for: id)
            adapter.locationManager(manager, didUpdateLocations: [location(first, longitude: 37.60)])
            XCTAssertEqual(accepted.wait(timeout: .now() + 5), .success)
            adapter.locationManager(manager, didUpdateLocations: [location(last, longitude: 37.6001)])

            if !attached {
                // The old direct path can close and recover while the second admitted batch is still queued.
                XCTAssertEqual(bridge.finalizeActiveRideFromWal()?.endedAtMs, first)
                XCTAssertEqual(probe.events, [.append(first), .close, .recover])
                release.signal()
                adapter.flushWalQueue()
                continue
            }

            let finish = Task.detached { bridge.finalizeActiveRideFromWal() }
            for _ in 0..<500 where adapter.isUpdatingLocation {
                try await Task.sleep(nanoseconds: 2_000_000)
            }
            XCTAssertFalse(adapter.isUpdatingLocation)
            XCTAssertEqual(probe.events, [.append(first)])
            XCTAssertNil(bridge.finalizeActiveRideFromWal())
            release.signal()
            let recovered = await finish.value
            XCTAssertEqual(probe.events, [.append(first), .append(last), .close, .recover])
            if rejectSave {
                XCTAssertNil(recovered)
                XCTAssertFalse(try store.hasPersistedRideSync(rideId: id))
                XCTAssertTrue(FileManager.default.fileExists(atPath: walURL.path))
                try exec("DROP TRIGGER reject_test_ride")
                let retry = try await recorder.recoverPendingRides(into: bridge)
                XCTAssertEqual(retry.map(\.endedAtMs), [last])
                let replay = try await recorder.recoverPendingRides(into: bridge)
                XCTAssertTrue(replay.isEmpty)
            } else {
                XCTAssertEqual(recovered?.endedAtMs, last)
            }
            XCTAssertEqual(try store.rideByIdSync(rideId: id)?.endedAtMs, last)
            XCTAssertFalse(FileManager.default.fileExists(atPath: walURL.path))

            // A captured generation must not close or unlink a reopened WAL of the same ride ID.
            try adapter.startBackgroundSession(rideId: id)
            guard case .active(let superseded) = adapter.claimWalFinalization() else {
                return XCTFail("Expected the reopened session to be active")
            }
            adapter.stopBackgroundSession()
            try adapter.startBackgroundSession(rideId: id)
            let beforeStale = probe.events
            XCTAssertThrowsError(try adapter.recoverFinalizingWal(superseded))
            adapter.completeWalFinalization(superseded, removeWal: true)
            XCTAssertEqual(probe.events, beforeStale)
            XCTAssertEqual(recorder.currentRideId, id)
            XCTAssertTrue(FileManager.default.fileExists(atPath: walURL.path))
        }
    }

    @MainActor
    func testFinishAfterPermissionRevocationExitsFinalizingAndRetainsRideWal() async throws {
        struct TestHealthKit: HealthKitPort { func purgeAllHealthKitData() {} }
        struct TestEntitlements: RevenueCatEntitlementPort {
            func fetchRemoteCustomerIdIfOnline() async -> String? { nil }
        }
        struct TestRedactor: RedactorPort { func redactMessage(_ raw: String) -> String { "" } }

        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("tv-paused-finish-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: directory) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: directory)
        let persistence = try SqliteAtlasMainStore(mainSqliteURL: paths.mainSqliteURL)
        defer { persistence.close() }
        let probe = RuntimeFinalizeWalProbe()
        let recorder = LiveWalRideRecorder(walDirectoryURL: directory.appendingPathComponent("wal"), nativeCore: probe)
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: persistence, riderID: TraVerseUuidV7Generator.generate(),
            nativeCore: probe, walRecorder: recorder
        )
        let manager = SpyLocationManager(authorizationStatus: .notDetermined)
        let adapter = LiveCoreLocationAdapter(
            manager: manager, bundle: StubBundleWithBackgroundModes(modes: nil), walRecorder: recorder,
            onAuthorizationChange: { [weak bridge] status, accuracy in
                bridge?.notifyAuthorizationChanged(status, accuracy: accuracy)
            }
        )
        bridge.attachPauseController(adapter)
        let graph = try TraVerseAppGraph(
            storagePaths: paths, nativeCore: probe, locationSession: adapter,
            healthKit: TestHealthKit(), entitlements: TestEntitlements(), redactor: TestRedactor(),
            screens: bridge.makeScreenBundle()
        )
        defer { graph.close() }
        let store = TraVerseUiStore(appGraph: graph, initialRoute: .mapHomeDefault, intentForwarder: bridge)
        bridge.attach(store: store)

        manager.authorizationStatus = .authorizedAlways
        adapter.handleAuthorizationChange(status: .authorizedAlways, accuracy: .fullAccuracy)
        store.startQuestRide(questTitle: "Synthetic")
        XCTAssertEqual(store.activeRide.phase, .recording)
        let rideId = try XCTUnwrap(recorder.currentRideId)
        let wal = recorder.walFileURL(for: rideId)
        let locationManager = CLLocationManager()
        let first: Int64 = 1_770_000_000_000
        let last = first + 1_000
        for (timestamp, longitude) in [(first, 37.60), (last, 37.6001)] {
            let point = CLLocation(
                coordinate: CLLocationCoordinate2D(latitude: 55.75, longitude: longitude),
                altitude: 145, horizontalAccuracy: 5, verticalAccuracy: 4, course: 90, speed: 6.5,
                timestamp: Date(timeIntervalSince1970: Double(timestamp) / 1_000)
            )
            adapter.locationManager(locationManager, didUpdateLocations: [point])
        }
        adapter.flushWalQueue()
        XCTAssertEqual(probe.events, [.append(first), .append(last)])

        manager.authorizationStatus = .denied
        adapter.handleAuthorizationChange(status: .denied, accuracy: .fullAccuracy)
        for _ in 0..<100 where store.activeRide.phase != .paused { await Task.yield() }
        XCTAssertEqual(store.activeRide.phase, .paused)
        XCTAssertNil(recorder.currentRideId)
        XCTAssertEqual(probe.events, [.append(first), .append(last), .close])
        XCTAssertTrue(FileManager.default.fileExists(atPath: wal.path))

        store.finishActiveRide()
        XCTAssertEqual(store.activeRide.phase, .finalizing)
        graph.activeRideHud.finishRide()
        XCTAssertEqual(store.activeRide.phase, .finalizing)
        for _ in 0..<100 where store.activeRide.phase == .finalizing { await Task.yield() }
        XCTAssertEqual(store.activeRide.phase, .idle)
        let error = try XCTUnwrap(store.activeRide.errorMessage)
        XCTAssertTrue(error.contains("WAL сохранён для восстановления"))
        graph.activeRideHud.finishRide()
        await Task.yield()
        XCTAssertEqual(store.activeRide.errorMessage, error)
        XCTAssertNil(store.activeRide.completedRideId)
        XCTAssertFalse(try persistence.hasPersistedRideSync(rideId: rideId))
        XCTAssertEqual(recorder.discoverPendingWalRideIDs(), [rideId])
        XCTAssertEqual(probe.events, [.append(first), .append(last), .close])
    }

    @MainActor
    func testCheckedLiveWalCloseUsesOptionalHostDylibBeforeTransferringClaim() throws {
        guard let expectation = ProcessInfo.processInfo.environment["TRAVERSE_WAL_CHECKED_EXPECTATION"],
              expectation == "old" || expectation == "new"
        else { throw XCTSkip("Set TRAVERSE_WAL_CHECKED_EXPECTATION to old or new") }
        let core = try nativeBridge()
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("tv-wal-checked-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: directory) }
        let recorder = LiveWalRideRecorder(walDirectoryURL: directory, nativeCore: core)
        recorder.enableCheckedSnapshotsForVerification()
        let adapter = LiveCoreLocationAdapter(manager: SpyLocationManager(), walRecorder: recorder)
        let id = TraVerseUuidV7Generator.generate()
        try adapter.startBackgroundSession(rideId: id)
        defer { adapter.stopBackgroundSession() }
        let points = [
            NativeTrackPoint(timestampMs: 1_000, lat: 55.75, lon: 37.60, accuracy: 5),
            NativeTrackPoint(timestampMs: 2_000, lat: 55.75, lon: 37.6001, accuracy: 5),
        ]
        for point in points { try recorder.appendFix(point) }
        guard case .active(let session) = adapter.claimWalFinalization() else {
            return XCTFail("Expected one active cutoff")
        }
        let foreign = LiveCoreLocationAdapter.RecordingSession(rideId: id)
        guard case .stale = try adapter.closeCheckedFinalizingWalForVerification(foreign) else {
            return XCTFail("An unrelated generation must not take the writer")
        }
        XCTAssertEqual(recorder.currentRideId, id)

        switch try adapter.closeCheckedFinalizingWalForVerification(session) {
        case .legacy(let ordinary) where expectation == "old":
            XCTAssertEqual(ordinary?.rideId, id)
            XCTAssertEqual(ordinary?.fixes.map(\.timestampMs), points.map(\.timestampMs))
        case .checked(let snapshot) where expectation == "new":
            XCTAssertEqual(snapshot.fixes.map(\.timestampMs), points.map(\.timestampMs))
        default:
            XCTFail("Unexpected result for the selected dylib")
        }
        XCTAssertNil(recorder.currentRideId)
        guard case .stale = try adapter.closeCheckedFinalizingWalForVerification(session) else {
            return XCTFail("The scoped close consumed the writer")
        }
        adapter.completeWalFinalization(session, removeWal: false)
        XCTAssertEqual(recorder.discoverPendingWalRideIDs(), [id])

        let next = TraVerseUuidV7Generator.generate()
        try adapter.startBackgroundSession(rideId: next)
        try recorder.appendFix(points[0])
        adapter.handleAuthorizationChange(status: .denied, accuracy: .fullAccuracy)
        guard case .stoppedForPermission(let stopped) = adapter.claimWalFinalization(),
              case .stale = try adapter.closeCheckedFinalizingWalForVerification(stopped) else {
            return XCTFail("Permission stop must not reuse live close evidence")
        }
        XCTAssertEqual(Set(recorder.discoverPendingWalRideIDs()), Set([id, next]))
    }

    @MainActor
    func testRecordingGenerationRejectsLateCallbackAndDrainsAdmittedBatch() throws {
        final class TelemetryHook: @unchecked Sendable {
            var run: (() -> Void)?
        }
        func location(_ second: Int) -> CLLocation {
            CLLocation(
                coordinate: CLLocationCoordinate2D(latitude: 55.75, longitude: 37.60 + Double(second) * 0.0001),
                altitude: 145, horizontalAccuracy: 5, verticalAccuracy: 4,
                course: 90, speed: 6.5,
                timestamp: Date(timeIntervalSince1970: 1_770_000_000 + Double(second))
            )
        }
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("tv-wal-generation-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: directory) }
        let manager = CLLocationManager()
        for reusesRideId in [false, true] {
            let hook = TelemetryHook()
            defer { hook.run = nil }
            let probe = RecordingSessionProbe()
            let recorder = LiveWalRideRecorder(walDirectoryURL: directory, nativeCore: probe)
            let adapter = LiveCoreLocationAdapter(
                manager: SpyLocationManager(),
                bundle: StubBundleWithBackgroundModes(modes: nil),
                walRecorder: recorder,
                onLocationTelemetryUpdate: { _ in hook.run?() }
            )
            let first = TraVerseUuidV7Generator.generate()
            let next = reusesRideId ? first : TraVerseUuidV7Generator.generate()
            try adapter.startBackgroundSession(rideId: first)
            defer { adapter.stopBackgroundSession() }
            hook.run = {
                adapter.stopBackgroundSession()
                do {
                    try adapter.startBackgroundSession(rideId: next)
                } catch {
                    XCTFail("Replacement session did not start: \(error)")
                }
            }
            adapter.locationManager(manager, didUpdateLocations: [location(0)])
            adapter.flushWalQueue()
            XCTAssertTrue(probe.frames.isEmpty)
            XCTAssertEqual(recorder.currentRideId, next)
            hook.run = nil
            adapter.locationManager(manager, didUpdateLocations: [location(1)])
            adapter.flushWalQueue()
            XCTAssertEqual(probe.frames, [.init(handle: 2, timestamp: 1_770_000_001_000)])
        }

        let appendEntered = DispatchSemaphore(value: 0)
        let appendRelease = DispatchSemaphore(value: 0)
        let probe = RecordingSessionProbe { point in
            if point.timestampMs == 1_770_000_002_000 {
                appendEntered.signal()
                guard appendRelease.wait(timeout: .now() + 5) == .success else {
                    throw CocoaError(.fileWriteUnknown)
                }
            }
        }
        let spy = SpyLocationManager()
        spy.onStop = { appendRelease.signal() }
        let recorder = LiveWalRideRecorder(walDirectoryURL: directory, nativeCore: probe)
        let adapter = LiveCoreLocationAdapter(manager: spy, walRecorder: recorder)
        try adapter.startBackgroundSession(rideId: TraVerseUuidV7Generator.generate())
        defer { adapter.stopBackgroundSession() }
        adapter.locationManager(manager, didUpdateLocations: [location(2)])
        XCTAssertEqual(appendEntered.wait(timeout: .now() + 5), .success)
        adapter.locationManager(manager, didUpdateLocations: [location(3)])
        adapter.stopBackgroundSession()
        XCTAssertEqual(probe.frames, [
            .init(handle: 1, timestamp: 1_770_000_002_000),
            .init(handle: 1, timestamp: 1_770_000_003_000),
        ])
        XCTAssertNil(recorder.currentRideId)
    }

    @MainActor
    func testDidUpdateLocationsDispatchesWalAppendOffMainThreadAndFlushesDeterministically() throws {
        final class ThreadAssertingWalBridge: NativeCoreBridging, @unchecked Sendable {
            private let lock = NSLock()
            private(set) var appendThreadWasMain: [Bool] = []
            private(set) var appendedCount = 0

            func abiSnapshot() throws -> NativeCoreABISnapshot {
                NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
            }
            func openWal(path: String) throws -> UInt64 { 42 }
            func appendWalFix(handle: UInt64, point: NativeTrackPoint) throws {
                let isMain = Thread.isMainThread
                lock.withLock {
                    appendThreadWasMain.append(isMain)
                    appendedCount += 1
                }
            }
            func closeWal(handle: UInt64) throws {}
            func close() {}
        }

        let baseDir = FileManager.default.temporaryDirectory.appendingPathComponent("tv-ios-offmain-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: baseDir) }
        let spyBridge = ThreadAssertingWalBridge()
        let recorder = LiveWalRideRecorder(walDirectoryURL: baseDir.appendingPathComponent("wal", isDirectory: true), nativeCore: spyBridge)
        let spyManager = SpyLocationManager(authorizationStatus: .authorizedAlways, accuracyAuthorization: .fullAccuracy)
        let adapter = LiveCoreLocationAdapter(
            manager: spyManager,
            bundle: StubBundleWithBackgroundModes(modes: nil),
            walRecorder: recorder
        )
        try adapter.startBackgroundSession(rideId: TraVerseUuidV7Generator.generate())
        defer { adapter.stopBackgroundSession() }

        XCTAssertTrue(Thread.isMainThread)
        let loc = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 55.7500, longitude: 37.6000),
            altitude: 145.0,
            horizontalAccuracy: 5.0,
            verticalAccuracy: 4.0,
            course: 90.0,
            speed: 6.5,
            timestamp: Date(timeIntervalSince1970: 1_770_000_000.0)
        )
        adapter.locationManager(CLLocationManager(), didUpdateLocations: [loc])
        adapter.flushWalQueue()

        XCTAssertEqual(spyBridge.appendedCount, 1)
        XCTAssertEqual(spyBridge.appendThreadWasMain, [false], "1Hz WAL fsync append must never run on the main thread")
    }

    func testLiveWalRideRecorderRetainsDemProviderStronglyAfterLocalScopeExits() throws {
        let core = try nativeBridge()
        let baseDir = FileManager.default.temporaryDirectory.appendingPathComponent("tv-ios-dem-retain-\(UUID().uuidString)")
        let packsDir = baseDir.appendingPathComponent("region_packs", isDirectory: true)
        let packDir = packsDir.appendingPathComponent("ru-mow-moscow-center", isDirectory: true)
        let walDir = baseDir.appendingPathComponent("wal", isDirectory: true)
        try FileManager.default.createDirectory(at: packDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: baseDir) }

        let descentLat = 55.7500
        let startLon = 37.6000
        let cosLat = cos(descentLat * .pi / 180.0)
        let stepLon = 15.2778 / (111_320.0 * cosLat) // 55 km/h steep descent at 1 Hz
        let descentPoints = (0...35).map { sec in
            NativeTrackPoint(
                timestampMs: 1_770_000_000_000 + Int64(sec) * 1_000,
                lat: descentLat,
                lon: startLon + Double(sec) * stepLon,
                altitude: .nan,
                accuracy: 5.0,
                speed: 15.2778
            )
        }

        var cellElevations = [UInt64: Int16]()
        for pt in descentPoints {
            let origin = try core.latLngToCell(lat: pt.lat, lon: pt.lon, resolution: 10)
            for cell in try core.gridDiskK1(origin) {
                let center = try core.cellToLatLng(cell)
                let eastM = (center.lon - startLon) * 111_320.0 * cosLat
                cellElevations[cell] = Int16(max(-500, min(9000, Int(250.0 - 0.05 * eastM))))
            }
        }
        try encodeTvz1(buildTvhx(cellElevations)).write(
            to: packDir.appendingPathComponent(RegionPackDemProvider.hexIndexFilename)
        )

        // Create RegionPackDemProvider inside a nested scope so local reference exits immediately.
        func makeRecorderLeavingDemLocalScope() -> LiveWalRideRecorder {
            let localDem = RegionPackDemProvider(regionPacksDirectory: packsDir, nativeCore: core)
            return LiveWalRideRecorder(walDirectoryURL: walDir, nativeCore: core, demProvider: localDem)
        }
        let recorder = makeRecorderLeavingDemLocalScope()
        let rideId = TraVerseUuidV7Generator.generate()
        try recorder.openSession(rideId: rideId)
        for pt in descentPoints {
            try recorder.appendFix(pt)
        }
        recorder.closeActiveSession()

        let recovered = try XCTUnwrap(recorder.recoverRide(rideId: rideId))
        XCTAssertEqual(recovered.integrityFlag, .clean, "Retained DEM provider must classify -5% 55 km/h descent as CLEAN")
        XCTAssertEqual(recovered.suspectedMotorizedCount, 0)
        XCTAssertGreaterThanOrEqual(recovered.unlockedCells.count, 4)
    }

    func testDlopenNativeCoreBridgeConcurrentWalAndH3CallsSucceedUnderRwLock() throws {
        let core = try nativeBridge()
        let baseDir = FileManager.default.temporaryDirectory.appendingPathComponent("tv-ios-rwlock-\(UUID().uuidString)")
        let walDir = baseDir.appendingPathComponent("wal", isDirectory: true)
        try FileManager.default.createDirectory(at: walDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: baseDir) }

        let rideId = TraVerseUuidV7Generator.generate()
        let walPath = walDir.appendingPathComponent("active_ride_\(rideId).wal").path
        let handle = try core.openWal(path: walPath)
        defer { try? core.closeWal(handle: handle) }

        let group = DispatchGroup()
        let errorLock = NSLock()
        var firstError: Error?

        group.enter()
        DispatchQueue.global(qos: .userInitiated).async {
            defer { group.leave() }
            for sec in 0..<25 {
                do {
                    try core.appendWalFix(
                        handle: handle,
                        point: NativeTrackPoint(
                            timestampMs: 1_770_000_000_000 + Int64(sec) * 1_000,
                            lat: 55.75 + Double(sec) * 0.0001,
                            lon: 37.60,
                            accuracy: 5.0
                        )
                    )
                } catch {
                    errorLock.withLock { if firstError == nil { firstError = error } }
                }
            }
        }
        for worker in 0..<3 {
            group.enter()
            DispatchQueue.global(qos: .userInitiated).async {
                defer { group.leave() }
                for i in 0..<40 {
                    do {
                        _ = try core.latLngToCell(
                            lat: 55.75 + Double(worker) * 0.001,
                            lon: 37.60 + Double(i) * 0.0001,
                            resolution: 10
                        )
                    } catch {
                        errorLock.withLock { if firstError == nil { firstError = error } }
                    }
                }
            }
        }
        XCTAssertEqual(group.wait(timeout: .now() + 15), .success)
        XCTAssertNil(firstError)

        let recovery = try core.recoverWal(path: walPath, gapBreakMs: 30_000)
        XCTAssertEqual(recovery.fixes.count, 25)
    }

    private func buildTvhx(_ cells: [UInt64: Int16]) -> Data {
        let sorted = cells.sorted { $0.key < $1.key }
        var payload = Data(capacity: sorted.count * 12)
        var minE = Int.max, maxE = Int.min, sumE = 0, validCnt = 0
        for (h3, elev) in sorted {
            var h = h3.littleEndian
            var e = elev.littleEndian
            payload.append(Data(bytes: &h, count: 8))
            payload.append(Data(bytes: &e, count: 2))
            payload.append(contentsOf: [1, 1])
            if elev != RegionPackDemProvider.srtmVoidElevationMeters {
                minE = min(minE, Int(elev))
                maxE = max(maxE, Int(elev))
                sumE += Int(elev)
                validCnt += 1
            }
        }
        var crc: UInt32 = 0xFFFF_FFFF
        for b in payload {
            crc ^= UInt32(b)
            for _ in 0..<8 {
                let mask = UInt32(bitPattern: -Int32(crc & 1))
                crc = (crc >> 1) ^ (0xEDB8_8320 & mask)
            }
        }
        crc = ~crc
        var header = Data("TVHX".utf8)
        var ver = UInt16(1).littleEndian
        var cnt = UInt32(sorted.count).littleEndian
        var minS = Int16(validCnt > 0 ? minE : 0).littleEndian
        var maxS = Int16(validCnt > 0 ? maxE : 0).littleEndian
        var meanCm = Int32(validCnt > 0 ? (sumE * 100) / validCnt : 0).littleEndian
        var crcLe = crc.littleEndian
        header.append(Data(bytes: &ver, count: 2))
        header.append(contentsOf: [10, 1])
        header.append(Data(bytes: &cnt, count: 4))
        header.append(Data(bytes: &minS, count: 2))
        header.append(Data(bytes: &maxS, count: 2))
        header.append(Data(bytes: &meanCm, count: 4))
        header.append(Data(bytes: &crcLe, count: 4))
        return header + payload
    }

    private func encodeTvz1(_ raw: Data) throws -> Data {
        var dst = Data(count: raw.count + 256)
        let encodedLen: Int = dst.withUnsafeMutableBytes { dstBuf in
            raw.withUnsafeBytes { srcBuf in
                guard let d = dstBuf.bindMemory(to: UInt8.self).baseAddress,
                      let s = srcBuf.bindMemory(to: UInt8.self).baseAddress else { return 0 }
                return compression_encode_buffer(d, raw.count + 256, s, raw.count, nil, COMPRESSION_ZLIB)
            }
        }
        XCTAssertGreaterThan(encodedLen, 0)
        var s1: UInt32 = 1, s2: UInt32 = 0
        for b in raw { s1 = (s1 + UInt32(b)) % 65521; s2 = (s2 + s1) % 65521 }
        var adlerBe = ((s2 << 16) | s1).bigEndian
        var out = Data("TVZ1".utf8)
        var lenLe = UInt32(raw.count).littleEndian
        out.append(Data(bytes: &lenLe, count: 4))
        out.append(contentsOf: [0x78, 0x9C])
        out.append(dst.prefix(encodedLen))
        out.append(Data(bytes: &adlerBe, count: 4))
        return out
    }
}
