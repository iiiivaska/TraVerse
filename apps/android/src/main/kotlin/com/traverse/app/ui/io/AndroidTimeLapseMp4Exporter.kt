package com.traverse.app.ui.io

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.compose.ui.graphics.toArgb
import com.traverse.adapters.nativebridge.GazetteerIndexPort
import com.traverse.adapters.nativebridge.NativeBatchFogCellsResolved
import com.traverse.adapters.nativebridge.NativeFogPrepBridge
import com.traverse.adapters.nativebridge.NativeFogPrivacyCircle
import com.traverse.adapters.nativebridge.NativeFogUnionBridge
import com.traverse.adapters.nativebridge.NativeFogUnionEngine
import com.traverse.adapters.nativebridge.NativeFogUnionQuery
import com.traverse.adapters.nativebridge.NativeRecordingBridge
import com.traverse.adapters.nativebridge.TvFogRingKind
import com.traverse.adapters.nativebridge.TvFogStatus
import com.traverse.adapters.nativebridge.TvFogUnionLod
import com.traverse.adapters.nativebridge.TvFogUnionStyle
import com.traverse.adapters.nativebridge.TvRecStatus
import com.traverse.app.di.OverviewBasemapExtractor
import com.traverse.app.di.RegionPackCatalogBBox
import com.traverse.app.di.TraVerseWorldMapLibreBootstrap
import com.traverse.app.di.WorldMountedPacksSnapshot
import com.traverse.app.ui.components.Cartography35Assets
import com.traverse.app.ui.components.SparseFogUnionBuilder
import com.traverse.app.ui.components.offlineStyle
import com.traverse.app.ui.components.offlineWorldStyle
import com.traverse.app.ui.flows.AtlasTimeLapseUiFormatter
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.domain.search.GazetteerEntry
import com.traverse.domain.search.GazetteerKind
import com.traverse.domain.ports.ClipCircle
import com.traverse.domain.timelapse.TimeLapseVideoExportPlan
import com.traverse.domain.timelapse.TimeLapseVideoFrameSpec
import com.traverse.domain.timelapse.TimeLapseVideoResolution
import com.traverse.domain.timelapse.WebMercatorCameraFrame
import com.traverse.domain.timelapse.WebMercatorFrameProjector
import com.traverse.presentation.timelapse.TimeLapseVideoExporterPort
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshotter

internal data class TimeLapseLabelItem(
    val nameRu: String,
    val latDeg: Double,
    val lonDeg: Double,
    val isMajorCity: Boolean,
) {
    // INVARIANT: ADR-006 §5.2 — never dump place coordinates to logs.
    override fun toString(): String = "TimeLapseLabelItem(<redacted>)"
}

internal data class TimeLapsePrivacyCirclePx(
    val centerX: Float,
    val centerY: Float,
    val radiusPx: Float,
)

/**
 * ADR-003 §2.5 wide-zoom privacy protection for 9:16 MP4 Time-Lapse export:
 * 1) Pads native `fog_union` privacy circles by the active H3 LOD circumradius (RES7 ~1.45 km -> 1.6 km,
 *    RES8 ~540 m -> 600 m, RES10 ~76 m -> 100 m) so coarse parent hexes never bleed across a Privacy Zone.
 * 2) Provides exact post-LOD Web-Mercator pixel circles & spherical coordinate containment across z3..z18
 *    to subtract privacy circles from revealed holes, frontier strokes, and active-ride beacons.
 */
internal object TimeLapsePrivacyMaskGeometry {
    const val RES7_ZOOM_THRESHOLD: Double = 8.5
    const val RES8_ZOOM_THRESHOLD: Double = 11.0
    const val RES7_LOD_PADDING_METERS: Double = 1_600.0
    const val RES8_LOD_PADDING_METERS: Double = 600.0
    const val RES10_LOD_PADDING_METERS: Double = 100.0
    private const val EARTH_RADIUS_METERS: Double = 6_371_008.8
    private const val METERS_PER_DEGREE_LAT: Double = 111_132.954

    fun lodPaddingMetersForZoom(zoom: Double): Double = when {
        zoom < RES7_ZOOM_THRESHOLD -> RES7_LOD_PADDING_METERS
        zoom < RES8_ZOOM_THRESHOLD -> RES8_LOD_PADDING_METERS
        else -> RES10_LOD_PADDING_METERS
    }

    fun buildLodPaddedNativeCircles(
        circles: List<ClipCircle>,
        zoom: Double,
    ): List<NativeFogPrivacyCircle> {
        if (circles.isEmpty()) return emptyList()
        val lodPadMeters = lodPaddingMetersForZoom(zoom)
        return circles
            .filter { it.radiusMeters.isFinite() && it.radiusMeters > 0.0 }
            .take(NativeFogUnionEngine.MAX_PRIVACY_CIRCLES)
            .map { c ->
                NativeFogPrivacyCircle(
                    effectiveLatDeg = c.centerLatDeg,
                    effectiveLonDeg = c.centerLonDeg,
                    effectiveRadiusMeters = c.radiusMeters + lodPadMeters,
                )
            }
    }

    fun projectCirclesToPixels(
        cameraFrame: WebMercatorCameraFrame,
        circles: List<ClipCircle>,
    ): List<TimeLapsePrivacyCirclePx> {
        if (circles.isEmpty()) return emptyList()
        val result = ArrayList<TimeLapsePrivacyCirclePx>(circles.size)
        for (c in circles) {
            if (!c.radiusMeters.isFinite() || c.radiusMeters <= 0.0) continue
            val centerPx = cameraFrame.project(c.centerLatDeg, c.centerLonDeg)
            val dLat = c.radiusMeters / METERS_PER_DEGREE_LAT
            val northLat = (c.centerLatDeg + dLat).coerceIn(-85.0, 85.0)
            val northPx = cameraFrame.project(northLat, c.centerLonDeg)
            val radiusPx = hypot(northPx.x - centerPx.x, northPx.y - centerPx.y)
                .toFloat()
                .coerceAtLeast(1f)
            result.add(
                TimeLapsePrivacyCirclePx(
                    centerX = centerPx.x.toFloat(),
                    centerY = centerPx.y.toFloat(),
                    radiusPx = radiusPx,
                ),
            )
        }
        return result
    }

    fun isCoordInsideAnyPrivacyCircle(
        latDeg: Double,
        lonDeg: Double,
        circles: List<ClipCircle>,
    ): Boolean {
        if (circles.isEmpty() || !latDeg.isFinite() || !lonDeg.isFinite()) return false
        for (c in circles) {
            if (!c.radiusMeters.isFinite() || c.radiusMeters <= 0.0) continue
            if (haversineMeters(latDeg, lonDeg, c.centerLatDeg, c.centerLonDeg) <= c.radiusMeters) {
                return true
            }
        }
        return false
    }

    fun isPixelInsideAnyPrivacyCircle(
        x: Double,
        y: Double,
        circlesPx: List<TimeLapsePrivacyCirclePx>,
    ): Boolean {
        for (c in circlesPx) {
            if (hypot(x - c.centerX, y - c.centerY) <= c.radiusPx) {
                return true
            }
        }
        return false
    }

    fun haversineMeters(lat1Deg: Double, lon1Deg: Double, lat2Deg: Double, lon2Deg: Double): Double {
        val dLat = Math.toRadians(lat2Deg - lat1Deg)
        val dLon = Math.toRadians(lon2Deg - lon1Deg)
        val rLat1 = Math.toRadians(lat1Deg)
        val rLat2 = Math.toRadians(lat2Deg)
        val sinLat = sin(dLat * 0.5)
        val sinLon = sin(dLon * 0.5)
        val a = (sinLat * sinLat + cos(rLat1) * cos(rLat2) * sinLon * sinLon).coerceIn(0.0, 1.0)
        return 2.0 * EARTH_RADIUS_METERS * asin(sqrt(a))
    }

