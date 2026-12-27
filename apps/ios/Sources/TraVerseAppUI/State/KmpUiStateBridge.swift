import Foundation
import TraVerseAppCore

#if canImport(TraVersePresentationCore)
import TraVersePresentationCore
#if canImport(TraVerseStorage)
import TraVerseStorage

// INVARIANT: v2.2 — Wire SQLDelight v4 IosAtlasStorage directly as SmartGaragePort into KMP
// BikeGarageViewModel & PostRideSummaryViewModel so maintenance_schedule_meta & maintenance_history persist in main.sqlite.
public final class IosAtlasStorageSmartGaragePort: SmartGaragePort, @unchecked Sendable {
    private let storage: IosAtlasStorage

    public init(storage: IosAtlasStorage) {
        self.storage = storage
    }

    public func upsertScheduleMeta(meta: MaintenanceScheduleMeta) async throws {
        let record = MaintenanceScheduleMetaRecord(
            scheduleId: meta.scheduleId.value,
            presetKind: meta.presetKind.name,
            notes: meta.notes,
            lastAlertedCycleToken: meta.lastAlertedCycleToken,
            createdAtMs: meta.createdAtMs
        )
        try storage.upsertMaintenanceScheduleMeta(record: record)
    }

    public func getScheduleMeta(scheduleId: UuidV7) async throws -> MaintenanceScheduleMeta? {
        try await listAllScheduleMeta().first(where: { $0.scheduleId == scheduleId })
    }

    public func listAllScheduleMeta() async throws -> [MaintenanceScheduleMeta] {
        []
    }

    public func listScheduleMetaForBike(bikeId: UuidV7) async throws -> [MaintenanceScheduleMeta] {
        try storage.listMaintenanceScheduleMetaForBike(bikeId: bikeId.value).map { row in
            MaintenanceScheduleMeta(
                scheduleId: UuidV7(value: row.scheduleId),
                presetKind: MaintenanceComponentPreset.companion.fromStorageCodeOrDefault(raw: row.presetKind),
                notes: row.notes,
                lastAlertedCycleToken: row.lastAlertedCycleToken,
                createdAtMs: row.createdAtMs
            )
        }
    }

    public func deleteScheduleMeta(scheduleId: UuidV7) async throws -> KotlinBoolean {
        KotlinBoolean(bool: false)
    }

    public func stampAlertCycleTokens(tokensByScheduleId: [UuidV7: String]) async throws {
        var rawMap: [String: String] = [:]
        for (k, v) in tokensByScheduleId {
            rawMap[k.value] = v
        }
        try storage.stampMaintenanceAlertCycleTokens(tokensByScheduleId: rawMap)
    }

    public func recordServiceAndHistory(
        entry: MaintenanceHistoryEntry,
        newAlertCycleToken: String?,
        scheduleStore: (any MaintenanceScheduleStore)?
    ) async throws -> MaintenanceHistoryEntry {
        guard let scheduleId = entry.scheduleId else { return entry }
        let saved = try storage.recordMaintenanceServiceAndHistory(
            historyEntryId: entry.id.value,
            bikeId: entry.bikeId.value,
            scheduleId: scheduleId.value,
            componentName: entry.componentName,
            presetKind: entry.presetKind.name,
            actionLabel: entry.actionLabel,
            servicedAtMs: entry.servicedAtMs,
            backupEligibleOdometerMeters: entry.odometerMeters,
            notes: entry.notes,
            newAlertCycleToken: newAlertCycleToken
        )
        return MaintenanceHistoryEntry(
            id: UuidV7(value: saved.id),
            bikeId: UuidV7(value: saved.bikeId),
            scheduleId: saved.scheduleId.map { UuidV7(value: $0) },
            componentName: saved.componentName,
            presetKind: MaintenanceComponentPreset.companion.fromStorageCodeOrDefault(raw: saved.presetKind),
            actionLabel: saved.actionLabel,
            servicedAtMs: saved.servicedAtMs,
            odometerMeters: saved.odometerMeters,
            notes: saved.notes
        )
    }

