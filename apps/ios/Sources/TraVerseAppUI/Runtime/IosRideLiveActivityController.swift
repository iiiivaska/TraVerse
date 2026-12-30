import Foundation
import TraVerseLiveActivityContract
#if canImport(ActivityKit) && os(iOS)
import ActivityKit
#endif

public enum RideLiveActivityDismissalMode: Equatable, Sendable {
    case immediate
    case after(TimeInterval)
}

public protocol RideLiveActivityClientPort: Sendable {
    var areActivitiesEnabled: Bool { get }
    func activeActivityIds() -> [String]
    func startActivity(
        initialState: RideLiveActivityState,
        staleDate: Date
    ) throws -> String
    func updateActivity(
        id: String,
        state: RideLiveActivityState,
        staleDate: Date
    ) async
    func endActivity(
        id: String,
        finalState: RideLiveActivityState?,
        dismissal: RideLiveActivityDismissalMode
    ) async
}

public struct NoOpRideLiveActivityClient: RideLiveActivityClientPort {
    public init() {}

    public var areActivitiesEnabled: Bool { false }

    public func activeActivityIds() -> [String] { [] }

    public func startActivity(
        initialState: RideLiveActivityState,
        staleDate: Date
    ) throws -> String {
        ""
    }

    public func updateActivity(
        id: String,
        state: RideLiveActivityState,
        staleDate: Date
    ) async {}

    public func endActivity(
        id: String,
        finalState: RideLiveActivityState?,
        dismissal: RideLiveActivityDismissalMode
    ) async {}
}

public struct SystemRideLiveActivityClient: RideLiveActivityClientPort {
    public init() {}

    #if canImport(ActivityKit) && os(iOS)
    public var areActivitiesEnabled: Bool {
        ActivityAuthorizationInfo().areActivitiesEnabled
    }

    public func activeActivityIds() -> [String] {
        Activity<RideLiveActivityAttributes>.activities.map(\.id)
    }

    public func startActivity(
        initialState: RideLiveActivityState,
        staleDate: Date
    ) throws -> String {
        let attributes = RideLiveActivityAttributes()
        let content = ActivityContent(state: initialState, staleDate: staleDate)
        // INVARIANT: pushType: nil uses local XPC only — zero aps-environment / App Groups entitlements for local USB DevPro signing.
        let activity = try Activity<RideLiveActivityAttributes>.request(
            attributes: attributes,
            content: content,
            pushType: nil
        )
        return activity.id
    }

    public func updateActivity(
        id: String,
        state: RideLiveActivityState,
        staleDate: Date
    ) async {
        guard let activity = Activity<RideLiveActivityAttributes>.activities.first(where: { $0.id == id }) else {
            return
        }
        let content = ActivityContent(state: state, staleDate: staleDate)
        await activity.update(content)
    }

    public func endActivity(
        id: String,
        finalState: RideLiveActivityState?,
        dismissal: RideLiveActivityDismissalMode
    ) async {
        guard let activity = Activity<RideLiveActivityAttributes>.activities.first(where: { $0.id == id }) else {
            return
        }
        let resolvedState = (finalState ?? activity.content.state).withoutGuidance()
        let content = ActivityContent(state: resolvedState, staleDate: nil)
        let policy: ActivityUIDismissalPolicy
        switch dismissal {
        case .immediate:
            policy = .immediate
        case .after(let seconds):
            policy = .after(Date().addingTimeInterval(max(0.0, seconds)))
        }
        await activity.end(content, dismissalPolicy: policy)
    }
    #else
    public var areActivitiesEnabled: Bool { false }

    public func activeActivityIds() -> [String] { [] }

    public func startActivity(
        initialState: RideLiveActivityState,
        staleDate: Date
    ) throws -> String {
        ""
    }

    public func updateActivity(
        id: String,
        state: RideLiveActivityState,
        staleDate: Date
    ) async {}

