package com.traverse.adapters.observability

data class DiagnosticFileEntry(
    val name: String,
    val sizeBytes: Long,
    val modifiedAtEpochMs: Long,
)

interface DiagnosticFileSystem {
    fun freeSpaceBytes(): Long

    fun listDiagnosticFiles(): List<DiagnosticFileEntry>

    fun writeFile(name: String, bytes: ByteArray): Boolean

    fun readFile(name: String): ByteArray?

    fun deleteFile(name: String): Boolean
}

class InMemoryDiagnosticFileSystem(
    var simulatedFreeSpaceBytes: Long = 512L * 1024L * 1024L,
    private var nowEpochMsProvider: () -> Long = { 0L },
) : DiagnosticFileSystem {
    private data class StoredFile(val bytes: ByteArray, val modifiedAtMs: Long)

    private val lock = createPlatformLock()
    private val files = LinkedHashMap<String, StoredFile>()

    override fun freeSpaceBytes(): Long = lock.withLock { simulatedFreeSpaceBytes }

    override fun listDiagnosticFiles(): List<DiagnosticFileEntry> = lock.withLock {
        files.entries.map { (name, stored) ->
            DiagnosticFileEntry(name = name, sizeBytes = stored.bytes.size.toLong(), modifiedAtEpochMs = stored.modifiedAtMs)
        }
    }

    override fun writeFile(name: String, bytes: ByteArray): Boolean = lock.withLock {
        val prevSize = files[name]?.bytes?.size?.toLong() ?: 0L
        val delta = bytes.size.toLong() - prevSize
        if (delta > 0L && simulatedFreeSpaceBytes < delta) return@withLock false
        files[name] = StoredFile(bytes.copyOf(), nowEpochMsProvider())
        simulatedFreeSpaceBytes -= delta
        true
    }

    override fun readFile(name: String): ByteArray? = lock.withLock { files[name]?.bytes?.copyOf() }

    override fun deleteFile(name: String): Boolean = lock.withLock {
        val removed = files.remove(name) ?: return@withLock false
        simulatedFreeSpaceBytes += removed.bytes.size.toLong()
        true
    }
}

