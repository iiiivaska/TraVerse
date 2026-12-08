import CryptoKit
import Foundation
import TraVerseAppCore

public struct AtlasBackupExportResult: Sendable, Equatable {
    public let archiveURL: URL
    public let sha256Hex: String
    public let byteCount: Int

    public init(archiveURL: URL, sha256Hex: String, byteCount: Int) {
        self.archiveURL = archiveURL
        self.sha256Hex = sha256Hex
        self.byteCount = byteCount
    }
}

public struct AtlasBackupRestoreResult: Sendable, Equatable {
    public let sha256Hex: String
    public let byteCount: Int
    public let restoredRideCount: Int
    public let sidecarVerified: Bool

    public init(sha256Hex: String, byteCount: Int, restoredRideCount: Int, sidecarVerified: Bool = true) {
        self.sha256Hex = sha256Hex
        self.byteCount = byteCount
        self.restoredRideCount = restoredRideCount
        self.sidecarVerified = sidecarVerified
    }
}

public enum TraVerseAtlasBackupError: Error, Equatable, Sendable {
    case healthKitPhiPathForbidden
    case sourceDatabaseMissing
    case archiveMissingOrEmpty
    case invalidZipSignature
    case checksumMismatch
    case backupServiceUnavailable
}

public protocol TraVerseAtlasBackupPort: Sendable {
    func exportAtlasZip(mainSqliteURL: URL, destinationDirectoryURL: URL) async throws -> AtlasBackupExportResult
    func restoreAtlasZip(archiveURL: URL, mainSqliteURL: URL) async throws -> AtlasBackupRestoreResult
}

// INVARIANT: ADR-003 §2.1 & Apple 5.1.3(i) — Validate ZIP magic bytes, optional SHA-256 sidecar,
// and hk.sqlite exclusion BEFORE delegating to AtlasBackupService; never overwrite main.sqlite with raw archive bytes.
public enum AtlasBackupPreconditionValidator {
    private static let zipLocalFileHeader: [UInt8] = [0x50, 0x4B, 0x03, 0x04]

    public static func assertNotHealthKitPath(_ url: URL) throws {
        let lowerPath = url.path.lowercased() + "/" + url.resolvingSymlinksInPath().standardizedFileURL.path.lowercased()
        if lowerPath.contains("hk.sqlite") || lowerPath.contains("healthkit_dir") || lowerPath.contains("traversehealthkit") {
            throw TraVerseAtlasBackupError.healthKitPhiPathForbidden
        }
    }

    public static func sha256Hex(of data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    public static func validateZipArchiveForRestore(at archiveURL: URL, mainSqliteURL: URL) throws -> (sha256Hex: String, byteCount: Int) {
        let archive = try verifiedArchive(at: archiveURL, mainSqliteURL: mainSqliteURL)
        return (archive.sha256Hex, archive.payload.count)
    }

    static let maxArchiveBytes = 256 * 1024 * 1024

    static func verifiedArchive(at archiveURL: URL, mainSqliteURL: URL) throws -> (sha256Hex: String, payload: Data, sidecarVerified: Bool) {
        try assertNotHealthKitPath(archiveURL)
        try assertNotHealthKitPath(mainSqliteURL)

        guard FileManager.default.fileExists(atPath: archiveURL.path) else {
            throw TraVerseAtlasBackupError.archiveMissingOrEmpty
        }
        let handle = try FileHandle(forReadingFrom: archiveURL)
        defer { try? handle.close() }
        guard try handle.seekToEnd() <= maxArchiveBytes else { throw CocoaError(.fileReadTooLarge) }
        try handle.seek(toOffset: 0)
        var payload = Data()
        while let chunk = try handle.read(upToCount: 1 << 20), !chunk.isEmpty {
            guard payload.count + chunk.count <= maxArchiveBytes else { throw CocoaError(.fileReadTooLarge) }
            payload.append(chunk)
        }
        guard payload.count >= zipLocalFileHeader.count else {
            throw TraVerseAtlasBackupError.archiveMissingOrEmpty
        }
        let prefix = Array(payload.prefix(zipLocalFileHeader.count))
        guard prefix == zipLocalFileHeader else {
            throw TraVerseAtlasBackupError.invalidZipSignature
        }

        let digest = sha256Hex(of: payload)
        let sidecarURL = archiveURL.appendingPathExtension("sha256")
        let hasSidecar = FileManager.default.fileExists(atPath: sidecarURL.path)
        if hasSidecar {
            guard try sidecarURL.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0 <= 128 else {
                throw TraVerseAtlasBackupError.checksumMismatch
            }
            let expectedRaw = try String(contentsOf: sidecarURL, encoding: .utf8)
            let expected = expectedRaw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            if expected != digest {
                throw TraVerseAtlasBackupError.checksumMismatch
            }
        }
        return (digest, payload, hasSidecar)
    }
}

public struct ActivityImportDispatchResult: Sendable, Equatable {
    public let archiveName: String
    public let queuedFileCount: Int

