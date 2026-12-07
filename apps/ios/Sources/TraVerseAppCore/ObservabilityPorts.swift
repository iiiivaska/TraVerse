import Foundation
#if canImport(StoreKit)
import StoreKit
#endif
#if canImport(MetricKit) && os(iOS)
import MetricKit
#endif
#if canImport(TraVerseShared)
import TraVerseShared
#endif

// INVARIANT: ADR-006 §5.2 — CustomStringConvertible & CustomDebugStringConvertible static redaction helpers.
public struct RedactedGeoPoint: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let latDeg: Double
    public let lonDeg: Double

    public init(latDeg: Double, lonDeg: Double) {
        self.latDeg = latDeg
        self.lonDeg = lonDeg
    }

    public var description: String { "GeoPoint(<redacted>)" }
    public var debugDescription: String { "GeoPoint(<redacted>)" }
}

public struct RedactedTrackPoint: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let latDeg: Double
    public let lonDeg: Double
    public let timestampMs: Int64

    public init(latDeg: Double, lonDeg: Double, timestampMs: Int64) {
        self.latDeg = latDeg
        self.lonDeg = lonDeg
        self.timestampMs = timestampMs
    }

    public var description: String { "TrackPoint(<redacted>)" }
    public var debugDescription: String { "TrackPoint(<redacted>)" }
}

public struct RedactedH3Cell: Equatable, Hashable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let rawValue: UInt64

    public init(rawValue: UInt64) {
        self.rawValue = rawValue
    }

    public var description: String { "H3Cell(<redacted>)" }
    public var debugDescription: String { "H3Cell(<redacted>)" }
}

public struct RedactedPrivacyZoneRef: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let id: String
    public let name: String
    public let center: RedactedGeoPoint
    public let radiusMeters: Double

    public init(id: String, name: String, center: RedactedGeoPoint, radiusMeters: Double) {
        self.id = id
        self.name = name
        self.center = center
        self.radiusMeters = radiusMeters
    }

    public var description: String { "PrivacyZone(<redacted>)" }
    public var debugDescription: String { "PrivacyZone(<redacted>)" }
}

public struct RedactedRegionPackRef: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let packId: String
    public let name: String

    public init(packId: String, name: String) {
        self.packId = packId
        self.name = name
    }

    public var description: String { "RegionPackId(<redacted>)" }
    public var debugDescription: String { "RegionPackId(<redacted>)" }
}

public struct RedactedHealthKitWorkoutSummary: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let workoutCount: Int
    public let totalDurationSeconds: Double
    public let totalDistanceMeters: Double

    public init(workoutCount: Int, totalDurationSeconds: Double, totalDistanceMeters: Double) {
        self.workoutCount = workoutCount
        self.totalDurationSeconds = totalDurationSeconds
        self.totalDistanceMeters = totalDistanceMeters
    }

    // INVARIANT: Apple 5.1.3(i) — never expose HKWorkout counts, durations, or distances via string descriptions.
    public var description: String { "HealthKitWorkoutSummary(<redacted>)" }
    public var debugDescription: String { "HealthKitWorkoutSummary(<redacted>)" }
}

public enum AppRuntimeEnvironment: String, Equatable, Sendable {
    case debug
    case testFlightBeta
    case production
}

public protocol AppTransactionEnvironmentProvider: Sendable {
    func resolveEnvironment() async -> AppRuntimeEnvironment
}

public enum AppTransactionLookupOutcome: Equatable, Sendable {
    case sandbox
    case production
    case unverified
    case unavailable
}

public struct StoreKitAppTransactionEnvironmentProvider: AppTransactionEnvironmentProvider {
    private let isDebugBuild: Bool
    private let lookup: @Sendable () async -> AppTransactionLookupOutcome

    public init(
        isDebugBuild: Bool = Self.defaultIsDebugBuild,
        lookup: @escaping @Sendable () async -> AppTransactionLookupOutcome = { await Self.liveStoreKitLookup() }
    ) {
        self.isDebugBuild = isDebugBuild
        self.lookup = lookup
    }

