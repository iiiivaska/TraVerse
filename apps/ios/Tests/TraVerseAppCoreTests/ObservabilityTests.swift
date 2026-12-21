import Foundation
import XCTest
@testable import TraVerseAppCore

final class ObservabilityTests: XCTestCase {
    // WHY: Install a controlled no-op spy before registering TraVerseAppGraph so chaining a synthetic
    // NSException (no stack frames) never invokes AppKit's HIExceptions.mm handler and SIGABRTs on macOS CI.
    private static let isolatedUncaughtExceptionSpy: @convention(c) (NSException) -> Void = { _ in }

    private func withIsolatedUncaughtExceptionSpy(_ body: () throws -> Void) rethrows {
        let savedSystemHandler = NSGetUncaughtExceptionHandler()
        NSSetUncaughtExceptionHandler(Self.isolatedUncaughtExceptionSpy)
        defer { NSSetUncaughtExceptionHandler(savedSystemHandler) }
        try body()
    }

    private func withIsolatedUncaughtExceptionSpy(_ body: () async throws -> Void) async rethrows {
        let savedSystemHandler = NSGetUncaughtExceptionHandler()
        NSSetUncaughtExceptionHandler(Self.isolatedUncaughtExceptionSpy)
        defer { NSSetUncaughtExceptionHandler(savedSystemHandler) }
        try await body()
    }

    func testRedactedCustomStringConvertibleHelpersNeverLeakSensitiveFields() {
        let geo = RedactedGeoPoint(latDeg: 52.516275, lonDeg: 13.377704)
        let trackPoint = RedactedTrackPoint(latDeg: 52.516275, lonDeg: 13.377704, timestampMs: 1_770_000_000_000)
        let h3 = RedactedH3Cell(rawValue: 0x08a1f1d48a4b7fff)
        let zone = RedactedPrivacyZoneRef(id: "z-1", name: "HomeSweetSecret", center: geo, radiusMeters: 500.0)
        let pack = RedactedRegionPackRef(packId: "de-berlin-brandenburg", name: "Berlin")
        let hk = RedactedHealthKitWorkoutSummary(workoutCount: 17, totalDurationSeconds: 5432, totalDistanceMeters: 42195)

        XCTAssertEqual(String(describing: geo), "GeoPoint(<redacted>)")
        XCTAssertEqual(String(reflecting: geo), "GeoPoint(<redacted>)")
        XCTAssertEqual(String(describing: trackPoint), "TrackPoint(<redacted>)")
        XCTAssertEqual(String(describing: h3), "H3Cell(<redacted>)")
        XCTAssertEqual(String(describing: zone), "PrivacyZone(<redacted>)")
        XCTAssertEqual(String(describing: pack), "RegionPackId(<redacted>)")
        XCTAssertEqual(String(describing: hk), "HealthKitWorkoutSummary(<redacted>)")

        let combined = [
            String(describing: geo), String(reflecting: geo),
            String(describing: trackPoint), String(reflecting: trackPoint),
            String(describing: h3), String(reflecting: h3),
            String(describing: zone), String(reflecting: zone),
            String(describing: pack), String(reflecting: pack),
            String(describing: hk), String(reflecting: hk),
        ].joined(separator: " | ")

        for secret in ["52.516", "13.377", "622042599581679615", "8a1f1d48a4b7fff", "HomeSweetSecret", "de-berlin-brandenburg", "17", "5432", "42195"] {
            XCTAssertFalse(combined.contains(secret), "Leaked \(secret) in \(combined)")
        }
    }

    func testAppTransactionEnvironmentProviderResolvesAndFailsSafelyToProduction() async {
        let debugProvider = StoreKitAppTransactionEnvironmentProvider(isDebugBuild: true) { .production }
        let debugEnv = await debugProvider.resolveEnvironment()
        XCTAssertEqual(debugEnv, .debug)

        let tfProvider = StoreKitAppTransactionEnvironmentProvider(isDebugBuild: false) { .sandbox }
        let tfEnv = await tfProvider.resolveEnvironment()
        XCTAssertEqual(tfEnv, .testFlightBeta)

        let prodProvider = StoreKitAppTransactionEnvironmentProvider(isDebugBuild: false) { .production }
        let prodEnv = await prodProvider.resolveEnvironment()
        XCTAssertEqual(prodEnv, .production)

        let offlineProvider = StoreKitAppTransactionEnvironmentProvider(isDebugBuild: false) { .unavailable }
        let offlineEnv = await offlineProvider.resolveEnvironment()
        XCTAssertEqual(offlineEnv, .production)

        let unverifiedProvider = StoreKitAppTransactionEnvironmentProvider(isDebugBuild: false) { .unverified }
        let unverifiedEnv = await unverifiedProvider.resolveEnvironment()
        XCTAssertEqual(unverifiedEnv, .production)
    }

