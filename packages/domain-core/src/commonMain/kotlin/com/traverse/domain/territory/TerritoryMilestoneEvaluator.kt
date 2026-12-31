package com.traverse.domain.territory

import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.RegionPack
import kotlinx.serialization.Serializable

fun interface HexNeighborResolver {
    fun neighborsOf(cell: HexId): Iterable<HexId>
}

@Serializable
enum class AchievementPillar {
    HEX_TOTAL,
    TERRITORY_ISLAND,
    REGION_MASTERY,
    QUESTS_COMPLETED,
}

data class TerritoryIslandStats(
    val largestIslandHexIds: Set<HexId>,
    val largestIslandCount: Int,
    val totalIslandCount: Int,
    val secondLargestIslandCount: Int,
) {
    init {
        require(largestIslandCount == largestIslandHexIds.size) {
            "largestIslandCount ($largestIslandCount) must match largestIslandHexIds.size (${largestIslandHexIds.size})"
        }
        require(totalIslandCount >= 0) { "totalIslandCount must be non-negative" }
        require(secondLargestIslandCount in 0..largestIslandCount) {
            "secondLargestIslandCount ($secondLargestIslandCount) must be in 0..$largestIslandCount"
        }
    }

    // INVARIANT: ADR-006 §5.2 — prevent accidental H3 cell leaks in logs/exceptions.
    override fun toString(): String = "TerritoryIslandStats(<redacted>)"

    companion object {
        val EMPTY: TerritoryIslandStats = TerritoryIslandStats(
            largestIslandHexIds = emptySet(),
            largestIslandCount = 0,
            totalIslandCount = 0,
            secondLargestIslandCount = 0,
        )
    }
}

data class RegionPackExplorationProgress(
    val packId: String,
    val totalRideableHexCount: Long,
    val unlockedShareableHexCount: Long,
    val isActivePack: Boolean = false,
) {
    init {
        require(packId.isNotBlank()) { "packId must not be blank" }
        require(totalRideableHexCount >= 0L) { "totalRideableHexCount must be non-negative" }
        require(unlockedShareableHexCount >= 0L) { "unlockedShareableHexCount must be non-negative" }
    }

    val masteryPercent: Double
        get() = if (totalRideableHexCount <= 0L) {
            0.0
        } else {
            ((unlockedShareableHexCount.toDouble() / totalRideableHexCount.toDouble()) * 100.0).coerceIn(0.0, 100.0)
        }

    override fun toString(): String = "RegionPackExplorationProgress(<redacted>)"

    companion object {
        // INVARIANT: Apple 5.1.3 — exclude APPLE_HEALTHKIT-only hexes from public region mastery progress.
        fun fromUnlockedHexes(
            pack: RegionPack,
            unlockedHexes: Iterable<Hex>,
            packHexIds: Set<HexId>? = null,
            isActivePack: Boolean = false,
        ): RegionPackExplorationProgress {
            var shareableCount = 0L
            for (hex in unlockedHexes) {
                if (!hex.isSocialAndBackupEligible) continue
                if (packHexIds == null || hex.id in packHexIds) {
                    shareableCount += 1L
                }
            }
            return RegionPackExplorationProgress(
                packId = pack.packId,
                totalRideableHexCount = pack.totalRideableHexCount,
                unlockedShareableHexCount = shareableCount,
                isActivePack = isActivePack,
            )
        }
    }
}

@Serializable
data class MilestoneAchievement(
    val code: String,
    val pillar: AchievementPillar,
    val threshold: Int,
    val currentValue: Int,
    val isUnlocked: Boolean,
) {
    init {
        require(code.isNotBlank()) { "MilestoneAchievement code must not be blank" }
        require(threshold > 0) { "MilestoneAchievement threshold must be positive" }
        require(currentValue >= 0) { "MilestoneAchievement currentValue must be non-negative" }
    }

    val progressFraction: Double
        get() = (currentValue.toDouble() / threshold.toDouble()).coerceIn(0.0, 1.0)
}

data class TerritoryMilestoneEvaluation(
    val islandStats: TerritoryIslandStats,
    val shareableHexCount: Int,
    val excludedHealthKitOnlyHexCount: Int,
    val activePackMasteryPercent: Double,
    val exploredPackCount: Int,
    val achievements: List<MilestoneAchievement>,
) {
    val unlockedAchievements: List<MilestoneAchievement>
        get() = achievements.filter { it.isUnlocked }

    fun achievementsForPillar(pillar: AchievementPillar): List<MilestoneAchievement> =
        achievements.filter { it.pillar == pillar }

    override fun toString(): String = "TerritoryMilestoneEvaluation(<redacted>)"
}

