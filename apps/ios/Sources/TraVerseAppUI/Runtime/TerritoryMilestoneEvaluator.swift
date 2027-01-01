import Foundation
import TraVerseAppCore

public enum TerritoryAchievementPillar: String, CaseIterable, Codable, Equatable, Hashable, Sendable, Identifiable {
    case hexTotal = "HEX_TOTAL"
    case territoryIsland = "TERRITORY_ISLAND"
    case regionMastery = "REGION_MASTERY"
    case questsCompleted = "QUESTS_COMPLETED"

    public var id: String { rawValue }

    public var titleRu: String {
        switch self {
        case .hexTotal: return "Исследователь"
        case .territoryIsland: return "Остров территории"
        case .regionMastery: return "Освоение региона"
        case .questsCompleted: return "Квесты и ритм"
        }
    }
}

public struct TerritoryIslandStats: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let largestIslandHexIds: Set<UInt64>
    public let largestIslandCount: Int
    public let totalIslandCount: Int
    public let secondLargestIslandCount: Int

    public var description: String { "TerritoryIslandStats(<redacted>)" }
    public var debugDescription: String { "TerritoryIslandStats(<redacted>)" }

    public init(
        largestIslandHexIds: Set<UInt64>,
        largestIslandCount: Int,
        totalIslandCount: Int,
        secondLargestIslandCount: Int
    ) {
        self.largestIslandHexIds = largestIslandHexIds
        self.largestIslandCount = max(0, largestIslandCount)
        self.totalIslandCount = max(0, totalIslandCount)
        self.secondLargestIslandCount = max(0, min(secondLargestIslandCount, max(0, largestIslandCount)))
    }

    public static let empty = TerritoryIslandStats(
        largestIslandHexIds: [],
        largestIslandCount: 0,
        totalIslandCount: 0,
        secondLargestIslandCount: 0
    )
}

public struct RegionPackExplorationInput: Equatable, Hashable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let packId: String
    public let totalRideableHexCount: Int
    public let unlockedShareableHexCount: Int
    public let isActivePack: Bool

    public var description: String { "RegionPackExplorationInput(<redacted>)" }
    public var debugDescription: String { "RegionPackExplorationInput(<redacted>)" }

    public init(
        packId: String,
        totalRideableHexCount: Int,
        unlockedShareableHexCount: Int,
        isActivePack: Bool = false
    ) {
        self.packId = packId
        self.totalRideableHexCount = max(0, totalRideableHexCount)
        self.unlockedShareableHexCount = max(0, unlockedShareableHexCount)
        self.isActivePack = isActivePack
    }
}

public struct InstalledRegionPackDescriptor: Equatable, Sendable {
    public let packId: String
    public let totalRideableHexCount: Int
    public let bbox: RegionPackCatalogBBox?
    public let displayName: String?
    public let installedBBox: RegionPackCatalogBBox?

    public init(
        packId: String,
        totalRideableHexCount: Int,
        bbox: RegionPackCatalogBBox? = nil,
        displayName: String? = nil,
        installedBBox: RegionPackCatalogBBox? = nil
    ) {
        self.packId = packId
        self.totalRideableHexCount = max(0, totalRideableHexCount)
        self.bbox = bbox
        self.displayName = displayName
        self.installedBBox = installedBBox
    }
}

public struct TerritoryMilestoneAchievement: Codable, Equatable, Hashable, Sendable, Identifiable {
    public var id: String { code }
    public let code: String
    public let pillar: TerritoryAchievementPillar
    public let threshold: Int
    public let currentValue: Int
    public let isUnlocked: Bool

    public var progressFraction: Double {
        guard threshold > 0 else { return 0.0 }
        return min(max(Double(currentValue) / Double(threshold), 0.0), 1.0)
    }

    public init(
        code: String,
        pillar: TerritoryAchievementPillar,
        threshold: Int,
        currentValue: Int,
        isUnlocked: Bool
    ) {
        self.code = code
        self.pillar = pillar
        self.threshold = max(1, threshold)
        self.currentValue = max(0, currentValue)
        self.isUnlocked = isUnlocked
    }
}

public struct TerritoryAchievementPillarSnapshot: Equatable, Hashable, Sendable, Identifiable {
    public var id: String { pillar.rawValue }
    public let pillar: TerritoryAchievementPillar
    public let titleRu: String
    public let progressLabel: String
    public let badgeSummary: String
    public let progressFraction: Double
    public let unlockedCount: Int
    public let totalCount: Int

