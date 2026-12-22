package com.traverse.presentation.timelapse

import androidx.lifecycle.viewModelScope
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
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
import com.traverse.presentation.core.StateViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

public typealias TimeLapseSpeed = TimeLapsePlaybackSpeed

public enum class TimeLapsePeriodFilter {
    LAST_30_DAYS,
    THIS_SEASON,
    THIS_YEAR,
    ALL_TIME,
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
    private val clock: Clock? = null,
) : StateViewModel<AtlasTimeLapseUiState, AtlasTimeLapseEffect>(
    initialState = AtlasTimeLapseUiState(maskPrivacyZones = maskPrivacyZonesByDefault),
    scope = scope,
) {
    private data class LoadedTimeLapseSources(
        val liveUnlockedHexes: Set<Hex>,
        val shareSafeUnlockedHexes: Set<Hex>,
        val rideSummaries: List<RideSummary>,
        val privacyZones: List<PrivacyZone>,
    )

    private var loadJob: Job? = null
    private var playbackJob: Job? = null
    private var loadGeneration: Long = 0L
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
                    val sources = LoadedTimeLapseSources(
                        liveUnlockedHexes = liveHexes,
                        shareSafeUnlockedHexes = shareSafeHexes,
                        rideSummaries = summaries,
                        privacyZones = privacyZones,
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

    private fun dispose() {
        loadGeneration++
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
        val minEpochMs = computePeriodCutoffMs(sources, periodFilter)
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
        sources: LoadedTimeLapseSources,
        filter: TimeLapsePeriodFilter,
    ): Long? {
        if (filter == TimeLapsePeriodFilter.ALL_TIME) return null
        val maxDataEpochMs = maxOf(
            sources.liveUnlockedHexes.maxOfOrNull { it.firstUnlockedAtMs } ?: 0L,
            sources.rideSummaries.maxOfOrNull { maxOf(it.startedAtMs, it.endedAtMs) } ?: 0L,
        )
        val refEpochMs = clock?.nowEpochMs()?.coerceAtLeast(0L) ?: maxDataEpochMs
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