    public let completedHexCount: Int?

    public init(archiveName: String, queuedFileCount: Int, completedHexCount: Int? = nil) {
        self.archiveName = archiveName
        self.queuedFileCount = queuedFileCount
        self.completedHexCount = completedHexCount
    }
}

public protocol TraVerseActivityImportPort: Sendable {
    func startImport(fileURLs: [URL]) async throws -> ActivityImportDispatchResult
}

public struct HealthKitImportResult: Sendable, Equatable {
    public let importedRideCount: Int
    public let unlockedHexCount: Int

    public init(importedRideCount: Int, unlockedHexCount: Int) {
        self.importedRideCount = max(0, importedRideCount)
        self.unlockedHexCount = max(0, unlockedHexCount)
    }
}

public enum TraVerseHealthKitImportError: Error, Equatable, Sendable {
    case authorizationDenied
    case importServiceUnavailable
    case readFailed
}

// INVARIANT: Apple 5.1.3(i) — HealthKit read-only import persists strictly into isolated hk.sqlite.
public protocol TraVerseHealthKitImportPort: Sendable {
    func requestAuthorizationAndImportRides() async throws -> HealthKitImportResult
}

public struct RouteGpxExportResult: Sendable, Equatable {
    public let fileURL: URL
    public let byteCount: Int

    public init(fileURL: URL, byteCount: Int) {
        self.fileURL = fileURL
        self.byteCount = max(0, byteCount)
    }
}

public enum SharedGpxSource: Sendable {
    case plannedRoute
    case completedRide([NativeTrackPoint])
}

public protocol TraVerseRouteGpxExportPort: Sendable {
    func exportPlannedRouteGpx(routeTitle: String) async throws -> RouteGpxExportResult
    func exportSharedGpx(title: String, source: SharedGpxSource) async throws -> RouteGpxExportResult
}

public struct RegionPackDownloadResult: Sendable, Equatable {
    public let progressFraction: Double
    public let isComplete: Bool

    public init(progressFraction: Double, isComplete: Bool) {
        self.progressFraction = min(max(progressFraction, 0.0), 1.0)
        self.isComplete = isComplete
    }
}

public protocol TraVerseRegionPackDownloadPort: Sendable {
    func resumeDownload(packName: String) async throws -> RegionPackDownloadResult
}

public enum TraVerseUiFormatters {
    public static func formatElapsed(milliseconds: Int64) -> String {
        let totalSeconds = max(0, Int(milliseconds / 1000))
        let hours = totalSeconds / 3600
        let minutes = (totalSeconds % 3600) / 60
        let seconds = totalSeconds % 60
        if hours > 0 {
            return String(format: "%d:%02d:%02d", hours, minutes, seconds)
        }
        return String(format: "%02d:%02d", minutes, seconds)
    }