    public init(
        pillar: TerritoryAchievementPillar,
        titleRu: String,
        progressLabel: String,
        badgeSummary: String,
        progressFraction: Double,
        unlockedCount: Int,
        totalCount: Int
    ) {
        self.pillar = pillar
        self.titleRu = titleRu
        self.progressLabel = progressLabel
        self.badgeSummary = badgeSummary
        self.progressFraction = min(max(progressFraction, 0.0), 1.0)
        self.unlockedCount = max(0, unlockedCount)
        self.totalCount = max(0, totalCount)
    }
}

public struct TerritoryDashboardSnapshot: Equatable, Sendable {
    public var regionName: String
    public var shareableHexCount: Int
    public var masteryPercentInt: Int
    public var masteryProgressFraction: Double
    public var reachedMilestonePercent: Int?
    public var nextMilestonePercent: Int?
    public var nextMilestoneText: String
    public var largestIslandCount: Int
    public var totalIslandCount: Int
    public var unlockedAchievementsCount: Int
    public var totalAchievementsCount: Int
    public var pillars: [TerritoryAchievementPillarSnapshot]
    public var islandStats: TerritoryIslandStats

    public init(
        regionName: String = "Атлас",
        shareableHexCount: Int = 0,
        masteryPercentInt: Int = 0,
        masteryProgressFraction: Double = 0.0,
        reachedMilestonePercent: Int? = nil,
        nextMilestonePercent: Int? = 25,
        nextMilestoneText: String = "Следующая веха: 25% региона",
        largestIslandCount: Int = 0,
        totalIslandCount: Int = 0,
        unlockedAchievementsCount: Int = 0,
        totalAchievementsCount: Int = 21,
        pillars: [TerritoryAchievementPillarSnapshot] = Self.defaultEmptyPillars,
        islandStats: TerritoryIslandStats = .empty
    ) {
        self.regionName = regionName
        self.shareableHexCount = max(0, shareableHexCount)
        self.masteryPercentInt = max(0, min(100, masteryPercentInt))
        self.masteryProgressFraction = min(max(masteryProgressFraction, 0.0), 1.0)
        self.reachedMilestonePercent = reachedMilestonePercent
        self.nextMilestonePercent = nextMilestonePercent
        self.nextMilestoneText = nextMilestoneText
        self.largestIslandCount = max(0, largestIslandCount)
        self.totalIslandCount = max(0, totalIslandCount)
        self.unlockedAchievementsCount = max(0, unlockedAchievementsCount)
        self.totalAchievementsCount = max(0, totalAchievementsCount)
        self.pillars = pillars
        self.islandStats = islandStats
    }

    public static let defaultEmptyPillars: [TerritoryAchievementPillarSnapshot] = [
        TerritoryAchievementPillarSnapshot(pillar: .hexTotal, titleRu: "Исследователь", progressLabel: "0 / 100 H3", badgeSummary: "0/6", progressFraction: 0.0, unlockedCount: 0, totalCount: 6),
        TerritoryAchievementPillarSnapshot(pillar: .territoryIsland, titleRu: "Остров территории", progressLabel: "0 / 25 H3", badgeSummary: "0/6", progressFraction: 0.0, unlockedCount: 0, totalCount: 6),
        TerritoryAchievementPillarSnapshot(pillar: .regionMastery, titleRu: "Освоение региона", progressLabel: "0% / 25%", badgeSummary: "0/5", progressFraction: 0.0, unlockedCount: 0, totalCount: 5),
        TerritoryAchievementPillarSnapshot(pillar: .questsCompleted, titleRu: "Квесты и ритм", progressLabel: "0 / 1", badgeSummary: "0/4", progressFraction: 0.0, unlockedCount: 0, totalCount: 4),
    ]

    public static let empty = TerritoryDashboardSnapshot()
}

public struct MilestoneHexDot: Equatable, Sendable {
    public let normalizedX: Double
    public let normalizedY: Double
    public let isLargestIsland: Bool
    public let isFrontier: Bool

    public init(normalizedX: Double, normalizedY: Double, isLargestIsland: Bool, isFrontier: Bool) {
        self.normalizedX = normalizedX
        self.normalizedY = normalizedY
        self.isLargestIsland = isLargestIsland
        self.isFrontier = isFrontier
    }
}

