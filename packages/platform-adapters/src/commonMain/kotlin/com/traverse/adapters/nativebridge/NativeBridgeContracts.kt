package com.traverse.adapters.nativebridge

import com.traverse.adapters.observability.createPlatformLock
import com.traverse.adapters.observability.withLock
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.quest.BikeValhallaProfile

object NativeLoaderConfig {
    const val UNIFIED_LIBRARY_NAME: String = "traverse_native_core"
    const val PLATFORM_JNI_LIBRARY_NAME: String = "traverse_platform_jni"
    const val RECORDING_STANDALONE_NAME: String = "traverse_ride_recording_core"
    const val ROUTING_STANDALONE_NAME: String = "traverse_offline_routing_core"
    const val FOG_PREP_STANDALONE_NAME: String = "traverse_fog_prep"

    const val EXPECTED_REC_ABI_VERSION: Int = 1
    const val EXPECTED_ROUTE_ABI_VERSION: Int = 1
    const val EXPECTED_FOG_ABI_VERSION: Int = 1
    const val EXPECTED_H3_PIN_MAJOR: Int = 4
    const val MIN_ROUTER_STACK_BYTES: Long = 16L * 1024L * 1024L

    fun libraryNameFor(unifiedNative: Boolean, standaloneName: String): String =
        if (unifiedNative) UNIFIED_LIBRARY_NAME else standaloneName
}

enum class TvRecStatus(val code: Int) {
    OK(0),
    ERR_INVALID_ARG(1),
    ERR_OUT_OF_MEMORY(2),
    ERR_IO(3),
    ERR_CORRUPT_DATA(4),
    ERR_UNSUPPORTED_VERSION(5);

    companion object {
        fun fromCode(code: Int): TvRecStatus =
            entries.firstOrNull { it.code == code } ?: ERR_INVALID_ARG
    }
}

enum class TvRouteStatus(val code: Int) {
    OK(0),
    ERR_INVALID_ARG(1),
    ERR_OUT_OF_MEMORY(2),
    ERR_IO(3),
    ERR_NO_PATH(4),
    ERR_EPOCH_MISMATCH(5),
    ERR_ENOSPC(6),
    ERR_CORRUPT_ARCHIVE(7),
    ERR_NOT_FOUND(8),
    ERR_INTERNAL(9),
    ERR_NO_SUITABLE_EDGES(171);

    companion object {
        fun fromCode(code: Int): TvRouteStatus =
            entries.firstOrNull { it.code == code } ?: ERR_INTERNAL
    }
}

enum class TvRouteCosting(val code: Int) {
    BICYCLE(0),
    ROAD(1),
    GRAVEL(2),
    MTB(3),
    CITY(4),
    ;

    companion object {
        fun fromCode(code: Int): TvRouteCosting =
            entries.firstOrNull { it.code == code } ?: BICYCLE

        fun fromBikeProfile(profile: BikeValhallaProfile): TvRouteCosting = when (profile) {
            BikeValhallaProfile.CITY -> CITY
            BikeValhallaProfile.LIGHT_GRAVEL -> GRAVEL
            BikeValhallaProfile.ROAD -> ROAD
            BikeValhallaProfile.MTB -> MTB
        }
    }
}

enum class TvRouteRoadPreference(val code: Int) {
    BIKE_PATHS_QUIET(0),
    FAST_ROADS(1),
    MIXED_TRAILS(2),
    ;

    companion object {
        fun fromCode(code: Int): TvRouteRoadPreference =
            entries.firstOrNull { it.code == code } ?: BIKE_PATHS_QUIET
    }
}

enum class TvRouteOptimizationMode(val code: Int) {
    FASTEST(0),
    FLATTEST(1),
    MORE_FOG(2),
    ;

    companion object {
        fun fromCode(code: Int): TvRouteOptimizationMode =
            entries.firstOrNull { it.code == code } ?: FASTEST
    }
}

enum class TvRouteLanguage(val code: Int) {
    RU(0),
    EN(1),
    ;

    companion object {
        fun fromCode(code: Int): TvRouteLanguage =
            entries.firstOrNull { it.code == code } ?: RU

        fun fromLanguageTag(tag: String?): TvRouteLanguage {
            val normalized = tag?.trim()?.lowercase().orEmpty()
            return if (normalized == "en" || normalized.startsWith("en-") || normalized.startsWith("en_")) {
                EN
            } else {
                RU
            }
        }
    }
}

data class NativeRouteOptionsV3(
    val base: NativeRouteOptionsV2 = NativeRouteOptionsV2(),
    val language: TvRouteLanguage = TvRouteLanguage.RU,
)

data class NativeRouteManeuver(
    val typeCode: Int,
    val beginShapeIndex: Int,
    val endShapeIndex: Int,
    val roundaboutExitCount: Int = 0,
    val lengthMeters: Double = 0.0,
    val timeSeconds: Double = 0.0,
    val streetName: String = "",
    val instruction: String = "",
) {
    // INVARIANT: ADR-006 §5.2 — never leak street names or narrative instructions into logs/breadcrumbs.
    override fun toString(): String = "NativeRouteManeuver(<redacted>)"
}

data class NativeRouteOptionsV2(
    val costing: TvRouteCosting = TvRouteCosting.BICYCLE,
    val roadPreference: TvRouteRoadPreference = TvRouteRoadPreference.BIKE_PATHS_QUIET,
    val optimizationMode: TvRouteOptimizationMode = TvRouteOptimizationMode.FASTEST,
    val searchCutoffMeters: Double = DEFAULT_SEARCH_CUTOFF_METERS,
    val stepsFactor: Double = DEFAULT_STEPS_FACTOR,
    val maxAlternates: Int = 0,
) {
    init {
        require(searchCutoffMeters.isFinite() && searchCutoffMeters > 0.0 && searchCutoffMeters <= MAX_SEARCH_CUTOFF_METERS) {
            "searchCutoffMeters must be finite in (0, $MAX_SEARCH_CUTOFF_METERS]"
        }
        require(stepsFactor.isFinite() && stepsFactor > 0.0) {
            "stepsFactor must be finite and positive"
        }
        require(maxAlternates in 0..MAX_ALTERNATES) {
            "maxAlternates must be in 0..$MAX_ALTERNATES"
        }
    }

    companion object {
        const val DEFAULT_SEARCH_CUTOFF_METERS: Double = 500.0
        const val MAX_SEARCH_CUTOFF_METERS: Double = 500.0
        const val DEFAULT_STEPS_FACTOR: Double = 50.0
        const val MAX_ALTERNATES: Int = 2
    }
}

data class NativeRouteCandidatesResponse(
    val status: TvRouteStatus,
    val primary: NativeRouteResponse = NativeRouteResponse(status = status),
    val alternates: List<NativeRouteResponse> = emptyList(),
) {
    override fun toString(): String =
        "NativeRouteCandidatesResponse(status=$status, alternateCount=${alternates.size})"
}

enum class TvFogStatus(val code: Int) {
    OK(0),
    ERR_INVALID_ARG(1),
    ERR_OUT_OF_MEMORY(2),
    ERR_STALE_GENERATION(3),
    ERR_NO_BUFFER_READY(4),
    ERR_BUSY(5);

    companion object {
        fun fromCode(code: Int): TvFogStatus =
            entries.firstOrNull { it.code == code } ?: ERR_INVALID_ARG
    }
}

enum class TvFogLodMode(val code: Int) {
    CLUSTERS(0),
    DETAIL(1);

    companion object {
        fun fromCode(code: Int): TvFogLodMode =
            if (code == DETAIL.code) DETAIL else CLUSTERS
    }
}

enum class TvFogCloudPreset(val code: Int) {
    MACRO_ALABASTER(0),
    MACRO_ALPINE(1),
    MACRO_OBSIDIAN(2),
    MACRO_SUNLIGHT(3),
    MICRO_ALABASTER(4),
    MICRO_ALPINE(5),
    MICRO_OBSIDIAN(6),
    MICRO_SUNLIGHT(7),
    STIPPLE_ALABASTER(8),
    STIPPLE_ALPINE(9),
    STIPPLE_OBSIDIAN(10),
    STIPPLE_SUNLIGHT(11),
    CROWN_ALABASTER(12),
    CROWN_ALPINE(13),
    CROWN_OBSIDIAN(14),
    CROWN_SUNLIGHT(15),
    GROUND_SHADOW_ALABASTER(16),
    GROUND_SHADOW_ALPINE(17),
    GROUND_SHADOW_OBSIDIAN(18),
    GROUND_SHADOW_SUNLIGHT(19),
    ;

    companion object {
        fun fromCode(code: Int): TvFogCloudPreset? =
            entries.firstOrNull { it.code == code }
    }
}