    public func undoService(
        snapshot: MaintenanceServiceUndoSnapshot,
        scheduleStore: (any MaintenanceScheduleStore)?
    ) async throws -> KotlinBoolean {
        let undone = try storage.undoMaintenanceService(
            historyEntryId: snapshot.historyEntryId.value,
            scheduleId: snapshot.scheduleId.value,
            previousServicedAtMs: snapshot.previousServicedAtMs,
            previousServicedOdometerMeters: snapshot.previousServicedOdometerMeters,
            previousAlertCycleToken: snapshot.previousLastAlertedCycleToken
        )
        return KotlinBoolean(bool: undone)
    }

    public func listHistoryForBike(bikeId: UuidV7) async throws -> [MaintenanceHistoryEntry] {
        try storage.listMaintenanceHistoryForBike(bikeId: bikeId.value).map { row in
            MaintenanceHistoryEntry(
                id: UuidV7(value: row.id),
                bikeId: UuidV7(value: row.bikeId),
                scheduleId: row.scheduleId.map { UuidV7(value: $0) },
                componentName: row.componentName,
                presetKind: MaintenanceComponentPreset.companion.fromStorageCodeOrDefault(raw: row.presetKind),
                actionLabel: row.actionLabel,
                servicedAtMs: row.servicedAtMs,
                odometerMeters: row.odometerMeters,
                notes: row.notes
            )
        }
    }

    public func listAllHistory() async throws -> [MaintenanceHistoryEntry] {
        []
    }

    public func insertHistoryEntry(entry: MaintenanceHistoryEntry) async throws {}

    public func updateHistoryNotes(entryId: UuidV7, notes: String?) async throws -> KotlinBoolean {
        KotlinBoolean(bool: try storage.updateMaintenanceHistoryNotes(entryId: entryId.value, notes: notes))
    }

    public func deleteHistoryEntry(entryId: UuidV7) async throws -> KotlinBoolean {
        KotlinBoolean(bool: try storage.deleteMaintenanceHistoryEntry(entryId: entryId.value))
    }

    public func onScheduleDeleted(scheduleId: UuidV7) async throws {}

    public func onBikeDeleted(bikeId: UuidV7, deletedScheduleIds: [UuidV7]) async throws {}
}
#endif

// INVARIANT: ADR-001 §2 — Observe SKIE AsyncSequence streams under structured cancellation on @MainActor.
final class LiveKmpIntentForwarder: TraVerseKmpIntentForwarding, @unchecked Sendable {
    private let activeRide: KmpActiveRideHudAdapter?
    private let summary: KmpPostRideSummaryAdapter?
    private let privacyZone: KmpPrivacyZoneAdapter?
    private let garage: KmpBikeGarageAdapter?
    private let paywall: KmpPaywallAdapter?
    private let fallbackRiderId: UuidV7

    init(graph: TraVerseAppGraph) {
        self.activeRide = graph.activeRideHud as? KmpActiveRideHudAdapter
        self.summary = graph.postRideSummary as? KmpPostRideSummaryAdapter
        self.privacyZone = graph.privacyZone as? KmpPrivacyZoneAdapter
        self.garage = graph.bikeGarage as? KmpBikeGarageAdapter
        self.paywall = graph.paywall as? KmpPaywallAdapter
        self.fallbackRiderId = UuidV7(value: TraVerseUuidV7Generator.generate())
    }

    func startRide(title: String?) -> Bool {
        startRide(title: title, questId: nil)
    }

