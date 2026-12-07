package com.traverse.adapters.observability

// INVARIANT: ADR-006 §3–§4 — JVM/Android JNI bindings matching packages/platform-adapters/native/src/observability_jni_bridge.cpp 1:1.
object NativeFlightRecorderBridge : NativeFlightRecorderPort {
    private const val PACKED_RECORD_STRIDE: Int = 32
    private const val MAX_KV_PER_RECORD: Int = 6
    private const val DEFAULT_FLUSH_TIMEOUT_MS: Int = 100

    private const val SDK_REC: Int = 1
    private const val SDK_ROUTE: Int = 2
    private const val SDK_FOG: Int = 3

    @Volatile
    private var drainListener: (() -> Unit)? = null

    private val CHANNEL_MAP: Map<String, Pair<Int, Int>> = mapOf(
        LogChannel.SDK_REC_WAL.wireName to (SDK_REC to 0),
        LogChannel.SDK_REC_PARSER.wireName to (SDK_REC to 1),
        LogChannel.SDK_REC_ANTICHEAT.wireName to (SDK_REC to 2),
        LogChannel.SDK_REC_H3.wireName to (SDK_REC to 3),
        LogChannel.SDK_REC_CLIP.wireName to (SDK_REC to 4),
        LogChannel.SDK_ROUTE_ACTOR.wireName to (SDK_ROUTE to 0),
        LogChannel.SDK_ROUTE_MULTIPACK.wireName to (SDK_ROUTE to 1),
        LogChannel.SDK_ROUTE_MIDGARD.wireName to (SDK_ROUTE to 2),
        LogChannel.SDK_FOG_PREP.wireName to (SDK_FOG to 0),
        LogChannel.SDK_FOG_METAL.wireName to (SDK_FOG to 1),
        LogChannel.SDK_FOG_GLES.wireName to (SDK_FOG to 2),
        LogChannel.SDK_FOG_MAPLIBRE.wireName to (SDK_FOG to 3),
    )

    @JvmStatic
    external fun monotonicBootNsNative(): Long

    @JvmStatic
    external fun initAndAttachL0SinksNative(isDebug: Boolean, profileCode: Int): Boolean

    @JvmStatic
    external fun setChannelLevelNative(sdkCode: Int, channelId: Int, minLevel: Int)

    @JvmStatic
    external fun setRuntimeProfileNative(profileCode: Int)

    @JvmStatic
    external fun enqueueManagedEventNative(
        channelId: Int,
        eventId: Int,
        level: Int,
        statusCode: Int,
        kvMeta: IntArray?,
        kvValues: LongArray?,
    ): Boolean

    @JvmStatic
    external fun flushNative(timeoutMs: Int): Boolean

    @JvmStatic
    external fun onMemoryWarningNative(targetSlots: Int)

    @JvmStatic
    external fun getStatsNative(): LongArray?

    @JvmStatic
    external fun pollDrainedBatchNative(maxRecords: Int): LongArray?

    @JvmStatic
    external fun decodeEventNameNative(sdkCode: Int, eventId: Int): String?

    @JvmStatic
    external fun decodeChannelNameNative(sdkCode: Int, channelId: Int): String?

    @JvmStatic
    external fun decodeKeyNameNative(sdkCode: Int, keyId: Int): String?

    @JvmStatic
    external fun dictVersionNative(sdkCode: Int): Int

    @JvmStatic
    external fun configureBlackBoxNative(filePath: String, slotCount: Int, allowSmallForTests: Boolean): Boolean

    @JvmStatic
    external fun disableBlackBoxNative()

    @JvmStatic
    external fun evictBlackBoxForLowDiskNative()

    @JvmStatic
    external fun getBlackBoxStatsNative(): LongArray?

    @JvmStatic
    external fun pollRecoveredBlackBoxBatchNative(maxRecords: Int): LongArray?

    // INVARIANT: ADR-006 §3.1 — must run strictly after System.loadLibrary("traverse_native_core") and before any L0 handles are created.
    fun initAndAttachForProfile(environment: RuntimeEnvironment, diagnosticModeActive: Boolean = false): Boolean {
        val isDebug = environment == RuntimeEnvironment.DEBUG
        val profileCode = toNativeProfileCode(environment, diagnosticModeActive)
        return runCatching { initAndAttachL0SinksNative(isDebug, profileCode) }.getOrDefault(false)
    }

