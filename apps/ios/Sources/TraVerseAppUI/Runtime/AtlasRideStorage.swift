import Foundation
import TraVerseAppCore

public protocol AtlasRideStorage: Sendable {
    func ingestHealthKitRide(json: String) async throws -> Int?
    func mergeMainSnapshot(at snapshot: URL, into mainDatabase: URL) async throws -> Int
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

    public func ingestHealthKitRide(json: String) throws -> Int? {
        let count = try open().importHealthKitRide(json: json)
        return count >= 0 ? Int(count) : nil
    }

    public func mergeMainSnapshot(at snapshot: URL, into mainDatabase: URL) throws -> Int {
        guard mainDatabase.standardizedFileURL == paths.mainSqliteURL else { throw CocoaError(.fileWriteNoPermission) }
        return Int(try open().restoreMainSnapshot(snapshotPath: snapshot.path))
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
