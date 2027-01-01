import Foundation
import TraVerseAppCore

public enum RegionPackCatalogSelector {
    public static let preferredFullMoscowPackId = "ru-mow-moscow"
    public static let legacyMoscowCenterPackId = "ru-mow-moscow-center"

    public static func bboxArea(of bbox: RegionPackCatalogBBox) -> Double {
        let latSpan = max(0.0, bbox.maxLat - bbox.minLat)
        let lonSpan = max(0.0, bbox.maxLon - bbox.minLon)
        return latSpan * lonSpan
    }

    public static func contains(point: RedactedGeoPoint, bbox: RegionPackCatalogBBox) -> Bool {
        guard point.latDeg.isFinite, point.lonDeg.isFinite else { return false }
        return point.latDeg >= bbox.minLat && point.latDeg <= bbox.maxLat
            && point.lonDeg >= bbox.minLon && point.lonDeg <= bbox.maxLon
    }

    public static func selectPreferredPack(
        from packs: [RegionPackCatalogEntry],
        userLocation: RedactedGeoPoint? = nil
    ) -> RegionPackCatalogEntry? {
        guard !packs.isEmpty else { return nil }
        if let userLocation {
            let matching = packs.filter { contains(point: userLocation, bbox: $0.bbox) }
            if let bestMatching = matching.max(by: { lhs, rhs in
                let lhsArea = bboxArea(of: lhs.bbox)
                let rhsArea = bboxArea(of: rhs.bbox)
                if abs(lhsArea - rhsArea) > 1e-9 {
                    return lhsArea < rhsArea
                }
                return lhs.packId > rhs.packId
            }) {
                return bestMatching
            }
        }
        if let fullMoscow = packs.first(where: { $0.packId == preferredFullMoscowPackId }) {
            return fullMoscow
        }
        if let moscowCenter = packs.first(where: { $0.packId == legacyMoscowCenterPackId }) {
            return moscowCenter
        }
        return packs.max(by: { bboxArea(of: $0.bbox) < bboxArea(of: $1.bbox) })
    }

    public static func selectUpgradeCandidate(
        installedPackIds: Set<String>,
        catalogPacks: [RegionPackCatalogEntry],
        userLocation: RedactedGeoPoint? = nil
    ) -> RegionPackCatalogEntry? {
        guard !catalogPacks.isEmpty else { return nil }
        if let userLocation {
            let matching = catalogPacks.filter { contains(point: userLocation, bbox: $0.bbox) }
            if let bestMatching = matching.max(by: { bboxArea(of: $0.bbox) < bboxArea(of: $1.bbox) }),
               !installedPackIds.contains(bestMatching.packId) {
                return bestMatching
            }
        }
        if installedPackIds.contains(legacyMoscowCenterPackId),
           !installedPackIds.contains(preferredFullMoscowPackId),
           let fullMoscow = catalogPacks.first(where: { $0.packId == preferredFullMoscowPackId }) {
            return fullMoscow
        }
        return nil
    }

    public static func shouldAllowOfflineGpsAutoMount(
        manuallySelectedPackId: String?,
        installedPackIds: Set<String>
    ) -> Bool {
        guard let manualId = manuallySelectedPackId else { return true }
        return !installedPackIds.contains(manualId)
    }

    public static func resolveActiveInstalledPackDirectory(
        activePackDirectory: URL?,
        installedDirectories: [URL],
        fallbackFirst: URL?
    ) -> URL? {
        if let active = activePackDirectory {
            let activeId = active.lastPathComponent
            if let matched = installedDirectories.first(where: { $0.lastPathComponent == activeId }) {
                return matched
            }
        }
        return fallbackFirst
    }

    public static func resolveInitialInstalledPackDirectory(
        installedDirectories: [URL],
        manuallySelectedPackId: String?,
        fallbackFirst: URL?
    ) -> URL? {
        if let manualId = manuallySelectedPackId,
           RegionPackPathValidator.isValidPackID(manualId),
           let matched = installedDirectories.first(where: { $0.lastPathComponent == manualId }) {
            return matched
        }
        return fallbackFirst
    }

