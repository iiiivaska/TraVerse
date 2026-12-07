package com.traverse.e2e

import com.traverse.adapters.nativebridge.NativeClipCircle
import com.traverse.adapters.nativebridge.NativeFogCellInput
import com.traverse.adapters.nativebridge.NativeFogViewport
import com.traverse.adapters.nativebridge.NativeGpsFix
import com.traverse.adapters.nativebridge.TvFogStatus
import com.traverse.adapters.nativebridge.TvRecStatus
import com.traverse.adapters.nativebridge.TvRouteStatus
import com.traverse.adapters.observability.AllowlistPrivacyFirewall
import com.traverse.adapters.observability.BlackBoxStatus
import com.traverse.adapters.observability.DiagnosticStorageGuard
import com.traverse.adapters.observability.DiagnosticZipExporter
import com.traverse.adapters.observability.DrainDispatcher
import com.traverse.adapters.observability.JvmDiagnosticFileSystem
import com.traverse.adapters.observability.JvmDiagnosticZipCodec
import com.traverse.adapters.observability.JvmDiskBackedSentryEuTransport
import com.traverse.adapters.observability.JvmMonotonicClock
import com.traverse.adapters.observability.KvSensitivity
import com.traverse.adapters.observability.KvValue
import com.traverse.adapters.observability.LogChannel
import com.traverse.adapters.observability.LogKv
import com.traverse.adapters.observability.LogLevel
import com.traverse.adapters.observability.LogRecord
import com.traverse.adapters.observability.NativeFlightRecorderBridge
import com.traverse.adapters.observability.ObservabilityHub
import com.traverse.adapters.observability.RuntimeEnvironment
import com.traverse.adapters.observability.RuntimeEnvironmentResolver
import com.traverse.adapters.observability.SentryEuAllowlistAdapter
import com.traverse.adapters.observability.SentryEuHttpPoster
import com.traverse.adapters.observability.SentryEuOptions
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.UuidV7Generator
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class E2E5NativeObservabilityL0ToGate9Test {

    private data class CapturedEnvelope(
        val url: String,
        val authHeader: String,
        val contentType: String,
        val wireBody: String,
    )

    @Test
    fun liveL0SdkCallsFlowThroughVyukovJniHubAllowlistToSentryEnvelopeZipAndInspectLogsWithZeroLeaks() {
        val bridge = JniTestBridge.instance
        assertTrue(NativeFlightRecorderBridge.monotonicBootNsNative() > 0L, "Native boot clock must be positive")
        assertTrue(NativeFlightRecorderBridge.dictVersionNative(1) >= 1, "rec log dict_v must be >= 1")
        assertTrue(NativeFlightRecorderBridge.dictVersionNative(2) >= 1, "route log dict_v must be >= 1")
        assertTrue(NativeFlightRecorderBridge.dictVersionNative(3) >= 1, "fog log dict_v must be >= 1")

        repeat(16) {
            if (NativeFlightRecorderBridge.drainBatch(256).isEmpty()) return@repeat
        }

        val tempRoot = Files.createTempDirectory("tv_e2e5_").toFile()
        try {
            val canaryDir = File(tempRoot, "$CANARY_PRIVACY_ZONE/$CANARY_REGION_PACK").apply { mkdirs() }
            val diagDir = File(tempRoot, "diagnostics").apply { mkdirs() }
            val clock = MutableClock(1_770_000_000_000L)
            val redactor = TraVerseRedactor()
            val firewall = AllowlistPrivacyFirewall(redactor)
            val storageGuard = DiagnosticStorageGuard(
                fileSystem = JvmDiagnosticFileSystem(diagDir),
                walSafetyReserveBytes = 0L,
            )

            val capturedEnvelopes = CopyOnWriteArrayList<CapturedEnvelope>()
            val euDsn = "https://e2e5canarykey@o89.ingest.de.sentry.io/89"
            val transport = JvmDiskBackedSentryEuTransport(
                dsn = euDsn,
                storageGuard = storageGuard,
                httpPoster = SentryEuHttpPoster { url, auth, contentType, wireBody ->
                    capturedEnvelopes.add(CapturedEnvelope(url, auth, contentType, wireBody))
                    true
                },
            )
            val sentryBackend = SentryEuAllowlistAdapter(
                options = SentryEuOptions(
                    dsn = euDsn,
                    environment = RuntimeEnvironment.PRODUCTION,
                    releaseBuild = "0.1.0+89-release",
                ),
                firewall = firewall,
                transport = transport,
            )
            val hub = ObservabilityHub(
                buildVersion = "0.1.0+89",
                environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = false) { RuntimeEnvironment.PRODUCTION },
                clock = clock,
                monotonicClock = JvmMonotonicClock,
                uuidGenerator = UuidV7Generator(clock, Random(89)),
                redactor = redactor,
                firewall = firewall,
                diagnosticStorageGuard = storageGuard,
                zipCodec = JvmDiagnosticZipCodec,
                telemetryBackend = sentryBackend,
                nativeBridge = NativeFlightRecorderBridge,
                drainDispatcher = DrainDispatcher {},
            )
            hub.enableDiagnosticMode24h()

            NativeFlightRecorderBridge.setChannelMinLevel(LogChannel.SDK_REC_WAL.wireName, LogLevel.DEBUG)
            NativeFlightRecorderBridge.setChannelMinLevel(LogChannel.SDK_REC_CLIP.wireName, LogLevel.DEBUG)
            NativeFlightRecorderBridge.setChannelMinLevel(LogChannel.SDK_ROUTE_ACTOR.wireName, LogLevel.DEBUG)
            NativeFlightRecorderBridge.setChannelMinLevel(LogChannel.SDK_FOG_PREP.wireName, LogLevel.DEBUG)

            val walFile = File(canaryDir, CANARY_WAL_NAME)
            val walHandle = bridge.recording.openWal(walFile.absolutePath)
            assertTrue(walHandle > 0L, "Failed to open native WAL at ${walFile.absolutePath}")
            try {
                assertEquals(
                    TvRecStatus.OK,
                    bridge.recording.appendFix(
                        walHandle,
                        NativeGpsFix(
                            timestampMs = 1_770_000_000_000L,
                            latDeg = CANARY_LAT,
                            lonDeg = CANARY_LON,
                            altitudeM = 36f,
                            horizontalAccuracyM = 4f,
                            speedMps = 6.5f,
                            segmentIndex = 0,
                        ),
                    ),
                )
                assertEquals(
                    TvRecStatus.OK,
                    bridge.recording.appendFix(
                        walHandle,
                        NativeGpsFix(
                            timestampMs = 1_770_000_001_000L,
                            latDeg = CANARY_LAT + 0.0005,
                            lonDeg = CANARY_LON + 0.0005,
                            altitudeM = 36.5f,
                            horizontalAccuracyM = 4f,
                            speedMps = 6.8f,
                            segmentIndex = 0,
                        ),
                    ),
                )
            } finally {
                assertEquals(TvRecStatus.OK, bridge.recording.closeWal(walHandle))
            }

            walFile.appendBytes(byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0x42))
            val recovered = bridge.recording.recoverWal(walFile.absolutePath, gapBreakMs = 60_000L)
            assertEquals(TvRecStatus.OK, recovered.status)
            assertEquals(2, recovered.fixes.size)

            val clipPoints = (0..18).map { i ->
                NativeGpsFix(
                    timestampMs = 1_770_000_010_000L + i * 5_000L,
                    latDeg = 52.5050 + (i / 18.0) * 0.0220,
                    lonDeg = CANARY_LON,
                    altitudeM = 35f,
                    horizontalAccuracyM = 4f,
                    speedMps = 6.0f,
                    segmentIndex = 0,
                )
            }
            val clipped = bridge.recording.clipCircles(
                points = clipPoints,
                circles = listOf(NativeClipCircle(CANARY_LAT, CANARY_LON, 400.0)),
                minTrimMeters = 50.0,
                maxTrimMeters = 150.0,
                seed = 8901L,
            )
            assertEquals(TvRecStatus.OK, clipped.status)
            assertTrue(clipped.segmentCount >= 1)

            val missingTar = File(canaryDir, CANARY_MISSING_TAR_NAME)
            assertEquals(0L, bridge.routing.openActor(missingTar.absolutePath))

            val validTar = File(canaryDir, "berlin_tiles.tar")
            SyntheticTarBuilder.writeCrossBorderBerlinTilesTar(validTar)
            val actorHandle = bridge.routing.openActor(validTar.absolutePath)
            assertTrue(actorHandle > 0L, "Failed to open native routing actor")
            try {
                val routeResp = bridge.routing.route(
                    actorHandle = actorHandle,
                    waypoints = listOf(
                        GeoCoordinate(52.49000, 13.35010),
                        GeoCoordinate(CANARY_LAT, CANARY_LON),
                    ),
                    searchCutoffMeters = 500.0,
                    stepsFactor = 1.0,
                )
                assertEquals(TvRouteStatus.OK, routeResp.status)
            } finally {
                bridge.routing.closeActor(actorHandle)
            }

            val fogHandle = bridge.fogPrep.create()
            assertTrue(fogHandle > 0L, "Failed to create native fog-prep handle")
            try {
                assertEquals(
                    TvFogStatus.OK,
                    bridge.fogPrep.setExploredCells(
                        fogHandle,
                        listOf(
                            NativeFogCellInput(
                                cellId = CANARY_H3_RAW,
                                parentBucketId = 0x871f1d488ffffffL,
                                centerLat = CANARY_LAT,
                                centerLon = CANARY_LON,
                                radiusMeters = 76f,
                            ),
                        ),
                    ),
                )
                val fogGeom = bridge.fogPrep.prepareSync(
                    fogHandle,
                    NativeFogViewport(
                        minLat = 52.500,
                        maxLat = 52.530,
                        minLon = 13.340,
                        maxLon = 13.400,
                        zoom = 14.0,
                        pitchDeg = 0f,
                        padRatio = 0.10f,
                        generationId = 1L,
                    ),
                )
                assertEquals(TvFogStatus.OK, fogGeom.status)
                assertEquals(1, fogGeom.culledCellCount)
            } finally {
                bridge.fogPrep.destroy(fogHandle)
            }

            // INVARIANT: Apple 5.1.3(i) — core.storage.hk must allow strictly numeric status_code with 0 PHI leakage.
            hub.emit(
                LogRecord(
                    channel = LogChannel.CORE_STORAGE_HK,
                    eventName = "HK_READ_DEFERRED",
                    level = LogLevel.WARN,
                    statusCode = 7,
                    kvs = listOf(
                        LogKv("status_code", KvValue.I64(7L), KvSensitivity.NONE),
                        LogKv("heart_rate", KvValue.I64(168L), KvSensitivity.PHI),
                        LogKv("workout_count", KvValue.I64(42_195L), KvSensitivity.NONE),
                    ),
                    freeTextNote = "HKWorkout heart_rate=168 workout_count=42195",
                ),
            )

            var totalDrained = 0
            repeat(8) {
                val n = hub.drainNow()
                totalDrained += n
                if (n == 0) return@repeat
            }
            assertTrue(totalDrained > 0, "Expected live L0 records drained via JNI into ObservabilityHub")
            hub.flushPendingRemoteEnvelopes()

            val nativeStats = assertNotNull(NativeFlightRecorderBridge.getStatsNative())
            assertTrue(nativeStats[0] > 0L, "Native enqueued_count must be > 0")
            assertTrue(nativeStats[1] > 0L, "Native drained_count must be > 0")

            val retained = hub.retainedJsonlRecords()
            val byKey = retained.associateBy { it.ch to it.ev }
            val requiredEvents = listOf(
                LogChannel.SDK_REC_WAL.wireName to "WAL_OPEN",
                LogChannel.SDK_REC_WAL.wireName to "WAL_CORRUPT_TAIL",
                LogChannel.SDK_REC_WAL.wireName to "WAL_CLOSE",
                LogChannel.SDK_REC_CLIP.wireName to "CLIP_APPLIED",
                LogChannel.SDK_ROUTE_ACTOR.wireName to "ACTOR_OPEN_ERR",
                LogChannel.SDK_ROUTE_ACTOR.wireName to "ACTOR_OPEN",
                LogChannel.SDK_ROUTE_ACTOR.wireName to "ROUTE_OK",
                LogChannel.SDK_ROUTE_ACTOR.wireName to "ACTOR_CLOSE",
                LogChannel.SDK_FOG_PREP.wireName to "PREP_CREATE",
                LogChannel.SDK_FOG_PREP.wireName to "DATASET_CELLS",
                LogChannel.SDK_FOG_PREP.wireName to "PREP_FRAME",
                LogChannel.SDK_FOG_PREP.wireName to "PREP_DESTROY",
                LogChannel.CORE_STORAGE_HK.wireName to "HK_READ_DEFERRED",
            )
            for (expected in requiredEvents) {
                val rec = byKey[expected]
                assertNotNull(rec, "Missing live L0 event $expected in retained JSONL (got: ${byKey.keys})")
                assertTrue(rec.monoNs > 0L, "Expected mono_ns > 0 for $expected")
                assertTrue(rec.dictV >= 1, "Expected dict_v >= 1 for $expected")
            }

            val walCorrupt = byKey.getValue(LogChannel.SDK_REC_WAL.wireName to "WAL_CORRUPT_TAIL")
            assertEquals(KvValue.U64(3uL), walCorrupt.kv["trunc_bytes"])
            assertEquals(KvValue.U64(2uL), walCorrupt.kv["fix_count"])
            assertFalse("path_hash" in walCorrupt.kv, "PATH key path_hash must be structurally dropped")

            val clipEv = byKey.getValue(LogChannel.SDK_REC_CLIP.wireName to "CLIP_APPLIED")
            assertEquals(KvValue.U64(1uL), clipEv.kv["circle_count"])
            assertFalse("trim_m" in clipEv.kv, "GEO key trim_m must be structurally dropped")

            val routeOk = byKey.getValue(LogChannel.SDK_ROUTE_ACTOR.wireName to "ROUTE_OK")
            assertFalse("distance_m" in routeOk.kv, "GEO key distance_m must be structurally dropped")
            assertFalse("snap_m" in routeOk.kv, "GEO key snap_m must be structurally dropped")

            val prepFrame = byKey.getValue(LogChannel.SDK_FOG_PREP.wireName to "PREP_FRAME")
            assertEquals(KvValue.U64(1uL), prepFrame.kv["cell_count"])
            assertFalse("zoom" in prepFrame.kv, "GEO key zoom must be structurally dropped")
            assertFalse("anchor_x" in prepFrame.kv, "GEO key anchor_x must be structurally dropped")

            val hkEv = byKey.getValue(LogChannel.CORE_STORAGE_HK.wireName to "HK_READ_DEFERRED")
            assertEquals(setOf("status_code"), hkEv.kv.keys, "Apple 5.1.3(i): core.storage.hk must allow strictly status_code")
            assertEquals(KvValue.I64(7L), hkEv.kv["status_code"])

            assertTrue(capturedEnvelopes.size >= 2, "Expected >= 2 Sentry EU envelopes (WAL_CORRUPT_TAIL + ACTOR_OPEN_ERR), got ${capturedEnvelopes.size}")
            for (env in capturedEnvelopes) {
                assertEquals("https://o89.ingest.de.sentry.io/api/89/envelope/", env.url)
                assertEquals(JvmDiskBackedSentryEuTransport.CONTENT_TYPE_SENTRY_ENVELOPE, env.contentType)
                val lines = env.wireBody.trimEnd('\n').split('\n')
                assertEquals(3, lines.size, "Sentry envelope must be 3 lines: ${env.wireBody}")
                val payloadBytes = lines[2].encodeToByteArray().size
                assertTrue(lines[1].contains("\"length\":$payloadBytes"), "Envelope item length mismatch: ${lines[1]}")
            }
            val combinedEnvelopes = capturedEnvelopes.joinToString("\n") { it.wireBody }
            assertTrue(combinedEnvelopes.contains("\"event\":\"WAL_CORRUPT_TAIL\""), combinedEnvelopes)
            assertTrue(combinedEnvelopes.contains("\"event\":\"ACTOR_OPEN_ERR\""), combinedEnvelopes)

            val bundle = hub.exportDiagnosticZip(persistToDisk = true)
            assertTrue(bundle.persistedToDisk)
            assertTrue(bundle.exportedRecordCount >= requiredEvents.size)

            val zipEntries = readZipEntries(bundle.zipBytes)
            assertTrue(DiagnosticZipExporter.ENTRY_MANIFEST in zipEntries)
            assertTrue(DiagnosticZipExporter.ENTRY_LOGS in zipEntries)
            val logsText = zipEntries.getValue(DiagnosticZipExporter.ENTRY_LOGS).decodeToString()
            val manifestText = zipEntries.getValue(DiagnosticZipExporter.ENTRY_MANIFEST).decodeToString()

            val allOutbound = buildString {
                append(combinedEnvelopes).append('\n')
                append(manifestText).append('\n')
                append(logsText).append('\n')
                append(bundle.zipBytes.decodeToString())
            }
            for (forbidden in FORBIDDEN_LEAK_TOKENS) {
                assertFalse(
                    allOutbound.contains(forbidden, ignoreCase = true),
                    "GATE 9 E2E5 LEAK: token '$forbidden' found in outbound Sentry envelope or Diagnostic .zip!",
                )
            }

            val exportedZipFile = File(diagDir, bundle.fileName)
            assertTrue(exportedZipFile.isFile, "Expected persisted Diagnostic .zip at ${exportedZipFile.absolutePath}")
            val inspectScript = File(GoldenFixtureSupport.repoRoot(), "scripts/inspect-logs.py")
            assertTrue(inspectScript.isFile, "Missing scripts/inspect-logs.py at ${inspectScript.absolutePath}")

            val proc = ProcessBuilder(
                "python3",
                inspectScript.absolutePath,
                "--source",
                "zip",
                exportedZipFile.absolutePath,
                "--format",
                "jsonl",
            ).redirectErrorStream(true).start()
            val finished = proc.waitFor(20, TimeUnit.SECONDS)
            assertTrue(finished, "scripts/inspect-logs.py timed out")
            val cliOutput = proc.inputStream.bufferedReader().readText()
            assertEquals(0, proc.exitValue(), "scripts/inspect-logs.py failed (exit ${proc.exitValue()}):\n$cliOutput")
            val parsedLines = cliOutput.trim().lines().filter { it.isNotBlank() }
            assertTrue(parsedLines.size >= requiredEvents.size, "Expected >= ${requiredEvents.size} JSONL lines from inspect-logs.py, got ${parsedLines.size}")
            assertTrue(parsedLines.all { it.startsWith("{\"v\":1,") && it.endsWith("}") })
            assertTrue(cliOutput.contains("\"ev\":\"WAL_CORRUPT_TAIL\""))
            assertTrue(cliOutput.contains("\"ev\":\"ACTOR_OPEN_ERR\""))
            assertTrue(cliOutput.contains("\"ev\":\"CLIP_APPLIED\""))
            assertTrue(cliOutput.contains("\"ev\":\"PREP_FRAME\""))
            for (forbidden in FORBIDDEN_LEAK_TOKENS) {
                assertFalse(
                    cliOutput.contains(forbidden, ignoreCase = true),
                    "inspect-logs.py output leaked '$forbidden'",
                )
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun liveMmapWarnBlackBoxSurvivesAbruptKillSkipsTornSlotAndScrubsCanariesInDiagnosticZip() {
        val bridge = JniTestBridge.instance
        val tempRoot = Files.createTempDirectory("tv_e2e5_blackbox_").toFile()
        try {
            val canaryDir = File(tempRoot, "$CANARY_PRIVACY_ZONE/$CANARY_REGION_PACK").apply { mkdirs() }
            val diagDir = File(tempRoot, "TraVerseDiagnostics").apply { mkdirs() }
            val liveBlackBoxFile = File(diagDir, DiagnosticStorageGuard.BLACKBOX_FILE_NAME)
            val crashedSnapshotFile = File(diagDir, "blackbox_crashed_snapshot.bin")

            NativeFlightRecorderBridge.setChannelMinLevel(LogChannel.SDK_REC_WAL.wireName, LogLevel.DEBUG)
            NativeFlightRecorderBridge.setChannelMinLevel(LogChannel.SDK_ROUTE_ACTOR.wireName, LogLevel.DEBUG)
            NativeFlightRecorderBridge.setChannelMinLevel(LogChannel.SDK_FOG_PREP.wireName, LogLevel.DEBUG)

            // 1. Open full production 1 MiB (4096 * 256 B + 4096 B header) preallocated mmap blackbox via live JNI.
            assertTrue(
                NativeFlightRecorderBridge.configureBlackBox(
                    filePath = liveBlackBoxFile.absolutePath,
                    slotCount = BlackBoxStatus.DEFAULT_SLOT_COUNT,
                    allowSmallForTests = false,
                ),
                "Production 1 MiB mmap blackbox must initialize cleanly",
            )
            assertEquals(4_096L + 4_096L * 256L, liveBlackBoxFile.length(), "blackbox.bin must be preallocated to 4096 + 1 MiB")
            assertTrue(NativeFlightRecorderBridge.blackBoxStatus().active)

            // 2. Emit L0 INFO events (WAL_OPEN / PREP_CREATE) -> MUST NOT be written into blackbox.bin.
            val walFile = File(canaryDir, CANARY_WAL_NAME)
            val walHandle = bridge.recording.openWal(walFile.absolutePath)
            assertTrue(walHandle > 0L)
            assertEquals(TvRecStatus.OK, bridge.recording.closeWal(walHandle))
            val fogHandle = bridge.fogPrep.create()
            assertTrue(fogHandle > 0L)
            bridge.fogPrep.destroy(fogHandle)
            assertEquals(0L, NativeFlightRecorderBridge.blackBoxStatus().writtenSlots, "INFO events must never touch blackbox.bin")

            // 3. Emit 4 WARN/ERROR/FATAL records carrying sensitive GEO/PHI/PATH canaries.
            // Slot 0: L0 WARN (WAL_CORRUPT_TAIL with PATH canary hash).
            walFile.appendBytes(byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0x42))
            val walRec = bridge.recording.recoverWal(walFile.absolutePath, gapBreakMs = 60_000L)
            assertEquals(TvRecStatus.OK, walRec.status)

            // Slot 1: L0 ERROR (ACTOR_OPEN_ERR with missing canary tar path) — will be torn/corrupted below.
            val missingTar = File(canaryDir, CANARY_MISSING_TAR_NAME)
            assertEquals(0L, bridge.routing.openActor(missingTar.absolutePath))

            // Slot 2: Managed WARN on core.storage.hk (HK_READ_DEFERRED with PHI canaries).
            assertTrue(
                NativeFlightRecorderBridge.enqueueManagedEventNative(
                    channelId = 2, // core.storage.hk
                    eventId = 2,   // HK_READ_DEFERRED
                    level = LogLevel.WARN.code,
                    statusCode = 7,
                    kvMeta = intArrayOf(
                        1, 1, 0, // status_code, I64, NONE
                        3, 1, 2, // heart_rate, I64, PHI
                        4, 1, 0, // workout_count, I64, NONE (must be stripped by Apple 5.1.3(i) rule!)
                    ),
                    kvValues = longArrayOf(7L, 168L, 42_195L),
                ),
            )

            // Slot 3: Managed FATAL on app.android.lifecycle (KMP_UNHANDLED_EXCEPTION with GEO/PATH canaries).
            assertTrue(
                NativeFlightRecorderBridge.enqueueManagedEventNative(
                    channelId = 3, // app.android.lifecycle
                    eventId = 3,   // KMP_UNHANDLED_EXCEPTION
                    level = LogLevel.FATAL.code,
                    statusCode = 1,
                    kvMeta = intArrayOf(
                        2, 4, 0, // fatal, BOOL, NONE
                        5, 3, 1, // lat_deg, F64, GEO
                        6, 2, 3, // path_hash, U64, PATH
                    ),
                    kvValues = longArrayOf(1L, CANARY_LAT.toBits(), 0x8a1f1d48a4b7fffL),
                ),
            )

            assertEquals(4L, NativeFlightRecorderBridge.blackBoxStatus().writtenSlots, "Expected 4 WARN+ slots written")

            // 4. Snapshot blackbox.bin WHILE STILL MAPPED (exact SIGKILL / Jetsam simulation: 0 munmap/msync/fsync)
            // and corrupt 1 byte inside slot #1 to simulate a mid-write torn slot!
            val rawBytes = liveBlackBoxFile.readBytes()
            val tornSlotPayloadOffset = 4_096 + 1 * 256 + 80
            rawBytes[tornSlotPayloadOffset] = (rawBytes[tornSlotPayloadOffset].toInt() xor 0xFF).toByte()
            crashedSnapshotFile.writeBytes(rawBytes)

            // 5. Cold-launch recovery via ObservabilityHub pointing at the crashed/torn blackbox file.
            val clock = MutableClock(1_770_000_050_000L)
            val redactor = TraVerseRedactor()
            val firewall = AllowlistPrivacyFirewall(redactor)
            val storageGuard = DiagnosticStorageGuard(
                fileSystem = JvmDiagnosticFileSystem(diagDir),
                walSafetyReserveBytes = 0L,
            )
            val recoveredHub = ObservabilityHub(
                buildVersion = "0.1.0+91",
                environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = false) { RuntimeEnvironment.PRODUCTION },
                clock = clock,
                monotonicClock = JvmMonotonicClock,
                uuidGenerator = UuidV7Generator(clock, Random(91)),
                redactor = redactor,
                firewall = firewall,
                diagnosticStorageGuard = storageGuard,
                zipCodec = JvmDiagnosticZipCodec,
                nativeBridge = NativeFlightRecorderBridge,
                drainDispatcher = DrainDispatcher {},
                blackBoxFilePath = crashedSnapshotFile.absolutePath,
            )

            val status = recoveredHub.blackBoxStatus()
            assertTrue(status.active && !status.fallbackToRam, "Recovered blackbox must be active: $status")
            assertEquals(3L, status.recoveredCount, "Expected 3 intact WARN+ slots recovered (4 written - 1 torn)")
            assertEquals(1L, status.corruptSlotsSkipped, "Expected 1 torn/corrupted slot silently skipped")
            assertEquals(2L, status.sessionGen, "session_gen must advance on cold-launch recovery")

            val recovered = recoveredHub.recoveredBlackBoxJsonlRecords()
            assertEquals(3, recovered.size, "Expected 3 sanitized recovered records, got: $recovered")
            assertTrue(
                recovered.zipWithNext().all { (a, b) -> a.monoNs <= b.monoNs },
                "Recovered blackbox records must be ordered by mono_ns: ${recovered.map { it.monoNs }}",
            )
            assertEquals(listOf("WAL_CORRUPT_TAIL", "HK_READ_DEFERRED", "KMP_UNHANDLED_EXCEPTION"), recovered.map { it.ev })
            assertEquals(listOf(LogLevel.WARN, LogLevel.WARN, LogLevel.FATAL), recovered.map { it.lvl })
            assertEquals(setOf("status_code"), recovered[1].kv.keys, "Apple 5.1.3(i): HK allows strictly status_code")
            assertFalse("path_hash" in recovered[0].kv)
            assertFalse("lat_deg" in recovered[2].kv)
            assertFalse("path_hash" in recovered[2].kv)

            // 6. Export Diagnostic .zip and verify with scripts/inspect-logs.py + 0 Gate 9 canary leaks.
            val bundle = recoveredHub.exportDiagnosticZip(persistToDisk = true)
            assertTrue(bundle.persistedToDisk)
            val zipEntries = readZipEntries(bundle.zipBytes)
            val manifestText = zipEntries.getValue(DiagnosticZipExporter.ENTRY_MANIFEST).decodeToString()
            val logsText = zipEntries.getValue(DiagnosticZipExporter.ENTRY_LOGS).decodeToString()
            assertTrue(manifestText.contains("\"blackbox_active\":true"), manifestText)
            assertTrue(manifestText.contains("\"blackbox_recovered_count\":3"), manifestText)
            assertTrue(manifestText.contains("\"blackbox_corrupt_slots_skipped\":1"), manifestText)
            assertTrue(logsText.contains("\"ev\":\"WAL_CORRUPT_TAIL\""), logsText)
            assertTrue(logsText.contains("\"ev\":\"HK_READ_DEFERRED\""), logsText)
            assertTrue(logsText.contains("\"ev\":\"KMP_UNHANDLED_EXCEPTION\""), logsText)
            assertFalse(logsText.contains("WAL_OPEN"), logsText)
            assertFalse(logsText.contains("PREP_CREATE"), logsText)

            val allOutbound = manifestText + "\n" + logsText + "\n" + bundle.zipBytes.decodeToString()
            for (forbidden in FORBIDDEN_LEAK_TOKENS) {
                assertFalse(
                    allOutbound.contains(forbidden, ignoreCase = true),
                    "GATE 9 BLACKBOX LEAK: token '$forbidden' found in Diagnostic .zip!",
                )
            }

            val inspectScript = File(GoldenFixtureSupport.repoRoot(), "scripts/inspect-logs.py")
            val exportedZipFile = File(diagDir, bundle.fileName)
            val proc = ProcessBuilder(
                "python3",
                inspectScript.absolutePath,
                "--source",
                "zip",
                exportedZipFile.absolutePath,
                "--format",
                "jsonl",
            ).redirectErrorStream(true).start()
            assertTrue(proc.waitFor(20, TimeUnit.SECONDS), "scripts/inspect-logs.py timed out")
            val cliOutput = proc.inputStream.bufferedReader().readText()
            assertEquals(0, proc.exitValue(), "inspect-logs.py failed:\n$cliOutput")
            assertTrue(cliOutput.contains("\"ev\":\"KMP_UNHANDLED_EXCEPTION\""), cliOutput)
            for (forbidden in FORBIDDEN_LEAK_TOKENS) {
                assertFalse(cliOutput.contains(forbidden, ignoreCase = true), "inspect-logs.py leaked '$forbidden'")
            }

            // 7. Regression for WAL reserve breach: pruning diagnostics unmaps live native mmap blackbox BEFORE unlinking blackbox.bin.
            val lowDiskDir = File(tempRoot, "LowDiskDiagnostics").apply { mkdirs() }
            val lowDiskBlackBox = File(lowDiskDir, DiagnosticStorageGuard.BLACKBOX_FILE_NAME)
            val realFs = JvmDiagnosticFileSystem(lowDiskDir)
            var simulatedLowFreeSpace = false
            val lowDiskFs = object : com.traverse.adapters.observability.DiagnosticFileSystem by realFs {
                override fun freeSpaceBytes(): Long =
                    if (simulatedLowFreeSpace) 100L * 1024L * 1024L else realFs.freeSpaceBytes()
            }
            val lowDiskGuard = DiagnosticStorageGuard(
                fileSystem = lowDiskFs,
                walSafetyReserveBytes = DiagnosticStorageGuard.WAL_SAFETY_RESERVE_BYTES,
            )
            val lowDiskHub = ObservabilityHub(
                buildVersion = "0.1.0+91",
                environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = false) { RuntimeEnvironment.PRODUCTION },
                clock = clock,
                monotonicClock = JvmMonotonicClock,
                uuidGenerator = UuidV7Generator(clock, Random(92)),
                diagnosticStorageGuard = lowDiskGuard,
                zipCodec = JvmDiagnosticZipCodec,
                nativeBridge = NativeFlightRecorderBridge,
                drainDispatcher = DrainDispatcher {},
                blackBoxFilePath = lowDiskBlackBox.absolutePath,
            )
            assertTrue(lowDiskHub.blackBoxStatus().active && lowDiskBlackBox.isFile)
            simulatedLowFreeSpace = true
            assertFalse(lowDiskGuard.writeSafely("low-disk-probe.jsonl", ByteArray(4_096)))
            assertFalse(lowDiskHub.blackBoxStatus().active, "Emergency WAL-reserve prune must unmap active native blackbox")
            assertTrue(lowDiskHub.blackBoxStatus().fallbackToRam, "Emergency WAL-reserve prune must transition to RAM fallback")
            assertFalse(lowDiskBlackBox.exists(), "blackbox.bin must be unlinked after unmap to reclaim blocks for WAL")
        } finally {
            NativeFlightRecorderBridge.disableBlackBox()
            tempRoot.deleteRecursively()
        }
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

    companion object {
        private const val CANARY_LAT = 52.516275
        private const val CANARY_LON = 13.377704
        private const val CANARY_H3_RAW = 0x8a1f1d48a4b7fffL
        private const val CANARY_PRIVACY_ZONE = "HomeSecretCanary"
        private const val CANARY_REGION_PACK = "de-berlin-brandenburg"
        private const val CANARY_WAL_NAME = "secret_ride_canary.wal"
        private const val CANARY_MISSING_TAR_NAME = "missing_tiles_canary.tar"

        private val FORBIDDEN_LEAK_TOKENS = listOf(
            "52.516275",
            "13.377704",
            "8a1f1d48a4b7fff",
            "622042599581679615",
            CANARY_PRIVACY_ZONE,
            CANARY_REGION_PACK,
            CANARY_WAL_NAME,
            CANARY_MISSING_TAR_NAME,
            "path_hash",
            "trim_m",
            "distance_m",
            "snap_m",
            "anchor_x",
            "\"zoom\"",
            "heart_rate",
            "HKWorkout",
            "workout_count",
            "42195",
        )
    }
}
