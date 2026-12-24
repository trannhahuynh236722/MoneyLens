package com.moneylens.app.navigation

import android.os.Build
import android.os.SystemClock
import android.os.Trace
import android.util.Log
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import com.moneylens.app.BuildConfig
import com.moneylens.app.ui.components.drainTabWork
import java.util.concurrent.Executors

/** Opt-in debug measurement from a tab click to the destination's first submitted frame. */
internal object NavigationFrameProbe {
    var runId: String? = null
    private var sequence = 0
    private var pending: Pair<String, Long>? = null
    private val writer by lazy { Executors.newSingleThreadExecutor() }

    fun begin(route: String) {
        if (!BuildConfig.DEBUG || runId == null) return
        pending = route to SystemClock.elapsedRealtimeNanos()
        sequence++
        if (Build.VERSION.SDK_INT >= 29) Trace.beginAsyncSection("MoneyLensTab:$route", sequence)
        Log.i("MoneyLensNavProbe", "run=$runId begin=$sequence route=$route")
    }

    fun composed(route: String, view: View) {
        val run = runId ?: return
        val (target, started) = pending ?: return
        if (target != route) return
        pending = null
        val index = sequence
        val output = java.io.File(view.context.applicationContext.filesDir, "nav-probe.tsv")
        val report = {
            val ms = (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0
            val work = drainTabWork()
            if (Build.VERSION.SDK_INT >= 29) Trace.endAsyncSection("MoneyLensTab:$route", index)
            val line = "$run\t$index\t$route\t${"%.1f".format(java.util.Locale.US, ms)}\n"
            writer.execute {
                output.appendText(line)
                if (work.isNotEmpty()) java.io.File(output.parentFile, "nav-probe-work.tsv")
                    .appendText(work.lineSequence().filter { it.isNotEmpty() }.joinToString("") { "$run\t$index\t$route\t$it\n" })
            }
            Log.i("MoneyLensNavProbe", line.trim())
        }
        if (Build.VERSION.SDK_INT >= 29 && view.isHardwareAccelerated) {
            view.viewTreeObserver.registerFrameCommitCallback { report() }
            view.postInvalidateOnAnimation()
        } else {
            view.postOnAnimation { report() }
        }
    }
}

@Composable
internal fun NavigationFrameProbe(route: String) {
    if (!BuildConfig.DEBUG) return
    val view = LocalView.current
    SideEffect { NavigationFrameProbe.composed(route, view) }
}