public struct MilestoneNormalizedPoint: Equatable, Sendable {
    public let x: Double
    public let y: Double

    public init(x: Double, y: Double) {
        self.x = x
        self.y = y
    }
}

public struct MilestonePostcardSpec: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let regionName: String
    public let headlineText: String
    public let islandStatText: String
    public let unlockedHexesText: String
    public let achievementBadgeText: String
    public let headerBadgeText: String
    public let privacyBadgeText: String
    public let privacySummaryText: String
    public let privacyRadiusMeters: Int?
    public let showPrivacyZoneChip: Bool
    public let attributionText: String
    public let dots: [MilestoneHexDot]
    public let privacyZoneMarkers: [MilestoneNormalizedPoint]
    public let maskedOutHexCount: Int

    public var privacyStatusLabelRu: String {
        guard showPrivacyZoneChip else {
            return "Зона «Дом» не настроена"
        }
        if let radius = privacyRadiusMeters {
            return "Дом скрыт (\(PrivacyZoneUiSnapshot.formatRadiusRu(Double(radius))))"
        }
        return "Дом скрыт"
    }

    public var description: String { "MilestonePostcardSpec(<redacted>)" }
    public var debugDescription: String { "MilestonePostcardSpec(<redacted>)" }

    public init(
        regionName: String,
        headlineText: String,
        islandStatText: String,
        unlockedHexesText: String,
        achievementBadgeText: String,
        headerBadgeText: String,
        privacyBadgeText: String,
        privacySummaryText: String,
        privacyRadiusMeters: Int? = nil,
        showPrivacyZoneChip: Bool,
        attributionText: String = "© OpenStreetMap contributors",
        dots: [MilestoneHexDot] = [],
        privacyZoneMarkers: [MilestoneNormalizedPoint] = [],
        maskedOutHexCount: Int = 0
    ) {
        self.regionName = regionName
        self.headlineText = headlineText
        self.islandStatText = islandStatText
        self.unlockedHexesText = unlockedHexesText
        self.achievementBadgeText = achievementBadgeText
        self.headerBadgeText = headerBadgeText
        self.privacyBadgeText = privacyBadgeText
        self.privacySummaryText = privacySummaryText
        self.privacyRadiusMeters = privacyRadiusMeters
        self.showPrivacyZoneChip = showPrivacyZoneChip
        self.attributionText = attributionText
        self.dots = dots
        self.privacyZoneMarkers = privacyZoneMarkers
        self.maskedOutHexCount = max(0, maskedOutHexCount)
    }
}

public enum TerritoryMilestoneEvaluator {
    public static let hexTotalThresholds: [Int] = [100, 500, 1_000, 2_500, 5_000, 10_000]
    public static let territoryIslandThresholds: [Int] = [25, 100, 250, 500, 1_000, 2_500]
    public static let regionMasteryPercentThresholds: [Int] = [25, 50, 75, 90]
    public static let questsCompletedThresholds: [Int] = [1, 5, 15, 50]
    public static let newChapterPackThreshold: Int = 2
    public static let newChapterCode: String = "NEW_CHAPTER"
    public static let privacyZoneBufferMeters: Double = 100.0
    public static let osmAttributionText: String = "© OpenStreetMap contributors"
    private static let maxRenderedHexes: Int = 900

    // INVARIANT: Iterative O(N) H3 BFS (no recursion) — zero stack overflow risk on 50k+ hexes.
    public static func computeIslands(
        hexIds: Set<UInt64>,
        neighborsOf: (UInt64) -> [UInt64]
    ) -> TerritoryIslandStats {
        guard !hexIds.isEmpty else { return .empty }

        var unvisited = hexIds
        let orderedSeeds = hexIds.sorted()
        var queue: [UInt64] = []
        queue.reserveCapacity(min(hexIds.count, 1024))

        var largestComponent: [UInt64] = []
        var largestCount = 0
        var secondLargestCount = 0
        var totalIslandCount = 0

        for seed in orderedSeeds {
            guard unvisited.remove(seed) != nil else { continue }
            totalIslandCount += 1

            var component: [UInt64] = []
            queue.removeAll(keepingCapacity: true)
            queue.append(seed)
            var head = 0

            while head < queue.count {
                let current = queue[head]
                head += 1
                component.append(current)
                for neighbor in neighborsOf(current) {
                    if unvisited.remove(neighbor) != nil {
                        queue.append(neighbor)
                    }
                }
            }

            let count = component.count
            if count > largestCount {
                secondLargestCount = largestCount
                largestCount = count
                largestComponent = component
            } else if count > secondLargestCount {
                secondLargestCount = count
            }
        }

        return TerritoryIslandStats(
            largestIslandHexIds: Set(largestComponent),
            largestIslandCount: largestCount,
            totalIslandCount: totalIslandCount,
            secondLargestIslandCount: secondLargestCount
        )
    }