data class NativeCloudTuning(
    val parallaxLayers: Int = 3,
    val clearingThreshold: Float = 0.34f,
    val clearingSoftness: Float = 0.30f,
    val coverageBias: Float = 0.022f,
    val troughAlphaFloor: Float = 0.22f,
    val puffRadiusScale: Float = 1.03f,
    val canopySaturationH: Float = 0.78f,
    val puffContrast: Float = 1.08f,
    val underbellyStrength: Float = 1.12f,
    val lightingGain: Float = 1.12f,
    val shadowOpacityScale: Float = 1.35f,
    val shadowOffsetCells: Float = 3.5f,
    val crownHeightThreshold: Float = 0.74f,
    val deckBaseHeightM: Float = 58.0f,
    val deckThicknessM: Float = 24.0f,
) {
    fun toPackedFloatArray(): FloatArray = floatArrayOf(
        clearingThreshold,
        clearingSoftness,
        coverageBias,
        troughAlphaFloor,
        puffRadiusScale,
        canopySaturationH,
        puffContrast,
        underbellyStrength,
        lightingGain,
        shadowOpacityScale,
        shadowOffsetCells,
        crownHeightThreshold,
        deckBaseHeightM,
        deckThicknessM,
    )

    companion object {
        const val FLOAT_PARAM_COUNT: Int = 14
        val DEFAULT: NativeCloudTuning = NativeCloudTuning()
    }
}

enum class TvFogDemPalette(val code: Int) {
    NEUTRAL(0),
    ALABASTER(1),
    ALPINE(2),
    OBSIDIAN(3),
    SUNLIGHT(4),
    ;

    companion object {
        fun fromCode(code: Int): TvFogDemPalette =
            entries.firstOrNull { it.code == code } ?: NEUTRAL
    }
}

data class NativeDemReliefV2Options(
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
    val maxDimensionPx: Int = 768,
    val minorStepMeters: Int = 10,
    val majorStepMeters: Int = 20,
    val palette: TvFogDemPalette = TvFogDemPalette.ALABASTER,
    val terraceBandCount: Int = 6,
    val terraceMaxDimPx: Int = 512,
    val terraceStepHeightMeters: Float = 1.6f,
    val minElevationStepMeters: Float = 8.0f,
) {
    // INVARIANT: ADR-006 — redact geographic bbox coordinates from logs.
    override fun toString(): String =
        "NativeDemReliefV2Options(palette=$palette, maxDim=$maxDimensionPx, bands=$terraceBandCount)"
}

data class NativeDemReliefV2Result(
    val status: TvFogStatus,
    val width: Int = 0,
    val height: Int = 0,
    val rgbaPixels: ByteArray = ByteArray(0),
    val contoursGeoJson: String = "",
    val terracesGeoJson: String = "",
    val terraceBandCount: Int = 0,
    val minLat: Double = 0.0,
    val maxLat: Double = 0.0,
    val minLon: Double = 0.0,
    val maxLon: Double = 0.0,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is NativeDemReliefV2Result &&
                status == other.status &&
                width == other.width &&
                height == other.height &&
                rgbaPixels.contentEquals(other.rgbaPixels) &&
                contoursGeoJson == other.contoursGeoJson &&
                terracesGeoJson == other.terracesGeoJson &&
                terraceBandCount == other.terraceBandCount &&
                minLat == other.minLat &&
                maxLat == other.maxLat &&
                minLon == other.minLon &&
                maxLon == other.maxLon
        )

    override fun hashCode(): Int {
        var result = status.hashCode()
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + rgbaPixels.contentHashCode()
        result = 31 * result + contoursGeoJson.hashCode()
        result = 31 * result + terracesGeoJson.hashCode()
        result = 31 * result + terraceBandCount
        return result
    }

    // INVARIANT: ADR-006 — redact geographic bounds from logs.
    override fun toString(): String =
        "NativeDemReliefV2Result(status=$status, width=$width, height=$height, bands=$terraceBandCount)"
}

data class NativeBatchFogCellsResolved(
    val status: TvRecStatus,
    val cellIds: LongArray = LongArray(0),
    val res7Parents: LongArray = LongArray(0),
    val res8Parents: LongArray = LongArray(0),
    val latDeg: DoubleArray = DoubleArray(0),
    val lonDeg: DoubleArray = DoubleArray(0),
) {
    val count: Int
        get() = cellIds.size

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is NativeBatchFogCellsResolved &&
                status == other.status &&
                cellIds.contentEquals(other.cellIds) &&
                res7Parents.contentEquals(other.res7Parents) &&
                res8Parents.contentEquals(other.res8Parents) &&
                latDeg.contentEquals(other.latDeg) &&
                lonDeg.contentEquals(other.lonDeg)
            )

    override fun hashCode(): Int {
        var result = status.hashCode()
        result = 31 * result + cellIds.contentHashCode()
        result = 31 * result + res7Parents.contentHashCode()
        result = 31 * result + res8Parents.contentHashCode()
        result = 31 * result + latDeg.contentHashCode()
        result = 31 * result + lonDeg.contentHashCode()
        return result
    }

    // INVARIANT: ADR-006 §5.2 — redact H3 cell IDs and center coordinates in logs.
    override fun toString(): String = "NativeBatchFogCellsResolved(status=$status, count=$count)"
}

enum class TvFogUnionLod(val code: Int) {
    AUTO(0),
    RES7(1),
    RES8(2),
    RES10(3),
    ;

    companion object {
        fun fromCode(code: Int): TvFogUnionLod =
            entries.firstOrNull { it.code == code } ?: AUTO
    }
}

enum class TvFogUnionStyle(val code: Int) {
    CHAIKIN_SMOOTH(0),
    SHARP_HEX(1),
    ;

    companion object {
        fun fromCode(code: Int): TvFogUnionStyle =
            if (code == CHAIKIN_SMOOTH.code) CHAIKIN_SMOOTH else SHARP_HEX
    }
}

enum class TvFogRingKind(val code: Int) {
    REVEALED_HOLE(0),
    ENCLOSED_FOG_ISLAND(1),
    ;

    companion object {
        fun fromCode(code: Int): TvFogRingKind =
            if (code == ENCLOSED_FOG_ISLAND.code) ENCLOSED_FOG_ISLAND else REVEALED_HOLE
    }
}

data class NativeFogPrivacyCircle(
    val effectiveLatDeg: Double,
    val effectiveLonDeg: Double,
    val effectiveRadiusMeters: Double,
) {
    // INVARIANT: ADR-006 §5.2 — never leak privacy zone coordinates in logs.
    override fun toString(): String = "NativeFogPrivacyCircle(<redacted>)"
}

data class NativeFogUnionViewportBBox(
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
) {
    // INVARIANT: ADR-006 §5.2 — never leak viewport bounds in logs.
    override fun toString(): String = "NativeFogUnionViewportBBox(<redacted>)"
}

data class NativeFogUnionQuery(
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
    val zoom: Double,
    val lodOverride: TvFogUnionLod = TvFogUnionLod.AUTO,
    val includeRings: Boolean = false,
) {
    // INVARIANT: ADR-006 §5.2 — never leak camera query bounds in logs.
    override fun toString(): String = "NativeFogUnionQuery(<redacted>)"
}

data class NativeFogUnionResult(
    val status: TvFogStatus,
    val maskGeoJson: String = EMPTY_FEATURE_COLLECTION,
    val frontierGeoJson: String = EMPTY_FEATURE_COLLECTION,
    val facetsGeoJson: String = EMPTY_FEATURE_COLLECTION,
    val ringCount: Int = 0,
    val totalCoordPairs: Int = 0,
    val facetSegmentCount: Int = 0,
    val resolvedLod: TvFogUnionLod = TvFogUnionLod.RES10,
    val buildTimeUs: Long = 0L,
    val coordsLatLon: DoubleArray = DoubleArray(0),
    val ringStartIndices: IntArray = IntArray(0),
    val ringPointCounts: IntArray = IntArray(0),
    val ringKinds: ByteArray = ByteArray(0),
    val facetSegmentsLatLon: DoubleArray = DoubleArray(0),
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is NativeFogUnionResult &&
                status == other.status &&
                maskGeoJson == other.maskGeoJson &&
                frontierGeoJson == other.frontierGeoJson &&
                facetsGeoJson == other.facetsGeoJson &&
                ringCount == other.ringCount &&
                totalCoordPairs == other.totalCoordPairs &&
                facetSegmentCount == other.facetSegmentCount &&
                resolvedLod == other.resolvedLod &&
                buildTimeUs == other.buildTimeUs &&
                coordsLatLon.contentEquals(other.coordsLatLon) &&
                ringStartIndices.contentEquals(other.ringStartIndices) &&
                ringPointCounts.contentEquals(other.ringPointCounts) &&
                ringKinds.contentEquals(other.ringKinds) &&
                facetSegmentsLatLon.contentEquals(other.facetSegmentsLatLon)
            )

    override fun hashCode(): Int {
        var result = status.hashCode()
        result = 31 * result + maskGeoJson.hashCode()
        result = 31 * result + frontierGeoJson.hashCode()
        result = 31 * result + facetsGeoJson.hashCode()
        result = 31 * result + ringCount
        result = 31 * result + totalCoordPairs
        result = 31 * result + facetSegmentCount
        result = 31 * result + resolvedLod.hashCode()
        result = 31 * result + buildTimeUs.hashCode()
        result = 31 * result + coordsLatLon.contentHashCode()
        result = 31 * result + ringStartIndices.contentHashCode()
        result = 31 * result + ringPointCounts.contentHashCode()
        result = 31 * result + ringKinds.contentHashCode()
        result = 31 * result + facetSegmentsLatLon.contentHashCode()
        return result
    }

    // INVARIANT: ADR-006 §5.2 — redact GeoJSON and coordinates from logs.
    override fun toString(): String =
        "NativeFogUnionResult(status=$status, rings=$ringCount, facets=$facetSegmentCount, lod=$resolvedLod)"

    companion object {
        const val EMPTY_FEATURE_COLLECTION: String = """{"type":"FeatureCollection","features":[]}"""
    }
}

