package com.traverse.app.di

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import com.traverse.app.BuildConfig
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.traverse.adapters.billing.RevenueCatClient
import com.traverse.adapters.billing.RevenueCatCustomerSnapshot
import com.traverse.adapters.billing.RevenueCatEntitlementAdapter
import com.traverse.adapters.healthkit.HealthKitAdapter
import com.traverse.adapters.healthkit.HealthKitFetchResult
import com.traverse.adapters.healthkit.HealthKitSourceClient
import com.traverse.adapters.location.LocationSessionAdapter
import com.traverse.adapters.nativebridge.DemElevationProvider
import com.traverse.adapters.nativebridge.GazetteerIndexPort
import com.traverse.adapters.nativebridge.JvmGazetteerIndexFactory
import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.adapters.nativebridge.NativeBatchFogCellsResolved
import com.traverse.adapters.nativebridge.NativeCircleClipperAdapter
import com.traverse.adapters.nativebridge.NativeFogPrepAdapter
import com.traverse.adapters.nativebridge.NativeFogPrepBridge
import com.traverse.adapters.nativebridge.NativeFogUnionBridge
import com.traverse.adapters.nativebridge.NativeGazetteerBridge
import com.traverse.adapters.nativebridge.NativeGazetteerBuildOutcome
import com.traverse.adapters.nativebridge.NativeLoaderConfig
import com.traverse.adapters.nativebridge.NativeH3Resolver
import com.traverse.adapters.nativebridge.NativeRecordingAdapter
import com.traverse.adapters.nativebridge.NativeRecordingBridge
import com.traverse.adapters.nativebridge.NativeRoutingAdapter
import com.traverse.adapters.nativebridge.NativeRoutingBridge
import com.traverse.adapters.nativebridge.NativeWorldTileRouterBridge
import com.traverse.adapters.nativebridge.RegionPackDemProvider
import com.traverse.adapters.nativebridge.TvGazetteerStatus
import com.traverse.adapters.nativebridge.TvRecStatus
import com.traverse.adapters.observability.AllowlistPrivacyFirewall
import com.traverse.adapters.observability.DiagnosticStorageGuard
import com.traverse.adapters.observability.JvmDiagnosticFileSystem
import com.traverse.adapters.observability.JvmDiagnosticZipCodec
import com.traverse.adapters.observability.JvmDiskBackedSentryEuTransport
import com.traverse.adapters.observability.JvmMonotonicClock
import com.traverse.adapters.observability.MonotonicClock
import com.traverse.adapters.observability.NativeFlightRecorderBridge
import com.traverse.adapters.observability.NativeFlightRecorderPort
import com.traverse.adapters.observability.ObservabilityHub
import com.traverse.adapters.observability.RuntimeEnvironmentResolver
import com.traverse.adapters.observability.SentryEuAllowlistAdapter
import com.traverse.adapters.observability.SentryEuOptions
import com.traverse.adapters.observability.TelemetryBackendPort
import com.traverse.adapters.observability.TelemetryTransport
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.app.observability.AndroidApplicationExitInfoCollector
import com.traverse.app.observability.AndroidBootMonotonicClock
import com.traverse.app.observability.AndroidInstallSourceDetector
import com.traverse.app.observability.AndroidUncaughtExceptionHandlerBridge
import com.traverse.app.ui.io.AndroidLocationSignalSample
import com.traverse.app.ui.io.AndroidOfflineVoiceAnnouncer
import com.traverse.app.ui.io.AndroidPhoneGuidanceEffects
import com.traverse.app.ui.io.AndroidTimeLapseMp4Exporter
import com.traverse.app.ui.io.AndroidWalCrashRecovery
import com.traverse.app.ui.io.NoOpRideVoiceAnnouncer
import com.traverse.app.ui.io.RideVoiceAnnouncing
import com.traverse.app.ui.io.RideVoiceGuidanceController
import com.traverse.app.ui.io.defaultVoiceLocale
import com.traverse.designsystem.generated.TvTheme
import com.traverse.domain.dedup.MultiSourceDeduplicator
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.ProductSku
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Track
import com.traverse.domain.model.Route
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.ComputedRouteCandidates
import com.traverse.domain.ports.RecordingPort
import com.traverse.domain.ports.RecordingSessionStatusPort
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import com.traverse.domain.quest.RegionBBox
import com.traverse.domain.search.PackGazetteerSource
import com.traverse.domain.quest.RoutingPreferences
import com.traverse.domain.territory.HexNeighborResolver
import com.traverse.presentation.atlas.AtlasGazetteerPort
import com.traverse.presentation.atlas.AtlasMapIntent
import com.traverse.presentation.atlas.AtlasMapViewModel
import com.traverse.presentation.atlas.MultiPackGazetteerPort
import com.traverse.presentation.atlas.RegionPackHexIndexPort
import com.traverse.presentation.garage.BikeGarageViewModel
import com.traverse.presentation.garage.MaintenanceScheduleStore
import com.traverse.presentation.history.RideDetailViewModel
import com.traverse.presentation.history.RideHistoryViewModel
import com.traverse.presentation.imports.BulkImportViewModel
import com.traverse.presentation.imports.ImportCheckpointStore
import com.traverse.presentation.packs.RegionPackCatalogDescriptor
import com.traverse.presentation.packs.RegionPackDisplayNames
import com.traverse.presentation.packs.RegionPackDownloadOutcome
import com.traverse.presentation.packs.RegionPackManagerIntent
import com.traverse.presentation.packs.RegionPackManagerViewModel
import com.traverse.presentation.packs.RegionPackTransferPort
import com.traverse.presentation.paywall.BillingActionPort
import com.traverse.presentation.paywall.BillingActionResult
import com.traverse.presentation.paywall.PaywallViewModel
import com.traverse.presentation.privacy.PrivacyZoneViewModel
import com.traverse.presentation.progress.ConfirmedProgressSource
import com.traverse.presentation.progress.RideProgressReader
import com.traverse.presentation.ride.ActiveRideHudEffect
import com.traverse.presentation.ride.ActiveRideHudViewModel
import com.traverse.presentation.ride.RideRecordingPhase
import com.traverse.presentation.ride.StartCellResolverPort
import com.traverse.presentation.summary.PostRideSummaryViewModel
import com.traverse.presentation.summary.TrackHexResolverPort
import com.traverse.presentation.timelapse.AtlasTimeLapseViewModel
import com.traverse.presentation.timelapse.TimeLapseVideoExporterPort
import com.traverse.storage.MainRideProgressSource
import com.traverse.storage.StorageRepository
import com.traverse.storage.backup.AtlasBackupService
import com.traverse.storage.backup.JvmZipArchiveCodec
import com.traverse.storage.db.cache.UnlockedHexCacheDatabase
import com.traverse.storage.db.hk.HealthKitDatabase
import com.traverse.storage.db.main.MainDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random

data class TraVerseStoragePaths(
    val mainDbFile: File,
    val healthKitDbFile: File,
    val cacheDbFile: File,
    val walDirectory: File,
    val importCheckpointsFile: File = File(
        File(mainDbFile.parentFile?.parentFile ?: mainDbFile.parentFile, "import_checkpoints"),
        "checkpoints.tsv",
    ),
    val diagnosticsDirectory: File = File(
        mainDbFile.parentFile?.parentFile ?: mainDbFile.parentFile,
        "TraVerseDiagnostics",
    ),
    val maintenanceStoreFile: File = File(
        mainDbFile.parentFile,
        AndroidFileMaintenanceStore.DEFAULT_FILENAME,
    ),
) {
    init {
        val mainCanonical = mainDbFile.canonicalFile
        val hkCanonical = healthKitDbFile.canonicalFile
        val cacheCanonical = cacheDbFile.canonicalFile
        val diagCanonical = diagnosticsDirectory.canonicalFile
        // INVARIANT: ADR-003 §2.1 & Apple 5.1.3 — main.sqlite, hk.sqlite, and cache MUST stay physically isolated.
        require(mainCanonical != hkCanonical) { "main.sqlite and hk.sqlite paths must be distinct" }
        require(mainCanonical != cacheCanonical) { "main.sqlite and cache DB paths must be distinct" }
        require(hkCanonical != cacheCanonical) { "hk.sqlite and cache DB paths must be distinct" }
        require(mainCanonical.parentFile != hkCanonical.parentFile) {
            "hk.sqlite must live in a dedicated isolated directory separate from main.sqlite"
        }
        require(diagCanonical != hkCanonical.parentFile) {
            "TraVerseDiagnostics must stay isolated from HealthKit storage directory"
        }
    }

    val blackBoxFile: File
        get() = File(diagnosticsDirectory, DiagnosticStorageGuard.BLACKBOX_FILE_NAME)

    companion object {
        fun forAndroid(context: Context): TraVerseStoragePaths =
            TraVerseStoragePaths(
                mainDbFile = File(File(context.filesDir, "storage"), "main.sqlite"),
                healthKitDbFile = File(File(context.noBackupFilesDir, "healthkit"), "hk.sqlite"),
                cacheDbFile = File(File(context.cacheDir, "storage"), "unlocked_hexes.sqlite"),
                walDirectory = File(context.filesDir, "wal"),
                importCheckpointsFile = File(File(context.filesDir, "import_checkpoints"), "checkpoints.tsv"),
                diagnosticsDirectory = File(context.noBackupFilesDir, "TraVerseDiagnostics"),
                maintenanceStoreFile = File(File(context.filesDir, "storage"), AndroidFileMaintenanceStore.DEFAULT_FILENAME),
            )
    }
}

data class TraVerseStorageHandle(
    val repository: StorageRepository,
    val paths: TraVerseStoragePaths,
    private val closeDrivers: () -> Unit,
) : AutoCloseable {
    private val closed = AtomicBoolean(false)

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            closeDrivers()
        }
    }
}

data class TraVerseNativeBridges(
    val recording: NativeRecordingBridge,
    val routing: NativeRoutingBridge,
    val fogPrep: NativeFogPrepBridge,
    val gazetteer: NativeGazetteerBridge? = null,
    val fogUnion: NativeFogUnionBridge? = null,
    val worldTileRouter: NativeWorldTileRouterBridge? = null,
)

