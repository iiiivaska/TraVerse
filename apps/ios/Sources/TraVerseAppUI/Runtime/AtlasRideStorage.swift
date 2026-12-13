import Foundation
import TraVerseAppCore

public protocol AtlasRideStorage: Sendable {
    func hasExternalWorkout(_ id: UUID) async throws -> Bool
    func ingestHealthKitRide(json: String) async throws -> Int?
    func exportAtlasEntries(from mainDatabase: URL) async throws -> [String: String]
    func restoreAtlasEntries(_ entries: [String: String], into mainDatabase: URL) async throws -> Int
}

#if canImport(TraVerseStorage)
import TraVerseStorage

public actor LiveAtlasRideStorage: AtlasRideStorage {
    private let paths: TraVerseStoragePaths
    private var storage: IosAtlasStorage?

    public init(paths: TraVerseStoragePaths) { self.paths = paths }

    public func unlockedCellIDs() throws -> [UInt64] {
        try open().unlockedCellIds().map(\.uint64Value)
    }

    public func hasExternalWorkout(_ id: UUID) throws -> Bool {
        try open().hasExternalWorkout(externalId: id.uuidString)
    }

    public func ingestHealthKitRide(json: String) throws -> Int? {
        let count = try open().importHealthKitRide(json: json)
        return count >= 0 ? Int(count) : nil
    }

    public func exportAtlasEntries(from mainDatabase: URL) throws -> [String: String] {
        guard mainDatabase.standardizedFileURL == paths.mainSqliteURL else { throw CocoaError(.fileReadNoPermission) }
        return try open().exportAtlasEntries(exportedAtMs: Int64(Date().timeIntervalSince1970 * 1000))
    }

    public func restoreAtlasEntries(_ entries: [String: String], into mainDatabase: URL) throws -> Int {
        guard mainDatabase.standardizedFileURL == paths.mainSqliteURL else { throw CocoaError(.fileWriteNoPermission) }
        return Int(try open().restoreAtlasEntries(entries: entries))
    }

    public func purgeHealthKitDatabase() throws {
        storage?.close()
        storage = nil
        let fm = FileManager.default
        let basePath = paths.healthKitSqliteURL.path
        for suffix in ["", "-wal", "-shm", "-journal"] {
            let candidate = basePath + suffix
            if fm.fileExists(atPath: candidate) {
                try fm.removeItem(atPath: candidate)
            }
        }
        _ = try open()
    }

    private func open() throws -> IosAtlasStorage {
        if let storage { return storage }
        let main = paths.mainSqliteURL
        let hk = paths.healthKitSqliteURL
        let cache = paths.unlockedHexCacheURL
        let directories = [main, hk, cache].map { $0.deletingLastPathComponent().resolvingSymlinksInPath().standardizedFileURL }
        guard Set(directories).count == 3 else { throw CocoaError(.fileWriteNoPermission) }
        for (index, var url) in directories.enumerated() {
            try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
            if index != 0 {
                var values = URLResourceValues()
                values.isExcludedFromBackup = true
                try url.setResourceValues(values)
            }
            try FileManager.default.setAttributes([.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication], ofItemAtPath: url.path)
        }
        let value = try IosAtlasStorage(mainPath: main.path, hkPath: hk.path, cachePath: cache.path)
        storage = value
        return value
    }

    deinit { storage?.close() }
}
#endif

public final class LiveHealthKitStoragePort: HealthKitPort, @unchecked Sendable {
    private let paths: TraVerseStoragePaths
    private let onPurge: (@Sendable () -> Void)?

    public init(paths: TraVerseStoragePaths, onPurge: (@Sendable () -> Void)? = nil) {
        self.paths = paths
        self.onPurge = onPurge
    }

    // INVARIANT: Apple 5.1.3(i) — remove isolated hk.sqlite and SQLite sidecars on user-requested purge.
    public func purgeAllHealthKitData() {
        if let onPurge {
            onPurge()
            return
        }
        let fm = FileManager.default
        let basePath = paths.healthKitSqliteURL.path
        for suffix in ["", "-wal", "-shm", "-journal"] {
            let candidate = basePath + suffix
            if fm.fileExists(atPath: candidate) {
                try? fm.removeItem(atPath: candidate)
            }
        }
    }
}
