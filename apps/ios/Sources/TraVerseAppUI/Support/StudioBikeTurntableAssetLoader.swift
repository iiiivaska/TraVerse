import CoreGraphics
import Foundation
import ImageIO
import TraVerseAppCore
#if canImport(UIKit)
import UIKit
#endif

public protocol StudioBikeAssetSource: Sendable {
    func assetFileURL(assetPath: String) -> URL?
    func readAssetData(assetPath: String) -> Data?
}

public extension StudioBikeAssetSource {
    func readAssetData(assetPath: String) -> Data? {
        guard let url = assetFileURL(assetPath: assetPath) else { return nil }
        return try? Data(contentsOf: url, options: [.mappedIfSafe])
    }
}

public struct StudioBikeDirectoryAssetSource: StudioBikeAssetSource {
    public let rootDirectoryURL: URL

    public init(rootDirectoryURL: URL) {
        self.rootDirectoryURL = rootDirectoryURL.standardizedFileURL
    }

    public func assetFileURL(assetPath: String) -> URL? {
        let prefix = "\(StudioBikeTurntableAssetLoader.assetRootDir)/"
        guard assetPath.hasPrefix(prefix) else { return nil }
        let relative = String(assetPath.dropFirst(prefix.count))
        guard !relative.isEmpty, !relative.contains("..") else { return nil }
        let candidate = rootDirectoryURL.appendingPathComponent(relative, isDirectory: false).standardizedFileURL
        guard candidate.path.hasPrefix(rootDirectoryURL.path + "/") else { return nil }
        return FileManager.default.isReadableFile(atPath: candidate.path) ? candidate : nil
    }
}

public struct StudioBikeBundleAssetSource: StudioBikeAssetSource {
    private let resolvedRootURL: URL?

    public init(bundle: Bundle = .main) {
        if let bundledRoot = bundle.resourceURL?.appendingPathComponent(
            StudioBikeTurntableAssetLoader.assetRootDir,
            isDirectory: true
        ),
           FileManager.default.isReadableFile(atPath: bundledRoot.appendingPathComponent("manifest.json").path) {
            self.resolvedRootURL = bundledRoot.standardizedFileURL
        } else {
            #if DEBUG
            self.resolvedRootURL = Self.resolveRepoAssetsInDebugWorkingTree()
            #else
            self.resolvedRootURL = nil
            #endif
        }
    }

    public func assetFileURL(assetPath: String) -> URL? {
        guard let resolvedRootURL else { return nil }
        return StudioBikeDirectoryAssetSource(rootDirectoryURL: resolvedRootURL).assetFileURL(assetPath: assetPath)
    }

    #if DEBUG
    public static func resolveRepoAssetsInDebugWorkingTree(
        startingFrom directoryPath: String = FileManager.default.currentDirectoryPath
    ) -> URL? {
        var cursor = URL(fileURLWithPath: directoryPath, isDirectory: true).standardizedFileURL
        for _ in 0..<8 {
            let candidate = cursor
                .appendingPathComponent("assets", isDirectory: true)
                .appendingPathComponent(StudioBikeTurntableAssetLoader.assetRootDir, isDirectory: true)
            if FileManager.default.isReadableFile(atPath: candidate.appendingPathComponent("manifest.json").path) {
                return candidate.standardizedFileURL
            }
            let parent = cursor.deletingLastPathComponent()
            if parent.path == cursor.path { break }
            cursor = parent
        }
        return nil
    }
    #endif
}

public final class StudioBikeDecodedFrame: @unchecked Sendable {
    public let cgImage: CGImage
    public let width: Int
    public let height: Int
    public let byteCost: Int

    public init(cgImage: CGImage) {
        self.cgImage = cgImage
        self.width = cgImage.width
        self.height = cgImage.height
        self.byteCost = max(1, cgImage.width * cgImage.height * 4)
    }
}

public protocol StudioBikeFrameDecoding: Sendable {
    associatedtype Output: AnyObject & Sendable
    func decode(fileURL: URL?, fallbackData: @autoclosure () -> Data?) -> Output?
    func estimatedByteCost(for output: Output) -> Int
}

public struct ImageIOStudioBikeFrameDecoder: StudioBikeFrameDecoding {
    public init() {}