class DiagnosticStorageGuard(
    private val fileSystem: DiagnosticFileSystem,
    val maxDiagnosticBytes: Long = MAX_DIAGNOSTIC_DISK_BYTES,
    val walSafetyReserveBytes: Long = WAL_SAFETY_RESERVE_BYTES,
) {
    init {
        require(maxDiagnosticBytes > 0L) { "maxDiagnosticBytes must be positive" }
        require(walSafetyReserveBytes >= 0L) { "walSafetyReserveBytes must be non-negative" }
    }

    // INVARIANT: ADR-006 §4.4 — serialize check-budget -> evict -> write & prune across concurrent JSONL consumer and crash threads.
    private val ioLock = createPlatformLock()
    private var beforeBlackBoxUnlink: (() -> Unit)? = null

    fun setBeforeBlackBoxUnlink(callback: (() -> Unit)?) = ioLock.withLock {
        beforeBlackBoxUnlink = callback
    }

    // INVARIANT: ADR-002 §2.3 & ADR-006 §4.4 — 1Hz GPS WAL always holds priority over diagnostic storage.
    fun writeSafely(name: String, bytes: ByteArray, effectiveMaxBytes: Long = maxDiagnosticBytes): Boolean = ioLock.withLock {
        val cap = minOf(maxDiagnosticBytes, effectiveMaxBytes)
        val needed = bytes.size.toLong()
        if (needed > cap) return@withLock false

        val free = runCatching { fileSystem.freeSpaceBytes() }.getOrElse { return@withLock false }
        if (free - needed < walSafetyReserveBytes) {
            pruneAllDiagnostics()
            return@withLock false
        }

        val currentFiles = runCatching { fileSystem.listDiagnosticFiles() }.getOrElse { return@withLock false }
        var totalUsed = currentFiles
            .filter { it.name != name && it.name != DIAGNOSTIC_DEADLINE_META_FILE }
            .sumOf { it.sizeBytes }
        if (totalUsed + needed > cap) {
            val oldestFirst = currentFiles
                .filter {
                    it.name != name &&
                        it.name != DIAGNOSTIC_DEADLINE_META_FILE &&
                        it.name != BLACKBOX_FILE_NAME
                }
                .sortedWith(compareBy<DiagnosticFileEntry> { it.modifiedAtEpochMs }.thenBy { it.name })
            for (candidate in oldestFirst) {
                if (totalUsed + needed <= cap) break
                if (runCatching { fileSystem.deleteFile(candidate.name) }.getOrDefault(false)) {
                    totalUsed -= candidate.sizeBytes
                }
            }
        }
        if (totalUsed + needed > cap) return@withLock false

        val postFree = runCatching { fileSystem.freeSpaceBytes() }.getOrElse { return@withLock false }
        if (postFree - needed < walSafetyReserveBytes) return@withLock false

        runCatching { fileSystem.writeFile(name, bytes) }.getOrDefault(false)
    }

    fun pruneAllDiagnostics(): Int = ioLock.withLock {
        val files = runCatching { fileSystem.listDiagnosticFiles() }.getOrElse { return@withLock 0 }
        var deleted = 0
        for (entry in files) {
            if (entry.name == BLACKBOX_FILE_NAME) {
                // INVARIANT: ADR-006 §4.4 — unmap active blackbox.bin strictly before unlink so OS reclaims blocks immediately for WAL.
                runCatching { beforeBlackBoxUnlink?.invoke() }
            }
            if (runCatching { fileSystem.deleteFile(entry.name) }.getOrDefault(false)) {
                deleted += 1
            }
        }
        deleted
    }

    fun listDiagnosticFiles(): List<DiagnosticFileEntry> = ioLock.withLock {
        runCatching { fileSystem.listDiagnosticFiles() }.getOrElse { emptyList() }
    }

    fun readFile(name: String): ByteArray? = ioLock.withLock {
        runCatching { fileSystem.readFile(name) }.getOrNull()
    }

    fun deleteFile(name: String): Boolean = ioLock.withLock {
        runCatching { fileSystem.deleteFile(name) }.getOrDefault(false)
    }

    fun writeMetadata(name: String, bytes: ByteArray): Boolean = ioLock.withLock {
        val needed = bytes.size.toLong()
        val free = runCatching { fileSystem.freeSpaceBytes() }.getOrElse { return@withLock false }
        if (free - needed < walSafetyReserveBytes) return@withLock false
        runCatching { fileSystem.writeFile(name, bytes) }.getOrDefault(false)
    }

    fun pruneDiagnosticJsonl(): Int = ioLock.withLock {
        val files = listDiagnosticFiles().filter { it.name.endsWith(".jsonl") }
        var deleted = 0
        for (entry in files) {
            if (deleteFile(entry.name)) deleted += 1
        }
        deleted
    }

    // INVARIANT: ADR-006 §6.3 & §7.1 — Diagnostic Mode expiry prunes temp JSONL/ZIP/deadline, preserving remote Sentry spool.
    fun pruneDiagnosticModeFiles(): Int = ioLock.withLock {
        val files = listDiagnosticFiles().filter { entry ->
            entry.name.endsWith(".jsonl") ||
                entry.name.endsWith(".zip") ||
                entry.name == DIAGNOSTIC_DEADLINE_META_FILE
        }
        var deleted = 0
        for (entry in files) {
            if (deleteFile(entry.name)) deleted += 1
        }
        deleted
    }

    companion object {
        const val DIAGNOSTIC_DEADLINE_META_FILE: String = ".diagnostic-mode-deadline.txt"
        const val BLACKBOX_FILE_NAME: String = "blackbox.bin"
        const val MAX_DIAGNOSTIC_DISK_BYTES: Long = 20L * 1024L * 1024L
        const val WAL_SAFETY_RESERVE_BYTES: Long = 150L * 1024L * 1024L
    }
}

interface DiagnosticZipCodec {
    fun encode(entries: Map<String, ByteArray>): ByteArray
}