    override fun drainBatch(maxRecords: Int): List<NativeFlightRecorderRecord> {
        if (maxRecords <= 0) return emptyList()
        runCatching { flushNative(DEFAULT_FLUSH_TIMEOUT_MS) }
        val packed = runCatching { pollDrainedBatchNative(maxRecords) }.getOrNull() ?: return emptyList()
        return unpackDrainedBatch(
            packed = packed,
            decodeChannel = { sdk, chId -> runCatching { decodeChannelNameNative(sdk, chId) }.getOrNull() ?: "core.unknown" },
            decodeEvent = { sdk, evId -> runCatching { decodeEventNameNative(sdk, evId) }.getOrNull() ?: "UNKNOWN_EVENT" },
            decodeKey = { sdk, keyId -> runCatching { decodeKeyNameNative(sdk, keyId) }.getOrNull() ?: "unknown_key" },
        )
    }

    override fun totalDroppedCount(): Long {
        val stats = runCatching { getStatsNative() }.getOrNull() ?: return 0L
        return if (stats.size >= 3) stats[2].coerceAtLeast(0L) else 0L
    }

    override fun setChannelMinLevel(channelWireName: String, level: LogLevel) {
        val target = CHANNEL_MAP[channelWireName] ?: return
        runCatching { setChannelLevelNative(target.first, target.second, level.code) }
    }

    override fun setRuntimeProfile(environment: RuntimeEnvironment, diagnosticModeActive: Boolean) {
        val profileCode = toNativeProfileCode(environment, diagnosticModeActive)
        runCatching { setRuntimeProfileNative(profileCode) }
    }

    override fun onMemoryPressure(targetSlots: Int) {
        runCatching { onMemoryWarningNative(targetSlots.coerceAtLeast(0)) }
    }

    override fun registerDrainListener(listener: () -> Unit) {
        drainListener = listener
    }

    override fun unregisterDrainListener() {
        drainListener = null
    }

    override fun configureBlackBox(
        filePath: String,
        slotCount: Int,
        allowSmallForTests: Boolean,
    ): Boolean {
        if (filePath.isBlank() || slotCount <= 0) return false
        return runCatching { configureBlackBoxNative(filePath, slotCount, allowSmallForTests) }.getOrDefault(false)
    }

    override fun disableBlackBox() {
        runCatching { disableBlackBoxNative() }
    }

    override fun evictBlackBoxForLowDisk() {
        runCatching { evictBlackBoxForLowDiskNative() }
    }

    override fun blackBoxStatus(): BlackBoxStatus {
        val raw = runCatching { getBlackBoxStatsNative() }.getOrNull() ?: return BlackBoxStatus()
        return unpackBlackBoxStatus(raw)
    }

    override fun drainRecoveredBlackBoxBatch(maxRecords: Int): List<NativeFlightRecorderRecord> {
        if (maxRecords <= 0) return emptyList()
        val packed = runCatching { pollRecoveredBlackBoxBatchNative(maxRecords) }.getOrNull() ?: return emptyList()
        return unpackDrainedBatch(
            packed = packed,
            decodeChannel = { sdk, chId -> runCatching { decodeChannelNameNative(sdk, chId) }.getOrNull() ?: "core.unknown" },
            decodeEvent = { sdk, evId -> runCatching { decodeEventNameNative(sdk, evId) }.getOrNull() ?: "UNKNOWN_EVENT" },
            decodeKey = { sdk, keyId -> runCatching { decodeKeyNameNative(sdk, keyId) }.getOrNull() ?: "unknown_key" },
        )
    }

    internal fun unpackBlackBoxStatus(raw: LongArray): BlackBoxStatus {
        if (raw.size < 9) return BlackBoxStatus()
        return BlackBoxStatus(
            active = raw[0] != 0L,
            fallbackToRam = raw[1] != 0L,
            writtenSlots = raw[2].coerceAtLeast(0L),
            droppedSlots = raw[3].coerceAtLeast(0L),
            recoveredCount = raw[4].coerceAtLeast(0L),
            corruptSlotsSkipped = raw[5].coerceAtLeast(0L),
            sessionGen = raw[6].coerceAtLeast(0L),
            fileSizeBytes = raw[7].coerceAtLeast(0L),
            slotCount = raw[8].coerceAtLeast(0L).toInt(),
        )
    }

