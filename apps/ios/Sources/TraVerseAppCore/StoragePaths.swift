import Foundation

public enum TraVerseStoragePathError: Error, Equatable, Sendable {
    case overlappingDatabasePaths
    case healthKitNotIsolatedInDedicatedDirectory
    case emptyPathComponent
}

public struct TraVerseStoragePaths: Equatable, Sendable {
    public let mainSqliteURL: URL
    public let healthKitDirectoryURL: URL
    public let healthKitSqliteURL: URL
    public let unlockedHexCacheURL: URL
    public let walDirectoryURL: URL
    public let diagnosticsDirectoryURL: URL

    public var regionPacksDirectoryURL: URL {
        walDirectoryURL.deletingLastPathComponent().appendingPathComponent("region_packs", isDirectory: true)
    }

    public var blackBoxFileURL: URL {
        diagnosticsDirectoryURL.appendingPathComponent("blackbox.bin", isDirectory: false)
    }

    public init(
        mainSqliteURL: URL,
        healthKitDirectoryURL: URL,
        healthKitSqliteURL: URL,
        unlockedHexCacheURL: URL,
        walDirectoryURL: URL,
        diagnosticsDirectoryURL: URL? = nil
    ) throws {
        let mainNorm = mainSqliteURL.standardizedFileURL
        let hkDirNorm = healthKitDirectoryURL.standardizedFileURL
        let hkNorm = healthKitSqliteURL.standardizedFileURL
        let cacheNorm = unlockedHexCacheURL.standardizedFileURL
        let walNorm = walDirectoryURL.standardizedFileURL
        let diagNorm = (diagnosticsDirectoryURL ?? walNorm.deletingLastPathComponent().appendingPathComponent("TraVerseDiagnostics", isDirectory: true)).standardizedFileURL

        if mainNorm.path.isEmpty || hkNorm.path.isEmpty || cacheNorm.path.isEmpty || walNorm.path.isEmpty || diagNorm.path.isEmpty {
            throw TraVerseStoragePathError.emptyPathComponent
        }
        // INVARIANT: Apple 5.1.3 & ADR-003 §2.1 — main.sqlite, healthkit_dir/hk.sqlite, and cache MUST stay physically isolated.
        if mainNorm == hkNorm || mainNorm == cacheNorm || hkNorm == cacheNorm {
            throw TraVerseStoragePathError.overlappingDatabasePaths
        }
        if hkNorm.deletingLastPathComponent() != hkDirNorm {
            throw TraVerseStoragePathError.healthKitNotIsolatedInDedicatedDirectory
        }
        if mainNorm.deletingLastPathComponent() == hkDirNorm || diagNorm == hkDirNorm {
            throw TraVerseStoragePathError.healthKitNotIsolatedInDedicatedDirectory
        }

        self.mainSqliteURL = mainNorm
        self.healthKitDirectoryURL = hkDirNorm
        self.healthKitSqliteURL = hkNorm
        self.unlockedHexCacheURL = cacheNorm
        self.walDirectoryURL = walNorm
        self.diagnosticsDirectoryURL = diagNorm
    }