object PureKotlinStoredZipCodec : DiagnosticZipCodec {
    override fun encode(entries: Map<String, ByteArray>): ByteArray {
        val sortedNames = entries.keys.sorted()
        val body = ArrayList<Byte>()
        val centralDir = ArrayList<Byte>()

        fun MutableList<Byte>.writeU16Le(v: Int) {
            add((v and 0xFF).toByte())
            add(((v ushr 8) and 0xFF).toByte())
        }

        fun MutableList<Byte>.writeU32Le(v: Long) {
            add((v and 0xFFL).toByte())
            add(((v ushr 8) and 0xFFL).toByte())
            add(((v ushr 16) and 0xFFL).toByte())
            add(((v ushr 24) and 0xFFL).toByte())
        }

        fun MutableList<Byte>.writeBytes(data: ByteArray) {
            for (b in data) add(b)
        }

        for (name in sortedNames) {
            val payload = entries.getValue(name)
            val nameBytes = name.encodeToByteArray()
            val crc = crc32(payload)
            val localOffset = body.size.toLong()

            body.writeU32Le(0x04034B50L)
            body.writeU16Le(20)
            body.writeU16Le(0x0800)
            body.writeU16Le(0)
            body.writeU16Le(0)
            body.writeU16Le(0)
            body.writeU32Le(crc)
            body.writeU32Le(payload.size.toLong())
            body.writeU32Le(payload.size.toLong())
            body.writeU16Le(nameBytes.size)
            body.writeU16Le(0)
            body.writeBytes(nameBytes)
            body.writeBytes(payload)

            centralDir.writeU32Le(0x02014B50L)
            centralDir.writeU16Le(20)
            centralDir.writeU16Le(20)
            centralDir.writeU16Le(0x0800)
            centralDir.writeU16Le(0)
            centralDir.writeU16Le(0)
            centralDir.writeU16Le(0)
            centralDir.writeU32Le(crc)
            centralDir.writeU32Le(payload.size.toLong())
            centralDir.writeU32Le(payload.size.toLong())
            centralDir.writeU16Le(nameBytes.size)
            centralDir.writeU16Le(0)
            centralDir.writeU16Le(0)
            centralDir.writeU16Le(0)
            centralDir.writeU16Le(0)
            centralDir.writeU32Le(0L)
            centralDir.writeU32Le(localOffset)
            centralDir.writeBytes(nameBytes)
        }

        val cdOffset = body.size.toLong()
        val cdSize = centralDir.size.toLong()
        body.addAll(centralDir)

        body.writeU32Le(0x06054B50L)
        body.writeU16Le(0)
        body.writeU16Le(0)
        body.writeU16Le(sortedNames.size)
        body.writeU16Le(sortedNames.size)
        body.writeU32Le(cdSize)
        body.writeU32Le(cdOffset)
        body.writeU16Le(0)

        return ByteArray(body.size) { body[it] }
    }

    private fun crc32(data: ByteArray): Long {
        var crc = 0xFFFF_FFFFL
        for (b in data) {
            crc = crc xor (b.toLong() and 0xFFL)
            repeat(8) {
                crc = if ((crc and 1L) != 0L) (crc ushr 1) xor 0xEDB88320L else (crc ushr 1)
            }
        }
        return (crc xor 0xFFFF_FFFFL) and 0xFFFF_FFFFL
    }
}

data class ApplicationExitSummary(
    val reason: Int,
    val subreason: Int,
    val importance: Int,
    val pssKb: Long,
    val rssKb: Long,
    val activeWalFound: Boolean,
)

data class MetricKitSummary(
    val crashCount: Int,
    val hangCount: Int,
    val jetsamCount: Int,
    val cpuExceptionCount: Int,
    val diskWriteExceptionCount: Int,
)

data class DiagnosticExportBundle(
    val fileName: String,
    val zipBytes: ByteArray,
    val exportedRecordCount: Int,
    val persistedToDisk: Boolean,
)