data class NativeAmphitheaterGeoJsonPayload(
    val status: TvFogStatus,
    val maskGeoJson: String = NativeFogUnionResult.EMPTY_FEATURE_COLLECTION,
    val frontierGeoJson: String = NativeFogUnionResult.EMPTY_FEATURE_COLLECTION,
    val collarGeoJson: String = NativeFogUnionResult.EMPTY_FEATURE_COLLECTION,
    val macroGeoJson: String = NativeFogUnionResult.EMPTY_FEATURE_COLLECTION,
    val upperGeoJson: String = NativeFogUnionResult.EMPTY_FEATURE_COLLECTION,
    val facetsGeoJson: String = NativeFogUnionResult.EMPTY_FEATURE_COLLECTION,
    val resolvedLod: TvFogUnionLod = TvFogUnionLod.RES10,
    val buildTimeUs: Long = 0L,
) {
    // INVARIANT: ADR-006 §5.2 — redact GeoJSON and coordinates from logs.
    override fun toString(): String =
        "NativeAmphitheaterGeoJsonPayload(status=$status, lod=$resolvedLod, buildTimeUs=$buildTimeUs)"
}

data class NativeGpsFix(
    val timestampMs: Long,
    val latDeg: Double,
    val lonDeg: Double,
    val altitudeM: Float = Float.NaN,
    val horizontalAccuracyM: Float = 0f,
    val speedMps: Float = Float.NaN,
    val segmentIndex: Int = 0,
    val flags: Int = 0,
) {
    override fun toString(): String = "NativeGpsFix(<redacted>)"
}

data class NativeWalRecovery(
    val status: TvRecStatus,
    val fixes: List<NativeGpsFix> = emptyList(),
    val formatVersion: Int = 1,
    val droppedCorruptTail: Boolean = false,
    val segmentCount: Int = 0,
    val gapBreakCount: Int = 0,
    val truncatedTailBytes: Long = 0L,
) {
    override fun toString(): String = "NativeWalRecovery(status=$status, fixCount=${fixes.size}, segmentCount=$segmentCount)"
}

data class NativeClipCircle(
    val centerLatDeg: Double,
    val centerLonDeg: Double,
    val radiusMeters: Double,
) {
    override fun toString(): String = "NativeClipCircle(<redacted>)"
}

data class NativeClipResult(
    val status: TvRecStatus,
    val points: List<NativeGpsFix> = emptyList(),
    val segmentCount: Int = 0,
    val appliedTrimMeters: Double = 0.0,
) {
    override fun toString(): String = "NativeClipResult(status=$status, segmentCount=$segmentCount)"
}

data class NativeRouteResponse(
    val status: TvRouteStatus,
    val distanceMeters: Double = 0.0,
    val durationSeconds: Double = 0.0,
    val maxSnapDistanceMeters: Double = 0.0,
    val tilesTraversed: Int = 0,
    val polyline6: String = "",
    val maneuvers: List<NativeRouteManeuver> = emptyList(),
) {
    override fun toString(): String = "NativeRouteResponse(status=$status, tilesTraversed=$tilesTraversed)"
}

data class NativeFogCellInput(
    val cellId: Long,
    val parentBucketId: Long,
    val centerLat: Double,
    val centerLon: Double,
    val radiusMeters: Float,
) {
    override fun toString(): String = "NativeFogCellInput(<redacted>)"
}

data class NativeFogCorridorPoint(
    val lat: Double,
    val lon: Double,
    val radiusMeters: Float,
    val segmentBreak: Boolean = false,
) {
    override fun toString(): String = "NativeFogCorridorPoint(<redacted>)"
}

data class NativeFogViewport(
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
    val zoom: Double,
    val pitchDeg: Float,
    val padRatio: Float,
    val generationId: Long,
) {
    override fun toString(): String = "NativeFogViewport(<redacted>)"
}

data class NativeFogGeometry(
    val status: TvFogStatus,
    val generationId: Long = 0L,
    val anchorMercatorX: Double = 0.0,
    val anchorMercatorY: Double = 0.0,
    val zoom: Double = 0.0,
    val cellVerticesXyr: FloatArray = FloatArray(0),
    val capsuleVertices: FloatArray = FloatArray(0),
    val culledCellCount: Int = 0,
    val culledCapsuleCount: Int = 0,
    val lodMode: TvFogLodMode = TvFogLodMode.CLUSTERS,
    val dirty: Boolean = false,
    val slotIndex: Int = -1,
    val staleDiscardedCount: Int = 0,
    val dataVersion: Long = 0L,
    val prepTimeUs: Long = 0L,
)

enum class NativeImportFormat(val code: Int) { FIT(1), GPX(2), TCX(3) }

enum class NativeSegmentClass(val code: Int) {
    CLEAN(0),
    SUSPECTED_MOTORIZED(1),
    INTERPOLATED_GAP(2),
    BREAK_TELEPORT(3),
    DRIFT_FILTERED(4),
    UNVERIFIED_NO_TIMESTAMP(5);

    companion object {
        fun fromCode(code: Int): NativeSegmentClass =
            entries.firstOrNull { it.code == code } ?: CLEAN
    }
}

data class NativeClassifiedSegment(
    val startIndex: Int,
    val endIndex: Int,
    val classification: NativeSegmentClass,
    val avgSpeedMps: Double,
    val demGrade: Double,
    val distanceMeters: Double,
)

data class NativeAntiCheatResult(
    val status: TvRecStatus,
    val pointDiscarded: BooleanArray = BooleanArray(0),
    val segments: List<NativeClassifiedSegment> = emptyList(),
    val cleanSegmentCount: Int = 0,
    val motorizedSegmentCount: Int = 0,
    val interpolatedGapCount: Int = 0,
    val teleportBreakCount: Int = 0,
    val unverifiedNoTimestampCount: Int = 0,
    val driftDiscardedCount: Int = 0,
) {
    override fun toString(): String =
        "NativeAntiCheatResult(status=$status, segments=${segments.size}, motorized=$motorizedSegmentCount, unverifiedNoTs=$unverifiedNoTimestampCount)"
}

fun interface DemElevationProvider {
    fun elevationMeters(latDeg: Double, lonDeg: Double): Double?
}

data class NativeParsedTrack(val format: NativeImportFormat, val points: List<NativeGpsFix>) {
    override fun toString(): String = "NativeParsedTrack(format=$format, count=${points.size})"
}

data class NativeZipImportResult(val tracks: List<NativeParsedTrack>)

