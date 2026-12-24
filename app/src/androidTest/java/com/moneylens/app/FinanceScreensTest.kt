package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.*
import com.moneylens.app.ui.screens.finance.*
import com.moneylens.app.ui.screens.home.ManHinhTrangChu
import com.moneylens.app.ui.screens.transaction.form.ManHinhBieuMauGiaoDich
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** End-to-end local finance UI in a unique private namespace, never the production financial files. */
@RunWith(AndroidJUnit4::class)
class FinanceScreensTest {
    @get:Rule val compose = createComposeRule()
    private val base get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "moneylens_qa_flow_${UUID.randomUUID()}"
    private val isolated by lazy {
        object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences("$prefix-$name", mode)
        }
    }
    private lateinit var finance: FinanceStore
    private lateinit var transactions: TransactionStore
    private val route = mutableStateOf("options")
    private var originalTransactionHash: String? = null
    private var originalFinanceHash: String? = null
    private fun digest(name: String): String? {
        val file = File(base.applicationInfo.dataDir, "shared_prefs/$name.xml")
        return if (!file.exists()) null else java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
    }
    @Before fun prepare() {
        originalTransactionHash = digest("transactions")
        originalFinanceHash = digest("moneylens_finance")
        finance = FinanceStore(isolated)
        transactions = TransactionStore(isolated)
        runBlocking { finance.load(); transactions.load() }
    }
    @After fun cleanup() {
        base.deleteSharedPreferences("$prefix-moneylens_finance")
        base.deleteSharedPreferences("$prefix-transactions")
        Assert.assertEquals(originalTransactionHash, digest("transactions"))
        Assert.assertEquals(originalFinanceHash, digest("moneylens_finance"))
    }
    private fun launchRoute(initial: String) {
        route.value = initial
        compose.setContent {
            MoneyLensTheme {
                CompositionLocalProvider(LocalFinanceStore provides finance, LocalTransactionStore provides transactions) {
                    Scaffold { padding -> Box(Modifier.padding(padding)) {
                        when (route.value) {
                            "options" -> FinanceOptionsScreen({ route.value = "home" }, { route.value = "wallets" }, { route.value = "budgets" }, { route.value = "categories" })
                            "wallets" -> ManHinhVi({ route.value = "options" })
                            "categories" -> ManHinhDanhMuc({ route.value = "options" })
                            "budgets" -> ManHinhNganSach({ route.value = "options" })
                            "form" -> ManHinhBieuMauGiaoDich(onBack = { route.value = "wallets" }, onSave = { route.value = "wallets" })
                            "edit-form" -> ManHinhBieuMauGiaoDich(transactionId = 42, onBack = { route.value = "wallets" }, onSave = { route.value = "wallets" })
                            "home" -> ManHinhTrangChu(onOpenBudget = { route.value = "budgets" })
                        }
                    } }
                }
            }
        }
    }
    private fun capture(name: String) {
        compose.waitForIdle()
        Thread.sleep(600)
        val folder = base.getExternalFilesDir("finance-fixture-qa")!!
        folder.mkdirs()
        File(folder, "$name.png").outputStream().use {
            checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()).compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
    private fun scroll(text: String) {
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(text))
    }
    @Test fun createWalletAssignManualTransactionAndTransferWithoutInflatingTotals() {
        launchRoute("wallets")
        capture("wallets-empty")
        compose.onNodeWithText("+  Thêm ví mới").performScrollTo().performClick()
        capture("wallet-editor")
        compose.onNodeWithText("Tên ví").performTextReplacement("QA Cash")
        compose.onNodeWithText("Số dư ban đầu (VND)").performTextReplacement("1000000")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNode(isToggleable()).performScrollTo().performClick().assertIsOn()
        compose.onNodeWithText("Lưu ví").performScrollTo().performClick()
        compose.waitUntil(5_000) { finance.state.wallets.size == 1 }
        compose.runOnIdle { route.value = "form" }
        compose.onNodeWithTag("tx-title-input").performScrollTo().performTextReplacement("QA lunch")
        compose.onNodeWithTag("amount-input").performScrollTo().performTextReplacement("120000")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        capture("form-before-wallet-assertion")
        Assert.assertNotNull("Default wallet should be saved", finance.state.defaultWalletId)
        compose.onNodeWithText("QA Cash").performScrollTo().assertExists()
        capture("transaction-with-wallet-ime")
        compose.onNodeWithTag("tx-save-button").performScrollTo().performClick()
        capture("after-form-save-attempt")
        compose.waitUntil(5_000) { transactions.transactions.size == 1 && route.value == "wallets" }
        compose.runOnIdle {
            Assert.assertEquals(880000L, finance.state.walletBalance(finance.state.defaultWalletId!!, transactions.transactions))
            runBlocking { Assert.assertNull(finance.saveWallet(FinanceWallet("qa-bank", "QA Bank", WalletKind.BANK, 0), false)) }
        }
        compose.onNodeWithText("Chuyển tiền giữa ví").performScrollTo().performClick()
        capture("transfer-editor")
        compose.onNodeWithText("Số tiền chuyển (VND)").performTextReplacement("200000")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithText("Xác nhận chuyển").performScrollTo().performClick()
        compose.waitUntil(5_000) { finance.state.transfers.size == 1 }
        compose.onNodeWithText("Đã hiểu").performClick()
        compose.runOnIdle {
            Assert.assertEquals(1, transactions.transactions.size)
            Assert.assertEquals(680000L, finance.state.walletBalance(finance.state.defaultWalletId!!, transactions.transactions))
            Assert.assertEquals(200000L, finance.state.walletBalance("qa-bank", transactions.transactions))
        }
        capture("wallets-after-transfer")
        val reloaded = FinanceStore(isolated)
        runBlocking { reloaded.load() }
        Assert.assertEquals(finance.state, reloaded.state)
    }
    @Test fun editingKeepsOriginalTimeIconNoteAndExplicitWalletAssociation() {
        val original = com.moneylens.app.ui.screens.transaction.TransactionUi(42, "QA old", "Ăn uống", 100000,
            com.moneylens.app.ui.screens.transaction.TransactionTypeUi.EXPENSE, "06/11/2026", "14:20", "original note", "car")
        runBlocking {
            Assert.assertTrue(transactions.save(original).let { it is com.moneylens.app.data.TransactionSaveResult.Inserted || it is com.moneylens.app.data.TransactionSaveResult.Updated })
            Assert.assertNull(finance.saveWallet(FinanceWallet("cash", "QA Cash", WalletKind.CASH, 1000000), false))
            Assert.assertNull(finance.assignTransaction(42, "cash"))
        }
        launchRoute("edit-form")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("QA old").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("amount-input").performScrollTo().performTextReplacement("200000")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("tx-save-button").performScrollTo().performClick()
        capture("after-form-save-attempt")
        compose.waitUntil(5_000) { route.value == "wallets" }
        compose.runOnIdle {
            Assert.assertEquals(listOf(original.copy(amount = 200000)), transactions.transactions)
            Assert.assertEquals("cash", finance.state.assignments[42])
            Assert.assertEquals(800000L, finance.state.walletBalance("cash", transactions.transactions))
        }
        capture("after-edit-preserved-fields")
    }
    @Test fun customCategoryDefaultAndMonthlyBudgetReachFormAndHome() {
        launchRoute("categories")
        capture("categories")
        scroll("+  Thêm danh mục")
        compose.onNodeWithText("+  Thêm danh mục").performClick()
        capture("category-editor")
        compose.onNodeWithText("Tên danh mục").performTextReplacement("QA Coffee")
        compose.onNodeWithContentDescription("Biểu tượng bag").performClick()
        compose.onNodeWithContentDescription("Màu danh mục 3").performClick()
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNode(isToggleable() and SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Switch)).performScrollTo().performClick()
        compose.onNodeWithText("Lưu danh mục").performScrollTo().performClick()
        compose.waitUntil(5_000) { finance.state.categories.any { it.name == "QA Coffee" } }
        compose.runOnIdle { route.value = "form" }
        compose.onNodeWithText("QA Coffee").performScrollTo().assertExists()
        compose.runOnIdle { route.value = "budgets" }
        capture("budgets-empty")
        compose.onNodeWithText("Thiết lập ngân sách tháng ›").performClick()
        capture("budget-editor")
        compose.onNodeWithText("Ngân sách mục tiêu (VND)").performTextReplacement("2000000")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithText("Lưu ngân sách").performScrollTo().performClick()
        compose.waitUntil(5_000) { finance.state.budgets.isNotEmpty() }
        capture("budget-saved")
        compose.runOnIdle { route.value = "home" }
        compose.onNodeWithText("Còn 2.000.000đ trong ngân sách").assertExists()
        compose.onNodeWithText("2.000.000đ", substring = true).assertExists()
        capture("home-with-budget")
        compose.runOnIdle { route.value = "options" }
        capture("finance-options")
        val reloaded = FinanceStore(isolated)
        runBlocking { reloaded.load() }
        Assert.assertEquals(finance.state, reloaded.state)
    }
}
