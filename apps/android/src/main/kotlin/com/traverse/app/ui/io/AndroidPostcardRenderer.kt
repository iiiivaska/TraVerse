package com.traverse.app.ui.io

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.graphics.toArgb
import com.traverse.designsystem.generated.TvTheme
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.privacy.UnifiedExportSnapshot
import com.traverse.domain.territory.HexNeighborResolver
import com.traverse.domain.territory.TerritoryMilestoneEvaluation
import com.traverse.domain.territory.TerritoryMilestoneEvaluator
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class PostcardCanvasPoint(
    val x: Float,
    val y: Float,
)

data class PostcardProjectedGeometry(
    val segments: List<List<PostcardCanvasPoint>>,
    val gapMarkers: List<PostcardCanvasPoint>,
) {
    val totalPointCount: Int
        get() = segments.sumOf { it.size }

    override fun toString(): String =
        "PostcardProjectedGeometry(segments=${segments.size}, points=$totalPointCount)"
}

data class PostcardPalette(
    val backgroundArgb: Int,
    val cardArgb: Int,
    val dockArgb: Int,
    val borderArgb: Int,
    val corridorArgb: Int,
    val haloArgb: Int,
    val accentAmberArgb: Int,
    val inkPrimaryArgb: Int,
    val inkSecondaryArgb: Int,
    val inversePillArgb: Int,
    val inverseInkArgb: Int,
    val privacyFillArgb: Int,
    val privacyStrokeArgb: Int,
) {
    companion object {
        fun fromTheme(theme: TvTheme): PostcardPalette = PostcardPalette(
            backgroundArgb = theme.colors.surfaceBase.toArgb(),
            cardArgb = theme.colors.surfaceCard.toArgb(),
            dockArgb = theme.colors.surfaceDock.toArgb(),
            borderArgb = theme.colors.borderSubtle.toArgb(),
            corridorArgb = theme.mapFog.corridorStroke.toArgb(),
            haloArgb = theme.colors.inkInverse.toArgb(),
            accentAmberArgb = theme.colors.accentAmber.toArgb(),
            inkPrimaryArgb = theme.colors.inkPrimary.toArgb(),
            inkSecondaryArgb = theme.colors.inkSecondary.toArgb(),
            inversePillArgb = theme.colors.surfaceInversePill.toArgb(),
            inverseInkArgb = theme.colors.inkInverse.toArgb(),
            privacyFillArgb = theme.mapFog.privacyZone.toArgb(),
            privacyStrokeArgb = theme.colors.borderFocus.toArgb(),
        )
    }
}

data class PostcardRenderSpec(
    val rideTitle: String,
    val heroMetricText: String,
    val headerBadgeText: String,
    val privacyBadgeText: String,
    val privacySummaryText: String,
    val showPrivacyZoneChip: Boolean,
    val attributionText: String,
    val geometry: PostcardProjectedGeometry,
) {
    override fun toString(): String = "PostcardRenderSpec(<redacted>)"
}

object PostcardGeometryLayout {
    const val POSTCARD_WIDTH_PX: Int = 1080
    const val POSTCARD_HEIGHT_PX: Int = 1920
    const val OSM_ATTRIBUTION_TEXT: String = "© OpenStreetMap contributors"

    // INVARIANT: ADR-003 §2.5 — project each clipped TrackSegment independently so Privacy Zone gaps never bridge with a straight chord.
    fun projectMaskedTrack(
        snapshot: UnifiedExportSnapshot,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        paddingRatio: Float = 0.12f,
    ): PostcardProjectedGeometry {
        val validSegments = snapshot.maskedTrackSegments.mapNotNull { seg ->
            val pts = seg.points.filter {
                it.latDeg.isFinite() && it.lonDeg.isFinite() &&
                    it.latDeg in -90.0..90.0 && it.lonDeg in -180.0..180.0
            }
            pts.takeIf { it.isNotEmpty() }
        }
        if (validSegments.isEmpty() || width <= 0f || height <= 0f) {
            return PostcardProjectedGeometry(segments = emptyList(), gapMarkers = emptyList())
        }

        val allPoints = validSegments.flatten()
        val minLat = allPoints.minOf { it.latDeg }
        val maxLat = allPoints.maxOf { it.latDeg }
        val minLon = allPoints.minOf { it.lonDeg }
        val maxLon = allPoints.maxOf { it.lonDeg }
        val midLatRad = Math.toRadians((minLat + maxLat) * 0.5)
        val lonScale = cos(midLatRad).coerceIn(0.15, 1.0)

        val spanX = max((maxLon - minLon) * lonScale, 1e-5)
        val spanY = max(maxLat - minLat, 1e-5)

        val padX = width * paddingRatio.coerceIn(0.02f, 0.35f)
        val padY = height * paddingRatio.coerceIn(0.02f, 0.35f)
        val drawW = (width - padX * 2f).coerceAtLeast(1f)
        val drawH = (height - padY * 2f).coerceAtLeast(1f)
        val scale = min(drawW.toDouble() / spanX, drawH.toDouble() / spanY)

        val projectedW = (spanX * scale).toFloat()
        val projectedH = (spanY * scale).toFloat()
        val offsetX = left + padX + (drawW - projectedW) * 0.5f
        val offsetY = top + padY + (drawH - projectedH) * 0.5f

        val projectedSegments = validSegments.map { seg ->
            seg.map { pt ->
                val x = offsetX + ((pt.lonDeg - minLon) * lonScale * scale).toFloat()
                val y = offsetY + ((maxLat - pt.latDeg) * scale).toFloat()
                PostcardCanvasPoint(x = x, y = y)
            }
        }

        val gapMarkers = ArrayList<PostcardCanvasPoint>()
        if (projectedSegments.size >= 2) {
            val maxGapMarkers = snapshot.appliedZoneIds.size.coerceAtLeast(1)
            val rankedGaps = (0 until projectedSegments.lastIndex).map { idx ->
                val endPrev = projectedSegments[idx].last()
                val startNext = projectedSegments[idx + 1].first()
                val dx = startNext.x - endPrev.x
                val dy = startNext.y - endPrev.y
                val distSq = dx * dx + dy * dy
                PostcardCanvasPoint(
                    x = (endPrev.x + startNext.x) * 0.5f,
                    y = (endPrev.y + startNext.y) * 0.5f,
                ) to distSq
            }.sortedByDescending { it.second }
            for ((pt, _) in rankedGaps.take(maxGapMarkers)) {
                gapMarkers.add(pt)
            }
        }

        return PostcardProjectedGeometry(
            segments = projectedSegments,
            gapMarkers = gapMarkers,
        )
    }

