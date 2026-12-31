package com.traverse.app.ui.io

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.traverse.designsystem.generated.TvTheme
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.privacy.UnifiedExportSnapshot
import com.traverse.domain.quest.PlannedRouteGpxSerializer
import com.traverse.domain.quest.SelectedRouteHex
import java.io.File
import java.time.Instant
import java.util.Locale

data class PreparedShareArtifact(
    val gpxFile: File,
    val summaryText: String,
    val trimmedMeters: Int,
    val postcardFile: File? = null,
)

object AndroidShareExportGateway {
    private const val SHARED_EXPORTS_DIR = "shared_exports"

    // INVARIANT: ADR-003 §2.5 — serialize strictly from UnifiedExportSnapshot.maskedTrackSegments (already clipped with jitter).
    fun buildMaskedGpxXml(
        rideTitle: String,
        snapshot: UnifiedExportSnapshot,
    ): String {
        val safeTitle = escapeXml(rideTitle.ifBlank { "TraVerse Ride" })
        val sb = StringBuilder(2048)
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"TraVerse\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        sb.append("  <trk>\n")
        sb.append("    <name>").append(safeTitle).append("</name>\n")
        for (segment in snapshot.maskedTrackSegments) {
            if (segment.points.isEmpty()) continue
            sb.append("    <trkseg>\n")
            for (pt in segment.points) {
                sb.append("      <trkpt lat=\"")
                    .append(String.format(Locale.US, "%.6f", pt.latDeg))
                    .append("\" lon=\"")
                    .append(String.format(Locale.US, "%.6f", pt.lonDeg))
                    .append("\">")
                val alt = pt.altitudeMeters
                if (alt != null && alt.isFinite()) {
                    sb.append("<ele>").append(String.format(Locale.US, "%.1f", alt)).append("</ele>")
                }
                if (pt.timestampMs > 0L) {
                    sb.append("<time>").append(Instant.ofEpochMilli(pt.timestampMs)).append("</time>")
                }
                sb.append("</trkpt>\n")
            }
            sb.append("    </trkseg>\n")
        }
        sb.append("  </trk>\n")
        sb.append("</gpx>\n")
        return sb.toString()
    }

    fun buildShareSummaryText(
        rideTitle: String,
        distanceKmText: String,
        snapshot: UnifiedExportSnapshot,
        activePrivacyZoneCount: Int = snapshot.appliedZoneIds.size,
        confirmedNewHexCount: Int? = null,
    ): String {
        val title = rideTitle.ifBlank { "Заезд TraVerse" }
        val trimMeters = snapshot.appliedTrimMeters.toInt().coerceAtLeast(0)
        val zoneCount = maxOf(activePrivacyZoneCount, snapshot.appliedZoneIds.size)
        val privacyLine = if (zoneCount > 0) {
            "Privacy Zone: скрыто $zoneCount зон (обрезка $trimMeters м)"
        } else {
            "Privacy Zone не задана"
        }
        val metrics = listOfNotNull(title, "$distanceKmText км", postcardOpeningMetric(confirmedNewHexCount.takeIf { zoneCount == 0 }))
        return "${metrics.joinToString(" · ")}\n$privacyLine · © OpenStreetMap contributors · TraVerse"
    }

    fun prepareArtifact(
        cacheDir: File,
        rideTitle: String,
        distanceKmText: String,
        snapshot: UnifiedExportSnapshot,
        theme: TvTheme = TvTheme.AtlasDark,
        activePrivacyZoneCount: Int = snapshot.appliedZoneIds.size,
        confirmedNewHexCount: Int? = null,
        mapSnapshotBitmap: android.graphics.Bitmap? = null,
    ): PreparedShareArtifact {
        val exportDir = File(cacheDir, SHARED_EXPORTS_DIR)
        exportDir.mkdirs()
        val gpxFile = File(exportDir, "traverse-${snapshot.rideId.value}.gpx")
        gpxFile.writeText(buildMaskedGpxXml(rideTitle, snapshot), Charsets.UTF_8)
        val postcardFile = AndroidPostcardRenderer.render9x16Png(
            cacheDir = cacheDir,
            rideTitle = rideTitle,
            distanceKmText = distanceKmText,
            confirmedNewHexCount = confirmedNewHexCount,
            snapshot = snapshot,
            theme = theme,
            activePrivacyZoneCount = activePrivacyZoneCount,
            mapSnapshotBitmap = mapSnapshotBitmap,
        )
        return PreparedShareArtifact(
            gpxFile = gpxFile,
            summaryText = buildShareSummaryText(rideTitle, distanceKmText, snapshot, activePrivacyZoneCount, confirmedNewHexCount),
            trimmedMeters = snapshot.appliedTrimMeters.toInt().coerceAtLeast(0),
            postcardFile = postcardFile,
        )
    }