    // INVARIANT: ADR-006 §6.3 — single-binary TestFlight vs App Store resolution fails safely to .production.
    public func resolveEnvironment() async -> AppRuntimeEnvironment {
        if isDebugBuild {
            return .debug
        }
        switch await lookup() {
        case .sandbox:
            return .testFlightBeta
        case .production, .unverified, .unavailable:
            return .production
        }
    }

    public static var defaultIsDebugBuild: Bool {
        #if DEBUG
        return true
        #else
        return false
        #endif
    }

    public static func liveStoreKitLookup() async -> AppTransactionLookupOutcome {
        #if canImport(StoreKit)
        if #available(iOS 16.0, macOS 13.0, *) {
            do {
                let verification = try await AppTransaction.shared
                switch verification {
                case .verified(let transaction):
                    if transaction.environment == .sandbox {
                        return .sandbox
                    }
                    return .production
                case .unverified:
                    return .unverified
                }
            } catch {
                return .unavailable
            }
        }
        #endif
        return .unavailable
    }
}

public struct MetricKitAllowlistedSummary: Equatable, Sendable {
    public let crashCount: Int
    public let hangCount: Int
    public let jetsamCount: Int
    public let cpuExceptionCount: Int
    public let diskWriteExceptionCount: Int

    public init(
        crashCount: Int,
        hangCount: Int,
        jetsamCount: Int,
        cpuExceptionCount: Int,
        diskWriteExceptionCount: Int
    ) {
        self.crashCount = max(0, crashCount)
        self.hangCount = max(0, hangCount)
        self.jetsamCount = max(0, jetsamCount)
        self.cpuExceptionCount = max(0, cpuExceptionCount)
        self.diskWriteExceptionCount = max(0, diskWriteExceptionCount)
    }
}

public struct RawMetricKitDiagnosticInput: Sendable {
    public let crashCount: Int
    public let hangCount: Int
    public let jetsamCount: Int
    public let cpuExceptionCount: Int
    public let diskWriteExceptionCount: Int
    public let rawFreeTextMetadata: String?

    public init(
        crashCount: Int,
        hangCount: Int,
        jetsamCount: Int,
        cpuExceptionCount: Int,
        diskWriteExceptionCount: Int,
        rawFreeTextMetadata: String? = nil
    ) {
        self.crashCount = crashCount
        self.hangCount = hangCount
        self.jetsamCount = jetsamCount
        self.cpuExceptionCount = cpuExceptionCount
        self.diskWriteExceptionCount = diskWriteExceptionCount
        self.rawFreeTextMetadata = rawFreeTextMetadata
    }
}

public protocol MetricKitDiagnosticSink: Sendable {
    func recordAllowlistedSummary(_ summary: MetricKitAllowlistedSummary)
}

public final class MetricKitDiagnosticSubscriber: NSObject, @unchecked Sendable {
    private let lock = NSLock()
    private let sink: MetricKitDiagnosticSink
    private var riderOptedOut = false
    private var registered = false

    public init(sink: MetricKitDiagnosticSink) {
        self.sink = sink
        super.init()
    }

    public var isRiderOptedOut: Bool {
        lock.lock()
        defer { lock.unlock() }
        return riderOptedOut
    }

    public func setRiderOptOut(_ optOut: Bool) {
        lock.lock()
        riderOptedOut = optOut
        lock.unlock()
    }

    public func startObserving() {
        lock.lock()
        if registered {
            lock.unlock()
            return
        }
        registered = true
        lock.unlock()
        #if canImport(MetricKit) && os(iOS)
        MXMetricManager.shared.add(self)
        #endif
    }

    public func stopObserving() {
        lock.lock()
        if !registered {
            lock.unlock()
            return
        }
        registered = false
        lock.unlock()
        #if canImport(MetricKit) && os(iOS)
        MXMetricManager.shared.remove(self)
        #endif
    }