    internal fun isPointInRing(x: Double, y: Double, ring: List<Pair<Double, Double>>): Boolean {
        if (ring.size < 3) return false
        var inside = false
        var j = ring.lastIndex
        for (i in ring.indices) {
            val xi = ring[i].first
            val yi = ring[i].second
            val xj = ring[j].first
            val yj = ring[j].second
            val intersects = ((yi > y) != (yj > y)) &&
                (x < (xj - xi) * (y - yi) / ((yj - yi).takeIf { abs(it) > 1e-12 } ?: 1e-12) + xi)
            if (intersects) inside = !inside
            j = i
        }
        return inside
    }
}

internal object TimeLapseVideoHudFormatter {
    const val FALLBACK_BADGE_RU: String = "Атлас открытий"
    const val CLEAN_OSM_ATTRIBUTION: String = "© OpenStreetMap"

    fun formatHeroMetricsRu(
        revealedHexCount: Int,
        cumulativeDistanceMeters: Double,
    ): String {
        val hexPhrase = AtlasTimeLapseUiFormatter.formatHexCountRu(revealedHexCount.coerceAtLeast(0))
        val km = if (cumulativeDistanceMeters.isFinite() && cumulativeDistanceMeters > 0.0) {
            cumulativeDistanceMeters / 1_000.0
        } else {
            0.0
        }
        val kmText = TraVerseUiProjector.formatDecimalCommaRu(km, 1)
        return "+$hexPhrase · $kmText км"
    }

    fun formatCityProgressRu(
        cityNameRu: String?,
        revealedHexCount: Int,
        cityPercentTenths: Int,
    ): String {
        val city = cityNameRu?.trim()?.takeIf { it.isNotEmpty() } ?: "Атлас"
        val pct = when {
            revealedHexCount > 0 && cityPercentTenths <= 0 -> "< 0,1%"
            else -> "${TraVerseUiProjector.formatDecimalCommaRu(cityPercentTenths / 10.0, 1)}%"
        }
        return "$city · открыто $pct"
    }

    fun formatEpochDateRu(epochMs: Long): String {
        if (epochMs <= 0L) return "Атлас"
        val fmt = SimpleDateFormat("LLLL yyyy", Locale("ru", "RU")).apply {
            timeZone = TimeZone.getDefault()
        }
        val raw = fmt.format(Date(epochMs)).trim()
        return raw.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale("ru", "RU")) else it.toString() }
    }

    fun formatOpeningPillRu(
        cityNameRu: String?,
        periodLabelRu: String?,
        firstEpochMs: Long,
    ): String {
        val city = cityNameRu?.trim()?.takeIf { it.isNotEmpty() } ?: "Атлас"
        val tail = periodLabelRu?.trim()?.takeIf { it.isNotEmpty() } ?: formatEpochDateRu(firstEpochMs)
        return "$city · $tail"
    }

    fun resolveFooterBadge(plan: TimeLapseVideoExportPlan): Pair<Boolean, String> =
        if (plan.hasActivePrivacyZone && !plan.privacyBadgeTextRu.isNullOrBlank()) {
            true to plan.privacyBadgeTextRu!!
        } else {
            false to FALLBACK_BADGE_RU
        }
}

/**
 * Hardware 9:16 H.264 MP4 Time-Lapse exporter using `EGL14` + `MediaCodec` + `MediaMuxer` (zero external libraries).
 *
 * Invariants:
 * - Razor-sharp 120-deg geometric H3 hex polygons (`TV_FOG_UNION_STYLE_SHARP_HEX`, `CHAIKIN = 0`).
 * - 1 single reused `Bitmap(W, H, ARGB_8888)` uploaded via `glTexSubImage2D` with deterministic
 *   `EGLExt.eglPresentationTimeANDROID(display, surface, frameIdx * 33_333_333L)` (NEVER `Surface.lockHardwareCanvas()`).
 * - Atomic temp lifecycle: writes `<cacheDir>/share/traverse-timelapse-<uuid>.mp4.tmp`, renames to `.mp4` after muxer stop,
 *   and guarantees `delete()` of `.mp4.tmp` on cancellation or error.
 */