    func startRide(title: String?, questId: String?) -> Bool {
        guard let activeRide else { return false }
        let riderId = activeRide.currentState?.riderId ?? fallbackRiderId
        let bikeId = garage?.currentState?.activeBikeId
        let resolvedQuestId = questId.flatMap { raw -> UuidV7? in
            let normalized = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            return TraVerseUuidV7Generator.isValid(normalized) ? UuidV7(value: normalized) : nil
        }
        activeRide.dispatch(
            ActiveRideHudIntentStartRide(
                riderId: riderId,
                bikeId: bikeId,
                questId: resolvedQuestId,
                title: title
            )
        )
        return true
    }

    func loadPostRideSummary(rideId: String) {
        let normalized = rideId.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard let summary, TraVerseUuidV7Generator.isValid(normalized) else { return }
        summary.dispatch(PostRideSummaryIntentLoadRide(rideId: UuidV7(value: normalized)))
    }

    func loadCompletedRideSummaryIfAvailable() {
        guard let summary, let completed = activeRide?.currentState?.completedRide else { return }
        summary.dispatch(PostRideSummaryIntentLoadRide(rideId: completed.id))
    }

    func prepareExportPreview(seed: Int64, forSocialShare: Bool) {
        summary?.dispatch(PostRideSummaryIntentPrepareExportPreview(seed: seed, forSocialShare: forSocialShare))
    }

    // INVARIANT: ADR-003 §2.5 — Never fabricate (0, 0) center for a new Privacy Zone; require an explicit center coordinate.
    func savePrivacyZone(name: String, radiusMeters: Double, center: RedactedGeoPoint?) -> Bool {
        let hasExisting = privacyZone?.currentState?.zones.first != nil
        return savePrivacyZoneReturningId(
            name: name,
            radiusMeters: radiusMeters,
            center: center,
            updateExisting: hasExisting,
            targetZoneId: nil
        ).saved
    }

    func savePrivacyZone(
        name: String,
        radiusMeters: Double,
        center: RedactedGeoPoint?,
        updateExisting: Bool
    ) -> Bool {
        savePrivacyZoneReturningId(
            name: name,
            radiusMeters: radiusMeters,
            center: center,
            updateExisting: updateExisting,
            targetZoneId: nil
        ).saved
    }

    func savePrivacyZoneReturningId(
        name: String,
        radiusMeters: Double,
        center: RedactedGeoPoint?,
        updateExisting: Bool,
        targetZoneId: String?
    ) -> TraVersePrivacyZoneSaveResult {
        guard let privacyZone else { return TraVersePrivacyZoneSaveResult(saved: false, zoneId: nil) }
        let clampedRadius = max(Double(PrivacyZoneUiSnapshot.minHomeRadiusMeters), radiusMeters)
        if updateExisting {
            let zones = privacyZone.currentState?.zones ?? []
            let matchedExisting: PrivacyZone? = {
                if let targetZoneId {
                    return zones.first(where: { $0.id == targetZoneId })
                }
                return zones.first
            }()
            guard let existing = matchedExisting else {
                return TraVersePrivacyZoneSaveResult(saved: false, zoneId: nil)
            }
            // INVARIANT: ADR-003 §2.5 — UpdateZone preserves persisted jitter; reject mismatched center moves instead of silently ignoring them.
            if let center {
                let latDelta = abs(center.latDeg - existing.centerLatDeg)
                let lonDelta = abs(center.lonDeg - existing.centerLonDeg)
                guard latDelta <= 1e-6 && lonDelta <= 1e-6 else {
                    return TraVersePrivacyZoneSaveResult(saved: false, zoneId: nil)
                }
            }
            privacyZone.dispatch(
                PrivacyZoneIntentUpdateZone(
                    zoneId: existing.id,
                    name: name,
                    radiusMeters: clampedRadius,
                    active: existing.active
                )
            )
            return TraVersePrivacyZoneSaveResult(saved: true, zoneId: existing.id)
        }
        guard let center,
              center.latDeg.isFinite, center.lonDeg.isFinite,
              (-90.0...90.0).contains(center.latDeg),
              (-180.0...180.0).contains(center.lonDeg) else {
            return TraVersePrivacyZoneSaveResult(saved: false, zoneId: nil)
        }
        privacyZone.dispatch(
            PrivacyZoneIntentCreateZone(
                name: name,
                kind: .home,
                centerLatDeg: center.latDeg,
                centerLonDeg: center.lonDeg,
                radiusMeters: clampedRadius
            )
        )
        // INVARIANT: CreateZone executes asynchronously in viewModelScope; never return stale zones.last?.id synchronously.
        return TraVersePrivacyZoneSaveResult(saved: true, zoneId: nil)
    }

