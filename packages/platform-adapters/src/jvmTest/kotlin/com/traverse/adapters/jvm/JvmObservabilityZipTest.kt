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
