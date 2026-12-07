import Foundation

public enum LocationAuthorizationStatus: Equatable, Sendable {
    case notDetermined
    case authorizedWhenInUse
    case authorizedAlways
    case denied
    case restricted
}

public protocol LocationSessionPort: Sendable {
    var authorizationStatus: LocationAuthorizationStatus { get }
    func startBackgroundSession(rideId: String) throws
    func stopBackgroundSession()
}

public protocol HealthKitPort: Sendable {
    func purgeAllHealthKitData()
}

public protocol RevenueCatEntitlementPort: Sendable {
    // INVARIANT: ADR-004 14d offline grace — offline/unconfigured checks must fail open by returning nil snapshot.
    func fetchRemoteCustomerIdIfOnline() async -> String?
}

public protocol RedactorPort: Sendable {
    func redactMessage(_ raw: String) -> String
}
