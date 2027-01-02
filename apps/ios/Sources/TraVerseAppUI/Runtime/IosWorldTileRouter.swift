import Foundation
import TraVerseAppCore
import zlib
#if canImport(Darwin)
import Darwin
#elseif canImport(Glibc)
import Glibc
#endif
#if canImport(MapLibre) && canImport(UIKit)
@preconcurrency import MapLibre
#endif

public protocol WorldTileRouterSessionPort: Sendable {
    var isClosed: Bool { get }
    func setPacks(_ packs: [NativeWorldPackEntry]) throws -> UInt64
    func getTile(z: UInt8, x: UInt32, y: UInt32) throws -> NativeWorldTileResult
    func generation() throws -> UInt64
    func close()
}

extension NativeWorldTileRouterSession: WorldTileRouterSessionPort {}

public struct MountedIosWorldPack: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let packId: String
    public let displayName: String
    public let canonicalPackDirectory: URL
    public let canonicalPmtilesURL: URL
    public let bbox: RegionPackCatalogBBox
    public let graphEpochId: String
    public let releaseGeneration: UUID?
    public let priorityRank: UInt32
    public let isClippedPoly: Bool

    public init(
        packId: String,
        displayName: String,
        canonicalPackDirectory: URL,
        canonicalPmtilesURL: URL,
        bbox: RegionPackCatalogBBox,
        graphEpochId: String,
        releaseGeneration: UUID?,
        priorityRank: UInt32,
        isClippedPoly: Bool
    ) {
        self.packId = packId
        self.displayName = displayName
        self.canonicalPackDirectory = canonicalPackDirectory
        self.canonicalPmtilesURL = canonicalPmtilesURL
        self.bbox = bbox
        self.graphEpochId = graphEpochId
        self.releaseGeneration = releaseGeneration
        self.priorityRank = priorityRank
        self.isClippedPoly = isClippedPoly
    }

    // INVARIANT: ADR-006 §5.2 — never leak file paths, bboxes, or region names in logs/breadcrumbs.
    public var description: String { "MountedIosWorldPack(<redacted>)" }
    public var debugDescription: String { "MountedIosWorldPack(<redacted>)" }
}

public struct WorldMountedPacksSnapshot: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let generation: UInt64
    public let mountedPacks: [MountedIosWorldPack]

    public var bboxes: [RegionPackCatalogBBox] {
        mountedPacks.map(\.bbox)
    }

    public init(generation: UInt64 = 0, mountedPacks: [MountedIosWorldPack] = []) {
        self.generation = generation
        self.mountedPacks = mountedPacks
    }

    public var description: String {
        "WorldMountedPacksSnapshot(gen=\(generation), count=\(mountedPacks.count))"
    }

    public var debugDescription: String { description }
}

public struct CanonicalPackBasemapInfo: Equatable, Sendable {
    public let packId: String
    public let canonicalPackDirectory: URL
    public let activePmtilesURL: URL
    public let releaseGeneration: UUID?
    public let fileSize: UInt64
    public let mtimeSeconds: Int64
    public let mtimeNanoseconds: Int64
}

