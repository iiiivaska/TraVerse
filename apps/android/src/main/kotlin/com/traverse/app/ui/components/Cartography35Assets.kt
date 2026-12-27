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
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.designsystem.generated.TvVisualPreset
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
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

internal object Cartography35Assets {
    const val IMAGE_FOG_GROUND_SHADOW_704: String = "fog-ground-shadow-704"
    const val IMAGE_FOG_CLOUD_MACRO_512: String = "fog-cloud-macro-512"
    const val IMAGE_FOG_CLOUD_CROWN_704: String = "fog-cloud-crown-704"
    const val IMAGE_FOG_CLOUD_MICRO_256: String = "fog-cloud-micro-256"
    const val IMAGE_BOTANICAL_STIPPLE_64: String = "botanical-stipple-64"

    const val LAYER_FOG_CLOUD_MACRO_ID: String = "fog-cloud-macro"
    const val LAYER_FOG_CLOUD_CROWN_ID: String = "fog-cloud-crown"
    const val LAYER_FOG_CLOUD_MICRO_ID: String = "fog-cloud-micro"
    const val LAYER_FOG_FRONTIER_MIST_OUTER_ID: String = "fog-frontier-mist-outer"

    const val SOURCE_DEM_HILLSHADE_ID: String = "dem-hillshade"
    const val LAYER_DEM_HILLSHADE_ID: String = "dem-hillshade-raster"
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

    const val ALTITUDE_ZOOM_CURVE_EXPONENT: Double = 1.75
    const val ALTITUDE_BASE_RATIO: Double = 0.996
    const val CROWN_THICKNESS_FRACTION: Double = 0.52
    val ALTITUDE_ZOOM_SCALES: List<Pair<Int, Double>> = listOf(
        9 to 13.5,
        11 to 3.8,
        13 to 1.0,
        15 to 0.30,
        17 to 0.11,
    )

    const val MAX_3D_CAMERA_PITCH_DEG: Double = 55.0
    const val TARGET_3D_CAMERA_PITCH_DEG: Double = 50.0
    const val HORIZON_MIST_START_TILT_DEG: Float = 25.0f
    const val HORIZON_MIST_SPAN_TILT_DEG: Float = 25.0f
    const val PATTERN_PINNED_DENSITY_DPI: Int = DisplayMetrics.DENSITY_XHIGH

    private const val DEM_MAX_DIMENSION_PX: Int = 768
    private const val DEM_MINOR_STEP_M: Int = 10
    private const val DEM_MAJOR_STEP_M: Int = 20
    private const val DEM_TERRACE_BANDS: Int = 6
    private const val DEM_TERRACE_MAX_DIM_PX: Int = 512
    private const val DEM_TERRACE_STEP_HEIGHT_M: Float = 1.6f
    private const val DEM_MIN_ELEVATION_STEP_M: Float = 8.0f

    private const val EMPTY_FEATURE_COLLECTION_JSON: String =
        """{"type":"FeatureCollection","features":[]}"""

    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    private val patternCache = ConcurrentHashMap<String, Cartography35PatternSet>()
    private val patternMutexes = ConcurrentHashMap<String, Mutex>()
    private val demPackMutexes = ConcurrentHashMap<String, Mutex>()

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

