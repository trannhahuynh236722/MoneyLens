package com.moneylens.app

import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.compose.material3.Scaffold
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.*
import com.moneylens.app.ui.screens.analytics.AnalyticsScreen
import com.moneylens.app.ui.screens.transaction.*
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Synthetic fixtures stay in a dedicated QA namespace and never appear in the user's application store. */
@RunWith(AndroidJUnit4::class)
class DashboardChartsTest {
    @get:Rule val compose = createComposeRule()
    @Test fun populatedChartsUpdateAfterActualStoreCrud() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val namespace = "moneylens_qa_charts_${System.nanoTime()}"
        val isolated = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int) = context.getSharedPreferences(namespace, mode)
        }
        val store = TransactionStore(isolated)
        val date = LocalDate.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
        val expense = TransactionUi(1, "QA food", "Ăn uống", 120000, TransactionTypeUi.EXPENSE, date, "12:00", merchant = "", iconKey = "restaurant")
        try {
            runBlocking {
                store.load()
                check(store.save(expense).let { it is com.moneylens.app.data.TransactionSaveResult.Inserted || it is com.moneylens.app.data.TransactionSaveResult.Updated })
                check(store.save(expense.copy(id = 2, title = "QA transport", amount = 80000, category = "Di chuyển")).let { it is com.moneylens.app.data.TransactionSaveResult.Inserted || it is com.moneylens.app.data.TransactionSaveResult.Updated })
                check(store.save(expense.copy(id = 3, title = "QA income", amount = 1000000, category = "Thu nhập", type = TransactionTypeUi.INCOME)).let { it is com.moneylens.app.data.TransactionSaveResult.Inserted || it is com.moneylens.app.data.TransactionSaveResult.Updated })
            }
            compose.setContent {
                MoneyLensTheme {
                    CompositionLocalProvider(LocalTransactionStore provides store) {
                        Scaffold { padding -> androidx.compose.foundation.layout.Box(Modifier.padding(padding)) { AnalyticsScreen() } }
                    }
                }
            }
            compose.onAllNodesWithText("200.000đ").assertCountEquals(2)
            compose.onNodeWithText("60%").assertExists()
            compose.onNodeWithText("40%").assertExists()
            capture("populated")
            compose.runOnIdle { runBlocking { check(store.save(expense.copy(amount = 320000)).let { it is com.moneylens.app.data.TransactionSaveResult.Inserted || it is com.moneylens.app.data.TransactionSaveResult.Updated }) } }
            compose.onAllNodesWithText("400.000đ").assertCountEquals(2)
            compose.onNodeWithText("80%").assertExists()
            compose.runOnIdle { runBlocking { check(store.delete(1)); check(store.delete(2)) } }
            compose.onNodeWithText("Chưa có chi tiêu trong kỳ này").assertExists()
            capture("after-delete-empty")
        } finally { context.deleteSharedPreferences(namespace) }
    }
    private fun capture(name: String) {
        compose.waitForIdle()
        Thread.sleep(500)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val folder = context.getExternalFilesDir("dashboard-fixture-qa")!!
        folder.mkdirs()
        File(folder, "$name.png").outputStream().use {
            checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()).compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