    fun buildRenderSpec(
        rideTitle: String,
        distanceKmText: String,
        confirmedNewHexCount: Int?,
        snapshot: UnifiedExportSnapshot,
        activePrivacyZoneCount: Int = snapshot.appliedZoneIds.size,
        mapLeft: Float = 64f,
        mapTop: Float = 176f,
        mapWidth: Float = POSTCARD_WIDTH_PX - 128f,
        mapHeight: Float = 1140f,
    ): PostcardRenderSpec {
        val hasPrivacyZone = activePrivacyZoneCount > 0 || snapshot.appliedZoneIds.isNotEmpty()
        val safeTitle = rideTitle.trim().ifEmpty { "Заезд TraVerse" }
        val hexMetric = postcardOpeningMetric(confirmedNewHexCount.takeUnless { hasPrivacyZone })
        val geometry = projectMaskedTrack(
            snapshot = snapshot,
            left = mapLeft,
            top = mapTop,
            width = mapWidth,
            height = mapHeight,
        )
        return PostcardRenderSpec(
            rideTitle = safeTitle,
            heroMetricText = listOfNotNull(hexMetric, "${distanceKmText.replace('.', ',')} км").joinToString(" · "),
            headerBadgeText = if (hasPrivacyZone) "ДОМ СКРЫТ" else "ЗОНА НЕ ЗАДАНА",
            privacyBadgeText = if (hasPrivacyZone) "Privacy Zone скрыта" else "Privacy Zone не задана",
            privacySummaryText = if (hasPrivacyZone) {
                "Зона «Дом» скрыта (jitter 50–150 м) · 100% локально"
            } else {
                "Privacy Zone не задана · 100% локальный рендер"
            },
            showPrivacyZoneChip = hasPrivacyZone,
            attributionText = OSM_ATTRIBUTION_TEXT,
            geometry = geometry,
        )
    }
}

internal fun postcardOpeningMetric(confirmedCount: Int?): String? =
    confirmedCount?.let {
        val phrase = com.traverse.app.ui.model.TraVerseUiProjector.russianHexNounPhrase(it)
        if (it == 0) phrase else "+$phrase"
    }

object AndroidPostcardRenderer {
    private const val SHARED_EXPORTS_DIR = "shared_exports"

    fun render9x16Bitmap(
        rideTitle: String,
        distanceKmText: String,
        confirmedNewHexCount: Int?,
        snapshot: UnifiedExportSnapshot,
        theme: TvTheme = TvTheme.AtlasDark,
        activePrivacyZoneCount: Int = snapshot.appliedZoneIds.size,
        mapSnapshotBitmap: Bitmap? = null,
    ): Bitmap? {
        val width = PostcardGeometryLayout.POSTCARD_WIDTH_PX
        val height = PostcardGeometryLayout.POSTCARD_HEIGHT_PX
        val bitmap = runCatching {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        }.getOrNull() ?: return null
        val palette = PostcardPalette.fromTheme(theme)
        val mapRect = RectF(64f, 176f, width - 64f, 1320f)
        val spec = PostcardGeometryLayout.buildRenderSpec(
            rideTitle = rideTitle,
            distanceKmText = distanceKmText,
            confirmedNewHexCount = confirmedNewHexCount,
            snapshot = snapshot,
            activePrivacyZoneCount = activePrivacyZoneCount,
            mapLeft = mapRect.left,
            mapTop = mapRect.top,
            mapWidth = mapRect.width(),
            mapHeight = mapRect.height(),
        )
        val canvas = Canvas(bitmap)
        drawPostcard(canvas, width.toFloat(), height.toFloat(), mapRect, spec, palette, mapSnapshotBitmap)
        return bitmap
    }

