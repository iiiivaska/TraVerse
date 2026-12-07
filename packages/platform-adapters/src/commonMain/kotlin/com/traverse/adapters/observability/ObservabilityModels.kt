package com.traverse.adapters.observability

enum class LogLevel(val wireName: String, val code: Int) {
    TRACE("TRACE", 0),
    DEBUG("DEBUG", 1),
    INFO("INFO", 2),
    WARN("WARN", 3),
    ERROR("ERROR", 4),
    FATAL("FATAL", 5),
    OFF("OFF", 6);

    fun isAtLeast(minLevel: LogLevel): Boolean = code >= minLevel.code && this != OFF

    companion object {
        fun fromCode(code: Int): LogLevel =
            entries.firstOrNull { it.code == code } ?: INFO
    }
}

enum class KvSensitivity(val code: Int) {
    NONE(0),
    GEO(1),
    PHI(2),
    PATH(3);

    companion object {
        fun fromCode(code: Int): KvSensitivity =
            entries.firstOrNull { it.code == code } ?: PATH
    }
}

sealed interface KvValue {
    data class I64(val value: Long) : KvValue

    data class U64(val value: ULong) : KvValue

    data class F64(val value: Double) : KvValue

    data class Bool(val value: Boolean) : KvValue

    data class EnumCode(val name: String) : KvValue
}

data class LogKv(
    val key: String,
    val value: KvValue,
    val sensitivity: KvSensitivity = KvSensitivity.NONE,
) {
    override fun toString(): String =
        if (sensitivity == KvSensitivity.NONE) "LogKv($key)" else "LogKv($key=<redacted>)"
}

enum class LogChannel(
    val wireName: String,
    val layer: String,
    val isHealthKit: Boolean = false,
) {
    SDK_REC_WAL("sdk.rec.wal", "L0"),
    SDK_REC_PARSER("sdk.rec.parser", "L0"),
    SDK_REC_ANTICHEAT("sdk.rec.anticheat", "L0"),
    SDK_REC_H3("sdk.rec.h3", "L0"),
    SDK_REC_CLIP("sdk.rec.clip", "L0"),
    SDK_ROUTE_ACTOR("sdk.route.actor", "L0"),
    SDK_ROUTE_MULTIPACK("sdk.route.multipack", "L0"),
    SDK_ROUTE_MIDGARD("sdk.route.midgard", "L0"),
    SDK_FOG_PREP("sdk.fog.prep", "L0"),
    SDK_FOG_METAL("sdk.fog.metal", "L0"),
    SDK_FOG_GLES("sdk.fog.gles", "L0"),
    SDK_FOG_MAPLIBRE("sdk.fog.maplibre", "L0"),
    SDK_DS("sdk.ds.tokens", "L0"),
    CORE_DOMAIN_QUEST("core.domain.quest", "L1"),
    CORE_DOMAIN_ENTITLEMENTS("core.domain.entitlements", "L1"),
    CORE_DOMAIN_PRIVACY("core.domain.privacy", "L1"),
    CORE_DOMAIN_PACK("core.domain.pack", "L1"),
    CORE_STORAGE_MAIN("core.storage.main", "L2"),
    CORE_STORAGE_BACKUP("core.storage.backup", "L2"),
    CORE_STORAGE_HK("core.storage.hk", "L2", isHealthKit = true),
    CORE_ADAPTER_GPS("core.adapter.gps", "L2"),
    CORE_ADAPTER_BILLING("core.adapter.billing", "L2"),
    CORE_ADAPTER_OBSERVABILITY("core.adapter.observability", "L2"),
    CORE_VM("core.vm.state", "L3"),
    APP_IOS_LIFECYCLE("app.ios.lifecycle", "L4"),
    APP_IOS_METRICKIT("app.ios.metrickit", "L4"),
    APP_IOS_UI("app.ios.ui", "L4"),
    APP_ANDROID_LIFECYCLE("app.android.lifecycle", "L4"),
    APP_ANDROID_FGS("app.android.fgs", "L4"),
    APP_ANDROID_EXITINFO("app.android.exitinfo", "L4"),
    APP_ANDROID_UI("app.android.ui", "L4");

    companion object {
        fun fromWireName(wireName: String): LogChannel? =
            entries.firstOrNull { it.wireName == wireName }
    }
}