class DiagnosticZipExporter(
    private val firewall: AllowlistPrivacyFirewall,
    private val zipCodec: DiagnosticZipCodec = PureKotlinStoredZipCodec,
    private val storageGuard: DiagnosticStorageGuard? = null,
) {
    fun buildFileName(exportedAtEpochMs: Long): String =
        "traverse-diagnostics-${IsoUtcFormatter.formatCompactFilenameUtc(exportedAtEpochMs)}.zip"

    // INVARIANT: ADR-003 §2.1 & ADR-006 §4.4 — Diagnostic .zip is strictly separate from Atlas Backup (0 SQLite/Track/Hex/PrivacyZone/Bike).
    fun export(
        records: List<JsonlV1Record>,
        exportedAtEpochMs: Long,
        build: String,
        environment: RuntimeEnvironment,
        droppedCount: Long,
        exitSummaries: List<ApplicationExitSummary> = emptyList(),
        metricKitSummaries: List<MetricKitSummary> = emptyList(),
        blackBoxStatus: BlackBoxStatus? = null,
        persistToDisk: Boolean = false,
    ): DiagnosticExportBundle {
        val fileName = buildFileName(exportedAtEpochMs)
        val sortedRecords = records.sortedWith(
            compareBy<JsonlV1Record> { it.sess }
                .thenBy { it.monoNs }
                .thenBy { it.seq },
        )

        val scrubbedLines = ArrayList<String>(sortedRecords.size)
        for (rec in sortedRecords) {
            val channel = LogChannel.fromWireName(rec.ch) ?: continue
            val reconstructed = LogRecord(
                channel = channel,
                eventName = rec.ev,
                level = rec.lvl,
                statusCode = (rec.kv["status_code"] as? KvValue.I64)?.value?.toInt() ?: 0,
                tidHash = rec.tid,
                monoNs = rec.monoNs,
                dictVersion = rec.dictV,
                kvs = rec.kv.entries.map { (k, v) -> LogKv(k, v, KvSensitivity.NONE) },
            )
            val sanitized = firewall.filterForDiagnosticZip(reconstructed) ?: continue
            val safeRecord = firewall.sanitizeJsonlRecord(
                rec.copy(
                    ch = sanitized.channel.wireName,
                    ev = sanitized.eventName,
                    kv = sanitized.kv,
                ),
            )
            scrubbedLines.add(JsonlV1Serializer.encode(safeRecord))
        }

        val manifestFields = LinkedHashMap<String, Any?>(16).apply {
            put("format_version", 1)
            put("kind", "traverse-diagnostics")
            put("build", firewall.scrubStringValue(build))
            put("environment", firewall.scrubStringValue(environment.buildSuffix))
            put("exported_at_utc", firewall.scrubStringValue(IsoUtcFormatter.formatIsoMillis(exportedAtEpochMs)))
            put("record_count", scrubbedLines.size)
            put("dropped_count", droppedCount)
            put("includes_user_databases", false)
            put("includes_healthkit_data", false)
            put("includes_atlas_backup", false)
            if (blackBoxStatus != null) {
                put("blackbox_active", blackBoxStatus.active)
                put("blackbox_fallback_to_ram", blackBoxStatus.fallbackToRam)
                put("blackbox_recovered_count", blackBoxStatus.recoveredCount)
                put("blackbox_corrupt_slots_skipped", blackBoxStatus.corruptSlotsSkipped)
            }
        }
        val manifestJson = JsonlV1Serializer.encodeFlatJsonObject(manifestFields)

        val entries = LinkedHashMap<String, ByteArray>()
        entries[ENTRY_MANIFEST] = manifestJson.encodeToByteArray()
        entries[ENTRY_LOGS] = (if (scrubbedLines.isEmpty()) "" else scrubbedLines.joinToString("\n") + "\n").encodeToByteArray()

        if (exitSummaries.isNotEmpty()) {
            val exitLines = exitSummaries.joinToString(prefix = "[", postfix = "]", separator = ",") { summary ->
                JsonlV1Serializer.encodeFlatJsonObject(
                    mapOf(
                        "reason" to summary.reason,
                        "subreason" to summary.subreason,
                        "importance" to summary.importance,
                        "pss_kb" to summary.pssKb,
                        "rss_kb" to summary.rssKb,
                        "active_wal_found" to summary.activeWalFound,
                    ),
                )
            }
            entries[ENTRY_EXIT_INFO] = exitLines.encodeToByteArray()
        }

        if (metricKitSummaries.isNotEmpty()) {
            val mkLines = metricKitSummaries.joinToString(prefix = "[", postfix = "]", separator = ",") { summary ->
                JsonlV1Serializer.encodeFlatJsonObject(
                    mapOf(
                        "crash_count" to summary.crashCount,
                        "hang_count" to summary.hangCount,
                        "jetsam_count" to summary.jetsamCount,
                        "cpu_exception_count" to summary.cpuExceptionCount,
                        "disk_write_exception_count" to summary.diskWriteExceptionCount,
                    ),
                )
            }
            entries[ENTRY_METRICKIT] = mkLines.encodeToByteArray()
        }

        for (entryName in entries.keys) {
            require(entryName in ALLOWED_DIAGNOSTIC_ENTRIES) {
                "Forbidden entry in Diagnostic .zip: $entryName"
            }
        }

        val zipBytes = zipCodec.encode(entries)
        val persisted = if (persistToDisk && storageGuard != null) {
            storageGuard.writeSafely(fileName, zipBytes)
        } else {
            false
        }

        return DiagnosticExportBundle(
            fileName = fileName,
            zipBytes = zipBytes,
            exportedRecordCount = scrubbedLines.size,
            persistedToDisk = persisted,
        )
    }

    companion object {
        const val ENTRY_MANIFEST: String = "manifest.json"
        const val ENTRY_LOGS: String = "logs.jsonl"
        const val ENTRY_EXIT_INFO: String = "exit_info.json"
        const val ENTRY_METRICKIT: String = "metrickit.json"

        val ALLOWED_DIAGNOSTIC_ENTRIES: Set<String> = setOf(
            ENTRY_MANIFEST,
            ENTRY_LOGS,
            ENTRY_EXIT_INFO,
            ENTRY_METRICKIT,
        )
    }
}
