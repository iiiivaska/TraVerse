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
}
