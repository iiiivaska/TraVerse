package com.traverse.presentation.imports

import androidx.lifecycle.viewModelScope
import com.traverse.domain.dedup.DeduplicationDecision
import com.traverse.domain.dedup.MultiSourceDeduplicator
import com.traverse.domain.model.ActivityImport
import com.traverse.domain.model.ActivityImportStatus
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.Ride
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.StoragePort
import com.traverse.presentation.core.StateViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

public enum class BulkImportPhase {
    IDLE,
    RUNNING,
    COMPLETED,
    CANCELLED,
}

public data class ImportCheckpoint(
    val archiveHash: String,
    val entryPath: String,
)

public interface ImportCheckpointStore {
    public suspend fun loadCompletedCheckpoints(): Set<ImportCheckpoint>

    public suspend fun recordCheckpoint(checkpoint: ImportCheckpoint)

    public suspend fun clearCheckpoints()
}

public class InMemoryImportCheckpointStore : ImportCheckpointStore {
    private val checkpoints = linkedSetOf<ImportCheckpoint>()

    override suspend fun loadCompletedCheckpoints(): Set<ImportCheckpoint> = checkpoints.toSet()

    override suspend fun recordCheckpoint(checkpoint: ImportCheckpoint) {
        checkpoints += checkpoint
    }

    override suspend fun clearCheckpoints() {
        checkpoints.clear()
    }
}

public sealed interface ImportEntryOutcome {
    public data class Parsed(val ride: Ride) : ImportEntryOutcome

    public data class Failed(val reason: String) : ImportEntryOutcome
}

public data class ImportCandidate(
    val entryPath: String,
    val sourceProvider: SourceProvider,
    val archiveHash: String? = null,
    val parse: suspend () -> ImportEntryOutcome,
)

public data class BulkImportUiState(
    val phase: BulkImportPhase = BulkImportPhase.IDLE,
    val totalCount: Int = 0,
    val processedCount: Int = 0,
    val acceptedCount: Int = 0,
    val duplicateCount: Int = 0,
    val skippedCount: Int = 0,
    val failedCount: Int = 0,
    val currentEntryPath: String? = null,
    val itemRecords: List<ActivityImport> = emptyList(),
    val quarantinedRideIds: List<UuidV7> = emptyList(),
    val completedCheckpoints: Set<ImportCheckpoint> = emptySet(),
    val recentFailures: List<String> = emptyList(),
    val errorMessage: String? = null,
) {
    public val progressFraction: Double
        get() = if (totalCount <= 0) 0.0 else (processedCount.toDouble() / totalCount.toDouble()).coerceIn(0.0, 1.0)
}

public sealed interface BulkImportIntent {
    public data class StartImport(val candidates: List<ImportCandidate>) : BulkImportIntent

    public data object CancelImport : BulkImportIntent

    public data object Reset : BulkImportIntent

    public data object DismissError : BulkImportIntent
}

public sealed interface BulkImportEffect {
    public data class BatchCompleted(
        val accepted: Int,
        val duplicate: Int,
        val skipped: Int,
        val failed: Int,
    ) : BulkImportEffect

    public data class BatchCancelled(val preservedAccepted: Int) : BulkImportEffect
}