class TraVerseAppGraph private constructor(
    val riderId: UuidV7,
    val localPreferences: AndroidLocalPreferences,
    val storagePaths: TraVerseStoragePaths,
    private val storageHandle: TraVerseStorageHandle,
    val redactor: TraVerseRedactor,
    val observabilityHub: ObservabilityHub,
    val clock: Clock,
    val idGenerator: UuidV7Generator,
    val entitlementEngine: EntitlementEngine,
    val deduplicator: MultiSourceDeduplicator,
    val startCellResolver: StartCellResolverPort,
    val atlasBackupService: AtlasBackupService,
    val nativeRecording: NativeRecordingBridge,
    val nativeFogPrepBridge: NativeFogPrepBridge,
    val nativeFogUnionBridge: NativeFogUnionBridge?,
    val worldTileRouterCoordinator: WorldTileRouterCoordinator,
    val demElevationProvider: DemElevationProvider,
    val regionPackHexIndex: RegionPackHexIndexPort,
    val h3: NativeH3Resolver,
    private val hexCenterLookup: (HexId) -> GeoCoordinate?,
    val gazetteerIndex: GazetteerIndexPort,
    val recordingAdapter: NativeRecordingAdapter,
    val circleClipperAdapter: NativeCircleClipperAdapter,
    val routingAdapter: NativeRoutingAdapter,
    internal val regionPackRouting: RegionPackRouting,
    val fogPrepAdapter: NativeFogPrepAdapter,
    val entitlementAdapter: RevenueCatEntitlementAdapter,
    val billingClient: AndroidRevenueCatClient?,
    val trialReminderScheduler: AndroidTrialReminderScheduler?,
    val locationSessionAdapter: LocationSessionAdapter,
    val healthKitAdapter: HealthKitAdapter,
    val atlasMapViewModel: AtlasMapViewModel,
    val activeRideHudViewModel: ActiveRideHudViewModel,
    private val activeRideHudUiEffectsChannel: Channel<ActiveRideHudEffect>,
    val postRideSummaryViewModel: PostRideSummaryViewModel,
    val rideProgressReader: RideProgressReader,
    private val mainRideProgressSource: MainRideProgressSource,
    val bulkImportViewModel: BulkImportViewModel,
    val privacyZoneViewModel: PrivacyZoneViewModel,
    val bikeGarageViewModel: BikeGarageViewModel,
    val rideHistoryViewModel: RideHistoryViewModel,
    val rideDetailViewModel: RideDetailViewModel,
    val atlasTimeLapseViewModel: AtlasTimeLapseViewModel,
    val timeLapseVideoExporter: AndroidTimeLapseMp4Exporter?,
    val paywallViewModel: PaywallViewModel,
    val regionPackManagerViewModel: RegionPackManagerViewModel,
    val regionPacksRoot: File,
    val regionPackCatalogClient: RegionPackCatalogClient,
    val regionPackDownloader: AndroidRegionPackDownloadAdapter,
    val regionPackInstallCoordinator: RegionPackInstallCoordinator,
    val maintenanceStore: MaintenanceWearController?,
    val voiceGuidanceController: RideVoiceGuidanceController,
    internal val phoneGuidance: AndroidPhoneGuidanceOwner?,
    private val _lastLiveCoordinate: MutableStateFlow<GeoCoordinate?>,
    private val _lastLocationSignal: MutableStateFlow<AndroidLocationSignalSample?>,
    private val activityTracker: CurrentActivityTracker?,
    private val uncaughtExceptionBridge: AndroidUncaughtExceptionHandlerBridge,
    private val appScope: CoroutineScope,
    private val ownsScope: Boolean,
) : AutoCloseable {
    internal val routeAdmission = AtlasRouteAdmission(storageHandle.repository, entitlementEngine)
    init {
        val monitor = routeAdmission
        val serialize: (() -> Unit) -> Unit = { change -> synchronized(monitor) { change() } }
        routingAdapter.bindRouteChanges(serialize)
        regionPackRouting.bindRouteChanges(serialize)
        localPreferences.bindRouteChanges(serialize)
        storageHandle.repository.bindRouteChanges(serialize)
        privacyZoneViewModel.bindRouteChanges(serialize)
    }

    private val closed = AtomicBoolean(false)
    private val activeThemeRef = AtomicReference<TvTheme>(TvTheme.Alabaster)
    private val hexCenterCache = ConcurrentHashMap<Long, GeoCoordinate>()

    fun updateActiveTheme(theme: TvTheme) {
        activeThemeRef.set(theme)
    }

    fun currentActiveTheme(): TvTheme = activeThemeRef.get()
    private val fogCellBatchCacheLock = Any()
    private val fogCellBatchCache = HashMap<Long, CachedFogCell>()

    private data class CachedFogCell(
        val cellId: Long,
        val res7Parent: Long,
        val res8Parent: Long,
        val latDeg: Double,
        val lonDeg: Double,
    )

    fun cachedHexCenter(hexId: HexId): GeoCoordinate? {
        hexCenterCache[hexId.raw]?.let { return it }
        val resolved = runCatching { hexCenterLookup(hexId) }.getOrNull() ?: return null
        hexCenterCache.putIfAbsent(hexId.raw, resolved)
        return resolved
    }

    /**
     * Delta batch H3 resolution (`tv_rec_cells_to_fog_inputs_batch`):
     * resolves all uncached IDs in 1 single JNI call on cold load + delta-only on live unlocks (0 per-frame JNI calls).
     */
    fun resolveFogCellsBatch(hexIds: Collection<HexId>): NativeBatchFogCellsResolved {
        if (hexIds.isEmpty()) {
            return NativeBatchFogCellsResolved(status = TvRecStatus.OK)
        }
        val missingList = ArrayList<Long>()
        synchronized(fogCellBatchCacheLock) {
            val seenMissing = HashSet<Long>()
            for (hex in hexIds) {
                val raw = hex.raw
                if (!fogCellBatchCache.containsKey(raw) && seenMissing.add(raw)) {
                    missingList.add(raw)
                }
            }
        }
        if (missingList.isNotEmpty()) {
            val missingArray = LongArray(missingList.size) { missingList[it] }
            val batch = runCatching { nativeRecording.cellsToFogInputsBatch(missingArray) }.getOrNull()
            if (batch != null && batch.status == TvRecStatus.OK && batch.count == missingArray.size) {
                synchronized(fogCellBatchCacheLock) {
                    for (i in 0 until batch.count) {
                        val id = batch.cellIds[i]
                        val lat = batch.latDeg[i]
                        val lon = batch.lonDeg[i]
                        if (lat.isFinite() && lon.isFinite()) {
                            fogCellBatchCache[id] = CachedFogCell(
                                cellId = id,
                                res7Parent = batch.res7Parents[i],
                                res8Parent = batch.res8Parents[i],
                                latDeg = lat,
                                lonDeg = lon,
                            )
                            hexCenterCache.putIfAbsent(id, GeoCoordinate(lat, lon))
                        }
                    }
                }
            } else {
                // Fallback for fake/stub recording bridges without batch H3 support in tests
                for (raw in missingArray) {
                    val hexId = HexId(raw)
                    val center = cachedHexCenter(hexId) ?: continue
                    val r7 = runCatching { nativeRecording.cellToParent(raw, 7) }.getOrDefault(raw)
                    val r8 = runCatching { nativeRecording.cellToParent(raw, 8) }.getOrDefault(raw)
                    synchronized(fogCellBatchCacheLock) {
                        fogCellBatchCache[raw] = CachedFogCell(
                            cellId = raw,
                            res7Parent = r7,
                            res8Parent = r8,
                            latDeg = center.latDeg,
                            lonDeg = center.lonDeg,
                        )
                    }
                }
            }
        }

        val resolvedItems = ArrayList<CachedFogCell>(hexIds.size)
        synchronized(fogCellBatchCacheLock) {
            val seen = HashSet<Long>(hexIds.size)
            for (hex in hexIds) {
                val raw = hex.raw
                if (!seen.add(raw)) continue
                fogCellBatchCache[raw]?.let { resolvedItems.add(it) }
            }
        }
        val n = resolvedItems.size
        val ids = LongArray(n)
        val res7 = LongArray(n)
        val res8 = LongArray(n)
        val lats = DoubleArray(n)
        val lons = DoubleArray(n)
        for (i in 0 until n) {
            val item = resolvedItems[i]
            ids[i] = item.cellId
            res7[i] = item.res7Parent
            res8[i] = item.res8Parent
            lats[i] = item.latDeg
            lons[i] = item.lonDeg
        }
        return NativeBatchFogCellsResolved(
            status = TvRecStatus.OK,
            cellIds = ids,
            res7Parents = res7,
            res8Parents = res8,
            latDeg = lats,
            lonDeg = lons,
        )
    }

    internal fun hexCenterCacheSize(): Int = hexCenterCache.size

    val lastLiveCoordinate: StateFlow<GeoCoordinate?> = _lastLiveCoordinate.asStateFlow()
    val lastLocationSignal: StateFlow<AndroidLocationSignalSample?> = _lastLocationSignal.asStateFlow()

    fun updateLastLiveCoordinate(coord: GeoCoordinate?) {
        _lastLiveCoordinate.value = coord
    }

    fun updateLastLocationSignal(signal: AndroidLocationSignalSample?) {
        _lastLocationSignal.value = signal
        if (signal?.coordinate != null) {
            _lastLiveCoordinate.value = signal.coordinate
        }
    }

    internal val regionPackDirectory: File
        get() = File(regionPacksRoot, localPreferences.activeRegionPackId)

    val worldMountedPacks: StateFlow<WorldMountedPacksSnapshot>
        get() = worldTileRouterCoordinator.state

    internal val foregroundRouting = ForegroundRoutingSession(regionPackRouting::open, regionPackRouting::close)

    suspend fun ensureRoutingOpenForPack(): Boolean = regionPackRouting.open()

    suspend fun ensureRoutingOpenForWaypoints(waypoints: List<GeoCoordinate>): Boolean =
        regionPackRouting.openForWaypoints(waypoints)

    fun computeMainDatabaseSizeBytes(): Long {
        val dbFile = storagePaths.mainDbFile
        val dbBytes = if (dbFile.isFile) dbFile.length() else 0L
        val walFile = File(dbFile.parentFile, "${dbFile.name}-wal")
        val walBytes = if (walFile.isFile) walFile.length() else 0L
        return (dbBytes + walBytes).coerceAtLeast(0L)
    }

    val activeRideHudEffects: Flow<ActiveRideHudEffect> = activeRideHudUiEffectsChannel.receiveAsFlow()
    val rideProgressRevisions = mainRideProgressSource.projectionRevisions

    val storage: StorageRepository
        get() = storageHandle.repository

    val isClosed: Boolean
        get() = closed.get()

    override fun close() {
        synchronized(routeAdmission) {
            if (!closed.compareAndSet(false, true)) return
            routeAdmission.close()
        }
        phoneGuidance?.close()
        mainRideProgressSource.close()
        voiceGuidanceController.shutdown()
        activityTracker?.close()
        uncaughtExceptionBridge.uninstall()
        observabilityHub.onAppBackgrounded()
        if (ownsScope) {
            appScope.cancel()
        }
        activeRideHudUiEffectsChannel.close()
        runBlocking {
            recordingAdapter.closeAllActiveSessions()
            regionPackRouting.close()
            fogPrepAdapter.close()
        }
        worldTileRouterCoordinator.close()
        storageHandle.close()
    }

    companion object {
        fun createForAndroid(
            context: Context,
            riderId: UuidV7? = null,
            localPreferences: AndroidLocalPreferences? = null,
            revenueCatApiKey: String = BuildConfig.TRAVERSE_REVENUECAT_ANDROID_KEY,
            revenueCatClient: RevenueCatClient? = null,
            healthKitClient: HealthKitSourceClient = UnavailableHealthKitClient,
            billingActions: BillingActionPort? = null,
            trialReminderScheduler: AndroidTrialReminderScheduler? = null,
            clock: Clock = Clock { System.currentTimeMillis() },
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
            regionPackHexIndex: RegionPackHexIndexPort? = null,
            demElevationProvider: DemElevationProvider? = null,
            startCellResolver: StartCellResolverPort? = null,
            trackHexResolver: TrackHexResolverPort? = null,
            hexCenterResolver: ((HexId) -> GeoCoordinate?)? = null,
            sentryEuDsn: String = BuildConfig.TRAVERSE_SENTRY_EU_DSN.ifBlank { SentryEuOptions.UNCONFIGURED_LOCAL_SPOOL_DSN },
            telemetryTransport: TelemetryTransport? = null,
            telemetryBackend: TelemetryBackendPort? = null,
            regionPackCdnBaseUrl: String? = null,
            regionPackHttpTransport: RegionPackHttpTransport? = null,
            voiceAnnouncer: RideVoiceAnnouncing? = null,
            onDiagnostic: ((String) -> Unit)? = null,
        ): TraVerseAppGraph {
            val paths = TraVerseStoragePaths.forAndroid(context)
            paths.walDirectory.mkdirs()
            paths.diagnosticsDirectory.mkdirs()

            val mainDriver = createAndroidDriver(context, paths.mainDbFile, MainDatabase.Schema)
            val hkDriver = createAndroidDriver(context, paths.healthKitDbFile, HealthKitDatabase.Schema)
            val cacheDriver = createAndroidDriver(context, paths.cacheDbFile, UnlockedHexCacheDatabase.Schema)
            val storageHandle = openStorageHandle(
                paths = paths,
                mainDriver = mainDriver,
                hkDriver = hkDriver,
                cacheDriver = cacheDriver,
            )

            // INVARIANT: ADR-005 §3.1 — load unified libtraverse_native_core.so once via NativeLoaderConfig.
            val jniBridge = JvmJniNativeBridge.load(NativeLoaderConfig.UNIFIED_LIBRARY_NAME)
            val nativeBridges = TraVerseNativeBridges(
                recording = jniBridge.recording,
                routing = jniBridge.routing,
                fogPrep = jniBridge.fogPrep,
                gazetteer = jniBridge.gazetteer,
                fogUnion = jniBridge.fogUnion,
                worldTileRouter = jniBridge.worldTileRouter,
            )

            val idGen = UuidV7Generator(clock)
            val isDebuggable = runCatching {
                (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
            }.getOrDefault(false)
            val envResolver = RuntimeEnvironmentResolver(
                isDebugBuild = isDebuggable,
                detector = AndroidInstallSourceDetector.forAndroidContext(context),
            )
            // INVARIANT: ADR-006 §3.1 — attach L0 C11 log sinks to native Vyukov MPSC Flight Recorder before creating any L0 handles.
            NativeFlightRecorderBridge.initAndAttachForProfile(envResolver.resolve())
            val redactor = TraVerseRedactor()
            val firewall = AllowlistPrivacyFirewall(redactor)
            val storageGuard = DiagnosticStorageGuard(JvmDiagnosticFileSystem(paths.diagnosticsDirectory))
            val appBuildVersion = "${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}"
            val resolvedBackend = telemetryBackend ?: createProductionTelemetryBackend(
                buildVersion = appBuildVersion,
                environmentResolver = envResolver,
                firewall = firewall,
                storageGuard = storageGuard,
                sentryEuDsn = sentryEuDsn,
                transport = telemetryTransport,
            )
            val obsHub = ObservabilityHub(
                buildVersion = appBuildVersion,
                environmentResolver = envResolver,
                clock = clock,
                monotonicClock = AndroidBootMonotonicClock,
                uuidGenerator = idGen,
                redactor = redactor,
                firewall = firewall,
                diagnosticStorageGuard = storageGuard,
                zipCodec = JvmDiagnosticZipCodec,
                telemetryBackend = resolvedBackend,
                nativeBridge = NativeFlightRecorderBridge,
                blackBoxFilePath = paths.blackBoxFile.absolutePath,
            )
            AndroidApplicationExitInfoCollector.forAndroidContext(context, paths.walDirectory)
                .collectAndRecord(obsHub)
            obsHub.scheduleAsyncRemoteFlush()

            val metadataCdnUrl = runCatching {
                val appInfo = context.packageManager.getApplicationInfo(
                    context.packageName,
                    android.content.pm.PackageManager.GET_META_DATA,
                )
                appInfo.metaData?.getString(RegionPackCatalogClient.CDN_URL_ENV_KEY)
            }.getOrNull()
            val resolvedCdnUrl = RegionPackCatalogClient.resolveConfiguredBaseUrl(
                explicitUrl = regionPackCdnBaseUrl,
                metadataUrl = metadataCdnUrl,
                buildConfigUrl = BuildConfig.TRAVERSE_REGION_PACK_CDN_URL,
            )

            val activityTracker = CurrentActivityTracker(context.applicationContext as? Application)
            val liveBillingClient = if (revenueCatClient == null || billingActions == null) {
                AndroidRevenueCatClient(
                    apiKey = revenueCatApiKey,
                    identityStore = KeystoreBillingIdentityStore(context, idGen),
                    backend = LiveAndroidRevenueCatBackend(context, activityTracker::current),
                    redactor = redactor,
                    onDiagnostic = onDiagnostic,
                )
            } else {
                revenueCatClient as? AndroidRevenueCatClient
            }
            val resolvedTrialReminder = trialReminderScheduler ?: AndroidTrialReminderScheduler(
                gateway = AndroidAlarmManagerTrialReminderGateway(context),
                clock = clock,
                redactor = redactor,
            )

            val resolvedPrefs = localPreferences ?: AndroidLocalPreferences(context)
            val resolvedRiderId = riderId ?: resolvedPrefs.getOrCreateRiderId(idGen)
            val sqliteMaintenanceStore = SqliteMaintenanceScheduleStore(
                storage = storageHandle.repository,
                idGenerator = idGen,
                clock = clock,
                legacyJsonFile = paths.maintenanceStoreFile,
            )

            return create(
                riderId = resolvedRiderId,
                localPreferences = resolvedPrefs,
                storageHandle = storageHandle,
                nativeBridges = nativeBridges,
                androidContext = context.applicationContext,
                revenueCatClient = revenueCatClient ?: liveBillingClient ?: FailOpenOfflineRevenueCatClient,
                healthKitClient = healthKitClient,
                billingActions = billingActions ?: liveBillingClient ?: UnconfiguredBillingActionPort,
                trialReminderScheduler = resolvedTrialReminder,
                activityTracker = activityTracker,
                clock = clock,
                idGenerator = idGen,
                parentScope = CoroutineScope(SupervisorJob() + dispatcher),
                ownsScope = true,
                regionPackHexIndex = regionPackHexIndex,
                demElevationProvider = demElevationProvider,
                startCellResolver = startCellResolver,
                trackHexResolver = trackHexResolver,
                hexCenterResolver = hexCenterResolver,
                checkpointStore = FileImportCheckpointStore(paths.importCheckpointsFile),
                scheduleStore = sqliteMaintenanceStore,
                observabilityHub = obsHub,
                regionPackCdnBaseUrl = resolvedCdnUrl,
                regionPackHttpTransport = regionPackHttpTransport,
                voiceAnnouncer = voiceAnnouncer ?: AndroidOfflineVoiceAnnouncer(context),
                onDiagnostic = onDiagnostic,
            )
        }

        internal fun createProductionTelemetryBackend(
            buildVersion: String,
            environmentResolver: RuntimeEnvironmentResolver,
            firewall: AllowlistPrivacyFirewall,
            storageGuard: DiagnosticStorageGuard,
            sentryEuDsn: String = SentryEuOptions.UNCONFIGURED_LOCAL_SPOOL_DSN,
            transport: TelemetryTransport? = null,
        ): SentryEuAllowlistAdapter {
            val env = environmentResolver.resolve()
            val effectiveDsn = if (SentryEuOptions.isValidEuDsn(sentryEuDsn)) {
                sentryEuDsn.trim()
            } else {
                SentryEuOptions.UNCONFIGURED_LOCAL_SPOOL_DSN
            }
            val resolvedTransport = transport ?: JvmDiskBackedSentryEuTransport(
                dsn = effectiveDsn,
                storageGuard = storageGuard,
            )
            // INVARIANT: ADR-006 §4.4 bans custom POSIX SIGSEGV/SIGABRT handlers; native inproc capture activates when vendor Sentry NDK transport is bound.
            return SentryEuAllowlistAdapter(
                options = SentryEuOptions(
                    dsn = effectiveDsn,
                    environment = env,
                    releaseBuild = "$buildVersion-${env.buildSuffix}",
                    ndkInprocEnabled = resolvedTransport.supportsNativeInprocCrashCapture,
                ),
                firewall = firewall,
                transport = resolvedTransport,
            )
        }

        internal fun openStorageHandle(
            paths: TraVerseStoragePaths,
            mainDriver: SqlDriver,
            hkDriver: SqlDriver,
            cacheDriver: SqlDriver,
        ): TraVerseStorageHandle {
            val repository = StorageRepository(
                mainDb = MainDatabase(mainDriver),
                hkDb = HealthKitDatabase(hkDriver),
                cacheDb = UnlockedHexCacheDatabase(cacheDriver),
            )
            // INVARIANT: ADR-003 §2.1–2.2 — rebuild unlocked_hexes from witnesses on open in case cacheDir was evicted or restored from backup.
            runBlocking {
                repository.rebuildUnlockedHexes()
            }
            return TraVerseStorageHandle(
                repository = repository,
                paths = paths,
                closeDrivers = {
                    mainDriver.close()
                    hkDriver.close()
                    cacheDriver.close()
                },
            )
        }

        fun create(
            riderId: UuidV7,
            storageHandle: TraVerseStorageHandle,
            nativeBridges: TraVerseNativeBridges,
            androidContext: Context? = null,
            localPreferences: AndroidLocalPreferences = AndroidLocalPreferences.inMemory(),
            timeLapseVideoExporter: TimeLapseVideoExporterPort? = null,
            revenueCatClient: RevenueCatClient = FailOpenOfflineRevenueCatClient,
            healthKitClient: HealthKitSourceClient = UnavailableHealthKitClient,
            billingActions: BillingActionPort = UnconfiguredBillingActionPort,
            trialReminderScheduler: AndroidTrialReminderScheduler? = null,
            activityTracker: CurrentActivityTracker? = null,
            clock: Clock = Clock { System.currentTimeMillis() },
            idGenerator: UuidV7Generator = UuidV7Generator(clock),
            random: Random = Random.Default,
            parentScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            ownsScope: Boolean = true,
            regionPackHexIndex: RegionPackHexIndexPort? = null,
            demElevationProvider: DemElevationProvider? = null,
            startCellResolver: StartCellResolverPort? = null,
            trackHexResolver: TrackHexResolverPort? = null,
            hexCenterResolver: ((HexId) -> GeoCoordinate?)? = null,
            checkpointStore: ImportCheckpointStore = FileImportCheckpointStore(storageHandle.paths.importCheckpointsFile),
            scheduleStore: MaintenanceScheduleStore = SqliteMaintenanceScheduleStore(
                storage = storageHandle.repository,
                idGenerator = idGenerator,
                clock = clock,
                legacyJsonFile = storageHandle.paths.maintenanceStoreFile,
            ),
            observabilityHub: ObservabilityHub? = null,
            nativeFlightRecorder: NativeFlightRecorderPort? = null,
            sentryEuDsn: String = SentryEuOptions.UNCONFIGURED_LOCAL_SPOOL_DSN,
            telemetryTransport: TelemetryTransport? = null,
            telemetryBackend: TelemetryBackendPort? = null,
            monotonicClock: MonotonicClock = JvmMonotonicClock,
            regionPackCdnBaseUrl: String? = RegionPackCatalogClient.resolveConfiguredBaseUrl(
                buildConfigUrl = BuildConfig.TRAVERSE_REGION_PACK_CDN_URL,
            ),
            regionPackHttpTransport: RegionPackHttpTransport? = null,
            voiceAnnouncer: RideVoiceAnnouncing = NoOpRideVoiceAnnouncer,
            onDiagnostic: ((String) -> Unit)? = null,
        ): TraVerseAppGraph {
            val redactor = TraVerseRedactor()
            val firewall = AllowlistPrivacyFirewall(redactor)
            val envResolver = RuntimeEnvironmentResolver(isDebugBuild = false)
            val storageGuard = DiagnosticStorageGuard(
                JvmDiagnosticFileSystem(storageHandle.paths.diagnosticsDirectory),
            )
            val appBuildVersion = "${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}"
            val resolvedBackend = telemetryBackend ?: createProductionTelemetryBackend(
                buildVersion = appBuildVersion,
                environmentResolver = envResolver,
                firewall = firewall,
                storageGuard = storageGuard,
                sentryEuDsn = sentryEuDsn,
                transport = telemetryTransport,
            )
            val resolvedObsHub = observabilityHub ?: run {
                val blackBoxPath = if (nativeFlightRecorder != null) {
                    storageHandle.paths.diagnosticsDirectory.mkdirs()
                    storageHandle.paths.blackBoxFile.absolutePath
                } else {
                    null
                }
                ObservabilityHub(
                    buildVersion = appBuildVersion,
                    environmentResolver = envResolver,
                    clock = clock,
                    monotonicClock = monotonicClock,
                    uuidGenerator = idGenerator,
                    redactor = redactor,
                    firewall = firewall,
                    diagnosticStorageGuard = storageGuard,
                    zipCodec = JvmDiagnosticZipCodec,
                    telemetryBackend = resolvedBackend,
                    nativeBridge = nativeFlightRecorder,
                    blackBoxFilePath = blackBoxPath,
                )
            }
            resolvedObsHub.scheduleAsyncRemoteFlush()
            val uncaughtExceptionBridge = AndroidUncaughtExceptionHandlerBridge().apply {
                install(resolvedObsHub)
            }
            val entitlementEngine = EntitlementEngine(clock)
            val deduplicator = MultiSourceDeduplicator()
            val atlasBackupService = AtlasBackupService(
                storage = storageHandle.repository,
                zipCodec = JvmZipArchiveCodec(),
                deduplicator = deduplicator,
            )

            val notifyNativeDrain: () -> Unit = {
                resolvedObsHub.notifyNativeDrainAvailable()
            }
            val diagnosticHook: (String) -> Unit = { message ->
                notifyNativeDrain()
                onDiagnostic?.invoke(message)
            }
            val observedRecordingBridge = ObservabilityNotifyingRecordingBridge(nativeBridges.recording, notifyNativeDrain)
            val regionPacksRoot = File(
                storageHandle.paths.mainDbFile.parentFile?.parentFile ?: storageHandle.paths.mainDbFile.parentFile,
                "region_packs",
            )
            val resolvedRegionPackTransport = regionPackHttpTransport ?: HttpUrlConnectionRegionPackTransport()
            val regionPackCatalogClient = RegionPackCatalogClient(
                baseUrl = regionPackCdnBaseUrl,
                cacheFile = File(regionPacksRoot, ".catalog-cache.json"),
                transport = resolvedRegionPackTransport,
            )
            val installCoordinatorRef = AtomicReference<RegionPackInstallCoordinator?>(null)
            val activeManagerProgressSink = AtomicReference<((Double) -> Unit)?>(null)
            val regionPackDownloader = AndroidRegionPackDownloadAdapter(
                root = regionPacksRoot,
                catalogClient = regionPackCatalogClient,
                transport = resolvedRegionPackTransport,
                onByteProgress = { downloadedBytes, totalBytes ->
                    if (totalBytes > 0L) {
                        val fraction = (downloadedBytes.toDouble() / totalBytes.toDouble()).coerceIn(0.0, 1.0)
                        activeManagerProgressSink.get()?.invoke(fraction)
                    }
                    installCoordinatorRef.get()?.onByteProgress(downloadedBytes, totalBytes)
                },
                onPackInstalled = { metadata ->
                    installCoordinatorRef.get()?.persistInstalledPack(metadata)
                },
            )
            val resolvedDemProvider = demElevationProvider ?: RegionPackDemProvider(
                regionPacksRoot = regionPacksRoot,
                bridge = observedRecordingBridge,
                onDiagnostic = diagnosticHook,
            )
            val resolvedRegionPackHexIndex = regionPackHexIndex
                ?: (resolvedDemProvider as? RegionPackDemProvider)?.let { dem ->
                    RegionPackHexIndexPort { packId, unlocked ->
                        dem.countUnlockedHexesInPack(packId, unlocked)
                    }
                }
                ?: RegionPackHexIndexPort { _, _ -> null }
            val h3 = NativeH3Resolver(observedRecordingBridge)
            val resolvedStart = startCellResolver ?: StartCellResolverPort { point ->
                h3.cell(GeoCoordinate(point.latDeg, point.lonDeg), 8)
            }
            val observedRoutingBridge = ObservabilityNotifyingRoutingBridge(nativeBridges.routing, notifyNativeDrain)
            val observedFogPrepBridge = ObservabilityNotifyingFogPrepBridge(nativeBridges.fogPrep, notifyNativeDrain)

            val recordingAdapter = NativeRecordingAdapter(
                bridge = observedRecordingBridge,
                walDirectory = storageHandle.paths.walDirectory.absolutePath,
                uuidGenerator = idGenerator,
                redactor = redactor,
                elevationProvider = resolvedDemProvider,
                onDiagnostic = diagnosticHook,
            )
            val circleClipperAdapter = NativeCircleClipperAdapter(
                bridge = observedRecordingBridge,
                hexCenterResolver = hexCenterResolver ?: h3::center,
            )
            val routingAdapter = NativeRoutingAdapter(
                bridge = observedRoutingBridge,
                clock = clock,
                uuidGenerator = idGenerator,
                redactor = redactor,
                onDiagnostic = diagnosticHook,
            )
            val fogPrepAdapter = NativeFogPrepAdapter(
                bridge = observedFogPrepBridge,
            )
            val entitlementAdapter = RevenueCatEntitlementAdapter(
                client = revenueCatClient,
                redactor = redactor,
                onDiagnostic = onDiagnostic,
            )
            val locationSessionAdapter = LocationSessionAdapter(
                recordingPort = recordingAdapter,
                redactor = redactor,
                onDiagnostic = onDiagnostic,
            )
            val healthKitAdapter = HealthKitAdapter(
                client = healthKitClient,
                storagePort = storageHandle.repository,
                clock = clock,
                uuidGenerator = idGenerator,
                redactor = redactor,
                deduplicator = deduplicator,
                onDiagnostic = onDiagnostic,
            )

            val vmScope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[kotlinx.coroutines.Job]))

            val rawHexCenter = hexCenterResolver ?: h3::center
            val sharedHexCenterCache = ConcurrentHashMap<Long, GeoCoordinate>()
            val cachedHexCenterResolver: (HexId) -> GeoCoordinate? = { hexId ->
                sharedHexCenterCache[hexId.raw] ?: runCatching { rawHexCenter(hexId) }.getOrNull()?.also { coord ->
                    sharedHexCenterCache.putIfAbsent(hexId.raw, coord)
                }
            }
            val effectiveGazetteerBridge = nativeBridges.gazetteer ?: object : NativeGazetteerBridge {
                override fun buildFromPmtiles(
                    pmtilesPath: String,
                    outputBinPath: String,
                ): NativeGazetteerBuildOutcome = NativeGazetteerBuildOutcome(status = TvGazetteerStatus.ERR_UNSUPPORTED)
            }
            val gazetteerIndex: GazetteerIndexPort = JvmGazetteerIndexFactory.create(
                bridge = effectiveGazetteerBridge,
                redactor = redactor,
                onDiagnostic = diagnosticHook,
            )
            val atlasGazetteerPort = AtlasGazetteerPort { packId ->
                val canonicalPmtiles = WorldPackPathCanonicalizer.canonicalizeBasemapPmtiles(regionPacksRoot, packId)
                val packDir = canonicalPmtiles?.parentFile ?: File(regionPacksRoot, packId)
                withContext(Dispatchers.IO) {
                    if (canonicalPmtiles != null && canonicalPmtiles.isFile) {
                        runCatching {
                            gazetteerIndex.ensureBuilt(
                                packDir = packDir.path,
                                pmtilesPath = canonicalPmtiles.path,
                            )
                        }
                    }
                    runCatching { gazetteerIndex.loadEntries(packDir.path) }.getOrDefault(emptyList())
                }
            }
            data class CachedGazetteerSource(
                val pmtilesLen: Long,
                val pmtilesMtime: Long,
                val source: PackGazetteerSource,
            )
            val gazetteerSourceCache = ConcurrentHashMap<String, CachedGazetteerSource>()
            val multiPackGazetteerPort = MultiPackGazetteerPort { downloadedPackIds, _ ->
                withContext(Dispatchers.IO) {
                    val catalogById = installCoordinatorRef.get()?.catalog?.value?.packs?.associateBy { it.packId }.orEmpty()
                    val candidateIds = linkedSetOf<String>()
                    downloadedPackIds.filter(RegionPackPathValidator::isValidPackId).forEach(candidateIds::add)
                    installCoordinatorRef.get()?.installedPackIdsOnDisk()?.sorted()?.forEach(candidateIds::add)
                    val sources = ArrayList<PackGazetteerSource>(candidateIds.size)
                    for (packId in candidateIds) {
                        val canonicalPmtiles = WorldPackPathCanonicalizer.canonicalizeBasemapPmtiles(regionPacksRoot, packId)
                            ?: continue
                        val canonicalPackDir = canonicalPmtiles.parentFile ?: continue
                        val len = canonicalPmtiles.length()
                        val mtime = canonicalPmtiles.lastModified()
                        val cached = gazetteerSourceCache[packId]
                        if (cached != null && cached.pmtilesLen == len && cached.pmtilesMtime == mtime) {
                            sources += cached.source
                            continue
                        }
                        runCatching {
                            gazetteerIndex.ensureBuilt(
                                packDir = canonicalPackDir.path,
                                pmtilesPath = canonicalPmtiles.path,
                            )
                        }
                        val entries = runCatching { gazetteerIndex.loadEntries(canonicalPackDir.path) }.getOrDefault(emptyList())
                        if (entries.isEmpty()) continue
                        val catalogEntry = catalogById[packId]
                        val meta = RegionPackManifestParser.parseInstalledDirectory(
                            packDirectory = canonicalPackDir,
                            catalogEntry = catalogEntry,
                        )
                        val box = meta?.bbox ?: catalogEntry?.bbox ?: RegionPackManifestParser.fallbackBBoxFor(packId)
                            ?: continue
                        val regionLabel = meta?.displayName
                            ?: catalogEntry?.displayName
                            ?: RegionPackDisplayNames.localizedName(packId)
                        val source = PackGazetteerSource(
                            packId = packId,
                            regionLabel = regionLabel,
                            bbox = RegionBBox(
                                minLat = box.minLat,
                                maxLat = box.maxLat,
                                minLon = box.minLon,
                                maxLon = box.maxLon,
                            ),
                            entries = entries,
                        )
                        gazetteerSourceCache[packId] = CachedGazetteerSource(
                            pmtilesLen = len,
                            pmtilesMtime = mtime,
                            source = source,
                        )
                        sources += source
                    }
                    sources
                }
            }
            val graphRef = AtomicReference<TraVerseAppGraph?>(null)
            val worldTileRouterCoordinator = WorldTileRouterCoordinator(
                regionPacksRoot = regionPacksRoot,
                routerBridge = nativeBridges.worldTileRouter,
                catalogProvider = { installCoordinatorRef.get()?.catalog?.value },
                onDiagnostic = diagnosticHook,
                bindGlobalCallFactory = androidContext != null || nativeBridges.worldTileRouter != null,
            )
            val cacheFile = storageHandle.paths.cacheDbFile.absoluteFile
            val regionPackRouting = RegionPackRouting(
                packDirectoryProvider = { File(regionPacksRoot, localPreferences.activeRegionPackId) },
                preferredRevision = { localPreferences.activeRegionPackRevision },
                cache = cacheFile.parentFile?.let { it.parentFile ?: it } ?: cacheFile,
                adapter = NativeRoutingActor(routingAdapter),
                regionPacksRootProvider = { regionPacksRoot },
                catalogProvider = { installCoordinatorRef.get()?.catalog?.value },
            )
            regionPackDownloader.bindRouting(regionPackRouting)
            val neighborResolver = HexNeighborResolver { cell ->
                runCatching { h3.gridDiskK1(cell) }.getOrDefault(emptyList())
            }
            val atlasMapViewModel = AtlasMapViewModel(
                riderId = riderId,
                storagePort = storageHandle.repository,
                routingEngine = regionPackRouting,
                redactor = redactor,
                scope = vmScope,
                regionPackHexIndex = resolvedRegionPackHexIndex,
                cellResolver = { coord -> runCatching { h3.cell(coord, 10) }.getOrNull() },
                hexCenterResolver = cachedHexCenterResolver,
                elevationResolver = { lat, lon -> resolvedDemProvider.elevationMeters(lat, lon) },
                rideableHexSnapshotProvider = { packId ->
                    (resolvedDemProvider as? RegionPackDemProvider)?.rideableHexSnapshot(packId)
                },
                neighborResolver = neighborResolver,
                entitlementEngine = entitlementEngine,
                clock = clock,
                waypointIdGenerator = idGenerator::next,
                gazetteerPort = atlasGazetteerPort,
                multiPackGazetteerPort = multiPackGazetteerPort,
            ).apply {
                onIntent(AtlasMapIntent.SetRoutingPreferences(localPreferences.routingPreferences))
            }
            val lastLiveCoordFlow = MutableStateFlow<GeoCoordinate?>(null)
            val lastLocationSignalFlow = MutableStateFlow<AndroidLocationSignalSample?>(null)
            val regionPackInstallCoordinator = RegionPackInstallCoordinator(
                regionPacksRoot = regionPacksRoot,
                defaultPackId = localPreferences.activeRegionPackId,
                catalogClient = regionPackCatalogClient,
                downloadPack = regionPackDownloader::resumeDownload,
                storage = storageHandle.repository,
                clock = clock,
                redactor = redactor,
                scope = vmScope,
                onAtlasReload = {
                    atlasMapViewModel.onIntent(AtlasMapIntent.Load)
                    atlasMapViewModel.onIntent(AtlasMapIntent.RefreshMultiPackGazetteer())
                },
                demHexCountProvider = { packId ->
                    (resolvedDemProvider as? RegionPackDemProvider)?.totalRideableHexCount(packId)
                },
                onActivePackIdChanged = { packId ->
                    localPreferences.activeRegionPackId = packId
                },
                activePackIdProvider = { localPreferences.activeRegionPackId },
                lastKnownLocationProvider = { lastLiveCoordFlow.value },
                onPacksChanged = {
                    worldTileRouterCoordinator.refreshFromDisk()
                },
                onPackMounted = { mountedMeta ->
                    val opened = runCatching { graphRef.get()?.ensureRoutingOpenForPack() == true }
                        .getOrDefault(false)
                    if (!opened) {
                        diagnosticHook("region-pack-routing: pack mounted but routing actor did not open")
                    }
                    // Lazy background gazetteer build (< 45 ms) when a region pack mounts.
                    vmScope.launch(Dispatchers.IO) {
                        val canonicalPmtiles = WorldPackPathCanonicalizer.canonicalizeBasemapPmtiles(
                            regionPacksRoot = regionPacksRoot,
                            packId = mountedMeta.packId,
                        )
                        val packDirPath = canonicalPmtiles?.parentFile?.path
                        if (canonicalPmtiles != null && canonicalPmtiles.isFile && packDirPath != null) {
                            runCatching {
                                gazetteerIndex.ensureBuilt(
                                    packDir = packDirPath,
                                    pmtilesPath = canonicalPmtiles.path,
                                )
                            }
                            atlasMapViewModel.onIntent(AtlasMapIntent.RefreshMultiPackGazetteer())
                        }
                    }
                },
            )
            installCoordinatorRef.set(regionPackInstallCoordinator)
            val phoneVoiceOwnership = AndroidRideVoiceOwnership(voiceAnnouncer)
            val legacyHudRouting = object : RoutingEnginePort by regionPackRouting {
                override suspend fun computeRouteWithPreferences(
                    waypoints: List<GeoCoordinate>,
                    profile: BikeValhallaProfile,
                    preferences: RoutingPreferences,
                    maxAlternates: Int,
                ): ComputedRouteCandidates? {
                    if (phoneVoiceOwnership.phoneOwnsVoice) return null
                    return regionPackRouting.computeRouteWithPreferences(waypoints, profile, preferences, maxAlternates)
                        ?.takeUnless { phoneVoiceOwnership.phoneOwnsVoice }
                }
            }
            val voiceGuidanceController = RideVoiceGuidanceController(
                announcer = phoneVoiceOwnership,
                localPreferences = localPreferences,
                clock = clock,
            )
            val lifecycleRecordingPort = AndroidRideRecordingPort(
                delegate = recordingAdapter,
                observabilityHub = resolvedObsHub,
                beforeFirstFix = { rideId ->
                    val hud = graphRef.get()?.activeRideHudViewModel?.uiState?.value
                    if (hud != null && hud.activeRideId == rideId) {
                        hud.selectedBikeId?.let { bikeId ->
                            AndroidWalCrashRecovery.saveBikeSelection(storageHandle.paths.walDirectory, rideId, bikeId)
                        }
                    }
                },
            )
            val activeRideHudViewModel = ActiveRideHudViewModel(
                recordingPort = lifecycleRecordingPort,
                storagePort = storageHandle.repository,
                entitlementEngine = entitlementEngine,
                clock = clock,
                idGenerator = idGenerator,
                redactor = redactor,
                scope = vmScope,
                startCellResolver = resolvedStart,
                routingEngine = legacyHudRouting,
                voiceLocale = defaultVoiceLocale(),
                autoPauseEnabledByDefault = localPreferences.isAutoPauseEnabled,
                elevationResolver = { lat, lon -> resolvedDemProvider.elevationMeters(lat, lon) },
                neighborResolver = neighborResolver,
                regionPackHexIndex = resolvedRegionPackHexIndex,
            )
            // INVARIANT: ADR-006 §4.3 — mirror canonical HUD active-ride phase (RECORDING/PAUSED/FINALIZING -> IDLE/SUMMARY) so failed finalize/resume never unblocks non-fatal network I/O during an active Ride.
            var wasRideActive = false
            var lastVoiceRoute: Route? = null
            vmScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                activeRideHudViewModel.uiState.collect { hudState ->
                    val isNowActive = hudState.isRideActive
                    if (isNowActive && !wasRideActive) {
                        wasRideActive = true
                        resolvedObsHub.onRideStarted()
                    } else if (!isNowActive && (wasRideActive || resolvedObsHub.isRideActive())) {
                        wasRideActive = false
                        resolvedObsHub.onRideFinished()
                    }
                    val voiceRoute = hudState.activeRoute.takeIf { isNowActive }
                    if (lastVoiceRoute != voiceRoute) {
                        lastVoiceRoute = voiceRoute
                        voiceGuidanceController.updatePlannedRoute(voiceRoute?.let {
                            QuestRouteMetricsCalculator.decodePolyline(it.encodedPolyline, it.polylinePrecision)
                        }.orEmpty())
                    }
                    voiceGuidanceController.setViewModelOwnsRouteVoiceCues(voiceRoute != null)
                    voiceGuidanceController.onHudStateChanged(
                        state = hudState,
                        latestCoordinate = lastLiveCoordFlow.value,
                    )
                }
            }
            // INVARIANT: ADR-003 §2.3 — unlink finalized/discarded WAL immediately in Application-scoped TraVerseAppGraph (even if Activity is recreating) and buffer UI lifecycle effects in Channel.BUFFERED so 0 UI subscribers never drop RideFinalized/EmptyRideDiscarded.
            val activeRideHudUiEffectsChannel = Channel<ActiveRideHudEffect>(Channel.BUFFERED)
            vmScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                activeRideHudViewModel.effects.collect { effect ->
                    when (effect) {
                        is ActiveRideHudEffect.VoiceCue -> {
                            if (activeRideHudViewModel.uiState.value.phase == RideRecordingPhase.RECORDING) {
                                voiceGuidanceController.speakExternalUtterance(effect.utterance)
                            }
                        }
                        is ActiveRideHudEffect.RouteRecalculated -> Unit
                        is ActiveRideHudEffect.WalAppendRejected -> Unit
                        is ActiveRideHudEffect.RideFinalized -> {
                            // WHY: runs on vmScope's background dispatcher (Dispatchers.Default in prod, StandardTestDispatcher in tests) — off Main thread and race-free without hopping to Dispatchers.IO.
                            AndroidWalCrashRecovery.deleteWalFile(storageHandle.paths.walDirectory, effect.ride.id)
                            activeRideHudUiEffectsChannel.trySend(effect)
                        }
                        is ActiveRideHudEffect.EmptyRideDiscarded -> {
                            AndroidWalCrashRecovery.deleteWalFile(storageHandle.paths.walDirectory, effect.rideId)
                            activeRideHudUiEffectsChannel.trySend(effect)
                        }
                        else -> {
                            activeRideHudUiEffectsChannel.trySend(effect)
                        }
                    }
                }
            }
            val mainRideProgress = storageHandle.repository.observeMainRideProgress(riderId, vmScope)
            val rideProgressReader = RideProgressReader(object : ConfirmedProgressSource {
                override fun currentSnapshot() = mainRideProgress.currentSnapshot()

                override fun currentProjection() = mainRideProgress.currentProjection()
            })
            val postRideSummaryViewModel = PostRideSummaryViewModel(
                storagePort = storageHandle.repository,
                circleClipper = circleClipperAdapter,
                redactor = redactor,
                scope = vmScope,
                trackHexResolver = trackHexResolver ?: TrackHexResolverPort { h3.confirmedDescentCells(it) },
                res7ParentResolver = { hex -> h3.parent(hex, 7) },
                regionPackHexIndex = resolvedRegionPackHexIndex,
                elevationResolver = { lat, lon -> resolvedDemProvider.elevationMeters(lat, lon) },
                autoPauseEnabledProvider = { localPreferences.isAutoPauseEnabled },
                refreshConfirmedProgress = mainRideProgress::requestRefresh,
            )
            val bulkImportViewModel = BulkImportViewModel(
                storagePort = storageHandle.repository,
                deduplicator = deduplicator,
                clock = clock,
                idGenerator = idGenerator,
                redactor = redactor,
                scope = vmScope,
                checkpointStore = checkpointStore,
            )
            val privacyZoneViewModel = PrivacyZoneViewModel(
                storagePort = storageHandle.repository,
                entitlementEngine = entitlementEngine,
                clock = clock,
                idGenerator = idGenerator,
                redactor = redactor,
                scope = vmScope,
                random = random,
                diagnosticSink = onDiagnostic,
            )
            val phoneGuidance = androidContext?.let { context ->
                AndroidPhoneGuidanceOwner(
                    activeRideHudViewModel.uiState,
                    privacyZoneViewModel.uiState,
                    android.os.SystemClock::elapsedRealtime,
                    phoneVoiceOwnership,
                ).apply {
                    start(CoroutineScope(vmScope.coroutineContext + Dispatchers.Main.immediate)) { output ->
                        val effects = AndroidPhoneGuidanceEffects.create(
                            context = context, lifecycle = null, output = output,
                            hapticView = { activityTracker?.current()?.window?.decorView },
                            voiceEnabled = { voiceGuidanceController.isVoiceEnabled.value },
                        )
                        AndroidPhoneGuidanceEffectsBinding(effects, effects, effects::close)
                    }
                }
            }
            val bikeGarageViewModel = BikeGarageViewModel(
                storagePort = storageHandle.repository,
                scheduleStore = scheduleStore,
                entitlementEngine = entitlementEngine,
                clock = clock,
                idGenerator = idGenerator,
                redactor = redactor,
                scope = vmScope,
            )
            val rideHistoryViewModel = RideHistoryViewModel(
                storagePort = storageHandle.repository,
                redactor = redactor,
                scope = vmScope,
            )
            val rideDetailViewModel = RideDetailViewModel(
                storagePort = storageHandle.repository,
                circleClipper = circleClipperAdapter,
                redactor = redactor,
                scope = vmScope,
                elevationResolver = { lat, lon -> resolvedDemProvider.elevationMeters(lat, lon) },
                onRepeatRideAsRoute = { ride, reverse ->
                    atlasMapViewModel.onIntent(
                        AtlasMapIntent.RepeatPastRideAsRoute(
                            rideId = ride.id.value,
                            reverse = reverse,
                        ),
                    )
                },
            )
            val defaultTimeLapseExporter = AndroidTimeLapseMp4Exporter(
                context = androidContext,
                cacheDir = storageHandle.paths.cacheDbFile.parentFile?.parentFile
                    ?: storageHandle.paths.cacheDbFile.parentFile
                    ?: androidContext?.cacheDir
                    ?: File(System.getProperty("java.io.tmpdir") ?: "/tmp"),
                recordingBridge = observedRecordingBridge,
                fogPrepBridge = observedFogPrepBridge,
                fogUnionBridge = nativeBridges.fogUnion,
                gazetteerIndex = gazetteerIndex,
                activePackDirProvider = {
                    val state = regionPackInstallCoordinator.uiState.value
                    val packId = (state as? RegionPackDownloadUiState.Installed)?.packDir?.name
                        ?: localPreferences.activeRegionPackId
                    WorldPackPathCanonicalizer.canonicalizeBasemapPmtiles(regionPacksRoot, packId)?.parentFile
                },
                worldSnapshotProvider = {
                    worldTileRouterCoordinator.state.value
                },
                activeThemeProvider = {
                    graphRef.get()?.currentActiveTheme() ?: TvTheme.Alabaster
                },
            )
            val atlasTimeLapseViewModel = AtlasTimeLapseViewModel(
                storagePort = storageHandle.repository,
                redactor = redactor,
                scope = vmScope,
                hexCenterResolver = cachedHexCenterResolver,
                privacyTrimSeed = clock.nowEpochMs(),
                maskPrivacyZonesByDefault = true,
                clock = clock,
                videoExporter = timeLapseVideoExporter ?: defaultTimeLapseExporter,
            )
            val paywallViewModel = PaywallViewModel(
                storagePort = storageHandle.repository,
                entitlementProvider = entitlementAdapter,
                billingActions = billingActions,
                entitlementEngine = entitlementEngine,
                redactor = redactor,
                scope = vmScope,
            )
            val regionPackTransferPort = object : RegionPackTransferPort {
                override suspend fun loadCatalog(): List<RegionPackCatalogDescriptor> {
                    val catalog = runCatching { regionPackCatalogClient.fetchCatalog() }.getOrNull()
                        ?: runCatching { regionPackCatalogClient.loadCachedCatalog() }.getOrNull()
                        ?: return AndroidRegionPackDownloadAdapter.FALLBACK_CATALOG_DESCRIPTORS
                    val remote = catalog.packs.map { entry ->
                        RegionPackCatalogDescriptor(
                            packId = entry.packId,
                            displayName = entry.displayName,
                            sizeBytes = entry.totalBytes,
                            totalRideableHexCount = entry.hexCount.toLong(),
                            packVersion = entry.epoch,
                            graphEpochId = entry.epoch,
                            minLatDeg = entry.bbox.minLat,
                            maxLatDeg = entry.bbox.maxLat,
                            minLonDeg = entry.bbox.minLon,
                            maxLonDeg = entry.bbox.maxLon,
                            regionGroup = entry.regionGroup,
                        )
                    }
                    return remote.ifEmpty { AndroidRegionPackDownloadAdapter.FALLBACK_CATALOG_DESCRIPTORS }
                }

                override suspend fun downloadPack(
                    packId: String,
                    onProgress: (Double) -> Unit,
                ): RegionPackDownloadOutcome {
                    activeManagerProgressSink.set(onProgress)
                    return try {
                        val result = regionPackDownloader.resumeDownload(packId)
                        if (!result.isComplete) {
                            RegionPackDownloadOutcome.Cancelled
                        } else {
                            val packDir = File(regionPacksRoot, packId)
                            val catalogEntry = regionPackInstallCoordinator.catalog.value
                                ?.packs
                                ?.firstOrNull { it.packId == packId }
                            val metadata = result.installedMetadata
                                ?: RegionPackManifestParser.parseInstalledDirectory(
                                    packDirectory = packDir,
                                    catalogEntry = catalogEntry,
                                    fallbackHexCount = (resolvedDemProvider as? RegionPackDemProvider)?.totalRideableHexCount(packId),
                                )
                            if (metadata != null) {
                                RegionPackDownloadOutcome.Installed(
                                    metadata.toRegionPack(
                                        downloadedAtMs = clock.nowEpochMs(),
                                        isHomePack = false,
                                        fallbackHexCount = (resolvedDemProvider as? RegionPackDemProvider)?.totalRideableHexCount(packId),
                                    ),
                                )
                            } else {
                                RegionPackDownloadOutcome.Failure("Не удалось прочитать manifest.json пака $packId")
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (err: Throwable) {
                        RegionPackDownloadOutcome.Failure(
                            redactor.redactMessage(err.message ?: "Не удалось загрузить регион"),
                        )
                    } finally {
                        activeManagerProgressSink.compareAndSet(onProgress, null)
                    }
                }

                override fun cancelDownload(packId: String) {
                    activeManagerProgressSink.set(null)
                    regionPackInstallCoordinator.cancelPackDownload(packId)
                }

                override suspend fun activatePack(packId: String): Boolean {
                    // INVARIANT: close previous Valhalla tile reader before mounting newly activated pack.
                    regionPackRouting.close()
                    val activated = regionPackInstallCoordinator.activateInstalledPack(packId)
                    if (activated) {
                        atlasMapViewModel.onIntent(AtlasMapIntent.SelectRegionPack(packId))
                    }
                    return activated
                }

                override suspend fun deletePackFiles(packId: String): Boolean {
                    gazetteerSourceCache.remove(packId)
                    val deleted = regionPackDownloader.deletePackFiles(packId)
                    if (deleted) {
                        worldTileRouterCoordinator.refreshFromDisk(force = true)
                        regionPackInstallCoordinator.handlePackDeleted(packId)
                    }
                    return deleted
                }
            }
            val regionPackManagerViewModel = RegionPackManagerViewModel(
                storagePort = storageHandle.repository,
                transferPort = regionPackTransferPort,
                entitlementEngine = entitlementEngine,
                redactor = redactor,
                scope = vmScope,
            )
            fun buildCurrentCatalogDescriptors(): List<RegionPackCatalogDescriptor> {
                val cat = regionPackInstallCoordinator.catalog.value
                val remote = cat?.packs?.map { entry ->
                    RegionPackCatalogDescriptor(
                        packId = entry.packId,
                        displayName = entry.displayName,
                        sizeBytes = entry.totalBytes,
                        totalRideableHexCount = entry.hexCount.toLong(),
                        packVersion = entry.epoch,
                        graphEpochId = entry.epoch,
                        minLatDeg = entry.bbox.minLat,
                        maxLatDeg = entry.bbox.maxLat,
                        minLonDeg = entry.bbox.minLon,
                        maxLonDeg = entry.bbox.maxLon,
                        regionGroup = entry.regionGroup,
                    )
                }.orEmpty()
                return remote.ifEmpty { AndroidRegionPackDownloadAdapter.FALLBACK_CATALOG_DESCRIPTORS }
            }
            vmScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                regionPackInstallCoordinator.catalog.collect {
                    worldTileRouterCoordinator.refreshFromDisk()
                    val descriptors = buildCurrentCatalogDescriptors()
                    atlasMapViewModel.onIntent(AtlasMapIntent.UpdateCatalogPacks(descriptors))
                }
            }
            vmScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                regionPackManagerViewModel.uiState.collect { pmState ->
                    val progressMap = pmState.packs
                        .filter { it.isDownloading }
                        .associate { it.packId to it.downloadFraction.coerceIn(0.0, 1.0) }
                    val descriptors = pmState.packs.map { item ->
                        RegionPackCatalogDescriptor(
                            packId = item.packId,
                            displayName = item.displayName,
                            sizeBytes = item.sizeBytes,
                            totalRideableHexCount = item.totalRideableHexCount,
                            packVersion = item.packVersion,
                            graphEpochId = item.graphEpochId,
                            minLatDeg = item.bbox?.minLat,
                            maxLatDeg = item.bbox?.maxLat,
                            minLonDeg = item.bbox?.minLon,
                            maxLonDeg = item.bbox?.maxLon,
                            regionGroup = item.regionGroup.code,
                        )
                    }.ifEmpty { buildCurrentCatalogDescriptors() }
                    atlasMapViewModel.onIntent(
                        AtlasMapIntent.UpdateCatalogPacks(
                            catalogPacks = descriptors,
                            downloadProgressByPackId = progressMap,
                        ),
                    )
                }
            }
            var lastForwardedUnlockedCounts: Map<String, Int> = emptyMap()
            vmScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                atlasMapViewModel.uiState.collect { atlasState ->
                    if (atlasState.unlockedHexCountByPackId != lastForwardedUnlockedCounts) {
                        lastForwardedUnlockedCounts = atlasState.unlockedHexCountByPackId
                        regionPackManagerViewModel.onIntent(
                            RegionPackManagerIntent.UpdateUnlockedHexCounts(atlasState.unlockedHexCountByPackId),
                        )
                    }
                }
            }
            vmScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                lastLiveCoordFlow.collect { coord ->
                    if (coord != null) {
                        regionPackManagerViewModel.onIntent(RegionPackManagerIntent.UpdateReferenceLocation(coord))
                    }
                }
            }
            if (trialReminderScheduler != null) {
                // INVARIANT: ADR-004 §3 — keep Day-11 local trial reminder synced with trial start/conversion/cancellation.
                vmScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    paywallViewModel.uiState.collect { paywallState ->
                        trialReminderScheduler.syncWithEntitlementState(
                            accessState = paywallState.accessState,
                            trialReminderAtEpochMs = paywallState.trialReminderAtEpochMs,
                        )
                    }
                }
            }

            return TraVerseAppGraph(
                riderId = riderId,
                localPreferences = localPreferences,
                storagePaths = storageHandle.paths,
                storageHandle = storageHandle,
                redactor = redactor,
                observabilityHub = resolvedObsHub,
                clock = clock,
                idGenerator = idGenerator,
                entitlementEngine = entitlementEngine,
                deduplicator = deduplicator,
                startCellResolver = resolvedStart,
                atlasBackupService = atlasBackupService,
                nativeRecording = observedRecordingBridge,
                nativeFogPrepBridge = observedFogPrepBridge,
                nativeFogUnionBridge = nativeBridges.fogUnion,
                worldTileRouterCoordinator = worldTileRouterCoordinator,
                demElevationProvider = resolvedDemProvider,
                regionPackHexIndex = resolvedRegionPackHexIndex,
                h3 = h3,
                hexCenterLookup = cachedHexCenterResolver,
                gazetteerIndex = gazetteerIndex,
                recordingAdapter = recordingAdapter,
                circleClipperAdapter = circleClipperAdapter,
                routingAdapter = routingAdapter,
                regionPackRouting = regionPackRouting,
                fogPrepAdapter = fogPrepAdapter,
                entitlementAdapter = entitlementAdapter,
                billingClient = revenueCatClient as? AndroidRevenueCatClient,
                trialReminderScheduler = trialReminderScheduler,
                locationSessionAdapter = locationSessionAdapter,
                healthKitAdapter = healthKitAdapter,
                atlasMapViewModel = atlasMapViewModel,
                activeRideHudViewModel = activeRideHudViewModel,
                activeRideHudUiEffectsChannel = activeRideHudUiEffectsChannel,
                postRideSummaryViewModel = postRideSummaryViewModel,
                rideProgressReader = rideProgressReader,
                mainRideProgressSource = mainRideProgress,
                bulkImportViewModel = bulkImportViewModel,
                privacyZoneViewModel = privacyZoneViewModel,
                bikeGarageViewModel = bikeGarageViewModel,
                rideHistoryViewModel = rideHistoryViewModel,
                rideDetailViewModel = rideDetailViewModel,
                atlasTimeLapseViewModel = atlasTimeLapseViewModel,
                timeLapseVideoExporter = defaultTimeLapseExporter,
                paywallViewModel = paywallViewModel,
                regionPackManagerViewModel = regionPackManagerViewModel,
                regionPacksRoot = regionPacksRoot,
                regionPackCatalogClient = regionPackCatalogClient,
                regionPackDownloader = regionPackDownloader,
                regionPackInstallCoordinator = regionPackInstallCoordinator,
                maintenanceStore = scheduleStore as? MaintenanceWearController,
                voiceGuidanceController = voiceGuidanceController,
                phoneGuidance = phoneGuidance,
                _lastLiveCoordinate = lastLiveCoordFlow,
                _lastLocationSignal = lastLocationSignalFlow,
                activityTracker = activityTracker,
                uncaughtExceptionBridge = uncaughtExceptionBridge,
                appScope = if (ownsScope) parentScope else vmScope,
                ownsScope = true,
            ).also { graphRef.set(it) }
        }

        private fun createAndroidDriver(
            context: Context,
            dbFile: File,
            schema: SqlSchema<QueryResult.Value<Unit>>,
        ): SqlDriver {
            val targetDir = requireNotNull(dbFile.parentFile) { "Database parent directory required" }
            targetDir.mkdirs()
            return AndroidSqliteDriver(
                schema = schema,
                context = IsolatedDatabaseContext(context, targetDir),
                name = dbFile.name,
                callback = ForeignKeysEnabledCallback(schema),
            )
        }
    }
}

