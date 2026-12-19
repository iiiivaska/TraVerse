package com.traverse.domain.quest

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Route
import com.traverse.domain.model.UuidV7
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlannedRouteGpxSerializerTest {

    @Test
    fun serializeEmitsValidGpx11WithWaypointsRouteTrackAndOptionalElevation() {
        val homeStart = GeoCoordinate(55.752012, 37.617534)
        val midPoint = GeoCoordinate(55.760100, 37.625200)
        val finish = GeoCoordinate(55.770500, 37.640900)
        val selectedHexes = listOf(
            SelectedRouteHex(HexId(0x8a11aa688007fffL), midPoint, isUnexplored = true),
            SelectedRouteHex(HexId(0x8a11aa68800ffffL), finish, isUnexplored = false),
        )

        val xml = PlannedRouteGpxSerializer.serialize(
            routeName = "Вечерний круг",
            routePoints = listOf(homeStart, midPoint, finish),
            selectedHexes = selectedHexes,
            metadataDescription = "Ручной маршрут 2 гекса",
            elevationResolver = { lat, _ ->
                when {
                    lat < 55.755 -> 142.34
                    lat < 55.765 -> 158.96
                    else -> Double.NaN
                }
            },
        )

        assertTrue(xml.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"))
        assertTrue(xml.contains("<gpx version=\"1.1\" creator=\"TraVerse\" xmlns=\"http://www.topografix.com/GPX/1/1\">"))
        assertTrue(xml.contains("<metadata>\n    <name>Вечерний круг</name>\n    <desc>Ручной маршрут 2 гекса</desc>\n  </metadata>"))

        // Waypoint pins Hex 1..k with GPX 1.1 <ele> preceding <name>
        assertTrue(
            xml.contains(
                "  <wpt lat=\"55.760100\" lon=\"37.625200\">\n    <ele>159.0</ele>\n    <name>Hex 1</name>\n  </wpt>\n",
            ),
        )
        assertTrue(
            xml.contains(
                "  <wpt lat=\"55.770500\" lon=\"37.640900\">\n    <name>Hex 2</name>\n  </wpt>\n",
            ),
        )

        // Start point must NOT be clipped by Privacy Zone (§6.3 personal bike-computer route)
        assertTrue(xml.contains("<rtept lat=\"55.752012\" lon=\"37.617534\">\n      <ele>142.3</ele>\n    </rtept>"))
        assertTrue(xml.contains("<trkpt lat=\"55.752012\" lon=\"37.617534\">\n        <ele>142.3</ele>\n      </trkpt>"))
        assertTrue(xml.contains("<rtept lat=\"55.770500\" lon=\"37.640900\" />"))
        assertTrue(xml.contains("<trkpt lat=\"55.770500\" lon=\"37.640900\" />"))
        assertFalse(xml.contains("NaN"))
        assertTrue(xml.endsWith("</gpx>\n"))
    }

    @Test
    fun serializeEscapesAllXmlSpecialCharactersInRouteWaypointAndMetadata() {
        val p1 = GeoCoordinate(55.75, 37.61)
        val p2 = GeoCoordinate(55.76, 37.62)
        val hexes = listOf(SelectedRouteHex(HexId(0x8a11aa688007fffL), p2, isUnexplored = true))

        val xml = PlannedRouteGpxSerializer.serialize(
            routeName = "A & B <North> \"Loop\" '1'",
            routePoints = listOf(p1, p2),
            selectedHexes = hexes,
            waypointNames = listOf("Pin <1> & \"A\" 'B'"),
            metadataDescription = "Desc & <tag> \"q\" 's'",
        )

        assertTrue(xml.contains("<name>A &amp; B &lt;North&gt; &quot;Loop&quot; &apos;1&apos;</name>"))
        assertTrue(xml.contains("<name>Pin &lt;1&gt; &amp; &quot;A&quot; &apos;B&apos;</name>"))
        assertTrue(xml.contains("<desc>Desc &amp; &lt;tag&gt; &quot;q&quot; &apos;s&apos;</desc>"))
    }

    @Test
    fun serializeStripsXml10ForbiddenControlCharsWhilePreservingTabCrLf() {
        val p1 = GeoCoordinate(55.75, 37.61)
        val p2 = GeoCoordinate(55.76, 37.62)
        val hexes = listOf(SelectedRouteHex(HexId(0x8a11aa688007fffL), p2, isUnexplored = true))

        val xml = PlannedRouteGpxSerializer.serialize(
            routeName = "North\u0000\u0007\u000B\u000C\u001F\uFFFE\uFFFF\tLoop",
            routePoints = listOf(p1, p2),
            selectedHexes = hexes,
            waypointNames = listOf("\u0001\u0002"),
            metadataDescription = "Line1\nLine2\r\u0008End",
        )

        assertTrue(xml.contains("<name>North\tLoop</name>"))
        assertTrue(xml.contains("<name>Hex 1</name>"))
        assertTrue(xml.contains("<desc>Line1\nLine2\rEnd</desc>"))
        for (ch in xml) {
            val code = ch.code
            assertFalse(
                (code < 0x20 && code != 0x09 && code != 0x0A && code != 0x0D) || code in 0xFFFE..0xFFFF,
                "Unexpected XML 1.0 forbidden char U+${code.toString(16)}",
            )
        }

        val onlyControls = PlannedRouteGpxSerializer.serialize(
            routeName = "\u0000\u0007\uFFFE",
            routePoints = listOf(p1, p2),
            metadataDescription = "\u0003\uFFFF",
        )
        assertTrue(onlyControls.contains("<name>TraVerse Route</name>"))
        assertFalse(onlyControls.contains("<desc>"))
    }

    @Test
    fun formatDecimalIsLocaleIndependentAndHandlesNegativeAndRoundingEdgeCases() {
        assertEquals("0.000000", PlannedRouteGpxSerializer.formatDecimal(-0.0, 6))
        assertEquals("0.000000", PlannedRouteGpxSerializer.formatDecimal(-0.0000004, 6))
        assertEquals("-0.123456", PlannedRouteGpxSerializer.formatDecimal(-0.123456, 6))
        assertEquals("-0.000001", PlannedRouteGpxSerializer.formatDecimal(-0.000001, 6))
        assertEquals("56.000000", PlannedRouteGpxSerializer.formatDecimal(55.9999999, 6))
        assertEquals("-1.000000", PlannedRouteGpxSerializer.formatDecimal(-0.9999999, 6))
        assertEquals("37.005000", PlannedRouteGpxSerializer.formatDecimal(37.005, 6))
        assertEquals("-430.5", PlannedRouteGpxSerializer.formatDecimal(-430.5, 1))
    }

    @Test
    fun serializeRouteDecodesPolylineAndRejectsTooFewPoints() {
        val route = Route(
            id = UuidV7.generate(1_765_094_400_000L),
            name = "Encoded Route",
            encodedPolyline = "_p~iF~ps|U_ulLnnqC_mqNvxq`@",
            polylinePrecision = 5,
            distanceMeters = 520_000.0,
            createdAtMs = 1_765_094_400_000L,
        )
        val xml = PlannedRouteGpxSerializer.serialize(route = route)
        assertTrue(xml.contains("<rtept lat=\"38.500000\" lon=\"-120.200000\" />"))
        assertTrue(xml.contains("<trkpt lat=\"43.252000\" lon=\"-126.453000\" />"))

        assertFailsWith<IllegalArgumentException> {
            PlannedRouteGpxSerializer.serialize(
                routeName = "Too Short",
                routePoints = listOf(GeoCoordinate(55.75, 37.61)),
            )
        }
    }
}
