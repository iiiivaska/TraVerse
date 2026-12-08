import Foundation
import ZIPFoundation

public struct LiveAtlasBackupAdapter: TraVerseAtlasBackupPort {
    private struct Metadata: Codable {
        let version: Int
        let rideCount: Int
    }
    private static let maxDatabaseBytes = 64 * 1024 * 1024
    private let storage: any AtlasRideStorage

    public init(storage: any AtlasRideStorage) { self.storage = storage }

    public func exportAtlasZip(mainSqliteURL: URL, destinationDirectoryURL: URL) async throws -> AtlasBackupExportResult {
        try AtlasBackupPreconditionValidator.assertNotHealthKitPath(mainSqliteURL)
        try AtlasBackupPreconditionValidator.assertNotHealthKitPath(destinationDirectoryURL)
        let source = try AtlasSQLite(mainSqliteURL, readOnly: true)
        let staging = try makeStaging()
        defer { try? FileManager.default.removeItem(at: staging) }
        let snapshot = try AtlasSQLite(staging.appendingPathComponent("main.sqlite"))
        try source.copyContents(to: snapshot)
        try snapshot.execute("PRAGMA journal_mode=DELETE")
        guard try staging.appendingPathComponent("main.sqlite").resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0 <= Self.maxDatabaseBytes else { throw CocoaError(.fileReadTooLarge) }
        let manifest = Metadata(version: 1, rideCount: try snapshot.verifiedMainRideCount())
        try JSONEncoder().encode(manifest).write(to: staging.appendingPathComponent("manifest.json"))
        let archive = staging.appendingPathComponent("atlas.zip")
        let writer = try Archive(url: archive, accessMode: .create)
        for name in ["main.sqlite", "manifest.json"] {
            try writer.addEntry(with: name, relativeTo: staging)
        }
        let bytes = try Data(contentsOf: archive, options: .mappedIfSafe)
        let sha = AtlasBackupPreconditionValidator.sha256Hex(of: bytes)
        try FileManager.default.createDirectory(at: destinationDirectoryURL, withIntermediateDirectories: true)
        let url = destinationDirectoryURL.appendingPathComponent("atlas-" + UUID().uuidString + ".zip")
        let sidecar = url.appendingPathExtension("sha256")
        try Data(sha.utf8).write(to: sidecar, options: .atomic)
        do { try bytes.write(to: url, options: .atomic) }
        catch { try? FileManager.default.removeItem(at: sidecar); throw error }
        return AtlasBackupExportResult(archiveURL: url, sha256Hex: sha, byteCount: bytes.count)
    }

    public func restoreAtlasZip(archiveURL: URL, mainSqliteURL: URL) async throws -> AtlasBackupRestoreResult {
        try AtlasBackupPreconditionValidator.assertNotHealthKitPath(archiveURL)
        try AtlasBackupPreconditionValidator.assertNotHealthKitPath(mainSqliteURL)
        let staging = try makeStaging()
        defer { try? FileManager.default.removeItem(at: staging) }
        guard try archiveURL.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0 <= Self.maxDatabaseBytes + 65536 else { throw CocoaError(.fileReadTooLarge) }
        let local = staging.appendingPathComponent("atlas.zip")
        try FileManager.default.copyItem(at: archiveURL, to: local)
        let sha = try String(contentsOf: archiveURL.appendingPathExtension("sha256"), encoding: .utf8)
        try sha.write(to: local.appendingPathExtension("sha256"), atomically: true, encoding: .utf8)
        let verified = try AtlasBackupPreconditionValidator.validateZipArchiveForRestore(at: local, mainSqliteURL: mainSqliteURL)
        guard sha.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == verified.sha256Hex else {
            throw TraVerseAtlasBackupError.checksumMismatch
        }
        let archive = try Archive(url: local, accessMode: .read)
        guard Array(archive.prefix(3)).count == 2, let database = archive["main.sqlite"], let manifest = archive["manifest.json"],
              database.type == .file, manifest.type == .file, manifest.uncompressedSize <= 4096,
              database.uncompressedSize <= Self.maxDatabaseBytes else { throw CocoaError(.fileReadCorruptFile) }
        for entry in [database, manifest] {
            let url = staging.appendingPathComponent(entry.path)
            try Data().write(to: url)
            let file = try FileHandle(forWritingTo: url)
            defer { try? file.close() }
            var written = 0
            let crc = try archive.extract(entry) { chunk in
                written += chunk.count
                guard written <= entry.uncompressedSize else { throw CocoaError(.fileReadTooLarge) }
                try file.write(contentsOf: chunk)
            }
            guard written == entry.uncompressedSize else { throw CocoaError(.fileReadCorruptFile) }
            guard crc == entry.checksum else { throw CocoaError(.fileReadCorruptFile) }
        }
        let snapshotURL = staging.appendingPathComponent(database.path)
        let handle = try FileHandle(forReadingFrom: snapshotURL)
        defer { try? handle.close() }
        guard try handle.read(upToCount: 16) == Data("SQLite format 3\0".utf8) else { throw CocoaError(.fileReadCorruptFile) }
        let snapshot = try AtlasSQLite(snapshotURL, readOnly: true)
        let count = try snapshot.verifiedMainRideCount()
        let metadata = try JSONDecoder().decode(Metadata.self, from: Data(contentsOf: staging.appendingPathComponent(manifest.path)))
        guard metadata.version == 1, metadata.rideCount == count else { throw CocoaError(.fileReadCorruptFile) }
        let restored = try await storage.mergeMainSnapshot(at: snapshotURL, into: mainSqliteURL)
        return AtlasBackupRestoreResult(sha256Hex: verified.sha256Hex, byteCount: verified.byteCount, restoredRideCount: restored)
    }

    private func makeStaging() throws -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: false)
        return url
    }
}