private class AndroidRideRecordingPort(
    private val delegate: RecordingPort,
    private val observabilityHub: ObservabilityHub,
    private val beforeFirstFix: (UuidV7) -> Unit,
) : RecordingPort, RecordingSessionStatusPort {
    override suspend fun isSessionOpen(rideId: UuidV7): Boolean =
        (delegate as? RecordingSessionStatusPort)?.isSessionOpen(rideId) == true

    private var preparedRideId: UuidV7? = null

    override suspend fun startRide(rideId: UuidV7): Boolean {
        val started = delegate.startRide(rideId)
        if (started) {
            observabilityHub.onRideStarted()
        }
        return started
    }

    override suspend fun appendFix(rideId: UuidV7, point: TrackPoint): Boolean {
        if (preparedRideId != rideId) {
            try {
                beforeFirstFix(rideId)
                preparedRideId = rideId
            } catch (_: java.io.IOException) {
                // Preserve GPS recording even on metadata I/O failure and retry on the next append.
            }
        }
        val ok = delegate.appendFix(rideId, point)
        if (!ok) {
            observabilityHub.notifyNativeDrainAvailable()
        }
        return ok
    }

    // INVARIANT: ADR-006 §4.3 — never release rideActive on raw finalizeRide exit (failed WAL finalize returns to PAUSED/RECORDING); HUD state collector releases rideActive only on confirmed SUMMARY/IDLE.
    override suspend fun finalizeRide(rideId: UuidV7): Track? =
        try {
            delegate.finalizeRide(rideId).also { track ->
                if (track == null) {
                    observabilityHub.notifyNativeDrainAvailable()
                }
            }
        } catch (t: Throwable) {
            observabilityHub.notifyNativeDrainAvailable()
            throw t
        }
}

