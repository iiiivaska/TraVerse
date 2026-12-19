package com.traverse.app.di

import com.traverse.adapters.nativebridge.NativeLoaderConfig
import com.traverse.adapters.nativebridge.NativeRoutingAdapter
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal class RegionPackRouting(
    private val packDirectoryProvider: () -> File,
    private val cache: File,
    private val adapter: NativeRoutingAdapter,
    private val assembler: ((archivePath: String, epoch: String, outputDir: String) -> String?)? = null,
) {
    private var preparedPackPath: String? = null
    private var preparedManifest: String? = null
    private var preparedPath: String? = null

    private external fun assemble(path: String, epoch: String, directory: String): String?

    suspend fun open(): Boolean {
        val pack = packDirectoryProvider()
        val manifest = File(pack, "manifest.json")
        val archive = File(pack, "routing.tar")
        if (!archive.isFile || !manifest.isFile) {
            if (preparedPackPath != null && adapter.isOpen()) {
                adapter.close()
            }
            preparedPackPath = null
            preparedManifest = null
            preparedPath = null
            return false
        }
        val manifestText = runCatching { manifest.readText() }.getOrNull() ?: return false
        val packPath = pack.absolutePath
        val isSamePack = preparedPackPath == packPath && preparedManifest == manifestText
        if (isSamePack && adapter.isOpen()) return true
        val cached = preparedPath
        if (isSamePack && cached != null && File(cached).isFile && adapter.open(cached)) {
            return true
        }
        if (!isSamePack) {
            if (adapter.isOpen()) {
                adapter.close()
            }
            preparedPackPath = null
            preparedManifest = null
            preparedPath = null
        }
        val epoch = runCatching {
            val root = MANIFEST_JSON.parseToJsonElement(manifestText) as? JsonObject
            (root?.get("graph_epoch_id") as? JsonPrimitive)?.contentOrNull
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return false
        val output = File(cache, "routing")
        if (!output.isDirectory && !output.mkdirs()) return false
        val combined = if (assembler != null) {
            assembler.invoke(archive.path, epoch, output.path)
        } else {
            System.loadLibrary(NativeLoaderConfig.UNIFIED_LIBRARY_NAME)
            assemble(archive.path, epoch, output.path)
        } ?: return false
        if (!adapter.open(combined)) return false
        preparedPackPath = packPath
        preparedPath = combined
        preparedManifest = manifestText
        return true
    }

    companion object {
        private val MANIFEST_JSON = Json { ignoreUnknownKeys = true }
    }
}