    // INVARIANT: ADR-006 §5.1 & §7.1 — strip rawFreeTextMetadata structurally; forward numeric counts only.
    @discardableResult
    public func ingestAllowlisted(_ input: RawMetricKitDiagnosticInput) -> MetricKitAllowlistedSummary? {
        if isRiderOptedOut {
            return nil
        }
        let summary = MetricKitAllowlistedSummary(
            crashCount: input.crashCount,
            hangCount: input.hangCount,
            jetsamCount: input.jetsamCount,
            cpuExceptionCount: input.cpuExceptionCount,
            diskWriteExceptionCount: input.diskWriteExceptionCount
        )
        sink.recordAllowlistedSummary(summary)
        return summary
    }
}

#if canImport(MetricKit) && os(iOS)
extension MetricKitDiagnosticSubscriber: MXMetricManagerSubscriber {
    public func didReceive(_ payloads: [MXDiagnosticPayload]) {
        for payload in payloads {
            _ = ingestAllowlisted(
                RawMetricKitDiagnosticInput(
                    crashCount: payload.crashDiagnostics?.count ?? 0,
                    hangCount: payload.hangDiagnostics?.count ?? 0,
                    jetsamCount: 0,
                    cpuExceptionCount: payload.cpuExceptionDiagnostics?.count ?? 0,
                    diskWriteExceptionCount: payload.diskWriteExceptionDiagnostics?.count ?? 0,
                    rawFreeTextMetadata: nil
                )
            )
        }
    }
}
#endif

public protocol UnhandledExceptionHookInstalling: Sendable {
    var isInstalled: Bool { get }
    func install(onScrubbedFatal: @escaping @Sendable (String) -> Void)
    func uninstall()
}

private func traverseFoundationUncaughtExceptionTrampoline(_ exception: NSException) {
    FoundationUncaughtExceptionDispatcher.shared.handle(exception)
}

private final class FoundationUncaughtExceptionDispatcher: @unchecked Sendable {
    static let shared = FoundationUncaughtExceptionDispatcher()

    private let lock = NSLock()
    private var previousHandler: (@convention(c) (NSException) -> Void)?
    private var activeHandler: (@Sendable (String) -> Void)?
    private var installed = false

    func install(handler: @escaping @Sendable (String) -> Void) {
        lock.lock()
        if !installed {
            previousHandler = NSGetUncaughtExceptionHandler()
            installed = true
        }
        activeHandler = handler
        lock.unlock()
        NSSetUncaughtExceptionHandler(traverseFoundationUncaughtExceptionTrampoline)
    }

    func uninstall() {
        lock.lock()
        guard installed else {
            lock.unlock()
            return
        }
        let prev = previousHandler
        previousHandler = nil
        activeHandler = nil
        installed = false
        lock.unlock()
        NSSetUncaughtExceptionHandler(prev)
    }

    func handle(_ exception: NSException) {
        lock.lock()
        let callback = activeHandler
        let prev = previousHandler
        lock.unlock()

        // INVARIANT: ADR-006 §5.1 & §6.4 — emit structural exception type name only; drop free-text reason/userInfo.
        callback?(exception.name.rawValue)
        prev?(exception)
    }
}

public final class KmpUnhandledExceptionHookBridge: UnhandledExceptionHookInstalling, @unchecked Sendable {
    public typealias NativeHookRegistrar = @Sendable (@escaping @Sendable (String) -> Void) -> (@Sendable () -> Void)

    private let lock = NSLock()
    private let redactor: RedactorPort
    private let registerNativeHook: NativeHookRegistrar
    private var installed = false
    private var activeCallback: (@Sendable (String) -> Void)?
    private var nativeTeardown: (@Sendable () -> Void)?

    public init(
        redactor: RedactorPort,
        registerNativeHook: @escaping NativeHookRegistrar = KmpUnhandledExceptionHookBridge.productionNativeHookRegistrar
    ) {
        self.redactor = redactor
        self.registerNativeHook = registerNativeHook
    }

    // INVARIANT: ADR-006 §6.4 — bind real Kotlin/Native setUnhandledExceptionHook (when TraVerseShared is linked) + Darwin NSUncaughtExceptionHandler.
    public static func productionNativeHookRegistrar(
        _ handler: @escaping @Sendable (String) -> Void
    ) -> (@Sendable () -> Void) {
        #if canImport(TraVerseShared)
        IosKmpUnhandledExceptionBridge.shared.installWithSummaryCallback { summary in
            handler(summary)
        }
        #else
        bindDynamicKmpBridgeIfLoaded(handler)
        #endif
        FoundationUncaughtExceptionDispatcher.shared.install(handler: handler)
        return {
            FoundationUncaughtExceptionDispatcher.shared.uninstall()
        }
    }