    public static func selectInstalledPackToMount(
        installedPackIds: Set<String>,
        activePackId: String?,
        catalogPacks: [RegionPackCatalogEntry],
        userLocation: RedactedGeoPoint?,
        manuallySelectedPackId: String? = nil
    ) -> RegionPackCatalogEntry? {
        guard shouldAllowOfflineGpsAutoMount(
            manuallySelectedPackId: manuallySelectedPackId,
            installedPackIds: installedPackIds
        ) else {
            return nil
        }
        guard let userLocation, !installedPackIds.isEmpty, !catalogPacks.isEmpty else {
            return nil
        }
        let matchingInstalled = catalogPacks.filter { entry in
            installedPackIds.contains(entry.packId) && contains(point: userLocation, bbox: entry.bbox)
        }
        guard let bestInstalled = matchingInstalled.max(by: { lhs, rhs in
            let lhsArea = bboxArea(of: lhs.bbox)
            let rhsArea = bboxArea(of: rhs.bbox)
            if abs(lhsArea - rhsArea) > 1e-9 {
                return lhsArea < rhsArea
            }
            return lhs.packId > rhs.packId
        }) else {
            return nil
        }
        guard bestInstalled.packId != activePackId else {
            return nil
        }
        return bestInstalled
    }
}

public struct RegionPackAutoUpgradePolicy: Sendable, Equatable {
    public static let defaultFailureCooldownSeconds: TimeInterval = 15 * 60
    public static let maxFailureCooldownSeconds: TimeInterval = 60 * 60

    public let baseFailureCooldownSeconds: TimeInterval
    public private(set) var isInFlight: Bool = false
    public private(set) var consecutiveFailures: Int = 0
    public private(set) var lastFailureTimestampSec: TimeInterval?
    public private(set) var lastAttemptedPackId: String?

    public init(baseFailureCooldownSeconds: TimeInterval = defaultFailureCooldownSeconds) {
        self.baseFailureCooldownSeconds = max(60.0, baseFailureCooldownSeconds)
    }

    public var currentBackoffSeconds: TimeInterval {
        guard consecutiveFailures > 0 else { return 0.0 }
        let multiplier = pow(2.0, Double(max(0, consecutiveFailures - 1)))
        return min(baseFailureCooldownSeconds * multiplier, Self.maxFailureCooldownSeconds)
    }

    public func canStartAutomaticUpgrade(
        packId: String,
        isRideActive: Bool,
        nowSec: TimeInterval
    ) -> Bool {
        // INVARIANT: Never trigger background pack auto-upgrade during an active or paused ride.
        guard !isRideActive else { return false }
        guard !isInFlight else { return false }
        if let lastFailure = lastFailureTimestampSec {
            guard (nowSec - lastFailure) >= currentBackoffSeconds else { return false }
        }
        return true
    }

    public mutating func beginAttempt(packId: String) {
        isInFlight = true
        lastAttemptedPackId = packId
    }

    public mutating func markSucceeded() {
        isInFlight = false
        consecutiveFailures = 0
        lastFailureTimestampSec = nil
    }

    public mutating func markFailed(at nowSec: TimeInterval) {
        isInFlight = false
        consecutiveFailures += 1
        lastFailureTimestampSec = nowSec
    }

    public mutating func resetForManualRetryOrNetworkRecovery() {
        isInFlight = false
        consecutiveFailures = 0
        lastFailureTimestampSec = nil
    }

    public static func resolvedAtlasDownloadProgress(
        reportedProgress: Double,
        hasInstalledPack: Bool
    ) -> Double {
        hasInstalledPack ? 1.0 : min(max(reportedProgress, 0.0), 1.0)
    }
}

