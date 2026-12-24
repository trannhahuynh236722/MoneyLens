package com.moneylens.app.data.smartsnap

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * SS-05 Model A Android Runtime: LiteRT-backed single-class ("product") object detector.
 * - Input: [1, 320, 320, 3] FLOAT32 RGB in [0.0, 1.0].
 * - Output: [1, 20, 20, 5] FLOAT32 [obj_logit, tx_logit, ty_logit, w_logit, h_logit].
 * - Applies single-pass greedy NMS and clamps boxes to [0f, 1f]; gracefully falls back to emptyList().
 */
class LiteRtProductObjectDetector(
    private val context: Context,
    private val modelAssetPath: String = "moneylens_product_detector_v2.tflite",
    private val scoreThreshold: Float = 0.35f,
    private val nmsIouThreshold: Float = 0.45f,
    private val maxDetections: Int = 20
) : ProductObjectDetectorPort {

    override val detectorVersion: String =
        if (modelAssetPath.contains("v2")) "moneylens-product-detector-v2-grid20-sparse-v1"
        else "moneylens-product-detector-v1-grid20-v1"

    private val initMutex = Mutex()
    @Volatile
    private var interpreter: Interpreter? = null
    @Volatile
    var lastDiagnostic: String? = null
        private set
    @Volatile
    var lastInitMs: Long = -1L
        private set

    private suspend fun getOrCreateInterpreter(): Interpreter? = initMutex.withLock {
        interpreter?.let { return it }
        return runCatching {
            val t0 = System.nanoTime()
            val modelBuf = loadModelFile(context, modelAssetPath)
            val opts = Interpreter.Options().apply { setNumThreads(4) }
            val interp = Interpreter(modelBuf, opts)
            val inShape = interp.getInputTensor(0).shape()
            val outShape = interp.getOutputTensor(0).shape()
            require(inShape.contentEquals(intArrayOf(1, INPUT_SIZE, INPUT_SIZE, 3))) {
                "Unexpected detector input shape: ${inShape.contentToString()}"
            }
            require(outShape.contentEquals(intArrayOf(1, GRID_SIZE, GRID_SIZE, 5))) {
                "Unexpected detector output shape: ${outShape.contentToString()}"
            }
            lastInitMs = (System.nanoTime() - t0) / 1_000_000L
            lastDiagnostic = "OK: in=${inShape.contentToString()} out=${outShape.contentToString()} initMs=$lastInitMs"
            interpreter = interp
            interp
        }.onFailure { err ->
            lastDiagnostic = "DETECTOR_INIT_ERROR:${err.javaClass.simpleName}:${err.message}"
            Log.e(TAG, lastDiagnostic!!, err)
        }.getOrNull()
    }

    override suspend fun detectProducts(bitmap: Bitmap): List<DetectedProductObject> =
        withContext(Dispatchers.Default) {
            val interp = getOrCreateInterpreter() ?: return@withContext emptyList()
            val scaled = if (bitmap.width == INPUT_SIZE && bitmap.height == INPUT_SIZE) {
                bitmap
            } else {
                Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true)
            }
            try {
                val inputBuf = allocateRgbBuffer(scaled)
                val output = Array(1) { Array(GRID_SIZE) { Array(GRID_SIZE) { FloatArray(5) } } }
                interp.run(inputBuf, output)
                decodeAndNms(output[0])
            } catch (err: Throwable) {
                lastDiagnostic = "DETECTOR_INFER_ERROR:${err.javaClass.simpleName}:${err.message}"
                Log.e(TAG, lastDiagnostic!!, err)
                emptyList()
            } finally {
                if (scaled !== bitmap) {
                    runCatching { scaled.recycle() }
                }
            }
        }

    fun close() {
        runCatching { interpreter?.close() }
        interpreter = null
    }

    private fun decodeAndNms(grid: Array<Array<FloatArray>>): List<DetectedProductObject> {
        val candidates = mutableListOf<Pair<NormalizedProductRoi, Float>>()
        for (gy in 0 until GRID_SIZE) {
            for (gx in 0 until GRID_SIZE) {
                val cell = grid[gy][gx]
                if (cell.any { it.isNaN() || it.isInfinite() }) continue
                val score = sigmoid(cell[0])
                if (score < scoreThreshold) continue
                val tx = sigmoid(cell[1])
                val ty = sigmoid(cell[2])
                val bw = sigmoid(cell[3])
                val bh = sigmoid(cell[4])
                val cx = (gx + tx) / GRID_SIZE
                val cy = (gy + ty) / GRID_SIZE
                val x1 = (cx - 0.5f * bw).coerceIn(0f, 0.99f)
                val y1 = (cy - 0.5f * bh).coerceIn(0f, 0.99f)
                val x2 = max(x1 + 0.01f, cx + 0.5f * bw).coerceIn(0.01f, 1f)
                val y2 = max(y1 + 0.01f, cy + 0.5f * bh).coerceIn(0.01f, 1f)
                candidates.add(NormalizedProductRoi(x1, y1, x2, y2) to score)
            }
        }
        candidates.sortByDescending { it.second }
        val kept = mutableListOf<DetectedProductObject>()
        for ((box, score) in candidates) {
            if (kept.none { iou(it.boundingBox, box) >= nmsIouThreshold }) {
                kept.add(
                    DetectedProductObject(
                        objectId = "prod_${kept.size + 1}",
                        boundingBox = box,
                        detectionScore = score,
                        optionalCategory = "product"
                    )
                )
            }
            if (kept.size >= maxDetections) break
        }
        return kept
    }

    private fun sigmoid(x: Float): Float {
        val c = x.coerceIn(-20f, 20f)
        return (1.0f / (1.0f + exp(-c)))
    }

    private fun iou(a: NormalizedProductRoi, b: NormalizedProductRoi): Float {
        val ix1 = max(a.left, b.left)
        val iy1 = max(a.top, b.top)
        val ix2 = min(a.right, b.right)
        val iy2 = min(a.bottom, b.bottom)
        val inter = max(0f, ix2 - ix1) * max(0f, iy2 - iy1)
        if (inter <= 0f) return 0f
        val union = (a.right - a.left) * (a.bottom - a.top) + (b.right - b.left) * (b.bottom - b.top) - inter
        return inter / (union + 1e-6f)
    }

    private fun allocateRgbBuffer(bitmap: Bitmap): ByteBuffer {
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        bitmap.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        return ByteBuffer.allocateDirect(4 * INPUT_SIZE * INPUT_SIZE * 3).order(ByteOrder.nativeOrder()).apply {
            for (px in pixels) {
                putFloat(((px shr 16) and 0xFF) / 255.0f)
                putFloat(((px shr 8) and 0xFF) / 255.0f)
                putFloat((px and 0xFF) / 255.0f)
            }
            rewind()
        }
    }

    private fun loadModelFile(context: Context, assetPath: String): MappedByteBuffer {
        val fd = context.assets.openFd(assetPath)
        FileInputStream(fd.fileDescriptor).use { fis ->
            return fis.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length)
        }
    }

    companion object {
        private const val TAG = "LiteRtDetector"
        private const val INPUT_SIZE = 320
        private const val GRID_SIZE = 20
    }
}