// INVARIANT: ADR-006 §4.3 — trigger zero-polling event-driven native drain on any L0 recording/routing/fog error without crossing Track 2.8A C++ boundaries.
private class ObservabilityNotifyingRecordingBridge(
    private val delegate: com.traverse.adapters.nativebridge.NativeRecordingBridge,
    private val onNativeEvent: () -> Unit,
) : com.traverse.adapters.nativebridge.NativeRecordingBridge by delegate {
    override fun openWal(path: String): Long =
        delegate.openWal(path).also { handle -> if (handle <= 0L) onNativeEvent() }

    override fun appendFix(
        walHandle: Long,
        fix: com.traverse.adapters.nativebridge.NativeGpsFix,
    ): com.traverse.adapters.nativebridge.TvRecStatus =
        delegate.appendFix(walHandle, fix).also { status ->
            if (status != com.traverse.adapters.nativebridge.TvRecStatus.OK) onNativeEvent()
        }

    override fun recoverWal(
        path: String,
        gapBreakMs: Long,
    ): com.traverse.adapters.nativebridge.NativeWalRecovery =
        delegate.recoverWal(path, gapBreakMs).also { rec ->
            if (rec.status != com.traverse.adapters.nativebridge.TvRecStatus.OK || rec.droppedCorruptTail) {
                onNativeEvent()
            }
        }

    override fun closeWal(walHandle: Long): com.traverse.adapters.nativebridge.TvRecStatus =
        delegate.closeWal(walHandle).also { status ->
            if (status != com.traverse.adapters.nativebridge.TvRecStatus.OK) onNativeEvent()
        }

    override fun clipCircles(
        points: List<com.traverse.adapters.nativebridge.NativeGpsFix>,
        circles: List<com.traverse.adapters.nativebridge.NativeClipCircle>,
        minTrimMeters: Double,
        maxTrimMeters: Double,
        seed: Long,
    ): com.traverse.adapters.nativebridge.NativeClipResult =
        delegate.clipCircles(points, circles, minTrimMeters, maxTrimMeters, seed).also { result ->
            if (result.status != com.traverse.adapters.nativebridge.TvRecStatus.OK) onNativeEvent()
        }
}

