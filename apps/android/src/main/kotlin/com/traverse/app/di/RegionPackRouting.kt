package com.traverse.app.di

import com.traverse.adapters.nativebridge.NativeLoaderConfig
import com.traverse.adapters.nativebridge.NativeRoutingAdapter
import java.io.File
import org.json.JSONObject

internal class RegionPackRouting(
    private val packDirectoryProvider: () -> File,
    private val cache: File,
    private val adapter: NativeRoutingAdapter,
) {
    private var preparedPackPath: String? = null
    private var preparedManifest: String? = null
    private var preparedPath: String? = null

    private external fun assemble(path: String, epoch: String, directory: String): String?

    suspend fun open(): Boolean {
        val pack = packDirectoryProvider()
        val manifest = File(pack, "manifest.json")
        val archive = File(pack, "routing.tar")
        if (!archive.isFile || !manifest.isFile) return false
        val manifestText = runCatching { manifest.readText() }.getOrNull() ?: return false
        val packPath = pack.absolutePath
        val isSamePack = preparedPackPath == packPath && preparedManifest == manifestText
        if (isSamePack && adapter.isOpen()) return true
        val cached = preparedPath
        if (isSamePack && cached != null && File(cached).isFile && adapter.open(cached)) {
            return true
        }
        val epoch = runCatching { JSONObject(manifestText).getString("graph_epoch_id") }
            .getOrNull() ?: return false
        val output = File(cache, "routing")
        if (!output.isDirectory && !output.mkdirs()) return false
        System.loadLibrary(NativeLoaderConfig.UNIFIED_LIBRARY_NAME)
        val combined = assemble(archive.path, epoch, output.path) ?: return false
        if (!adapter.open(combined)) return false
        preparedPackPath = packPath
        preparedPath = combined
        preparedManifest = manifestText
        return true
    }
}
