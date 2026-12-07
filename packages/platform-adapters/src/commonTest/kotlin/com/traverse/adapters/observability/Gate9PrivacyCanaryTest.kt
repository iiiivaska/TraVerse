package com.traverse.adapters.observability

import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Gate9PrivacyCanaryTest {

    @Test
    fun gate9MultiEncodingCanaryCorpusAcrossAllChannelsHasZeroLeaks() {
        var nowMs = 1_770_000_000_000L
        var monoNs = 8_000_000_000_000L
        val transport = RecordingFakeTransport()
        val firewall = AllowlistPrivacyFirewall()
        val sentryAdapter = SentryEuAllowlistAdapter(
            options = SentryEuOptions(
                dsn = "https://canarykey@o999.ingest.de.sentry.io/42",
                environment = RuntimeEnvironment.PRODUCTION,
                releaseBuild = "0.1.0+99-release",
            ),
            firewall = firewall,
            transport = transport,
        )
        val fs = InMemoryDiagnosticFileSystem(
            simulatedFreeSpaceBytes = 500L * 1024L * 1024L,
            nowEpochMsProvider = { nowMs },
        )
        val hub = ObservabilityHub(
            buildVersion = "0.1.0+99",
            environmentResolver = RuntimeEnvironmentResolver(isDebugBuild = false) { RuntimeEnvironment.PRODUCTION },
            clock = Clock { nowMs },
            monotonicClock = MonotonicClock { monoNs.also { monoNs += 10_000_000L } },
            uuidGenerator = UuidV7Generator(Clock { nowMs }, Random(9001)),
            firewall = firewall,
            diagnosticStorageGuard = DiagnosticStorageGuard(fs),
            telemetryBackend = sentryAdapter,
        )

        // Attempt direct NDK scope tag injections (must be dropped BEFORE touching NDK transport)
        assertFalse(sentryAdapter.setScopeTag("lat", CANARY_WGS84_LAT))
        assertFalse(sentryAdapter.setScopeTag("lon", CANARY_WGS84_LON))
        assertFalse(sentryAdapter.setScopeTag("pack_id", CANARY_REGION_PACK))
        assertFalse(sentryAdapter.setScopeTag("privacy_zone", CANARY_PRIVACY_ZONE))
        assertFalse(sentryAdapter.setScopeTag("hk_workout_count", "17"))
        assertFalse(sentryAdapter.setScopeTag("build", "0.1.0-$CANARY_REGION_PACK"))
        assertFalse(sentryAdapter.setScopeTag("channel", CANARY_H3_HEX))

        val canaryFreeText = buildString {
            append("wgs84=$CANARY_WGS84_LAT, $CANARY_WGS84_LON ")
            append("e7=$CANARY_E7_LAT, $CANARY_E7_LON ")
            append("fit=$CANARY_FIT_LAT, $CANARY_FIT_LON ")
            append("merc=$CANARY_MERCATOR_X, $CANARY_MERCATOR_Y ")
            append("tile=$CANARY_SLIPPY_TILE ")
            append("h3hex=$CANARY_H3_HEX h3dec=$CANARY_H3_DECIMAL ")
            append("poly5=$CANARY_POLYLINE5 poly6=$CANARY_POLYLINE6 ")
            append("mac=$CANARY_MAC_PATH ios=$CANARY_IOS_PATH android=$CANARY_ANDROID_PATH ")
            append("privacy_zone_name=$CANARY_PRIVACY_ZONE pack_id=$CANARY_REGION_PACK bike_name=$CANARY_BIKE_NAME ")
            append("HKWorkout workout_count=17 workout_duration=5432 workout_distance=42195")
        }

        val sensitiveKvs = listOf(
            LogKv("lat_deg", KvValue.F64(52.516275), KvSensitivity.GEO),
            LogKv("lon_deg", KvValue.F64(13.377704), KvSensitivity.GEO),
            LogKv("lat_e7", KvValue.I64(525162750L), KvSensitivity.GEO),
            LogKv("lon_e7", KvValue.I64(133777040L), KvSensitivity.GEO),
            LogKv("fit_lat", KvValue.I64(626489142L), KvSensitivity.GEO),
            LogKv("fit_lon", KvValue.I64(159641802L), KvSensitivity.GEO),
            LogKv("mercator_x", KvValue.F64(1489200.4), KvSensitivity.GEO),
            LogKv("mercator_y", KvValue.F64(6894012.8), KvSensitivity.GEO),
            LogKv("h3_cell", KvValue.U64(622042599581679615uL), KvSensitivity.GEO),
            LogKv("file_path", KvValue.EnumCode(CANARY_MAC_PATH), KvSensitivity.PATH),
            // Mis-tagged NONE attempts (must STILL be dropped by Echelon 1 allowlist + forbidden key checks!)
            LogKv("pack_id", KvValue.EnumCode(CANARY_REGION_PACK), KvSensitivity.NONE),
            LogKv("privacy_zone_name", KvValue.EnumCode(CANARY_PRIVACY_ZONE), KvSensitivity.NONE),
            LogKv("bike_name", KvValue.EnumCode(CANARY_BIKE_NAME), KvSensitivity.NONE),
            LogKv("polyline6", KvValue.EnumCode(CANARY_POLYLINE6), KvSensitivity.NONE),
            LogKv("tile_zxy", KvValue.EnumCode(CANARY_SLIPPY_TILE), KvSensitivity.NONE),
            LogKv("workout_count", KvValue.I64(17L), KvSensitivity.NONE),
            LogKv("workout_duration", KvValue.I64(5432L), KvSensitivity.NONE),
            LogKv("workout_distance", KvValue.I64(42195L), KvSensitivity.NONE),
        )

        // Start active Ride: non-fatal remote uploads MUST stay 0 during active Ride
        hub.onRideStarted()

        val channelEvents = listOf(
            LogChannel.SDK_REC_WAL to "WAL_FSYNC_SLOW",
            LogChannel.SDK_REC_PARSER to "PARSER_REJECT",
            LogChannel.SDK_REC_ANTICHEAT to "ANTICHEAT_ANOMALY",
            LogChannel.SDK_REC_H3 to "H3_DECODE_ERR",
            LogChannel.SDK_REC_CLIP to "CLIP_APPLIED",
            LogChannel.SDK_ROUTE_ACTOR to "ROUTE_ERR",
            LogChannel.SDK_ROUTE_MULTIPACK to "MULTIPACK_EPOCH_ERR",
            LogChannel.SDK_ROUTE_MIDGARD to "MIDGARD_LOG",
            LogChannel.SDK_FOG_PREP to "PREP_FRAME",
            LogChannel.SDK_FOG_METAL to "METAL_ERR",
            LogChannel.SDK_FOG_GLES to "GLES_ERR",
            LogChannel.SDK_FOG_MAPLIBRE to "MAPLIBRE_LOG",
            LogChannel.CORE_DOMAIN_QUEST to "QUEST_GEN_ERR",
            LogChannel.CORE_DOMAIN_ENTITLEMENTS to "ENTITLEMENT_GRACE",
            LogChannel.CORE_DOMAIN_PRIVACY to "PRIVACY_CLIP_APPLIED",
            LogChannel.CORE_DOMAIN_PACK to "PACK_CATALOG_SYNC",
            LogChannel.CORE_STORAGE_MAIN to "SQLITE_MAIN_ERR",
            LogChannel.CORE_STORAGE_BACKUP to "BACKUP_ERR",
            LogChannel.CORE_STORAGE_HK to "HK_READ_DEFERRED",
            LogChannel.CORE_ADAPTER_GPS to "GPS_FIX_REJECTED",
            LogChannel.CORE_ADAPTER_BILLING to "BILLING_FETCH_FAILOPEN",
            LogChannel.CORE_ADAPTER_OBSERVABILITY to "OBS_RING_DROPPED",
            LogChannel.CORE_VM to "VM_STATE_ANOMALY",
            LogChannel.APP_IOS_LIFECYCLE to "IOS_LIFECYCLE",
            LogChannel.APP_IOS_METRICKIT to "METRICKIT_DIAGNOSTIC",
            LogChannel.APP_IOS_UI to "IOS_UI_ERR",
            LogChannel.APP_ANDROID_LIFECYCLE to "ANDROID_LIFECYCLE",
            LogChannel.APP_ANDROID_FGS to "ANDROID_FGS_EVENT",
            LogChannel.APP_ANDROID_EXITINFO to "PREV_PROCESS_EXIT",
            LogChannel.APP_ANDROID_UI to "ANDROID_UI_ERR",
        )

        for ((channel, eventName) in channelEvents) {
            hub.emit(
                LogRecord(
                    channel = channel,
                    eventName = eventName,
                    level = LogLevel.ERROR,
                    statusCode = 6,
                    tidHash = 1001L,
                    kvs = sensitiveKvs + listOf(LogKv("status_code", KvValue.I64(6L), KvSensitivity.NONE)),
                    freeTextNote = canaryFreeText,
                ),
            )
        }

        // Also inject an unhandled exception carrying the full canary payload
        hub.captureUnhandledException(
            throwable = IllegalStateException("Crash with $canaryFreeText"),
            channel = LogChannel.APP_IOS_LIFECYCLE,
            isFatal = true,
        )
        // And an unhandled exception on core.storage.hk (must emit zero exception text / HK PHI)
        hub.captureUnhandledException(
            throwable = IllegalStateException("HKWorkout count=17 duration=5432 distance=42195 at $CANARY_WGS84_LAT, $CANARY_WGS84_LON"),
            channel = LogChannel.CORE_STORAGE_HK,
            isFatal = true,
        )

        assertEquals(0, transport.sentEvents.size, "Must emit 0 non-fatal network sends during active Ride")
        assertTrue(transport.persistedFatals.isNotEmpty(), "Fatal exceptions must persist locally")

        // Finish Ride -> deferred non-fatals flush
        hub.onRideFinished()
        hub.drainNow()
        hub.flushPendingRemoteEnvelopes()
        assertTrue(transport.sentEvents.isNotEmpty(), "Allowlisted deferred non-fatals must flush after Ride")
        assertTrue(transport.sentEvents.size <= SentryEuOptions.DEFAULT_MAX_NON_FATAL_PER_LAUNCH)

        // Export 1-tap Diagnostic .zip
        val bundle = hub.exportDiagnosticZip(persistToDisk = true)
        assertTrue(bundle.fileName.startsWith("traverse-diagnostics-"))
        assertTrue(bundle.fileName.endsWith(".zip"))
        assertFalse(bundle.fileName.contains("atlas-backup"))
        assertTrue(bundle.persistedToDisk)

        // Verify core.storage.hk remote breadcrumbs & envelopes contain STRICTLY status_code only
        val hkBreadcrumbs = transport.breadcrumbs.filter { it.channel == LogChannel.CORE_STORAGE_HK.wireName }
        assertTrue(hkBreadcrumbs.isNotEmpty())
        for (bc in hkBreadcrumbs) {
            assertEquals(setOf("status_code"), bc.kv.keys, "core.storage.hk breadcrumb leaked non-status keys: ${bc.kv}")
        }
        val hkEnvelopes = (transport.sentEvents + transport.persistedFatals).filter {
            it.channel == LogChannel.CORE_STORAGE_HK.wireName
        }
        for (env in hkEnvelopes) {
            assertEquals(setOf("status_code"), env.kv.keys, "core.storage.hk envelope leaked non-status keys: ${env.kv}")
            assertEquals(null, env.exceptionSummary, "core.storage.hk envelope must never include exception message text")
        }

        // Collect ALL outbound wire payloads: NDK scope tags + breadcrumbs + envelopes + raw Diagnostic .zip bytes
        val allOutboundText = buildString {
            append(transport.ndkScopeTags.entries.joinToString("\n") { "${it.key}=${it.value}" })
            append('\n')
            for (bc in transport.breadcrumbs) {
                append(bc.channel).append('|').append(bc.eventName).append('|').append(bc.kv).append('\n')
            }
            for (env in transport.sentEvents + transport.persistedFatals) {
                append(env.channel).append('|').append(env.eventName).append('|')
                    .append(env.kv).append('|').append(env.exceptionSummary.orEmpty()).append('|')
                    .append(env.stackFrames).append('|')
                    .append(env.scopeTagsSnapshot).append('\n')
            }
            append(bundle.zipBytes.decodeToString())
        }

        for (canary in ALL_CANARY_TOKENS) {
            assertFalse(
                allOutboundText.contains(canary, ignoreCase = true),
                "GATE 9 FAILURE: Canary '$canary' leaked into outbound telemetry or Diagnostic .zip!",
            )
        }

        // Verify Diagnostic .zip never contains Atlas Backup / SQLite database entries
        val zipAsText = bundle.zipBytes.decodeToString()
        for (forbiddenEntry in listOf("main.sqlite", "hk.sqlite", "unlocked_hexes.sqlite", "rides.json", "privacy_zones.json", "bikes.json")) {
            assertFalse(zipAsText.contains(forbiddenEntry), "Diagnostic .zip leaked Atlas Backup artifact '$forbiddenEntry'")
        }
    }

    @Test
    fun unhandledExceptionSummaryEmitsClassChainOnlyWithZeroFreeTextOrFilenames() {
        val transport = RecordingFakeTransport()
        val adapter = SentryEuAllowlistAdapter(
            options = SentryEuOptions(
                dsn = "https://canarykey@o999.ingest.de.sentry.io/42",
                environment = RuntimeEnvironment.PRODUCTION,
                releaseBuild = "0.1.0+99-release",
            ),
            firewall = AllowlistPrivacyFirewall(),
            transport = transport,
        )

        val err = RuntimeException(
            "Cannot open imported file MorningRide.gpx",
            IllegalArgumentException("Nested note for HomeRoute.fit"),
        )
        assertTrue(adapter.captureUnhandledException(err, LogChannel.APP_IOS_LIFECYCLE, monoNs = 42L, isFatal = true))

        val env = transport.persistedFatals.single()
        assertEquals("RuntimeException <- IllegalArgumentException", env.exceptionSummary)
        assertFalse(env.exceptionSummary.orEmpty().contains("MorningRide.gpx"))
        assertFalse(env.exceptionSummary.orEmpty().contains("HomeRoute.fit"))
        assertFalse(env.exceptionSummary.orEmpty().contains("Cannot open"))
        assertTrue(env.stackFrames.isNotEmpty(), "ADR-006 §6.4 requires structured symbolic frames on unhandled exception")
        assertTrue(
            env.stackFrames.any {
                it.module.contains("Gate9PrivacyCanaryTest") &&
                    it.function.contains("unhandledExceptionSummary") &&
                    it.inApp
            },
            "Expected in-app symbolic Kotlin frame in ${env.stackFrames}",
        )
        assertFalse(env.stackFrames.toString().contains("MorningRide.gpx"))
        assertFalse(env.stackFrames.toString().contains("HomeRoute.fit"))

        val hkErr = IllegalStateException("HKWorkout count=42 duration=5432")
        assertTrue(adapter.captureUnhandledException(hkErr, LogChannel.CORE_STORAGE_HK, monoNs = 43L, isFatal = true))
        val hkEnv = transport.persistedFatals.last()
        assertEquals(null, hkEnv.exceptionSummary)
        assertTrue(hkEnv.stackFrames.isEmpty(), "Apple 5.1.3(i): core.storage.hk must emit 0 stack frames")

        val sanitizedCustom = AllowlistPrivacyFirewall().sanitizeRawStackFrames(
            listOf(
                RawStackFrame("com.traverse.domain.RideEngine", "commitFix", "RideEngine.kt", 128),
                RawStackFrame("a.b.c", "a", "SourceFile", 14),
                RawStackFrame("com.traverse.domain.SafeModule", "handle", "/Users/demo/Secret.kt", 99),
                RawStackFrame("com.traverse.Bad/Path", "fn", "Bad.kt", 10),
                RawStackFrame("com.traverse.Ok", "bad(lat=52.516275)", "Ok.kt", 10),
            ),
        )
        assertEquals(3, sanitizedCustom.size)
        assertEquals("RideEngine.kt", sanitizedCustom[0].fileName)
        assertEquals(128, sanitizedCustom[0].lineNumber)
        assertTrue(sanitizedCustom[0].inApp)
        assertEquals("SourceFile", sanitizedCustom[1].fileName)
        assertEquals(false, sanitizedCustom[1].inApp)
        assertEquals(null, sanitizedCustom[2].fileName, "Full OS path in fileName must be stripped")
        assertEquals(99, sanitizedCustom[2].lineNumber)
    }

    companion object {
        private const val CANARY_WGS84_LAT = "52.516275"
        private const val CANARY_WGS84_LON = "13.377704"
        private const val CANARY_E7_LAT = "525162750"
        private const val CANARY_E7_LON = "133777040"
        private const val CANARY_FIT_LAT = "626489142"
        private const val CANARY_FIT_LON = "159641802"
        private const val CANARY_MERCATOR_X = "1489200.4"
        private const val CANARY_MERCATOR_Y = "6894012.8"
        private const val CANARY_SLIPPY_TILE = "14/8801/5374"
        private const val CANARY_H3_HEX = "8a1f1d48a4b7fff"
        private const val CANARY_H3_DECIMAL = "622042599581679615"
        private const val CANARY_POLYLINE5 = "_p~iF~ps|U_ulLnnqC_mqNvxq`@"
        private const val CANARY_POLYLINE6 = "k~faI_~dq@aBcDeFgH~iJ"
        private const val CANARY_MAC_PATH = "/Users/demo/Library/Application Support/TraVerseMain/main.sqlite"
        private const val CANARY_IOS_PATH = "/var/mobile/Containers/Data/Application/UUID/Documents/home.fit"
        private const val CANARY_ANDROID_PATH = "/data/user/0/com.traverse.app/files/wal/ride.wal"
        private const val CANARY_PRIVACY_ZONE = "HomeSweetSecret"
        private const val CANARY_REGION_PACK = "de-berlin-brandenburg"
        private const val CANARY_BIKE_NAME = "MyCarbonGravel"

        private val ALL_CANARY_TOKENS = listOf(
            CANARY_WGS84_LAT,
            CANARY_WGS84_LON,
            CANARY_E7_LAT,
            CANARY_E7_LON,
            CANARY_FIT_LAT,
            CANARY_FIT_LON,
            CANARY_MERCATOR_X,
            CANARY_MERCATOR_Y,
            CANARY_SLIPPY_TILE,
            CANARY_H3_HEX,
            CANARY_H3_DECIMAL,
            CANARY_POLYLINE5,
            CANARY_POLYLINE6,
            "/Users/demo",
            "/var/mobile/Containers",
            "/data/user/0/com.traverse.app",
            CANARY_PRIVACY_ZONE,
            CANARY_REGION_PACK,
            CANARY_BIKE_NAME,
            "HKWorkout",
            "workout_count",
            "5432",
            "42195",
        )
    }
}
