import CryptoKit
import Darwin
import Foundation

public actor LiveRegionPackDownloadAdapter: TraVerseRegionPackDownloadPort {
    private struct Manifest: Decodable {
        let schema_version: Int
        let pack_id: String
        let graph_epoch_id: String?
        let epoch_fingerprint_sha256: String?
        let artifacts: [String: Artifact]
    }

    private struct Artifact: Decodable {
        let filename: String
        let bytes: Int
        let sha256: String
        let epoch_fingerprint_sha256: String?
        let osm_snapshot_sha256: String?
    }

    private struct ResolvedSource: Sendable {
        let baseURL: URL
        let expectedPackId: String?
        let expectedManifestSha256: String?
        let expectedEpoch: String?
        let release: PackRelease?
    }

    private static let walReserveBytes: Int64 = 150 * 1024 * 1024
    private static let maxManifestBytes = 4 * 1024 * 1024
    private static let streamBufferBytes = 64 * 1024
    private static let progressThrottleBytes: Int64 = 64 * 1024

    private struct ActiveJob {
        let id: UUID
        let task: Task<RegionPackDownloadResult, Error>
        let permit: PackUpdatePermit?
    }

    private let availableCapacity: @Sendable (URL) throws -> Int64
    private let root: URL
    private let sources: [String: URL]
    private let catalogClient: RegionPackCatalogClient?
    private let session: URLSession
    private let allowInsecureLoopbackForTesting: Bool
    private let progress: @Sendable (Double) -> Void
    private let byteProgress: (@Sendable (Int64, Int64) -> Void)?
    private var jobs: [String: ActiveJob] = [:]
    private var lastInstall: ActiveJob?
    private var progressListeners: [String: [UUID: @Sendable (Double) -> Void]] = [:]
    private var defaultProgressEnabledJobs: Set<UUID> = []
    private var activeStagingURLs: [String: URL] = [:]

    public init(
        root: URL,
        sources: [String: URL] = [:],
        catalogClient: RegionPackCatalogClient? = nil,
        session: URLSession = .shared,
        allowInsecureLoopbackForTesting: Bool = false,
        availableCapacity: @escaping @Sendable (URL) throws -> Int64 = { volume in
            let url = URL(fileURLWithPath: volume.path, isDirectory: true)
            let values = try url.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey, .volumeAvailableCapacityKey])
            if let capacity = values.volumeAvailableCapacityForImportantUsage { return capacity }
            guard let capacity = values.volumeAvailableCapacity else { throw CocoaError(.fileReadUnknown) }
            return Int64(capacity)
        },
        progress: @escaping @Sendable (Double) -> Void = { _ in },
        byteProgress: (@Sendable (Int64, Int64) -> Void)? = nil
    ) {
        self.availableCapacity = availableCapacity
        self.root = root
        self.sources = sources
        self.catalogClient = catalogClient
        self.session = session
        self.allowInsecureLoopbackForTesting = allowInsecureLoopbackForTesting
        self.progress = progress
        self.byteProgress = byteProgress
    }

    public func resumeDownload(packName: String) async throws -> RegionPackDownloadResult {
        try await resumeDownload(packName: packName, onProgress: nil, reportDefaultProgress: true)
    }

    public func resumeDownload(
        packName: String,
        onProgress: (@Sendable (Double) -> Void)?,
        reportDefaultProgress: Bool = false
    ) async throws -> RegionPackDownloadResult {
        try await runDownload(packName, onProgress: onProgress, reportDefaultProgress: reportDefaultProgress, permit: nil)
    }

    func updateOffer(for id: String) async throws -> RegionPackUpdateOffer? {
        guard RegionPackPathValidator.isValidPackID(id), let catalogClient else { return nil }
        let directory = root.appendingPathComponent(id)
        guard let installed = try? InstalledPackRelease.read(directory) else { return nil }
        let head = try await catalogClient.authoritativeRelease(for: id)
        try Task.checkCancellation()
        guard head.scope == installed.release.scope, head.sequence > installed.release.sequence else { return nil }
        try PackReleaseLedger(root: root).observe(head)
        guard head.entry.rollbackFromSequence.map({ $0 == installed.release.sequence }) ?? true,
              head.entry.manifestSha256 != installed.release.entry.manifestSha256,
              head.entry.epoch == installed.release.entry.epoch else { return nil }
        let url = try await catalogClient.manifestURL(for: head.entry)
        let bytes = try await readManifest(url, pinned: true)
        try head.verify(bytes)
        guard try InstalledPackRelease.read(directory) == installed else { return nil }
        try PackReleaseLedger(root: root).observe(head)
        return RegionPackUpdateOffer(id: UUID(), installed: installed, target: head)
    }

    func replace(_ permit: PackUpdatePermit, onProgress: @escaping @Sendable (Double) -> Void) async throws {
        let offer = permit.offer
        guard offer.target.sequence > offer.installed.release.sequence,
              offer.target.scope == offer.installed.release.scope,
              offer.target.entry.epoch == offer.installed.release.entry.epoch,
              offer.target.entry.rollbackFromSequence.map({ $0 == offer.installed.release.sequence }) ?? true
        else { throw CocoaError(.fileReadCorruptFile) }
        _ = try await runDownload(offer.target.entry.packId, onProgress: onProgress,
                                  reportDefaultProgress: false, permit: permit)
    }

    private func runDownload(_ packName: String, onProgress: (@Sendable (Double) -> Void)?,
                             reportDefaultProgress: Bool, permit: PackUpdatePermit?) async throws -> RegionPackDownloadResult {
        guard RegionPackPathValidator.isSafeLookupKey(packName) else {
            throw CocoaError(.fileReadCorruptFile)
        }
        let listenerID = UUID()
        if let onProgress {
            progressListeners[packName, default: [:]][listenerID] = onProgress
        }
        defer {
            if onProgress != nil {
                progressListeners[packName]?[listenerID] = nil
                if progressListeners[packName]?.isEmpty == true {
                    progressListeners[packName] = nil
                }
            }
        }

        if let existing = jobs[packName] {
            guard existing.permit == nil, permit == nil else { throw CancellationError() }
            if reportDefaultProgress {
                defaultProgressEnabledJobs.insert(existing.id)
            }
            return try await existing.task.value
        }

        // INVARIANT (ADR-002 §2.3): register Task synchronously before any await so actor reentrancy cannot bypass deduplication or WAL-budget serialization.
        let jobID = permit?.offer.id ?? UUID()
        if reportDefaultProgress {
            defaultProgressEnabledJobs.insert(jobID)
        }
        let previous = lastInstall?.task
        let directSource = sources[packName]
        let catalog = catalogClient
        let job = Task {
            _ = await previous?.result
            try Task.checkCancellation()
            let resolved: ResolvedSource
            if let direct = directSource, permit == nil {
                resolved = ResolvedSource(baseURL: direct, expectedPackId: nil, expectedManifestSha256: nil, expectedEpoch: nil, release: nil)
            } else if let catalog {
                let entry: RegionPackCatalogEntry
                let release: PackRelease?
                if let permit {
                    let head = try await confirm(permit.offer.target, catalog: catalog)
                    try permit.whileValid {
                        guard try InstalledPackRelease.read(root.appendingPathComponent(packName)) == permit.offer.installed
                        else { throw CancellationError() }
                    }
                    entry = permit.offer.target.entry
                    release = head
                } else {
                    entry = try await catalog.entry(for: packName)
                    let directory = root.appendingPathComponent(entry.packId)
                    guard !FileManager.default.fileExists(atPath: directory.appendingPathComponent(".installed-release.json").path)
                    else { throw CocoaError(.fileReadNoPermission) }
                    if entry.releaseSequence != nil {
                        guard entry.rollbackFromSequence == nil, !FileManager.default.fileExists(atPath: directory.path)
                        else { throw CocoaError(.fileReadNoPermission) }
                        let head = try await catalog.authoritativeRelease(for: entry.packId)
                        guard head.entry == entry else { throw CancellationError() }
                        try PackReleaseLedger(root: root).observe(head)
                        release = head
                    } else {
                        if FileManager.default.fileExists(atPath: directory.path) {
                            guard let bytes = Self.installedManifest(in: directory),
                                  AtlasBackupPreconditionValidator.sha256Hex(of: bytes) == entry.manifestSha256
                            else { throw CocoaError(.fileReadNoPermission) }
                        }
                        release = nil
                    }
                }
                try Task.checkCancellation()
                let baseURL = try await catalog.packSourceBaseURL(for: entry)
                resolved = ResolvedSource(
                    baseURL: baseURL,
                    expectedPackId: entry.packId,
                    expectedManifestSha256: entry.manifestSha256,
                    expectedEpoch: entry.epoch, release: release
                )
            } else {
                throw CocoaError(.fileReadNoSuchFile)
            }
            try Task.checkCancellation()
            return try await SecurityScopedFileAccess.withSecurityScopedAccess(to: resolved.baseURL) { url in
                try await self.install(
                    packKey: packName,
                    jobID: jobID,
                    source: url,
                    expectedPackId: resolved.expectedPackId,
                    expectedManifestSha256: resolved.expectedManifestSha256,
                    expectedEpoch: resolved.expectedEpoch, release: resolved.release, permit: permit
                )
            }
        }
        let active = ActiveJob(id: jobID, task: job, permit: permit)
        permit?.bind(job)
        jobs[packName] = active
        lastInstall = active
        defer {
            permit?.unbind()
            if jobs[packName]?.id == jobID { jobs[packName] = nil }
            if lastInstall?.id == jobID { lastInstall = nil }
            defaultProgressEnabledJobs.remove(jobID)
        }
        do {
            return try await job.value
        } catch where permit != nil && job.isCancelled {
            throw CancellationError()
        }
    }

    public func cancelDownload(packName: String, cleanupPartial: Bool = true) async {
        guard RegionPackPathValidator.isSafeLookupKey(packName) else { return }
        if let active = jobs[packName] {
            active.permit?.cancel()
            active.task.cancel()
            // INVARIANT: await cancelled task exit before returning so caller delete never races with atomic swap.
            _ = await active.task.result
        }
        if cleanupPartial, let staging = activeStagingURLs.removeValue(forKey: packName) {
            try? FileManager.default.removeItem(at: staging)
        }
    }

    private func emitProgress(
        packKey: String,
        jobID: UUID,
        fraction: Double,
        downloadedBytes: Int64,
        totalBytes: Int64
    ) {
        if defaultProgressEnabledJobs.contains(jobID) {
            progress(fraction)
            byteProgress?(downloadedBytes, totalBytes)
        }
        if let listeners = progressListeners[packKey] {
            for listener in listeners.values {
                listener(fraction)
            }
        }
    }

    private func confirm(_ chosen: PackRelease, catalog: RegionPackCatalogClient) async throws -> PackRelease {
        let head = try await catalog.authoritativeRelease(for: chosen.entry.packId)
        try Task.checkCancellation()
        guard head.scope == chosen.scope else { throw CancellationError() }
        try PackReleaseLedger(root: root).observe(head)
        guard head.sameBinding(as: chosen), head.entry.epoch == chosen.entry.epoch else { throw CancellationError() }
        return chosen
    }

    private func readManifest(_ manifestURL: URL, pinned: Bool) async throws -> Data {
        let bytes: Data
        if manifestURL.isFileURL {
            bytes = try Data(contentsOf: manifestURL)
        } else {
            guard RegionPackPathValidator.isAllowedRemoteURL(
                manifestURL,
                allowInsecureLoopbackForTesting: allowInsecureLoopbackForTesting
            ) else {
                throw URLError(.unsupportedURL)
            }
            var manifestRequest = URLRequest(url: manifestURL)
            manifestRequest.cachePolicy = .reloadIgnoringLocalCacheData
            let redirectGuard = RegionPackRedirectGuardDelegate(
                allowInsecureLoopbackForTesting: allowInsecureLoopbackForTesting
            )
            let data: Data
            let response: URLResponse
            do {
                (data, response) = try await session.data(for: manifestRequest, delegate: redirectGuard)
            } catch {
                if redirectGuard.didRejectInsecureRedirect { throw URLError(.unsupportedURL) }
                if redirectGuard.didRejectTooManyRedirects { throw URLError(.httpTooManyRedirects) }
                throw error
            }
            if redirectGuard.didRejectInsecureRedirect {
                throw URLError(.unsupportedURL)
            }
            if redirectGuard.didRejectTooManyRedirects {
                throw URLError(.httpTooManyRedirects)
            }
            try Self.validate(response, allowedStatusCodes: [200], allowInsecureLoopbackForTesting: allowInsecureLoopbackForTesting)
            guard data.count <= Self.maxManifestBytes else { throw CocoaError(.fileReadTooLarge) }
            if pinned && response.url != manifestURL { throw URLError(.badServerResponse) }
            bytes = data
        }

        return bytes
    }

    private static func installedManifest(in directory: URL) -> Data? {
        let file = directory.appendingPathComponent("manifest.json")
        guard (try? directory.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) == true,
              (1...Int64(maxManifestBytes)).contains(existingRegularFileSize(at: file)) else { return nil }
        return try? Data(contentsOf: file)
    }

    private func install(
        packKey: String,
        jobID: UUID,
        source: URL,
        expectedPackId: String?,
        expectedManifestSha256: String?,
        expectedEpoch: String?, release: PackRelease?, permit: PackUpdatePermit?
    ) async throws -> RegionPackDownloadResult {
        try Task.checkCancellation()
        let manifestURL = source.appendingPathComponent("manifest.json")
        let bytes = try await readManifest(manifestURL, pinned: release != nil)
        try release?.verify(bytes)
        let digest = AtlasBackupPreconditionValidator.sha256Hex(of: bytes)
        if let expectedManifestSha256, digest != expectedManifestSha256 {
            throw CocoaError(.fileReadCorruptFile)
        }

        let metadata = try JSONDecoder().decode(Manifest.self, from: bytes)
        guard metadata.schema_version == 1,
              RegionPackPathValidator.isValidPackID(metadata.pack_id),
              (expectedPackId == nil || metadata.pack_id == expectedPackId)
        else {
            throw CocoaError(.fileReadCorruptFile)
        }

        let tvba = expectedManifestSha256 == nil ? nil : metadata.artifacts["routing_tvba"]
        let tvbaName = "routing.tar.tvba"
        var required = [
            ("basemap_pmtiles", "basemap.pmtiles"),
            ("routing_tar", "routing.tar"),
            ("hex_index_bin_zst", "hex_index.bin.zst"),
        ]
        if let tvba {
            guard (160...(64 << 20)).contains(tvba.bytes),
                  let expectedEpoch, metadata.graph_epoch_id == expectedEpoch,
                  let fingerprint = metadata.epoch_fingerprint_sha256,
                  RegionPackPathValidator.isValidHex64(fingerprint), tvba.epoch_fingerprint_sha256 == fingerprint,
                  let snapshot = tvba.osm_snapshot_sha256,
                  RegionPackPathValidator.isValidHex64(snapshot), snapshot.contains(where: { $0 != "0" })
            else { throw CocoaError(.fileReadCorruptFile) }
            required.append(("routing_tvba", tvbaName))
        }
        let artifacts = try required.map { key, filename in
            guard let artifact = metadata.artifacts[key],
                  artifact.filename == filename,
                  RegionPackPathValidator.isValidRelativePath(artifact.filename, requiredBasename: filename),
                  !artifact.filename.contains("/"),
                  artifact.bytes > 0,
                  RegionPackPathValidator.isValidHex64(artifact.sha256)
            else {
                throw CocoaError(.fileReadCorruptFile)
            }
            return artifact
        }

        let fm = FileManager.default
        var root = self.root
        let destination = root.appendingPathComponent(metadata.pack_id)
        let staging = root.appendingPathComponent(".partial-" + digest)
        let canonicalRootPath = root.standardizedFileURL.path
        guard (try? fm.destinationOfSymbolicLink(atPath: staging.path)) == nil,
              destination.standardizedFileURL.deletingLastPathComponent().path == canonicalRootPath,
              staging.standardizedFileURL.deletingLastPathComponent().path == canonicalRootPath
        else {
            throw CocoaError(.fileReadCorruptFile)
        }

        let totalPackBytes: Int64 = artifacts.reduce(0) { $0 + Int64($1.bytes) }
        if permit == nil, fm.fileExists(atPath: destination.path) {
            guard release == nil, Self.installedManifest(in: destination) == bytes,
                  !fm.fileExists(atPath: destination.appendingPathComponent(".installed-release.json").path),
                  fm.fileExists(atPath: destination.appendingPathComponent(tvbaName).path) == (tvba != nil)
            else { throw CocoaError(.fileReadNoPermission) }
            for artifact in artifacts {
                try Task.checkCancellation()
                guard try matches(destination.appendingPathComponent(artifact.filename), artifact) else {
                    throw CocoaError(.fileReadCorruptFile)
                }
            }
            try Task.checkCancellation()
            emitProgress(packKey: packKey, jobID: jobID, fraction: 1, downloadedBytes: totalPackBytes, totalBytes: totalPackBytes)
            return RegionPackDownloadResult(progressFraction: 1, isComplete: true)
        }

        try fm.createDirectory(at: root, withIntermediateDirectories: true)
        var attributes = URLResourceValues()
        attributes.isExcludedFromBackup = true
        try root.setResourceValues(attributes)

        // Staging is keyed by manifest digest, which is shared by direct and catalog sources.
        for name in [tvbaName, tvbaName + ".part"] {
            let item = staging.appendingPathComponent(name)
            if tvba == nil || (try? fm.destinationOfSymbolicLink(atPath: item.path)) != nil {
                if unlink(item.path) != 0 && errno != ENOENT { throw POSIXError(.EIO) }
            }
        }
        let missing = try artifacts.filter { try !matches(staging.appendingPathComponent($0.filename), $0) }
        guard let routing = metadata.artifacts["routing_tar"] else { throw CocoaError(.fileReadCorruptFile) }
        // The assembled tar adds a 512-byte header and a padded 16-byte index entry per member (ADR-002 §2.3).
        let indexBlocks = (Int64(routing.bytes) / 512 + 31) / 32
        let stagingCosts = [Self.walReserveBytes, Int64(bytes.count), Int64(routing.bytes), (1 + indexBlocks) * 512]
        var pending = missing[...]
        func checkSpace() throws {
            var capacity = try availableCapacity(root)
            let pendingBytes = pending.map { artifact -> Int64 in
                let part = staging.appendingPathComponent(artifact.filename + ".part")
                let existing = Self.existingRegularFileSize(at: part)
                return max(0, Int64(artifact.bytes) - existing)
            }
            for cost in stagingCosts + pendingBytes {
                guard capacity >= cost else { throw POSIXError(.ENOSPC) }
                capacity -= cost
            }
        }
        try checkSpace()
        try Task.checkCancellation()
        try fm.createDirectory(at: staging, withIntermediateDirectories: true)
        activeStagingURLs[packKey] = staging
        defer {
            if release != nil {
                try? fm.removeItem(at: staging)
                activeStagingURLs.removeValue(forKey: packKey)
            }
        }

        let missingFilenames = Set(missing.map(\.filename))
        var completedBytes: Int64 = artifacts.reduce(0) { sum, artifact in
            missingFilenames.contains(artifact.filename) ? sum : (sum + Int64(artifact.bytes))
        }
        func reportProgress(downloadedBytes: Int64, final: Bool = false) {
            let clampedBytes = min(totalPackBytes, max(0, downloadedBytes))
            let rawFraction = Double(clampedBytes) / Double(max(1, totalPackBytes))
            let fraction = final ? 1.0 : min(0.99, max(0.0, rawFraction))
            emitProgress(
                packKey: packKey,
                jobID: jobID,
                fraction: fraction,
                downloadedBytes: final ? totalPackBytes : clampedBytes,
                totalBytes: totalPackBytes
            )
        }
        reportProgress(downloadedBytes: completedBytes)

        for artifact in artifacts {
            try Task.checkCancellation()
            if pending.first?.filename == artifact.filename {
                try checkSpace()
                let target = staging.appendingPathComponent(artifact.filename)
                let input = source.appendingPathComponent(artifact.filename)
                if input.isFileURL {
                    let temporary = staging.appendingPathComponent(UUID().uuidString)
                    defer { try? fm.removeItem(at: temporary) }
                    let file = input.resolvingSymlinksInPath()
                    guard try file.resourceValues(forKeys: [.fileSizeKey]).fileSize == artifact.bytes else {
                        throw CocoaError(.fileReadCorruptFile)
                    }
                    try fm.copyItem(at: file, to: temporary)
                    try Task.checkCancellation()
                    guard try matches(temporary, artifact) else { throw CocoaError(.fileReadCorruptFile) }
                    guard rename(temporary.path, target.path) == 0 else { throw POSIXError(.EIO) }
                } else {
                    try await downloadRemoteArtifact(
                        from: input, pinned: release != nil,
                        artifact: artifact,
                        staging: staging,
                        target: target,
                        baseCompletedBytes: completedBytes,
                        totalPackBytes: totalPackBytes,
                        onProgress: { aggregateDownloaded in
                            reportProgress(downloadedBytes: aggregateDownloaded)
                        }
                    )
                }
                completedBytes += Int64(artifact.bytes)
                pending = pending.dropFirst()
                reportProgress(downloadedBytes: completedBytes)
            }
        }
        try Task.checkCancellation()
        try checkSpace()
        let stagedManifest = staging.appendingPathComponent("manifest.json")
        try bytes.write(to: stagedManifest, options: .atomic)
        if let tvba {
            let index = staging.appendingPathComponent(tvbaName)
            guard (try? fm.destinationOfSymbolicLink(atPath: index.path)) == nil, try matches(index, tvba)
            else { throw CocoaError(.fileReadCorruptFile) }
            let file = try FileHandle(forReadingFrom: index)
            defer { try? file.close() }
            guard let header = try file.read(upToCount: 128), header.count == 128,
                  header.prefix(8) == Data("TVBA0001".utf8),
                  header[64..<96].map({ String(format: "%02x", $0) }).joined() == tvba.osm_snapshot_sha256,
                  header[96..<128].map({ String(format: "%02x", $0) }).joined() == routing.sha256,
                  try matches(staging.appendingPathComponent(routing.filename), routing),
                  try Data(contentsOf: stagedManifest) == bytes
            else { throw CocoaError(.fileReadCorruptFile) }
        }
        let receipt = staging.appendingPathComponent(".installed-release.json")
        if let release, let catalogClient {
            _ = try await confirm(release, catalog: catalogClient)
            guard jobs[packKey]?.id == jobID, try Data(contentsOf: stagedManifest) == bytes else {
                throw CancellationError()
            }
            for artifact in artifacts {
                guard try matches(staging.appendingPathComponent(artifact.filename), artifact) else {
                    throw CocoaError(.fileReadCorruptFile)
                }
            }
            try JSONEncoder().encode(InstalledPackRelease(release: release, generation: jobID))
                .write(to: receipt, options: .atomic)
        } else if fm.fileExists(atPath: receipt.path) {
            try fm.removeItem(at: receipt)
        }
        func commit() throws {
            try Task.checkCancellation()
            if let permit {
                guard try InstalledPackRelease.read(destination) == permit.offer.installed else { throw CancellationError() }
                guard renameatx_np(AT_FDCWD, staging.path, AT_FDCWD, destination.path, UInt32(RENAME_SWAP)) == 0 else {
                    throw POSIXError(.EIO)
                }
                try? fm.removeItem(at: staging)
            } else {
                // A different installer may have won the destination during transfer.
                guard renameatx_np(AT_FDCWD, staging.path, AT_FDCWD, destination.path, UInt32(RENAME_EXCL)) == 0 else {
                    if errno == EEXIST || errno == ENOTEMPTY {
                        try? fm.removeItem(at: staging)
                        activeStagingURLs.removeValue(forKey: packKey)
                        throw CocoaError(.fileReadNoPermission)
                    }
                    throw POSIXError(POSIXErrorCode(rawValue: errno) ?? .EIO)
                }
            }
        }
        if let permit { try permit.whileValid(commit) } else { try commit() }
        activeStagingURLs.removeValue(forKey: packKey)
        reportProgress(downloadedBytes: totalPackBytes, final: true)
        return RegionPackDownloadResult(progressFraction: 1, isComplete: true)
    }

    private func downloadRemoteArtifact(
        from input: URL, pinned: Bool,
        artifact: Artifact,
        staging: URL,
        target: URL,
        baseCompletedBytes: Int64,
        totalPackBytes: Int64,
        onProgress: (Int64) -> Void
    ) async throws {
        let fm = FileManager.default
        let partURL = staging.appendingPathComponent(artifact.filename + ".part")

        var attempt = 0
        while attempt < 2 {
            attempt += 1
            var existingOffset = Self.existingRegularFileSize(at: partURL)
            if existingOffset >= Int64(artifact.bytes) {
                if try matches(partURL, artifact) {
                    guard rename(partURL.path, target.path) == 0 else { throw POSIXError(.EIO) }
                    return
                }
                try? fm.removeItem(at: partURL)
                existingOffset = 0
            }

            var request = URLRequest(url: input)
            request.cachePolicy = .reloadIgnoringLocalCacheData
            if existingOffset > 0 {
                request.setValue("bytes=\(existingOffset)-", forHTTPHeaderField: "Range")
            }

            let redirectGuard = RegionPackRedirectGuardDelegate(
                allowInsecureLoopbackForTesting: allowInsecureLoopbackForTesting
            )
            let asyncBytes: URLSession.AsyncBytes
            let response: URLResponse
            do {
                (asyncBytes, response) = try await session.bytes(for: request, delegate: redirectGuard)
            } catch {
                if redirectGuard.didRejectInsecureRedirect { throw URLError(.unsupportedURL) }
                if redirectGuard.didRejectTooManyRedirects { throw URLError(.httpTooManyRedirects) }
                throw error
            }
            if redirectGuard.didRejectInsecureRedirect {
                throw URLError(.unsupportedURL)
            }
            if redirectGuard.didRejectTooManyRedirects {
                throw URLError(.httpTooManyRedirects)
            }
            guard let http = response as? HTTPURLResponse,
                  let responseURL = http.url,
                  RegionPackPathValidator.isAllowedRemoteURL(
                      responseURL,
                      allowInsecureLoopbackForTesting: allowInsecureLoopbackForTesting
                  )
            else {
                throw URLError(.badServerResponse)
            }

            if pinned && responseURL != input { throw URLError(.badServerResponse) }
            if http.statusCode == 416 && existingOffset > 0 && attempt == 1 {
                try? fm.removeItem(at: partURL)
                continue
            }

            let appendMode: Bool
            if http.statusCode == 206 && existingOffset > 0 {
                if let contentRange = http.value(forHTTPHeaderField: "Content-Range"),
                   !contentRange.lowercased().hasPrefix("bytes \(existingOffset)-") {
                    throw URLError(.badServerResponse)
                }
                appendMode = true
            } else if http.statusCode == 200 {
                appendMode = false
                existingOffset = 0
            } else {
                throw URLError(.badServerResponse)
            }

            if !appendMode || !fm.fileExists(atPath: partURL.path) {
                fm.createFile(atPath: partURL.path, contents: nil)
            }
            let handle = try FileHandle(forWritingTo: partURL)
            var exceededLimit = false
            var totalBytes = existingOffset
            let reportStepBytes = max(Int64(1), min(Self.progressThrottleBytes, totalPackBytes / 100))
            var lastReportedBytes = existingOffset
            onProgress(baseCompletedBytes + existingOffset)
            var buffer = Data()
            buffer.reserveCapacity(Self.streamBufferBytes)
            do {
                if appendMode {
                    try handle.seekToEnd()
                } else {
                    try handle.truncate(atOffset: 0)
                }
                for try await byte in asyncBytes {
                    totalBytes += 1
                    if totalBytes > Int64(artifact.bytes) {
                        exceededLimit = true
                        throw CocoaError(.fileReadCorruptFile)
                    }
                    buffer.append(byte)
                    if buffer.count >= Self.streamBufferBytes {
                        try Task.checkCancellation()
                        try handle.write(contentsOf: buffer)
                        buffer.removeAll(keepingCapacity: true)
                    }
                    if (totalBytes - lastReportedBytes) >= reportStepBytes {
                        try Task.checkCancellation()
                        lastReportedBytes = totalBytes
                        onProgress(baseCompletedBytes + totalBytes)
                    }
                }
                try Task.checkCancellation()
                if !buffer.isEmpty {
                    try handle.write(contentsOf: buffer)
                    buffer.removeAll(keepingCapacity: true)
                }
                if totalBytes > lastReportedBytes {
                    onProgress(baseCompletedBytes + totalBytes)
                }
                try handle.synchronize()
                try handle.close()
            } catch {
                if !exceededLimit && !buffer.isEmpty {
                    try? handle.write(contentsOf: buffer)
                    try? handle.synchronize()
                }
                try? handle.close()
                if exceededLimit {
                    try? fm.removeItem(at: partURL)
                }
                throw error
            }

            guard totalBytes == Int64(artifact.bytes) else {
                throw URLError(.networkConnectionLost)
            }

            guard try matches(partURL, artifact) else {
                try? fm.removeItem(at: partURL)
                throw CocoaError(.fileReadCorruptFile)
            }
            guard rename(partURL.path, target.path) == 0 else { throw POSIXError(.EIO) }
            return
        }
        throw URLError(.badServerResponse)
    }

    private static func existingRegularFileSize(at url: URL) -> Int64 {
        var freshURL = url
        freshURL.removeAllCachedResourceValues()
        guard FileManager.default.fileExists(atPath: freshURL.path),
              let values = try? freshURL.resourceValues(forKeys: [.fileSizeKey, .isRegularFileKey]),
              values.isRegularFile == true,
              let size = values.fileSize,
              size > 0
        else {
            return 0
        }
        return Int64(size)
    }

    private func matches(_ url: URL, _ artifact: Artifact) throws -> Bool {
        var freshURL = url
        freshURL.removeAllCachedResourceValues()
        guard FileManager.default.fileExists(atPath: freshURL.path) else { return false }
        let values = try freshURL.resourceValues(forKeys: [.fileSizeKey, .isRegularFileKey])
        guard values.isRegularFile == true, values.fileSize == artifact.bytes else { return false }
        let handle = try FileHandle(forReadingFrom: freshURL)
        defer { try? handle.close() }
        var hash = SHA256()
        while let chunk = try handle.read(upToCount: 1 << 20), !chunk.isEmpty { hash.update(data: chunk) }
        return hash.finalize().map { String(format: "%02x", $0) }.joined() == artifact.sha256
    }

    private static func validate(
        _ response: URLResponse,
        allowedStatusCodes: Set<Int>,
        allowInsecureLoopbackForTesting: Bool
    ) throws {
        guard let http = response as? HTTPURLResponse,
              let url = http.url,
              RegionPackPathValidator.isAllowedRemoteURL(url, allowInsecureLoopbackForTesting: allowInsecureLoopbackForTesting),
              allowedStatusCodes.contains(http.statusCode)
        else {
            throw URLError(.badServerResponse)
        }
    }
}
