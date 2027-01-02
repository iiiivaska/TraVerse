import Darwin
import Foundation
import TraVerseAppCore

// Only participants in this private namespace may create, bind, or remove its names.
final class CheckedWalOwner: @unchecked Sendable {
    struct Claim: Sendable {
        let operation: UUID
        let rideID: String
        let riderID: String
    }

    private enum Phase: String, Codable {
        case reserved, bound, closing, submitted, retired, cleanupIntent, workingRemoved, complete, held
    }

    private struct Identity: Codable, Equatable {
        let device: Int32
        let inode: UInt64

        init(_ value: stat) {
            device = value.st_dev
            inode = value.st_ino
        }
    }

    private struct Record: Codable {
        let version: Int
        let operation: UUID
        let rideID: String
        let riderID: String
        let root: Identity
        let directory: Identity
        var original: Identity?
        var phase: Phase
    }

    private let root: URL
    private let rootFD: Int32
    private let rootIdentity: Identity
    private static let working = "recording.wal"
    private static let anchor = "original.wal"
    private static let metadata = "reservation.json"
    private static let walHeaderBytes: off_t = 8
    private static let invalid = CocoaError(.fileReadCorruptFile)

    init(legacyDirectory: URL) throws {
        let parent = legacyDirectory.deletingLastPathComponent().resolvingSymlinksInPath().standardizedFileURL
        var root = parent.appendingPathComponent("checked-wal-v1", isDirectory: true)
        if mkdir(root.path, 0o700) != 0 && errno != EEXIST { throw Self.ioError() }
        let fd = Darwin.open(root.path, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC)
        guard fd >= 0 else { throw Self.ioError() }
        do {
            let info = try Self.info(fd)
            guard info.st_uid == geteuid(), info.st_mode & 0o077 == 0 else { throw Self.invalid }
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try root.setResourceValues(values)
            #if os(iOS)
            try FileManager.default.setAttributes(
                [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication], ofItemAtPath: root.path
            )
            #endif
            let parentFD = Darwin.open(parent.path, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC)
            guard parentFD >= 0 else { throw Self.ioError() }
            defer { close(parentFD) }
            try Self.sync(parentFD)
            self.root = root
            rootFD = fd
            rootIdentity = Identity(info)
        } catch {
            close(fd)
            throw error
        }
    }

    deinit { close(rootFD) }

    func open(claim: Claim, native: any NativeCoreBridging) throws -> UInt64 {
        guard TraVerseUuidV7Generator.isValid(claim.rideID), TraVerseUuidV7Generator.isValid(claim.riderID)
        else { throw Self.invalid }
        return try locked {
            guard mkdirat(rootFD, claim.operation.uuidString, 0o700) == 0 else { throw Self.ioError() }
            try Self.sync(rootFD)
            return try withDirectory(claim.operation) { fd in
                var record = Record(
                    version: 1, operation: claim.operation, rideID: claim.rideID, riderID: claim.riderID,
                    root: rootIdentity, directory: Identity(try Self.info(fd)), phase: .reserved
                )
                try write(record, fd: fd)
                guard try Self.entry(fd, Self.working) == nil, try Self.entry(fd, Self.anchor) == nil
                else { throw Self.invalid }
                let path = directory(claim.operation).appendingPathComponent(Self.working)
                let handle = try native.openWal(path: path.path)
                do {
                    guard let info = try Self.entry(fd, Self.working), Self.regular(info), info.st_nlink == 1,
                          linkat(fd, Self.working, fd, Self.anchor, 0) == 0
                    else { throw Self.invalid }
                    record.original = Identity(info)
                    guard try ownsBoth(record, fd: fd) else { throw Self.invalid }
                    try Self.sync(fd)
                    record.phase = .bound
                    try write(record, fd: fd)
                    return handle
                } catch {
                    try? native.closeWal(handle: handle)
                    throw error
                }
            }
        }
    }

    func startClosing(_ claim: Claim) throws { try change(claim, from: .bound, to: .closing) }
    func submit(_ claim: Claim) throws { try change(claim, from: .closing, to: .submitted) }
    func retireAfterCommit(_ claim: Claim) throws { try change(claim, from: .submitted, to: .retired) }

    func retireEmpty(_ claim: Claim) throws {
        try locked {
            try withDirectory(claim.operation) { fd in
                var record = try read(claim.operation, fd: fd)
                guard record.rideID == claim.rideID, record.riderID == claim.riderID, record.phase == .bound
                else { throw Self.invalid }
                guard try ownsBoth(record, fd: fd),
                      let info = try Self.entry(fd, Self.working),
                      info.st_size == Self.walHeaderBytes else {
                    try hold(&record, fd: fd)
                    throw Self.invalid
                }
                record.phase = .retired
                try write(record, fd: fd)
            }
        }
    }

