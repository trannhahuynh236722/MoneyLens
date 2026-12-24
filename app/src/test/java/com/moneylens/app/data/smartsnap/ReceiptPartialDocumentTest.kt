package com.moneylens.app.data.smartsnap

import org.junit.Assert.*
import org.junit.Test

class ReceiptPartialDocumentTest {
    @Test fun clippedPaymentSlipKeepsTableWithoutInventingTotal() {
        val receipt = SmartReceiptEngine.parse(
            "TIEM THU NGHIEM\nwww.example.invalid\nPHIẾU THANH T0ÁN\nSố CT: 12345\nSL  Giá bán  T.Tiền\nBánh mì\n2  5.000  10.000"
        )
        assertEquals(ReceiptDocument.INCOMPLETE, receipt.documentClass)
        assertEquals("TIEM THU NGHIEM", receipt.merchant)
        assertEquals(10_000L, receipt.lineItems.single().lineTotalVnd)
        assertNull(receipt.totalVnd)
        assertNull(receipt.reconciliation.printedTotalVnd)
        assertNull(receipt.taxVnd)
        assertNull(receipt.discountVnd)
    }

    @Test fun distortedWeightBeforePriceColumnsIsNotAnItemAmount() {
        val receipt = SmartReceiptEngine.parse(
            "PHIEU THANH TOAN\nSL  Gia ban  T.Tien\nBot mi goi 7009\n2  B,000  16,000\nTra dao\n1  12,000  12,000"
        )
        assertEquals(listOf(12_000L), receipt.lineItems.map { it.lineTotalVnd })
        assertEquals(16_000L, receipt.uncertainSumVnd)
        assertNull(receipt.totalVnd)
    }

    @Test fun ambiguousTitleWithNumbersPromptsCloserPhotoWithoutPrefill() {
        val receipt = SmartReceiptEngine.parse("TIEM THU NGHIEM\nPIEU THA TOAN\nNhieu chu 20.000")
        assertEquals(ReceiptDocument.POSSIBLE, receipt.documentClass)
        assertNull(receipt.merchant)
        assertNull(receipt.totalVnd)
        assertTrue(receipt.lineItems.isEmpty())
    }

    @Test fun titleAloneCannotAuthorizeExtraction() {
        val receipt = SmartReceiptEngine.parse("RECEIPT")
        assertEquals(ReceiptDocument.POSSIBLE, receipt.documentClass)
        assertFalse(receipt.isReceipt)
    }
}
