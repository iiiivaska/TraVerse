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
        rideSessionTag: String,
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
        rideSessionTag: String,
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
        rideSessionTag: String,
        initialState: RideLiveActivityState,
        staleDate: Date
    ) throws -> String {
        let attributes = RideLiveActivityAttributes(rideSessionTag: rideSessionTag)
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
        let resolvedState = finalState ?? activity.content.state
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
        rideSessionTag: String,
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

@MainActor
public final class IosRideLiveActivityController {
    nonisolated public static let defaultStaleIntervalSeconds: TimeInterval = 60.0
    nonisolated public static let defaultSummaryDismissalSeconds: TimeInterval = 4.0
    private static let sharpTurnThresholdDeg: Double = 115.0

    private let client: any RideLiveActivityClientPort
    private let clockEpochMs: @Sendable () -> Int64
    private let staleIntervalSeconds: TimeInterval
    private let summaryDismissalSeconds: TimeInterval

    public private(set) var activeActivityId: String?
    public private(set) var lastPushedState: RideLiveActivityState?
    private var lastPushedDistanceMeters: Double = 0.0
    private var lastPushEpochMs: Int64?
    private var lastOperationTask: Task<Void, Never>?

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
            activeActivityId = nil
            lastPushedState = nil
            lastPushEpochMs = nil
            lastPushedDistanceMeters = 0.0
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

    public func startOrUpdate(
        phase: RideLiveActivityPhase,
        elapsedActiveMs: Int64,
        distanceMeters: Double,
        speedKmh: Double,
        newHexCount: Int,
        nextManeuver: RouteManeuver? = nil,
        distanceToNextManeuverMeters: Double? = nil,
        bikeProfileTag: String = "ВЕЛОСИПЕД"
    ) {
        let nowMs = max(0, clockEpochMs())
        let nowDate = Date(timeIntervalSince1970: Double(nowMs) / 1_000.0)
        let staleDate = nowDate.addingTimeInterval(staleIntervalSeconds)
        let safeDistanceMeters = (distanceMeters.isFinite && distanceMeters >= 0.0) ? distanceMeters : 0.0
        let maneuverSymbol = Self.mapManeuverSymbol(nextManeuver)

        let nextState = RideLiveActivityTelemetryFormatter.makeState(
            phase: phase,
            elapsedActiveMs: elapsedActiveMs,
            nowEpochMs: nowMs,
            distanceMeters: safeDistanceMeters,
            speedKmh: speedKmh,
            newHexCount: newHexCount,
            maneuverSymbol: maneuverSymbol,
            distanceToNextManeuverMeters: distanceToNextManeuverMeters
        )

        if activeActivityId == nil {
            guard client.areActivitiesEnabled else { return }
            let sanitizedTag = bikeProfileTag
                .trimmingCharacters(in: .whitespacesAndNewlines)
                .uppercased()
            let sessionTag = sanitizedTag.isEmpty ? "ОФЛАЙН" : "\(sanitizedTag) · ОФЛАЙН"
            do {
                let startedId = try client.startActivity(
                    rideSessionTag: sessionTag,
                    initialState: nextState,
                    staleDate: staleDate
                )
                guard !startedId.isEmpty else { return }
                activeActivityId = startedId
                lastPushedState = nextState
                lastPushedDistanceMeters = safeDistanceMeters
                lastPushEpochMs = nowMs
            } catch {
                return
            }
            return
        }

        guard let currentId = activeActivityId else { return }
        let elapsedSinceLastPushMs = nowMs - (lastPushEpochMs ?? 0)
        guard RideLiveActivityUpdatePolicy.shouldPushUpdate(
            previous: lastPushedState,
            next: nextState,
            previousDistanceMeters: lastPushedDistanceMeters,
            nextDistanceMeters: safeDistanceMeters,
            elapsedSinceLastPushMs: elapsedSinceLastPushMs
        ) else {
            return
        }

        lastPushedState = nextState
        lastPushedDistanceMeters = safeDistanceMeters
        lastPushEpochMs = nowMs

        let client = self.client
        enqueueOperation {
            await client.updateActivity(id: currentId, state: nextState, staleDate: staleDate)
        }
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

        activeActivityId = nil
        lastPushedState = nil
        lastPushEpochMs = nil
        lastPushedDistanceMeters = 0.0

        guard !targetIds.isEmpty else { return }
        let dismissal: RideLiveActivityDismissalMode = showSummaryFlash
            ? .after(summaryDismissalSeconds)
            : .immediate
        let client = self.client
        enqueueOperation {
            for id in targetIds {
                await client.endActivity(id: id, finalState: finalState, dismissal: dismissal)
            }
        }
    }

    public func flushPendingOperations() async {
        await lastOperationTask?.value
    }

    public static func mapManeuverSymbol(_ maneuver: RouteManeuver?) -> RideLiveActivityManeuverSymbol {
        guard let maneuver else { return .freeRide }
        let absAngle = maneuver.turnAngleDeg.isFinite ? abs(maneuver.turnAngleDeg) : 0.0
        switch maneuver.type {
        case .keepLeft:
            return .slightLeft
        case .keepRight:
            return .slightRight
        case .turnLeft:
            return absAngle >= sharpTurnThresholdDeg ? .sharpLeft : .turnLeft
        case .turnRight:
            return absAngle >= sharpTurnThresholdDeg ? .sharpRight : .turnRight
        case .uTurn:
            return .uTurn
        case .arriveGoal:
            return .arrive
        }
    }

    private func enqueueOperation(_ operation: @escaping @Sendable () async -> Void) {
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
