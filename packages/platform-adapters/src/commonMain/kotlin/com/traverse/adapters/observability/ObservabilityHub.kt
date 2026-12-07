package com.traverse.adapters.observability

import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock

class ObservabilityHub(
    val buildVersion: String,
    private val environmentResolver: RuntimeEnvironmentResolver,
    private val clock: Clock,
    private val monotonicClock: MonotonicClock,
    private val uuidGenerator: UuidV7Generator = UuidV7Generator(clock),
    val redactor: TraVerseRedactor = TraVerseRedactor(),
    val firewall: AllowlistPrivacyFirewall = AllowlistPrivacyFirewall(redactor),
    private val flightRecorder: FlightRecorderPort = InMemoryFlightRecorder(
        capacity = environmentResolver.resolveProfile(false).ramRingCapacityRecords,
        lazyAllocate = environmentResolver.resolveProfile(false).lazyRamRing,
    ),
    private val rateLimiter: ProducerRateLimiter = ProducerRateLimiter(),
    private val diagnosticStorageGuard: DiagnosticStorageGuard? = null,
    private val zipCodec: DiagnosticZipCodec = PureKotlinStoredZipCodec,
    private val telemetryBackend: TelemetryBackendPort = NoOpTelemetryBackend,
    private val nativeBridge: NativeFlightRecorderPort? = null,
    private val drainDispatcher: DrainDispatcher = createDefaultDrainDispatcher(),
    private val maxRetainedJsonlRecords: Int = DEFAULT_RETAINED_RECORDS,
    private val diagnosticModeDeadlineStore: DiagnosticModeDeadlineStore? =
        diagnosticStorageGuard?.let { StorageBackedDiagnosticModeDeadlineStore(it) },
    private val blackBoxFilePath: String? = null,
    private val blackBoxSlotCount: Int = BlackBoxStatus.DEFAULT_SLOT_COUNT,
    private val allowSmallBlackBoxForTests: Boolean = false,
) {
    val sessionId: String = uuidGenerator.next().value

    val diagnosticMode: DiagnosticModeController = DiagnosticModeController(
        clock = clock,
        deadlineStore = diagnosticModeDeadlineStore,
        onExpired = {
            diagnosticStorageGuard?.pruneDiagnosticModeFiles()
            syncNativeChannelLevels()
        },
    )

    private val zipExporter = DiagnosticZipExporter(
        firewall = firewall,
        zipCodec = zipCodec,
        storageGuard = diagnosticStorageGuard,
    )

    private val stateLock = createPlatformLock()
    private val signalLock = createPlatformLock()
    private var drainScheduled: Boolean = false
    private var pendingRemoteFlush: Boolean = false
    private var pendingNativeDrain: Boolean = false
    private var lastNativeBatchFull: Boolean = false
    private var seqCounter: Long = 0L
    private var lastNativeDropped: Long = 0L
    private var rotatedFileIndex: Int = 0
    private val retainedRecords = ArrayDeque<JsonlV1Record>(minOf(maxRetainedJsonlRecords, 512))
    private val recoveredBlackBoxRecords = ArrayDeque<JsonlV1Record>()
    private var recoveredBlackBoxSeq: Long = 0L
    private var lastBlackBoxStatus: BlackBoxStatus = BlackBoxStatus()
    private val exitSummaries = ArrayDeque<ApplicationExitSummary>()
    private val metricKitSummaries = ArrayDeque<MetricKitSummary>()

    init {
        enforceDiagnosticRetention()
        rotatedFileIndex = resolveInitialRotationSlot(diagnosticStorageGuard)
        syncNativeChannelLevels()
        nativeBridge?.registerDrainListener { notifyNativeDrainAvailable() }
        if (nativeBridge != null) {
            diagnosticStorageGuard?.setBeforeBlackBoxUnlink { nativeBridge.evictBlackBoxForLowDisk() }
        }
        if (blackBoxFilePath != null && nativeBridge != null) {
            initializeBlackBox(
                filePath = blackBoxFilePath,
                slotCount = blackBoxSlotCount,
                allowSmallForTests = allowSmallBlackBoxForTests,
            )
        }
    }

    val currentProfile: ObservabilityProfile
        get() {
            val active = diagnosticMode.checkActiveStateOnly()
            if (diagnosticMode.isPurgePending()) {
                signalAsyncDrain()
            }
            return environmentResolver.resolveProfile(active)
        }

    val fullBuildTag: String
        get() = "$buildVersion-${currentProfile.environment.buildSuffix}"

    fun setRiderTelemetryOptOut(optOut: Boolean) {
        telemetryBackend.setRiderOptOut(optOut)
    }

    fun enableDiagnosticMode24h() {
        diagnosticMode.enable()
        syncNativeChannelLevels()
    }

    fun disableDiagnosticMode() {
        diagnosticMode.disable()
        enforceDiagnosticRetention()
        syncNativeChannelLevels()
    }

    fun isRideActive(): Boolean = telemetryBackend.isRideActive()

    fun onRideStarted() {
        telemetryBackend.setRideActive(true)
        signalAsyncDrain()
    }

    // INVARIANT: ADR-006 §4.3 — never block Ride finalization/save on network; dispatch post-ride flush onto consumer thread.
    fun onRideFinished() {
        telemetryBackend.setRideActive(false)
        scheduleAsyncRemoteFlush()
    }

    fun scheduleAsyncRemoteFlush() {
        signalLock.withLock {
            pendingRemoteFlush = true
        }
        signalAsyncDrain()
    }

    fun notifyNativeDrainAvailable() {
        signalLock.withLock {
            pendingNativeDrain = true
        }
        signalAsyncDrain()
    }

    fun flushPendingRemoteEnvelopes(): Int {
        if (!currentProfile.remoteSentryEnabled) return 0
        return telemetryBackend.flushDeferredNonFatals()
    }

    fun onAppBackgrounded() {
        drainNow()
    }

    fun onMemoryPressure() = stateLock.withLock {
        nativeBridge?.onMemoryPressure()
        flightRecorder.clearForMemoryPressure()
        while (retainedRecords.size > MEMORY_PRESSURE_RETAINED_CAP) {
            retainedRecords.removeFirst()
        }
        while (recoveredBlackBoxRecords.size > MEMORY_PRESSURE_RETAINED_CAP) {
            recoveredBlackBoxRecords.removeFirst()
        }
    }

    // INVARIANT: ADR-006 §4.4 — cold-launch open recovers prior WARN+ slots through Echelon 1+2 Privacy Firewall before overwriting.
    fun initializeBlackBox(
        filePath: String,
        slotCount: Int = BlackBoxStatus.DEFAULT_SLOT_COUNT,
        allowSmallForTests: Boolean = false,
    ): BlackBoxStatus {
        val bridge = nativeBridge ?: return BlackBoxStatus(active = false, fallbackToRam = true)
        diagnosticStorageGuard?.setBeforeBlackBoxUnlink { bridge.evictBlackBoxForLowDisk() }
        bridge.configureBlackBox(
            filePath = filePath,
            slotCount = slotCount,
            allowSmallForTests = allowSmallForTests,
        )
        ingestRecoveredBlackBoxRecords()
        return blackBoxStatus()
    }

    fun blackBoxStatus(): BlackBoxStatus =
        nativeBridge?.blackBoxStatus() ?: stateLock.withLock { lastBlackBoxStatus }

    fun recoveredBlackBoxJsonlRecords(): List<JsonlV1Record> =
        stateLock.withLock { recoveredBlackBoxRecords.toList() }

    fun ingestRecoveredBlackBoxRecords(): Int = stateLock.withLock {
        val bridge = nativeBridge ?: return@withLock 0
        val status = bridge.blackBoxStatus()
        lastBlackBoxStatus = status

        val rawRecovered = ArrayList<NativeFlightRecorderRecord>()
        while (rawRecovered.size < MAX_BLACKBOX_RECOVERY_RECORDS) {
            val batch = bridge.drainRecoveredBlackBoxBatch(NATIVE_DRAIN_BATCH_SIZE)
            if (batch.isEmpty()) break
            rawRecovered.addAll(batch)
        }
        if (rawRecovered.isEmpty()) return@withLock 0

        val profile = environmentResolver.resolveProfile(diagnosticMode.checkActiveStateOnly())
        val buildTag = "$buildVersion-${profile.environment.buildSuffix}"
        val recoverySessionTag = "blackbox-recovered-gen-${status.sessionGen}"
        val ordered = rawRecovered.sortedBy { it.monoNs }
        var ingested = 0
        for (nativeRec in ordered) {
            val channel = LogChannel.fromWireName(nativeRec.channelWireName) ?: continue
            val level = LogLevel.fromCode(nativeRec.levelCode)
            if (!level.isAtLeast(LogLevel.WARN)) continue
            val candidate = LogRecord(
                channel = channel,
                eventName = nativeRec.eventName,
                level = level,
                statusCode = nativeRec.statusCode,
                tidHash = nativeRec.tidHash,
                monoNs = nativeRec.monoNs,
                dictVersion = nativeRec.dictVersion,
                kvs = nativeRec.kvs,
            )
            // INVARIANT: ADR-006 §4.4 & §5.1 — every recovered blackbox record passes AllowlistPrivacyFirewall + TraVerseRedactor.
            val sanitized = firewall.filterForDiagnosticZip(candidate) ?: continue
            val jsonl = firewall.sanitizeJsonlRecord(
                JsonlV1Record(
                    seq = ++recoveredBlackBoxSeq,
                    droppedCount = 0L,
                    monoNs = sanitized.monoNs,
                    ts = IsoUtcFormatter.formatIsoMillis(clock.nowEpochMs()),
                    lvl = sanitized.level,
                    ch = sanitized.channel.wireName,
                    ev = sanitized.eventName,
                    tid = sanitized.tidHash,
                    sess = recoverySessionTag,
                    build = buildTag,
                    dictV = sanitized.dictVersion,
                    kv = sanitized.kv,
                ),
            )
            if (recoveredBlackBoxRecords.size >= MAX_RETAINED_BLACKBOX_RECORDS) {
                recoveredBlackBoxRecords.removeFirst()
            }
            recoveredBlackBoxRecords.addLast(jsonl)
            if (retainedRecords.size >= maxRetainedJsonlRecords) {
                retainedRecords.removeFirst()
            }
            retainedRecords.addLast(jsonl)
            ingested += 1
        }
        ingested
    }

    fun emit(record: LogRecord): Boolean = emitInternal(record, skipRemoteDispatch = false, triggerAsyncDrain = true)

    private fun emitInternal(
        record: LogRecord,
        skipRemoteDispatch: Boolean,
        triggerAsyncDrain: Boolean = true,
    ): Boolean {
        val profile = currentProfile
        val minLevel = profile.defaultLocalLevel
        if (!record.level.isAtLeast(minLevel) && !record.level.isAtLeast(LogLevel.WARN)) {
            return false
        }

        val monoNs = if (record.monoNs > 0L) record.monoNs else monotonicClock.nowNanos().coerceAtLeast(0L)
        val decision = rateLimiter.evaluate(record.channel, record.eventName, record.level, monoNs)
        val suppressedCount = when (decision) {
            RateLimitDecision.Suppress -> return false
            is RateLimitDecision.Allow -> decision.suppressedSinceLastWindow
        }

        val enrichedKvs = if (suppressedCount > 0L && !record.channel.isHealthKit) {
            record.kvs + LogKv("suppressed_count", KvValue.I64(suppressedCount), KvSensitivity.NONE)
        } else {
            record.kvs
        }
        val stamped = record.copy(monoNs = monoNs, kvs = enrichedKvs)
        val enqueued = flightRecorder.enqueue(stamped, skipRemoteDispatch = skipRemoteDispatch)

        // INVARIANT: ADR-006 §4.1–§4.3 — zero sync disk/network I/O on producer threads (even on FATAL); coalesce consumer signal.
        if (triggerAsyncDrain &&
            (flightRecorder.fillRatio() >= InMemoryFlightRecorder.HIGH_WATERMARK_RATIO ||
                stamped.level.isAtLeast(LogLevel.WARN))
        ) {
            signalAsyncDrain()
        }
        return enqueued
    }

    private fun signalAsyncDrain() {
        val shouldDispatch = signalLock.withLock {
            if (drainScheduled) {
                false
            } else {
                drainScheduled = true
                true
            }
        }
        if (!shouldDispatch) return
        try {
            drainDispatcher.dispatch {
                try {
                    while (true) {
                        drainNow()
                        val shouldFlushRemote = signalLock.withLock {
                            val pending = pendingRemoteFlush
                            pendingRemoteFlush = false
                            pending
                        }
                        if (shouldFlushRemote) {
                            flushPendingRemoteEnvelopes()
                        }
                        val morePending = signalLock.withLock {
                            if (flightRecorder.currentOccupancy() > 0 ||
                                diagnosticMode.isPurgePending() ||
                                pendingRemoteFlush ||
                                pendingNativeDrain ||
                                lastNativeBatchFull
                            ) {
                                true
                            } else {
                                drainScheduled = false
                                false
                            }
                        }
                        if (!morePending) break
                    }
                } catch (_: Throwable) {
                    signalLock.withLock { drainScheduled = false }
                }
            }
        } catch (_: Throwable) {
            signalLock.withLock { drainScheduled = false }
        }
    }

    fun ingestNativeBridgeBatch(maxRecords: Int = 256): Int {
        val bridge = nativeBridge ?: return 0
        val batch = bridge.drainBatch(maxRecords)
        stateLock.withLock { lastNativeDropped = bridge.totalDroppedCount() }
        var accepted = 0
        for (nativeRec in batch) {
            val channel = LogChannel.fromWireName(nativeRec.channelWireName) ?: continue
            val record = LogRecord(
                channel = channel,
                eventName = nativeRec.eventName,
                level = LogLevel.fromCode(nativeRec.levelCode),
                statusCode = nativeRec.statusCode,
                tidHash = nativeRec.tidHash,
                monoNs = nativeRec.monoNs,
                dictVersion = nativeRec.dictVersion,
                kvs = nativeRec.kvs,
            )
            if (emitInternal(record, skipRemoteDispatch = false, triggerAsyncDrain = false)) accepted += 1
        }
        if (accepted > 0) {
            signalAsyncDrain()
        }
        return accepted
    }

    fun recordApplicationExitInfo(summary: ApplicationExitSummary) {
        stateLock.withLock {
            if (exitSummaries.size >= MAX_SUMMARY_ENTRIES) exitSummaries.removeFirst()
            exitSummaries.addLast(summary)
        }
        emit(
            LogRecord(
                channel = LogChannel.APP_ANDROID_EXITINFO,
                eventName = "PREV_PROCESS_EXIT",
                level = LogLevel.WARN,
                statusCode = summary.reason,
                kvs = listOf(
                    LogKv("exit_reason", KvValue.I64(summary.reason.toLong())),
                    LogKv("exit_subreason", KvValue.I64(summary.subreason.toLong())),
                    LogKv("importance", KvValue.I64(summary.importance.toLong())),
                    LogKv("pss_kb", KvValue.I64(summary.pssKb)),
                    LogKv("rss_kb", KvValue.I64(summary.rssKb)),
                    LogKv("active_wal_found", KvValue.Bool(summary.activeWalFound)),
                ),
            ),
        )
    }

    fun recordMetricKitSummary(summary: MetricKitSummary) {
        stateLock.withLock {
            if (metricKitSummaries.size >= MAX_SUMMARY_ENTRIES) metricKitSummaries.removeFirst()
            metricKitSummaries.addLast(summary)
        }
        emit(
            LogRecord(
                channel = LogChannel.APP_IOS_METRICKIT,
                eventName = "METRICKIT_DIAGNOSTIC",
                level = LogLevel.WARN,
                kvs = listOf(
                    LogKv("crash_count", KvValue.I64(summary.crashCount.toLong())),
                    LogKv("hang_count", KvValue.I64(summary.hangCount.toLong())),
                    LogKv("jetsam_count", KvValue.I64(summary.jetsamCount.toLong())),
                    LogKv("cpu_exception_count", KvValue.I64(summary.cpuExceptionCount.toLong())),
                    LogKv("disk_write_exception_count", KvValue.I64(summary.diskWriteExceptionCount.toLong())),
                ),
            ),
        )
    }

    fun captureUnhandledException(throwable: Throwable, channel: LogChannel, isFatal: Boolean = true): Boolean {
        val monoNs = monotonicClock.nowNanos().coerceAtLeast(0L)
        val eventName = if (channel.isHealthKit) "HK_DB_OPEN_ERR" else "KMP_UNHANDLED_EXCEPTION"
        val kvs = if (channel.isHealthKit) {
            listOf(LogKv("status_code", KvValue.I64(1L)))
        } else {
            listOf(LogKv("fatal", KvValue.Bool(isFatal)))
        }
        // INVARIANT: ADR-006 §7.1 — keep local JSONL entry, but dispatch remotely strictly once (1 fatal envelope / crash).
        emitInternal(
            record = LogRecord(
                channel = channel,
                eventName = eventName,
                level = if (isFatal) LogLevel.FATAL else LogLevel.ERROR,
                statusCode = 1,
                monoNs = monoNs,
                kvs = kvs,
            ),
            skipRemoteDispatch = true,
        )
        return if (currentProfile.remoteSentryEnabled) {
            telemetryBackend.captureUnhandledException(throwable, channel, monoNs, isFatal)
        } else {
            false
        }
    }

    fun drainNow(): Int = stateLock.withLock {
        diagnosticMode.flushPendingExpirationCleanup()
        if (nativeBridge != null) {
            signalLock.withLock { pendingNativeDrain = false }
            val batch = nativeBridge.drainBatch(NATIVE_DRAIN_BATCH_SIZE)
            signalLock.withLock { lastNativeBatchFull = batch.size >= NATIVE_DRAIN_BATCH_SIZE }
            lastNativeDropped = nativeBridge.totalDroppedCount()
            for (nativeRec in batch) {
                val channel = LogChannel.fromWireName(nativeRec.channelWireName) ?: continue
                emitInternal(
                    record = LogRecord(
                        channel = channel,
                        eventName = nativeRec.eventName,
                        level = LogLevel.fromCode(nativeRec.levelCode),
                        statusCode = nativeRec.statusCode,
                        tidHash = nativeRec.tidHash,
                        monoNs = nativeRec.monoNs,
                        dictVersion = nativeRec.dictVersion,
                        kvs = nativeRec.kvs,
                    ),
                    skipRemoteDispatch = false,
                    triggerAsyncDrain = false,
                )
            }
        }
        val drained = flightRecorder.drain()
        if (drained.isEmpty()) return@withLock 0

        val modeGenBeforeDrain = diagnosticMode.currentGeneration()
        val profile = environmentResolver.resolveProfile(diagnosticMode.checkActiveStateOnly())
        val buildTag = "$buildVersion-${profile.environment.buildSuffix}"
        val currentRingDropped = flightRecorder.droppedCount
        val diskLines = ArrayList<String>()

        for (item in drained) {
            val rec = item.record
            val cumulativeDrops = maxOf(item.droppedCountSnapshot, currentRingDropped) + lastNativeDropped
            val sanitizedForZip = firewall.filterForDiagnosticZip(rec)
            if (sanitizedForZip != null) {
                val seq = ++seqCounter
                val jsonlRecord = firewall.sanitizeJsonlRecord(
                    JsonlV1Record(
                        seq = seq,
                        droppedCount = cumulativeDrops,
                        monoNs = sanitizedForZip.monoNs,
                        ts = IsoUtcFormatter.formatIsoMillis(clock.nowEpochMs()),
                        lvl = sanitizedForZip.level,
                        ch = sanitizedForZip.channel.wireName,
                        ev = sanitizedForZip.eventName,
                        tid = sanitizedForZip.tidHash,
                        sess = sessionId,
                        build = buildTag,
                        dictV = sanitizedForZip.dictVersion,
                        kv = sanitizedForZip.kv,
                    ),
                )
                if (retainedRecords.size >= maxRetainedJsonlRecords) {
                    retainedRecords.removeFirst()
                }
                retainedRecords.addLast(jsonlRecord)
                if (profile.localDiskJsonlEnabled) {
                    diskLines.add(JsonlV1Serializer.encode(jsonlRecord))
                }
            }

            if (profile.remoteSentryEnabled && !item.skipRemoteDispatch) {
                telemetryBackend.recordBreadcrumb(rec)
                if (rec.level.isAtLeast(LogLevel.WARN)) {
                    telemetryBackend.captureEvent(rec)
                }
            }
        }

        if (diskLines.isNotEmpty() && diagnosticStorageGuard != null) {
            // INVARIANT: ADR-006 §4.4 & §6.3 — re-verify mode generation and live profile atomically under cleanupLock right before disk write without holding cleanupLock during remote network I/O.
            diagnosticMode.withCleanupLock {
                val liveProfile = environmentResolver.resolveProfile(diagnosticMode.checkActiveStateOnly())
                val sameDiagnosticGeneration = diagnosticMode.currentGeneration() == modeGenBeforeDrain
                if (liveProfile.localDiskJsonlEnabled &&
                    (sameDiagnosticGeneration || liveProfile.environment == RuntimeEnvironment.DEBUG)
                ) {
                    val payload = (diskLines.joinToString("\n") + "\n").encodeToByteArray()
                    writeWithSizeRotationLocked(diagnosticStorageGuard, payload, liveProfile.localDiskMaxBytes)
                }
            }
        }
        drained.size
    }

    private fun writeWithSizeRotationLocked(
        guard: DiagnosticStorageGuard,
        payload: ByteArray,
        effectiveDiskCapBytes: Long,
    ) {
        val slotCap = maxOf(1L, minOf(guard.maxDiagnosticBytes, effectiveDiskCapBytes) / MAX_ROTATED_FILES)
        var slotName = rotatedChunkName(rotatedFileIndex)
        val existing = guard.readFile(slotName) ?: ByteArray(0)
        // INVARIANT: ADR-006 §4.4 — append to active JSONL slot until slot size limit (e.g., 5 × 4 MiB), then rotate.
        val combined = if (existing.isNotEmpty() && existing.size.toLong() + payload.size.toLong() <= slotCap) {
            existing + payload
        } else {
            if (existing.isNotEmpty()) {
                rotatedFileIndex = (rotatedFileIndex + 1) % MAX_ROTATED_FILES
                slotName = rotatedChunkName(rotatedFileIndex)
            }
            payload
        }
        guard.writeSafely(slotName, combined, effectiveDiskCapBytes)
    }

    fun retainedJsonlRecords(): List<JsonlV1Record> = stateLock.withLock { retainedRecords.toList() }

    fun exportDiagnosticZip(persistToDisk: Boolean = false): DiagnosticExportBundle = stateLock.withLock {
        val profile = enforceDiagnosticRetention()
        drainNow()
        val mergedByKey = LinkedHashMap<Pair<String, Long>, JsonlV1Record>()
        if (diagnosticStorageGuard != null && profile.localDiskJsonlEnabled) {
            val jsonlFiles = diagnosticStorageGuard.listDiagnosticFiles()
                .filter { it.name.endsWith(".jsonl") }
                .sortedWith(compareBy<DiagnosticFileEntry> { it.modifiedAtEpochMs }.thenBy { it.name })
            for (entry in jsonlFiles) {
                val raw = diagnosticStorageGuard.readFile(entry.name) ?: continue
                for (line in raw.decodeToString().lineSequence()) {
                    val decoded = JsonlV1Serializer.decode(line) ?: continue
                    mergedByKey[decoded.sess to decoded.seq] = decoded
                }
            }
        }
        for (rec in recoveredBlackBoxRecords) {
            mergedByKey[rec.sess to rec.seq] = rec
        }
        for (rec in retainedRecords) {
            mergedByKey[rec.sess to rec.seq] = rec
        }
        zipExporter.export(
            records = mergedByKey.values.toList(),
            exportedAtEpochMs = clock.nowEpochMs(),
            build = fullBuildTag,
            environment = profile.environment,
            droppedCount = flightRecorder.droppedCount + lastNativeDropped,
            exitSummaries = exitSummaries.toList(),
            metricKitSummaries = metricKitSummaries.toList(),
            blackBoxStatus = nativeBridge?.blackBoxStatus(),
            persistToDisk = persistToDisk,
        )
    }

    private fun enforceDiagnosticRetention(): ObservabilityProfile = diagnosticMode.withCleanupLock {
        diagnosticMode.flushPendingExpirationCleanup()
        val profile = environmentResolver.resolveProfile(diagnosticMode.checkActiveStateOnly())
        if (!profile.localDiskJsonlEnabled && diagnosticStorageGuard != null) {
            diagnosticStorageGuard.pruneDiagnosticJsonl()
        }
        profile
    }

    private fun rotatedChunkName(index: Int): String =
        "traverse-log-${index.toString().padStart(4, '0')}.jsonl"

    private fun resolveInitialRotationSlot(guard: DiagnosticStorageGuard?): Int {
        if (guard == null) return 0
        val latest = guard.listDiagnosticFiles()
            .filter { it.name.startsWith("traverse-log-") && it.name.endsWith(".jsonl") }
            .maxByOrNull { it.modifiedAtEpochMs }
            ?: return 0
        val idxStr = latest.name.removePrefix("traverse-log-").removeSuffix(".jsonl")
        return idxStr.toIntOrNull()?.coerceIn(0, MAX_ROTATED_FILES - 1) ?: 0
    }

    private fun syncNativeChannelLevels() {
        val bridge = nativeBridge ?: return
        val profile = currentProfile
        bridge.setRuntimeProfile(profile.environment, profile.diagnosticModeActive)
        bridge.setChannelMinLevel(LogChannel.SDK_ROUTE_MIDGARD.wireName, profile.thirdPartyNativeClamp)
        bridge.setChannelMinLevel(LogChannel.SDK_FOG_MAPLIBRE.wireName, profile.thirdPartyNativeClamp)
    }

    companion object {
        private const val NATIVE_DRAIN_BATCH_SIZE: Int = 256
        private const val DEFAULT_RETAINED_RECORDS: Int = 4_096
        private const val MAX_RETAINED_BLACKBOX_RECORDS: Int = 1_024
        private const val MAX_BLACKBOX_RECOVERY_RECORDS: Int = 8_192
        private const val MEMORY_PRESSURE_RETAINED_CAP: Int = 256
        private const val MAX_ROTATED_FILES: Int = 5
        private const val MAX_SUMMARY_ENTRIES: Int = 64
    }
}
