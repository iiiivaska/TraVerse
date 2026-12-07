package com.traverse.adapters.observability

data class EnqueuedFlightRecord(
    val record: LogRecord,
    val droppedCountSnapshot: Long,
    val skipRemoteDispatch: Boolean = false,
)

interface FlightRecorderPort {
    val capacity: Int
    val droppedCount: Long

    fun enqueue(record: LogRecord, skipRemoteDispatch: Boolean = false): Boolean

    fun drain(maxRecords: Int = Int.MAX_VALUE): List<EnqueuedFlightRecord>

    fun currentOccupancy(): Int

    fun fillRatio(): Double = if (capacity <= 0) 0.0 else currentOccupancy().toDouble() / capacity.toDouble()

    fun clearForMemoryPressure()
}

// INVARIANT: Track 2.8A / 2.8B JNI seam — implemented by JVM NativeFlightRecorderBridge bound to C++20 Vyukov MPSC ring.
interface NativeFlightRecorderPort {
    fun drainBatch(maxRecords: Int): List<NativeFlightRecorderRecord>

    fun totalDroppedCount(): Long

    fun setChannelMinLevel(channelWireName: String, level: LogLevel)

    fun setRuntimeProfile(environment: RuntimeEnvironment, diagnosticModeActive: Boolean) = Unit

    fun onMemoryPressure(targetSlots: Int = 0) = Unit

    fun registerDrainListener(listener: () -> Unit) = Unit

    fun unregisterDrainListener() = Unit

    fun configureBlackBox(
        filePath: String,
        slotCount: Int = BlackBoxStatus.DEFAULT_SLOT_COUNT,
        allowSmallForTests: Boolean = false,
    ): Boolean = false

    fun disableBlackBox() = Unit

    fun evictBlackBoxForLowDisk() = disableBlackBox()

    fun blackBoxStatus(): BlackBoxStatus = BlackBoxStatus()

    fun drainRecoveredBlackBoxBatch(maxRecords: Int = 256): List<NativeFlightRecorderRecord> = emptyList()
}

class InMemoryFlightRecorder(
    override val capacity: Int = DEFAULT_CAPACITY,
    private val lazyAllocate: Boolean = true,
) : FlightRecorderPort {
    init {
        require(capacity > 0) { "Flight recorder capacity must be positive" }
    }

    private val lock = createPlatformLock()
    private var ring: ArrayDeque<EnqueuedFlightRecord>? = if (lazyAllocate) null else ArrayDeque(capacity)
    private var totalDropped: Long = 0L

    override val droppedCount: Long
        get() = lock.withLock { totalDropped }

    val isAllocated: Boolean
        get() = lock.withLock { ring != null }

    // INVARIANT: ADR-006 §4.1 — drop-and-count on overflow; never block or allocate beyond capacity.
    override fun enqueue(record: LogRecord, skipRemoteDispatch: Boolean): Boolean = lock.withLock {
        val buffer = ring ?: ArrayDeque<EnqueuedFlightRecord>(minOf(capacity, 64)).also { ring = it }
        if (buffer.size >= capacity) {
            totalDropped += 1L
            return@withLock false
        }
        buffer.addLast(
            EnqueuedFlightRecord(
                record = record,
                droppedCountSnapshot = totalDropped,
                skipRemoteDispatch = skipRemoteDispatch,
            ),
        )
        true
    }

    override fun drain(maxRecords: Int): List<EnqueuedFlightRecord> = lock.withLock {
        val buffer = ring ?: return@withLock emptyList()
        if (buffer.isEmpty() || maxRecords <= 0) return@withLock emptyList()
        val count = minOf(maxRecords, buffer.size)
        val currentDropped = totalDropped
        val out = ArrayList<EnqueuedFlightRecord>(count)
        repeat(count) {
            val item = buffer.removeFirst()
            // INVARIANT: ADR-006 §4.1 — surface latest cumulative dropped_count on drained snapshots even without a later enqueue.
            out.add(item.copy(droppedCountSnapshot = maxOf(item.droppedCountSnapshot, currentDropped)))
        }
        out
    }

    override fun currentOccupancy(): Int = lock.withLock { ring?.size ?: 0 }

    override fun clearForMemoryPressure() = lock.withLock {
        ring?.clear()
        ring = null
    }

    companion object {
        const val DEFAULT_CAPACITY: Int = 16_384
        const val HIGH_WATERMARK_RATIO: Double = 0.75
    }
}

sealed interface RateLimitDecision {
    data class Allow(val suppressedSinceLastWindow: Long) : RateLimitDecision

    data object Suppress : RateLimitDecision
}

class ProducerRateLimiter(
    private val maxEventsPerWindow: Int = DEFAULT_MAX_EVENTS_PER_WINDOW,
    private val windowNs: Long = DEFAULT_WINDOW_NS,
) {
    init {
        require(maxEventsPerWindow > 0) { "maxEventsPerWindow must be positive" }
        require(windowNs > 0L) { "windowNs must be positive" }
    }

    private data class WindowState(
        var windowStartNs: Long,
        var emittedInWindow: Int,
        var suppressedTotal: Long,
    )

    private val lock = createPlatformLock()
    private val windows = LinkedHashMap<String, WindowState>()

    fun evaluate(channel: LogChannel, eventName: String, level: LogLevel, monoNs: Long): RateLimitDecision {
        // INVARIANT: ADR-006 §4.3 — FATAL records are exempt from tunnel storm suppression.
        if (level == LogLevel.FATAL) {
            return RateLimitDecision.Allow(suppressedSinceLastWindow = 0L)
        }
        return lock.withLock {
            val key = "${channel.wireName}|$eventName"
            val existing = windows[key]
            if (existing == null) {
                if (windows.size >= MAX_TRACKED_KEYS) {
                    windows.clear()
                }
                windows[key] = WindowState(windowStartNs = monoNs, emittedInWindow = 1, suppressedTotal = 0L)
                return@withLock RateLimitDecision.Allow(suppressedSinceLastWindow = 0L)
            }
            if (monoNs - existing.windowStartNs >= windowNs) {
                val suppressed = existing.suppressedTotal
                existing.windowStartNs = monoNs
                existing.emittedInWindow = 1
                existing.suppressedTotal = 0L
                return@withLock RateLimitDecision.Allow(suppressedSinceLastWindow = suppressed)
            }
            if (existing.emittedInWindow < maxEventsPerWindow) {
                existing.emittedInWindow += 1
                return@withLock RateLimitDecision.Allow(suppressedSinceLastWindow = 0L)
            }
            existing.suppressedTotal += 1L
            RateLimitDecision.Suppress
        }
    }

    companion object {
        const val DEFAULT_MAX_EVENTS_PER_WINDOW: Int = 5
        const val DEFAULT_WINDOW_NS: Long = 10_000_000_000L
        private const val MAX_TRACKED_KEYS: Int = 512
    }
}
