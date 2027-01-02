package com.traverse.app.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.DisplayMetrics
import com.traverse.adapters.nativebridge.NativeCloudTuning
import com.traverse.adapters.nativebridge.NativeDemReliefV2Options
import com.traverse.adapters.nativebridge.NativeFogPrepBridge
import com.traverse.adapters.nativebridge.NativeRecordingBridge
import com.traverse.adapters.nativebridge.RegionPackDemProvider
import com.traverse.adapters.nativebridge.TvFogCloudPreset
import com.traverse.adapters.nativebridge.TvFogDemPalette
import com.traverse.adapters.nativebridge.TvFogStatus
import com.traverse.app.di.MountedWorldPack
import com.traverse.app.di.RegionPackCatalogBBox
import com.traverse.app.di.WorldTileRouterCoordinator
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.designsystem.generated.TvVisualPreset
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.TransitionOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.ImageSource

internal data class Cartography35PatternSet(
    val themeOrdinal: Int,
    val cacheKey: String,
    val groundShadowBitmap: Bitmap?,
    val macroBitmap: Bitmap?,
    val crownBitmap: Bitmap?,
    val microBitmap: Bitmap?,
    val stippleBitmap: Bitmap?,
)

internal data class CachedDemMetadata(
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
)

internal data class DemReliefV2PackAssets(
    val hillshadeBitmap: Bitmap,
    val terracesGeoJson: String,
    val contoursGeoJson: String,
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
) {
    // INVARIANT: ADR-006 — redact geographic bounds from logs.
    override fun toString(): String =
        "DemReliefV2PackAssets(w=${hillshadeBitmap.width}, h=${hillshadeBitmap.height})"
}

internal data class CloudDeckOpacities(
    val macroOpacity: Float,
    val crownOpacity: Float,
    val microMaxOpacity: Float,
    val collarOpacity: Float,
)

internal object Cartography35Assets {
    const val IMAGE_FOG_GROUND_SHADOW_704: String = "fog-ground-shadow-704"
    const val IMAGE_FOG_CLOUD_MACRO_512: String = "fog-cloud-macro-512"
    const val IMAGE_FOG_CLOUD_CROWN_704: String = "fog-cloud-crown-704"
    const val IMAGE_FOG_CLOUD_MICRO_256: String = "fog-cloud-micro-256"
    const val IMAGE_BOTANICAL_STIPPLE_64: String = "botanical-stipple-64"

    const val LAYER_FOG_CLOUD_COLLAR_ID: String = "fog-cloud-collar"
    const val LAYER_FOG_CLOUD_MACRO_ID: String = "fog-cloud-macro"
    const val LAYER_FOG_CLOUD_CROWN_ID: String = "fog-cloud-crown"
    const val LAYER_FOG_CLOUD_MICRO_ID: String = "fog-cloud-micro"
    const val LAYER_FOG_FRONTIER_MIST_OUTER_ID: String = "fog-frontier-mist-outer"

    const val SOURCE_DEM_HILLSHADE_ID: String = "dem-hillshade"
    const val LAYER_DEM_HILLSHADE_ID: String = "dem-hillshade-raster"
    const val SOURCE_DEM_HILLSHADE_SECONDARY_ID: String = "dem-hillshade-2"
    const val LAYER_DEM_HILLSHADE_SECONDARY_ID: String = "dem-hillshade-raster-2"
    const val MAX_ACTIVE_DEM_SLOTS: Int = 2
    const val SOURCE_DEM_TERRACES_ID: String = "dem-terraces"
    const val LAYER_DEM_TERRACES_ID: String = "dem-terraces-3d"
    const val SOURCE_DEM_CONTOURS_ID: String = "dem-contours"
    const val LAYER_DEM_CONTOURS_LINE_ID: String = "dem-contours-line"
    const val LAYER_DEM_CONTOURS_LABEL_ID: String = "dem-contours-label"

    const val CLOUD_GROUND_SHADOW_SIZE_PX: Int = 704
    const val CLOUD_MACRO_SIZE_PX: Int = 704
    const val CLOUD_CROWN_SIZE_PX: Int = 704
    const val CLOUD_MICRO_SIZE_PX: Int = 448
    const val BOTANICAL_STIPPLE_SIZE_PX: Int = 64

    const val CLOUD_GROUND_SHADOW_SEED: Int = 0x54563335
    const val CLOUD_MACRO_SEED: Int = 0x54563335
    const val CLOUD_CROWN_SEED: Int = 0x54563335
    const val CLOUD_MICRO_SEED: Int = 0x54563336
    const val BOTANICAL_STIPPLE_SEED: Int = 0x54563337

    const val ALTITUDE_BASE_RATIO: Double = 0.996
    const val CROWN_THICKNESS_FRACTION: Double = 0.50
    const val CLOUD_2D_FLOOR_MACRO_M: Double = 0.5
    const val CLOUD_2D_FLOOR_CROWN_M: Double = 1.0
    const val CLOUD_2D_FLOOR_MICRO_M: Double = 1.5
    const val PITCH_RAMP_START_DEG: Double = 4.0
    const val PITCH_RAMP_SPAN_DEG: Double = 26.0
    const val PITCH_QUANTIZATION_DEG: Double = 1.0
    const val BUILDING_SOFT_CAP_REFERENCE_MAX_M: Double = 54.0
    const val BUILDINGS_3D_MIN_ZOOM: Double = 13.8

    val ALTITUDE_ZOOM_SCALES: List<Pair<Double, Double>> = listOf(
        9.0 to 6.20,
        11.0 to 2.40,
        12.5 to 1.35,
        14.0 to 1.00,
        17.0 to 1.00,
        18.5 to 0.50,
        20.0 to 0.25,
    )

    val HIGH_ZOOM_TAPER_STOPS: List<Pair<Double, Double>> = listOf(
        17.0 to 1.00,
        18.5 to 0.50,
        20.0 to 0.25,
    )

    const val RELIEF_PEEK_MACRO_MULTIPLIER: Float = 0.48f
    const val RELIEF_PEEK_CROWN_MULTIPLIER: Float = 0.40f
    const val RELIEF_PEEK_MICRO_MULTIPLIER: Float = 0.45f
    const val RELIEF_PEEK_COLLAR_MULTIPLIER: Float = 0.48f

    const val MAX_3D_CAMERA_PITCH_DEG: Double = 55.0
    const val TARGET_3D_CAMERA_PITCH_DEG: Double = 50.0
    const val HORIZON_MIST_START_TILT_DEG: Float = 25.0f
    const val HORIZON_MIST_SPAN_TILT_DEG: Float = 25.0f
    const val PATTERN_PINNED_DENSITY_DPI: Int = DisplayMetrics.DENSITY_XHIGH

    const val DEM_CACHE_VERSION: String = "v3"
    const val DEM_MAX_DIMENSION_PX: Int = 1024
    const val DEM_TERRACE_BANDS: Int = 0
    const val DEM_RASTER_OPACITY: Float = 0.94f
    const val DEM_HILLSHADE_MIN_ZOOM: Float = 7.0f
    const val DEM_CONTOURS_LINE_MIN_ZOOM: Double = 10.5
    const val DEM_CONTOURS_LABEL_MIN_ZOOM: Double = 11.5
    const val DEM_CONTOURS_MINOR_WIDTH: Double = 0.95
    const val DEM_CONTOURS_MAJOR_WIDTH: Double = 1.75
    const val DEM_CONTOURS_LABEL_SPACING: Int = 220
    const val DEM_CONTOURS_LABEL_SIZE: Double = 11.0
    const val DEM_CONTOURS_LABEL_HALO_WIDTH: Double = 1.8
    const val DEM_CONTOURS_LABEL_PADDING: Int = 6
    const val DEM_CONTOURS_LABEL_OPACITY: Float = 0.92f
    const val DEM_CROSSFADE_MS: Long = 240L

