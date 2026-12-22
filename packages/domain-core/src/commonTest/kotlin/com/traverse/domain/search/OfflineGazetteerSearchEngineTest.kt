package com.traverse.domain.search

import com.traverse.domain.model.GeoCoordinate
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.measureTimedValue

class OfflineGazetteerSearchEngineTest {
    @Test
    fun parsesExactTvgZBinaryHeaderAndEntriesByteForByteIncludingNegativeCoords() {
        val entries = listOf(
            GazetteerEntry(
                kind = GazetteerKind.PLACE_CITY,
                coordinate = GeoCoordinate(55.755826, 37.617300),
                nameRu = "Москва",
                nameAlt = "Moscow",
            ),
            GazetteerEntry(
                kind = GazetteerKind.PARK,
                coordinate = GeoCoordinate(55.729876, 37.601234),
                nameRu = "Парк Горького",
                nameAlt = "Gorky Park",
            ),
            GazetteerEntry(
                kind = GazetteerKind.STREET,
                coordinate = GeoCoordinate(-33.868820, -151.209295),
                nameRu = "Улица Ёлочная",
                nameAlt = null,
            ),
        )

        val binary = OfflineGazetteerParser.encode(entries)
        // Verify exact header bytes: "TVGZ", version=1 LE, reserved=0, count=3 LE
        assertEquals(0x54.toByte(), binary[0])
        assertEquals(0x56.toByte(), binary[1])
        assertEquals(0x47.toByte(), binary[2])
        assertEquals(0x5A.toByte(), binary[3])
        assertEquals(1.toByte(), binary[4])
        assertEquals(0.toByte(), binary[5])
        assertEquals(3.toByte(), binary[8])

        val decoded = OfflineGazetteerParser.parse(binary)
        assertEquals(3, decoded.size)
        assertEquals(GazetteerKind.PLACE_CITY, decoded[0].kind)
        assertEquals("Москва", decoded[0].nameRu)
        assertEquals("Moscow", decoded[0].nameAlt)
        assertTrue(abs(decoded[0].coordinate.latDeg - 55.755826) < 1e-6)
        assertTrue(abs(decoded[2].coordinate.latDeg - (-33.868820)) < 1e-6)
        assertTrue(abs(decoded[2].coordinate.lonDeg - (-151.209295)) < 1e-6)
        assertEquals(null, decoded[2].nameAlt)
    }

    @Test
    fun rejectsTruncatedCorruptAndHostileBuffersWithoutCrashingOrOom() {
        assertEquals(
            GazetteerParseResult.Failure(GazetteerParseError.TRUNCATED_HEADER),
            OfflineGazetteerParser.parseResult(byteArrayOf(0x54, 0x56, 0x47)),
        )
        assertEquals(
            GazetteerParseResult.Failure(GazetteerParseError.INVALID_MAGIC),
            OfflineGazetteerParser.parseResult(ByteArray(16) { 0x41 }),
        )

        // Hostile header claiming 200_000 entries in a 16-byte buffer
        val hostileCount = byteArrayOf(
            0x54, 0x56, 0x47, 0x5A,
            0x01, 0x00, 0x00, 0x00,
            0x40, 0x0D, 0x03, 0x00, // 200_000 LE
            0x00, 0x00, 0x00, 0x00,
        )
        assertEquals(
            GazetteerParseResult.Failure(GazetteerParseError.TRUNCATED_PAYLOAD),
            OfflineGazetteerParser.parseResult(hostileCount),
        )
        assertTrue(OfflineGazetteerParser.parse(hostileCount).isEmpty())

        // EntryCount > MAX_ENTRIES (0xFFFFFFFF unsigned)
        val hugeCount = byteArrayOf(
            0x54, 0x56, 0x47, 0x5A,
            0x01, 0x00, 0x00, 0x00,
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
        )
        assertEquals(
            GazetteerParseResult.Failure(GazetteerParseError.TOO_MANY_ENTRIES),
            OfflineGazetteerParser.parseResult(hugeCount),
        )

        // Truncated valid payload (drop last 2 bytes)
        val valid = OfflineGazetteerParser.encode(
            listOf(GazetteerEntry(GazetteerKind.PARK, GeoCoordinate(55.75, 37.61), "Сокольники", "Sokolniki")),
        )
        assertEquals(
            GazetteerParseResult.Failure(GazetteerParseError.TRUNCATED_PAYLOAD),
            OfflineGazetteerParser.parseResult(valid.copyOf(valid.size - 2)),
        )

        // Invalid kind code (0)
        val badKind = valid.copyOf()
        badKind[OfflineGazetteerParser.HEADER_SIZE_BYTES] = 0
        assertEquals(
            GazetteerParseResult.Failure(GazetteerParseError.INVALID_KIND),
            OfflineGazetteerParser.parseResult(badKind),
        )

        // Out-of-range latitude (95_000_000 = 95.0 deg)
        val badLat = valid.copyOf()
        val lat95 = 95_000_000
        badLat[14] = (lat95 and 0xFF).toByte()
        badLat[15] = ((lat95 ushr 8) and 0xFF).toByte()
        badLat[16] = ((lat95 ushr 16) and 0xFF).toByte()
        badLat[17] = ((lat95 ushr 24) and 0xFF).toByte()
        assertEquals(
            GazetteerParseResult.Failure(GazetteerParseError.INVALID_COORDINATE),
            OfflineGazetteerParser.parseResult(badLat),
        )
    }