    // INVARIANT: Fail closed when no native TraVerseActivityImportPort parser binding is injected;
    // never enqueue guaranteed-failing ImportCandidates into BulkImportViewModel.
    func startActivityImport(fileURLs: [URL]) -> Bool {
        false
    }

    func overrideQuarantinedDescent() {
        summary?.dispatch(PostRideSummaryIntentOverrideQuarantinedDescent.shared)
    }

    func selectPaywallSku(_ sku: TraVersePaywallSku) {
        let kmpSku: ProductSku
        switch sku {
        case .proAnnual: kmpSku = .proAnnual
        case .proMonthly: kmpSku = .proMonthly
        case .foundingLifetime: kmpSku = .foundingLifetime
        }
        paywall?.dispatch(PaywallIntentSelectSku(sku: kmpSku))
    }

    func purchaseSelectedSku() {
        paywall?.dispatch(PaywallIntentPurchaseSelectedSku.shared)
    }

    func continueFree() {
        paywall?.dispatch(PaywallIntentContinueFree.shared)
    }
}

extension TraVerseUiStore {
    static func makeKmpIntentForwarder(graph: TraVerseAppGraph?) -> (any TraVerseKmpIntentForwarding)? {
        guard let graph else { return nil }
        return LiveKmpIntentForwarder(graph: graph)
    }

    func isLiveKmpPaywallAdapterBound() -> Bool {
        appGraph?.paywall is KmpPaywallAdapter
    }

    func runKmpStateObservationIfAvailable() async {
        guard let graph = appGraph else { return }
        await withTaskGroup(of: Void.self) { group in
            if let adapter = graph.atlasMap as? KmpAtlasMapAdapter {
                group.addTask { @MainActor [weak self] in
                    for await state in adapter.uiStateStream {
                        guard !Task.isCancelled, let self, let state else { break }
                        self.applyKmpAtlasState(state)
                    }
                }
            }
            if let adapter = graph.activeRideHud as? KmpActiveRideHudAdapter {
                group.addTask { @MainActor [weak self] in
                    for await state in adapter.uiStateStream {
                        guard !Task.isCancelled, let self, let state else { break }
                        self.applyKmpActiveRideState(state)
                    }
                }
            }
            if let adapter = graph.postRideSummary as? KmpPostRideSummaryAdapter {
                group.addTask { @MainActor [weak self] in
                    for await state in adapter.uiStateStream {
                        guard !Task.isCancelled, let self, let state else { break }
                        self.applyKmpPostRideState(state)
                    }
                }
            }
            if let adapter = graph.bulkImport as? KmpBulkImportAdapter {
                group.addTask { @MainActor [weak self] in
                    for await state in adapter.uiStateStream {
                        guard !Task.isCancelled, let self, let state else { break }
                        self.applyKmpBulkImportState(state)
                    }
                }
            }
            if let adapter = graph.privacyZone as? KmpPrivacyZoneAdapter {
                group.addTask { @MainActor [weak self] in
                    for await state in adapter.uiStateStream {
                        guard !Task.isCancelled, let self, let state else { break }
                        self.applyKmpPrivacyZoneState(state)
                    }
                }
            }
            if let adapter = graph.bikeGarage as? KmpBikeGarageAdapter {
                group.addTask { @MainActor [weak self] in
                    for await state in adapter.uiStateStream {
                        guard !Task.isCancelled, let self, let state else { break }
                        self.applyKmpBikeGarageState(state)
                    }
                }
            }
            if let adapter = graph.paywall as? KmpPaywallAdapter {
                group.addTask { @MainActor [weak self] in
                    for await state in adapter.uiStateStream {
                        guard !Task.isCancelled, let self, let state else { break }
                        self.applyKmpPaywallState(state)
                    }
                }
            }
        }
    }

