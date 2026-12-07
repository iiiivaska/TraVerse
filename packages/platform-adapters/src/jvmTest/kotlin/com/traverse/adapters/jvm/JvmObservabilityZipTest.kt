package com.traverse.adapters.jvm

import com.traverse.adapters.observability.AllowlistPrivacyFirewall
import com.traverse.adapters.observability.ApplicationExitSummary
import com.traverse.adapters.observability.DiagnosticStorageGuard
import com.traverse.adapters.observability.DiagnosticZipExporter
import com.traverse.adapters.observability.JvmDiagnosticFileSystem
import com.traverse.adapters.observability.JvmDiagnosticZipCodec
import com.traverse.adapters.observability.JvmMonotonicClock
import com.traverse.adapters.observability.KvValue
import com.traverse.adapters.observability.LogChannel
import com.traverse.adapters.observability.LogKv
import com.traverse.adapters.observability.LogLevel
import com.traverse.adapters.observability.LogRecord
import com.traverse.adapters.observability.MetricKitSummary
import com.traverse.adapters.observability.ObservabilityHub
import com.traverse.adapters.observability.PureKotlinStoredZipCodec
import com.traverse.adapters.observability.RuntimeEnvironment
import com.traverse.adapters.observability.RuntimeEnvironmentResolver
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.util.zip.ZipInputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JvmObservabilityZipTest {
    @Test
    fun bothStoredAndDeflatedDiagnosticZipsUnpackCleanlyWithValidJsonlV1() {
        val tempDir = Files.createTempDirectory("traverse-diag-zip-test").toFile()
        try {
            val clock = Clock { 1_770_000_000_000L }
            val fs = JvmDiagnosticFileSystem(tempDir)
            val guard = DiagnosticStorageGuard(fs, walSafetyReserveBytes = 0L)

            for (codec in listOf(PureKotlinStoredZipCodec, JvmDiagnosticZipCodec)) {
                val hub = ObservabilityHub(
                    buildVersion = "0.1.0+12",
                    environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = true),
                    clock = clock,
                    monotonicClock = JvmMonotonicClock,
                    uuidGenerator = UuidV7Generator(clock, Random(33)),
                    firewall = AllowlistPrivacyFirewall(),
                    diagnosticStorageGuard = guard,
                    zipCodec = codec,
                )

                hub.recordApplicationExitInfo(
                    ApplicationExitSummary(
                        reason = 3,
                        subreason = 1,
                        importance = 125,
                        pssKb = 65_536L,
                        rssKb = 98_304L,
                        activeWalFound = true,
                    ),
                )
                hub.recordMetricKitSummary(
                    MetricKitSummary(
                        crashCount = 1,
                        hangCount = 0,
                        jetsamCount = 1,
                        cpuExceptionCount = 0,
                        diskWriteExceptionCount = 0,
                    ),
                )
                hub.emit(
                    LogRecord(
                        channel = LogChannel.CORE_STORAGE_HK,
                        eventName = "HK_READ_DEFERRED",
                        level = LogLevel.WARN,
                        statusCode = 6,
                        kvs = listOf(
                            LogKv("status_code", KvValue.I64(6L)),
                            LogKv("workout_count", KvValue.I64(774_411L)),
                        ),
                    ),
                )

                val bundle = hub.exportDiagnosticZip(persistToDisk = true)
                assertTrue(bundle.persistedToDisk)
                val entries = readZipEntries(bundle.zipBytes)
                assertEquals(
                    setOf(
                        DiagnosticZipExporter.ENTRY_MANIFEST,
                        DiagnosticZipExporter.ENTRY_LOGS,
                        DiagnosticZipExporter.ENTRY_EXIT_INFO,
                        DiagnosticZipExporter.ENTRY_METRICKIT,
                    ),
                    entries.keys,
                )

                val logsText = entries.getValue(DiagnosticZipExporter.ENTRY_LOGS).decodeToString()
                val lines = logsText.trim().lines()
                assertEquals(3, lines.size)
                assertTrue(lines.all { it.startsWith("{\"v\":1,") && it.endsWith("}") })
                assertFalse(logsText.contains("workout_count"))
                assertFalse(logsText.contains("774411"))
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun concurrentMultiThreadEmitDrainAndZipExportHaveZeroRaces() {
        val clock = Clock { 1_770_000_000_000L }
        val hub = ObservabilityHub(
            buildVersion = "0.1.0+12",
            environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = true),
            clock = clock,
            monotonicClock = JvmMonotonicClock,
            uuidGenerator = UuidV7Generator(clock, Random(99)),
            zipCodec = JvmDiagnosticZipCodec,
        )
        val errors = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val threads = (0 until 4).map { workerIdx ->
            Thread {
                try {
                    repeat(150) { i ->
                        hub.emit(
                            LogRecord(
                                channel = LogChannel.SDK_REC_WAL,
                                eventName = "WAL_FSYNC_SLOW",
                                level = if (i % 10 == 0) LogLevel.WARN else LogLevel.INFO,
                                tidHash = workerIdx.toLong(),
                                kvs = listOf(LogKv("fsync_us", KvValue.I64(1_000L + i))),
                            ),
                        )
                        if (i % 25 == 0) {
                            hub.exportDiagnosticZip(persistToDisk = false)
                        }
                    }
                } catch (t: Throwable) {
                    errors.add(t)
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join(10_000L) }
        assertTrue(errors.isEmpty(), "Concurrent ObservabilityHub stress test threw: $errors")
        val finalBundle = hub.exportDiagnosticZip()
        assertTrue(finalBundle.exportedRecordCount > 0)
    }

    @Test
    fun numericTidAndHighPrecisionMetricsPreserveValidJsonInDiskAndZipJsonl() {
        val tempDir = Files.createTempDirectory("traverse-jsonl-valid-test").toFile()
        try {
            val clock = Clock { 1_770_000_000_000L }
            val fs = JvmDiagnosticFileSystem(tempDir)
            val hub = ObservabilityHub(
                buildVersion = "0.1.0+12",
                environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = true),
                clock = clock,
                monotonicClock = JvmMonotonicClock,
                uuidGenerator = UuidV7Generator(clock, Random(123)),
                diagnosticStorageGuard = DiagnosticStorageGuard(fs, walSafetyReserveBytes = 0L),
                zipCodec = JvmDiagnosticZipCodec,
            )

            hub.emit(
                LogRecord(
                    channel = LogChannel.SDK_ROUTE_ACTOR,
                    eventName = "ROUTE_ERR",
                    level = LogLevel.WARN,
                    statusCode = 171,
                    tidHash = 123_456_789L,
                    kvs = listOf(
                        LogKv("status_code", KvValue.I64(171L)),
                        LogKv("elapsed_us", KvValue.F64(18.123456)),
                    ),
                ),
            )
            hub.drainNow()

            val diskFiles = fs.listDiagnosticFiles().filter { it.name.endsWith(".jsonl") }
            assertTrue(diskFiles.isNotEmpty())
            val diskLine = fs.readFile(diskFiles.first().name)!!.decodeToString().trim()
            assertTrue(diskLine.contains("\"tid\":123456789"), "Corrupted tid in disk JSONL: $diskLine")
            assertTrue(diskLine.contains("\"elapsed_us\":18.123456"), "Corrupted elapsed_us in disk JSONL: $diskLine")
            assertFalse(diskLine.contains("[REDACTED_COORD]"), "Corrupted numeric JSON field: $diskLine")

            val bundle = hub.exportDiagnosticZip()
            val zipEntries = readZipEntries(bundle.zipBytes)
            val zipLine = zipEntries.getValue(DiagnosticZipExporter.ENTRY_LOGS).decodeToString().trim()
            assertTrue(zipLine.contains("\"tid\":123456789"), "Corrupted tid in zip JSONL: $zipLine")
            assertTrue(zipLine.contains("\"elapsed_us\":18.123456"), "Corrupted elapsed_us in zip JSONL: $zipLine")
            assertFalse(zipLine.contains("[REDACTED_COORD]"), "Corrupted numeric JSON field in zip: $zipLine")
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun defaultAsyncConsumerThreadDrainsOffProducerThread() {
        val tempDir = Files.createTempDirectory("traverse-async-drain-test").toFile()
        try {
            val producerThreadName = Thread.currentThread().name
            val writeThreads = java.util.concurrent.CopyOnWriteArrayList<String>()
            val latch = java.util.concurrent.CountDownLatch(1)
            val delegateFs = JvmDiagnosticFileSystem(tempDir)
            val spyFs = object : com.traverse.adapters.observability.DiagnosticFileSystem by delegateFs {
                override fun writeFile(name: String, bytes: ByteArray): Boolean {
                    writeThreads.add(Thread.currentThread().name)
                    val ok = delegateFs.writeFile(name, bytes)
                    latch.countDown()
                    return ok
                }
            }
            val clock = Clock { 1_770_000_000_000L }
            val hub = ObservabilityHub(
                buildVersion = "0.1.0+12",
                environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = true),
                clock = clock,
                monotonicClock = JvmMonotonicClock,
                uuidGenerator = UuidV7Generator(clock, Random(321)),
                diagnosticStorageGuard = DiagnosticStorageGuard(spyFs, walSafetyReserveBytes = 0L),
                zipCodec = JvmDiagnosticZipCodec,
            )

            hub.emit(
                LogRecord(
                    channel = LogChannel.SDK_REC_WAL,
                    eventName = "WAL_APPEND_ERR",
                    level = LogLevel.FATAL,
                    statusCode = 3,
                ),
            )

            assertTrue(latch.await(5, java.util.concurrent.TimeUnit.SECONDS), "Async consumer drainer did not run")
            assertTrue(writeThreads.isNotEmpty())
            assertTrue(writeThreads.all { it != producerThreadName && it == "traverse-obs-drainer" }, "Disk write ran on unexpected thread: $writeThreads")
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun expiredDiagnosticModePurgesOnConsumerThreadNeverProducerThread() {
        val tempDir = Files.createTempDirectory("traverse-diag-expiry-async-test").toFile()
        try {
            var nowMs = 1_770_000_000_000L
            val producerThreadName = Thread.currentThread().name
            val deleteThreads = java.util.concurrent.CopyOnWriteArrayList<String>()
            val purgeLatch = java.util.concurrent.CountDownLatch(1)
            val delegateFs = JvmDiagnosticFileSystem(tempDir)
            val spyFs = object : com.traverse.adapters.observability.DiagnosticFileSystem by delegateFs {
                override fun deleteFile(name: String): Boolean {
                    deleteThreads.add(Thread.currentThread().name)
                    val ok = delegateFs.deleteFile(name)
                    if (name.endsWith(".jsonl")) {
                        purgeLatch.countDown()
                    }
                    return ok
                }
            }
            val hub = ObservabilityHub(
                buildVersion = "0.1.0+12",
                environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = false) { RuntimeEnvironment.PRODUCTION },
                clock = Clock { nowMs },
                monotonicClock = JvmMonotonicClock,
                uuidGenerator = UuidV7Generator(Clock { nowMs }, Random(777)),
                diagnosticStorageGuard = DiagnosticStorageGuard(spyFs, walSafetyReserveBytes = 0L),
                zipCodec = JvmDiagnosticZipCodec,
            )

            hub.enableDiagnosticMode24h()
            hub.emit(
                LogRecord(
                    channel = LogChannel.SDK_REC_WAL,
                    eventName = "WAL_FSYNC_SLOW",
                    level = LogLevel.WARN,
                    kvs = listOf(LogKv("fsync_us", KvValue.I64(25_000L))),
                ),
            )
            hub.drainNow()
            assertTrue(delegateFs.listDiagnosticFiles().any { it.name.endsWith(".jsonl") })
            deleteThreads.clear()

            // Advance clock past 24h TTL and emit on producer thread: producer must do ZERO disk deletes
            nowMs += com.traverse.adapters.observability.DiagnosticModeController.DEFAULT_TTL_MS + 1L
            hub.emit(
                LogRecord(
                    channel = LogChannel.SDK_REC_WAL,
                    eventName = "WAL_FSYNC_SLOW",
                    level = LogLevel.DEBUG,
                ),
            )

            assertTrue(purgeLatch.await(5, java.util.concurrent.TimeUnit.SECONDS), "Consumer thread did not purge expired diagnostic JSONL")
            assertTrue(deleteThreads.isNotEmpty())
            assertTrue(
                deleteThreads.all { it != producerThreadName && it == "traverse-obs-drainer" },
                "Expired diagnostic disk purge ran on unexpected thread: $deleteThreads",
            )
            assertTrue(delegateFs.listDiagnosticFiles().none { it.name.endsWith(".jsonl") })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun allowlistCatalogCoversEveryRealL0StaticDecoderEvent() {
        val repoRoot = generateSequence(java.io.File(System.getProperty("user.dir")).canonicalFile) { it.parentFile }
            .firstOrNull { java.io.File(it, "packages/ride-recording-core/src/rec_log.cpp").isFile }
            ?: error("Could not locate repository root from ${System.getProperty("user.dir")}")

        val decoders = listOf(
            "packages/ride-recording-core/src/rec_log.cpp" to "tv_rec_log_event_name",
            "packages/offline-routing-core/src/route_log.cpp" to "tv_route_log_event_name",
            "packages/map-fog-engine/fog-prep/src/fog_log.cpp" to "tv_fog_log_event_name",
        )
        val caseRe = Regex("""case\s+TV_[A-Z]+_EV_[A-Z0-9_]+\s*:\s*return\s+"([A-Z0-9_]+)";""")
        val catalogEvents = com.traverse.adapters.observability.AllowlistEventCatalog.allRules()
            .map { it.eventName }
            .toSet()

        var checkedTotal = 0
        for ((relPath, fnName) in decoders) {
            val text = java.io.File(repoRoot, relPath).readText()
            val fnStart = text.indexOf(fnName)
            assertTrue(fnStart >= 0, "Missing $fnName in $relPath")
            val fnEnd = text.indexOf("}", text.indexOf("switch", fnStart))
            val body = text.substring(fnStart, fnEnd)
            val events = caseRe.findAll(body).map { it.groupValues[1] }.toList()
            assertTrue(events.isNotEmpty(), "No events parsed from $relPath")
            for (ev in events) {
                assertTrue(
                    ev in catalogEvents,
                    "L0 static decoder event '$ev' from $relPath is missing from AllowlistEventCatalog",
                )
                checkedTotal += 1
            }
        }
        assertTrue(checkedTotal >= 40, "Expected >= 40 L0 static decoder events, verified $checkedTotal")
    }

    @Test
    fun nativeFlightRecorderBridgeUnpacks32LongBatchAndDrainsAutomaticallyInHub() {
        val packed = LongArray(32)
        packed[0] = 7L
        packed[1] = 1L
        packed[2] = 0L
        packed[3] = 1L
        packed[4] = 1L
        packed[5] = 11L
        packed[6] = LogLevel.WARN.code.toLong()
        packed[7] = 4L
        packed[8] = 4242L
        packed[9] = 99_000_000L
        packed[10] = 1L
        packed[11] = 2L
        packed[12] = 8L or (5L shl 16) or (0L shl 24)
        packed[13] = 1L
        packed[15] = 17L or (2L shl 16) or (3L shl 24)
        packed[16] = 123456789L

        val decoded = com.traverse.adapters.observability.NativeFlightRecorderBridge.unpackDrainedBatch(
            packed = packed,
            decodeChannel = { _, _ -> "sdk.rec.parser" },
            decodeEvent = { _, _ -> "PARSER_REJECT" },
            decodeKey = { _, keyId -> if (keyId == 8) "import_fmt" else "path_hash" },
        )
        assertEquals(1, decoded.size)
        assertEquals("sdk.rec.parser", decoded.single().channelWireName)
        assertEquals("PARSER_REJECT", decoded.single().eventName)
        assertEquals(2, decoded.single().kvs.size)

        var deliveredOnce = false
        val nativePort = object : com.traverse.adapters.observability.NativeFlightRecorderPort {
            override fun drainBatch(maxRecords: Int) = if (deliveredOnce) emptyList() else {
                deliveredOnce = true
                decoded
            }

            override fun totalDroppedCount(): Long = 1L

            override fun setChannelMinLevel(channelWireName: String, level: LogLevel) = Unit
        }
        val hub = ObservabilityHub(
            buildVersion = "0.1.0+12",
            environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = true),
            clock = Clock { 1_770_000_000_000L },
            monotonicClock = JvmMonotonicClock,
            uuidGenerator = UuidV7Generator(Clock { 1_770_000_000_000L }, Random(808)),
            nativeBridge = nativePort,
            drainDispatcher = com.traverse.adapters.observability.DrainDispatcher {},
        )

        assertEquals(1, hub.drainNow())
        val rec = hub.retainedJsonlRecords().single()
        assertEquals("PARSER_REJECT", rec.ev)
        assertEquals(1L, rec.droppedCount)
        assertEquals(KvValue.I64(1L), rec.kv["import_fmt"])
        assertFalse("path_hash" in rec.kv, "SENS_PATH key from native batch must be structurally dropped")
    }

    @Test
    fun setRideActiveDoesNotBlockWhileRemoteNetworkFlushIsInFlight() {
        val euDsn = "https://publickey@o123456.ingest.de.sentry.io/42"
        val fs = com.traverse.adapters.observability.InMemoryDiagnosticFileSystem()
        val guard = DiagnosticStorageGuard(fs)
        fs.writeFile("sentry-fatal-1000-1.envelope", "{}\n{\"type\":\"event\"}\n{}\n".encodeToByteArray())
        fs.writeFile("sentry-event-2000-2.envelope", "{}\n{\"type\":\"event\"}\n{}\n".encodeToByteArray())

        val enteredNetwork = java.util.concurrent.CountDownLatch(1)
        val releaseNetwork = java.util.concurrent.CountDownLatch(1)
        val postedCount = java.util.concurrent.atomic.AtomicInteger(0)

        val transport = com.traverse.adapters.observability.JvmDiskBackedSentryEuTransport(
            dsn = euDsn,
            storageGuard = guard,
            httpPoster = com.traverse.adapters.observability.SentryEuHttpPoster { _, _, _, _ ->
                postedCount.incrementAndGet()
                enteredNetwork.countDown()
                releaseNetwork.await(5, java.util.concurrent.TimeUnit.SECONDS)
                true
            },
        )
        val adapter = com.traverse.adapters.observability.SentryEuAllowlistAdapter(
            options = com.traverse.adapters.observability.SentryEuOptions(
                dsn = euDsn,
                environment = RuntimeEnvironment.PRODUCTION,
                releaseBuild = "0.1.0+12-release",
            ),
            firewall = com.traverse.adapters.observability.AllowlistPrivacyFirewall(),
            transport = transport,
        )

        val flushThread = Thread {
            adapter.flushDeferredNonFatals()
        }.apply { start() }

        assertTrue(enteredNetwork.await(5, java.util.concurrent.TimeUnit.SECONDS), "Flush did not enter network call")

        val startNs = System.nanoTime()
        adapter.setRideActive(true)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        assertTrue(elapsedMs < 500L, "setRideActive(true) blocked for ${elapsedMs}ms during network flush")
        assertTrue(adapter.isRideActive())

        releaseNetwork.countDown()
        flushThread.join(5_000L)

        assertEquals(1, postedCount.get(), "Starting Ride mid-flush must abort remaining spool uploads")
        assertEquals(1, fs.listDiagnosticFiles().count { it.name.endsWith(".envelope") })
    }

    @Test
    fun newEnvelopeRespectsOptOutAndRideStartedDuringSpoolFlush() {
        val euDsn = "https://publickey@o123456.ingest.de.sentry.io/42"

        // Case A: Ride starts while spool flush is in-flight -> new envelope MUST be deferred, NOT sent
        run {
            val fs = com.traverse.adapters.observability.InMemoryDiagnosticFileSystem()
            val guard = DiagnosticStorageGuard(fs)
            fs.writeFile("sentry-fatal-1000-1.envelope", "{}\n{\"type\":\"event\"}\n{}\n".encodeToByteArray())
            val enteredSpool = java.util.concurrent.CountDownLatch(1)
            val releaseSpool = java.util.concurrent.CountDownLatch(1)
            val postedBodies = java.util.concurrent.CopyOnWriteArrayList<String>()

            val transport = com.traverse.adapters.observability.JvmDiskBackedSentryEuTransport(
                dsn = euDsn,
                storageGuard = guard,
                httpPoster = com.traverse.adapters.observability.SentryEuHttpPoster { _, _, _, body ->
                    postedBodies.add(body)
                    if (postedBodies.size == 1) {
                        enteredSpool.countDown()
                        releaseSpool.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    }
                    true
                },
            )
            val adapter = com.traverse.adapters.observability.SentryEuAllowlistAdapter(
                options = com.traverse.adapters.observability.SentryEuOptions(
                    dsn = euDsn,
                    environment = RuntimeEnvironment.PRODUCTION,
                    releaseBuild = "0.1.0+12-release",
                ),
                firewall = com.traverse.adapters.observability.AllowlistPrivacyFirewall(),
                transport = transport,
            )

            var captureResult = false
            val captureThread = Thread {
                captureResult = adapter.captureEvent(
                    LogRecord(LogChannel.SDK_REC_WAL, "WAL_APPEND_ERR", LogLevel.ERROR, statusCode = 7, monoNs = 9_000L),
                )
            }.apply { start() }

            assertTrue(enteredSpool.await(5, java.util.concurrent.TimeUnit.SECONDS))
            adapter.setRideActive(true)
            releaseSpool.countDown()
            captureThread.join(5_000L)

            assertTrue(captureResult)
            assertEquals(1, postedBodies.size, "New envelope must NOT be sent after Ride became active during spool flush")
            adapter.setRideActive(false)
            assertEquals(1, adapter.flushDeferredNonFatals(), "Deferred new envelope must flush once Ride finishes")
            assertEquals(2, postedBodies.size)
            assertTrue(postedBodies.last().contains("\"event\":\"WAL_APPEND_ERR\""))
        }

        // Case B: Rider opts out while spool flush is in-flight -> new envelope MUST be dropped
        run {
            val fs = com.traverse.adapters.observability.InMemoryDiagnosticFileSystem()
            val guard = DiagnosticStorageGuard(fs)
            fs.writeFile("sentry-fatal-1000-1.envelope", "{}\n{\"type\":\"event\"}\n{}\n".encodeToByteArray())
            val enteredSpool = java.util.concurrent.CountDownLatch(1)
            val releaseSpool = java.util.concurrent.CountDownLatch(1)
            val postedCount = java.util.concurrent.atomic.AtomicInteger(0)

            val transport = com.traverse.adapters.observability.JvmDiskBackedSentryEuTransport(
                dsn = euDsn,
                storageGuard = guard,
                httpPoster = com.traverse.adapters.observability.SentryEuHttpPoster { _, _, _, _ ->
                    if (postedCount.incrementAndGet() == 1) {
                        enteredSpool.countDown()
                        releaseSpool.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    }
                    true
                },
            )
            val adapter = com.traverse.adapters.observability.SentryEuAllowlistAdapter(
                options = com.traverse.adapters.observability.SentryEuOptions(
                    dsn = euDsn,
                    environment = RuntimeEnvironment.PRODUCTION,
                    releaseBuild = "0.1.0+12-release",
                ),
                firewall = com.traverse.adapters.observability.AllowlistPrivacyFirewall(),
                transport = transport,
            )

            var captureResult = true
            val captureThread = Thread {
                captureResult = adapter.captureEvent(
                    LogRecord(LogChannel.SDK_REC_WAL, "WAL_APPEND_ERR", LogLevel.ERROR, statusCode = 7, monoNs = 9_000L),
                )
            }.apply { start() }

            assertTrue(enteredSpool.await(5, java.util.concurrent.TimeUnit.SECONDS))
            adapter.setRiderOptOut(true)
            releaseSpool.countDown()
            captureThread.join(5_000L)

            assertFalse(captureResult, "New envelope must be rejected after Rider opted out during spool flush")
            assertEquals(1, postedCount.get(), "Must NOT send new envelope after opt-out")
        }
    }

    @Test
    fun nativeDrainListenerWakesConsumerAndDrainsBacklogExceeding256Records() {
        val backlog = java.util.ArrayDeque<com.traverse.adapters.observability.NativeFlightRecorderRecord>()
        repeat(300) { idx ->
            backlog.addLast(
                com.traverse.adapters.observability.NativeFlightRecorderRecord(
                    channelWireName = "sdk.rec.wal",
                    eventName = "WAL_APPEND_ERR",
                    levelCode = LogLevel.WARN.code,
                    statusCode = 5,
                    tidHash = 100L + idx,
                    monoNs = (idx + 1L) * 20_000_000_000L,
                    dictVersion = 1,
                    droppedCount = 0L,
                    kvs = listOf(LogKv("format_ver", KvValue.I64(1L))),
                ),
            )
        }
        val drainedAllLatch = java.util.concurrent.CountDownLatch(1)
        val drainCalls = java.util.concurrent.atomic.AtomicInteger(0)
        var listener: (() -> Unit)? = null
        val nativePort = object : com.traverse.adapters.observability.NativeFlightRecorderPort {
            override fun drainBatch(maxRecords: Int): List<com.traverse.adapters.observability.NativeFlightRecorderRecord> {
                drainCalls.incrementAndGet()
                val out = ArrayList<com.traverse.adapters.observability.NativeFlightRecorderRecord>()
                synchronized(backlog) {
                    repeat(minOf(maxRecords, backlog.size)) {
                        out.add(backlog.removeFirst())
                    }
                    if (backlog.isEmpty()) {
                        drainedAllLatch.countDown()
                    }
                }
                return out
            }

            override fun totalDroppedCount(): Long = 0L

            override fun setChannelMinLevel(channelWireName: String, level: LogLevel) = Unit

            override fun registerDrainListener(l: () -> Unit) {
                listener = l
            }
        }

        val hub = ObservabilityHub(
            buildVersion = "0.1.0+12",
            environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = true),
            clock = Clock { 1_770_000_000_000L },
            monotonicClock = JvmMonotonicClock,
            uuidGenerator = UuidV7Generator(Clock { 1_770_000_000_000L }, Random(909)),
            nativeBridge = nativePort,
        )

        assertTrue(listener != null, "ObservabilityHub must register native drain listener in init")
        listener!!.invoke()

        assertTrue(drainedAllLatch.await(5, java.util.concurrent.TimeUnit.SECONDS), "Consumer did not drain full 300-record native backlog")
        // Wait briefly for the final drain loop iteration to finish committing retained records
        val deadline = System.currentTimeMillis() + 3_000L
        while (hub.retainedJsonlRecords().size < 300 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L)
        }
        assertEquals(300, hub.retainedJsonlRecords().size, "All 300 native records across >256 batches must be drained without sleeping early")
        assertTrue(drainCalls.get() >= 2, "Expected >= 2 batch pulls for 300 records, got ${drainCalls.get()}")
    }

    @Test
    fun diagnosticStorageGuardSerializesConcurrentWritesWithinDiskCapAndWalReserve() {
        val tick = java.util.concurrent.atomic.AtomicLong(1_770_000_000_000L)
        val capBytes = 2_000L
        val walReserve = 150L * 1024L * 1024L
        val fs = com.traverse.adapters.observability.InMemoryDiagnosticFileSystem(
            simulatedFreeSpaceBytes = walReserve + capBytes,
            nowEpochMsProvider = { tick.incrementAndGet() },
        )
        val guard = DiagnosticStorageGuard(
            fileSystem = fs,
            maxDiagnosticBytes = capBytes,
            walSafetyReserveBytes = walReserve,
        )
        val payload = ByteArray(900) { 0x41 }
        val startGate = java.util.concurrent.CountDownLatch(1)
        val violations = java.util.concurrent.CopyOnWriteArrayList<String>()

        val workers = List(4) { workerId ->
            Thread {
                startGate.await(5, java.util.concurrent.TimeUnit.SECONDS)
                repeat(25) { i ->
                    val prefix = if (workerId % 2 == 0) "traverse-log" else "sentry-fatal"
                    guard.writeSafely("$prefix-$workerId-$i.dat", payload)
                    val total = guard.listDiagnosticFiles().sumOf { it.sizeBytes }
                    if (total > capBytes) {
                        violations.add("cap exceeded: $total > $capBytes")
                    }
                    val free = fs.freeSpaceBytes()
                    if (free < walReserve) {
                        violations.add("WAL reserve breached: $free < $walReserve")
                    }
                }
            }.apply { start() }
        }
        startGate.countDown()
        workers.forEach { it.join(10_000L) }

        assertTrue(violations.isEmpty(), "Concurrent DiagnosticStorageGuard violations: $violations")
        assertTrue(guard.listDiagnosticFiles().sumOf { it.sizeBytes } <= capBytes)
        assertTrue(fs.freeSpaceBytes() >= walReserve)
    }

    @Test
    fun unhandledExceptionSerializesStructuredAllowlistedStackFramesIntoSentryWireEnvelope() {
        val posted = ArrayList<String>()
        val fs = com.traverse.adapters.observability.InMemoryDiagnosticFileSystem()
        val guard = DiagnosticStorageGuard(fs)
        val dsn = "https://pub@o42.ingest.de.sentry.io/7"
        val transport = com.traverse.adapters.observability.JvmDiskBackedSentryEuTransport(
            dsn = dsn,
            storageGuard = guard,
            httpPoster = com.traverse.adapters.observability.SentryEuHttpPoster { _, _, _, wire ->
                posted.add(wire)
                true
            },
        )
        val adapter = com.traverse.adapters.observability.SentryEuAllowlistAdapter(
            options = com.traverse.adapters.observability.SentryEuOptions(
                dsn = dsn,
                environment = RuntimeEnvironment.PRODUCTION,
                releaseBuild = "0.1.0+12-release",
            ),
            firewall = com.traverse.adapters.observability.AllowlistPrivacyFirewall(),
            transport = transport,
        )

        fun innerCrashSite(): RuntimeException =
            IllegalStateException("secret 52.516275,13.377704 /Users/demo/private.gpx")

        val boom = innerCrashSite()
        assertTrue(adapter.captureUnhandledException(boom, LogChannel.APP_ANDROID_LIFECYCLE, monoNs = 999L, isFatal = true))
        assertEquals(1, adapter.flushDeferredNonFatals())
        assertEquals(1, posted.size)

        val wireLines = posted.single().trimEnd('\n').split('\n')
        assertEquals(3, wireLines.size)
        val eventJson = wireLines[2]
        assertTrue(wireLines[1].contains("\"length\":${eventJson.encodeToByteArray().size}"), wireLines[1])
        assertTrue(eventJson.contains("\"platform\":\"java\""), eventJson)
        assertTrue(eventJson.contains("\"type\":\"IllegalStateException\""), eventJson)
        assertTrue(eventJson.contains("\"stacktrace\":{\"frames\":["), eventJson)
        assertTrue(eventJson.contains("\"module\":\"com.traverse.adapters.jvm.JvmObservabilityZipTest\""), eventJson)
        assertTrue(eventJson.contains("\"filename\":\"JvmObservabilityZipTest.kt\""), eventJson)
        assertTrue(eventJson.contains("\"in_app\":true"), eventJson)
        // Sentry Stack Trace Interface places oldest caller first and crash site last.
        val outerIdx = eventJson.indexOf("unhandledExceptionSerializesStructuredAllowlistedStackFramesIntoSentryWireEnvelope")
        val innerIdx = eventJson.indexOf("innerCrashSite")
        assertTrue(outerIdx in 0 until innerIdx, "Expected oldest-caller-first frame ordering in $eventJson")
        assertFalse(eventJson.contains("52.516275"), eventJson)
        assertFalse(eventJson.contains("private.gpx"), eventJson)
        assertFalse(eventJson.contains("/Users/demo"), eventJson)
    }

    @Test
    fun reEnablingDiagnosticModeDuringBackgroundExpirationCleanupPreservesNewDeadlineAndFiles() {
        var nowMs = 1_770_000_000_000L
        val clock = Clock { nowMs }
        val fs = com.traverse.adapters.observability.InMemoryDiagnosticFileSystem()
        val guard = DiagnosticStorageGuard(fs)
        val baseStore = com.traverse.adapters.observability.StorageBackedDiagnosticModeDeadlineStore(guard)

        val cleanupEnteredLatch = java.util.concurrent.CountDownLatch(1)
        val allowCleanupFinishLatch = java.util.concurrent.CountDownLatch(1)
        val enableStartedLatch = java.util.concurrent.CountDownLatch(1)

        val synchronizingStore = object : com.traverse.adapters.observability.DiagnosticModeDeadlineStore {
            override fun readDeadlineEpochMs(): Long? = baseStore.readDeadlineEpochMs()
            override fun writeDeadlineEpochMs(deadlineEpochMs: Long) = baseStore.writeDeadlineEpochMs(deadlineEpochMs)
            override fun clearDeadline() {
                cleanupEnteredLatch.countDown()
                allowCleanupFinishLatch.await(5, java.util.concurrent.TimeUnit.SECONDS)
                baseStore.clearDeadline()
            }
        }

        val controller = com.traverse.adapters.observability.DiagnosticModeController(
            clock = clock,
            ttlMs = com.traverse.adapters.observability.DiagnosticModeController.DEFAULT_TTL_MS,
            deadlineStore = synchronizingStore,
            onExpired = { guard.pruneDiagnosticModeFiles() },
        )

        controller.enable()
        // Advance past 24h so mode expires and marks purgePending
        nowMs += com.traverse.adapters.observability.DiagnosticModeController.DEFAULT_TTL_MS + 1_000L
        assertFalse(controller.checkActiveStateOnly())
        assertTrue(controller.isPurgePending())

        val cleanupThread = Thread {
            assertTrue(controller.flushPendingExpirationCleanup())
        }
        val reEnableThread = Thread {
            assertTrue(cleanupEnteredLatch.await(5, java.util.concurrent.TimeUnit.SECONDS))
            enableStartedLatch.countDown()
            controller.enable()
        }

        cleanupThread.start()
        reEnableThread.start()
        assertTrue(enableStartedLatch.await(5, java.util.concurrent.TimeUnit.SECONDS))
        Thread.sleep(30L)
        allowCleanupFinishLatch.countDown()

        cleanupThread.join(5_000L)
        reEnableThread.join(5_000L)

        val expectedNewDeadline = nowMs + com.traverse.adapters.observability.DiagnosticModeController.DEFAULT_TTL_MS
        assertTrue(controller.isActive(), "Re-enabled Diagnostic Mode must remain active after serialized expiration cleanup")
        assertEquals(expectedNewDeadline, baseStore.readDeadlineEpochMs(), "Persisted deadline must reflect the re-enabled 24h window")

        // Simulate app restart against the same persisted deadline store
        val restarted = com.traverse.adapters.observability.DiagnosticModeController(
            clock = clock,
            ttlMs = com.traverse.adapters.observability.DiagnosticModeController.DEFAULT_TTL_MS,
            deadlineStore = baseStore,
        )
        assertTrue(restarted.isActive(), "Restarted DiagnosticModeController must restore re-enabled 24h mode")
    }

    @Test
    fun disablingDiagnosticModeWhileDrainIsInRemoteNetworkCallLeavesZeroJsonlFilesOnDisk() {
        val clock = Clock { 1_770_000_000_000L }
        val fs = com.traverse.adapters.observability.InMemoryDiagnosticFileSystem()
        val guard = DiagnosticStorageGuard(fs)

        val enteredNetworkLatch = java.util.concurrent.CountDownLatch(1)
        val disableFinishedLatch = java.util.concurrent.CountDownLatch(1)
        val drainFinishedLatch = java.util.concurrent.CountDownLatch(1)

        val blockingBackend = object : com.traverse.adapters.observability.TelemetryBackendPort {
            override fun setRiderOptOut(optOut: Boolean) = Unit
            override fun isRiderOptedOut(): Boolean = false
            override fun setRideActive(active: Boolean) = Unit
            override fun isRideActive(): Boolean = false
            override fun setScopeTag(key: String, value: String): Boolean = true
            override fun recordBreadcrumb(record: LogRecord): Boolean = true
            override fun captureEvent(record: LogRecord): Boolean {
                enteredNetworkLatch.countDown()
                // Wait until disableDiagnosticMode() completes on the UI/caller thread — proving disable never blocks on network.
                disableFinishedLatch.await(5, java.util.concurrent.TimeUnit.SECONDS)
                return true
            }

            override fun captureUnhandledException(
                throwable: Throwable,
                channel: LogChannel,
                monoNs: Long,
                isFatal: Boolean,
            ): Boolean = true

            override fun flushDeferredNonFatals(): Int = 0
        }

        val hub = ObservabilityHub(
            buildVersion = "0.1.0+12",
            environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = false),
            clock = clock,
            monotonicClock = JvmMonotonicClock,
            uuidGenerator = UuidV7Generator(clock, Random(717)),
            diagnosticStorageGuard = guard,
            zipCodec = JvmDiagnosticZipCodec,
            telemetryBackend = blockingBackend,
            drainDispatcher = com.traverse.adapters.observability.DrainDispatcher { task ->
                Thread {
                    task()
                    drainFinishedLatch.countDown()
                }.start()
            },
        )

        hub.enableDiagnosticMode24h()
        hub.emit(
            LogRecord(
                channel = LogChannel.SDK_REC_WAL,
                eventName = "WAL_APPEND_ERR",
                level = LogLevel.WARN,
                statusCode = 7,
            ),
        )

        assertTrue(enteredNetworkLatch.await(5, java.util.concurrent.TimeUnit.SECONDS), "Consumer did not enter remote backend call")
        // Rider disables Diagnostic Mode while consumer is blocked in network call
        hub.disableDiagnosticMode()
        disableFinishedLatch.countDown()
        assertTrue(drainFinishedLatch.await(5, java.util.concurrent.TimeUnit.SECONDS), "Consumer drain did not finish")

        val lingeringJsonl = fs.listDiagnosticFiles().filter { it.name.endsWith(".jsonl") }
        assertTrue(
            lingeringJsonl.isEmpty(),
            "Disabled Production Diagnostic Mode must leave 0 JSONL files on disk after in-flight drain completes, found $lingeringJsonl",
        )
    }

    @Test
    fun blackBoxRecoveryFiltersThroughTwoEchelonFirewallExportsToZipAndProtectsFileDuringRotation() {
        val fs = com.traverse.adapters.observability.InMemoryDiagnosticFileSystem(
            simulatedFreeSpaceBytes = 500L * 1024L * 1024L,
        )
        // Seed active blackbox.bin (1 MiB) in TraVerseDiagnostics and verify rotation counts its size without deleting it.
        fs.writeFile(DiagnosticStorageGuard.BLACKBOX_FILE_NAME, ByteArray(1_052_672))
        val guard = DiagnosticStorageGuard(
            fileSystem = fs,
            maxDiagnosticBytes = 2L * 1024L * 1024L,
            walSafetyReserveBytes = 150L * 1024L * 1024L,
        )
        assertTrue(guard.writeSafely("traverse-log-0000.jsonl", ByteArray(600_000) { 0x41 }))
        assertTrue(guard.writeSafely("traverse-log-0001.jsonl", ByteArray(600_000) { 0x42 }))
        assertTrue(
            fs.readFile(DiagnosticStorageGuard.BLACKBOX_FILE_NAME) != null,
            "Active blackbox.bin must never be evicted during JSONL rotation",
        )
        assertTrue(
            fs.listDiagnosticFiles().sumOf { it.sizeBytes } <= 2L * 1024L * 1024L,
            "Combined diagnostics including blackbox.bin must stay within cap",
        )

        val unpacked = com.traverse.adapters.observability.NativeFlightRecorderBridge.unpackBlackBoxStatus(
            longArrayOf(1L, 0L, 12L, 0L, 3L, 1L, 4L, 1_052_672L, 4_096L),
        )
        assertTrue(unpacked.active && !unpacked.fallbackToRam)
        assertEquals(12L, unpacked.writtenSlots)
        assertEquals(3L, unpacked.recoveredCount)
        assertEquals(1L, unpacked.corruptSlotsSkipped)
        assertEquals(4L, unpacked.sessionGen)
        assertEquals(4_096, unpacked.slotCount)

        var configuredPath: String? = null
        val recoveredQueue = java.util.ArrayDeque<com.traverse.adapters.observability.NativeFlightRecorderRecord>().apply {
            // Deliberately out of mono_ns order, mixed with an INFO record (must be ignored) and GEO/PHI/PATH canaries.
            addLast(
                com.traverse.adapters.observability.NativeFlightRecorderRecord(
                    channelWireName = LogChannel.SDK_REC_WAL.wireName,
                    eventName = "WAL_OPEN",
                    levelCode = LogLevel.INFO.code,
                    statusCode = 0,
                    tidHash = 1L,
                    monoNs = 1_000L,
                    dictVersion = 1,
                    droppedCount = 0L,
                ),
            )
            addLast(
                com.traverse.adapters.observability.NativeFlightRecorderRecord(
                    channelWireName = LogChannel.CORE_STORAGE_HK.wireName,
                    eventName = "HK_READ_DEFERRED",
                    levelCode = LogLevel.WARN.code,
                    statusCode = 6,
                    tidHash = 2L,
                    monoNs = 5_000L,
                    dictVersion = 1,
                    droppedCount = 0L,
                    kvs = listOf(
                        LogKv("status_code", KvValue.I64(6L), com.traverse.adapters.observability.KvSensitivity.NONE),
                        LogKv("heart_rate", KvValue.I64(172L), com.traverse.adapters.observability.KvSensitivity.PHI),
                        LogKv("workout_count", KvValue.I64(88_999L), com.traverse.adapters.observability.KvSensitivity.NONE),
                    ),
                ),
            )
            addLast(
                com.traverse.adapters.observability.NativeFlightRecorderRecord(
                    channelWireName = LogChannel.SDK_REC_WAL.wireName,
                    eventName = "WAL_CORRUPT_TAIL",
                    levelCode = LogLevel.ERROR.code,
                    statusCode = 4,
                    tidHash = 3L,
                    monoNs = 2_000L,
                    dictVersion = 1,
                    droppedCount = 0L,
                    kvs = listOf(
                        LogKv("trunc_bytes", KvValue.U64(12uL), com.traverse.adapters.observability.KvSensitivity.NONE),
                        LogKv("lat_deg", KvValue.F64(52.516275), com.traverse.adapters.observability.KvSensitivity.GEO),
                        LogKv("path_hash", KvValue.U64(999_888uL), com.traverse.adapters.observability.KvSensitivity.PATH),
                    ),
                ),
            )
        }

        val fakeNativePort = object : com.traverse.adapters.observability.NativeFlightRecorderPort {
            override fun drainBatch(maxRecords: Int) = emptyList<com.traverse.adapters.observability.NativeFlightRecorderRecord>()
            override fun totalDroppedCount(): Long = 0L
            override fun setChannelMinLevel(channelWireName: String, level: LogLevel) = Unit
            override fun configureBlackBox(filePath: String, slotCount: Int, allowSmallForTests: Boolean): Boolean {
                configuredPath = filePath
                return true
            }
            override fun blackBoxStatus(): com.traverse.adapters.observability.BlackBoxStatus = unpacked
            override fun drainRecoveredBlackBoxBatch(maxRecords: Int): List<com.traverse.adapters.observability.NativeFlightRecorderRecord> {
                val out = ArrayList<com.traverse.adapters.observability.NativeFlightRecorderRecord>()
                repeat(minOf(maxRecords, recoveredQueue.size)) {
                    out.add(recoveredQueue.removeFirst())
                }
                return out
            }
        }

        val clock = Clock { 1_770_000_000_000L }
        val hub = ObservabilityHub(
            buildVersion = "0.1.0+91",
            environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = false) { RuntimeEnvironment.PRODUCTION },
            clock = clock,
            monotonicClock = JvmMonotonicClock,
            uuidGenerator = UuidV7Generator(clock, Random(91)),
            diagnosticStorageGuard = guard,
            zipCodec = JvmDiagnosticZipCodec,
            nativeBridge = fakeNativePort,
            drainDispatcher = com.traverse.adapters.observability.DrainDispatcher {},
            blackBoxFilePath = "/tmp/synthetic/TraVerseDiagnostics/blackbox.bin",
        )

        assertEquals("/tmp/synthetic/TraVerseDiagnostics/blackbox.bin", configuredPath)
        assertEquals(unpacked, hub.blackBoxStatus())

        val recovered = hub.recoveredBlackBoxJsonlRecords()
        assertEquals(2, recovered.size, "Only WARN+ recovered records should be ingested (INFO dropped)")
        assertEquals("WAL_CORRUPT_TAIL", recovered[0].ev)
        assertEquals(2_000L, recovered[0].monoNs)
        assertEquals("HK_READ_DEFERRED", recovered[1].ev)
        assertEquals(5_000L, recovered[1].monoNs)
        assertEquals(setOf("status_code"), recovered[1].kv.keys, "Apple 5.1.3(i): HK allows strictly status_code")

        val bundle = hub.exportDiagnosticZip(persistToDisk = false)
        val entries = readZipEntries(bundle.zipBytes)
        val manifest = entries.getValue(DiagnosticZipExporter.ENTRY_MANIFEST).decodeToString()
        val logs = entries.getValue(DiagnosticZipExporter.ENTRY_LOGS).decodeToString()
        assertTrue(manifest.contains("\"blackbox_active\":true"), manifest)
        assertTrue(manifest.contains("\"blackbox_recovered_count\":3"), manifest)
        assertTrue(manifest.contains("\"blackbox_corrupt_slots_skipped\":1"), manifest)
        assertTrue(logs.contains("\"ev\":\"WAL_CORRUPT_TAIL\""), logs)
        assertTrue(logs.contains("\"ev\":\"HK_READ_DEFERRED\""), logs)
        assertFalse(logs.contains("WAL_OPEN"), logs)
        assertFalse(logs.contains("52.516275"), logs)
        assertFalse(logs.contains("heart_rate"), logs)
        assertFalse(logs.contains("88999"), logs)
        assertFalse(logs.contains("path_hash"), logs)
    }

    @Test
    fun walReserveBreachUnmapsBlackBoxStrictlyBeforeUnlinkingFile() {
        val events = ArrayList<String>()
        val backingFs = com.traverse.adapters.observability.InMemoryDiagnosticFileSystem(
            simulatedFreeSpaceBytes = 500L * 1024L * 1024L,
        )
        backingFs.writeFile(DiagnosticStorageGuard.BLACKBOX_FILE_NAME, ByteArray(1_052_672))
        val spyFs = object : com.traverse.adapters.observability.DiagnosticFileSystem by backingFs {
            override fun deleteFile(name: String): Boolean {
                events.add("delete:$name")
                return backingFs.deleteFile(name)
            }
        }
        val guard = DiagnosticStorageGuard(
            fileSystem = spyFs,
            maxDiagnosticBytes = 20L * 1024L * 1024L,
            walSafetyReserveBytes = 150L * 1024L * 1024L,
        )
        var evicted = false
        val nativePort = object : com.traverse.adapters.observability.NativeFlightRecorderPort {
            override fun drainBatch(maxRecords: Int) = emptyList<com.traverse.adapters.observability.NativeFlightRecorderRecord>()
            override fun totalDroppedCount(): Long = 0L
            override fun setChannelMinLevel(channelWireName: String, level: LogLevel) = Unit
            override fun configureBlackBox(filePath: String, slotCount: Int, allowSmallForTests: Boolean): Boolean = true
            override fun evictBlackBoxForLowDisk() {
                evicted = true
                events.add("evict:blackbox")
            }
            override fun blackBoxStatus() = com.traverse.adapters.observability.BlackBoxStatus(
                active = !evicted,
                fallbackToRam = evicted,
            )
        }
        val clock = Clock { 1_770_000_000_000L }
        val hub = ObservabilityHub(
            buildVersion = "0.1.0+91",
            environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = false),
            clock = clock,
            monotonicClock = JvmMonotonicClock,
            uuidGenerator = UuidV7Generator(clock, Random(91)),
            diagnosticStorageGuard = guard,
            zipCodec = JvmDiagnosticZipCodec,
            nativeBridge = nativePort,
            drainDispatcher = com.traverse.adapters.observability.DrainDispatcher {},
            blackBoxFilePath = "/tmp/synthetic/TraVerseDiagnostics/blackbox.bin",
        )
        assertTrue(hub.blackBoxStatus().active)

        // Drop free space below 150 MiB WAL reserve -> writeSafely must evict/unmap BEFORE unlinking blackbox.bin.
        backingFs.simulatedFreeSpaceBytes = 100L * 1024L * 1024L
        assertFalse(guard.writeSafely("traverse-log-0000.jsonl", ByteArray(4_096)))
        assertTrue(evicted)
        assertFalse(hub.blackBoxStatus().active)
        assertTrue(hub.blackBoxStatus().fallbackToRam)
        assertEquals(listOf("evict:blackbox", "delete:blackbox.bin"), events)
        assertTrue(backingFs.readFile(DiagnosticStorageGuard.BLACKBOX_FILE_NAME) == null)
    }

    private fun readZipEntries(zipBytes: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                out[entry.name] = zis.readBytes()
                zis.closeEntry()
            }
        }
        return out
    }
}