    private static func bindDynamicKmpBridgeIfLoaded(_ handler: @escaping @Sendable (String) -> Void) {
        #if canImport(ObjectiveC)
        let candidateNames = [
            "TraVerseSharedIosKmpUnhandledExceptionBridge",
            "PlatformAdaptersIosKmpUnhandledExceptionBridge",
            "IosKmpUnhandledExceptionBridge",
        ]
        for className in candidateNames {
            guard let bridgeClass = NSClassFromString(className) as? NSObject.Type else { continue }
            let sharedSel = NSSelectorFromString("shared")
            let installSel = NSSelectorFromString("installWithSummaryCallbackOnScrubbedSummary:")
            guard bridgeClass.responds(to: sharedSel),
                  let sharedObj = bridgeClass.perform(sharedSel)?.takeUnretainedValue() as? NSObject,
                  sharedObj.responds(to: installSel) else {
                continue
            }
            let block: @convention(block) (NSString) -> Void = { rawSummary in
                handler(rawSummary as String)
            }
            _ = sharedObj.perform(installSel, with: block)
            return
        }
        #endif
    }

    public var isInstalled: Bool {
        lock.lock()
        defer { lock.unlock() }
        return installed
    }

    public func install(onScrubbedFatal: @escaping @Sendable (String) -> Void) {
        lock.lock()
        if installed {
            lock.unlock()
            return
        }
        installed = true
        activeCallback = onScrubbedFatal
        lock.unlock()

        let redactorRef = self.redactor
        let teardown = registerNativeHook { rawMessage in
            let scrubbed = redactorRef.redactMessage(rawMessage)
            onScrubbedFatal(scrubbed)
        }

        lock.lock()
        if installed {
            nativeTeardown = teardown
            lock.unlock()
        } else {
            lock.unlock()
            teardown()
        }
    }

    public func dispatchSyntheticUnhandledExceptionForTesting(_ rawMessage: String) {
        lock.lock()
        let cb = activeCallback
        let active = installed
        lock.unlock()
        guard active, let cb else { return }
        cb(redactor.redactMessage(rawMessage))
    }

    public func uninstall() {
        lock.lock()
        let teardown = nativeTeardown
        installed = false
        activeCallback = nil
        nativeTeardown = nil
        lock.unlock()
        teardown?()
    }
}

public final class IosDiagnosticStorageGuard: @unchecked Sendable {
    public static let maxDiagnosticDiskBytes: Int64 = 20 * 1024 * 1024
    public static let walSafetyReserveBytes: Int64 = 150 * 1024 * 1024

    public typealias FreeSpaceProvider = @Sendable (URL) -> Int64?

    private let lock = NSLock()
    public let directoryURL: URL
    public let maxDiagnosticBytes: Int64
    public let walSafetyReserveBytes: Int64
    private let freeSpaceProvider: FreeSpaceProvider

    public init(
        directoryURL: URL,
        maxDiagnosticBytes: Int64 = IosDiagnosticStorageGuard.maxDiagnosticDiskBytes,
        walSafetyReserveBytes: Int64 = IosDiagnosticStorageGuard.walSafetyReserveBytes,
        freeSpaceProvider: @escaping FreeSpaceProvider = IosDiagnosticStorageGuard.defaultFreeSpaceBytes
    ) {
        self.directoryURL = directoryURL
        self.maxDiagnosticBytes = max(1, maxDiagnosticBytes)
        self.walSafetyReserveBytes = max(0, walSafetyReserveBytes)
        self.freeSpaceProvider = freeSpaceProvider
    }

    // INVARIANT: ADR-006 §4.4 — ensure TraVerseDiagnostics exists and is excluded from system backup prior to every write.
    public func ensureExcludedDirectory() throws {
        var dir = directoryURL
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try dir.setResourceValues(values)
    }