data class LogRecord(
    val channel: LogChannel,
    val eventName: String,
    val level: LogLevel,
    val statusCode: Int = 0,
    val tidHash: Long = 0L,
    val monoNs: Long = 0L,
    val dictVersion: Int = 1,
    val kvs: List<LogKv> = emptyList(),
    val freeTextNote: String? = null,
) {
    override fun toString(): String =
        "LogRecord(ch=${channel.wireName}, ev=$eventName, lvl=${level.wireName}, status=$statusCode)"
}

data class NativeFlightRecorderRecord(
    val channelWireName: String,
    val eventName: String,
    val levelCode: Int,
    val statusCode: Int,
    val tidHash: Long,
    val monoNs: Long,
    val dictVersion: Int,
    val droppedCount: Long,
    val kvs: List<LogKv> = emptyList(),
)

data class BlackBoxStatus(
    val active: Boolean = false,
    val fallbackToRam: Boolean = false,
    val writtenSlots: Long = 0L,
    val droppedSlots: Long = 0L,
    val recoveredCount: Long = 0L,
    val corruptSlotsSkipped: Long = 0L,
    val sessionGen: Long = 0L,
    val fileSizeBytes: Long = 0L,
    val slotCount: Int = 0,
) {
    companion object {
        const val DEFAULT_SLOT_COUNT: Int = 4_096
        const val MIN_PROD_SLOT_COUNT: Int = 4_096
        const val MAX_PROD_SLOT_COUNT: Int = 8_192
    }
}

data class JsonlV1Record(
    val v: Int = SCHEMA_VERSION,
    val seq: Long,
    val droppedCount: Long,
    val monoNs: Long,
    val ts: String,
    val lvl: LogLevel,
    val ch: String,
    val ev: String,
    val tid: Long,
    val sess: String,
    val build: String,
    val dictV: Int,
    val kv: Map<String, KvValue>,
) {
    init {
        require(v == SCHEMA_VERSION) { "JSONL schema version must be $SCHEMA_VERSION" }
        require(seq >= 0L) { "seq must be non-negative" }
        require(droppedCount >= 0L) { "droppedCount must be non-negative" }
        require(monoNs >= 0L) { "monoNs must be non-negative" }
    }

    companion object {
        const val SCHEMA_VERSION: Int = 1
    }
}

fun interface MonotonicClock {
    fun nowNanos(): Long
}

object JsonlV1Serializer {
    fun encode(record: JsonlV1Record): String {
        val sb = StringBuilder(256)
        sb.append("{\"v\":").append(record.v)
        sb.append(",\"seq\":").append(record.seq)
        sb.append(",\"dropped_count\":").append(record.droppedCount)
        sb.append(",\"mono_ns\":").append(record.monoNs)
        sb.append(",\"ts\":")
        appendJsonString(sb, record.ts)
        sb.append(",\"lvl\":")
        appendJsonString(sb, record.lvl.wireName)
        sb.append(",\"ch\":")
        appendJsonString(sb, record.ch)
        sb.append(",\"ev\":")
        appendJsonString(sb, record.ev)
        sb.append(",\"tid\":").append(record.tid and 0xFFFF_FFFFL)
        sb.append(",\"sess\":")
        appendJsonString(sb, record.sess)
        sb.append(",\"build\":")
        appendJsonString(sb, record.build)
        sb.append(",\"dict_v\":").append(record.dictV)
        sb.append(",\"kv\":{")
        var first = true
        for (key in record.kv.keys.sorted()) {
            if (!first) sb.append(',')
            first = false
            appendJsonString(sb, key)
            sb.append(':')
            appendKvValue(sb, record.kv.getValue(key))
        }
        sb.append("}}")
        return sb.toString()
    }