    fun render9x16Png(
        cacheDir: File,
        rideTitle: String,
        distanceKmText: String,
        confirmedNewHexCount: Int?,
        snapshot: UnifiedExportSnapshot,
        theme: TvTheme = TvTheme.AtlasDark,
        activePrivacyZoneCount: Int = snapshot.appliedZoneIds.size,
        mapSnapshotBitmap: Bitmap? = null,
    ): File? {
        val bitmap = render9x16Bitmap(
            rideTitle = rideTitle,
            distanceKmText = distanceKmText,
            confirmedNewHexCount = confirmedNewHexCount,
            snapshot = snapshot,
            theme = theme,
            activePrivacyZoneCount = activePrivacyZoneCount,
            mapSnapshotBitmap = mapSnapshotBitmap,
        ) ?: return null
        return try {
            val exportDir = File(cacheDir, SHARED_EXPORTS_DIR)
            exportDir.mkdirs()
            val outFile = File(exportDir, "traverse-postcard-${snapshot.rideId.value}.png")
            FileOutputStream(outFile).use { stream ->
                val ok = bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                stream.flush()
                if (!ok) return null
            }
            outFile
        } finally {
            bitmap.recycle()
        }
    }

    private fun drawPostcard(
        canvas: Canvas,
        width: Float,
        height: Float,
        mapRect: RectF,
        spec: PostcardRenderSpec,
        palette: PostcardPalette,
        mapSnapshotBitmap: Bitmap? = null,
    ) {
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        // Background
        fillPaint.color = palette.backgroundArgb
        canvas.drawRect(0f, 0f, width, height, fillPaint)

        // Header pill
        val headerRect = RectF(64f, 64f, width - 64f, 144f)
        fillPaint.color = palette.inversePillArgb
        canvas.drawRoundRect(headerRect, 40f, 40f, fillPaint)

        val monoBold = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = 28f
            color = palette.inverseInkArgb
        }
        canvas.drawText("TRAVERSE · ОТКРЫТКА 9:16", headerRect.left + 32f, headerRect.centerY() + 10f, monoBold)
        val badgeWidth = monoBold.measureText(spec.headerBadgeText)
        canvas.drawText(spec.headerBadgeText, headerRect.right - badgeWidth - 32f, headerRect.centerY() + 10f, monoBold)

        // Map card surface (real MapLibre snapshot when captured; fallback grid only in headless unit tests)
        fillPaint.color = palette.cardArgb
        canvas.drawRoundRect(mapRect, 36f, 36f, fillPaint)

        val hasRealSnapshot = mapSnapshotBitmap != null && !mapSnapshotBitmap.isRecycled &&
            mapSnapshotBitmap.width > 0 && mapSnapshotBitmap.height > 0
        if (hasRealSnapshot) {
            val bmp = mapSnapshotBitmap!!
            val saveCount = canvas.save()
            val clipPath = Path().apply { addRoundRect(mapRect, 36f, 36f, Path.Direction.CW) }
            canvas.clipPath(clipPath)
            val srcRatio = bmp.width.toFloat() / bmp.height.toFloat()
            val dstRatio = mapRect.width() / mapRect.height()
            val srcRect = if (srcRatio > dstRatio) {
                val cropW = (bmp.height * dstRatio).roundToInt().coerceIn(1, bmp.width)
                val leftPx = (bmp.width - cropW) / 2
                android.graphics.Rect(leftPx, 0, leftPx + cropW, bmp.height)
            } else {
                val cropH = (bmp.width / dstRatio).roundToInt().coerceIn(1, bmp.height)
                val topPx = (bmp.height - cropH) / 2
                android.graphics.Rect(0, topPx, bmp.width, topPx + cropH)
            }
            val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(bmp, srcRect, mapRect, bitmapPaint)
            canvas.restoreToCount(saveCount)
        } else {
            // Subtle cartographic grid fallback (headless unit tests)
            val cols = 6
            val rows = 8
            strokePaint.color = palette.borderArgb
            strokePaint.strokeWidth = 1.5f
            for (c in 1 until cols) {
                val x = mapRect.left + mapRect.width() * (c.toFloat() / cols.toFloat())
                canvas.drawLine(x, mapRect.top + 16f, x, mapRect.bottom - 16f, strokePaint)
            }
            for (r in 1 until rows) {
                val y = mapRect.top + mapRect.height() * (r.toFloat() / rows.toFloat())
                canvas.drawLine(mapRect.left + 16f, y, mapRect.right - 16f, y, strokePaint)
            }
        }
        strokePaint.color = palette.borderArgb
        strokePaint.strokeWidth = 3f
        strokePaint.pathEffect = null
        canvas.drawRoundRect(mapRect, 36f, 36f, strokePaint)

