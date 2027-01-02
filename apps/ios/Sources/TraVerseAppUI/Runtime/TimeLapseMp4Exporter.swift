import AVFoundation
import CoreGraphics
import CoreImage
import CoreText
import CoreVideo
#if canImport(Darwin)
import Darwin
#endif
import Foundation
import MapFogEngine
import TraVerseAppCore
import TraVerseDesignSystem
#if canImport(UIKit)
import UIKit
#endif
#if canImport(MapLibre) && canImport(UIKit)
import MapLibre
#endif

// MARK: - Ephemeral On-Device Share Storage (Caches/TraVerseShareTemp/, Excluded from iCloud Backup)

public struct TraVerseShareTempScope: Equatable, Sendable {
    public let baseDirectory: URL?
    public let ownerId: String

    public init(
        baseDirectory: URL? = nil,
        ownerId: String = UUID().uuidString.lowercased()
    ) {
        self.baseDirectory = baseDirectory
        self.ownerId = ownerId
    }

    public static let `default` = TraVerseShareTempScope(baseDirectory: nil, ownerId: "default")

    public func directory(fileManager: FileManager = .default) -> URL {
        TraVerseShareTempStorage.shareTempDirectory(baseDirectory: baseDirectory, fileManager: fileManager)
    }

    public func cleanupExportedFile(at url: URL?, fileManager: FileManager = .default) {
        TraVerseShareTempStorage.cleanupExportedFile(at: url, baseDirectory: baseDirectory, fileManager: fileManager)
    }

    public func purgeAll(fileManager: FileManager = .default) {
        TraVerseShareTempStorage.purgeAll(baseDirectory: baseDirectory, fileManager: fileManager)
    }
}

public enum TraVerseShareTempStorage {
    public static let directoryName = "TraVerseShareTemp"
    internal static let activeLockFileName = ".active.lock"
    internal static let freshStagingGraceIntervalSeconds: TimeInterval = 5.0

    private final class ActiveExportRegistry: @unchecked Sendable {
        private let lock = NSLock()
        private var leasesByToken: [UUID: Set<String>] = [:]
        private var refCountByPath: [String: Int] = [:]

        func register(paths: Set<String>) -> UUID {
            let token = UUID()
            lock.lock()
            leasesByToken[token] = paths
            for path in paths {
                refCountByPath[path, default: 0] += 1
            }
            lock.unlock()
            return token
        }

        func unregister(token: UUID) {
            lock.lock()
            if let paths = leasesByToken.removeValue(forKey: token) {
                for path in paths {
                    let next = (refCountByPath[path] ?? 1) - 1
                    if next <= 0 {
                        refCountByPath.removeValue(forKey: path)
                    } else {
                        refCountByPath[path] = next
                    }
                }
            }
            lock.unlock()
        }

        func isActive(paths: Set<String>) -> Bool {
            lock.lock()
            defer { lock.unlock() }
            for path in paths {
                if (refCountByPath[path] ?? 0) > 0 {
                    return true
                }
            }
            return false
        }
    }

    internal final class ActiveExportLease: @unchecked Sendable {
        private let lock = NSLock()
        private var ended = false
        private let token: UUID
        private let stagingDirectory: URL
        private var lockFileDescriptor: Int32

        fileprivate init(token: UUID, stagingDirectory: URL, lockFileDescriptor: Int32) {
            self.token = token
            self.stagingDirectory = stagingDirectory
            self.lockFileDescriptor = lockFileDescriptor
        }

        func end(removeStagingDirectory: Bool = true, fileManager: FileManager = .default) {
            lock.lock()
            if ended {
                lock.unlock()
                return
            }
            ended = true
            let fd = lockFileDescriptor
            lockFileDescriptor = -1
            lock.unlock()

            #if canImport(Darwin)
            if fd >= 0 {
                _ = flock(fd, LOCK_UN)
                _ = close(fd)
            }
            #endif
            if removeStagingDirectory, fileManager.fileExists(atPath: stagingDirectory.path) {
                try? fileManager.removeItem(at: stagingDirectory)
            }
            TraVerseShareTempStorage.activeRegistry.unregister(token: token)
        }

        deinit {
            end(removeStagingDirectory: false)
        }
    }

    private static let activeRegistry = ActiveExportRegistry()

    private static func normalizedPathVariants(for url: URL) -> Set<String> {
        let standardized = url.standardizedFileURL.path
        let resolved = url.resolvingSymlinksInPath().standardizedFileURL.path
        let parentResolved = url.deletingLastPathComponent()
            .resolvingSymlinksInPath()
            .appendingPathComponent(url.lastPathComponent, isDirectory: url.hasDirectoryPath)
            .standardizedFileURL
            .path
        return [standardized, resolved, parentResolved]
    }

    internal static func beginActiveExport(
        stagingDirectory: URL,
        ownerId: String,
        fileManager: FileManager = .default
    ) -> ActiveExportLease {
        // INVARIANT: Register before createDirectory to eliminate the in-process TOCTOU window with purgeAll().
        let token = activeRegistry.register(paths: normalizedPathVariants(for: stagingDirectory))
        if !fileManager.fileExists(atPath: stagingDirectory.path) {
            do {
                try fileManager.createDirectory(at: stagingDirectory, withIntermediateDirectories: true)
            } catch {
                let failedLease = ActiveExportLease(
                    token: token,
                    stagingDirectory: stagingDirectory,
                    lockFileDescriptor: -1
                )
                failedLease.end(removeStagingDirectory: false, fileManager: fileManager)
                return failedLease
            }
        }
        var fd: Int32 = -1
        #if canImport(Darwin)
        let lockURL = stagingDirectory.appendingPathComponent(activeLockFileName, isDirectory: false)
        // INVARIANT: O_EXLOCK | O_NONBLOCK acquires the flock(2)-compatible lock atomically during open(2).
        fd = open(lockURL.path, O_CREAT | O_RDWR | O_EXLOCK | O_NONBLOCK, S_IRUSR | S_IWUSR)
        if fd >= 0 {
            let metadata = "owner=\(ownerId)\npid=\(getpid())\n"
            _ = metadata.withCString { cStr in
                write(fd, cStr, strlen(cStr))
            }
        }
        #endif
        return ActiveExportLease(
            token: token,
            stagingDirectory: stagingDirectory,
            lockFileDescriptor: fd
        )
    }

    internal static func isActiveExportEntry(
        _ entry: URL,
        fileManager: FileManager = .default,
        now: Date = Date()
    ) -> Bool {
        if activeRegistry.isActive(paths: normalizedPathVariants(for: entry)) {
            return true
        }
        #if canImport(Darwin)
        let lockURL = entry.appendingPathComponent(activeLockFileName, isDirectory: false)
        if fileManager.fileExists(atPath: lockURL.path) {
            let fd = open(lockURL.path, O_RDONLY)
            if fd >= 0 {
                defer { _ = close(fd) }
                if flock(fd, LOCK_EX | LOCK_NB) != 0 {
                    return true
                }
                _ = flock(fd, LOCK_UN)
                return false
            }
            return true
        }
        #endif
        // Fail-safe cross-process TOCTOU guard: do not purge a brand-new .staging directory whose .active.lock
        // has not been materialized yet by a peer process.
        if entry.pathExtension == "staging",
           let values = try? entry.resourceValues(forKeys: [.isDirectoryKey, .contentModificationDateKey, .creationDateKey]),
           values.isDirectory == true,
           let referenceDate = values.contentModificationDate ?? values.creationDate,
           now.timeIntervalSince(referenceDate) < freshStagingGraceIntervalSeconds {
            return true
        }
        return false
    }

    /// Returns `<baseDirectory>/TraVerseShareTemp/` when `baseDirectory` is injected, or `Caches/TraVerseShareTemp/`
    /// in production (excluded from iCloud Backup, never in Documents), falling back to `temporaryDirectory/TraVerseShareTemp/`.
    public static func shareTempDirectory(
        baseDirectory: URL? = nil,
        fileManager: FileManager = .default
    ) -> URL {
        // INVARIANT: On Darwin FileManager.temporaryDirectory ignores TMPDIR (confstr _CS_DARWIN_USER_TEMP_DIR),
        // so tests/workers MUST inject baseDirectory to isolate ephemeral storage across concurrent processes.
        let baseDir = baseDirectory
            ?? fileManager.urls(for: .cachesDirectory, in: .userDomainMask).first
            ?? fileManager.temporaryDirectory
        let dir = baseDir.appendingPathComponent(directoryName, isDirectory: true)
        if !fileManager.fileExists(atPath: dir.path) {
            try? fileManager.createDirectory(at: dir, withIntermediateDirectories: true)
        }
        var resourceValues = URLResourceValues()
        resourceValues.isExcludedFromBackup = true
        var mutableDir = dir
        try? mutableDir.setResourceValues(resourceValues)
        return dir
    }

    /// Removes an exported temporary visual file if it lives inside `TraVerseShareTemp`.
    public static func cleanupExportedFile(
        at url: URL?,
        baseDirectory: URL? = nil,
        fileManager: FileManager = .default
    ) {
        guard let url else { return }
        let targetResolved = url.resolvingSymlinksInPath().standardizedFileURL.path
        let tempRootResolved = shareTempDirectory(baseDirectory: baseDirectory, fileManager: fileManager)
            .resolvingSymlinksInPath()
            .standardizedFileURL
            .path
        guard targetResolved.hasPrefix(tempRootResolved + "/") else { return }
        try? fileManager.removeItem(at: url)
    }

    /// Purges stale exported visual files inside `TraVerseShareTemp/` while preserving any active export staging directories.
    public static func purgeAll(
        baseDirectory: URL? = nil,
        fileManager: FileManager = .default
    ) {
        let dir = shareTempDirectory(baseDirectory: baseDirectory, fileManager: fileManager)
        guard let entries = try? fileManager.contentsOfDirectory(
            at: dir,
            includingPropertiesForKeys: nil,
            options: []
        ) else {
            return
        }
        for entry in entries {
            if isActiveExportEntry(entry, fileManager: fileManager) {
                continue
            }
            try? fileManager.removeItem(at: entry)
        }
    }
}

// MARK: - v2.2 Time-Lapse 9:16 MP4 Video Export State & Models (Mirror of KMP AtlasTimeLapseViewModel 2.2)

public enum TimeLapseVideoExportState: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    case idle
    case preparing
    case encoding(progressPercent: Int)
    case ready(outputURL: URL)
    case error(message: String)

    public var isInProgress: Bool {
        switch self {
        case .preparing, .encoding: return true
        default: return false
        }
    }

    public var progressPercent: Int {
        switch self {
        case .idle, .error: return 0
        case .preparing: return 0
        case .encoding(let pct): return min(max(pct, 0), 100)
        case .ready: return 100
        }
    }

    // INVARIANT: ADR-006 §5.2 — redact filesystem path & error details from logs.
    public var description: String {
        switch self {
        case .idle: return "TimeLapseVideoExportState.idle"
        case .preparing: return "TimeLapseVideoExportState.preparing"
        case .encoding(let pct): return "TimeLapseVideoExportState.encoding(\(pct)%)"
        case .ready: return "TimeLapseVideoExportState.ready(<redacted>)"
        case .error: return "TimeLapseVideoExportState.error(<redacted>)"
        }
    }

    public var debugDescription: String { description }
}

public enum TimeLapseVideoResolutionPreset: String, CaseIterable, Codable, Sendable, Equatable, Hashable {
    case hd1080p = "HD_1080P"
    case hd720p = "HD_720P"

    public var widthPx: Int {
        switch self {
        case .hd1080p: return 1080
        case .hd720p: return 720
        }
    }

    public var heightPx: Int {
        switch self {
        case .hd1080p: return 1920
        case .hd720p: return 1280
        }
    }

    public var bitrateBps: Int {
        switch self {
        case .hd1080p: return 6_000_000
        case .hd720p: return 3_500_000
        }
    }

    public var safeTopPx: Int {
        switch self {
        case .hd1080p: return 120
        case .hd720p: return 80
        }
    }

    public var safeBottomPx: Int {
        switch self {
        case .hd1080p: return 140
        case .hd720p: return 93
        }
    }

    public var safeSidePx: Int {
        switch self {
        case .hd1080p: return 48
        case .hd720p: return 32
        }
    }
}

public enum TimeLapseVideoPhase: String, Codable, Sendable, Equatable {
    case openingHold = "OPENING_HOLD"
    case growth = "GROWTH"
    case finalHold = "FINAL_HOLD"
}

// MARK: - Exact Spherical Web Mercator Projector (1:1 parity with domain-core WebMercatorFrameProjector)

public struct WebMercatorCameraFrame: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let centerLatDeg: Double
    public let centerLonDeg: Double
    public let zoom: Double
    public let minLat: Double
    public let maxLat: Double
    public let minLon: Double
    public let maxLon: Double
    public let widthPx: Int
    public let heightPx: Int

    public var description: String { "WebMercatorCameraFrame(<redacted>)" }
    public var debugDescription: String { description }

    public func project(latDeg: Double, lonDeg: Double) -> CGPoint {
        WebMercatorFrameProjector.project(frame: self, latDeg: latDeg, lonDeg: lonDeg)
    }
}

public enum WebMercatorFrameProjector {
    public static let maxMercatorLatDeg: Double = 85.05112877980659
    // INVARIANT: Matches MapLibre vector tile zoom convention (worldSize = 512 * 2^zoom at pitch=0, bearing=0).
    public static let mercatorTileSizePx: Double = 512.0
    public static let metersPerDegLat: Double = 111_320.0
    public static let minZoom: Double = 0.0
    public static let maxZoom: Double = 22.0
    public static let defaultMinSpanMeters: Double = 2_500.0

