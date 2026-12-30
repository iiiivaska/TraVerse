#if os(iOS) && canImport(TraVerseStorage)
import Foundation
import TraVerseAppCore
import TraVerseLiveActivityContract
import TraVerseStorage

private final class IosGuidanceNativeGraph: NSObject, Domain_coreIosGuidanceIndexedGraph {
    let proof: IosVerifiedGuidanceRoute

    init(proof: IosVerifiedGuidanceRoute) {
        self.proof = proof
    }

    func isCurrent() -> Bool { proof.stillCurrent() }
    func canRetain() -> Bool { proof.check(false) != .changed }
    func awaitCurrent() -> Bool { proof.check(true) == .current }

    func reroute(waypoints: [Domain_coreIosGuidancePoint], flat: Bool) -> Domain_coreIosGuidancePath? {
        let pins = waypoints.map { RedactedGeoPoint(latDeg: $0.lat, lonDeg: $0.lon) }
        return proof.reroute(pins, flat).map { Self.path($0, id: TraVerseUuidV7Generator.generate()) }
    }

    static func point(_ value: RedactedGeoPoint) -> Domain_coreIosGuidancePoint {
        Domain_coreIosGuidancePoint(lat: value.latDeg, lon: value.lonDeg)
    }

    static func path(_ value: NativeRouteResult, id: String) -> Domain_coreIosGuidancePath {
        Domain_coreIosGuidancePath(
            id: id,
            points: value.points.map(point),
            turns: value.maneuvers.map {
                Domain_coreIosGuidanceTurn(
                    code: $0.type.rawValue, begin: Int32($0.beginShapeIndex), end: Int32($0.endShapeIndex),
                    exit: Int32($0.roundaboutExitCount), street: $0.streetName
                )
            },
            meters: value.distanceMeters
        )
    }
}

private final class IosGuidanceHudProjection: NSObject, Domain_coreIosGuidanceHudSink {
    private let display: @MainActor (IosPhoneGuidanceHudState) -> Void

    private let publicGuidance: @MainActor (Int64, Int64, VerifiedRideActivityGuidance?) -> Void

    @MainActor init(
        display: @escaping @MainActor (IosPhoneGuidanceHudState) -> Void,
        publicGuidance: @escaping @MainActor (Int64, Int64, VerifiedRideActivityGuidance?) -> Void
    ) {
        self.display = display
        self.publicGuidance = publicGuidance
    }

    func updatePublicGuidance(generation: Int64, policy: Int64, direction: String?, meters: Double) {
        let symbol: RideLiveActivityManeuverSymbol? = switch direction {
        case "TURN_LEFT": .turnLeft
        case "KEEP_LEFT": .slightLeft
        case "TURN_RIGHT": .turnRight
        case "KEEP_RIGHT": .slightRight
        case "U_TURN": .uTurn
        case "ARRIVE_GOAL": .arrive
        case "ROUNDABOUT": .roundabout
        default: nil
        }
        let guidance = symbol.map {
            VerifiedRideActivityGuidance(generation: generation, policy: policy, symbol: $0, meters: meters)
        }
        MainActor.assumeIsolated { publicGuidance(generation, policy, guidance) }
    }

    func updateHud(
        generation: Int64, status: String, route: [Domain_coreIosGuidancePoint],
        direction: String?, distance: String?, instruction: String?, exit: Int32
    ) {
        MainActor.assumeIsolated {
            display(IosPhoneGuidanceHudState(
                route: route.map { RedactedGeoPoint(latDeg: $0.lat, lonDeg: $0.lon) },
                direction: direction, distance: distance, instruction: instruction,
                roundaboutExit: Int(exit), status: status
            ))
        }
    }
}

@MainActor
final class KmpIosPhoneGuidanceDriver: IosPhoneGuidanceDriving {
    private let core: Domain_coreIosPhoneGuidanceRuntime

    init(
        voiceEnabled: @escaping () -> Bool,
        publicGuidance: @escaping @MainActor (Int64, Int64, VerifiedRideActivityGuidance?) -> Void = { _, _, _ in },
        display: @escaping @MainActor (IosPhoneGuidanceHudState) -> Void
    ) {
        let effects = IosPhoneGuidanceEffects.live(voiceEnabled: voiceEnabled, visual: { _ in })
        core = IosGuidanceAssembly.shared.make(
            effects: IosPhoneGuidanceKmpSink(effects: effects),
            hud: IosGuidanceHudProjection(display: display, publicGuidance: publicGuidance)
        )
    }

    func start(rideId: String, verified: IosVerifiedGuidanceRoute) -> Bool {
        core.start(
            rideId: rideId, path: IosGuidanceNativeGraph.path(verified.path, id: verified.routeId),
            waypoints: verified.waypoints.map(IosGuidanceNativeGraph.point), revision: verified.revision,
            archive: verified.archive, epoch: verified.epoch, actorGeneration: verified.actorGeneration,
            profile: verified.profile, road: verified.road, flat: verified.flat,
            source: IosGuidanceNativeGraph(proof: verified)
        )
    }

    func pause(rideId: String) { core.pause(rideId: rideId) }
    func resume(rideId: String) { core.resume(rideId: rideId) }
    func revoke(rideId: String) { core.revoke(rideId: rideId) }
    func stop(rideId: String) { core.stop(rideId: rideId) }
    func refresh() { core.refresh() }
    func silence() { core.silence() }

    func fix(rideId: String, point: RedactedGeoPoint, sampleMs: Int64, accuracy: Double, speed: Double) {
        core.fix(
            rideId: rideId, point: IosGuidanceNativeGraph.point(point), sampleMs: sampleMs,
            accuracy: accuracy, speed: speed
        )
    }

    deinit {
        core.close()
    }
}
#endif