    func closeAndRecoverUnchecked(
        _ claim: Claim,
        consumingHandle: UInt64,
        native: any NativeCoreBridging,
        gapBreakMs: UInt64
    ) throws -> NativeWalRecoveryResult? {
        var pendingHandle = consumingHandle
        defer {
            if pendingHandle != 0 {
                // INVARIANT: tv_rec_wal_close frees the handle even on TV_REC_ERR_IO; clear before calling.
                let remaining = pendingHandle
                pendingHandle = 0
                try? native.closeWal(handle: remaining)
            }
        }
        return try locked {
            try withDirectory(claim.operation) { fd in
                var record = try read(claim.operation, fd: fd)
                guard record.rideID == claim.rideID, record.riderID == claim.riderID, record.phase == .bound
                else { throw Self.invalid }
                guard try ownsBoth(record, fd: fd) else {
                    try hold(&record, fd: fd)
                    throw Self.invalid
                }
                record.phase = .closing
                try write(record, fd: fd)
                let closingHandle = pendingHandle
                pendingHandle = 0
                try native.closeWal(handle: closingHandle)
                guard try ownsBoth(record, fd: fd), let info = try Self.entry(fd, Self.working) else {
                    try hold(&record, fd: fd)
                    throw Self.invalid
                }
                let path = directory(claim.operation).appendingPathComponent(Self.working).path
                let recovery = try native.recoverWal(path: path, gapBreakMs: gapBreakMs)
                guard try ownsBoth(record, fd: fd) else {
                    try hold(&record, fd: fd)
                    throw Self.invalid
                }
                if recovery.fixes.isEmpty {
                    guard !recovery.droppedCorruptTail, info.st_size == Self.walHeaderBytes else {
                        throw Self.invalid
                    }
                    record.phase = .retired
                    try write(record, fd: fd)
                    return nil
                }
                return recovery
            }
        }
    }

    private func change(_ claim: Claim, from: Phase, to: Phase) throws {
        try locked {
            try withDirectory(claim.operation) { fd in
                var record = try read(claim.operation, fd: fd)
                guard record.rideID == claim.rideID, record.riderID == claim.riderID, record.phase == from
                else { throw Self.invalid }
                guard try ownsBoth(record, fd: fd) else {
                    try hold(&record, fd: fd)
                    throw Self.invalid
                }
                record.phase = to
                try write(record, fd: fd)
            }
        }
    }

    func reconcileRetired() throws {
        // Missing metadata and submitted operations are preserved. Neither may enter legacy replay.
        // A live writer can still acknowledge a submitted operation, so the scan does not change it.
        let names = try FileManager.default.contentsOfDirectory(atPath: root.path)
        for operation in names.compactMap(UUID.init(uuidString:)) {
            try? removeRetired(operation)
        }
    }

    func removeRetired(_ operation: UUID) throws {
        try locked {
            try withDirectory(operation) { fd in
                var record = try read(operation, fd: fd)
                switch record.phase {
                case .reserved, .bound, .closing, .submitted, .held, .complete: return
                case .retired:
                    guard try ownsBoth(record, fd: fd) else { return try hold(&record, fd: fd) }
                    record.phase = .cleanupIntent
                    try write(record, fd: fd)
                    fallthrough
                case .cleanupIntent:
                    if try ownsBoth(record, fd: fd) {
                        guard unlinkat(fd, Self.working, 0) == 0 else { throw Self.ioError() }
                        try Self.sync(fd)
                    }
                    guard try Self.entry(fd, Self.working) == nil,
                          let anchor = try Self.entry(fd, Self.anchor), matchesOriginal(anchor, record),
                          anchor.st_nlink == 1 else { return try hold(&record, fd: fd) }
                    record.phase = .workingRemoved
                    try write(record, fd: fd)
                    fallthrough
                case .workingRemoved:
                    guard try Self.entry(fd, Self.working) == nil else { return try hold(&record, fd: fd) }
                    if let anchor = try Self.entry(fd, Self.anchor) {
                        guard matchesOriginal(anchor, record), anchor.st_nlink == 1
                        else { return try hold(&record, fd: fd) }
                        guard unlinkat(fd, Self.anchor, 0) == 0 else { throw Self.ioError() }
                        try Self.sync(fd)
                    }
                    record.phase = .complete
                    try write(record, fd: fd)
                }
            }
        }
    }

