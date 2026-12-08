package com.traverse.app.observability

import com.traverse.adapters.observability.DiagnosticStorageGuard
import com.traverse.adapters.observability.InMemoryDiagnosticFileSystem
import com.traverse.adapters.observability.JvmDiagnosticZipCodec
import com.traverse.adapters.observability.JvmMonotonicClock
import com.traverse.adapters.observability.KvValue
import com.traverse.adapters.observability.LogChannel
import com.traverse.adapters.observability.ObservabilityHub
import com.traverse.adapters.observability.RuntimeEnvironment
import com.traverse.adapters.observability.RuntimeEnvironmentResolver
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AndroidObservabilityTest {
    @Test
    fun exitInfoCollectorEmitsStrictlyNumericOemKillMetadata() {
        val clock = Clock { 1_770_000_000_000L }
        val fs = InMemoryDiagnosticFileSystem()
        val hub = ObservabilityHub(
            buildVersion = "0.1.0+7",
            environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = false),
            clock = clock,
            monotonicClock = JvmMonotonicClock,
            uuidGenerator = UuidV7Generator(clock, Random(19)),
            diagnosticStorageGuard = DiagnosticStorageGuard(fs),
            zipCodec = JvmDiagnosticZipCodec,
        )

        val collector = AndroidApplicationExitInfoCollector(
            exitSource = {
                listOf(
                    ProcessExitRecord(
                        reason = 3,
                        subreason = 19,
                        importance = 125,
                        pssKb = 65_536L,
                        rssKb = 98_304L,
                    ),
                )
            },
            activeWalChecker = { true },
        )

        val summaries = collector.collectAndRecord(hub)
        hub.drainNow()
        assertEquals(1, summaries.size)
        assertEquals(3, summaries.single().reason)
        assertTrue(summaries.single().activeWalFound)

        val rec = hub.retainedJsonlRecords().single()
        assertEquals(LogChannel.APP_ANDROID_EXITINFO.wireName, rec.ch)
        assertEquals("PREV_PROCESS_EXIT", rec.ev)
        assertEquals(KvValue.I64(3L), rec.kv["exit_reason"])
        assertEquals(KvValue.I64(19L), rec.kv["exit_subreason"])
        assertEquals(KvValue.I64(125L), rec.kv["importance"])
        assertEquals(KvValue.Bool(true), rec.kv["active_wal_found"])

        val bundle = hub.exportDiagnosticZip()
        val entries = LinkedHashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(bundle.zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entries[entry.name] = zis.readBytes().decodeToString()
                zis.closeEntry()
            }
        }
        assertTrue("exit_info.json" in entries)
        assertTrue(entries.getValue("exit_info.json").contains("\"active_wal_found\":true"))
        assertFalse(entries.keys.any { it.endsWith(".sqlite") })
    }

    @Test
    fun installSourceDetectorResolvesBetaPlayAndFailsSafelyToProduction() {
        val betaTrack = AndroidInstallSourceDetector {
            InstallSourceMetadata(
                installingPackageName = AndroidInstallSourceDetector.GOOGLE_PLAY_INSTALLER,
                initiatingPackageName = AndroidInstallSourceDetector.GOOGLE_PLAY_INSTALLER,
                isBetaTrackHint = true,
            )
        }
        assertEquals(RuntimeEnvironment.TESTFLIGHT_BETA, betaTrack.detect())

        val appDist = AndroidInstallSourceDetector {
            InstallSourceMetadata(
                installingPackageName = "com.google.android.apps.internal.appdistribution",
                initiatingPackageName = null,
            )
        }
        assertEquals(RuntimeEnvironment.TESTFLIGHT_BETA, appDist.detect())

        val playProd = AndroidInstallSourceDetector {
            InstallSourceMetadata(
                installingPackageName = AndroidInstallSourceDetector.GOOGLE_PLAY_INSTALLER,
                initiatingPackageName = AndroidInstallSourceDetector.GOOGLE_PLAY_INSTALLER,
            )
        }
        assertEquals(RuntimeEnvironment.PRODUCTION, playProd.detect())

        val unknownOrThrowing = AndroidInstallSourceDetector { error("PackageManager unavailable") }
        assertEquals(RuntimeEnvironment.PRODUCTION, unknownOrThrowing.detect())
    }

    @Test
    fun diskBackedSentryEuTransportSendsWireEnvelopeAndFlushesPersistedSpoolRespectingOptOutAndActiveRide() {
        val postedRequests = ArrayList<Triple<String, String, String>>()
        var networkOnline = true
        val fs = InMemoryDiagnosticFileSystem()
        val guard = DiagnosticStorageGuard(fs)
        val euDsn = "https://publickey@o123456.ingest.de.sentry.io/42"
        val transport = com.traverse.adapters.observability.JvmDiskBackedSentryEuTransport(
            dsn = euDsn,
            storageGuard = guard,
            httpPoster = com.traverse.adapters.observability.SentryEuHttpPoster { url, auth, contentType, wireBody ->
                assertTrue(auth.contains("sentry_key=publickey"))
                assertEquals("application/x-sentry-envelope", contentType)
                if (!networkOnline) return@SentryEuHttpPoster false
                postedRequests.add(Triple(url, contentType, wireBody))
                true
            },
        )
        val adapter = com.traverse.adapters.observability.SentryEuAllowlistAdapter(
            options = com.traverse.adapters.observability.SentryEuOptions(
                dsn = euDsn,
                environment = RuntimeEnvironment.PRODUCTION,
                releaseBuild = "0.1.0+7-release",
            ),
            firewall = com.traverse.adapters.observability.AllowlistPrivacyFirewall(),
            transport = transport,
        )

        // 1. Online non-fatal sends 3-line wire-compatible Sentry Envelope with exact byte length
        assertTrue(
            adapter.captureEvent(
                com.traverse.adapters.observability.LogRecord(
                    channel = LogChannel.APP_ANDROID_EXITINFO,
                    eventName = "PREV_PROCESS_EXIT",
                    level = com.traverse.adapters.observability.LogLevel.WARN,
                    statusCode = 3,
                    kvs = listOf(
                        com.traverse.adapters.observability.LogKv("exit_reason", KvValue.I64(3L)),
                        com.traverse.adapters.observability.LogKv("active_wal_found", KvValue.Bool(true)),
                    ),
                ),
            ),
        )
        assertEquals(1, postedRequests.size)
        assertEquals("https://o123456.ingest.de.sentry.io/api/42/envelope/", postedRequests[0].first)
        assertEquals("application/x-sentry-envelope", postedRequests[0].second)
        val wireLines = postedRequests[0].third.trimEnd('\n').split('\n')
        assertEquals(3, wireLines.size, "Expected 3-line Sentry Envelope")
        assertTrue(wireLines[0].contains("\"dsn\":\"$euDsn\""), wireLines[0])
        assertTrue(wireLines[1].contains("\"type\":\"event\""), wireLines[1])
        assertTrue(wireLines[1].contains("\"length\":${wireLines[2].encodeToByteArray().size}"), wireLines[1])
        assertTrue(wireLines[2].contains("\"event\":\"PREV_PROCESS_EXIT\""), wireLines[2])

        // 2. Offline non-fatal + fatal crash spool to disk as .envelope files
        networkOnline = false
        assertTrue(
            adapter.captureEvent(
                com.traverse.adapters.observability.LogRecord(
                    channel = LogChannel.SDK_REC_WAL,
                    eventName = "WAL_APPEND_ERR",
                    level = com.traverse.adapters.observability.LogLevel.ERROR,
                    statusCode = 5,
                ),
            ),
        )
        assertTrue(
            adapter.captureUnhandledException(
                throwable = RuntimeException("secret /data/user/0/home.fit"),
                channel = LogChannel.APP_ANDROID_LIFECYCLE,
                monoNs = 55_000L,
                isFatal = true,
            ),
        )
        val spooledBeforeFlush = fs.listDiagnosticFiles().filter { it.name.endsWith(".envelope") }
        assertEquals(2, spooledBeforeFlush.size, "Both offline non-fatal and fatal must be spooled on disk")

        // 3. Recovery respects opt-out and active Ride (0 uploads & files preserved on disk)
        networkOnline = true
        adapter.setRiderOptOut(true)
        assertEquals(0, adapter.flushDeferredNonFatals())
        assertEquals(2, fs.listDiagnosticFiles().count { it.name.endsWith(".envelope") })

        adapter.setRiderOptOut(false)
        adapter.setRideActive(true)
        assertEquals(0, adapter.flushDeferredNonFatals())
        assertEquals(2, fs.listDiagnosticFiles().count { it.name.endsWith(".envelope") })

        // 4. Ending the ride is non-blocking; explicit consumer flush delivers persisted fatal & offline envelopes and deletes strictly after 2xx
        adapter.setRideActive(false)
        assertEquals(2, adapter.flushDeferredNonFatals())
        assertEquals(0, fs.listDiagnosticFiles().count { it.name.endsWith(".envelope") })
        assertEquals(3, postedRequests.size)
        assertEquals(0, adapter.flushDeferredNonFatals())
        val fatalWire = postedRequests.first { it.third.contains("\"level\":\"fatal\"") }.third
        assertTrue(fatalWire.contains("\"level\":\"fatal\""), fatalWire)
        assertTrue(fatalWire.contains("\"type\":\"RuntimeException\""), fatalWire)
        assertTrue(fatalWire.contains("\"stacktrace\":{\"frames\":["), fatalWire)
        assertTrue(fatalWire.contains("\"filename\":\"AndroidObservabilityTest.kt\""), fatalWire)
        assertTrue(fatalWire.contains("\"in_app\":true"), fatalWire)
        assertFalse(fatalWire.contains("home.fit"), fatalWire)
    }

    @Test
    fun androidManifestDeclaresInternetPermissionForProductionEuTelemetry() {
        val candidates = listOf(
            java.io.File("src/main/AndroidManifest.xml"),
            java.io.File("apps/android/src/main/AndroidManifest.xml"),
        )
        val manifest = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate AndroidManifest.xml from ${java.io.File(".").absolutePath}")
        val xml = manifest.readText()
        assertTrue(
            xml.contains("android.permission.INTERNET"),
            "AndroidManifest.xml must declare android.permission.INTERNET for production EU Sentry transport",
        )
    }

    @Test
    fun androidUnhandledExceptionIsRetainedInLocalJsonlAndDiagnosticZipInDebugMode() {
        val clock = Clock { 1_770_000_000_000L }
        val fs = InMemoryDiagnosticFileSystem()
        val hub = ObservabilityHub(
            buildVersion = "0.1.0+7",
            environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = true),
            clock = clock,
            monotonicClock = JvmMonotonicClock,
            uuidGenerator = UuidV7Generator(clock, Random(88)),
            diagnosticStorageGuard = DiagnosticStorageGuard(fs),
            zipCodec = JvmDiagnosticZipCodec,
        )

        hub.captureUnhandledException(
            throwable = IllegalStateException("secret /data/user/0/com.traverse/home.fit 52.516275,13.377704"),
            channel = LogChannel.APP_ANDROID_LIFECYCLE,
            isFatal = true,
        )
        hub.drainNow()

        val retained = hub.retainedJsonlRecords()
        assertEquals(1, retained.size, "APP_ANDROID_LIFECYCLE KMP_UNHANDLED_EXCEPTION must pass local allowlist")
        assertEquals(LogChannel.APP_ANDROID_LIFECYCLE.wireName, retained.single().ch)
        assertEquals("KMP_UNHANDLED_EXCEPTION", retained.single().ev)
        assertEquals(KvValue.Bool(true), retained.single().kv["fatal"])

        val diskJsonlFiles = fs.listDiagnosticFiles().filter { it.name.endsWith(".jsonl") }
        assertTrue(diskJsonlFiles.isNotEmpty(), "Debug build must persist Android unhandled exception record to local JSONL")
        val diskText = fs.readFile(diskJsonlFiles.first().name)!!.decodeToString()
        assertTrue(diskText.contains("\"ch\":\"app.android.lifecycle\""), diskText)
        assertTrue(diskText.contains("\"ev\":\"KMP_UNHANDLED_EXCEPTION\""), diskText)
        assertFalse(diskText.contains("home.fit"), diskText)
        assertFalse(diskText.contains("52.516"), diskText)

        val bundle = hub.exportDiagnosticZip()
        val entries = LinkedHashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(bundle.zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entries[entry.name] = zis.readBytes().decodeToString()
                zis.closeEntry()
            }
        }
        val zipLogs = entries.getValue(com.traverse.adapters.observability.DiagnosticZipExporter.ENTRY_LOGS)
        assertTrue(zipLogs.contains("\"ch\":\"app.android.lifecycle\""), zipLogs)
        assertTrue(zipLogs.contains("\"ev\":\"KMP_UNHANDLED_EXCEPTION\""), zipLogs)
        assertFalse(zipLogs.contains("home.fit"), zipLogs)
    }

    @Test
    fun recoveredSpoolRespectsMaxTenNonFatalPerLaunchCapWhileDeliveringFatalsUnbounded() {
        val fs = InMemoryDiagnosticFileSystem()
        val guard = DiagnosticStorageGuard(fs)
        val euDsn = "https://publickey@o123456.ingest.de.sentry.io/42"

        // Pre-seed 15 offline non-fatal envelopes and 2 fatal envelopes from prior offline launches
        val offlineTransport = com.traverse.adapters.observability.JvmDiskBackedSentryEuTransport(
            dsn = euDsn,
            storageGuard = guard,
            httpPoster = com.traverse.adapters.observability.SentryEuHttpPoster { _, _, _, _ -> false },
        )
        val baseEnvelope = com.traverse.adapters.observability.TelemetryEnvelope(
            channel = LogChannel.SDK_REC_WAL.wireName,
            eventName = "WAL_APPEND_ERR",
            level = com.traverse.adapters.observability.LogLevel.ERROR,
            isFatal = false,
            releaseBuild = "0.1.0+7-release",
            environment = "release",
            monoNs = 1_000L,
            kv = mapOf("status_code" to KvValue.I64(5L)),
        )
        repeat(15) { idx ->
            assertTrue(offlineTransport.sendEvent(baseEnvelope.copy(monoNs = 1_000L + idx)))
        }
        repeat(2) { idx ->
            assertTrue(
                offlineTransport.persistFatalEnvelopeToDisk(
                    baseEnvelope.copy(
                        eventName = "KMP_UNHANDLED_EXCEPTION",
                        level = com.traverse.adapters.observability.LogLevel.FATAL,
                        isFatal = true,
                        monoNs = 5_000L + idx,
                        exceptionSummary = "IllegalStateException",
                    ),
                ),
            )
        }
        assertEquals(17, fs.listDiagnosticFiles().count { it.name.endsWith(".envelope") })

        // New online launch: must deliver BOTH fatals + strictly <= 10 non-fatals, leaving 5 non-fatals spooled
        val postedBodies = ArrayList<String>()
        val onlineTransport = com.traverse.adapters.observability.JvmDiskBackedSentryEuTransport(
            dsn = euDsn,
            storageGuard = guard,
            httpPoster = com.traverse.adapters.observability.SentryEuHttpPoster { _, _, _, wire ->
                postedBodies.add(wire)
                true
            },
        )
        val adapter = com.traverse.adapters.observability.SentryEuAllowlistAdapter(
            options = com.traverse.adapters.observability.SentryEuOptions(
                dsn = euDsn,
                environment = RuntimeEnvironment.PRODUCTION,
                releaseBuild = "0.1.0+7-release",
            ),
            firewall = com.traverse.adapters.observability.AllowlistPrivacyFirewall(),
            transport = onlineTransport,
        )

        val flushed = adapter.flushDeferredNonFatals()
        assertEquals(12, flushed, "Expected 2 fatals + 10 capped non-fatals on online launch")
        assertEquals(12, postedBodies.size)
        assertEquals(2, postedBodies.count { it.contains("\"level\":\"fatal\"") })
        assertEquals(10, postedBodies.count { it.contains("\"level\":\"error\"") })
        assertEquals(5, fs.listDiagnosticFiles().count { it.name.startsWith("sentry-event-") })
        assertEquals(0, fs.listDiagnosticFiles().count { it.name.startsWith("sentry-fatal-") })

        // Additional non-fatals in the same launch MUST be rejected once launch cap (10) is reached
        assertFalse(
            adapter.captureEvent(
                com.traverse.adapters.observability.LogRecord(
                    channel = LogChannel.SDK_REC_WAL,
                    eventName = "WAL_APPEND_ERR",
                    level = com.traverse.adapters.observability.LogLevel.ERROR,
                    statusCode = 7,
                ),
            ),
        )
        assertEquals(0, adapter.flushDeferredNonFatals(), "No further non-fatals may flush after hitting 10/launch cap")

        // A new fatal crash MUST still persist and flush even after non-fatal cap is exhausted
        assertTrue(
            adapter.captureUnhandledException(
                throwable = RuntimeException("fatal after cap"),
                channel = LogChannel.APP_ANDROID_LIFECYCLE,
                monoNs = 99_000L,
                isFatal = true,
            ),
        )
        assertEquals(1, adapter.flushDeferredNonFatals(), "Fatal envelopes remain exempt from non-fatal launch cap")
        assertEquals(3, postedBodies.count { it.contains("\"level\":\"fatal\"") })
        assertEquals(10, postedBodies.count { it.contains("\"level\":\"error\"") })
    }

    @Test
    fun concurrentCaptureEventDuringSpoolRecoveryNeverExceedsTenNonFatalPerLaunch() {
        val fs = InMemoryDiagnosticFileSystem()
        val guard = DiagnosticStorageGuard(fs)
        val euDsn = "https://publickey@o123456.ingest.de.sentry.io/42"

        val offlineTransport = com.traverse.adapters.observability.JvmDiskBackedSentryEuTransport(
            dsn = euDsn,
            storageGuard = guard,
            httpPoster = com.traverse.adapters.observability.SentryEuHttpPoster { _, _, _, _ -> false },
        )
        val baseEnvelope = com.traverse.adapters.observability.TelemetryEnvelope(
            channel = LogChannel.SDK_REC_WAL.wireName,
            eventName = "WAL_APPEND_ERR",
            level = com.traverse.adapters.observability.LogLevel.ERROR,
            isFatal = false,
            releaseBuild = "0.1.0+7-release",
            environment = "release",
            monoNs = 1_000L,
            kv = mapOf("status_code" to KvValue.I64(5L)),
        )
        repeat(10) { idx ->
            assertTrue(offlineTransport.sendEvent(baseEnvelope.copy(monoNs = 1_000L + idx)))
        }

        val firstPostStartedLatch = java.util.concurrent.CountDownLatch(1)
        val concurrentCaptureAttemptedLatch = java.util.concurrent.CountDownLatch(1)
        val postedCount = java.util.concurrent.atomic.AtomicInteger(0)

        val onlineTransport = com.traverse.adapters.observability.JvmDiskBackedSentryEuTransport(
            dsn = euDsn,
            storageGuard = guard,
            httpPoster = com.traverse.adapters.observability.SentryEuHttpPoster { _, _, _, _ ->
                if (postedCount.incrementAndGet() == 1) {
                    firstPostStartedLatch.countDown()
                    concurrentCaptureAttemptedLatch.await(5, java.util.concurrent.TimeUnit.SECONDS)
                }
                true
            },
        )
        val adapter = com.traverse.adapters.observability.SentryEuAllowlistAdapter(
            options = com.traverse.adapters.observability.SentryEuOptions(
                dsn = euDsn,
                environment = RuntimeEnvironment.PRODUCTION,
                releaseBuild = "0.1.0+7-release",
            ),
            firewall = com.traverse.adapters.observability.AllowlistPrivacyFirewall(),
            transport = onlineTransport,
        )

        val flushThread = Thread {
            adapter.flushDeferredNonFatals()
        }
        val concurrentCaptureResult = java.util.concurrent.atomic.AtomicBoolean(true)
        val captureThread = Thread {
            assertTrue(firstPostStartedLatch.await(5, java.util.concurrent.TimeUnit.SECONDS))
            val accepted = adapter.captureEvent(
                com.traverse.adapters.observability.LogRecord(
                    channel = LogChannel.SDK_REC_WAL,
                    eventName = "WAL_APPEND_ERR",
                    level = com.traverse.adapters.observability.LogLevel.ERROR,
                    statusCode = 9,
                ),
            )
            concurrentCaptureResult.set(accepted)
            concurrentCaptureAttemptedLatch.countDown()
        }

        flushThread.start()
        captureThread.start()
        flushThread.join(5_000L)
        captureThread.join(5_000L)

        assertFalse(concurrentCaptureResult.get(), "Concurrent captureEvent during full-budget spool recovery must be rejected")
        assertEquals(10, postedCount.get(), "Total non-fatal deliveries must strictly stay <= 10/launch under concurrency")
    }

    @Test
    fun androidBackupRulesExcludeDiagnosticsDirectoryAndBlackBoxPathResolvesInsideIt() {
        val tempRoot = java.nio.file.Files.createTempDirectory("traverse-android-bb-path-").toFile()
        try {
            val paths = com.traverse.app.di.TraVerseStoragePaths(
                mainDbFile = java.io.File(java.io.File(tempRoot, "storage"), "main.sqlite"),
                healthKitDbFile = java.io.File(java.io.File(tempRoot, "healthkit"), "hk.sqlite"),
                cacheDbFile = java.io.File(java.io.File(tempRoot, "cache"), "unlocked_hexes.sqlite"),
                walDirectory = java.io.File(tempRoot, "wal"),
                diagnosticsDirectory = java.io.File(java.io.File(tempRoot, "no_backup"), "TraVerseDiagnostics"),
            )
            assertEquals("blackbox.bin", paths.blackBoxFile.name)
            assertEquals(paths.diagnosticsDirectory.canonicalFile, paths.blackBoxFile.parentFile?.canonicalFile)

            for (rel in listOf("src/main/res/xml/backup_rules.xml", "src/main/res/xml/data_extraction_rules.xml")) {
                val xmlFile = listOf(java.io.File(rel), java.io.File("apps/android/$rel")).firstOrNull { it.isFile }
                    ?: error("Missing $rel")
                val root = javax.xml.parsers.DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder().parse(xmlFile).documentElement
                val sections = if (root.tagName == "full-backup-content") listOf(root) else
                    listOf("cloud-backup", "device-transfer").map { root.getElementsByTagName(it).item(0) }
                for (section in sections) {
                    val rules = (0 until section.childNodes.length).map { section.childNodes.item(it) }
                        .filterIsInstance<org.w3c.dom.Element>()
                    val rule = rules.single()
                    assertEquals("include", rule.tagName)
                    assertEquals("file", rule.getAttribute("domain"))
                    assertEquals("storage/", rule.getAttribute("path"))
                }
            }

            val cmakeFile = listOf(
                java.io.File("src/main/cpp/CMakeLists.txt"),
                java.io.File("apps/android/src/main/cpp/CMakeLists.txt"),
            ).firstOrNull { it.isFile } ?: error("Missing apps/android/src/main/cpp/CMakeLists.txt")
            val cmake = cmakeFile.readText()
            assertTrue(cmake.contains("flight_recorder.cpp"), "Android unified native core must compile flight_recorder.cpp")
            assertTrue(cmake.contains("mmap_blackbox.cpp"), "Android unified native core must compile mmap_blackbox.cpp")
            assertTrue(
                cmake.contains("observability_jni_bridge.cpp"),
                "Android unified native core must compile observability_jni_bridge.cpp",
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
