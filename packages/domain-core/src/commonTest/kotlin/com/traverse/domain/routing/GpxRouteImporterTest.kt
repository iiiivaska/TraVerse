package com.traverse.domain.routing

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.SavedRoute
import com.traverse.domain.model.SavedRouteSource
import com.traverse.domain.model.UuidV7
import com.traverse.domain.navigation.VoiceLocale
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.PlannedRouteGpxSerializer
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import com.traverse.domain.quest.RoadPreference
import com.traverse.domain.quest.RouteOptimization
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class GpxRouteImporterTest {
    private val baseLat = 55.7558
    private val baseLon = 37.6173

    private fun offset(northMeters: Double, eastMeters: Double): GeoCoordinate {
        val dLat = northMeters / 111_320.0
        val dLon = eastMeters / (111_320.0 * cos(baseLat * PI / 180.0))
        return GeoCoordinate(latDeg = baseLat + dLat, lonDeg = baseLon + dLon)
    }

    @Test
    fun prioritizesRteOverTrkOverWptAndComputesDistanceElevationAndPolyline6() {
        val gpx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1" creator="Komoot">
              <metadata><name>Meta Fallback</name></metadata>
              <wpt lat="55.700000" lon="37.600000"><name>W1</name></wpt>
              <wpt lat="55.710000" lon="37.610000"><name>W2</name></wpt>
              <rte>
                <name>Парк Горького &amp; Воробьёвы</name>
                <rtept lat="55.755800" lon="37.617300"><ele>140.0</ele></rtept>
                <rtept lat="55.764800" lon="37.617300"><ele>165.5</ele></rtept>
                <rtept lat="55.764800" lon="37.633300"><ele>150.0</ele></rtept>
                <rtept lat="55.773800" lon="37.633300"><ele>180.0</ele></rtept>
              </rte>
              <trk>
                <name>Ignored Track</name>
                <trkseg>
                  <trkpt lat="55.700000" lon="37.600000" />
                  <trkpt lat="55.705000" lon="37.605000" />
                </trkseg>
              </trk>
            </gpx>
        """.trimIndent()

        val result = assertIs<GpxRouteImportResult.Success>(GpxRouteImporter.parse(gpx))
        val draft = result.draft
        assertEquals(GpxGeometrySource.ROUTE, draft.sourceTag)
        assertEquals("Парк Горького & Воробьёвы", draft.title)
        assertEquals(4, draft.points.size)
        // Gain: (165.5 - 140.0) + (180.0 - 150.0) = 55.5 m
        assertTrue(abs(draft.elevationGainMeters - 55.5) < 0.01)
        assertTrue(draft.distanceMeters > 2_500.0)
        assertTrue(draft.estimatedMinutes >= 8)
        assertFalse(draft.isLoop)
        assertEquals(draft.points.size, QuestRouteMetricsCalculator.decodePolyline(draft.encodedPolyline6, 6).size)
        assertFalse(draft.toString().contains("Парк Горького"))
        assertFalse(draft.toString().contains("55.75"))
    }

    @Test
    fun parsesTrackSegmentsWithoutElevationAndWaypointsFallback() {
        val trkGpx = """
            <gpx version="1.0">
              <trk>
                <name><![CDATA[Лосиный остров]]></name>
                <trkseg>
                  <trkpt lat='55.8000' lon='37.7000'/>
                  <trkpt lat='55.8050' lon='37.7000'/>
                </trkseg>
                <trkseg>
                  <trkpt lat='55.8050' lon='37.7100'/>
                </trkseg>
              </trk>
            </gpx>
        """.trimIndent()
        val trkSuccess = assertIs<GpxRouteImportResult.Success>(GpxRouteImporter.parse(trkGpx))
        assertEquals(GpxGeometrySource.TRACK, trkSuccess.draft.sourceTag)
        assertEquals("Лосиный остров", trkSuccess.draft.title)
        assertEquals(3, trkSuccess.draft.points.size)
        assertEquals(0.0, trkSuccess.draft.elevationGainMeters)

        val wptOnly = """
            <gpx version="1.1">
              <wpt lat="55.7500" lon="37.6100"><name>Start</name></wpt>
              <wpt lat="55.7600" lon="37.6200"><name>End</name></wpt>
            </gpx>
        """.trimIndent()
        val wptSuccess = assertIs<GpxRouteImportResult.Success>(GpxRouteImporter.parse(wptOnly, VoiceLocale.EN))
        assertEquals(GpxGeometrySource.WAYPOINTS, wptSuccess.draft.sourceTag)
        assertEquals("Imported Route", wptSuccess.draft.title)
        assertEquals(2, wptSuccess.draft.waypoints.size)
    }

    @Test
    fun selectsUpTo8RepresentativeWaypointsPreservingLoopGeometryAndRoundTripsSerializer() {
        // Dense 40-point square loop (2 km perimeter)
        val loop = ArrayList<GeoCoordinate>()
        for (i in 0..9) loop.add(offset(i * 50.0, 0.0))
        for (i in 1..10) loop.add(offset(500.0, i * 50.0))
        for (i in 1..10) loop.add(offset(500.0 - i * 50.0, 500.0))
        for (i in 1..10) loop.add(offset(0.0, 500.0 - i * 50.0))

        val xml = PlannedRouteGpxSerializer.serialize(
            routeName = "Кольцо по центру",
            routePoints = loop,
        )
        val imported = assertIs<GpxRouteImportResult.Success>(GpxRouteImporter.parse(xml.encodeToByteArray()))
        val draft = imported.draft
        assertEquals("Кольцо по центру", draft.title)
        assertTrue(draft.isLoop)
        assertEquals(8, draft.waypoints.size)
        assertEquals(loop.first().latDeg, draft.waypoints.first().latDeg, 1e-5)
        assertEquals(loop.last().latDeg, draft.waypoints.last().latDeg, 1e-5)
        // Opposite corner (500, 500) must be captured by RDP apex selection!
        val cornerOpposite = offset(500.0, 500.0)
        assertTrue(
            draft.waypoints.any {
                abs(it.latDeg - cornerOpposite.latDeg) < 1e-4 && abs(it.lonDeg - cornerOpposite.lonDeg) < 1e-4
            },
            "Loop apex corner must be preserved in representative waypoints",
        )
    }

    @Test
    fun rejectsEmptyOversizedMalformedAndInvalidCoordinateInputs() {
        assertEquals(
            GpxRouteImportResult.Failure(GpxImportError.EMPTY_INPUT),
            GpxRouteImporter.parse(ByteArray(0)),
        )
        assertEquals(
            GpxRouteImportResult.Failure(GpxImportError.FILE_TOO_LARGE),
            GpxRouteImporter.parse(ByteArray(GpxRouteImporter.MAX_FILE_SIZE_BYTES + 1)),
        )
        assertEquals(
            GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML),
            GpxRouteImporter.parse("<html>not a gpx</html>"),
        )
        assertEquals(
            GpxRouteImportResult.Failure(GpxImportError.INVALID_COORDINATE),
            GpxRouteImporter.parse("<gpx><rte><rtept lat=\"NaN\" lon=\"37.6\"/><rtept lat=\"55.7\" lon=\"37.6\"/></rte></gpx>"),
        )
        assertEquals(
            GpxRouteImportResult.Failure(GpxImportError.INVALID_COORDINATE),
            GpxRouteImporter.parse("<gpx><rte><rtept lat=\"95.0\" lon=\"37.6\"/><rtept lat=\"55.7\" lon=\"37.6\"/></rte></gpx>"),
        )
        assertEquals(
            GpxRouteImportResult.Failure(GpxImportError.INSUFFICIENT_POINTS),
            GpxRouteImporter.parse("<gpx><rte><rtept lat=\"55.7\" lon=\"37.6\"/></rte></gpx>"),
        )
    }

    @Test
    fun rejectsTruncatedUnclosedAndMismatchedGpxXmlAsMalformedXml() {
        // Truncated inside open <rtept> / <rte> / <gpx> (exact QA scenario)
        assertEquals(
            GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML),
            GpxRouteImporter.parse("<gpx><rte><rtept lat=\"0\" lon=\"0\"/><rtept lat=\"0\" lon=\"0.01\"/><rtept lat=\"0\" lon=\"0.02\">"),
        )
        // Missing closing </gpx> and </rte>
        assertEquals(
            GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML),
            GpxRouteImporter.parse("<gpx><rte><rtept lat=\"0\" lon=\"0\"/><rtept lat=\"0\" lon=\"0.01\"/>"),
        )
        // Missing closing </gpx> only
        assertEquals(
            GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML),
            GpxRouteImporter.parse("<gpx><rte><rtept lat=\"0\" lon=\"0\"/><rtept lat=\"0\" lon=\"0.01\"/></rte>"),
        )
        // Truncated inside <trk><trkseg><trkpt>
        assertEquals(
            GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML),
            GpxRouteImporter.parse("<gpx><trk><trkseg><trkpt lat=\"0\" lon=\"0\"/><trkpt lat=\"0\" lon=\"0.01\"/><trkpt lat=\"0\" lon=\"0.02\""),
        )
        // Mismatched closing tag (</trk> closing <rte>)
        assertEquals(
            GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML),
            GpxRouteImporter.parse("<gpx><rte><rtept lat=\"0\" lon=\"0\"/><rtept lat=\"0\" lon=\"0.01\"/></trk></gpx>"),
        )
        // Truncated tag at EOF
        assertEquals(
            GpxRouteImportResult.Failure(GpxImportError.MALFORMED_XML),
            GpxRouteImporter.parse("<gpx><wpt lat=\"0\" lon=\"0\"/><wpt lat=\"0\" lon=\"0.01\"/></gpx><"),
        )
    }

    @Test
    fun savedRouteValidatesInvariantsAndConvertsToDomainRouteCleanly() {
        val id = UuidV7.generate(1_765_000_000_000L, Random(21))
        val saved = SavedRoute(
            id = id,
            title = "Вечерняя петля",
            regionPackId = "ru-moscow",
            encodedPolyline6 = "_p~iF~ps|U_ulLnnqC_mqNvxq`@",
            waypoints = listOf(offset(0.0, 0.0), offset(500.0, 0.0)),
            distanceMeters = 14_200.0,
            elevationGainMeters = 125.0,
            estimatedMinutes = 47,
            bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
            roadPreference = RoadPreference.MIXED_TRAILS,
            routeOptimization = RouteOptimization.FLATTEST,
            isLoop = true,
            isFavorite = true,
            source = SavedRouteSource.IMPORTED_GPX,
            createdAtMs = 1_765_000_000_000L,
            lastUsedAtMs = 1_765_000_050_000L,
        )
        assertEquals(SavedRouteSource.IMPORTED_GPX, SavedRouteSource.fromStorageCode("imported_gpx"))
        assertEquals(SavedRouteSource.MANUAL, SavedRouteSource.fromStorageCode("unknown"))
        val route = saved.toDomainRoute()
        assertEquals(id, route.id)
        assertEquals("Вечерняя петля", route.name)
        assertEquals(6, route.polylinePrecision)
        assertEquals(14_200.0, route.distanceMeters)
        assertEquals("SavedRoute(<redacted>)", saved.toString())

        assertFailsWith<IllegalArgumentException> {
            saved.copy(title = "   ")
        }
        assertFailsWith<IllegalArgumentException> {
            saved.copy(distanceMeters = -1.0)
        }
    }
}