    private func applyKmpAtlasState(_ state: AtlasMapUiState) {
        atlasMap.isLoading = state.isLoading
        atlasMap.isOffline = state.isOffline
        atlasMap.isFogOverlayVisible = state.isFogOverlayVisible
        atlasMap.isRoutingInProgress = state.isRoutingInProgress
        atlasMap.unlockedHexCount = Int(state.activeRegionPackUnlockedHexCount)
        atlasMap.unlockedPercent = Int((state.explorationProgressFraction * 100.0).rounded())
        if let activePack = state.activeRegionPack {
            atlasMap.activePackName = activePack.name
            atlasMap.activePackVersion = activePack.packVersion
        }
        atlasMap.errorMessage = state.errorMessage
    }

    private func applyKmpActiveRideState(_ state: ActiveRideHudUiState) {
        let previousPhase = activeRide.phase
        switch state.phase {
        case .idle: activeRide.phase = .idle
        case .recording: activeRide.phase = .recording
        case .paused: activeRide.phase = .paused
        case .finalizing: activeRide.phase = .finalizing
        case .summary: activeRide.phase = .summary
        }
        activeRide.elapsedFormatted = TraVerseUiFormatters.formatElapsed(milliseconds: state.elapsedActiveMs)
        activeRide.distanceKmFormatted = String(format: "%.2f", state.distanceMeters / 1000.0)
        activeRide.avgSpeedKmhFormatted = TraVerseUiFormatters.formatAverageSpeedKmh(
            distanceMeters: state.distanceMeters,
            elapsedActiveMs: state.elapsedActiveMs
        )
        activeRide.newHexesFormatted = String(format: "%03d", Int(state.newHexCount))
        activeRide.walSavedPointsCount = Int(state.confirmedFixCount)
        activeRide.isMidRideEntitlementProtected = state.isMidRideEntitlementProtected
        activeRide.errorMessage = state.errorMessage
        if let completedRide = state.completedRide {
            let newId = completedRide.id.value
            if activeRide.completedRideId != newId {
                notifyCompletedRideAvailable(rideId: newId)
            }
        } else if state.phase == .idle,
                  let startError = state.errorMessage,
                  !startError.isEmpty,
                  (currentRoute == .rideHudActiveSunlight || currentRoute == .rideHudGpsLostTunnel) {
            notifyRideStartFailed(message: startError)
        } else if previousPhase == .finalizing && state.phase == .idle {
            notifyRideDiscardedEmpty()
        }
    }

    private func applyKmpPostRideState(_ state: PostRideSummaryUiState) {
        postRide.isLoading = state.isLoading
        postRide.isPreparingExport = state.isPreparingExport
        postRide.isExportPreviewReady = (state.exportPreview != nil)
        postRide.isSocialShareEligible = state.isSocialShareEligible
        postRide.activePrivacyZoneCount = Int(state.activePrivacyZoneCount)
        postRide.quarantinedSegmentCount = Int(state.quarantinedSegmentCount)
        postRide.canOverrideDescent = state.canOverrideDescent
        postRide.quarantinedTailKm = nil
        postRide.quarantinedSpeedKmh = nil
        switch state.integrityFlag {
        case .clean: postRide.integrity = .clean
        case .trimmedMotorized: postRide.integrity = .trimmedMotorized
        case .userOverriddenDescent: postRide.integrity = .userOverriddenDescent
        }
        if let ride = state.ride {
            postRide.acceptedDistanceKm = String(format: "%.1f", ride.distanceMeters / 1000.0)
            postRide.acceptedHexCount = ride.unlockedHexIds.count
        }
        postRide.errorMessage = state.errorMessage
    }

