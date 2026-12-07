package com.traverse.adapters.redactor

import com.traverse.domain.ports.RedactorPort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TraVerseRedactorTest {
    private val redactor: RedactorPort = TraVerseRedactor()
    private val concreteRedactor = TraVerseRedactor()

    @Test
    fun scrubsDecimalAndNegativeCoordinatePairs() {
        val samples = listOf(
            "Fix recorded at 52.514501, 13.350102",
            "Southern/Western fix: -33.868820, -151.209295",
            "Compact pair (-23.55052,-46.63331)",
            "Slash pair 48.856614 / 2.352222",
            "Space pair -34.603722 -58.381592",
        )

        for (sample in samples) {
            val redacted = redactor.redactMessage(sample)
            assertFalse(redacted.contains("52.5145"), "Leaked lat in: $redacted")
            assertFalse(redacted.contains("13.3501"), "Leaked lon in: $redacted")
            assertFalse(redacted.contains("33.8688"), "Leaked southern lat in: $redacted")
            assertFalse(redacted.contains("151.209"), "Leaked western lon in: $redacted")
            assertFalse(redacted.contains("23.5505"), "Leaked compact lat in: $redacted")
            assertFalse(redacted.contains("46.6333"), "Leaked compact lon in: $redacted")
            assertFalse(redacted.contains("48.8566"), "Leaked slash lat in: $redacted")
            assertFalse(redacted.contains("34.6037"), "Leaked space lat in: $redacted")
            assertTrue(redacted.contains(TraVerseRedactor.REDACTED_COORD), "Missing marker in: $redacted")
        }
    }

    @Test
    fun scrubsJsonQueryAndScientificNotationCoordinates() {
        val compactJson = """{"lat":52.514500,"lon":13.350100,"alt":42}"""
        val sciJson = """{"latitude":-3.38688e1,"longitude":1.512093E+02}"""
        val query = "https://tiles.example.invalid/locate?lat=-34.6037&lng=-58.3816&z=14"
        val keyedSci = "point lat=5.25145e1 lon=1.33501e1"

        for (sample in listOf(compactJson, sciJson, query, keyedSci)) {
            val redacted = redactor.redactMessage(sample)
            assertFalse(redacted.contains("52.5145"), "Leaked in: $redacted")
            assertFalse(redacted.contains("13.3501"), "Leaked in: $redacted")
            assertFalse(redacted.contains("3.38688"), "Leaked sci lat in: $redacted")
            assertFalse(redacted.contains("1.512093"), "Leaked sci lon in: $redacted")
            assertFalse(redacted.contains("34.6037"), "Leaked query lat in: $redacted")
            assertFalse(redacted.contains("58.3816"), "Leaked query lon in: $redacted")
            assertFalse(redacted.contains("5.25145"), "Leaked keyed sci lat in: $redacted")
            assertTrue(redacted.contains(TraVerseRedactor.REDACTED_COORD), "Missing coord marker in: $redacted")
        }
    }

    @Test
    fun scrubsDmsCoordinates() {
        val dms1 = """Position 52°30'52.2"N 13°21'00.4"E near gate"""
        val dms2 = """South 33° 52' 07.7" S, 151° 12' 33.5" W"""
        val dm = "Fix 52°30.87'N 13°21.01'E"

        for (sample in listOf(dms1, dms2, dm)) {
            val redacted = redactor.redactMessage(sample)
            assertFalse(redacted.contains("52°"), "Leaked DMS in: $redacted")
            assertFalse(redacted.contains("13°"), "Leaked DMS in: $redacted")
            assertFalse(redacted.contains("33°"), "Leaked DMS in: $redacted")
            assertFalse(redacted.contains("151°"), "Leaked DMS in: $redacted")
            assertTrue(redacted.contains(TraVerseRedactor.REDACTED_COORD), "Missing DMS marker in: $redacted")
        }
    }

    @Test
    fun scrubsH3CellIds() {
        val raw = "Unlocked hex 8a1f1d48a25ffff and parent 0x871f1d48affffff"
        val redacted = redactor.redactMessage(raw)
        assertFalse(redacted.contains("8a1f1d48a25ffff"), "Leaked H3 Res 10: $redacted")
        assertFalse(redacted.contains("871f1d48affffff"), "Leaked H3 Res 7: $redacted")
        assertTrue(redacted.contains(TraVerseRedactor.REDACTED_HEX), "Missing hex marker: $redacted")
    }

    @Test
    fun scrubsSecretsTokensJwtEmailAndPhone() {
        val rcToken = "rc_" + "AbCdEfGhIjKlMnOpQrStUvWx"
        val skToken = "sk_" + "test_1234567890abcdefghij"
        val jwt = "eyJhbGciOiJIUzI1NiJ9" + "." + "eyJzdWIiOiJ0ZXN0In0" + "." + "SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c"
        val bearer = "Authorization: Bearer " + "tok_99887766554433221100aabb"
        val raw = "Auth failed $bearer rc=$rcToken sk=$skToken jwt=$jwt user=rider.demo@example.invalid tel=+49 170 1234567"

        val redacted = redactor.redactMessage(raw)
        assertFalse(redacted.contains("AbCdEfGh"), "Leaked rc token: $redacted")
        assertFalse(redacted.contains("1234567890"), "Leaked sk token: $redacted")
        assertFalse(redacted.contains("eyJhbGci"), "Leaked jwt: $redacted")
        assertFalse(redacted.contains("tok_9988"), "Leaked bearer token: $redacted")
        assertFalse(redacted.contains("rider.demo@example.invalid"), "Leaked email: $redacted")
        assertFalse(redacted.contains("1234567"), "Leaked phone: $redacted")
        assertTrue(redacted.contains(TraVerseRedactor.REDACTED_SECRET), "Missing secret marker: $redacted")
        assertTrue(redacted.contains(TraVerseRedactor.REDACTED_PII), "Missing PII marker: $redacted")
    }

    @Test
    fun scrubsPrivacyZonePathsAndHealthKitPhi() {
        val raw = "Failed opening /Users/alice/Library/Application Support/TraVerseHealthKit/hk.sqlite " +
            "for PrivacyZone(name=HomeSweetHome) HKWorkout heartRate=168 bpm activeEnergyBurned=420"
        val redacted = redactor.redactMessage(raw)

        assertFalse(redacted.contains("/Users/alice"), "Leaked user path: $redacted")
        assertFalse(redacted.contains("hk.sqlite", ignoreCase = true), "Leaked hk.sqlite: $redacted")
        assertFalse(redacted.contains("HomeSweetHome"), "Leaked Privacy Zone name: $redacted")
        assertFalse(redacted.contains("HKWorkout", ignoreCase = true), "Leaked HKWorkout: $redacted")
        assertFalse(redacted.contains("heartRate", ignoreCase = true), "Leaked heartRate: $redacted")
        assertFalse(redacted.contains("168 bpm", ignoreCase = true), "Leaked bpm: $redacted")
        assertFalse(redacted.contains("activeEnergyBurned", ignoreCase = true), "Leaked HK energy: $redacted")
        assertTrue(redacted.contains(TraVerseRedactor.REDACTED_HEALTHKIT), "Missing HK marker: $redacted")
    }

    @Test
    fun scrubsAttributesBySensitiveKeyAndValue() {
        val attrs = mapOf(
            "event" to "ride_finalized",
            "status" to "TV_REC_OK",
            "lat" to "52.5145",
            "longitude" to "13.3501",
            "privacy_zone_name" to "My Apartment",
            "heartRate" to "154",
            "hk_workout_uuid" to "abc-123",
            "api_key" to ("appl_" + "1234567890abcdef1234"),
            "diagnostic" to "Clipped at -33.8688,151.2093 in /Users/bob/docs/ride.gpx",
        )

        val redacted = redactor.redactAttributes(attrs)
        assertEquals("ride_finalized", redacted["event"])
        assertEquals("TV_REC_OK", redacted["status"])
        assertEquals(TraVerseRedactor.REDACTED_COORD, redacted["lat"])
        assertEquals(TraVerseRedactor.REDACTED_COORD, redacted["longitude"])
        assertEquals(TraVerseRedactor.REDACTED_PRIVACY_ZONE, redacted["privacy_zone_name"])
        assertEquals(TraVerseRedactor.REDACTED_HEALTHKIT, redacted["heartRate"])
        assertEquals(TraVerseRedactor.REDACTED_HEALTHKIT, redacted["hk_workout_uuid"])
        assertEquals(TraVerseRedactor.REDACTED_SECRET, redacted["api_key"])
        val diag = redacted["diagnostic"].orEmpty()
        assertFalse(diag.contains("33.8688"), "Leaked coord in diagnostic attr: $diag")
        assertFalse(diag.contains("/Users/bob"), "Leaked path in diagnostic attr: $diag")
    }

    @Test
    fun scrubsThrowableMessageAndCauseChain() {
        val root = IllegalStateException("HKWorkout read denied on hk.sqlite at 52.514501, 13.350102")
        val outer = RuntimeException("Import failed for /Users/alice/rides/home.fit", root)

        val summary = concreteRedactor.redactThrowable(outer)
        assertFalse(summary.contains("52.5145"), "Leaked lat in throwable: $summary")
        assertFalse(summary.contains("13.3501"), "Leaked lon in throwable: $summary")
        assertFalse(summary.contains("HKWorkout", ignoreCase = true), "Leaked HK in throwable: $summary")
        assertFalse(summary.contains("hk.sqlite", ignoreCase = true), "Leaked hk.sqlite in throwable: $summary")
        assertFalse(summary.contains("/Users/alice"), "Leaked path in throwable: $summary")
        assertTrue(summary.contains("RuntimeException"))
        assertTrue(summary.contains("IllegalStateException"))
    }

    @Test
    fun preservesBenignOperationalMetrics() {
        val raw = "Route computed in 18ms, distance=14.2km, tiles=3, status=TV_ROUTE_ERR_NO_SUITABLE_EDGES(171), version=1.0.2"
        assertEquals(raw, redactor.redactMessage(raw))
    }

    @Test
    fun scrubsKotlinDataClassLatDegLonDegAndMultilineStacktrace() {
        val raw = "java.lang.IllegalStateException: Bad point TrackPoint(latDeg=52.5, lonDeg=13.3)\n" +
            "\tat com.traverse.Test.run(Test.kt:42) near -3.4e1, 1.5e2"
        val redacted = redactor.redactMessage(raw)
        assertFalse(redacted.contains("52.5"), "Leaked latDeg: $redacted")
        assertFalse(redacted.contains("13.3"), "Leaked lonDeg: $redacted")
        assertFalse(redacted.contains("-3.4e1"), "Leaked sci pair: $redacted")
        assertFalse(redacted.contains("1.5e2"), "Leaked sci pair: $redacted")
    }

    @Test
    fun scrubsJsonQuotedSecretsHealthKitAndPrivacyZoneKeys() {
        val opaqueTok = "opaque" + "CredentialValue98765"
        val secretPwd = "super" + "SecretPassphrase42"
        val raw = """{"access_token":"$opaqueTok","password":"$secretPwd","heartRate":168,"privacy_zone_name":"MyHomeSpot"}"""

        val redacted = redactor.redactMessage(raw)
        assertFalse(redacted.contains(opaqueTok), "Leaked JSON access_token: $redacted")
        assertFalse(redacted.contains(secretPwd), "Leaked JSON password: $redacted")
        assertFalse(redacted.contains("168"), "Leaked JSON heartRate: $redacted")
        assertFalse(redacted.contains("MyHomeSpot"), "Leaked JSON privacy_zone_name: $redacted")
        assertTrue(redacted.contains(TraVerseRedactor.REDACTED_SECRET), "Missing secret marker: $redacted")
        assertTrue(redacted.contains(TraVerseRedactor.REDACTED_HEALTHKIT), "Missing HK marker: $redacted")
        assertTrue(redacted.contains(TraVerseRedactor.REDACTED_PRIVACY_ZONE), "Missing PZ marker: $redacted")
    }

    @Test
    fun scrubsBasicAndOtherAuthSchemeHeadersCompletely() {
        val basicPayload = "dXNlcjp" + "zZWNyZXRwYXNzMTIz"
        val tokenPayload = "tok_" + "opaque99887766"
        val raw = "HTTP 401 Authorization: Basic $basicPayload | Header Authorization: Token $tokenPayload | {\"Authorization\":\"Basic $basicPayload\"}"

        val redacted = redactor.redactMessage(raw)
        assertFalse(redacted.contains(basicPayload), "Leaked Basic credentials: $redacted")
        assertFalse(redacted.contains(tokenPayload), "Leaked Token credentials: $redacted")
        assertTrue(redacted.contains(TraVerseRedactor.REDACTED_SECRET), "Missing secret marker: $redacted")
    }

    @Test
    fun scrubsEscapedQuotesInsideJsonSecretAndPrivacyZoneValues() {
        val raw = """{"password":"prefix\"stillSecretSuffix","access_token":"tok\"tail\\val","privacy_zone_name":"Home \"Apt 4\""}"""

        val redacted = redactor.redactMessage(raw)
        assertFalse(redacted.contains("stillSecretSuffix"), "Leaked escaped password suffix: $redacted")
        assertFalse(redacted.contains("tail"), "Leaked escaped token suffix: $redacted")
        assertFalse(redacted.contains("Apt 4"), "Leaked escaped privacy zone suffix: $redacted")
    }

    @Test
    fun scrubsQuotedStringJsonCoordinatesIncludingScientificNotation() {
        val raw = """{"latitude":"1.234567e1","longitude":"-2.345678e1","centerLatDeg":"52.514501"}"""

        val redacted = redactor.redactMessage(raw)
        assertFalse(redacted.contains("1.234567"), "Leaked quoted sci lat: $redacted")
        assertFalse(redacted.contains("2.345678"), "Leaked quoted sci lon: $redacted")
        assertFalse(redacted.contains("52.5145"), "Leaked quoted decimal lat: $redacted")
        assertTrue(redacted.contains(TraVerseRedactor.REDACTED_COORD), "Missing coord marker: $redacted")
    }

    @Test
    fun scrubsStructuredDigestAuthorizationHeaderCompletely() {
        val raw = """HTTP 401 Authorization: Digest username="demoUser", realm="demoRealm", nonce="nonceValue99", uri="/resource", response="deadbeef1234567890" failed"""

        val redacted = redactor.redactMessage(raw)
        assertFalse(redacted.contains("demoUser"), "Leaked Digest username: $redacted")
        assertFalse(redacted.contains("nonceValue99"), "Leaked Digest nonce: $redacted")
        assertFalse(redacted.contains("deadbeef1234567890"), "Leaked Digest response: $redacted")
        assertTrue(redacted.contains(TraVerseRedactor.REDACTED_SECRET), "Missing secret marker: $redacted")
    }

    @Test
    fun scrubsGate9MultiEncodingCorpusWithoutTouchingBenignMetrics() {
        val samples = listOf(
            "e7 pair 525162750, 133777040" to listOf("525162750", "133777040"),
            "fit semicircles 626489142, 159641802" to listOf("626489142", "159641802"),
            "mercator 1489200.4, 6894012.8" to listOf("1489200.4", "6894012.8"),
            "tile /tiles/14/8801/5374.mvt failed" to listOf("14/8801/5374"),
            "h3 hex 8a1f1d48a4b7fff and decimal 622042599581679615" to listOf("8a1f1d48a4b7fff", "622042599581679615"),
            "poly5 _p~iF~ps|U_ulLnnqC_mqNvxq`@ and poly6 k~faI_~dq@aBcDeFgH~iJ" to listOf("_p~iF~ps|U", "k~faI_~dq@"),
            "ios /var/mobile/Containers/Data/Application/1234/Documents/ride.fit and android /data/user/0/com.traverse.app/files/wal/a.wal" to
                listOf("/var/mobile/Containers", "/data/user/0/com.traverse.app"),
            "pack de-berlin-brandenburg bike_name=MyCarbonGravel workout_count=17 workout_duration=5432 workout_distance=42195" to
                listOf("de-berlin-brandenburg", "MyCarbonGravel", "workout_count", "5432", "42195"),
        )

        for ((raw, forbidden) in samples) {
            val redacted = redactor.redactMessage(raw)
            for (token in forbidden) {
                assertFalse(redacted.contains(token), "Gate 9 canary leaked '$token' in: $redacted")
            }
        }
    }
}