    public func endActivity(
        id: String,
        finalState: RideLiveActivityState?,
        dismissal: RideLiveActivityDismissalMode
    ) async {}
    #endif
}

struct VerifiedRideActivityGuidance: Equatable {
    let generation: Int64
    let policy: Int64
    let symbol: RideLiveActivityManeuverSymbol
    let meters: Double

    func hasSameAuthority(as other: Self?) -> Bool {
        generation == other?.generation && policy == other?.policy
    }
}

@MainActor
public final class IosRideLiveActivityController {
    nonisolated public static let defaultStaleIntervalSeconds: TimeInterval = 60.0
    nonisolated public static let defaultSummaryDismissalSeconds: TimeInterval = 4.0

    private let client: any RideLiveActivityClientPort
    private let clockEpochMs: @Sendable () -> Int64
    private let staleIntervalSeconds: TimeInterval
    private let summaryDismissalSeconds: TimeInterval

    public private(set) var activeActivityId: String?
    public private(set) var lastPushedState: RideLiveActivityState?
    private var lastPushedDistanceMeters: Double = 0.0
    private var lastPushEpochMs: Int64?
    private var lastOperationTask: Task<Void, Never>?
    private var sequence: UInt64 = 0
    private var session: UInt64?
    private var lastGuidance: VerifiedRideActivityGuidance?
    private var guidanceFence: UInt64 = 0
    var canDeliverGuidance: @MainActor () -> Bool = { true }
    private var startDenied = false