public enum IosWorldPackPathCanonicalizer {
    public static func canonicalizeActiveBasemap(
        regionPacksRoot: URL,
        packId: String,
        createGenerationLinkIfNeeded: Bool = true
    ) -> CanonicalPackBasemapInfo? {
        guard RegionPackPathValidator.isValidPackID(packId) else { return nil }
        let canonicalRoot = regionPacksRoot.resolvingSymlinksInPath().standardizedFileURL
        let rawPackDir = canonicalRoot.appendingPathComponent(packId, isDirectory: true)

        var dirStat = stat()
        guard lstat(rawPackDir.path, &dirStat) == 0,
              (dirStat.st_mode & mode_t(S_IFMT)) == mode_t(S_IFDIR) else {
            return nil
        }

        let canonicalPackDir = rawPackDir.resolvingSymlinksInPath().standardizedFileURL
        guard canonicalPackDir.lastPathComponent == packId,
              canonicalPackDir.deletingLastPathComponent().path == canonicalRoot.path else {
            return nil
        }

        let rawBasemap = canonicalPackDir.appendingPathComponent("basemap.pmtiles")
        var baseStat = stat()
        guard lstat(rawBasemap.path, &baseStat) == 0,
              (baseStat.st_mode & mode_t(S_IFMT)) == mode_t(S_IFREG),
              baseStat.st_size > 0 else {
            return nil
        }
        let canonicalBasemap = rawBasemap.resolvingSymlinksInPath().standardizedFileURL
        guard canonicalBasemap.lastPathComponent == "basemap.pmtiles",
              canonicalBasemap.deletingLastPathComponent().path == canonicalPackDir.path else {
            return nil
        }

        let release = try? InstalledPackRelease.read(canonicalPackDir)
        var activeURL = canonicalBasemap
        var activeStat = baseStat

        if let release {
            let genFilename = ".basemap-\(release.generation.uuidString).pmtiles"
            let genURL = canonicalPackDir.appendingPathComponent(genFilename)
            let fm = FileManager.default
            if createGenerationLinkIfNeeded && !fm.fileExists(atPath: genURL.path) {
                try? fm.linkItem(at: canonicalBasemap, to: genURL)
            }
            var genStat = stat()
            if lstat(genURL.path, &genStat) == 0 {
                // Reject symlinks or inode mismatch on generation-pinned basemap file.
                guard (genStat.st_mode & mode_t(S_IFMT)) == mode_t(S_IFREG),
                      genStat.st_size > 0,
                      genStat.st_dev == baseStat.st_dev,
                      genStat.st_ino == baseStat.st_ino else {
                    return nil
                }
                let canonicalGen = genURL.resolvingSymlinksInPath().standardizedFileURL
                guard canonicalGen.lastPathComponent == genFilename,
                      canonicalGen.deletingLastPathComponent().path == canonicalPackDir.path else {
                    return nil
                }
                activeURL = canonicalGen
                activeStat = genStat
            }
        }

        #if canImport(Darwin)
        let mtimeSec = Int64(activeStat.st_mtimespec.tv_sec)
        let mtimeNsec = Int64(activeStat.st_mtimespec.tv_nsec)
        #else
        let mtimeSec = Int64(activeStat.st_mtim.tv_sec)
        let mtimeNsec = Int64(activeStat.st_mtim.tv_nsec)
        #endif

        return CanonicalPackBasemapInfo(
            packId: packId,
            canonicalPackDirectory: canonicalPackDir,
            activePmtilesURL: activeURL,
            releaseGeneration: release?.generation,
            fileSize: UInt64(max(0, activeStat.st_size)),
            mtimeSeconds: mtimeSec,
            mtimeNanoseconds: mtimeNsec
        )
    }
}

public enum IosWorldTileMapLibreBootstrap {
    private final class State: @unchecked Sendable {
        private let lock = NSLock()
        private var installed = false

        func installIfNeeded() -> Bool {
            lock.withLock {
                guard !installed else { return false }
                installed = true
                #if canImport(MapLibre) && canImport(UIKit)
                // INVARIANT: ADR-0009 §1.1 — assign ephemeral URLSessionConfiguration before MLNOfflineStorage or any MLNMapView/MLNMapSnapshotter init.
                MLNNetworkConfiguration.sharedManager.sessionConfiguration = IosWorldTileMapLibreBootstrap.makeSessionConfiguration()
                MLNOfflineStorage.shared.setMaximumAmbientCacheSize(0, withCompletionHandler: { _ in })
                #endif
                return true
            }
        }

        var isInstalled: Bool {
            lock.withLock { installed }
        }
    }

    private static let state = State()

    public static func makeSessionConfiguration() -> URLSessionConfiguration {
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        config.httpCookieStorage = nil
        config.urlCredentialStorage = nil
        config.protocolClasses = [TraVerseWorldTileURLProtocol.self]
        return config
    }

    @discardableResult
    public static func install() -> Bool {
        state.installIfNeeded()
    }

    public static var isInstalled: Bool {
        state.isInstalled
    }
}

public final class IosWorldTileRouterCoordinator: @unchecked Sendable {
    private struct ManifestMetadata: Decodable {
        struct BBox: Decodable {
            let min_lon: Double
            let min_lat: Double
            let max_lon: Double
            let max_lat: Double
        }
        let pack_id: String?
        let display_name: String?
        let graph_epoch_id: String?
        let is_clipped_poly: Bool?
        let bbox: BBox?
    }

