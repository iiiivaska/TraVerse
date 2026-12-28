package com.traverse.presentation.timelapse

import androidx.lifecycle.viewModelScope
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.RideSummary
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.StoragePort
import com.traverse.domain.territory.AtlasTimeLapseEngine
import com.traverse.domain.territory.AtlasTimeLapseTimeline
import com.traverse.domain.territory.TimeLapseKeyframe
import com.traverse.domain.territory.TimeLapsePlaybackSpeed
import com.traverse.domain.territory.TimeLapseScope
import com.traverse.domain.territory.TimedHexUnlock
import com.traverse.domain.timelapse.TimeLapseVideoExportPlan
import com.traverse.domain.timelapse.TimeLapseVideoExportPlanResult
import com.traverse.domain.timelapse.TimeLapseVideoExportPlanner
import com.traverse.domain.timelapse.TimeLapseVideoResolution
import com.traverse.presentation.core.StateViewModel
import com.traverse.presentation.core.platformWallClockEpochMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

public typealias TimeLapseSpeed = TimeLapsePlaybackSpeed

public enum class TimeLapsePeriodFilter {
    LAST_30_DAYS,
    THIS_SEASON,
    THIS_YEAR,
    ALL_TIME,
}

public sealed interface TimeLapseVideoExportState {
    public data object Idle : TimeLapseVideoExportState

    public data object Preparing : TimeLapseVideoExportState

    public data class Encoding(val progressPercent: Int) : TimeLapseVideoExportState {
        init {
            require(progressPercent in 0..100) {
                "TimeLapseVideoExportState.Encoding.progressPercent must be in 0..100, got $progressPercent"
            }
        }
    }

    public data class Ready(val outputPath: String) : TimeLapseVideoExportState {
        init {
            require(outputPath.isNotBlank()) { "outputPath must not be blank" }
        }

        // INVARIANT: ADR-006 §5.2 — redact filesystem path from logs and crash reports.
        override fun toString(): String = "TimeLapseVideoExportState.Ready(<redacted>)"
    }

    public data class Error(val message: String) : TimeLapseVideoExportState {
        override fun toString(): String = "TimeLapseVideoExportState.Error(<redacted>)"
    }
}

public interface TimeLapseVideoExporterPort {
    public fun allocateTempOutputPath(plan: TimeLapseVideoExportPlan): String =
        "traverse-timelapse-export.mp4.tmp"

    public suspend fun encodeVideo(
        plan: TimeLapseVideoExportPlan,
        tempOutputPath: String,
        onProgressPercent: (Int) -> Unit,
    ): String

    public suspend fun cleanupTempFile(tempOutputPath: String)
}

public data class AtlasTimeLapseShareSnapshot(
    val scope: TimeLapseScope,
    val privacyZonesMasked: Boolean,
    val keyframe: TimeLapseKeyframe,
    val visibleHexes: List<TimedHexUnlock>,
    val growthCurveNormalized: List<Double>,
    val excludedHealthKitHexCount: Int,
    val excludedHealthKitRideCount: Int,
    val maskedPrivacyZoneHexCount: Int,
) {
    // INVARIANT: ADR-006 §5.2 — prevent accidental H3 cell or timestamp leaks in logs/crash reports.
    override fun toString(): String = "AtlasTimeLapseShareSnapshot(<redacted>)"
}

public data class AtlasTimeLapseUiState(
    val isLoading: Boolean = false,
    val scope: TimeLapseScope = TimeLapseScope.PERSONAL_ALL_SOURCES,
    val periodFilter: TimeLapsePeriodFilter = TimeLapsePeriodFilter.ALL_TIME,
    val maskPrivacyZones: Boolean = true,
    val reduceMotionEnabled: Boolean = false,
    val playbackSpeed: TimeLapseSpeed = TimeLapsePlaybackSpeed.NORMAL_1X,
    val isPlaying: Boolean = false,
    val hasHealthKitData: Boolean = false,
    val timeline: AtlasTimeLapseTimeline? = null,
    val currentKeyframeIndex: Int = 0,
    val currentKeyframe: TimeLapseKeyframe? = null,
    val visibleHexes: List<TimedHexUnlock> = emptyList(),
    val growthCurveNormalized: List<Double> = emptyList(),
    val frameDelayMs: Long = REDUCE_MOTION_FRAME_DELAY_MS,
    val shareSnapshot: AtlasTimeLapseShareSnapshot? = null,
    val videoExportState: TimeLapseVideoExportState = TimeLapseVideoExportState.Idle,
    val activeVideoExportPlan: TimeLapseVideoExportPlan? = null,
    val errorMessage: String? = null,
) {
    public val keyframeCount: Int
        get() = timeline?.keyframes?.size ?: 0

    public val progressFraction: Double
        get() {
            val last = keyframeCount - 1
            if (last <= 0) return if (keyframeCount == 1) 1.0 else 0.0
            return (currentKeyframeIndex.toDouble() / last.toDouble()).coerceIn(0.0, 1.0)
        }

    public val isEmpty: Boolean
        get() = timeline?.isEmpty ?: true

    public val isVideoExportInProgress: Boolean
        get() = videoExportState is TimeLapseVideoExportState.Preparing ||
            videoExportState is TimeLapseVideoExportState.Encoding

    override fun toString(): String =
        "AtlasTimeLapseUiState(isLoading=$isLoading, scope=$scope, isPlaying=$isPlaying, keyframeCount=$keyframeCount)"

    public companion object {
        public const val REDUCE_MOTION_FRAME_DELAY_MS: Long = 500L
    }
}

