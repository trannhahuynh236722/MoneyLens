package com.moneylens.app.data.smartsnap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import kotlin.math.sqrt

data class ImageEmbeddingVector(
    val values: FloatArray,
    val modelVersion: String,
    val preprocessingVersion: String,
    val inferenceMs: Long
)

data class EmbedderTensorSpec(
    val inputShape: IntArray,
    val inputDataType: String,
    val outputShape: IntArray,
    val outputDataType: String,
    val modelInitMs: Long
)

interface ProductImageEmbedderPort {
    val modelVersion: String
    val preprocessingVersion: String
    suspend fun embed(bitmap: Bitmap, roi: NormalizedProductRoi? = null): ImageEmbeddingVector?
}

/**
 * On-device MobileNetV3-Small Image Embedder via bundled Google LiteRT 1.4.0 (Apache 2.0).
 * - Supports 16KB page size (0x4000 PT_LOAD) & x86_64/arm64-v8a offline CPU inference.
 * - Inspects actual TFLite input/output tensor shapes & dtypes at runtime.
 * - Never swallows initialization/inference errors silently without sanitized diagnostics.
 */
class LiteRtProductImageEmbedder(
    private val context: Context,
    private val modelAssetPath: String = "mobilenet_v3_small.tflite",
    override val modelVersion: String = "litert-mobilenet_v3_small-float32-v1",
    override val preprocessingVersion: String = "rgb-0to1-bilinear224-v1"
) : ProductImageEmbedderPort {

    private val initMutex = Mutex()
    @Volatile
    private var interpreter: Interpreter? = null
    @Volatile
    var tensorSpec: EmbedderTensorSpec? = null
        private set
    @Volatile
    var lastDiagnostic: String? = null
        private set

    private suspend fun getOrCreateInterpreter(): Interpreter? = initMutex.withLock {
        interpreter?.let { return it }
        return runCatching {
            val t0 = System.nanoTime()
            val modelBuffer = loadModelFile(context, modelAssetPath)
            val options = Interpreter.Options().apply {
                setNumThreads(4)
            }
            val interp = Interpreter(modelBuffer, options)
            val inTensor = interp.getInputTensor(0)
            val outTensor = interp.getOutputTensor(0)
            val initMs = (System.nanoTime() - t0) / 1_000_000L

            val spec = EmbedderTensorSpec(
                inputShape = inTensor.shape(),
                inputDataType = inTensor.dataType().name,
                outputShape = outTensor.shape(),
                outputDataType = outTensor.dataType().name,
                modelInitMs = initMs
            )
            tensorSpec = spec
            lastDiagnostic = "OK: in=${spec.inputShape.contentToString()}(${spec.inputDataType}) " +
                "out=${spec.outputShape.contentToString()}(${spec.outputDataType}) initMs=$initMs"
            Log.i(TAG, lastDiagnostic!!)
            interpreter = interp
            interp
        }.onFailure { err ->
            lastDiagnostic = "INIT_ERROR:${err.javaClass.simpleName}:${err.message}"
            Log.e(TAG, lastDiagnostic!!, err)
        }.getOrNull()
    }

    override suspend fun embed(bitmap: Bitmap, roi: NormalizedProductRoi?): ImageEmbeddingVector? =
        withContext(Dispatchers.Default) {
            val interp = getOrCreateInterpreter() ?: return@withContext null
            val spec = tensorSpec ?: return@withContext null
            val inShape = spec.inputShape
            if (inShape.size != 4 || inShape[3] != 3) {
                lastDiagnostic = "UNEXPECTED_INPUT_SHAPE:${inShape.contentToString()}"
                return@withContext null
            }
            val targetH = inShape[1]
            val targetW = inShape[2]
            val outDim = spec.outputShape.lastOrNull() ?: return@withContext null
            if (outDim <= 0) {
                lastDiagnostic = "UNEXPECTED_OUTPUT_SHAPE:${spec.outputShape.contentToString()}"
                return@withContext null
            }

            val cropped = cropRoiIfValid(bitmap, roi)
            val scaled = if (cropped.width == targetW && cropped.height == targetH) {
                cropped
            } else {
                Bitmap.createScaledBitmap(cropped, targetW, targetH, true)
            }

            try {
                val inputBuffer = allocateInputBuffer(scaled, targetW, targetH, interp.getInputTensor(0).dataType())
                val outputArray = Array(1) { FloatArray(outDim) }
                val t0 = System.nanoTime()
                interp.run(inputBuffer, outputArray)
                val inferMs = (System.nanoTime() - t0) / 1_000_000L

                val vec = outputArray[0]
                if (vec.any { it.isNaN() || it.isInfinite() }) {
                    lastDiagnostic = "INVALID_OUTPUT_NAN_OR_INF"
                    return@withContext null
                }
                val normalized = VisualSimilarityMatcher.l2Normalize(vec)
                val normSq = normalized.sumOf { (it * it).toDouble() }
                if (normSq <= 1e-6) {
                    lastDiagnostic = "INVALID_ZERO_VECTOR"
                    return@withContext null
                }

                ImageEmbeddingVector(
                    values = normalized,
                    modelVersion = modelVersion,
                    preprocessingVersion = preprocessingVersion,
                    inferenceMs = inferMs
                )
            } catch (err: Throwable) {
                lastDiagnostic = "INFER_ERROR:${err.javaClass.simpleName}:${err.message}"
                Log.e(TAG, lastDiagnostic!!, err)
                null
            } finally {
                if (scaled !== cropped && scaled !== bitmap) {
                    runCatching { scaled.recycle() }
                }
                if (cropped !== bitmap) {
                    runCatching { cropped.recycle() }
                }
            }
        }

    fun close() {
        runCatching { interpreter?.close() }
        interpreter = null
    }

    private fun allocateInputBuffer(bitmap: Bitmap, width: Int, height: Int, dataType: DataType): ByteBuffer {
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        return if (dataType == DataType.UINT8) {
            ByteBuffer.allocateDirect(width * height * 3).order(ByteOrder.nativeOrder()).apply {
                for (px in pixels) {
                    put(((px shr 16) and 0xFF).toByte())
                    put(((px shr 8) and 0xFF).toByte())
                    put((px and 0xFF).toByte())
                }
                rewind()
            }
        } else {
            // Verified MobileNetV3-Small TFLite metadata: RGB float32 normalized to [0.0, 1.0] (mean=0, std=255)
            ByteBuffer.allocateDirect(4 * width * height * 3).order(ByteOrder.nativeOrder()).apply {
                for (px in pixels) {
                    putFloat(((px shr 16) and 0xFF) / 255.0f)
                    putFloat(((px shr 8) and 0xFF) / 255.0f)
                    putFloat((px and 0xFF) / 255.0f)
                }
                rewind()
            }
        }
    }

    private fun loadModelFile(context: Context, assetPath: String): MappedByteBuffer {
        val fd = context.assets.openFd(assetPath)
        FileInputStream(fd.fileDescriptor).use { fis ->
            return fis.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length)
        }
    }

    private fun cropRoiIfValid(bitmap: Bitmap, roi: NormalizedProductRoi?): Bitmap {
        if (roi == null) return bitmap
        val x = (roi.left * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
        val y = (roi.top * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
        val w = ((roi.right - roi.left) * bitmap.width).toInt().coerceIn(1, bitmap.width - x)
        val h = ((roi.bottom - roi.top) * bitmap.height).toInt().coerceIn(1, bitmap.height - y)
        if (w < 16 || h < 16) return bitmap
        return Bitmap.createBitmap(bitmap, x, y, w, h)
    }

    companion object {
        private const val TAG = "LiteRtEmbedder"
    }
}

object VisualSimilarityMatcher {
    fun l2Normalize(vec: FloatArray): FloatArray {
        var sumSq = 0.0
        for (v in vec) sumSq += (v * v).toDouble()
        val norm = sqrt(sumSq).toFloat()
        if (norm <= 1e-8f) return vec.copyOf()
        return FloatArray(vec.size) { i -> vec[i] / norm }
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom <= 1e-8) 0f else (dot / denom).toFloat().coerceIn(-1f, 1f)
    }
}

