package com.moneylens.app.ui.components

import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Keeps immutable tab projections while navigation removes and restores destinations. */
internal object TabProjectionCache {
    private val entries = LruCache<List<Any?>, Any>(16)
    private var session: Long? = null

    @Synchronized fun sessionChanged(loginId: Long?) {
        if (session != loginId) {
            entries.evictAll()
            TabThumbnailCache.clear()
            session = loginId
        }
    }

    @Synchronized fun get(key: List<Any?>): Any? = entries.get(key)
    @Synchronized fun put(key: List<Any?>, value: Any) { entries.put(key, value) }
}

@Composable
internal fun <T : Any> rememberTabProjection(key: List<Any?>, calculate: () -> T): T? {
    @Suppress("UNCHECKED_CAST")
    var value by remember(key) { mutableStateOf(TabProjectionCache.get(key) as T?) }
    LaunchedEffect(key) {
        if (value == null) {
            val result = withContext(Dispatchers.IO) { traceTabWork("TabProjection.${key.firstOrNull()}") { calculate() } }
            TabProjectionCache.put(key, result)
            value = result
        }
    }
    return value
}