class AndroidTimeLapseMp4Exporter(
    private val context: Context?,
    private val cacheDir: File,
    private val recordingBridge: NativeRecordingBridge,
    private val fogPrepBridge: NativeFogPrepBridge,
    private val fogUnionBridge: NativeFogUnionBridge?,
    private val gazetteerIndex: GazetteerIndexPort? = null,
    private val activePackDirProvider: () -> File? = { null },
    private val activePackBBoxProvider: () -> RegionPackCatalogBBox? = { null },
    private val worldSnapshotProvider: () -> WorldMountedPacksSnapshot = { WorldMountedPacksSnapshot() },
    private val activeThemeProvider: () -> TvTheme = { TvTheme.Alabaster },
    private val snapshotProvider: (suspend (WebMercatorCameraFrame, TvTheme) -> Bitmap?)? = null,
) : TimeLapseVideoExporterPort {

    override fun allocateTempOutputPath(plan: TimeLapseVideoExportPlan): String {
        val shareDir = File(cacheDir, SHARE_CACHE_SUBDIR).apply { mkdirs() }
        return File(shareDir, "traverse-timelapse-${UUID.randomUUID()}.mp4.tmp").absolutePath
    }

    override suspend fun cleanupTempFile(tempOutputPath: String) {
        withContext(NonCancellable + Dispatchers.IO) {
            runCatching { File(tempOutputPath).delete() }
        }
    }

    override suspend fun encodeVideo(
        plan: TimeLapseVideoExportPlan,
        tempOutputPath: String,
        onProgressPercent: (Int) -> Unit,
    ): String {
        withContext(Dispatchers.IO) {
            sweepStaleShareFiles(
                shareDir = File(cacheDir, SHARE_CACHE_SUBDIR),
                excludeFile = File(tempOutputPath),
            )
        }
        val negotiated = negotiateResolution(context, plan.resolution)
        return try {
            encodeWithResolution(
                plan = plan,
                targetResolution = negotiated,
                tempOutputPath = tempOutputPath,
                onProgressPercent = onProgressPercent,
            )
        } catch (cancelled: CancellationException) {
            cleanupTempFile(tempOutputPath)
            throw cancelled
        } catch (primaryErr: Throwable) {
            if (negotiated == TimeLapseVideoResolution.HD_1080P) {
                // Automatic step-down to 720x1280 @ 3.5 Mbps when hardware/emulator AVC codec rejects 1080x1920 portrait.
                cleanupTempFile(tempOutputPath)
                encodeWithResolution(
                    plan = plan,
                    targetResolution = TimeLapseVideoResolution.HD_720P,
                    tempOutputPath = tempOutputPath,
                    onProgressPercent = onProgressPercent,
                )
            } else {
                cleanupTempFile(tempOutputPath)
                throw primaryErr
            }
        }
    }

    private suspend fun encodeWithResolution(
        plan: TimeLapseVideoExportPlan,
        targetResolution: TimeLapseVideoResolution,
        tempOutputPath: String,
        onProgressPercent: (Int) -> Unit,
    ): String {
        val theme = activeThemeProvider()
        val effectiveCameraFrame = rescaleCameraFrameIfNeeded(plan.cameraFrame, targetResolution)
        val width = targetResolution.widthPx
        val height = targetResolution.heightPx

        currentCoroutineContext().ensureActive()
        onProgressPercent(2)

        // 1. Capture 1 clean 0-deg pitch, 0-deg bearing MapLibre base snapshot (fog OFF, puck OFF, logo/attribution OFF).
        val baseMapBitmap = runCatching {
            snapshotProvider?.invoke(effectiveCameraFrame, theme)
                ?: captureCleanBaseMapSnapshot(effectiveCameraFrame, theme)
        }.getOrNull()

        currentCoroutineContext().ensureActive()
        onProgressPercent(6)

        // 2. Load collision-culled macro district labels from gazetteer_v1.bin & cached volumetric cloud tile.
        val districtLabels = withContext(Dispatchers.IO) {
            loadMacroDistrictLabels(effectiveCameraFrame)
        }
        val cloudTileBitmap = if (theme.mode != TvThemeMode.SunlightHud) {
            runCatching {
                Cartography35Assets.getOrBuildPatternSetAsync(fogPrepBridge, theme).macroBitmap
            }.getOrNull()
        } else {
            null
        }

        // 3. Batch-resolve all surviving timeline cells in 1 single JNI call (0 per-frame JNI calls).
        val sortedHexes = plan.timeline.sortedHexes
        val allCellIds = LongArray(sortedHexes.size) { sortedHexes[it].hexId.raw }
        val resolvedBatch = withContext(Dispatchers.Default) {
            recordingBridge.cellsToFogInputsBatch(allCellIds)
        }

        val tempFile = File(tempOutputPath)
        tempFile.parentFile?.mkdirs()
        val finalPath = if (tempOutputPath.endsWith(".tmp")) {
            tempOutputPath.removeSuffix(".tmp")
        } else {
            "$tempOutputPath.mp4"
        }
        val finalFile = File(finalPath)

        // 4. Encode all 210 frames on a dedicated single-thread EGL dispatcher (strict EGL14 thread affinity)
        //    with 1 reused ARGB_8888 Bitmap -> EGL14 -> MediaCodec -> MediaMuxer.
        val eglDispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "traverse-mp4-egl").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        return try {
            withContext(eglDispatcher) {
                val reusableBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(reusableBitmap)
                val fogEngine = fogUnionBridge?.let { bridge ->
                    // INVARIANT: Cartography 3.5++ — strictly sharp 120-deg geometric H3 hex polygons (CHAIKIN = 0).
                    // INVARIANT: ADR-003 §2.5 — pad native privacy circles by active H3 LOD circumradius at wide zooms.
                    NativeFogUnionEngine(bridge = bridge, defaultStyle = TvFogUnionStyle.SHARP_HEX).apply {
                        val paddedCircles = TimeLapsePrivacyMaskGeometry.buildLodPaddedNativeCircles(
                            circles = plan.appliedPrivacyCircles,
                            zoom = effectiveCameraFrame.zoom,
                        )
                        if (paddedCircles.isNotEmpty()) {
                            setPrivacyCircles(paddedCircles)
                        }
                    }
                }
                val compositor = TimeLapseFrameCompositor(
                    width = width,
                    height = height,
                    safeTopPx = targetResolution.safeTopPx,
                    safeBottomPx = targetResolution.safeBottomPx,
                    safeSidePx = targetResolution.safeSidePx,
                    cameraFrame = effectiveCameraFrame,
                    theme = theme,
                    baseMapBitmap = baseMapBitmap,
                    cloudTileBitmap = cloudTileBitmap,
                    districtLabels = districtLabels,
                    resolvedBatch = resolvedBatch,
                    fogEngine = fogEngine,
                    privacyCircles = plan.appliedPrivacyCircles,
                )

                var encoder: MediaCodec? = null
                var inputSurface: Surface? = null
                var muxer: MediaMuxer? = null
                var eglSink: EglBitmapSurfaceSink? = null
                var muxerStarted = false
                var renamedSuccessfully = false

                try {
                    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                        setInteger(MediaFormat.KEY_BIT_RATE, targetResolution.bitrateBps)
                        setInteger(MediaFormat.KEY_FRAME_RATE, plan.fps)
                        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    }
                    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                    encoder = codec
                    codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    val surface = codec.createInputSurface()
                    inputSurface = surface
                    codec.start()

                    val sink = EglBitmapSurfaceSink(surface, width, height)
                    eglSink = sink
                    val mediaMuxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    muxer = mediaMuxer

                    val bufferInfo = MediaCodec.BufferInfo()
                    var videoTrackIndex = -1
                    val totalFrames = plan.frames.size.coerceAtLeast(1)

                    suspend fun drainEncoder(endOfStream: Boolean) {
                        if (endOfStream) {
                            codec.signalEndOfInputStream()
                        }
                        val timeoutUs = if (endOfStream) 10_000L else 0L
                        var eosReached = false
                        var spinGuard = 0
                        while (!eosReached && spinGuard < 2_000) {
                            currentCoroutineContext().ensureActive()
                            spinGuard++
                            val outputIndex = codec.dequeueOutputBuffer(bufferInfo, timeoutUs)
                            when {
                                outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                                    if (!endOfStream) break
                                }
                                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                    if (!muxerStarted) {
                                        videoTrackIndex = mediaMuxer.addTrack(codec.outputFormat)
                                        mediaMuxer.start()
                                        muxerStarted = true
                                    }
                                }
                                outputIndex >= 0 -> {
                                    val encodedData = codec.getOutputBuffer(outputIndex)
                                    if (encodedData != null) {
                                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                            bufferInfo.size = 0
                                        }
                                        if (bufferInfo.size > 0 && muxerStarted && videoTrackIndex >= 0) {
                                            encodedData.position(bufferInfo.offset)
                                            encodedData.limit(bufferInfo.offset + bufferInfo.size)
                                            mediaMuxer.writeSampleData(videoTrackIndex, encodedData, bufferInfo)
                                        }
                                    }
                                    codec.releaseOutputBuffer(outputIndex, false)
                                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                        eosReached = true
                                    }
                                }
                            }
                        }
                        if (endOfStream) {
                            check(eosReached) { "MediaCodec encoder did not reach BUFFER_FLAG_END_OF_STREAM" }
                        }
                    }

                    var lastReportedPct = 6
                    for (i in plan.frames.indices) {
                        currentCoroutineContext().ensureActive()
                        val frameSpec = plan.frames[i]
                        compositor.drawFrame(canvas, plan, frameSpec)
                        // INVARIANT: Deterministic presentation timestamp (frameIdx * 33_333_333L ns @ 30fps) via eglPresentationTimeANDROID.
                        val deterministicPtsNs = frameSpec.frameIndex.toLong() * FRAME_DURATION_NS_30FPS
                        sink.submitBitmapFrame(reusableBitmap, deterministicPtsNs)
                        drainEncoder(endOfStream = false)

                        val pct = (6 + ((i + 1) * 92) / totalFrames).coerceIn(6, 98)
                        if (pct > lastReportedPct) {
                            lastReportedPct = pct
                            onProgressPercent(pct)
                        }
                    }

                    currentCoroutineContext().ensureActive()
                    drainEncoder(endOfStream = true)

                    if (muxerStarted) {
                        mediaMuxer.stop()
                        muxerStarted = false
                    }
                    mediaMuxer.release()
                    muxer = null

                    if (!tempFile.isFile || tempFile.length() <= 0L) {
                        error("MP4 muxer produced an empty output file")
                    }
                    if (finalFile.exists()) {
                        finalFile.delete()
                    }
                    val renamed = tempFile.renameTo(finalFile)
                    if (!renamed) {
                        tempFile.copyTo(finalFile, overwrite = true)
                        tempFile.delete()
                    }
                    renamedSuccessfully = true
                    onProgressPercent(100)
                    finalFile.absolutePath
                } finally {
                    runCatching { eglSink?.release() }
                    runCatching { inputSurface?.release() }
                    runCatching { encoder?.stop() }
                    runCatching { encoder?.release() }
                    if (muxer != null) {
                        if (muxerStarted) {
                            runCatching { muxer?.stop() }
                        }
                        runCatching { muxer?.release() }
                    }
                    runCatching { fogEngine?.close() }
                    runCatching { reusableBitmap.recycle() }
                    runCatching { baseMapBitmap?.recycle() }
                    if (!renamedSuccessfully) {
                        runCatching { tempFile.delete() }
                    }
                }
            }
        } finally {
            runCatching { eglDispatcher.close() }
        }
    }

    private suspend fun captureCleanBaseMapSnapshot(
        cameraFrame: WebMercatorCameraFrame,
        theme: TvTheme,
    ): Bitmap? {
        val ctx = context ?: return null
        TraVerseWorldMapLibreBootstrap.install(ctx)
        val worldSnapshot = worldSnapshotProvider()
        val packDir = activePackDirProvider()
        val regionalTiles = packDir?.let { File(it, "basemap.pmtiles").takeIf(File::isFile) }
        val overviewTiles = OverviewBasemapExtractor.destinationFile(ctx.noBackupFilesDir)
            .takeIf { it.isFile && it.length() > 0L }
        if (worldSnapshot.mountedPacks.isEmpty() && regionalTiles == null && overviewTiles == null) return null

        val packBBox = activePackBBoxProvider()
        val cleanStyleJson = buildCleanBaseMapStyleJson(
            overviewTiles = overviewTiles,
            regionalTiles = regionalTiles?.takeIf { worldSnapshot.mountedPacks.isEmpty() },
            packBBox = packBBox,
            theme = theme,
            worldTileGeneration = worldSnapshot.generation,
            installedPackBBoxes = worldSnapshot.bboxes,
        )

        return withTimeoutOrNull(SNAPSHOT_TIMEOUT_MS) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<Bitmap?> { cont ->
                    // INVARIANT: Use withStyleJson (never withStyleBuilder+withImage) to avoid MapLibre MapSnapshotter
                    // nativeAddImages crash inside nativeInitialize, and disable built-in logo & attribution.
                    val options = MapSnapshotter.Options(cameraFrame.widthPx, cameraFrame.heightPx)
                        .withPixelRatio(1f)
                        .withLogo(false)
                        .withAttribution(false)
                        .withStyleJson(cleanStyleJson)
                        .withCameraPosition(
                            CameraPosition.Builder()
                                .target(LatLng(cameraFrame.centerLatDeg, cameraFrame.centerLonDeg))
                                .zoom(cameraFrame.zoom)
                                .tilt(0.0)
                                .bearing(0.0)
                                .build(),
                        )
                    val snapshotter = MapSnapshotter(ctx, options)
                    cont.invokeOnCancellation {
                        // INVARIANT: MapLibre MapSnapshotter.cancel() requires the main looper thread.
                        if (Looper.myLooper() == Looper.getMainLooper()) {
                            runCatching { snapshotter.cancel() }
                        } else {
                            Handler(Looper.getMainLooper()).post {
                                runCatching { snapshotter.cancel() }
                            }
                        }
                    }
                    snapshotter.start(
                        { snapshot ->
                            val copied = runCatching {
                                snapshot.bitmap.copy(Bitmap.Config.ARGB_8888, false)
                            }.getOrNull()
                            if (cont.isActive) cont.resume(copied)
                        },
                        { _ ->
                            if (cont.isActive) cont.resume(null)
                        },
                    )
                }
            }
        }
    }

    private suspend fun loadMacroDistrictLabels(cameraFrame: WebMercatorCameraFrame): List<TimeLapseLabelItem> {
        val index = gazetteerIndex ?: return emptyList()
        val packDir = activePackDirProvider() ?: return emptyList()
        val entries: List<GazetteerEntry> = runCatching {
            index.loadEntries(packDir.absolutePath)
        }.getOrDefault(emptyList())
        if (entries.isEmpty()) return emptyList()

        val candidates = entries
            .asSequence()
            .filter { entry ->
                (entry.kind == GazetteerKind.PLACE_CITY || entry.kind == GazetteerKind.PLACE_DISTRICT) &&
                    entry.nameRu.isNotBlank() &&
                    entry.coordinate.latDeg in cameraFrame.minLat..cameraFrame.maxLat &&
                    entry.coordinate.lonDeg in min(cameraFrame.minLon, cameraFrame.maxLon)..max(cameraFrame.minLon, cameraFrame.maxLon)
            }
            .sortedWith(
                compareBy<GazetteerEntry> { if (it.kind == GazetteerKind.PLACE_CITY) 0 else 1 }
                    .thenBy { it.nameRu.length },
            )
            .distinctBy { it.nameRu.lowercase(Locale("ru", "RU")) }
            .take(40)
            .map { entry ->
                TimeLapseLabelItem(
                    nameRu = entry.nameRu.trim(),
                    latDeg = entry.coordinate.latDeg,
                    lonDeg = entry.coordinate.lonDeg,
                    isMajorCity = entry.kind == GazetteerKind.PLACE_CITY,
                )
            }
            .toList()
        return candidates
    }

    companion object {
        const val SHARE_CACHE_SUBDIR: String = "share"
        const val FRAME_DURATION_NS_30FPS: Long = 33_333_333L
        internal const val STALE_TMP_MAX_AGE_MS: Long = 5L * 60L * 1_000L
        internal const val STALE_MP4_MAX_AGE_MS: Long = 24L * 60L * 60L * 1_000L
        private const val SNAPSHOT_TIMEOUT_MS: Long = 10_000L

        internal fun sweepStaleShareFiles(
            shareDir: File,
            excludeFile: File? = null,
            nowMs: Long = System.currentTimeMillis(),
        ): Int {
            if (!shareDir.isDirectory) return 0
            val excludeAbs = excludeFile?.absolutePath
            var deleted = 0
            shareDir.listFiles()?.forEach { file ->
                if (!file.isFile) return@forEach
                if (excludeAbs != null && file.absolutePath == excludeAbs) return@forEach
                val name = file.name
                if (!name.startsWith("traverse-timelapse-")) return@forEach
                val ageMs = (nowMs - file.lastModified()).coerceAtLeast(0L)
                val shouldDelete = when {
                    name.endsWith(".mp4.tmp") -> ageMs >= STALE_TMP_MAX_AGE_MS
                    name.endsWith(".mp4") -> ageMs >= STALE_MP4_MAX_AGE_MS
                    else -> false
                }
                if (shouldDelete && runCatching { file.delete() }.getOrDefault(false)) {
                    deleted++
                }
            }
            return deleted
        }

        fun negotiateResolution(
            context: Context?,
            requested: TimeLapseVideoResolution = TimeLapseVideoResolution.HD_1080P,
        ): TimeLapseVideoResolution {
            if (requested == TimeLapseVideoResolution.HD_720P) {
                return TimeLapseVideoResolution.HD_720P
            }
            val isLowRam = runCatching {
                val am = context?.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                am?.isLowRamDevice == true
            }.getOrDefault(false)
            val supports1080p = queryAvcEncoderSupportsSize(
                TimeLapseVideoResolution.HD_1080P.widthPx,
                TimeLapseVideoResolution.HD_1080P.heightPx,
            )
            return TimeLapseVideoResolution.negotiate(
                supports1080p = supports1080p,
                isLowRamDevice = isLowRam,
            )
        }

        private fun queryAvcEncoderSupportsSize(width: Int, height: Int): Boolean {
            return runCatching {
                val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
                for (info in list.codecInfos) {
                    if (!info.isEncoder) continue
                    if (info.supportedTypes.none { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }) continue
                    val caps = runCatching { info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC) }.getOrNull()
                        ?: continue
                    val videoCaps = caps.videoCapabilities ?: continue
                    if (videoCaps.isSizeSupported(width, height)) {
                        return true
                    }
                }
                false
            }.getOrDefault(false)
        }

        internal fun rescaleCameraFrameIfNeeded(
            original: WebMercatorCameraFrame,
            target: TimeLapseVideoResolution,
        ): WebMercatorCameraFrame {
            if (original.widthPx == target.widthPx && original.heightPx == target.heightPx) {
                return original
            }
            val scale = target.widthPx.toDouble() / original.widthPx.toDouble()
            val adjustedZoom = (original.zoom + kotlin.math.log2(scale))
                .coerceIn(WebMercatorFrameProjector.MIN_ZOOM, WebMercatorFrameProjector.MAX_ZOOM)
            val worldSize = WebMercatorFrameProjector.worldSizePx(adjustedZoom)
            val centerMercY = WebMercatorFrameProjector.latDegToMercatorY(original.centerLatDeg)
            val halfMercY = (target.heightPx * 0.5) / worldSize
            val minLat = WebMercatorFrameProjector.mercatorYToLatDeg((centerMercY + halfMercY).coerceIn(0.0, 1.0))
            val maxLat = WebMercatorFrameProjector.mercatorYToLatDeg((centerMercY - halfMercY).coerceIn(0.0, 1.0))
            val halfLon = ((target.widthPx * 0.5) / worldSize) * 360.0
            val minLon = WebMercatorFrameProjector.normalizeLonDeg(original.centerLonDeg - halfLon)
            val maxLon = WebMercatorFrameProjector.normalizeLonDeg(original.centerLonDeg + halfLon)
            return WebMercatorCameraFrame(
                centerLatDeg = original.centerLatDeg,
                centerLonDeg = original.centerLonDeg,
                zoom = adjustedZoom,
                minLat = min(minLat, maxLat),
                maxLat = max(minLat, maxLat),
                minLon = minLon,
                maxLon = maxLon,
                widthPx = target.widthPx,
                heightPx = target.heightPx,
            )
        }

        /**
         * Strips fog/cloud/frontier/route/puck layers from offlineStyle so MapSnapshotter yields a crisp
         * 0-deg base basemap ready for exact 2D Web-Mercator sharp-hex fog compositing.
         */
        internal fun buildCleanBaseMapStyleJson(
            overviewTiles: File?,
            regionalTiles: File?,
            packBBox: RegionPackCatalogBBox?,
            theme: TvTheme,
            worldTileGeneration: Long = 1L,
            installedPackBBoxes: List<RegionPackCatalogBBox> = emptyList(),
        ): String {
            val base = if (installedPackBBoxes.isNotEmpty()) {
                offlineWorldStyle(
                    overviewTiles = overviewTiles,
                    worldTileGeneration = worldTileGeneration,
                    installedPackBBoxes = installedPackBBoxes,
                    theme = theme,
                    relief = false,
                )
            } else {
                offlineStyle(
                    overviewTiles = overviewTiles,
                    regionalTiles = regionalTiles,
                    regionalPackBBox = packBBox,
                    theme = theme,
                    relief = false,
                )
            }
            // Strip initial world fog polygon & remove image-pattern references so MapSnapshotter loads pure basemap cleanly with withStyleJson.
            return base
                .replace(
                    """{"type":"Feature","geometry":{"type":"Polygon","coordinates":[[[-180,-85],[180,-85],[180,85],[-180,85],[-180,-85]]]}}""",
                    "",
                )
                .replace(
                    """"fill-pattern":"${Cartography35Assets.IMAGE_BOTANICAL_STIPPLE_64}","fill-opacity":0.85""",
                    """"fill-color":"${theme.mapFog.parkHex}","fill-opacity":0.0""",
                )
                .replace(
                    """"fill-pattern":"${Cartography35Assets.IMAGE_FOG_GROUND_SHADOW_704}","fill-opacity":1.0""",
                    """"fill-color":"${theme.mapFog.fogHexRgb}","fill-opacity":0.0""",
                )
                .replace(
                    """"fill-pattern":"${Cartography35Assets.IMAGE_FOG_CLOUD_MACRO_512}",""",
                    """"fill-color":"${theme.mapFog.fogHexRgb}",""",
                )
                .replace(
                    """"fill-extrusion-pattern":"${Cartography35Assets.IMAGE_FOG_CLOUD_MACRO_512}",""",
                    """"fill-extrusion-color":"${theme.mapFog.fogHexRgb}",""",
                )
                .replace(
                    """"fill-extrusion-pattern":"${Cartography35Assets.IMAGE_FOG_CLOUD_CROWN_704}",""",
                    """"fill-extrusion-color":"${theme.mapFog.fogHexRgb}",""",
                )
                .replace(
                    """"fill-extrusion-pattern":"${Cartography35Assets.IMAGE_FOG_CLOUD_MICRO_256}",""",
                    """"fill-extrusion-color":"${theme.mapFog.fogHexRgb}",""",
                )
        }
    }
}