interface NativeRecordingBridge {
    fun latLngToCell(lat: Double, lon: Double, resolution: Int): Long = error("H3 unavailable")
    fun cellToLatLng(cell: Long): GeoCoordinate = error("H3 unavailable")
    fun cellToParent(cell: Long, resolution: Int): Long = error("H3 unavailable")
    fun gridDiskK1(cell: Long): LongArray = longArrayOf(cell)
    fun cellsToFogInputsBatch(cellIds: LongArray): NativeBatchFogCellsResolved {
        if (cellIds.isEmpty()) return NativeBatchFogCellsResolved(status = TvRecStatus.OK)
        val n = cellIds.size
        val res7 = LongArray(n)
        val res8 = LongArray(n)
        val lats = DoubleArray(n)
        val lons = DoubleArray(n)
        return try {
            for (i in 0 until n) {
                val id = cellIds[i]
                val center = cellToLatLng(id)
                lats[i] = center.latDeg
                lons[i] = center.lonDeg
                res7[i] = runCatching { cellToParent(id, 7) }.getOrDefault(id)
                res8[i] = runCatching { cellToParent(id, 8) }.getOrDefault(id)
            }
            NativeBatchFogCellsResolved(
                status = TvRecStatus.OK,
                cellIds = cellIds.copyOf(),
                res7Parents = res7,
                res8Parents = res8,
                latDeg = lats,
                lonDeg = lons,
            )
        } catch (_: Throwable) {
            NativeBatchFogCellsResolved(status = TvRecStatus.ERR_INVALID_ARG)
        }
    }
    fun decompressZstd(src: ByteArray, maxOutputBytes: Int = 64 * 1024 * 1024): ByteArray = error("Zstd unavailable")
    fun trackToCells(points: List<NativeGpsFix>, resolution: Int): LongArray = error("H3 unavailable")
    fun trackToCells(
        points: List<NativeGpsFix>,
        resolution: Int,
        elevationProvider: DemElevationProvider?,
    ): LongArray = trackToCells(points, resolution)
    fun confirmedDescentToCells(points: List<NativeGpsFix>, resolution: Int): LongArray = error("H3 unavailable")
    fun classifySegments(
        points: List<NativeGpsFix>,
        elevationProvider: DemElevationProvider? = null,
    ): NativeAntiCheatResult? = null
    fun parseImportTrackFd(fd: Int, format: NativeImportFormat): NativeParsedTrack = error("Import unavailable")
    fun streamImportZipFd(fd: Int): NativeZipImportResult = error("Import unavailable")

    fun abiVersion(): Int

    fun h3PinMajor(): Int

    fun openWal(path: String): Long

    fun appendFix(walHandle: Long, fix: NativeGpsFix): TvRecStatus

    fun recoverWal(path: String, gapBreakMs: Long): NativeWalRecovery

    fun closeWal(walHandle: Long): TvRecStatus

    fun clipCircles(
        points: List<NativeGpsFix>,
        circles: List<NativeClipCircle>,
        minTrimMeters: Double,
        maxTrimMeters: Double,
        seed: Long,
    ): NativeClipResult
}

class CheckedRouteResponse(
    val response: NativeRouteResponse,
    val evidence: com.traverse.domain.quest.BicycleEvidence,
)

class BicycleArchive(val path: String, val epoch: String) {
    override fun toString() = "BicycleArchive(<redacted>)"
}

interface NativeRoutingBridge {
    fun validateIndexed(actorHandle: Long, archive: BicycleArchive, verifyContents: Boolean): Boolean = false

    fun routeIndexed(
        actorHandle: Long,
        waypoints: List<GeoCoordinate>,
        options: NativeRouteOptionsV3,
        archive: BicycleArchive,
    ): CheckedRouteResponse? = routeChecked(actorHandle, waypoints, options)?.let {
        CheckedRouteResponse(it.response, com.traverse.domain.quest.BicycleEvidence.UNKNOWN)
    }

    fun routeChecked(
        actorHandle: Long,
        waypoints: List<GeoCoordinate>,
        options: NativeRouteOptionsV3,
    ): CheckedRouteResponse? = routeV3(actorHandle, waypoints, options)?.let {
        CheckedRouteResponse(it, com.traverse.domain.quest.BicycleEvidence.UNKNOWN)
    }

    fun abiVersion(): Int

    fun openActor(tilesTarPath: String): Long

    fun closeActor(actorHandle: Long)

    fun workerStackSize(actorHandle: Long): Long

    fun route(
        actorHandle: Long,
        waypoints: List<GeoCoordinate>,
        searchCutoffMeters: Double,
        stepsFactor: Double,
    ): NativeRouteResponse

    fun route(
        actorHandle: Long,
        waypoints: List<GeoCoordinate>,
        searchCutoffMeters: Double,
        stepsFactor: Double,
        costing: TvRouteCosting,
    ): NativeRouteResponse = route(
        actorHandle = actorHandle,
        waypoints = waypoints,
        searchCutoffMeters = searchCutoffMeters,
        stepsFactor = stepsFactor,
    )

    fun routeV2(
        actorHandle: Long,
        waypoints: List<GeoCoordinate>,
        options: NativeRouteOptionsV2,
    ): NativeRouteCandidatesResponse {
        val primary = route(
            actorHandle = actorHandle,
            waypoints = waypoints,
            searchCutoffMeters = options.searchCutoffMeters,
            stepsFactor = options.stepsFactor,
            costing = options.costing,
        )
        return NativeRouteCandidatesResponse(
            status = primary.status,
            primary = primary,
            alternates = emptyList(),
        )
    }

    /**
     * C11 ABI v3 routing with localized Valhalla Odin maneuvers.
     * Default returns `null` so legacy/mock bridges fall back cleanly to [routeV2].
     */
    fun routeV3(
        actorHandle: Long,
        waypoints: List<GeoCoordinate>,
        options: NativeRouteOptionsV3,
    ): NativeRouteResponse? = null
}

interface NativeFogPrepBridge {
    fun abiVersion(): Int

    fun h3PinMajor(): Int

    fun create(): Long

    fun destroy(handle: Long)

    fun setExploredCells(handle: Long, cells: List<NativeFogCellInput>): TvFogStatus

    fun setCorridors(handle: Long, points: List<NativeFogCorridorPoint>): TvFogStatus

    fun submitViewport(handle: Long, viewport: NativeFogViewport): TvFogStatus

    fun acquireLatest(handle: Long): NativeFogGeometry

    fun waitLatest(handle: Long, minGenerationId: Long, timeoutMs: Int): NativeFogGeometry

    fun prepareSync(handle: Long, viewport: NativeFogViewport): NativeFogGeometry

    fun releaseBuffer(handle: Long, slotIndex: Int)

    fun buildCloudTileRgba(sizePot: Int, seed: Int, presetOrdinal: Int): ByteArray? = null

    fun buildCloudTileRgbaV2(
        sizePx: Int,
        seed: Int,
        presetOrdinal: Int,
        tuning: NativeCloudTuning = NativeCloudTuning.DEFAULT,
    ): ByteArray? = if (presetOrdinal in 0..TvFogCloudPreset.STIPPLE_SUNLIGHT.code) {
        buildCloudTileRgba(sizePx, seed, presetOrdinal)
    } else {
        null
    }

    fun buildStippleTileRgba(sizePot: Int, seed: Int, presetOrdinal: Int): ByteArray? = null

    fun buildDemReliefV2(
        sampleLatLons: DoubleArray,
        sampleElevationsMeters: ShortArray,
        options: NativeDemReliefV2Options,
    ): NativeDemReliefV2Result? = null
}

interface NativeFogUnionBridge {
    fun setExactH3Cells(handle: Long, cellIds: LongArray): TvFogStatus = TvFogStatus.ERR_INVALID_ARG

    // INVARIANT: Explored H3 hexagons default strictly to sharp 6-sided 120-deg polygons (CHAIKIN = 0).
    fun create(defaultStyle: TvFogUnionStyle = TvFogUnionStyle.SHARP_HEX): Long

    fun destroy(handle: Long)

    fun setStyle(handle: Long, style: TvFogUnionStyle): TvFogStatus

    fun setMaxFacets(handle: Long, maxFacets: Int): TvFogStatus

    fun setCells(
        handle: Long,
        cellIds: LongArray,
        res7Parents: LongArray,
        res8Parents: LongArray,
        latDeg: DoubleArray,
        lonDeg: DoubleArray,
    ): TvFogStatus

    fun setPrivacyCircles(
        handle: Long,
        effectiveLatDeg: DoubleArray,
        effectiveLonDeg: DoubleArray,
        effectiveRadiusMeters: DoubleArray,
    ): TvFogStatus

    fun build(
        handle: Long,
        query: NativeFogUnionQuery,
    ): NativeFogUnionResult

    fun buildExactPolygons(
        handle: Long,
        vertexLatsDeg: DoubleArray,
        vertexLonsDeg: DoubleArray,
        cellVertexOffsets: IntArray,
        cellCount: Int,
        viewport: NativeFogUnionViewportBBox? = null,
        includeRings: Boolean = false,
    ): NativeFogUnionResult

    fun fogUnionBuildAmphitheater(
        handle: Long,
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        zoom: Double,
        lodOverride: TvFogUnionLod = TvFogUnionLod.AUTO,
        insetMacroM: Double = 68.0,
        insetUpperM: Double = 96.0,
    ): NativeAmphitheaterGeoJsonPayload =
        NativeAmphitheaterGeoJsonPayload(status = TvFogStatus.ERR_INVALID_ARG)
}

enum class TvWorldTileStatus(val code: Int) {
    OK(0),
    NOT_FOUND(1),
    ERR_INVALID_ARG(2),
    ERR_IO(3),
    ERR_CORRUPT(4),
    ERR_OOM(5),
    ;

    companion object {
        fun fromCode(code: Int): TvWorldTileStatus =
            entries.firstOrNull { it.code == code } ?: ERR_INVALID_ARG
    }
}