    // INVARIANT: Apple 5.1.3 — intersect strictly shareable (non-APPLE_HEALTHKIT) hexes against EACH installed pack's TVHX hex_index.bin.zst (bbox fallback only if index absent; fail closed to 0 otherwise so foreign-city hexes never inflate mastery % or falsely unlock NEW_CHAPTER).
    public static func buildRegionPackExplorationProgress(
        installedPacks: [InstalledRegionPackDescriptor],
        activePackId: String?,
        shareableHexIds: Set<UInt64>,
        countInPackHexIndex: (_ packId: String, _ shareableHexIds: Set<UInt64>) -> Int?,
        hexCenterResolver: (_ cellId: UInt64) -> RedactedGeoPoint? = { _ in nil }
    ) -> [RegionPackExplorationInput] {
        guard !installedPacks.isEmpty else { return [] }
        var centerCache: [UInt64: RedactedGeoPoint?] = [:]
        return installedPacks.enumerated().map { idx, pack in
            let isActive = pack.packId == activePackId || (activePackId == nil && idx == 0)
            let inPackCount: Int
            if shareableHexIds.isEmpty {
                inPackCount = 0
            } else if let indexedCount = countInPackHexIndex(pack.packId, shareableHexIds) {
                inPackCount = max(0, indexedCount)
            } else if let bbox = pack.bbox {
                var matched = 0
                for cellId in shareableHexIds {
                    let center: RedactedGeoPoint?
                    if let cached = centerCache[cellId] {
                        center = cached
                    } else {
                        let resolved = hexCenterResolver(cellId)
                        centerCache[cellId] = resolved
                        center = resolved
                    }
                    if let center,
                       center.lonDeg >= bbox.minLon, center.lonDeg <= bbox.maxLon,
                       center.latDeg >= bbox.minLat, center.latDeg <= bbox.maxLat {
                        matched += 1
                    }
                }
                inPackCount = matched
            } else {
                inPackCount = 0
            }
            return RegionPackExplorationInput(
                packId: pack.packId,
                totalRideableHexCount: pack.totalRideableHexCount,
                unlockedShareableHexCount: inPackCount,
                isActivePack: isActive
            )
        }
    }