private class ObservabilityNotifyingRoutingBridge(
    private val delegate: com.traverse.adapters.nativebridge.NativeRoutingBridge,
    private val onNativeEvent: () -> Unit,
) : com.traverse.adapters.nativebridge.NativeRoutingBridge by delegate {
    override fun openActor(tilesTarPath: String): Long =
        delegate.openActor(tilesTarPath).also { handle -> if (handle <= 0L) onNativeEvent() }

    override fun route(
        actorHandle: Long,
        waypoints: List<com.traverse.domain.model.GeoCoordinate>,
        searchCutoffMeters: Double,
        stepsFactor: Double,
    ): com.traverse.adapters.nativebridge.NativeRouteResponse =
        delegate.route(actorHandle, waypoints, searchCutoffMeters, stepsFactor).also { response ->
            if (response.status != com.traverse.adapters.nativebridge.TvRouteStatus.OK) onNativeEvent()
        }

    override fun route(
        actorHandle: Long,
        waypoints: List<com.traverse.domain.model.GeoCoordinate>,
        searchCutoffMeters: Double,
        stepsFactor: Double,
        costing: com.traverse.adapters.nativebridge.TvRouteCosting,
    ): com.traverse.adapters.nativebridge.NativeRouteResponse =
        delegate.route(actorHandle, waypoints, searchCutoffMeters, stepsFactor, costing).also { response ->
            if (response.status != com.traverse.adapters.nativebridge.TvRouteStatus.OK) onNativeEvent()
        }
}

