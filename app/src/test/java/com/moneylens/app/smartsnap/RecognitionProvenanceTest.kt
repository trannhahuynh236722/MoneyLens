package com.moneylens.app.smartsnap

import com.google.gson.JsonParser
import com.moneylens.app.data.smartsnap.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RecognitionProvenanceTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun unknownBrandNeverComesFromTitleOrder() {
        for (text in listOf("NIVEA\nCreme", "Creme\nNIVEA", "Nước mận\nVị quế", "NIYEA\nCheme")) {
            val result = ProductScanParser.parse(emptyList(), text, emptyList())
            assertNull(result.brand)
            assertNull(result.brandHint)
            assertNull(result.packageSize)
            assertNull(result.visibleUnitPrice)
            assertTrue(text.lines().contains(result.productName))
            assertTrue(result.unresolvedTitleCandidates.isNotEmpty())
        }
    }

    @Test fun existingDictionaryEvidenceAndPrintedSizeStillWork() {
        val result = ProductScanParser.parse(emptyList(), "Vinamilk\nSữa tươi\n180 ml", emptyList())
        assertEquals("Vinamilk", result.brand)
        assertEquals("180ml", result.packageSize)
        assertNull(result.visibleUnitPrice)
    }

    @Test fun pixelHashIncludesCropDimensionsAndExactColorValues() {
        val color = ProductRecognitionTrace.pixelHash(2, 1) { _, row ->
            row[0] = 0xff00ff00.toInt()
            row[1] = 0xffee0055.toInt()
        }
        val differentPixel = ProductRecognitionTrace.pixelHash(2, 1) { _, row ->
            row[0] = 0xff00ff00.toInt()
            row[1] = 0xffee0056.toInt()
        }
        val rotated = ProductRecognitionTrace.pixelHash(1, 2) { y, row ->
            row[0] = if (y == 0) 0xff00ff00.toInt() else 0xffee0055.toInt()
        }
        assertNotEquals(color, differentPixel)
        assertNotEquals(color, rotated)
    }

    @Test fun releaseAndUnapprovedDebugAreBothDisabled() {
        assertFalse(ProductRecognitionTrace.traceAllowed(false, true))
        assertFalse(ProductRecognitionTrace.traceAllowed(true, false))
        assertTrue(ProductRecognitionTrace.traceAllowed(true, true))
    }

    @Test fun uiSourcesRemainSeparateAndLateAttemptIsRejected() {
        val current = ProductRecognitionTrace.newAttemptId()
        val old = ProductRecognitionTrace.newAttemptId()
        val fresh = SnapDraftResult(
            draftUuid = "qa-draft", accountKey = "qa",
            scanType = SmartSnapScanType.PRODUCT, resolvedSourceType = SmartSnapSourceType.PRODUCT_SCAN,
            analysisSource = AnalysisSource.QUICK_SCAN, analysisStatus = AnalysisStatus.PARTIAL,
            buddyState = BuddyState.NEEDS_USER_REVIEW, originalImagePath = "fixture",
            productRawOcr = "Product\\nLine two".replace("\\\\n", "\\n"), rawOcrPreview = "Product",
            productName = "Product", productBrand = "Known brand", extractedTitle = "Product",
            recognitionAttemptId = current, transactionDateIso = "2026-12-14T12:00:00"
        )
        assertFalse(isCurrentRecognitionAttempt(old, current, old))
        assertFalse(isCurrentRecognitionAttempt(current, current, old))
        assertTrue(isCurrentRecognitionAttempt(current, current, fresh.recognitionAttemptId))
        val edited = fresh.copy(extractedTitle = "My edit", userEditedFields = setOf(SmartSnapEditableField.TITLE))
        val merged = PriceIntelligenceEngine.mergePreservingUserEdits(edited, fresh)
        assertEquals(RecognitionOcrText(fresh.productRawOcr!!, "Product"), recognitionOcrText(merged))
        assertEquals("My edit", merged.extractedTitle)
        assertEquals("Product", merged.productName)
        assertEquals("Known brand", merged.productBrand)
        assertNull(merged.suggestedAmount)
    }

    @Test fun traceIsOptInAndAttemptsAreIndependent() {
        val id = ProductRecognitionTrace.newAttemptId()
        assertNull(ProductRecognitionTrace.create(id, false))
        val first = requireNotNull(ProductRecognitionTrace.create(id, true))
        val second = requireNotNull(ProductRecognitionTrace.create(ProductRecognitionTrace.newAttemptId(), true))
        val root = temporary.newFolder()
        val raw = "NIVEA\nCreme"
        val filtered = "NIVEA"
        val ocr = ProductRecognitionTrace.hash("enhanced pixels fixture")
        val label = ProductRecognitionTrace.hash("color pixels fixture")
        assertEquals(ocr, ProductRecognitionTrace.hash("enhanced pixels fixture"))
        assertNotEquals(ocr, label)
        first.record("OCR", ocr, mapOf("rawOcr" to raw, "filteredParserInput" to filtered))
        first.record("IMAGE_LABELING", label, mapOf("labels" to listOf("Hand")))
        second.record("OCR", label, mapOf("rawOcr" to "Different attempt"))
        assertTrue(first.save(root))
        assertTrue(second.save(root))
        val directory = File(root, ProductRecognitionTrace.DIRECTORY)
        val saved = File(directory, "attempt-$id.json").readText()
        val stages = JsonParser.parseString(saved).asJsonObject.getAsJsonArray("stages")
        assertEquals(2, stages.size())
        assertTrue(stages.all { it.asJsonObject.get("attemptId").asString == id })
        assertEquals(raw, stages[0].asJsonObject.getAsJsonObject("evidence").get("rawOcr").asString)
        assertEquals(filtered, stages[0].asJsonObject.getAsJsonObject("evidence").get("filteredParserInput").asString)
        assertEquals(ocr, stages[0].asJsonObject.get("inputHash").asString)
        assertEquals(label, stages[1].asJsonObject.get("inputHash").asString)
        assertFalse(saved.contains("Different attempt"))
        assertFalse(saved.contains("accountKey"))
        assertFalse(saved.contains("transactionId"))
    }

    @Test fun traceStorageFailureReturnsFalseAndDoesNotTouchOtherFiles() {
        val root = temporary.newFolder()
        val occupied = File(root, ProductRecognitionTrace.DIRECTORY).apply { writeText("keep") }
        val trace = requireNotNull(ProductRecognitionTrace.create(ProductRecognitionTrace.newAttemptId(), true))
        trace.record("OCR", null, emptyMap())
        assertFalse(trace.save(root))
        assertEquals("keep", occupied.readText())
    }

    @Test fun retentionIsBoundedByAgeAndCountWithinQaDirectory() {
        val root = temporary.newFolder()
        val qa = File(root, ProductRecognitionTrace.DIRECTORY).apply { mkdir() }
        val other = File(root, "saved-draft.json").apply { writeText("keep") }
        val qaOther = File(qa, "unknown.json").apply { writeText("keep") }
        val now = System.currentTimeMillis()
        val old = File(qa, "attempt-${ProductRecognitionTrace.newAttemptId()}.json").apply {
            writeText("{}")
            assertTrue(setLastModified(now - 8L * 24 * 60 * 60 * 1_000))
        }
        repeat(7) { i ->
            File(qa, "attempt-${ProductRecognitionTrace.newAttemptId()}.json").apply {
                writeText("{}")
                assertTrue(setLastModified(now - i * 1_000L))
            }
        }
        ProductRecognitionTrace.prune(root, now)
        assertFalse(old.exists())
        assertEquals(5, qa.listFiles()!!.count { it.name.startsWith("attempt-") })
        assertEquals("keep", other.readText())
        assertEquals("keep", qaOther.readText())
    }
}
