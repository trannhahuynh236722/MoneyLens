package com.moneylens.app.buddy.ui

import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.moneylens.app.buddy.BuddyAssistantResult

@Composable
internal fun BuddyReadReply(reply: BuddyAssistantResult.Reply) {
    val context = LocalContext.current.applicationContext
    val owner = LocalLifecycleOwner.current
    var engine by remember(context, owner) { mutableStateOf<TextToSpeech?>(null) }
    var initialized by remember(context, owner) { mutableStateOf(false) }
    var failed by remember(reply) { mutableStateOf(false) }

    DisposableEffect(context, owner) {
        var disposed = false
        val main = Handler(Looper.getMainLooper())
        val tts = TextToSpeech(context) { status ->
            main.post {
                if (!disposed) {
                    initialized = true
                    if (status != TextToSpeech.SUCCESS) engine = null
                }
            }
        }
        engine = tts
        val lifecycle = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) tts.stop()
        }
        owner.lifecycle.addObserver(lifecycle)
        onDispose {
            disposed = true
            owner.lifecycle.removeObserver(lifecycle)
            tts.stop()
            tts.shutdown()
        }
    }

    val voice = remember(engine, initialized, reply.locale) {
        if (!initialized) null else engine?.voices.orEmpty()
            .filter { it.locale.language == reply.locale.language && it.isInstalledLocally() }
            .maxByOrNull { if (it.locale == reply.locale) Int.MAX_VALUE else it.quality }
    }
    when {
        initialized && (voice == null || failed) -> {
            Text("Thiết bị chưa có giọng đọc ngoại tuyến phù hợp.", style = MaterialTheme.typography.bodySmall)
        }
        else -> TextButton(
            enabled = voice != null,
            onClick = {
                val tts = engine ?: return@TextButton
                val selected = voice ?: return@TextButton
                if (tts.setVoice(selected) != TextToSpeech.SUCCESS ||
                    tts.speak(reply.text, TextToSpeech.QUEUE_FLUSH, null, "buddy-preview") != TextToSpeech.SUCCESS
                ) failed = true
            }
        ) { Text("Nghe câu trả lời") }
    }
}

private fun Voice.isInstalledLocally() =
    !isNetworkConnectionRequired && features.orEmpty().none { it == TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED }
