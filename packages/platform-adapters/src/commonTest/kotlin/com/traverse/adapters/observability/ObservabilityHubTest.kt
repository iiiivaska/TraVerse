package com.traverse.adapters.observability

import com.traverse.adapters.healthkit.HealthKitWorkoutRecord
import com.traverse.adapters.location.RawLocationFix
import com.traverse.adapters.nativebridge.NativeClipCircle
import com.traverse.adapters.nativebridge.NativeFogViewport
import com.traverse.adapters.nativebridge.NativeGpsFix
import com.traverse.adapters.nativebridge.NativeRouteResponse
import com.traverse.adapters.nativebridge.TvRouteStatus
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.model.HexId
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ObservabilityHubTest {

    @Test
    fun runtimeEnvironmentResolverFailsSafelyToProduction() {
        assertEquals(
            RuntimeEnvironment.DEBUG,
            RuntimeEnvironmentResolver(isDebugBuild = true) { RuntimeEnvironment.PRODUCTION }.resolve(),
        )
        assertEquals(
            RuntimeEnvironment.TESTFLIGHT_BETA,
            RuntimeEnvironmentResolver(isDebugBuild = false) { RuntimeEnvironment.TESTFLIGHT_BETA }.resolve(),
        )
        assertEquals(
            RuntimeEnvironment.PRODUCTION,
            RuntimeEnvironmentResolver(isDebugBuild = false) { null }.resolve(),
        )
        assertEquals(
            RuntimeEnvironment.PRODUCTION,
            RuntimeEnvironmentResolver(isDebugBuild = false) { error("StoreKit offline") }.resolve(),
        )

        val prodProfile = RuntimeEnvironmentResolver(isDebugBuild = false) { RuntimeEnvironment.PRODUCTION }
            .resolveProfile(diagnosticModeActive = false)
        assertEquals(LogLevel.WARN, prodProfile.defaultLocalLevel)
        assertEquals(LogLevel.ERROR, prodProfile.thirdPartyNativeClamp)
        assertFalse(prodProfile.localDiskJsonlEnabled)
        assertTrue(prodProfile.lazyRamRing)
        assertTrue(prodProfile.remoteSentryEnabled)

        val prodDiagProfile = RuntimeEnvironmentResolver(isDebugBuild = false) { RuntimeEnvironment.PRODUCTION }
            .resolveProfile(diagnosticModeActive = true)
        assertEquals(LogLevel.DEBUG, prodDiagProfile.defaultLocalLevel)
        assertEquals(LogLevel.WARN, prodDiagProfile.thirdPartyNativeClamp)
        assertTrue(prodDiagProfile.localDiskJsonlEnabled)
        assertEquals(RuntimeEnvironmentResolver.DIAGNOSTIC_MODE_DISK_BYTES, prodDiagProfile.localDiskMaxBytes)
    }

    @Test
    fun diagnosticModeAutoExpiresAfter24HoursAndPrunesDiskCache() {
        var nowMs = 1_770_000_000_000L
        val fs = InMemoryDiagnosticFileSystem(
            simulatedFreeSpaceBytes = 500L * 1024L * 1024L,
            nowEpochMsProvider = { nowMs },
        )
        val guard = DiagnosticStorageGuard(fs)
        val hub = ObservabilityHub(
            buildVersion = "0.1.0+42",
            environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = false) { RuntimeEnvironment.PRODUCTION },
            clock = Clock { nowMs },
            monotonicClock = MonotonicClock { nowMs * 1_000_000L },
            uuidGenerator = UuidV7Generator(Clock { nowMs }, Random(11)),
            diagnosticStorageGuard = guard,
            drainDispatcher = DrainDispatcher {},
        )

        assertFalse(hub.diagnosticMode.isActive())
        hub.enableDiagnosticMode24h()
        assertTrue(hub.diagnosticMode.isActive())
        hub.emit(
            LogRecord(
                channel = LogChannel.SDK_REC_WAL,
                eventName = "WAL_FSYNC_SLOW",
                level = LogLevel.WARN,
                kvs = listOf(LogKv("fsync_us", KvValue.I64(18_420L))),
            ),
        )
        hub.drainNow()
        assertTrue(fs.listDiagnosticFiles().isNotEmpty())

        nowMs += DiagnosticModeController.DEFAULT_TTL_MS + 1L
        assertFalse(hub.diagnosticMode.isActive())
        assertTrue(fs.listDiagnosticFiles().isEmpty())
    }

    @Test
    fun flightRecorderDropsAndCountsWithoutBlockingAndClearsOnMemoryPressure() {
        val ring = InMemoryFlightRecorder(capacity = 4, lazyAllocate = true)
        assertFalse(ring.isAllocated)

        repeat(6) { idx ->
            val rec = LogRecord(LogChannel.SDK_REC_WAL, "WAL_FSYNC_SLOW", LogLevel.INFO, monoNs = idx.toLong() + 1L)
            val ok = ring.enqueue(rec)
            if (idx < 4) assertTrue(ok) else assertFalse(ok)
        }
        assertTrue(ring.isAllocated)
        assertEquals(4, ring.currentOccupancy())
        assertEquals(2L, ring.droppedCount)

        val drained = ring.drain(2)
        assertEquals(2, drained.size)
        assertEquals(2, ring.currentOccupancy())

        ring.clearForMemoryPressure()
        assertFalse(ring.isAllocated)
        assertEquals(0, ring.currentOccupancy())
    }

    @Test
    fun producerRateLimiterSuppressesTunnelStormsAndExemptsFatal() {
        val limiter = ProducerRateLimiter(maxEventsPerWindow = 5, windowNs = 10_000_000_000L)
        repeat(5) { i ->
            val d = limiter.evaluate(LogChannel.CORE_ADAPTER_GPS, "GPS_FIX_REJECTED", LogLevel.WARN, i * 1_000_000_000L)
            assertEquals(RateLimitDecision.Allow(0L), d)
        }
        repeat(3) { i ->
            val d = limiter.evaluate(LogChannel.CORE_ADAPTER_GPS, "GPS_FIX_REJECTED", LogLevel.WARN, (5 + i) * 1_000_000_000L)
            assertEquals(RateLimitDecision.Suppress, d)
        }
        // FATAL is never suppressed
        assertEquals(
            RateLimitDecision.Allow(0L),
            limiter.evaluate(LogChannel.CORE_ADAPTER_GPS, "GPS_FIX_REJECTED", LogLevel.FATAL, 6_000_000_000L),
        )
        // Next window reports suppressed_count=3
        assertEquals(
            RateLimitDecision.Allow(3L),
            limiter.evaluate(LogChannel.CORE_ADAPTER_GPS, "GPS_FIX_REJECTED", LogLevel.WARN, 11_000_000_000L),
        )
    }

    @Test
    fun storageGuardRespects20MiBCapAnd150MiBWalSafetyReserve() {
        var nowMs = 1_000L
        val fs = InMemoryDiagnosticFileSystem(
            simulatedFreeSpaceBytes = 200L * 1024L * 1024L,
            nowEpochMsProvider = { nowMs++ },
        )
        val guard = DiagnosticStorageGuard(
            fileSystem = fs,
            maxDiagnosticBytes = 2_000L,
            walSafetyReserveBytes = DiagnosticStorageGuard.WAL_SAFETY_RESERVE_BYTES,
        )

        assertTrue(guard.writeSafely("a.jsonl", ByteArray(900)))
        assertTrue(guard.writeSafely("b.jsonl", ByteArray(900)))
        // Third file triggers oldest-first pruning of a.jsonl to stay <= 2000 B
        assertTrue(guard.writeSafely("c.jsonl", ByteArray(900)))
        assertEquals(setOf("b.jsonl", "c.jsonl"), fs.listDiagnosticFiles().map { it.name }.toSet())

        // Drop free space below 150 MiB WAL reserve -> silent prune & skip (never throws)
        fs.simulatedFreeSpaceBytes = 140L * 1024L * 1024L
        assertFalse(guard.writeSafely("d.jsonl", ByteArray(100)))
        assertTrue(fs.listDiagnosticFiles().isEmpty())
    }

    @Test
    fun sentryEuOptionsRejectsNonEuDsnAndForbiddenPiiSettings() {
        val validDsn = "https://publickey123@o12345.ingest.de.sentry.io/67890"
        val valid = SentryEuOptions(
            dsn = validDsn,
            environment = RuntimeEnvironment.PRODUCTION,
            releaseBuild = "0.1.0+42-release",
        )
        assertFalse(valid.toString().contains("publickey123"))

        assertFailsWith<IllegalArgumentException> {
            SentryEuOptions(dsn = "https://key@o123.ingest.us.sentry.io/1", environment = RuntimeEnvironment.PRODUCTION, releaseBuild = "0.1.0")
        }
        assertFailsWith<IllegalArgumentException> {
            SentryEuOptions(dsn = validDsn, environment = RuntimeEnvironment.PRODUCTION, releaseBuild = "0.1.0", sendDefaultPii = true)
        }
        assertFailsWith<IllegalArgumentException> {
            SentryEuOptions(dsn = validDsn, environment = RuntimeEnvironment.PRODUCTION, releaseBuild = "0.1.0", crashpadMinidumpEnabled = true)
        }
        assertFailsWith<IllegalArgumentException> {
            SentryEuOptions(dsn = validDsn, environment = RuntimeEnvironment.PRODUCTION, releaseBuild = "0.1.0", attachScreenshot = true)
        }
        assertFailsWith<IllegalArgumentException> {
            SentryEuOptions(dsn = validDsn, environment = RuntimeEnvironment.PRODUCTION, releaseBuild = "0.1.0", tracesSampleRate = 0.1)
        }
        assertFailsWith<IllegalArgumentException> {
            SentryEuOptions(dsn = validDsn, environment = RuntimeEnvironment.PRODUCTION, releaseBuild = "0.1.0", maxNonFatalPerLaunch = 11)
        }
    }

    @Test
    fun sentryAdapterDefersNonFatalsDuringRideCapsAt10AndRespectsOptOut() {
        val transport = RecordingFakeTransport()
        val adapter = SentryEuAllowlistAdapter(
            options = SentryEuOptions(
                dsn = "https://publickey@o1.ingest.de.sentry.io/1",
                environment = RuntimeEnvironment.PRODUCTION,
                releaseBuild = "0.1.0+1-release",
            ),
            firewall = AllowlistPrivacyFirewall(),
            transport = transport,
        )

        adapter.setRideActive(true)
        repeat(15) { i ->
            adapter.captureEvent(
                LogRecord(
                    channel = LogChannel.SDK_REC_WAL,
                    eventName = "WAL_FSYNC_SLOW",
                    level = LogLevel.WARN,
                    monoNs = 1000L + i,
                    kvs = listOf(LogKv("fsync_us", KvValue.I64(12_000L + i))),
                ),
            )
        }
        // Zero non-fatal network sends while Ride is active
        assertEquals(0, transport.sentEvents.size)

        // Fatal crash still persists to disk during active Ride
        assertTrue(
            adapter.captureEvent(
                LogRecord(
                    channel = LogChannel.SDK_REC_WAL,
                    eventName = "WAL_APPEND_ERR",
                    level = LogLevel.FATAL,
                    statusCode = 3,
                    monoNs = 5_000L,
                ),
            ),
        )
        assertEquals(1, transport.persistedFatals.size)
        assertEquals(0, transport.sentEvents.size)

        // Finish Ride -> pure state flip (0 sync network), explicit consumer flush capped at <= 10/launch
        adapter.setRideActive(false)
        assertEquals(0, transport.sentEvents.size)
        assertEquals(10, adapter.flushDeferredNonFatals())
        assertEquals(10, transport.sentEvents.size)

        // Rider opt-out halts all further remote sends
        adapter.setRiderOptOut(true)
        assertFalse(adapter.setScopeTag("env", "release"))
        assertFalse(
            adapter.captureEvent(
                LogRecord(LogChannel.SDK_REC_WAL, "WAL_APPEND_ERR", LogLevel.FATAL, statusCode = 3, monoNs = 9_000L),
            ),
        )
        assertEquals(1, transport.persistedFatals.size)
    }

    @Test
    fun jsonlV1SerializerEmitsAllCanonicalFieldsAndNativeBridgeIngests() {
        var nowMs = 1_770_000_000_123L
        val fakeBridge = object : NativeFlightRecorderPort {
            val clamped = LinkedHashMap<String, LogLevel>()
            private var drained = false
            override fun drainBatch(maxRecords: Int): List<NativeFlightRecorderRecord> {
                if (drained) return emptyList()
                drained = true
                return listOf(
                    NativeFlightRecorderRecord(
                        channelWireName = "sdk.rec.wal",
                        eventName = "WAL_FSYNC_SLOW",
                        levelCode = LogLevel.WARN.code,
                        statusCode = 0,
                        tidHash = 4019L,
                        monoNs = 8_429_104_421_000L,
                        dictVersion = 1,
                        droppedCount = 2L,
                        kvs = listOf(
                            LogKv("fsync_us", KvValue.I64(18_420L), KvSensitivity.NONE),
                            LogKv("lat_deg", KvValue.F64(52.516275), KvSensitivity.GEO),
                        ),
                    ),
                )
            }

            override fun totalDroppedCount(): Long = 2L

            override fun setChannelMinLevel(channelWireName: String, level: LogLevel) {
                clamped[channelWireName] = level
            }
        }

        val hub = ObservabilityHub(
            buildVersion = "0.1.0+42",
            environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = false) { RuntimeEnvironment.TESTFLIGHT_BETA },
            clock = Clock { nowMs },
            monotonicClock = MonotonicClock { 1_000_000L },
            uuidGenerator = UuidV7Generator(Clock { nowMs }, Random(5)),
            nativeBridge = fakeBridge,
        )

        assertEquals(1, hub.ingestNativeBridgeBatch())
        hub.drainNow()
        val rec = hub.retainedJsonlRecords().single()
        val line = JsonlV1Serializer.encode(rec)
        for (field in listOf("\"v\":1", "\"seq\":1", "\"dropped_count\":2", "\"mono_ns\":8429104421000", "\"ts\":\"", "\"lvl\":\"WARN\"", "\"ch\":\"sdk.rec.wal\"", "\"ev\":\"WAL_FSYNC_SLOW\"", "\"tid\":4019", "\"sess\":\"", "\"build\":\"0.1.0+42-testflight\"", "\"dict_v\":1", "\"kv\":{")) {
            assertTrue(line.contains(field), "Missing field $field in: $line")
        }
        assertFalse(line.contains("52.516"), "GEO KV leaked into JSONL: $line")

        hub.enableDiagnosticMode24h()
        assertEquals(LogLevel.WARN, fakeBridge.clamped["sdk.route.midgard"])
        assertEquals(LogLevel.WARN, fakeBridge.clamped["sdk.fog.maplibre"])
    }

    @Test
    fun platformAdapterModelsRedactSensitiveToString() {
        val hk = HealthKitWorkoutRecord(
            externalWorkoutId = "hk-secret-999",
            sourceBundleId = "com.apple.workout",
            startedAtMs = 1_000L,
            endedAtMs = 5_000L,
            distanceMeters = 12_345.0,
            startH3Res8 = HexId.fromHexString("881f1d48a3fffff"),
            unlockedHexIds = setOf(HexId.fromHexString("8a1f1d48a4b7fff")),
        )
        val rawFix = RawLocationFix(52.516275, 13.377704, 1_000L)
        val nativeFix = NativeGpsFix(1_000L, 52.516275, 13.377704)
        val clip = NativeClipCircle(52.516275, 13.377704, 500.0)
        val route = NativeRouteResponse(TvRouteStatus.OK, polyline6 = "k~faI_~dq@aBcDeFgH~iJ")
        val vp = NativeFogViewport(52.4, 52.6, 13.2, 13.5, 14.0, 60f, 0.2f, 1L)

        val combined = listOf(hk, rawFix, nativeFix, clip, route, vp).joinToString(" | ")
        for (secret in listOf("hk-secret-999", "52.516", "13.377", "k~faI_~dq@", "52.4", "13.2")) {
            assertFalse(combined.contains(secret), "Platform model toString() leaked '$secret': $combined")
        }
    }

    @Test
    fun emitNeverRunsSyncDrainOnProducerThreadAndCoalescesConsumerSignals() {
        val nowMs = 1_770_000_000_000L
        val fs = InMemoryDiagnosticFileSystem(nowEpochMsProvider = { nowMs })
        val transport = RecordingFakeTransport()
        val pendingTasks = ArrayDeque<() -> Unit>()
        val manualDispatcher = DrainDispatcher { task -> pendingTasks.addLast(task) }

        val hub = ObservabilityHub(
            buildVersion = "0.1.0+42",
            environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = true),
            clock = Clock { nowMs },
            monotonicClock = MonotonicClock { 5_000_000L },
            uuidGenerator = UuidV7Generator(Clock { nowMs }, Random(71)),
            diagnosticStorageGuard = DiagnosticStorageGuard(fs),
            telemetryBackend = SentryEuAllowlistAdapter(
                options = SentryEuOptions(
                    dsn = "https://key@o1.ingest.de.sentry.io/1",
                    environment = RuntimeEnvironment.PRODUCTION,
                    releaseBuild = "0.1.0+42-release",
                ),
                firewall = AllowlistPrivacyFirewall(),
                transport = transport,
            ),
            drainDispatcher = manualDispatcher,
        )

        // Emit burst of WARN and FATAL on producer thread
        repeat(4) { i ->
            hub.emit(
                LogRecord(
                    channel = LogChannel.SDK_REC_WAL,
                    eventName = "WAL_FSYNC_SLOW",
                    level = LogLevel.WARN,
                    monoNs = 1_000L + i,
                    kvs = listOf(LogKv("fsync_us", KvValue.I64(15_000L + i))),
                ),
            )
        }
        hub.emit(
            LogRecord(
                channel = LogChannel.SDK_REC_WAL,
                eventName = "WAL_APPEND_ERR",
                level = LogLevel.FATAL,
                statusCode = 3,
                monoNs = 9_000L,
            ),
        )

        // Zero sync disk writes on producer thread; burst coalesced into 1 consumer signal
        assertTrue(fs.listDiagnosticFiles().isEmpty(), "Producer emit() must never write disk synchronously")
        assertEquals(1, pendingTasks.size, "Burst of WARN/FATAL must coalesce into 1 consumer dispatch")

        // Consumer thread runs coalesced task -> all 5 records drained & persisted
        pendingTasks.removeFirst().invoke()
        assertEquals(5, hub.retainedJsonlRecords().size)
        assertTrue(fs.listDiagnosticFiles().isNotEmpty())
    }

    @Test
    fun captureUnhandledExceptionDispatchesRemotelyExactlyOnceForFatalAndNonFatal() {
        val nowMs = 1_770_000_000_000L
        val transport = RecordingFakeTransport()
        val sentryAdapter = SentryEuAllowlistAdapter(
            options = SentryEuOptions(
                dsn = "https://key@o1.ingest.de.sentry.io/1",
                environment = RuntimeEnvironment.PRODUCTION,
                releaseBuild = "0.1.0+42-release",
            ),
            firewall = AllowlistPrivacyFirewall(),
            transport = transport,
        )
        val pendingTasks = ArrayDeque<() -> Unit>()
        val hub = ObservabilityHub(
            buildVersion = "0.1.0+42",
            environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = false) { RuntimeEnvironment.PRODUCTION },
            clock = Clock { nowMs },
            monotonicClock = MonotonicClock { 5_000_000L },
            uuidGenerator = UuidV7Generator(Clock { nowMs }, Random(72)),
            telemetryBackend = sentryAdapter,
            drainDispatcher = DrainDispatcher { task -> pendingTasks.addLast(task) },
        )

        assertTrue(
            hub.captureUnhandledException(
                throwable = IllegalStateException("fatal boom"),
                channel = LogChannel.APP_IOS_LIFECYCLE,
                isFatal = true,
            ),
        )
        assertTrue(
            hub.captureUnhandledException(
                throwable = IllegalArgumentException("non-fatal boom"),
                channel = LogChannel.APP_IOS_LIFECYCLE,
                isFatal = false,
            ),
        )
        // Drain local flight recorder to verify local JSONL kept both entries without duplicating remote envelopes
        while (pendingTasks.isNotEmpty()) {
            pendingTasks.removeFirst().invoke()
        }

        assertEquals(1, transport.persistedFatals.size, "Must persist strictly 1 fatal envelope per crash (ADR-006 §7.1)")
        assertEquals("IllegalStateException", transport.persistedFatals.single().exceptionSummary)
        assertEquals(1, transport.sentEvents.size, "Must consume strictly 1 non-fatal slot per exception")
        assertEquals("IllegalArgumentException", transport.sentEvents.single().exceptionSummary)
        assertEquals(2, hub.retainedJsonlRecords().size, "Local JSONL must retain both exception events")
    }

    @Test
    fun jsonlRotationAppendsAcrossDrainsAndRotatesBySlotSizeCap() {
        var nowMs = 1_770_000_000_000L
        var monoNs = 1_000_000_000L
        val fs = InMemoryDiagnosticFileSystem(
            simulatedFreeSpaceBytes = 500L * 1024L * 1024L,
            nowEpochMsProvider = { nowMs++ },
        )
        // 5 slots * 700 B = 3500 B max -> each slot fits ~2 lines (~250 B each) before rotating
        val guard = DiagnosticStorageGuard(fileSystem = fs, maxDiagnosticBytes = 3_500L)
        val hub = ObservabilityHub(
            buildVersion = "0.1.0+42",
            environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = true),
            clock = Clock { nowMs },
            monotonicClock = MonotonicClock { monoNs.also { monoNs += 20_000_000_000L } },
            uuidGenerator = UuidV7Generator(Clock { nowMs }, Random(88)),
            diagnosticStorageGuard = guard,
            drainDispatcher = DrainDispatcher {},
        )

        // 8 separate single-record drains (would overwrite slot 0 after 5 if rotating per drain)
        repeat(8) { idx ->
            hub.emit(
                LogRecord(
                    channel = LogChannel.SDK_REC_WAL,
                    eventName = "WAL_FSYNC_SLOW",
                    level = LogLevel.WARN,
                    kvs = listOf(LogKv("fsync_us", KvValue.I64(10_000L + idx))),
                ),
            )
            hub.drainNow()
        }

        val files = fs.listDiagnosticFiles().filter { it.name.endsWith(".jsonl") }.sortedBy { it.name }
        assertTrue(files.size in 2..5, "Expected size-based rotation into multiple slots, got ${files.map { it.name }}")
        val allLines = files.flatMap { fs.readFile(it.name)!!.decodeToString().trim().lines() }
        assertEquals(8, allLines.size, "Size-based rotation must preserve all 8 records without early overwrite")
    }

    @Test
    fun exportDiagnosticZipIncludesPersistedDiskJsonlAcrossRestartWithoutDuplicates() {
        var nowMs = 1_770_000_000_000L
        val fs = InMemoryDiagnosticFileSystem(
            simulatedFreeSpaceBytes = 500L * 1024L * 1024L,
            nowEpochMsProvider = { nowMs++ },
        )
        val guard = DiagnosticStorageGuard(fileSystem = fs)

        // Session 1: write 2 records to disk JSONL (simulating Diagnostic Mode before crash/restart)
        val hubSession1 = ObservabilityHub(
            buildVersion = "0.1.0+42",
            environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = false) { RuntimeEnvironment.PRODUCTION },
            clock = Clock { nowMs },
            monotonicClock = MonotonicClock { 1_000_000L },
            uuidGenerator = UuidV7Generator(Clock { nowMs }, Random(101)),
            diagnosticStorageGuard = guard,
            drainDispatcher = DrainDispatcher {},
        )
        hubSession1.enableDiagnosticMode24h()
        hubSession1.emit(
            LogRecord(
                channel = LogChannel.SDK_REC_WAL,
                eventName = "WAL_FSYNC_SLOW",
                level = LogLevel.WARN,
                monoNs = 1_000L,
                kvs = listOf(LogKv("fsync_us", KvValue.I64(22_000L))),
            ),
        )
        hubSession1.emit(
            LogRecord(
                channel = LogChannel.CORE_STORAGE_HK,
                eventName = "HK_READ_DEFERRED",
                level = LogLevel.WARN,
                statusCode = 6,
                monoNs = 2_000L,
            ),
        )
        hubSession1.drainNow()

        // Also inject a synthetic tampered disk line carrying a disallowed key to prove re-filtering on export
        val tampered = """{"v":1,"seq":99,"dropped_count":0,"mono_ns":2500,"ts":"2026-12-07T00:00:00.000Z","lvl":"WARN","ch":"core.storage.hk","ev":"HK_READ_DEFERRED","tid":1,"sess":"${hubSession1.sessionId}","build":"0.1.0+42-release","dict_v":1,"kv":{"status_code":6,"workout_count":99999}}""" + "\n"
        val existingSlot = fs.readFile("traverse-log-0000.jsonl")!!
        fs.writeFile("traverse-log-0000.jsonl", existingSlot + tampered.encodeToByteArray())

        // Calling export on Session 1 (where records exist in BOTH RAM and disk) must deduplicate cleanly
        val session1Bundle = hubSession1.exportDiagnosticZip(persistToDisk = false)
        assertEquals(3, session1Bundle.exportedRecordCount)

        // Session 2: brand-new ObservabilityHub after process restart within 24h (restores active Diagnostic Mode)
        nowMs += 60_000L
        val hubSession2 = ObservabilityHub(
            buildVersion = "0.1.0+42",
            environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = false) { RuntimeEnvironment.PRODUCTION },
            clock = Clock { nowMs },
            monotonicClock = MonotonicClock { 5_000_000L },
            uuidGenerator = UuidV7Generator(Clock { nowMs }, Random(202)),
            diagnosticStorageGuard = guard,
            drainDispatcher = DrainDispatcher {},
        )
        hubSession2.emit(
            LogRecord(
                channel = LogChannel.APP_ANDROID_EXITINFO,
                eventName = "PREV_PROCESS_EXIT",
                level = LogLevel.WARN,
                monoNs = 3_000L,
                kvs = listOf(LogKv("exit_reason", KvValue.I64(3L))),
            ),
        )

        val bundle = hubSession2.exportDiagnosticZip(persistToDisk = false)
        // 3 records from Session 1 on disk + 1 record from Session 2 = 4 total, 0 duplicates
        assertEquals(4, bundle.exportedRecordCount)
        val zipText = bundle.zipBytes.decodeToString()
        assertTrue(zipText.contains("WAL_FSYNC_SLOW"), "Missing prior-session WAL record in zip")
        assertTrue(zipText.contains("PREV_PROCESS_EXIT"), "Missing current-session exit record in zip")
        assertFalse(zipText.contains("workout_count"), "Export must re-filter disk JSONL through firewall")
        assertFalse(zipText.contains("99999"), "Export must strip tampered HK metrics from disk JSONL")
    }

    @Test
    fun nativeBridgeIngestPreservesRealL0DecoderEventsAndDropsSensitiveKeys() {
        val transport = RecordingFakeTransport()
        val backend = SentryEuAllowlistAdapter(
            options = SentryEuOptions(
                dsn = "https://public@o123456.ingest.de.sentry.io/42",
                environment = RuntimeEnvironment.PRODUCTION,
                releaseBuild = "0.1.0+42-release",
            ),
            firewall = AllowlistPrivacyFirewall(),
            transport = transport,
        )
        val fakeBridge = object : NativeFlightRecorderPort {
            private var drained = false
            override fun drainBatch(maxRecords: Int): List<NativeFlightRecorderRecord> {
                if (drained) return emptyList()
                drained = true
                return listOf(
                NativeFlightRecorderRecord(
                    channelWireName = "sdk.rec.parser",
                    eventName = "PARSER_REJECT",
                    levelCode = LogLevel.WARN.code,
                    statusCode = 4,
                    tidHash = 11L,
                    monoNs = 100L,
                    dictVersion = 1,
                    droppedCount = 0L,
                    kvs = listOf(
                        LogKv("import_fmt", KvValue.I64(1L), KvSensitivity.NONE),
                        LogKv("byte_len", KvValue.I64(4096L), KvSensitivity.NONE),
                        LogKv("path_hash", KvValue.U64(9999uL), KvSensitivity.PATH),
                    ),
                ),
                NativeFlightRecorderRecord(
                    channelWireName = "sdk.rec.h3",
                    eventName = "H3_DECODE_ERR",
                    levelCode = LogLevel.WARN.code,
                    statusCode = 2,
                    tidHash = 12L,
                    monoNs = 200L,
                    dictVersion = 1,
                    droppedCount = 0L,
                    kvs = listOf(
                        LogKv("h3_major", KvValue.I64(4L), KvSensitivity.NONE),
                        LogKv("sample_cell", KvValue.U64(0x8928308280fffffuL), KvSensitivity.GEO),
                    ),
                ),
                NativeFlightRecorderRecord(
                    channelWireName = "sdk.route.multipack",
                    eventName = "MULTIPACK_EPOCH_ERR",
                    levelCode = LogLevel.WARN.code,
                    statusCode = 9,
                    tidHash = 13L,
                    monoNs = 300L,
                    dictVersion = 1,
                    droppedCount = 0L,
                    kvs = listOf(LogKv("pack_count", KvValue.I64(2L), KvSensitivity.NONE)),
                ),
                NativeFlightRecorderRecord(
                    channelWireName = "sdk.route.midgard",
                    eventName = "MIDGARD_LOG",
                    levelCode = LogLevel.ERROR.code,
                    statusCode = 171,
                    tidHash = 14L,
                    monoNs = 400L,
                    dictVersion = 1,
                    droppedCount = 0L,
                    kvs = listOf(
                        LogKv("midgard_code", KvValue.I64(171L), KvSensitivity.NONE),
                        LogKv("midgard_severity", KvValue.I64(4L), KvSensitivity.NONE),
                    ),
                ),
                NativeFlightRecorderRecord(
                    channelWireName = "sdk.fog.gles",
                    eventName = "GLES_ERR",
                    levelCode = LogLevel.ERROR.code,
                    statusCode = 1285,
                    tidHash = 15L,
                    monoNs = 500L,
                    dictVersion = 1,
                    droppedCount = 0L,
                    kvs = listOf(
                        LogKv("gl_error", KvValue.I64(1285L), KvSensitivity.NONE),
                        LogKv("slot_index", KvValue.I64(1L), KvSensitivity.NONE),
                    ),
                ),
                NativeFlightRecorderRecord(
                    channelWireName = "sdk.fog.maplibre",
                    eventName = "MAPLIBRE_TILE_ERR",
                    levelCode = LogLevel.ERROR.code,
                    statusCode = 503,
                    tidHash = 16L,
                    monoNs = 600L,
                    dictVersion = 1,
                    droppedCount = 0L,
                    kvs = listOf(LogKv("maplibre_cat", KvValue.I64(1L), KvSensitivity.NONE)),
                ),
            )
            }

            override fun totalDroppedCount(): Long = 0L

            override fun setChannelMinLevel(channelWireName: String, level: LogLevel) = Unit
        }
        val hub = ObservabilityHub(
            buildVersion = "0.1.0+42",
            environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = false) { RuntimeEnvironment.PRODUCTION },
            clock = Clock { 1_770_000_000_000L },
            monotonicClock = MonotonicClock { 1_000L },
            uuidGenerator = UuidV7Generator(Clock { 1_770_000_000_000L }, Random(303)),
            telemetryBackend = backend,
            nativeBridge = fakeBridge,
            drainDispatcher = DrainDispatcher {},
        )

        assertEquals(6, hub.ingestNativeBridgeBatch(32))
        hub.drainNow()

        val remoteNames = transport.sentEvents.map { it.eventName }.toSet()
        assertEquals(
            setOf("PARSER_REJECT", "H3_DECODE_ERR", "MULTIPACK_EPOCH_ERR", "MIDGARD_LOG", "GLES_ERR", "MAPLIBRE_TILE_ERR"),
            remoteNames,
        )
        val zipBundle = hub.exportDiagnosticZip(persistToDisk = false)
        assertEquals(6, zipBundle.exportedRecordCount)
        val zipText = zipBundle.zipBytes.decodeToString()
        assertTrue(zipText.contains("\"h3_major\":4"), "Safe h3_major version integer must survive allowlist")
        assertFalse(zipText.contains("path_hash"), "SENS_PATH key must be dropped")
        assertFalse(zipText.contains("sample_cell"), "SENS_GEO key must be dropped")
    }

    @Test
    fun diagnosticModeDeadlinePersistsAcrossRestartsAndPurgesDiskJsonlAfter24hExpiry() {
        var nowMs = 1_770_000_000_000L
        val fs = InMemoryDiagnosticFileSystem(
            simulatedFreeSpaceBytes = 500L * 1024L * 1024L,
            nowEpochMsProvider = { nowMs },
        )
        val guard = DiagnosticStorageGuard(fileSystem = fs)
        val resolver = RuntimeEnvironmentResolver(isDebugBuild = false) { RuntimeEnvironment.PRODUCTION }

        // Session 1: enable 24h Diagnostic Mode and flush a record to disk JSONL
        val hub1 = ObservabilityHub(
            buildVersion = "0.1.0+42",
            environmentResolver = resolver,
            clock = Clock { nowMs },
            monotonicClock = MonotonicClock { 1_000L },
            uuidGenerator = UuidV7Generator(Clock { nowMs }, Random(401)),
            diagnosticStorageGuard = guard,
            drainDispatcher = DrainDispatcher {},
        )
        hub1.enableDiagnosticMode24h()
        hub1.emit(
            LogRecord(
                channel = LogChannel.SDK_REC_WAL,
                eventName = "WAL_FSYNC_SLOW",
                level = LogLevel.WARN,
                monoNs = 1_000L,
                kvs = listOf(LogKv("fsync_us", KvValue.I64(31_000L))),
            ),
        )
        hub1.drainNow()
        assertTrue(fs.listDiagnosticFiles().any { it.name.endsWith(".jsonl") })

        // Session 2: restart 6h later (within 24h TTL) -> restores active mode and keeps disk JSONL
        nowMs += 6L * 60L * 60L * 1000L
        val hub2 = ObservabilityHub(
            buildVersion = "0.1.0+42",
            environmentResolver = resolver,
            clock = Clock { nowMs },
            monotonicClock = MonotonicClock { 2_000L },
            uuidGenerator = UuidV7Generator(Clock { nowMs }, Random(402)),
            diagnosticStorageGuard = guard,
            drainDispatcher = DrainDispatcher {},
        )
        assertTrue(hub2.diagnosticMode.isActive(), "Diagnostic Mode must stay active across restarts within 24h")
        assertEquals(1, hub2.exportDiagnosticZip(persistToDisk = false).exportedRecordCount)

        // Session 3: restart 19h later (25h total > 24h TTL) -> deadline expired, disk JSONL MUST be purged
        nowMs += 19L * 60L * 60L * 1000L
        val hub3 = ObservabilityHub(
            buildVersion = "0.1.0+42",
            environmentResolver = resolver,
            clock = Clock { nowMs },
            monotonicClock = MonotonicClock { 3_000L },
            uuidGenerator = UuidV7Generator(Clock { nowMs }, Random(403)),
            diagnosticStorageGuard = guard,
            drainDispatcher = DrainDispatcher {},
        )
        assertFalse(hub3.diagnosticMode.isActive(), "Diagnostic Mode must expire after 24h across restarts")
        assertTrue(
            fs.listDiagnosticFiles().none { it.name.endsWith(".jsonl") },
            "Expired temporary JSONL files must be purged from disk on restart",
        )
        assertEquals(
            0,
            hub3.exportDiagnosticZip(persistToDisk = false).exportedRecordCount,
            "Expired JSONL records must never appear in Diagnostic .zip",
        )
    }

    @Test
    fun flightRecorderOverflowSurfacesDroppedCountOnDrainWithoutSubsequentEnqueue() {
        val ring = InMemoryFlightRecorder(capacity = 4, lazyAllocate = false)
        repeat(6) { idx ->
            val ok = ring.enqueue(
                LogRecord(
                    channel = LogChannel.SDK_REC_WAL,
                    eventName = "WAL_FSYNC_SLOW",
                    level = LogLevel.WARN,
                    monoNs = 1_000L + idx,
                ),
            )
            assertEquals(idx < 4, ok)
        }
        assertEquals(2L, ring.droppedCount)

        // Drain immediately without any subsequent successful enqueue
        val drained = ring.drain()
        assertEquals(4, drained.size)
        assertTrue(
            drained.all { it.droppedCountSnapshot == 2L },
            "Drained records must reflect current cumulative dropped_count=2, got ${drained.map { it.droppedCountSnapshot }}",
        )

        // End-to-end check through ObservabilityHub so inspect-logs.py --check-drops sees dropped_count > 0
        val hubRing = InMemoryFlightRecorder(capacity = 4, lazyAllocate = false)
        var monoNs = 10_000_000_000L
        val hub = ObservabilityHub(
            buildVersion = "0.1.0+42",
            environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = true),
            clock = Clock { 1_770_000_000_000L },
            monotonicClock = MonotonicClock { monoNs.also { monoNs += 20_000_000_000L } },
            uuidGenerator = UuidV7Generator(Clock { 1_770_000_000_000L }, Random(505)),
            flightRecorder = hubRing,
            drainDispatcher = DrainDispatcher {},
        )
        repeat(6) {
            hub.emit(
                LogRecord(
                    channel = LogChannel.SDK_REC_WAL,
                    eventName = "WAL_FSYNC_SLOW",
                    level = LogLevel.WARN,
                ),
            )
        }
        assertEquals(2L, hubRing.droppedCount)
        hub.drainNow()
        val exported = hub.retainedJsonlRecords()
        assertEquals(4, exported.size)
        assertTrue(
            exported.all { it.droppedCount == 2L },
            "JSONL records exported by ObservabilityHub must expose dropped_count=2 on overflow",
        )
    }

    @Test
    fun diagnosticModeExpiryPreservesRemoteSentrySpoolEnvelopes() {
        var nowMs = 1_770_000_000_000L
        val fs = InMemoryDiagnosticFileSystem(
            simulatedFreeSpaceBytes = 500L * 1024L * 1024L,
            nowEpochMsProvider = { nowMs },
        )
        val guard = DiagnosticStorageGuard(fileSystem = fs)
        val resolver = RuntimeEnvironmentResolver(isDebugBuild = false) { RuntimeEnvironment.PRODUCTION }

        val hub1 = ObservabilityHub(
            buildVersion = "0.1.0+42",
            environmentResolver = resolver,
            clock = Clock { nowMs },
            monotonicClock = MonotonicClock { 1_000L },
            uuidGenerator = UuidV7Generator(Clock { nowMs }, Random(611)),
            diagnosticStorageGuard = guard,
            drainDispatcher = DrainDispatcher {},
        )
        hub1.enableDiagnosticMode24h()
        hub1.emit(
            LogRecord(
                channel = LogChannel.SDK_REC_WAL,
                eventName = "WAL_FSYNC_SLOW",
                level = LogLevel.WARN,
                monoNs = 1_000L,
                kvs = listOf(LogKv("fsync_us", KvValue.I64(19_000L))),
            ),
        )
        hub1.drainNow()

        // Persist independent remote Sentry fatal & offline spool envelopes in the same diagnostics directory
        fs.writeFile("sentry-fatal-55000-1.envelope", "{}\n{\"type\":\"event\"}\n{}\n".encodeToByteArray())
        fs.writeFile("sentry-event-56000-2.envelope", "{}\n{\"type\":\"event\"}\n{}\n".encodeToByteArray())
        assertTrue(fs.listDiagnosticFiles().any { it.name.endsWith(".jsonl") })

        // Restart past 24h TTL: temporary JSONL & deadline MUST be purged, while remote Sentry spool MUST survive
        nowMs += DiagnosticModeController.DEFAULT_TTL_MS + 60_000L
        val hub2 = ObservabilityHub(
            buildVersion = "0.1.0+42",
            environmentResolver = resolver,
            clock = Clock { nowMs },
            monotonicClock = MonotonicClock { 2_000L },
            uuidGenerator = UuidV7Generator(Clock { nowMs }, Random(612)),
            diagnosticStorageGuard = guard,
            drainDispatcher = DrainDispatcher {},
        )
        assertFalse(hub2.diagnosticMode.isActive())
        val remainingNames = fs.listDiagnosticFiles().map { it.name }.toSet()
        assertFalse(remainingNames.any { it.endsWith(".jsonl") }, "Expired diagnostic JSONL must be purged")
        assertTrue("sentry-fatal-55000-1.envelope" in remainingNames, "Remote fatal spool must survive Diagnostic Mode expiry")
        assertTrue("sentry-event-56000-2.envelope" in remainingNames, "Remote event spool must survive Diagnostic Mode expiry")
    }
}

internal class RecordingFakeTransport : TelemetryTransport {
    val ndkScopeTags = LinkedHashMap<String, String>()
    val breadcrumbs = ArrayList<TelemetryBreadcrumb>()
    val sentEvents = ArrayList<TelemetryEnvelope>()
    val persistedFatals = ArrayList<TelemetryEnvelope>()

    override fun setNdkScopeTag(key: String, value: String) {
        ndkScopeTags[key] = value
    }

    override fun addBreadcrumb(breadcrumb: TelemetryBreadcrumb) {
        breadcrumbs.add(breadcrumb)
    }

    override fun sendEvent(envelope: TelemetryEnvelope): Boolean {
        sentEvents.add(envelope)
        return true
    }

    override fun persistFatalEnvelopeToDisk(envelope: TelemetryEnvelope): Boolean {
        persistedFatals.add(envelope)
        return true
    }
}