    fun encodeFlatJsonObject(entries: Map<String, Any?>): String {
        val sb = StringBuilder(128)
        sb.append('{')
        var first = true
        for (key in entries.keys.sorted()) {
            if (!first) sb.append(',')
            first = false
            appendJsonString(sb, key)
            sb.append(':')
            when (val value = entries[key]) {
                null -> sb.append("null")
                is Boolean -> sb.append(if (value) "true" else "false")
                is Int -> sb.append(value)
                is Long -> sb.append(value)
                is ULong -> sb.append(value.toString())
                is Double -> sb.append(if (value.isFinite()) value.toString() else "0")
                is KvValue -> appendKvValue(sb, value)
                else -> appendJsonString(sb, value.toString())
            }
        }
        sb.append('}')
        return sb.toString()
    }

    private fun appendKvValue(sb: StringBuilder, value: KvValue) {
        when (value) {
            is KvValue.I64 -> sb.append(value.value)
            is KvValue.U64 -> sb.append(value.value.toString())
            is KvValue.F64 -> sb.append(if (value.value.isFinite()) value.value.toString() else "0")
            is KvValue.Bool -> sb.append(if (value.value) "true" else "false")
            is KvValue.EnumCode -> appendJsonString(sb, value.name)
        }
    }

    internal fun appendJsonString(sb: StringBuilder, raw: String) {
        sb.append('"')
        for (ch in raw) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u")
                        sb.append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    fun decode(line: String): JsonlV1Record? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        val root = parseJsonObject(trimmed, 0)?.takeIf { it.second == trimmed.length }?.first ?: return null
        val v = (root["v"] as? Long)?.toInt() ?: return null
        if (v != JsonlV1Record.SCHEMA_VERSION) return null
        val seq = root["seq"] as? Long ?: return null
        val dropped = root["dropped_count"] as? Long ?: return null
        val monoNs = root["mono_ns"] as? Long ?: return null
        val ts = root["ts"] as? String ?: return null
        val lvlStr = root["lvl"] as? String ?: return null
        val lvl = LogLevel.entries.firstOrNull { it.wireName == lvlStr } ?: return null
        val ch = root["ch"] as? String ?: return null
        val ev = root["ev"] as? String ?: return null
        val tid = root["tid"] as? Long ?: return null
        val sess = root["sess"] as? String ?: return null
        val build = root["build"] as? String ?: return null
        val dictV = (root["dict_v"] as? Long)?.toInt() ?: return null
        @Suppress("UNCHECKED_CAST")
        val rawKv = root["kv"] as? Map<String, Any?> ?: return null
        val kv = LinkedHashMap<String, KvValue>(rawKv.size)
        for ((k, rawVal) in rawKv) {
            val mapped: KvValue? = when (rawVal) {
                is Long -> KvValue.I64(rawVal)
                is ULong -> KvValue.U64(rawVal)
                is Double -> KvValue.F64(rawVal)
                is Boolean -> KvValue.Bool(rawVal)
                is String -> KvValue.EnumCode(rawVal)
                else -> null
            }
            if (mapped != null) kv[k] = mapped
        }
        return if (seq >= 0L && dropped >= 0L && monoNs >= 0L) {
            JsonlV1Record(v, seq, dropped, monoNs, ts, lvl, ch, ev, tid, sess, build, dictV, kv)
        } else {
            null
        }
    }

    private fun parseJsonObject(s: String, start: Int): Pair<Map<String, Any?>, Int>? {
        var i = skipWs(s, start)
        if (i >= s.length || s[i] != '{') return null
        i += 1
        val out = LinkedHashMap<String, Any?>()
        i = skipWs(s, i)
        if (i < s.length && s[i] == '}') return out to (i + 1)
        while (i < s.length) {
            val keyRes = parseJsonString(s, i) ?: return null
            val key = keyRes.first
            i = skipWs(s, keyRes.second)
            if (i >= s.length || s[i] != ':') return null
            i = skipWs(s, i + 1)
            val valRes = parseJsonValue(s, i) ?: return null
            out[key] = valRes.first
            i = skipWs(s, valRes.second)
            if (i >= s.length) return null
            when (s[i]) {
                ',' -> i = skipWs(s, i + 1)
                '}' -> return out to (i + 1)
                else -> return null
            }
        }
        return null
    }