    public static func normalizeLonDeg(_ lonDeg: Double) -> Double {
        guard lonDeg.isFinite else { return 0.0 }
        if (-180.0...180.0).contains(lonDeg) { return lonDeg }
        let wrapped = ((lonDeg + 180.0).truncatingRemainder(dividingBy: 360.0) + 360.0)
            .truncatingRemainder(dividingBy: 360.0) - 180.0
        return (wrapped == -180.0 && lonDeg > 0.0) ? 180.0 : wrapped
    }

    public static func normalizeDeltaLonDeg(_ deltaLonDeg: Double) -> Double {
        guard deltaLonDeg.isFinite else { return 0.0 }
        let wrapped = ((deltaLonDeg + 180.0).truncatingRemainder(dividingBy: 360.0) + 360.0)
            .truncatingRemainder(dividingBy: 360.0) - 180.0
        return (wrapped == -180.0 && deltaLonDeg > 0.0) ? 180.0 : wrapped
    }

    public static func latDegToMercatorY(_ latDeg: Double) -> Double {
        let clamped = min(max(latDeg, -maxMercatorLatDeg), maxMercatorLatDeg)
        let sinLat = sin(clamped * .pi / 180.0)
        let y = 0.5 - log((1.0 + sinLat) / (1.0 - sinLat)) / (4.0 * .pi)
        return min(max(y, 0.0), 1.0)
    }

    public static func mercatorYToLatDeg(_ mercatorY: Double) -> Double {
        let clamped = min(max(mercatorY, 0.0), 1.0)
        let n = .pi * (1.0 - 2.0 * clamped)
        return min(max(atan(sinh(n)) * 180.0 / .pi, -maxMercatorLatDeg), maxMercatorLatDeg)
    }

    public static func worldSizePx(zoom: Double) -> Double {
        mercatorTileSizePx * pow(2.0, max(0.0, zoom))
    }

    public static func fitToGeoBounds(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        viewportWidthPx: Int,
        viewportHeightPx: Int,
        safeTopPx: Int = 120,
        safeBottomPx: Int = 140,
        safeSidePx: Int = 48,
        minSpanMeters: Double = defaultMinSpanMeters
    ) -> WebMercatorCameraFrame {
        let clampedMinLat = min(max(minLat, -maxMercatorLatDeg), maxMercatorLatDeg)
        let clampedMaxLat = min(max(maxLat, -maxMercatorLatDeg), maxMercatorLatDeg)
        let loLat = min(clampedMinLat, clampedMaxLat)
        let hiLat = max(clampedMinLat, clampedMaxLat)
        let rawCenterLat = (loLat + hiLat) * 0.5

        let rawLonSpanDeg: Double = (minLon <= maxLon)
            ? (maxLon - minLon)
            : ((180.0 - minLon) + (maxLon + 180.0))
        let rawCenterLon = normalizeLonDeg(minLon + rawLonSpanDeg * 0.5)

        let minLatSpanDeg = minSpanMeters / metersPerDegLat
        let effectiveLatSpanDeg = max(hiLat - loLat, minLatSpanDeg)
        let fitMinLat = min(max(rawCenterLat - effectiveLatSpanDeg * 0.5, -maxMercatorLatDeg), maxMercatorLatDeg)
        let fitMaxLat = min(max(rawCenterLat + effectiveLatSpanDeg * 0.5, -maxMercatorLatDeg), maxMercatorLatDeg)

        let cosLat = max(0.05, cos(rawCenterLat * .pi / 180.0))
        let minLonSpanDeg = min(360.0, minSpanMeters / (metersPerDegLat * cosLat))
        let effectiveLonSpanDeg = min(360.0, max(rawLonSpanDeg, minLonSpanDeg))

        let usableWidthPx = Double(max(1, viewportWidthPx - safeSidePx * 2))
        let usableHeightPx = Double(max(1, viewportHeightPx - safeTopPx - safeBottomPx))

        let mercYTop = latDegToMercatorY(fitMaxLat)
        let mercYBottom = latDegToMercatorY(fitMinLat)
        let spanMercY = max(1e-9, mercYBottom - mercYTop)
        let spanMercX = max(1e-9, effectiveLonSpanDeg / 360.0)

        let targetWorldSize = min(usableWidthPx / spanMercX, usableHeightPx / spanMercY)
        let zoom = min(max(log2(targetWorldSize / mercatorTileSizePx), minZoom), maxZoom)
        let finalWorldSize = worldSizePx(zoom: zoom)

        let boundsCenterMercY = (mercYTop + mercYBottom) * 0.5
        let usableCenterOffsetPx = Double(safeTopPx - safeBottomPx) * 0.5
        let centerMercY = min(max(boundsCenterMercY - usableCenterOffsetPx / finalWorldSize, 0.0), 1.0)
        let centerLatDeg = mercatorYToLatDeg(centerMercY)

        let halfViewportMercY = (Double(viewportHeightPx) * 0.5) / finalWorldSize
        let frameMinLat = mercatorYToLatDeg(min(max(centerMercY + halfViewportMercY, 0.0), 1.0))
        let frameMaxLat = mercatorYToLatDeg(min(max(centerMercY - halfViewportMercY, 0.0), 1.0))

        let halfViewportLonDeg = ((Double(viewportWidthPx) * 0.5) / finalWorldSize) * 360.0
        let (frameMinLon, frameMaxLon): (Double, Double) = (halfViewportLonDeg >= 180.0)
            ? (-180.0, 180.0)
            : (normalizeLonDeg(rawCenterLon - halfViewportLonDeg), normalizeLonDeg(rawCenterLon + halfViewportLonDeg))

        return WebMercatorCameraFrame(
            centerLatDeg: centerLatDeg,
            centerLonDeg: rawCenterLon,
            zoom: zoom,
            minLat: min(frameMinLat, frameMaxLat),
            maxLat: max(frameMinLat, frameMaxLat),
            minLon: frameMinLon,
            maxLon: frameMaxLon,
            widthPx: viewportWidthPx,
            heightPx: viewportHeightPx
        )
    }

    public static func project(frame: WebMercatorCameraFrame, latDeg: Double, lonDeg: Double) -> CGPoint {
        let worldSize = worldSizePx(zoom: frame.zoom)
        let dxNorm = normalizeDeltaLonDeg(lonDeg - frame.centerLonDeg) / 360.0
        let dyNorm = latDegToMercatorY(latDeg) - latDegToMercatorY(frame.centerLatDeg)
        return CGPoint(
            x: Double(frame.widthPx) * 0.5 + dxNorm * worldSize,
            y: Double(frame.heightPx) * 0.5 + dyNorm * worldSize
        )
    }
}

// MARK: - Video Frame Schedule & Export Plan (Apple 5.1.3 & Post-Mask Camera BBox)

public struct TimeLapseVideoFrameSpec: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let frameIndex: Int
    public let presentationTimeNs: Int64
    public let phase: TimeLapseVideoPhase
    public let keyframeIndex: Int
    public let revealedHexCount: Int
    public let cumulativeDistanceMeters: Double
    public let cityPercentTenths: Int
    public let epochTimestampMs: Int64
    public let activeRideHighlightCoord: RedactedGeoPoint?
    public let contourDirty: Bool
    public let scaleFactor: Double
    public let openingPillAlpha: Double
    public let footerFadeAlpha: Double

    public var description: String { "TimeLapseVideoFrameSpec(<redacted>)" }
    public var debugDescription: String { description }
}

public struct TimeLapseEffectivePrivacyMask: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let effectiveCenterLatDeg: Double
    public let effectiveCenterLonDeg: Double
    public let baseRadiusMeters: Double
    public let extraTrimMeters: Double

    public var effectiveRadiusMeters: Double {
        max(0.0, baseRadiusMeters) + max(0.0, extraTrimMeters)
    }

    public init(
        effectiveCenterLatDeg: Double,
        effectiveCenterLonDeg: Double,
        baseRadiusMeters: Double,
        extraTrimMeters: Double
    ) {
        self.effectiveCenterLatDeg = effectiveCenterLatDeg
        self.effectiveCenterLonDeg = effectiveCenterLonDeg
        self.baseRadiusMeters = baseRadiusMeters
        self.extraTrimMeters = extraTrimMeters
    }

    // INVARIANT: ADR-006 §5.2 — never leak home PrivacyZone coordinates or radius in logs/descriptions.
    public var description: String { "TimeLapseEffectivePrivacyMask(<redacted>)" }
    public var debugDescription: String { description }
}

public struct TimeLapseVideoExportPlan: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let resolution: TimeLapseVideoResolutionPreset
    public let fps: Int
    public let totalFrames: Int
    public let durationSeconds: Double
    public let cameraFrame: WebMercatorCameraFrame
    public let timeline: AtlasTimeLapseTimeline
    public let frames: [TimeLapseVideoFrameSpec]
    public let hasActivePrivacyZone: Bool
    public let effectivePrivacyMasks: [TimeLapseEffectivePrivacyMask]
    public let privacyBadgeTextRu: String
    public let footerBrandText: String
    public let attributionText: String
    public let cityNameRu: String
    public let periodLabelRu: String
    public let resolvedCentersByHexId: [UInt64: RedactedGeoPoint]
    public let contourRebuildFrameCount: Int

    public var description: String { "TimeLapseVideoExportPlan(<redacted>)" }
    public var debugDescription: String { description }
}

public enum TimeLapseVideoExportPlanResult: Equatable, Sendable {
    case ready(TimeLapseVideoExportPlan)
    case rejected(messageRu: String, excludedHealthKitHexCount: Int, maskedPrivacyZoneHexCount: Int)
}

public enum TimeLapseVideoExportPlanner {
    public static let fps: Int = 30
    public static let totalFrames: Int = 210
    public static let durationSeconds: Double = 7.0
    public static let openingHoldEndFrame: Int = 23
    public static let growthStartFrame: Int = 24
    public static let growthEndFrame: Int = 173
    public static let finalHoldStartFrame: Int = 174
    public static let finalHoldMinScaleFactor: Double = 0.96
    public static let minCameraSpanMeters: Double = 2_500.0
    public static let footerBrandText: String = "TraVerse · traverse.bike"
    public static let attributionText: String = "© OpenStreetMap"

