package com.moneylens.app

import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.FinanceStore
import com.moneylens.app.data.TransactionSaveResult
import com.moneylens.app.data.TransactionStore
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.displayTitle
import com.moneylens.app.ui.screens.transaction.form.FormSaveOutcome
import com.moneylens.app.ui.screens.transaction.form.MAX_LOCAL_TRANSACTION_AMOUNT
import com.moneylens.app.ui.screens.transaction.form.TransactionBuildResult
import com.moneylens.app.ui.screens.transaction.form.appendAmountDigits
import com.moneylens.app.ui.screens.transaction.form.buildValidatedTransactionForSave
import com.moneylens.app.ui.screens.transaction.form.clearAmountDigits
import com.moneylens.app.ui.screens.transaction.form.deleteLastAmountDigit
import com.moneylens.app.ui.screens.transaction.form.formatVnd
import com.moneylens.app.ui.screens.transaction.form.loadTransactionFormInitialState
import com.moneylens.app.ui.screens.transaction.form.quickAmountSuggestionsForCategory
import com.moneylens.app.ui.screens.transaction.form.saveLocalTransactionForm
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddTransactionAmountAndOptionalNameTest {

    @Test
    fun `formatVnd formats raw digits with dot separators`() {
        assertEquals("0", formatVnd(""))
        assertEquals("0", formatVnd("0"))
        assertEquals("0", formatVnd("000"))
        assertEquals("5", formatVnd("005"))
        assertEquals("500", formatVnd("500"))
        assertEquals("1.000", formatVnd("1000"))
        assertEquals("10.000", formatVnd("10000"))
        assertEquals("2.222.222", formatVnd("2222222"))
        assertEquals("999.999.999.999.999", formatVnd("999999999999999"))
    }

    @Test
    fun `keypad handlers keep raw digits only ignore dots and enforce limits`() {
        var digits = ""
        digits = appendAmountDigits(digits, "0")
        assertEquals("", digits)

        digits = appendAmountDigits(digits, ".")
        assertEquals("", digits)

        digits = appendAmountDigits(digits, "1")
        digits = appendAmountDigits(digits, "0")
        digits = appendAmountDigits(digits, ".")
        digits = appendAmountDigits(digits, "0")
        digits = appendAmountDigits(digits, "0")
        assertEquals("1000", digits)
        assertEquals("1.000", formatVnd(digits))

        digits = deleteLastAmountDigit(digits)
        assertEquals("100", digits)

        digits = clearAmountDigits()
        assertEquals("", digits)
        assertEquals("0", formatVnd(digits))

        val maxDigits = MAX_LOCAL_TRANSACTION_AMOUNT.toString()
        assertEquals(maxDigits, appendAmountDigits(maxDigits, "9"))
    }

    @Test
    fun `quickAmountSuggestionsForCategory returns category-specific and history-aware amounts`() {
        val foodDefaults = quickAmountSuggestionsForCategory("Ăn uống", TransactionTypeUi.EXPENSE)
        assertEquals(listOf(25_000L, 50_000L, 100_000L, 200_000L), foodDefaults)

        val transportDefaults = quickAmountSuggestionsForCategory("Di chuyển", TransactionTypeUi.EXPENSE)
        assertEquals(listOf(10_000L, 20_000L, 50_000L, 100_000L), transportDefaults)

        val incomeDefaults = quickAmountSuggestionsForCategory("Thu nhập", TransactionTypeUi.INCOME)
        assertEquals(listOf(500_000L, 1_000_000L, 2_000_000L, 5_000_000L), incomeDefaults)

        val history = listOf(
            TransactionUi(1L, "Phở", "Ăn uống", 35_000L, TransactionTypeUi.EXPENSE, "01/12/2026", "08:00", iconKey = "food"),
            TransactionUi(2L, "Cơm", "Ăn uống", 35_000L, TransactionTypeUi.EXPENSE, "02/12/2026", "12:00", iconKey = "food"),
        )
        val foodWithHistory = quickAmountSuggestionsForCategory("Ăn uống", TransactionTypeUi.EXPENSE, history)
        assertEquals(35_000L, foodWithHistory.first())
        assertEquals(4, foodWithHistory.size)
    }

    @Test
    fun `blank transaction name saves safely and falls back to category in displayTitle`() = runBlocking {
        val context = TestContext()
        val store = object : TransactionStore(context) {
            init { loading = false }

            override suspend fun saveTransaction(item: TransactionUi): TransactionSaveResult {
                if (item.amount <= 0 || (item.title.isBlank() && item.category.isBlank())) {
                    return TransactionSaveResult.Error("Invalid")
                }
                transactions = (transactions + item).sortedByDescending { it.id }
                return TransactionSaveResult.Inserted(item)
            }
        }
        val finance = object : FinanceStore(context) {
            init {
                loading = false
                state = FinanceState()
            }
        }

        val initial = loadTransactionFormInitialState(
            transactionId = null,
            initialCategory = "Di chuyển",
            transactions = emptyList(),
            financeState = finance.state,
            defaultDate = "03/12/2026"
        )
        assertEquals("car", initial.recordIcon)

        val outcome = saveLocalTransactionForm(
            store = store,
            finance = finance,
            transactionId = null,
            draftId = 5001L,
            title = "   ",
            amountText = "50000",
            category = "Di chuyển",
            type = TransactionTypeUi.EXPENSE,
            date = "03/12/2026",
            note = "",
            recordTime = "09:30",
            recordIcon = initial.recordIcon,
            selectedWalletId = null
        )

        assertTrue(outcome is FormSaveOutcome.Saved)
        assertEquals(1, store.transactions.size)
        val saved = store.transactions.single()
        assertEquals("", saved.title)
        assertEquals("Di chuyển", saved.category)
        assertEquals(50_000L, saved.amount)
        assertEquals("car", saved.iconKey)
        assertEquals("Di chuyển", saved.displayTitle())

        // Non-blank title keeps custom name
        val named = saved.copy(title = "Grab đi làm")
        assertEquals("Grab đi làm", named.displayTitle())
        assertFalse(saved.title.isNotBlank())

        // Invalid raw amount still fails validation even when title is blank
        val invalidAmountResult = buildValidatedTransactionForSave(
            transactionId = null,
            draftId = 5002L,
            existingTransactions = emptyList(),
            title = "",
            amountText = "",
            category = "Di chuyển",
            type = TransactionTypeUi.EXPENSE,
            date = "03/12/2026",
            note = "",
            recordTime = "09:30",
            recordIcon = "car"
        )
        assertTrue(invalidAmountResult is TransactionBuildResult.ValidationError)
    }
}
