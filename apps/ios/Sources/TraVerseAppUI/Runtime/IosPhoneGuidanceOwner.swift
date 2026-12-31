import Foundation
import TraVerseAppCore

struct IosVerifiedGuidanceRoute: Sendable {
    let routeId: String
    let path: NativeRouteResult
    let waypoints: [RedactedGeoPoint]
    let revision: Int64
    let archive: String
    let epoch: String
    let actorGeneration: Int64
    let profile: String
    let road: String
    let flat: Bool
    let check: @Sendable (_ waitForActor: Bool) -> IndexedRouteState
    let solve: @Sendable ([RedactedGeoPoint], Bool) -> NativeRouteResult?

    func stillCurrent() -> Bool { check(false) == .current }

    func reroute(_ pins: [RedactedGeoPoint], _ flat: Bool) -> NativeRouteResult? {
        guard !Thread.isMainThread, verifiedForSolve(), let result = solve(pins, flat),
              verifiedForSolve() else { return nil }
        return result
    }

    private func verifiedForSolve() -> Bool {
        !Task.isCancelled && check(true) == .current && !Task.isCancelled
    }
}

struct IosPhoneGuidanceHudState {
    let route: [RedactedGeoPoint]
    let direction: String?
    let distance: String?
    let instruction: String?
    let roundaboutExit: Int
    let status: String

    static let cleared = Self(route: [], direction: nil, distance: nil, instruction: nil, roundaboutExit: 0, status: "STOPPED")
}

@MainActor
protocol IosPhoneGuidanceDriving: AnyObject {
    func start(rideId: String, verified: IosVerifiedGuidanceRoute) -> Bool
    func pause(rideId: String)
    func resume(rideId: String)
    func revoke(rideId: String)
    func stop(rideId: String)
    func fix(rideId: String, point: RedactedGeoPoint, sampleMs: Int64, accuracy: Double, speed: Double)
    func refresh()
    func silence()
}

@MainActor
final class IosPhoneGuidanceOwner {
    private let driver: any IosPhoneGuidanceDriving
    private let clearHud: () -> Void
    var suspendCommand: () -> Void = {}
    private var proof: IosVerifiedGuidanceRoute?
    private var recording = false
    private(set) var rideId: String?
    private(set) var pendingCheck: Task<Void, Never>?
    private var resumePending = false
    private var commandSuspended = false
    var canPublishSystemGuidance: Bool { recording && proof?.stillCurrent() == true }

    init(driver: any IosPhoneGuidanceDriving, clearHud: @escaping () -> Void) {
        self.driver = driver
        self.clearHud = clearHud
    }

    func start(rideId: String, verified: IosVerifiedGuidanceRoute) -> Bool {
        guard self.rideId == nil, !rideId.isEmpty, verified.stillCurrent() else { return false }
        self.rideId = rideId
        proof = verified
        recording = true
        if driver.start(rideId: rideId, verified: verified) { return true }
        stop()
        return false
    }

    func update(recording: Bool) {
        guard let rideId, recording != self.recording else { return }
        self.recording = recording
        if recording {
            resumePending = true
            _ = validate()
        } else {
            cancelCheck()
            driver.pause(rideId: rideId)
            clearHud()
        }
    }

    func fix(rideId: String, point: RedactedGeoPoint, sampleMs: Int64, accuracy: Double, speed: Double) {
        guard self.rideId == rideId, recording, validate() else { return }
        driver.fix(rideId: rideId, point: point, sampleMs: sampleMs, accuracy: accuracy, speed: speed)
    }

    func refresh() {
        guard recording, validate() else { return }
        driver.refresh()
    }

    func silence() { driver.silence() }

    func revoke() {
        guard let rideId, proof != nil else { return }
        cancelCheck()
        proof = nil
        driver.revoke(rideId: rideId)
        clearHud()
    }

    func stop() {
        guard let rideId else { return }
        cancelCheck()
        self.rideId = nil
        proof = nil
        recording = false
        driver.stop(rideId: rideId)
        clearHud()
    }

    private func cancelCheck() {
        pendingCheck?.cancel()
        pendingCheck = nil
        resumePending = false
        commandSuspended = false
    }

    private func validate() -> Bool {
        guard let proof, let rideId else { return false }
        switch proof.check(false) {
        case .current:
            commandSuspended = false
            if resumePending {
                resumePending = false
                driver.resume(rideId: rideId)
            }
            return true
        case .changed:
            revoke()
        case .busy:
            // A fresh fix can restore a turn before the first worker's reply reaches Main.
            if !commandSuspended {
                commandSuspended = true
                driver.silence()
                suspendCommand()
            }
            guard pendingCheck == nil else { return false }
            pendingCheck = Task { [weak self] in
                guard !Task.isCancelled else { return }
                let state: IndexedRouteState = await withCheckedContinuation { continuation in
                    DispatchQueue.global(qos: .userInitiated).async {
                        continuation.resume(returning: proof.check(true))
                    }
                }
                guard !Task.isCancelled, let self, self.recording, self.rideId == rideId,
                      self.proof?.routeId == proof.routeId else { return }
                self.pendingCheck = nil
                guard state != .changed else { self.revoke(); return }
                if self.validate() { self.driver.refresh() }
            }
        }
        return false
    }

    nonisolated static func sampleTime(timestampMs: Int64, receivedWallMs: Int64, receivedUptimeMs: Int64) -> Int64? {
        guard timestampMs > 0, timestampMs <= receivedWallMs else { return nil }
        let age = receivedWallMs - timestampMs
        guard age <= 10_000, age <= receivedUptimeMs else { return nil }
        return receivedUptimeMs - age
    }
}
