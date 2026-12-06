package com.traverse.presentation

import com.traverse.domain.StoragePort
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

public data class AtlasBootstrapUiState(
    val unlockedHexCount: Int = 0,
    val isReady: Boolean = false,
)

/**
 * Layer-3 shared ViewModel contract scaffold (ADR-001).
 */
public class AtlasBootstrapController(
    private val storagePort: StoragePort,
) {
    private val _state = MutableStateFlow(AtlasBootstrapUiState())
    public val state: StateFlow<AtlasBootstrapUiState> = _state.asStateFlow()

    public suspend fun refresh() {
        _state.value = AtlasBootstrapUiState(
            unlockedHexCount = storagePort.countUnlockedHexes(),
            isReady = true,
        )
    }
}