    @Test
    fun ranksPrefixWordBoundarySubstringCategoryBoostYoNormalizationAndCameraProximity() {
        val camera = GeoCoordinate(55.7558, 37.6173)
        val entries = listOf(
            GazetteerEntry(GazetteerKind.STREET, GeoCoordinate(55.7560, 37.6175), "Тверская улица", "Tverskaya Street"),
            GazetteerEntry(GazetteerKind.STREET, GeoCoordinate(55.8500, 37.7500), "Тверская улица (дальняя)", null),
            GazetteerEntry(GazetteerKind.STREET, GeoCoordinate(55.7570, 37.6180), "1-я Тверская-Ямская", null),
            GazetteerEntry(GazetteerKind.STREET, GeoCoordinate(55.7580, 37.6190), "Нетверская аллея", null),
            GazetteerEntry(GazetteerKind.PARK, GeoCoordinate(55.7300, 37.6000), "Парк Ёлки-Палки", "Yolki Park"),
            GazetteerEntry(GazetteerKind.STREET, GeoCoordinate(55.7558, 37.6173), "Парковая улица", null),
        )
        val engine = OfflineGazetteerSearchEngine(entries)

        // Prefix > word-boundary prefix > substring, and closer street wins tie-break
        val tver = engine.search("тверск", cameraCenter = camera)
        assertEquals(4, tver.size)
        assertEquals("Тверская улица", tver[0].entry.nameRu)
        assertEquals("Тверская улица (дальняя)", tver[1].entry.nameRu)
        assertEquals("1-я Тверская-Ямская", tver[2].entry.nameRu)
        assertEquals("Нетверская аллея", tver[3].entry.nameRu)
        assertNotNull(tver[0].distanceFromCameraMeters)
        assertTrue((tver[0].distanceFromCameraMeters ?: 9999.0) < 100.0)

        // ё -> е normalization + punctuation stripping
        val yoResults = engine.search("елки палки", cameraCenter = camera) { true }
        assertEquals(1, yoResults.size)
        assertEquals("Парк Ёлки-Палки", yoResults.first().entry.nameRu)
        assertEquals(true, yoResults.first().isExplored)

        // Short query category boost: PARK ("Парк Ёлки-Палки") beats STREET ("Парковая улица")
        val shortPark = engine.search("парк", cameraCenter = camera)
        assertEquals("Парк Ёлки-Палки", shortPark.first().entry.nameRu)

        // Latin alternate name match
        val latin = engine.search("tverskaya")
        assertEquals("Тверская улица", latin.first().entry.nameRu)

        // Redaction check
        assertFalse(tver.first().toString().contains("Тверская"))
        assertFalse(tver.first().toString().contains("55.75"))
    }

    @Test
    fun searches15000EntriesRapidlyAndCapsResultsAt20() {
        val entries = ArrayList<GazetteerEntry>(15_000)
        for (i in 0 until 15_000) {
            val kind = when (i % 20) {
                0 -> GazetteerKind.PARK
                1 -> GazetteerKind.PLACE_DISTRICT
                2 -> GazetteerKind.WATER
                else -> GazetteerKind.STREET
            }
            entries.add(
                GazetteerEntry(
                    kind = kind,
                    coordinate = GeoCoordinate(55.5 + (i % 500) * 0.001, 37.3 + (i / 500) * 0.01),
                    nameRu = if (i % 300 == 0) "Парк Солнечный $i" else "Улица Северная $i",
                    nameAlt = "Street $i",
                ),
            )
        }
        val engine = OfflineGazetteerSearchEngine(entries)
        val camera = GeoCoordinate(55.7558, 37.6173)

        // Warm up JIT once before measuring steady-state search latency
        engine.search("солнеч", cameraCenter = camera)

        val (results, duration) = measureTimedValue {
            engine.search("солнеч", cameraCenter = camera)
        }
        assertEquals(20, results.size)
        assertTrue(results.first().entry.nameRu.startsWith("Парк Солнечный"))
        // Generous CI ceiling (50 ms) while steady-state is < 2 ms
        assertTrue(duration.inWholeMilliseconds < 50L, "Expected fast search over 15k entries, took $duration")
    }

    @Test
    fun ranksProximityCorrectlyAcrossAntimeridianWithLimitOne() {
        val camera = GeoCoordinate(66.0, 179.999)
        val acrossDatelineNear = GazetteerEntry(
            kind = GazetteerKind.STREET,
            coordinate = GeoCoordinate(66.0, -179.999), // ~90 m across the antimeridian
            nameRu = "Улица Полярная",
            nameAlt = null,
        )
        val sameSideFar = GazetteerEntry(
            kind = GazetteerKind.STREET,
            coordinate = GeoCoordinate(66.0, 179.0), // ~45 km away on same side
            nameRu = "Улица Полярная",
            nameAlt = null,
        )
        val engine = OfflineGazetteerSearchEngine(listOf(sameSideFar, acrossDatelineNear))

        val topOne = engine.search("полярная", cameraCenter = camera, limit = 1)
        assertEquals(1, topOne.size)
        assertEquals(acrossDatelineNear.coordinate, topOne.first().entry.coordinate)
        assertTrue(
            (topOne.first().distanceFromCameraMeters ?: Double.POSITIVE_INFINITY) < 200.0,
            "Expected ~90 m distance across antimeridian, got ${topOne.first().distanceFromCameraMeters}",
        )
    }
}