/**
 * Exact Web-Mercator 2D compositor for 9:16 Time-Lapse MP4 frames.
 * Renders clean basemap + sharp 120-deg H3 fog union + volumetric cloud shader + collision-culled macro labels + Russian tnum HUD.
 */
internal class TimeLapseFrameCompositor(
    private val width: Int,
    private val height: Int,
    private val safeTopPx: Int,
    private val safeBottomPx: Int,
    private val safeSidePx: Int,
    private val cameraFrame: WebMercatorCameraFrame,
    private val theme: TvTheme,
    private val baseMapBitmap: Bitmap?,
    private val cloudTileBitmap: Bitmap?,
    private val districtLabels: List<TimeLapseLabelItem>,
    private val resolvedBatch: NativeBatchFogCellsResolved,
    private val fogEngine: NativeFogUnionEngine?,
    private val privacyCircles: List<ClipCircle> = emptyList(),
) {
    private val scaleFactor: Float = width.toFloat() / 1080f
    private val fogPath = Path()
    private val frontierPath = Path()
    private val privacyCirclesPx: List<TimeLapsePrivacyCirclePx> =
        TimeLapsePrivacyMaskGeometry.projectCirclesToPixels(cameraFrame, privacyCircles)
    private val privacyMaskPath: Path = Path().apply {
        for (circle in privacyCirclesPx) {
            addCircle(circle.centerX, circle.centerY, circle.radiusPx, Path.Direction.CW)
        }
    }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
        strokeJoin = Paint.Join.MITER
        strokeMiter = theme.mapFog.frontierMiterLimit.coerceAtLeast(2.0f)
    }
    private val cloudPaint: Paint? = cloudTileBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
        val shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        val matrix = Matrix().apply {
            val s = 1.25f * scaleFactor
            setScale(s, s)
        }
        shader.setLocalMatrix(matrix)
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            style = Paint.Style.FILL
            this.shader = shader
            alpha = (theme.mapFog.fogCloudMacroAlpha.coerceIn(0f, 1f) * 185f).roundToInt().coerceIn(0, 185)
        }
    }

    private var cachedRevealedCount: Int = -1

    fun drawFrame(
        canvas: Canvas,
        plan: TimeLapseVideoExportPlan,
        frame: TimeLapseVideoFrameSpec,
    ) {
        if (frame.contourDirty || cachedRevealedCount != frame.revealedHexCount) {
            rebuildSharpHexPaths(frame.revealedHexCount)
            cachedRevealedCount = frame.revealedHexCount
        }

        // Layer 1: Map + Sharp 120-deg Fog + Volumetric Clouds + Gazetteer District Labels (with subtle final zoom-out)
        val mapSave = canvas.save()
        if (abs(frame.scaleFactor - 1.0) > 0.0005) {
            val s = frame.scaleFactor.toFloat()
            canvas.scale(s, s, width * 0.5f, height * 0.5f)
        }

        drawBaseMap(canvas)
        drawSharpHexFogAndClouds(canvas)
        drawActiveRideBeacon(canvas, frame)
        drawCollisionCulledDistrictLabels(canvas)
        canvas.restoreToCount(mapSave)

        // Layer 2: Crisp Russian tnum HUD (safe margins top 120px / bottom 140px scaled for 720p/1080p)
        if (frame.openingPillAlpha > 0.01) {
            drawOpeningCapsule(canvas, plan, frame)
        }
        drawBottomHudCard(canvas, plan, frame)
    }

    private fun drawBaseMap(canvas: Canvas) {
        val snap = baseMapBitmap
        if (snap != null && !snap.isRecycled && snap.width > 0 && snap.height > 0) {
            val dst = RectF(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawBitmap(snap, null, dst, bitmapPaint)
            return
        }
        // Deterministic styled cartographic backdrop fallback (used in headless unit tests or when pack is absent).
        fillPaint.color = theme.mapFog.land.toArgb()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fillPaint)

        // Subtle park & water shapes so fallback frames still read cartographically.
        fillPaint.color = theme.mapFog.park.toArgb()
        fillPaint.alpha = 180
        canvas.drawOval(
            RectF(width * 0.08f, height * 0.22f, width * 0.44f, height * 0.46f),
            fillPaint,
        )
        canvas.drawOval(
            RectF(width * 0.58f, height * 0.50f, width * 0.94f, height * 0.72f),
            fillPaint,
        )
        fillPaint.alpha = 255

        val riverPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = theme.mapFog.water.toArgb()
            strokeWidth = 34f * scaleFactor
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val riverPath = Path().apply {
            moveTo(-width * 0.05f, height * 0.62f)
            cubicTo(width * 0.30f, height * 0.55f, width * 0.48f, height * 0.38f, width * 1.05f, height * 0.34f)
        }
        canvas.drawPath(riverPath, riverPaint)

        // Subtle coordinate grid
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = theme.colors.borderSubtle.toArgb()
            strokeWidth = 1.5f * scaleFactor
            alpha = 90
        }
        val cols = 6
        val rows = 10
        for (c in 1 until cols) {
            val x = width * (c.toFloat() / cols.toFloat())
            canvas.drawLine(x, 0f, x, height.toFloat(), gridPaint)
        }
        for (r in 1 until rows) {
            val y = height * (r.toFloat() / rows.toFloat())
            canvas.drawLine(0f, y, width.toFloat(), y, gridPaint)
        }
    }

    private fun rebuildSharpHexPaths(revealedCount: Int) {
        fogPath.rewind()
        fogPath.fillType = Path.FillType.EVEN_ODD
        frontierPath.rewind()

        // Outer frame rectangle (slightly overscanned to handle 4% final zoom-out cleanly)
        val margin = width * 0.12f
        val outerWorldRect = Path().apply {
            addRect(-margin, -margin, width + margin, height + margin, Path.Direction.CW)
        }
        fogPath.set(outerWorldRect)

        val count = revealedCount.coerceIn(0, resolvedBatch.count)
        if (count == 0) return

        val revealedHolesPath = Path()
        val enclosedIslandsPath = Path()
        var populatedFromNative = false

        val engine = fogEngine
        if (engine != null && !engine.isClosed && resolvedBatch.status == TvRecStatus.OK) {
            val st = engine.setCells(
                cellIds = resolvedBatch.cellIds.copyOf(count),
                res7Parents = resolvedBatch.res7Parents.copyOf(count),
                res8Parents = resolvedBatch.res8Parents.copyOf(count),
                latDeg = resolvedBatch.latDeg.copyOf(count),
                lonDeg = resolvedBatch.lonDeg.copyOf(count),
            )
            if (st == TvFogStatus.OK) {
                val res = engine.buildGeoJson(
                    NativeFogUnionQuery(
                        minLat = cameraFrame.minLat,
                        maxLat = cameraFrame.maxLat,
                        minLon = cameraFrame.minLon,
                        maxLon = cameraFrame.maxLon,
                        zoom = cameraFrame.zoom,
                        lodOverride = TvFogUnionLod.AUTO,
                        includeRings = true,
                    ),
                )
                if (res.status == TvFogStatus.OK) {
                    populatedFromNative = true
                    if (res.ringCount > 0) {
                        appendNativeRingsToPaths(
                            coordsLatLon = res.coordsLatLon,
                            ringStartIndices = res.ringStartIndices,
                            ringPointCounts = res.ringPointCounts,
                            ringKinds = res.ringKinds,
                            ringCount = res.ringCount,
                            revealedOut = revealedHolesPath,
                            islandsOut = enclosedIslandsPath,
                        )
                    }
                }
            }
        }

        if (!populatedFromNative) {
            // Pure-Kotlin sharp-hex fallback when native fogUnion bridge is unavailable (headless unit tests).
            val centers = ArrayList<com.traverse.domain.model.GeoCoordinate>(count)
            for (i in 0 until count) {
                val lat = resolvedBatch.latDeg[i]
                val lon = resolvedBatch.lonDeg[i]
                if (lat.isFinite() && lon.isFinite()) {
                    centers.add(com.traverse.domain.model.GeoCoordinate(lat, lon))
                }
            }
            val geom = SparseFogUnionBuilder.build(centers)
            for (ring in geom.exploredOuterRings) {
                appendGeoRing(ring, target = revealedHolesPath)
            }
            for (island in geom.unexploredInnerRings) {
                appendGeoRing(island, target = enclosedIslandsPath)
            }
        }

        if (revealedHolesPath.isEmpty) return

        // Subtract enclosed fog islands and enforce airtight post-LOD geometric Web-Mercator privacy mask (ADR-003 §2.5).
        val effectiveRevealed = Path(revealedHolesPath)
        if (!enclosedIslandsPath.isEmpty) {
            effectiveRevealed.op(enclosedIslandsPath, Path.Op.DIFFERENCE)
        }
        if (!privacyMaskPath.isEmpty) {
            effectiveRevealed.op(privacyMaskPath, Path.Op.DIFFERENCE)
        }
        if (effectiveRevealed.isEmpty) return

        fogPath.op(effectiveRevealed, Path.Op.DIFFERENCE)
        frontierPath.set(effectiveRevealed)
    }

    private fun appendNativeRingsToPaths(
        coordsLatLon: DoubleArray,
        ringStartIndices: IntArray,
        ringPointCounts: IntArray,
        ringKinds: ByteArray,
        ringCount: Int,
        revealedOut: Path,
        islandsOut: Path,
    ) {
        val totalPairs = coordsLatLon.size / 2
        for (r in 0 until ringCount) {
            val start = ringStartIndices[r]
            val ptCount = ringPointCounts[r]
            if (ptCount < 3 || start < 0 || start + ptCount > totalPairs) continue
            val kind = TvFogRingKind.fromCode(ringKinds[r].toInt() and 0xFF)
            val sub = Path()
            for (k in 0 until ptCount) {
                val idx = (start + k) * 2
                val px = cameraFrame.project(coordsLatLon[idx], coordsLatLon[idx + 1])
                if (k == 0) {
                    sub.moveTo(px.x.toFloat(), px.y.toFloat())
                } else {
                    sub.lineTo(px.x.toFloat(), px.y.toFloat())
                }
            }
            sub.close()
            when (kind) {
                TvFogRingKind.REVEALED_HOLE -> revealedOut.addPath(sub)
                TvFogRingKind.ENCLOSED_FOG_ISLAND -> islandsOut.addPath(sub)
                else -> Unit
            }
        }
    }

    private fun appendGeoRing(
        ring: List<com.traverse.domain.model.GeoCoordinate>,
        target: Path,
    ) {
        if (ring.size < 3) return
        val sub = Path()
        for (i in ring.indices) {
            val px = cameraFrame.project(ring[i].latDeg, ring[i].lonDeg)
            if (i == 0) sub.moveTo(px.x.toFloat(), px.y.toFloat()) else sub.lineTo(px.x.toFloat(), px.y.toFloat())
        }
        sub.close()
        target.addPath(sub)
    }

    private fun drawSharpHexFogAndClouds(canvas: Canvas) {
        val fogBase = theme.mapFog.fog
        val fogAlphaInt = (theme.mapFog.fogAlpha.coerceIn(0.65f, 0.90f) * 255f).roundToInt().coerceIn(0, 255)
        fillPaint.color = fogBase.toArgb()
        fillPaint.alpha = fogAlphaInt
        canvas.drawPath(fogPath, fillPaint)
        fillPaint.alpha = 255

        // Volumetric cloud overlay clipped strictly to unexplored fog area (including masked privacy zones)
        cloudPaint?.let { cp ->
            val save = canvas.save()
            canvas.clipPath(fogPath)
            canvas.drawRect(-width * 0.12f, -height * 0.12f, width * 1.12f, height * 1.12f, cp)
            canvas.restoreToCount(save)
        }

        if (!frontierPath.isEmpty) {
            val save = canvas.save()
            if (!privacyMaskPath.isEmpty) {
                canvas.clipOutPath(privacyMaskPath)
            }
            // Subtle frontier bloom halo
            if (theme.mode != TvThemeMode.SunlightHud) {
                strokePaint.color = theme.mapFog.fogFrontierBloom.toArgb()
                strokePaint.alpha = (theme.mapFog.fogFrontierBloomAlpha.coerceIn(0f, 0.5f) * 255f).roundToInt()
                strokePaint.strokeWidth = 7f * scaleFactor
                canvas.drawPath(frontierPath, strokePaint)
            }
            // Razor-sharp miter-joined 120-deg H3 frontier
            strokePaint.color = theme.mapFog.frontierStroke.toArgb()
            strokePaint.alpha = (theme.mapFog.frontierStrokeAlpha.coerceIn(0.6f, 1f) * 255f).roundToInt()
            strokePaint.strokeWidth = 3.2f * scaleFactor
            canvas.drawPath(frontierPath, strokePaint)
            strokePaint.alpha = 255
            canvas.restoreToCount(save)
        }
    }

    private fun drawActiveRideBeacon(
        canvas: Canvas,
        frame: TimeLapseVideoFrameSpec,
    ) {
        val coord = frame.activeRideHighlightCoord ?: return
        if (TimeLapsePrivacyMaskGeometry.isCoordInsideAnyPrivacyCircle(coord.latDeg, coord.lonDeg, privacyCircles)) {
            return
        }
        val px = cameraFrame.project(coord.latDeg, coord.lonDeg)
        val x = px.x.toFloat()
        val y = px.y.toFloat()
        if (x < 0f || x > width || y < 0f || y > height) return

        fillPaint.color = theme.colors.accentPrimary.toArgb()
        fillPaint.alpha = 64
        canvas.drawCircle(x, y, 22f * scaleFactor, fillPaint)
        fillPaint.alpha = 255
        canvas.drawCircle(x, y, 9f * scaleFactor, fillPaint)
        fillPaint.color = theme.colors.inkOnAccent.toArgb()
        canvas.drawCircle(x, y, 4f * scaleFactor, fillPaint)
    }

    private fun drawCollisionCulledDistrictLabels(canvas: Canvas) {
        if (districtLabels.isEmpty()) return
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            color = theme.mapFog.labelPrimary.toArgb()
            textAlign = Paint.Align.CENTER
        }
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            color = theme.mapFog.labelHalo.toArgb()
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            textAlign = Paint.Align.CENTER
        }
        val hudSafeBottomY = height - safeBottomPx - (310f * scaleFactor)
        val hudSafeTopY = safeTopPx + (110f * scaleFactor)
        val placed = ArrayList<RectF>(MAX_DISTRICT_LABELS)
        val pad = 16f * scaleFactor

        for (item in districtLabels) {
            if (placed.size >= MAX_DISTRICT_LABELS) break
            val px = cameraFrame.project(item.latDeg, item.lonDeg)
            val x = px.x.toFloat()
            val y = px.y.toFloat()
            if (x < safeSidePx + 60f * scaleFactor || x > width - safeSidePx - 60f * scaleFactor) continue
            if (y < hudSafeTopY || y > hudSafeBottomY) continue

            val text = if (item.isMajorCity) item.nameRu else item.nameRu.uppercase(Locale("ru", "RU"))
            val sizePx = (if (item.isMajorCity) 26f else 20f) * scaleFactor
            labelPaint.textSize = sizePx
            haloPaint.textSize = sizePx
            haloPaint.strokeWidth = 5f * scaleFactor

            val textW = labelPaint.measureText(text)
            val rect = RectF(
                x - textW * 0.5f - pad,
                y - sizePx - pad * 0.5f,
                x + textW * 0.5f + pad,
                y + pad * 0.5f,
            )
            if (placed.any { RectF.intersects(it, rect) }) continue
            placed.add(rect)

            canvas.drawText(text, x, y, haloPaint)
            canvas.drawText(text, x, y, labelPaint)
        }
    }

    private fun drawOpeningCapsule(
        canvas: Canvas,
        plan: TimeLapseVideoExportPlan,
        frame: TimeLapseVideoFrameSpec,
    ) {
        val alphaInt = (frame.openingPillAlpha.coerceIn(0.0, 1.0) * 255.0).roundToInt()
        if (alphaInt <= 2) return
        val label = TimeLapseVideoHudFormatter.formatOpeningPillRu(
            cityNameRu = plan.cityNameRu,
            periodLabelRu = plan.periodLabelRu,
            firstEpochMs = plan.frames.firstOrNull()?.epochTimestampMs ?: frame.epochTimestampMs,
        )
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = 30f * scaleFactor
            color = theme.colors.inkPrimary.toArgb()
            alpha = alphaInt
            textAlign = Paint.Align.CENTER
        }
        val textW = textPaint.measureText(label)
        val pillH = 68f * scaleFactor
        val pillW = (textW + 64f * scaleFactor).coerceAtMost(width - safeSidePx * 2f)
        val left = (width - pillW) * 0.5f
        val top = safeTopPx.toFloat()
        val rect = RectF(left, top, left + pillW, top + pillH)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = theme.colors.surfaceCard.toArgb()
            alpha = (alphaInt * 0.94f).roundToInt()
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = theme.colors.borderSubtle.toArgb()
            strokeWidth = 2f * scaleFactor
            alpha = alphaInt
        }
        canvas.drawRoundRect(rect, pillH * 0.5f, pillH * 0.5f, bgPaint)
        canvas.drawRoundRect(rect, pillH * 0.5f, pillH * 0.5f, borderPaint)
        val baseline = rect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
        canvas.drawText(label, rect.centerX(), baseline, textPaint)
    }

    private fun drawBottomHudCard(
        canvas: Canvas,
        plan: TimeLapseVideoExportPlan,
        frame: TimeLapseVideoFrameSpec,
    ) {
        val cardLeft = safeSidePx.toFloat()
        val cardRight = (width - safeSidePx).toFloat()
        val cardHeight = 258f * scaleFactor
        val cardBottom = (height - safeBottomPx).toFloat()
        val cardTop = cardBottom - cardHeight
        val cardRect = RectF(cardLeft, cardTop, cardRight, cardBottom)
        val corner = 30f * scaleFactor

        // Soft elevation shadow (never harsh black wireframe!)
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = theme.colors.surfaceCard.toArgb()
            if (!theme.isDarkAppearance) {
                setShadowLayer(24f * scaleFactor, 0f, 10f * scaleFactor, theme.colors.surfaceScrim.copy(alpha = 0.14f).toArgb())
            }
        }
        canvas.drawRoundRect(cardRect, corner, corner, shadowPaint)

        // Delicate 1dp border.subtle hairline stroke
        val hairlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = theme.colors.borderSubtle.toArgb()
            strokeWidth = max(1.5f, 2f * scaleFactor)
        }
        canvas.drawRoundRect(cardRect, corner, corner, hairlinePaint)

        val padX = 36f * scaleFactor
        val innerLeft = cardRect.left + padX
        val innerRight = cardRect.right - padX

        // Line 1: Hero tabular-numeral metric (+X гексов · Y,Y км)
        val heroText = TimeLapseVideoHudFormatter.formatHeroMetricsRu(
            revealedHexCount = frame.revealedHexCount,
            cumulativeDistanceMeters = frame.cumulativeDistanceMeters,
        )
        val heroPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            fontFeatureSettings = "tnum"
            textSize = 54f * scaleFactor
            color = theme.colors.accentPrimary.toArgb()
        }
        val maxHeroW = innerRight - innerLeft
        while (heroPaint.measureText(heroText) > maxHeroW && heroPaint.textSize > 30f * scaleFactor) {
            heroPaint.textSize -= 2f * scaleFactor
        }
        canvas.drawText(heroText, innerLeft, cardTop + 82f * scaleFactor, heroPaint)

        // Line 2: City exploration percent (left) + Epoch date (right)
        val progressText = TimeLapseVideoHudFormatter.formatCityProgressRu(
            cityNameRu = plan.cityNameRu,
            revealedHexCount = frame.revealedHexCount,
            cityPercentTenths = frame.cityPercentTenths,
        )
        val epochText = TimeLapseVideoHudFormatter.formatEpochDateRu(frame.epochTimestampMs)
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            textSize = 30f * scaleFactor
            color = theme.colors.inkPrimary.toArgb()
        }
        val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            textSize = 28f * scaleFactor
            color = theme.colors.inkSecondary.toArgb()
            textAlign = Paint.Align.RIGHT
        }
        val line2Y = cardTop + 138f * scaleFactor
        canvas.drawText(progressText, innerLeft, line2Y, subPaint)
        canvas.drawText(epochText, innerRight, line2Y, datePaint)

        // Soft hairline divider using theme.colors.borderSeparator (#E5EAF0-token)
        val dividerY = cardTop + 168f * scaleFactor
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = theme.colors.borderSeparator.toArgb()
            strokeWidth = max(1.5f, 1.8f * scaleFactor)
        }
        canvas.drawLine(innerLeft, dividerY, innerRight, dividerY, dividerPaint)

        // Footer row: TraVerse · traverse.bike (left) + Green Shield Privacy Badge / Атлас открытий (right)
        val footerY = cardTop + 216f * scaleFactor
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = 25f * scaleFactor
            color = theme.colors.inkSecondary.toArgb()
        }
        canvas.drawText(plan.footerBrandText, innerLeft, footerY, brandPaint)

        val (showShield, badgeLabel) = TimeLapseVideoHudFormatter.resolveFooterBadge(plan)
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = 25f * scaleFactor
            color = if (showShield) theme.colors.wearOk.toArgb() else theme.colors.inkSecondary.toArgb()
            textAlign = Paint.Align.RIGHT
        }
        canvas.drawText(badgeLabel, innerRight, footerY, badgePaint)

        if (showShield) {
            val badgeW = badgePaint.measureText(badgeLabel)
            val shieldSize = 24f * scaleFactor
            val shieldCx = innerRight - badgeW - 18f * scaleFactor
            val shieldCy = footerY - 8f * scaleFactor
            drawGreenShieldIcon(canvas, shieldCx, shieldCy, shieldSize, theme.colors.wearOk.toArgb())
        }

        // Single clean © OpenStreetMap attribution strictly below card (zero duplicate MapSnapshotter text)
        val attrPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textSize = 21f * scaleFactor
            color = theme.colors.inkSecondary.toArgb()
            textAlign = Paint.Align.CENTER
        }
        val attrHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textSize = 21f * scaleFactor
            color = theme.mapFog.labelHalo.toArgb()
            style = Paint.Style.STROKE
            strokeWidth = 4f * scaleFactor
            textAlign = Paint.Align.CENTER
        }
        val attrY = cardBottom + 36f * scaleFactor
        canvas.drawText(TimeLapseVideoHudFormatter.CLEAN_OSM_ATTRIBUTION, width * 0.5f, attrY, attrHalo)
        canvas.drawText(TimeLapseVideoHudFormatter.CLEAN_OSM_ATTRIBUTION, width * 0.5f, attrY, attrPaint)
    }

    private fun drawGreenShieldIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        size: Float,
        colorArgb: Int,
    ) {
        val half = size * 0.5f
        val shieldPath = Path().apply {
            moveTo(cx, cy - half)
            lineTo(cx + half * 0.85f, cy - half * 0.58f)
            lineTo(cx + half * 0.85f, cy + half * 0.08f)
            cubicTo(cx + half * 0.85f, cy + half * 0.58f, cx + half * 0.36f, cy + half * 0.88f, cx, cy + half)
            cubicTo(cx - half * 0.36f, cy + half * 0.88f, cx - half * 0.85f, cy + half * 0.58f, cx - half * 0.85f, cy + half * 0.08f)
            lineTo(cx - half * 0.85f, cy - half * 0.58f)
            close()
        }
        fillPaint.color = colorArgb
        canvas.drawPath(shieldPath, fillPaint)

        // Subtle inner checkmark
        val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = theme.colors.inkOnAccent.toArgb()
            strokeWidth = max(2f, size * 0.12f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val checkPath = Path().apply {
            moveTo(cx - half * 0.34f, cy + half * 0.02f)
            lineTo(cx - half * 0.08f, cy + half * 0.28f)
            lineTo(cx + half * 0.38f, cy - half * 0.24f)
        }
        canvas.drawPath(checkPath, checkPaint)
    }

    companion object {
        private const val MAX_DISTRICT_LABELS: Int = 12
    }
}

