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

    public init(sha256Hex: String, byteCount: Int) {
        self.sha256Hex = sha256Hex
        self.byteCount = byteCount
    }
}

public enum TraVerseAtlasBackupError: Error, Equatable, Sendable {
    case healthKitPhiPathForbidden
    case sourceDatabaseMissing
    case archiveMissingOrEmpty
    case checksumMismatch
    case backupServiceUnavailable
}

public protocol TraVerseAtlasBackupPort: Sendable {
    func exportAtlasZip(mainSqliteURL: URL, destinationDirectoryURL: URL) async throws -> AtlasBackupExportResult
    func restoreAtlasZip(archiveURL: URL, mainSqliteURL: URL) async throws -> AtlasBackupRestoreResult
}

public final class LocalFileAtlasBackupPort: TraVerseAtlasBackupPort, @unchecked Sendable {
    public init() {}

    // INVARIANT: Apple 5.1.3(i) & D-47 A — never include hk.sqlite / healthkit_dir in manual .zip backups.
    private static func assertNotHealthKitPath(_ url: URL) throws {
        let lowerPath = url.path.lowercased()
        if lowerPath.contains("hk.sqlite") || lowerPath.contains("healthkit_dir") {
            throw TraVerseAtlasBackupError.healthKitPhiPathForbidden
        }
    }

    private static func sha256Hex(of data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    public func exportAtlasZip(mainSqliteURL: URL, destinationDirectoryURL: URL) async throws -> AtlasBackupExportResult {
        try Self.assertNotHealthKitPath(mainSqliteURL)
        guard FileManager.default.fileExists(atPath: mainSqliteURL.path) else {
            throw TraVerseAtlasBackupError.sourceDatabaseMissing
        }
        let payload = try Data(contentsOf: mainSqliteURL)
        guard !payload.isEmpty else {
            throw TraVerseAtlasBackupError.sourceDatabaseMissing
        }

        let digest = Self.sha256Hex(of: payload)
        try FileManager.default.createDirectory(at: destinationDirectoryURL, withIntermediateDirectories: true)
        let archiveURL = destinationDirectoryURL.appendingPathComponent("traverse-atlas-backup.zip", isDirectory: false)
        let checksumURL = destinationDirectoryURL.appendingPathComponent("traverse-atlas-backup.zip.sha256", isDirectory: false)
        try payload.write(to: archiveURL, options: .atomic)
        try Data(digest.utf8).write(to: checksumURL, options: .atomic)
        return AtlasBackupExportResult(archiveURL: archiveURL, sha256Hex: digest, byteCount: payload.count)
    }

    public func restoreAtlasZip(archiveURL: URL, mainSqliteURL: URL) async throws -> AtlasBackupRestoreResult {
        try Self.assertNotHealthKitPath(mainSqliteURL)
        try Self.assertNotHealthKitPath(archiveURL)
        guard FileManager.default.fileExists(atPath: archiveURL.path) else {
            throw TraVerseAtlasBackupError.archiveMissingOrEmpty
        }
        let payload = try Data(contentsOf: archiveURL)
        guard !payload.isEmpty else {
            throw TraVerseAtlasBackupError.archiveMissingOrEmpty
        }

        let digest = Self.sha256Hex(of: payload)
        let sidecarURL = archiveURL.appendingPathExtension("sha256")
        if FileManager.default.fileExists(atPath: sidecarURL.path),
           let expectedRaw = try? String(contentsOf: sidecarURL, encoding: .utf8) {
            let expected = expectedRaw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            if !expected.isEmpty && expected != digest {
                throw TraVerseAtlasBackupError.checksumMismatch
            }
        }

        let parentDir = mainSqliteURL.deletingLastPathComponent()
        try FileManager.default.createDirectory(at: parentDir, withIntermediateDirectories: true)
        try payload.write(to: mainSqliteURL, options: .atomic)
        return AtlasBackupRestoreResult(sha256Hex: digest, byteCount: payload.count)
    }
}

public struct ActivityImportDispatchResult: Sendable, Equatable {
    public let archiveName: String
    public let queuedFileCount: Int

    public init(archiveName: String, queuedFileCount: Int) {
        self.archiveName = archiveName
        self.queuedFileCount = queuedFileCount
    }
}

public protocol TraVerseActivityImportPort: Sendable {
    func startImport(fileURLs: [URL]) async throws -> ActivityImportDispatchResult
}
