package com.moneylens.app.ui.components

import android.os.Trace
import android.os.Debug
import android.os.SystemClock
import com.moneylens.app.BuildConfig
import com.moneylens.app.navigation.NavigationFrameProbe
import java.util.concurrent.ConcurrentLinkedQueue

private val tabWorkSamples = ConcurrentLinkedQueue<String>()

internal fun drainTabWork(): String = buildString {
    while (true) appendLine(tabWorkSamples.poll() ?: break)
}

/** Synchronous sections must begin and end on the same thread. */
internal inline fun <T> traceTabWork(name: String, block: () -> T): T {
    if (!BuildConfig.DEBUG) return block()
    val started = beginTabWork(name)
    return try { block() } finally { endTabWork(started) }
}

internal data class TabWorkStart(val name: String, val wall: Long, val cpu: Long)

internal fun beginTabWork(name: String): TabWorkStart? {
    if (!BuildConfig.DEBUG || NavigationFrameProbe.runId == null) return null
    Trace.beginSection("MoneyLens:$name")
    return TabWorkStart(name, SystemClock.elapsedRealtimeNanos(), Debug.threadCpuTimeNanos())
}

internal fun endTabWork(start: TabWorkStart?) {
    if (start == null) return
    val wall = (SystemClock.elapsedRealtimeNanos() - start.wall) / 1e6
    val cpu = (Debug.threadCpuTimeNanos() - start.cpu) / 1e6
    Trace.endSection()
    if (wall >= 1.0 && tabWorkSamples.size < 256) {
        tabWorkSamples.add("${start.name}\t%.2f\t%.2f".format(java.util.Locale.US, wall, cpu))
    }
}