    // INVARIANT: ADR-002 §2.3 & ADR-006 §4.4 — enforce <= 20 MiB diagnostic disk cap and 150 MiB WAL safety reserve.
    @discardableResult
    public func writeSafely(filename: String, data: Data) -> Bool {
        guard !filename.isEmpty, !filename.contains("/"), !filename.contains("\\"), !filename.contains("..") else {
            return false
        }
        return lock.withLock {
            let needed = Int64(data.count)
            guard needed <= maxDiagnosticBytes else { return false }
            guard (try? ensureExcludedDirectory()) != nil else { return false }

            guard let freeBytes = freeSpaceProvider(directoryURL) else { return false }
            if freeBytes - needed < walSafetyReserveBytes {
                pruneAllDiagnosticsLocked()
                return false
            }

            let entries = listFileEntriesLocked().filter { $0.name != filename }
            var totalUsed = entries.reduce(Int64(0)) { $0 + $1.sizeBytes }
            if totalUsed + needed > maxDiagnosticBytes {
                let oldestFirst = entries.sorted { lhs, rhs in
                    if lhs.modifiedAt != rhs.modifiedAt {
                        return lhs.modifiedAt < rhs.modifiedAt
                    }
                    return lhs.name < rhs.name
                }
                for candidate in oldestFirst {
                    if totalUsed + needed <= maxDiagnosticBytes { break }
                    if (try? FileManager.default.removeItem(at: candidate.url)) != nil {
                        totalUsed -= candidate.sizeBytes
                    }
                }
            }
            guard totalUsed + needed <= maxDiagnosticBytes else { return false }
            guard let postFree = freeSpaceProvider(directoryURL), postFree - needed >= walSafetyReserveBytes else {
                return false
            }

            let target = directoryURL.appendingPathComponent(filename, isDirectory: false)
            return (try? data.write(to: target, options: .atomic)) != nil
        }
    }

    @discardableResult
    public func pruneAllDiagnostics() -> Int {
        lock.withLock { pruneAllDiagnosticsLocked() }
    }

    private struct EntryInfo {
        let url: URL
        let name: String
        let sizeBytes: Int64
        let modifiedAt: Date
    }

    private func listFileEntriesLocked() -> [EntryInfo] {
        guard let urls = try? FileManager.default.contentsOfDirectory(
            at: directoryURL,
            includingPropertiesForKeys: [.fileSizeKey, .contentModificationDateKey, .isRegularFileKey],
            options: [.skipsHiddenFiles]
        ) else {
            return []
        }
        return urls.compactMap { url in
            guard let values = try? url.resourceValues(forKeys: [.fileSizeKey, .contentModificationDateKey, .isRegularFileKey]),
                  values.isRegularFile == true else {
                return nil
            }
            return EntryInfo(
                url: url,
                name: url.lastPathComponent,
                sizeBytes: Int64(values.fileSize ?? 0),
                modifiedAt: values.contentModificationDate ?? Date.distantPast
            )
        }
    }

    @discardableResult
    private func pruneAllDiagnosticsLocked() -> Int {
        var deleted = 0
        for entry in listFileEntriesLocked() {
            if (try? FileManager.default.removeItem(at: entry.url)) != nil {
                deleted += 1
            }
        }
        return deleted
    }

    public static func defaultFreeSpaceBytes(for directoryURL: URL) -> Int64? {
        if let values = try? directoryURL.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey]),
           let important = values.volumeAvailableCapacityForImportantUsage {
            return important
        }
        if let values = try? directoryURL.resourceValues(forKeys: [.volumeAvailableCapacityKey]),
           let regular = values.volumeAvailableCapacity {
            return Int64(regular)
        }
        return nil
    }
}

public final class ProductionMetricKitDiagnosticSink: MetricKitDiagnosticSink, @unchecked Sendable {
    private let lock = NSLock()
    private let storageGuard: IosDiagnosticStorageGuard?
    private let onAllowlistedSummary: @Sendable (MetricKitAllowlistedSummary) -> Void
    private var summaries: [MetricKitAllowlistedSummary] = []

