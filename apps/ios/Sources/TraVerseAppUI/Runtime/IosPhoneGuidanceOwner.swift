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
    let stillCurrent: @Sendable () -> Bool
    let reroute: @Sendable ([RedactedGeoPoint], Bool) -> NativeRouteResult?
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
    private var proof: IosVerifiedGuidanceRoute?
    private var recording = false
    private(set) var rideId: String?
    var canPublishSystemGuidance: Bool { recording && proof != nil }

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
            guard validate() else { return }
            driver.resume(rideId: rideId)
        } else {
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
        proof = nil
        driver.revoke(rideId: rideId)
        clearHud()
    }

    func stop() {
        guard let rideId else { return }
        self.rideId = nil
        proof = nil
        recording = false
        driver.stop(rideId: rideId)
        clearHud()
    }

    private func validate() -> Bool {
        guard let proof else { return false }
        guard proof.stillCurrent() else {
            revoke()
            return false
        }
        return true
    }

    nonisolated static func sampleTime(timestampMs: Int64, receivedWallMs: Int64, receivedUptimeMs: Int64) -> Int64? {
        guard timestampMs > 0, timestampMs <= receivedWallMs else { return nil }
        let age = receivedWallMs - timestampMs
        guard age <= 10_000, age <= receivedUptimeMs else { return nil }
        return receivedUptimeMs - age
    }
}
