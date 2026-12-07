package com.traverse.app.observability

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.traverse.adapters.observability.ApplicationExitSummary
import com.traverse.adapters.observability.InstallEnvironmentDetector
import com.traverse.adapters.observability.MonotonicClock
import com.traverse.adapters.observability.ObservabilityHub
import com.traverse.adapters.observability.RuntimeEnvironment
import java.io.File

object AndroidBootMonotonicClock : MonotonicClock {
    // INVARIANT: ADR-006 §4.2 — elapsedRealtimeNanos() uses CLOCK_BOOTTIME (advances during Doze/sleep).
    override fun nowNanos(): Long = SystemClock.elapsedRealtimeNanos().coerceAtLeast(0L)
}

data class ProcessExitRecord(
    val reason: Int,
    val subreason: Int,
    val importance: Int,
    val pssKb: Long,
    val rssKb: Long,
)

fun interface ProcessExitReasonSource {
    fun fetchRecentExits(maxCount: Int): List<ProcessExitRecord>
}

class AndroidApplicationExitInfoCollector(
    private val exitSource: ProcessExitReasonSource,
    private val activeWalChecker: () -> Boolean,
) {
    // INVARIANT: ADR-006 §6.4 — emit strictly numeric OEM-kill metadata (0 PII, 0 process description strings).
    fun collectAndRecord(hub: ObservabilityHub, maxCount: Int = DEFAULT_MAX_RECORDS): List<ApplicationExitSummary> {
        val raw = runCatching { exitSource.fetchRecentExits(maxCount) }.getOrElse { emptyList() }
        val hasActiveWal = runCatching { activeWalChecker() }.getOrDefault(false)
        val summaries = raw.map { item ->
            ApplicationExitSummary(
                reason = item.reason,
                subreason = item.subreason,
                importance = item.importance,
                pssKb = item.pssKb.coerceAtLeast(0L),
                rssKb = item.rssKb.coerceAtLeast(0L),
                activeWalFound = hasActiveWal,
            )
        }
        summaries.forEach { hub.recordApplicationExitInfo(it) }
        return summaries
    }

    companion object {
        const val DEFAULT_MAX_RECORDS: Int = 5

        fun forAndroidContext(context: Context, walDirectory: File): AndroidApplicationExitInfoCollector {
            val source = ProcessExitReasonSource { maxCount ->
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    return@ProcessExitReasonSource emptyList()
                }
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                    ?: return@ProcessExitReasonSource emptyList()
                val infos = am.getHistoricalProcessExitReasons(context.packageName, 0, maxCount)
                infos.map { info ->
                    ProcessExitRecord(
                        reason = info.reason,
                        subreason = info.status,
                        importance = info.importance,
                        pssKb = info.pss,
                        rssKb = info.rss,
                    )
                }
            }
            val walChecker = {
                walDirectory.isDirectory &&
                    (walDirectory.listFiles()?.any { it.isFile && it.name.endsWith(".wal") } == true)
            }
            return AndroidApplicationExitInfoCollector(exitSource = source, activeWalChecker = walChecker)
        }
    }
}

data class InstallSourceMetadata(
    val installingPackageName: String?,
    val initiatingPackageName: String?,
    val isBetaTrackHint: Boolean = false,
)

fun interface InstallSourceMetadataProvider {
    fun read(): InstallSourceMetadata?
}

class AndroidInstallSourceDetector(
    private val metadataProvider: InstallSourceMetadataProvider,
) : InstallEnvironmentDetector {
    // INVARIANT: ADR-006 §6.3 — fail-safe to PRODUCTION when install source is unknown or Play Store production.
    override fun detect(): RuntimeEnvironment {
        val meta = runCatching { metadataProvider.read() }.getOrNull() ?: return RuntimeEnvironment.PRODUCTION
        if (meta.isBetaTrackHint) {
            return RuntimeEnvironment.TESTFLIGHT_BETA
        }
        val installer = meta.installingPackageName?.trim().orEmpty()
        return when {
            installer in BETA_INSTALLER_PACKAGES -> RuntimeEnvironment.TESTFLIGHT_BETA
            installer == GOOGLE_PLAY_INSTALLER -> RuntimeEnvironment.PRODUCTION
            else -> RuntimeEnvironment.PRODUCTION
        }
    }

    companion object {
        const val GOOGLE_PLAY_INSTALLER: String = "com.android.vending"
        val BETA_INSTALLER_PACKAGES: Set<String> = setOf(
            "com.google.android.apps.internal.appdistribution",
            "dev.firebase.appdistribution",
        )

        @Suppress("DEPRECATION")
        fun forAndroidContext(context: Context, isBetaTrackHint: Boolean = false): AndroidInstallSourceDetector =
            AndroidInstallSourceDetector {
                val pm = context.packageManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val info = pm.getInstallSourceInfo(context.packageName)
                    InstallSourceMetadata(
                        installingPackageName = info.installingPackageName,
                        initiatingPackageName = info.initiatingPackageName,
                        isBetaTrackHint = isBetaTrackHint,
                    )
                } else {
                    val installer = pm.getInstallerPackageName(context.packageName)
                    InstallSourceMetadata(
                        installingPackageName = installer,
                        initiatingPackageName = installer,
                        isBetaTrackHint = isBetaTrackHint,
                    )
                }
            }
    }
}