        // When rendering fallback without a MapLibre snapshot, draw projected segments + privacy ring directly.
        if (!hasRealSnapshot) {
            if (spec.showPrivacyZoneChip) {
                val markers = spec.geometry.gapMarkers.ifEmpty {
                    listOf(PostcardCanvasPoint(mapRect.left + mapRect.width() * 0.28f, mapRect.top + mapRect.height() * 0.68f))
                }
                val zoneRadius = 86f
                for (center in markers) {
                    fillPaint.color = palette.privacyFillArgb
                    canvas.drawCircle(center.x, center.y, zoneRadius, fillPaint)
                    strokePaint.color = palette.privacyStrokeArgb
                    strokePaint.strokeWidth = 4f
                    strokePaint.pathEffect = DashPathEffect(floatArrayOf(18f, 12f), 0f)
                    canvas.drawCircle(center.x, center.y, zoneRadius, strokePaint)
                }
                strokePaint.pathEffect = null
            }

            // Draw each masked <trkseg> independently (ZERO bridging chords across clipped Privacy Zones)
            for (segment in spec.geometry.segments) {
                if (segment.size >= 2) {
                    val path = Path().apply {
                        moveTo(segment[0].x, segment[0].y)
                        for (idx in 1 until segment.size) {
                            lineTo(segment[idx].x, segment[idx].y)
                        }
                    }
                    strokePaint.color = palette.haloArgb
                    strokePaint.strokeWidth = 22f
                    canvas.drawPath(path, strokePaint)

                    strokePaint.color = palette.corridorArgb
                    strokePaint.strokeWidth = 13f
                    canvas.drawPath(path, strokePaint)
                } else if (segment.size == 1) {
                    fillPaint.color = palette.corridorArgb
                    canvas.drawCircle(segment[0].x, segment[0].y, 12f, fillPaint)
                }
            }

            // Start & finish pins on surviving segments
            val firstSegment = spec.geometry.segments.firstOrNull()
            val lastSegment = spec.geometry.segments.lastOrNull()
            if (firstSegment != null && firstSegment.isNotEmpty()) {
                val startPt = firstSegment.first()
                fillPaint.color = palette.haloArgb
                canvas.drawCircle(startPt.x, startPt.y, 18f, fillPaint)
                fillPaint.color = palette.corridorArgb
                canvas.drawCircle(startPt.x, startPt.y, 11f, fillPaint)
            }
            if (lastSegment != null && lastSegment.isNotEmpty()) {
                val endPt = lastSegment.last()
                fillPaint.color = palette.haloArgb
                canvas.drawCircle(endPt.x, endPt.y, 20f, fillPaint)
                fillPaint.color = palette.accentAmberArgb
                canvas.drawCircle(endPt.x, endPt.y, 13f, fillPaint)
            }
        }