    private struct Candidate {
        let packId: String
        let displayName: String
        let canonicalPackDirectory: URL
        let canonicalPmtilesURL: URL
        let bbox: RegionPackCatalogBBox
        let graphEpochId: String
        let releaseGeneration: UUID?
        let manifestClippedPoly: Bool
        let signaturePart: String
    }

    private let regionPacksRoot: URL
    private let rwLock: UnsafeMutablePointer<pthread_rwlock_t>
    private let session: (any WorldTileRouterSessionPort)?
    private let bindGlobalProtocol: Bool
    private var catalogEntriesById: [String: RegionPackCatalogEntry] = [:]
    private var isClosedFlag = false
    private var readsEnabled = false
    private var lastSetPacksSucceeded: Bool
    private var syntheticGeneration: UInt64 = 0
    private var lastSignature: [String]?
    private var currentSnapshot = WorldMountedPacksSnapshot()

    public init(
        regionPacksRoot: URL,
        session: (any WorldTileRouterSessionPort)?,
        catalogEntries: [RegionPackCatalogEntry] = [],
        bindGlobalProtocol: Bool = true
    ) {
        self.regionPacksRoot = regionPacksRoot.resolvingSymlinksInPath().standardizedFileURL
        self.session = session
        self.bindGlobalProtocol = bindGlobalProtocol
        self.lastSetPacksSucceeded = (session != nil)
        let ptr = UnsafeMutablePointer<pthread_rwlock_t>.allocate(capacity: 1)
        pthread_rwlock_init(ptr, nil)
        self.rwLock = ptr
        for entry in catalogEntries {
            self.catalogEntriesById[entry.packId] = entry
        }
        if bindGlobalProtocol && session != nil {
            TraVerseWorldTileURLProtocol.bindActiveCoordinator(self)
        }
        _ = refreshFromDisk(force: true)
    }

    deinit {
        close()
        pthread_rwlock_destroy(rwLock)
        rwLock.deallocate()
    }

    public var isHealthy: Bool {
        pthread_rwlock_rdlock(rwLock)
        defer { pthread_rwlock_unlock(rwLock) }
        guard !isClosedFlag, let session, !session.isClosed else { return false }
        return lastSetPacksSucceeded
    }

    public var snapshot: WorldMountedPacksSnapshot {
        pthread_rwlock_rdlock(rwLock)
        defer { pthread_rwlock_unlock(rwLock) }
        return currentSnapshot
    }

    public var currentGeneration: UInt64 {
        pthread_rwlock_rdlock(rwLock)
        defer { pthread_rwlock_unlock(rwLock) }
        return currentSnapshot.generation
    }

    public func updateCatalogEntries(_ entries: [RegionPackCatalogEntry]) {
        pthread_rwlock_wrlock(rwLock)
        defer { pthread_rwlock_unlock(rwLock) }
        var map: [String: RegionPackCatalogEntry] = [:]
        map.reserveCapacity(entries.count)
        for entry in entries {
            map[entry.packId] = entry
        }
        catalogEntriesById = map
    }

    public func getTile(z: UInt8, x: UInt32, y: UInt32) -> NativeWorldTileResult {
        pthread_rwlock_rdlock(rwLock)
        defer { pthread_rwlock_unlock(rwLock) }
        guard readsEnabled, !isClosedFlag, let session, !session.isClosed else {
            return NativeWorldTileResult(status: .notFound)
        }
        do {
            return try session.getTile(z: z, x: x, y: y)
        } catch {
            return NativeWorldTileResult(status: .notFound)
        }
    }