    fun buildExtrusionAltitudeExpressionJson(z13HeightMeters: Double, ratio: Double = 1.0): String {
        val clamped = z13HeightMeters.coerceAtLeast(0.0)
        if (clamped <= 0.0 || ratio <= 0.0) return "0.0"
        val stops = ALTITUDE_ZOOM_SCALES.joinToString(",") { (zoom, scale) ->
            "$zoom,${String.format(Locale.US, "%.4f", clamped * scale * ratio)}"
        }
        return """["interpolate",["exponential",$ALTITUDE_ZOOM_CURVE_EXPONENT],["zoom"],$stops]"""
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
                loadOrBuildDemReliefV2Locked(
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

    private fun loadOrBuildDemReliefV2Locked(
        packDir: File,
        packId: String,
        theme: TvTheme,
        demProvider: RegionPackDemProvider?,
        recordingBridge: NativeRecordingBridge,
        fogBridge: NativeFogPrepBridge,
    ): DemReliefV2PackAssets? {
        val hexIndexFile = File(packDir, RegionPackDemProvider.HEX_INDEX_FILENAME)
        if (!hexIndexFile.isFile || hexIndexFile.length() <= 0L) return null

        val presetKey = resolvePresetCacheKey(theme)
        val hexSize = hexIndexFile.length()
        val hexMtime = hexIndexFile.lastModified()
        val pngFile = File(packDir, "dem_relief_v2_$presetKey.png")
        val terracesFile = File(packDir, "dem_terraces_v2.geojson")
        val contoursFile = File(packDir, "dem_contours_v2.geojson")
        val metaFile = File(packDir, "dem_bounds_v2.meta")

        readCachedDemRelief(pngFile, terracesFile, contoursFile, metaFile, hexSize, hexMtime)?.let {
            return it
        }

        val samples = demProvider?.extractDemSamplesForPack(packId)
            ?: RegionPackDemProvider(packDir, recordingBridge).extractDemSamplesFromPackDir(packDir)
            ?: return null

        val options = NativeDemReliefV2Options(
            minLat = samples.minLat,
            maxLat = samples.maxLat,
            minLon = samples.minLon,
            maxLon = samples.maxLon,
            maxDimensionPx = DEM_MAX_DIMENSION_PX,
            minorStepMeters = DEM_MINOR_STEP_M,
            majorStepMeters = DEM_MAJOR_STEP_M,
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
            val terracesOk = pngOk && writeAtomicUtf8(terracesFile, built.terracesGeoJson)
            val contoursOk = terracesOk && writeAtomicUtf8(contoursFile, built.contoursGeoJson)
            // INVARIANT: Commit dem_bounds_v2.meta strictly last after atomic rename of PNG + both GeoJSON files.
            if (contoursOk) {
                val metaText = String.format(
                    Locale.US,
                    "%.8f\n%.8f\n%.8f\n%.8f\n%d\n%d\n",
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
            terracesGeoJson = built.terracesGeoJson,
            contoursGeoJson = built.contoursGeoJson,
            minLat = built.minLat,
            maxLat = built.maxLat,
            minLon = built.minLon,
            maxLon = built.maxLon,
        )
    }

    suspend fun applyDemReliefToStyleWithCrossfade(
        style: Style,
        assets: DemReliefV2PackAssets?,
        showRelief: Boolean,
        isSunlightHud: Boolean,
    ) {
        val active = showRelief && !isSunlightHud && assets != null && !assets.hillshadeBitmap.isRecycled
        if (!active) {
            val hasVisibleDem = !isSunlightHud && (
                style.getLayer(LAYER_DEM_HILLSHADE_ID) != null ||
                    style.getLayer(LAYER_DEM_TERRACES_ID) != null ||
                    style.getLayer(LAYER_DEM_CONTOURS_LINE_ID) != null
                )
            if (hasVisibleDem) {
                fadeOutDemReliefOpacity(style)
                // Cancellation-safe: a rapid OFF -> ON toggle cancels this LaunchedEffect before removing layers.
                delay(DEM_CROSSFADE_MS)
            }
            applyDemReliefToStyle(
                style = style,
                assets = null,
                showRelief = false,
                isSunlightHud = isSunlightHud,
            )
            return
        }

        applyDemReliefToStyle(
            style = style,
            assets = assets,
            showRelief = true,
            isSunlightHud = false,
        )
    }

    internal fun fadeOutDemReliefOpacity(style: Style) {
        val transition = TransitionOptions(DEM_CROSSFADE_MS, 0L)
        (style.getLayer(LAYER_DEM_HILLSHADE_ID) as? RasterLayer)?.apply {
            setRasterOpacityTransition(transition)
            setProperties(PropertyFactory.rasterOpacity(0f))
        }
        (style.getLayer(LAYER_DEM_TERRACES_ID) as? FillExtrusionLayer)?.apply {
            setFillExtrusionOpacityTransition(transition)
            setProperties(PropertyFactory.fillExtrusionOpacity(0f))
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
        isSunlightHud: Boolean,
    ) {
        val active = showRelief && !isSunlightHud && assets != null && !assets.hillshadeBitmap.isRecycled
        val visProp = PropertyFactory.visibility(if (active) Property.VISIBLE else Property.NONE)
        if (!active) {
            runCatching { style.removeLayer(LAYER_DEM_HILLSHADE_ID) }
            runCatching { style.removeSource(SOURCE_DEM_HILLSHADE_ID) }
            style.getSourceAs<GeoJsonSource>(SOURCE_DEM_TERRACES_ID)?.setGeoJson(EMPTY_FEATURE_COLLECTION_JSON)
            style.getSourceAs<GeoJsonSource>(SOURCE_DEM_CONTOURS_ID)?.setGeoJson(EMPTY_FEATURE_COLLECTION_JSON)
            style.getLayer(LAYER_DEM_TERRACES_ID)?.setProperties(visProp)
            style.getLayer(LAYER_DEM_CONTOURS_LINE_ID)?.setProperties(visProp)
            style.getLayer(LAYER_DEM_CONTOURS_LABEL_ID)?.setProperties(visProp)
            return
        }

        val data = assets!!
        val quad = LatLngQuad(
            LatLng(data.maxLat, data.minLon),
            LatLng(data.maxLat, data.maxLon),
            LatLng(data.minLat, data.maxLon),
            LatLng(data.minLat, data.minLon),
        )
        val transition = TransitionOptions(DEM_CROSSFADE_MS, 0L)
        val existingHillshade = style.getLayer(LAYER_DEM_HILLSHADE_ID) as? RasterLayer
        if (existingHillshade != null) {
            existingHillshade.setRasterOpacityTransition(transition)
            existingHillshade.setProperties(
                PropertyFactory.visibility(Property.VISIBLE),
                PropertyFactory.rasterOpacity(0.88f),
            )
        } else {
            runCatching { style.removeSource(SOURCE_DEM_HILLSHADE_ID) }
            runCatching {
                style.addSource(ImageSource(SOURCE_DEM_HILLSHADE_ID, quad, data.hillshadeBitmap))
                val rasterLayer = RasterLayer(LAYER_DEM_HILLSHADE_ID, SOURCE_DEM_HILLSHADE_ID).withProperties(
                    PropertyFactory.rasterOpacity(0.88f),
                    PropertyFactory.rasterFadeDuration(DEM_CROSSFADE_MS.toFloat()),
                    PropertyFactory.rasterResampling(Property.RASTER_RESAMPLING_LINEAR),
                )
                rasterLayer.setRasterOpacityTransition(transition)
                if (style.getLayer(LAYER_DEM_TERRACES_ID) != null) {
                    style.addLayerBelow(rasterLayer, LAYER_DEM_TERRACES_ID)
                } else {
                    style.addLayer(rasterLayer)
                }
            }
        }
        style.getSourceAs<GeoJsonSource>(SOURCE_DEM_TERRACES_ID)?.setGeoJson(data.terracesGeoJson)
        style.getSourceAs<GeoJsonSource>(SOURCE_DEM_CONTOURS_ID)?.setGeoJson(data.contoursGeoJson)
        (style.getLayer(LAYER_DEM_TERRACES_ID) as? FillExtrusionLayer)?.apply {
            setFillExtrusionOpacityTransition(transition)
            setProperties(
                visProp,
                PropertyFactory.fillExtrusionOpacity(
                    Expression.raw("""["interpolate",["linear"],["zoom"],10.5,0.0,11.5,0.28,14.5,0.18,15.5,0.0]"""),
                ),
            )
        }
        (style.getLayer(LAYER_DEM_CONTOURS_LINE_ID) as? LineLayer)?.apply {
            setLineOpacityTransition(transition)
            setProperties(
                visProp,
                PropertyFactory.lineOpacity(
                    Expression.raw("""["case",["==",["get","major"],1],0.52,0.28]"""),
                ),
            )
        }
        (style.getLayer(LAYER_DEM_CONTOURS_LABEL_ID) as? SymbolLayer)?.apply {
            setTextOpacityTransition(transition)
            setProperties(visProp, PropertyFactory.textOpacity(0.82f))
        }
    }

    const val DEM_CROSSFADE_MS: Long = 240L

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

    internal fun validateCachedDemFiles(
        pngFile: File,
        terracesFile: File,
        contoursFile: File,
        metaFile: File,
        expectedHexSize: Long,
        expectedHexMtime: Long,
    ): CachedDemMetadata? {
        if (!pngFile.isFile || !terracesFile.isFile || !contoursFile.isFile || !metaFile.isFile) {
            return null
        }
        if (pngFile.length() <= 0L || terracesFile.length() <= 0L || contoursFile.length() <= 0L || metaFile.length() <= 0L) {
            return null
        }
        if (!hasValidPngSignature(pngFile)) {
            return null
        }
        return runCatching {
            val lines = metaFile.readLines(Charsets.UTF_8)
            if (lines.size < 6) return null
            val minLat = lines[0].toDouble()
            val maxLat = lines[1].toDouble()
            val minLon = lines[2].toDouble()
            val maxLon = lines[3].toDouble()
            val cachedSize = lines[4].toLong()
            val cachedMtime = lines[5].toLong()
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

    private fun readCachedDemRelief(
        pngFile: File,
        terracesFile: File,
        contoursFile: File,
        metaFile: File,
        expectedHexSize: Long,
        expectedHexMtime: Long,
    ): DemReliefV2PackAssets? {
        val meta = validateCachedDemFiles(
            pngFile = pngFile,
            terracesFile = terracesFile,
            contoursFile = contoursFile,
            metaFile = metaFile,
            expectedHexSize = expectedHexSize,
            expectedHexMtime = expectedHexMtime,
        ) ?: return null
        return runCatching {
            val bitmap = BitmapFactory.decodeFile(pngFile.absolutePath) ?: return null
            val terraces = terracesFile.readText(Charsets.UTF_8)
            val contours = contoursFile.readText(Charsets.UTF_8)
            if (terraces.isBlank() || contours.isBlank()) return null
            DemReliefV2PackAssets(
                hillshadeBitmap = bitmap,
                terracesGeoJson = terraces,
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
}
