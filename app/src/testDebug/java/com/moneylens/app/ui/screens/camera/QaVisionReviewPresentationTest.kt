package com.moneylens.app.ui.screens.camera

import java.math.BigDecimal
import java.util.Currency
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class QaVisionReviewPresentationTest {
    private val vnd = QaAmountRules(Currency.getInstance("VND"), Locale.forLanguageTag("vi-VN"))
    private val usd = QaAmountRules(Currency.getInstance("USD"), Locale.US)

    @Test fun vndSupportsIntegersAndLocalGrouping() {
        assertEquals(0, vnd.fractionDigits)
        assertEquals(BigDecimal("25000"), vnd.parse("25000"))
        assertEquals(BigDecimal("25000"), vnd.parse("25.000"))
        assertTrue(vnd.format(BigDecimal("25000")).contains("25.000"))
        assertNull(vnd.parse("12,50"))
        assertNull(vnd.parse("12.50"))
    }

    @Test fun usdPreservesExactDecimalsAndGrouping() {
        assertEquals(2, usd.fractionDigits)
        assertEquals(BigDecimal("1234.50"), usd.parse("1,234.50"))
        assertEquals(BigDecimal("12.50"), usd.parse("12,50"))
        assertEquals(BigDecimal("0.01"), usd.parse(".01"))
        assertEquals("$12.50", usd.format(BigDecimal("12.50")))
        assertNull(usd.parse("1.234"))
    }

    @Test fun malformedOrExcessiveAmountsDoNotEnableConfirmation() {
        for (bad in listOf("", "0", "0.00", "-1", "1e2", "1.2.3", "12,34.00", "10000000000000.00", "25 USD")) {
            assertNull(bad, usd.parse(bad))
        }
        assertEquals(BigDecimal("9999999999999.99"), usd.parse("9999999999999.99"))
    }

    @Test fun precisionAndLocaleAreIndependentOfHardcodedVnd() {
        val eur = QaAmountRules(Currency.getInstance("EUR"), Locale.FRANCE)
        assertEquals(BigDecimal("1234.50"), eur.parse("1\u202f234,50"))
        val jpy = QaAmountRules(Currency.getInstance("JPY"), Locale.JAPAN)
        assertEquals(0, jpy.fractionDigits)
        assertNull(jpy.parse("12.50"))
    }

    @Test fun buddyUsesStageRatherThanAmount() {
        val expected = listOf("Sẵn sàng nhận diện", "Đang phân tích", "Đã nhận diện", "Cần bạn kiểm tra",
            "Chưa nhận diện được", "AI tạm thời không khả dụng", "Đã hủy nhận diện", "Nhập thông tin")
        assertEquals(expected, QaReviewStage.entries.map { qaBuddyCopy(it).title })
        assertEquals("Ghi nhận thành công", qaBuddyCopy(QaReviewStage.Manual, saved = true).title)
        assertEquals("Bạn điền thông tin chi tiêu giúp mình nhé!", qaBuddyCopy(QaReviewStage.Manual).message)
    }

    @Test fun onlyTheLockedMouseReplayGetsTheEvidenceBackedDisplayTitle() {
        val result = QaVisionResult("Chuột", "Chuột", "214", null, null, "HISTORICAL_RESPONSE_REPLAY",
            true, null, null, null, null)
        val digest = approvedQaReplays.entries.single { it.value == "RW-ELEC-01" }.key
        assertEquals("Chuột máy tính", qaReplayDisplayTitle(digest, result))
        assertEquals("Chuột", result.title)
        assertEquals("Chuột", qaReplayDisplayTitle("different", result))
        assertEquals("Chuột", qaReplayDisplayTitle(digest, result.copy(source = "SYNTHETIC_FAKE")))
    }
}