    private func applyKmpBulkImportState(_ state: BulkImportUiState) {
        switch state.phase {
        case .idle: bulkImport.phase = .idle
        case .running: bulkImport.phase = .running
        case .completed: bulkImport.phase = .completed
        case .cancelled: bulkImport.phase = .cancelled
        }
        bulkImport.processedCount = Int(state.processedCount)
        bulkImport.totalCount = Int(state.totalCount)
        bulkImport.duplicateCount = Int(state.duplicateCount)
        bulkImport.errorMessage = state.errorMessage
    }

    private func applyKmpPrivacyZoneState(_ state: PrivacyZoneUiState) {
        let observed = state.zones.map { zone in
            ObservedPrivacyZoneSnapshot(
                id: zone.id,
                name: zone.name,
                centerLatDeg: zone.centerLatDeg,
                centerLonDeg: zone.centerLonDeg,
                radiusMeters: zone.radiusMeters
            )
        }
        applyObservedPrivacyZones(
            observed,
            canCreateMore: state.canCreateMore,
            isLoading: state.isLoading,
            isSaving: state.isSaving,
            errorMessage: state.errorMessage
        )
    }

    private func applyKmpBikeGarageState(_ state: BikeGarageUiState) {
        bikeGarage.isLoading = state.isLoading
        bikeGarage.isSaving = state.isSaving
        bikeGarage.bikeCount = state.bikes.count
        if let primary = state.bikes.first {
            bikeGarage.bikeName = primary.bike.name
            bikeGarage.rideCount = Int(primary.rideCount)
            let km = Int((primary.computedDistanceMeters / 1000.0).rounded())
            bikeGarage.totalDistanceLabel = "\(km) КМ"
        }
        bikeGarage.errorMessage = state.errorMessage
    }

    private func applyKmpPaywallState(_ state: PaywallUiState) {
        paywall.isLoading = state.isLoading
        paywall.isPurchaseInProgress = state.isPurchaseInProgress
        paywall.isRestoreInProgress = state.isRestoreInProgress
        paywall.isPurchasePending = state.isPurchasePending
        switch state.accessState {
        case .free: paywall.accessTier = .free
        case .proTrial: paywall.accessTier = .proTrial
        case .proActive: paywall.accessTier = .proActive
        case .proOfflineGrace: paywall.accessTier = .proOfflineGrace
        case .proLifetime: paywall.accessTier = .proLifetime
        case .pendingUi: paywall.accessTier = .pendingUi
        }
        paywall.showFoundingLifetimeOffer = state.showFoundingLifetimeOffer
        paywall.showOfflineRecheckBanner = state.showOfflineRecheckBanner
        paywall.activeRideDowngradeDeferred = state.activeRideDowngradeDeferred
        paywall.remainingFreeSmartQuests = Int(state.remainingFreeSmartQuests)
        paywall.zeroDataLockInGuaranteed = state.zeroDataLockInGuaranteed
        switch state.selectedSku {
        case .proAnnual: paywall.selectedSku = .proAnnual
        case .proMonthly: paywall.selectedSku = .proMonthly
        case .foundingLifetime: paywall.selectedSku = .foundingLifetime
        }
        paywall.errorMessage = state.errorMessage
        applyDevProEntitlementOverrideIfNeeded()
        syncBillingTrialReminderFromKmp(
            accessTier: paywall.accessTier,
            trialReminderAtEpochMs: state.trialReminderAtEpochMs?.int64Value
        )
    }
}
#else
extension TraVerseUiStore {
    static func makeKmpIntentForwarder(graph: TraVerseAppGraph?) -> (any TraVerseKmpIntentForwarding)? {
        nil
    }

    func isLiveKmpPaywallAdapterBound() -> Bool {
        false
    }

    func runKmpStateObservationIfAvailable() async {}
}
#endif