public enum RegionPackCatalogError: Error, Equatable, Sendable {
    case unconfiguredBaseURL
    case insecureURLScheme
    case tooManyRedirects
    case invalidCatalog(String)
    case httpStatus(Int)
    case packNotFound(String)
    case responseTooLarge
}

internal final class RegionPackRedirectGuardDelegate: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    private let allowInsecureLoopbackForTesting: Bool
    private let maxRedirects: Int
    private let lock = NSLock()
    private var redirectCount = 0
    private var rejectedInsecure = false
    private var rejectedTooMany = false

    init(allowInsecureLoopbackForTesting: Bool, maxRedirects: Int = 3) {
        self.allowInsecureLoopbackForTesting = allowInsecureLoopbackForTesting
        self.maxRedirects = maxRedirects
    }

    var didRejectInsecureRedirect: Bool {
        lock.withLock { rejectedInsecure }
    }

    var didRejectTooManyRedirects: Bool {
        lock.withLock { rejectedTooMany }
    }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        guard let nextURL = request.url,
              RegionPackPathValidator.isAllowedRemoteURL(
                  nextURL,
                  allowInsecureLoopbackForTesting: allowInsecureLoopbackForTesting
              )
        else {
            lock.withLock { rejectedInsecure = true }
            completionHandler(nil)
            task.cancel()
            return
        }
        let exceeded = lock.withLock { () -> Bool in
            redirectCount += 1
            if redirectCount > maxRedirects {
                rejectedTooMany = true
                return true
            }
            return false
        }
        if exceeded {
            completionHandler(nil)
            task.cancel()
            return
        }
        completionHandler(request)
    }
}

public enum RegionPackPathValidator {
    private static let maxPackIdLength = 96
    private static let maxSegmentLength = 128

    public static func isSafeLookupKey(_ raw: String) -> Bool {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              !trimmed.hasPrefix("."),
              !trimmed.contains("/"),
              !trimmed.contains("\\"),
              !trimmed.contains(".."),
              !trimmed.contains("\0")
        else {
            return false
        }
        return true
    }

    public static func isValidPackID(_ raw: String) -> Bool {
        let utf8 = Array(raw.utf8)
        guard !utf8.isEmpty, utf8.count <= maxPackIdLength else { return false }
        guard isLowerAsciiAlnum(utf8[0]) else { return false }
        for byte in utf8 {
            if isLowerAsciiAlnum(byte) || byte == UInt8(ascii: "-") || byte == UInt8(ascii: "_") {
                continue
            }
            return false
        }
        return true
    }

    public static func isValidHex64(_ raw: String) -> Bool {
        let utf8 = Array(raw.utf8)
        guard utf8.count == 64 else { return false }
        return utf8.allSatisfy { byte in
            (byte >= UInt8(ascii: "0") && byte <= UInt8(ascii: "9"))
                || (byte >= UInt8(ascii: "a") && byte <= UInt8(ascii: "f"))
        }
    }

    public static func isValidRelativePath(_ raw: String, requiredBasename: String? = nil) -> Bool {
        guard !raw.isEmpty,
              !raw.hasPrefix("/"),
              !raw.hasSuffix("/"),
              !raw.contains("\\"),
              !raw.contains(".."),
              !raw.contains(":"),
              !raw.contains("?"),
              !raw.contains("#"),
              !raw.contains("\0")
        else {
            return false
        }
        if raw.unicodeScalars.contains(where: { CharacterSet.whitespacesAndNewlines.contains($0) }) {
            return false
        }
        let segments = raw.split(separator: "/", omittingEmptySubsequences: false)
        guard !segments.isEmpty else { return false }
        for seg in segments {
            let s = String(seg)
            guard !s.isEmpty, s.count <= maxSegmentLength, s != ".", s != ".." else { return false }
            let ok = s.utf8.allSatisfy { b in
                (b >= UInt8(ascii: "a") && b <= UInt8(ascii: "z"))
                    || (b >= UInt8(ascii: "A") && b <= UInt8(ascii: "Z"))
                    || (b >= UInt8(ascii: "0") && b <= UInt8(ascii: "9"))
                    || b == UInt8(ascii: ".")
                    || b == UInt8(ascii: "_")
                    || b == UInt8(ascii: "-")
            }
            if !ok { return false }
        }
        if let requiredBasename, String(segments.last ?? "") != requiredBasename {
            return false
        }
        return true
    }

