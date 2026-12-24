package com.moneylens.app.ui.components

import android.graphics.Bitmap
import android.util.LruCache
import java.io.File

/** Call from an IO dispatcher. File metadata invalidates replaced thumbnails. */
internal object TabThumbnailCache {
    private data class Key(val path: String, val modified: Long, val length: Long, val width: Int, val height: Int)
    private val bitmaps = object : LruCache<Key, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: Key, value: Bitmap): Int = value.allocationByteCount
    }

    fun load(path: String, width: Int, height: Int, decode: () -> Bitmap?): Bitmap? {
        val file = File(path)
        if (!file.isFile) return null
        val key = Key(path, file.lastModified(), file.length(), width, height)
        synchronized(bitmaps) { bitmaps.get(key) }?.let { return it }
        val bitmap = decode() ?: return null
        synchronized(bitmaps) { bitmaps.put(key, bitmap) }
        return bitmap
    }

    fun clear() = synchronized(bitmaps) { bitmaps.evictAll() }
}
