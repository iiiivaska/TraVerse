package com.traverse.adapters.redactor

import com.traverse.domain.ports.RedactorPort
import kotlin.math.abs

class TraVerseRedactor : RedactorPort {
    override fun redactMessage(raw: String): String {
        if (raw.isEmpty()) return raw
        var out = raw
        // INVARIANT: Apple 5.1.3(i) — scrub HealthKit PHI and hk.sqlite paths before generic matchers.
        out = HEALTHKIT_PATH_RE.replace(out, REDACTED_HEALTHKIT)
        out = HEALTHKIT_KV_RE.replace(out, REDACTED_HEALTHKIT)
        out = HEALTHKIT_BPM_RE.replace(out, REDACTED_HEALTHKIT)
        out = HEALTHKIT_TOKEN_RE.replace(out, REDACTED_HEALTHKIT)

        out = PRIVACY_ZONE_FIELD_RE.replace(out, REDACTED_PRIVACY_ZONE)
        out = REGION_PACK_KV_RE.replace(out, REDACTED_REGION_PACK)
        out = BIKE_NAME_KV_RE.replace(out, REDACTED_PII)
        out = LOCAL_PATH_RE.replace(out, REDACTED_PATH)

        out = JWT_RE.replace(out, REDACTED_SECRET)
        out = DIGEST_AUTH_RE.replace(out, "Digest $REDACTED_SECRET")
        out = AUTH_SCHEME_RE.replace(out) { match ->
            "${match.groupValues[1]} $REDACTED_SECRET"
        }
        out = PREFIXED_SECRET_RE.replace(out, REDACTED_SECRET)
        out = KEYED_SECRET_RE.replace(out) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}$REDACTED_SECRET"
        }

        out = EMAIL_RE.replace(out, REDACTED_PII)
        out = PHONE_RE.replace(out, REDACTED_PII)

        out = KEYED_POLYLINE_RE.replace(out) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}$REDACTED_POLYLINE"
        }

        out = DMS_RE.replace(out, REDACTED_COORD)
        out = KEYED_INT_COORD_RE.replace(out) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}$REDACTED_COORD"
        }
        out = KEYED_MERCATOR_RE.replace(out) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}$REDACTED_COORD"
        }
        out = KEYED_COORD_RE.replace(out) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}$REDACTED_COORD"
        }

        out = SLIPPY_TILE_RE.replace(out) { match ->
            val z = match.groupValues[1].toIntOrNull()
            val x = match.groupValues[2].toLongOrNull()
            val y = match.groupValues[3].toLongOrNull()
            if (z != null && x != null && y != null && isValidSlippyTile(z, x, y)) {
                REDACTED_COORD
            } else {
                match.value
            }
        }

        out = MERCATOR_PAIR_RE.replace(out) { match ->
            val x = match.groupValues[1].toDoubleOrNull()
            val y = match.groupValues[2].toDoubleOrNull()
            if (x != null && y != null && isWebMercatorRange(x) && isWebMercatorRange(y)) {
                REDACTED_COORD
            } else {
                match.value
            }
        }
        out = STANDALONE_MERCATOR_RE.replace(out) { match ->
            val v = match.value.toDoubleOrNull()
            if (v != null && abs(v) >= 100_000.0 && abs(v) <= WEB_MERCATOR_MAX_M) REDACTED_COORD else match.value
        }

        out = COORD_PAIR_RE.replace(out) { match ->
            val lat = match.groupValues[1].toDoubleOrNull()
            val lon = match.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
                REDACTED_COORD
            } else {
                match.value
            }
        }
        out = HIGH_PRECISION_COORD_RE.replace(out) { match ->
            val value = match.value.toDoubleOrNull()
            if (value != null && value in -180.0..180.0) REDACTED_COORD else match.value
        }

        out = H3_CELL_RE.replace(out, REDACTED_HEX)
        out = H3_DECIMAL_RE.replace(out) { match ->
            val raw = match.value.toULongOrNull()
            if (raw != null && isValidH3CellIndex(raw)) REDACTED_HEX else match.value
        }

        out = INT_COORD_PAIR_RE.replace(out) { match ->
            val a = match.groupValues[1].toLongOrNull()
            val b = match.groupValues[2].toLongOrNull()
            if (a != null && b != null && isEncodedIntCoord(a) && isEncodedIntCoord(b)) {
                REDACTED_COORD
            } else {
                match.value
            }
        }
        out = STANDALONE_INT_COORD_RE.replace(out) { match ->
            val rawNum = match.groupValues[1]
            val v = rawNum.toLongOrNull()
            val prefix = out.substring(0, match.range.first)
            if (v != null && isStandaloneEncodedIntCoord(v) && !TIMESTAMP_OR_SIZE_PREFIX_RE.containsMatchIn(prefix)) {
                REDACTED_COORD
            } else {
                match.value
            }
        }

        out = REGION_PACK_SLUG_RE.replace(out, REDACTED_REGION_PACK)
        out = RAW_POLYLINE_RE.replace(out) { match ->
            val token = match.value
            if (isLikelyEncodedPolyline(token)) REDACTED_POLYLINE else token
        }
        return out
    }

    override fun redactAttributes(attributes: Map<String, String>): Map<String, String> {
        if (attributes.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>(attributes.size)
        for ((key, value) in attributes) {
            val normalizedKey = key.lowercase().replace("_", "").replace("-", "")
            val scrubbedValue = when {
                isHealthKitKey(normalizedKey) -> REDACTED_HEALTHKIT
                isSecretKey(normalizedKey) -> REDACTED_SECRET
                isPrivacyZoneKey(normalizedKey) -> REDACTED_PRIVACY_ZONE
                isRegionPackKey(normalizedKey) -> REDACTED_REGION_PACK
                isPolylineKey(normalizedKey) -> REDACTED_POLYLINE
                isCoordKey(normalizedKey) -> REDACTED_COORD
                isHexKey(normalizedKey) -> REDACTED_HEX
                isPiiKey(normalizedKey) -> REDACTED_PII
                isPathKey(normalizedKey) -> REDACTED_PATH
                else -> redactMessage(value)
            }
            result[key] = scrubbedValue
        }
        return result
    }

    fun redactThrowable(throwable: Throwable): String {
        val parts = ArrayList<String>(4)
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            val typeName = current::class.simpleName ?: "Throwable"
            val scrubbedMsg = current.message?.let(::redactMessage).orEmpty()
            parts.add(if (scrubbedMsg.isNotEmpty()) "$typeName: $scrubbedMsg" else typeName)
            val next = current.cause
            if (next === current) break
            current = next
            depth += 1
        }
        return parts.joinToString(separator = " <- ")
    }

    private fun isValidSlippyTile(z: Int, x: Long, y: Long): Boolean {
        if (z !in 1..22) return false
        if (z in 1..12 && x in 1L..31L && y in 1900L..2100L) return false
        val maxCoord = (1L shl z) - 1L
        if (x !in 0L..maxCoord || y !in 0L..maxCoord) return false
        return z >= 6 || x > 31L || y > 31L
    }

    private fun isWebMercatorRange(v: Double): Boolean =
        v.isFinite() && abs(v) in 10_000.0..WEB_MERCATOR_MAX_M

    private fun isEncodedIntCoord(v: Long): Boolean =
        abs(v) in 10_000_000L..FIT_SEMICIRCLE_MAX

    private fun isStandaloneEncodedIntCoord(v: Long): Boolean =
        abs(v) in 100_000_000L..FIT_SEMICIRCLE_MAX

    private fun isValidH3CellIndex(raw: ULong): Boolean {
        val mode = (raw shr 59) and 0xFuL
        val res = (raw shr 52) and 0xFuL
        val baseCell = (raw shr 45) and 0x7FuL
        return mode == 1uL && res <= 15uL && baseCell <= 121uL
    }

    private fun isLikelyEncodedPolyline(token: String): Boolean {
        if (token.length < 12) return false
        if (token.startsWith("[REDACTED_")) return false
        var upperCount = 0
        var lowerCount = 0
        var specialCount = 0
        for (ch in token) {
            when {
                ch in 'A'..'Z' -> upperCount += 1
                ch in 'a'..'z' -> lowerCount += 1
                ch in POLYLINE_SPECIAL_CHARS -> specialCount += 1
            }
        }
        return specialCount >= 2 && upperCount >= 1 && lowerCount >= 1
    }

    private fun isHealthKitKey(normalizedKey: String): Boolean =
        normalizedKey.startsWith("hk") ||
            normalizedKey.contains("healthkit") ||
            normalizedKey.contains("heartrate") ||
            normalizedKey == "bpm" ||
            normalizedKey.contains("vo2max") ||
            normalizedKey.contains("activeenergy") ||
            normalizedKey.contains("applehealth") ||
            normalizedKey.contains("workoutcount") ||
            normalizedKey.contains("workoutduration") ||
            normalizedKey.contains("workoutdistance") ||
            normalizedKey == "phi"

    private fun isSecretKey(normalizedKey: String): Boolean =
        normalizedKey.contains("apikey") ||
            normalizedKey.contains("apisecret") ||
            normalizedKey.contains("token") ||
            normalizedKey.contains("secret") ||
            normalizedKey.contains("password") ||
            normalizedKey.contains("authorization") ||
            normalizedKey.contains("credential") ||
            normalizedKey.contains("privatekey")

    private fun isPrivacyZoneKey(normalizedKey: String): Boolean =
        normalizedKey.contains("privacyzone") ||
            normalizedKey.contains("zonename") ||
            normalizedKey.contains("homeaddress") ||
            normalizedKey.contains("workaddress") ||
            normalizedKey.contains("jitter")

    private fun isRegionPackKey(normalizedKey: String): Boolean =
        normalizedKey == "packid" ||
            normalizedKey == "packname" ||
            normalizedKey == "regionpack" ||
            normalizedKey == "regionpackid" ||
            normalizedKey == "homeregionpackid" ||
            normalizedKey == "homepack"

    private fun isPolylineKey(normalizedKey: String): Boolean =
        normalizedKey.contains("polyline") ||
            normalizedKey == "routegeom" ||
            normalizedKey == "encodedshape"

    private fun isCoordKey(normalizedKey: String): Boolean =
        normalizedKey == "lat" ||
            normalizedKey == "lon" ||
            normalizedKey == "lng" ||
            normalizedKey.contains("latitude") ||
            normalizedKey.contains("longitude") ||
            normalizedKey.contains("coord") ||
            normalizedKey.contains("centerlat") ||
            normalizedKey.contains("centerlon") ||
            normalizedKey.contains("late7") ||
            normalizedKey.contains("lone7") ||
            normalizedKey.contains("semicircle") ||
            normalizedKey.contains("mercator") ||
            normalizedKey == "slippy" ||
            normalizedKey == "tilezxy" ||
            normalizedKey == "gps"

    private fun isHexKey(normalizedKey: String): Boolean =
        normalizedKey == "h3" ||
            normalizedKey == "hexid" ||
            normalizedKey == "cellid" ||
            normalizedKey.contains("h3cell") ||
            normalizedKey.contains("hexids")

    private fun isPiiKey(normalizedKey: String): Boolean =
        normalizedKey.contains("email") ||
            normalizedKey.contains("phone") ||
            normalizedKey == "tel" ||
            normalizedKey.contains("address") ||
            normalizedKey.contains("fullname") ||
            normalizedKey == "bikename" ||
            normalizedKey == "bikelabel"

    private fun isPathKey(normalizedKey: String): Boolean =
        normalizedKey.endsWith("path") || normalizedKey == "filepath" || normalizedKey == "filename"

    companion object {
        const val REDACTED_COORD: String = "[REDACTED_COORD]"
        const val REDACTED_HEX: String = "[REDACTED_HEX]"
        const val REDACTED_POLYLINE: String = "[REDACTED_POLYLINE]"
        const val REDACTED_REGION_PACK: String = "[REDACTED_REGION_PACK]"
        const val REDACTED_SECRET: String = "[REDACTED_SECRET]"
        const val REDACTED_PII: String = "[REDACTED_PII]"
        const val REDACTED_PRIVACY_ZONE: String = "[REDACTED_PRIVACY_ZONE]"
        const val REDACTED_HEALTHKIT: String = "[REDACTED_HEALTHKIT_PHI]"
        const val REDACTED_PATH: String = "[REDACTED_PATH]"

        private const val MAX_CAUSE_DEPTH: Int = 8
        private const val WEB_MERCATOR_MAX_M: Double = 20_037_509.0
        private const val FIT_SEMICIRCLE_MAX: Long = 2_147_483_648L
        private const val POLYLINE_SPECIAL_CHARS: String = "~`@^|{}[]\\"

        private val HEALTHKIT_PATH_RE = Regex(
            """(?:[A-Za-z]:\\|/)(?:[^\s"'(),;]+(?:\s+Support)?/)+[^\s"'(),;]*(?:TraVerseHealthKit|hk\.sqlite(?:-(?:wal|shm))?)[^\s"'(),;]*""",
            RegexOption.IGNORE_CASE,
        )
        private val HEALTHKIT_KV_RE = Regex(
            """["']?(?:heart_?rate|resting_?heart_?rate|active_?energy_?burned|vo2_?max|hk_?workout(?:_?(?:uuid|count|duration|distance|timestamp))?|workout_?(?:count|duration|distance|timestamp)|hk_?(?:duration|distance|count|timestamp)|health_?kit(?:_?[a-z0-9_]+)?)["']?\s*[:=]\s*(?:"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|[^\s,;)}\]]+)""",
            RegexOption.IGNORE_CASE,
        )
        private val HEALTHKIT_BPM_RE = Regex(
            """\b\d{2,3}(?:\.\d+)?\s*bpm\b""",
            RegexOption.IGNORE_CASE,
        )
        private val HEALTHKIT_TOKEN_RE = Regex(
            """\b(?:HKWorkout[A-Za-z0-9_]*|HKQuantity[A-Za-z0-9_]*|HKHealthStore|HKError[A-Za-z0-9_]*|healthkit|apple_healthkit|hk\.sqlite(?:-(?:wal|shm))?|heart_?rate|activeEnergyBurned|restingHeartRate|vo2Max)\b""",
            RegexOption.IGNORE_CASE,
        )

        private val PRIVACY_ZONE_FIELD_RE = Regex(
            """(?:PrivacyZone\([^)]*\)|["']?(?:privacy_?zone(?:_?name)?|zone_?name)["']?\s*[:=]\s*(?:"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|[^\s,;)}\]]+))""",
            RegexOption.IGNORE_CASE,
        )
        private val REGION_PACK_KV_RE = Regex(
            """["']?(?:(?:region_?)?pack_?(?:id|name)|home_?(?:region_?)?pack(?:_?id)?)["']?\s*[:=]\s*(?:"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|[^\s,;)}\]]+)""",
            RegexOption.IGNORE_CASE,
        )
        private val REGION_PACK_SLUG_RE = Regex(
            """\b(?:de|fr|gb|uk|us|ca|es|it|nl|be|ch|at|pl|cz|se|no|dk|fi|pt|au|nz|jp|kr|br|mx|ru|eu)-[a-z]{3,}(?:-[a-z]{2,})+\b""",
        )
        private val BIKE_NAME_KV_RE = Regex(
            """["']?bike_?(?:name|label|title)["']?\s*[:=]\s*(?:"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|[^\s,;)}\]]+)""",
            RegexOption.IGNORE_CASE,
        )
        private val LOCAL_PATH_RE = Regex(
            """(?:(?:/Users/|/home/|/private/var/mobile/|/var/mobile/|/data/user/|/data/data/|/storage/emulated/)(?:[^\s"'(),;]+(?:\s+Support/)?)+|[A-Za-z]:\\Users\\[^\s"'(),;]+)""",
        )

        private val JWT_RE = Regex(
            """\beyJ[A-Za-z0-9_-]{6,}\.[A-Za-z0-9_-]{6,}\.[A-Za-z0-9_-]{6,}\b""",
        )
        private val DIGEST_AUTH_RE = Regex(
            """\bDigest\s+[A-Za-z_][A-Za-z0-9_-]*\s*=\s*(?:"(?:\\.|[^"\\])*"|[^\s,]+)(?:\s*,\s*[A-Za-z_][A-Za-z0-9_-]*\s*=\s*(?:"(?:\\.|[^"\\])*"|[^\s,]+))*""",
            RegexOption.IGNORE_CASE,
        )
        private val AUTH_SCHEME_RE = Regex(
            """\b(Bearer|Basic|Token|ApiKey)\s+[A-Za-z0-9._~+/=-]{4,}""",
            RegexOption.IGNORE_CASE,
        )
        private val PREFIXED_SECRET_RE = Regex(
            """\b(?:rc_|appl_|goog_|sk_|sk-|pk_|rk_|ghp_|gho_|ghu_|ghs_|ghr_|github_pat_|AIza|AKIA|ASIA|xox[baprs]-|fc-)[A-Za-z0-9._-]{8,}\b""",
        )
        private val KEYED_SECRET_RE = Regex(
            """(["']?(?:api_?key|api_?secret|access_?token|refresh_?token|client_?secret|secret_?key|private_?key|password|authorization)["']?)(\s*[:=]\s*)(?:"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|[^\s,;)}\]]+)""",
            RegexOption.IGNORE_CASE,
        )

        private val EMAIL_RE = Regex(
            """\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b""",
        )
        private val PHONE_RE = Regex(
            """(?<!\w)\+\d{1,3}[\s.-]?\(?\d{2,4}\)?[\s.-]?\d{3,4}[\s.-]?\d{3,4}\b""",
        )

        private val KEYED_POLYLINE_RE = Regex(
            """(["']?(?:encoded_?)?polyline[56]?["']?)(\s*[:=]\s*)(?:"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|[^\s,;)}\]]+)""",
            RegexOption.IGNORE_CASE,
        )
        private val RAW_POLYLINE_RE = Regex(
            """(?<![A-Za-z0-9_/?#&=-])[?@A-Za-z\[\]\\^_`{|}~]{12,}(?![A-Za-z0-9])""",
        )

        private val DMS_RE = Regex(
            """\b\d{1,3}\s*°\s*\d{1,2}(?:\.\d+)?\s*['′](?:\s*\d{1,2}(?:\.\d+)?\s*["″])?\s*[NSEWnsew]\b""",
        )
        private val KEYED_INT_COORD_RE = Regex(
            """(["']?(?:(?:position_?)?(?:lat|lon|lng|long)(?:_?e7|_?semicircles?)|semicircle(?:_?(?:lat|lon))?)["']?)(\s*[:=]\s*)(?:["']\s*[+-]?\d{6,10}\s*["']|[+-]?\d{6,10})""",
            RegexOption.IGNORE_CASE,
        )
        private val KEYED_MERCATOR_RE = Regex(
            """(["']?(?:(?:web_?)?mercator_?[xy]|epsg_?3857_?[xy])["']?)(\s*[:=]\s*)(?:["']\s*[+-]?\d+(?:\.\d+)?\s*["']|[+-]?\d+(?:\.\d+)?)""",
            RegexOption.IGNORE_CASE,
        )
        private val KEYED_COORD_RE = Regex(
            """(["']?(?:(?:min|max|center)_?)?(?:lat|lon|lng|latitude|longitude)(?:_?deg)?["']?)(\s*[:=]\s*)(?:["']\s*[+-]?(?:\d+(?:\.\d+)?|\.\d+)(?:[eE][+-]?\d+)?\s*["']|[+-]?(?:\d+(?:\.\d+)?|\.\d+)(?:[eE][+-]?\d+)?)""",
            RegexOption.IGNORE_CASE,
        )
        private val SLIPPY_TILE_RE = Regex(
            """(?<![\w])(\d{1,2})/(\d{1,7})/(\d{1,7})(?:\.(?:pbf|mvt|png|webp|jpg|pmtiles|json))?(?![\w])""",
            RegexOption.IGNORE_CASE,
        )
        private val MERCATOR_PAIR_RE = Regex(
            """(?<![\w.])([+-]?\d{5,8}\.\d+)\s*(?:,|/|\s)\s*([+-]?\d{5,8}\.\d+)(?![\w.])""",
        )
        private val STANDALONE_MERCATOR_RE = Regex(
            """(?<![\w.])[+-]?\d{6,8}\.\d+(?![\w.])""",
        )
        private val COORD_PAIR_RE = Regex(
            """(?<![\w.])([+-]?\d{1,2}(?:\.\d{3,}(?:[eE][+-]?\d+)?|\.\d+[eE][+-]?\d+))\s*(?:,|/|\s)\s*([+-]?\d{1,3}(?:\.\d{3,}(?:[eE][+-]?\d+)?|\.\d+[eE][+-]?\d+))(?![\w.])""",
        )
        private val HIGH_PRECISION_COORD_RE = Regex(
            """(?<![\w.])[+-]?(?:\d{1,3}\.\d{4,}(?:[eE][+-]?\d+)?|\d\.\d{3,}[eE][+-]?\d+)(?![\w.])""",
        )
        private val H3_CELL_RE = Regex(
            """\b(?:0x)?8[0-9a-fA-F]{14}\b""",
        )
        private val H3_DECIMAL_RE = Regex(
            """(?<![\w.])(5[7-9]\d{16}|6[0-4]\d{16})(?![\w.])""",
        )
        private val INT_COORD_PAIR_RE = Regex(
            """(?<![\w.])([+-]?\d{8,10})\s*(?:,|/|\s)\s*([+-]?\d{8,10})(?![\w.])""",
        )
        private val STANDALONE_INT_COORD_RE = Regex(
            """(?<![\w.])([+-]?\d{9,10})(?![\w.])""",
        )
        private val TIMESTAMP_OR_SIZE_PREFIX_RE = Regex(
            """(?:mono_?ns|epoch(?:_?s|_?ms)?|timestamp|ts|seq|bytes|size_?bytes|fsync_?us)["']?\s*[:=]\s*["']?$""",
            RegexOption.IGNORE_CASE,
        )
    }
}
