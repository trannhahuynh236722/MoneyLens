package com.moneylens.app.data.smartsnap

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SmartReceiptAccuracyTest {
    // Reconstructed from the owner's observations. This is text, not an ML Kit image result.
    private val milkTea = """
        TIEM TRA SUA
        HÓA ĐƠN
        HĐ: 101 3.003
        Giờ vào: 1.807
        Ngày: 10/12/2026
        Trà Sữa Truyen 27.000
        Thành tiền: 27.000
        27.000 đ
        Tổng thanh toán: 27.000
        27.000 VND
        Khách trả: 27.000
        27.000 đ
    """.trimIndent()

    @Test
    fun milkTeaHasOneLineAndPrintedTotal() = runBlocking {
        val result = SmartReceiptEngine.parse(milkTea)
        assertEquals(listOf("Trà Sữa Truyen"), result.lineItems.map { it.name })
        assertEquals(27_000L, result.totalVnd)
        assertEquals(27_000L, result.reconciliation.itemsSumVnd)
        assertEquals(ReceiptFieldProvenance.OBSERVED, result.totalProvenance)
        val draft = quickScan(milkTea)
        assertEquals(27_000L, draft.suggestedAmount)
        assertEquals(listOf("Trà Sữa Truyen"), draft.transactionItems.orEmpty().map { it.itemName })
        assertEquals("Trà Sữa Truyen 27.000", draft.note)
        assertEquals(result, draft.receiptAnalysis)
    }

    @Test
    fun receiptNumbersAndClockTimesAreNeverPrices() {
        val text = """
            HÓA ĐƠN
            HĐ: 1013003
            Số HĐ: 101 3.003
            Giờ vào: 18:07
            Giờ ra: 1.807
            Điện thoại: 090 123 4567
            Ngày: 10/12/2026
            Tổng cộng:
            Giờ in: 18:07
        """.trimIndent()
        val result = SmartReceiptEngine.parse(text)
        assertTrue(result.isReceipt)
        assertEquals("10/12/2026", result.date)
        assertTrue(result.lineItems.isEmpty())
        assertNull(result.totalVnd)
    }

    @Test
    fun unnamedMoneyRowsAreIgnoredButDifferentItemsAtSamePriceAreRetained() {
        val result = SmartReceiptEngine.parse("""
            HÓA ĐƠN
            1 x 27.000 27.000
            27.000 đ
            Trà đào 27.000
            Trà tắc 27.000
            Tổng cộng 54.000
            Thanh toán 54.000
        """.trimIndent())
        assertEquals(listOf("Trà đào", "Trà tắc"), result.lineItems.map { it.name })
        assertEquals(54_000L, result.reconciliation.itemsSumVnd)
        assertTrue(result.conflictingTotals.isEmpty())
    }

    @Test
    fun multiItemWithSplitColumnsDiscountAndVat() {
        val result = SmartReceiptEngine.parse("""
            HÓA ĐƠN
            Số HĐ 1013003
            Bánh mì
            2 x 15.000 30.000
            Trà tắc 10.000
            Tạm tính 40.000
            Giảm giá 5.000
            VAT 10% 3.500
            Tổng cộng 38.500
            Tiền mặt 50.000
            Tiền thừa 11.500
        """.trimIndent())
        assertEquals(2, result.lineItems.size)
        assertEquals(2, result.lineItems.first().quantity)
        assertEquals(15_000L, result.lineItems.first().unitPriceVnd)
        assertEquals(5_000L, result.discountVnd)
        assertEquals(3_500L, result.taxVnd)
        assertEquals(38_500L, result.reconciliation.computedExpectedTotalVnd)
    }

    @Test
    fun ordinaryImageTextDoesNotPrefillReceipt() = runBlocking {
        val draft = quickScan("OVO\nỔI TƯƠI\n500 g\nBao bì 27.000\nHSD: 10/12/2026")
        assertEquals(AnalysisStatus.PARTIAL, draft.analysisStatus)
        assertFalse(draft.receiptAnalysis!!.isReceipt)
        assertNull(draft.merchantName)
        assertNull(draft.note)
        assertNull(draft.suggestedAmount)
        assertNull(draft.receiptTax)
        assertTrue(draft.transactionItems.orEmpty().isEmpty())
    }

    @Test
    fun incompleteReceiptKeepsPrintedTotalWithoutInventingItemsOrTax() {
        val result = SmartReceiptEngine.parse("HÓA ĐƠN\nTrà sữa 27.00\nVAT 8%\nTổng cộng\n27.000")
        assertTrue(result.isReceipt)
        assertTrue(result.lineItems.isEmpty())
        assertNull(result.taxVnd)
        assertEquals(27_000L, result.totalVnd)
    }

    @Test
    fun conflictingPrintedTotalsSuppressComputedSuggestion() = runBlocking {
        val text = "HÓA ĐƠN\nTrà sữa 27.000\nTổng cộng 27.000\nCần thanh toán 29.000"
        val result = SmartReceiptEngine.parse(text)
        assertNull(result.totalVnd)
        assertEquals(listOf(27_000L, 29_000L), result.conflictingTotals)
        assertNull(quickScan(text).suggestedAmount)
    }

    @Test
    fun spatialFragmentsJoinByBaselineAndReadLeftToRight() {
        val lines = listOf(
            OcrLineBox("27.000", 120, 35, 170, 49),
            OcrLineBox("Tổng cộng", 10, 34, 100, 49),
            OcrLineBox("Hóa đơn", 10, 10, 100, 24)
        )
        val result = SmartReceiptEngine.parse(receiptReadingOrder(lines))
        assertEquals(27_000L, result.totalVnd)
        assertTrue(result.lineItems.isEmpty())
    }

    @Test
    fun columnHeaderDoesNotEndItemsAndNumericColumnsKeepTheirRoles() {
        val result = SmartReceiptEngine.parse("""
            HÓA ĐƠN
            Tên món
            Thành tiền
            Trà sữa  2  15.000  30.000
            Túi giấy  5.000
            Tổng cộng 35.000
        """.trimIndent())
        assertEquals(listOf("Trà sữa", "Túi giấy"), result.lineItems.map { it.name })
        val tea = result.lineItems.first()
        assertEquals(2, tea.quantity)
        assertEquals(15_000L, tea.unitPriceVnd)
        assertEquals(30_000L, tea.lineTotalVnd)
        assertEquals(35_000L, result.totalVnd)
    }

    private suspend fun quickScan(text: String) = QuickScanEngine().analyzeSignals(
        draftUuid = "receipt-accuracy",
        accountKey = "local",
        scanType = SmartSnapScanType.RECEIPT,
        originalImagePath = "/private/receipt.jpg",
        quality = ImageQualityAssessment(true, false, false, false, 100.0, 128.0, 800, 600, null),
        rawOcrText = text,
        barcodes = emptyList(),
        imageLabels = emptyList(),
        availableCategories = emptyList()
    )
}
