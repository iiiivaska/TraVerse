package com.traverse.presentation.core

import androidx.lifecycle.ViewModel
import com.traverse.domain.ports.RedactorPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update

public abstract class StateViewModel<S, E>(
    initialState: S,
    scope: CoroutineScope,
) : ViewModel(scope) {
    private val _uiState = MutableStateFlow(initialState)
    public val uiState: StateFlow<S> = _uiState.asStateFlow()

    private val _effects = Channel<E>(Channel.BUFFERED)
    public val effects: Flow<E> = _effects.receiveAsFlow()

    protected val currentState: S
        get() = _uiState.value

    protected fun updateState(transform: (S) -> S) {
        _uiState.update(transform)
    }

    protected suspend fun emitEffect(effect: E) {
        _effects.send(effect)
    }

    protected fun tryEmitEffect(effect: E): Boolean = _effects.trySend(effect).isSuccess

    protected fun scrubError(
        redactor: RedactorPort,
        throwable: Throwable,
        fallback: String,
    ): String {
        val raw = throwable.message?.takeIf { it.isNotBlank() } ?: fallback
        return redactor.redactMessage(raw).ifBlank { fallback }
    }

    protected inline fun <T> runCancellableCatching(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (error: CancellationException) {
            // INVARIANT: never swallow structured coroutine cancellation.
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }

    override fun onCleared() {
        _effects.close()
        super.onCleared()
    }
}