private class ObservabilityNotifyingFogPrepBridge(
    private val delegate: com.traverse.adapters.nativebridge.NativeFogPrepBridge,
    private val onNativeEvent: () -> Unit,
) : com.traverse.adapters.nativebridge.NativeFogPrepBridge by delegate {
    override fun create(): Long =
        delegate.create().also { handle -> if (handle <= 0L) onNativeEvent() }

    override fun setExploredCells(
        handle: Long,
        cells: List<com.traverse.adapters.nativebridge.NativeFogCellInput>,
    ): com.traverse.adapters.nativebridge.TvFogStatus =
        delegate.setExploredCells(handle, cells).also { status ->
            if (status != com.traverse.adapters.nativebridge.TvFogStatus.OK) onNativeEvent()
        }

    override fun setCorridors(
        handle: Long,
        points: List<com.traverse.adapters.nativebridge.NativeFogCorridorPoint>,
    ): com.traverse.adapters.nativebridge.TvFogStatus =
        delegate.setCorridors(handle, points).also { status ->
            if (status != com.traverse.adapters.nativebridge.TvFogStatus.OK) onNativeEvent()
        }

    override fun submitViewport(
        handle: Long,
        viewport: com.traverse.adapters.nativebridge.NativeFogViewport,
    ): com.traverse.adapters.nativebridge.TvFogStatus =
        delegate.submitViewport(handle, viewport).also { status ->
            if (status != com.traverse.adapters.nativebridge.TvFogStatus.OK) onNativeEvent()
        }

    override fun acquireLatest(handle: Long): com.traverse.adapters.nativebridge.NativeFogGeometry =
        delegate.acquireLatest(handle).also { geom ->
            if (geom.status != com.traverse.adapters.nativebridge.TvFogStatus.OK &&
                geom.status != com.traverse.adapters.nativebridge.TvFogStatus.ERR_NO_BUFFER_READY
            ) {
                onNativeEvent()
            }
        }

    override fun waitLatest(
        handle: Long,
        minGenerationId: Long,
        timeoutMs: Int,
    ): com.traverse.adapters.nativebridge.NativeFogGeometry =
        delegate.waitLatest(handle, minGenerationId, timeoutMs).also { geom ->
            if (geom.status != com.traverse.adapters.nativebridge.TvFogStatus.OK &&
                geom.status != com.traverse.adapters.nativebridge.TvFogStatus.ERR_NO_BUFFER_READY
            ) {
                onNativeEvent()
            }
        }

    override fun prepareSync(
        handle: Long,
        viewport: com.traverse.adapters.nativebridge.NativeFogViewport,
    ): com.traverse.adapters.nativebridge.NativeFogGeometry =
        delegate.prepareSync(handle, viewport).also { geom ->
            if (geom.status != com.traverse.adapters.nativebridge.TvFogStatus.OK) onNativeEvent()
        }
}

