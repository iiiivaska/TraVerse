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
        // L0: ride-recording-core
        AllowlistRule(LogChannel.SDK_REC_WAL, "WAL_FSYNC_SLOW", LogLevel.WARN, setOf("fsync_us", "frame_ver", "status", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_WAL, "WAL_APPEND_ERR", LogLevel.WARN, setOf("status_code", "errno", "frame_ver", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_WAL, "WAL_RECOVERED", LogLevel.INFO, setOf("segment_count", "gap_breaks", "dropped_tail", "status_code")),
        AllowlistRule(LogChannel.SDK_REC_PARSER, "IMPORT_PARSE_ERR", LogLevel.WARN, setOf("format_code", "status_code", "entry_index", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_ANTICHEAT, "SEGMENT_QUARANTINED", LogLevel.WARN, setOf("segment_count", "reason_code", "status_code")),
        AllowlistRule(LogChannel.SDK_REC_H3, "H3_INDEX_ERR", LogLevel.WARN, setOf("status_code", "h3_ver", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_REC_CLIP, "CLIP_FAILED", LogLevel.WARN, setOf("status_code", "circle_count", "segment_count")),

        // L0: offline-routing-core
        AllowlistRule(LogChannel.SDK_ROUTE_ACTOR, "ROUTE_ERR", LogLevel.WARN, setOf("status_code", "tiles_traversed", "elapsed_ms", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_ROUTE_ACTOR, "ACTOR_UNLOADED_BG", LogLevel.INFO, setOf("status_code", "stack_bytes")),
        AllowlistRule(LogChannel.SDK_ROUTE_MULTIPACK, "TAR_EPOCH_MISMATCH", LogLevel.WARN, setOf("status_code", "installed_pack_count", "pack_schema_ver", "epoch_mismatch")),
        AllowlistRule(LogChannel.SDK_ROUTE_MIDGARD, "MIDGARD_ERR", LogLevel.ERROR, setOf("status_code", "severity_code", "suppressed_count")),

        // L0: map-fog-engine
        AllowlistRule(LogChannel.SDK_FOG_PREP, "FOG_PREP_SLOW", LogLevel.WARN, setOf("prep_us", "culled_cells", "stale_dropped", "lod_mode", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_FOG_METAL, "METAL_DRAW_ERR", LogLevel.WARN, setOf("status_code", "frame_us", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_FOG_GLES, "GLES_DRAW_ERR", LogLevel.WARN, setOf("gl_error_code", "frame_us", "slot_index", "dropped_stale_frames", "suppressed_count")),
        AllowlistRule(LogChannel.SDK_FOG_MAPLIBRE, "MAPLIBRE_ERR", LogLevel.ERROR, setOf("status_code", "category_code", "suppressed_count")),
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

        // L3: presentation-core
        AllowlistRule(LogChannel.CORE_VM, "VM_STATE_ANOMALY", LogLevel.ERROR, setOf("screen_code", "status_code")),

        // L4: apps/ios & apps/android
        AllowlistRule(LogChannel.APP_IOS_LIFECYCLE, "IOS_LIFECYCLE", LogLevel.WARN, setOf("state_code", "status_code")),
        AllowlistRule(LogChannel.APP_IOS_LIFECYCLE, "KMP_UNHANDLED_EXCEPTION", LogLevel.ERROR, setOf("status_code", "fatal")),
        AllowlistRule(LogChannel.APP_IOS_METRICKIT, "METRICKIT_DIAGNOSTIC", LogLevel.WARN, setOf("crash_count", "hang_count", "jetsam_count", "cpu_exception_count", "disk_write_exception_count", "status_code")),
        AllowlistRule(LogChannel.APP_IOS_UI, "IOS_UI_ERR", LogLevel.ERROR, setOf("status_code")),
        AllowlistRule(LogChannel.APP_ANDROID_LIFECYCLE, "ANDROID_LIFECYCLE", LogLevel.WARN, setOf("state_code", "trim_level", "status_code")),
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
            normalized.contains("h3") ||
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
        private val SAFE_ENUM_TAG_RE = Regex("""^[A-Za-z0-9._+-]{1,64}$""")
        private val SAFE_EXCEPTION_TYPE_RE = Regex("""^[A-Za-z0-9_.$]{1,64}$""")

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