    public static func buildPlan(
        shareSafeUnlockedHexes: [PersistedTimedHexUnlock],
        rideSummaries: [PersistedRideSummary],
        activePrivacyZones: [PersistedPrivacyZone],
        periodFilter: TimeLapsePeriodFilter = .allTime,
        nowEpochMs: Int64 = Int64(Date().timeIntervalSince1970 * 1_000.0),
        hexCenterResolver: (UInt64) -> RedactedGeoPoint?,
        privacyTrimSeed: UInt64 = UInt64.random(in: 1...UInt64.max),
        resolution: TimeLapseVideoResolutionPreset = .hd1080p,
        totalRideableHexCount: Int? = nil,
        cityNameRu: String = "Москва",
        includeHealthKitVisualsOnDevice: Bool = false
    ) -> TimeLapseVideoExportPlanResult {
        // INVARIANT: Apple 5.1.3 — external 9:16 MP4 export rejects HealthKit-only data by default unless
        // includeHealthKitVisualsOnDevice == true after explicit user opt-in (100% on-device, zero biometrics, PrivacyZone mandatory).
        let eligibleHexes = includeHealthKitVisualsOnDevice
            ? shareSafeUnlockedHexes
            : shareSafeUnlockedHexes.filter(\.isSocialAndBackupEligible)
        let preFilteredHkCount = shareSafeUnlockedHexes.count - eligibleHexes.count
        guard !eligibleHexes.isEmpty else {
            return .rejected(
                messageRu: "Нет поездок, доступных для видео. Данные Apple Health не экспортируются.",
                excludedHealthKitHexCount: preFilteredHkCount,
                maskedPrivacyZoneHexCount: 0
            )
        }

        let activeZones = activePrivacyZones.filter(\.active)
        let timeline = withoutActuallyEscaping(hexCenterResolver) { escapingResolver in
            AtlasTimeLapseEngine.buildTimeline(
                unlockedHexes: eligibleHexes,
                rideSummaries: rideSummaries,
                scope: includeHealthKitVisualsOnDevice ? .personalAllSources : .shareSafeNonHealthKit,
                periodFilter: periodFilter,
                nowEpochMs: nowEpochMs,
                activePrivacyZones: activeZones,
                maskPrivacyZones: true,
                hexCenterResolver: escapingResolver,
                privacyTrimSeed: privacyTrimSeed,
                forExternalShare: true,
                allowOnDeviceHealthVisualExport: includeHealthKitVisualsOnDevice
            )
        }
        let totalExcludedHk = preFilteredHkCount + timeline.excludedHealthKitHexCount
        guard !timeline.sortedHexes.isEmpty, !timeline.keyframes.isEmpty else {
            return .rejected(
                messageRu: "Нет открытых гексов вне зон приватности для экспорта видео.",
                excludedHealthKitHexCount: totalExcludedHk,
                maskedPrivacyZoneHexCount: timeline.maskedPrivacyZoneHexCount
            )
        }

        // INVARIANT: Post-mask camera bbox — computed strictly AFTER PrivacyZone masking so framing never reveals home location.
        var resolvedCenters: [UInt64: RedactedGeoPoint] = [:]
        resolvedCenters.reserveCapacity(timeline.sortedHexes.count)
        var survivingCoords: [RedactedGeoPoint] = []
        survivingCoords.reserveCapacity(timeline.sortedHexes.count)
        for item in timeline.sortedHexes {
            guard let pt = hexCenterResolver(item.hexId) else { continue }
            resolvedCenters[item.hexId] = pt
            survivingCoords.append(pt)
        }
        guard !survivingCoords.isEmpty else {
            return .rejected(
                messageRu: "Не удалось определить координаты открытых гексов для видео.",
                excludedHealthKitHexCount: totalExcludedHk,
                maskedPrivacyZoneHexCount: timeline.maskedPrivacyZoneHexCount
            )
        }

        let bounds = minimalGeoBounds(for: survivingCoords)
        let cameraFrame = WebMercatorFrameProjector.fitToGeoBounds(
            minLat: bounds.minLat,
            maxLat: bounds.maxLat,
            minLon: bounds.minLon,
            maxLon: bounds.maxLon,
            viewportWidthPx: resolution.widthPx,
            viewportHeightPx: resolution.heightPx,
            safeTopPx: resolution.safeTopPx,
            safeBottomPx: resolution.safeBottomPx,
            safeSidePx: resolution.safeSidePx,
            minSpanMeters: minCameraSpanMeters
        )

        var frames: [TimeLapseVideoFrameSpec] = []
        frames.reserveCapacity(totalFrames)
        let keyframes = timeline.keyframes
        let lastKfIdx = keyframes.count - 1
        let firstEpochMs = keyframes[0].epochMs
        let lastKf = keyframes[lastKfIdx]
        var prevRevealed = -1

        for frameIdx in 0..<totalFrames {
            let ptsNs = (Int64(frameIdx) * 1_000_000_000) / Int64(fps)
            let spec: TimeLapseVideoFrameSpec
            if frameIdx <= openingHoldEndFrame {
                let revealed = 0
                let dirty = frameIdx == 0 || revealed != prevRevealed
                prevRevealed = revealed
                spec = TimeLapseVideoFrameSpec(
                    frameIndex: frameIdx,
                    presentationTimeNs: ptsNs,
                    phase: .openingHold,
                    keyframeIndex: 0,
                    revealedHexCount: revealed,
                    cumulativeDistanceMeters: 0.0,
                    cityPercentTenths: 0,
                    epochTimestampMs: firstEpochMs,
                    activeRideHighlightCoord: nil,
                    contourDirty: dirty,
                    scaleFactor: 1.0,
                    openingPillAlpha: 1.0,
                    footerFadeAlpha: 0.0
                )
            } else if frameIdx <= growthEndFrame {
                let linear = Double(frameIdx - growthStartFrame) / Double(growthEndFrame - growthStartFrame)
                let eased = 0.5 - 0.5 * cos(.pi * min(max(linear, 0.0), 1.0))
                let kfIdx = min(max(Int((eased * Double(lastKfIdx)).rounded()), 0), lastKfIdx)
                let kf = keyframes[kfIdx]
                let revealed = kf.cumulativeHexCount
                let dirty = revealed != prevRevealed
                prevRevealed = revealed
                let highlight: RedactedGeoPoint? = kf.endExclusiveCellIndex > 0
                    ? resolvedCenters[timeline.sortedHexes[kf.endExclusiveCellIndex - 1].hexId]
                    : nil
                spec = TimeLapseVideoFrameSpec(
                    frameIndex: frameIdx,
                    presentationTimeNs: ptsNs,
                    phase: .growth,
                    keyframeIndex: kfIdx,
                    revealedHexCount: revealed,
                    cumulativeDistanceMeters: kf.cumulativeDistanceMeters,
                    cityPercentTenths: computeCityPercentTenths(revealed: revealed, total: totalRideableHexCount),
                    epochTimestampMs: kf.epochMs,
                    activeRideHighlightCoord: highlight,
                    contourDirty: dirty,
                    scaleFactor: 1.0,
                    openingPillAlpha: 0.0,
                    footerFadeAlpha: 0.0
                )
            } else {
                let holdProgress = Double(frameIdx - finalHoldStartFrame) / Double(totalFrames - 1 - finalHoldStartFrame)
                let easedHold = 0.5 - 0.5 * cos(.pi * min(max(holdProgress, 0.0), 1.0))
                let revealed = lastKf.cumulativeHexCount
                let dirty = revealed != prevRevealed
                prevRevealed = revealed
                let scale = 1.0 - (1.0 - finalHoldMinScaleFactor) * easedHold
                spec = TimeLapseVideoFrameSpec(
                    frameIndex: frameIdx,
                    presentationTimeNs: ptsNs,
                    phase: .finalHold,
                    keyframeIndex: lastKfIdx,
                    revealedHexCount: revealed,
                    cumulativeDistanceMeters: lastKf.cumulativeDistanceMeters,
                    cityPercentTenths: computeCityPercentTenths(revealed: revealed, total: totalRideableHexCount),
                    epochTimestampMs: lastKf.epochMs,
                    activeRideHighlightCoord: nil,
                    contourDirty: dirty,
                    scaleFactor: scale,
                    openingPillAlpha: 0.0,
                    footerFadeAlpha: min(max(easedHold, 0.0), 1.0)
                )
            }
            frames.append(spec)
        }

        let hasActivePrivacyZone = !activeZones.isEmpty
        // INVARIANT: ADR-003 §2.5 — preserve exact effective privacy masks (jittered center + radius + SplitMix64 50..150m trim)
        // matching AtlasTimeLapseEngine.buildTimeline so fog_union and 2D compositor enforce privacy at every zoom (z3..z18).
        let effectivePrivacyMasks: [TimeLapseEffectivePrivacyMask]
        if !activeZones.isEmpty {
            let deterministicFrac = deterministicTrimUnitFraction(seed: privacyTrimSeed)
            let extraTrim = AtlasTimeLapseEngine.privacyExtraTrimMinMeters
                + deterministicFrac * (AtlasTimeLapseEngine.privacyExtraTrimMaxMeters - AtlasTimeLapseEngine.privacyExtraTrimMinMeters)
            effectivePrivacyMasks = activeZones.map { zone in
                TimeLapseEffectivePrivacyMask(
                    effectiveCenterLatDeg: zone.effectiveCenterLatDeg,
                    effectiveCenterLonDeg: zone.effectiveCenterLonDeg,
                    baseRadiusMeters: zone.radiusMeters,
                    extraTrimMeters: extraTrim
                )
            }
        } else {
            effectivePrivacyMasks = []
        }
        // INVARIANT: Honest privacy badge — show "Дом скрыт · <R> м" ONLY when an active PrivacyZone exists; otherwise "Атлас открытий".
        let privacyBadgeTextRu: String = {
            guard hasActivePrivacyZone else { return "Атлас открытий" }
            let maxRadius = activeZones.map { Int($0.radiusMeters.rounded()) }.max() ?? 500
            return "Дом скрыт · \(PrivacyZoneUiSnapshot.formatRadiusRu(Double(maxRadius)))"
        }()

        let cleanCity = cityNameRu.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "Москва" : cityNameRu
        let periodLabel = periodFilter.labelRu

        return .ready(
            TimeLapseVideoExportPlan(
                resolution: resolution,
                fps: fps,
                totalFrames: totalFrames,
                durationSeconds: durationSeconds,
                cameraFrame: cameraFrame,
                timeline: timeline,
                frames: frames,
                hasActivePrivacyZone: hasActivePrivacyZone,
                effectivePrivacyMasks: effectivePrivacyMasks,
                privacyBadgeTextRu: privacyBadgeTextRu,
                footerBrandText: footerBrandText,
                attributionText: attributionText,
                cityNameRu: cleanCity,
                periodLabelRu: periodLabel,
                resolvedCentersByHexId: resolvedCenters,
                contourRebuildFrameCount: frames.filter(\.contourDirty).count
            )
        )
    }

    private static func deterministicTrimUnitFraction(seed: UInt64) -> Double {
        var x = seed &+ 0x9E3779B97F4A7C15
        x = (x ^ (x >> 30)) &* 0xBF58476D1CE4E5B9
        x = (x ^ (x >> 27)) &* 0x94D049BB133111EB
        x = x ^ (x >> 31)
        return Double(x >> 11) / Double(UInt64(1) << 53)
    }

    private static func computeCityPercentTenths(revealed: Int, total: Int?) -> Int {
        guard let total, total > 0, revealed > 0 else { return 0 }
        return min(max(Int((Double(revealed) / Double(total) * 1_000.0).rounded()), 0), 1_000)
    }

    private static func minimalGeoBounds(for coords: [RedactedGeoPoint]) -> (minLat: Double, maxLat: Double, minLon: Double, maxLon: Double) {
        var minLat = Double.infinity
        var maxLat = -Double.infinity
        var sortedLons = [Double]()
        sortedLons.reserveCapacity(coords.count)
        for c in coords {
            if c.latDeg < minLat { minLat = c.latDeg }
            if c.latDeg > maxLat { maxLat = c.latDeg }
            sortedLons.append(WebMercatorFrameProjector.normalizeLonDeg(c.lonDeg))
        }
        sortedLons.sort()
        if sortedLons.count == 1 {
            return (minLat, maxLat, sortedLons[0], sortedLons[0])
        }
        var maxGap = (sortedLons[0] + 360.0) - sortedLons[sortedLons.count - 1]
        var gapAfterIdx = sortedLons.count - 1
        for i in 0..<(sortedLons.count - 1) {
            let gap = sortedLons[i + 1] - sortedLons[i]
            if gap > maxGap {
                maxGap = gap
                gapAfterIdx = i
            }
        }
        let minLon = sortedLons[(gapAfterIdx + 1) % sortedLons.count]
        let maxLon = sortedLons[gapAfterIdx]
        return (minLat, maxLat, minLon, maxLon)
    }
}

// MARK: - Collision-Culled Gazetteer Labels Above Fog

public struct TimeLapseMacroLabel: Equatable, Sendable {
    public let text: String
    public let point: CGPoint
    public let isCity: Bool
}

// MARK: - Hardware AVAssetWriter 9:16 MP4 Exporter (Sharp 120-deg H3 + Web-Mercator Compositor)

public enum TimeLapseMp4ExportError: Error, Equatable, Sendable {
    case cancelled
    case encoderInitializationFailed
    case pixelBufferPoolUnavailable
    case encodingFailed
    case atomicMoveFailed
}

public final class TimeLapseMp4Exporter: @unchecked Sendable {
    public let storageScope: TraVerseShareTempScope
    internal var atomicMoveFile: (URL, URL) throws -> Void
    internal var onBeforeFrameAppend: ((Int, AVAssetWriter) -> Void)?

    public init(storageScope: TraVerseShareTempScope = .default) {
        self.storageScope = storageScope
        self.atomicMoveFile = { src, dst in
            try FileManager.default.moveItem(at: src, to: dst)
        }
        self.onBeforeFrameAppend = nil
    }

    internal init(
        storageScope: TraVerseShareTempScope = .default,
        atomicMoveFile: @escaping (URL, URL) throws -> Void = { src, dst in
            try FileManager.default.moveItem(at: src, to: dst)
        },
        onBeforeFrameAppend: ((Int, AVAssetWriter) -> Void)? = nil
    ) {
        self.storageScope = storageScope
        self.atomicMoveFile = atomicMoveFile
        self.onBeforeFrameAppend = onBeforeFrameAppend
    }

    internal static func waitUntilWriterInputReady(
        isReady: () -> Bool,
        writerStatus: () -> AVAssetWriter.Status,
        sleepNanoseconds: UInt64 = 4_000_000
    ) async throws {
        while !isReady() {
            if Task.isCancelled {
                throw TimeLapseMp4ExportError.cancelled
            }
            guard writerStatus() == .writing else {
                throw TimeLapseMp4ExportError.encodingFailed
            }
            try await Task.sleep(nanoseconds: sleepNanoseconds)
        }
        if Task.isCancelled {
            throw TimeLapseMp4ExportError.cancelled
        }
        guard writerStatus() == .writing else {
            throw TimeLapseMp4ExportError.encodingFailed
        }
    }

