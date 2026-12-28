package com.traverse.app.ui.components

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.collection.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.traverse.domain.garage.GarageBikeManifest
import com.traverse.domain.garage.GarageBikeProfileKey
import com.traverse.domain.garage.GarageBikeTurntableMath
import com.traverse.domain.quest.BikeValhallaProfile
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal interface StudioBikeAssetSource {
    fun openAsset(assetPath: String): InputStream?
}

internal class AndroidAssetManagerBikeSource(
    private val assetManager: AssetManager,
) : StudioBikeAssetSource {
    override fun openAsset(assetPath: String): InputStream? = runCatching {
        assetManager.open(assetPath)
    }.getOrNull()
}

internal fun interface StudioBikeFrameDecoder<T : Any> {
    fun decode(stream: InputStream): T?
}

internal object AndroidStudioBikeFrameDecoder : StudioBikeFrameDecoder<ImageBitmap> {
    override fun decode(stream: InputStream): ImageBitmap? = runCatching {
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPremultiplied = true
            inScaled = false
        }
        BitmapFactory.decodeStream(stream, null, options)?.asImageBitmap()
    }.getOrNull()
}

internal class StudioBikeTurntableFrameLoader<T : Any>(
    private val assetSource: StudioBikeAssetSource,
    private val frameDecoder: StudioBikeFrameDecoder<T>,
    val cacheCapacity: Int = DEFAULT_FRAME_CACHE_CAPACITY,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    init {
        require(cacheCapacity > 0) { "cacheCapacity must be positive, got $cacheCapacity" }
    }

    private val frameCache = LruCache<String, T>(cacheCapacity)
    private val manifestMutex = Mutex()
    private val decodeMutexes = ConcurrentHashMap<String, Mutex>()
    private val activeConsumers = AtomicInteger(0)

    @Volatile
    private var cachedManifest: GarageBikeManifest? = null

    @Volatile
    private var manifestLoaded: Boolean = false

    fun currentManifestOrNull(): GarageBikeManifest? = cachedManifest

    fun cachedFrameCount(): Int = frameCache.size()

    fun activeConsumerCount(): Int = activeConsumers.get()

    fun retain(): Int = activeConsumers.incrementAndGet()

    fun release(): Int {
        val remaining = activeConsumers.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
        if (remaining == 0) {
            clearFrames()
        }
        return remaining
    }

    fun getCachedFrame(
        profile: BikeValhallaProfile,
        frameIndex: Int,
        frameCount: Int = cachedManifest?.frameCount ?: GarageBikeTurntableMath.DEFAULT_FRAME_COUNT,
    ): T? {
        val key = frameCacheKey(profile, frameIndex, frameCount)
        return frameCache[key]
    }

    suspend fun loadManifest(): GarageBikeManifest? {
        if (manifestLoaded) return cachedManifest
        return manifestMutex.withLock {
            if (manifestLoaded) return@withLock cachedManifest
            val parsed = withContext(ioDispatcher) {
                runCatching {
                    assetSource.openAsset(MANIFEST_ASSET_PATH)?.use { stream ->
                        val rawJson = stream.bufferedReader(Charsets.UTF_8).readText()
                        GarageBikeManifest.parseManifestJson(rawJson)
                    }
                }.getOrNull()
            }
            cachedManifest = parsed
            manifestLoaded = true
            parsed
        }
    }

    suspend fun loadFrame(
        profile: BikeValhallaProfile,
        frameIndex: Int,
        frameCount: Int = cachedManifest?.frameCount ?: GarageBikeTurntableMath.DEFAULT_FRAME_COUNT,
    ): T? {
        val key = frameCacheKey(profile, frameIndex, frameCount)
        frameCache[key]?.let { return it }

        val mutex = decodeMutexes.computeIfAbsent(key) { Mutex() }
        return mutex.withLock {
            frameCache[key]?.let { return@withLock it }
            val assetPath = frameAssetPath(profile, frameIndex, frameCount)
            val decoded = withContext(ioDispatcher) {
                try {
                    assetSource.openAsset(assetPath)?.use { stream ->
                        frameDecoder.decode(stream)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
            }
            if (decoded != null) {
                frameCache.put(key, decoded)
            }
            decoded
        }
    }

    suspend fun prefetchWindow(
        profile: BikeValhallaProfile,
        centerFrameIndex: Int,
        frameCount: Int = cachedManifest?.frameCount ?: GarageBikeTurntableMath.DEFAULT_FRAME_COUNT,
        radius: Int = DEFAULT_PREFETCH_RADIUS,
    ) {
        val indices = buildPrefetchIndices(centerFrameIndex, frameCount, radius)
        for (idx in indices) {
            loadFrame(profile, idx, frameCount)
        }
    }

    fun launchPrefetchAround(
        scope: CoroutineScope,
        profile: BikeValhallaProfile,
        centerFrameIndex: Int,
        frameCount: Int = cachedManifest?.frameCount ?: GarageBikeTurntableMath.DEFAULT_FRAME_COUNT,
        radius: Int = DEFAULT_PREFETCH_RADIUS,
    ): Job = scope.launch(ioDispatcher) {
        prefetchWindow(
            profile = profile,
            centerFrameIndex = centerFrameIndex,
            frameCount = frameCount,
            radius = radius,
        )
    }

    fun clearFrames() {
        frameCache.evictAll()
        decodeMutexes.clear()
    }

    companion object {
        const val ASSET_ROOT_DIR: String = "garage-bikes"
        const val MANIFEST_ASSET_PATH: String = "$ASSET_ROOT_DIR/manifest.json"
        // INVARIANT: 12 decoded 800x480 ARGB_8888 frames (~18 MiB peak RAM) prevents OOM during 48-frame fast spins.
        const val DEFAULT_FRAME_CACHE_CAPACITY: Int = 12
        const val DEFAULT_PREFETCH_RADIUS: Int = 2

        fun frameRelativePath(
            profile: BikeValhallaProfile,
            frameIndex: Int,
            frameCount: Int = GarageBikeTurntableMath.DEFAULT_FRAME_COUNT,
        ): String {
            val profileKey = GarageBikeProfileKey.fromValhallaProfile(profile)
            val safeIndex = GarageBikeTurntableMath.normalizeFrameIndex(frameIndex, frameCount)
            val padded = safeIndex.toString().padStart(2, '0')
            return "${profileKey.manifestKey}/frame_$padded.webp"
        }

        fun frameAssetPath(
            profile: BikeValhallaProfile,
            frameIndex: Int,
            frameCount: Int = GarageBikeTurntableMath.DEFAULT_FRAME_COUNT,
        ): String = "$ASSET_ROOT_DIR/${frameRelativePath(profile, frameIndex, frameCount)}"

        fun frameCacheKey(
            profile: BikeValhallaProfile,
            frameIndex: Int,
            frameCount: Int = GarageBikeTurntableMath.DEFAULT_FRAME_COUNT,
        ): String = frameRelativePath(profile, frameIndex, frameCount)

        fun buildPrefetchIndices(
            centerFrameIndex: Int,
            frameCount: Int = GarageBikeTurntableMath.DEFAULT_FRAME_COUNT,
            radius: Int = DEFAULT_PREFETCH_RADIUS,
        ): List<Int> {
            if (frameCount <= 0) return emptyList()
            val safeRadius = radius.coerceAtLeast(0)
            val result = LinkedHashSet<Int>(safeRadius * 2 + 1)
            result.add(GarageBikeTurntableMath.normalizeFrameIndex(centerFrameIndex, frameCount))
            for (offset in 1..safeRadius) {
                result.add(GarageBikeTurntableMath.normalizeFrameIndex(centerFrameIndex + offset, frameCount))
                result.add(GarageBikeTurntableMath.normalizeFrameIndex(centerFrameIndex - offset, frameCount))
            }
            return result.toList()
        }
    }
}

class StudioBikeTurntableAssetLoader internal constructor(
    private val delegate: StudioBikeTurntableFrameLoader<ImageBitmap>,
) {
    val cacheCapacity: Int
        get() = delegate.cacheCapacity

    fun currentManifestOrNull(): GarageBikeManifest? = delegate.currentManifestOrNull()

    fun cachedFrameCount(): Int = delegate.cachedFrameCount()

    fun activeConsumerCount(): Int = delegate.activeConsumerCount()

    fun retain(): Int = delegate.retain()

    fun release(): Int = delegate.release()

    fun getCachedFrame(
        profile: BikeValhallaProfile,
        frameIndex: Int,
        frameCount: Int = delegate.currentManifestOrNull()?.frameCount ?: GarageBikeTurntableMath.DEFAULT_FRAME_COUNT,
    ): ImageBitmap? = delegate.getCachedFrame(profile, frameIndex, frameCount)

    suspend fun loadManifest(): GarageBikeManifest? = delegate.loadManifest()

    suspend fun loadFrame(
        profile: BikeValhallaProfile,
        frameIndex: Int,
        frameCount: Int = delegate.currentManifestOrNull()?.frameCount ?: GarageBikeTurntableMath.DEFAULT_FRAME_COUNT,
    ): ImageBitmap? = delegate.loadFrame(profile, frameIndex, frameCount)

    suspend fun prefetchWindow(
        profile: BikeValhallaProfile,
        centerFrameIndex: Int,
        frameCount: Int = delegate.currentManifestOrNull()?.frameCount ?: GarageBikeTurntableMath.DEFAULT_FRAME_COUNT,
        radius: Int = StudioBikeTurntableFrameLoader.DEFAULT_PREFETCH_RADIUS,
    ) {
        delegate.prefetchWindow(profile, centerFrameIndex, frameCount, radius)
    }

    fun launchPrefetchAround(
        scope: CoroutineScope,
        profile: BikeValhallaProfile,
        centerFrameIndex: Int,
        frameCount: Int = delegate.currentManifestOrNull()?.frameCount ?: GarageBikeTurntableMath.DEFAULT_FRAME_COUNT,
        radius: Int = StudioBikeTurntableFrameLoader.DEFAULT_PREFETCH_RADIUS,
    ): Job = delegate.launchPrefetchAround(scope, profile, centerFrameIndex, frameCount, radius)

    fun clearFrames() {
        delegate.clearFrames()
    }

    companion object {
        @Volatile
        private var sharedInstance: StudioBikeTurntableAssetLoader? = null

        fun getInstance(context: Context): StudioBikeTurntableAssetLoader {
            sharedInstance?.let { return it }
            return synchronized(this) {
                sharedInstance ?: StudioBikeTurntableAssetLoader(
                    delegate = StudioBikeTurntableFrameLoader(
                        assetSource = AndroidAssetManagerBikeSource(context.applicationContext.assets),
                        frameDecoder = AndroidStudioBikeFrameDecoder,
                        cacheCapacity = StudioBikeTurntableFrameLoader.DEFAULT_FRAME_CACHE_CAPACITY,
                        ioDispatcher = Dispatchers.IO,
                    ),
                ).also { sharedInstance = it }
            }
        }
    }
}