    public static func isAllowedRemoteURL(_ url: URL, allowInsecureLoopbackForTesting: Bool) -> Bool {
        guard let scheme = url.scheme?.lowercased(), let host = url.host?.lowercased(), !host.isEmpty else {
            return false
        }
        if scheme == "https" {
            return true
        }
        // INVARIANT: Apple 2.1 — never compile plaintext loopback HTTP allowances into Release builds.
        #if DEBUG
        if allowInsecureLoopbackForTesting && scheme == "http" {
            return host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]"
        }
        #endif
        return false
    }

    private static func isLowerAsciiAlnum(_ byte: UInt8) -> Bool {
        (byte >= UInt8(ascii: "a") && byte <= UInt8(ascii: "z"))
            || (byte >= UInt8(ascii: "0") && byte <= UInt8(ascii: "9"))
    }
}

public struct RegionPackCatalogBBox: Codable, Equatable, Sendable {
    public let minLon: Double
    public let minLat: Double
    public let maxLon: Double
    public let maxLat: Double

    enum CodingKeys: String, CodingKey {
        case minLon = "min_lon"
        case minLat = "min_lat"
        case maxLon = "max_lon"
        case maxLat = "max_lat"
    }

    public init(minLon: Double, minLat: Double, maxLon: Double, maxLat: Double) {
        self.minLon = minLon
        self.minLat = minLat
        self.maxLon = maxLon
        self.maxLat = maxLat
    }

    public func validate() throws {
        guard minLon.isFinite, minLat.isFinite, maxLon.isFinite, maxLat.isFinite else {
            throw RegionPackCatalogError.invalidCatalog("Non-finite bbox coordinate")
        }
        guard minLon >= -180.0, maxLon <= 180.0, minLat >= -90.0, maxLat <= 90.0 else {
            throw RegionPackCatalogError.invalidCatalog("Out-of-range bbox coordinates")
        }
        guard minLon < maxLon, minLat < maxLat else {
            throw RegionPackCatalogError.invalidCatalog("Empty or inverted bbox")
        }
    }
}

public struct RegionPackCatalogEntry: Codable, Equatable, Sendable {
    public let packId: String
    public let displayName: String
    public let bbox: RegionPackCatalogBBox
    public let totalBytes: Int64
    public let hexCount: Int
    public let manifestPath: String
    public let manifestSha256: String
    public let releaseSequence: Int?
    public let rollbackFromSequence: Int?
    public let epoch: String

    enum CodingKeys: String, CodingKey {
        case packId = "pack_id"
        case displayName = "display_name"
        case bbox
        case totalBytes = "total_bytes"
        case hexCount = "hex_count"
        case manifestPath = "manifest_path"
        case manifestSha256 = "manifest_sha256"
        case releaseSequence = "release_seq"
        case rollbackFromSequence = "rollback_from_seq"
        case epoch
    }

    public init(
        packId: String,
        displayName: String,
        bbox: RegionPackCatalogBBox,
        totalBytes: Int64,
        hexCount: Int,
        manifestPath: String,
        manifestSha256: String,
        epoch: String
    ) {
        self.packId = packId
        self.displayName = displayName
        self.bbox = bbox
        self.totalBytes = totalBytes
        self.hexCount = hexCount
        self.manifestPath = manifestPath
        self.manifestSha256 = manifestSha256
        self.releaseSequence = nil
        self.rollbackFromSequence = nil
        self.epoch = epoch
    }