    // INVARIANT: Apple 5.1.3 — callers MUST pass strictly shareable (non-APPLE_HEALTHKIT) hex IDs from main.sqlite.
    public static func evaluateDashboard(
        shareableHexIds: Set<UInt64>,
        regionName: String,
        activePackTotalRideableHexCount: Int,
        activePackUnlockedShareableHexCount: Int? = nil,
        regionPacks: [RegionPackExplorationInput]? = nil,
        exploredPackCount: Int = 1,
        completedQuestsCount: Int = 0,
        neighborsOf: (UInt64) -> [UInt64]
    ) -> TerritoryDashboardSnapshot {
        let safeRegion = regionName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "Атлас" : regionName
        let shareableCount = shareableHexIds.count
        let islandStats = computeIslands(hexIds: shareableHexIds, neighborsOf: neighborsOf)

        let activeUnlockedForMastery: Int
        let activeTotalForMastery: Int
        let effectiveExploredPacks: Int
        if let regionPacks, !regionPacks.isEmpty {
            let activePack = regionPacks.first(where: \.isActivePack) ?? regionPacks.first
            activeUnlockedForMastery = activePackUnlockedShareableHexCount ?? activePack?.unlockedShareableHexCount ?? 0
            let resolvedPackTotal = activePack?.totalRideableHexCount ?? 0
            activeTotalForMastery = resolvedPackTotal > 0 ? resolvedPackTotal : activePackTotalRideableHexCount
            effectiveExploredPacks = regionPacks.filter { $0.unlockedShareableHexCount > 0 }.count
        } else {
            activeUnlockedForMastery = activePackUnlockedShareableHexCount ?? shareableCount
            activeTotalForMastery = activePackTotalRideableHexCount
            effectiveExploredPacks = shareableCount > 0 ? max(0, exploredPackCount) : 0
        }

        let masteryPercent: Double
        let masteryFloorInt: Int
        if activeTotalForMastery > 0 {
            masteryPercent = min(max((Double(activeUnlockedForMastery) / Double(activeTotalForMastery)) * 100.0, 0.0), 100.0)
            masteryFloorInt = min(100, max(0, Int((Int64(activeUnlockedForMastery) * 100) / Int64(activeTotalForMastery))))
        } else {
            masteryPercent = 0.0
            masteryFloorInt = 0
        }
        let masteryRoundedInt = max(0, min(100, Int(masteryPercent.rounded())))

        let safeQuests = max(0, completedQuestsCount)

        var achievements: [TerritoryMilestoneAchievement] = []
        for threshold in hexTotalThresholds {
            achievements.append(TerritoryMilestoneAchievement(
                code: "HEX_TOTAL_\(threshold)",
                pillar: .hexTotal,
                threshold: threshold,
                currentValue: shareableCount,
                isUnlocked: shareableCount >= threshold
            ))
        }
        for threshold in territoryIslandThresholds {
            achievements.append(TerritoryMilestoneAchievement(
                code: "TERRITORY_ISLAND_\(threshold)",
                pillar: .territoryIsland,
                threshold: threshold,
                currentValue: islandStats.largestIslandCount,
                isUnlocked: islandStats.largestIslandCount >= threshold
            ))
        }
        for percentThreshold in regionMasteryPercentThresholds {
            let reached = activeTotalForMastery > 0 &&
                Int64(activeUnlockedForMastery) * 100 >= Int64(activeTotalForMastery) * Int64(percentThreshold)
            achievements.append(TerritoryMilestoneAchievement(
                code: "REGION_MASTERY_\(percentThreshold)",
                pillar: .regionMastery,
                threshold: percentThreshold,
                currentValue: masteryFloorInt,
                isUnlocked: reached
            ))
        }
        achievements.append(TerritoryMilestoneAchievement(
            code: newChapterCode,
            pillar: .regionMastery,
            threshold: newChapterPackThreshold,
            currentValue: effectiveExploredPacks,
            isUnlocked: effectiveExploredPacks >= newChapterPackThreshold
        ))
        for threshold in questsCompletedThresholds {
            achievements.append(TerritoryMilestoneAchievement(
                code: "QUESTS_COMPLETED_\(threshold)",
                pillar: .questsCompleted,
                threshold: threshold,
                currentValue: safeQuests,
                isUnlocked: safeQuests >= threshold
            ))
        }

        let pillars: [TerritoryAchievementPillarSnapshot] = [
            buildPillarSnapshot(pillar: .hexTotal, unitSuffix: " H3", items: achievements.filter { $0.pillar == .hexTotal }),
            buildPillarSnapshot(pillar: .territoryIsland, unitSuffix: " H3", items: achievements.filter { $0.pillar == .territoryIsland }),
            buildPillarSnapshot(pillar: .regionMastery, unitSuffix: "%", items: achievements.filter { $0.pillar == .regionMastery }),
            buildPillarSnapshot(pillar: .questsCompleted, unitSuffix: "", items: achievements.filter { $0.pillar == .questsCompleted }),
        ]

        let reachedMilestone = regionMasteryPercentThresholds.last { masteryRoundedInt >= $0 }
        let nextMilestone = regionMasteryPercentThresholds.first { masteryRoundedInt < $0 }
        let nextText = nextMilestone.map { "Следующая веха: \($0)% региона" } ?? "Веха 90% региона достигнута!"

        return TerritoryDashboardSnapshot(
            regionName: safeRegion,
            shareableHexCount: shareableCount,
            masteryPercentInt: masteryRoundedInt,
            masteryProgressFraction: masteryPercent / 100.0,
            reachedMilestonePercent: reachedMilestone,
            nextMilestonePercent: nextMilestone,
            nextMilestoneText: nextText,
            largestIslandCount: islandStats.largestIslandCount,
            totalIslandCount: islandStats.totalIslandCount,
            unlockedAchievementsCount: achievements.filter(\.isUnlocked).count,
            totalAchievementsCount: achievements.count,
            pillars: pillars,
            islandStats: islandStats
        )
    }

