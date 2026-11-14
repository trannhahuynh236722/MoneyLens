package com.moneylens.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.FinanceStore
import com.moneylens.app.data.TransactionStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CameraReceiptSaveUiE2eTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun testCameraNavigationSmokeTest(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        // Wait for MainActivity Home screen
        composeTestRule.waitUntil(timeoutMillis = 5000) {
            composeTestRule.onAllNodesWithText("Xin chào,").fetchSemanticsNodes().isNotEmpty()
        }

        // 1. Verify Camera tab on Bottom Navigation
        val cameraTab = composeTestRule.onNodeWithText("Camera")
        cameraTab.assertExists()
        cameraTab.performClick()

        composeTestRule.waitForIdle()

        // 2. Load stores to verify initial transactions
        val txStore = TransactionStore(context)
        val financeStore = FinanceStore(context)
        txStore.load()
        financeStore.load()

        assertNotNull("TransactionStore must load", txStore.transactions)
        assertNotNull("FinanceStore must load", financeStore.state)
    }
}