    public static func formatAverageSpeedKmh(distanceMeters: Double, elapsedActiveMs: Int64) -> String {
        guard distanceMeters.isFinite, distanceMeters > 0, elapsedActiveMs > 0 else {
            return "0.0"
        }
        let elapsedSeconds = Double(elapsedActiveMs) / 1000.0
        guard elapsedSeconds > 0 else { return "0.0" }
        let kmh = (distanceMeters / elapsedSeconds) * 3.6
        return String(format: "%.1f", max(0.0, kmh))
    }
}

public enum SecurityScopedFileAccess {
    public static func withSecurityScopedAccess<T>(
        to urls: [URL],
        startAccess: (URL) -> Bool = { $0.startAccessingSecurityScopedResource() },
        stopAccess: (URL) -> Void = { $0.stopAccessingSecurityScopedResource() },
        operation: ([URL]) async throws -> T
    ) async rethrows -> T {
        var accessedURLs: [URL] = []
        accessedURLs.reserveCapacity(urls.count)
        for url in urls where startAccess(url) {
            accessedURLs.append(url)
        }
        defer {
            for url in accessedURLs {
                stopAccess(url)
            }
        }
        return try await operation(urls)
    }

    public static func withSecurityScopedAccess<T>(
        to url: URL,
        startAccess: (URL) -> Bool = { $0.startAccessingSecurityScopedResource() },
        stopAccess: (URL) -> Void = { $0.stopAccessingSecurityScopedResource() },
        operation: (URL) async throws -> T
    ) async rethrows -> T {
        let accessed = startAccess(url)
        defer {
            if accessed {
                stopAccess(url)
            }
        }
        return try await operation(url)
    }
}

// INVARIANT: ADR-003 §2.2 — Match packages/domain-core UuidV7.isValid (lowercase RFC 9562 v7, variant [89ab]).
public enum TraVerseUuidV7Generator {
    private static let maxTimestampMs: UInt64 = (1 << 48) - 1
    private static let hexDigits: [UInt8] = Array("0123456789abcdef".utf8)

    public static func generate(timestampMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000.0)) -> String {
        let clampedMs = UInt64(min(max(timestampMs, 0), Int64(maxTimestampMs)))
        var bytes = [UInt8](repeating: 0, count: 16)
        bytes[0] = UInt8((clampedMs >> 40) & 0xFF)
        bytes[1] = UInt8((clampedMs >> 32) & 0xFF)
        bytes[2] = UInt8((clampedMs >> 24) & 0xFF)
        bytes[3] = UInt8((clampedMs >> 16) & 0xFF)
        bytes[4] = UInt8((clampedMs >> 8) & 0xFF)
        bytes[5] = UInt8(clampedMs & 0xFF)

        var generator = SystemRandomNumberGenerator()
        let randA = UInt16.random(in: 0...0x0FFF, using: &generator)
        bytes[6] = 0x70 | UInt8((randA >> 8) & 0x0F)
        bytes[7] = UInt8(randA & 0xFF)

        for idx in 8..<16 {
            bytes[idx] = UInt8.random(in: 0...UInt8.max, using: &generator)
        }
        bytes[8] = (bytes[8] & 0x3F) | 0x80

        var out = [UInt8]()
        out.reserveCapacity(36)
        for idx in 0..<16 {
            if idx == 4 || idx == 6 || idx == 8 || idx == 10 {
                out.append(UInt8(ascii: "-"))
            }
            let b = bytes[idx]
            out.append(hexDigits[Int(b >> 4)])
            out.append(hexDigits[Int(b & 0x0F)])
        }
        return String(decoding: out, as: UTF8.self)
    }

    public static func isValid(_ raw: String) -> Bool {
        let utf8 = Array(raw.utf8)
        guard utf8.count == 36 else { return false }
        let dash = UInt8(ascii: "-")
        guard utf8[8] == dash, utf8[13] == dash, utf8[18] == dash, utf8[23] == dash else {
            return false
        }
        for i in 0..<36 where i != 8 && i != 13 && i != 18 && i != 23 {
            let c = utf8[i]
            let isLowerHex = (c >= UInt8(ascii: "0") && c <= UInt8(ascii: "9"))
                || (c >= UInt8(ascii: "a") && c <= UInt8(ascii: "f"))
            if !isLowerHex {
                return false
            }
        }
        guard utf8[14] == UInt8(ascii: "7") else { return false }
        let variant = utf8[19]
        return variant == UInt8(ascii: "8")
            || variant == UInt8(ascii: "9")
            || variant == UInt8(ascii: "a")
            || variant == UInt8(ascii: "b")
    }
}
