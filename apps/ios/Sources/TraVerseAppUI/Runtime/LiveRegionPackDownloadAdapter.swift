import CryptoKit
import Darwin
import Foundation

public actor LiveRegionPackDownloadAdapter: TraVerseRegionPackDownloadPort {
    private struct Manifest: Decodable {
        let schema_version: Int
        let pack_id: String
        let artifacts: [String: Artifact]
    }

    private struct Artifact: Decodable {
        let filename: String
        let bytes: Int
        let sha256: String
    }

    private let root: URL
    private let sources: [String: URL]
    private let progress: @Sendable (Double) -> Void
    private var jobs: [String: Task<RegionPackDownloadResult, Error>] = [:]

    public init(root: URL, sources: [String: URL], progress: @escaping @Sendable (Double) -> Void = { _ in }) {
        self.root = root
        self.sources = sources
        self.progress = progress
    }

    public func resumeDownload(packName: String) async throws -> RegionPackDownloadResult {
        if let job = jobs[packName] { return try await job.value }
        guard let source = sources[packName] else { throw CocoaError(.fileReadNoSuchFile) }
        let job = Task {
            try await SecurityScopedFileAccess.withSecurityScopedAccess(to: source) { url in
                try await self.install(source: url)
            }
        }
        jobs[packName] = job
        defer { jobs[packName] = nil }
        return try await job.value
    }

    private func install(source: URL) async throws -> RegionPackDownloadResult {
        let fm = FileManager.default
        var root = self.root
        try fm.createDirectory(at: root, withIntermediateDirectories: true)
        var attributes = URLResourceValues()
        attributes.isExcludedFromBackup = true
        try root.setResourceValues(attributes)
        let manifestURL = source.appendingPathComponent("manifest.json")
        let bytes: Data
        if source.isFileURL {
            bytes = try Data(contentsOf: manifestURL)
        } else {
            guard source.scheme == "https" else { throw URLError(.unsupportedURL) }
            let (data, response) = try await URLSession.shared.data(from: manifestURL)
            try Self.validate(response)
            bytes = data
        }
        let metadata = try JSONDecoder().decode(Manifest.self, from: bytes)
        guard metadata.schema_version == 1, metadata.pack_id.range(of: "^[a-z0-9][a-z0-9_-]*$", options: .regularExpression) != nil else {
            throw CocoaError(.fileReadCorruptFile)
        }
        let digest = AtlasBackupPreconditionValidator.sha256Hex(of: bytes)
        let destination = root.appendingPathComponent(metadata.pack_id)
        let staging = root.appendingPathComponent(".partial-" + digest)
        try fm.createDirectory(at: staging, withIntermediateDirectories: true)
        let required = [("basemap_pmtiles", "basemap.pmtiles"), ("routing_tar", "routing.tar"), ("hex_index_bin_zst", "hex_index.bin.zst")]
        for (index, item) in required.enumerated() {
            guard let artifact = metadata.artifacts[item.0], artifact.filename == item.1, artifact.bytes > 0 else {
                throw CocoaError(.fileReadCorruptFile)
            }
            let target = staging.appendingPathComponent(artifact.filename)
            if try !matches(target, artifact) {
                let input = source.appendingPathComponent(artifact.filename)
                let temporary = staging.appendingPathComponent(UUID().uuidString)
                defer { try? fm.removeItem(at: temporary) }
                if input.isFileURL {
                    try fm.copyItem(at: input.resolvingSymlinksInPath(), to: temporary)
                } else {
                    let (file, response) = try await URLSession.shared.download(from: input)
                    try Self.validate(response)
                    try fm.moveItem(at: file, to: temporary)
                }
                guard try matches(temporary, artifact) else { throw CocoaError(.fileReadCorruptFile) }
                guard rename(temporary.path, target.path) == 0 else { throw POSIXError(.EIO) }
            }
            progress(Double(index + 1) / Double(required.count))
        }
        try bytes.write(to: staging.appendingPathComponent("manifest.json"), options: .atomic)
        if fm.fileExists(atPath: destination.path) {
            guard renameatx_np(AT_FDCWD, staging.path, AT_FDCWD, destination.path, UInt32(RENAME_SWAP)) == 0 else {
                throw POSIXError(.EIO)
            }
            try? fm.removeItem(at: staging)
        } else {
            try fm.moveItem(at: staging, to: destination)
        }
        return RegionPackDownloadResult(progressFraction: 1, isComplete: true)
    }

    private func matches(_ url: URL, _ artifact: Artifact) throws -> Bool {
        guard FileManager.default.fileExists(atPath: url.path) else { return false }
        let values = try url.resourceValues(forKeys: [.fileSizeKey, .isRegularFileKey])
        guard values.isRegularFile == true, values.fileSize == artifact.bytes else { return false }
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        var hash = SHA256()
        while let chunk = try handle.read(upToCount: 1 << 20), !chunk.isEmpty { hash.update(data: chunk) }
        return hash.finalize().map { String(format: "%02x", $0) }.joined() == artifact.sha256
    }

    private static func validate(_ response: URLResponse) throws {
        guard let http = response as? HTTPURLResponse, http.url?.scheme == "https", http.statusCode == 200 else {
            throw URLError(.badServerResponse)
        }
    }
}
