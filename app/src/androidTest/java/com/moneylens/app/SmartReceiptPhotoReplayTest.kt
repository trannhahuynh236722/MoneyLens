package com.moneylens.app

import android.os.Bundle
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.gson.Gson
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.moneylens.app.ui.screens.camera.BuddyStatusCard
import com.moneylens.app.ui.screens.camera.SmartReceiptBreakdownCard
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlin.math.roundToInt
import org.junit.Rule
import java.security.MessageDigest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.smartsnap.*
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Replays owner-supplied local images through the production Quick Scan pipeline in isolated QA. */
@RunWith(AndroidJUnit4::class)
class SmartReceiptPhotoReplayTest {
    @get:Rule val compose = createComposeRule()

    @Test fun replayLocalPhotos(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val inputs = (1..3).map { File(context.filesDir, "ss06-replay-$it.png") }
        val args = InstrumentationRegistry.getArguments()
        val runLabel = args.getString("phase") ?: "v3"
        val evidence = File(context.filesDir, "ss06-evidence-$runLabel").apply { mkdirs() }
        assumeTrue("Push the three authorized QA images before replay", inputs.all(File::isFile))
        var capturedBoxes = emptyList<OcrLineBox>()
        var processed = 0 to 0
        val detector = object : SpatialOcrTextDetectorPort {
            override suspend fun recognizeText(bitmap: Bitmap) = MlKitOcrTextDetector.recognizeText(bitmap)
            override suspend fun recognizeLinesWithBoxes(bitmap: Bitmap): List<OcrLineBox> {
                processed = bitmap.width to bitmap.height
                return MlKitOcrTextDetector.recognizeLinesWithBoxes(bitmap).also { capturedBoxes = it }
            }
        }
        val engine = QuickScanEngine(ocrDetector = detector)
        val expectedHashes = listOf(
            "b5665dd27cd424d1309666bb9f8e4298124bdf276c746dfd302253849b85728a",
            "86e9bcf27ea06f8e6ceb503aea7cb35827fe4446b9dd644bc119df2140235c63",
            "80488d2120d43fd1917411830b613dacf7c5c3d3a7377fd1f12c394a19ba23e0"
        )
        fun hash(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }

        suspend fun scan(label: String, file: File, roi: CropRegionNormalized? = null): SnapDraftResult {
            val draft = engine.runQuickScan(
                context, SnapDraftResult.newUuid(), "ss06-photo-qa", SmartSnapScanType.RECEIPT, file.absolutePath
            )
            val receipt = checkNotNull(draft.receiptAnalysis)
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, size)
            val sha = hash(file)
            File(evidence, "$label.json").writeText(Gson().toJson(mapOf(
                "sha256" to sha, "original" to listOf(size.outWidth, size.outHeight),
                "processed" to listOf(processed.first, processed.second), "roi" to roi, "document" to receipt.documentClass,
                "boxes" to capturedBoxes, "rawOcr" to draft.rawOcrPreview, "receipt" to receipt,
                "recognition" to receipt.recognition, "diagnostics" to draft.diagnostics
            )))
            val output = Bundle().apply {
                putString("stream", buildString {
                    appendLine("${label}: ${receipt.documentClass}/${receipt.recognition}, merchant=${receipt.merchant}, printed=${receipt.reconciliation.printedTotalVnd}, itemsSum=${receipt.reconciliation.itemsSumVnd}, uncertainSum=${receipt.uncertainSumVnd}, buddy=${draft.buddyState}")
                    appendLine("timings: prep=${draft.diagnostics?.preprocessMs}, ocr=${draft.diagnostics?.ocrMs}, total=${draft.diagnostics?.totalMs} ms")
                    appendLine("item prices=${receipt.lineItems.map { it.netLineTotalVnd }}; pending prices=${receipt.uncertainLines.orEmpty().map { it.amountVnd }}")
                    appendLine("raw line count=${draft.rawOcrPreview.lineSequence().count { it.isNotBlank() }}")
                })
            }
            instrumentation.sendStatus(2, output)
            return draft
        }
        val results = inputs.mapIndexed { index, file ->
            assertEquals("Original photo SHA-256", expectedHashes[index], hash(file))
            scan("photo-${index + 1}", file)
        }