data class NativeWorldPackEntry(
    val packId: String,
    val basemapPmtilesPath: String,
    val minLon: Double,
    val minLat: Double,
    val maxLon: Double,
    val maxLat: Double,
    val priorityRank: Int = 0,
    val isClippedPoly: Boolean = false,
    val isWorldBase: Boolean = false,
) {
    // INVARIANT: ADR-006 §5.2 — redact file paths and geographic bboxes from logs.
    override fun toString(): String =
        "NativeWorldPackEntry(packId=$packId, priority=$priorityRank, clipped=$isClippedPoly, worldBase=$isWorldBase)"
}

data class NativeWorldSetPacksResult(
    val status: TvWorldTileStatus,
    val generation: Long = 0L,
)

data class NativeWorldTileResult(
    val status: TvWorldTileStatus,
    val bytes: ByteArray? = null,
    val generation: Long = 0L,
    val isGzipped: Boolean = false,
    val wasMerged: Boolean = false,
    val sourcePackCount: Int = 0,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is NativeWorldTileResult &&
                status == other.status &&
                ((bytes == null && other.bytes == null) || (bytes != null && other.bytes != null && bytes.contentEquals(other.bytes))) &&
                generation == other.generation &&
                isGzipped == other.isGzipped &&
                wasMerged == other.wasMerged &&
                sourcePackCount == other.sourcePackCount
            )

    override fun hashCode(): Int {
        var result = status.hashCode()
        result = 31 * result + (bytes?.contentHashCode() ?: 0)
        result = 31 * result + generation.hashCode()
        result = 31 * result + isGzipped.hashCode()
        result = 31 * result + wasMerged.hashCode()
        result = 31 * result + sourcePackCount
        return result
    }

    // INVARIANT: ADR-006 §5.2 — never dump raw tile payloads into logs.
    override fun toString(): String =
        "NativeWorldTileResult(status=$status, len=${bytes?.size ?: 0}, gen=$generation, gzip=$isGzipped, merged=$wasMerged, packs=$sourcePackCount)"
}

interface NativeWorldTileRouterBridge {
    fun create(maxOpenFiles: Int = DEFAULT_MAX_OPEN_FILES): Long

    fun destroy(handle: Long)

    fun setPacks(handle: Long, packs: List<NativeWorldPackEntry>): NativeWorldSetPacksResult

    fun getTile(handle: Long, z: Int, x: Int, y: Int): NativeWorldTileResult

    fun generation(handle: Long): Long

    fun openFdCount(handle: Long): Int

    companion object {
        const val DEFAULT_MAX_OPEN_FILES: Int = 16
        const val MIN_OPEN_FILES: Int = 4
        const val MAX_OPEN_FILES: Int = 32
        const val MAX_PACK_COUNT: Int = 256
        const val MAX_ZOOM: Int = 22
    }
}

class NativeWorldTileRouter(
    private val bridge: NativeWorldTileRouterBridge,
    maxOpenFiles: Int = NativeWorldTileRouterBridge.DEFAULT_MAX_OPEN_FILES,
) : AutoCloseable {
    private val lock = createPlatformLock()
    private var handle: Long

    init {
        require(maxOpenFiles >= 0) { "maxOpenFiles must be non-negative" }
        val clamped = if (maxOpenFiles == 0) {
            NativeWorldTileRouterBridge.DEFAULT_MAX_OPEN_FILES
        } else {
            maxOpenFiles.coerceIn(
                NativeWorldTileRouterBridge.MIN_OPEN_FILES,
                NativeWorldTileRouterBridge.MAX_OPEN_FILES,
            )
        }
        val created = bridge.create(clamped)
        check(created > 0L) { "Failed to create native world tile router handle" }
        handle = created
    }

    val isClosed: Boolean
        get() = lock.withLock { handle <= 0L }

    fun generation(): Long {
        val h = lock.withLock { handle }
        return if (h > 0L) bridge.generation(h) else 0L
    }

    fun openFdCount(): Int {
        val h = lock.withLock { handle }
        return if (h > 0L) bridge.openFdCount(h) else 0
    }

    fun setPacks(packs: List<NativeWorldPackEntry>): NativeWorldSetPacksResult {
        val h = lock.withLock { handle }
        if (h <= 0L) return NativeWorldSetPacksResult(status = TvWorldTileStatus.ERR_INVALID_ARG)
        if (packs.size > NativeWorldTileRouterBridge.MAX_PACK_COUNT) {
            return NativeWorldSetPacksResult(status = TvWorldTileStatus.ERR_INVALID_ARG)
        }
        val seenIds = HashSet<String>(packs.size)
        for (p in packs) {
            if (p.packId.isBlank() || p.packId.length > 128 || !seenIds.add(p.packId)) {
                return NativeWorldSetPacksResult(status = TvWorldTileStatus.ERR_INVALID_ARG)
            }
            if (!isSafePath(p.basemapPmtilesPath) || !isValidBBox(p)) {
                return NativeWorldSetPacksResult(status = TvWorldTileStatus.ERR_INVALID_ARG)
            }
            if (p.priorityRank < 0) {
                return NativeWorldSetPacksResult(status = TvWorldTileStatus.ERR_INVALID_ARG)
            }
        }
        return bridge.setPacks(h, packs)
    }

    fun getTile(z: Int, x: Int, y: Int): NativeWorldTileResult {
        val h = lock.withLock { handle }
        if (h <= 0L) return NativeWorldTileResult(status = TvWorldTileStatus.ERR_INVALID_ARG)
        if (z !in 0..NativeWorldTileRouterBridge.MAX_ZOOM || x < 0 || y < 0) {
            return NativeWorldTileResult(status = TvWorldTileStatus.ERR_INVALID_ARG)
        }
        val limit = 1L shl z
        if (x.toLong() >= limit || y.toLong() >= limit) {
            return NativeWorldTileResult(status = TvWorldTileStatus.ERR_INVALID_ARG)
        }
        return bridge.getTile(h, z, x, y)
    }

    override fun close() {
        val toDestroy = lock.withLock {
            val h = handle
            handle = 0L
            h
        }
        if (toDestroy > 0L) {
            bridge.destroy(toDestroy)
        }
    }

    private fun isValidBBox(p: NativeWorldPackEntry): Boolean =
        p.minLon.isFinite() && p.minLat.isFinite() &&
            p.maxLon.isFinite() && p.maxLat.isFinite() &&
            p.minLon >= -180.0 && p.maxLon <= 180.0 &&
            p.minLat >= -90.0 && p.maxLat <= 90.0 &&
            p.minLon < p.maxLon && p.minLat < p.maxLat

    private fun isSafePath(path: String): Boolean {
        if (path.isBlank() || path.length > 4096) return false
        var segStart = 0
        for (i in 0..path.length) {
            val ch = if (i < path.length) path[i] else '\u0000'
            if (ch == '/' || ch == '\\' || ch == '\u0000') {
                if (i - segStart == 2 && path[segStart] == '.' && path[segStart + 1] == '.') {
                    return false
                }
                segStart = i + 1
            } else if (ch.code < 0x20) {
                return false
            }
        }
        return true
    }
}

enum class TvFogSdfStatus(val code: Int) {
    OK(0),
    NO_OP(1),
    NEEDS_FULL_REBUILD(2),
    ERR_INVALID_ARG(3),
    ERR_OUT_OF_MEMORY(4),
    NEEDS_EXACT_M0(5),
    ;

    companion object {
        fun fromCode(code: Int): TvFogSdfStatus =
            entries.firstOrNull { it.code == code } ?: ERR_INVALID_ARG
    }
}

enum class TvFogThemePalette(val code: Int) {
    ALABASTER(0),
    ALPINE(1),
    OBSIDIAN(2),
    SUNLIGHT(3),
    ;

    companion object {
        fun fromCode(code: Int): TvFogThemePalette =
            entries.firstOrNull { it.code == code } ?: ALABASTER
    }
}