    public func decode(fileURL: URL?, fallbackData: @autoclosure () -> Data?) -> StudioBikeDecodedFrame? {
        let sourceOptions: [CFString: Any] = [kCGImageSourceShouldCache: false]
        let imageSource: CGImageSource?
        if let fileURL {
            imageSource = CGImageSourceCreateWithURL(fileURL as CFURL, sourceOptions as CFDictionary)
        } else if let data = fallbackData(), !data.isEmpty {
            imageSource = CGImageSourceCreateWithData(data as CFData, sourceOptions as CFDictionary)
        } else {
            imageSource = nil
        }
        guard let imageSource, CGImageSourceGetCount(imageSource) > 0 else { return nil }

        // INVARIANT: Force eager RGBA WebP decompression on the background decode queue so SwiftUI main-thread Canvas draw is <1 ms hitch-free.
        let decodeOptions: [CFString: Any] = [
            kCGImageSourceShouldCache: true,
            kCGImageSourceShouldCacheImmediately: true,
        ]
        guard let cgImage = CGImageSourceCreateImageAtIndex(imageSource, 0, decodeOptions as CFDictionary),
              cgImage.width > 0,
              cgImage.height > 0 else {
            return nil
        }
        return StudioBikeDecodedFrame(cgImage: cgImage)
    }

    public func estimatedByteCost(for output: StudioBikeDecodedFrame) -> Int {
        output.byteCost
    }

    public static func inspectAlphaCoverage(_ cgImage: CGImage) -> (hasTransparentPixels: Bool, hasOpaquePixels: Bool)? {
        let w = cgImage.width
        let h = cgImage.height
        guard w > 0, h > 0 else { return nil }
        var rgba = [UInt8](repeating: 0, count: w * h * 4)
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue
        let drawn: Bool = rgba.withUnsafeMutableBytes { rawBuf in
            guard let base = rawBuf.baseAddress,
                  let ctx = CGContext(
                    data: base,
                    width: w,
                    height: h,
                    bitsPerComponent: 8,
                    bytesPerRow: w * 4,
                    space: colorSpace,
                    bitmapInfo: bitmapInfo
                  ) else {
                return false
            }
            ctx.draw(cgImage, in: CGRect(x: 0, y: 0, width: w, height: h))
            return true
        }
        guard drawn else { return nil }

        var sawTransparent = false
        var sawOpaque = false
        let pixelCount = w * h
        for px in stride(from: 0, to: pixelCount, by: 7) {
            let alpha = rgba[px * 4 + 3]
            if alpha <= 4 { sawTransparent = true }
            if alpha >= 240 { sawOpaque = true }
            if sawTransparent && sawOpaque { break }
        }
        return (sawTransparent, sawOpaque)
    }
}

public typealias StudioBikeTurntableAssetLoader = StudioBikeTurntableFrameLoader<ImageIOStudioBikeFrameDecoder>

public final class StudioBikeTurntableFrameLoader<Decoder: StudioBikeFrameDecoding>: NSObject, NSCacheDelegate, @unchecked Sendable {
    public typealias Frame = Decoder.Output

    private final class CacheEntry {
        let key: String
        let token: UInt64
        let profile: BikeValhallaProfile
        let frame: Frame

        init(key: String, token: UInt64, profile: BikeValhallaProfile, frame: Frame) {
            self.key = key
            self.token = token
            self.profile = profile
            self.frame = frame
        }
    }

    public static var assetRootDir: String { "garage-bikes" }
    public static var manifestAssetPath: String { "garage-bikes/manifest.json" }
    // INVARIANT: Bounded NSCache(12) of 800x480 RGBA frames (~17.6 MiB < 18 MiB RAM) prevents OOM alongside MapLibre Metal.
    public static var defaultFrameCacheCapacity: Int { 12 }
    public static var defaultPrefetchRadius: Int { 2 }
    public static var maxFrameByteCost: Int { 800 * 480 * 4 }

    public let cacheCapacity: Int

    private let assetSource: any StudioBikeAssetSource
    private let decoder: Decoder
    private let nsCache = NSCache<NSString, CacheEntry>()
    private let lock = NSLock()
    private var lruKeys: [String] = []
    private var lruTokensByKey: [String: UInt64] = [:]
    private var nextEntryToken: UInt64 = 1
    private var activeConsumers: Int = 0
    private var profileGeneration: UInt64 = 0
    private var activeProfile: BikeValhallaProfile?
    private var cachedManifestStorage: GarageBikeManifest?
    private var manifestLoaded: Bool = false
    private let manifestActor = ManifestLoadCoordinator()
    private let decodeCoordinator = FrameDecodeCoordinator<Frame>()
    #if canImport(UIKit)
    private var memoryWarningObserver: NSObjectProtocol?
    #endif