    public init(
        diagnosticsDirectoryURL: URL? = nil,
        storageGuard: IosDiagnosticStorageGuard? = nil,
        onAllowlistedSummary: @escaping @Sendable (MetricKitAllowlistedSummary) -> Void = { _ in }
    ) {
        self.storageGuard = storageGuard ?? diagnosticsDirectoryURL.map { IosDiagnosticStorageGuard(directoryURL: $0) }
        self.onAllowlistedSummary = onAllowlistedSummary
    }

    public func recentSummaries() -> [MetricKitAllowlistedSummary] {
        lock.lock()
        defer { lock.unlock() }
        return summaries
    }

    public func recordAllowlistedSummary(_ summary: MetricKitAllowlistedSummary) {
        let snapshot: [MetricKitAllowlistedSummary]
        lock.lock()
        if summaries.count >= 16 {
            summaries.removeFirst()
        }
        summaries.append(summary)
        snapshot = summaries
        lock.unlock()

        persistAllowlistedJson(snapshot)
        onAllowlistedSummary(summary)
    }

    private func persistAllowlistedJson(_ items: [MetricKitAllowlistedSummary]) {
        guard let guardRef = storageGuard else { return }
        // INVARIANT: ADR-006 §7.1 — persist strictly the 5 numeric MetricKit counters for Diagnostic .zip (0 PII/free text).
        let payload = items.map { item -> [String: Int] in
            [
                "crash_count": item.crashCount,
                "hang_count": item.hangCount,
                "jetsam_count": item.jetsamCount,
                "cpu_exception_count": item.cpuExceptionCount,
                "disk_write_exception_count": item.diskWriteExceptionCount,
            ]
        }
        guard let data = try? JSONSerialization.data(withJSONObject: payload, options: [.sortedKeys]) else {
            return
        }
        _ = guardRef.writeSafely(filename: "metrickit_summary.json", data: data)
    }
}

public protocol FatalEnvelopeRecording: Sendable {
    func setRiderOptOut(_ optOut: Bool)
    func recordUnhandledFatal(exceptionType: String)
    @discardableResult
    func flushPersistedFatals() -> Int
    func scheduleAsyncFlushPersistedFatals()
}

public extension FatalEnvelopeRecording {
    func scheduleAsyncFlushPersistedFatals() {
        DispatchQueue.global(qos: .utility).async {
            _ = self.flushPersistedFatals()
        }
    }
}

public final class ProductionFatalEnvelopeSink: FatalEnvelopeRecording, @unchecked Sendable {
    public typealias EnvelopePoster = @Sendable (URL, String, String, Data) -> Bool

    private let lock = NSLock()
    private let flushLock = NSLock()
    private let flushQueue: DispatchQueue
    private let storageGuard: IosDiagnosticStorageGuard?
    private let releaseBuild: String
    private let environment: String
    private let sentryEuDsn: String?
    private let envelopePoster: EnvelopePoster
    private var riderOptedOut = false
    private var seqCounter: UInt64 = 0

    public init(
        diagnosticsDirectoryURL: URL? = nil,
        storageGuard: IosDiagnosticStorageGuard? = nil,
        releaseBuild: String = "0.1.0+1-release",
        environment: String = "release",
        sentryEuDsn: String? = nil,
        flushQueue: DispatchQueue = DispatchQueue(label: "com.traverse.observability.ios.fatal-flusher", qos: .utility),
        envelopePoster: @escaping EnvelopePoster = ProductionFatalEnvelopeSink.defaultEuEnvelopePoster
    ) {
        self.flushQueue = flushQueue
        self.storageGuard = storageGuard ?? diagnosticsDirectoryURL.map { IosDiagnosticStorageGuard(directoryURL: $0) }
        self.releaseBuild = releaseBuild
        self.environment = environment
        self.sentryEuDsn = sentryEuDsn
        self.envelopePoster = envelopePoster
    }

    public func setRiderOptOut(_ optOut: Bool) {
        lock.lock()
        riderOptedOut = optOut
        lock.unlock()
    }