    /// Exports an animated 9:16 H.264 MP4 (`1080×1920`, `6.0 Mbps`, `BT.709`, `7.0s @ 30fps = 210` frames, `0` audio track,
    /// `shouldOptimizeForNetworkUse = true`) using pooled `CVPixelBuffer`s (`autoreleasepool` per frame) and atomic `.mp4.tmp` -> `.mp4` swap.
    public func exportMp4(
        plan: TimeLapseVideoExportPlan,
        theme: TvTheme,
        baseMapImage: CGImage?,
        gazetteerEntries: [GazetteerEntry] = [],
        nativeCore: (any NativeCoreBridging)? = nil,
        outputDirectory: URL? = nil,
        onProgressPercent: @escaping @Sendable (Int) -> Void = { _ in }
    ) async throws -> URL {
        let fm = FileManager.default
        let resolvedOutputDirectory = outputDirectory ?? storageScope.directory(fileManager: fm)
        if !fm.fileExists(atPath: resolvedOutputDirectory.path) {
            try? fm.createDirectory(at: resolvedOutputDirectory, withIntermediateDirectories: true)
        }

        let uuid = UUID().uuidString.lowercased()
        let finalURL = resolvedOutputDirectory.appendingPathComponent("traverse-timelapse-\(uuid).mp4", isDirectory: false)
        // INVARIANT: AVAssetWriter writes .mp4.tmp inside an owned, flock-protected .staging dir so concurrent purgeAll() cannot unlink active artifacts before atomicMoveFile.
        let stagingDir = resolvedOutputDirectory.appendingPathComponent("traverse-timelapse-\(uuid).staging", isDirectory: true)
        let tempURL = stagingDir.appendingPathComponent("traverse-timelapse-\(uuid).mp4.tmp", isDirectory: false)

        if Task.isCancelled {
            throw TimeLapseMp4ExportError.cancelled
        }

        if fm.fileExists(atPath: finalURL.path) {
            try? fm.removeItem(at: finalURL)
        }
        let activeLease = TraVerseShareTempStorage.beginActiveExport(
            stagingDirectory: stagingDir,
            ownerId: storageScope.ownerId,
            fileManager: fm
        )

        func cleanupTemp() {
            if fm.fileExists(atPath: tempURL.path) {
                try? fm.removeItem(at: tempURL)
            }
            activeLease.end(removeStagingDirectory: true, fileManager: fm)
        }
        defer {
            activeLease.end(removeStagingDirectory: true, fileManager: fm)
        }

        if Task.isCancelled {
            cleanupTemp()
            throw TimeLapseMp4ExportError.cancelled
        }

        let width = plan.resolution.widthPx
        let height = plan.resolution.heightPx
        let fps = Int32(plan.fps)

        guard let writer = try? AVAssetWriter(outputURL: tempURL, fileType: .mp4) else {
            cleanupTemp()
            throw TimeLapseMp4ExportError.encoderInitializationFailed
        }
        writer.shouldOptimizeForNetworkUse = true
        writer.directoryForTemporaryFiles = stagingDir

        let compressionProps: [String: Any] = [
            AVVideoAverageBitRateKey: plan.resolution.bitrateBps,
            AVVideoProfileLevelKey: AVVideoProfileLevelH264HighAutoLevel,
            AVVideoExpectedSourceFrameRateKey: plan.fps,
            AVVideoMaxKeyFrameIntervalKey: plan.fps,
        ]
        let colorProps: [String: Any] = [
            AVVideoColorPrimariesKey: AVVideoColorPrimaries_ITU_R_709_2,
            AVVideoTransferFunctionKey: AVVideoTransferFunction_ITU_R_709_2,
            AVVideoYCbCrMatrixKey: AVVideoYCbCrMatrix_ITU_R_709_2,
        ]
        let videoSettings: [String: Any] = [
            AVVideoCodecKey: AVVideoCodecType.h264,
            AVVideoWidthKey: width,
            AVVideoHeightKey: height,
            AVVideoCompressionPropertiesKey: compressionProps,
            AVVideoColorPropertiesKey: colorProps,
        ]

        let writerInput = AVAssetWriterInput(mediaType: .video, outputSettings: videoSettings)
        writerInput.expectsMediaDataInRealTime = false
        guard writer.canAdd(writerInput) else {
            cleanupTemp()
            throw TimeLapseMp4ExportError.encoderInitializationFailed
        }
        writer.add(writerInput)

        let bufferAttrs: [String: Any] = [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: width,
            kCVPixelBufferHeightKey as String: height,
            kCVPixelBufferCGImageCompatibilityKey as String: true,
            kCVPixelBufferCGBitmapContextCompatibilityKey as String: true,
        ]
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(
            assetWriterInput: writerInput,
            sourcePixelBufferAttributes: bufferAttrs
        )

        guard writer.startWriting() else {
            cleanupTemp()
            throw TimeLapseMp4ExportError.encoderInitializationFailed
        }
        writer.startSession(atSourceTime: .zero)

        guard let pool = adaptor.pixelBufferPool else {
            writer.cancelWriting()
            cleanupTemp()
            throw TimeLapseMp4ExportError.pixelBufferPoolUnavailable
        }

        let colorSpace = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        let backdropImage = baseMapImage ?? Self.renderFallbackMapBackdrop(plan: plan, theme: theme, colorSpace: colorSpace)
        let cloudPatternImage: CGImage? = {
            guard theme.mode != .sunlightHud,
                  let raw = Cartography35PatternAtlas.generateCloudTileStraightRgba(
                    sizePx: Cartography35PatternAtlas.cloudMacroSizePx,
                    seed: Cartography35PatternAtlas.cloudMacroSeed,
                    preset: Cartography35PatternAtlas.cloudMacroPreset(for: theme),
                    tuning: Cartography35CloudTuning.resolve(for: theme)
                  ) else {
                return nil
            }
            return Cartography35RgbaConverter.makeCGImageFromStraightRgba(
                raw,
                width: Cartography35PatternAtlas.cloudMacroSizePx,
                height: Cartography35PatternAtlas.cloudMacroSizePx
            )
        }()

        let macroLabels = Self.selectCollisionCulledMacroLabels(
            entries: gazetteerEntries,
            plan: plan
        )
        let sharpRunner = SharpHexNativeFogUnionRunner()
        defer { sharpRunner.close() }

        // Pre-resolve batch FogCellResolved once for all sorted hexes (0 per-frame H3 FFI calls!).
        let allHexIds = plan.timeline.sortedHexes.map(\.hexId)
        var resolvedByHex: [UInt64: FogCellResolved] = [:]
        if let nativeCore, !allHexIds.isEmpty, let batch = try? nativeCore.batchResolveFogCells(allHexIds) {
            resolvedByHex.reserveCapacity(batch.count)
            for item in batch {
                resolvedByHex[item.cellId] = item
            }
        }

        var cachedFogGeo = FogUnionGeometry.empty
        var lastReportedPercent = -1

        do {
            for spec in plan.frames {
                if Task.isCancelled {
                    throw TimeLapseMp4ExportError.cancelled
                }

                if spec.contourDirty {
                    let prefixSlice = plan.timeline.sortedHexes.prefix(spec.revealedHexCount)
                    cachedFogGeo = Self.buildSharpHexUnionForPrefix(
                        prefix: prefixSlice,
                        resolvedByHex: resolvedByHex,
                        fallbackCenters: plan.resolvedCentersByHexId,
                        privacyMasks: plan.effectivePrivacyMasks,
                        nativeCore: nativeCore,
                        runner: sharpRunner,
                        cameraFrame: plan.cameraFrame,
                        signature: UInt64(spec.revealedHexCount + 1)
                    )
                }

                onBeforeFrameAppend?(spec.frameIndex, writer)

                try await Self.waitUntilWriterInputReady(
                    isReady: { writerInput.isReadyForMoreMediaData },
                    writerStatus: { writer.status }
                )

                let appended: Bool = autoreleasepool {
                    var pixelBufferOut: CVPixelBuffer?
                    let status = CVPixelBufferPoolCreatePixelBuffer(kCFAllocatorDefault, pool, &pixelBufferOut)
                    guard status == kCVReturnSuccess, let pixelBuffer = pixelBufferOut else {
                        return false
                    }
                    CVPixelBufferLockBaseAddress(pixelBuffer, [])
                    defer { CVPixelBufferUnlockBaseAddress(pixelBuffer, []) }
                    guard let baseAddr = CVPixelBufferGetBaseAddress(pixelBuffer) else {
                        return false
                    }
                    let bytesPerRow = CVPixelBufferGetBytesPerRow(pixelBuffer)
                    let bitmapInfo = CGBitmapInfo.byteOrder32Little.rawValue | CGImageAlphaInfo.premultipliedFirst.rawValue
                    guard let ctx = CGContext(
                        data: baseAddr,
                        width: width,
                        height: height,
                        bitsPerComponent: 8,
                        bytesPerRow: bytesPerRow,
                        space: colorSpace,
                        bitmapInfo: bitmapInfo
                    ) else {
                        return false
                    }
                    // Flip to UIKit top-left origin so WebMercatorFrameProjector (y down) maps 1:1 with zero vertical drift.
                    ctx.translateBy(x: 0, y: CGFloat(height))
                    ctx.scaleBy(x: 1, y: -1)

                    Self.composeFrame(
                        into: ctx,
                        plan: plan,
                        spec: spec,
                        fogGeo: cachedFogGeo,
                        backdropImage: backdropImage,
                        cloudPatternImage: cloudPatternImage,
                        macroLabels: macroLabels,
                        theme: theme
                    )

                    let pts = CMTime(value: CMTimeValue(spec.frameIndex), timescale: fps)
                    return adaptor.append(pixelBuffer, withPresentationTime: pts)
                }

                guard appended else {
                    throw TimeLapseMp4ExportError.encodingFailed
                }

                let pct = min(99, Int((Double(spec.frameIndex + 1) / Double(plan.totalFrames) * 100.0).rounded(.down)))
                if pct != lastReportedPercent {
                    lastReportedPercent = pct
                    onProgressPercent(pct)
                }
            }

            if Task.isCancelled {
                throw TimeLapseMp4ExportError.cancelled
            }

            writerInput.markAsFinished()
            await withCheckedContinuation { continuation in
                writer.finishWriting {
                    continuation.resume()
                }
            }

            if Task.isCancelled {
                throw TimeLapseMp4ExportError.cancelled
            }
            guard writer.status == .completed else {
                throw TimeLapseMp4ExportError.encodingFailed
            }

            do {
                try atomicMoveFile(tempURL, finalURL)
            } catch {
                throw TimeLapseMp4ExportError.atomicMoveFailed
            }
            onProgressPercent(100)
            return finalURL
        } catch {
            if writer.status == .writing {
                writer.cancelWriting()
            }
            cleanupTemp()
            if fm.fileExists(atPath: finalURL.path) {
                try? fm.removeItem(at: finalURL)
            }
            throw error
        }
    }

    // MARK: - Sharp 120-deg H3 Fog Union Builder (TV_FOG_UNION_STYLE_SHARP_HEX, CHAIKIN = 0)

    internal static func lodPrivacyPaddingMeters(forZoom zoom: Double) -> Double {
        if zoom < 8.5 { return 1_550.0 }   // H3 RES7 stamp circumradius guard
        if zoom < 11.0 { return 580.0 }    // H3 RES8 stamp circumradius guard
        return 85.0                         // H3 RES10 stamp circumradius guard
    }

    internal static func buildSharpHexUnionForPrefix(
        prefix: ArraySlice<PersistedTimedHexUnlock>,
        resolvedByHex: [UInt64: FogCellResolved],
        fallbackCenters: [UInt64: RedactedGeoPoint],
        privacyMasks: [TimeLapseEffectivePrivacyMask],
        nativeCore: (any NativeCoreBridging)?,
        runner: SharpHexNativeFogUnionRunner,
        cameraFrame: WebMercatorCameraFrame,
        signature: UInt64
    ) -> FogUnionGeometry {
        guard !prefix.isEmpty else { return .empty }
        let lodPad = lodPrivacyPaddingMeters(forZoom: cameraFrame.zoom)
        let privacyCircles: [NativeFogPrivacyCircle] = privacyMasks.map { mask in
            NativeFogPrivacyCircle(
                effectiveLatDeg: mask.effectiveCenterLatDeg,
                effectiveLonDeg: mask.effectiveCenterLonDeg,
                effectiveRadiusMeters: mask.effectiveRadiusMeters + lodPad
            )
        }
        let privacySignature: UInt64 = {
            guard !privacyCircles.isEmpty else { return 1 }
            var h: UInt64 = 14_695_981_039_346_656_037
            for c in privacyCircles {
                h = (h ^ c.effectiveLatDeg.bitPattern) &* 1_099_511_628_211
                h = (h ^ c.effectiveLonDeg.bitPattern) &* 1_099_511_628_211
                h = (h ^ c.effectiveRadiusMeters.bitPattern) &* 1_099_511_628_211
            }
            return h == 0 ? 2 : h
        }()
        if let nativeCore, !resolvedByHex.isEmpty {
            let subset: [FogCellResolved] = prefix.compactMap { resolvedByHex[$0.hexId] }
            let rawViewport = NativeFogViewportBBox(
                minLat: cameraFrame.minLat,
                maxLat: cameraFrame.maxLat,
                minLon: cameraFrame.minLon,
                maxLon: cameraFrame.maxLon
            )
            if !subset.isEmpty,
               let built = runner.build(
                nativeCore: nativeCore,
                resolvedCells: subset,
                privacyCircles: privacyCircles,
                visibleBounds: nil,
                rawViewportBounds: rawViewport,
                zoom: cameraFrame.zoom,
                cellsSignature: signature,
                privacySignature: privacySignature
               ) {
                return built.geometry
            }
        }
        let inputs: [FogCellInput] = prefix.compactMap { item in
            guard let pt = fallbackCenters[item.hexId] else { return nil }
            for mask in privacyMasks {
                let dLat = (pt.latDeg - mask.effectiveCenterLatDeg) * WebMercatorFrameProjector.metersPerDegLat
                let cosLat = max(0.05, cos(mask.effectiveCenterLatDeg * .pi / 180.0))
                let dLon = (pt.lonDeg - mask.effectiveCenterLonDeg) * WebMercatorFrameProjector.metersPerDegLat * cosLat
                if hypot(dLat, dLon) <= mask.effectiveRadiusMeters + 85.0 {
                    return nil
                }
            }
            return FogCellInput(cellId: item.hexId, parentBucketId: 0, centerLat: pt.latDeg, centerLon: pt.lonDeg)
        }
        return FogUnionContourBuilder.build(cells: inputs)
    }

    // MARK: - Collision-Culled Gazetteer Labels