    public init(
        client: any RideLiveActivityClientPort = SystemRideLiveActivityClient(),
        clockEpochMs: @escaping @Sendable () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1_000.0) },
        staleIntervalSeconds: TimeInterval = defaultStaleIntervalSeconds,
        summaryDismissalSeconds: TimeInterval = defaultSummaryDismissalSeconds
    ) {
        self.client = client
        self.clockEpochMs = clockEpochMs
        self.staleIntervalSeconds = max(10.0, staleIntervalSeconds)
        self.summaryDismissalSeconds = max(0.0, summaryDismissalSeconds)
    }

    deinit {
        lastOperationTask?.cancel()
    }

    public func reconcileOnLaunch(isRideActive: Bool) {
        let existingIds = client.activeActivityIds()
        if !isRideActive {
            session = nil
            resetProjection()
            guard !existingIds.isEmpty else { return }
            let client = self.client
            enqueueOperation {
                for orphanId in existingIds {
                    await client.endActivity(id: orphanId, finalState: nil, dismissal: .immediate)
                }
            }
        } else if activeActivityId == nil, let firstId = existingIds.first {
            activeActivityId = firstId
        }
    }

    func begin() -> UInt64 {
        if session != nil { end() }
        sequence &+= 1
        session = sequence
        startDenied = false
        return sequence
    }

    func startOrUpdate(
        session: UInt64,
        phase: RideLiveActivityPhase,
        elapsedActiveMs: Int64,
        distanceMeters: Double,
        speedKmh: Double,
        newHexCount: Int,
        guidance: VerifiedRideActivityGuidance? = nil
    ) {
        guard self.session == session else { return }
        guard client.areActivitiesEnabled else {
            if let id = activeActivityId {
                resetProjection()
                let client = self.client
                enqueueOperation {
                    await client.endActivity(id: id, finalState: nil, dismissal: .immediate)
                }
            }
            return
        }
        let verified = phase == .recording ? guidance : nil
        let revoked = lastGuidance.map { !$0.hasSameAuthority(as: verified) } ?? false
        if revoked { guidanceFence &+= 1 }
        lastGuidance = verified

        let nowMs = max(0, clockEpochMs())
        let staleDate = Date(timeIntervalSince1970: Double(nowMs) / 1_000.0).addingTimeInterval(staleIntervalSeconds)
        let safeDistanceMeters = (distanceMeters.isFinite && distanceMeters >= 0.0) ? distanceMeters : 0.0
        let nextState = RideLiveActivityTelemetryFormatter.makeState(
            phase: phase, elapsedActiveMs: elapsedActiveMs, nowEpochMs: nowMs, distanceMeters: safeDistanceMeters,
            speedKmh: speedKmh, newHexCount: newHexCount,
            maneuverSymbol: verified?.symbol ?? .freeRide, distanceToNextManeuverMeters: verified?.meters
        )

        guard let id = activeActivityId else {
            guard !startDenied else { return }
            do {
                let startedId = try client.startActivity(initialState: nextState, staleDate: staleDate)
                guard !startedId.isEmpty else { return }
                activeActivityId = startedId
                lastPushedState = nextState
                lastPushedDistanceMeters = safeDistanceMeters
                lastPushEpochMs = nowMs
            } catch {
                startDenied = true
            }
            return
        }

        guard revoked || RideLiveActivityUpdatePolicy.shouldPushUpdate(
            previous: lastPushedState, next: nextState, previousDistanceMeters: lastPushedDistanceMeters,
            nextDistanceMeters: safeDistanceMeters, elapsedSinceLastPushMs: nowMs - (lastPushEpochMs ?? 0)
        ) else { return }

        lastPushedState = nextState
        lastPushedDistanceMeters = safeDistanceMeters
        lastPushEpochMs = nowMs
        if revoked && verified != nil {
            enqueueUpdate(id: id, session: session, state: nextState.withoutGuidance(), staleDate: staleDate)
        }
        enqueueUpdate(id: id, session: session, state: nextState, staleDate: staleDate)
    }

    private func enqueueUpdate(id: String, session: UInt64, state: RideLiveActivityState, staleDate: Date) {
        let fence = guidanceFence
        enqueueOperation { [weak self] in
            guard let self, self.session == session, self.activeActivityId == id,
                  state.maneuverSymbol == .freeRide || self.guidanceFence == fence else { return }
            let safe = state.maneuverSymbol == .freeRide || self.canDeliverGuidance()
            await self.client.updateActivity(id: id, state: safe ? state : state.withoutGuidance(), staleDate: staleDate)
        }
    }

    private func resetProjection() {
        activeActivityId = nil
        lastPushedState = nil
        lastPushEpochMs = nil
        lastPushedDistanceMeters = 0
        lastGuidance = nil
        guidanceFence &+= 1
    }

    public func end(
        finalState: RideLiveActivityState? = nil,
        showSummaryFlash: Bool = false
    ) {
        let targetIds: [String]
        if let activeActivityId {
            targetIds = [activeActivityId]
        } else {
            targetIds = client.activeActivityIds()
        }

        session = nil
        resetProjection()

        guard !targetIds.isEmpty else { return }
        let dismissal: RideLiveActivityDismissalMode = showSummaryFlash
            ? .after(summaryDismissalSeconds)
            : .immediate
        let client = self.client
        enqueueOperation {
            for id in targetIds {
                await client.endActivity(id: id, finalState: finalState?.withoutGuidance(), dismissal: dismissal)
            }
        }
    }

    public func flushPendingOperations() async {
        await lastOperationTask?.value
    }

    private func enqueueOperation(_ operation: @escaping @MainActor () async -> Void) {
        let previous = lastOperationTask
        lastOperationTask = Task {
            await previous?.value
            await operation()
        }
    }
}

@MainActor
public final class ColdStartDeepLinkBuffer {
    public private(set) var pendingDeepLinkURL: URL?

    public init() {}

    public func receive(_ url: URL, store: TraVerseUiStore?) {
        if let store {
            pendingDeepLinkURL = nil
            store.handleDeepLinkURL(url)
        } else {
            pendingDeepLinkURL = url
        }
    }

    @discardableResult
    public func flushIfNeeded(into store: TraVerseUiStore) -> Bool {
        guard let url = pendingDeepLinkURL else { return false }
        pendingDeepLinkURL = nil
        return store.handleDeepLinkURL(url)
    }
}