    // INVARIANT: ADR-006 §4.4, §6.4 & §7.1 — persist strictly structural exception type in a 3-line Sentry Envelope bounded by IosDiagnosticStorageGuard.
    public func recordUnhandledFatal(exceptionType: String) {
        lock.lock()
        let optedOut = riderOptedOut
        seqCounter += 1
        let seq = seqCounter
        lock.unlock()
        guard !optedOut, let guardRef = storageGuard else { return }

        let safeType = sanitizeStructuralExceptionType(exceptionType)
        guard let envelopeData = encodeFatalWireEnvelope(exceptionType: safeType) else { return }
        let tsMs = Int64(Date().timeIntervalSince1970 * 1000.0)
        _ = guardRef.writeSafely(filename: "sentry-fatal-\(tsMs)-\(seq).envelope", data: envelopeData)
    }

    public func scheduleAsyncFlushPersistedFatals() {
        flushQueue.async { [weak self] in
            _ = self?.flushPersistedFatals()
        }
    }

    @discardableResult
    public func flushPersistedFatals() -> Int {
        flushLock.withLock {
            lock.lock()
            let optedOut = riderOptedOut
            lock.unlock()
            guard !optedOut,
                  let dir = storageGuard?.directoryURL,
                  let dsn = sentryEuDsn,
                  let endpoint = Self.parseEuEnvelopeEndpoint(dsn) else {
                return 0
            }
            guard let entries = try? FileManager.default.contentsOfDirectory(
                at: dir,
                includingPropertiesForKeys: [.contentModificationDateKey],
                options: [.skipsHiddenFiles]
            ) else {
                return 0
            }
            let pending = entries
                .filter { $0.lastPathComponent.hasPrefix("sentry-fatal-") && $0.lastPathComponent.hasSuffix(".envelope") }
                .sorted { $0.lastPathComponent < $1.lastPathComponent }

            var delivered = 0
            for fileURL in pending {
                // INVARIANT: ADR-006 §7.1 — re-check Rider opt-out before every envelope upload outside lock.
                lock.lock()
                let optedOutNow = riderOptedOut
                lock.unlock()
                if optedOutNow { break }

                guard let data = try? Data(contentsOf: fileURL) else { continue }
                if envelopePoster(endpoint.url, endpoint.authHeader, "application/x-sentry-envelope", data) {
                    try? FileManager.default.removeItem(at: fileURL)
                    delivered += 1
                } else {
                    break
                }
            }
            return delivered
        }
    }

    private func sanitizeStructuralExceptionType(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, trimmed.count <= 96 else { return "UnhandledException" }
        let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "_.$ <-"))
        if trimmed.unicodeScalars.allSatisfy({ allowed.contains($0) }) {
            return trimmed
        }
        return "UnhandledException"
    }

    private func encodeFatalWireEnvelope(exceptionType: String) -> Data? {
        let eventId = UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased()
        let eventObj: [String: Any] = [
            "event_id": eventId,
            "platform": "cocoa",
            "level": "fatal",
            "release": releaseBuild,
            "environment": environment,
            "message": ["formatted": "KMP_UNHANDLED_EXCEPTION"],
            "tags": ["channel": "app.ios.lifecycle", "event": "KMP_UNHANDLED_EXCEPTION"],
            "exception": [
                "values": [
                    [
                        "type": exceptionType,
                        "mechanism": ["type": "generic", "handled": false],
                    ],
                ],
            ],
        ]
        var envHeaderObj: [String: Any] = [
            "event_id": eventId,
            "sdk": ["name": "traverse.ios", "version": "1.0.0"],
        ]
        if let dsn = sentryEuDsn, Self.parseEuEnvelopeEndpoint(dsn) != nil {
            envHeaderObj["dsn"] = dsn
        }
        guard let eventData = try? JSONSerialization.data(withJSONObject: eventObj, options: [.sortedKeys]),
              let envHeaderData = try? JSONSerialization.data(withJSONObject: envHeaderObj, options: [.sortedKeys]),
              let envHeaderStr = String(data: envHeaderData, encoding: .utf8),
              let eventStr = String(data: eventData, encoding: .utf8) else {
            return nil
        }
        let itemHeaderStr = "{\"content_type\":\"application/json\",\"length\":\(eventData.count),\"type\":\"event\"}"
        return "\(envHeaderStr)\n\(itemHeaderStr)\n\(eventStr)\n".data(using: .utf8)
    }

    public static func parseEuEnvelopeEndpoint(_ dsn: String) -> (url: URL, authHeader: String)? {
        guard let components = URLComponents(string: dsn.trimmingCharacters(in: .whitespacesAndNewlines)),
              components.scheme == "https",
              let host = components.host,
              host.hasSuffix(".ingest.de.sentry.io"),
              let publicKey = components.user, !publicKey.isEmpty else {
            return nil
        }
        let projectId = components.path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard !projectId.isEmpty, projectId.allSatisfy(\.isNumber),
              let url = URL(string: "https://\(host)/api/\(projectId)/envelope/") else {
            return nil
        }
        let auth = "Sentry sentry_version=7, sentry_client=traverse.ios/1.0.0, sentry_key=\(publicKey)"
        return (url, auth)
    }

    public static func defaultEuEnvelopePoster(
        url: URL,
        authHeader: String,
        contentType: String,
        payload: Data
    ) -> Bool {
        var req = URLRequest(url: url, timeoutInterval: 5.0)
        req.httpMethod = "POST"
        req.setValue(contentType, forHTTPHeaderField: "Content-Type")
        req.setValue(authHeader, forHTTPHeaderField: "X-Sentry-Auth")
        req.httpBody = payload
        let sem = DispatchSemaphore(value: 0)
        final class StatusBox: @unchecked Sendable { var ok = false }
        let box = StatusBox()
        let task = URLSession.shared.dataTask(with: req) { _, response, error in
            if error == nil, let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) {
                box.ok = true
            }
            sem.signal()
        }
        task.resume()
        _ = sem.wait(timeout: .now() + 5.0)
        return box.ok
    }
}