    public static func selectCollisionCulledMacroLabels(
        entries: [GazetteerEntry],
        plan: TimeLapseVideoExportPlan,
        maxCount: Int = 12
    ) -> [TimeLapseMacroLabel] {
        guard !entries.isEmpty, maxCount > 0 else { return [] }
        let frame = plan.cameraFrame
        let safeRect = CGRect(
            x: CGFloat(plan.resolution.safeSidePx + 24),
            y: CGFloat(plan.resolution.safeTopPx + 96),
            width: CGFloat(frame.widthPx - (plan.resolution.safeSidePx + 24) * 2),
            height: CGFloat(frame.heightPx - plan.resolution.safeTopPx - plan.resolution.safeBottomPx - 290)
        )
        let macroOnly = entries
            .filter { $0.kind == .placeCity || $0.kind == .placeDistrict }
            .sorted { lhs, rhs in
                if lhs.kind.rawValue != rhs.kind.rawValue {
                    return lhs.kind.rawValue < rhs.kind.rawValue
                }
                let dLatL = lhs.coordinate.latDeg - frame.centerLatDeg
                let dLonL = lhs.coordinate.lonDeg - frame.centerLonDeg
                let dLatR = rhs.coordinate.latDeg - frame.centerLatDeg
                let dLonR = rhs.coordinate.lonDeg - frame.centerLonDeg
                let distL = dLatL * dLatL + dLonL * dLonL
                let distR = dLatR * dLatR + dLonR * dLonR
                if abs(distL - distR) > 1e-9 {
                    return distL < distR
                }
                return lhs.nameRu < rhs.nameRu
            }

        var accepted: [TimeLapseMacroLabel] = []
        var occupiedRects: [CGRect] = []
        var seenNames = Set<String>()

        for entry in macroOnly {
            let trimmed = entry.nameRu.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty, seenNames.insert(trimmed.lowercased()).inserted else { continue }
            let pt = frame.project(latDeg: entry.coordinate.latDeg, lonDeg: entry.coordinate.lonDeg)
            guard safeRect.contains(pt) else { continue }
            let estWidth = CGFloat(max(80, trimmed.count * 16 + 28))
            let estHeight: CGFloat = entry.kind == .placeCity ? 38.0 : 30.0
            let box = CGRect(
                x: pt.x - estWidth * 0.5,
                y: pt.y - estHeight * 0.5,
                width: estWidth,
                height: estHeight
            )
            if occupiedRects.contains(where: { $0.insetBy(dx: -12, dy: -10).intersects(box) }) {
                continue
            }
            occupiedRects.append(box)
            accepted.append(TimeLapseMacroLabel(text: trimmed, point: pt, isCity: entry.kind == .placeCity))
            if accepted.count >= maxCount { break }
        }
        return accepted
    }

    // MARK: - 2D Web-Mercator Frame Compositor

    internal static func privacyCirclePixelRect(
        mask: TimeLapseEffectivePrivacyMask,
        frame: WebMercatorCameraFrame
    ) -> CGRect {
        let centerPt = frame.project(latDeg: mask.effectiveCenterLatDeg, lonDeg: mask.effectiveCenterLonDeg)
        let worldSize = WebMercatorFrameProjector.worldSizePx(zoom: frame.zoom)
        let cosLat = max(0.05, cos(mask.effectiveCenterLatDeg * .pi / 180.0))
        let metersPerPx = (40_075_016.68557849 * cosLat) / max(1.0, worldSize)
        let radiusPx = CGFloat(max(2.0, (mask.effectiveRadiusMeters / max(1e-6, metersPerPx)) + 1.0))
        return CGRect(
            x: centerPt.x - radiusPx,
            y: centerPt.y - radiusPx,
            width: radiusPx * 2.0,
            height: radiusPx * 2.0
        )
    }

    internal static func renderFrameImageForTesting(
        plan: TimeLapseVideoExportPlan,
        spec: TimeLapseVideoFrameSpec,
        fogGeo: FogUnionGeometry,
        backdropImage: CGImage?,
        theme: TvTheme
    ) -> CGImage? {
        let width = plan.resolution.widthPx
        let height = plan.resolution.heightPx
        let colorSpace = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGBitmapInfo.byteOrder32Little.rawValue | CGImageAlphaInfo.premultipliedFirst.rawValue
        guard let ctx = CGContext(
            data: nil,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: width * 4,
            space: colorSpace,
            bitmapInfo: bitmapInfo
        ) else {
            return nil
        }
        ctx.translateBy(x: 0, y: CGFloat(height))
        ctx.scaleBy(x: 1, y: -1)
        composeFrame(
            into: ctx,
            plan: plan,
            spec: spec,
            fogGeo: fogGeo,
            backdropImage: backdropImage,
            cloudPatternImage: nil,
            macroLabels: [],
            theme: theme
        )
        return ctx.makeImage()
    }

    private static func composeFrame(
        into ctx: CGContext,
        plan: TimeLapseVideoExportPlan,
        spec: TimeLapseVideoFrameSpec,
        fogGeo: FogUnionGeometry,
        backdropImage: CGImage?,
        cloudPatternImage: CGImage?,
        macroLabels: [TimeLapseMacroLabel],
        theme: TvTheme
    ) {
        let w = CGFloat(plan.resolution.widthPx)
        let h = CGFloat(plan.resolution.heightPx)
        let fullRect = CGRect(x: 0, y: 0, width: w, height: h)
        let mapFog = theme.mapFog
        let scaleUnit = w / 1080.0

        // 0. Base fill + optional gentle 4% zoom-out during final hold
        ctx.setFillColor(cgColor(mapFog.land))
        ctx.fill(fullRect)

        ctx.saveGState()
        if abs(spec.scaleFactor - 1.0) > 0.0001 {
            let s = CGFloat(spec.scaleFactor)
            ctx.translateBy(x: w * 0.5, y: h * 0.5)
            ctx.scaleBy(x: s, y: s)
            ctx.translateBy(x: -w * 0.5, y: -h * 0.5)
        }

        // 1. Base 0-pitch MapLibre snapshot (or crisp deterministic vector backdrop)
        if let backdropImage {
            ctx.saveGState()
            ctx.translateBy(x: 0, y: h)
            ctx.scaleBy(x: 1, y: -1)
            ctx.draw(backdropImage, in: fullRect)
            ctx.restoreGState()
        }

        // 2. Sharp 120-deg H3 fog mask (even-odd hole cutout) + volumetric cumulus cloud overlay
        let fogPath = CGMutablePath()
        fogPath.addRect(fullRect.insetBy(dx: -80, dy: -80))
        for ring in fogGeo.revealedHoles where ring.count >= 3 {
            appendRing(ring, frame: plan.cameraFrame, to: fogPath)
        }
        for island in fogGeo.enclosedFogIslands where island.count >= 3 {
            appendRing(island, frame: plan.cameraFrame, to: fogPath)
        }

        ctx.saveGState()
        ctx.addPath(fogPath)
        ctx.clip(using: .evenOdd)
        ctx.setFillColor(cgColor(mapFog.fogFill))
        ctx.fill(fullRect.insetBy(dx: -80, dy: -80))
        if let cloudPatternImage {
            let tileW = CGFloat(cloudPatternImage.width) * 0.72 * scaleUnit
            let tileH = CGFloat(cloudPatternImage.height) * 0.72 * scaleUnit
            ctx.setAlpha(CGFloat(min(max(mapFog.fogCloudMacro.alpha, 0.25), 0.78)))
            ctx.draw(cloudPatternImage, in: CGRect(x: 0, y: 0, width: tileW, height: tileH), byTiling: true)
            ctx.setAlpha(1.0)
        }
        ctx.restoreGState()

        // INVARIANT: ADR-003 §2.5 — post-LOD geometric PrivacyZone mask guarantees pixels inside any active
        // PrivacyZone remain 100% covered by fog at every zoom (z3..z18), even when low-zoom RES7/RES8 stamps expand.
        if !plan.effectivePrivacyMasks.isEmpty {
            let pPath = CGMutablePath()
            for mask in plan.effectivePrivacyMasks {
                pPath.addEllipse(in: privacyCirclePixelRect(mask: mask, frame: plan.cameraFrame))
            }

            ctx.saveGState()
            ctx.addPath(pPath)
            ctx.clip()
            ctx.setFillColor(cgColor(mapFog.land))
            ctx.fill(fullRect)
            if let backdropImage {
                ctx.saveGState()
                ctx.translateBy(x: 0, y: h)
                ctx.scaleBy(x: 1, y: -1)
                ctx.draw(backdropImage, in: fullRect)
                ctx.restoreGState()
            }
            ctx.setFillColor(cgColor(mapFog.fogFill))
            ctx.fill(fullRect.insetBy(dx: -80, dy: -80))
            if let cloudPatternImage {
                let tileW = CGFloat(cloudPatternImage.width) * 0.72 * scaleUnit
                let tileH = CGFloat(cloudPatternImage.height) * 0.72 * scaleUnit
                ctx.setAlpha(CGFloat(min(max(mapFog.fogCloudMacro.alpha, 0.25), 0.78)))
                ctx.draw(cloudPatternImage, in: CGRect(x: 0, y: 0, width: tileW, height: tileH), byTiling: true)
                ctx.setAlpha(1.0)
            }
            ctx.restoreGState()
        }

        // Clip interior hex facets, frontier strokes, and active-ride highlight OUT of each active PrivacyZone
        // individually so overlapping Pro zones intersect cleanly (`fullRect \ E1 ∩ fullRect \ E2`) without evenOdd parity inversion.
        ctx.saveGState()
        for mask in plan.effectivePrivacyMasks {
            let outsideMask = CGMutablePath()
            outsideMask.addRect(fullRect.insetBy(dx: -80, dy: -80))
            outsideMask.addEllipse(in: privacyCirclePixelRect(mask: mask, frame: plan.cameraFrame))
            ctx.addPath(outsideMask)
            ctx.clip(using: .evenOdd)
        }

        // 3. Subtle interior H3 hex facets inside revealed territory
        if !fogGeo.internalFacetSegments.isEmpty && theme.mode != .sunlightHud {
            ctx.saveGState()
            ctx.setStrokeColor(cgColor(mapFog.frontierStroke, alphaOverride: 0.14))
            ctx.setLineWidth(max(1.0, 1.2 * scaleUnit))
            ctx.setLineJoin(.miter)
            ctx.setLineCap(.butt)
            for seg in fogGeo.internalFacetSegments where seg.count >= 2 {
                let p0 = plan.cameraFrame.project(latDeg: seg[0].latDeg, lonDeg: seg[0].lonDeg)
                let p1 = plan.cameraFrame.project(latDeg: seg[1].latDeg, lonDeg: seg[1].lonDeg)
                ctx.move(to: p0)
                ctx.addLine(to: p1)
            }
            ctx.strokePath()
            ctx.restoreGState()
        }

        // 4. Razor-sharp 120-deg mitered frontier halo + core frontier stroke (CHAIKIN = 0)
        if !fogGeo.frontierRings.isEmpty {
            let frontierPath = CGMutablePath()
            for ring in fogGeo.frontierRings where ring.count >= 3 {
                appendRing(ring, frame: plan.cameraFrame, to: frontierPath)
            }
            ctx.saveGState()
            ctx.setLineJoin(.miter)
            ctx.setLineCap(.butt)
            ctx.setMiterLimit(2.05)

            ctx.addPath(frontierPath)
            ctx.setStrokeColor(cgColor(mapFog.fogFrontierBloom, alphaOverride: 0.28))
            ctx.setLineWidth(max(3.0, 7.0 * scaleUnit))
            ctx.strokePath()

            ctx.addPath(frontierPath)
            ctx.setStrokeColor(cgColor(mapFog.frontierStroke))
            ctx.setLineWidth(max(1.5, 2.6 * scaleUnit))
            ctx.strokePath()
            ctx.restoreGState()
        }

        // 5. Soft active-ride highlight dot during growth
        if let activeCoord = spec.activeRideHighlightCoord {
            let pt = plan.cameraFrame.project(latDeg: activeCoord.latDeg, lonDeg: activeCoord.lonDeg)
            let haloR = 22.0 * scaleUnit
            let coreR = 8.5 * scaleUnit
            ctx.setFillColor(cgColor(theme.rawColors.accentPrimary, alphaOverride: 0.28))
            ctx.fillEllipse(in: CGRect(x: pt.x - haloR, y: pt.y - haloR, width: haloR * 2, height: haloR * 2))
            ctx.setFillColor(cgColor(theme.rawColors.accentPrimary))
            ctx.fillEllipse(in: CGRect(x: pt.x - coreR, y: pt.y - coreR, width: coreR * 2, height: coreR * 2))
        }
        ctx.restoreGState()

        // 6. Macro district/city labels from gazetteer_v1.bin ABOVE fog
        for label in macroLabels {
            let fontSize = (label.isCity ? 26.0 : 21.0) * scaleUnit
            drawHaloText(
                label.text,
                at: label.point,
                centered: true,
                fontSize: fontSize,
                weight: label.isCity ? .semibold : .medium,
                textColor: cgColor(mapFog.labelPrimary),
                haloColor: cgColor(mapFog.labelHalo, alphaOverride: 0.88),
                haloWidth: 4.0 * scaleUnit,
                in: ctx
            )
        }

        ctx.restoreGState()

        // 7. Crisp Russian tnum HUD respecting safe margins (top 120px / bottom 140px at 1080x1920)
        drawHudOverlays(into: ctx, plan: plan, spec: spec, theme: theme, scaleUnit: scaleUnit)
    }