    public init(
        assetSource: any StudioBikeAssetSource,
        decoder: Decoder,
        cacheCapacity: Int = StudioBikeTurntableAssetLoader.defaultFrameCacheCapacity
    ) {
        let safeCap = max(1, cacheCapacity)
        self.cacheCapacity = safeCap
        self.assetSource = assetSource
        self.decoder = decoder
        super.init()
        nsCache.name = "com.iiiivaska.TraVerse.StudioBikeTurntableCache"
        nsCache.countLimit = safeCap
        nsCache.totalCostLimit = safeCap * Self.maxFrameByteCost
        nsCache.delegate = self

        #if canImport(UIKit)
        memoryWarningObserver = NotificationCenter.default.addObserver(
            forName: UIApplication.didReceiveMemoryWarningNotification,
            object: nil,
            queue: nil
        ) { [weak self] _ in
            self?.clearFrames()
        }
        #endif
    }

    deinit {
        #if canImport(UIKit)
        if let memoryWarningObserver {
            NotificationCenter.default.removeObserver(memoryWarningObserver)
        }
        #endif
    }

    public func cache(_ cache: NSCache<AnyObject, AnyObject>, willEvictObject obj: Any) {
        guard let entry = obj as? CacheEntry else { return }
        lock.lock()
        if lruTokensByKey[entry.key] == entry.token {
            lruTokensByKey.removeValue(forKey: entry.key)
            lruKeys.removeAll { $0 == entry.key }
        }
        lock.unlock()
    }

    public func currentManifestOrNull() -> GarageBikeManifest? {
        lock.lock()
        defer { lock.unlock() }
        return cachedManifestStorage
    }

    public func cachedFrameCount() -> Int {
        lock.lock()
        defer { lock.unlock() }
        return lruKeys.count
    }

    public func nsCacheCountLimit() -> Int {
        nsCache.countLimit
    }

    public func activeConsumerCount() -> Int {
        lock.lock()
        defer { lock.unlock() }
        return activeConsumers
    }

    public func currentProfileGeneration() -> UInt64 {
        lock.lock()
        defer { lock.unlock() }
        return profileGeneration
    }

    @discardableResult
    public func retain() -> Int {
        lock.lock()
        activeConsumers += 1
        let count = activeConsumers
        lock.unlock()
        return count
    }

    @discardableResult
    public func release() -> Int {
        let shouldClear: Bool
        let remaining: Int
        lock.lock()
        activeConsumers = max(0, activeConsumers - 1)
        remaining = activeConsumers
        shouldClear = (remaining == 0)
        lock.unlock()
        if shouldClear {
            clearFrames()
        }
        return remaining
    }

    @discardableResult
    public func switchActiveProfile(_ profile: BikeValhallaProfile) -> UInt64 {
        var keysToEvict: [String] = []
        let generation: UInt64
        lock.lock()
        if activeProfile != profile {
            activeProfile = profile
            profileGeneration &+= 1
            let prefix = "\(GarageBikeProfileKey.fromValhallaProfile(profile).manifestKey)/"
            keysToEvict = lruKeys.filter { !$0.hasPrefix(prefix) }
            for k in keysToEvict {
                lruTokensByKey.removeValue(forKey: k)
            }
            lruKeys.removeAll { !$0.hasPrefix(prefix) }
        }
        generation = profileGeneration
        lock.unlock()

        for key in keysToEvict {
            nsCache.removeObject(forKey: key as NSString)
        }
        return generation
    }

    public func getCachedFrame(
        profile: BikeValhallaProfile,
        frameIndex: Int,
        frameCount: Int? = nil
    ) -> Frame? {
        let resolvedCount = frameCount ?? currentManifestOrNull()?.frameCount ?? GarageBikeTurntableMath.defaultFrameCount
        let key = Self.frameCacheKey(profile: profile, frameIndex: frameIndex, frameCount: resolvedCount)
        guard let entry = nsCache.object(forKey: key as NSString) else {
            lock.lock()
            lruTokensByKey.removeValue(forKey: key)
            lruKeys.removeAll { $0 == key }
            lock.unlock()
            return nil
        }
        lock.lock()
        touchKeyLocked(key)
        lock.unlock()
        return entry.frame
    }

    private func readCachedManifest() -> (loaded: Bool, manifest: GarageBikeManifest?) {
        lock.withLock {
            (manifestLoaded, cachedManifestStorage)
        }
    }

