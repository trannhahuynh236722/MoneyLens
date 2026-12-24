package com.moneylens.app.data.smartsnap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartBasketAndReceiptTest {
    @Test
    fun receiptSnapshotKeepsDecimalQuantityAndDistinguishesUnknownUnitPrice() {
        val result = SmartReceiptEngine.parse(
            "CUA HANG\nHOA DON\nTao 0,500 kg x 240.000 120.000\nTui giay 5.000\nTong cong: 125.000"
        )
        val items = result.lineItems.map { it.toTransactionItem() }
        assertEquals(2, items.size)
        assertEquals("0.500", items[0].quantity?.toPlainString())
        assertEquals("kg", items[0].unit)
        assertEquals("120000", items[0].lineTotal?.toPlainString())
        assertEquals(null, items[1].quantity)
        assertEquals(null, items[1].unitPrice)
        assertEquals("5000", items[1].lineTotal?.toPlainString())
    }

    @Test
    fun smartProductFocusV2_ranksLargeCenteredOcrBackedDetectionAboveNaiveFirst() {
        val detections = listOf(
            // Small corner noise box first in list (high raw detector score, but tiny & no OCR)
            DetectedProductObject(
                objectId = "det_noise",
                boundingBox = NormalizedProductRoi(0.02f, 0.02f, 0.08f, 0.08f),
                detectionScore = 0.88f
            ),
            // Main centered product with OCR evidence
            DetectedProductObject(
                objectId = "det_main",
                boundingBox = NormalizedProductRoi(0.25f, 0.20f, 0.75f, 0.80f),
                detectionScore = 0.76f
            )
        )
        val ocrLines = listOf(
            OcrLineBox("Vinamilk Fresh Milk", 300, 320, 700, 380),
            OcrLineBox("100% Tuoi", 320, 400, 660, 440)
        )

        val ranked = SmartProductFocus.rankProductDetections(
            detections = detections,
            ocrLines = ocrLines,
            imageWidth = 1000,
            imageHeight = 1000
        )

        assertEquals(2, ranked.size)
        assertEquals("det_main", ranked.first().objectId)

        // User tap selection overrides ranking
        val userPicked = SmartProductFocus.rankProductDetections(
            detections = detections,
            ocrLines = ocrLines,
            imageWidth = 1000,
            imageHeight = 1000,
            selectedIndex = 0
        )
        assertEquals("det_noise", userPicked.first().objectId)
        assertTrue(userPicked.first().isUserSelected)
    }

    @Test
    fun smartBasketEngine_preservesUnknownPriceAsNullNeverZero() {
        val ranked = listOf(
            RankedProductRoi(
                detectionIndex = 0,
                objectId = "obj_0",
                roi = NormalizedProductRoi(0.1f, 0.1f, 0.45f, 0.7f),
                detectorScore = 0.82f,
                areaScore = 0.9f,
                centerProximity = 0.85f,
                ocrEvidenceScore = 1.3f,
                compositeScore = 0.81f,
                isUserSelected = true
            ),
            RankedProductRoi(
                detectionIndex = 1,
                objectId = "obj_1",
                roi = NormalizedProductRoi(0.55f, 0.2f, 0.9f, 0.8f),
                detectorScore = 0.74f,
                areaScore = 0.85f,
                centerProximity = 0.8f,
                ocrEvidenceScore = 1.0f,
                compositeScore = 0.50f,
                isUserSelected = false
            )
        )
        val evidences = mapOf(
            "obj_0" to BasketCropRecognition(
                suggestedName = "Sữa tươi TH True Milk 1L",
                suggestedPriceVnd = 36000L,
                evidence = ProductRecognitionEvidence(sourceLabel = "On-device OCR", confidence = 0.85f)
            ),
            "obj_1" to BasketCropRecognition(
                suggestedName = "Bánh Oreo 133g",
                suggestedPriceVnd = null,
                evidence = ProductRecognitionEvidence(sourceLabel = "Visual Memory", confidence = 0.80f)
            )
        )

        val draft = SmartBasketEngine().buildDraftFromEvidence(
            draftUuid = "basket-test-1",
            accountKey = "local",
            rankedDetections = ranked,
            cropEvidences = evidences,
            detectorVersion = "moneylens-product-detector-v2",
            latencyMs = 45L
        )

        assertEquals(2, draft.items.size)
        assertEquals(36000L, draft.items[0].unitPriceVnd)
        assertNull(draft.items[1].unitPriceVnd)
        assertEquals(1, draft.unknownPriceCount)
        assertFalse(draft.hasCompletePrices)
        assertEquals(36000L, draft.knownTotalVnd)
        assertEquals(BasketReviewState.PARTIAL_UNKNOWN_PRICE, draft.reviewState)
        assertTrue(draft.formatSummaryNote().contains("Chưa xác định"))
    }

    @Test
    fun smartReceiptEngine_handlesMultiLineItemsInclusiveVatAndReconciliation() {
        val raw = """
            WINMART+ NGUYEN TRAI
            Ngay: 06/12/2026
            Sua tuoi TH True Milk 1L
            2 x 32.000  64.000
            Banh mi sandwich   25.000
            -5.000
            Tam tinh: 84.000
            Giam gia: 4.000
            Da bao gom VAT: 6.400
            Tong cong: 80.000
        """.trimIndent()

        val result = SmartReceiptEngine.parse(raw)

        assertEquals(2, result.lineItems.size)
        assertEquals("Sua tuoi TH True Milk 1L", result.lineItems[0].name)
        assertEquals(2, result.lineItems[0].quantity)
        assertEquals(64000L, result.lineItems[0].netLineTotalVnd)
        assertEquals(20000L, result.lineItems[1].netLineTotalVnd) // 25.000 - 5.000 item discount
        assertEquals(VatMode.INCLUSIVE, result.vatMode)
        assertEquals(80000L, result.totalVnd)
        assertTrue(result.reconciliation.isReconciled)
        assertEquals(0L, result.reconciliation.discrepancyVnd)
    }

    @Test
    fun smartReceiptEngine_detectsDiscrepancyAndTruncatedOcrDigits() {
        val raw = """
            MINI STOP
            Ca phe sua da   29.00
            Banh bao   18.000
            Tong cong: 95.000
        """.trimIndent()

        val result = SmartReceiptEngine.parse(raw)

        assertTrue(result.ocrSuspectedMissingDigits.isNotEmpty())
        assertFalse(result.reconciliation.isReconciled)
        assertNotNull(result.reconciliation.discrepancyVnd)
        assertTrue(result.reconciliation.discrepancyVnd!! > 1000L)
    }
}