    // INVARIANT: Apple 5.1.3 & ADR-003 §2.5 — strictly render non-HealthKit hexes outside active Privacy Zones (+100 m buffer).
    public static func buildMilestonePostcardSpec(
        dashboard: TerritoryDashboardSnapshot,
        shareableHexIds: Set<UInt64>,
        activePrivacyZones: [PersistedPrivacyZone],
        hexCenterResolver: (UInt64) -> RedactedGeoPoint?,
        neighborsOf: (UInt64) -> [UInt64],
        includesHealthKitVisualsOnDevice: Bool = false
    ) -> MilestonePostcardSpec {
        let activeZones = activePrivacyZones.filter(\.active)
        let hasPrivacyZone = !activeZones.isEmpty

        var surviving: [(UInt64, RedactedGeoPoint)] = []
        var maskedOutCount = 0
        for cell in shareableHexIds.sorted() {
            guard let center = hexCenterResolver(cell),
                  center.latDeg.isFinite, center.lonDeg.isFinite else { continue }
            let isInsideZone = activeZones.contains { zone in
                let threshold = zone.radiusMeters + privacyZoneBufferMeters
                let dist = haversineMeters(
                    lat1: center.latDeg,
                    lon1: center.lonDeg,
                    lat2: zone.effectiveCenterLatDeg,
                    lon2: zone.effectiveCenterLonDeg
                )
                return dist <= threshold
            }
            if isInsideZone {
                maskedOutCount += 1
            } else {
                surviving.append((cell, center))
            }
        }

        let islandSet = dashboard.islandStats.largestIslandHexIds
        let capped: [(UInt64, RedactedGeoPoint)]
        if surviving.count <= maxRenderedHexes {
            capped = surviving
        } else {
            let islandFirst = surviving.filter { islandSet.contains($0.0) }
            let rest = surviving.filter { !islandSet.contains($0.0) }
            let combined = islandFirst + rest
            let step = max(1, combined.count / maxRenderedHexes)
            capped = combined.enumerated().compactMap { idx, item in idx % step == 0 ? item : nil }.prefix(maxRenderedHexes).map { $0 }
        }

        var dots: [MilestoneHexDot] = []
        var zoneMarkers: [MilestoneNormalizedPoint] = []
        if !capped.isEmpty {
            let minLat = capped.map(\.1.latDeg).min() ?? 0
            let maxLat = capped.map(\.1.latDeg).max() ?? 0
            let minLon = capped.map(\.1.lonDeg).min() ?? 0
            let maxLon = capped.map(\.1.lonDeg).max() ?? 0
            let midLatRad = ((minLat + maxLat) * 0.5) * .pi / 180.0
            let lonScale = min(max(cos(midLatRad), 0.15), 1.0)
            let spanX = max((maxLon - minLon) * lonScale, 1e-4)
            let spanY = max(maxLat - minLat, 1e-4)
            let padX = 0.14
            let padTop = 0.18
            let padBottom = 0.28
            let drawW = 1.0 - padX * 2.0
            let drawH = 1.0 - padTop - padBottom
            let scale = min(drawW / spanX, drawH / spanY)
            let projW = spanX * scale
            let projH = spanY * scale
            let offsetX = padX + (drawW - projW) * 0.5
            let offsetY = padTop + (drawH - projH) * 0.5

            dots = capped.map { cell, coord in
                let nx = offsetX + (coord.lonDeg - minLon) * lonScale * scale
                let ny = offsetY + (maxLat - coord.latDeg) * scale
                let isIsland = islandSet.contains(cell)
                let isFrontier = isIsland && neighborsOf(cell).contains { neighbor in
                    neighbor != cell && !islandSet.contains(neighbor)
                }
                return MilestoneHexDot(
                    normalizedX: nx,
                    normalizedY: ny,
                    isLargestIsland: isIsland,
                    isFrontier: isFrontier
                )
            }

            zoneMarkers = activeZones.compactMap { zone in
                let nx = offsetX + (zone.effectiveCenterLonDeg - minLon) * lonScale * scale
                let ny = offsetY + (maxLat - zone.effectiveCenterLatDeg) * scale
                guard (0.0...1.0).contains(nx), (0.0...1.0).contains(ny) else { return nil }
                return MilestoneNormalizedPoint(x: nx, y: ny)
            }
        }

        let safeRegion = dashboard.regionName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "Атлас" : dashboard.regionName
        let headline: String
        if let reached = dashboard.reachedMilestonePercent {
            headline = "\(safeRegion.uppercased()) · ОСВОЕНО \(reached)%"
        } else {
            headline = "\(safeRegion.uppercased()) · \(dashboard.masteryPercentInt)% (ЦЕЛЬ \(dashboard.nextMilestonePercent ?? 90)%)"
        }
        let achievementBadge: String
        if let reached = dashboard.reachedMilestonePercent {
            achievementBadge = "ВЕХА \(reached)% · \(dashboard.unlockedAchievementsCount)/\(dashboard.totalAchievementsCount) ДОСТИЖЕНИЙ"
        } else {
            achievementBadge = "ДОСТИЖЕНИЯ · \(dashboard.unlockedAchievementsCount)/\(dashboard.totalAchievementsCount)"
        }

        let primaryZoneRadiusMeters: Int? = activeZones
            .map { Int($0.radiusMeters.rounded()) }
            .max()
        let formattedRadius = primaryZoneRadiusMeters.map { PrivacyZoneUiSnapshot.formatRadiusRu(Double($0)) }

        let privacySummaryText: String
        if includesHealthKitVisualsOnDevice {
            privacySummaryText = hasPrivacyZone
                ? "Зона «Дом» скрыта (\(formattedRadius ?? "500 м")) · локально, без биометрии"
                : "Зона «Дом» не настроена · локально, без биометрии (задайте зону в Настройках)"
        } else {
            privacySummaryText = hasPrivacyZone
                ? "Зона «Дом» скрыта (\(formattedRadius ?? "500 м")) · без данных Apple Health"
                : "Зона «Дом» не настроена · можно добавить в Настройках"
        }

        return MilestonePostcardSpec(
            regionName: safeRegion,
            headlineText: headline,
            islandStatText: "Связная зона · \(dashboard.largestIslandCount) участков",
            unlockedHexesText: "\(dashboard.shareableHexCount) исследованных участков",
            achievementBadgeText: achievementBadge,
            headerBadgeText: hasPrivacyZone ? "ДОМ СКРЫТ" : "ЗОНА НЕ ЗАДАНА",
            privacyBadgeText: hasPrivacyZone
                ? "Дом скрыт (\(formattedRadius ?? "500 м"))"
                : "Зона «Дом» не настроена",
            privacySummaryText: privacySummaryText,
            privacyRadiusMeters: primaryZoneRadiusMeters,
            showPrivacyZoneChip: hasPrivacyZone,
            attributionText: osmAttributionText,
            dots: dots,
            privacyZoneMarkers: zoneMarkers,
            maskedOutHexCount: maskedOutCount
        )
    }