    fun buildShareIntent(
        gpxUri: Uri,
        postcardUri: Uri?,
        summaryText: String,
        rideTitle: String,
    ): Intent {
        val subject = "TraVerse · ${rideTitle.ifBlank { "Заезд" }}"
        return if (postcardUri != null) {
            val streams = ArrayList<Uri>(2).apply {
                add(postcardUri)
                add(gpxUri)
            }
            val clipData = ClipData.newRawUri("TraVerse Postcard 9:16", postcardUri).apply {
                addItem(ClipData.Item(gpxUri))
            }
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/png", "application/gpx+xml"))
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, summaryText)
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, streams)
                this.clipData = clipData
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND).apply {
                type = "application/gpx+xml"
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, summaryText)
                putExtra(Intent.EXTRA_STREAM, gpxUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    fun launchSharesheet(
        context: Context,
        artifact: PreparedShareArtifact,
        rideTitle: String,
    ) {
        val authority = "${context.packageName}.fileprovider"
        val gpxUri = FileProvider.getUriForFile(context, authority, artifact.gpxFile)
        val postcardUri = artifact.postcardFile
            ?.takeIf { it.isFile }
            ?.let { FileProvider.getUriForFile(context, authority, it) }
        val sendIntent = buildShareIntent(
            gpxUri = gpxUri,
            postcardUri = postcardUri,
            summaryText = artifact.summaryText,
            rideTitle = rideTitle,
        )
        val chooser = Intent.createChooser(sendIntent, "Поделиться заездом TraVerse").apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }

    fun buildPlannedRouteGpxXml(
        questTitle: String,
        routePoints: List<GeoCoordinate>,
        selectedHexes: List<SelectedRouteHex> = emptyList(),
        metadataDescription: String? = null,
        elevationResolver: ((Double, Double) -> Double?)? = null,
    ): String {
        return PlannedRouteGpxSerializer.serialize(
            routeName = questTitle.ifBlank { "TraVerse Quest" },
            routePoints = routePoints,
            selectedHexes = selectedHexes,
            metadataDescription = metadataDescription,
            elevationResolver = elevationResolver,
        )
    }

    fun preparePlannedRouteGpx(
        cacheDir: File,
        questTitle: String,
        routePoints: List<GeoCoordinate>,
        selectedHexes: List<SelectedRouteHex> = emptyList(),
        metadataDescription: String? = null,
        elevationResolver: ((Double, Double) -> Double?)? = null,
    ): File {
        require(routePoints.size >= 2) { "Маршрут ещё не построен" }
        val exportDir = File(cacheDir, SHARED_EXPORTS_DIR)
        exportDir.mkdirs()
        val gpxFile = File(exportDir, "traverse-quest.gpx")
        gpxFile.writeText(
            buildPlannedRouteGpxXml(
                questTitle = questTitle,
                routePoints = routePoints,
                selectedHexes = selectedHexes,
                metadataDescription = metadataDescription,
                elevationResolver = elevationResolver,
            ),
            Charsets.UTF_8,
        )
        return gpxFile
    }

    fun prepareManualRouteGpx(
        cacheDir: File,
        gpxXml: String,
    ): File {
        require(gpxXml.isNotBlank()) { "Маршрут ещё не построен" }
        val exportDir = File(cacheDir, SHARED_EXPORTS_DIR)
        exportDir.mkdirs()
        val gpxFile = File(exportDir, "traverse-manual-route.gpx")
        gpxFile.writeText(gpxXml, Charsets.UTF_8)
        return gpxFile
    }

    fun launchQuestGpxSharesheet(
        context: Context,
        gpxFile: File,
        questTitle: String,
    ) {
        val authority = "${context.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, gpxFile)
        val safeTitle = questTitle.ifBlank { "Велоквест TraVerse" }
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/gpx+xml"
            putExtra(Intent.EXTRA_SUBJECT, "TraVerse · $safeTitle")
            putExtra(Intent.EXTRA_TEXT, "$safeTitle · GPX для Garmin / Wahoo · TraVerse")
            putExtra(Intent.EXTRA_STREAM, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, "Экспорт квеста .GPX").apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }

    fun launchMilestonePostcardSharesheet(
        context: Context,
        pngFile: File,
        headline: String,
        summaryText: String,
    ) {
        val authority = "${context.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, pngFile)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_SUBJECT, "TraVerse · $headline")
            putExtra(Intent.EXTRA_TEXT, summaryText)
            putExtra(Intent.EXTRA_STREAM, contentUri)
            clipData = ClipData.newRawUri("TraVerse Milestone Postcard 9:16", contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, "Поделиться открыткой вехи 9:16").apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }

    fun buildTimeLapseVideoShareIntent(
        videoUri: Uri,
        summaryText: String,
    ): Intent = Intent(Intent.ACTION_SEND).apply {
        type = "video/mp4"
        putExtra(Intent.EXTRA_SUBJECT, "TraVerse · Таймлапс 9:16")
        putExtra(Intent.EXTRA_TEXT, summaryText)
        putExtra(Intent.EXTRA_STREAM, videoUri)
        clipData = ClipData.newRawUri("TraVerse Time-Lapse 9:16", videoUri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun launchTimeLapseVideoSharesheet(
        context: Context,
        mp4File: File,
        summaryText: String,
    ) {
        val authority = "${context.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, mp4File)
        val sendIntent = buildTimeLapseVideoShareIntent(contentUri, summaryText)
        val chooser = Intent.createChooser(sendIntent, "Поделиться видео таймлапса 9:16").apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }

    private fun escapeXml(value: String): String =
        value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
}
