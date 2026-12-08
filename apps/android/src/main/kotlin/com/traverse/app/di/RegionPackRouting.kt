package com.traverse.app.di

import com.traverse.adapters.nativebridge.NativeLoaderConfig
import com.traverse.adapters.nativebridge.NativeRoutingAdapter
import java.io.File
import org.json.JSONObject

internal object RegionPackRouting {
    private external fun assemble(path: String, epoch: String, directory: String): String?

    suspend fun open(pack: File, cache: File, adapter: NativeRoutingAdapter): Boolean {
        if (adapter.isOpen()) return true
        val manifest = File(pack, "manifest.json")
        val archive = File(pack, "routing.tar")
        if (!archive.isFile || !manifest.isFile) return false
        val epoch =
            runCatching { JSONObject(manifest.readText()).getString("graph_epoch_id") }.getOrNull()
                ?: return false
        val output = File(cache, "routing")
        if (!output.isDirectory && !output.mkdirs()) return false
        System.loadLibrary(NativeLoaderConfig.UNIFIED_LIBRARY_NAME)
        val combined = assemble(archive.path, epoch, output.path) ?: return false
        return adapter.open(combined)
    }
}