object TerritoryMilestoneEvaluator {
    const val AUTO_SHARE_COOLDOWN_MS: Long = 7L * 86_400_000L
    const val NEW_CHAPTER_PACK_THRESHOLD: Int = 2
    const val CODE_NEW_CHAPTER: String = "NEW_CHAPTER"

    val HEX_TOTAL_THRESHOLDS: List<Int> = listOf(100, 500, 1_000, 2_500, 5_000, 10_000)
    val TERRITORY_ISLAND_THRESHOLDS: List<Int> = listOf(25, 100, 250, 500, 1_000, 2_500)
    val REGION_MASTERY_PERCENT_THRESHOLDS: List<Int> = listOf(25, 50, 75, 90)
    val QUESTS_COMPLETED_THRESHOLDS: List<Int> = listOf(1, 5, 15, 50)

    // INVARIANT: Apple 5.1.3 — exclude APPLE_HEALTHKIT-only hexes from public milestones, islands, and postcards.
    fun filterShareableHexes(unlockedHexes: Iterable<Hex>): Set<Hex> =
        unlockedHexes.filterTo(LinkedHashSet()) { it.isSocialAndBackupEligible }

    fun computeShareableIslands(
        unlockedHexes: Iterable<Hex>,
        neighborResolver: HexNeighborResolver,
    ): TerritoryIslandStats {
        val shareableIds = HashSet<HexId>()
        for (hex in unlockedHexes) {
            if (hex.isSocialAndBackupEligible) {
                shareableIds.add(hex.id)
            }
        }
        return computeIslands(shareableIds, neighborResolver)
    }

    fun computeIslands(
        hexIds: Set<HexId>,
        neighborResolver: HexNeighborResolver,
    ): TerritoryIslandStats {
        if (hexIds.isEmpty()) return TerritoryIslandStats.EMPTY

        val unvisited = HashSet<Long>(hexIds.size * 2)
        val orderedSeeds = LongArray(hexIds.size)
        var seedIndex = 0
        for (hex in hexIds) {
            val raw = hex.raw
            unvisited.add(raw)
            orderedSeeds[seedIndex++] = raw
        }
        orderedSeeds.sort()

        val queue = ArrayDeque<Long>()
        var largestComponent: ArrayList<Long>? = null
        var largestCount = 0
        var secondLargestCount = 0
        var totalIslandCount = 0

        for (seedRaw in orderedSeeds) {
            if (!unvisited.remove(seedRaw)) continue

            totalIslandCount += 1
            val component = ArrayList<Long>()
            queue.addLast(seedRaw)

            while (queue.isNotEmpty()) {
                val currentRaw = queue.removeFirst()
                component.add(currentRaw)
                for (neighbor in neighborResolver.neighborsOf(HexId(currentRaw))) {
                    val neighborRaw = neighbor.raw
                    if (unvisited.remove(neighborRaw)) {
                        queue.addLast(neighborRaw)
                    }
                }
            }

            val size = component.size
            if (size > largestCount) {
                secondLargestCount = largestCount
                largestCount = size
                largestComponent = component
            } else if (size > secondLargestCount) {
                secondLargestCount = size
            }
        }

        val largestHexIds = LinkedHashSet<HexId>(largestCount)
        if (largestComponent != null) {
            for (raw in largestComponent) {
                largestHexIds.add(HexId(raw))
            }
        }

        return TerritoryIslandStats(
            largestIslandHexIds = largestHexIds,
            largestIslandCount = largestCount,
            totalIslandCount = totalIslandCount,
            secondLargestIslandCount = secondLargestCount,
        )
    }