private class IsolatedDatabaseContext(
    base: Context,
    private val directory: File,
) : ContextWrapper(base) {
    override fun getDatabasePath(name: String): File {
        directory.mkdirs()
        return File(directory, name)
    }
}

private class ForeignKeysEnabledCallback(
    schema: SqlSchema<QueryResult.Value<Unit>>,
) : AndroidSqliteDriver.Callback(schema) {
    override fun onConfigure(db: SupportSQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }
}

private object FailOpenOfflineRevenueCatClient : RevenueCatClient {
    // INVARIANT: ADR-004 14d offline grace — fail-open when billing SDK is unconfigured or offline.
    override suspend fun fetchCustomerSnapshot(): RevenueCatCustomerSnapshot? = null
}

private object UnavailableHealthKitClient : HealthKitSourceClient {
    override suspend fun fetchCyclingWorkouts(sinceEpochMs: Long?): HealthKitFetchResult =
        HealthKitFetchResult.AuthorizationUnavailable
}

private object UnconfiguredBillingActionPort : BillingActionPort {
    override suspend fun purchase(sku: ProductSku): BillingActionResult =
        BillingActionResult.Failure("Billing SDK not configured")

    override suspend fun restorePurchases(): BillingActionResult =
        BillingActionResult.Failure("Billing SDK not configured")
}