    public static func defaultContainer(baseDirectory: URL) throws -> TraVerseStoragePaths {
        let storageDir = baseDirectory.appendingPathComponent("storage", isDirectory: true)
        let healthKitDir = try protectedDirectory(in: baseDirectory, name: "TraVerseHealthKit", legacy: "healthkit_dir", database: "hk.sqlite")
        let cacheDir = try protectedDirectory(in: baseDirectory, name: "TraVerseCaches", legacy: "cache", database: "unlocked_hexes.sqlite")
        let walDir = baseDirectory.appendingPathComponent("wal", isDirectory: true)
        var diagnosticsDir = baseDirectory.appendingPathComponent("TraVerseDiagnostics", isDirectory: true)

        // INVARIANT: ADR-006 §4.4 — exclude TraVerseDiagnostics directory from iCloud/iTunes backup and protect until first unlock.
        try? FileManager.default.createDirectory(at: diagnosticsDir, withIntermediateDirectories: true)
        var backupValues = URLResourceValues()
        backupValues.isExcludedFromBackup = true
        try? diagnosticsDir.setResourceValues(backupValues)
        try? FileManager.default.setAttributes(
            [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication],
            ofItemAtPath: diagnosticsDir.path
        )

        return try TraVerseStoragePaths(
            mainSqliteURL: storageDir.appendingPathComponent("main.sqlite", isDirectory: false),
            healthKitDirectoryURL: healthKitDir,
            healthKitSqliteURL: healthKitDir.appendingPathComponent("hk.sqlite", isDirectory: false),
            unlockedHexCacheURL: cacheDir.appendingPathComponent("unlocked_hexes.sqlite", isDirectory: false),
            walDirectoryURL: walDir,
            diagnosticsDirectoryURL: diagnosticsDir
        )
    }

    private static let migrationLock = NSLock()

    private static func protectedDirectory(in base: URL, name: String, legacy: String, database: String) throws -> URL {
        migrationLock.lock()
        defer { migrationLock.unlock() }
        let fm = FileManager.default
        let destination = base.appendingPathComponent(name, isDirectory: true)
        let old = base.appendingPathComponent(legacy, isDirectory: true)
        let sourceDB = old.appendingPathComponent(database)
        let targetDB = destination.appendingPathComponent(database)
        let hasLegacyDir = fm.fileExists(atPath: old.path)
        let hasLegacyDatabase = fm.fileExists(atPath: sourceDB.path)

        if hasLegacyDatabase {
            // INVARIANT: Apple 5.1.3 — exclude legacy HealthKit/cache directory from backups before any move or retention.
            try protect(old)
            if !fm.fileExists(atPath: destination.path) {
                try fm.moveItem(at: old, to: destination)
                try protect(destination)
                return destination
            }
        }
        try fm.createDirectory(at: destination, withIntermediateDirectories: true)
        try protect(destination)

        if hasLegacyDatabase, !fm.fileExists(atPath: targetDB.path) {
            // Publish the database last so an interrupted sidecar copy can be retried.
            for suffix in ["-wal", "-shm", "-journal"] {
                let source = old.appendingPathComponent(database + suffix)
                let target = destination.appendingPathComponent(database + suffix)
                if fm.fileExists(atPath: target.path) { try fm.removeItem(at: target) }
                if fm.fileExists(atPath: source.path) { try fm.copyItem(at: source, to: target) }
            }
            try fm.moveItem(at: sourceDB, to: targetDB)
            cleanupLegacyDirectoryIfSafe(old: old, database: database, migrated: true, fm: fm)
        } else if hasLegacyDir {
            try protect(old)
            let migrated = !hasLegacyDatabase && fm.fileExists(atPath: targetDB.path)
            cleanupLegacyDirectoryIfSafe(old: old, database: database, migrated: migrated, fm: fm)
        }
        return destination
    }

    private static func cleanupLegacyDirectoryIfSafe(old: URL, database: String, migrated: Bool, fm: FileManager) {
        guard migrated else { return }
        // INVARIANT: remove only orphaned SQLite sidecars after targetDB is durably published; never delete unknown user files.
        for suffix in ["-wal", "-shm", "-journal"] {
            let orphan = old.appendingPathComponent(database + suffix)
            if fm.fileExists(atPath: orphan.path) {
                try? fm.removeItem(at: orphan)
            }
        }
        if (try? fm.contentsOfDirectory(atPath: old.path).isEmpty) == true {
            try? fm.removeItem(at: old)
        }
    }

    private static func protect(_ directory: URL) throws {
        var url = directory
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try url.setResourceValues(values)
        try FileManager.default.setAttributes([.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication], ofItemAtPath: url.path)
    }
}