    @discardableResult
    public func refreshFromDisk(
        force: Bool = false,
        catalogEntries: [RegionPackCatalogEntry]? = nil
    ) -> WorldMountedPacksSnapshot {
        pthread_rwlock_wrlock(rwLock)
        defer { pthread_rwlock_unlock(rwLock) }

        if let catalogEntries {
            var map: [String: RegionPackCatalogEntry] = [:]
            map.reserveCapacity(catalogEntries.count)
            for entry in catalogEntries {
                map[entry.packId] = entry
            }
            catalogEntriesById = map
        }

        guard !isClosedFlag else { return currentSnapshot }
        readsEnabled = false

        let discoveredDirs = LiveMapLibreViewportProvider
            .installedPackDirectories(in: regionPacksRoot)
            .sorted { $0.lastPathComponent < $1.lastPathComponent }

        var candidates: [Candidate] = []
        candidates.reserveCapacity(discoveredDirs.count)

        for dir in discoveredDirs {
            let packId = dir.lastPathComponent
            guard let info = IosWorldPackPathCanonicalizer.canonicalizeActiveBasemap(
                regionPacksRoot: regionPacksRoot,
                packId: packId,
                createGenerationLinkIfNeeded: true
            ) else {
                continue
            }
            let catalogEntry = catalogEntriesById[packId]
            let meta = Self.readManifestMetadata(at: info.canonicalPackDirectory)
            let manifestBBox = meta?.bbox.map {
                RegionPackCatalogBBox(minLon: $0.min_lon, minLat: $0.min_lat, maxLon: $0.max_lon, maxLat: $0.max_lat)
            }
            guard let bbox = manifestBBox ?? catalogEntry?.bbox else { continue }
            guard (try? bbox.validate()) != nil else { continue }

            let resolvedDisplayName = RegionPackDisplayNameResolver.localizedName(
                packId: packId,
                fallback: meta?.display_name ?? catalogEntry?.displayName
            )
            let genPart = info.releaseGeneration?.uuidString ?? "legacy"
            let sig = "\(packId):\(genPart):\(info.fileSize):\(info.mtimeSeconds).\(info.mtimeNanoseconds):\(bbox.minLon),\(bbox.minLat),\(bbox.maxLon),\(bbox.maxLat)"

            candidates.append(
                Candidate(
                    packId: packId,
                    displayName: resolvedDisplayName,
                    canonicalPackDirectory: info.canonicalPackDirectory,
                    canonicalPmtilesURL: info.activePmtilesURL,
                    bbox: bbox,
                    graphEpochId: meta?.graph_epoch_id ?? catalogEntry?.epoch ?? "epoch-default",
                    releaseGeneration: info.releaseGeneration,
                    manifestClippedPoly: meta?.is_clipped_poly == true,
                    signaturePart: sig
                )
            )
        }

        let signature = candidates.map(\.signaturePart)
        if !force && signature == lastSignature {
            readsEnabled = !currentSnapshot.mountedPacks.isEmpty && lastSetPacksSucceeded
            return currentSnapshot
        }

        lastSignature = nil
        let withdrawn = currentSnapshot.mountedPacks.contains { previous in
            !candidates.contains { $0.canonicalPmtilesURL == previous.canonicalPmtilesURL }
        }
        if withdrawn {
            currentSnapshot = WorldMountedPacksSnapshot(generation: currentSnapshot.generation, mountedPacks: [])
        }

        var mounted: [MountedIosWorldPack] = []
        mounted.reserveCapacity(candidates.count)
        var nativeEntries: [NativeWorldPackEntry] = []
        nativeEntries.reserveCapacity(candidates.count)

        for c in candidates {
            let hasPartialSiblingOverlap = candidates.contains { other in
                other.packId != c.packId
                    && Self.bboxesIntersect(c.bbox, other.bbox)
                    && !Self.bboxContains(outer: c.bbox, inner: other.bbox)
                    && !Self.bboxContains(outer: other.bbox, inner: c.bbox)
            }
            let isClipped = c.manifestClippedPoly || hasPartialSiblingOverlap
            let area = max(RegionPackCatalogSelector.bboxArea(of: c.bbox), 1e-6)
            // INVARIANT: world_tile_router.cpp sorts higher priority_rank first so smaller-area city packs beat outer oblast packs.
            let rawRank = Int((10_000.0 / (1.0 + area * 10.0)).rounded())
            let rank = UInt32(min(max(rawRank, 1), 10_000))

            mounted.append(
                MountedIosWorldPack(
                    packId: c.packId,
                    displayName: c.displayName,
                    canonicalPackDirectory: c.canonicalPackDirectory,
                    canonicalPmtilesURL: c.canonicalPmtilesURL,
                    bbox: c.bbox,
                    graphEpochId: c.graphEpochId,
                    releaseGeneration: c.releaseGeneration,
                    priorityRank: rank,
                    isClippedPoly: isClipped
                )
            )
            nativeEntries.append(
                NativeWorldPackEntry(
                    packId: c.packId,
                    basemapPmtilesPath: c.canonicalPmtilesURL.path,
                    minLon: c.bbox.minLon,
                    minLat: c.bbox.minLat,
                    maxLon: c.bbox.maxLon,
                    maxLat: c.bbox.maxLat,
                    priorityRank: rank,
                    isClippedPoly: isClipped,
                    isWorldBase: false
                )
            )
        }

        let nextGeneration: UInt64
        if let session, !session.isClosed {
            do {
                let nativeGen = try session.setPacks(nativeEntries)
                guard nativeGen > 0 else {
                    lastSetPacksSucceeded = false
                    readsEnabled = false
                    return currentSnapshot
                }
                lastSetPacksSucceeded = true
                if bindGlobalProtocol {
                    TraVerseWorldTileURLProtocol.bindActiveCoordinator(self)
                }
                nextGeneration = nativeGen
            } catch {
                lastSetPacksSucceeded = false
                readsEnabled = false
                return currentSnapshot
            }
        } else {
            lastSetPacksSucceeded = false
            syntheticGeneration &+= 1
            nextGeneration = max(1, syntheticGeneration)
        }

        let nextSnapshot = WorldMountedPacksSnapshot(
            generation: max(1, nextGeneration),
            mountedPacks: mounted
        )
        currentSnapshot = nextSnapshot
        lastSignature = signature
        readsEnabled = !mounted.isEmpty && lastSetPacksSucceeded
        return nextSnapshot
    }

