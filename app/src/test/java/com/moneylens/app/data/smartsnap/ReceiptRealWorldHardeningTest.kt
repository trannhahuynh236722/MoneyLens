package com.moneylens.app.data.smartsnap

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ReceiptRealWorldHardeningTest {
    // Reconstructed from device observations, never saved as original ML Kit output.
    @Test fun distortedCashRowDoesNotAddOneHundredThousand() {
        val result = SmartReceiptEngine.parse(
            "TIEM TRA\nHOA DON\nTra sua 27.000\nT1EN M4T 100.000\nT0NG C0NG 27.000"
        )
        assertEquals(27_000L, result.reconciliation.printedTotalVnd)
        assertEquals(27_000L, result.reconciliation.itemsSumVnd)
        assertEquals(ReceiptRecognition.MATCHED, result.recognition)
    }

    @Test fun distortedClockAndNoiseDoNotAdd4507ToItems() {
        val result = SmartReceiptEngine.parse(
            "TIEM TRA\nHOA DON\nG10 V4O 1.807\nTra sua 27.000\nl2l | 2.700\nT0NG C0NG 27.000"
        )
        assertEquals(listOf("Tra sua"), result.lineItems.map { it.name })
        assertEquals(27_000L, result.reconciliation.itemsSumVnd)
        assertEquals(2_700L, result.uncertainSumVnd)
        assertEquals(ReceiptScanParser.Role.RECEIPT_NUMBER, ReceiptScanParser.role("S0 HD: 101 3.003"))
        assertEquals(ReceiptRecognition.ITEMS_NEED_REVIEW, result.recognition)
    }

    @Test fun mismatchNeverShowsSuccessfulRecognitionOrOverwritesPrintedTotal() = runBlocking {
        val draft = quickScan("CUA HANG\nHOA DON\nTra sua 26.700\nTong cong 27.000")
        val receipt = requireNotNull(draft.receiptAnalysis)
        assertEquals(300L, receipt.reconciliation.discrepancyVnd)
        assertEquals(27_000L, draft.suggestedAmount)
        assertEquals(ReceiptRecognition.TOTAL_MISMATCH, receipt.recognition)
        assertEquals(BuddyState.NEEDS_USER_REVIEW, draft.buddyState)
        assertEquals(AnalysisStatus.PARTIAL, draft.analysisStatus)
    }

    @Test fun receiptWithTotalsOnlyReportsTotalRead() {
        val result = SmartReceiptEngine.parse("HOA DON\nTong cong 27.000")
        assertEquals(ReceiptRecognition.TOTAL_READ, result.recognition)
    }

    @Test fun implausibleColumnArithmeticIsReviewableAndExcluded() {
        val result = SmartReceiptEngine.parse("HOA DON\nTen mon\nTra sua  1  27.000  127.000\nTong cong 27.000")
        assertTrue(result.lineItems.isEmpty())
        assertEquals(127_000L, result.uncertainSumVnd)
        assertEquals(27_000L, result.reconciliation.printedTotalVnd)
        assertEquals(ReceiptRecognition.ITEMS_NEED_REVIEW, result.recognition)
    }

    @Test fun nonReceiptsCannotPrefillUsingTextAndNumbersAlone() {
        for (text in listOf(
            "OI TUOI\nBao bi OVO\nKhoi luong 500 g\nHSD: 10/12/2026",
            "BANH QUY\nThanh phan 95%\nVAT 8%\nGia ban 27.000",
            "NHAN GIA\nGia 27.000\nTong 27.000",
            "BANG GIA\nBanh mi 11.000\nTra tac 16.000\nTong 27.000",
            "BAN LAM VIEC\nNgay 10/12/2026\nTong cong 52.000",
            "BAO CAO\nMuc 12\nTai lieu 1829\nTong 42.000"
        )) {
            val result = SmartReceiptEngine.parse(text)
            assertEquals(text, ReceiptRecognition.UNRECOGNIZED, result.recognition)
            assertNull(result.merchant)
            assertNull(result.totalVnd)
            assertNull(result.taxVnd)
            assertTrue(result.lineItems.isEmpty())
        }
    }

    @Test fun reviewedRowsAndManualAmountSurviveExplicitRescan() = runBlocking {
        val draft = quickScan("HOA DON\nTra sua 26.700\nTong cong 27.000")
        val receipt = requireNotNull(draft.receiptAnalysis)
        val edited = receipt.withReviewedItems(
            listOf(receipt.lineItems.single().copy(lineTotalVnd = 27_000, provenance = ReceiptFieldProvenance.USER_CONFIRMED)),
            emptyList()
        ).copy(confirmedAmountVnd = 27_500)
        val merged = PriceIntelligenceEngine.mergePreservingUserEdits(
            draft.copy(receiptAnalysis = edited, suggestedAmount = 27_500, userEditedFields = setOf(SmartSnapEditableField.AMOUNT)),
            draft
        )
        assertEquals(27_500L, merged.suggestedAmount)
        assertEquals(27_500L, merged.receiptAnalysis?.confirmedAmountVnd)
        assertEquals(27_000L, merged.receiptAnalysis?.reconciliation?.printedTotalVnd)
        assertEquals(ReceiptRecognition.MATCHED, merged.receiptAnalysis?.recognition)
        assertEquals("27000", merged.transactionItems?.single()?.lineTotal?.toPlainString())
    }

    private suspend fun quickScan(text: String) = QuickScanEngine().analyzeSignals(
        draftUuid = "receipt-v2",
        accountKey = "local",
        scanType = SmartSnapScanType.RECEIPT,
        originalImagePath = "/private/test.jpg",
        quality = ImageQualityAssessment(true, false, false, false, 100.0, 128.0, 800, 600, null),
        rawOcrText = text, barcodes = emptyList(), imageLabels = emptyList(), availableCategories = emptyList()
    )
}