        // Conditional Privacy Zone chip inside map card
        if (spec.showPrivacyZoneChip) {
            val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                textSize = 24f
                color = palette.inverseInkArgb
            }
            val chipLabel = "ДОМ СКРЫТ"
            val chipW = chipPaint.measureText(chipLabel) + 40f
            val chipRect = RectF(mapRect.left + 32f, mapRect.bottom - 168f, mapRect.left + 32f + chipW, mapRect.bottom - 116f)
            fillPaint.color = palette.privacyStrokeArgb
            canvas.drawRoundRect(chipRect, 14f, 14f, fillPaint)
            canvas.drawText(chipLabel, chipRect.left + 20f, chipRect.centerY() + 8f, chipPaint)
        }

        // Map bottom overlay badge (privacy status + OSM attribution)
        val badgeRect = RectF(mapRect.left + 28f, mapRect.bottom - 92f, mapRect.right - 28f, mapRect.bottom - 28f)
        fillPaint.color = palette.dockArgb
        canvas.drawRoundRect(badgeRect, 20f, 20f, fillPaint)
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            textSize = 24f
            color = palette.inkSecondaryArgb
        }
        canvas.drawText(spec.privacyBadgeText, badgeRect.left + 24f, badgeRect.centerY() + 8f, badgeTextPaint)
        val osmW = badgeTextPaint.measureText(spec.attributionText)
        canvas.drawText(spec.attributionText, badgeRect.right - osmW - 24f, badgeRect.centerY() + 8f, badgeTextPaint)

        // Stats dock card
        val dockRect = RectF(64f, 1356f, width - 64f, height - 64f)
        fillPaint.color = palette.dockArgb
        canvas.drawRoundRect(dockRect, 36f, 36f, fillPaint)
        strokePaint.color = palette.borderArgb
        strokePaint.strokeWidth = 3f
        canvas.drawRoundRect(dockRect, 36f, 36f, strokePaint)

        val heroPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = 72f
            color = palette.accentAmberArgb
        }
        canvas.drawText(spec.heroMetricText, dockRect.left + 44f, dockRect.top + 124f, heroPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = 44f
            color = palette.inkPrimaryArgb
        }
        val clippedTitle = if (spec.rideTitle.length > 34) "${spec.rideTitle.take(33)}…" else spec.rideTitle
        canvas.drawText(clippedTitle, dockRect.left + 44f, dockRect.top + 206f, titlePaint)

        val subMono = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = 28f
            color = palette.corridorArgb
        }
        canvas.drawText("TRAVERSE · TRAVERSE.BIKE", dockRect.left + 44f, dockRect.top + 292f, subMono)

        val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT
            textSize = 30f
            color = palette.inkSecondaryArgb
        }
        canvas.drawText(spec.privacySummaryText, dockRect.left + 44f, dockRect.top + 362f, captionPaint)
        canvas.drawText(spec.attributionText, dockRect.left + 44f, dockRect.bottom - 44f, badgeTextPaint)
    }

    fun renderMilestone9x16Bitmap(
        spec: MilestonePostcardSpec,
        theme: TvTheme = TvTheme.AtlasDark,
    ): Bitmap? {
        val width = PostcardGeometryLayout.POSTCARD_WIDTH_PX
        val height = PostcardGeometryLayout.POSTCARD_HEIGHT_PX
        val bitmap = runCatching {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        }.getOrNull() ?: return null
        val palette = PostcardPalette.fromTheme(theme)
        val mapRect = RectF(64f, 176f, width - 64f, 1320f)
        val canvas = Canvas(bitmap)
        drawMilestonePostcard(canvas, width.toFloat(), height.toFloat(), mapRect, spec, palette)
        return bitmap
    }

    fun renderMilestone9x16Png(
        cacheDir: File,
        spec: MilestonePostcardSpec,
        theme: TvTheme = TvTheme.AtlasDark,
    ): File? {
        val bitmap = renderMilestone9x16Bitmap(spec = spec, theme = theme) ?: return null
        return try {
            val exportDir = File(cacheDir, SHARED_EXPORTS_DIR)
            exportDir.mkdirs()
            val outFile = File(exportDir, "traverse-milestone-9x16.png")
            FileOutputStream(outFile).use { stream ->
                val ok = bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                stream.flush()
                if (!ok) return null
            }
            outFile
        } finally {
            bitmap.recycle()
        }
    }

    private fun drawMilestonePostcard(
        canvas: Canvas,
        width: Float,
        height: Float,
        mapRect: RectF,
        spec: MilestonePostcardSpec,
        palette: PostcardPalette,
    ) {
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        fillPaint.color = palette.backgroundArgb
        canvas.drawRect(0f, 0f, width, height, fillPaint)

        // Header inverse pill
        val headerRect = RectF(64f, 64f, width - 64f, 144f)
        fillPaint.color = palette.inversePillArgb
        canvas.drawRoundRect(headerRect, 40f, 40f, fillPaint)

        val monoBold = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = 26f
            color = palette.inverseInkArgb
        }
        canvas.drawText("TRAVERSE · ВЕХА АТЛАСА", headerRect.left + 32f, headerRect.centerY() + 9f, monoBold)
        val badgeWidth = monoBold.measureText(spec.headerBadgeText)
        canvas.drawText(spec.headerBadgeText, headerRect.right - badgeWidth - 32f, headerRect.centerY() + 9f, monoBold)

        // Cartographic map card surface
        fillPaint.color = palette.cardArgb
        canvas.drawRoundRect(mapRect, 36f, 36f, fillPaint)
        strokePaint.color = palette.borderArgb
        strokePaint.strokeWidth = 3f
        strokePaint.pathEffect = null
        canvas.drawRoundRect(mapRect, 36f, 36f, strokePaint)

        // Subtle topo coordinate grid
        val cols = 6
        val rows = 8
        strokePaint.color = palette.borderArgb
        strokePaint.strokeWidth = 1.5f
        for (c in 1 until cols) {
            val x = mapRect.left + mapRect.width() * (c.toFloat() / cols.toFloat())
            canvas.drawLine(x, mapRect.top + 16f, x, mapRect.bottom - 16f, strokePaint)
        }
        for (r in 1 until rows) {
            val y = mapRect.top + mapRect.height() * (r.toFloat() / rows.toFloat())
            canvas.drawLine(mapRect.left + 16f, y, mapRect.right - 16f, y, strokePaint)
        }

        // Subtle Privacy Zone masked circles (strictly when real active zones project inside the crop)
        if (spec.showPrivacyZoneChip && spec.constellation.privacyZoneMarkers.isNotEmpty()) {
            val zoneRadius = 82f
            for (center in spec.constellation.privacyZoneMarkers) {
                fillPaint.color = palette.privacyFillArgb
                canvas.drawCircle(center.x, center.y, zoneRadius, fillPaint)
                strokePaint.color = palette.privacyStrokeArgb
                strokePaint.strokeWidth = 4f
                strokePaint.pathEffect = DashPathEffect(floatArrayOf(18f, 12f), 0f)
                canvas.drawCircle(center.x, center.y, zoneRadius, strokePaint)
            }
            strokePaint.pathEffect = null
        }

        // Draw masked shareable hex constellation (non-island first, then largest Territory Island + amber frontier)
        val dots = spec.constellation.dots
        val hexRadius = when {
            dots.size <= 30 -> 26f
            dots.size <= 150 -> 18f
            dots.size <= 600 -> 12f
            else -> 8f
        }
        for (dot in dots) {
            if (dot.isLargestIsland) continue
            val hexPath = buildHexPath(dot.x, dot.y, hexRadius)
            fillPaint.color = palette.corridorArgb
            fillPaint.alpha = 115
            canvas.drawPath(hexPath, fillPaint)
            fillPaint.alpha = 255
        }
        for (dot in dots) {
            if (!dot.isLargestIsland) continue
            val hexPath = buildHexPath(dot.x, dot.y, hexRadius * 1.08f)
            fillPaint.color = if (dot.isFrontier) palette.accentAmberArgb else palette.corridorArgb
            fillPaint.alpha = if (dot.isFrontier) 210 else 195
            canvas.drawPath(hexPath, fillPaint)
            fillPaint.alpha = 255
            strokePaint.color = if (dot.isFrontier) palette.accentAmberArgb else palette.haloArgb
            strokePaint.strokeWidth = if (dot.isFrontier) 4f else 2f
            canvas.drawPath(hexPath, strokePaint)
        }

        // Region milestone tag inside top-left of map card
        val milestoneTagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = 26f
            color = palette.inverseInkArgb
        }
        val tagW = milestoneTagPaint.measureText(spec.achievementBadgeText) + 44f
        val tagRect = RectF(mapRect.left + 28f, mapRect.top + 28f, min(mapRect.right - 28f, mapRect.left + 28f + tagW), mapRect.top + 84f)
        fillPaint.color = palette.inversePillArgb
        canvas.drawRoundRect(tagRect, 20f, 20f, fillPaint)
        canvas.drawText(spec.achievementBadgeText, tagRect.left + 22f, tagRect.centerY() + 9f, milestoneTagPaint)

        // Conditional Privacy Zone chip inside map card
        if (spec.showPrivacyZoneChip) {
            val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                textSize = 24f
                color = palette.inverseInkArgb
            }
            val chipLabel = "ДОМ СКРЫТ"
            val chipW = chipPaint.measureText(chipLabel) + 40f
            val chipRect = RectF(mapRect.left + 32f, mapRect.bottom - 168f, mapRect.left + 32f + chipW, mapRect.bottom - 116f)
            fillPaint.color = palette.privacyStrokeArgb
            canvas.drawRoundRect(chipRect, 14f, 14f, fillPaint)
            canvas.drawText(chipLabel, chipRect.left + 20f, chipRect.centerY() + 8f, chipPaint)
        }

        // Bottom overlay badge (privacy status + OSM attribution)
        val badgeRect = RectF(mapRect.left + 28f, mapRect.bottom - 92f, mapRect.right - 28f, mapRect.bottom - 28f)
        fillPaint.color = palette.dockArgb
        canvas.drawRoundRect(badgeRect, 20f, 20f, fillPaint)
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            textSize = 24f
            color = palette.inkSecondaryArgb
        }
        canvas.drawText(spec.privacyBadgeText, badgeRect.left + 24f, badgeRect.centerY() + 8f, badgeTextPaint)
        val osmW = badgeTextPaint.measureText(spec.attributionText)
        canvas.drawText(spec.attributionText, badgeRect.right - osmW - 24f, badgeRect.centerY() + 8f, badgeTextPaint)

        // Tactile bottom stats dock
        val dockRect = RectF(64f, 1356f, width - 64f, height - 64f)
        fillPaint.color = palette.dockArgb
        canvas.drawRoundRect(dockRect, 36f, 36f, fillPaint)
        strokePaint.color = palette.borderArgb
        strokePaint.strokeWidth = 3f
        canvas.drawRoundRect(dockRect, 36f, 36f, strokePaint)

        val heroPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = 68f
            color = palette.accentAmberArgb
        }
        canvas.drawText(spec.islandStatText, dockRect.left + 44f, dockRect.top + 118f, heroPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = 42f
            color = palette.inkPrimaryArgb
        }
        val clippedHeadline = if (spec.headlineText.length > 36) "${spec.headlineText.take(35)}…" else spec.headlineText
        canvas.drawText(clippedHeadline, dockRect.left + 44f, dockRect.top + 196f, titlePaint)

        val subMono = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = 28f
            color = palette.corridorArgb
        }
        canvas.drawText(spec.unlockedHexesText, dockRect.left + 44f, dockRect.top + 266f, subMono)

        val brandMono = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            textSize = 25f
            color = palette.inkSecondaryArgb
        }
        canvas.drawText("TRAVERSE · TRAVERSE.BIKE", dockRect.left + 44f, dockRect.top + 332f, brandMono)

        val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT
            textSize = 28f
            color = palette.inkSecondaryArgb
        }
        canvas.drawText(spec.privacySummaryText, dockRect.left + 44f, dockRect.top + 394f, captionPaint)
        canvas.drawText(spec.attributionText, dockRect.left + 44f, dockRect.bottom - 44f, badgeTextPaint)
    }

    private fun buildHexPath(cx: Float, cy: Float, radius: Float): Path {
        val path = Path()
        for (i in 0 until 6) {
            val angle = (PI / 3.0) * i - (PI / 6.0)
            val px = cx + (radius * cos(angle)).toFloat()
            val py = cy + (radius * sin(angle)).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        return path
    }
}