    public func close() {
        pthread_rwlock_wrlock(rwLock)
        defer { pthread_rwlock_unlock(rwLock) }
        guard !isClosedFlag else { return }
        isClosedFlag = true
        readsEnabled = false
        lastSetPacksSucceeded = false
        if bindGlobalProtocol {
            TraVerseWorldTileURLProtocol.unbindCoordinator(self)
        }
        session?.close()
    }

    private static func readManifestMetadata(at packDirectory: URL) -> ManifestMetadata? {
        let manifestURL = packDirectory.appendingPathComponent("manifest.json")
        guard (try? manifestURL.resourceValues(forKeys: [.isSymbolicLinkKey]).isSymbolicLink) == false,
              let size = try? manifestURL.resourceValues(forKeys: [.fileSizeKey]).fileSize,
              size > 0, size <= RegionPackCatalogClient.maxCatalogBytes,
              let data = try? Data(contentsOf: manifestURL) else {
            return nil
        }
        return try? JSONDecoder().decode(ManifestMetadata.self, from: data)
    }

    public static func bboxesIntersect(_ a: RegionPackCatalogBBox, _ b: RegionPackCatalogBBox) -> Bool {
        a.minLon < b.maxLon && a.maxLon > b.minLon
            && a.minLat < b.maxLat && a.maxLat > b.minLat
    }

    public static func bboxContains(outer: RegionPackCatalogBBox, inner: RegionPackCatalogBBox) -> Bool {
        inner.minLon >= outer.minLon && inner.maxLon <= outer.maxLon
            && inner.minLat >= outer.minLat && inner.maxLat <= outer.maxLat
    }
}

public final class TraVerseWorldTileURLProtocol: URLProtocol, @unchecked Sendable {
    public static let virtualScheme = "tv-world"
    // INVARIANT: ADR-0009 Trap A — numeric IPv4 literal avoids per-tile SCNetworkReachabilityCreateWithName mDNS IPC.
    public static let virtualHost = "127.0.0.1"
    public static let maxDecompressedTileBytes = 16 * 1024 * 1024
    public static let maxZoom = 16
    public static let noStoreCacheControl = "no-store, max-age=0"

    private final class Registry: @unchecked Sendable {
        private let lock = NSLock()
        private weak var activeCoordinator: IosWorldTileRouterCoordinator?
        private var interceptedCount: Int64 = 0
        private var blockedExternalCount: Int64 = 0

        let workerQueue: OperationQueue = {
            let queue = OperationQueue()
            queue.name = "com.traverse.world-tile-urlprotocol"
            queue.qualityOfService = .userInitiated
            queue.maxConcurrentOperationCount = 4
            return queue
        }()