data class NativeFogSdfViewportParams(
    val centerLatDeg: Double,
    val centerLonDeg: Double,
    val zoom: Double,
    val pitchRad: Double,
    val bearingRad: Double = 0.0,
    val fovRad: Double = DEFAULT_MAPLIBRE_FOV_RAD,
    val viewportWidthPt: Double,
    val viewportHeightPt: Double,
    val overscanFactor: Double = 1.6,
    val nearClippedProjColMajor: DoubleArray? = null,
    val gridSizePx: Int = 0,
    val lodOverride: TvFogUnionLod = TvFogUnionLod.AUTO,
    val explicitFrustumBBox: NativeFogUnionViewportBBox? = null,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is NativeFogSdfViewportParams &&
                centerLatDeg == other.centerLatDeg &&
                centerLonDeg == other.centerLonDeg &&
                zoom == other.zoom &&
                pitchRad == other.pitchRad &&
                bearingRad == other.bearingRad &&
                fovRad == other.fovRad &&
                viewportWidthPt == other.viewportWidthPt &&
                viewportHeightPt == other.viewportHeightPt &&
                overscanFactor == other.overscanFactor &&
                ((nearClippedProjColMajor == null && other.nearClippedProjColMajor == null) ||
                    (nearClippedProjColMajor != null && other.nearClippedProjColMajor != null &&
                        nearClippedProjColMajor.contentEquals(other.nearClippedProjColMajor))) &&
                gridSizePx == other.gridSizePx &&
                lodOverride == other.lodOverride &&
                explicitFrustumBBox == other.explicitFrustumBBox
            )

    override fun hashCode(): Int {
        var result = centerLatDeg.hashCode()
        result = 31 * result + centerLonDeg.hashCode()
        result = 31 * result + zoom.hashCode()
        result = 31 * result + pitchRad.hashCode()
        result = 31 * result + bearingRad.hashCode()
        result = 31 * result + fovRad.hashCode()
        result = 31 * result + viewportWidthPt.hashCode()
        result = 31 * result + viewportHeightPt.hashCode()
        result = 31 * result + overscanFactor.hashCode()
        result = 31 * result + (nearClippedProjColMajor?.contentHashCode() ?: 0)
        result = 31 * result + gridSizePx
        result = 31 * result + lodOverride.hashCode()
        result = 31 * result + (explicitFrustumBBox?.hashCode() ?: 0)
        return result
    }

    // INVARIANT: ADR-006 §5.2 — redact camera coordinates and frustum bounds from logs.
    override fun toString(): String =
        "NativeFogSdfViewportParams(grid=$gridSizePx, lod=$lodOverride, overscan=$overscanFactor)"

    companion object {
        const val DEFAULT_MAPLIBRE_FOV_RAD: Double = 0.6435011087932844
    }
}

data class NativeFogSdfGridMeta(
    val anchorLatDeg: Double,
    val anchorLonDeg: Double,
    val widthMeters: Double,
    val heightMeters: Double,
    val metersPerTexel: Double,
    val dissolveWidthMeters: Double,
    val subtexelGuardMeters: Double,
    val minLatDeg: Double,
    val maxLatDeg: Double,
    val minLonDeg: Double,
    val maxLonDeg: Double,
    val widthPx: Int,
    val heightPx: Int,
    val resolvedLod: TvFogUnionLod,
    val sourceRingCount: Int,
    val generationId: Long,
    val buildTimeUs: Long,
) {
    // INVARIANT: ADR-006 §5.2 — redact anchor and viewport coordinates from logs.
    override fun toString(): String =
        "NativeFogSdfGridMeta(size=${widthPx}x$heightPx, lod=$resolvedLod, rings=$sourceRingCount, gen=$generationId, us=$buildTimeUs)"
}

data class NativeFogSdfBuildResult(
    val status: TvFogSdfStatus,
    val r16fTexels: ShortArray = ShortArray(0),
    val meta: NativeFogSdfGridMeta? = null,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is NativeFogSdfBuildResult &&
                status == other.status &&
                r16fTexels.contentEquals(other.r16fTexels) &&
                meta == other.meta
            )

    override fun hashCode(): Int {
        var result = status.hashCode()
        result = 31 * result + r16fTexels.contentHashCode()
        result = 31 * result + (meta?.hashCode() ?: 0)
        return result
    }

    override fun toString(): String =
        "NativeFogSdfBuildResult(status=$status, texels=${r16fTexels.size}, meta=$meta)"
}

data class NativeFogSdfDirtyRect(
    val x0: Int = 0,
    val y0: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val patchTimeUs: Long = 0L,
)

data class NativeFogSdfPatchResult(
    val status: TvFogSdfStatus,
    val dirtyRect: NativeFogSdfDirtyRect = NativeFogSdfDirtyRect(),
    val dirtySubRectTexels: ShortArray = ShortArray(0),
    val meta: NativeFogSdfGridMeta? = null,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is NativeFogSdfPatchResult &&
                status == other.status &&
                dirtyRect == other.dirtyRect &&
                dirtySubRectTexels.contentEquals(other.dirtySubRectTexels) &&
                meta == other.meta
            )

    override fun hashCode(): Int {
        var result = status.hashCode()
        result = 31 * result + dirtyRect.hashCode()
        result = 31 * result + dirtySubRectTexels.contentHashCode()
        result = 31 * result + (meta?.hashCode() ?: 0)
        return result
    }

    override fun toString(): String =
        "NativeFogSdfPatchResult(status=$status, dirty=${dirtyRect.width}x${dirtyRect.height}, us=${dirtyRect.patchTimeUs})"
}

data class NativeFogUnlockAnimInput(
    val latDeg: Double,
    val lonDeg: Double,
    val radiusMeters: Float = 140.0f,
    val elapsedMs: Float,
) {
    // INVARIANT: ADR-006 §5.2 — redact unlocked cell coordinates from logs.
    override fun toString(): String = "NativeFogUnlockAnimInput(<redacted>)"
}

data class NativeFogVolumetricTheme(
    val sunlitCrestRgb: FloatArray,
    val midtoneBodyRgb: FloatArray,
    val shadedUnderbellyRgb: FloatArray,
    val groundVeilRgba: FloatArray,
    val clearingThreshold: Float = 0.34f,
    val clearingSoftness: Float = 0.30f,
    val troughAlphaFloor: Float = 0.22f,
    val deckBaseHeightM: Float = 58.0f,
    val deckTopHeightM: Float = 90.0f,
    val sigmaExtinction: Float = 0.048f,
    val lightEnergyFloor: Float = 0.38f,
    val maxCloudAlpha: Float = 0.94f,
    val reliefPeekThrough: Float = 0.0f,
    val palette: TvFogThemePalette = TvFogThemePalette.ALABASTER,
    val isSunlightHud: Boolean = false,
    val raymarchSteps: Int = 4,
    val reduceMotion: Boolean = false,
    val freezeWind: Boolean = false,
) {
    init {
        require(sunlitCrestRgb.size == 3 && midtoneBodyRgb.size == 3 && shadedUnderbellyRgb.size == 3) {
            "Cloud lighting RGB arrays must have length 3"
        }
        require(groundVeilRgba.size == 4) {
            "groundVeilRgba must have length 4"
        }
    }

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is NativeFogVolumetricTheme &&
                sunlitCrestRgb.contentEquals(other.sunlitCrestRgb) &&
                midtoneBodyRgb.contentEquals(other.midtoneBodyRgb) &&
                shadedUnderbellyRgb.contentEquals(other.shadedUnderbellyRgb) &&
                groundVeilRgba.contentEquals(other.groundVeilRgba) &&
                clearingThreshold == other.clearingThreshold &&
                clearingSoftness == other.clearingSoftness &&
                troughAlphaFloor == other.troughAlphaFloor &&
                deckBaseHeightM == other.deckBaseHeightM &&
                deckTopHeightM == other.deckTopHeightM &&
                sigmaExtinction == other.sigmaExtinction &&
                lightEnergyFloor == other.lightEnergyFloor &&
                maxCloudAlpha == other.maxCloudAlpha &&
                reliefPeekThrough == other.reliefPeekThrough &&
                palette == other.palette &&
                isSunlightHud == other.isSunlightHud &&
                raymarchSteps == other.raymarchSteps &&
                reduceMotion == other.reduceMotion &&
                freezeWind == other.freezeWind
            )

    override fun hashCode(): Int {
        var result = sunlitCrestRgb.contentHashCode()
        result = 31 * result + midtoneBodyRgb.contentHashCode()
        result = 31 * result + shadedUnderbellyRgb.contentHashCode()
        result = 31 * result + groundVeilRgba.contentHashCode()
        result = 31 * result + clearingThreshold.hashCode()
        result = 31 * result + clearingSoftness.hashCode()
        result = 31 * result + troughAlphaFloor.hashCode()
        result = 31 * result + deckBaseHeightM.hashCode()
        result = 31 * result + deckTopHeightM.hashCode()
        result = 31 * result + sigmaExtinction.hashCode()
        result = 31 * result + lightEnergyFloor.hashCode()
        result = 31 * result + maxCloudAlpha.hashCode()
        result = 31 * result + reliefPeekThrough.hashCode()
        result = 31 * result + palette.hashCode()
        result = 31 * result + isSunlightHud.hashCode()
        result = 31 * result + raymarchSteps
        result = 31 * result + reduceMotion.hashCode()
        result = 31 * result + freezeWind.hashCode()
        return result
    }
}

