package com.traverse.domain.territory

import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.RegionPack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TerritoryMilestoneEvaluatorTest {
    private fun lineNeighborResolver(maxId: Long): HexNeighborResolver = HexNeighborResolver { cell ->
        val raw = cell.raw
        buildList {
            // Mirror H3 gridDisk(k=1) behavior by including origin cell itself plus adjacent cells.
            add(cell)
            if (raw > 1L) add(HexId(raw - 1L))
            if (raw < maxId) add(HexId(raw + 1L))
            // Also emit an out-of-set neighbor to ensure BFS ignores non-unlocked neighbors.
            add(HexId(maxId + 999_999L))
        }
    }

    private fun hex(raw: Long, provenance: Int = Hex.PROVENANCE_NATIVE_GPS): Hex =
        Hex(id = HexId(raw), firstUnlockedAtMs = 1_000L, provenanceBitmask = provenance)

    @Test
    fun computeIslandsHandlesEmptySingleMultipleAndEqualComponents() {
        val empty = TerritoryMilestoneEvaluator.computeIslands(emptySet(), lineNeighborResolver(100L))
        assertEquals(TerritoryIslandStats.EMPTY, empty)

        val single = TerritoryMilestoneEvaluator.computeIslands(setOf(HexId(42L)), lineNeighborResolver(100L))
        assertEquals(1, single.largestIslandCount)
        assertEquals(1, single.totalIslandCount)
        assertEquals(0, single.secondLargestIslandCount)
        assertEquals(setOf(HexId(42L)), single.largestIslandHexIds)

        // Components: [1..5] (size 5), [10..12] (size 3), [20..21] (size 2), [30] (size 1)
        val hexIds = (listOf(1L, 2L, 3L, 4L, 5L, 10L, 11L, 12L, 20L, 21L, 30L))
            .mapTo(LinkedHashSet()) { HexId(it) }
        val stats = TerritoryMilestoneEvaluator.computeIslands(hexIds, lineNeighborResolver(100L))
        assertEquals(5, stats.largestIslandCount)
        assertEquals(3, stats.secondLargestIslandCount)
        assertEquals(4, stats.totalIslandCount)
        assertEquals((1L..5L).mapTo(LinkedHashSet()) { HexId(it) }, stats.largestIslandHexIds)

        // Equal top components: [1..4] and [10..13]
        val equalHexIds = (listOf(1L, 2L, 3L, 4L, 10L, 11L, 12L, 13L))
            .mapTo(LinkedHashSet()) { HexId(it) }
        val equalStats = TerritoryMilestoneEvaluator.computeIslands(equalHexIds, lineNeighborResolver(100L))
        assertEquals(4, equalStats.largestIslandCount)
        assertEquals(4, equalStats.secondLargestIslandCount)
        assertEquals(2, equalStats.totalIslandCount)
        assertEquals((1L..4L).mapTo(LinkedHashSet()) { HexId(it) }, equalStats.largestIslandHexIds)
    }

    @Test
    fun computeIslandsHandles15000HexLinearChainWithoutStackOverflow() {
        val chainLength = 15_000L
        val chain = HashSet<HexId>(chainLength.toInt())
        for (i in 1L..chainLength) {
            chain.add(HexId(i))
        }

        val stats = TerritoryMilestoneEvaluator.computeIslands(chain, lineNeighborResolver(chainLength))
        assertEquals(15_000, stats.largestIslandCount)
        assertEquals(15_000, stats.largestIslandHexIds.size)
        assertEquals(1, stats.totalIslandCount)
        assertEquals(0, stats.secondLargestIslandCount)
    }

    @Test
    fun apple513ExcludesHealthKitOnlyHexesFromShareableIslandsAndMilestones() {
        // Two native islands [1..2] and [4..6] separated by HK-only bridge at 3, plus HK-only cluster [20..50].
        val unlocked = linkedSetOf(
            hex(1L, Hex.PROVENANCE_NATIVE_GPS),
            hex(2L, Hex.PROVENANCE_FILE_IMPORT_FIT),
            hex(3L, Hex.PROVENANCE_APPLE_HEALTHKIT),
            hex(4L, Hex.PROVENANCE_FILE_IMPORT_GPX),
            hex(5L, Hex.PROVENANCE_FILE_IMPORT_TCX),
            hex(6L, Hex.PROVENANCE_NATIVE_GPS),
        )
        for (i in 20L..50L) {
            unlocked.add(hex(i, Hex.PROVENANCE_APPLE_HEALTHKIT))
        }

        val resolver = lineNeighborResolver(100L)
        val shareableIslands = TerritoryMilestoneEvaluator.computeShareableIslands(unlocked, resolver)
        assertEquals(3, shareableIslands.largestIslandCount)
        assertEquals(2, shareableIslands.secondLargestIslandCount)
        assertEquals(2, shareableIslands.totalIslandCount)
        assertEquals(setOf(HexId(4L), HexId(5L), HexId(6L)), shareableIslands.largestIslandHexIds)

        val evaluation = TerritoryMilestoneEvaluator.evaluateAchievements(
            unlockedHexes = unlocked,
            neighborResolver = resolver,
        )
        assertEquals(5, evaluation.shareableHexCount)
        assertEquals(32, evaluation.excludedHealthKitOnlyHexCount)
        assertEquals(3, evaluation.islandStats.largestIslandCount)
        // Even though total unlocked = 37 (>= 25) and HK-only island = 31 (>= 25), TERRITORY_ISLAND_25 stays locked!
        val island25 = evaluation.achievements.single { it.code == "TERRITORY_ISLAND_25" }
        assertFalse(island25.isUnlocked)
        assertEquals(3, island25.currentValue)

        // Graduating hex 3 with a native witness merges [1..6] into a single 6-hex shareable island.
        val graduatedUnlocked = unlocked.mapTo(LinkedHashSet()) { h ->
            if (h.id == HexId(3L)) {
                hex(3L, Hex.PROVENANCE_APPLE_HEALTHKIT or Hex.PROVENANCE_NATIVE_GPS)
            } else {
                h
            }
        }
        val graduatedIslands = TerritoryMilestoneEvaluator.computeShareableIslands(graduatedUnlocked, resolver)
        assertEquals(6, graduatedIslands.largestIslandCount)
        assertEquals(1, graduatedIslands.totalIslandCount)
        assertEquals(0, graduatedIslands.secondLargestIslandCount)

        val pack = RegionPack(
            packId = "ru-spe-saint-petersburg",
            name = "Saint Petersburg",
            packVersion = "2026.12.1",
            graphEpochId = "epoch-1",
            hexDenominatorVersion = 1,
            valhallaTileIds = listOf("2/000/863398"),
            totalRideableHexCount = 10L,
            sizeBytes = 50_000_000L,
        )
        val packProgress = RegionPackExplorationProgress.fromUnlockedHexes(
            pack = pack,
            unlockedHexes = unlocked,
            isActivePack = true,
        )
        assertEquals(5L, packProgress.unlockedShareableHexCount)
        assertEquals(50.0, packProgress.masteryPercent, 1e-6)
    }

    @Test
    fun evaluateAchievementsCoversAllFourPillarsMasteryThresholdsAndNewChapter() {
        val hexes = (1L..1_000L).mapTo(LinkedHashSet()) { hex(it, Hex.PROVENANCE_NATIVE_GPS) }
        // Contiguous chain [1..300] (size 300) + isolated hexes [301..1000]
        val resolver = HexNeighborResolver { cell ->
            val raw = cell.raw
            if (raw in 1L..300L) {
                buildList {
                    if (raw > 1L) add(HexId(raw - 1L))
                    if (raw < 300L) add(HexId(raw + 1L))
                }
            } else {
                emptyList()
            }
        }
        // Active pack: 261 / 290 == exact 90% (also guards IEEE-754 89.99999999999999 edge case)
        val spb = RegionPackExplorationProgress(
            packId = "ru-spe-saint-petersburg",
            totalRideableHexCount = 290L,
            unlockedShareableHexCount = 261L,
            isActivePack = true,
        )
        val moscow = RegionPackExplorationProgress(
            packId = "ru-mow-moscow",
            totalRideableHexCount = 1_000L,
            unlockedShareableHexCount = 12L,
            isActivePack = false,
        )

        val eval = TerritoryMilestoneEvaluator.evaluateAchievements(
            unlockedHexes = hexes,
            neighborResolver = resolver,
            regionPacks = listOf(moscow, spb),
            completedQuestsCount = 15,
        )

        assertEquals(1_000, eval.shareableHexCount)
        assertEquals(0, eval.excludedHealthKitOnlyHexCount)
        assertEquals(300, eval.islandStats.largestIslandCount)
        assertEquals(2, eval.exploredPackCount)
        assertEquals(90.0, eval.activePackMasteryPercent, 1e-9)

        val byCode = eval.achievements.associateBy { it.code }
        // HEX_TOTAL: 100, 500, 1000 unlocked; 2500, 5000, 10000 locked
        assertEquals(listOf("HEX_TOTAL_100", "HEX_TOTAL_500", "HEX_TOTAL_1000"),
            eval.achievementsForPillar(AchievementPillar.HEX_TOTAL).filter { it.isUnlocked }.map { it.code })
        assertFalse(byCode.getValue("HEX_TOTAL_2500").isUnlocked)
        assertFalse(byCode.getValue("HEX_TOTAL_5000").isUnlocked)
        assertFalse(byCode.getValue("HEX_TOTAL_10000").isUnlocked)

        // TERRITORY_ISLAND: 25, 100, 250 unlocked; 500, 1000, 2500 locked
        assertEquals(listOf("TERRITORY_ISLAND_25", "TERRITORY_ISLAND_100", "TERRITORY_ISLAND_250"),
            eval.achievementsForPillar(AchievementPillar.TERRITORY_ISLAND).filter { it.isUnlocked }.map { it.code })
        assertFalse(byCode.getValue("TERRITORY_ISLAND_500").isUnlocked)
        assertFalse(byCode.getValue("TERRITORY_ISLAND_2500").isUnlocked)

        // REGION_MASTERY: 25%, 50%, 75%, 90% + NEW_CHAPTER all unlocked
        assertEquals(
            listOf("REGION_MASTERY_25", "REGION_MASTERY_50", "REGION_MASTERY_75", "REGION_MASTERY_90", "NEW_CHAPTER"),
            eval.achievementsForPillar(AchievementPillar.REGION_MASTERY).filter { it.isUnlocked }.map { it.code },
        )
        assertEquals(90, byCode.getValue("REGION_MASTERY_90").currentValue)

        // QUESTS_COMPLETED: 1, 5, 15 unlocked; 50 locked
        assertEquals(listOf("QUESTS_COMPLETED_1", "QUESTS_COMPLETED_5", "QUESTS_COMPLETED_15"),
            eval.achievementsForPillar(AchievementPillar.QUESTS_COMPLETED).filter { it.isUnlocked }.map { it.code })
        assertFalse(byCode.getValue("QUESTS_COMPLETED_50").isUnlocked)

        // Verify partial mastery (74.9%) and single explored pack (< 2 -> NEW_CHAPTER locked)
        val partialEval = TerritoryMilestoneEvaluator.evaluateAchievements(
            unlockedHexes = emptySet(),
            neighborResolver = resolver,
            regionPacks = listOf(
                RegionPackExplorationProgress(
                    packId = "ru-mow-moscow",
                    totalRideableHexCount = 1_000L,
                    unlockedShareableHexCount = 749L,
                    isActivePack = true,
                ),
                RegionPackExplorationProgress(
                    packId = "ru-spe-saint-petersburg",
                    totalRideableHexCount = 1_000L,
                    unlockedShareableHexCount = 0L,
                    isActivePack = false,
                ),
            ),
            completedQuestsCount = 50,
        )
        val partialByCode = partialEval.achievements.associateBy { it.code }
        assertTrue(partialByCode.getValue("REGION_MASTERY_25").isUnlocked)
        assertTrue(partialByCode.getValue("REGION_MASTERY_50").isUnlocked)
        assertFalse(partialByCode.getValue("REGION_MASTERY_75").isUnlocked)
        assertFalse(partialByCode.getValue("REGION_MASTERY_90").isUnlocked)
        assertFalse(partialByCode.getValue("NEW_CHAPTER").isUnlocked)
        assertTrue(partialByCode.getValue("QUESTS_COMPLETED_50").isUnlocked)
    }

    @Test
    fun autoShareCooldownEnforcesStrictSevenDayWindowAndMonotonicClock() {
        val t0 = 1_765_000_000_000L
        val sevenDays = 7L * 86_400_000L

        assertTrue(TerritoryMilestoneEvaluator.canTriggerAutoSharePrompt(null, t0))
        assertFalse(TerritoryMilestoneEvaluator.canTriggerAutoSharePrompt(t0, t0))
        assertFalse(TerritoryMilestoneEvaluator.canTriggerAutoSharePrompt(t0, t0 + sevenDays - 1L))
        assertTrue(TerritoryMilestoneEvaluator.canTriggerAutoSharePrompt(t0, t0 + sevenDays))
        assertTrue(TerritoryMilestoneEvaluator.canTriggerAutoSharePrompt(t0, t0 + sevenDays + 1_000L))
        // Backward clock rollback must never trigger an auto-share prompt early.
        assertFalse(TerritoryMilestoneEvaluator.canTriggerAutoSharePrompt(t0, t0 - 1_000L))
    }

    @Test
    fun territoryModelsRedactToStringPerGate9() {
        val secretHex = HexId.fromHexString("8a1f1d48a4b7fff")
        val stats = TerritoryIslandStats(
            largestIslandHexIds = setOf(secretHex),
            largestIslandCount = 1,
            totalIslandCount = 1,
            secondLargestIslandCount = 0,
        )
        val progress = RegionPackExplorationProgress(
            packId = "ru-spe-saint-petersburg",
            totalRideableHexCount = 10_000L,
            unlockedShareableHexCount = 2_500L,
            isActivePack = true,
        )
        val eval = TerritoryMilestoneEvaluator.evaluateAchievements(
            unlockedHexes = setOf(Hex(secretHex, 1_000L, Hex.PROVENANCE_NATIVE_GPS)),
            neighborResolver = HexNeighborResolver { emptyList() },
            regionPacks = listOf(progress),
        )

        assertEquals("TerritoryIslandStats(<redacted>)", stats.toString())
        assertEquals("RegionPackExplorationProgress(<redacted>)", progress.toString())
        assertEquals("TerritoryMilestoneEvaluation(<redacted>)", eval.toString())

        val combined = "$stats | $progress | $eval"
        for (forbidden in listOf("8a1f1d48a4b7fff", secretHex.raw.toString(), "ru-spe-saint-petersburg")) {
            assertFalse(combined.contains(forbidden), "Redacted toString() leaked '$forbidden': $combined")
        }
    }
}
