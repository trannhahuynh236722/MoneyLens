package com.moneylens.app

import com.moneylens.app.data.ocr.ReceiptParser
import org.junit.Assert.*
import org.junit.Test

class ReceiptParserTest {

    @Test
    fun parseCoopmartReceiptWithSubtotalVatAndTotalAmount() {
        val rawText = """
            SIÊU THỊ CO.OPMART NGUYỄN KIỆM
            571 Nguyễn Kiệm, P.9, Q.Phú Nhuận, TP.HCM
            MST: 0300481523
            Ngày: 08/11/2026 14:30
            
            1. Sữa tươi Vinamilk 1L x 2       72.000
            2. Bánh mì Sandwich               25.000
            3. Táo Gala Mỹ 1kg                45.000
            ----------------------------------------
            TẠM TÍNH                         142.000
            GIẢM GIÁ GIỜ VÀNG                -17.000
            VAT (8%)                           10.000
            ----------------------------------------
            TỔNG CỘNG                        135.000 đ
            THANH TOÁN TIỀN MẶT              135.000
            Tiền thừa                          65.000
        """.trimIndent()

        val result = ReceiptParser.parseText(rawText)

        assertTrue(result.isSuccess)
        assertEquals("Tin cậy cao", result.confidenceLabel)
        assertEquals("SIÊU THỊ CO.OPMART NGUYỄN KIỆM", result.merchant)
        assertEquals("08/11/2026", result.date)
        assertEquals(135000L, result.amount)
    }

    @Test
    fun parseHighlandsCoffeeReceiptWithVndSuffix() {
        val rawText = """
            HIGHLANDS COFFEE - NGUYỄN VĂN CỪ
            Mã HĐ: HD98421
            Ngày: 07-11-2026
            
            1. Phin Sữa Đá L                   39,000
            2. Trà Đào Cam Sả M                45,000
            ----------------------------------------
            Tổng tiền                          84.000 VND
            Cần thanh toán                     84.000 VND
        """.trimIndent()

        val result = ReceiptParser.parseText(rawText)

        assertTrue(result.isSuccess)
        assertEquals("HIGHLANDS COFFEE - NGUYỄN VĂN CỪ", result.merchant)
        assertEquals("07/11/2026", result.date)
        assertEquals(84000L, result.amount)
    }

    @Test
    fun parseBachHoaXanhReceiptWithSpaceSeparatedNumbers() {
        val rawText = """
            BÁCH HÓA XANH QUẬN 7
            ĐIỆN THOẠI: 19001908
            NGÀY 06/11/2026
            
            Rau cải ngọt 500g                 12 000
            Thịt heo xay 300g                 48 000
            TỔNG TIỀN THANH TOÁN              60 000 đ
        """.trimIndent()

        val result = ReceiptParser.parseText(rawText)

        assertTrue(result.isSuccess)
        assertEquals("BÁCH HÓA XANH QUẬN 7", result.merchant)
        assertEquals("06/11/2026", result.date)
        assertEquals(60000L, result.amount)
    }

    @Test
    fun parseTotalOnNextLineFormat() {
        val rawText = """
            NHÀ HÀNG HẢI SẢN PHÚ QUỐC
            Ngày 04/11/2026
            Lẩu hải sản                       450.000
            Cua rang me                       750.000
            TỔNG CỘNG THANH TOÁN
            1.200.000 VNĐ
        """.trimIndent()

        val result = ReceiptParser.parseText(rawText)

        assertTrue(result.isSuccess)
        assertEquals("NHÀ HÀNG HẢI SẢN PHÚ QUỐC", result.merchant)
        assertEquals("04/11/2026", result.date)
        assertEquals(1200000L, result.amount)
    }

    @Test
    fun parseUnaccentedVietnameseReceipt() {
        val rawText = """
            SIEU THI COOPMART TRUNG TAM
            NGAY: 03/11/2026
            1. SUA TUOI                       30.000
            2. BANH NGT                       20.000
            TONG CONG                        50.000 VND
        """.trimIndent()

        val result = ReceiptParser.parseText(rawText)

        assertTrue(result.isSuccess)
        assertEquals("SIEU THI COOPMART TRUNG TAM", result.merchant)
        assertEquals("03/11/2026", result.date)
        assertEquals(50000L, result.amount)
    }

    @Test
    fun parseReceiptWithoutExplicitTotalKeywordsReturnsNullAmount() {
        val rawText = """
            CỬA HÀNG THỜI TRANG
            Ngày 02/11/2026
            Áo sơ mi                          250.000
            Quần tây                          350.000
        """.trimIndent()

        val result = ReceiptParser.parseText(rawText)

        assertTrue(result.isSuccess) // Merchant and date found
        assertEquals("CỬA HÀNG THỜI TRANG", result.merchant)
        assertEquals("02/11/2026", result.date)
        assertNull(result.amount) // Amount is null because NO explicit total keyword exists!
        assertEquals("Cần kiểm tra", result.confidenceLabel)
    }

    @Test
    fun handleEmptyOrNoisyReceiptGracefully() {
        val emptyResult = ReceiptParser.parseText("")
        assertFalse(emptyResult.isSuccess)
        assertEquals("Không nhận diện được", emptyResult.confidenceLabel)
        assertNull(emptyResult.amount)
        assertNull(emptyResult.merchant)

        val noisyText = "Cảm ơn quý khách!\nHẹn gặp lại!"
        val noisyResult = ReceiptParser.parseText(noisyText)
        assertFalse(noisyResult.isSuccess)
        assertEquals("Không nhận diện được", noisyResult.confidenceLabel)
        assertNull(noisyResult.amount)
    }
}