    fun evaluateAchievements(
        unlockedHexes: Set<Hex>,
        neighborResolver: HexNeighborResolver,
        regionPacks: List<RegionPackExplorationProgress> = emptyList(),
        completedQuestsCount: Int = 0,
    ): TerritoryMilestoneEvaluation {
        require(completedQuestsCount >= 0) { "completedQuestsCount must be non-negative" }

        val shareableHexIds = HashSet<HexId>(unlockedHexes.size)
        var excludedHkOnly = 0
        for (hex in unlockedHexes) {
            if (hex.isSocialAndBackupEligible) {
                shareableHexIds.add(hex.id)
            } else {
                excludedHkOnly += 1
            }
        }

        val shareableCount = shareableHexIds.size
        val islandStats = computeIslands(shareableHexIds, neighborResolver)

        val activePack = regionPacks.firstOrNull { it.isActivePack } ?: regionPacks.firstOrNull()
        val activeMasteryPercent = activePack?.masteryPercent ?: 0.0
        val activeMasteryFloorInt = activePack?.let {
            floorPercentInt(it.unlockedShareableHexCount, it.totalRideableHexCount)
        } ?: 0
        val exploredPackCount = regionPacks.count { it.unlockedShareableHexCount > 0L }

        val achievements = buildList {
            for (threshold in HEX_TOTAL_THRESHOLDS) {
                add(
                    MilestoneAchievement(
                        code = "HEX_TOTAL_$threshold",
                        pillar = AchievementPillar.HEX_TOTAL,
                        threshold = threshold,
                        currentValue = shareableCount,
                        isUnlocked = shareableCount >= threshold,
                    ),
                )
            }
            for (threshold in TERRITORY_ISLAND_THRESHOLDS) {
                add(
                    MilestoneAchievement(
                        code = "TERRITORY_ISLAND_$threshold",
                        pillar = AchievementPillar.TERRITORY_ISLAND,
                        threshold = threshold,
                        currentValue = islandStats.largestIslandCount,
                        isUnlocked = islandStats.largestIslandCount >= threshold,
                    ),
                )
            }
            for (percentThreshold in REGION_MASTERY_PERCENT_THRESHOLDS) {
                val reached = activePack != null && meetsPercentThreshold(
                    unlockedCount = activePack.unlockedShareableHexCount,
                    totalCount = activePack.totalRideableHexCount,
                    percentThreshold = percentThreshold,
                )
                add(
                    MilestoneAchievement(
                        code = "REGION_MASTERY_$percentThreshold",
                        pillar = AchievementPillar.REGION_MASTERY,
                        threshold = percentThreshold,
                        currentValue = activeMasteryFloorInt,
                        isUnlocked = reached,
                    ),
                )
            }
            add(
                MilestoneAchievement(
                    code = CODE_NEW_CHAPTER,
                    pillar = AchievementPillar.REGION_MASTERY,
                    threshold = NEW_CHAPTER_PACK_THRESHOLD,
                    currentValue = exploredPackCount,
                    isUnlocked = exploredPackCount >= NEW_CHAPTER_PACK_THRESHOLD,
                ),
            )
            for (threshold in QUESTS_COMPLETED_THRESHOLDS) {
                add(
                    MilestoneAchievement(
                        code = "QUESTS_COMPLETED_$threshold",
                        pillar = AchievementPillar.QUESTS_COMPLETED,
                        threshold = threshold,
                        currentValue = completedQuestsCount,
                        isUnlocked = completedQuestsCount >= threshold,
                    ),
                )
            }
        }

        return TerritoryMilestoneEvaluation(
            islandStats = islandStats,
            shareableHexCount = shareableCount,
            excludedHealthKitOnlyHexCount = excludedHkOnly,
            activePackMasteryPercent = activeMasteryPercent,
            exploredPackCount = exploredPackCount,
            achievements = achievements,
        )
    }

    fun canTriggerAutoSharePrompt(
        lastPromptEpochMs: Long?,
        effectiveNowMs: Long,
    ): Boolean {
        if (lastPromptEpochMs == null) return true
        if (effectiveNowMs < lastPromptEpochMs) return false
        return (effectiveNowMs - lastPromptEpochMs) >= AUTO_SHARE_COOLDOWN_MS
    }

    private fun floorPercentInt(
        unlockedCount: Long,
        totalCount: Long,
    ): Int {
        if (totalCount <= 0L || unlockedCount <= 0L) return 0
        if (unlockedCount >= totalCount) return 100
        val safeMulLimit = Long.MAX_VALUE / 100L
        return if (unlockedCount <= safeMulLimit) {
            ((unlockedCount * 100L) / totalCount).toInt().coerceIn(0, 100)
        } else {
            ((unlockedCount.toDouble() / totalCount.toDouble()) * 100.0).toInt().coerceIn(0, 100)
        }
    }

    internal fun meetsPercentThreshold(
        unlockedCount: Long,
        totalCount: Long,
        percentThreshold: Int,
    ): Boolean {
        if (totalCount <= 0L || unlockedCount <= 0L) return false
        if (unlockedCount >= totalCount) return true
        val safeMulLimit = Long.MAX_VALUE / 100L
        return if (unlockedCount <= safeMulLimit && totalCount <= safeMulLimit) {
            unlockedCount * 100L >= totalCount * percentThreshold.toLong()
        } else {
            (unlockedCount.toDouble() / totalCount.toDouble()) * 100.0 >= percentThreshold.toDouble()
        }
    }
}
