package com.moneylens.app

import android.content.ContextWrapper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.FinanceStore
import com.moneylens.app.data.FinanceWallet
import com.moneylens.app.data.LocalFinanceStore
import com.moneylens.app.data.LocalTransactionStore
import com.moneylens.app.data.TransactionSaveResult
import com.moneylens.app.data.TransactionStore
import com.moneylens.app.data.WalletKind
import com.moneylens.app.data.walletBalance
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.form.ManHinhBieuMauGiaoDich
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** QA-only UI integrity tests using an isolated SharedPreferences & filesDir namespace. */
@RunWith(AndroidJUnit4::class)
class TransactionFormEditIntegrityUiTest {
    @get:Rule val compose = createComposeRule()

    private val base get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "moneylens_qa_edit_${UUID.randomUUID()}"
    private val isolatedFilesDir by lazy {
        File(base.cacheDir, "qa_files_$prefix").apply { mkdirs() }
    }
    private val isolated by lazy {
        object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int) =
                base.getSharedPreferences("$prefix-$name", mode)

            override fun getFilesDir(): File = isolatedFilesDir
        }
    }

    private lateinit var finance: FinanceStore
    private lateinit var transactions: TransactionStore
    private var originalTransactionHash: String? = null
    private var originalFinanceHash: String? = null

    private fun digest(name: String): String? {
        val file = File(base.applicationInfo.dataDir, "shared_prefs/$name.xml")
        return if (!file.exists()) null else MessageDigest.getInstance("SHA-256")
            .digest(file.readBytes()).joinToString("") { "%02x".format(it) }
    }

    @Before
    fun prepare() {
        originalTransactionHash = digest("transactions")
        originalFinanceHash = digest("moneylens_finance")
        finance = FinanceStore(isolated)
        transactions = TransactionStore(isolated)
        runBlocking {
            finance.load()
            transactions.load()
        }
    }

    @After
    fun cleanup() {
        base.deleteSharedPreferences("$prefix-moneylens_finance")
        base.deleteSharedPreferences("$prefix-transactions")
        isolatedFilesDir.deleteRecursively()
        assertEquals(originalTransactionHash, digest("transactions"))
        assertEquals(originalFinanceHash, digest("moneylens_finance"))
    }

    @Test
    fun missingTransactionIdDisablesSaveShowsErrorAndCreatesNoReplacement() {
        val existing = TransactionUi(
            id = 101L,
            title = "Existing item",
            category = "Ăn uống",
            amount = 45_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "12/11/2026",
            time = "08:00",
            merchant = "Merchant A",
            iconKey = "restaurant"
        )
        runBlocking {
            assertTrue(transactions.save(existing) is TransactionSaveResult.Inserted)
        }
        val wentBack = mutableStateOf(false)
        compose.setContent {
            MoneyLensTheme {
                CompositionLocalProvider(
                    LocalFinanceStore provides finance,
                    LocalTransactionStore provides transactions
                ) {
                    Scaffold { padding ->
                        Box(Modifier.padding(padding)) {
                            ManHinhBieuMauGiaoDich(
                                transactionId = 99_999L,
                                onBack = { wentBack.value = true },
                                onSave = {}
                            )
                        }
                    }
                }
            }
        }

        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Không tìm thấy giao dịch cần chỉnh sửa.")
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Lưu giao dịch").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Quay lại").performScrollTo().performClick()
        assertTrue(wentBack.value)
        assertEquals(listOf(existing), transactions.transactions)
    }

    @Test
    fun editingReceiptTransactionPreservesMetadataReceiptImageWalletAndResistsInvalidAndDoubleSave() {
        val receiptDir = File(isolatedFilesDir, "receipts").apply { mkdirs() }
        val receiptFile = File(receiptDir, "receipt_501.jpg")
        val receiptBytes = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05)
        receiptFile.writeBytes(receiptBytes)

        val original = TransactionUi(
            id = 501L,
            title = "Hóa đơn WinMart",
            category = "Ăn uống",
            amount = 150_000L,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = "15/11/2026",
            time = "19:45",
            merchant = "WinMart",
            iconKey = "receipt",
            hasImage = true,
            note = "Ghi chú chi tiết",
            idempotencyKey = "draft_501"
        )
        runBlocking {
            assertTrue(transactions.save(original) is TransactionSaveResult.Inserted)
            assertNull(finance.saveWallet(FinanceWallet("qa-cash", "QA Cash", WalletKind.CASH, 1_000_000L), false))
            assertNull(finance.assignTransaction(501L, "qa-cash"))
        }

        val saveCallbacks = mutableStateOf(0)
        compose.setContent {
            MoneyLensTheme {
                CompositionLocalProvider(
                    LocalFinanceStore provides finance,
                    LocalTransactionStore provides transactions
                ) {
                    Scaffold { padding ->
                        Box(Modifier.padding(padding)) {
                            ManHinhBieuMauGiaoDich(
                                transactionId = 501L,
                                onBack = {},
                                onSave = { saveCallbacks.value += 1 }
                            )
                        }
                    }
                }
            }
        }

        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Hóa đơn WinMart").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Hóa đơn đã chụp").performScrollTo().assertExists()
        compose.onNodeWithText("Ảnh hóa đơn đã đính kèm").performScrollTo().assertExists()
        compose.onNodeWithText("Ghi chú chi tiết").performScrollTo().assertExists()

        // Invalid amount 0 must not mutate stored data
        compose.onNodeWithTag("amount-input").performScrollTo().performTextReplacement("")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("tx-save-button").performScrollTo().performClick()
        compose.onNodeWithText("Đã hiểu").performClick()
        assertEquals(0, saveCallbacks.value)
        assertEquals(listOf(original), transactions.transactions)

        // Valid edit via native numeric amount input + rapid double tap on Save
        compose.onNodeWithTag("amount-input").performScrollTo().performTextReplacement("220000")
        compose.onNodeWithTag("tx-title-input").performScrollTo().performTextReplacement("Hóa đơn WinMart đã sửa")
        compose.onNodeWithTag("tx-note-input").performScrollTo().performTextReplacement("Ghi chú mới")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        val saveButton = compose.onNodeWithTag("tx-save-button").performScrollTo()
        saveButton.performClick()
        saveButton.performClick()

        compose.waitUntil(5_000) { saveCallbacks.value == 1 }
        assertEquals(1, saveCallbacks.value)

        val reloadedTx = TransactionStore(isolated)
        val reloadedFinance = FinanceStore(isolated)
        runBlocking {
            reloadedTx.load()
            reloadedFinance.load()
        }

        assertEquals(1, reloadedTx.transactions.size)
        val saved = reloadedTx.transactions.single()
        assertEquals(501L, saved.id)
        assertEquals("Hóa đơn WinMart đã sửa", saved.title)
        assertEquals(220_000L, saved.amount)
        assertEquals("19:45", saved.time)
        assertEquals("receipt", saved.iconKey)
        assertTrue(saved.hasImage)
        assertEquals("WinMart", saved.merchant)
        assertEquals("Ghi chú mới", saved.note)
        assertEquals("draft_501", saved.idempotencyKey)
        assertEquals("qa-cash", reloadedFinance.state.assignments[501L])
        assertEquals(780_000L, reloadedFinance.state.walletBalance("qa-cash", reloadedTx.transactions))
        assertTrue(receiptFile.exists())
        assertArrayEquals(receiptBytes, receiptFile.readBytes())
    }
}