    private static func buildPillarSnapshot(
        pillar: TerritoryAchievementPillar,
        unitSuffix: String,
        items: [TerritoryMilestoneAchievement]
    ) -> TerritoryAchievementPillarSnapshot {
        let unlocked = items.filter(\.isUnlocked).count
        let total = items.count
        let focusList = (pillar == .regionMastery) ? items.filter { $0.code != newChapterCode } : items
        let focus = focusList.first { !$0.isUnlocked } ?? focusList.last
        let progressLabel: String
        if let focus {
            progressLabel = "\(formatGroupedInt(focus.currentValue)) / \(formatGroupedInt(focus.threshold))\(unitSuffix)"
        } else {
            progressLabel = "0"
        }
        return TerritoryAchievementPillarSnapshot(
            pillar: pillar,
            titleRu: pillar.titleRu,
            progressLabel: progressLabel,
            badgeSummary: "\(unlocked)/\(total)",
            progressFraction: focus?.progressFraction ?? 0.0,
            unlockedCount: unlocked,
            totalCount: total
        )
    }

    private static func formatGroupedInt(_ value: Int) -> String {
        let formatter = NumberFormatter()
        formatter.numberStyle = .decimal
        formatter.groupingSeparator = " "
        return formatter.string(from: NSNumber(value: max(0, value))) ?? "\(max(0, value))"
    }

    private static func haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double) -> Double {
        let r = 6_371_000.0
        let dLat = (lat2 - lat1) * .pi / 180.0
        let dLon = (lon2 - lon1) * .pi / 180.0
        let a = sin(dLat / 2.0) * sin(dLat / 2.0) +
            cos(lat1 * .pi / 180.0) * cos(lat2 * .pi / 180.0) *
            sin(dLon / 2.0) * sin(dLon / 2.0)
        return 2.0 * r * atan2(sqrt(a), sqrt(max(0.0, 1.0 - a)))
    }
}