data class MilestoneHexDot(
    val x: Float,
    val y: Float,
    val isLargestIsland: Boolean,
    val isFrontier: Boolean,
)

data class MilestoneProjectedConstellation(
    val dots: List<MilestoneHexDot>,
    val privacyZoneMarkers: List<PostcardCanvasPoint>,
    val maskedOutHexCount: Int,
) {
    override fun toString(): String = "MilestoneProjectedConstellation(<redacted>)"
}

data class MilestonePostcardSpec(
    val regionName: String,
    val headlineText: String,
    val islandStatText: String,
    val unlockedHexesText: String,
    val achievementBadgeText: String,
    val headerBadgeText: String,
    val privacyBadgeText: String,
    val privacySummaryText: String,
    val showPrivacyZoneChip: Boolean,
    val attributionText: String,
    val constellation: MilestoneProjectedConstellation,
) {
    override fun toString(): String = "MilestonePostcardSpec(<redacted>)"
}

object MilestonePostcardLayout {
    const val PRIVACY_ZONE_BUFFER_METERS: Double = 100.0
    private const val MAX_RENDERED_HEXES: Int = 900

    // INVARIANT: Apple 5.1.3 & ADR-003 §2.5 — exclude APPLE_HEALTHKIT-only hexes and mask all active Privacy Zone circles (+100m buffer).
    fun filterPrivacySafeShareableHexes(
        unlockedHexes: Iterable<Hex>,
        activePrivacyZones: List<PrivacyZone>,
        hexCenterResolver: (HexId) -> GeoCoordinate?,
    ): Pair<List<Pair<HexId, GeoCoordinate>>, Int> {
        val activeZones = activePrivacyZones.filter { it.active }
        val kept = ArrayList<Pair<HexId, GeoCoordinate>>()
        var maskedOut = 0
        for (hex in unlockedHexes) {
            if (!hex.isSocialAndBackupEligible) continue
            val center = hexCenterResolver(hex.id) ?: continue
            if (!center.latDeg.isFinite() || !center.lonDeg.isFinite()) continue
            val insidePrivacyZone = activeZones.any { zone ->
                val threshold = zone.radiusMeters + PRIVACY_ZONE_BUFFER_METERS
                haversineMeters(
                    center.latDeg,
                    center.lonDeg,
                    zone.effectiveCenterLatDeg,
                    zone.effectiveCenterLonDeg,
                ) <= threshold
            }
            if (insidePrivacyZone) {
                maskedOut += 1
            } else {
                kept.add(hex.id to center)
            }
        }
        return kept to maskedOut
    }

