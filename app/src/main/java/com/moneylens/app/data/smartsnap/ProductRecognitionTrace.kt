package com.moneylens.app.data.smartsnap

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import com.google.gson.GsonBuilder
import com.moneylens.app.BuildConfig
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID

/** One explicitly requested local QA record. No network or transaction dependencies. */
class ProductRecognitionTrace private constructor(val attemptId: String) {
    private val gson = GsonBuilder().serializeNulls().create()
    private val stages = mutableListOf<Map<String, Any?>>()
    private var invalid = false
    internal var shadowInput: ShadowOcrEvidence? = null
    internal var shadowComparison: ShadowParserComparison? = null

    internal fun capture(file: File, displayRotation: Float) = safely {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val hash = file.inputStream().buffered().use { stream ->
            val digest = MessageDigest.getInstance("SHA-256")
            val chunk = ByteArray(8192)
            while (true) {
                val count = stream.read(chunk)
                if (count < 0) break
                digest.update(chunk, 0, count)
            }
            digest.digest().hex()
        }
        val orientation = runCatching {
            ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)
        }.getOrNull()
        record("CAPTURE", hash, mapOf("width" to bounds.outWidth, "height" to bounds.outHeight,
            "mime" to bounds.outMimeType, "bytes" to file.length(), "exifOrientation" to orientation,
            "captureRotation" to null, "source" to "QUICK_SCAN_LOCAL_FILE", "displayRotation" to displayRotation))
    }

    internal fun safely(operation: () -> Unit) {
        if (!invalid) {
            try { operation() } catch (_: Exception) { invalid = true }
        }
    }

    internal fun record(
        stage: String,
        inputHash: String?,
        evidence: Map<String, Any?>,
        durationMs: Long? = null,
        errorCode: String? = null
    ) = safely {
        stages += linkedMapOf(
            "attemptId" to attemptId, "stage" to stage, "sequence" to stages.size,
            "inputHash" to inputHash, "outputHash" to hash(gson.toJson(evidence)),
            "durationMs" to durationMs, "status" to if (errorCode == null) "OK" else "ERROR",
            "errorCode" to errorCode, "evidence" to evidence
        )
    }

    internal fun image(bitmap: Bitmap, transform: String): Map<String, Any> = mapOf(
        "sha256" to pixelHash(bitmap), "width" to bitmap.width,
        "height" to bitmap.height, "transform" to transform, "hashEncoding" to "dimensions_and_ARGB32_be"
    )

    internal fun firstInputHash(): String? = stages.firstOrNull()?.get("inputHash") as? String

    internal fun outputHash(stage: String): String? =
        stages.lastOrNull { it["stage"] == stage }?.get("outputHash") as? String

    internal fun save(privateRoot: File): Boolean = saveVerified(privateRoot) is TraceSaveResult.Saved

    internal fun saveVerified(privateRoot: File): TraceSaveResult {
        fun failure(code: String) = TraceSaveResult.Failed(code)
        if (!BuildConfig.DEBUG) return failure("TRACE_DISABLED")
        if (invalid) return failure("TRACE_INVALID")
        if (stages.isEmpty()) return failure("EMPTY_STAGES")
        val savedAt = System.currentTimeMillis()
        val bytes = try {
            gson.toJson(mapOf("schemaVersion" to 1, "attemptId" to attemptId,
                "createdAtEpochMs" to savedAt, "stages" to stages)).toByteArray(Charsets.UTF_8)
        } catch (_: Exception) {
            return failure("SERIALIZATION_FAILED")
        }
        val expectedStages = setOf("CAPTURE", "ORIENTATION", "ROI", "PREPROCESSING",
            "OCR", "IMAGE_LABELING", "PARSER", "HYBRID", "UI_MAPPING")
        val partial = stages.map { it["stage"] }.toSet() != expectedStages ||
            stages.any { stage ->
                stage["status"] != "OK" || when (stage["stage"]) {
                    "OCR" -> (stage["evidence"] as? Map<*, *>)?.get("availability") != "TEXT"
                    "IMAGE_LABELING" -> stage["inputHash"] == null
                    else -> false
                }
            }
        return saveLocal(privateRoot, attemptId, bytes, stages.size, savedAt, partial)
    }

    companion object {
        private val verifierGson = GsonBuilder().serializeNulls().create()
        internal const val DIRECTORY = "product-recognition-qa"
        private const val RETENTION_MS = 7L * 24 * 60 * 60 * 1000
        private const val MAX_ATTEMPTS = 5
        private val owned = Regex("attempt-[0-9a-f-]{36}\\.json")

        internal fun newAttemptId(): String = UUID.randomUUID().toString()
        internal fun create(attemptId: String, optedIn: Boolean): ProductRecognitionTrace? =
            if (traceAllowed(BuildConfig.DEBUG, optedIn)) ProductRecognitionTrace(attemptId) else null

        internal fun traceAllowed(debug: Boolean, optedIn: Boolean): Boolean = debug && optedIn

        internal fun hash(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).hex()

        private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

        internal fun pixelHash(bitmap: Bitmap): String = pixelHash(bitmap.width, bitmap.height) { y, pixels ->
            bitmap.getPixels(pixels, 0, bitmap.width, 0, y, bitmap.width, 1)
        }

        internal fun pixelHash(width: Int, height: Int, readRow: (Int, IntArray) -> Unit): String {
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(ByteBuffer.allocate(8).putInt(width).putInt(height).array())
            val pixels = IntArray(width)
            val bytes = ByteBuffer.allocate(width * 4)
            for (y in 0 until height) {
                readRow(y, pixels)
                bytes.clear()
                for (pixel in pixels) bytes.putInt(pixel)
                digest.update(bytes.array())
            }
            return digest.digest().hex()
        }

        @Synchronized
        internal fun prune(privateRoot: File, now: Long = System.currentTimeMillis()) {
            val directory = File(privateRoot, DIRECTORY)
            val files = directory.listFiles()?.filter { it.isFile && owned.matches(it.name) }.orEmpty()
            files.filter { now - it.lastModified() >= RETENTION_MS }.forEach { it.delete() }
            files.filter { it.exists() }.sortedWith(compareByDescending<File> { it.lastModified() }.thenBy { it.name })
                .drop(MAX_ATTEMPTS).forEach { it.delete() }
        }

        @Synchronized
        private fun saveLocal(root: File, id: String, bytes: ByteArray, count: Int, savedAt: Long, partial: Boolean): TraceSaveResult {
            fun failure(code: String) = TraceSaveResult.Failed(code)
            if (runCatching { UUID.fromString(id).toString() }.getOrNull() != id) return failure("ATTEMPT_MISMATCH")
            if (bytes.size > 1_000_000) return failure("FILE_TOO_LARGE")
            val directory = File(root, DIRECTORY)
            val target = File(directory, "attempt-$id.json")
            var temporary: File? = null
            var published = false
            var verified = false
            var code = "DIRECTORY_CREATE_FAILED"
            try {
                if (!directory.isDirectory && !directory.mkdirs()) return failure(code)
                if (target.exists()) return failure("FILE_ALREADY_EXISTS")
                code = "FILE_WRITE_FAILED"
                temporary = File.createTempFile("writing-", ".tmp", directory)
                temporary.writeBytes(bytes)
                code = "FILE_RENAME_FAILED"
                if (!temporary.renameTo(target)) return failure(code)
                published = true
                code = "FILE_VERIFICATION_FAILED"
                val persisted = target.readBytes()
                if (!persisted.contentEquals(bytes) || !verify(persisted, id, count)) return failure(code)
                code = "RETENTION_FAILED"
                prune(root, savedAt)
                if (!target.isFile || directory.listFiles()?.count { it.isFile && owned.matches(it.name) }?.let { it > MAX_ATTEMPTS } != false) {
                    return failure(code)
                }
                verified = true
                return TraceSaveResult.Saved(id, target.name, persisted.size, hashBytes(persisted), count, savedAt, partial)
            } catch (_: Exception) {
                return failure(code)
            } finally {
                runCatching { temporary?.delete() }
                if (published && !verified) runCatching { target.delete() }
            }
        }

        internal fun hashBytes(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).hex()

        internal fun verify(bytes: ByteArray, id: String, count: Int): Boolean = runCatching {
            val root = com.google.gson.JsonParser.parseString(bytes.toString(Charsets.UTF_8)).asJsonObject
            val entries = root.getAsJsonArray("stages")
            root.get("schemaVersion").asInt == 1 && root.get("attemptId").asString == id &&
                root.get("createdAtEpochMs").asLong > 0 && count > 0 && entries.size() == count &&
                entries.withIndex().all { (index, value) ->
                    val stage = value.asJsonObject
                    stage.get("attemptId").asString == id && stage.get("sequence").asInt == index &&
                        stage.get("status").asString in setOf("OK", "ERROR") &&
                        stage.get("outputHash").asString == hash(verifierGson.toJson(stage.get("evidence")))
                }
        }.getOrDefault(false)
    }
}