/**
 * Minimal EGL14 + OpenGL ES 2.0 surface sink bound to `MediaCodec.createInputSurface()`.
 *
 * Uploads a single reused ARGB_8888 Bitmap via `glTexSubImage2D` and stamps deterministic presentation
 * timestamps with `EGLExt.eglPresentationTimeANDROID` before `eglSwapBuffers` (zero `Surface.lockHardwareCanvas()`).
 */
internal class EglBitmapSurfaceSink(
    private val inputSurface: Surface,
    private val width: Int,
    private val height: Int,
) {
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var programId: Int = 0
    private var textureId: Int = 0
    private var textureAllocated: Boolean = false
    private var posAttrLoc: Int = -1
    private var texAttrLoc: Int = -1
    private var texUniformLoc: Int = -1

    private val vertexBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(FULLSCREEN_QUAD_VERTS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(FULLSCREEN_QUAD_VERTS)
            position(0)
        }

    init {
        try {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(eglDisplay != EGL14.EGL_NO_DISPLAY) { "Unable to acquire EGL14 display" }
            val version = IntArray(2)
            check(EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) { "Unable to initialize EGL14" }

            val attribList = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            check(
                EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, configs.size, numConfigs, 0) &&
                    numConfigs[0] > 0 && configs[0] != null,
            ) { "Unable to choose recordable EGL14 config" }

            val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            eglContext = EGL14.eglCreateContext(eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
            check(eglContext != EGL14.EGL_NO_CONTEXT) { "Unable to create EGL14 context" }

            val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, configs[0], inputSurface, surfaceAttribs, 0)
            check(eglSurface != EGL14.EGL_NO_SURFACE) { "Unable to create EGL14 window surface" }

            check(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) { "eglMakeCurrent failed" }
            initGlProgramAndTexture()
        } catch (t: Throwable) {
            runCatching { release() }
            throw t
        }
    }

    private fun initGlProgramAndTexture() {
        val vShader = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fShader = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        programId = GLES20.glCreateProgram()
        GLES20.glAttachShader(programId, vShader)
        GLES20.glAttachShader(programId, fShader)
        GLES20.glLinkProgram(programId)
        val linked = IntArray(1)
        GLES20.glGetProgramiv(programId, GLES20.GL_LINK_STATUS, linked, 0)
        GLES20.glDeleteShader(vShader)
        GLES20.glDeleteShader(fShader)
        check(linked[0] == GLES20.GL_TRUE) { "GLES20 program link failed" }

        posAttrLoc = GLES20.glGetAttribLocation(programId, "aPosition")
        texAttrLoc = GLES20.glGetAttribLocation(programId, "aTexCoord")
        texUniformLoc = GLES20.glGetUniformLocation(programId, "uTexture")

        val texIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        textureId = texIds[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            error("GLES20 shader compile error: $log")
        }
        return shader
    }

    fun submitBitmapFrame(bitmap: Bitmap, presentationTimeNs: Long) {
        GLES20.glViewport(0, 0, width, height)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        if (!textureAllocated) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            textureAllocated = true
        } else {
            // INVARIANT: Reuse allocated GPU texture via glTexSubImage2D (0 per-frame texture reallocations).
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap)
        }

        GLES20.glUseProgram(programId)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glUniform1i(texUniformLoc, 0)

        vertexBuffer.position(0)
        GLES20.glEnableVertexAttribArray(posAttrLoc)
        GLES20.glVertexAttribPointer(posAttrLoc, 2, GLES20.GL_FLOAT, false, 16, vertexBuffer)

        vertexBuffer.position(2)
        GLES20.glEnableVertexAttribArray(texAttrLoc)
        GLES20.glVertexAttribPointer(texAttrLoc, 2, GLES20.GL_FLOAT, false, 16, vertexBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(posAttrLoc)
        GLES20.glDisableVertexAttribArray(texAttrLoc)

        EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, presentationTimeNs)
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    fun release() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            if (textureId != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
                textureId = 0
            }
            if (programId != 0) {
                GLES20.glDeleteProgram(programId)
                programId = 0
            }
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
                eglSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            EGL14.eglTerminate(eglDisplay)
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
        runCatching { inputSurface.release() }
    }

    companion object {
        private const val EGL_RECORDABLE_ANDROID: Int = 0x3142

        // Interleaved (x, y, u, v): flips V so Android Bitmap top-left maps cleanly to upright H.264 top-left.
        private val FULLSCREEN_QUAD_VERTS = floatArrayOf(
            -1f, -1f, 0f, 1f,
            1f, -1f, 1f, 1f,
            -1f, 1f, 0f, 0f,
            1f, 1f, 1f, 0f,
        )

        private const val VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vTexCoord = aTexCoord;
            }
        """

        private const val FRAGMENT_SHADER = """
            precision mediump float;
            uniform sampler2D uTexture;
            varying vec2 vTexCoord;
            void main() {
                gl_FragColor = texture2D(uTexture, vTexCoord);
            }
        """
    }
}
