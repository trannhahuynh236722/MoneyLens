package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.core.app.ActivityOptionsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.LocalTransactionStore
import com.moneylens.app.data.TransactionSaveResult
import com.moneylens.app.data.TransactionStore
import com.moneylens.app.ui.screens.profile.ProfileScreen
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/**
 * Isolated QA UI verification for MVP-05B2 CSV export on ProfileScreen.
 * Uses a UUID-prefixed SharedPreferences namespace and temporary cache file URI.
 */
@RunWith(AndroidJUnit4::class)
class CsvExportUiVerificationTest {

    @get:Rule
    val compose = createComposeRule()

    private fun sha256(file: File): String {
        if (!file.exists()) return "absent"
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buf = ByteArray(8192)
            var read: Int
            while (stream.read(buf).also { read = it } >= 0) md.update(buf, 0, read)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    @Test
    fun profileCsvExportWritesUtf8SchemaWithFormulaProtectionAndNoStoreMutation() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "qa_05b2_${UUID.randomUUID()}"
        val isolated = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) =
                base.getSharedPreferences("${prefix}_$name", mode)
        }
        val realTxFile = File(base.filesDir.parentFile, "shared_prefs/transactions.xml")
        val realFinanceFile = File(base.filesDir.parentFile, "shared_prefs/moneylens_finance.xml")
        val beforeTxHash = sha256(realTxFile)
        val beforeFinanceHash = sha256(realFinanceFile)
        val outputFile = File(base.cacheDir, "${prefix}_export.csv")

        try {
            val store = TransactionStore(isolated)
            val tx1 = TransactionUi(
                id = 801L,
                title = "Phở bò Hà Nội",
                category = "Ăn uống",
                amount = 65_000L,
                type = TransactionTypeUi.EXPENSE,
                dateLabel = "28/11/2026",
                time = "08:15",
                merchant = "Quán Phở 10",
                iconKey = "restaurant",
                note = "=SUM(A1:A2)"
            )
            runBlocking {
                store.load()
                assertTrue(store.save(tx1) is TransactionSaveResult.Inserted)
            }
            val beforeItems = store.transactions.toList()

            var launchedSuggestedName: String? = null
            val fakeRegistryOwner = object : ActivityResultRegistryOwner {
                override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
                    override fun <I, O> onLaunch(
                        requestCode: Int,
                        contract: ActivityResultContract<I, O>,
                        input: I,
                        options: ActivityOptionsCompat?
                    ) {
                        launchedSuggestedName = input?.toString()
                        @Suppress("UNCHECKED_CAST")
                        dispatchResult(requestCode, Uri.fromFile(outputFile) as O)
                    }
                }
            }

            compose.setContent {
                MoneyLensTheme {
                    CompositionLocalProvider(
                        LocalTransactionStore provides store,
                        LocalActivityResultRegistryOwner provides fakeRegistryOwner
                    ) {
                        Scaffold { padding ->
                            Box(Modifier.padding(padding)) {
                                ProfileScreen()
                            }
                        }
                    }
                }
            }

            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Xuất dữ liệu"))
            compose.onNodeWithText("Xuất dữ liệu").assertIsDisplayed().performClick()

            compose.waitUntil(5_000) { outputFile.exists() && outputFile.length() > 0L }
            compose.onNodeWithText("Đã xuất CSV giao dịch thành công.").assertIsDisplayed()
            compose.onNodeWithText("Đã hiểu").performClick()

            assertTrue(launchedSuggestedName?.endsWith(".csv") == true)
            val bytes = outputFile.readBytes()
            assertTrue(bytes.size >= 3)
            assertEquals(0xEF.toByte(), bytes[0])
            assertEquals(0xBB.toByte(), bytes[1])
            assertEquals(0xBF.toByte(), bytes[2])

            val content = bytes.toString(Charsets.UTF_8)
            assertTrue(content.contains("\"ID\",\"Tên giao dịch\",\"Loại\",\"Danh mục\",\"Số tiền VND\",\"Ngày\",\"Giờ\",\"Cửa hàng\",\"Ghi chú\""))
            assertTrue(content.contains("Phở bò Hà Nội"))
            assertTrue(content.contains("Quán Phở 10"))
            assertTrue(content.contains("\"'=SUM(A1:A2)\""))
            assertEquals(beforeItems, store.transactions)
        } finally {
            outputFile.delete()
            base.deleteSharedPreferences("${prefix}_transactions")
            assertEquals(beforeTxHash, sha256(realTxFile))
            assertEquals(beforeFinanceHash, sha256(realFinanceFile))
        }
    }
}