public struct TraVerseObservabilityBundle: Sendable {
    public let environmentProvider: AppTransactionEnvironmentProvider
    public let metricKitSubscriber: MetricKitDiagnosticSubscriber
    public let unhandledExceptionHook: UnhandledExceptionHookInstalling
    public let fatalEnvelopeSink: FatalEnvelopeRecording

    public init(
        environmentProvider: AppTransactionEnvironmentProvider,
        metricKitSubscriber: MetricKitDiagnosticSubscriber,
        unhandledExceptionHook: UnhandledExceptionHookInstalling,
        fatalEnvelopeSink: FatalEnvelopeRecording = ProductionFatalEnvelopeSink()
    ) {
        self.environmentProvider = environmentProvider
        self.metricKitSubscriber = metricKitSubscriber
        self.unhandledExceptionHook = unhandledExceptionHook
        self.fatalEnvelopeSink = fatalEnvelopeSink
    }

    public static func defaultProduction(
        redactor: RedactorPort,
        diagnosticsDirectoryURL: URL? = nil,
        sentryEuDsn: String? = nil,
        onMetricKitSummary: @escaping @Sendable (MetricKitAllowlistedSummary) -> Void = { _ in },
        registerNativeHook: @escaping KmpUnhandledExceptionHookBridge.NativeHookRegistrar = KmpUnhandledExceptionHookBridge.productionNativeHookRegistrar
    ) -> TraVerseObservabilityBundle {
        let sharedGuard = diagnosticsDirectoryURL.map { IosDiagnosticStorageGuard(directoryURL: $0) }
        let metricKitSink = ProductionMetricKitDiagnosticSink(
            storageGuard: sharedGuard,
            onAllowlistedSummary: onMetricKitSummary
        )
        let fatalSink = ProductionFatalEnvelopeSink(
            storageGuard: sharedGuard,
            sentryEuDsn: sentryEuDsn
        )
        return TraVerseObservabilityBundle(
            environmentProvider: StoreKitAppTransactionEnvironmentProvider(),
            metricKitSubscriber: MetricKitDiagnosticSubscriber(sink: metricKitSink),
            unhandledExceptionHook: KmpUnhandledExceptionHookBridge(
                redactor: redactor,
                registerNativeHook: registerNativeHook
            ),
            fatalEnvelopeSink: fatalSink
        )
    }
}
