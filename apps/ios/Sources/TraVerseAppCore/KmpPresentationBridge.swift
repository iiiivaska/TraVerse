#if canImport(TraVersePresentationCore)
import Foundation
import TraVersePresentationCore

// INVARIANT: ADR-001 §2 — thin non-UI Swift adapters delegating 100% of presentation state and
// intents to shared KMP ViewModels exported by TraVersePresentationCore (SKIE 0.10.16).

public final class KmpAtlasMapAdapter: AtlasMapScreenPort, @unchecked Sendable {
    public let screenIdentifier = "AtlasMapViewModel"
    public let viewModel: AtlasMapViewModel
    private let lock = NSLock()
    private let onClear: @Sendable () -> Void
    private var cleared = false

    public init(viewModel: AtlasMapViewModel, onClear: @escaping @Sendable () -> Void = {}) {
        self.viewModel = viewModel
        self.onClear = onClear
    }

    public var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    public var currentState: AtlasMapUiState? {
        viewModel.uiState.value
    }

    public var uiStateStream: SkieSwiftOptionalStateFlow<AtlasMapUiState> {
        viewModel.uiState
    }

    public func dispatch(_ intent: any AtlasMapIntent) {
        viewModel.onIntent(intent: intent)
    }

    public func loadAtlas() {
        viewModel.onIntent(intent: AtlasMapIntentLoad.shared)
    }

    public func refreshTerritory() {
        viewModel.onIntent(intent: AtlasMapIntentRefreshTerritory.shared)
    }

    public func clearRoute() {
        viewModel.onIntent(intent: AtlasMapIntentClearRoute.shared)
    }

    public func clear() {
        lock.lock()
        if cleared {
            lock.unlock()
            return
        }
        cleared = true
        lock.unlock()
        onClear()
    }
}

public final class KmpActiveRideHudAdapter: ActiveRideHudScreenPort, @unchecked Sendable {
    public let screenIdentifier = "ActiveRideHudViewModel"
    public let viewModel: ActiveRideHudViewModel
    private let lock = NSLock()
    private let onClear: @Sendable () -> Void
    private var cleared = false

    public init(viewModel: ActiveRideHudViewModel, onClear: @escaping @Sendable () -> Void = {}) {
        self.viewModel = viewModel
        self.onClear = onClear
    }

    public var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    public var currentState: ActiveRideHudUiState? {
        viewModel.uiState.value
    }

    public var uiStateStream: SkieSwiftOptionalStateFlow<ActiveRideHudUiState> {
        viewModel.uiState
    }

    public func dispatch(_ intent: any ActiveRideHudIntent) {
        viewModel.onIntent(intent: intent)
    }

    public func pauseRide() {
        viewModel.onIntent(intent: ActiveRideHudIntentPauseRide.shared)
    }

    public func resumeRide() {
        viewModel.onIntent(intent: ActiveRideHudIntentResumeRide.shared)
    }

    public func finishRide() {
        viewModel.onIntent(intent: ActiveRideHudIntentFinishRide.shared)
    }

    public func clear() {
        lock.lock()
        if cleared {
            lock.unlock()
            return
        }
        cleared = true
        lock.unlock()
        onClear()
    }
}

public final class KmpPostRideSummaryAdapter: PostRideSummaryScreenPort, @unchecked Sendable {
    public let screenIdentifier = "PostRideSummaryViewModel"
    public let viewModel: PostRideSummaryViewModel
    private let lock = NSLock()
    private let onClear: @Sendable () -> Void
    private var cleared = false

    public init(viewModel: PostRideSummaryViewModel, onClear: @escaping @Sendable () -> Void = {}) {
        self.viewModel = viewModel
        self.onClear = onClear
    }

    public var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    public var currentState: PostRideSummaryUiState? {
        viewModel.uiState.value
    }

    public var uiStateStream: SkieSwiftOptionalStateFlow<PostRideSummaryUiState> {
        viewModel.uiState
    }

    public func dispatch(_ intent: any PostRideSummaryIntent) {
        viewModel.onIntent(intent: intent)
    }

    public func confirmExport() {
        viewModel.onIntent(intent: PostRideSummaryIntentConfirmExport.shared)
    }

    public func clearExportPreview() {
        viewModel.onIntent(intent: PostRideSummaryIntentClearExportPreview.shared)
    }

    public func clear() {
        lock.lock()
        if cleared {
            lock.unlock()
            return
        }
        cleared = true
        lock.unlock()
        onClear()
    }
}

public final class KmpBulkImportAdapter: BulkImportScreenPort, @unchecked Sendable {
    public let screenIdentifier = "BulkImportViewModel"
    public let viewModel: BulkImportViewModel
    private let lock = NSLock()
    private let onClear: @Sendable () -> Void
    private var cleared = false

    public init(viewModel: BulkImportViewModel, onClear: @escaping @Sendable () -> Void = {}) {
        self.viewModel = viewModel
        self.onClear = onClear
    }

    public var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    public var currentState: BulkImportUiState? {
        viewModel.uiState.value
    }

    public var uiStateStream: SkieSwiftOptionalStateFlow<BulkImportUiState> {
        viewModel.uiState
    }

    public func dispatch(_ intent: any BulkImportIntent) {
        viewModel.onIntent(intent: intent)
    }

    public func cancelImport() {
        viewModel.onIntent(intent: BulkImportIntentCancelImport.shared)
    }