        func bind(_ coordinator: IosWorldTileRouterCoordinator) {
            lock.withLock { activeCoordinator = coordinator }
        }

        func unbind(_ coordinator: IosWorldTileRouterCoordinator) {
            lock.withLock {
                if activeCoordinator === coordinator {
                    activeCoordinator = nil
                }
            }
        }

        func currentCoordinator() -> IosWorldTileRouterCoordinator? {
            lock.withLock { activeCoordinator }
        }

        func incrementIntercepted() {
            lock.withLock { interceptedCount &+= 1 }
        }

        func incrementBlockedExternal() {
            lock.withLock { blockedExternalCount &+= 1 }
        }

        var interceptedRequests: Int64 {
            lock.withLock { interceptedCount }
        }

        var blockedExternalRequests: Int64 {
            lock.withLock { blockedExternalCount }
        }

        func resetDiagnostics() {
            lock.withLock {
                interceptedCount = 0
                blockedExternalCount = 0
            }
        }
    }

    private static let registry = Registry()

    private let stateLock = NSLock()
    // Serializes URLProtocolClient delivery against stopLoading() without blocking tile read/gunzip; recursive for re-entrant stopLoading().
    private let deliveryLock = NSRecursiveLock()
    private var isStopped = false
    private var pendingOperation: Operation?

    internal var hasPendingOperationForTesting: Bool {
        stateLock.withLock { pendingOperation != nil }
    }

    public static var interceptedRequestCount: Int64 {
        registry.interceptedRequests
    }

    public static var blockedExternalRequestCount: Int64 {
        registry.blockedExternalRequests
    }

    public static func resetDiagnosticsForTesting() {
        registry.resetDiagnostics()
    }

    public static func bindActiveCoordinator(_ coordinator: IosWorldTileRouterCoordinator) {
        registry.bind(coordinator)
    }

    public static func unbindCoordinator(_ coordinator: IosWorldTileRouterCoordinator) {
        registry.unbind(coordinator)
    }

    public static func tileJsonURL(generation: UInt64) -> URL {
        let safeGen = max(1, generation)
        return URL(string: "\(virtualScheme)://\(virtualHost)/v\(safeGen)/tilejson.json")!
    }

    public static func tileURLTemplate(generation: UInt64) -> String {
        let safeGen = max(1, generation)
        return "\(virtualScheme)://\(virtualHost)/v\(safeGen)/tiles/{z}/{x}/{y}.pbf"
    }

    public static func tileJsonPayload(generation: UInt64) -> Data {
        let safeGen = max(1, generation)
        let template = tileURLTemplate(generation: safeGen)
        let json = """
        {"tilejson":"2.2.0","name":"TraVerse World","tiles":["\(template)"],"minzoom":0,"maxzoom":14}
        """
        return Data(json.utf8)
    }

    public static func hasGzipMagic(_ data: Data) -> Bool {
        data.starts(with: [0x1F, 0x8B])
    }

    // INVARIANT: ADR-0009 Trap C — CFNetwork does not auto-gunzip custom URLProtocol payloads before MapLibre protozero decode.
    public static func gunzipBounded(
        _ data: Data,
        maxBytes: Int = maxDecompressedTileBytes
    ) -> Data? {
        guard data.count >= 10, maxBytes > 0, data.count <= Int(UInt32.max) else {
            return nil
        }
        var stream = z_stream()
        let initCode = inflateInit2_(
            &stream,
            16 + MAX_WBITS,
            ZLIB_VERSION,
            Int32(MemoryLayout<z_stream>.size)
        )
        guard initCode == Z_OK else { return nil }
        defer { inflateEnd(&stream) }

        var output = Data()
        output.reserveCapacity(min(data.count * 3, min(maxBytes, 65_536)))
        let chunkSize = 16_384
        var chunk = [Bytef](repeating: 0, count: chunkSize)

        return data.withUnsafeBytes { rawIn -> Data? in
            guard let baseIn = rawIn.bindMemory(to: Bytef.self).baseAddress else { return nil }
            stream.next_in = UnsafeMutablePointer(mutating: baseIn)
            stream.avail_in = uInt(data.count)

            while true {
                let status: Int32 = chunk.withUnsafeMutableBufferPointer { outBuf in
                    stream.next_out = outBuf.baseAddress
                    stream.avail_out = uInt(chunkSize)
                    return inflate(&stream, Z_NO_FLUSH)
                }
                let produced = chunkSize - Int(stream.avail_out)
                if produced > 0 {
                    if output.count + produced > maxBytes {
                        return nil
                    }
                    output.append(contentsOf: chunk.prefix(produced))
                }
                if status == Z_STREAM_END {
                    return output
                }
                if status != Z_OK {
                    return nil
                }
                if produced == 0 && stream.avail_in == 0 {
                    return nil
                }
            }
        }
    }