    private static func drawHudOverlays(
        into ctx: CGContext,
        plan: TimeLapseVideoExportPlan,
        spec: TimeLapseVideoFrameSpec,
        theme: TvTheme,
        scaleUnit: CGFloat
    ) {
        let w = CGFloat(plan.resolution.widthPx)
        let h = CGFloat(plan.resolution.heightPx)
        let safeTop = CGFloat(plan.resolution.safeTopPx)
        let safeBottom = CGFloat(plan.resolution.safeBottomPx)
        let safeSide = CGFloat(plan.resolution.safeSidePx)

        // Top opening frosted pill ("Москва · Всё время")
        if spec.openingPillAlpha > 0.01 {
            let pillText = "\(plan.cityNameRu) · \(plan.periodLabelRu)"
            let pillH = 64.0 * scaleUnit
            let pillW = min(w - safeSide * 2, CGFloat(max(280, pillText.count * 22 + 72)) * scaleUnit)
            let pillRect = CGRect(x: (w - pillW) * 0.5, y: safeTop, width: pillW, height: pillH)
            ctx.saveGState()
            ctx.setAlpha(CGFloat(spec.openingPillAlpha))
            let pillPath = CGPath(roundedRect: pillRect, cornerWidth: pillH * 0.5, cornerHeight: pillH * 0.5, transform: nil)
            ctx.addPath(pillPath)
            ctx.setFillColor(cgColor(theme.rawColors.surfaceCard, alphaOverride: 0.92))
            ctx.fillPath()
            ctx.addPath(pillPath)
            ctx.setStrokeColor(cgColor(theme.rawColors.borderSubtle, alphaOverride: max(theme.rawColors.borderSubtle.alpha, 0.14)))
            ctx.setLineWidth(1.0 * scaleUnit)
            ctx.strokePath()
            drawText(
                pillText,
                in: pillRect,
                alignment: .center,
                fontSize: 28.0 * scaleUnit,
                weight: .semibold,
                color: cgColor(theme.rawColors.inkPrimary),
                in: ctx
            )
            ctx.restoreGState()
        }

        // Bottom frosted metrics card above safeBottom with delicate token hairline + soft elevation shadow
        let cardH = 224.0 * scaleUnit
        let cardRect = CGRect(x: safeSide, y: h - safeBottom - cardH, width: w - safeSide * 2, height: cardH)
        let cardRadius = 32.0 * scaleUnit
        let cardPath = CGPath(roundedRect: cardRect, cornerWidth: cardRadius, cornerHeight: cardRadius, transform: nil)

        ctx.saveGState()
        ctx.saveGState()
        ctx.setShadow(
            offset: CGSize(width: 0, height: 10.0 * scaleUnit),
            blur: 28.0 * scaleUnit,
            color: cgColor(theme.rawColors.inkPrimary, alphaOverride: 0.10)
        )
        ctx.addPath(cardPath)
        ctx.setFillColor(cgColor(theme.rawColors.surfaceCard, alphaOverride: 0.94))
        ctx.fillPath()
        ctx.restoreGState()

        ctx.addPath(cardPath)
        ctx.setStrokeColor(cgColor(theme.rawColors.borderSubtle, alphaOverride: max(theme.rawColors.borderSubtle.alpha, 0.14)))
        ctx.setLineWidth(1.0 * scaleUnit)
        ctx.strokePath()

        let padX = 34.0 * scaleUnit
        let kmText = formatKmRu(spec.cumulativeDistanceMeters / 1_000.0)
        let hexWord = russianHexWord(for: spec.revealedHexCount)
        let heroLine = "+\(SmartGarage22Evaluator.formatGroupedInt(spec.revealedHexCount)) \(hexWord) · \(kmText)"
        let heroRect = CGRect(x: cardRect.minX + padX, y: cardRect.minY + 26.0 * scaleUnit, width: cardRect.width - padX * 2, height: 68.0 * scaleUnit)
        drawText(
            heroLine,
            in: heroRect,
            alignment: .left,
            fontSize: 48.0 * scaleUnit,
            weight: .bold,
            color: cgColor(theme.rawColors.accentPrimary),
            in: ctx
        )

        let leftSub = formatCityPercentSummaryRu(
            cityNameRu: plan.cityNameRu,
            revealedHexCount: spec.revealedHexCount,
            cityPercentTenths: spec.cityPercentTenths
        )
        let rightDate = AtlasTimeLapseEngine.formatUtcDateRu(epochMs: spec.epochTimestampMs)
        let subY = cardRect.minY + 104.0 * scaleUnit
        let subH = 42.0 * scaleUnit
        drawText(
            leftSub,
            in: CGRect(x: cardRect.minX + padX, y: subY, width: (cardRect.width - padX * 2) * 0.65, height: subH),
            alignment: .left,
            fontSize: 30.0 * scaleUnit,
            weight: .medium,
            color: cgColor(theme.rawColors.inkPrimary),
            in: ctx
        )
        drawText(
            rightDate,
            in: CGRect(x: cardRect.minX + padX + (cardRect.width - padX * 2) * 0.55, y: subY, width: (cardRect.width - padX * 2) * 0.45, height: subH),
            alignment: .right,
            fontSize: 28.0 * scaleUnit,
            weight: .medium,
            color: cgColor(theme.rawColors.inkSecondary),
            in: ctx
        )

        // Delicate token hairline divider + Footer row: TraVerse · traverse.bike | [Green Shield] Honest privacy badge | © OpenStreetMap
        let divY = cardRect.minY + 158.0 * scaleUnit
        ctx.setFillColor(cgColor(theme.rawColors.borderSeparator, alphaOverride: max(theme.rawColors.borderSeparator.alpha, 0.12)))
        ctx.fill(CGRect(x: cardRect.minX + padX, y: divY, width: cardRect.width - padX * 2, height: 1.0 * scaleUnit))

        let footerAlpha = CGFloat(max(0.72, spec.footerFadeAlpha))
        ctx.setAlpha(footerAlpha)
        let footerY = divY + 14.0 * scaleUnit
        let footerH = 38.0 * scaleUnit
        if plan.hasActivePrivacyZone {
            let brandPrefix = "\(plan.footerBrandText) · "
            let brandFont = makeTabularFont(size: 22.0 * scaleUnit, weight: .semibold)
            let brandWidth = measureTextWidth(brandPrefix, font: brandFont)
            drawText(
                brandPrefix,
                in: CGRect(x: cardRect.minX + padX, y: footerY, width: brandWidth + 8.0 * scaleUnit, height: footerH),
                alignment: .left,
                fontSize: 22.0 * scaleUnit,
                weight: .semibold,
                color: cgColor(theme.rawColors.inkSecondary),
                in: ctx
            )
            let shieldSize = 20.0 * scaleUnit
            let shieldRect = CGRect(
                x: cardRect.minX + padX + brandWidth + 2.0 * scaleUnit,
                y: footerY + (footerH - shieldSize) * 0.5 + 1.0 * scaleUnit,
                width: shieldSize,
                height: shieldSize
            )
            drawGreenPrivacyShield(in: shieldRect, fillColor: cgColor(theme.rawColors.statusOk), checkColor: cgColor(theme.rawColors.inkOnAccent), in: ctx)
            let badgeX = shieldRect.maxX + 8.0 * scaleUnit
            drawText(
                plan.privacyBadgeTextRu,
                in: CGRect(x: badgeX, y: footerY, width: max(60.0, (cardRect.width - padX * 2) * 0.72 - (badgeX - (cardRect.minX + padX))), height: footerH),
                alignment: .left,
                fontSize: 22.0 * scaleUnit,
                weight: .semibold,
                color: cgColor(theme.rawColors.inkSecondary),
                in: ctx
            )
        } else {
            let footerLeftText = "\(plan.footerBrandText) · \(plan.privacyBadgeTextRu)"
            drawText(
                footerLeftText,
                in: CGRect(x: cardRect.minX + padX, y: footerY, width: (cardRect.width - padX * 2) * 0.72, height: footerH),
                alignment: .left,
                fontSize: 22.0 * scaleUnit,
                weight: .semibold,
                color: cgColor(theme.rawColors.inkSecondary),
                in: ctx
            )
        }
        drawText(
            plan.attributionText,
            in: CGRect(x: cardRect.minX + padX + (cardRect.width - padX * 2) * 0.65, y: footerY, width: (cardRect.width - padX * 2) * 0.35, height: footerH),
            alignment: .right,
            fontSize: 20.0 * scaleUnit,
            weight: .regular,
            color: cgColor(theme.rawColors.inkTertiary),
            in: ctx
        )
        ctx.restoreGState()
    }

    // MARK: - 9:16 Single-Ride Postcard Map + Sharp 120-deg H3 Fog Compositor (1080×1920)

