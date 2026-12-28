package com.traverse.domain.search

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.quest.RegionBBox
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MultiPackGazetteerMergerTest {
    private val moscowCenter = GeoCoordinate(latDeg = 55.7558, lonDeg = 37.6173)
    private val vladivostokCenter = GeoCoordinate(latDeg = 43.1155, lonDeg = 131.8855)

    private fun packSource(
        packId: String,
        label: String,
        lat: Double,
        lon: Double,
        halfSpan: Double = 0.4,
        entries: List<GazetteerEntry>,
    ): PackGazetteerSource = PackGazetteerSource(
        packId = packId,
        regionLabel = label,
        bbox = RegionBBox(lat - halfSpan, lat + halfSpan, lon - halfSpan, lon + halfSpan),
        entries = entries,
    )

    private fun buildTenInstalledPacks(): List<PackGazetteerSource> = listOf(
        // 1..8: nearest 8 packs to Moscow
        packSource(
            packId = "ru-mow-moscow",
            label = "Москва",
            lat = 55.7558,
            lon = 37.6173,
            halfSpan = 0.2,
            entries = listOf(
                GazetteerEntry(GazetteerKind.PLACE_CITY, moscowCenter, "Москва", "Moscow"),
                GazetteerEntry(GazetteerKind.PARK, GeoCoordinate(55.7298, 37.6010), "Парк Горького", "Gorky Park"),
                GazetteerEntry(GazetteerKind.STREET, GeoCoordinate(55.7640, 37.6050), "Тверская улица", "Tverskaya St"),
            ),
        ),
        packSource(
            packId = "ru-mos-region",
            label = "Москва и Подмосковье",
            lat = 55.60,
            lon = 37.70,
            halfSpan = 1.4,
            entries = listOf(
                GazetteerEntry(GazetteerKind.PLACE_CITY, GeoCoordinate(55.89, 37.44), "Химки"),
                // Duplicate Gorky Park at same coord inside nested oblast pack — must dedup preserving "Москва"!
                GazetteerEntry(GazetteerKind.PARK, GeoCoordinate(55.7298, 37.6010), "Парк Горького", "Gorky Park"),
            ),
        ),
        packSource(
            packId = "ru-klu-tula-ryazan",
            label = "Тула, Калуга и Рязань",
            lat = 54.20,
            lon = 37.62,
            entries = listOf(GazetteerEntry(GazetteerKind.PLACE_CITY, GeoCoordinate(54.20, 37.62), "Тула")),
        ),
        packSource(
            packId = "ru-vla-ivanovo-kostroma",
            label = "Владимир, Иваново и Кострома",
            lat = 56.13,
            lon = 40.40,
            entries = listOf(GazetteerEntry(GazetteerKind.PLACE_CITY, GeoCoordinate(56.13, 40.40), "Владимир")),
        ),
        packSource(
            packId = "ru-tve-smolensk",
            label = "Тверь и Смоленск",
            lat = 56.86,
            lon = 35.91,
            entries = listOf(GazetteerEntry(GazetteerKind.PLACE_CITY, GeoCoordinate(56.86, 35.91), "Тверь")),
        ),
        packSource(
            packId = "ru-yar-yaroslavl",
            label = "Ярославль и Золотое кольцо",
            lat = 57.63,
            lon = 39.87,
            entries = listOf(GazetteerEntry(GazetteerKind.PLACE_CITY, GeoCoordinate(57.63, 39.87), "Ярославль")),
        ),
        packSource(
            packId = "ru-bel-kursk-bryansk",
            label = "Белгород, Курск, Брянск и Орёл",
            lat = 52.97,
            lon = 36.07,
            entries = listOf(GazetteerEntry(GazetteerKind.PLACE_CITY, GeoCoordinate(52.97, 36.07), "Орёл", "Oryol")),
        ),
        packSource(
            packId = "ru-niz-nizhny-novgorod",
            label = "Нижний Новгород и область",
            lat = 56.33,
            lon = 44.00,
            entries = listOf(GazetteerEntry(GazetteerKind.PLACE_CITY, GeoCoordinate(56.33, 44.00), "Нижний Новгород")),
        ),
        // 9..10: distant packs beyond nearest-8 Tier 2 cap
        packSource(
            packId = "ru-ta-kazan",
            label = "Казань и Татарстан",
            lat = 55.7961,
            lon = 49.1064,
            entries = listOf(
                GazetteerEntry(GazetteerKind.PLACE_CITY, GeoCoordinate(55.7961, 49.1064), "Казань", "Kazan"),
                GazetteerEntry(GazetteerKind.PLACE_DISTRICT, GeoCoordinate(55.81, 49.12), "Вахитовский район"),
                GazetteerEntry(GazetteerKind.STREET, GeoCoordinate(55.79, 49.11), "улица Баумана"),
            ),
        ),
        packSource(
            packId = "ru-pri-vladivostok",
            label = "Владивосток и Приморье",
            lat = 43.1155,
            lon = 131.8855,
            entries = listOf(
                GazetteerEntry(GazetteerKind.PLACE_CITY, vladivostokCenter, "Владивосток", "Vladivostok"),
                GazetteerEntry(GazetteerKind.STREET, GeoCoordinate(43.1160, 131.8860), "Светланская улица"),
            ),
        ),
    )

    @Test
    fun tier1FindsDistantKazanAndYoNormalizedCityFromMoscowWhileTier2CapsLocalStreetsToNearest8() {
        val packs = buildTenInstalledPacks()
        val nearest8 = MultiPackGazetteerMerger.selectNearestPackIds(packs, moscowCenter)
        assertEquals(8, nearest8.size)
        assertEquals("ru-mow-moscow", nearest8.first())
        assertTrue("ru-ta-kazan" !in nearest8)
        assertTrue("ru-pri-vladivostok" !in nearest8)

        // Tier 1: Searching "Казань" from Moscow succeeds with regionLabel & packId!
        val kazanResults = MultiPackGazetteerMerger.search(
            query = "Казань",
            packs = packs,
            cameraCenter = moscowCenter,
        )
        assertEquals(1, kazanResults.size)
        assertEquals("Казань", kazanResults[0].entry.nameRu)
        assertEquals("Казань и Татарстан", kazanResults[0].entry.regionLabel)
        assertEquals("ru-ta-kazan", kazanResults[0].entry.packId)
        val kazanDist = assertNotNull(kazanResults[0].distanceFromCameraMeters)
        assertTrue(kazanDist > 700_000.0)

        // Tier 1: ё -> е normalization finds "Орёл" when searching "орел".
        val orelResults = MultiPackGazetteerMerger.search(
            query = "орел",
            packs = packs,
            cameraCenter = moscowCenter,
        )
        assertEquals(1, orelResults.size)
        assertEquals("Орёл", orelResults[0].entry.nameRu)
        assertEquals("Белгород, Курск, Брянск и Орёл", orelResults[0].entry.regionLabel)

        // Tier 2: Street in Moscow (within nearest-8) IS found with regionLabel "Москва".
        val moscowStreet = MultiPackGazetteerMerger.search(
            query = "Тверская",
            packs = packs,
            cameraCenter = moscowCenter,
        )
        assertEquals(1, moscowStreet.size)
        assertEquals("Москва", moscowStreet[0].entry.regionLabel)

        // Tier 2 cap: Street in pack #10 (Vladivostok, outside nearest-8 from Moscow) is NOT included in Tier 2.
        val distantStreetFromMoscow = MultiPackGazetteerMerger.search(
            query = "Светланская",
            packs = packs,
            cameraCenter = moscowCenter,
        )
        assertTrue(distantStreetFromMoscow.isEmpty())

        // Panning camera to Vladivostok promotes Vladivostok into Tier 2 -> street IS now found!
        val localStreetInVladivostok = MultiPackGazetteerMerger.search(
            query = "Светланская",
            packs = packs,
            cameraCenter = vladivostokCenter,
        )
        assertEquals(1, localStreetInVladivostok.size)
        assertEquals("Владивосток и Приморье", localStreetInVladivostok[0].entry.regionLabel)
    }

    @Test
    fun nestedPackDeduplicationKeepsMoreSpecificRegionLabel() {
        val packs = buildTenInstalledPacks()
        val results = MultiPackGazetteerMerger.search(
            query = "Парк Горького",
            packs = packs,
            cameraCenter = moscowCenter,
        )
        assertEquals(1, results.size)
        assertEquals("Москва", results[0].entry.regionLabel)
        assertEquals("ru-mow-moscow", results[0].entry.packId)
    }

    @Test
    fun binaryParserAttachesOptionalPackIdAndRegionLabel() {
        val raw = listOf(
            GazetteerEntry(GazetteerKind.PLACE_CITY, moscowCenter, "Москва", "Moscow"),
        )
        val encoded = OfflineGazetteerParser.encode(raw)
        val parsed = OfflineGazetteerParser.parse(
            bytes = encoded,
            packId = "ru-mow-moscow",
            regionLabel = "Москва",
        )
        assertEquals(1, parsed.size)
        assertEquals("ru-mow-moscow", parsed[0].packId)
        assertEquals("Москва", parsed[0].regionLabel)
    }
}
