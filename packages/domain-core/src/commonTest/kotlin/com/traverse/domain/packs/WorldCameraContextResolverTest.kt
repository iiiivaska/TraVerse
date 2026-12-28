package com.traverse.domain.packs

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.quest.RegionBBox
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorldCameraContextResolverTest {
    private val moscowBBox = RegionBBox(minLat = 55.55, maxLat = 55.95, minLon = 37.25, maxLon = 37.95)
    private val moscowRegionBBox = RegionBBox(minLat = 54.25, maxLat = 56.95, minLon = 35.15, maxLon = 40.25)
    private val spbBBox = RegionBBox(minLat = 59.78, maxLat = 60.13, minLon = 29.62, maxLon = 30.63)
    private val lenOblastBBox = RegionBBox(minLat = 58.40, maxLat = 61.30, minLon = 27.75, maxLon = 35.75)
    private val kazanBBox = RegionBBox(minLat = 54.75, maxLat = 56.50, minLon = 48.25, maxLon = 53.50)
    private val yaroslavlBBox = RegionBBox(minLat = 56.50, maxLat = 58.50, minLon = 38.50, maxLon = 42.25)
    private val minskBBox = RegionBBox(minLat = 53.80, maxLat = 53.99, minLon = 27.32, maxLon = 27.74)

    private val moscowCenter = GeoCoordinate(latDeg = 55.7558, lonDeg = 37.6173)
    private val kolomnaInMoscowOblast = GeoCoordinate(latDeg = 55.0950, lonDeg = 38.7650)
    private val spbCenter = GeoCoordinate(latDeg = 59.9343, lonDeg = 30.3351)
    private val kazanCenter = GeoCoordinate(latDeg = 55.7961, lonDeg = 49.1064)
    private val oceanCoord = GeoCoordinate(latDeg = 0.0, lonDeg = -140.0)

    private fun samplePacks(
        moscowDownloaded: Boolean = true,
        moscowRegionDownloaded: Boolean = true,
        minskDownloaded: Boolean = true,
        kazanProgress: Double? = null,
    ): List<WorldRegionPackDescriptor> = listOf(
        WorldRegionPackDescriptor(
            packId = "ru-mow-moscow",
            displayName = "Москва",
            bbox = moscowBBox,
            sizeBytes = 96_951_338L,
            totalRideableHexCount = 80_000L,
            isDownloaded = moscowDownloaded,
        ),
        WorldRegionPackDescriptor(
            packId = "ru-mos-region",
            displayName = "Москва и Подмосковье",
            bbox = moscowRegionBBox,
            sizeBytes = 349_000_000L,
            totalRideableHexCount = 400_000L,
            isDownloaded = moscowRegionDownloaded,
        ),
        WorldRegionPackDescriptor(
            packId = "by-hm-minsk",
            displayName = "Минск",
            bbox = minskBBox,
            sizeBytes = 63_688_559L,
            totalRideableHexCount = 31_646L,
            isDownloaded = minskDownloaded,
        ),
        WorldRegionPackDescriptor(
            packId = "ru-spe-saint-petersburg",
            displayName = "Санкт-Петербург",
            bbox = spbBBox,
            sizeBytes = 112_000_000L,
            totalRideableHexCount = 65_000L,
            isDownloaded = false,
        ),
        WorldRegionPackDescriptor(
            packId = "ru-len-oblast",
            displayName = "Ленинградская область",
            bbox = lenOblastBBox,
            sizeBytes = 197_000_000L,
            totalRideableHexCount = 210_000L,
            isDownloaded = false,
        ),
        WorldRegionPackDescriptor(
            packId = "ru-ta-kazan",
            displayName = "Казань и Татарстан",
            bbox = kazanBBox,
            sizeBytes = 163_000_000L,
            totalRideableHexCount = 140_000L,
            isDownloaded = false,
            downloadProgressFraction = kazanProgress,
        ),
        WorldRegionPackDescriptor(
            packId = "ru-yar-yaroslavl",
            displayName = "Ярославль и Золотое кольцо",
            bbox = yaroslavlBBox,
            sizeBytes = 101_000_000L,
            totalRideableHexCount = 95_000L,
            isDownloaded = false,
        ),
    )

    @Test
    fun zoomBelowHysteresisFloorAlwaysResolvesToWorldOverview() {
        val ctx = WorldCameraContextResolver.resolve(
            cameraCenter = moscowCenter,
            zoom = 6.69,
            packs = samplePacks(),
            totalGlobalUnlockedHexCount = 1_420,
            unlockedHexCountByPackId = mapOf("ru-mow-moscow" to 800),
            previousContext = CameraRegionContext.InstalledRegion(
                packId = "ru-mow-moscow",
                displayName = "Москва",
                unlockedHexCountInPack = 800,
                totalRideableHexCount = 80_000L,
                unlockedFraction = 0.01,
            ),
        )
        val overview = assertIs<CameraRegionContext.WorldOverview>(ctx)
        assertEquals(1_420, overview.totalGlobalUnlockedHexCount)
        assertEquals(3, overview.downloadedPackCount)
    }

    @Test
    fun hysteresisBand67To70DependsOnPreviousContext() {
        val packs = samplePacks()
        val counts = mapOf("ru-mow-moscow" to 16_000, "ru-mos-region" to 20_000)

        // Approaching from WorldOverview at z=6.8 stays in WorldOverview.
        val fromOverview = WorldCameraContextResolver.resolve(
            cameraCenter = moscowCenter,
            zoom = 6.8,
            packs = packs,
            totalGlobalUnlockedHexCount = 25_000,
            unlockedHexCountByPackId = counts,
            previousContext = CameraRegionContext.WorldOverview(25_000, 3),
        )
        assertIs<CameraRegionContext.WorldOverview>(fromOverview)

        // Crossing z=7.0 enters InstalledRegion.
        val entered = WorldCameraContextResolver.resolve(
            cameraCenter = moscowCenter,
            zoom = 7.0,
            packs = packs,
            totalGlobalUnlockedHexCount = 25_000,
            unlockedHexCountByPackId = counts,
            previousContext = fromOverview,
        )
        val installed = assertIs<CameraRegionContext.InstalledRegion>(entered)
        assertEquals("ru-mow-moscow", installed.packId)

        // Zooming back slightly to z=6.8 keeps InstalledRegion without jitter.
        val stayed = WorldCameraContextResolver.resolve(
            cameraCenter = moscowCenter,
            zoom = 6.8,
            packs = packs,
            totalGlobalUnlockedHexCount = 25_000,
            unlockedHexCountByPackId = counts,
            previousContext = installed,
        )
        val kept = assertIs<CameraRegionContext.InstalledRegion>(stayed)
        assertEquals("ru-mow-moscow", kept.packId)

        // Dropping below 6.7 exits cleanly to WorldOverview.
        val exited = WorldCameraContextResolver.resolve(
            cameraCenter = moscowCenter,
            zoom = 6.65,
            packs = packs,
            totalGlobalUnlockedHexCount = 25_000,
            unlockedHexCountByPackId = counts,
            previousContext = kept,
        )
        assertIs<CameraRegionContext.WorldOverview>(exited)
    }

    @Test
    fun nestedInstalledPacksPickSmallestBBoxAndComputeAccuratePerPackFraction() {
        val packs = samplePacks(moscowDownloaded = true, moscowRegionDownloaded = true, minskDownloaded = true)
        val counts = mapOf(
            "ru-mow-moscow" to 15_360, // 19.2% of 80_000
            "ru-mos-region" to 19_200, // 4.8% of 400_000
            "by-hm-minsk" to 10_000,
        )

        // Inside MKAD -> picks most specific ru-mow-moscow, NOT global 44_560 / 80_000!
        val insideMkad = assertIs<CameraRegionContext.InstalledRegion>(
            WorldCameraContextResolver.resolve(
                cameraCenter = moscowCenter,
                zoom = 11.0,
                packs = packs,
                totalGlobalUnlockedHexCount = 44_560,
                unlockedHexCountByPackId = counts,
            ),
        )
        assertEquals("ru-mow-moscow", insideMkad.packId)
        assertEquals("Москва", insideMkad.displayName)
        assertEquals(15_360, insideMkad.unlockedHexCountInPack)
        assertEquals(80_000L, insideMkad.totalRideableHexCount)
        assertEquals(0.192, insideMkad.unlockedFraction, 1e-6)

        // Moving to Kolomna (outside MKAD, inside Moscow Oblast) -> picks ru-mos-region!
        val inOblast = assertIs<CameraRegionContext.InstalledRegion>(
            WorldCameraContextResolver.resolve(
                cameraCenter = kolomnaInMoscowOblast,
                zoom = 11.0,
                packs = packs,
                totalGlobalUnlockedHexCount = 44_560,
                unlockedHexCountByPackId = counts,
            ),
        )
        assertEquals("ru-mos-region", inOblast.packId)
        assertEquals("Москва и Подмосковье", inOblast.displayName)
        assertEquals(19_200, inOblast.unlockedHexCountInPack)
        assertEquals(0.048, inOblast.unlockedFraction, 1e-6)
    }

    @Test
    fun undownloadedCatalogOfferActivatesAtZoom8AndRespectsDownloadProgress() {
        val packs = samplePacks(kazanProgress = 0.42)

        // z=7.9 outside installed packs -> still WorldOverview (threshold is 8.0).
        val below8 = WorldCameraContextResolver.resolve(
            cameraCenter = kazanCenter,
            zoom = 7.9,
            packs = packs,
            totalGlobalUnlockedHexCount = 1_000,
        )
        assertIs<CameraRegionContext.WorldOverview>(below8)

        // z=8.0 over Kazan -> UndownloadedCatalogRegion with download progress.
        val at8 = assertIs<CameraRegionContext.UndownloadedCatalogRegion>(
            WorldCameraContextResolver.resolve(
                cameraCenter = kazanCenter,
                zoom = 8.0,
                packs = packs,
                totalGlobalUnlockedHexCount = 1_000,
            ),
        )
        assertEquals("ru-ta-kazan", at8.packId)
        assertEquals("Казань и Татарстан", at8.displayName)
        assertEquals(163_000_000L, at8.sizeBytes)
        assertEquals(0.42, at8.downloadProgressFraction)

        // Ocean outside all catalog packs at z=10 -> WorldOverview.
        val ocean = WorldCameraContextResolver.resolve(
            cameraCenter = oceanCoord,
            zoom = 10.0,
            packs = packs,
            totalGlobalUnlockedHexCount = 1_000,
        )
        assertIs<CameraRegionContext.WorldOverview>(ocean)
    }

    @Test
    fun undownloadedOverlappingCatalogPrefersOblastBelow115AndCityAtOrAbove115() {
        val packs = samplePacks(moscowDownloaded = false, moscowRegionDownloaded = false)

        // At z=9.5 over SPb (covered by both ru-spe-saint-petersburg and ru-len-oblast) -> prefers oblast!
        val regionalZoom = assertIs<CameraRegionContext.UndownloadedCatalogRegion>(
            WorldCameraContextResolver.resolve(
                cameraCenter = spbCenter,
                zoom = 9.5,
                packs = packs,
                totalGlobalUnlockedHexCount = 500,
            ),
        )
        assertEquals("ru-len-oblast", regionalZoom.packId)

        // At z=11.5 over SPb -> prefers most specific city pack!
        val cityZoom = assertIs<CameraRegionContext.UndownloadedCatalogRegion>(
            WorldCameraContextResolver.resolve(
                cameraCenter = spbCenter,
                zoom = 11.5,
                packs = packs,
                totalGlobalUnlockedHexCount = 500,
            ),
        )
        assertEquals("ru-spe-saint-petersburg", cityZoom.packId)

        // Border overlap of two oblast packs (ru-mos-region 13.77 deg2 vs ru-yar-yaroslavl 7.5 deg2) at z=9.5
        // tie-breaks by smallest bbox area -> ru-yar-yaroslavl.
        val borderCoord = GeoCoordinate(latDeg = 56.75, lonDeg = 39.20)
        val borderPick = assertIs<CameraRegionContext.UndownloadedCatalogRegion>(
            WorldCameraContextResolver.resolve(
                cameraCenter = borderCoord,
                zoom = 9.5,
                packs = packs,
                totalGlobalUnlockedHexCount = 500,
            ),
        )
        assertEquals("ru-yar-yaroslavl", borderPick.packId)
    }

    @Test
    fun tripleNestedUndownloadedMoscowPacksPickOblastAtZoom95AndCityPackAtZoom120() {
        val moscowCenterPackBBox = RegionBBox(minLat = 55.70, maxLat = 55.79, minLon = 37.52, maxLon = 37.68)
        val canonicalMoscowBBox = RegionBBox(minLat = 55.57, maxLat = 55.92, minLon = 37.32, maxLon = 37.88)
        val tripleNestedPacks = listOf(
            WorldRegionPackDescriptor(
                packId = "ru-mow-moscow-center",
                displayName = "Москва · Центр",
                bbox = moscowCenterPackBBox,
                sizeBytes = 21_271_447L,
                totalRideableHexCount = 6_730L,
                isDownloaded = false,
            ),
            WorldRegionPackDescriptor(
                packId = "ru-mow-moscow",
                displayName = "Москва",
                bbox = canonicalMoscowBBox,
                sizeBytes = 96_951_338L,
                totalRideableHexCount = 80_547L,
                isDownloaded = false,
            ),
            WorldRegionPackDescriptor(
                packId = "ru-mos-region",
                displayName = "Москва и Подмосковье",
                bbox = moscowRegionBBox,
                sizeBytes = 349_000_000L,
                totalRideableHexCount = 400_000L,
                isDownloaded = false,
            ),
        )

        // At z=9.5 over Kremlin (covered by all 3 nested packs): MUST pick top-level oblast ru-mos-region, NOT ru-mow-moscow!
        val regionalOverCenter = assertIs<CameraRegionContext.UndownloadedCatalogRegion>(
            WorldCameraContextResolver.resolve(
                cameraCenter = moscowCenter,
                zoom = 9.5,
                packs = tripleNestedPacks,
                totalGlobalUnlockedHexCount = 100,
            ),
        )
        assertEquals("ru-mos-region", regionalOverCenter.packId)

        // At z=12.0 over Kremlin: picks most specific city pack (ru-mow-moscow-center).
        val cityOverCenter = assertIs<CameraRegionContext.UndownloadedCatalogRegion>(
            WorldCameraContextResolver.resolve(
                cameraCenter = moscowCenter,
                zoom = 12.0,
                packs = tripleNestedPacks,
                totalGlobalUnlockedHexCount = 100,
            ),
        )
        assertEquals("ru-mow-moscow-center", cityOverCenter.packId)

        // At z=12.0 over Krylatskoe (inside ru-mow-moscow & ru-mos-region, outside center): picks city pack ru-mow-moscow.
        val krylatskoe = GeoCoordinate(latDeg = 55.7586, lonDeg = 37.4106)
        val cityOverKrylatskoe = assertIs<CameraRegionContext.UndownloadedCatalogRegion>(
            WorldCameraContextResolver.resolve(
                cameraCenter = krylatskoe,
                zoom = 12.0,
                packs = tripleNestedPacks,
                totalGlobalUnlockedHexCount = 100,
            ),
        )
        assertEquals("ru-mow-moscow", cityOverKrylatskoe.packId)
    }

    @Test
    fun findCoveringDownloadedPackDetectsNestedSpaceSavingOpportunity() {
        val packs = samplePacks(moscowDownloaded = true, moscowRegionDownloaded = true)
        val moscow = packs.first { it.packId == "ru-mow-moscow" }
        val mosRegion = packs.first { it.packId == "ru-mos-region" }

        val covering = WorldCameraContextResolver.findCoveringDownloadedPack(moscow, packs)
        assertEquals("ru-mos-region", covering?.packId)
        assertNull(WorldCameraContextResolver.findCoveringDownloadedPack(mosRegion, packs))

        // If ru-mos-region is NOT downloaded, ru-mow-moscow has no covering downloaded pack.
        val packsWithoutRegion = samplePacks(moscowDownloaded = true, moscowRegionDownloaded = false)
        assertNull(
            WorldCameraContextResolver.findCoveringDownloadedPack(
                packsWithoutRegion.first { it.packId == "ru-mow-moscow" },
                packsWithoutRegion,
            ),
        )
    }

    @Test
    fun all40Pre2014RussiaPackIdsAndBelarusMapDeterministicallyToFederalDistricts() {
        val expectedMappings = listOf(
            // Existing + Wave 1 (21 packs) + Wave 2 (19 packs) = 43 canonical packs
            "ru-mow-moscow" to RegionGroup.CFO,
            "ru-mow-moscow-center" to RegionGroup.CFO,
            "ru-mos-region" to RegionGroup.CFO,
            "ru-vor-voronezh" to RegionGroup.CFO,
            "ru-yar-yaroslavl" to RegionGroup.CFO,
            "ru-tve-smolensk" to RegionGroup.CFO,
            "ru-klu-tula-ryazan" to RegionGroup.CFO,
            "ru-bel-kursk-bryansk" to RegionGroup.CFO,
            "ru-lip-tambov" to RegionGroup.CFO,
            "ru-vla-ivanovo-kostroma" to RegionGroup.CFO,
            "ru-spe-saint-petersburg" to RegionGroup.SZFO,
            "ru-len-oblast" to RegionGroup.SZFO,
            "ru-kgd-kaliningrad" to RegionGroup.SZFO,
            "ru-kr-karelia" to RegionGroup.SZFO,
            "ru-mur-murmansk" to RegionGroup.SZFO,
            "ru-ark-vologda-komi" to RegionGroup.SZFO,
            "ru-ngr-pskov" to RegionGroup.SZFO,
            "ru-ta-kazan" to RegionGroup.PFO,
            "ru-niz-nizhny-novgorod" to RegionGroup.PFO,
            "ru-sam-samara-tolyatti" to RegionGroup.PFO,
            "ru-ba-ufa" to RegionGroup.PFO,
            "ru-per-perm" to RegionGroup.PFO,
            "ru-sar-saratov" to RegionGroup.PFO,
            "ru-ud-kirov-mari" to RegionGroup.PFO,
            "ru-pnz-ulyanovsk-mordovia" to RegionGroup.PFO,
            "ru-ore-orenburg" to RegionGroup.PFO,
            "ru-kda-krasnodar-sochi" to RegionGroup.YUFO,
            "ru-ros-rostov-on-don" to RegionGroup.YUFO,
            "ru-vgg-volgograd" to RegionGroup.YUFO,
            "ru-ast-kalmykia" to RegionGroup.YUFO,
            "ru-sta-caucasus" to RegionGroup.SKFO,
            "ru-sve-yekaterinburg" to RegionGroup.UFO,
            "ru-che-chelyabinsk" to RegionGroup.UFO,
            "ru-tyu-tyumen" to RegionGroup.UFO,
            "ru-khm-yugra-kurgan" to RegionGroup.UFO,
            "ru-nvs-novosibirsk" to RegionGroup.SFO,
            "ru-kya-krasnoyarsk" to RegionGroup.SFO,
            "ru-oms-tomsk-kemerovo" to RegionGroup.SFO,
            "ru-alt-barnaul-altai" to RegionGroup.SFO,
            "ru-irk-baikal-buryatia" to RegionGroup.SFO,
            "ru-pri-vladivostok" to RegionGroup.DFO,
            "ru-kha-amur-sakhalin-kamchatka" to RegionGroup.DFO,
            "by-hm-minsk" to RegionGroup.BELARUS,
            "de-berlin-brandenburg" to RegionGroup.OTHER,
        )

        assertTrue(expectedMappings.size >= 43)
        for ((packId, expectedGroup) in expectedMappings) {
            assertEquals(expectedGroup, RegionGroup.resolve(regionGroup = null, packId = packId), "Mismatch for $packId")
        }

        // Explicit catalog region_group takes precedence over packId prefix.
        assertEquals(RegionGroup.DFO, RegionGroup.resolve(regionGroup = "dfo", packId = "ru-irk-baikal-buryatia"))
        assertEquals(RegionGroup.PFO, RegionGroup.resolve(regionGroup = "пфо", packId = "custom-pack"))
        assertEquals("Центральный ФО", RegionGroup.CFO.displayTitleRu)
        assertEquals("Беларусь", RegionGroup.BELARUS.displayTitleRu)
        assertEquals("Другие регионы", RegionGroup.OTHER.displayTitleRu)

        // Non-finite zoom safely degrades to WorldOverview.
        val nanResult = WorldCameraContextResolver.resolve(
            cameraCenter = moscowCenter,
            zoom = Double.NaN,
            packs = samplePacks(),
            totalGlobalUnlockedHexCount = 77,
        )
        assertIs<CameraRegionContext.WorldOverview>(nanResult)
    }
}
