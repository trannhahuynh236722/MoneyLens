package com.moneylens.app.data.smartsnap

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.moneylens.app.BuildConfig
import java.io.File

internal sealed interface TraceSaveResult {
    data class Failed(val code: String) : TraceSaveResult
    data class Saved(
        val attemptId: String, val fileName: String, val size: Int, val sha256: String,
        val stageCount: Int, val savedAt: Long, val partial: Boolean
    ) : TraceSaveResult
}

internal object RecognitionTraceExport {
    fun supported(): Boolean = BuildConfig.DEBUG && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    fun export(context: Context, trace: TraceSaveResult.Saved): Boolean {
        if (!supported()) return false
        val resolver = context.contentResolver
        val file = File(File(context.noBackupFilesDir, ProductRecognitionTrace.DIRECTORY), trace.fileName)
        val name = "MoneyLens-RecognitionTrace-${trace.attemptId}.json"
        return runCatching {
            if (trace.fileName != "attempt-${trace.attemptId}.json" || file.length() != trace.size.toLong()) {
                return false
            }
            val bytes = file.readBytes()
            if (ProductRecognitionTrace.hashBytes(bytes) != trace.sha256) return false
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/MoneyLens QA")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: return false
            var published = false
            try {
                resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return false
                val copied = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return false
                if (!copied.contentEquals(bytes)) return false
                published = resolver.update(uri, ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }, null, null) == 1
                published
            } finally {
                if (!published) runCatching { resolver.delete(uri, null, null) }
            }
        }.getOrDefault(false)
    }
}