    /// Renders a full-bleed `1080×1920` map backdrop with real offline MapLibre tiles (when `mapProvider` is available),
    /// `120°` sharp H3 Fog-of-War cutout, volumetric cumulus clouds, post-LOD Privacy Zone fog masking,
    /// masked 2-layer cased route segments, and collision-culled macro gazetteer labels for `RideDetail` 9:16 postcards.
    public static func renderRidePostcardMapImage(
        ride: PersistedRideDetail,
        maskedSegments: [PersistedTrackSegment],
        activePrivacyZones: [PersistedPrivacyZone],
        theme: TvTheme,
        mapProvider: LiveMapLibreViewportProvider? = nil,
        nativeCore: (any NativeCoreBridging)? = nil,
        hexCenterResolver: ((UInt64) -> RedactedGeoPoint?)? = nil,
        gazetteerEntries: [GazetteerEntry] = [],
        privacyTrimSeed: UInt64 = 42
    ) async -> CGImage? {
        let resolution: TimeLapseVideoResolutionPreset = .hd1080p
        let width = resolution.widthPx
        let height = resolution.heightPx
        let activeZones = activePrivacyZones.filter(\.active)
        let extraTrimMeters: Double = {
            guard !activeZones.isEmpty else { return 0.0 }
            var x = privacyTrimSeed &+ 0x9E3779B97F4A7C15
            x = (x ^ (x >> 30)) &* 0xBF58476D1CE4E5B9
            x = (x ^ (x >> 27)) &* 0x94D049BB133111EB
            x = x ^ (x >> 31)
            let frac = Double(x >> 11) / Double(UInt64(1) << 53)
            return AtlasTimeLapseEngine.privacyExtraTrimMinMeters
                + frac * (AtlasTimeLapseEngine.privacyExtraTrimMaxMeters - AtlasTimeLapseEngine.privacyExtraTrimMinMeters)
        }()
        let effectivePrivacyMasks: [TimeLapseEffectivePrivacyMask] = activeZones.map { zone in
            TimeLapseEffectivePrivacyMask(
                effectiveCenterLatDeg: zone.effectiveCenterLatDeg,
                effectiveCenterLonDeg: zone.effectiveCenterLonDeg,
                baseRadiusMeters: zone.radiusMeters,
                extraTrimMeters: extraTrimMeters
            )
        }

        let resolveCenter: (UInt64) -> RedactedGeoPoint? = { hexId in
            if let pt = hexCenterResolver?(hexId) { return pt }
            if let pt = try? nativeCore?.cellToLatLng(hexId) {
                return RedactedGeoPoint(latDeg: pt.lat, lonDeg: pt.lon)
            }
            return H3CellGeometry.cellToLatLng(hexId)
        }

        let isPointMasked: (Double, Double) -> Bool = { lat, lon in
            effectivePrivacyMasks.contains { mask in
                LiveLocationFixFilter.haversineMeters(
                    lat1: lat, lon1: lon,
                    lat2: mask.effectiveCenterLatDeg, lon2: mask.effectiveCenterLonDeg
                ) <= mask.effectiveRadiusMeters
            }
        }

        // Collect strictly post-mask surviving hexes + masked segment coordinates for camera bbox (never reveal Home center!).
        var survivingHexUnlocks: [PersistedTimedHexUnlock] = []
        var fallbackCenters: [UInt64: RedactedGeoPoint] = [:]
        var bboxCoords: [RedactedGeoPoint] = []
        for hexId in ride.unlockedHexIds {
            guard let pt = resolveCenter(hexId) else { continue }
            if isPointMasked(pt.latDeg, pt.lonDeg) { continue }
            fallbackCenters[hexId] = pt
            bboxCoords.append(pt)
            survivingHexUnlocks.append(
                PersistedTimedHexUnlock(
                    hexId: hexId,
                    unlockedAtMs: ride.startedAtMs,
                    isSocialAndBackupEligible: !ride.provenance.sourceProvider.isHealthKit
                )
            )
        }
        for seg in maskedSegments {
            for pt in seg.points where pt.latDeg.isFinite && pt.lonDeg.isFinite {
                if isPointMasked(pt.latDeg, pt.lonDeg) { continue }
                bboxCoords.append(RedactedGeoPoint(latDeg: pt.latDeg, lonDeg: pt.lonDeg))
            }
        }
        if bboxCoords.isEmpty {
            for seg in maskedSegments {
                for pt in seg.points where pt.latDeg.isFinite && pt.lonDeg.isFinite {
                    bboxCoords.append(RedactedGeoPoint(latDeg: pt.latDeg, lonDeg: pt.lonDeg))
                }
            }
        }
        guard !bboxCoords.isEmpty else { return nil }

        var minLat = Double.infinity
        var maxLat = -Double.infinity
        var sortedLons = [Double]()
        sortedLons.reserveCapacity(bboxCoords.count)
        for c in bboxCoords {
            if c.latDeg < minLat { minLat = c.latDeg }
            if c.latDeg > maxLat { maxLat = c.latDeg }
            sortedLons.append(WebMercatorFrameProjector.normalizeLonDeg(c.lonDeg))
        }
        sortedLons.sort()
        let minLon: Double
        let maxLon: Double
        if sortedLons.count == 1 {
            minLon = sortedLons[0]
            maxLon = sortedLons[0]
        } else {
            var maxGap = (sortedLons[0] + 360.0) - sortedLons[sortedLons.count - 1]
            var gapAfterIdx = sortedLons.count - 1
            for i in 0..<(sortedLons.count - 1) {
                let gap = sortedLons[i + 1] - sortedLons[i]
                if gap > maxGap {
                    maxGap = gap
                    gapAfterIdx = i
                }
            }
            minLon = sortedLons[(gapAfterIdx + 1) % sortedLons.count]
            maxLon = sortedLons[gapAfterIdx]
        }

        let cameraFrame = WebMercatorFrameProjector.fitToGeoBounds(
            minLat: minLat,
            maxLat: maxLat,
            minLon: minLon,
            maxLon: maxLon,
            viewportWidthPx: width,
            viewportHeightPx: height,
            safeTopPx: 140,
            safeBottomPx: 440,
            safeSidePx: 72,
            minSpanMeters: TimeLapseVideoExportPlanner.minCameraSpanMeters
        )

        #if canImport(MapLibre) && canImport(UIKit)
        let baseMapImage: CGImage? = await mapProvider?.captureCleanTimeLapseBaseSnapshotAsync(
            theme: theme,
            cameraFrame: cameraFrame
        )
        #else
        let baseMapImage: CGImage? = nil
        #endif

        let colorSpace = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGBitmapInfo.byteOrder32Little.rawValue | CGImageAlphaInfo.premultipliedFirst.rawValue
        guard let ctx = CGContext(
            data: nil,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: width * 4,
            space: colorSpace,
            bitmapInfo: bitmapInfo
        ) else {
            return nil
        }

        ctx.translateBy(x: 0, y: CGFloat(height))
        ctx.scaleBy(x: 1, y: -1)

        let w = CGFloat(width)
        let h = CGFloat(height)
        let fullRect = CGRect(x: 0, y: 0, width: w, height: h)
        let mapFog = theme.mapFog
        let scaleUnit = w / 1080.0

        // 0. Base fill + real offline MapLibre snapshot (or deterministic vector fallback)
        ctx.setFillColor(cgColor(mapFog.land))
        ctx.fill(fullRect)
        let resolvedBackdrop = baseMapImage ?? renderFallbackMapBackdropForBounds(width: width, height: height, theme: theme, colorSpace: colorSpace)
        if let resolvedBackdrop {
            ctx.saveGState()
            ctx.translateBy(x: 0, y: h)
            ctx.scaleBy(x: 1, y: -1)
            ctx.draw(resolvedBackdrop, in: fullRect)
            ctx.restoreGState()
        }

        // 1. Sharp 120-deg H3 Fog-of-War union
        let sharpRunner = SharpHexNativeFogUnionRunner()
        defer { sharpRunner.close() }
        var resolvedByHex: [UInt64: FogCellResolved] = [:]
        if let nativeCore, !survivingHexUnlocks.isEmpty,
           let batch = try? nativeCore.batchResolveFogCells(survivingHexUnlocks.map(\.hexId)) {
            resolvedByHex.reserveCapacity(batch.count)
            for item in batch { resolvedByHex[item.cellId] = item }
        }
        let fogGeo = buildSharpHexUnionForPrefix(
            prefix: survivingHexUnlocks[...],
            resolvedByHex: resolvedByHex,
            fallbackCenters: fallbackCenters,
            privacyMasks: effectivePrivacyMasks,
            nativeCore: nativeCore,
            runner: sharpRunner,
            cameraFrame: cameraFrame,
            signature: UInt64(survivingHexUnlocks.count + 7)
        )

        let cloudPatternImage: CGImage? = {
            guard theme.mode != .sunlightHud,
                  let raw = Cartography35PatternAtlas.generateCloudTileStraightRgba(
                    sizePx: Cartography35PatternAtlas.cloudMacroSizePx,
                    seed: Cartography35PatternAtlas.cloudMacroSeed,
                    preset: Cartography35PatternAtlas.cloudMacroPreset(for: theme),
                    tuning: Cartography35CloudTuning.resolve(for: theme)
                  ) else {
                return nil
            }
            return Cartography35RgbaConverter.makeCGImageFromStraightRgba(
                raw,
                width: Cartography35PatternAtlas.cloudMacroSizePx,
                height: Cartography35PatternAtlas.cloudMacroSizePx
            )
        }()

        // 2. Fog veil + volumetric clouds with even-odd revealed holes
        let fogPath = CGMutablePath()
        fogPath.addRect(fullRect.insetBy(dx: -80, dy: -80))
        for ring in fogGeo.revealedHoles where ring.count >= 3 {
            appendRing(ring, frame: cameraFrame, to: fogPath)
        }
        for island in fogGeo.enclosedFogIslands where island.count >= 3 {
            appendRing(island, frame: cameraFrame, to: fogPath)
        }
        ctx.saveGState()
        ctx.addPath(fogPath)
        ctx.clip(using: .evenOdd)
        ctx.setFillColor(cgColor(mapFog.fogFill))
        ctx.fill(fullRect.insetBy(dx: -80, dy: -80))
        if let cloudPatternImage {
            let tileW = CGFloat(cloudPatternImage.width) * 0.72 * scaleUnit
            let tileH = CGFloat(cloudPatternImage.height) * 0.72 * scaleUnit
            ctx.setAlpha(CGFloat(min(max(mapFog.fogCloudMacro.alpha, 0.25), 0.78)))
            ctx.draw(cloudPatternImage, in: CGRect(x: 0, y: 0, width: tileW, height: tileH), byTiling: true)
            ctx.setAlpha(1.0)
        }
        ctx.restoreGState()

        // 3. Post-LOD geometric Privacy Zone mask (always covers active zones with fog + clouds)
        if !effectivePrivacyMasks.isEmpty {
            let pPath = CGMutablePath()
            for mask in effectivePrivacyMasks {
                pPath.addEllipse(in: privacyCirclePixelRect(mask: mask, frame: cameraFrame))
            }
            ctx.saveGState()
            ctx.addPath(pPath)
            ctx.clip()
            ctx.setFillColor(cgColor(mapFog.land))
            ctx.fill(fullRect.insetBy(dx: -80, dy: -80))
            ctx.setFillColor(cgColor(mapFog.fogFill))
            ctx.fill(fullRect.insetBy(dx: -80, dy: -80))
            if let cloudPatternImage {
                let tileW = CGFloat(cloudPatternImage.width) * 0.72 * scaleUnit
                let tileH = CGFloat(cloudPatternImage.height) * 0.72 * scaleUnit
                ctx.setAlpha(CGFloat(min(max(mapFog.fogCloudMacro.alpha, 0.25), 0.78)))
                ctx.draw(cloudPatternImage, in: CGRect(x: 0, y: 0, width: tileW, height: tileH), byTiling: true)
                ctx.setAlpha(1.0)
            }
            ctx.restoreGState()
        }

        // Clip interior hexes, frontier strokes, and route polylines OUT of every active Privacy Zone.
        ctx.saveGState()
        for mask in effectivePrivacyMasks {
            let outsideMask = CGMutablePath()
            outsideMask.addRect(fullRect.insetBy(dx: -80, dy: -80))
            outsideMask.addEllipse(in: privacyCirclePixelRect(mask: mask, frame: cameraFrame))
            ctx.addPath(outsideMask)
            ctx.clip(using: .evenOdd)
        }

        // 4. Subtle interior H3 hex facets
        if !fogGeo.internalFacetSegments.isEmpty && theme.mode != .sunlightHud {
            ctx.saveGState()
            ctx.setStrokeColor(cgColor(mapFog.frontierStroke, alphaOverride: 0.14))
            ctx.setLineWidth(max(1.0, 1.2 * scaleUnit))
            ctx.setLineJoin(.miter)
            ctx.setLineCap(.butt)
            for seg in fogGeo.internalFacetSegments where seg.count >= 2 {
                ctx.move(to: cameraFrame.project(latDeg: seg[0].latDeg, lonDeg: seg[0].lonDeg))
                ctx.addLine(to: cameraFrame.project(latDeg: seg[1].latDeg, lonDeg: seg[1].lonDeg))
            }
            ctx.strokePath()
            ctx.restoreGState()
        }

        // 5. Crisp 2-layer cased masked ride route segments (0 cross-zone chords, clipped flush to revealed H3 corridor at Privacy Zone cut)
        if !maskedSegments.isEmpty {
            let routePath = CGMutablePath()
            for segment in maskedSegments {
                let valid = segment.points.filter { $0.latDeg.isFinite && $0.lonDeg.isFinite }
                guard valid.count >= 2 else { continue }
                routePath.move(to: cameraFrame.project(latDeg: valid[0].latDeg, lonDeg: valid[0].lonDeg))
                for pt in valid.dropFirst() {
                    routePath.addLine(to: cameraFrame.project(latDeg: pt.latDeg, lonDeg: pt.lonDeg))
                }
            }
            ctx.saveGState()
            if !effectivePrivacyMasks.isEmpty && !fogGeo.revealedHoles.isEmpty {
                let revealedClip = CGMutablePath()
                for ring in fogGeo.revealedHoles where ring.count >= 3 {
                    appendRing(ring, frame: cameraFrame, to: revealedClip)
                }
                for island in fogGeo.enclosedFogIslands where island.count >= 3 {
                    appendRing(island, frame: cameraFrame, to: revealedClip)
                }
                ctx.addPath(revealedClip)
                ctx.clip(using: .evenOdd)
            }
            ctx.setLineCap(.round)
            ctx.setLineJoin(.round)
            ctx.addPath(routePath)
            ctx.setStrokeColor(cgColor(theme.rawColors.mapRouteCasing))
            ctx.setLineWidth(11.0 * scaleUnit)
            ctx.strokePath()

            ctx.addPath(routePath)
            ctx.setStrokeColor(cgColor(theme.rawColors.accentPrimary))
            ctx.setLineWidth(6.5 * scaleUnit)
            ctx.strokePath()
            ctx.restoreGState()
        }

        // 6. Razor-sharp 120-deg mitered frontier halo + stroke
        if !fogGeo.frontierRings.isEmpty {
            let frontierPath = CGMutablePath()
            for ring in fogGeo.frontierRings where ring.count >= 3 {
                appendRing(ring, frame: cameraFrame, to: frontierPath)
            }
            ctx.saveGState()
            ctx.setLineJoin(.miter)
            ctx.setLineCap(.butt)
            ctx.setMiterLimit(2.05)

            ctx.addPath(frontierPath)
            ctx.setStrokeColor(cgColor(mapFog.fogFrontierBloom, alphaOverride: 0.28))
            ctx.setLineWidth(max(3.0, 7.0 * scaleUnit))
            ctx.strokePath()

            ctx.addPath(frontierPath)
            ctx.setStrokeColor(cgColor(mapFog.frontierStroke))
            ctx.setLineWidth(max(1.5, 2.6 * scaleUnit))
            ctx.strokePath()
            ctx.restoreGState()
        }
        ctx.restoreGState()

        // 7. Collision-culled macro district/city labels above fog
        if !gazetteerEntries.isEmpty {
            let dummyPlan = TimeLapseVideoExportPlan(
                resolution: resolution,
                fps: 30,
                totalFrames: 1,
                durationSeconds: 1.0,
                cameraFrame: cameraFrame,
                timeline: .empty,
                frames: [],
                hasActivePrivacyZone: !effectivePrivacyMasks.isEmpty,
                effectivePrivacyMasks: effectivePrivacyMasks,
                privacyBadgeTextRu: "",
                footerBrandText: TimeLapseVideoExportPlanner.footerBrandText,
                attributionText: TimeLapseVideoExportPlanner.attributionText,
                cityNameRu: "",
                periodLabelRu: "",
                resolvedCentersByHexId: [:],
                contourRebuildFrameCount: 0
            )
            let macroLabels = selectCollisionCulledMacroLabels(entries: gazetteerEntries, plan: dummyPlan, maxCount: 10)
            for label in macroLabels {
                let fontSize = (label.isCity ? 26.0 : 21.0) * scaleUnit
                drawHaloText(
                    label.text,
                    at: label.point,
                    centered: true,
                    fontSize: fontSize,
                    weight: label.isCity ? .semibold : .medium,
                    textColor: cgColor(mapFog.labelPrimary),
                    haloColor: cgColor(mapFog.labelHalo, alphaOverride: 0.88),
                    haloWidth: 4.0 * scaleUnit,
                    in: ctx
                )
            }
        }

        return ctx.makeImage()
    }

    private static func renderFallbackMapBackdropForBounds(
        width: Int,
        height: Int,
        theme: TvTheme,
        colorSpace: CGColorSpace
    ) -> CGImage? {
        let bitmapInfo = CGBitmapInfo.byteOrder32Little.rawValue | CGImageAlphaInfo.premultipliedFirst.rawValue
        guard let ctx = CGContext(
            data: nil,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: width * 4,
            space: colorSpace,
            bitmapInfo: bitmapInfo
        ) else {
            return nil
        }
        let rect = CGRect(x: 0, y: 0, width: width, height: height)
        let m = theme.mapFog
        ctx.setFillColor(cgColor(m.land))
        ctx.fill(rect)
        ctx.setFillColor(cgColor(m.park, alphaOverride: 0.48))
        ctx.fill(CGRect(x: CGFloat(width) * 0.08, y: CGFloat(height) * 0.22, width: CGFloat(width) * 0.26, height: CGFloat(height) * 0.16))
        ctx.fill(CGRect(x: CGFloat(width) * 0.64, y: CGFloat(height) * 0.56, width: CGFloat(width) * 0.28, height: CGFloat(height) * 0.18))
        ctx.setStrokeColor(cgColor(m.water, alphaOverride: 0.72))
        ctx.setLineWidth(CGFloat(width) * 0.036)
        ctx.setLineCap(.round)
        ctx.move(to: CGPoint(x: 0, y: CGFloat(height) * 0.38))
        ctx.addCurve(
            to: CGPoint(x: CGFloat(width), y: CGFloat(height) * 0.62),
            control1: CGPoint(x: CGFloat(width) * 0.35, y: CGFloat(height) * 0.54),
            control2: CGPoint(x: CGFloat(width) * 0.65, y: CGFloat(height) * 0.44)
        )
        ctx.strokePath()
        return ctx.makeImage()
    }

