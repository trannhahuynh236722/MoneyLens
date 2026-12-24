package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.*
import com.moneylens.app.ui.screens.transaction.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/** Uses a private QA preferences namespace; never reads or writes the user's transactions. */
@RunWith(AndroidJUnit4::class)
class TransactionSummaryStoreTest {
    @Test fun persistedCrudRefreshesSummariesAndReloads() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val namespace = "moneylens_qa_summary_${System.nanoTime()}"
        val isolated = object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences(namespace, mode)
        }
        try {
            val store = TransactionStore(isolated)
            store.load()
            val range = reportingRange(LocalDate.of(2026, 11, 6), ReportingPeriod.MONTH)
            val expense = TransactionUi(1, "QA expense", "Ăn uống", 100, TransactionTypeUi.EXPENSE, "06/11/2026", "12:00", merchant = null, iconKey = "restaurant")
            assertTrue(store.save(expense).let { it is com.moneylens.app.data.TransactionSaveResult.Inserted || it is com.moneylens.app.data.TransactionSaveResult.Updated })
            assertEquals(100L, summarizeSpending(store.transactions, range).expense)
            assertTrue(store.save(expense.copy(id = 2, title = "QA income", amount = 1000, type = TransactionTypeUi.INCOME)).let { it is com.moneylens.app.data.TransactionSaveResult.Inserted || it is com.moneylens.app.data.TransactionSaveResult.Updated })
            assertEquals(1000L, summarizeSpending(store.transactions, range).income)
            assertTrue(store.save(expense.copy(amount = 250, category = "Mua sắm")).let { it is com.moneylens.app.data.TransactionSaveResult.Inserted || it is com.moneylens.app.data.TransactionSaveResult.Updated })
            assertEquals(mapOf("Mua sắm" to 250L), summarizeSpending(store.transactions, range).categories)
            val reloaded = TransactionStore(isolated)
            reloaded.load()
            assertEquals(store.transactions, reloaded.transactions)

            val blankMerchantTx = TransactionUi(
                id = 3,
                title = "QA blank merchant",
                category = "Ăn uống",
                amount = 50_000L,
                type = TransactionTypeUi.EXPENSE,
                dateLabel = "06/11/2026",
                time = "13:00",
                merchant = "",
                iconKey = "restaurant",
                hasImage = true,
                note = "Giữ ghi chú"
            )
            assertTrue(store.save(blankMerchantTx) is TransactionSaveResult.Inserted)
            reloaded.load()
            val reloadedBlankMerchant = reloaded.transactions.first { it.id == 3L }
            assertNull(reloadedBlankMerchant.merchant)
            assertEquals("Giữ ghi chú", reloadedBlankMerchant.note)
            assertTrue(reloadedBlankMerchant.hasImage)

            assertTrue(store.delete(3))
            assertTrue(store.delete(1))
            assertEquals(0L, summarizeSpending(store.transactions, range).expense)
            assertTrue(store.delete(2))
            reloaded.load()
            assertTrue(reloaded.transactions.isEmpty())
        } finally {
            base.deleteSharedPreferences(namespace)
        }
    }
}
