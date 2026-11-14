package com.moneylens.app

import com.moneylens.app.data.transactionsCsv
import com.moneylens.app.ui.screens.transaction.*
import org.junit.Assert.*
import org.junit.Test

class TransactionExportTest {
    @Test fun emptyExportHasHeaderAndRealRowsAreEscaped() {
        assertTrue(transactionsCsv(emptyList()).contains("Số tiền VND"))
        val row = TransactionUi(1, "=SUM(1,2)", "Ăn uống", 12000, TransactionTypeUi.EXPENSE, "06/11/2026", "12:00", "Ghi \"chú\"\nxuống dòng", "restaurant")
        val csv = transactionsCsv(listOf(row))
        assertTrue(csv.startsWith("\uFEFF"))
        assertTrue(csv.contains("\"'=SUM(1,2)\""))
        assertTrue(csv.contains("\"Ghi \"\"chú\"\"\nxuống dòng\""))
        assertTrue(csv.contains("\"12000\""))
    }
}