    private static func renderFallbackMapBackdrop(
        plan: TimeLapseVideoExportPlan,
        theme: TvTheme,
        colorSpace: CGColorSpace
    ) -> CGImage? {
        let width = plan.resolution.widthPx
        let height = plan.resolution.heightPx
        let bitmapInfo = CGBitmapInfo.byteOrder32Little.rawValue | CGImageAlphaInfo.premultipliedFirst.rawValue
        guard let ctx = CGContext(
            data: nil,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: width * 4,
            space: colorSpace,
            bitmapInfo: bitmapInfo
        ) else {
            return nil
        }
        let rect = CGRect(x: 0, y: 0, width: width, height: height)
        let m = theme.mapFog
        ctx.setFillColor(cgColor(m.land))
        ctx.fill(rect)

        // Subtle cartographic park & arterial grid backdrop when MapLibre GL view is unavailable in headless tests.
        ctx.setFillColor(cgColor(m.park, alphaOverride: 0.48))
        ctx.fill(CGRect(x: CGFloat(width) * 0.08, y: CGFloat(height) * 0.22, width: CGFloat(width) * 0.26, height: CGFloat(height) * 0.16))
        ctx.fill(CGRect(x: CGFloat(width) * 0.64, y: CGFloat(height) * 0.56, width: CGFloat(width) * 0.28, height: CGFloat(height) * 0.18))

        ctx.setStrokeColor(cgColor(m.water, alphaOverride: 0.72))
        ctx.setLineWidth(CGFloat(width) * 0.036)
        ctx.setLineCap(.round)
        ctx.move(to: CGPoint(x: 0, y: CGFloat(height) * 0.38))
        ctx.addCurve(
            to: CGPoint(x: CGFloat(width), y: CGFloat(height) * 0.62),
            control1: CGPoint(x: CGFloat(width) * 0.35, y: CGFloat(height) * 0.54),
            control2: CGPoint(x: CGFloat(width) * 0.65, y: CGFloat(height) * 0.44)
        )
        ctx.strokePath()

        ctx.setStrokeColor(cgColor(m.roadMajor, alphaOverride: 0.65))
        ctx.setLineWidth(2.0)
        let cols = 8
        let rows = 14
        for c in 1..<cols {
            let x = CGFloat(width) * CGFloat(c) / CGFloat(cols)
            ctx.move(to: CGPoint(x: x, y: 0))
            ctx.addLine(to: CGPoint(x: x, y: CGFloat(height)))
        }
        for r in 1..<rows {
            let y = CGFloat(height) * CGFloat(r) / CGFloat(rows)
            ctx.move(to: CGPoint(x: 0, y: y))
            ctx.addLine(to: CGPoint(x: CGFloat(width), y: y))
        }
        ctx.strokePath()
        return ctx.makeImage()
    }

    internal static func formatCityPercentSummaryRu(
        cityNameRu: String,
        revealedHexCount: Int,
        cityPercentTenths: Int
    ) -> String {
        if revealedHexCount > 0 && cityPercentTenths <= 0 {
            return "\(cityNameRu) · открыто < 0,1%"
        }
        let pctDouble = Double(max(0, cityPercentTenths)) / 10.0
        let pctStr = String(format: "%.1f%%", pctDouble).replacingOccurrences(of: ".", with: ",")
        return "\(cityNameRu) · открыто \(pctStr)"
    }

    internal static func stripSnapshotAttribution(from styleJson: String) -> String {
        guard let data = styleJson.data(using: .utf8),
              var root = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              var sources = root["sources"] as? [String: Any] else {
            return styleJson
        }
        for (key, value) in sources {
            if var src = value as? [String: Any] {
                src.removeValue(forKey: "attribution")
                sources[key] = src
            }
        }
        root["sources"] = sources
        guard let outData = try? JSONSerialization.data(withJSONObject: root, options: [.sortedKeys]),
              let outStr = String(data: outData, encoding: .utf8) else {
            return styleJson
        }
        return outStr
    }

    private static func measureTextWidth(_ text: String, font: CTFont) -> CGFloat {
        let attrs: [NSAttributedString.Key: Any] = [
            NSAttributedString.Key(kCTFontAttributeName as String): font,
        ]
        let line = CTLineCreateWithAttributedString(NSAttributedString(string: text, attributes: attrs))
        return CGFloat(CTLineGetTypographicBounds(line, nil, nil, nil))
    }

    private static func drawGreenPrivacyShield(
        in rect: CGRect,
        fillColor: CGColor,
        checkColor: CGColor,
        in ctx: CGContext
    ) {
        let minX = rect.minX
        let maxX = rect.maxX
        let midX = rect.midX
        let minY = rect.minY
        let maxY = rect.maxY
        let w = rect.width
        let h = rect.height

        let shield = CGMutablePath()
        shield.move(to: CGPoint(x: midX, y: minY))
        shield.addLine(to: CGPoint(x: maxX - w * 0.08, y: minY + h * 0.16))
        shield.addLine(to: CGPoint(x: maxX - w * 0.08, y: minY + h * 0.50))
        shield.addQuadCurve(to: CGPoint(x: midX, y: maxY), control: CGPoint(x: maxX - w * 0.12, y: maxY - h * 0.16))
        shield.addQuadCurve(to: CGPoint(x: minX + w * 0.08, y: minY + h * 0.50), control: CGPoint(x: minX + w * 0.12, y: maxY - h * 0.16))
        shield.addLine(to: CGPoint(x: minX + w * 0.08, y: minY + h * 0.16))
        shield.closeSubpath()

        ctx.saveGState()
        ctx.addPath(shield)
        ctx.setFillColor(fillColor)
        ctx.fillPath()

        let check = CGMutablePath()
        check.move(to: CGPoint(x: minX + w * 0.30, y: minY + h * 0.52))
        check.addLine(to: CGPoint(x: minX + w * 0.45, y: minY + h * 0.67))
        check.addLine(to: CGPoint(x: minX + w * 0.72, y: minY + h * 0.36))
        ctx.addPath(check)
        ctx.setStrokeColor(checkColor)
        ctx.setLineWidth(max(1.5, w * 0.12))
        ctx.setLineCap(.round)
        ctx.setLineJoin(.round)
        ctx.strokePath()
        ctx.restoreGState()
    }

    private static func formatKmRu(_ km: Double) -> String {
        let safe = km.isFinite ? max(0.0, km) : 0.0
        return String(format: "%.1f км", safe).replacingOccurrences(of: ".", with: ",")
    }

    private static func russianHexWord(for count: Int) -> String {
        let mod100 = abs(count) % 100
        let mod10 = abs(count) % 10
        if mod10 == 1 && mod100 != 11 { return "гекс" }
        if (2...4).contains(mod10) && !(12...14).contains(mod100) { return "гекса" }
        return "гексов"
    }

    private static func appendRing(_ ring: [RedactedGeoPoint], frame: WebMercatorCameraFrame, to path: CGMutablePath) {
        guard let first = ring.first else { return }
        path.move(to: frame.project(latDeg: first.latDeg, lonDeg: first.lonDeg))
        for pt in ring.dropFirst() {
            path.addLine(to: frame.project(latDeg: pt.latDeg, lonDeg: pt.lonDeg))
        }
        path.closeSubpath()
    }

    private static func cgColor(_ rgba: TvColorRGBA, alphaOverride: Double? = nil) -> CGColor {
        let cs = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        let comps: [CGFloat] = [
            CGFloat(rgba.red),
            CGFloat(rgba.green),
            CGFloat(rgba.blue),
            CGFloat(alphaOverride ?? rgba.alpha),
        ]
        return CGColor(colorSpace: cs, components: comps) ?? CGColor(gray: 0.5, alpha: 1.0)
    }

    private enum TextAlign { case left, center, right }

    private static func makeTabularFont(size: CGFloat, weight: CTFontWeight) -> CTFont {
        let baseFont = CTFontCreateUIFontForLanguage(.system, size, nil) ?? CTFontCreateWithName("HelveticaNeue" as CFString, size, nil)
        let traits: [CFString: Any] = [kCTFontWeightTrait: weight.rawValue]
        let featureSettings: [[CFString: Any]] = [[
            kCTFontFeatureTypeIdentifierKey: kNumberSpacingType,
            kCTFontFeatureSelectorIdentifierKey: kMonospacedNumbersSelector,
        ]]
        let descriptor = CTFontDescriptorCreateWithAttributes([
            kCTFontTraitsAttribute: traits,
            kCTFontFeatureSettingsAttribute: featureSettings,
        ] as CFDictionary)
        return CTFontCreateCopyWithAttributes(baseFont, size, nil, descriptor)
    }

    private enum CTFontWeight {
        case regular, medium, semibold, bold
        var rawValue: CGFloat {
            switch self {
            case .regular: return 0.0
            case .medium: return 0.23
            case .semibold: return 0.30
            case .bold: return 0.40
            }
        }
    }

    private static func drawText(
        _ text: String,
        in rect: CGRect,
        alignment: TextAlign,
        fontSize: CGFloat,
        weight: CTFontWeight,
        color: CGColor,
        in ctx: CGContext
    ) {
        let font = makeTabularFont(size: fontSize, weight: weight)
        let attrs: [NSAttributedString.Key: Any] = [
            NSAttributedString.Key(kCTFontAttributeName as String): font,
            NSAttributedString.Key(kCTForegroundColorAttributeName as String): color,
        ]
        let attrStr = NSAttributedString(string: text, attributes: attrs)
        let line = CTLineCreateWithAttributedString(attrStr)
        let bounds = CTLineGetBoundsWithOptions(line, [])
        var drawX = rect.minX
        switch alignment {
        case .left: drawX = rect.minX
        case .center: drawX = rect.midX - bounds.width * 0.5
        case .right: drawX = rect.maxX - bounds.width
        }
        let baselineY = rect.midY + (bounds.height * 0.35)
        ctx.saveGState()
        ctx.textMatrix = CGAffineTransform(scaleX: 1, y: -1)
        ctx.textPosition = CGPoint(x: drawX, y: baselineY)
        CTLineDraw(line, ctx)
        ctx.restoreGState()
    }

    private static func drawHaloText(
        _ text: String,
        at point: CGPoint,
        centered: Bool,
        fontSize: CGFloat,
        weight: CTFontWeight,
        textColor: CGColor,
        haloColor: CGColor,
        haloWidth: CGFloat,
        in ctx: CGContext
    ) {
        let font = makeTabularFont(size: fontSize, weight: weight)
        let haloAttrs: [NSAttributedString.Key: Any] = [
            NSAttributedString.Key(kCTFontAttributeName as String): font,
            NSAttributedString.Key(kCTForegroundColorAttributeName as String): haloColor,
            NSAttributedString.Key(kCTStrokeColorAttributeName as String): haloColor,
            NSAttributedString.Key(kCTStrokeWidthAttributeName as String): NSNumber(value: Double(haloWidth)),
        ]
        let fillAttrs: [NSAttributedString.Key: Any] = [
            NSAttributedString.Key(kCTFontAttributeName as String): font,
            NSAttributedString.Key(kCTForegroundColorAttributeName as String): textColor,
        ]
        let haloLine = CTLineCreateWithAttributedString(NSAttributedString(string: text, attributes: haloAttrs))
        let fillLine = CTLineCreateWithAttributedString(NSAttributedString(string: text, attributes: fillAttrs))
        let bounds = CTLineGetBoundsWithOptions(fillLine, [])
        let x = centered ? (point.x - bounds.width * 0.5) : point.x
        let y = point.y + bounds.height * 0.35
        ctx.saveGState()
        ctx.textMatrix = CGAffineTransform(scaleX: 1, y: -1)
        ctx.textPosition = CGPoint(x: x, y: y)
        CTLineDraw(haloLine, ctx)
        ctx.textPosition = CGPoint(x: x, y: y)
        CTLineDraw(fillLine, ctx)
        ctx.restoreGState()
    }
}

#if canImport(MapLibre) && canImport(UIKit)
extension LiveMapLibreViewportProvider {
    /// Captures 1 clean 0°-pitch, 0°-bearing base MapLibre snapshot (fog OFF, puck OFF) aligned to `cameraFrame` for 9:16 MP4 compositing.
    public func captureCleanTimeLapseBaseSnapshotAsync(
        theme: TvTheme,
        cameraFrame: WebMercatorCameraFrame
    ) async -> CGImage? {
        IosWorldTileMapLibreBootstrap.install()
        guard let rawStyleJson = try? OfflineAtlasStyle.json(
            basemap: basemap,
            basemapSourceURLString: effectiveBasemapSourceURLString,
            packBBox: packBBox,
            packBBoxes: effectiveRegionalMaskBBoxes,
            overviewBasemap: overviewBasemap,
            theme: theme,
            relief: false
        ) else {
            return nil
        }
        // Strip source attribution from the temporary MP4 base snapshot style so MLNMapSnapshotter does not
        // duplicate bottom-right OpenFreeMap/OpenMapTiles watermarks beneath our mandatory © OpenStreetMap card footer.
        let styleJson = TimeLapseMp4Exporter.stripSnapshotAttribution(from: rawStyleJson)
        let tempStyleURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("traverse-timelapse-base-style-\(UUID().uuidString).json")
        guard (try? Data(styleJson.utf8).write(to: tempStyleURL, options: .atomic)) != nil else {
            return nil
        }
        let size = CGSize(width: cameraFrame.widthPx, height: cameraFrame.heightPx)
        let camera = MLNMapCamera(
            lookingAtCenter: CLLocationCoordinate2D(latitude: cameraFrame.centerLatDeg, longitude: cameraFrame.centerLonDeg),
            altitude: MLNAltitudeForZoomLevel(cameraFrame.zoom, 0.0, cameraFrame.centerLatDeg, size),
            pitch: 0.0,
            heading: 0.0
        )
        let options = MLNMapSnapshotOptions(styleURL: tempStyleURL, camera: camera, size: size)
        options.zoomLevel = cameraFrame.zoom
        options.scale = 1.0
        options.showsLogo = false
        options.showsAttribution = false

        let snapshotter = MLNMapSnapshotter(options: options)
        return await withCheckedContinuation { continuation in
            snapshotter.start { snapshot, _ in
                _ = snapshotter
                try? FileManager.default.removeItem(at: tempStyleURL)
                continuation.resume(returning: snapshot?.image.cgImage)
            }
        }
    }
}
#endif
