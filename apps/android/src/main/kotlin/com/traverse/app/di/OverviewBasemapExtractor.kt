package com.traverse.app.di

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID

object OverviewBasemapExtractor {
    const val ASSET_FILENAME: String = "world-overview-z0-z6.pmtiles"
    private const val FALLBACK_ASSET_PATH: String = "basemap/$ASSET_FILENAME"
    private const val OVERVIEW_DIR_NAME: String = "overview"

    fun destinationFile(noBackupFilesDir: File): File =
        File(File(noBackupFilesDir, OVERVIEW_DIR_NAME), ASSET_FILENAME)

    fun ensureExtracted(context: Context): File? {
        val destination = destinationFile(context.noBackupFilesDir)
        val assets = context.assets
        val resolvedAssetPath = resolveAssetPath(assets) ?: return destination.takeIf { it.isFile && it.length() > 0L }
        val expectedLength = runCatching {
            assets.openFd(resolvedAssetPath).use { it.length }
        }.getOrNull()?.takeIf { it > 0L }

        return runCatching {
            extractAtomicallyIfNeeded(
                sourceStreamProvider = { assets.open(resolvedAssetPath) },
                expectedSizeBytes = expectedLength,
                destinationFile = destination,
            )
        }.getOrNull()
    }

    internal fun extractAtomicallyIfNeeded(
        sourceStreamProvider: () -> InputStream,
        expectedSizeBytes: Long?,
        destinationFile: File,
    ): File {
        if (expectedSizeBytes != null &&
            expectedSizeBytes > 0L &&
            destinationFile.isFile &&
            destinationFile.length() == expectedSizeBytes
        ) {
            return destinationFile
        }
        val parent = destinationFile.parentFile
            ?: throw IOException("Overview basemap destination requires a parent directory")
        if (!parent.isDirectory && !parent.mkdirs()) {
            throw IOException("Failed to create overview basemap directory")
        }
        val tmp = File(parent, ".${destinationFile.name}.${UUID.randomUUID()}.tmp")
        try {
            var copied = 0L
            sourceStreamProvider().use { input ->
                FileOutputStream(tmp).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        copied += read
                    }
                    output.flush()
                    output.fd.sync()
                }
            }
            if (copied <= 0L) {
                throw IOException("Overview basemap asset is empty")
            }
            if (expectedSizeBytes != null && expectedSizeBytes > 0L && copied != expectedSizeBytes) {
                throw IOException("Overview basemap byte length mismatch ($copied != $expectedSizeBytes)")
            }
            atomicMove(tmp, destinationFile)
            return destinationFile
        } finally {
            if (tmp.exists()) {
                tmp.delete()
            }
        }
    }

    private fun resolveAssetPath(assets: android.content.res.AssetManager): String? {
        for (candidate in listOf(ASSET_FILENAME, FALLBACK_ASSET_PATH)) {
            val exists = runCatching {
                assets.open(candidate).use { true }
            }.getOrDefault(false)
            if (exists) return candidate
        }
        return null
    }
}