    public func validate() throws {
        guard RegionPackPathValidator.isValidPackID(packId) else {
            throw RegionPackCatalogError.invalidCatalog("Unsafe pack_id: \(packId)")
        }
        guard !displayName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw RegionPackCatalogError.invalidCatalog("Empty display_name for \(packId)")
        }
        try bbox.validate()
        guard totalBytes > 0 else {
            throw RegionPackCatalogError.invalidCatalog("total_bytes must be > 0 for \(packId)")
        }
        guard hexCount >= 0 else {
            throw RegionPackCatalogError.invalidCatalog("hex_count must be >= 0 for \(packId)")
        }
        guard RegionPackPathValidator.isValidRelativePath(manifestPath, requiredBasename: "manifest.json") else {
            throw RegionPackCatalogError.invalidCatalog("Unsafe manifest_path for \(packId)")
        }
        guard RegionPackPathValidator.isValidHex64(manifestSha256) else {
            throw RegionPackCatalogError.invalidCatalog("Invalid manifest_sha256 for \(packId)")
        }
        if let sequence = releaseSequence {
            guard (1...Int(Int32.max)).contains(sequence),
                  rollbackFromSequence.map({ $0 > 0 && $0 < sequence }) ?? true else {
                throw RegionPackCatalogError.invalidCatalog("Invalid release order")
            }
        } else if rollbackFromSequence != nil {
            throw RegionPackCatalogError.invalidCatalog("Rollback without release sequence")
        }
        guard !epoch.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw RegionPackCatalogError.invalidCatalog("Empty epoch for \(packId)")
        }
    }
}

public struct RegionPackCatalog: Codable, Equatable, Sendable {
    public static let supportedSchemaVersion = 1

    public let schemaVersion: Int
    public let generatedAt: String
    public let packs: [RegionPackCatalogEntry]

    enum CodingKeys: String, CodingKey {
        case schemaVersion = "schema_version"
        case generatedAt = "generated_at"
        case packs
    }

    public init(schemaVersion: Int, generatedAt: String, packs: [RegionPackCatalogEntry]) {
        self.schemaVersion = schemaVersion
        self.generatedAt = generatedAt
        self.packs = packs
    }

    public func validate() throws {
        guard schemaVersion == Self.supportedSchemaVersion else {
            throw RegionPackCatalogError.invalidCatalog("Unsupported schema_version: \(schemaVersion)")
        }
        guard !generatedAt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw RegionPackCatalogError.invalidCatalog("Empty generated_at")
        }
        var seen = Set<String>()
        for entry in packs {
            try entry.validate()
            guard seen.insert(entry.packId).inserted else {
                throw RegionPackCatalogError.invalidCatalog("Duplicate pack_id: \(entry.packId)")
            }
        }
    }

    public static func decodeAndValidate(from data: Data) throws -> RegionPackCatalog {
        let decoded: RegionPackCatalog
        do {
            // JSONDecoder also accepts integral decimal and exponent tokens as Int.
            let object = try JSONSerialization.jsonObject(with: data) as? [String: Any]
            guard let entries = object?["packs"] as? [[String: Any]] else {
                throw RegionPackCatalogError.invalidCatalog("Invalid entries")
            }
            for entry in entries {
                for key in ["release_seq", "rollback_from_seq"] where entry[key] != nil {
                    guard let number = entry[key] as? NSNumber,
                          ["i", "s", "q", "l"].contains(String(cString: number.objCType)),
                          (1...Int64(Int32.max)).contains(number.int64Value) else {
                        throw RegionPackCatalogError.invalidCatalog("Invalid release sequence")
                    }
                }
            }
            decoded = try JSONDecoder().decode(RegionPackCatalog.self, from: data)
        } catch {
            throw RegionPackCatalogError.invalidCatalog("Failed to decode catalog.json: \(error)")
        }
        try decoded.validate()
        return decoded
    }
}

