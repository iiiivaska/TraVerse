package com.traverse.adapters.redactor

import com.traverse.domain.ports.RedactorPort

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

        out = DMS_RE.replace(out, REDACTED_COORD)
        out = KEYED_COORD_RE.replace(out) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}$REDACTED_COORD"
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

    private fun isHealthKitKey(normalizedKey: String): Boolean =
        normalizedKey.startsWith("hk") ||
            normalizedKey.contains("healthkit") ||
            normalizedKey.contains("heartrate") ||
            normalizedKey == "bpm" ||
            normalizedKey.contains("vo2max") ||
            normalizedKey.contains("activeenergy") ||
            normalizedKey.contains("applehealth") ||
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
            normalizedKey.contains("homeaddress") ||
            normalizedKey.contains("workaddress") ||
            normalizedKey.contains("jitter")

    private fun isCoordKey(normalizedKey: String): Boolean =
        normalizedKey == "lat" ||
            normalizedKey == "lon" ||
            normalizedKey == "lng" ||
            normalizedKey.contains("latitude") ||
            normalizedKey.contains("longitude") ||
            normalizedKey.contains("coord") ||
            normalizedKey.contains("centerlat") ||
            normalizedKey.contains("centerlon") ||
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
            normalizedKey.contains("fullname")

    private fun isPathKey(normalizedKey: String): Boolean =
        normalizedKey.endsWith("path") || normalizedKey == "filepath"

    companion object {
        const val REDACTED_COORD: String = "[REDACTED_COORD]"
        const val REDACTED_HEX: String = "[REDACTED_HEX]"
        const val REDACTED_SECRET: String = "[REDACTED_SECRET]"
        const val REDACTED_PII: String = "[REDACTED_PII]"
        const val REDACTED_PRIVACY_ZONE: String = "[REDACTED_PRIVACY_ZONE]"
        const val REDACTED_HEALTHKIT: String = "[REDACTED_HEALTHKIT_PHI]"
        const val REDACTED_PATH: String = "[REDACTED_PATH]"

        private const val MAX_CAUSE_DEPTH: Int = 8

        private val HEALTHKIT_PATH_RE = Regex(
            """(?:[A-Za-z]:\\|/)(?:[^\s"'(),;]+(?:\s+Support)?/)+[^\s"'(),;]*(?:TraVerseHealthKit|hk\.sqlite(?:-(?:wal|shm))?)[^\s"'(),;]*""",
            RegexOption.IGNORE_CASE,
        )
        private val HEALTHKIT_KV_RE = Regex(
            """["']?(?:heart_?rate|resting_?heart_?rate|active_?energy_?burned|vo2_?max|hk_?workout(?:_?uuid)?|health_?kit(?:_?[a-z0-9_]+)?)["']?\s*[:=]\s*(?:"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|[^\s,;)}\]]+)""",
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
            """(?:PrivacyZone\([^)]*\)|["']?privacy_?zone(?:_?name)?["']?\s*[:=]\s*(?:"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|[^\s,;)}\]]+))""",
            RegexOption.IGNORE_CASE,
        )
        private val LOCAL_PATH_RE = Regex(
            """(?:(?:/Users/|/home/|/var/mobile/|/data/user/|/storage/emulated/)(?:[^\s"'(),;]+(?:\s+Support/)?)+|[A-Za-z]:\\Users\\[^\s"'(),;]+)""",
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

        private val DMS_RE = Regex(
            """\b\d{1,3}\s*°\s*\d{1,2}(?:\.\d+)?\s*['′](?:\s*\d{1,2}(?:\.\d+)?\s*["″])?\s*[NSEWnsew]\b""",
        )
        private val KEYED_COORD_RE = Regex(
            """(["']?(?:(?:min|max|center)_?)?(?:lat|lon|lng|latitude|longitude)(?:_?deg)?["']?)(\s*[:=]\s*)(?:["']\s*[+-]?(?:\d+(?:\.\d+)?|\.\d+)(?:[eE][+-]?\d+)?\s*["']|[+-]?(?:\d+(?:\.\d+)?|\.\d+)(?:[eE][+-]?\d+)?)""",
            RegexOption.IGNORE_CASE,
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
    }
}
