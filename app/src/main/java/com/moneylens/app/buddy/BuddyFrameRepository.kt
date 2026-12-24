package com.moneylens.app.buddy

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class BuddyCacheStats(
    val usedBytes: Int,
    val maxBytes: Int,
    val hits: Long,
    val misses: Long,
    val evictions: Long,
    val masterFallbackCount: Long
)

class BuddyFrameRepository(
    private val assetManager: AssetManager,
    private val catalog: BuddyAnimationCatalog,
    private val assetBaseDir: String = BuddyAnimationCatalog.DEFAULT_ASSET_DIR,
    val maxCacheBytes: Int = DEFAULT_CACHE_BUDGET_BYTES
) {
    private val hits = AtomicLong(0)
    private val misses = AtomicLong(0)
    private val evictions = AtomicLong(0)
    private val masterFallbacks = AtomicLong(0)
    private val inFlight = ConcurrentHashMap<String, Deferred<Bitmap?>>()
    private val decodeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val cache = object : LruCache<String, Bitmap>(maxCacheBytes.coerceAtLeast(1024 * 1024)) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)

        override fun entryRemoved(
            evicted: Boolean,
            key: String,
            oldValue: Bitmap,
            newValue: Bitmap?
        ) {
            if (evicted) {
                evictions.incrementAndGet()
            }
        }
    }

    fun getCachedCharacterFrame(frameId: String, targetSizePx: Int = 512): Bitmap? {
        val key = characterKey(frameId, targetSizePx)
        val bmp = cache.get(key)
        if (bmp != null) hits.incrementAndGet()
        return bmp
    }

    fun getCachedMasterFrame(targetSizePx: Int = 512): Bitmap? =
        cache.get(characterKey(catalog.masterFrameId, targetSizePx))

    fun getCachedFxFrame(fxSpec: BuddyFxSpec, frameIndex: Int): Bitmap? {
        val path = fxSpec.frames.getOrNull(frameIndex) ?: return null
        val key = fxKey(path)
        val bmp = cache.get(key)
        if (bmp != null) hits.incrementAndGet()
        return bmp
    }

    suspend fun loadCharacterFrame(frameId: String, targetSizePx: Int = 512): Bitmap? {
        val key = characterKey(frameId, targetSizePx)
        cache.get(key)?.let {
            hits.incrementAndGet()
            return it
        }
        misses.incrementAndGet()

        val relPath = catalog.resolveFramePath(frameId)
        val isFallbackToMaster = !catalog.frames.containsKey(frameId)
        if (isFallbackToMaster) masterFallbacks.incrementAndGet()

        if (relPath != null) {
            val decoded = decodeCachedOffMain(key, relPath, targetSizePx)
            if (decoded != null) return decoded
        }

        // If requested frame failed to decode, fallback to master frame
        if (frameId != catalog.masterFrameId) {
            masterFallbacks.incrementAndGet()
            val masterPath = catalog.resolveMasterFramePath() ?: return null
            val masterKey = characterKey(catalog.masterFrameId, targetSizePx)
            cache.get(masterKey)?.let { return it }
            return decodeCachedOffMain(masterKey, masterPath, targetSizePx)
        }
        return null
    }

    suspend fun loadFxFrame(fxSpec: BuddyFxSpec, frameIndex: Int): Bitmap? {
        val relPath = fxSpec.frames.getOrNull(frameIndex) ?: return null
        if (!BuddyAnimationCatalog.isSafeRelativeAssetPath(relPath)) return null
        val key = fxKey(relPath)
        cache.get(key)?.let {
            hits.incrementAndGet()
            return it
        }
        misses.incrementAndGet()
        return decodeCachedOffMain(key, relPath, targetSizePx = 0)
    }

    fun preloadClip(
        scope: CoroutineScope,
        clipId: String,
        nextClipId: String? = null,
        targetSizePx: Int = 512
    ) {
        scope.launch(Dispatchers.IO) {
            val clip = catalog.resolveClip(clipId) ?: return@launch
            // Preload master frame first
            loadCharacterFrame(catalog.masterFrameId, targetSizePx)
            for (frameId in clip.frames) {
                loadCharacterFrame(frameId, targetSizePx)
            }
            if (nextClipId != null) {
                val nextClip = catalog.resolveClip(nextClipId)
                nextClip?.frames?.firstOrNull()?.let { first ->
                    loadCharacterFrame(first, targetSizePx)
                }
            }
            for (fxSpec in catalog.fxForClip(clip.id)) {
                fxSpec.frames.indices.forEach { idx ->
                    loadFxFrame(fxSpec, idx)
                }
            }
        }
    }

    fun stats(): BuddyCacheStats = BuddyCacheStats(
        usedBytes = cache.size(),
        maxBytes = cache.maxSize(),
        hits = hits.get(),
        misses = misses.get(),
        evictions = evictions.get(),
        masterFallbackCount = masterFallbacks.get()
    )

    fun clear() {
        inFlight.values.forEach { it.cancel() }
        inFlight.clear()
        cache.evictAll()
    }

    private suspend fun decodeCachedOffMain(
        cacheKey: String,
        relativePath: String,
        targetSizePx: Int
    ): Bitmap? {
        if (!BuddyAnimationCatalog.isSafeRelativeAssetPath(relativePath)) return null
        val existing = cache.get(cacheKey)
        if (existing != null) return existing

        // Shared decodes survive cancellation of an individual playback frame.
        val deferred = inFlight.computeIfAbsent(cacheKey) {
            decodeScope.async(start = CoroutineStart.LAZY) {
                decodeAssetBitmap("$assetBaseDir/$relativePath", targetSizePx)
                    ?.also { cache.put(cacheKey, it) }
            }
        }
        deferred.invokeOnCompletion { inFlight.remove(cacheKey, deferred) }
        deferred.start()
        return deferred.await()
    }

    private fun decodeAssetBitmap(assetPath: String, targetSizePx: Int): Bitmap? {
        return runCatching {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                if (targetSizePx in 1 until 512) {
                    inJustDecodeBounds = true
                    assetManager.open(assetPath).use { BitmapFactory.decodeStream(it, null, this) }
                    inSampleSize = computeSampleSize(outWidth, outHeight, targetSizePx)
                    inJustDecodeBounds = false
                }
            }
            assetManager.open(assetPath).use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
        }.getOrNull()
    }

    private fun characterKey(frameId: String, targetSizePx: Int): String =
        "char:${frameId}_$targetSizePx"

    private fun fxKey(relPath: String): String = "fx:$relPath"

    companion object {
        const val DEFAULT_CACHE_BUDGET_BYTES: Int = 24 * 1024 * 1024 // 24 MiB

        fun computeSampleSize(width: Int, height: Int, targetSizePx: Int): Int {
            if (targetSizePx <= 0 || width <= targetSizePx || height <= targetSizePx) return 1
            var sample = 1
            while ((width / (sample * 2)) >= targetSizePx && (height / (sample * 2)) >= targetSizePx) {
                sample *= 2
            }
            return sample
        }
    }
}