data class VisualMemoryRecord(
    val memoryId: String,
    val accountKey: String,
    val productName: String,
    val brand: String?,
    val variant: String?,
    val packageSize: String?,
    val modelVersion: String,
    val preprocessingVersion: String,
    val vector: FloatArray,
    val updatedAtIso: String
)

data class VisualCandidateMatch(
    val record: VisualMemoryRecord,
    val cosineSimilarity: Float,
    val requiresUserConfirmation: Boolean = true,
    val noteVi: String = "Gợi ý trực quan từ lịch sử sản phẩm đã lưu; cần xác nhận."
)

/**
 * Account-scoped visual embedding persistence stored strictly under SmartSnapPrivacyStorage
 * (excluded from Android Cloud Backup, never shared across accounts, never synced to cloud).
 */
class ProductVisualMemoryRepository(
    private val smartSnapRootDir: File
) {
    constructor(context: Context) : this(SmartSnapPrivacyStorage.rootDir(context.applicationContext.filesDir))
    private val fileMutex = Mutex()

    private fun accountFile(accountKey: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(accountKey.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)
        val dir = File(smartSnapRootDir, "visual_memory/$digest").apply { mkdirs() }
        return File(dir, "vectors.json")
    }

    suspend fun saveEmbedding(record: VisualMemoryRecord) = fileMutex.withLock {
        val list = loadLocked(record.accountKey).filterNot { it.memoryId == record.memoryId }.toMutableList()
        list.add(record.copy(vector = VisualSimilarityMatcher.l2Normalize(record.vector)))
        writeLocked(record.accountKey, list)
    }

    suspend fun deleteByMemoryId(accountKey: String, memoryId: String): Boolean = fileMutex.withLock {
        val current = loadLocked(accountKey)
        val updated = current.filterNot { it.memoryId == memoryId }
        if (updated.size == current.size) return@withLock false
        writeLocked(accountKey, updated)
        true
    }

    suspend fun clearAccount(accountKey: String) = fileMutex.withLock {
        accountFile(accountKey).delete()
    }

    suspend fun findTopCandidates(
        accountKey: String,
        query: ImageEmbeddingVector,
        topK: Int = 3
    ): List<VisualCandidateMatch> = fileMutex.withLock {
        val records = loadLocked(accountKey)
        records.asSequence()
            .filter {
                it.modelVersion == query.modelVersion &&
                    it.preprocessingVersion == query.preprocessingVersion &&
                    it.vector.size == query.values.size
            }
            .map { rec ->
                val sim = VisualSimilarityMatcher.cosineSimilarity(query.values, rec.vector)
                VisualCandidateMatch(
                    record = rec,
                    cosineSimilarity = sim,
                    requiresUserConfirmation = true
                )
            }
            .sortedByDescending { it.cosineSimilarity }
            .take(topK)
            .toList()
    }

    private fun loadLocked(accountKey: String): List<VisualMemoryRecord> {
        val file = accountFile(accountKey)
        if (!file.exists()) return emptyList()
        return runCatching {
            file.readLines(Charsets.UTF_8)
                .filter { it.isNotBlank() }
                .mapNotNull { line ->
                    val parts = line.split('\t')
                    if (parts.size < 9) return@mapNotNull null
                    val vec = parts[8].split(',')
                        .filter { it.isNotBlank() }
                        .map { it.toFloat() }
                        .toFloatArray()
                    VisualMemoryRecord(
                        memoryId = decodeField(parts[0]),
                        accountKey = accountKey,
                        productName = decodeField(parts[1]),
                        brand = decodeField(parts[2]).takeIf { it.isNotBlank() },
                        variant = decodeField(parts[3]).takeIf { it.isNotBlank() },
                        packageSize = decodeField(parts[4]).takeIf { it.isNotBlank() },
                        modelVersion = decodeField(parts[5]),
                        preprocessingVersion = decodeField(parts[6]),
                        updatedAtIso = decodeField(parts[7]),
                        vector = vec
                    )
                }
        }.getOrDefault(emptyList())
    }

    private fun writeLocked(accountKey: String, records: List<VisualMemoryRecord>) {
        val file = accountFile(accountKey)
        val body = records.joinToString("\n") { rec ->
            listOf(
                encodeField(rec.memoryId),
                encodeField(rec.productName),
                encodeField(rec.brand.orEmpty()),
                encodeField(rec.variant.orEmpty()),
                encodeField(rec.packageSize.orEmpty()),
                encodeField(rec.modelVersion),
                encodeField(rec.preprocessingVersion),
                encodeField(rec.updatedAtIso),
                rec.vector.joinToString(",") { it.toString() }
            ).joinToString("\t")
        }
        file.writeText(body, Charsets.UTF_8)
    }

    private fun encodeField(raw: String): String =
        raw.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")

    private fun decodeField(raw: String): String =
        raw.replace("\\n", "\n").replace("\\t", "\t").replace("\\\\", "\\")
}