    fun projectMaskedHexConstellation(
        unlockedHexes: Iterable<Hex>,
        largestIslandHexIds: Set<HexId>,
        activePrivacyZones: List<PrivacyZone>,
        hexCenterResolver: (HexId) -> GeoCoordinate?,
        neighborResolver: HexNeighborResolver,
        left: Float = 64f,
        top: Float = 176f,
        width: Float = PostcardGeometryLayout.POSTCARD_WIDTH_PX - 128f,
        height: Float = 1144f,
        paddingRatio: Float = 0.14f,
    ): MilestoneProjectedConstellation {
        val (surviving, maskedOutCount) = filterPrivacySafeShareableHexes(
            unlockedHexes = unlockedHexes,
            activePrivacyZones = activePrivacyZones,
            hexCenterResolver = hexCenterResolver,
        )
        if (surviving.isEmpty() || width <= 0f || height <= 0f) {
            return MilestoneProjectedConstellation(
                dots = emptyList(),
                privacyZoneMarkers = emptyList(),
                maskedOutHexCount = maskedOutCount,
            )
        }

        // Prioritize largest island hexes if constellation exceeds visual cap
        val capped = if (surviving.size <= MAX_RENDERED_HEXES) {
            surviving
        } else {
            val islandFirst = surviving.filter { it.first in largestIslandHexIds }
            val rest = surviving.filter { it.first !in largestIslandHexIds }
            val step = max(1, (islandFirst.size + rest.size) / MAX_RENDERED_HEXES)
            (islandFirst + rest).filterIndexed { idx, _ -> idx % step == 0 }.take(MAX_RENDERED_HEXES)
        }

        val minLat = capped.minOf { it.second.latDeg }
        val maxLat = capped.maxOf { it.second.latDeg }
        val minLon = capped.minOf { it.second.lonDeg }
        val maxLon = capped.maxOf { it.second.lonDeg }
        val midLatRad = Math.toRadians((minLat + maxLat) * 0.5)
        val lonScale = cos(midLatRad).coerceIn(0.15, 1.0)
        val spanX = max((maxLon - minLon) * lonScale, 1e-4)
        val spanY = max(maxLat - minLat, 1e-4)

        val padX = width * paddingRatio.coerceIn(0.05f, 0.30f)
        val padY = height * paddingRatio.coerceIn(0.05f, 0.30f)
        val drawW = (width - padX * 2f).coerceAtLeast(1f)
        val drawH = (height - padY * 2f).coerceAtLeast(1f)
        val scale = min(drawW.toDouble() / spanX, drawH.toDouble() / spanY)

        val projectedW = (spanX * scale).toFloat()
        val projectedH = (spanY * scale).toFloat()
        val offsetX = left + padX + (drawW - projectedW) * 0.5f
        val offsetY = top + padY + (drawH - projectedH) * 0.5f

        val dots = capped.map { (hexId, coord) ->
            val x = offsetX + ((coord.lonDeg - minLon) * lonScale * scale).toFloat()
            val y = offsetY + ((maxLat - coord.latDeg) * scale).toFloat()
            val isIsland = hexId in largestIslandHexIds
            val isFrontier = isIsland && neighborResolver.neighborsOf(hexId).any { neighbor ->
                neighbor != hexId && neighbor !in largestIslandHexIds
            }
            MilestoneHexDot(x = x, y = y, isLargestIsland = isIsland, isFrontier = isFrontier)
        }

        val activeZones = activePrivacyZones.filter { it.active }
        val zoneMarkers = activeZones.mapNotNull { zone ->
            val x = offsetX + ((zone.effectiveCenterLonDeg - minLon) * lonScale * scale).toFloat()
            val y = offsetY + ((maxLat - zone.effectiveCenterLatDeg) * scale).toFloat()
            if (x in left..(left + width) && y in top..(top + height)) {
                PostcardCanvasPoint(x = x, y = y)
            } else {
                null
            }
        }

        return MilestoneProjectedConstellation(
            dots = dots,
            privacyZoneMarkers = zoneMarkers,
            maskedOutHexCount = maskedOutCount,
        )
    }