    func testMetricKitSubscriberFiltersStrictlyToNumericAllowlistAndRespectsOptOut() {
        final class SpyMetricKitSink: MetricKitDiagnosticSink, @unchecked Sendable {
            private let lock = NSLock()
            private var items: [MetricKitAllowlistedSummary] = []

            var recorded: [MetricKitAllowlistedSummary] {
                lock.lock()
                defer { lock.unlock() }
                return items
            }

            func recordAllowlistedSummary(_ summary: MetricKitAllowlistedSummary) {
                lock.lock()
                items.append(summary)
                lock.unlock()
            }
        }

        let sink = SpyMetricKitSink()
        let subscriber = MetricKitDiagnosticSubscriber(sink: sink)

        let summary = subscriber.ingestAllowlisted(
            RawMetricKitDiagnosticInput(
                crashCount: 2,
                hangCount: 1,
                jetsamCount: 3,
                cpuExceptionCount: 0,
                diskWriteExceptionCount: 1,
                rawFreeTextMetadata: "/var/mobile/Containers/home.fit 52.516275,13.377704 de-berlin-brandenburg HKWorkout"
            )
        )
        XCTAssertEqual(
            summary,
            MetricKitAllowlistedSummary(
                crashCount: 2,
                hangCount: 1,
                jetsamCount: 3,
                cpuExceptionCount: 0,
                diskWriteExceptionCount: 1
            )
        )
        XCTAssertEqual(sink.recorded.count, 1)

        subscriber.setRiderOptOut(true)
        let suppressed = subscriber.ingestAllowlisted(
            RawMetricKitDiagnosticInput(
                crashCount: 1,
                hangCount: 0,
                jetsamCount: 0,
                cpuExceptionCount: 0,
                diskWriteExceptionCount: 0
            )
        )
        XCTAssertNil(suppressed)
        XCTAssertEqual(sink.recorded.count, 1)
    }

    func testAppGraphWiresUnhandledExceptionHookAndDiagnosticsDirectoryIsolation() throws {
        try withIsolatedUncaughtExceptionSpy {
            let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
            let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
            XCTAssertEqual(paths.diagnosticsDirectoryURL.lastPathComponent, "TraVerseDiagnostics")
            XCTAssertNotEqual(paths.diagnosticsDirectoryURL, paths.healthKitDirectoryURL)

            let hook = KmpUnhandledExceptionHookBridge(redactor: StubRedactorPort())
            let obsBundle = TraVerseObservabilityBundle(
                environmentProvider: StoreKitAppTransactionEnvironmentProvider(isDebugBuild: false) { .production },
                metricKitSubscriber: MetricKitDiagnosticSubscriber(
                    sink: ProductionMetricKitDiagnosticSink(diagnosticsDirectoryURL: paths.diagnosticsDirectoryURL)
                ),
                unhandledExceptionHook: hook
            )
            final class CaptureBox: @unchecked Sendable {
                private let lock = NSLock()
                private var messages: [String] = []
                func append(_ m: String) { lock.lock(); messages.append(m); lock.unlock() }
                var all: [String] { lock.lock(); defer { lock.unlock() }; return messages }
            }
            let captured = CaptureBox()
            let spies = makeSpyScreenBundle()

            let graph = try TraVerseAppGraph(
                storagePaths: paths,
                nativeCore: FakeNativeCoreBridge(),
                locationSession: SpyLocationSessionPort(),
                healthKit: SpyHealthKitPort(),
                entitlements: StubOfflineRevenueCatPort(),
                redactor: StubRedactorPort(),
                screens: spies.bundle,
                observability: obsBundle,
                onUnhandledKmpException: { msg in captured.append(msg) }
            )
            defer { graph.close() }

            XCTAssertTrue(hook.isInstalled)
            hook.dispatchSyntheticUnhandledExceptionForTesting("Uncaught crash on hk.sqlite")
            XCTAssertEqual(captured.all, ["Uncaught crash on [REDACTED_HEALTHKIT_PHI]"])

            graph.close()
            XCTAssertFalse(hook.isInstalled)
        }
    }