public class BulkImportViewModel(
    private val storagePort: StoragePort,
    private val deduplicator: MultiSourceDeduplicator,
    private val clock: Clock,
    private val idGenerator: UuidV7Generator,
    private val redactor: RedactorPort,
    scope: CoroutineScope,
    private val checkpointStore: ImportCheckpointStore = InMemoryImportCheckpointStore(),
) : StateViewModel<BulkImportUiState, BulkImportEffect>(
    initialState = BulkImportUiState(),
    scope = scope,
) {
    private var importJob: Job? = null
    private var resetJob: Job? = null
    private var latestImportId: Long = 0L

    public fun onIntent(intent: BulkImportIntent) {
        when (intent) {
            is BulkImportIntent.StartImport -> startImport(intent.candidates)
            BulkImportIntent.CancelImport -> cancelImport()
            BulkImportIntent.Reset -> reset()
            BulkImportIntent.DismissError -> updateState { it.copy(errorMessage = null) }
        }
    }

    private fun startImport(candidates: List<ImportCandidate>) {
        if (candidates.isEmpty()) {
            updateState { it.copy(errorMessage = "No Activity Import entries selected") }
            return
        }
        if (importJob?.isActive == true) return

        val runId = ++latestImportId
        val pendingReset = resetJob
        updateState {
            it.copy(
                phase = BulkImportPhase.RUNNING,
                totalCount = candidates.size,
                processedCount = 0,
                acceptedCount = 0,
                duplicateCount = 0,
                skippedCount = 0,
                failedCount = 0,
                currentEntryPath = null,
                itemRecords = emptyList(),
                quarantinedRideIds = emptyList(),
                recentFailures = emptyList(),
                errorMessage = null,
            )
        }

        val job = viewModelScope.launch {
            var completedNormally = false
            try {
                // WHY: await any in-flight Reset checkpoint clear before reading checkpoints so Reset -> StartImport is strictly serialized.
                pendingReset?.join()
                if (runId != latestImportId) return@launch
                // INVARIANT: load persisted (archive_hash, entry_path) checkpoints before batch start so process restart resumes idempotently (ADR-003 §2.4).
                val persistedResult = runCancellableCatching { checkpointStore.loadCompletedCheckpoints() }
                if (runId != latestImportId) return@launch
                val persistedError = persistedResult.exceptionOrNull()
                if (persistedError != null) {
                    updateState {
                        it.copy(
                            phase = BulkImportPhase.IDLE,
                            errorMessage = scrubError(redactor, persistedError, "Failed to load import checkpoints"),
                        )
                    }
                    return@launch
                }
                val existingCheckpoints = currentState.completedCheckpoints + persistedResult.getOrThrow()
                updateState { it.copy(completedCheckpoints = existingCheckpoints) }

                for (candidate in candidates) {
                    currentCoroutineContext().ensureActive()
                    if (runId != latestImportId) return@launch

                    val checkpoint = candidate.archiveHash?.let { ImportCheckpoint(it, candidate.entryPath) }
                    if (checkpoint != null && checkpoint in existingCheckpoints) {
                        updateState { current ->
                            current.copy(
                                processedCount = current.processedCount + 1,
                                skippedCount = current.skippedCount + 1,
                                currentEntryPath = candidate.entryPath,
                            )
                        }
                        continue
                    }

                    updateState { it.copy(currentEntryPath = candidate.entryPath) }

                    val outcomeResult = runCancellableCatching { candidate.parse() }
                    if (runId != latestImportId) return@launch
                    val parseError = outcomeResult.exceptionOrNull()
                    if (parseError != null) {
                        recordFailure(candidate, scrubError(redactor, parseError, "Activity Import parse failed"))
                        continue
                    }
                    val outcome = outcomeResult.getOrThrow()

                    when (outcome) {
                        is ImportEntryOutcome.Failed -> {
                            val scrubbed = redactor.redactMessage(outcome.reason).ifBlank { "Corrupt import entry" }
                            recordFailure(candidate, scrubbed)
                        }

                        is ImportEntryOutcome.Parsed -> {
                            val ingestResult = runCancellableCatching {
                                storagePort.ingestRideWithDeduplication(outcome.ride, deduplicator)
                            }
                            if (runId != latestImportId) return@launch
                            ingestResult.fold(
                                onSuccess = { decision ->
                                    if (checkpoint != null) {
                                        val saveCheckpointResult = runCancellableCatching {
                                            checkpointStore.recordCheckpoint(checkpoint)
                                        }
                                        if (runId != latestImportId) return@fold
                                        val checkpointError = saveCheckpointResult.exceptionOrNull()
                                        if (checkpointError != null) {
                                            recordFailure(
                                                candidate,
                                                scrubError(redactor, checkpointError, "Failed to persist import checkpoint"),
                                            )
                                            return@fold
                                        }
                                    }
                                    recordDecision(candidate, decision, checkpoint)
                                },
                                onFailure = { error ->
                                    recordFailure(candidate, scrubError(redactor, error, "Activity Import storage failed"))
                                },
                            )
                        }
                    }
                }
                completedNormally = true
            } finally {
                if (runId == latestImportId) {
                    if (completedNormally) {
                        updateState { it.copy(phase = BulkImportPhase.COMPLETED, currentEntryPath = null) }
                        val finalState = currentState
                        tryEmitEffect(
                            BulkImportEffect.BatchCompleted(
                                accepted = finalState.acceptedCount,
                                duplicate = finalState.duplicateCount,
                                skipped = finalState.skippedCount,
                                failed = finalState.failedCount,
                            ),
                        )
                    } else {
                        updateState { current ->
                            current.copy(
                                phase = if (current.phase == BulkImportPhase.RUNNING) BulkImportPhase.CANCELLED else current.phase,
                                currentEntryPath = null,
                            )
                        }
                    }
                }
            }
        }
        importJob = job
    }

    private fun recordDecision(
        candidate: ImportCandidate,
        decision: DeduplicationDecision,
        checkpoint: ImportCheckpoint?,
    ) {
        val nowMs = clock.nowEpochMs().coerceAtLeast(0L)
        val recordId = idGenerator.next()
        val (status, resultingRideId) = when (decision) {
            is DeduplicationDecision.KeepAsDistinct ->
                ActivityImportStatus.IMPORTED to decision.incomingRide.id

            is DeduplicationDecision.IdempotentUpdate ->
                ActivityImportStatus.MERGED_DUPLICATE to decision.incomingRide.id

            is DeduplicationDecision.MergeDuplicate ->
                ActivityImportStatus.MERGED_DUPLICATE to decision.winner.id

            is DeduplicationDecision.SkipSelfWrite ->
                ActivityImportStatus.SKIPPED_SELF_WRITE to null
        }
        val importRecord = ActivityImport(
            id = recordId,
            sourceProvider = candidate.sourceProvider,
            archiveHash = candidate.archiveHash,
            entryPath = candidate.entryPath,
            status = status,
            resultingRideId = resultingRideId,
            importedAtMs = nowMs,
        )
        val persistedRide = when (decision) {
            is DeduplicationDecision.KeepAsDistinct -> decision.incomingRide
            is DeduplicationDecision.IdempotentUpdate -> decision.incomingRide
            is DeduplicationDecision.MergeDuplicate -> decision.winner
            is DeduplicationDecision.SkipSelfWrite -> null
        }
        val isQuarantined = persistedRide != null && (
            persistedRide.provenance.integrityFlag == IntegrityFlag.TRIMMED_MOTORIZED ||
                persistedRide.track?.segments?.any { it.suspectedMotorized } == true
            )
        updateState { current ->
            val updatedCheckpoints = if (checkpoint != null) {
                current.completedCheckpoints + checkpoint
            } else {
                current.completedCheckpoints
            }
            val updatedQuarantined = if (isQuarantined && resultingRideId != null && resultingRideId !in current.quarantinedRideIds) {
                current.quarantinedRideIds + resultingRideId
            } else {
                current.quarantinedRideIds
            }
            current.copy(
                processedCount = current.processedCount + 1,
                acceptedCount = current.acceptedCount + if (status == ActivityImportStatus.IMPORTED) 1 else 0,
                duplicateCount = current.duplicateCount + if (status == ActivityImportStatus.MERGED_DUPLICATE) 1 else 0,
                skippedCount = current.skippedCount + if (status == ActivityImportStatus.SKIPPED_SELF_WRITE) 1 else 0,
                itemRecords = current.itemRecords + importRecord,
                quarantinedRideIds = updatedQuarantined,
                completedCheckpoints = updatedCheckpoints,
            )
        }
    }

    private fun recordFailure(candidate: ImportCandidate, scrubbedReason: String) {
        val nowMs = clock.nowEpochMs().coerceAtLeast(0L)
        val record = ActivityImport(
            id = idGenerator.next(),
            sourceProvider = candidate.sourceProvider,
            archiveHash = candidate.archiveHash,
            entryPath = candidate.entryPath,
            status = ActivityImportStatus.FAILED,
            resultingRideId = null,
            importedAtMs = nowMs,
        )
        updateState { current ->
            current.copy(
                processedCount = current.processedCount + 1,
                failedCount = current.failedCount + 1,
                itemRecords = current.itemRecords + record,
                recentFailures = current.recentFailures + "${candidate.entryPath}: $scrubbedReason",
            )
        }
    }

    private fun cancelImport() {
        val job = importJob ?: return
        if (!job.isActive) return
        // INVARIANT: cancelling stops remaining entries without rolling back already persisted Rides and immediately frees the slot for a subsequent StartImport.
        val acceptedSoFar = currentState.acceptedCount
        latestImportId++
        importJob = null
        updateState { it.copy(phase = BulkImportPhase.CANCELLED, currentEntryPath = null) }
        job.cancel()
        tryEmitEffect(BulkImportEffect.BatchCancelled(preservedAccepted = acceptedSoFar))
    }

    private fun reset() {
        if (importJob?.isActive == true) return
        updateState { BulkImportUiState() }
        val priorReset = resetJob
        resetJob = viewModelScope.launch {
            priorReset?.join()
            runCancellableCatching { checkpointStore.clearCheckpoints() }
        }
    }
}