    private func hold(_ record: inout Record, fd: Int32) throws {
        record.phase = .held
        try write(record, fd: fd)
    }

    private func locked<T>(_ action: () throws -> T) throws -> T {
        let fd = openat(rootFD, ".owner", O_RDWR | O_CREAT | O_NOFOLLOW | O_CLOEXEC, 0o600)
        guard fd >= 0 else { throw Self.ioError() }
        defer { close(fd) }
        let info = try Self.info(fd)
        guard Self.regular(info), info.st_uid == geteuid(), info.st_nlink == 1, flock(fd, LOCK_EX) == 0
        else { throw Self.invalid }
        defer { flock(fd, LOCK_UN) }
        var visible = stat()
        guard lstat(root.path, &visible) == 0, visible.st_mode & S_IFMT == S_IFDIR,
              Identity(visible) == rootIdentity else { throw Self.invalid }
        return try action()
    }

    private func directory(_ operation: UUID) -> URL { root.appendingPathComponent(operation.uuidString) }

    private func withDirectory<T>(_ operation: UUID, _ action: (Int32) throws -> T) throws -> T {
        let fd = openat(rootFD, operation.uuidString, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC)
        guard fd >= 0 else { throw Self.ioError() }
        defer { close(fd) }
        return try action(fd)
    }

    private func read(_ operation: UUID, fd: Int32) throws -> Record {
        let metadataFD = openat(fd, Self.metadata, O_RDONLY | O_NOFOLLOW | O_CLOEXEC | O_NONBLOCK)
        guard metadataFD >= 0 else { throw Self.ioError() }
        let file = FileHandle(fileDescriptor: metadataFD, closeOnDealloc: true)
        let info = try Self.info(metadataFD)
        guard Self.regular(info), info.st_nlink == 1, info.st_size > 0, info.st_size <= 4096,
              let data = try file.read(upToCount: 4097), data.count == info.st_size else { throw Self.invalid }
        let record = try JSONDecoder().decode(Record.self, from: data)
        guard record.version == 1, record.operation == operation, record.root == rootIdentity,
              record.directory == Identity(try Self.info(fd)),
              TraVerseUuidV7Generator.isValid(record.rideID), TraVerseUuidV7Generator.isValid(record.riderID)
        else { throw Self.invalid }
        return record
    }

    private func write(_ record: Record, fd: Int32) throws {
        let encoded = try JSONEncoder().encode(record)
        let name = "reservation-\(UUID().uuidString).tmp"
        let scratch = openat(fd, name, O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC, 0o600)
        guard scratch >= 0 else { throw Self.ioError() }
        var renamed = false
        defer {
            if !renamed {
                let savedErrno = errno
                _ = unlinkat(fd, name, 0)
                errno = savedErrno
            }
        }
        do {
            let file = FileHandle(fileDescriptor: scratch, closeOnDealloc: false)
            defer { try? file.close() }
            try file.write(contentsOf: encoded)
            try Self.sync(scratch)
        }
        guard renameat(fd, name, fd, Self.metadata) == 0 else { throw Self.ioError() }
        renamed = true
        try Self.sync(fd)
    }

    private func ownsBoth(_ record: Record, fd: Int32) throws -> Bool {
        guard let working = try Self.entry(fd, Self.working), let anchor = try Self.entry(fd, Self.anchor),
              working.st_nlink == 2, anchor.st_nlink == 2 else { return false }
        return matchesOriginal(working, record) && matchesOriginal(anchor, record)
    }

    private func matchesOriginal(_ info: stat, _ record: Record) -> Bool {
        Self.regular(info) && Identity(info) == record.original
    }

    private static func regular(_ info: stat) -> Bool { info.st_mode & S_IFMT == S_IFREG }
    private static func ioError() -> POSIXError { POSIXError(POSIXErrorCode(rawValue: errno) ?? .EIO) }

    private static func entry(_ fd: Int32, _ name: String) throws -> stat? {
        var value = stat()
        if fstatat(fd, name, &value, AT_SYMLINK_NOFOLLOW) == 0 { return value }
        if errno == ENOENT { return nil }
        throw ioError()
    }

    private static func info(_ fd: Int32) throws -> stat {
        var value = stat()
        guard fstat(fd, &value) == 0 else { throw ioError() }
        return value
    }

    private static func sync(_ fd: Int32) throws {
        while fsync(fd) != 0 {
            guard errno == EINTR else { throw ioError() }
        }
    }
}