    fun buildSpec(
        regionName: String,
        evaluation: TerritoryMilestoneEvaluation,
        unlockedHexes: Iterable<Hex>,
        activePrivacyZones: List<PrivacyZone>,
        hexCenterResolver: (HexId) -> GeoCoordinate?,
        neighborResolver: HexNeighborResolver,
        mapLeft: Float = 64f,
        mapTop: Float = 176f,
        mapWidth: Float = PostcardGeometryLayout.POSTCARD_WIDTH_PX - 128f,
        mapHeight: Float = 1144f,
    ): MilestonePostcardSpec {
        val activeZones = activePrivacyZones.filter { it.active }
        val hasPrivacyZone = activeZones.isNotEmpty()
        val safeRegion = regionName.trim().ifEmpty { "Атлас" }
        val masteryPct = evaluation.activePackMasteryPercent.roundToInt().coerceIn(0, 100)
        val reachedMilestone = TerritoryMilestoneEvaluator.REGION_MASTERY_PERCENT_THRESHOLDS
            .lastOrNull { masteryPct >= it }
        val nextMilestone = TerritoryMilestoneEvaluator.REGION_MASTERY_PERCENT_THRESHOLDS
            .firstOrNull { masteryPct < it }

        val headline = if (reachedMilestone != null) {
            "${safeRegion.uppercase()} · ОСВОЕНО $reachedMilestone%"
        } else {
            "${safeRegion.uppercase()} · $masteryPct% (ЦЕЛЬ ${nextMilestone ?: 90}%)"
        }
        val islandCount = evaluation.islandStats.largestIslandCount
        val unlockedAchievements = evaluation.unlockedAchievements.size
        val totalAchievements = evaluation.achievements.size
        val achievementBadge = if (reachedMilestone != null) {
            "ВЕХА $reachedMilestone% · $unlockedAchievements/$totalAchievements ДОСТИЖЕНИЙ"
        } else {
            "ДОСТИЖЕНИЯ · $unlockedAchievements/$totalAchievements"
        }

        val constellation = projectMaskedHexConstellation(
            unlockedHexes = unlockedHexes,
            largestIslandHexIds = evaluation.islandStats.largestIslandHexIds,
            activePrivacyZones = activeZones,
            hexCenterResolver = hexCenterResolver,
            neighborResolver = neighborResolver,
            left = mapLeft,
            top = mapTop,
            width = mapWidth,
            height = mapHeight,
        )

        return MilestonePostcardSpec(
            regionName = safeRegion,
            headlineText = headline,
            islandStatText = "ОСТРОВ · $islandCount ГЕКСОВ",
            unlockedHexesText = "${evaluation.shareableHexCount} ГЕКСОВ H3 · ${evaluation.islandStats.totalIslandCount} ОСТР.",
            achievementBadgeText = achievementBadge,
            headerBadgeText = if (hasPrivacyZone) "ДОМ СКРЫТ" else "ЗОНА НЕ ЗАДАНА",
            privacyBadgeText = if (hasPrivacyZone) "Privacy Zone скрыта" else "Privacy Zone не задана",
            privacySummaryText = if (hasPrivacyZone) {
                "Зона «Дом» скрыта (+100 м буфер) · 100% локальный рендер"
            } else {
                "Privacy Zone не задана · 100% локальный рендер"
            },
            showPrivacyZoneChip = hasPrivacyZone,
            attributionText = PostcardGeometryLayout.OSM_ATTRIBUTION_TEXT,
            constellation = constellation,
        )
    }

    private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2.0) * sin(dLat / 2.0) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2.0) * sin(dLon / 2.0)
        return 2.0 * r * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
    }
}