data class NativeFogCameraFrame(
    val centerLatDeg: Double,
    val centerLonDeg: Double,
    val zoom: Double,
    val pitchRad: Double,
    val bearingRad: Double = 0.0,
    val fovRad: Double = NativeFogSdfViewportParams.DEFAULT_MAPLIBRE_FOV_RAD,
    val viewportWidthPt: Double,
    val viewportHeightPt: Double,
    val windTimeSeconds: Double = 0.0,
    val nearClippedProjColMajor: DoubleArray? = null,
    val unlockAnims: List<NativeFogUnlockAnimInput> = emptyList(),
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is NativeFogCameraFrame &&
                centerLatDeg == other.centerLatDeg &&
                centerLonDeg == other.centerLonDeg &&
                zoom == other.zoom &&
                pitchRad == other.pitchRad &&
                bearingRad == other.bearingRad &&
                fovRad == other.fovRad &&
                viewportWidthPt == other.viewportWidthPt &&
                viewportHeightPt == other.viewportHeightPt &&
                windTimeSeconds == other.windTimeSeconds &&
                ((nearClippedProjColMajor == null && other.nearClippedProjColMajor == null) ||
                    (nearClippedProjColMajor != null && other.nearClippedProjColMajor != null &&
                        nearClippedProjColMajor.contentEquals(other.nearClippedProjColMajor))) &&
                unlockAnims == other.unlockAnims
            )

    override fun hashCode(): Int {
        var result = centerLatDeg.hashCode()
        result = 31 * result + centerLonDeg.hashCode()
        result = 31 * result + zoom.hashCode()
        result = 31 * result + pitchRad.hashCode()
        result = 31 * result + bearingRad.hashCode()
        result = 31 * result + fovRad.hashCode()
        result = 31 * result + viewportWidthPt.hashCode()
        result = 31 * result + viewportHeightPt.hashCode()
        result = 31 * result + windTimeSeconds.hashCode()
        result = 31 * result + (nearClippedProjColMajor?.contentHashCode() ?: 0)
        result = 31 * result + unlockAnims.hashCode()
        return result
    }

    // INVARIANT: ADR-006 §5.2 — redact live camera coordinates from logs.
    override fun toString(): String =
        "NativeFogCameraFrame(unlocks=${unlockAnims.size})"
}

data class NativeFogVolumetricUniforms(
    val status: TvFogSdfStatus,
    val floats: FloatArray = FloatArray(NativeVolumetricFogSdfBridge.UNIFORM_FLOAT_COUNT),
) {
    val cameraAltitudeMeters: Float get() = if (floats.size > 2) floats[2] else 0f
    val scaledBaseHeightMeters: Float get() = if (floats.size > 3) floats[3] else 0f
    val scaledTopHeightMeters: Float get() = if (floats.size > 7) floats[7] else 0f
    val dissolveWidthMeters: Float get() = if (floats.size > 11) floats[11] else 0f
    val subtexelGuardMeters: Float get() = if (floats.size > 15) floats[15] else 0f
    val lightEnergyFloor: Float get() = if (floats.size > 52) floats[52] else 0f
    val maxCloudAlpha: Float get() = if (floats.size > 53) floats[53] else 0f
    val activeUnlockSlotCount: Int get() = if (floats.size > 54) floats[54].toInt() else 0
    val isEnabled: Boolean get() = if (floats.size > 55) floats[55] > 0.5f else false

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is NativeFogVolumetricUniforms &&
                status == other.status &&
                floats.contentEquals(other.floats)
            )

    override fun hashCode(): Int = 31 * status.hashCode() + floats.contentHashCode()

    override fun toString(): String =
        "NativeFogVolumetricUniforms(status=$status, floats=${floats.size}, enabled=$isEnabled, unlocks=$activeUnlockSlotCount)"
}

class NativeFogSdfPairedResult(
    val status: TvFogSdfStatus,
    val exactM0: NativeFogUnionResult? = null,
    val meta: NativeFogSdfGridMeta? = null,
    val r16fTexels: ShortArray = ShortArray(0),
    val dirtyRect: NativeFogSdfDirtyRect = NativeFogSdfDirtyRect(),
    val geometryRevision: Long = 0,
    val maskRevision: Long = 0,
) {
    val generationId: Long get() = meta?.generationId ?: 0L

    override fun toString(): String = "NativeFogSdfPairedResult(status=$status, gen=$generationId)"
}

interface NativeVolumetricFogSdfBridge {
    fun buildPairedViewportR16f(sdfHandle: Long, unionHandle: Long, viewport: NativeFogSdfViewportParams): NativeFogSdfPairedResult =
        NativeFogSdfPairedResult(TvFogSdfStatus.ERR_INVALID_ARG)

    fun currentPairedView(sdfHandle: Long, unionHandle: Long): NativeFogSdfPairedResult =
        NativeFogSdfPairedResult(TvFogSdfStatus.ERR_INVALID_ARG)

    fun patchPairedHexR16f(sdfHandle: Long, unionHandle: Long, cellId: Long): NativeFogSdfPairedResult =
        NativeFogSdfPairedResult(TvFogSdfStatus.ERR_INVALID_ARG)

    fun abiVersion(): Int

    fun dissolveWidthMeters(zoom: Double): Double

    fun defaultTheme(palette: TvFogThemePalette): NativeFogVolumetricTheme

    fun buildNoise3dRgba8(
        sizePx: Int = DEFAULT_NOISE_3D_SIZE_PX,
        seed: Int = DEFAULT_NOISE_3D_SEED,
    ): ByteArray?

    fun createSession(): Long

    fun destroySession(sdfHandle: Long)

    fun buildViewportR16f(
        sdfHandle: Long,
        unionHandle: Long,
        viewport: NativeFogSdfViewportParams,
    ): NativeFogSdfBuildResult

    fun patchUnlockedHexR16f(
        sdfHandle: Long,
        unionHandle: Long,
        centerLatDeg: Double,
        centerLonDeg: Double,
        vertexLatsDeg: DoubleArray? = null,
        vertexLonsDeg: DoubleArray? = null,
    ): NativeFogSdfPatchResult

    fun computeFrameUniforms(
        sdfMeta: NativeFogSdfGridMeta?,
        camera: NativeFogCameraFrame,
        theme: NativeFogVolumetricTheme,
        outUniformFloats: FloatArray = FloatArray(UNIFORM_FLOAT_COUNT),
    ): NativeFogVolumetricUniforms

    companion object {
        const val EXPECTED_ABI_VERSION: Int = 1
        const val DEFAULT_NOISE_3D_SIZE_PX: Int = 64
        const val DEFAULT_NOISE_3D_SEED: Int = 0x54564647
        const val UNIFORM_FLOAT_COUNT: Int = 72
        const val MAX_UNLOCK_ANIM_SLOTS: Int = 4
        const val MAX_PATCH_DIAMETER_TEXELS: Int = 192
    }
}

