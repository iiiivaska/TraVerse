package com.traverse.presentation.history

import androidx.lifecycle.viewModelScope
import com.traverse.domain.model.Bike
import com.traverse.domain.model.RideSummary
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.StoragePort
import com.traverse.presentation.core.StateViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

public enum class RideSourceFilter {
    ALL,
    NATIVE_GPS,
    FILE_IMPORT,
    APPLE_HEALTHKIT,
    ;

    public fun matches(provider: SourceProvider): Boolean = when (this) {
        ALL -> true
        NATIVE_GPS -> provider == SourceProvider.NATIVE_GPS
        FILE_IMPORT -> when (provider) {
            SourceProvider.FILE_IMPORT_FIT,
            SourceProvider.FILE_IMPORT_GPX,
            SourceProvider.FILE_IMPORT_TCX,
            -> true
            SourceProvider.NATIVE_GPS,
            SourceProvider.APPLE_HEALTHKIT,
            -> false
        }
        APPLE_HEALTHKIT -> provider == SourceProvider.APPLE_HEALTHKIT
    }
}

public data class RideHistoryUiState(
    val isLoading: Boolean = false,
    val allSummaries: List<RideSummary> = emptyList(),
    val filteredSummaries: List<RideSummary> = emptyList(),
    val bikes: List<Bike> = emptyList(),
    val sourceFilter: RideSourceFilter = RideSourceFilter.ALL,
    val bikeFilterId: UuidV7? = null,
    val totalRidesCount: Int = 0,
    val totalDistanceKm: Double = 0.0,
    val totalDurationMs: Long = 0L,
    val totalUnlockedHexes: Int = 0,
    val errorMessage: String? = null,
)

public sealed interface RideHistoryIntent {
    public data object Refresh : RideHistoryIntent

    public data class SetSourceFilter(val filter: RideSourceFilter) : RideHistoryIntent

    public data class SetBikeFilter(val bikeId: UuidV7?) : RideHistoryIntent

    public data object DismissError : RideHistoryIntent
}

public sealed interface RideHistoryEffect {
    public data object Refreshed : RideHistoryEffect
}

public class RideHistoryViewModel(
    private val storagePort: StoragePort,
    private val redactor: RedactorPort,
    scope: CoroutineScope,
) : StateViewModel<RideHistoryUiState, RideHistoryEffect>(
    initialState = RideHistoryUiState(),
    scope = scope,
) {
    private var refreshJob: Job? = null
    private var refreshGeneration: Long = 0L

    public fun onIntent(intent: RideHistoryIntent) {
        when (intent) {
            RideHistoryIntent.Refresh -> refresh()
            is RideHistoryIntent.SetSourceFilter -> updateFilters(
                sourceFilter = intent.filter,
                bikeFilterId = currentState.bikeFilterId,
            )
            is RideHistoryIntent.SetBikeFilter -> updateFilters(
                sourceFilter = currentState.sourceFilter,
                bikeFilterId = intent.bikeId,
            )
            RideHistoryIntent.DismissError -> updateState { it.copy(errorMessage = null) }
        }
    }

    private fun refresh() {
        val generation = ++refreshGeneration
        refreshJob?.cancel()
        updateState { it.copy(isLoading = true, errorMessage = null) }
        refreshJob = viewModelScope.launch {
            try {
                val result = runCancellableCatching {
                    val summaries = storagePort.getAllRideSummaries()
                    val bikes = storagePort.getAllBikes()
                    summaries to bikes
                }
                if (generation != refreshGeneration) return@launch
                result.fold(
                    onSuccess = { (summaries, bikes) ->
                        updateState { state ->
                            state.withAppliedFilters(
                                allSummaries = summaries,
                                bikes = bikes,
                                sourceFilter = state.sourceFilter,
                                bikeFilterId = state.bikeFilterId,
                            ).copy(errorMessage = null)
                        }
                        tryEmitEffect(RideHistoryEffect.Refreshed)
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Не удалось загрузить историю заездов"))
                        }
                    },
                )
            } finally {
                if (generation == refreshGeneration) {
                    updateState { it.copy(isLoading = false) }
                }
            }
        }
    }

    private fun updateFilters(
        sourceFilter: RideSourceFilter,
        bikeFilterId: UuidV7?,
    ) {
        updateState { state ->
            state.withAppliedFilters(
                allSummaries = state.allSummaries,
                bikes = state.bikes,
                sourceFilter = sourceFilter,
                bikeFilterId = bikeFilterId,
            )
        }
    }

    private fun RideHistoryUiState.withAppliedFilters(
        allSummaries: List<RideSummary>,
        bikes: List<Bike>,
        sourceFilter: RideSourceFilter,
        bikeFilterId: UuidV7?,
    ): RideHistoryUiState {
        val filtered = allSummaries.filter { summary ->
            sourceFilter.matches(summary.provenance.sourceProvider) &&
                (bikeFilterId == null || summary.bikeId == bikeFilterId)
        }
        return copy(
            allSummaries = allSummaries,
            filteredSummaries = filtered,
            bikes = bikes,
            sourceFilter = sourceFilter,
            bikeFilterId = bikeFilterId,
            totalRidesCount = filtered.size,
            totalDistanceKm = filtered.sumOf { it.distanceMeters } / 1_000.0,
            totalDurationMs = filtered.sumOf { it.durationMs },
            totalUnlockedHexes = filtered.sumOf { it.unlockedHexCount },
        )
    }
}
