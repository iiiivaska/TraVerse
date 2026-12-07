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

        // Finish Ride -> deferred non-fatals flush, strictly capped at <= 10/launch
        adapter.setRideActive(false)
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
        val fakeBridge = object : NativeFlightRecorderBridge {
            val clamped = LinkedHashMap<String, LogLevel>()
            override fun drainBatch(maxRecords: Int): List<NativeFlightRecorderRecord> = listOf(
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