    func testDefaultProductionAppGraphRegistersRealUncaughtExceptionHandlerAndRestoresOnClose() throws {
        try withIsolatedUncaughtExceptionSpy {
            let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
            let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)

            final class CaptureBox: @unchecked Sendable {
                private let lock = NSLock()
                private var messages: [String] = []
                func append(_ m: String) { lock.lock(); messages.append(m); lock.unlock() }
                var all: [String] { lock.lock(); defer { lock.unlock() }; return messages }
            }
            let spies = makeSpyScreenBundle()

            let previousHandler = NSGetUncaughtExceptionHandler()
            // Production release graph with default observability bundle (no custom fatal sink/callback overrides)
            let graph = try TraVerseAppGraph(
                storagePaths: paths,
                nativeCore: FakeNativeCoreBridge(),
                locationSession: SpyLocationSessionPort(),
                healthKit: SpyHealthKitPort(),
                entitlements: StubOfflineRevenueCatPort(),
                redactor: StubRedactorPort(),
                screens: spies.bundle,
                observability: nil,
                environmentProvider: StoreKitAppTransactionEnvironmentProvider(isDebugBuild: false) { .production }
            )
            defer { graph.close() }

            XCTAssertTrue(graph.observability.unhandledExceptionHook.isInstalled)
            let registeredHandler = try XCTUnwrap(
                NSGetUncaughtExceptionHandler(),
                "Default production TraVerseAppGraph must register a real uncaught exception handler"
            )

            let uncaught = NSException(
                name: NSExceptionName("KotlinIllegalStateException"),
                reason: "/Users/alice/home.fit 52.516275,13.377704 hk.sqlite",
                userInfo: ["path": "/var/mobile/Containers/Data"]
            )
            registeredHandler(uncaught)

            // Default production fatal sink must persist a wire-compatible 3-line Sentry Envelope to disk
            let diagFiles = try FileManager.default.contentsOfDirectory(
                at: paths.diagnosticsDirectoryURL,
                includingPropertiesForKeys: nil
            )
            let fatalFile = try XCTUnwrap(
                diagFiles.first { $0.lastPathComponent.hasPrefix("sentry-fatal-") && $0.lastPathComponent.hasSuffix(".envelope") },
                "Default production TraVerseAppGraph must persist fatal envelope on disk without custom callback"
            )
            let envelopeText = try String(contentsOf: fatalFile, encoding: .utf8)
            let lines = envelopeText.trimmingCharacters(in: .newlines).components(separatedBy: "\n")
            XCTAssertEqual(lines.count, 3, "Expected 3-line Sentry wire envelope")
            XCTAssertTrue(lines[1].contains("\"type\":\"event\""))
            XCTAssertTrue(lines[1].contains("\"length\":\(Data(lines[2].utf8).count)"))
            XCTAssertTrue(lines[2].contains("\"level\":\"fatal\""))
            XCTAssertTrue(lines[2].contains("\"type\":\"KotlinIllegalStateException\""))
            XCTAssertFalse(envelopeText.contains("home.fit"))
            XCTAssertFalse(envelopeText.contains("52.516"))
            XCTAssertFalse(envelopeText.contains("hk.sqlite"))

            // Verify persisted fatal envelope flushes to EU Sentry and deletes strictly after 2xx
            let posted = CaptureBox()
            let flushSink = ProductionFatalEnvelopeSink(
                diagnosticsDirectoryURL: paths.diagnosticsDirectoryURL,
                sentryEuDsn: "https://publickey@o123456.ingest.de.sentry.io/42",
                envelopePoster: { url, auth, contentType, payload in
                    XCTAssertEqual(url.absoluteString, "https://o123456.ingest.de.sentry.io/api/42/envelope/")
                    XCTAssertTrue(auth.contains("sentry_key=publickey"))
                    XCTAssertEqual(contentType, "application/x-sentry-envelope")
                    posted.append(String(decoding: payload, as: UTF8.self))
                    return true
                }
            )
            XCTAssertEqual(flushSink.flushPersistedFatals(), 1)
            XCTAssertEqual(posted.all.count, 1)
            XCTAssertFalse(FileManager.default.fileExists(atPath: fatalFile.path))

            graph.close()
            XCTAssertFalse(graph.observability.unhandledExceptionHook.isInstalled)
            let restoredPtr = NSGetUncaughtExceptionHandler().map { unsafeBitCast($0, to: UnsafeRawPointer.self) }
            let previousPtr = previousHandler.map { unsafeBitCast($0, to: UnsafeRawPointer.self) }
            XCTAssertEqual(restoredPtr, previousPtr, "Closing TraVerseAppGraph must restore prior NSUncaughtExceptionHandler")
        }
    }

    func testDefaultProductionAppGraphDeliversAndPersistsAllowlistedMetricKitSummaries() throws {
        try withIsolatedUncaughtExceptionSpy {
            let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
            let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)

            final class SummaryBox: @unchecked Sendable {
                private let lock = NSLock()
                private var items: [MetricKitAllowlistedSummary] = []
                func append(_ item: MetricKitAllowlistedSummary) { lock.lock(); items.append(item); lock.unlock() }
                var all: [MetricKitAllowlistedSummary] { lock.lock(); defer { lock.unlock() }; return items }
            }
            let delivered = SummaryBox()
            let spies = makeSpyScreenBundle()

            let graph = try TraVerseAppGraph(
                storagePaths: paths,
                nativeCore: FakeNativeCoreBridge(),
                locationSession: SpyLocationSessionPort(),
                healthKit: SpyHealthKitPort(),
                entitlements: StubOfflineRevenueCatPort(),
                redactor: StubRedactorPort(),
                screens: spies.bundle,
                observability: nil,
                onMetricKitSummary: { summary in delivered.append(summary) }
            )
            defer { graph.close() }

            let rawInput = RawMetricKitDiagnosticInput(
                crashCount: 1,
                hangCount: 2,
                jetsamCount: 3,
                cpuExceptionCount: 4,
                diskWriteExceptionCount: 5,
                rawFreeTextMetadata: "/var/mobile/Containers/home.fit 52.516275,13.377704 de-berlin-brandenburg HKWorkout"
            )
            let summary = graph.observability.metricKitSubscriber.ingestAllowlisted(rawInput)
            let expected = MetricKitAllowlistedSummary(
                crashCount: 1,
                hangCount: 2,
                jetsamCount: 3,
                cpuExceptionCount: 4,
                diskWriteExceptionCount: 5
            )
            XCTAssertEqual(summary, expected)
            XCTAssertEqual(delivered.all, [expected])

            let persistedURL = paths.diagnosticsDirectoryURL.appendingPathComponent("metrickit_summary.json")
            let persistedText = try String(contentsOf: persistedURL, encoding: .utf8)
            XCTAssertTrue(persistedText.contains("\"crash_count\":1"))
            XCTAssertTrue(persistedText.contains("\"disk_write_exception_count\":5"))
            XCTAssertFalse(persistedText.contains("52.516"))
            XCTAssertFalse(persistedText.contains("home.fit"))
            XCTAssertFalse(persistedText.contains("HKWorkout"))

            let resourceValues = try paths.diagnosticsDirectoryURL.resourceValues(forKeys: [.isExcludedFromBackupKey])
            XCTAssertEqual(
                resourceValues.isExcludedFromBackup,
                true,
                "TraVerseDiagnostics directory must set URLResourceValues.isExcludedFromBackup = true (ADR-006 §4.4)"
            )

            graph.close()
        }
    }

    func testIosDiagnosticStorageGuardEnforcesBackupExclusionDiskCapAndWalReserve() throws {
        let diagDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("traverse-ios-guard-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: diagDir) }

        // 1. Cap at 1800 bytes: writing 5 fatal envelopes (~450-600 B each) must evict oldest and stay <= 1800 B
        let cappedGuard = IosDiagnosticStorageGuard(
            directoryURL: diagDir,
            maxDiagnosticBytes: 1_800,
            walSafetyReserveBytes: 150 * 1024 * 1024,
            freeSpaceProvider: { _ in 500 * 1024 * 1024 }
        )
        let sink = ProductionFatalEnvelopeSink(storageGuard: cappedGuard)
        for idx in 0..<5 {
            sink.recordUnhandledFatal(exceptionType: "CrashKind\(idx)")
        }

        let backupValues = try diagDir.resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(backupValues.isExcludedFromBackup, true)

        let filesAfterCap = try FileManager.default.contentsOfDirectory(
            at: diagDir,
            includingPropertiesForKeys: [.fileSizeKey]
        )
        let totalBytes = try filesAfterCap.reduce(Int64(0)) { acc, url in
            acc + Int64((try url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
        }
        XCTAssertTrue(filesAfterCap.count >= 1 && filesAfterCap.count < 5, "Oldest envelopes must be evicted under cap")
        XCTAssertLessThanOrEqual(totalBytes, 1_800, "Total diagnostic spool bytes must stay <= maxDiagnosticBytes")

        // 2. WAL reserve breach (< 150 MiB free space): refuses write and prunes existing diagnostic spool
        let lowSpaceGuard = IosDiagnosticStorageGuard(
            directoryURL: diagDir,
            maxDiagnosticBytes: 20 * 1024 * 1024,
            walSafetyReserveBytes: 150 * 1024 * 1024,
            freeSpaceProvider: { _ in 100 * 1024 * 1024 }
        )
        let lowSpaceSink = ProductionFatalEnvelopeSink(storageGuard: lowSpaceGuard)
        lowSpaceSink.recordUnhandledFatal(exceptionType: "LowDiskCrash")
        let filesAfterBreach = try FileManager.default.contentsOfDirectory(at: diagDir, includingPropertiesForKeys: nil)
        XCTAssertTrue(filesAfterBreach.isEmpty, "Breaching 150 MiB WAL safety reserve must prune diagnostics and refuse write")
    }

    func testIosFatalSpoolFlushStopsImmediatelyWhenRiderOptsOutMidLoop() throws {
        let diagDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("traverse-ios-optout-loop-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: diagDir) }

        let guardRef = IosDiagnosticStorageGuard(
            directoryURL: diagDir,
            freeSpaceProvider: { _ in 500 * 1024 * 1024 }
        )
        let writerSink = ProductionFatalEnvelopeSink(storageGuard: guardRef)
        writerSink.recordUnhandledFatal(exceptionType: "FirstCrash")
        writerSink.recordUnhandledFatal(exceptionType: "SecondCrash")

        final class CounterBox: @unchecked Sendable {
            private let lock = NSLock()
            private var count = 0
            func increment() -> Int { lock.lock(); defer { lock.unlock() }; count += 1; return count }
            var value: Int { lock.lock(); defer { lock.unlock() }; return count }
        }
        let postedCount = CounterBox()
        final class SinkRef: @unchecked Sendable {
            private let lock = NSLock()
            private var ref: ProductionFatalEnvelopeSink?
            func set(_ s: ProductionFatalEnvelopeSink) { lock.lock(); ref = s; lock.unlock() }
            func optOut() { lock.lock(); let s = ref; lock.unlock(); s?.setRiderOptOut(true) }
        }
        let sinkRef = SinkRef()

        let flushSink = ProductionFatalEnvelopeSink(
            storageGuard: guardRef,
            sentryEuDsn: "https://publickey@o123456.ingest.de.sentry.io/42",
            envelopePoster: { _, _, _, _ in
                if postedCount.increment() == 1 {
                    sinkRef.optOut()
                }
                return true
            }
        )
        sinkRef.set(flushSink)

        let delivered = flushSink.flushPersistedFatals()
        XCTAssertEqual(delivered, 1, "Opting out during first upload must halt remaining fatal envelopes")
        XCTAssertEqual(postedCount.value, 1)
        let remaining = try FileManager.default.contentsOfDirectory(at: diagDir, includingPropertiesForKeys: nil)
        XCTAssertEqual(remaining.count, 1, "Second fatal envelope must remain unsent after opt-out")
    }

    func testAppGraphInitDoesNotBlockOnSlowFatalSpoolUploadAndFlushesAsynchronously() throws {
        try withIsolatedUncaughtExceptionSpy {
            let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
            defer { try? FileManager.default.removeItem(at: base) }
            let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)

            let guardRef = IosDiagnosticStorageGuard(
                directoryURL: paths.diagnosticsDirectoryURL,
                freeSpaceProvider: { _ in 500 * 1024 * 1024 }
            )
            let preSeedSink = ProductionFatalEnvelopeSink(storageGuard: guardRef)
            preSeedSink.recordUnhandledFatal(exceptionType: "StartupSlowUploadCrash")

            let initReturnedGate = DispatchSemaphore(value: 0)
            let uploadCompletedGate = DispatchSemaphore(value: 0)
            final class ThreadFlag: @unchecked Sendable {
                private let lock = NSLock()
                var ranOnMainThread = false
                var uploadedCount = 0
                func record(isMain: Bool) {
                    lock.lock()
                    ranOnMainThread = ranOnMainThread || isMain
                    uploadedCount += 1
                    lock.unlock()
                }
            }
            let flag = ThreadFlag()

            let slowSink = ProductionFatalEnvelopeSink(
                storageGuard: guardRef,
                sentryEuDsn: "https://publickey@o123456.ingest.de.sentry.io/42",
                envelopePoster: { _, _, _, _ in
                    // Blocks until AFTER TraVerseAppGraph.init returns; would deadlock if init called flush synchronously.
                    let unlocked = initReturnedGate.wait(timeout: .now() + 5.0)
                    flag.record(isMain: Thread.isMainThread)
                    uploadCompletedGate.signal()
                    return unlocked == .success
                }
            )
            let obsBundle = TraVerseObservabilityBundle(
                environmentProvider: StoreKitAppTransactionEnvironmentProvider(isDebugBuild: false) { .production },
                metricKitSubscriber: MetricKitDiagnosticSubscriber(
                    sink: ProductionMetricKitDiagnosticSink(storageGuard: guardRef)
                ),
                unhandledExceptionHook: KmpUnhandledExceptionHookBridge(redactor: StubRedactorPort()),
                fatalEnvelopeSink: slowSink
            )

            let graph = try TraVerseAppGraph(
                storagePaths: paths,
                nativeCore: FakeNativeCoreBridge(),
                locationSession: SpyLocationSessionPort(),
                healthKit: SpyHealthKitPort(),
                entitlements: StubOfflineRevenueCatPort(),
                redactor: StubRedactorPort(),
                screens: makeSpyScreenBundle().bundle,
                observability: obsBundle
            )
            defer { graph.close() }
            // Release background uploader ONLY after graph init returned.
            initReturnedGate.signal()
            XCTAssertEqual(uploadCompletedGate.wait(timeout: .now() + 5.0), .success, "Background fatal flush did not execute")
            XCTAssertFalse(flag.ranOnMainThread, "Fatal spool flush must run off the main thread")
            XCTAssertEqual(flag.uploadedCount, 1)

            // Wait briefly for post-2xx file deletion on the serial flush queue.
            let deadline = Date().addingTimeInterval(2.0)
            while Date() < deadline {
                let files = (try? FileManager.default.contentsOfDirectory(at: paths.diagnosticsDirectoryURL, includingPropertiesForKeys: nil)) ?? []
                if files.filter({ $0.lastPathComponent.hasSuffix(".envelope") }).isEmpty { break }
                Thread.sleep(forTimeInterval: 0.02)
            }
            let remaining = try FileManager.default.contentsOfDirectory(at: paths.diagnosticsDirectoryURL, includingPropertiesForKeys: nil)
                .filter { $0.lastPathComponent.hasSuffix(".envelope") }
            XCTAssertTrue(remaining.isEmpty, "Persisted fatal envelope must be deleted after async 2xx flush")
            graph.close()
        }
    }

    func testProductionIosUnhandledCrashPersistsStructuredAllowlistedStackFramesAndStripsUnsafePaths() throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        defer { try? FileManager.default.removeItem(at: base) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)

        let decoded = KmpUnhandledExceptionHookBridge.decodeAllowlistedFrames([
            "com.traverse.domain.RideEngine|commitFix|RideEngine.kt|128|1",
            "com.traverse.presentation.ActiveRideHudViewModel|onIntent|/Users/alice/HomeSecret.kt|44|1",
            "com.traverse.Bad/Path|fn|Bad.kt|10|0",
            "com.traverse.Ok|bad(52.516275)|Ok.kt|10|0",
            "kotlin.stdlib|checkNotNull|SourceFile|9|0",
        ])
        XCTAssertEqual(decoded.count, 3)
        XCTAssertEqual(decoded[0].module, "com.traverse.domain.RideEngine")
        XCTAssertEqual(decoded[0].function, "commitFix")
        XCTAssertEqual(decoded[0].fileName, "RideEngine.kt")
        XCTAssertEqual(decoded[0].lineNumber, 128)
        XCTAssertTrue(decoded[0].inApp)
        XCTAssertNil(decoded[1].fileName, "Full OS path in fileName must be stripped")
        XCTAssertEqual(decoded[1].lineNumber, 44)
        XCTAssertEqual(decoded[2].fileName, "SourceFile")
        XCTAssertFalse(decoded[2].inApp)

        let guardRef = IosDiagnosticStorageGuard(
            directoryURL: paths.diagnosticsDirectoryURL,
            freeSpaceProvider: { _ in 500 * 1024 * 1024 }
        )
        let hook = KmpUnhandledExceptionHookBridge(
            redactor: StubRedactorPort(),
            registerNativeCrashHook: { _ in return {} }
        )
        let obsBundle = TraVerseObservabilityBundle(
            environmentProvider: StoreKitAppTransactionEnvironmentProvider(isDebugBuild: false) { .production },
            metricKitSubscriber: MetricKitDiagnosticSubscriber(
                sink: ProductionMetricKitDiagnosticSink(storageGuard: guardRef)
            ),
            unhandledExceptionHook: hook,
            fatalEnvelopeSink: ProductionFatalEnvelopeSink(storageGuard: guardRef)
        )

        let graph = try TraVerseAppGraph(
            storagePaths: paths,
            nativeCore: FakeNativeCoreBridge(),
            locationSession: SpyLocationSessionPort(),
            healthKit: SpyHealthKitPort(),
            entitlements: StubOfflineRevenueCatPort(),
            redactor: StubRedactorPort(),
            screens: makeSpyScreenBundle().bundle,
            observability: obsBundle
        )

        hook.dispatchSyntheticUnhandledCrashForTesting(
            ScrubbedFatalCrashReport(
                exceptionType: "IllegalStateException <- RuntimeException",
                stackFrames: decoded
            )
        )

        let diagFiles = try FileManager.default.contentsOfDirectory(at: paths.diagnosticsDirectoryURL, includingPropertiesForKeys: nil)
        let fatalFile = try XCTUnwrap(
            diagFiles.first { $0.lastPathComponent.hasPrefix("sentry-fatal-") && $0.lastPathComponent.hasSuffix(".envelope") }
        )
        let wireText = try String(contentsOf: fatalFile, encoding: .utf8)
        let lines = wireText.trimmingCharacters(in: .newlines).components(separatedBy: "\n")
        XCTAssertEqual(lines.count, 3)
        XCTAssertTrue(lines[1].contains("\"length\":\(Data(lines[2].utf8).count)"))
        let eventJson = lines[2]
        XCTAssertTrue(eventJson.contains("\"stacktrace\":{\"frames\":["), eventJson)
        XCTAssertTrue(eventJson.contains("\"module\":\"com.traverse.domain.RideEngine\""), eventJson)
        XCTAssertTrue(eventJson.contains("\"function\":\"commitFix\""), eventJson)
        XCTAssertTrue(eventJson.contains("\"filename\":\"RideEngine.kt\""), eventJson)
        XCTAssertTrue(eventJson.contains("\"lineno\":128"), eventJson)
        XCTAssertTrue(eventJson.contains("\"in_app\":true"), eventJson)
        // Oldest caller first, crash site (commitFix) last in Sentry Stack Trace Interface.
        let stdlibIdx = try XCTUnwrap(eventJson.range(of: "checkNotNull")?.lowerBound)
        let crashIdx = try XCTUnwrap(eventJson.range(of: "commitFix")?.lowerBound)
        XCTAssertLessThan(stdlibIdx, crashIdx, "Expected oldest-caller-first frame ordering in \(eventJson)")
        XCTAssertFalse(eventJson.contains("HomeSecret.kt"), eventJson)
        XCTAssertFalse(eventJson.contains("52.516275"), eventJson)

        graph.close()
    }

    func testDebugBuildGraphDisablesRemoteFatalSpoolAndUploadEvenWithEuDsn() async throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        defer { try? FileManager.default.removeItem(at: base) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)

        let guardRef = IosDiagnosticStorageGuard(
            directoryURL: paths.diagnosticsDirectoryURL,
            freeSpaceProvider: { _ in 500 * 1024 * 1024 }
        )
        // Pre-seed a stale fatal envelope on disk from an earlier session
        let seedSink = ProductionFatalEnvelopeSink(storageGuard: guardRef, environment: .production)
        seedSink.recordUnhandledFatal(exceptionType: "PriorSessionCrash")

        final class UploadCounter: @unchecked Sendable {
            private let lock = NSLock()
            private var count = 0
            func increment() { lock.lock(); count += 1; lock.unlock() }
            var value: Int { lock.lock(); defer { lock.unlock() }; return count }
        }
        let uploads = UploadCounter()
        let debugHook = KmpUnhandledExceptionHookBridge(
            redactor: StubRedactorPort(),
            registerNativeCrashHook: { _ in return {} }
        )
        let debugSink = ProductionFatalEnvelopeSink(
            storageGuard: guardRef,
            environment: .debug,
            sentryEuDsn: "https://publickey@o123456.ingest.de.sentry.io/42",
            envelopePoster: { _, _, _, _ in
                uploads.increment()
                return true
            }
        )
        let debugBundle = TraVerseObservabilityBundle(
            environmentProvider: StoreKitAppTransactionEnvironmentProvider(isDebugBuild: true) { .production },
            metricKitSubscriber: MetricKitDiagnosticSubscriber(sink: ProductionMetricKitDiagnosticSink(storageGuard: guardRef)),
            unhandledExceptionHook: debugHook,
            fatalEnvelopeSink: debugSink
        )

        let graph = try TraVerseAppGraph(
            storagePaths: paths,
            nativeCore: FakeNativeCoreBridge(),
            locationSession: SpyLocationSessionPort(),
            healthKit: SpyHealthKitPort(),
            entitlements: StubOfflineRevenueCatPort(),
            redactor: StubRedactorPort(),
            screens: makeSpyScreenBundle().bundle,
            observability: debugBundle
        )
        let resolvedEnv = await graph.awaitRuntimeEnvironmentResolution()
        XCTAssertEqual(resolvedEnv, .debug)
        XCTAssertEqual(debugSink.currentRuntimeEnvironment(), .debug)

        // Debug build must NOT upload persisted fatals and must NOT persist new remote fatal envelopes
        XCTAssertEqual(debugSink.flushPersistedFatals(), 0)
        XCTAssertEqual(uploads.value, 0)
        let beforeCount = try FileManager.default.contentsOfDirectory(at: paths.diagnosticsDirectoryURL, includingPropertiesForKeys: nil)
            .filter { $0.lastPathComponent.hasSuffix(".envelope") }.count
        debugHook.dispatchSyntheticUnhandledCrashForTesting(
            ScrubbedFatalCrashReport(exceptionType: "DebugCrashShouldNotSpool", stackFrames: [])
        )
        let afterCount = try FileManager.default.contentsOfDirectory(at: paths.diagnosticsDirectoryURL, includingPropertiesForKeys: nil)
            .filter { $0.lastPathComponent.hasSuffix(".envelope") }.count
        XCTAssertEqual(afterCount, beforeCount, "Debug runtime profile must not persist remote Sentry envelopes (ADR-006 §6.3)")
        graph.close()
    }

    func testTestFlightBuildGraphAppliesTestFlightEnvironmentAndReleaseSuffixToFatalEnvelopes() async throws {
        try await withIsolatedUncaughtExceptionSpy {
            let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
            defer { try? FileManager.default.removeItem(at: base) }
            let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)

            let graph = try TraVerseAppGraph(
                storagePaths: paths,
                nativeCore: FakeNativeCoreBridge(),
                locationSession: SpyLocationSessionPort(),
                healthKit: SpyHealthKitPort(),
                entitlements: StubOfflineRevenueCatPort(),
                redactor: StubRedactorPort(),
                screens: makeSpyScreenBundle().bundle,
                observability: nil,
                environmentProvider: StoreKitAppTransactionEnvironmentProvider(isDebugBuild: false) { .sandbox }
            )
            defer { graph.close() }

            let resolvedEnv = await graph.awaitRuntimeEnvironmentResolution()
            XCTAssertEqual(resolvedEnv, .testFlightBeta)

            let handler = try XCTUnwrap(NSGetUncaughtExceptionHandler())
            handler(NSException(name: NSExceptionName("TestFlightCrash"), reason: "secret /Users/demo/home.fit", userInfo: nil))

            let diagFiles = try FileManager.default.contentsOfDirectory(at: paths.diagnosticsDirectoryURL, includingPropertiesForKeys: nil)
            let fatalFile = try XCTUnwrap(
                diagFiles.first { $0.lastPathComponent.hasPrefix("sentry-fatal-") && $0.lastPathComponent.hasSuffix(".envelope") }
            )
            let wireText = try String(contentsOf: fatalFile, encoding: .utf8)
            let lines = wireText.trimmingCharacters(in: .newlines).components(separatedBy: "\n")
            XCTAssertEqual(lines.count, 3)
            let eventJson = lines[2]
            XCTAssertTrue(eventJson.contains("\"environment\":\"testflight\""), eventJson)
            XCTAssertTrue(eventJson.contains("\"release\":\"1.0.0+2-testflight\""), eventJson)
            XCTAssertTrue(eventJson.contains("\"type\":\"TestFlightCrash\""), eventJson)
            XCTAssertFalse(eventJson.contains("home.fit"), eventJson)
            graph.close()
        }
    }

    func testIosBlackBoxFileProtectionBackupExclusionWalReserveAndCapContract() throws {
        let base = FileManager.default.temporaryDirectory
            .appendingPathComponent("traverse-ios-blackbox-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: base) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        XCTAssertEqual(paths.blackBoxFileURL.lastPathComponent, "blackbox.bin")
        XCTAssertEqual(paths.blackBoxFileURL.deletingLastPathComponent(), paths.diagnosticsDirectoryURL)
        XCTAssertEqual(
            IosDiagnosticStorageGuard.requiredBlackBoxFileProtection,
            .completeUntilFirstUserAuthentication
        )

        // 1. WAL safety reserve breach (< 150 MiB free space): refuses to prepare blackbox.bin (silent RAM fallback).
        let lowSpaceGuard = IosDiagnosticStorageGuard(
            directoryURL: paths.diagnosticsDirectoryURL,
            maxDiagnosticBytes: 20 * 1024 * 1024,
            walSafetyReserveBytes: 150 * 1024 * 1024,
            freeSpaceProvider: { _ in 140 * 1024 * 1024 }
        )
        XCTAssertNil(lowSpaceGuard.prepareProtectedBlackBoxFile())
        XCTAssertFalse(FileManager.default.fileExists(atPath: paths.blackBoxFileURL.path))

        // 2. Out-of-range production size (< 1 MiB or > 2 MiB + 4 KiB) is refused cleanly.
        let normalGuard = IosDiagnosticStorageGuard(
            directoryURL: paths.diagnosticsDirectoryURL,
            maxDiagnosticBytes: 20 * 1024 * 1024,
            walSafetyReserveBytes: 150 * 1024 * 1024,
            freeSpaceProvider: { _ in 512 * 1024 * 1024 }
        )
        XCTAssertNil(normalGuard.prepareProtectedBlackBoxFile(targetSizeBytes: 512 * 1024))
        XCTAssertNil(normalGuard.prepareProtectedBlackBoxFile(targetSizeBytes: 4 * 1024 * 1024))

        // 3. Valid 1 MiB blackbox prepares TraVerseDiagnostics/blackbox.bin with isExcludedFromBackup = true
        // and preserves existing file contents on cold-launch re-open.
        let preparedURL = try XCTUnwrap(normalGuard.prepareProtectedBlackBoxFile())
        XCTAssertEqual(preparedURL, paths.blackBoxFileURL)
        let backupVals = try preparedURL.resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(backupVals.isExcludedFromBackup, true)

        let sentinel = Data("PRE_CRASH_SENTINEL".utf8)
        try sentinel.write(to: preparedURL)
        let reopenedURL = try XCTUnwrap(normalGuard.prepareProtectedBlackBoxFile())
        XCTAssertEqual(try Data(contentsOf: reopenedURL), sentinel, "Preparing blackbox must never wipe pre-crash contents")

        // 4. Cap enforcement evicts older non-blackbox files while preserving blackbox.bin.
        let tightGuard = IosDiagnosticStorageGuard(
            directoryURL: paths.diagnosticsDirectoryURL,
            maxDiagnosticBytes: 2 * 1024 * 1024,
            walSafetyReserveBytes: 150 * 1024 * 1024,
            freeSpaceProvider: { _ in 512 * 1024 * 1024 }
        )
        XCTAssertTrue(tightGuard.writeSafely(filename: "old-log.jsonl", data: Data(repeating: 0x41, count: 600_000)))
        XCTAssertTrue(tightGuard.writeSafely(filename: "new-log.jsonl", data: Data(repeating: 0x42, count: 600_000)))
        XCTAssertTrue(FileManager.default.fileExists(atPath: preparedURL.path))

        // 5. Emergency WAL-reserve prune invokes beforeBlackBoxUnlink strictly BEFORE removing blackbox.bin.
        final class UnlinkProbe: @unchecked Sendable {
            private let lock = NSLock()
            var callbackInvokedWhileFileExisted = false
            var count = 0
            func record(fileExists: Bool) {
                lock.lock()
                count += 1
                callbackInvokedWhileFileExisted = fileExists
                lock.unlock()
            }
        }
        let probe = UnlinkProbe()
        let emergencyGuard = IosDiagnosticStorageGuard(
            directoryURL: paths.diagnosticsDirectoryURL,
            maxDiagnosticBytes: 20 * 1024 * 1024,
            walSafetyReserveBytes: 150 * 1024 * 1024,
            freeSpaceProvider: { _ in 100 * 1024 * 1024 }
        )
        emergencyGuard.setBeforeBlackBoxUnlink {
            probe.record(fileExists: FileManager.default.fileExists(atPath: preparedURL.path))
        }
        XCTAssertFalse(emergencyGuard.writeSafely(filename: "wal-breach.jsonl", data: Data(repeating: 0x43, count: 1024)))
        XCTAssertEqual(probe.count, 1)
        XCTAssertTrue(probe.callbackInvokedWhileFileExisted, "beforeBlackBoxUnlink must fire BEFORE blackbox.bin is unlinked")
        XCTAssertFalse(FileManager.default.fileExists(atPath: preparedURL.path))
    }
}