    private func storeCachedManifest(_ parsed: GarageBikeManifest?) {
        lock.withLock {
            cachedManifestStorage = parsed
            manifestLoaded = true
        }
    }

    public func loadManifest() async -> GarageBikeManifest? {
        let cached = readCachedManifest()
        if cached.loaded {
            return cached.manifest
        }

        let source = assetSource
        let parsed = await manifestActor.loadOnce {
            guard let data = source.readAssetData(assetPath: Self.manifestAssetPath) else { return nil }
            return GarageBikeManifest.parseManifestData(data)
        }

        storeCachedManifest(parsed)
        return parsed
    }

    public func loadFrame(
        profile: BikeValhallaProfile,
        frameIndex: Int,
        frameCount: Int? = nil,
        expectedGeneration: UInt64? = nil
    ) async -> Frame? {
        if Task.isCancelled { return nil }
        if let expectedGeneration, expectedGeneration != currentProfileGeneration() {
            return nil
        }
        let resolvedCount = frameCount ?? currentManifestOrNull()?.frameCount ?? GarageBikeTurntableMath.defaultFrameCount
        if let cached = getCachedFrame(profile: profile, frameIndex: frameIndex, frameCount: resolvedCount) {
            return cached
        }

        let key = Self.frameCacheKey(profile: profile, frameIndex: frameIndex, frameCount: resolvedCount)
        let assetPath = Self.frameAssetPath(profile: profile, frameIndex: frameIndex, frameCount: resolvedCount)
        let source = assetSource
        let localDecoder = decoder

        let decoded = await decodeCoordinator.decodeCoalesced(key: key) {
            let url = source.assetFileURL(assetPath: assetPath)
            return localDecoder.decode(fileURL: url, fallbackData: source.readAssetData(assetPath: assetPath))
        }

        guard let decoded else { return nil }
        if Task.isCancelled { return nil }
        guard insertCachedFrame(
            key: key,
            profile: profile,
            frame: decoded,
            expectedGeneration: expectedGeneration
        ) else {
            return nil
        }
        return decoded
    }

    public func prefetchWindow(
        profile: BikeValhallaProfile,
        centerFrameIndex: Int,
        frameCount: Int? = nil,
        radius: Int = StudioBikeTurntableAssetLoader.defaultPrefetchRadius,
        expectedGeneration: UInt64? = nil
    ) async {
        let resolvedCount = frameCount ?? currentManifestOrNull()?.frameCount ?? GarageBikeTurntableMath.defaultFrameCount
        let indices = Self.buildPrefetchIndices(centerFrameIndex: centerFrameIndex, frameCount: resolvedCount, radius: radius)
        for idx in indices {
            if Task.isCancelled { return }
            if let expectedGeneration, expectedGeneration != currentProfileGeneration() {
                return
            }
            _ = await loadFrame(
                profile: profile,
                frameIndex: idx,
                frameCount: resolvedCount,
                expectedGeneration: expectedGeneration
            )
        }
    }

    public func clearFrames() {
        lock.lock()
        lruKeys.removeAll()
        lruTokensByKey.removeAll()
        lock.unlock()
        nsCache.removeAllObjects()
    }

    @discardableResult
    private func insertCachedFrame(
        key: String,
        profile: BikeValhallaProfile,
        frame: Frame,
        expectedGeneration: UInt64?
    ) -> Bool {
        if let existing = nsCache.object(forKey: key as NSString), existing.profile == profile {
            return lock.withLock {
                if let expectedGeneration, expectedGeneration != profileGeneration {
                    return false
                }
                lruTokensByKey[key] = existing.token
                touchKeyLocked(key)
                return true
            }
        }

        let cost = max(1, decoder.estimatedByteCost(for: frame))
        let prepared: (entry: CacheEntry, evictedKeys: [String])? = lock.withLock {
            if let expectedGeneration, expectedGeneration != profileGeneration {
                return nil
            }
            let token = nextEntryToken
            nextEntryToken &+= 1
            let entry = CacheEntry(key: key, token: token, profile: profile, frame: frame)
            lruTokensByKey[key] = token
            touchKeyLocked(key)
            var evictedKeys: [String] = []
            while lruKeys.count > cacheCapacity {
                let oldest = lruKeys.removeFirst()
                if oldest != key {
                    lruTokensByKey.removeValue(forKey: oldest)
                    evictedKeys.append(oldest)
                }
            }
            return (entry, evictedKeys)
        }
        guard let prepared else { return false }

        for evicted in prepared.evictedKeys {
            nsCache.removeObject(forKey: evicted as NSString)
        }
        nsCache.setObject(prepared.entry, forKey: key as NSString, cost: cost)

        if let expectedGeneration {
            let becameStale = lock.withLock { () -> Bool in
                guard expectedGeneration != profileGeneration else { return false }
                if lruTokensByKey[key] == prepared.entry.token {
                    lruTokensByKey.removeValue(forKey: key)
                    lruKeys.removeAll { $0 == key }
                }
                return true
            }
            if becameStale {
                if nsCache.object(forKey: key as NSString) === prepared.entry {
                    nsCache.removeObject(forKey: key as NSString)
                }
                return false
            }
        }
        return true
    }