public sealed interface AtlasTimeLapseIntent {
    public data class Load(val reduceMotionEnabled: Boolean = false) : AtlasTimeLapseIntent

    public data object TogglePlayPause : AtlasTimeLapseIntent

    public data class ScrubToKeyframe(val index: Int) : AtlasTimeLapseIntent

    public data class StepDelta(val delta: Int) : AtlasTimeLapseIntent

    public data class SetPlaybackSpeed(val speed: TimeLapseSpeed) : AtlasTimeLapseIntent

    public data class SetScope(val scope: TimeLapseScope) : AtlasTimeLapseIntent

    public data class SetPeriodFilter(val filter: TimeLapsePeriodFilter) : AtlasTimeLapseIntent

    public data object PrepareShareSnapshot : AtlasTimeLapseIntent

    public data class StartVideoExport(
        val resolutionPreset: TimeLapseVideoResolution = TimeLapseVideoResolution.HD_1080P,
        val allowOnDeviceHealthVisualExport: Boolean = false,
    ) : AtlasTimeLapseIntent

    public data object CancelVideoExport : AtlasTimeLapseIntent

    public data object Dispose : AtlasTimeLapseIntent
}

public sealed interface AtlasTimeLapseEffect {
    public data class ShareSnapshotReady(val snapshot: AtlasTimeLapseShareSnapshot) : AtlasTimeLapseEffect

    public data object Disposed : AtlasTimeLapseEffect
}