class NativeVolumetricFogSdfSession(
    private val bridge: NativeVolumetricFogSdfBridge,
) : AutoCloseable {
    private val lock = createPlatformLock()
    private var handle: Long
    private var activeTexels: ShortArray = ShortArray(0)
    private var activeMeta: NativeFogSdfGridMeta? = null

    init {
        val created = bridge.createSession()
        check(created > 0L) { "Failed to create native volumetric fog SDF session" }
        handle = created
    }

    val isClosed: Boolean
        get() = lock.withLock { handle <= 0L }

    private var source: NativeFogUnionEngine? = null
    private var sourceRevision = 0L
    private var paired = false
    private var geometryRevision = 0L
    private var maskRevision = 0L
    // Platform locks are reentrant. A bridge callback can revoke or replace a publication before returning.
    private var publication = 0L

    private fun discard() {
        publication++
        paired = false
        source = null
        activeMeta = null
        activeTexels = ShortArray(0)
    }

    fun currentView(): NativeFogSdfBuildResult? = lock.withLock {
        if (paired) return@withLock null
        source?.withSdfSource { _, revision ->
            if (revision == sourceRevision) {
                NativeFogSdfBuildResult(TvFogSdfStatus.OK, activeTexels.copyOf(), activeMeta)
            } else null
        }
    }

    val currentMeta: NativeFogSdfGridMeta?
        get() = lock.withLock {
            if (paired) return@withLock null
            source?.withSdfSource { _, revision -> activeMeta.takeIf { revision == sourceRevision } }
        }

    fun currentGridSnapshot(): ShortArray = currentView()?.r16fTexels ?: ShortArray(0)

    fun buildPairedViewportR16f(unionEngine: NativeFogUnionEngine, viewport: NativeFogSdfViewportParams) =
        pairedOperation(unionEngine, viewport, null)

    fun patchPairedHexR16f(unionEngine: NativeFogUnionEngine, cellId: Long) =
        pairedOperation(unionEngine, null, cellId)

    fun currentPairedView(): NativeFogSdfPairedResult? = lock.withLock {
        if (!paired) return@withLock null
        val owner = source ?: return@withLock null
        pairedOperation(owner, null, null).takeIf { it.status == TvFogSdfStatus.OK }
    }

    private fun pairedOperation(
        owner: NativeFogUnionEngine,
        viewport: NativeFogSdfViewportParams?,
        cellId: Long?,
    ): NativeFogSdfPairedResult = lock.withLock {
        val invalid = NativeFogSdfPairedResult(TvFogSdfStatus.ERR_INVALID_ARG)
        val rebuild = NativeFogSdfPairedResult(TvFogSdfStatus.NEEDS_FULL_REBUILD)
        val prior = activeMeta
        if (viewport != null) discard()
        else if (!paired || source !== owner || prior == null) {
            discard()
            return@withLock rebuild
        }
        if (handle <= 0) return@withLock invalid
        val epoch = publication
        owner.withSdfSource { u, revision ->
            if (viewport == null && sourceRevision != revision) {
                discard()
                return@withSdfSource rebuild
            }
            val result = try {
                when {
                    viewport != null -> bridge.buildPairedViewportR16f(handle, u, viewport)
                    cellId != null -> bridge.patchPairedHexR16f(handle, u, cellId)
                    else -> bridge.currentPairedView(handle, u)
                }
            } catch (failure: Throwable) {
                if (publication == epoch) discard()
                throw failure
            }
            if (epoch != publication) return@withSdfSource rebuild
            if (owner.withSdfSource { _, current -> current } != revision) {
                discard()
                return@withSdfSource rebuild
            }
            val meta = result.meta
            val rings = result.exactM0
            val rect = result.dirtyRect
            if (result.status != TvFogSdfStatus.OK) {
                if (cellId != null && result.status == TvFogSdfStatus.NO_OP && meta == null && rings == null &&
                    result.r16fTexels.isEmpty() && rect == NativeFogSdfDirtyRect()) return@withSdfSource result
                discard()
                return@withSdfSource if (result.status == TvFogSdfStatus.NO_OP) invalid else NativeFogSdfPairedResult(result.status)
            }
            if (meta == null || rings == null || rings.status != TvFogStatus.OK || rings.resolvedLod != meta.resolvedLod ||
                rings.ringCount != meta.sourceRingCount || rings.ringCount != rings.ringKinds.size ||
                rings.ringStartIndices.size != rings.ringCount || rings.ringPointCounts.size != rings.ringCount ||
                rings.totalCoordPairs.toLong() * 2 != rings.coordsLatLon.size.toLong() ||
                rings.ringStartIndices.indices.any { i ->
                    rings.ringPointCounts[i] !in 4..rings.totalCoordPairs ||
                        rings.ringStartIndices[i] !in 0..(rings.totalCoordPairs - rings.ringPointCounts[i]) ||
                        rings.ringKinds[i].toInt() !in 0..1
                } || rings.coordsLatLon.any { !it.isFinite() } ||
                (viewport != null && viewport.lodOverride != TvFogUnionLod.AUTO && viewport.lodOverride != meta.resolvedLod) ||
                meta.generationId <= 0 || meta.widthPx !in 64..1024 || meta.heightPx != meta.widthPx ||
                result.maskRevision <= 0 || (viewport != null && viewport.gridSizePx != 0 && viewport.gridSizePx != meta.widthPx) ||
                (viewport == null && (result.geometryRevision != geometryRevision || result.maskRevision != maskRevision)) ||
                (viewport == null && cellId == null && meta != prior) ||
                (cellId == null && (rect != NativeFogSdfDirtyRect() || result.r16fTexels.size != meta.widthPx * meta.heightPx)) ||
                (cellId != null && (prior == null || meta != prior.copy(generationId = prior.generationId + 1,
                    sourceRingCount = prior.sourceRingCount + 1) || rect.width !in 1..192 || rect.height !in 1..192 ||
                    rect.x0 !in 0..(meta.widthPx - rect.width) || rect.y0 !in 0..(meta.heightPx - rect.height) ||
                    result.r16fTexels.size != rect.width * rect.height))
            ) {
                discard()
                return@withSdfSource invalid
            }
            if (viewport != null || cellId != null) publication++
            activeMeta = meta
            paired = true
            geometryRevision = result.geometryRevision
            maskRevision = result.maskRevision
            source = owner
            sourceRevision = revision
            result
        } ?: run {
            if (epoch == publication) discard()
            if (viewport != null) invalid else rebuild
        }
    }

    fun buildViewportR16f(
        unionEngine: NativeFogUnionEngine,
        viewport: NativeFogSdfViewportParams,
    ): NativeFogSdfBuildResult = lock.withLock {
        discard()
        val invalid = NativeFogSdfBuildResult(status = TvFogSdfStatus.ERR_INVALID_ARG)
        if (handle <= 0L) return@withLock invalid
        unionEngine.withSdfSource { unionH, revision ->
            val expected = publication
            val res = bridge.buildViewportR16f(handle, unionH, viewport)
            if (publication != expected || unionEngine.withSdfSource { _, current -> current } != revision) {
                return@withSdfSource invalid
            }
            if (res.status != TvFogSdfStatus.OK) return@withSdfSource NativeFogSdfBuildResult(res.status)
            val meta = res.meta ?: return@withSdfSource invalid
            if (meta.widthPx !in 1..1024 || meta.heightPx != meta.widthPx ||
                meta.generationId <= 0L || res.r16fTexels.size != meta.widthPx * meta.heightPx ||
                (viewport.gridSizePx != 0 && meta.widthPx != viewport.gridSizePx) ||
                (viewport.lodOverride != TvFogUnionLod.AUTO && meta.resolvedLod != viewport.lodOverride)
            ) return@withSdfSource invalid
            activeTexels = res.r16fTexels.copyOf()
            activeMeta = meta
            sourceRevision = revision
            source = unionEngine
            res
        } ?: invalid
    }

    fun patchUnlockedHexR16f(
        unionEngine: NativeFogUnionEngine,
        centerLatDeg: Double,
        centerLonDeg: Double,
        vertexLatsDeg: DoubleArray? = null,
        vertexLonsDeg: DoubleArray? = null,
    ): NativeFogSdfPatchResult = lock.withLock {
        val rebuild = NativeFogSdfPatchResult(status = TvFogSdfStatus.NEEDS_FULL_REBUILD)
        if (handle <= 0L) return@withLock NativeFogSdfPatchResult(status = TvFogSdfStatus.ERR_INVALID_ARG)
        if (paired || source !== unionEngine) {
            discard()
            return@withLock rebuild
        }
        val old = activeMeta ?: return@withLock rebuild
        unionEngine.withSdfSource { unionH, revision ->
            if (revision != sourceRevision) {
                discard()
                return@withSdfSource rebuild
            }
            val expected = publication
            val res = try {
                bridge.patchUnlockedHexR16f(handle, unionH, centerLatDeg, centerLonDeg, vertexLatsDeg, vertexLonsDeg)
            } catch (failure: Throwable) {
                if (publication == expected) discard()
                throw failure
            }
            if (publication != expected) return@withSdfSource rebuild
            if (unionEngine.withSdfSource { _, current -> current } != revision) {
                discard()
                return@withSdfSource rebuild
            }
            if (res.status != TvFogSdfStatus.OK) {
                if (res.status == TvFogSdfStatus.NO_OP && res.meta == null &&
                    res.dirtySubRectTexels.isEmpty() && res.dirtyRect == NativeFogSdfDirtyRect()) return@withSdfSource res
                discard()
                return@withSdfSource if (res.status == TvFogSdfStatus.NO_OP) rebuild else NativeFogSdfPatchResult(status = res.status)
            }
            val rect = res.dirtyRect
            val w = old.widthPx
            val limit = NativeVolumetricFogSdfBridge.MAX_PATCH_DIAMETER_TEXELS
            if (res.meta != old.copy(generationId = old.generationId + 1) ||
                old.resolvedLod != TvFogUnionLod.RES10 ||
                rect.width !in 1..limit || rect.height !in 1..limit ||
                rect.x0 !in 0..(w - rect.width) || rect.y0 !in 0..(old.heightPx - rect.height) ||
                res.dirtySubRectTexels.size != rect.width * rect.height
            ) {
                discard()
                return@withSdfSource rebuild
            }
            for (row in 0 until rect.height) {
                res.dirtySubRectTexels.copyInto(
                    destination = activeTexels,
                    destinationOffset = (rect.y0 + row) * w + rect.x0,
                    startIndex = row * rect.width,
                    endIndex = (row + 1) * rect.width,
                )
            }
            activeMeta = res.meta
            publication++
            res
        } ?: run {
            discard()
            rebuild
        }
    }

    override fun close() {
        val toDestroy = lock.withLock {
            val h = handle
            handle = 0L
            discard()
            h
        }
        if (toDestroy > 0L) {
            bridge.destroySession(toDestroy)
        }
    }
}