    private const val DEM_TERRACE_MAX_DIM_PX: Int = 512
    private const val DEM_TERRACE_STEP_HEIGHT_M: Float = 1.6f
    private const val DEM_MIN_ELEVATION_STEP_M: Float = 8.0f
    private const val DEM_ELEVATION_VOID: Short = Short.MIN_VALUE

    private const val EMPTY_FEATURE_COLLECTION_JSON: String =
        """{"type":"FeatureCollection","features":[]}"""

    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    private val patternCache = ConcurrentHashMap<String, Cartography35PatternSet>()
    private val patternMutexes = ConcurrentHashMap<String, Mutex>()
    private val demPackMutexes = ConcurrentHashMap<String, Mutex>()
    private val demMemoryCacheLock = Any()
    private val demMemoryCache = object : LinkedHashMap<String, DemReliefV2PackAssets>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DemReliefV2PackAssets>?): Boolean =
            size > MAX_ACTIVE_DEM_SLOTS
    }

    internal fun selectViewportDemPacks(
        mountedPacks: List<MountedWorldPack>,
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        zoom: Double,
        maxSlots: Int = MAX_ACTIVE_DEM_SLOTS,
    ): List<MountedWorldPack> {
        if (!zoom.isFinite() || zoom < DEM_HILLSHADE_MIN_ZOOM || mountedPacks.isEmpty() || maxSlots <= 0) {
            return emptyList()
        }
        if (!minLat.isFinite() || !maxLat.isFinite() || !minLon.isFinite() || !maxLon.isFinite()) {
            return emptyList()
        }
        val vpMinLat = minOf(minLat, maxLat)
        val vpMaxLat = maxOf(minLat, maxLat)
        val vpMinLon = minOf(minLon, maxLon)
        val vpMaxLon = maxOf(minLon, maxLon)
        val viewportBox = RegionPackCatalogBBox(
            minLon = vpMinLon,
            minLat = vpMinLat,
            maxLon = if (vpMaxLon > vpMinLon) vpMaxLon else vpMinLon + 1e-4,
            maxLat = if (vpMaxLat > vpMinLat) vpMaxLat else vpMinLat + 1e-4,
        )
        val intersecting = mountedPacks.filter { pack ->
            WorldTileRouterCoordinator.bboxesIntersect(pack.bbox, viewportBox)
        }
        if (intersecting.isEmpty()) return emptyList()
        // Suppress child city pack when its enclosing oblast pack is also installed & visible to prevent double hillshade stacking.
        val nonNested = intersecting.filter { candidate ->
            intersecting.none { parent ->
                parent.packId != candidate.packId &&
                    parent.bbox.areaDegreesSq > candidate.bbox.areaDegreesSq &&
                    WorldTileRouterCoordinator.bboxContains(parent.bbox, candidate.bbox)
            }
        }.ifEmpty { intersecting }

        val centerLat = (vpMinLat + vpMaxLat) * 0.5
        val centerLon = (vpMinLon + vpMaxLon) * 0.5
        return nonNested
            .sortedWith(
                compareBy<MountedWorldPack> { pack ->
                    val clampedLat = centerLat.coerceIn(pack.bbox.minLat, pack.bbox.maxLat)
                    val clampedLon = centerLon.coerceIn(pack.bbox.minLon, pack.bbox.maxLon)
                    val dLat = centerLat - clampedLat
                    val dLon = centerLon - clampedLon
                    dLat * dLat + dLon * dLon
                }
                    .thenBy { it.bbox.areaDegreesSq }
                    .thenBy { it.packId },
            )
            .take(maxSlots)
    }

    internal fun buildActiveDemPackRevisionKey(
        activeDemPacks: List<MountedWorldPack>,
        fallbackPackDir: File? = null,
    ): String {
        if (activeDemPacks.isNotEmpty()) {
            return activeDemPacks.joinToString("|") { pack ->
                formatDemPackRevisionToken(pack.packId, pack.canonicalPackDir)
            }
        }
        val fallback = fallbackPackDir ?: return ""
        return formatDemPackRevisionToken(fallback.name, fallback)
    }

    private fun formatDemPackRevisionToken(packId: String, packDir: File): String {
        val hexIndex = File(packDir, RegionPackDemProvider.HEX_INDEX_FILENAME)
        val exists = hexIndex.isFile
        val length = if (exists) hexIndex.length() else -1L
        val lastModified = if (exists) hexIndex.lastModified() else -1L
        return "$packId:$exists:$length:$lastModified"
    }

    internal fun mergeDemContourFeatureCollections(geoJsons: List<String>): String {
        val nonEmptyBodies = ArrayList<String>(geoJsons.size)
        for (raw in geoJsons) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            val featuresKeyIdx = trimmed.indexOf("\"features\"")
            if (featuresKeyIdx < 0) continue
            val openBracket = trimmed.indexOf('[', featuresKeyIdx)
            val closeBracket = trimmed.lastIndexOf(']')
            if (openBracket < 0 || closeBracket <= openBracket) continue
            val inner = trimmed.substring(openBracket + 1, closeBracket).trim()
            if (inner.isNotEmpty()) {
                nonEmptyBodies += inner
            }
        }
        if (nonEmptyBodies.isEmpty()) return EMPTY_FEATURE_COLLECTION_JSON
        return """{"type":"FeatureCollection","features":[${nonEmptyBodies.joinToString(",")}]}"""
    }

    fun resolveCloudTuning(theme: TvTheme): NativeCloudTuning {
        val m = theme.mapFog
        if (theme.mode == TvThemeMode.SunlightHud) {
            return NativeCloudTuning(
                parallaxLayers = 0,
                clearingThreshold = m.cloudClearingThreshold,
                clearingSoftness = m.cloudClearingSoftness,
                coverageBias = m.cloudCoverageBias,
                troughAlphaFloor = m.cloudTroughAlphaFloor,
                puffRadiusScale = m.cloudPuffRadiusScale,
                canopySaturationH = m.cloudCanopySaturationH,
                puffContrast = m.cloudPuffContrast,
                underbellyStrength = m.cloudUnderbellyStrength,
                lightingGain = m.cloudLightingGain,
                shadowOpacityScale = 0f,
                shadowOffsetCells = m.cloudShadowOffsetCells,
                crownHeightThreshold = m.cloudCrownHeightThreshold,
                deckBaseHeightM = 0f,
                deckThicknessM = 0f,
            )
        }
        return NativeCloudTuning(
            parallaxLayers = m.cloudParallaxLayers.coerceIn(0, 3),
            clearingThreshold = m.cloudClearingThreshold,
            clearingSoftness = m.cloudClearingSoftness,
            coverageBias = m.cloudCoverageBias,
            troughAlphaFloor = m.cloudTroughAlphaFloor,
            puffRadiusScale = m.cloudPuffRadiusScale,
            canopySaturationH = m.cloudCanopySaturationH,
            puffContrast = m.cloudPuffContrast,
            underbellyStrength = m.cloudUnderbellyStrength,
            lightingGain = m.cloudLightingGain,
            shadowOpacityScale = m.cloudShadowOpacityScale,
            shadowOffsetCells = m.cloudShadowOffsetCells,
            crownHeightThreshold = m.cloudCrownHeightThreshold,
            deckBaseHeightM = m.cloudDeckBaseHeightM,
            deckThicknessM = m.cloudDeckThicknessM,
        )
    }

    fun resolveRouteXrayOpacity(theme: TvTheme): Float {
        if (theme.mode == TvThemeMode.SunlightHud) return 1.0f
        val isDark = theme.mode == TvThemeMode.AtlasDark || theme.isDarkAppearance
        val base = theme.mapFog.routeXrayOpacity.coerceIn(0f, 1f)
        return if (isDark) maxOf(base, 0.42f) else base
    }

    fun computePatternCacheKey(ordinal: Int, tuning: NativeCloudTuning): String {
        val packed = tuning.toPackedFloatArray()
        val sb = StringBuilder(96)
        sb.append(ordinal).append('_').append(tuning.parallaxLayers)
        for (v in packed) {
            sb.append('_').append(Integer.toHexString(java.lang.Float.floatToRawIntBits(v)))
        }
        return sb.toString()
    }

    fun quantizePitchDeg(tiltDeg: Double): Int {
        if (!tiltDeg.isFinite()) return 0
        return tiltDeg.coerceIn(0.0, MAX_3D_CAMERA_PITCH_DEG).roundToInt()
    }

    fun computePitchElevationFactor(tiltDeg: Double): Double {
        if (!tiltDeg.isFinite()) return 0.0
        return ((tiltDeg - PITCH_RAMP_START_DEG) / PITCH_RAMP_SPAN_DEG).coerceIn(0.0, 1.0)
    }

    fun computeHighZoomTaperFactor(zoom: Double): Double {
        if (!zoom.isFinite()) return 1.0
        return interpolateLinearStops(HIGH_ZOOM_TAPER_STOPS, zoom)
    }

    fun computeAltitudeZoomScale(zoom: Double): Double {
        if (!zoom.isFinite()) return 1.0
        return interpolateLinearStops(ALTITUDE_ZOOM_SCALES, zoom)
    }

    fun computeSoftCappedBuildingHeightMeters(
        rawHeightM: Double,
        maxHeightM: Double = BUILDING_SOFT_CAP_REFERENCE_MAX_M,
    ): Double {
        if (!rawHeightM.isFinite() || !maxHeightM.isFinite() || maxHeightM <= 0.0) return 0.0
        val clamped = rawHeightM.coerceAtLeast(0.0)
        val scale = maxHeightM / BUILDING_SOFT_CAP_REFERENCE_MAX_M
        val stops = listOf(
            0.0 to 0.0,
            24.0 to 24.0 * scale,
            45.0 to 36.0 * scale,
            80.0 to 46.0 * scale,
            150.0 to 52.0 * scale,
            300.0 to maxHeightM,
        )
        return interpolateLinearStops(stops, clamped)
    }

    fun computeBuildingExtrusionMeters(
        rawHeightM: Double,
        zoom: Double,
        pitchDeg: Double,
        maxHeightM: Double = BUILDING_SOFT_CAP_REFERENCE_MAX_M,
    ): Double = computeSoftCappedBuildingHeightMeters(rawHeightM, maxHeightM) *
        computeHighZoomTaperFactor(zoom) *
        computePitchElevationFactor(pitchDeg)

    fun buildBuildingSoftExtrusionExpressionJson(
        propertyName: String,
        fallbackMeters: Double,
        pitchDeg: Double,
        maxHeightM: Double = BUILDING_SOFT_CAP_REFERENCE_MAX_M,
    ): String {
        val p = computePitchElevationFactor(pitchDeg)
        if (p <= 0.0 || !maxHeightM.isFinite() || maxHeightM <= 0.0) return "0.0"
        val scale = maxHeightM / BUILDING_SOFT_CAP_REFERENCE_MAX_M
        val y24 = formatMeters(24.0 * scale)
        val y45 = formatMeters(36.0 * scale)
        val y80 = formatMeters(46.0 * scale)
        val y150 = formatMeters(52.0 * scale)
        val y300 = formatMeters(maxHeightM)
        val fallbackStr = formatMeters(fallbackMeters.coerceAtLeast(0.0))
        val softExpr =
            """["interpolate",["linear"],["coalesce",["get","$propertyName"],$fallbackStr],0,0,24,$y24,45,$y45,80,$y80,150,$y150,300,$y300]"""
        val stops = HIGH_ZOOM_TAPER_STOPS.joinToString(",") { (zoom, taper) ->
            val factor = p * taper
            val valueExpr = if (factor >= 0.99995) {
                softExpr
            } else {
                """["*",${formatMeters(factor)},$softExpr]"""
            }
            "${formatZoomStop(zoom)},$valueExpr"
        }
        return """["interpolate",["linear"],["zoom"],$stops]"""
    }

    fun computeCloudDeckElevationMeters(
        z2dFloorM: Double,
        z3dPlateauM: Double,
        zoom: Double,
        pitchDeg: Double,
        isSunlightHud: Boolean = false,
    ): Double {
        if (isSunlightHud || !z3dPlateauM.isFinite() || z3dPlateauM <= 0.0) return 0.0
        val p = computePitchElevationFactor(pitchDeg)
        val scale = computeAltitudeZoomScale(zoom)
        return z2dFloorM + (z3dPlateauM * scale - z2dFloorM) * p
    }

    fun buildPitchCoupledCloudAltitudeExpressionJson(
        z2dFloorM: Double,
        z3dPlateauM: Double,
        pitchDeg: Double,
        ratio: Double = 1.0,
    ): String {
        val clamped3d = z3dPlateauM.coerceAtLeast(0.0)
        if (clamped3d <= 0.0 || ratio <= 0.0) return "0.0"
        val p = computePitchElevationFactor(pitchDeg)
        val stops = ALTITUDE_ZOOM_SCALES.joinToString(",") { (zoom, scale) ->
            val meters = (z2dFloorM + (clamped3d * scale - z2dFloorM) * p) * ratio
            "${formatZoomStop(zoom)},${formatMeters(meters.coerceAtLeast(0.0))}"
        }
        return """["interpolate",["linear"],["zoom"],$stops]"""
    }

    fun computeCollarOpacity(
        theme: TvTheme,
        pitchDeg: Double,
        reliefActive: Boolean,
    ): Float {
        if (theme.mode == TvThemeMode.SunlightHud) return 0f
        val macroAlpha = theme.mapFog.fogCloudMacroAlpha.coerceIn(0f, 1f)
        if (macroAlpha <= 0f) return 0f
        val p = computePitchElevationFactor(pitchDeg)
        val ratio3d = theme.mapFog.cloudCollar3dOpacityRatio.coerceIn(0f, 1f).toDouble()
        val pitchScale = 1.0 - (1.0 - ratio3d) * p
        val reliefScale = if (reliefActive) RELIEF_PEEK_COLLAR_MULTIPLIER else 1.0f
        return (macroAlpha * pitchScale.toFloat() * reliefScale).coerceIn(0f, 1f)
    }

    fun computeCloudDeckOpacities(
        theme: TvTheme,
        pitchDeg: Double,
        reliefActive: Boolean,
    ): CloudDeckOpacities {
        if (theme.mode == TvThemeMode.SunlightHud) {
            return CloudDeckOpacities(0f, 0f, 0f, 0f)
        }
        val m = theme.mapFog
        val tuning = resolveCloudTuning(theme)
        val use3DClouds = tuning.parallaxLayers >= 2 && tuning.deckBaseHeightM > 0f
        val useCrownDeck = use3DClouds && tuning.parallaxLayers >= 3 && m.cloudCrownOpacity > 0f
        val effectiveRelief = reliefActive
        val macroMul = if (effectiveRelief) RELIEF_PEEK_MACRO_MULTIPLIER else 1.0f
        val crownMul = if (effectiveRelief) RELIEF_PEEK_CROWN_MULTIPLIER else 1.0f
        val microMul = if (effectiveRelief) RELIEF_PEEK_MICRO_MULTIPLIER else 1.0f

        val macroOp = (m.fogCloudMacroAlpha.coerceIn(0f, 1f) * macroMul).coerceIn(0f, 1f)
        val crownOp = if (useCrownDeck) {
            (m.cloudCrownOpacity.coerceIn(0f, 1f) * crownMul).coerceIn(0f, 1f)
        } else {
            0f
        }
        val microOp = if (tuning.parallaxLayers >= 2 && m.fogCloudWispAlpha > 0f) {
            (m.fogCloudWispAlpha.coerceIn(0f, 1f) * microMul).coerceIn(0f, 1f)
        } else {
            0f
        }
        val collarOp = computeCollarOpacity(theme, pitchDeg, effectiveRelief)
        return CloudDeckOpacities(
            macroOpacity = macroOp,
            crownOpacity = crownOp,
            microMaxOpacity = microOp,
            collarOpacity = collarOp,
        )
    }

    fun buildCloudMicroOpacityExpressionJson(microMaxOpacity: Float): String {
        val clamped = microMaxOpacity.coerceIn(0f, 1f)
        if (clamped <= 0f) return "0.0"
        return """["interpolate",["linear"],["zoom"],8.5,0.0,10.0,${formatMeters(clamped.toDouble())}]"""
    }

    fun syncPitchCoupled3DElevation(
        style: Style,
        pitchDeg: Double,
        theme: TvTheme,
        reliefActive: Boolean,
        animateOpacityTransition: Boolean = false,
    ) {
        val isSunlightHud = theme.mode == TvThemeMode.SunlightHud
        val m = theme.mapFog
        val maxBldgH = m.buildingMaxHeightM.toDouble()
        val bldgHeightExpr = buildBuildingSoftExtrusionExpressionJson(
            propertyName = "render_height",
            fallbackMeters = 6.0,
            pitchDeg = pitchDeg,
            maxHeightM = maxBldgH,
        )
        val bldgBaseExpr = buildBuildingSoftExtrusionExpressionJson(
            propertyName = "render_min_height",
            fallbackMeters = 0.0,
            pitchDeg = pitchDeg,
            maxHeightM = maxBldgH,
        )
        (style.getLayer("buildings-3d") as? FillExtrusionLayer)?.setProperties(
            if (bldgHeightExpr == "0.0") {
                PropertyFactory.fillExtrusionHeight(0f)
            } else {
                PropertyFactory.fillExtrusionHeight(Expression.raw(bldgHeightExpr))
            },
            if (bldgBaseExpr == "0.0") {
                PropertyFactory.fillExtrusionBase(0f)
            } else {
                PropertyFactory.fillExtrusionBase(Expression.raw(bldgBaseExpr))
            },
        )

        val opacityTransition = TransitionOptions(
            if (animateOpacityTransition) DEM_CROSSFADE_MS else 0L,
            0L,
        )
        val opacities = computeCloudDeckOpacities(theme, pitchDeg, reliefActive)

        (style.getLayer(LAYER_FOG_CLOUD_COLLAR_ID) as? FillLayer)?.apply {
            setFillOpacityTransition(opacityTransition)
            if (isSunlightHud) {
                setProperties(
                    PropertyFactory.visibility(Property.NONE),
                    PropertyFactory.fillOpacity(0f),
                )
            } else {
                setProperties(PropertyFactory.fillOpacity(opacities.collarOpacity))
            }
        }

        val tuning = resolveCloudTuning(theme)
        val use3DClouds = !isSunlightHud && tuning.parallaxLayers >= 2 && tuning.deckBaseHeightM > 0f
        val useCrownDeck = use3DClouds && tuning.parallaxLayers >= 3 && m.cloudCrownOpacity > 0f
        val macro3dM = if (use3DClouds) tuning.deckBaseHeightM.toDouble() else 0.0
        val crown3dM = if (useCrownDeck) {
            tuning.deckBaseHeightM.toDouble() + CROWN_THICKNESS_FRACTION * tuning.deckThicknessM.toDouble()
        } else {
            0.0
        }
        val micro3dM = if (use3DClouds) {
            tuning.deckBaseHeightM.toDouble() + tuning.deckThicknessM.toDouble()
        } else {
            0.0
        }

        fun updateCloudDeck(
            layerId: String,
            z2dFloorM: Double,
            z3dPlateauM: Double,
            opacityProp: org.maplibre.android.style.layers.PropertyValue<*>,
        ) {
            val layer = style.getLayer(layerId) as? FillExtrusionLayer ?: return
            if (animateOpacityTransition || isSunlightHud) {
                layer.setFillExtrusionOpacityTransition(opacityTransition)
            }
            if (isSunlightHud || z3dPlateauM <= 0.0) {
                layer.setProperties(
                    PropertyFactory.visibility(Property.NONE),
                    PropertyFactory.fillExtrusionHeight(0f),
                    PropertyFactory.fillExtrusionBase(0f),
                    PropertyFactory.fillExtrusionOpacity(0f),
                )
                return
            }
            val hExpr = buildPitchCoupledCloudAltitudeExpressionJson(z2dFloorM, z3dPlateauM, pitchDeg, 1.0)
            val bExpr = buildPitchCoupledCloudAltitudeExpressionJson(z2dFloorM, z3dPlateauM, pitchDeg, ALTITUDE_BASE_RATIO)
            if (animateOpacityTransition) {
                layer.setProperties(
                    PropertyFactory.fillExtrusionHeight(Expression.raw(hExpr)),
                    PropertyFactory.fillExtrusionBase(Expression.raw(bExpr)),
                    opacityProp,
                )
            } else {
                layer.setProperties(
                    PropertyFactory.fillExtrusionHeight(Expression.raw(hExpr)),
                    PropertyFactory.fillExtrusionBase(Expression.raw(bExpr)),
                )
            }
        }

        updateCloudDeck(
            layerId = LAYER_FOG_CLOUD_MACRO_ID,
            z2dFloorM = CLOUD_2D_FLOOR_MACRO_M,
            z3dPlateauM = macro3dM,
            opacityProp = PropertyFactory.fillExtrusionOpacity(opacities.macroOpacity),
        )
        updateCloudDeck(
            layerId = LAYER_FOG_CLOUD_CROWN_ID,
            z2dFloorM = CLOUD_2D_FLOOR_CROWN_M,
            z3dPlateauM = crown3dM,
            opacityProp = PropertyFactory.fillExtrusionOpacity(opacities.crownOpacity),
        )
        val microOpExpr = buildCloudMicroOpacityExpressionJson(opacities.microMaxOpacity)
        updateCloudDeck(
            layerId = LAYER_FOG_CLOUD_MICRO_ID,
            z2dFloorM = CLOUD_2D_FLOOR_MICRO_M,
            z3dPlateauM = micro3dM,
            opacityProp = if (microOpExpr == "0.0") {
                PropertyFactory.fillExtrusionOpacity(0f)
            } else {
                PropertyFactory.fillExtrusionOpacity(Expression.raw(microOpExpr))
            },
        )
    }

    fun resolveDemContourOpacities(theme: TvTheme): Pair<Double, Double> = when (resolveThemePaletteOrdinal(theme)) {
        3 -> 0.0 to 0.0
        1 -> 0.42 to 0.82
        2 -> 0.38 to 0.75
        else -> 0.38 to 0.78
    }

    fun buildDemContourOpacityExpressionJson(theme: TvTheme): String {
        val (minor, major) = resolveDemContourOpacities(theme)
        if (minor <= 0.0 && major <= 0.0) return "0.0"
        return """["case",["==",["get","major"],1],${formatMeters(major)},${formatMeters(minor)}]"""
    }

    // Matches C++20 fog_dem.cpp resolve_contour_steps thresholds (P95-P05 relief span):
    // rolling cities (<220m) -> 10/20m, foothills (220..650m) -> 20/100m, mountains (>=650m) -> 50/200m.
    fun resolveAdaptiveDemContourSteps(sampleElevationsMeters: ShortArray): Pair<Int, Int> {
        if (sampleElevationsMeters.size < 2) return 10 to 20
        val stride = maxOf(1, sampleElevationsMeters.size / 65_536)
        val valid = IntArray((sampleElevationsMeters.size + stride - 1) / stride)
        var count = 0
        var i = 0
        while (i < sampleElevationsMeters.size) {
            val z = sampleElevationsMeters[i]
            if (z != DEM_ELEVATION_VOID) {
                valid[count++] = z.toInt()
            }
            i += stride
        }
        if (count < 2) return 10 to 20
        valid.sort(0, count)
        val idx05 = ((count - 1).toLong() * 5L / 100L).toInt()
        val idx95 = ((count - 1).toLong() * 95L / 100L).toInt()
        val reliefSpan = (valid[idx95] - valid[idx05]).coerceAtLeast(0)
        return when {
            reliefSpan >= 650 -> 50 to 200
            reliefSpan >= 220 -> 20 to 100
            else -> 10 to 20
        }
    }

    fun resolveThemePaletteOrdinal(theme: TvTheme): Int = when {
        theme.mode == TvThemeMode.SunlightHud -> 3
        theme.mode == TvThemeMode.AtlasDark || theme.isDarkAppearance -> 2
        theme.preset == TvVisualPreset.ALPINE -> 1
        else -> 0
    }

    fun resolveDemPalette(theme: TvTheme): TvFogDemPalette = when (resolveThemePaletteOrdinal(theme)) {
        1 -> TvFogDemPalette.ALPINE
        2 -> TvFogDemPalette.OBSIDIAN
        3 -> TvFogDemPalette.SUNLIGHT
        else -> TvFogDemPalette.ALABASTER
    }

    fun resolvePresetCacheKey(theme: TvTheme): String = when (resolveThemePaletteOrdinal(theme)) {
        1 -> "alpine"
        2 -> "obsidian"
        3 -> "sunlight"
        else -> "alabaster"
    }

    fun computeHorizonMistAlpha(tiltDeg: Float, isSunlightHud: Boolean): Float {
        if (isSunlightHud || !tiltDeg.isFinite()) return 0f
        return ((tiltDeg - HORIZON_MIST_START_TILT_DEG) / HORIZON_MIST_SPAN_TILT_DEG).coerceIn(0f, 1f)
    }

    // INVARIANT: tv_fog_build_*_tile_rgba and tv_fog_dem_build_relief_v2 return straight RGBA;
    // Android Bitmap.Config.ARGB_8888 copyPixelsFromBuffer expects premultiplied RGBA bytes.
    fun premultiplyStraightRgba(straightRgba: ByteArray): ByteArray {
        val out = ByteArray(straightRgba.size)
        var i = 0
        while (i + 3 < straightRgba.size) {
            val r = straightRgba[i].toInt() and 0xFF
            val g = straightRgba[i + 1].toInt() and 0xFF
            val b = straightRgba[i + 2].toInt() and 0xFF
            val a = straightRgba[i + 3].toInt() and 0xFF
            if (a == 255) {
                out[i] = r.toByte()
                out[i + 1] = g.toByte()
                out[i + 2] = b.toByte()
                out[i + 3] = 255.toByte()
            } else if (a > 0) {
                out[i] = ((r * a + 127) / 255).toByte()
                out[i + 1] = ((g * a + 127) / 255).toByte()
                out[i + 2] = ((b * a + 127) / 255).toByte()
                out[i + 3] = a.toByte()
            }
            i += 4
        }
        return out
    }

    fun createPremultipliedBitmap(
        width: Int,
        height: Int,
        straightRgba: ByteArray,
        pinDensityXhigh: Boolean,
    ): Bitmap? {
        if (width <= 0 || height <= 0 || straightRgba.size < width * height * 4) return null
        val premul = premultiplyStraightRgba(straightRgba)
        return runCatching {
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            if (pinDensityXhigh) {
                // INVARIANT: Pin DENSITY_XHIGH (320 dpi = 2.0x) for deterministic Style.getImage metadata across densities (704/448 coprime clouds, 64px stipple).
                bmp.density = PATTERN_PINNED_DENSITY_DPI
            }
            bmp.copyPixelsFromBuffer(ByteBuffer.wrap(premul))
            bmp
        }.getOrNull()
    }

    private fun getCachedPatternSetIfIntact(cacheKey: String): Cartography35PatternSet? {
        val cached = patternCache[cacheKey] ?: return null
        val intact = (cached.groundShadowBitmap == null || !cached.groundShadowBitmap.isRecycled) &&
            (cached.macroBitmap == null || !cached.macroBitmap.isRecycled) &&
            (cached.crownBitmap == null || !cached.crownBitmap.isRecycled) &&
            (cached.microBitmap == null || !cached.microBitmap.isRecycled) &&
            (cached.stippleBitmap == null || !cached.stippleBitmap.isRecycled)
        return cached.takeIf { intact }
    }

    suspend fun getOrBuildPatternSetAsync(
        fogBridge: NativeFogPrepBridge,
        theme: TvTheme,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Cartography35PatternSet {
        val ordinal = resolveThemePaletteOrdinal(theme)
        val tuning = resolveCloudTuning(theme)
        val cacheKey = computePatternCacheKey(ordinal, tuning)
        getCachedPatternSetIfIntact(cacheKey)?.let { return it }
        val mutex = patternMutexes.computeIfAbsent(cacheKey) { Mutex() }
        return mutex.withLock {
            getCachedPatternSetIfIntact(cacheKey)?.let { return@withLock it }
            withContext(dispatcher) {
                buildPatternSetBlocking(fogBridge, ordinal, tuning, cacheKey)
            }
        }
    }

    private fun buildPatternSetBlocking(
        fogBridge: NativeFogPrepBridge,
        ordinal: Int,
        tuning: NativeCloudTuning,
        cacheKey: String,
    ): Cartography35PatternSet {
        val groundShadowRgba = runCatching {
            fogBridge.buildCloudTileRgbaV2(
                sizePx = CLOUD_GROUND_SHADOW_SIZE_PX,
                seed = CLOUD_GROUND_SHADOW_SEED,
                presetOrdinal = TvFogCloudPreset.GROUND_SHADOW_ALABASTER.code + ordinal,
                tuning = tuning,
            )
        }.getOrNull()
        val macroRgba = runCatching {
            fogBridge.buildCloudTileRgbaV2(
                sizePx = CLOUD_MACRO_SIZE_PX,
                seed = CLOUD_MACRO_SEED,
                presetOrdinal = TvFogCloudPreset.MACRO_ALABASTER.code + ordinal,
                tuning = tuning,
            )
        }.getOrNull()
        val crownRgba = runCatching {
            fogBridge.buildCloudTileRgbaV2(
                sizePx = CLOUD_CROWN_SIZE_PX,
                seed = CLOUD_CROWN_SEED,
                presetOrdinal = TvFogCloudPreset.CROWN_ALABASTER.code + ordinal,
                tuning = tuning,
            )
        }.getOrNull()
        val microRgba = runCatching {
            fogBridge.buildCloudTileRgbaV2(
                sizePx = CLOUD_MICRO_SIZE_PX,
                seed = CLOUD_MICRO_SEED,
                presetOrdinal = TvFogCloudPreset.MICRO_ALABASTER.code + ordinal,
                tuning = tuning,
            )
        }.getOrNull()
        val stippleRgba = runCatching {
            fogBridge.buildStippleTileRgba(BOTANICAL_STIPPLE_SIZE_PX, BOTANICAL_STIPPLE_SEED, ordinal)
        }.getOrNull()

        val built = Cartography35PatternSet(
            themeOrdinal = ordinal,
            cacheKey = cacheKey,
            groundShadowBitmap = groundShadowRgba?.let {
                createPremultipliedBitmap(CLOUD_GROUND_SHADOW_SIZE_PX, CLOUD_GROUND_SHADOW_SIZE_PX, it, pinDensityXhigh = true)
            },
            macroBitmap = macroRgba?.let {
                createPremultipliedBitmap(CLOUD_MACRO_SIZE_PX, CLOUD_MACRO_SIZE_PX, it, pinDensityXhigh = true)
            },
            crownBitmap = crownRgba?.let {
                createPremultipliedBitmap(CLOUD_CROWN_SIZE_PX, CLOUD_CROWN_SIZE_PX, it, pinDensityXhigh = true)
            },
            microBitmap = microRgba?.let {
                createPremultipliedBitmap(CLOUD_MICRO_SIZE_PX, CLOUD_MICRO_SIZE_PX, it, pinDensityXhigh = true)
            },
            stippleBitmap = stippleRgba?.let {
                createPremultipliedBitmap(BOTANICAL_STIPPLE_SIZE_PX, BOTANICAL_STIPPLE_SIZE_PX, it, pinDensityXhigh = true)
            },
        )
        patternCache[cacheKey] = built
        return built
    }

    internal fun clearPatternCacheForTest() {
        patternCache.clear()
        patternMutexes.clear()
    }

    fun attachPatterns(
        builder: Style.Builder,
        patterns: Cartography35PatternSet,
    ): Style.Builder {
        patterns.groundShadowBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
            builder.withImage(IMAGE_FOG_GROUND_SHADOW_704, bmp)
        }
        patterns.macroBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
            builder.withImage(IMAGE_FOG_CLOUD_MACRO_512, bmp)
        }
        patterns.crownBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
            builder.withImage(IMAGE_FOG_CLOUD_CROWN_704, bmp)
        }
        patterns.microBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
            builder.withImage(IMAGE_FOG_CLOUD_MICRO_256, bmp)
        }
        patterns.stippleBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
            builder.withImage(IMAGE_BOTANICAL_STIPPLE_64, bmp)
        }
        return builder
    }

    internal fun purgeLegacyDemV2CacheFiles(packDir: File): Int {
        if (!packDir.isDirectory) return 0
        var removed = 0
        val legacyFiles = packDir.listFiles { _, name ->
            name == "dem_terraces_v2.geojson" ||
                name == "dem_contours_v2.geojson" ||
                name == "dem_bounds_v2.meta" ||
                (name.startsWith("dem_relief_v2_") && name.endsWith(".png"))
        }.orEmpty()
        for (file in legacyFiles) {
            if (runCatching { file.delete() }.getOrDefault(false)) {
                removed++
            }
        }
        return removed
    }

    suspend fun loadOrBuildDemReliefV2(
        packDir: File,
        packId: String,
        theme: TvTheme,
        demProvider: RegionPackDemProvider?,
        recordingBridge: NativeRecordingBridge,
        fogBridge: NativeFogPrepBridge,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): DemReliefV2PackAssets? {
        if (theme.mode == TvThemeMode.SunlightHud) return null
        val packKey = runCatching { packDir.canonicalPath }.getOrDefault(packDir.absolutePath)
        val mutex = demPackMutexes.computeIfAbsent(packKey) { Mutex() }
        return mutex.withLock {
            withContext(dispatcher) {
                loadOrBuildDemReliefV3Locked(
                    packDir = packDir,
                    packId = packId,
                    theme = theme,
                    demProvider = demProvider,
                    recordingBridge = recordingBridge,
                    fogBridge = fogBridge,
                )
            }
        }
    }

    private fun loadOrBuildDemReliefV3Locked(
        packDir: File,
        packId: String,
        theme: TvTheme,
        demProvider: RegionPackDemProvider?,
        recordingBridge: NativeRecordingBridge,
        fogBridge: NativeFogPrepBridge,
    ): DemReliefV2PackAssets? {
        // Purge stale v2 invisible rasters/terraces so upgraded devices never read pre-v3 cache files.
        purgeLegacyDemV2CacheFiles(packDir)

        val hexIndexFile = File(packDir, RegionPackDemProvider.HEX_INDEX_FILENAME)
        if (!hexIndexFile.isFile || hexIndexFile.length() <= 0L) return null

        val presetKey = resolvePresetCacheKey(theme)
        val hexSize = hexIndexFile.length()
        val hexMtime = hexIndexFile.lastModified()
        val memKey = "${packDir.absolutePath}|$presetKey|$hexSize|$hexMtime"
        synchronized(demMemoryCacheLock) {
            demMemoryCache[memKey]?.takeIf { !it.hillshadeBitmap.isRecycled }
        }?.let { return it }

        val pngFile = File(packDir, "dem_relief_${DEM_CACHE_VERSION}_$presetKey.png")
        val contoursFile = File(packDir, "dem_contours_$DEM_CACHE_VERSION.geojson")
        val metaFile = File(packDir, "dem_bounds_$DEM_CACHE_VERSION.meta")

        readCachedDemReliefV3(pngFile, contoursFile, metaFile, hexSize, hexMtime)?.let { cached ->
            synchronized(demMemoryCacheLock) {
                demMemoryCache[memKey] = cached
            }
            return cached
        }

        val samples = demProvider?.extractDemSamplesForPack(packId)
            ?: RegionPackDemProvider(packDir, recordingBridge).extractDemSamplesFromPackDir(packDir)
            ?: return null

        val (adaptiveMinorM, adaptiveMajorM) = resolveAdaptiveDemContourSteps(samples.sampleElevationsMeters)
        val options = NativeDemReliefV2Options(
            minLat = samples.minLat,
            maxLat = samples.maxLat,
            minLon = samples.minLon,
            maxLon = samples.maxLon,
            maxDimensionPx = DEM_MAX_DIMENSION_PX,
            minorStepMeters = adaptiveMinorM,
            majorStepMeters = adaptiveMajorM,
            palette = resolveDemPalette(theme),
            terraceBandCount = DEM_TERRACE_BANDS,
            terraceMaxDimPx = DEM_TERRACE_MAX_DIM_PX,
            terraceStepHeightMeters = DEM_TERRACE_STEP_HEIGHT_M,
            minElevationStepMeters = DEM_MIN_ELEVATION_STEP_M,
        )
        val built = fogBridge.buildDemReliefV2(
            sampleLatLons = samples.sampleLatLons,
            sampleElevationsMeters = samples.sampleElevationsMeters,
            options = options,
        ) ?: return null
        if (built.status != TvFogStatus.OK || built.width <= 0 || built.height <= 0) return null

        val bitmap = createPremultipliedBitmap(
            width = built.width,
            height = built.height,
            straightRgba = built.rgbaPixels,
            pinDensityXhigh = false,
        ) ?: return null

        runCatching {
            val pngOk = writeAtomicPng(pngFile, bitmap)
            val contoursOk = pngOk && writeAtomicUtf8(contoursFile, built.contoursGeoJson)
            // INVARIANT: Commit dem_bounds_v3.meta strictly last after atomic rename of PNG + contours GeoJSON.
            if (contoursOk) {
                val metaText = String.format(
                    Locale.US,
                    "%s\n%.8f\n%.8f\n%.8f\n%.8f\n%d\n%d\n",
                    DEM_CACHE_VERSION,
                    built.minLat,
                    built.maxLat,
                    built.minLon,
                    built.maxLon,
                    hexSize,
                    hexMtime,
                )
                writeAtomicUtf8(metaFile, metaText)
            }
        }

        return DemReliefV2PackAssets(
            hillshadeBitmap = bitmap,
            terracesGeoJson = EMPTY_FEATURE_COLLECTION_JSON,
            contoursGeoJson = built.contoursGeoJson,
            minLat = built.minLat,
            maxLat = built.maxLat,
            minLon = built.minLon,
            maxLon = built.maxLon,
        ).also { created ->
            synchronized(demMemoryCacheLock) {
                demMemoryCache[memKey] = created
            }
        }
    }

    suspend fun applyDemReliefToStyleWithCrossfade(
        style: Style,
        assets: DemReliefV2PackAssets?,
        showRelief: Boolean,
        theme: TvTheme,
    ) {
        applyMultiPackDemReliefToStyleWithCrossfade(
            style = style,
            assetsList = listOfNotNull(assets),
            showRelief = showRelief,
            theme = theme,
        )
    }

    suspend fun applyMultiPackDemReliefToStyleWithCrossfade(
        style: Style,
        assetsList: List<DemReliefV2PackAssets>,
        showRelief: Boolean,
        theme: TvTheme,
    ) {
        val isSunlightHud = theme.mode == TvThemeMode.SunlightHud
        val validAssets = assetsList.filter { !it.hillshadeBitmap.isRecycled }.take(MAX_ACTIVE_DEM_SLOTS)
        val active = showRelief && !isSunlightHud && validAssets.isNotEmpty()
        if (!active) {
            val hasVisibleDem = !isSunlightHud && (
                style.getLayer(LAYER_DEM_HILLSHADE_ID) != null ||
                    style.getLayer(LAYER_DEM_HILLSHADE_SECONDARY_ID) != null ||
                    style.getLayer(LAYER_DEM_CONTOURS_LINE_ID) != null
                )
            if (hasVisibleDem) {
                fadeOutDemReliefOpacity(style)
                // Cancellation-safe: a rapid OFF -> ON toggle cancels this LaunchedEffect before removing layers.
                delay(DEM_CROSSFADE_MS)
            }
            applyMultiPackDemReliefToStyle(
                style = style,
                assetsList = emptyList(),
                showRelief = false,
                theme = theme,
            )
            return
        }

        applyMultiPackDemReliefToStyle(
            style = style,
            assetsList = validAssets,
            showRelief = true,
            theme = theme,
        )
    }

    internal fun fadeOutDemReliefOpacity(style: Style) {
        val transition = TransitionOptions(DEM_CROSSFADE_MS, 0L)
        (style.getLayer(LAYER_DEM_HILLSHADE_ID) as? RasterLayer)?.apply {
            setRasterOpacityTransition(transition)
            setProperties(PropertyFactory.rasterOpacity(0f))
        }
        (style.getLayer(LAYER_DEM_HILLSHADE_SECONDARY_ID) as? RasterLayer)?.apply {
            setRasterOpacityTransition(transition)
            setProperties(PropertyFactory.rasterOpacity(0f))
        }
        (style.getLayer(LAYER_DEM_CONTOURS_LINE_ID) as? LineLayer)?.apply {
            setLineOpacityTransition(transition)
            setProperties(PropertyFactory.lineOpacity(0f))
        }
        (style.getLayer(LAYER_DEM_CONTOURS_LABEL_ID) as? SymbolLayer)?.apply {
            setTextOpacityTransition(transition)
            setProperties(PropertyFactory.textOpacity(0f))
        }
    }

    fun applyDemReliefToStyle(
        style: Style,
        assets: DemReliefV2PackAssets?,
        showRelief: Boolean,
        theme: TvTheme,
    ) {
        applyMultiPackDemReliefToStyle(
            style = style,
            assetsList = listOfNotNull(assets),
            showRelief = showRelief,
            theme = theme,
        )
    }

    fun applyMultiPackDemReliefToStyle(
        style: Style,
        assetsList: List<DemReliefV2PackAssets>,
        showRelief: Boolean,
        theme: TvTheme,
    ) {
        val isSunlightHud = theme.mode == TvThemeMode.SunlightHud
        val validAssets = assetsList.filter { !it.hillshadeBitmap.isRecycled }.take(MAX_ACTIVE_DEM_SLOTS)
        val active = showRelief && !isSunlightHud && validAssets.isNotEmpty()
        val visProp = PropertyFactory.visibility(if (active) Property.VISIBLE else Property.NONE)
        val slotSpecs = listOf(
            SOURCE_DEM_HILLSHADE_ID to LAYER_DEM_HILLSHADE_ID,
            SOURCE_DEM_HILLSHADE_SECONDARY_ID to LAYER_DEM_HILLSHADE_SECONDARY_ID,
        )
        for ((srcId, layerId) in slotSpecs) {
            runCatching { style.removeLayer(layerId) }
            runCatching { style.removeSource(srcId) }
        }
        if (!active) {
            style.getSourceAs<GeoJsonSource>(SOURCE_DEM_CONTOURS_ID)?.setGeoJson(EMPTY_FEATURE_COLLECTION_JSON)
            style.getLayer(LAYER_DEM_CONTOURS_LINE_ID)?.setProperties(visProp)
            style.getLayer(LAYER_DEM_CONTOURS_LABEL_ID)?.setProperties(visProp)
            return
        }

        val transition = TransitionOptions(DEM_CROSSFADE_MS, 0L)
        validAssets.forEachIndexed { idx, data ->
            val (srcId, layerId) = slotSpecs[idx]
            val quad = LatLngQuad(
                LatLng(data.maxLat, data.minLon),
                LatLng(data.maxLat, data.maxLon),
                LatLng(data.minLat, data.maxLon),
                LatLng(data.minLat, data.minLon),
            )
            runCatching {
                style.addSource(ImageSource(srcId, quad, data.hillshadeBitmap))
                val rasterLayer = RasterLayer(layerId, srcId).withProperties(
                    PropertyFactory.rasterOpacity(DEM_RASTER_OPACITY),
                    PropertyFactory.rasterFadeDuration(DEM_CROSSFADE_MS.toFloat()),
                    PropertyFactory.rasterResampling(Property.RASTER_RESAMPLING_LINEAR),
                )
                rasterLayer.minZoom = DEM_HILLSHADE_MIN_ZOOM
                rasterLayer.setRasterOpacityTransition(transition)
                when {
                    style.getLayer(LAYER_DEM_CONTOURS_LINE_ID) != null ->
                        style.addLayerBelow(rasterLayer, LAYER_DEM_CONTOURS_LINE_ID)
                    style.getLayer("waterways") != null ->
                        style.addLayerBelow(rasterLayer, "waterways")
                    else -> style.addLayer(rasterLayer)
                }
            }
        }
        val mergedContours = if (validAssets.size == 1) {
            validAssets[0].contoursGeoJson
        } else {
            mergeDemContourFeatureCollections(validAssets.map { it.contoursGeoJson })
        }
        style.getSourceAs<GeoJsonSource>(SOURCE_DEM_CONTOURS_ID)?.setGeoJson(mergedContours)
        val contourOpExpr = buildDemContourOpacityExpressionJson(theme)
        (style.getLayer(LAYER_DEM_CONTOURS_LINE_ID) as? LineLayer)?.apply {
            setLineOpacityTransition(transition)
            setProperties(
                visProp,
                PropertyFactory.lineOpacity(Expression.raw(contourOpExpr)),
            )
        }
        (style.getLayer(LAYER_DEM_CONTOURS_LABEL_ID) as? SymbolLayer)?.apply {
            setTextOpacityTransition(transition)
            setProperties(visProp, PropertyFactory.textOpacity(DEM_CONTOURS_LABEL_OPACITY))
        }
    }

    internal fun hasValidPngSignature(file: File): Boolean {
        if (!file.isFile || file.length() < PNG_SIGNATURE.size.toLong()) return false
        val header = ByteArray(PNG_SIGNATURE.size)
        return runCatching {
            FileInputStream(file).use { input ->
                var total = 0
                while (total < header.size) {
                    val read = input.read(header, total, header.size - total)
                    if (read <= 0) return false
                    total += read
                }
            }
            header.contentEquals(PNG_SIGNATURE)
        }.getOrDefault(false)
    }

    internal fun validateCachedDemV3Files(
        pngFile: File,
        contoursFile: File,
        metaFile: File,
        expectedHexSize: Long,
        expectedHexMtime: Long,
    ): CachedDemMetadata? {
        if (!pngFile.isFile || !contoursFile.isFile || !metaFile.isFile) {
            return null
        }
        if (pngFile.length() <= 0L || contoursFile.length() <= 0L || metaFile.length() <= 0L) {
            return null
        }
        if (!hasValidPngSignature(pngFile)) {
            return null
        }
        return runCatching {
            val lines = metaFile.readLines(Charsets.UTF_8)
            if (lines.size < 7) return null
            if (lines[0].trim() != DEM_CACHE_VERSION) return null
            val minLat = lines[1].toDouble()
            val maxLat = lines[2].toDouble()
            val minLon = lines[3].toDouble()
            val maxLon = lines[4].toDouble()
            val cachedSize = lines[5].toLong()
            val cachedMtime = lines[6].toLong()
            if (cachedSize != expectedHexSize || cachedMtime != expectedHexMtime) return null
            if (!minLat.isFinite() || !maxLat.isFinite() || !minLon.isFinite() || !maxLon.isFinite() ||
                minLat >= maxLat || minLon >= maxLon
            ) {
                return null
            }
            CachedDemMetadata(
                minLat = minLat,
                maxLat = maxLat,
                minLon = minLon,
                maxLon = maxLon,
            )
        }.getOrNull()
    }

    private fun readCachedDemReliefV3(
        pngFile: File,
        contoursFile: File,
        metaFile: File,
        expectedHexSize: Long,
        expectedHexMtime: Long,
    ): DemReliefV2PackAssets? {
        val meta = validateCachedDemV3Files(
            pngFile = pngFile,
            contoursFile = contoursFile,
            metaFile = metaFile,
            expectedHexSize = expectedHexSize,
            expectedHexMtime = expectedHexMtime,
        ) ?: return null
        return runCatching {
            val bitmap = BitmapFactory.decodeFile(pngFile.absolutePath) ?: return null
            val contours = contoursFile.readText(Charsets.UTF_8)
            if (contours.isBlank()) return null
            DemReliefV2PackAssets(
                hillshadeBitmap = bitmap,
                terracesGeoJson = EMPTY_FEATURE_COLLECTION_JSON,
                contoursGeoJson = contours,
                minLat = meta.minLat,
                maxLat = meta.maxLat,
                minLon = meta.minLon,
                maxLon = meta.maxLon,
            )
        }.getOrNull()
    }

    private fun writeAtomicBytes(target: File, writer: (File) -> Boolean): Boolean {
        val dir = target.parentFile ?: return false
        val tmp = File.createTempFile("dem_", ".tmp", dir)
        return try {
            if (!writer(tmp) || tmp.length() <= 0L) {
                tmp.delete()
                return false
            }
            if (tmp.renameTo(target)) {
                true
            } else if (target.exists() && target.delete() && tmp.renameTo(target)) {
                true
            } else {
                tmp.delete()
                false
            }
        } catch (_: Throwable) {
            tmp.delete()
            false
        }
    }

    internal fun writeAtomicPng(target: File, bitmap: Bitmap): Boolean = writeAtomicBytes(target) { tmp ->
        FileOutputStream(tmp).use { out ->
            val ok = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.flush()
            runCatching { out.fd.sync() }
            ok
        }
    }

    internal fun writeAtomicUtf8(target: File, content: String): Boolean = writeAtomicBytes(target) { tmp ->
        FileOutputStream(tmp).use { out ->
            out.write(content.toByteArray(Charsets.UTF_8))
            out.flush()
            runCatching { out.fd.sync() }
            true
        }
    }

    private fun interpolateLinearStops(stops: List<Pair<Double, Double>>, x: Double): Double {
        if (stops.isEmpty()) return 0.0
        if (x <= stops.first().first) return stops.first().second
        if (x >= stops.last().first) return stops.last().second
        for (i in 0 until stops.lastIndex) {
            val (x0, y0) = stops[i]
            val (x1, y1) = stops[i + 1]
            if (x <= x1) {
                val span = x1 - x0
                if (span <= 0.0) return y1
                val t = (x - x0) / span
                return y0 + (y1 - y0) * t
            }
        }
        return stops.last().second
    }

    private fun formatMeters(value: Double): String = String.format(Locale.US, "%.4f", value)

    private fun formatZoomStop(zoom: Double): String =
        if (zoom == zoom.toInt().toDouble()) zoom.toInt().toString() else String.format(Locale.US, "%.1f", zoom)
}