    public override class func canInit(with request: URLRequest) -> Bool {
        guard let scheme = request.url?.scheme?.lowercased() else { return false }
        return scheme == virtualScheme || scheme == "http" || scheme == "https"
    }

    public override class func canonicalRequest(for request: URLRequest) -> URLRequest {
        request
    }

    public override func startLoading() {
        let capturedRequest = request
        let coordinator = Self.registry.currentCoordinator()

        let operation = BlockOperation { [weak self] in
            guard let self else { return }
            defer {
                self.stateLock.withLock {
                    self.pendingOperation = nil
                }
            }
            let stoppedBefore = self.stateLock.withLock { self.isStopped }
            guard !stoppedBefore else { return }

            let result = Self.buildResponse(for: capturedRequest, coordinator: coordinator)

            // INVARIANT: Hold deliveryLock across final isStopped check + all URLProtocolClient callbacks so stopLoading() never returns while callbacks are in flight.
            self.deliveryLock.withLock {
                let stoppedNow = self.stateLock.withLock { self.isStopped }
                guard !stoppedNow else { return }
                self.client?.urlProtocol(self, didReceive: result.response, cacheStoragePolicy: .notAllowed)
                if !result.body.isEmpty {
                    self.client?.urlProtocol(self, didLoad: result.body)
                }
                self.client?.urlProtocolDidFinishLoading(self)
            }
        }

        let alreadyStopped: Bool = stateLock.withLock {
            if isStopped { return true }
            pendingOperation = operation
            return false
        }
        guard !alreadyStopped else { return }
        Self.registry.workerQueue.addOperation(operation)
    }

    public override func stopLoading() {
        let op: Operation? = deliveryLock.withLock {
            stateLock.withLock {
                isStopped = true
                let current = pendingOperation
                pendingOperation = nil
                return current
            }
        }
        op?.cancel()
    }

    private enum ParsedRoute {
        case tileJson(generation: UInt64)
        case vectorTile(generation: UInt64, z: UInt8, x: UInt32, y: UInt32)
    }

    private static func isAllowedVirtualAuthority(_ url: URL) -> Bool {
        url.scheme?.lowercased() == virtualScheme
            && url.host == virtualHost
            && url.port == nil
            && url.user == nil
            && url.password == nil
    }

    private static func parseStrictAsciiUInt64(_ raw: Substring) -> UInt64? {
        let bytes = raw.utf8
        guard !bytes.isEmpty else { return nil }
        if bytes.count > 1 && bytes.first == UInt8(ascii: "0") {
            return nil
        }
        var value: UInt64 = 0
        for byte in bytes {
            guard byte >= UInt8(ascii: "0") && byte <= UInt8(ascii: "9") else {
                return nil
            }
            let digit = UInt64(byte - UInt8(ascii: "0"))
            let (mul, overflow1) = value.multipliedReportingOverflow(by: 10)
            if overflow1 { return nil }
            let (sum, overflow2) = mul.addingReportingOverflow(digit)
            if overflow2 { return nil }
            value = sum
        }
        return value
    }

