import Foundation
import SQLite3

final class AtlasSQLite {
    let db: OpaquePointer

    init(_ url: URL, readOnly: Bool = false) throws {
        var handle: OpaquePointer?
        let flags = readOnly ? SQLITE_OPEN_READONLY : SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE
        guard let parent = realpath(url.deletingLastPathComponent().path, nil) else { throw CocoaError(.fileReadNoSuchFile) }
        defer { free(parent) }
        let path = String(cString: parent) + "/" + url.lastPathComponent
        guard sqlite3_open_v2(path, &handle, flags | SQLITE_OPEN_NOFOLLOW, nil) == SQLITE_OK, let open = handle else {
            sqlite3_close(handle)
            throw CocoaError(.fileReadNoPermission)
        }
        db = open
        sqlite3_busy_timeout(db, 2500)
        try execute("PRAGMA trusted_schema = OFF")
    }

    deinit { sqlite3_close(db) }

    func execute(_ sql: String) throws {
        guard sqlite3_exec(db, sql, nil, nil, nil) == SQLITE_OK else { throw CocoaError(.fileWriteUnknown) }
    }

    func integer(_ query: String) throws -> Int {
        var statement: OpaquePointer?
        defer { sqlite3_finalize(statement) }
        guard sqlite3_prepare_v2(db, query, -1, &statement, nil) == SQLITE_OK,
              sqlite3_step(statement) == SQLITE_ROW else { throw CocoaError(.fileReadCorruptFile) }
        return Int(sqlite3_column_int64(statement, 0))
    }

    func copyContents(to destination: AtlasSQLite) throws {
        guard let backup = sqlite3_backup_init(destination.db, "main", db, "main") else { throw CocoaError(.fileWriteUnknown) }
        let status = sqlite3_backup_step(backup, -1)
        let finished = sqlite3_backup_finish(backup)
        guard status == SQLITE_DONE, finished == SQLITE_OK else { throw CocoaError(.fileWriteUnknown) }
    }

    func verifiedMainRideCount() throws -> Int {
        guard try integer("SELECT count(*) FROM sqlite_schema WHERE lower(name) GLOB 'hk_*'") == 0,
              try integer("SELECT count(*) FROM rides WHERE source_provider = 'APPLE_HEALTHKIT'") == 0 else {
            throw TraVerseAtlasBackupError.healthKitPhiPathForbidden
        }
        let required = "'rides','ride_hex_witness','ride_res7_index','bikes','privacy_zones','region_packs','entitlement_state','quota_state'"
        guard try integer("SELECT count(*) FROM sqlite_schema WHERE type='table' AND name IN (\(required))") == 8,
              try integer("SELECT count(*) FROM sqlite_schema WHERE type IN ('view','trigger')") == 0 else {
            throw CocoaError(.fileReadCorruptFile)
        }
        guard try integer("SELECT count(*) FROM pragma_quick_check WHERE quick_check != 'ok'") == 0 else {
            throw CocoaError(.fileReadCorruptFile)
        }
        return try integer("SELECT count(*) FROM rides")
    }
}