    // INVARIANT: Ready JNI upcall seam for native set_drain_callback() (packages/platform-adapters/native/ is owned by #85, outside #86 boundaries).
    @JvmStatic
    fun onNativeBatchDrainedFromJni() {
        drainListener?.invoke()
    }

    internal fun toNativeProfileCode(environment: RuntimeEnvironment, diagnosticModeActive: Boolean): Int =
        when {
            environment == RuntimeEnvironment.DEBUG -> 2
            environment == RuntimeEnvironment.TESTFLIGHT_BETA || diagnosticModeActive -> 1
            else -> 0
        }

    internal fun unpackDrainedBatch(
        packed: LongArray,
        decodeChannel: (sdkCode: Int, channelId: Int) -> String,
        decodeEvent: (sdkCode: Int, eventId: Int) -> String,
        decodeKey: (sdkCode: Int, keyId: Int) -> String,
    ): List<NativeFlightRecorderRecord> {
        val recordCount = packed.size / PACKED_RECORD_STRIDE
        if (recordCount <= 0) return emptyList()
        val out = ArrayList<NativeFlightRecorderRecord>(recordCount)
        for (i in 0 until recordCount) {
            val base = i * PACKED_RECORD_STRIDE
            val dropped = packed[base + 1].coerceAtLeast(0L)
            val suppressed = packed[base + 2].coerceAtLeast(0L)
            val sourceSdk = packed[base + 3].toInt()
            val channelId = packed[base + 4].toInt()
            val eventId = packed[base + 5].toInt()
            val levelCode = packed[base + 6].toInt()
            val statusCode = packed[base + 7].toInt()
            val tidHash = packed[base + 8]
            val monoNs = packed[base + 9].coerceAtLeast(0L)
            val dictVersion = packed[base + 10].toInt().coerceAtLeast(1)
            val kvCount = packed[base + 11].toInt().coerceIn(0, MAX_KV_PER_RECORD)

            val kvs = ArrayList<LogKv>(kvCount + if (suppressed > 0L) 1 else 0)
            for (k in 0 until kvCount) {
                val kvBase = base + 12 + k * 3
                val meta = packed[kvBase]
                val keyId = (meta and 0xFFFFL).toInt()
                val typeCode = ((meta ushr 16) and 0xFFL).toInt()
                val sensCode = ((meta ushr 24) and 0xFFL).toInt()
                val rawBits = packed[kvBase + 1]
                val kvValue: KvValue = when (typeCode) {
                    1 -> KvValue.I64(rawBits)
                    2 -> KvValue.U64(rawBits.toULong())
                    3 -> KvValue.F64(Double.fromBits(rawBits))
                    4 -> KvValue.Bool(rawBits != 0L)
                    5 -> KvValue.I64(rawBits and 0xFFFFFFFFL)
                    else -> continue
                }
                val sensitivity = when (sensCode) {
                    1 -> KvSensitivity.GEO
                    2 -> KvSensitivity.PHI
                    3 -> KvSensitivity.PATH
                    else -> KvSensitivity.NONE
                }
                val keyName = decodeKey(sourceSdk, keyId)
                kvs.add(LogKv(key = keyName, value = kvValue, sensitivity = sensitivity))
            }
            if (suppressed > 0L) {
                kvs.add(LogKv(key = "suppressed_count", value = KvValue.I64(suppressed), sensitivity = KvSensitivity.NONE))
            }
            out.add(
                NativeFlightRecorderRecord(
                    channelWireName = decodeChannel(sourceSdk, channelId),
                    eventName = decodeEvent(sourceSdk, eventId),
                    levelCode = levelCode,
                    statusCode = statusCode,
                    tidHash = tidHash,
                    monoNs = monoNs,
                    dictVersion = dictVersion,
                    droppedCount = dropped,
                    kvs = kvs,
                ),
            )
        }
        return out
    }
}
