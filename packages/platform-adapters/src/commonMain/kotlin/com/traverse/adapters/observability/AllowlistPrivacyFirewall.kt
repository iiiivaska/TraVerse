package com.traverse.adapters.observability

import com.traverse.adapters.redactor.TraVerseRedactor

data class AllowlistRule(
    val channel: LogChannel,
    val eventName: String,
    val minRemoteLevel: LogLevel = LogLevel.WARN,
    val allowedKeys: Set<String> = emptySet(),
    val healthKitStatusOnly: Boolean = channel.isHealthKit,
)

data class SanitizedTelemetryRecord(
    val channel: LogChannel,
    val eventName: String,
    val level: LogLevel,
    val statusCode: Int,
    val tidHash: Long,
    val monoNs: Long,
    val dictVersion: Int,
    val kv: Map<String, KvValue>,
)

object AllowlistEventCatalog {
    private val rules: Map<Pair<LogChannel, String>, AllowlistRule> = listOf(
        // L0: ride-recording-core (synced 1:1 with packages/ride-recording-core/src/rec_log.cpp)
        AllowlistRule(LogChannel.SDK_REC_WAL, "WAL_OPEN", LogLevel.WARN, setOf("format_ver", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_WAL, "WAL_APPEND_ERR", LogLevel.WARN, setOf("format_ver", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_WAL, "WAL_FSYNC_SLOW", LogLevel.WARN, setOf("fsync_us", "format_ver", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_WAL, "WAL_RECOVER", LogLevel.INFO, setOf("format_ver", "fix_count", "seg_count", "gap_breaks", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_WAL, "WAL_CORRUPT_TAIL", LogLevel.WARN, setOf("trunc_bytes", "fix_count", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_WAL, "WAL_CLOSE", LogLevel.WARN, setOf("format_ver", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_PARSER, "PARSER_TRACK", LogLevel.WARN, setOf("import_fmt", "point_count", "byte_len", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_PARSER, "PARSER_REJECT", LogLevel.WARN, setOf("import_fmt", "byte_len", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_PARSER, "ZIP_ENTRY", LogLevel.WARN, setOf("byte_len", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_PARSER, "ZIP_REJECT", LogLevel.WARN, setOf("byte_len", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_ANTICHEAT, "ANTICHEAT_SUMMARY", LogLevel.WARN, setOf("point_count", "seg_count", "drift_cnt", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_ANTICHEAT, "ANTICHEAT_ANOMALY", LogLevel.WARN, setOf("motorized_cnt", "teleport_cnt", "drift_cnt", "seg_count", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_H3, "H3_ENCODE", LogLevel.WARN, setOf("cell_count", "byte_len", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_H3, "H3_DECODE", LogLevel.WARN, setOf("cell_count", "h3_major", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_H3, "H3_DECODE_ERR", LogLevel.WARN, setOf("format_ver", "h3_major", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_CLIP, "CLIP_APPLIED", LogLevel.WARN, setOf("circle_count", "point_count", "seg_count", "status_code", "suppressed_count")),

        // L0: offline-routing-core (synced 1:1 with packages/offline-routing-core/src/route_log.cpp)
        AllowlistRule(LogChannel.SDK_ROUTE_ACTOR, "ACTOR_OPEN", LogLevel.WARN, setOf("tile_count", "stack_bytes", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_ROUTE_ACTOR, "ACTOR_CLOSE", LogLevel.WARN, setOf("tile_count", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_ROUTE_ACTOR, "ACTOR_OPEN_ERR", LogLevel.WARN, setOf("status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_ROUTE_ACTOR, "ROUTE_OK", LogLevel.WARN, setOf("tiles_traversed", "elapsed_us", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_ROUTE_ACTOR, "ROUTE_ERR", LogLevel.WARN, setOf("waypoint_cnt", "tiles_traversed", "elapsed_us", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_ROUTE_ACTOR, "LOCATE_ERR", LogLevel.WARN, setOf("status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_ROUTE_ACTOR, "TRACE_OK", LogLevel.WARN, setOf("tiles_traversed", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_ROUTE_MULTIPACK, "MULTIPACK_OK", LogLevel.WARN, setOf("pack_count", "tile_count", "dedup_tiles", "tar_bytes", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_ROUTE_MULTIPACK, "MULTIPACK_ERR", LogLevel.WARN, setOf("pack_count", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_ROUTE_MULTIPACK, "MULTIPACK_ENOSPC", LogLevel.WARN, setOf("pack_count", "free_bytes", "reserve_bytes", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_ROUTE_MULTIPACK, "MULTIPACK_EPOCH_ERR", LogLevel.WARN, setOf("pack_count", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_ROUTE_MIDGARD, "MIDGARD_LOG", LogLevel.ERROR, setOf("midgard_code", "midgard_severity", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_ROUTE_MIDGARD, "MIDGARD_ERR_171", LogLevel.ERROR, setOf("midgard_code", "midgard_severity", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_ROUTE_MIDGARD, "MIDGARD_TILE_IO", LogLevel.ERROR, setOf("midgard_code", "midgard_severity", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_ROUTE_MIDGARD, "MIDGARD_MEM_WARN", LogLevel.ERROR, setOf("midgard_code", "midgard_severity", "status_code", "suppressed_count")),

        // L0: map-fog-engine (synced 1:1 with packages/map-fog-engine/fog-prep/src/fog_log.cpp)
        AllowlistRule(LogChannel.SDK_FOG_PREP, "PREP_CREATE", LogLevel.WARN, setOf("status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_FOG_PREP, "PREP_DESTROY", LogLevel.WARN, setOf("status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_FOG_PREP, "DATASET_CELLS", LogLevel.WARN, setOf("cell_count", "bucket_count", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_FOG_PREP, "DATASET_CORRIDORS", LogLevel.WARN, setOf("capsule_count", "bucket_count", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_FOG_PREP, "PREP_FRAME", LogLevel.WARN, setOf("cell_count", "capsule_count", "prep_us", "lod_mode", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_FOG_PREP, "PREP_STALE_DROP", LogLevel.WARN, setOf("stale_drops", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_FOG_METAL, "METAL_FRAME", LogLevel.WARN, setOf("frame_us", "slot_index", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_FOG_METAL, "METAL_ERR", LogLevel.WARN, setOf("frame_us", "slot_index", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_FOG_GLES, "GLES_FRAME", LogLevel.WARN, setOf("frame_us", "slot_index", "stale_drops", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_FOG_GLES, "GLES_ERR", LogLevel.WARN, setOf("gl_error", "frame_us", "slot_index", "stale_drops", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_FOG_GLES, "GLES_CONTEXT_LOST", LogLevel.WARN, setOf("slot_index", "stale_drops", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_FOG_GLES, "GLES_STYLE_RELOAD", LogLevel.WARN, setOf("slot_index", "stale_drops", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_FOG_MAPLIBRE, "MAPLIBRE_LOG", LogLevel.ERROR, setOf("maplibre_cat", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_FOG_MAPLIBRE, "MAPLIBRE_TILE_ERR", LogLevel.ERROR, setOf("maplibre_cat", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_FOG_MAPLIBRE, "MAPLIBRE_STYLE_ERR", LogLevel.ERROR, setOf("maplibre_cat", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_FOG_MAPLIBRE, "MAPLIBRE_GL_ERR", LogLevel.ERROR, setOf("maplibre_cat", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_DS, "DS_FALLBACK", LogLevel.OFF, setOf("reason_code")),

        // L1: domain-core
        AllowlistRule(LogChannel.CORE_DOMAIN_QUEST, "QUEST_GEN_ERR", LogLevel.WARN, setOf("status_code", "reason_code")),
        AllowlistRule(LogChannel.CORE_DOMAIN_ENTITLEMENTS, "ENTITLEMENT_GRACE", LogLevel.WARN, setOf("access_state_code", "grace_days_left", "status_code")),
        AllowlistRule(LogChannel.CORE_DOMAIN_PRIVACY, "PRIVACY_CLIP_APPLIED", LogLevel.WARN, setOf("active_zone_count", "segment_count", "status_code")),
        AllowlistRule(LogChannel.CORE_DOMAIN_PACK, "PACK_CATALOG_SYNC", LogLevel.WARN, setOf("installed_pack_count", "pack_schema_ver", "epoch_mismatch", "status_code")),

        // L2: storage
        AllowlistRule(LogChannel.CORE_STORAGE_MAIN, "SQLITE_MAIN_ERR", LogLevel.WARN, setOf("sqlite_code", "schema_ver", "status_code")),
        AllowlistRule(LogChannel.CORE_STORAGE_BACKUP, "BACKUP_ERR", LogLevel.WARN, setOf("status_code", "entry_count", "format_ver")),
        // INVARIANT: Apple 5.1.3(i) — core.storage.hk remote & diagnostic exports allow strictly opaque numeric status_code.
        AllowlistRule(LogChannel.CORE_STORAGE_HK, "HK_READ_DEFERRED", LogLevel.WARN, setOf("status_code"), healthKitStatusOnly = true),
        AllowlistRule(LogChannel.CORE_STORAGE_HK, "HK_AUTH_EMPTY", LogLevel.WARN, setOf("status_code"), healthKitStatusOnly = true),
        AllowlistRule(LogChannel.CORE_STORAGE_HK, "HK_DB_OPEN_ERR", LogLevel.WARN, setOf("status_code"), healthKitStatusOnly = true),
        AllowlistRule(LogChannel.CORE_STORAGE_HK, "HK_PURGE_COMPLETED", LogLevel.INFO, setOf("status_code"), healthKitStatusOnly = true),

        // L2: platform-adapters
        AllowlistRule(LogChannel.CORE_ADAPTER_GPS, "GPS_FIX_REJECTED", LogLevel.WARN, setOf("reason_code", "status_code", "suppressed_count")),
        AllowlistRule(LogChannel.CORE_ADAPTER_BILLING, "BILLING_FETCH_FAILOPEN", LogLevel.WARN, setOf("status_code", "timeout_ms")),
        AllowlistRule(LogChannel.CORE_ADAPTER_OBSERVABILITY, "OBS_RING_DROPPED", LogLevel.WARN, setOf("dropped_count", "free_mib", "status_code")),
        AllowlistRule(LogChannel.CORE_ADAPTER_OBSERVABILITY, "OBS_DISK_PRUNED", LogLevel.WARN, setOf("pruned_files", "free_mib", "status_code")),
        AllowlistRule(LogChannel.CORE_ADAPTER_OBSERVABILITY, "OBS_BLACKBOX_RECOVERED", LogLevel.WARN, setOf("recovered_count", "corrupt_slots_skipped", "fallback_to_ram", "status_code")),

        // L3: presentation-core
        AllowlistRule(LogChannel.CORE_VM, "VM_STATE_ANOMALY", LogLevel.ERROR, setOf("screen_code", "status_code")),

        // L4: apps/ios & apps/android
        AllowlistRule(LogChannel.APP_IOS_LIFECYCLE, "IOS_LIFECYCLE", LogLevel.WARN, setOf("state_code", "status_code")),
        AllowlistRule(LogChannel.APP_IOS_LIFECYCLE, "KMP_UNHANDLED_EXCEPTION", LogLevel.ERROR, setOf("status_code", "fatal")),
        AllowlistRule(LogChannel.APP_IOS_METRICKIT, "METRICKIT_DIAGNOSTIC", LogLevel.WARN, setOf("crash_count", "hang_count", "jetsam_count", "cpu_exception_count", "disk_write_exception_count", "status_code")),
        AllowlistRule(LogChannel.APP_IOS_UI, "IOS_UI_ERR", LogLevel.ERROR, setOf("status_code")),
        AllowlistRule(LogChannel.APP_ANDROID_LIFECYCLE, "ANDROID_LIFECYCLE", LogLevel.WARN, setOf("state_code", "trim_level", "status_code")),
        AllowlistRule(LogChannel.APP_ANDROID_LIFECYCLE, "KMP_UNHANDLED_EXCEPTION", LogLevel.ERROR, setOf("status_code", "fatal")),
        AllowlistRule(LogChannel.APP_ANDROID_FGS, "ANDROID_FGS_EVENT", LogLevel.WARN, setOf("status_code", "fgs_state_code")),
        AllowlistRule(LogChannel.APP_ANDROID_EXITINFO, "PREV_PROCESS_EXIT", LogLevel.WARN, setOf("exit_reason", "exit_subreason", "importance", "pss_kb", "rss_kb", "active_wal_found", "status_code")),
        AllowlistRule(LogChannel.APP_ANDROID_UI, "ANDROID_UI_ERR", LogLevel.ERROR, setOf("status_code")),
    ).associateBy { it.channel to it.eventName }

    fun findRule(channel: LogChannel, eventName: String): AllowlistRule? =
        rules[channel to eventName]

    fun allRules(): Collection<AllowlistRule> = rules.values
}

class AllowlistPrivacyFirewall(
    private val redactor: TraVerseRedactor = TraVerseRedactor(),
) {
    fun filterForRemote(record: LogRecord): SanitizedTelemetryRecord? {
        val rule = AllowlistEventCatalog.findRule(record.channel, record.eventName) ?: return null
        if (rule.minRemoteLevel == LogLevel.OFF) return null
        if (!record.level.isAtLeast(rule.minRemoteLevel)) return null
        return sanitizeWithRule(record, rule)
    }

    fun filterForDiagnosticZip(record: LogRecord): SanitizedTelemetryRecord? {
        val rule = AllowlistEventCatalog.findRule(record.channel, record.eventName) ?: return null
        return sanitizeWithRule(record, rule)
    }

    // INVARIANT: ADR-006 §5.1 Echelon 1 — structural drop BEFORE Sentry NDK inproc scope mutation.
    fun sanitizeScopeTag(key: String, value: String): Pair<String, String>? {
        val normalized = normalizeKey(key)
        if (normalized !in ALLOWED_SCOPE_TAG_KEYS) return null
        if (isForbiddenKey(normalized)) return null
        val scrubbed = redactor.redactMessage(value)
        if (scrubbed != value) return null
        if (!SAFE_ENUM_TAG_RE.matches(scrubbed)) return null
        return key to scrubbed
    }

    // INVARIANT: ADR-006 §5.1 — NEVER transmit Throwable.message or filenames; emit structural exception type chain only.
    fun sanitizeThrowableSummary(throwable: Throwable): String {
        val types = ArrayList<String>(4)
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < MAX_THROWABLE_CHAIN_DEPTH) {
            val rawName = current::class.simpleName ?: "Throwable"
            val safeName = if (SAFE_EXCEPTION_TYPE_RE.matches(rawName)) rawName else "Throwable"
            types.add(safeName)
            val next = current.cause
            if (next === current) break
            current = next
            depth += 1
        }
        return types.joinToString(separator = " <- ")
    }

    // INVARIANT: ADR-006 §6.4 — capture strictly allowlisted symbolic Kotlin/JVM frames (0 Throwable.message, 0 locals/args, 0 OS paths).
    fun sanitizeThrowableStackFrames(
        throwable: Throwable,
        maxFrames: Int = MAX_STACK_FRAMES,
    ): List<StructuredStackFrame> {
        val raw = extractRawStackFrames(throwable, maxFrames)
        if (raw.isNotEmpty()) {
            return sanitizeRawStackFrames(raw, maxFrames)
        }
        val cause = throwable.cause
        return if (cause != null && cause !== throwable) {
            sanitizeRawStackFrames(extractRawStackFrames(cause, maxFrames), maxFrames)
        } else {
            emptyList()
        }
    }

    fun sanitizeRawStackFrames(
        rawFrames: List<RawStackFrame>,
        maxFrames: Int = MAX_STACK_FRAMES,
    ): List<StructuredStackFrame> {
        if (maxFrames <= 0 || rawFrames.isEmpty()) return emptyList()
        val out = ArrayList<StructuredStackFrame>(minOf(rawFrames.size, maxFrames))
        for (raw in rawFrames) {
            if (out.size >= maxFrames) break
            val module = raw.module.trim()
            val function = raw.function.trim()
            if (!SAFE_FRAME_MODULE_RE.matches(module) || redactor.redactMessage(module) != module) continue
            if (!SAFE_FRAME_FUNCTION_RE.matches(function) || redactor.redactMessage(function) != function) continue
            val safeFile = raw.fileName?.trim()?.takeIf { candidate ->
                !candidate.contains("..") &&
                    SAFE_SOURCE_BASENAME_RE.matches(candidate) &&
                    redactor.redactMessage(candidate) == candidate
            }
            val safeLine = raw.lineNumber?.takeIf { it in 1..MAX_REASONABLE_LINE_NUMBER }
            out.add(
                StructuredStackFrame(
                    module = module,
                    function = function,
                    fileName = safeFile,
                    lineNumber = safeLine,
                    inApp = module.startsWith("com.traverse.") || module.startsWith("TraVerse"),
                ),
            )
        }
        return out
    }

    fun scrubStringValue(raw: String): String = redactor.redactMessage(raw)

    // INVARIANT: ADR-006 §6.2 — redact typed string fields BEFORE JSON encoding so numeric JSON fields remain valid JSON.
    fun sanitizeJsonlRecord(record: JsonlV1Record): JsonlV1Record {
        val safeKv = LinkedHashMap<String, KvValue>(record.kv.size)
        for ((k, v) in record.kv) {
            when (v) {
                is KvValue.EnumCode -> {
                    val scrubbed = redactor.redactMessage(v.name)
                    if (scrubbed == v.name && SAFE_ENUM_TAG_RE.matches(scrubbed)) {
                        safeKv[k] = KvValue.EnumCode(scrubbed)
                    }
                }

                is KvValue.I64 -> if (v.value <= 0L || !isH3CellValue(v.value.toULong())) safeKv[k] = v
                is KvValue.U64 -> if (!isH3CellValue(v.value)) safeKv[k] = v
                is KvValue.F64 -> if (v.value.isFinite()) safeKv[k] = v
                is KvValue.Bool -> safeKv[k] = v
            }
        }
        return record.copy(
            ts = redactor.redactMessage(record.ts),
            ch = redactor.redactMessage(record.ch),
            ev = redactor.redactMessage(record.ev),
            sess = redactor.redactMessage(record.sess),
            build = redactor.redactMessage(record.build),
            kv = safeKv,
        )
    }

    private fun sanitizeWithRule(record: LogRecord, rule: AllowlistRule): SanitizedTelemetryRecord {
        val safeKv = LinkedHashMap<String, KvValue>()
        if (rule.healthKitStatusOnly || record.channel.isHealthKit) {
            // INVARIANT: Apple 5.1.3(i) — strictly numeric status_code only; 0 HKWorkout counts/durations/distances.
            val explicitStatus = record.kvs.firstOrNull { kv ->
                kv.sensitivity == KvSensitivity.NONE && kv.key == "status_code" && kv.value is KvValue.I64
            }?.value as? KvValue.I64
            safeKv["status_code"] = explicitStatus ?: KvValue.I64(record.statusCode.toLong())
        } else {
            for (kv in record.kvs) {
                if (kv.sensitivity != KvSensitivity.NONE) continue
                if (kv.key !in rule.allowedKeys) continue
                if (isForbiddenKey(normalizeKey(kv.key))) continue
                val sanitizedValue = sanitizeKvValue(kv.value) ?: continue
                safeKv[kv.key] = sanitizedValue
            }
            if ("status_code" in rule.allowedKeys && "status_code" !in safeKv && record.statusCode != 0) {
                safeKv["status_code"] = KvValue.I64(record.statusCode.toLong())
            }
        }

        // INVARIANT: freeTextNote is ALWAYS structurally dropped in Echelon 1.
        return SanitizedTelemetryRecord(
            channel = record.channel,
            eventName = rule.eventName,
            level = record.level,
            statusCode = record.statusCode,
            tidHash = record.tidHash,
            monoNs = record.monoNs,
            dictVersion = record.dictVersion,
            kv = safeKv,
        )
    }

    private fun sanitizeKvValue(value: KvValue): KvValue? =
        when (value) {
            is KvValue.I64 -> if (value.value > 0L && isH3CellValue(value.value.toULong())) null else value
            is KvValue.U64 -> if (isH3CellValue(value.value)) null else value
            is KvValue.F64 -> if (value.value.isFinite()) value else null
            is KvValue.Bool -> value
            is KvValue.EnumCode -> {
                val scrubbed = redactor.redactMessage(value.name)
                if (scrubbed != value.name || !SAFE_ENUM_TAG_RE.matches(scrubbed)) {
                    null
                } else {
                    KvValue.EnumCode(scrubbed)
                }
            }
        }

    private fun isH3CellValue(raw: ULong): Boolean {
        val mode = (raw shr 59) and 0xFuL
        val res = (raw shr 52) and 0xFuL
        val baseCell = (raw shr 45) and 0x7FuL
        return mode == 1uL && res <= 15uL && baseCell <= 121uL
    }

    private fun normalizeKey(key: String): String =
        key.lowercase().replace("_", "").replace("-", "")

    private fun isForbiddenKey(normalized: String): Boolean =
        normalized in FORBIDDEN_NORMALIZED_KEYS ||
            normalized.contains("lat") ||
            normalized.contains("lon") ||
            normalized.contains("lng") ||
            normalized.contains("coord") ||
            (normalized.contains("h3") && normalized != "h3major" && normalized != "h3ver") ||
            normalized.contains("samplecell") ||
            normalized.contains("hex") ||
            normalized.contains("polyline") ||
            normalized.contains("mercator") ||
            normalized.contains("semicircle") ||
            normalized.contains("slippy") ||
            normalized.contains("packid") ||
            normalized.contains("packname") ||
            normalized.contains("regionpack") ||
            normalized.contains("privacyzone") ||
            normalized.contains("zonename") ||
            normalized.contains("bikename") ||
            normalized.contains("filepath") ||
            normalized.contains("filename") ||
            normalized.endsWith("path") ||
            normalized.contains("minidump") ||
            normalized.contains("crashpad") ||
            normalized.contains("healthkit") ||
            normalized.contains("workout") ||
            normalized.contains("heartrate")

    companion object {
        private const val MAX_THROWABLE_CHAIN_DEPTH: Int = 8
        const val MAX_STACK_FRAMES: Int = 64
        private const val MAX_REASONABLE_LINE_NUMBER: Int = 1_000_000
        private val SAFE_ENUM_TAG_RE = Regex("""^[A-Za-z0-9._+-]{1,64}$""")
        private val SAFE_EXCEPTION_TYPE_RE = Regex("""^[A-Za-z0-9_.$]{1,64}$""")
        private val SAFE_FRAME_MODULE_RE = Regex("""^[A-Za-z0-9_.$-]{1,160}$""")
        private val SAFE_FRAME_FUNCTION_RE = Regex("""^[A-Za-z0-9_.$<>-]{1,128}$""")
        private val SAFE_SOURCE_BASENAME_RE = Regex("""^(?:SourceFile|[A-Za-z0-9_.$-]{1,96}\.(?:kt|java|swift))$""")

        private val ALLOWED_SCOPE_TAG_KEYS = setOf(
            "env",
            "build",
            "platform",
            "osversion",
            "abirec",
            "abiroute",
            "abifog",
            "channel",
            "diagmode",
        )

        private val FORBIDDEN_NORMALIZED_KEYS = setOf(
            "message",
            "freetext",
            "note",
            "user",
            "userid",
            "email",
            "ip",
            "ipaddress",
            "address",
            "phone",
            "token",
            "secret",
            "apikey",
            "password",
            "title",
            "name",
            "url",
            "uri",
        )
    }
}