public actor RegionPackCatalogClient {
    public static let cdnBaseURLEnvironmentKey = "TRAVERSE_REGION_PACK_CDN_URL"
    public static let maxCatalogBytes = 4 * 1024 * 1024

    private let baseURL: URL?
    private let cacheFileURL: URL
    private let releaseChannel: String
    private let session: URLSession
    private let allowInsecureLoopbackForTesting: Bool

    public init(
        baseURL: URL? = RegionPackCatalogClient.resolveConfiguredBaseURL(),
        cacheFileURL: URL,
        session: URLSession = .shared,
        releaseChannel: String = "default",
        allowInsecureLoopbackForTesting: Bool = false
    ) {
        self.baseURL = baseURL
        self.cacheFileURL = cacheFileURL
        self.releaseChannel = releaseChannel
        self.session = session
        self.allowInsecureLoopbackForTesting = allowInsecureLoopbackForTesting
    }

    public static func resolveConfiguredBaseURL(
        environment: [String: String] = ProcessInfo.processInfo.environment,
        infoDictionary: [String: Any]? = Bundle.main.infoDictionary,
        allowInsecureLoopbackForTesting: Bool = false
    ) -> URL? {
        let rawEnv = environment[cdnBaseURLEnvironmentKey]?.trimmingCharacters(in: .whitespacesAndNewlines)
        let rawInfo = (infoDictionary?[cdnBaseURLEnvironmentKey] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
        let candidate = (rawEnv?.isEmpty == false ? rawEnv : nil) ?? (rawInfo?.isEmpty == false ? rawInfo : nil)
        guard let candidate, let url = URL(string: candidate) else { return nil }
        guard RegionPackPathValidator.isAllowedRemoteURL(url, allowInsecureLoopbackForTesting: allowInsecureLoopbackForTesting) else {
            return nil
        }
        return url
    }

    func authoritativeRelease(for id: String) async throws -> PackRelease {
        guard let baseURL, baseURL.scheme?.lowercased() == "https",
              baseURL.user == nil, baseURL.password == nil, baseURL.query == nil, baseURL.fragment == nil,
              let entry = try await fetchCatalog(requireFresh: true).packs.first(where: { $0.packId == id }) else {
            throw RegionPackCatalogError.packNotFound(id)
        }
        return try PackRelease(source: normalizedDirectoryURL(baseURL).absoluteString,
                               channel: releaseChannel, entry: entry)
    }

    public func fetchCatalog() async throws -> RegionPackCatalog {
        try await fetchCatalog(requireFresh: false)
    }

    private func fetchCatalog(requireFresh: Bool) async throws -> RegionPackCatalog {
        guard let baseURL else {
            if !requireFresh, let cached = try loadCachedCatalog() { return cached }
            throw RegionPackCatalogError.unconfiguredBaseURL
        }
        guard RegionPackPathValidator.isAllowedRemoteURL(
            baseURL,
            allowInsecureLoopbackForTesting: allowInsecureLoopbackForTesting
        ) else {
            throw RegionPackCatalogError.insecureURLScheme
        }

        let catalogURL = normalizedDirectoryURL(baseURL).appendingPathComponent("catalog.json")
        var request = URLRequest(url: catalogURL)
        request.cachePolicy = .reloadIgnoringLocalCacheData
        if requireFresh { request.setValue("no-cache", forHTTPHeaderField: "Cache-Control") }
        let redirectGuard = RegionPackRedirectGuardDelegate(
            allowInsecureLoopbackForTesting: allowInsecureLoopbackForTesting
        )
        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request, delegate: redirectGuard)
        } catch is CancellationError {
            throw CancellationError()
        } catch let urlErr as URLError where urlErr.code == .cancelled {
            if redirectGuard.didRejectInsecureRedirect {
                throw RegionPackCatalogError.insecureURLScheme
            }
            if redirectGuard.didRejectTooManyRedirects {
                throw RegionPackCatalogError.tooManyRedirects
            }
            throw urlErr
        } catch {
            if redirectGuard.didRejectInsecureRedirect {
                throw RegionPackCatalogError.insecureURLScheme
            }
            if redirectGuard.didRejectTooManyRedirects {
                throw RegionPackCatalogError.tooManyRedirects
            }
            if !requireFresh, let cached = try loadCachedCatalog() { return cached }
            throw error
        }

        if redirectGuard.didRejectInsecureRedirect {
            throw RegionPackCatalogError.insecureURLScheme
        }
        if redirectGuard.didRejectTooManyRedirects {
            throw RegionPackCatalogError.tooManyRedirects
        }

        guard let http = response as? HTTPURLResponse else {
            if !requireFresh, let cached = try loadCachedCatalog() { return cached }
            throw URLError(.badServerResponse)
        }
        guard let responseURL = http.url,
              RegionPackPathValidator.isAllowedRemoteURL(
                  responseURL,
                  allowInsecureLoopbackForTesting: allowInsecureLoopbackForTesting
              ) else {
            throw RegionPackCatalogError.insecureURLScheme
        }
        if http.statusCode >= 500 {
            if !requireFresh, let cached = try loadCachedCatalog() { return cached }
            throw RegionPackCatalogError.httpStatus(http.statusCode)
        }
        if requireFresh, responseURL != catalogURL || (http.value(forHTTPHeaderField: "Age") ?? "0") != "0" {
            throw URLError(.badServerResponse)
        }
        guard http.statusCode == 200 else {
            throw RegionPackCatalogError.httpStatus(http.statusCode)
        }
        guard data.count <= Self.maxCatalogBytes else {
            throw RegionPackCatalogError.responseTooLarge
        }

        let catalog = try RegionPackCatalog.decodeAndValidate(from: data)
        if !requireFresh { try persistCachedCatalog(data) }
        return catalog
    }

    public func loadCachedCatalog() throws -> RegionPackCatalog? {
        guard FileManager.default.fileExists(atPath: cacheFileURL.path) else {
            return nil
        }
        let data = try Data(contentsOf: cacheFileURL)
        guard data.count <= Self.maxCatalogBytes else {
            throw RegionPackCatalogError.responseTooLarge
        }
        return try RegionPackCatalog.decodeAndValidate(from: data)
    }

    public func entry(for packKey: String) async throws -> RegionPackCatalogEntry {
        guard RegionPackPathValidator.isSafeLookupKey(packKey) else {
            throw RegionPackCatalogError.invalidCatalog("Unsafe pack lookup key: \(packKey)")
        }
        let catalog = try await fetchCatalog()
        guard let found = catalog.packs.first(where: { $0.packId == packKey || $0.displayName == packKey }) else {
            throw RegionPackCatalogError.packNotFound(packKey)
        }
        return found
    }

    public func manifestURL(for entry: RegionPackCatalogEntry) throws -> URL {
        try entry.validate()
        guard let baseURL else { throw RegionPackCatalogError.unconfiguredBaseURL }
        guard RegionPackPathValidator.isAllowedRemoteURL(
            baseURL,
            allowInsecureLoopbackForTesting: allowInsecureLoopbackForTesting
        ) else {
            throw RegionPackCatalogError.insecureURLScheme
        }
        var resolved = normalizedDirectoryURL(baseURL)
        for segment in entry.manifestPath.split(separator: "/") {
            resolved.appendPathComponent(String(segment))
        }
        return resolved
    }

    public func packSourceBaseURL(for entry: RegionPackCatalogEntry) throws -> URL {
        try manifestURL(for: entry).deletingLastPathComponent()
    }

    private func normalizedDirectoryURL(_ url: URL) -> URL {
        url.absoluteString.hasSuffix("/") ? url : url.appendingPathComponent("")
    }

    private func persistCachedCatalog(_ data: Data) throws {
        let fm = FileManager.default
        var parent = cacheFileURL.deletingLastPathComponent()
        try fm.createDirectory(at: parent, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? parent.setResourceValues(values)
        try data.write(to: cacheFileURL, options: .atomic)
        var fileURL = cacheFileURL
        try? fileURL.setResourceValues(values)
    }
}