/**
 * Safe, non-fatal coordinator linking confirmed ProductMemoryEntry records to on-device
 * visual embeddings (never blocks or alters saved transactions or original images).
 */
object ProductVisualMemoryBridge {
    suspend fun learnConfirmedVisualEmbedding(
        entry: ProductMemoryEntry?,
        imagePath: String?,
        embedder: ProductImageEmbedderPort?,
        visualRepo: ProductVisualMemoryRepository?,
        roi: NormalizedProductRoi? = null
    ) {
        if (entry == null || imagePath.isNullOrBlank() || embedder == null || visualRepo == null || roi == null) return
        withContext(Dispatchers.Default) {
            runCatching {
                val file = File(imagePath)
                if (!file.isFile || file.length() <= 0L) return@runCatching
                val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return@runCatching
                val vec = try {
                    embedder.embed(bmp, roi)
                } finally {
                    bmp.recycle()
                } ?: return@runCatching

                visualRepo.saveEmbedding(
                    VisualMemoryRecord(
                        memoryId = entry.memoryId,
                        accountKey = entry.accountKey,
                        productName = entry.productName,
                        brand = entry.brand,
                        variant = entry.variant,
                        packageSize = entry.packageSize,
                        modelVersion = vec.modelVersion,
                        preprocessingVersion = vec.preprocessingVersion,
                        vector = vec.values,
                        updatedAtIso = entry.lastPurchasedDateIso ?: ""
                    )
                )
            }
        }
    }
}