    private static func parseRoute(_ url: URL) -> ParsedRoute? {
        guard let components = URLComponents(url: url, resolvingAgainstBaseURL: false) else {
            return nil
        }
        // Reject any query (?...), fragment (#...), percent-encoding (%...), double slashes (//), or trailing slash (/).
        guard components.percentEncodedQuery == nil,
              components.percentEncodedFragment == nil else {
            return nil
        }
        let rawPath = components.percentEncodedPath
        guard rawPath.hasPrefix("/"),
              !rawPath.hasSuffix("/"),
              !rawPath.contains("//"),
              !rawPath.contains("%") else {
            return nil
        }
        let segments = rawPath.dropFirst().split(separator: "/", omittingEmptySubsequences: false)
        guard let first = segments.first,
              first.hasPrefix("v"),
              let generation = parseStrictAsciiUInt64(first.dropFirst()),
              generation >= 1 else {
            return nil
        }

        if segments.count == 2 && segments[1] == "tilejson.json" {
            return .tileJson(generation: generation)
        }

        if segments.count == 5 && segments[1] == "tiles" {
            let yRaw = segments[4]
            guard yRaw.hasSuffix(".pbf"),
                  let z64 = parseStrictAsciiUInt64(segments[2]),
                  let x64 = parseStrictAsciiUInt64(segments[3]),
                  let y64 = parseStrictAsciiUInt64(yRaw.dropLast(4)),
                  z64 <= UInt64(maxZoom) else {
                return nil
            }
            let maxCoord = UInt64(1) << z64
            guard x64 < maxCoord, y64 < maxCoord else {
                return nil
            }
            return .vectorTile(generation: generation, z: UInt8(z64), x: UInt32(x64), y: UInt32(y64))
        }

        return nil
    }

    private static func makeHTTPResponse(
        url: URL,
        statusCode: Int,
        contentType: String? = nil
    ) -> HTTPURLResponse {
        var headers = ["Cache-Control": noStoreCacheControl]
        if let contentType {
            headers["Content-Type"] = contentType
        }
        return HTTPURLResponse(
            url: url,
            statusCode: statusCode,
            httpVersion: "HTTP/1.1",
            headerFields: headers
        ) ?? HTTPURLResponse(
            url: URL(string: "\(virtualScheme)://\(virtualHost)/")!,
            statusCode: statusCode,
            httpVersion: "HTTP/1.1",
            headerFields: headers
        )!
    }

    internal static func buildResponse(
        for request: URLRequest,
        coordinator: IosWorldTileRouterCoordinator?
    ) -> (response: HTTPURLResponse, body: Data) {
        let fallbackURL = URL(string: "\(virtualScheme)://\(virtualHost)/")!
        guard let url = request.url else {
            return (makeHTTPResponse(url: fallbackURL, statusCode: 400), Data())
        }

        let method = (request.httpMethod ?? "GET").uppercased()
        guard (method == "GET" || method == "HEAD"), isAllowedVirtualAuthority(url) else {
            registry.incrementBlockedExternal()
            return (makeHTTPResponse(url: url, statusCode: 403), Data())
        }

        guard let route = parseRoute(url) else {
            return (makeHTTPResponse(url: url, statusCode: 400), Data())
        }

        registry.incrementIntercepted()

        switch route {
        case .tileJson(let generation):
            let payload = method == "HEAD" ? Data() : tileJsonPayload(generation: generation)
            return (
                makeHTTPResponse(url: url, statusCode: 200, contentType: "application/json"),
                payload
            )

        case .vectorTile(let generation, let z, let x, let y):
            guard let coordinator, coordinator.currentGeneration == generation else {
                return (makeHTTPResponse(url: url, statusCode: 204), Data())
            }
            let tileResult = coordinator.getTile(z: z, x: x, y: y)
            switch tileResult.status {
            case .ok:
                guard let rawBytes = tileResult.data, !rawBytes.isEmpty else {
                    return (makeHTTPResponse(url: url, statusCode: 204), Data())
                }
                let mvtBytes: Data
                if tileResult.isGzipped || hasGzipMagic(rawBytes) {
                    guard let inflated = gunzipBounded(rawBytes, maxBytes: maxDecompressedTileBytes),
                          !inflated.isEmpty else {
                        return (makeHTTPResponse(url: url, statusCode: 204), Data())
                    }
                    mvtBytes = inflated
                } else {
                    mvtBytes = rawBytes
                }
                return (
                    makeHTTPResponse(url: url, statusCode: 200, contentType: "application/x-protobuf"),
                    method == "HEAD" ? Data() : mvtBytes
                )

            case .notFound:
                return (makeHTTPResponse(url: url, statusCode: 204), Data())

            case .invalidArg:
                return (makeHTTPResponse(url: url, statusCode: 400), Data())

            case .ioError, .corrupt, .outOfMemory:
                return (makeHTTPResponse(url: url, statusCode: 204), Data())
            }
        }
    }
}
