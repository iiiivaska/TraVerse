import Foundation

public final class TraVerseAppGraph: @unchecked Sendable {
    public let storagePaths: TraVerseStoragePaths
    public let nativeCore: NativeCoreBridging
    public let locationSession: LocationSessionPort
    public let healthKit: HealthKitPort
    public let entitlements: RevenueCatEntitlementPort
    public let redactor: RedactorPort
    public let screens: PresentationScreenBundle
    public let observability: TraVerseObservabilityBundle

    private let lock = NSLock()
    private var closed = false
    private let runtimeEnvironmentTask: Task<AppRuntimeEnvironment, Never>

    public init(
        storagePaths: TraVerseStoragePaths,
        nativeCore: NativeCoreBridging,
        locationSession: LocationSessionPort,
        healthKit: HealthKitPort,
        entitlements: RevenueCatEntitlementPort,
        redactor: RedactorPort,
        screens: PresentationScreenBundle,
        observability: TraVerseObservabilityBundle? = nil,
        environmentProvider: AppTransactionEnvironmentProvider? = nil,
        sentryEuDsn: String? = nil,
        onUnhandledKmpException: (@Sendable (String) -> Void)? = nil,
        onMetricKitSummary: @escaping @Sendable (MetricKitAllowlistedSummary) -> Void = { _ in }
    ) throws {
        let abi = try nativeCore.abiSnapshot()
        guard abi.isCompatible else {
            throw NativeCoreBridgeError.incompatibleABI(abi)
        }
        let resolvedObs = observability ?? TraVerseObservabilityBundle.defaultProduction(
            redactor: redactor,
            diagnosticsDirectoryURL: storagePaths.diagnosticsDirectoryURL,
            sentryEuDsn: sentryEuDsn,
            environmentProvider: environmentProvider ?? StoreKitAppTransactionEnvironmentProvider(),
            onMetricKitSummary: onMetricKitSummary
        )
        self.storagePaths = storagePaths
        self.nativeCore = nativeCore
        self.locationSession = locationSession
        self.healthKit = healthKit
        self.entitlements = entitlements
        self.redactor = redactor
        self.screens = screens
        self.observability = resolvedObs

        let fatalSink = resolvedObs.fatalEnvelopeSink
        _ = resolvedObs.diagnosticStorageGuard?.prepareProtectedBlackBoxFile()
        let observerCallback = onUnhandledKmpException
        resolvedObs.unhandledExceptionHook.installCrashHandler { crashReport in
            fatalSink.recordUnhandledFatal(crashReport)
            observerCallback?(crashReport.exceptionType)
        }
        // INVARIANT: ADR-006 §4.1, §6.3 & §7.1 — resolve Debug/TestFlight/Production off the main thread BEFORE applying sink profile and flushing fatal spool.
        let envProvider = resolvedObs.environmentProvider
        self.runtimeEnvironmentTask = Task.detached(priority: .utility) {
            let resolvedEnv = await envProvider.resolveEnvironment()
            fatalSink.applyRuntimeEnvironment(resolvedEnv)
            if resolvedEnv.remoteSentryEnabled {
                fatalSink.scheduleAsyncFlushPersistedFatals()
            }
            return resolvedEnv
        }
        resolvedObs.metricKitSubscriber.startObserving()
    }

    public func awaitRuntimeEnvironmentResolution() async -> AppRuntimeEnvironment {
        await runtimeEnvironmentTask.value
    }

    public var atlasMap: AtlasMapScreenPort { screens.atlasMap }
    public var activeRideHud: ActiveRideHudScreenPort { screens.activeRideHud }
    public var postRideSummary: PostRideSummaryScreenPort { screens.postRideSummary }
    public var bulkImport: BulkImportScreenPort { screens.bulkImport }
    public var privacyZone: PrivacyZoneScreenPort { screens.privacyZone }
    public var bikeGarage: BikeGarageScreenPort { screens.bikeGarage }
    public var paywall: PaywallScreenPort { screens.paywall }

    public var allScreenPorts: [ClearableViewModelPort] {
        screens.allPorts
    }

    public var isClosed: Bool {
        lock.lock()
        defer { lock.unlock() }
        return closed
    }

    public func close() {
        lock.lock()
        if closed {
            lock.unlock()
            return
        }
        closed = true
        lock.unlock()

        runtimeEnvironmentTask.cancel()
        for port in allScreenPorts {
            port.clear()
        }
        observability.metricKitSubscriber.stopObserving()
        observability.unhandledExceptionHook.uninstall()
        locationSession.stopBackgroundSession()
        nativeCore.close()
    }
}
