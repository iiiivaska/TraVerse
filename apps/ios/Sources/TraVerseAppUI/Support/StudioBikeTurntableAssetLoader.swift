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

public final class StudioBikeTurntableFrameLoader<Decoder: StudioBikeFrameDecoding>: NSObject, @unchecked Sendable {
    public typealias Frame = Decoder.Output

    public static var assetRootDir: String { "garage-bikes" }
    public static var manifestAssetPath: String { "garage-bikes/manifest.json" }
    // INVARIANT: Bounded NSCache(12) of 800x480 RGBA frames (~17.6 MiB < 18 MiB RAM) prevents OOM alongside MapLibre Metal.
    public static var defaultFrameCacheCapacity: Int { 12 }
    public static var defaultPrefetchRadius: Int { 2 }
    public static var maxFrameByteCost: Int { 800 * 480 * 4 }

    public let cacheCapacity: Int

    private let assetSource: any StudioBikeAssetSource
    private let decoder: Decoder
    private let nsCache = NSCache<NSString, Frame>()
    private let lock = NSLock()
    private var lruKeys: [String] = []
    private var activeConsumers: Int = 0
    private var profileGeneration: UInt64 = 0
    private var firstGenerationForProfile: UInt64 = 0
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

    public func currentManifestOrNull() -> GarageBikeManifest? {
        lock.lock()
        defer { lock.unlock() }
        return cachedManifestStorage
    }

    public func cachedFrameCount() -> Int {
        lock.lock()
        defer { lock.unlock() }
        pruneEvictedKeysLocked()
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
        lock.withLock {
            activeConsumers = max(0, activeConsumers - 1)
            if activeConsumers == 0 { endProfileSessionLocked() }
            return activeConsumers
        }
    }

    @discardableResult
    public func switchActiveProfile(_ profile: BikeValhallaProfile) -> UInt64 {
        lock.withLock {
            if activeProfile != profile {
                activeProfile = profile
                endProfileSessionLocked()
            }
            return profileGeneration
        }
    }

    public func getCachedFrame(
        profile: BikeValhallaProfile,
        frameIndex: Int,
        frameCount: Int? = nil
    ) -> Frame? {
        let resolvedCount = frameCount ?? currentManifestOrNull()?.frameCount ?? GarageBikeTurntableMath.defaultFrameCount
        let key = Self.frameCacheKey(profile: profile, frameIndex: frameIndex, frameCount: resolvedCount)
        return lock.withLock { cachedFrameLocked(key) }
    }

    private func cachedFrameLocked(_ key: String) -> Frame? {
        guard let frame = nsCache.object(forKey: key as NSString) else {
            lruKeys.removeAll { $0 == key }
            return nil
        }
        touchKeyLocked(key)
        return frame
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
        let generation = expectedGeneration ?? currentProfileGeneration()
        let resolvedCount = frameCount ?? currentManifestOrNull()?.frameCount ?? GarageBikeTurntableMath.defaultFrameCount
        let key = Self.frameCacheKey(profile: profile, frameIndex: frameIndex, frameCount: resolvedCount)
        let lookup = lock.withLock { () -> (valid: Bool, frame: Frame?) in
            guard !Task.isCancelled, generation == profileGeneration,
                  activeProfile == nil || activeProfile == profile else { return (false, nil) }
            return (true, cachedFrameLocked(key))
        }
        guard lookup.valid else { return nil }
        if let frame = lookup.frame { return frame }

        let assetPath = Self.frameAssetPath(profile: profile, frameIndex: frameIndex, frameCount: resolvedCount)
        let source = assetSource
        let localDecoder = decoder

        let decoded = await decodeCoordinator.decodeCoalesced(key: "\(generation)/\(key)") {
            let url = source.assetFileURL(assetPath: assetPath)
            return localDecoder.decode(fileURL: url, fallbackData: source.readAssetData(assetPath: assetPath))
        }

        guard let decoded, !Task.isCancelled else { return nil }
        let cost = max(1, localDecoder.estimatedByteCost(for: decoded))
        return lock.withLock {
            guard !Task.isCancelled, generation == profileGeneration else { return nil }
            if let existing = cachedFrameLocked(key) { return existing }
            if lruKeys.count >= cacheCapacity {
                pruneEvictedKeysLocked()
                if lruKeys.count >= cacheCapacity {
                    nsCache.removeObject(forKey: lruKeys.removeFirst() as NSString)
                }
            }
            nsCache.setObject(decoded, forKey: key as NSString, cost: cost)
            lruKeys.append(key)
            return decoded
        }
    }

    public func prefetchWindow(
        profile: BikeValhallaProfile,
        centerFrameIndex: Int,
        frameCount: Int? = nil,
        radius: Int = StudioBikeTurntableAssetLoader.defaultPrefetchRadius,
        expectedGeneration: UInt64? = nil
    ) async {
        let generation = expectedGeneration ?? currentProfileGeneration()
        let resolvedCount = frameCount ?? currentManifestOrNull()?.frameCount ?? GarageBikeTurntableMath.defaultFrameCount
        let indices = Self.buildPrefetchIndices(centerFrameIndex: centerFrameIndex, frameCount: resolvedCount, radius: radius)
        for idx in indices {
            if Task.isCancelled { return }
            if generation != currentProfileGeneration() {
                return
            }
            _ = await loadFrame(
                profile: profile,
                frameIndex: idx,
                frameCount: resolvedCount,
                expectedGeneration: generation
            )
        }
    }

    public func clearFrames() {
        lock.withLock { clearFramesLocked() }
    }

    func visibleFrameGeneration(for profile: BikeValhallaProfile, since generation: UInt64) -> UInt64? {
        lock.withLock {
            guard activeConsumers > 0, activeProfile == profile,
                  generation >= firstGenerationForProfile else { return nil }
            return profileGeneration
        }
    }

    private func endProfileSessionLocked() {
        clearFramesLocked()
        firstGenerationForProfile = profileGeneration
    }

    private func clearFramesLocked() {
        profileGeneration &+= 1
        lruKeys.removeAll()
        nsCache.removeAllObjects()
    }

    private func pruneEvictedKeysLocked() {
        // NSCache may evict independently. Its delegate could reenter the lock during insertion.
        lruKeys.removeAll { nsCache.object(forKey: $0 as NSString) == nil }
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