    public func reset() {
        viewModel.onIntent(intent: BulkImportIntentReset.shared)
    }

    public func clear() {
        lock.lock()
        if cleared {
            lock.unlock()
            return
        }
        cleared = true
        lock.unlock()
        onClear()
    }
}

public final class KmpPrivacyZoneAdapter: PrivacyZoneScreenPort, @unchecked Sendable {
    public let screenIdentifier = "PrivacyZoneViewModel"
    public let viewModel: PrivacyZoneViewModel
    private let lock = NSLock()
    private let onClear: @Sendable () -> Void
    private var cleared = false

    public init(viewModel: PrivacyZoneViewModel, onClear: @escaping @Sendable () -> Void = {}) {
        self.viewModel = viewModel
        self.onClear = onClear
    }

    public var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    public var currentState: PrivacyZoneUiState? {
        viewModel.uiState.value
    }

    public var uiStateStream: SkieSwiftOptionalStateFlow<PrivacyZoneUiState> {
        viewModel.uiState
    }

    public func dispatch(_ intent: any PrivacyZoneIntent) {
        viewModel.onIntent(intent: intent)
    }

    public func loadZones() {
        viewModel.onIntent(intent: PrivacyZoneIntentLoad.shared)
    }

    public func clear() {
        lock.lock()
        if cleared {
            lock.unlock()
            return
        }
        cleared = true
        lock.unlock()
        onClear()
    }
}

public final class KmpBikeGarageAdapter: BikeGarageScreenPort, @unchecked Sendable {
    public let screenIdentifier = "BikeGarageViewModel"
    public let viewModel: BikeGarageViewModel
    private let lock = NSLock()
    private let onClear: @Sendable () -> Void
    private var cleared = false

    public init(viewModel: BikeGarageViewModel, onClear: @escaping @Sendable () -> Void = {}) {
        self.viewModel = viewModel
        self.onClear = onClear
    }

    public var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    public var currentState: BikeGarageUiState? {
        viewModel.uiState.value
    }

    public var uiStateStream: SkieSwiftOptionalStateFlow<BikeGarageUiState> {
        viewModel.uiState
    }

    public func dispatch(_ intent: any BikeGarageIntent) {
        viewModel.onIntent(intent: intent)
    }

    public func loadGarage() {
        viewModel.onIntent(intent: BikeGarageIntentLoad.shared)
    }

    public func recalculateMileage() {
        viewModel.onIntent(intent: BikeGarageIntentRecalculateMileage.shared)
    }

    public func clear() {
        lock.lock()
        if cleared {
            lock.unlock()
            return
        }
        cleared = true
        lock.unlock()
        onClear()
    }
}

public final class KmpPaywallAdapter: PaywallScreenPort, @unchecked Sendable {
    public let screenIdentifier = "PaywallViewModel"
    public let viewModel: PaywallViewModel
    private let lock = NSLock()
    private let onClear: @Sendable () -> Void
    private var cleared = false

    public init(viewModel: PaywallViewModel, onClear: @escaping @Sendable () -> Void = {}) {
        self.viewModel = viewModel
        self.onClear = onClear
    }

    public var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    public var currentState: PaywallUiState? {
        viewModel.uiState.value
    }

    public var uiStateStream: SkieSwiftOptionalStateFlow<PaywallUiState> {
        viewModel.uiState
    }

    public func dispatch(_ intent: any PaywallIntent) {
        viewModel.onIntent(intent: intent)
    }

    public func load(isRideActive: Bool) {
        viewModel.onIntent(intent: PaywallIntentLoad(isRideActive: isRideActive))
    }

    public func refreshEntitlement(isRideActive: Bool) {
        viewModel.onIntent(intent: PaywallIntentRefreshEntitlement(isRideActive: isRideActive))
    }

    public func restorePurchases() {
        viewModel.onIntent(intent: PaywallIntentRestorePurchases.shared)
    }

    public func clear() {
        lock.lock()
        if cleared {
            lock.unlock()
            return
        }
        cleared = true
        lock.unlock()
        onClear()
    }
}

public extension PresentationScreenBundle {
    static func fromKmpViewModels(
        atlasMap: AtlasMapViewModel,
        activeRideHud: ActiveRideHudViewModel,
        postRideSummary: PostRideSummaryViewModel,
        bulkImport: BulkImportViewModel,
        privacyZone: PrivacyZoneViewModel,
        bikeGarage: BikeGarageViewModel,
        paywall: PaywallViewModel,
        onClear: @escaping @Sendable () -> Void = {}
    ) -> PresentationScreenBundle {
        PresentationScreenBundle(
            atlasMap: KmpAtlasMapAdapter(viewModel: atlasMap, onClear: onClear),
            activeRideHud: KmpActiveRideHudAdapter(viewModel: activeRideHud, onClear: onClear),
            postRideSummary: KmpPostRideSummaryAdapter(viewModel: postRideSummary, onClear: onClear),
            bulkImport: KmpBulkImportAdapter(viewModel: bulkImport, onClear: onClear),
            privacyZone: KmpPrivacyZoneAdapter(viewModel: privacyZone, onClear: onClear),
            bikeGarage: KmpBikeGarageAdapter(viewModel: bikeGarage, onClear: onClear),
            paywall: KmpPaywallAdapter(viewModel: paywall, onClear: onClear)
        )
    }
}
#endif
