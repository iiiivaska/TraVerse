package com.traverse.domain.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DomainModelsTest {
    private val rng = Random(101)
    private fun id(ts: Long = 1_765_094_400_000L): UuidV7 = UuidV7.generate(ts, rng)

    @Test
    fun hexProvenanceGraduationDistinguishesHealthKitOnlyFromGraduatedHex() {
        val hexId = HexId.fromHexString("8a1f1d4a894ffff")
        val hkOnly = Hex(
            id = hexId,
            firstUnlockedAtMs = 1_000L,
            provenanceBitmask = Hex.PROVENANCE_APPLE_HEALTHKIT,
        )
        assertTrue(hkOnly.isHealthKitOnly)
        assertFalse(hkOnly.hasNativeOrFileWitness)
        assertFalse(hkOnly.isSocialAndBackupEligible)

        val graduated = Hex(
            id = hexId,
            firstUnlockedAtMs = 1_000L,
            provenanceBitmask = Hex.PROVENANCE_APPLE_HEALTHKIT or Hex.PROVENANCE_NATIVE_GPS,
        )
        assertFalse(graduated.isHealthKitOnly)
        assertTrue(graduated.hasNativeOrFileWitness)
        assertTrue(graduated.isSocialAndBackupEligible)
    }

    @Test
    fun healthKitRideProvenanceEnforcesSocialVisibilityFalse() {
        val defaultHk = RideProvenance(sourceProvider = SourceProvider.APPLE_HEALTHKIT)
        assertFalse(defaultHk.socialVisibilityEligible)

        assertFailsWith<IllegalArgumentException> {
            RideProvenance(
                sourceProvider = SourceProvider.APPLE_HEALTHKIT,
                socialVisibilityEligible = true,
            )
        }
    }

    @Test
    fun privacyZoneEnforces500MeterMinimumForHome() {
        assertFailsWith<IllegalArgumentException> {
            PrivacyZone(
                id = id(),
                name = "Home",
                kind = PrivacyZoneKind.HOME,
                centerLatDeg = 52.5145,
                centerLonDeg = 13.3501,
                radiusMeters = 499.9,
                jitterLatDeg = 0.001,
                jitterLonDeg = -0.001,
                createdAtMs = 1_000L,
            )
        }

        val validHome = PrivacyZone(
            id = id(),
            name = "Home",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = 52.5145,
            centerLonDeg = 13.3501,
            radiusMeters = 500.0,
            jitterLatDeg = 0.001,
            jitterLonDeg = -0.001,
            createdAtMs = 1_000L,
        )
        assertEquals(52.5155, validHome.effectiveCenterLatDeg, 1e-9)
        assertEquals(13.3491, validHome.effectiveCenterLonDeg, 1e-9)
    }

    @Test
    fun canonicalContextModelsValidateInvariants() {
        val riderId = id()
        val bike = Bike(
            id = id(),
            name = "Gravel Explorer",
            brand = "Canyon",
            model = "Grizl",
            isPrimary = true,
            cumulativeDistanceMeters = 125_000.0,
            createdAtMs = 1_000L,
        )
        val schedule = MaintenanceSchedule(
            id = id(),
            bikeId = bike.id,
            componentName = "Chain",
            intervalMeters = 3_000_000.0,
            lastServicedOdometerMeters = -179_900.0,
        )
        assertEquals(bike.id, schedule.bikeId)
        assertEquals(-179_900.0, schedule.lastServicedOdometerMeters, 1e-6)
        assertFailsWith<IllegalArgumentException> {
            MaintenanceSchedule(
                id = id(),
                bikeId = bike.id,
                componentName = "Chain",
                intervalMeters = 300_000.0,
                lastServicedOdometerMeters = Double.NaN,
            )
        }

        val route = Route(
            id = id(),
            name = "Tiergarten Loop",
            encodedPolyline = "_p~iF~ps|U_ulLnnqC_mqNvxq`@",
            distanceMeters = 18_400.0,
            createdAtMs = 2_000L,
        )
        val quest = Quest(
            id = id(),
            regionPackId = "de-berlin",
            title = "East Frontier",
            targetHexIds = setOf(HexId(0x8a1f1d4a894ffffL)),
            suggestedRoute = route,
            createdAtMs = 2_000L,
        )
        val pack = RegionPack(
            packId = "de-berlin",
            name = "Berlin",
            packVersion = "2026.12.1",
            graphEpochId = "epoch-2026-12",
            hexDenominatorVersion = 1,
            valhallaTileIds = listOf("2/000/123", "2/000/124"),
            totalRideableHexCount = 42_000L,
            sizeBytes = 84_000_000L,
            isDownloaded = true,
            isHomePack = true,
        )
        val achievement = Achievement(
            id = id(),
            code = "HEX_100",
            title = "First 100 Hexes",
            targetHexCount = 100,
            unlockedAtMs = 5_000L,
        )
        val importRecord = ActivityImport(
            id = id(),
            sourceProvider = SourceProvider.FILE_IMPORT_FIT,
            externalSourceId = "fit-001",
            archiveHash = "abc123",
            entryPath = "activities/001.fit",
            status = ActivityImportStatus.IMPORTED,
            importedAtMs = 3_000L,
        )
        val territory = Territory(
            riderId = riderId,
            unlockedHexes = setOf(
                Hex(HexId(1001L), 1_000L, Hex.PROVENANCE_NATIVE_GPS),
                Hex(HexId(1002L), 1_000L, Hex.PROVENANCE_APPLE_HEALTHKIT),
            ),
            totalAreaSqMeters = 30_000.0,
        )

        assertTrue(achievement.isUnlocked)
        assertEquals(2, territory.totalHexCount)
        assertEquals(1, territory.socialEligibleHexes.size)
        assertEquals("epoch-2026-12", pack.graphEpochId)
        assertEquals(QuestStatus.ACTIVE, quest.status)
        assertEquals(ActivityImportStatus.IMPORTED, importRecord.status)
    }
}