    private fun parseJsonValue(s: String, start: Int): Pair<Any?, Int>? {
        val i = skipWs(s, start)
        if (i >= s.length) return null
        return when (s[i]) {
            '"' -> parseJsonString(s, i)
            '{' -> parseJsonObject(s, i)
            't' -> if (s.startsWith("true", i)) true to (i + 4) else null
            'f' -> if (s.startsWith("false", i)) false to (i + 5) else null
            'n' -> if (s.startsWith("null", i)) null to (i + 4) else null
            else -> parseJsonNumber(s, i)
        }
    }

    private fun parseJsonString(s: String, start: Int): Pair<String, Int>? {
        var i = skipWs(s, start)
        if (i >= s.length || s[i] != '"') return null
        i += 1
        val sb = StringBuilder()
        while (i < s.length) {
            val ch = s[i]
            if (ch == '"') return sb.toString() to (i + 1)
            if (ch == '\\') {
                if (i + 1 >= s.length) return null
                when (val esc = s[i + 1]) {
                    '"', '\\', '/' -> { sb.append(esc); i += 2 }
                    'b' -> { sb.append('\b'); i += 2 }
                    'f' -> { sb.append('\u000C'); i += 2 }
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    'u' -> {
                        if (i + 6 > s.length) return null
                        val code = s.substring(i + 2, i + 6).toIntOrNull(16) ?: return null
                        sb.append(code.toChar())
                        i += 6
                    }
                    else -> return null
                }
            } else {
                sb.append(ch)
                i += 1
            }
        }
        return null
    }

    private fun parseJsonNumber(s: String, start: Int): Pair<Any, Int>? {
        var i = start
        if (i < s.length && s[i] == '-') i += 1
        var isFloat = false
        while (i < s.length && s[i] in "0123456789.eE+-") {
            if (s[i] == '.' || s[i] == 'e' || s[i] == 'E') isFloat = true
            i += 1
        }
        val raw = s.substring(start, i)
        if (raw.isEmpty() || raw == "-") return null
        return if (isFloat) {
            val d = raw.toDoubleOrNull() ?: return null
            d to i
        } else {
            val l = raw.toLongOrNull()
            if (l != null) {
                l to i
            } else {
                val u = raw.toULongOrNull() ?: return null
                u to i
            }
        }
    }

    private fun skipWs(s: String, start: Int): Int {
        var i = start
        while (i < s.length && s[i] in " \t\r\n") i += 1
        return i
    }
}

object IsoUtcFormatter {
    fun formatIsoMillis(epochMs: Long): String {
        val safeMs = epochMs.coerceAtLeast(0L)
        val totalSeconds = safeMs / 1000L
        val millis = (safeMs % 1000L).toInt()
        val days = totalSeconds / 86_400L
        val secondsOfDay = (totalSeconds % 86_400L).toInt()
        val hour = secondsOfDay / 3600
        val minute = (secondsOfDay % 3600) / 60
        val second = secondsOfDay % 60
        val (year, month, day) = civilFromDays(days)
        return buildString(24) {
            append(year.toString().padStart(4, '0'))
            append('-')
            append(month.toString().padStart(2, '0'))
            append('-')
            append(day.toString().padStart(2, '0'))
            append('T')
            append(hour.toString().padStart(2, '0'))
            append(':')
            append(minute.toString().padStart(2, '0'))
            append(':')
            append(second.toString().padStart(2, '0'))
            append('.')
            append(millis.toString().padStart(3, '0'))
            append('Z')
        }
    }

    fun formatCompactFilenameUtc(epochMs: Long): String {
        val iso = formatIsoMillis(epochMs)
        return iso.substring(0, 19).replace("-", "").replace(":", "") + "Z"
    }

    private fun civilFromDays(daysSinceEpoch: Long): Triple<Int, Int, Int> {
        val z = daysSinceEpoch + 719_468L
        val era = (if (z >= 0L) z else z - 146_096L) / 146_097L
        val doe = (z - era * 146_097L).toInt()
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        var y = yoe + (era * 400L).toInt()
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = mp + (if (mp < 10) 3 else -9)
        if (m <= 2) y += 1
        return Triple(y, m, d)
    }
}