    private func touchKeyLocked(_ key: String) {
        if let existingIdx = lruKeys.firstIndex(of: key) {
            lruKeys.remove(at: existingIdx)
        }
        lruKeys.append(key)
    }

    public static func frameRelativePath(
        profile: BikeValhallaProfile,
        frameIndex: Int,
        frameCount: Int = GarageBikeTurntableMath.defaultFrameCount
    ) -> String {
        let profileKey = GarageBikeProfileKey.fromValhallaProfile(profile)
        let safeIndex = GarageBikeTurntableMath.normalizeFrameIndex(frameIndex, frameCount: frameCount)
        return String(format: "%@/frame_%02d.webp", profileKey.manifestKey, safeIndex)
    }

    public static func frameAssetPath(
        profile: BikeValhallaProfile,
        frameIndex: Int,
        frameCount: Int = GarageBikeTurntableMath.defaultFrameCount
    ) -> String {
        "\(assetRootDir)/\(frameRelativePath(profile: profile, frameIndex: frameIndex, frameCount: frameCount))"
    }

    public static func frameCacheKey(
        profile: BikeValhallaProfile,
        frameIndex: Int,
        frameCount: Int = GarageBikeTurntableMath.defaultFrameCount
    ) -> String {
        frameRelativePath(profile: profile, frameIndex: frameIndex, frameCount: frameCount)
    }

    public static func buildPrefetchIndices(
        centerFrameIndex: Int,
        frameCount: Int = GarageBikeTurntableMath.defaultFrameCount,
        radius: Int = defaultPrefetchRadius
    ) -> [Int] {
        guard frameCount > 0 else { return [] }
        let safeRadius = max(0, radius)
        var seen = Set<Int>()
        var result: [Int] = []
        result.reserveCapacity(safeRadius * 2 + 1)

        func appendNormalized(_ raw: Int) {
            let norm = GarageBikeTurntableMath.normalizeFrameIndex(raw, frameCount: frameCount)
            if seen.insert(norm).inserted {
                result.append(norm)
            }
        }

        appendNormalized(centerFrameIndex)
        if safeRadius >= 1 {
            for offset in 1...safeRadius {
                appendNormalized(centerFrameIndex + offset)
                appendNormalized(centerFrameIndex - offset)
            }
        }
        return result
    }
}

public extension StudioBikeTurntableFrameLoader where Decoder == ImageIOStudioBikeFrameDecoder {
    static let shared = StudioBikeTurntableFrameLoader(
        assetSource: StudioBikeBundleAssetSource(bundle: .main),
        decoder: ImageIOStudioBikeFrameDecoder(),
        cacheCapacity: StudioBikeTurntableAssetLoader.defaultFrameCacheCapacity
    )
}

private actor ManifestLoadCoordinator {
    private var loaded = false
    private var cached: GarageBikeManifest?

    func loadOnce(_ work: @Sendable @escaping () -> GarageBikeManifest?) async -> GarageBikeManifest? {
        if loaded { return cached }
        let parsed = await Task.detached(priority: .userInitiated) {
            work()
        }.value
        cached = parsed
        loaded = true
        return parsed
    }
}

private actor FrameDecodeCoordinator<Frame: AnyObject & Sendable> {
    private var inFlight: [String: Task<Frame?, Never>] = [:]

    func decodeCoalesced(
        key: String,
        work: @Sendable @escaping () -> Frame?
    ) async -> Frame? {
        if let existing = inFlight[key] {
            return await existing.value
        }
        let task = Task.detached(priority: .userInitiated) {
            work()
        }
        inFlight[key] = task
        let result = await task.value
        inFlight.removeValue(forKey: key)
        return result
    }
}