public class AtlasTimeLapseViewModel(
    private val storagePort: StoragePort,
    private val redactor: RedactorPort,
    scope: CoroutineScope,
    private val hexCenterResolver: ((HexId) -> GeoCoordinate?)? = null,
    private val privacyTrimSeed: Long = 0L,
    private val maskPrivacyZonesByDefault: Boolean = true,
    private val clock: Clock = Clock { platformWallClockEpochMs() },
    private val videoExporter: TimeLapseVideoExporterPort? = null,
) : StateViewModel<AtlasTimeLapseUiState, AtlasTimeLapseEffect>(
    initialState = AtlasTimeLapseUiState(maskPrivacyZones = maskPrivacyZonesByDefault),
    scope = scope,
) {
    public constructor(
        storagePort: StoragePort,
        redactor: RedactorPort,
        scope: CoroutineScope,
        hexCenterResolver: ((HexId) -> GeoCoordinate?)? = null,
        privacyTrimSeed: Long = 0L,
        maskPrivacyZonesByDefault: Boolean = true,
        clock: Clock = Clock { platformWallClockEpochMs() },
    ) : this(
        storagePort = storagePort,
        redactor = redactor,
        scope = scope,
        hexCenterResolver = hexCenterResolver,
        privacyTrimSeed = privacyTrimSeed,
        maskPrivacyZonesByDefault = maskPrivacyZonesByDefault,
        clock = clock,
        videoExporter = null,
    )

    private data class LoadedTimeLapseSources(
        val liveUnlockedHexes: Set<Hex>,
        val shareSafeUnlockedHexes: Set<Hex>,
        val rideSummaries: List<RideSummary>,
        val privacyZones: List<PrivacyZone>,
        val regionPacks: List<RegionPack> = emptyList(),
    )

    private var loadJob: Job? = null
    private var playbackJob: Job? = null
    private var videoExportJob: Job? = null
    private val videoExportFileMutex: Mutex = Mutex()
    private var loadGeneration: Long = 0L
    private var videoExportGeneration: Long = 0L
    private var cachedSources: LoadedTimeLapseSources? = null

    public fun onIntent(intent: AtlasTimeLapseIntent) {
        when (intent) {
            is AtlasTimeLapseIntent.Load -> load(intent.reduceMotionEnabled)
            AtlasTimeLapseIntent.TogglePlayPause -> togglePlayPause()
            is AtlasTimeLapseIntent.ScrubToKeyframe -> scrubToKeyframe(intent.index)
            is AtlasTimeLapseIntent.StepDelta -> stepDelta(intent.delta)
            is AtlasTimeLapseIntent.SetPlaybackSpeed -> setPlaybackSpeed(intent.speed)
            is AtlasTimeLapseIntent.SetScope -> setScope(intent.scope)
            is AtlasTimeLapseIntent.SetPeriodFilter -> setPeriodFilter(intent.filter)
            AtlasTimeLapseIntent.PrepareShareSnapshot -> prepareShareSnapshot()
            is AtlasTimeLapseIntent.StartVideoExport -> startVideoExport(
                resolutionPreset = intent.resolutionPreset,
                allowOnDeviceHealthVisualExport = intent.allowOnDeviceHealthVisualExport,
            )
            AtlasTimeLapseIntent.CancelVideoExport -> cancelVideoExport()
            AtlasTimeLapseIntent.Dispose -> dispose()
        }
    }

    public fun setPeriodFilter(filter: TimeLapsePeriodFilter) {
        val state = currentState
        if (state.periodFilter == filter && state.timeline != null) return
        stopPlayback()

        val sources = cachedSources
        if (sources == null) {
            updateState { it.copy(periodFilter = filter, shareSnapshot = null) }
            return
        }

        val targetEpochMs = state.currentKeyframe?.epochMs
        val result = runCancellableCatching {
            buildTimelineForScope(
                sources = sources,
                scope = state.scope,
                periodFilter = filter,
                maskPrivacyZones = state.maskPrivacyZones,
                forExternalShare = false,
            )
        }
        result.fold(
            onSuccess = { timeline ->
                val resolvedIdx = resolveKeyframeIndexForTimestamp(timeline, targetEpochMs, state.reduceMotionEnabled)
                val delayMs = AtlasTimeLapseEngine.frameDelayMs(
                    keyframeCount = timeline.keyframes.size,
                    speed = state.playbackSpeed,
                    reduceMotion = state.reduceMotionEnabled,
                )
                updateState {
                    it.copy(
                        periodFilter = filter,
                        timeline = timeline,
                        currentKeyframeIndex = resolvedIdx,
                        currentKeyframe = timeline.keyframes.getOrNull(resolvedIdx),
                        visibleHexes = timeline.hexesAtKeyframe(resolvedIdx),
                        growthCurveNormalized = timeline.growthCurveNormalized,
                        frameDelayMs = delayMs,
                        isPlaying = false,
                        shareSnapshot = null,
                        errorMessage = null,
                    )
                }
            },
            onFailure = { error ->
                updateState {
                    it.copy(
                        errorMessage = scrubError(redactor, error, "Не удалось применить фильтр периода таймлапса"),
                    )
                }
            },
        )
    }

    private fun load(reduceMotionEnabled: Boolean) {
        stopPlayback()
        loadJob?.cancel()
        val generation = ++loadGeneration
        updateState {
            it.copy(
                isLoading = true,
                reduceMotionEnabled = reduceMotionEnabled,
                isPlaying = false,
                shareSnapshot = null,
                errorMessage = null,
            )
        }

        loadJob = viewModelScope.launch {
            try {
                val result = runCancellableCatching {
                    val liveHexes = storagePort.getLiveUnlockedHexes()
                    val shareSafeHexes = storagePort.getShareSafeUnlockedHexes()
                    val summaries = storagePort.getAllRideSummaries()
                    val privacyZones = storagePort.getAllPrivacyZones()
                    val regionPacks = storagePort.getAllRegionPacks()
                    val sources = LoadedTimeLapseSources(
                        liveUnlockedHexes = liveHexes,
                        shareSafeUnlockedHexes = shareSafeHexes,
                        rideSummaries = summaries,
                        privacyZones = privacyZones,
                        regionPacks = regionPacks,
                    )
                    val targetScope = currentState.scope
                    val timeline = buildTimelineForScope(
                        sources = sources,
                        scope = targetScope,
                        periodFilter = currentState.periodFilter,
                        maskPrivacyZones = currentState.maskPrivacyZones,
                        forExternalShare = false,
                    )
                    sources to timeline
                }
                if (generation != loadGeneration) return@launch
                result.fold(
                    onSuccess = { (sources, timeline) ->
                        cachedSources = sources
                        val hasHk = sources.rideSummaries.any { it.provenance.sourceProvider.isHealthKit } ||
                            sources.liveUnlockedHexes.any { !it.isSocialAndBackupEligible }
                        val initialIdx = timeline.initialKeyframeIndex(reduceMotion = reduceMotionEnabled)
                        val delayMs = AtlasTimeLapseEngine.frameDelayMs(
                            keyframeCount = timeline.keyframes.size,
                            speed = currentState.playbackSpeed,
                            reduceMotion = reduceMotionEnabled,
                        )
                        val shouldAutoPlay = timeline.shouldAutoPlayOnOpen(reduceMotion = reduceMotionEnabled)

                        updateState { current ->
                            current.copy(
                                hasHealthKitData = hasHk,
                                timeline = timeline,
                                currentKeyframeIndex = initialIdx,
                                currentKeyframe = timeline.keyframes.getOrNull(initialIdx),
                                visibleHexes = timeline.hexesAtKeyframe(initialIdx),
                                growthCurveNormalized = timeline.growthCurveNormalized,
                                frameDelayMs = delayMs,
                                isPlaying = false,
                                shareSnapshot = null,
                                errorMessage = null,
                            )
                        }
                        if (shouldAutoPlay) {
                            startPlaybackLoop()
                        }
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(
                                isPlaying = false,
                                errorMessage = scrubError(redactor, error, "Не удалось загрузить таймлапс Атласа"),
                            )
                        }
                    },
                )
            } finally {
                if (generation == loadGeneration) {
                    updateState { it.copy(isLoading = false) }
                }
            }
        }
    }

    private fun togglePlayPause() {
        val state = currentState
        if (state.isPlaying) {
            stopPlayback()
            return
        }
        val timeline = state.timeline ?: return
        if (timeline.keyframes.size <= 1) return

        if (state.currentKeyframeIndex >= timeline.keyframes.lastIndex) {
            updateState {
                it.copy(
                    currentKeyframeIndex = 0,
                    currentKeyframe = timeline.keyframes.firstOrNull(),
                    visibleHexes = timeline.hexesAtKeyframe(0),
                )
            }
        }
        startPlaybackLoop()
    }

    private fun scrubToKeyframe(index: Int) {
        stopPlayback()
        val timeline = currentState.timeline ?: return
        if (timeline.keyframes.isEmpty()) return
        val clamped = index.coerceIn(0, timeline.keyframes.lastIndex)
        updateState {
            it.copy(
                currentKeyframeIndex = clamped,
                currentKeyframe = timeline.keyframes[clamped],
                visibleHexes = timeline.hexesAtKeyframe(clamped),
                shareSnapshot = null,
            )
        }
    }

    private fun stepDelta(delta: Int) {
        stopPlayback()
        val timeline = currentState.timeline ?: return
        if (timeline.keyframes.isEmpty()) return
        val next = (currentState.currentKeyframeIndex + delta).coerceIn(0, timeline.keyframes.lastIndex)
        updateState {
            it.copy(
                currentKeyframeIndex = next,
                currentKeyframe = timeline.keyframes[next],
                visibleHexes = timeline.hexesAtKeyframe(next),
                shareSnapshot = null,
            )
        }
    }

    private fun setPlaybackSpeed(speed: TimeLapseSpeed) {
        val state = currentState
        val wasPlaying = state.isPlaying
        val nextDelay = AtlasTimeLapseEngine.frameDelayMs(
            keyframeCount = state.keyframeCount,
            speed = speed,
            reduceMotion = state.reduceMotionEnabled,
        )
        updateState {
            it.copy(
                playbackSpeed = speed,
                frameDelayMs = nextDelay,
            )
        }
        if (wasPlaying) {
            startPlaybackLoop()
        }
    }

    private fun setScope(scope: TimeLapseScope) {
        val state = currentState
        if (state.scope == scope && state.timeline != null) return
        stopPlayback()

        val sources = cachedSources
        if (sources == null) {
            updateState { it.copy(scope = scope, shareSnapshot = null) }
            return
        }

        val targetEpochMs = state.currentKeyframe?.epochMs
        val result = runCancellableCatching {
            buildTimelineForScope(
                sources = sources,
                scope = scope,
                periodFilter = state.periodFilter,
                maskPrivacyZones = state.maskPrivacyZones,
                forExternalShare = false,
            )
        }
        result.fold(
            onSuccess = { timeline ->
                val resolvedIdx = resolveKeyframeIndexForTimestamp(timeline, targetEpochMs, state.reduceMotionEnabled)
                val delayMs = AtlasTimeLapseEngine.frameDelayMs(
                    keyframeCount = timeline.keyframes.size,
                    speed = state.playbackSpeed,
                    reduceMotion = state.reduceMotionEnabled,
                )
                updateState {
                    it.copy(
                        scope = scope,
                        timeline = timeline,
                        currentKeyframeIndex = resolvedIdx,
                        currentKeyframe = timeline.keyframes.getOrNull(resolvedIdx),
                        visibleHexes = timeline.hexesAtKeyframe(resolvedIdx),
                        growthCurveNormalized = timeline.growthCurveNormalized,
                        frameDelayMs = delayMs,
                        isPlaying = false,
                        shareSnapshot = null,
                        errorMessage = null,
                    )
                }
            },
            onFailure = { error ->
                updateState {
                    it.copy(
                        errorMessage = scrubError(redactor, error, "Не удалось переключить режим таймлапса"),
                    )
                }
            },
        )
    }

    private fun prepareShareSnapshot() {
        stopPlayback()
        val sources = cachedSources
        if (sources == null) {
            updateState {
                it.copy(
                    scope = TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT,
                    maskPrivacyZones = true,
                    shareSnapshot = null,
                    errorMessage = "Таймлапс ещё не загружен для экспорта открытки",
                )
            }
            return
        }

        val targetEpochMs = currentState.currentKeyframe?.epochMs
        // INVARIANT: Apple 5.1.3 & ADR-003 §2.5 — share snapshot ALWAYS forces SHARE_SAFE_NON_HEALTHKIT + maskPrivacyZones = true.
        val result = runCancellableCatching {
            buildTimelineForScope(
                sources = sources,
                scope = TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT,
                periodFilter = currentState.periodFilter,
                maskPrivacyZones = true,
                forExternalShare = true,
            )
        }
        result.fold(
            onSuccess = { shareTimeline ->
                val delayMs = AtlasTimeLapseEngine.frameDelayMs(
                    keyframeCount = shareTimeline.keyframes.size,
                    speed = currentState.playbackSpeed,
                    reduceMotion = currentState.reduceMotionEnabled,
                )
                if (shareTimeline.keyframes.isEmpty()) {
                    updateState {
                        it.copy(
                            scope = TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT,
                            maskPrivacyZones = true,
                            timeline = shareTimeline,
                            currentKeyframeIndex = 0,
                            currentKeyframe = null,
                            visibleHexes = emptyList(),
                            growthCurveNormalized = emptyList(),
                            frameDelayMs = delayMs,
                            isPlaying = false,
                            shareSnapshot = null,
                            errorMessage = "Нет данных без Apple HealthKit для экспорта открытки",
                        )
                    }
                    return
                }

                val resolvedIdx = resolveKeyframeIndexForTimestamp(
                    timeline = shareTimeline,
                    targetEpochMs = targetEpochMs,
                    reduceMotionEnabled = true,
                )
                val keyframe = shareTimeline.keyframes[resolvedIdx]
                val visible = shareTimeline.hexesAtKeyframe(resolvedIdx)
                val hkOnlyHexCount = sources.liveUnlockedHexes.count { !it.isSocialAndBackupEligible }
                val snapshot = AtlasTimeLapseShareSnapshot(
                    scope = TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT,
                    privacyZonesMasked = true,
                    keyframe = keyframe,
                    visibleHexes = visible,
                    growthCurveNormalized = shareTimeline.growthCurveNormalized,
                    excludedHealthKitHexCount = maxOf(shareTimeline.excludedHealthKitHexCount, hkOnlyHexCount),
                    excludedHealthKitRideCount = shareTimeline.excludedHealthKitRideCount,
                    maskedPrivacyZoneHexCount = shareTimeline.maskedPrivacyZoneHexCount,
                )
                updateState {
                    it.copy(
                        scope = TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT,
                        maskPrivacyZones = true,
                        timeline = shareTimeline,
                        currentKeyframeIndex = resolvedIdx,
                        currentKeyframe = keyframe,
                        visibleHexes = visible,
                        growthCurveNormalized = shareTimeline.growthCurveNormalized,
                        frameDelayMs = delayMs,
                        isPlaying = false,
                        shareSnapshot = snapshot,
                        errorMessage = null,
                    )
                }
                tryEmitEffect(AtlasTimeLapseEffect.ShareSnapshotReady(snapshot))
            },
            onFailure = { error ->
                updateState {
                    it.copy(
                        scope = TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT,
                        maskPrivacyZones = true,
                        shareSnapshot = null,
                        errorMessage = scrubError(redactor, error, "Не удалось подготовить безопасный снимок"),
                    )
                }
            },
        )
    }

    private fun startVideoExport(
        resolutionPreset: TimeLapseVideoResolution,
        allowOnDeviceHealthVisualExport: Boolean = false,
    ) {
        stopPlayback()
        val previousJob = videoExportJob
        previousJob?.cancel()
        val exportGen = ++videoExportGeneration
        val activeFilter = currentState.periodFilter

        updateState {
            it.copy(
                videoExportState = TimeLapseVideoExportState.Preparing,
                activeVideoExportPlan = null,
                errorMessage = null,
            )
        }

        val launchedJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            try {
                // INVARIANT: Join any superseded or cancelled export job BEFORE allocating or writing a new .mp4.tmp so its finally cleanup cannot delete the active job's temp file.
                previousJob?.cancelAndJoin()
                ensureActive()
                if (exportGen != videoExportGeneration) return@launch

                val resolver = hexCenterResolver
                if (resolver == null) {
                    if (exportGen == videoExportGeneration) {
                        updateState {
                            it.copy(
                                videoExportState = TimeLapseVideoExportState.Error(
                                    "Не удалось определить координаты открытых гексов для видео.",
                                ),
                                activeVideoExportPlan = null,
                            )
                        }
                    }
                    return@launch
                }

                // INVARIANT: Apple 5.1.3 — read share-safe non-HealthKit hexes by default; only include live personal
                // hexes for 100% on-device visual rendering when allowOnDeviceHealthVisualExport == true after explicit user opt-in.
                val sourceHexes = if (allowOnDeviceHealthVisualExport) {
                    storagePort.getLiveUnlockedHexes()
                } else {
                    storagePort.getShareSafeUnlockedHexes()
                }
                val summaries = storagePort.getAllRideSummaries()
                val privacyZones = storagePort.getAllPrivacyZones()
                val regionPacks = storagePort.getAllRegionPacks()
                ensureActive()

                val minEpochMs = computePeriodCutoffMs(activeFilter)
                val filteredHexes = if (minEpochMs == null) {
                    sourceHexes
                } else {
                    sourceHexes.filterTo(LinkedHashSet()) { it.firstUnlockedAtMs >= minEpochMs }
                }
                val filteredSummaries = if (minEpochMs == null) {
                    summaries
                } else {
                    summaries.filter { it.startedAtMs >= minEpochMs }
                }
                val activePack = regionPacks.firstOrNull { it.isDownloaded && it.isHomePack }
                    ?: regionPacks.firstOrNull { it.isDownloaded }
                    ?: regionPacks.firstOrNull()

                val planResult = TimeLapseVideoExportPlanner.buildPlan(
                    shareSafeUnlockedHexes = filteredHexes,
                    rideSummaries = filteredSummaries,
                    activePrivacyZones = privacyZones,
                    hexCenterResolver = resolver,
                    privacyTrimSeed = privacyTrimSeed,
                    resolution = resolutionPreset,
                    totalRideableHexCount = activePack?.totalRideableHexCount?.takeIf { it > 0L },
                    cityNameRu = activePack?.name,
                    periodLabelRu = periodFilterLabelRu(activeFilter),
                    allowOnDeviceHealthVisualExport = allowOnDeviceHealthVisualExport,
                )
                ensureActive()
                if (exportGen != videoExportGeneration) return@launch

                when (planResult) {
                    is TimeLapseVideoExportPlanResult.Rejected -> {
                        updateState {
                            it.copy(
                                videoExportState = TimeLapseVideoExportState.Error(planResult.messageRu),
                                activeVideoExportPlan = null,
                            )
                        }
                        return@launch
                    }

                    is TimeLapseVideoExportPlanResult.Ready -> {
                        val plan = planResult.plan
                        val exporter = videoExporter
                        if (exporter == null) {
                            updateState {
                                it.copy(
                                    videoExportState = TimeLapseVideoExportState.Error(
                                        "Экспорт видео недоступен на этом устройстве",
                                    ),
                                    activeVideoExportPlan = plan,
                                )
                            }
                            return@launch
                        }

                        // INVARIANT: Serialize the entire .mp4.tmp lifecycle (allocate -> encode -> NonCancellable cleanup)
                        // with a Mutex so no subsequent export C can touch the temp path before an earlier export A finishes
                        // cleanup across any cancellation chain A -> B -> C.
                        videoExportFileMutex.withLock {
                            ensureActive()
                            if (exportGen != videoExportGeneration) return@withLock

                            var allocatedTempPath: String? = null
                            var exportCompleted = false
                            try {
                                val rawTemp = exporter.allocateTempOutputPath(plan).trim()
                                val tempPath = if (rawTemp.endsWith(".mp4.tmp")) {
                                    rawTemp
                                } else if (rawTemp.isNotEmpty()) {
                                    "$rawTemp.mp4.tmp"
                                } else {
                                    "traverse-timelapse-export.mp4.tmp"
                                }
                                allocatedTempPath = tempPath

                                updateState {
                                    it.copy(
                                        activeVideoExportPlan = plan,
                                        videoExportState = TimeLapseVideoExportState.Encoding(progressPercent = 0),
                                    )
                                }

                                val finalOutputPath = exporter.encodeVideo(
                                    plan = plan,
                                    tempOutputPath = tempPath,
                                    onProgressPercent = { pct ->
                                        if (exportGen == videoExportGeneration) {
                                            val clamped = pct.coerceIn(0, 100)
                                            updateState { state ->
                                                if (state.videoExportState is TimeLapseVideoExportState.Encoding ||
                                                    state.videoExportState is TimeLapseVideoExportState.Preparing
                                                ) {
                                                    state.copy(
                                                        videoExportState = TimeLapseVideoExportState.Encoding(clamped),
                                                    )
                                                } else {
                                                    state
                                                }
                                            }
                                        }
                                    },
                                )
                                ensureActive()
                                if (exportGen != videoExportGeneration) return@withLock

                                exportCompleted = true
                                updateState {
                                    it.copy(
                                        activeVideoExportPlan = plan,
                                        videoExportState = TimeLapseVideoExportState.Ready(finalOutputPath),
                                    )
                                }
                            } finally {
                                // INVARIANT: Hold videoExportFileMutex across NonCancellable .mp4.tmp cleanup so no new export can race on the temp file.
                                val tempToCleanup = allocatedTempPath
                                if (!exportCompleted && tempToCleanup != null) {
                                    withContext(NonCancellable) {
                                        runCatching { exporter.cleanupTempFile(tempToCleanup) }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                if (exportGen == videoExportGeneration) {
                    updateState {
                        it.copy(
                            videoExportState = TimeLapseVideoExportState.Idle,
                            activeVideoExportPlan = null,
                        )
                    }
                }
                throw cancelled
            } catch (error: Throwable) {
                if (exportGen == videoExportGeneration) {
                    val safeMsg = scrubError(redactor, error, "Не удалось экспортировать видео таймлапса")
                    updateState {
                        it.copy(
                            videoExportState = TimeLapseVideoExportState.Error(safeMsg),
                            activeVideoExportPlan = null,
                        )
                    }
                }
            } finally {
                if (videoExportJob === currentJob) {
                    videoExportJob = null
                }
            }
        }
        videoExportJob = launchedJob
        launchedJob.start()
    }

    private fun cancelVideoExport() {
        videoExportGeneration++
        // INVARIANT: Keep videoExportJob reference until its finally block finishes .mp4.tmp cleanup so an immediate StartVideoExport awaits cancelAndJoin().
        videoExportJob?.cancel()
        if (currentState.videoExportState !is TimeLapseVideoExportState.Idle ||
            currentState.activeVideoExportPlan != null
        ) {
            updateState {
                it.copy(
                    videoExportState = TimeLapseVideoExportState.Idle,
                    activeVideoExportPlan = null,
                )
            }
        }
    }

    private fun periodFilterLabelRu(filter: TimeLapsePeriodFilter): String = when (filter) {
        TimeLapsePeriodFilter.LAST_30_DAYS -> "30 дней"
        TimeLapsePeriodFilter.THIS_SEASON -> "Сезон"
        TimeLapsePeriodFilter.THIS_YEAR -> "Год"
        TimeLapsePeriodFilter.ALL_TIME -> "Всё время"
    }

    private fun dispose() {
        loadGeneration++
        cancelVideoExport()
        stopPlayback()
        loadJob?.cancel()
        loadJob = null
        cachedSources = null
        updateState {
            AtlasTimeLapseUiState(
                scope = it.scope,
                maskPrivacyZones = maskPrivacyZonesByDefault,
                reduceMotionEnabled = it.reduceMotionEnabled,
                playbackSpeed = it.playbackSpeed,
            )
        }
        tryEmitEffect(AtlasTimeLapseEffect.Disposed)
    }

    private fun startPlaybackLoop() {
        playbackJob?.cancel()
        val timeline = currentState.timeline ?: return
        if (timeline.keyframes.size <= 1) {
            updateState { it.copy(isPlaying = false) }
            return
        }
        updateState { it.copy(isPlaying = true) }
        playbackJob = viewModelScope.launch {
            while (true) {
                val delayMs = currentState.frameDelayMs.coerceAtLeast(1L)
                delay(delayMs)
                val live = currentState
                val activeTimeline = live.timeline ?: break
                val lastIdx = activeTimeline.keyframes.lastIndex
                if (lastIdx <= 0 || live.currentKeyframeIndex >= lastIdx) {
                    updateState { it.copy(isPlaying = false) }
                    break
                }
                val nextIdx = (live.currentKeyframeIndex + 1).coerceAtMost(lastIdx)
                val reachedEnd = nextIdx >= lastIdx
                updateState {
                    it.copy(
                        currentKeyframeIndex = nextIdx,
                        currentKeyframe = activeTimeline.keyframes[nextIdx],
                        visibleHexes = activeTimeline.hexesAtKeyframe(nextIdx),
                        isPlaying = !reachedEnd,
                    )
                }
                if (reachedEnd) break
            }
        }
    }

    private fun stopPlayback() {
        playbackJob?.cancel()
        playbackJob = null
        if (currentState.isPlaying) {
            updateState { it.copy(isPlaying = false) }
        }
    }

    private fun buildTimelineForScope(
        sources: LoadedTimeLapseSources,
        scope: TimeLapseScope,
        periodFilter: TimeLapsePeriodFilter,
        maskPrivacyZones: Boolean,
        forExternalShare: Boolean,
    ): AtlasTimeLapseTimeline {
        val effectiveScope = if (forExternalShare) TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT else scope
        val rawHexes = when (effectiveScope) {
            TimeLapseScope.PERSONAL_ALL_SOURCES -> sources.liveUnlockedHexes
            TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT -> sources.shareSafeUnlockedHexes
        }
        val minEpochMs = computePeriodCutoffMs(periodFilter)
        val filteredHexes = if (minEpochMs == null) {
            rawHexes
        } else {
            rawHexes.filterTo(LinkedHashSet()) { it.firstUnlockedAtMs >= minEpochMs }
        }
        val filteredSummaries = if (minEpochMs == null) {
            sources.rideSummaries
        } else {
            sources.rideSummaries.filter { it.startedAtMs >= minEpochMs }
        }
        return AtlasTimeLapseEngine.buildTimeline(
            unlockedHexes = filteredHexes,
            rideSummaries = filteredSummaries,
            scope = effectiveScope,
            activePrivacyZones = sources.privacyZones,
            maskPrivacyZones = maskPrivacyZones || forExternalShare,
            hexCenterResolver = hexCenterResolver,
            privacyTrimSeed = privacyTrimSeed,
            forExternalShare = forExternalShare,
        )
    }

    private fun computePeriodCutoffMs(
        filter: TimeLapsePeriodFilter,
    ): Long? {
        if (filter == TimeLapsePeriodFilter.ALL_TIME) return null
        val refEpochMs = clock.nowEpochMs().coerceAtLeast(0L)
        if (refEpochMs <= 0L) return null
        return periodStartEpochMs(refEpochMs = refEpochMs, filter = filter)
    }

    private fun resolveKeyframeIndexForTimestamp(
        timeline: AtlasTimeLapseTimeline,
        targetEpochMs: Long?,
        reduceMotionEnabled: Boolean,
    ): Int {
        if (timeline.keyframes.isEmpty()) return 0
        if (targetEpochMs == null) return timeline.initialKeyframeIndex(reduceMotion = reduceMotionEnabled)
        var bestIdx = 0
        for (idx in timeline.keyframes.indices) {
            if (timeline.keyframes[idx].epochMs <= targetEpochMs) {
                bestIdx = idx
            } else {
                break
            }
        }
        return bestIdx
    }

    override fun onCleared() {
        cancelVideoExport()
        stopPlayback()
        loadJob?.cancel()
        super.onCleared()
    }

    public companion object {
        private const val MILLIS_PER_DAY: Long = 86_400_000L

        /**
         * Pure-KMP UTC period cutoff calculator (zero `java.time` dependencies).
         * Uses Howard Hinnant's civil-date algorithm for exact Gregorian leap-year boundaries.
         */
        public fun periodStartEpochMs(
            refEpochMs: Long,
            filter: TimeLapsePeriodFilter,
        ): Long? = when (filter) {
            TimeLapsePeriodFilter.ALL_TIME -> null
            TimeLapsePeriodFilter.LAST_30_DAYS -> (refEpochMs - 30L * MILLIS_PER_DAY).coerceAtLeast(0L)
            TimeLapsePeriodFilter.THIS_YEAR -> {
                val (year, _, _) = civilFromEpochDays(floorDiv(refEpochMs, MILLIS_PER_DAY))
                epochDaysFromCivil(year, 1, 1) * MILLIS_PER_DAY
            }
            TimeLapsePeriodFilter.THIS_SEASON -> {
                val (year, month, _) = civilFromEpochDays(floorDiv(refEpochMs, MILLIS_PER_DAY))
                val (seasonYear, seasonMonth) = when (month) {
                    in 3..5 -> year to 3
                    in 6..8 -> year to 6
                    in 9..11 -> year to 9
                    12 -> year to 12
                    else -> (year - 1) to 12
                }
                epochDaysFromCivil(seasonYear, seasonMonth, 1) * MILLIS_PER_DAY
            }
        }

        private fun floorDiv(a: Long, b: Long): Long {
            val q = a / b
            return if ((a xor b) < 0L && q * b != a) q - 1L else q
        }

        private fun civilFromEpochDays(zDays: Long): Triple<Int, Int, Int> {
            val z = zDays + 719_468L
            val era = if (z >= 0L) z / 146_097L else (z - 146_096L) / 146_097L
            val doe = (z - era * 146_097L)
            val yoe = (doe - doe / 1_460L + doe / 36_524L - doe / 146_096L) / 365L
            val y = yoe + era * 400L
            val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
            val mp = (5L * doy + 2L) / 153L
            val d = doy - (153L * mp + 2L) / 5L + 1L
            val m = mp + if (mp < 10L) 3L else -9L
            val year = (y + if (m <= 2L) 1L else 0L).toInt()
            return Triple(year, m.toInt(), d.toInt())
        }

        private fun epochDaysFromCivil(year: Int, month: Int, day: Int): Long {
            val y = year.toLong() - if (month <= 2) 1L else 0L
            val era = if (y >= 0L) y / 400L else (y - 399L) / 400L
            val yoe = y - era * 400L
            val m = month.toLong()
            val doy = (153L * (m + if (m > 2L) -3L else 9L) + 2L) / 5L + day.toLong() - 1L
            val doe = yoe * 365L + yoe / 4L - yoe / 100L + doy
            return era * 146_097L + doe - 719_468L
        }
    }
}
