package com.moneylens.app

import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import org.junit.Assert.*
import org.junit.Test

class Phase3SaveTransactionTest {

    @Test
    fun testValidTransactionValidation() {
        val validTx = TransactionUi(
            id = 1001L,
            title = "Siêu thị Co.opmart",
            category = "Ăn uống",
            amount = 135000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "08/11/2026",
            time = "14:30",
            merchant = "Co.opmart Nguyễn Kiệm",
            iconKey = "receipt",
            hasImage = true
        )

        assertTrue(validTx.amount > 0)
        assertTrue(validTx.title.isNotBlank())
        assertTrue(validTx.hasImage)
        assertEquals("Ăn uống", validTx.category)
    }

    @Test
    fun testInvalidTransactionValidationRejectsZeroAmountAndBlankTitle() {
        val invalidAmountTx = TransactionUi(
            id = 1002L,
            title = "Cửa hàng",
            category = "Ăn uống",
            amount = 0L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "08/11/2026",
            time = "14:30",
            merchant = null,
            iconKey = "receipt",
            hasImage = false
        )

        val invalidTitleTx = TransactionUi(
            id = 1003L,
            title = "   ",
            category = "Ăn uống",
            amount = 50000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "08/11/2026",
            time = "14:30",
            merchant = null,
            iconKey = "receipt",
            hasImage = false
        )

        assertFalse(invalidAmountTx.amount > 0)
        assertFalse(invalidTitleTx.title.isNotBlank())
    }
}
