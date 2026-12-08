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
}
