import CryptoKit
import Foundation
import TraVerseAppCore

struct PackRelease: Codable, Equatable, Sendable {
    let source: String
    let channel: String
    let entry: RegionPackCatalogEntry
    let sequence: Int

    init(source: String, channel: String, entry: RegionPackCatalogEntry) throws {
        guard let seq = entry.releaseSequence, !channel.isEmpty,
              entry.manifestPath.split(separator: "/").dropLast(2).last.map(String.init) == entry.packId else {
            throw CocoaError(.fileReadCorruptFile)
        }
        self.source = source
        self.channel = channel
        self.entry = entry
        self.sequence = seq
    }

    var scope: String {
        let data = Data([source, channel, entry.packId].joined(separator: "\u{0}").utf8)
        return SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    func sameBinding(as other: Self) -> Bool {
        source == other.source && channel == other.channel && entry.packId == other.entry.packId &&
        sequence == other.sequence && entry.manifestPath == other.entry.manifestPath &&
        entry.manifestSha256 == other.entry.manifestSha256 &&
        entry.rollbackFromSequence == other.entry.rollbackFromSequence
    }

    func verify(_ bytes: Data) throws {
        struct Identity: Decodable {
            let schema_version: Int
            let pack_id: String
            let pack_version: String
            let graph_epoch_id: String
            let min_compatible_abi_version: Int
            let valhalla_graph_schema_version: String
        }
        guard AtlasBackupPreconditionValidator.sha256Hex(of: bytes) == entry.manifestSha256 else {
            throw CocoaError(.fileReadCorruptFile)
        }
        let m = try JSONDecoder().decode(Identity.self, from: bytes)
        guard m.schema_version == 1, m.pack_id == entry.packId,
              m.graph_epoch_id == entry.epoch, m.min_compatible_abi_version == 1,
              m.valhalla_graph_schema_version == "3.9",
              entry.manifestPath.split(separator: "/").suffix(3).map(String.init) == [m.pack_id, m.pack_version, "manifest.json"]
        else { throw CocoaError(.fileReadCorruptFile) }
    }
}

struct InstalledPackRelease: Codable, Equatable, Sendable {
    let release: PackRelease
    let generation: UUID

    static func read(_ directory: URL) throws -> Self {
        let receipt = directory.appendingPathComponent(".installed-release.json")
        guard receipt.resolvingSymlinksInPath().standardizedFileURL == receipt.standardizedFileURL,
              try receipt.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? Int.max <= RegionPackCatalogClient.maxCatalogBytes
        else { throw CocoaError(.fileReadCorruptFile) }
        let installed = try JSONDecoder().decode(Self.self, from: Data(contentsOf: receipt))
        guard installed.release.entry.packId == directory.lastPathComponent else { throw CocoaError(.fileReadCorruptFile) }
        let manifest = directory.appendingPathComponent("manifest.json")
        guard try manifest.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? Int.max <= RegionPackCatalogClient.maxCatalogBytes
        else { throw CocoaError(.fileReadCorruptFile) }
        try installed.release.verify(Data(contentsOf: manifest))
        return installed
    }
}

struct RegionPackUpdateOffer: Equatable, Sendable, Identifiable {
    let id: UUID
    let installed: InstalledPackRelease
    let target: PackRelease
    var isRollback: Bool { target.entry.rollbackFromSequence != nil }
    var title: String { isRollback ? "Вернуть предыдущую карту" : "Обновить" }
}

// A cancelled offer may be retried, but an older or conflicting head may not.
struct PackReleaseLedger {
    let root: URL

    func observe(_ release: PackRelease) throws {
        let file = root.appendingPathComponent(".release-head-" + release.scope)
        if FileManager.default.fileExists(atPath: file.path) {
            let previous = try JSONDecoder().decode(PackRelease.self, from: Data(contentsOf: file))
            if previous.sameBinding(as: release) { return }
            guard previous.scope == release.scope, release.sequence > previous.sequence else {
                throw CocoaError(.fileReadCorruptFile)
            }
        }
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        try JSONEncoder().encode(release).write(to: file, options: .atomic)
    }
}

// Cancellation and the last synchronous rename have one linearization point.
final class PackUpdatePermit: @unchecked Sendable {
    let offer: RegionPackUpdateOffer
    private let lock = NSLock()
    private var cancelled = false
    private var transfer: Task<RegionPackDownloadResult, Error>?

    init(_ offer: RegionPackUpdateOffer) { self.offer = offer }

    func bind(_ job: Task<RegionPackDownloadResult, Error>) {
        let revoked = lock.withLock {
            transfer = job
            return cancelled
        }
        if revoked { job.cancel() }
    }

    func unbind() { lock.withLock { transfer = nil } }

    func cancel() {
        let job = lock.withLock {
            cancelled = true
            return transfer
        }
        // Cancellation handlers may run synchronously. Never call them under the swap lock.
        job?.cancel()
    }

    func whileValid<T>(_ body: () throws -> T) throws -> T {
        try lock.withLock {
            guard !cancelled else { throw CancellationError() }
            return try body()
        }
    }
}