        // QA-only manual ROI, chosen from the receipt and the baseline box cluster.
        val roi = CropRegionNormalized(0.46f, 0.14f, 0.86f, 0.84f).clamped()
        val original = BitmapFactory.decodeFile(inputs[1].absolutePath)
        val left = (roi.left * original.width).roundToInt()
        val top = (roi.top * original.height).roundToInt()
        val right = (roi.right * original.width).roundToInt().coerceAtMost(original.width)
        val bottom = (roi.bottom * original.height).roundToInt().coerceAtMost(original.height)
        val crop = Bitmap.createBitmap(original, left, top, right - left, bottom - top)
        val croppedFile = File(context.cacheDir, "ss06-qa-receipt-crop.png")
        croppedFile.outputStream().use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
        crop.recycle()
        original.recycle()
        scan("photo-2-crop", croppedFile, roi)
        assertEquals(expectedHashes[1], hash(inputs[1]))

        val first = checkNotNull(results[0].receiptAnalysis)
        compose.setContent {
            MoneyLensTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    BuddyStatusCard(results[0].buddyState, receiptRecognition = first.recognition,
                        receiptDocument = first.documentClass)
                    SmartReceiptBreakdownCard(first)
                }
            }
        }
        File(evidence, "review-photo-1.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }

        val store = SnapInboxStore(context)
        val edited = results.first().copy(
            note = "QA-manual-note", suggestedAmount = null, amountSource = AmountSource.UNKNOWN,
            userEditedFields = setOf(SmartSnapEditableField.NOTE, SmartSnapEditableField.AMOUNT),
            confirmationState = DraftConfirmationState.SAVED_IN_INBOX
        )
        val saved = store.saveOrUpdateDraft(edited)
        assertEquals(saved, SnapInboxStore(context).getDraft(saved.accountKey, saved.draftUuid))
        instrumentation.sendStatus(2, Bundle().apply { putString("stream", "QA Inbox round-trip PASS\n") })
        val second = checkNotNull(results[1].receiptAnalysis)
        val teddy = checkNotNull(results[2].receiptAnalysis)
        val checks = linkedMapOf(
            1 to (first.documentClass == ReceiptDocument.INCOMPLETE &&
                first.reconciliation.printedTotalVnd == null && first.totalVnd == null &&
                first.merchant != null && first.lineItems.mapNotNull { it.netLineTotalVnd }.toSet() ==
                    setOf(93_002L, 234_630L, 74_222L) && first.taxVnd == null &&
                results[0].suggestedAmount == null),
            2 to ((second.documentClass == ReceiptDocument.INCOMPLETE ||
                second.documentClass == ReceiptDocument.POSSIBLE) &&
                second.reconciliation.printedTotalVnd == null && results[1].suggestedAmount == null &&
                (second.documentClass != ReceiptDocument.POSSIBLE ||
                    second.merchant == null && second.lineItems.isEmpty())),
            3 to (teddy.documentClass == ReceiptDocument.UNRECOGNIZED &&
                teddy.merchant == null && teddy.totalVnd == null && teddy.taxVnd == null &&
                teddy.lineItems.isEmpty() && results[2].suggestedAmount == null)
        )
        instrumentation.sendStatus(2, Bundle().apply {
            putString("stream", checks.entries.joinToString("\n", postfix = "\n") { (photo, passed) ->
                "PHOTO $photo ${if (passed) "PASS" else "FAIL"}"
            })
        })
        assertTrue("Photo failures: ${checks.filterValues { !it }.keys}", checks.values.all { it })
    }
}
