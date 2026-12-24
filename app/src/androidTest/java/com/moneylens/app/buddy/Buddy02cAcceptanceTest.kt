package com.moneylens.app.buddy

import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneylens.app.buddy.ui.GlobalBuddyLayout
import com.moneylens.app.buddy.ui.buddyAvoid
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.moneylens.app.buddy.ui.BuddyPlacementDiagnostics
import com.moneylens.app.navigation.MoneyLensNavHost
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Buddy02cAcceptanceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val dark = mutableStateOf(false)
    private val observations = mutableListOf<String>()

    private fun settle() { ui.mainClock.advanceTimeBy(500); Thread.sleep(350); ui.mainClock.advanceTimeBy(100) }
    private fun checkPlacement(label: String) {
        ui.runOnIdle {
            val snapshot = BuddyPlacementDiagnostics
            assertTrue("Buddy must be visible on $label: "+snapshot.hiddenReason,snapshot.visible)
            val bounds = snapshot.buddy
            assertTrue("overlap on $label", bounds == null || snapshot.obstacles.none { it.overlaps(bounds) })
            observations.add("$label: visible=${snapshot.visible}, bounds=$bounds, mode=${snapshot.mode}, reason=${snapshot.hiddenReason}, obstacles=${snapshot.obstacles.size}")
        }
        ui.onAllNodesWithContentDescription("MoneyLens Buddy")
            .assertCountEquals(if (BuddyPlacementDiagnostics.visible) 1 else 0)
    }
    private fun capture(name: String) {
        val bitmap = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val directory = File(ui.activity.getExternalFilesDir(null), "qa/buddy-engine-02c").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        bitmap.recycle()
    }
    private fun tab(name: String) { ui.onNodeWithContentDescription(name).performClick(); settle() }

    @Test fun denseLocalUiScreenshots() {
        ui.mainClock.autoAdvance = false
        val prefs = BuddyPreferencesStore.getInstance(ui.activity)
        val originalPrefs = prefs.state.value
        var store: com.moneylens.app.data.TransactionStore? = null
        var originalRecords = emptyList<com.moneylens.app.ui.screens.transaction.TransactionUi>()
        // Probe lives only for this test; changes are to Compose memory, never a persistence method.
        BuddyPlacementDiagnostics.contentProbe = {
            val current = com.moneylens.app.data.LocalTransactionStore.current
            androidx.compose.runtime.SideEffect { store = current }
        }
        prefs.setEnabled(true)
        ui.setContent { MoneyLensTheme(darkTheme=dark.value) { MoneyLensNavHost(startDestination="home") } }
        val setter = com.moneylens.app.data.TransactionStore::class.java
            .getDeclaredMethod("setTransactions", List::class.java).apply { isAccessible = true }
        try {
            settle()
            ui.waitUntil(5000) { store != null && !store!!.loading }
            ui.runOnIdle {
                originalRecords = store!!.transactions
                val qa = (1..36).map { index ->
                    com.moneylens.app.ui.screens.transaction.TransactionUi(
                        id=900000L+index,title="QA Buddy "+index,category="Ăn uống",amount=25000L+index*1000,
                        type=com.moneylens.app.ui.screens.transaction.TransactionTypeUi.EXPENSE,
                        dateLabel=java.time.LocalDate.now().withDayOfMonth(1 + index % java.time.LocalDate.now().dayOfMonth)
                            .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")),
                        time="10:00",iconKey="restaurant")
                }
                setter.invoke(store,qa)
            }
            settle()
            for (night in listOf(false,true)) {
                ui.runOnIdle { dark.value=night }; settle()
                for ((name,key) in listOf("Home" to "home","Giao dịch" to "transactions","Thống kê" to "analytics","Tài khoản" to "profile")) {
                    tab(name)
                    if (key == "transactions") {
                        ui.onNodeWithText("Danh sách").performClick(); settle()
                        ui.onAllNodes(hasText("QA Buddy", substring = true)).onFirst().assertIsDisplayed()
                    }
                    checkPlacement("dense/$name/$night")
                    capture("dense-"+(if(night) "dark-" else "light-")+key)
                }
            }
            tab("Giao dịch")
            val list = ui.onAllNodes(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(
                androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).onFirst()
            var reachedEnd = false
            repeat(30) {
                if (!reachedEnd) {
                    val axis = list.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange]
                    reachedEnd = axis.value() >= axis.maxValue()
                    if (!reachedEnd) {
                        list.performTouchInput { swipeUp() }
                        settle()
                    }
                }
            }
            assertTrue("Dense list must scroll to its end above the dock", reachedEnd)
            checkPlacement("dense-transactions-list-end")
            capture("dense-transactions-list-end")
            val dir = File(ui.activity.getExternalFilesDir(null),"qa/buddy-engine-02c")
            File(dir,"dense-observations.txt").writeText(observations.joinToString("\n"))
        } finally {
            ui.runOnIdle { if(store != null) setter.invoke(store,originalRecords) }
            BuddyPlacementDiagnostics.contentProbe=null
            prefs.setEnabled(originalPrefs.enabled)
            prefs.setPositionFraction(originalPrefs.xFraction,originalPrefs.yFraction)
        }
    }

    @Test fun settingsToggleThroughProfileUi() {
        ui.mainClock.autoAdvance = false
        val prefs = BuddyPreferencesStore.getInstance(ui.activity)
        val original = prefs.state.value
        prefs.setEnabled(true)
        ui.setContent { MoneyLensTheme { MoneyLensNavHost(startDestination = "profile") } }
        try {
            settle()
            ui.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToIndex(4)
            settle()
            ui.onNodeWithTag("buddy-global-toggle").assertExists().performClick()
            settle()
            assertFalse(prefs.state.value.enabled)
            assertTrue(BuddyRuntimeHolder.getInstance(ui.activity).homeController.state.value.isPaused)
            ui.onNodeWithTag("buddy-global-toggle").performClick()
            settle()
            assertTrue(prefs.state.value.enabled)
            capture("settings-global-toggle")
        } finally {
            prefs.setEnabled(original.enabled)
            prefs.setPositionFraction(original.xFraction,original.yFraction)
        }
    }

    @Test fun safeSpaceDragTabContinuityAndSuppression() {
        ui.mainClock.autoAdvance = false
        val route = mutableStateOf("home")
        val width = mutableStateOf(1f)
        val prefs = BuddyPreferencesStore.getInstance(ui.activity)
        val old = prefs.state.value
        val holder = BuddyRuntimeHolder.getInstance(ui.activity)
        prefs.setEnabled(true)
        prefs.setPositionFraction(.8f,.7f)
        ui.setContent {
            MoneyLensTheme {
                GlobalBuddyLayout(route.value, Modifier.fillMaxHeight().fillMaxWidth(width.value)) {
                    Box(Modifier.fillMaxWidth().height(64.dp).buddyAvoid())
                }
            }
        }
        try {
            settle()
            ui.onAllNodesWithContentDescription("MoneyLens Buddy").assertCountEquals(1)
            ui.onNodeWithContentDescription("MoneyLens Buddy").performTouchInput {
                swipe(center, center - androidx.compose.ui.geometry.Offset(80f,80f),300)
            }
            settle()
            val saved = prefs.state.value
            assertTrue(saved.xFraction < .8f)
            for (tab in listOf("transactions","analytics","profile","home")) {
                ui.runOnIdle { route.value = tab }; settle()
                ui.onAllNodesWithContentDescription("MoneyLens Buddy").assertCountEquals(1)
                assertEquals(saved,prefs.state.value)
                checkPlacement("safe-slot-$tab")
            }
            ui.runOnIdle { route.value = "camera" }; settle()
            ui.onAllNodesWithContentDescription("MoneyLens Buddy").assertCountEquals(0)
            assertTrue(holder.homeController.state.value.isPaused)
            ui.runOnIdle { route.value = "home"; prefs.setEnabled(false) }; settle()
            val generation = holder.homeController.state.value.playbackGeneration
            ui.mainClock.advanceTimeBy(3000)
            assertEquals(generation,holder.homeController.state.value.playbackGeneration)
            ui.runOnIdle { prefs.setEnabled(true); width.value = .7f }; settle()
            checkPlacement("safe-slot-resize")
            ui.runOnIdle { holder.homeController.dispatch(BuddyEvent.AppLifecycleChanged(false)) }
            assertTrue(holder.homeController.state.value.isPaused)
        } finally {
            prefs.setEnabled(old.enabled)
            prefs.setPositionFraction(old.xFraction,old.yFraction)
        }
    }

    @Test fun globalNavigationSafetyAndScreenshots() {
        ui.mainClock.autoAdvance = false
        val holder = BuddyRuntimeHolder.getInstance(ui.activity)
        val prefs = BuddyPreferencesStore.getInstance(ui.activity)
        val original = prefs.state.value
        prefs.setEnabled(true)
        val homeWidth = mutableStateOf(1f)
        ui.setContent { MoneyLensTheme(darkTheme = dark.value) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(homeWidth.value)) { MoneyLensNavHost(startDestination = "home") }
        } }
        settle()
        val repo = holder.repository
        val controller = holder.homeController
        try {
            for (night in listOf(false,true)) {
                ui.runOnIdle { dark.value = night }; settle()
                for (name in listOf("Home","Giao dịch","Thống kê","Tài khoản")) {
                    tab(name)
                    checkPlacement("$name/$night")
                    if (name == "Home") {
                        ui.onAllNodes(hasScrollToIndexAction()).onFirst().performTouchInput { swipeUp() }; settle()
                        checkPlacement("home-scrolled/$night")
                        ui.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToIndex(0); settle()
                        ui.runOnIdle { homeWidth.value = .75f }; settle()
                        checkPlacement("home-compact/$night")
                        ui.runOnIdle { homeWidth.value = 1f }; settle()
                    }
                    assertSame(repo, BuddyRuntimeHolder.getInstance(ui.activity).repository)
                    assertSame(controller, BuddyRuntimeHolder.getInstance(ui.activity).homeController)
                    capture((if(night) "dark-" else "light-") + when(name) {
                        "Home" -> "home"; "Giao dịch" -> "transactions"; "Thống kê" -> "analytics"; else -> "profile"
                    })
                }
            }
            tab("Home")
            ui.onNodeWithContentDescription("MoneyLens Buddy").performTouchInput {
                swipe(center,center-androidx.compose.ui.geometry.Offset(40f,0f),300)
            }
            settle()
            val draggedPrefs = prefs.state.value
            for(name in listOf("Giao dịch","Thống kê","Tài khoản","Home")) {
                tab(name); checkPlacement("real-drag/"+name)
                assertEquals(draggedPrefs,prefs.state.value)
            }
            tab("Giao dịch")
            ui.onNodeWithTag("transaction-filter-button").performClick(); settle()
            assertFalse(BuddyPlacementDiagnostics.visible)
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); settle()
            ui.onNodeWithTag("transaction-search").performClick()
            ui.onNodeWithTag("transaction-search").performTextInput("Buddy QA")
            settle()
            assertFalse(BuddyPlacementDiagnostics.visible)
            ui.onNodeWithTag("transaction-search").performImeAction()
            settle()
            tab("Tài khoản")
            tab("Camera")
            assertFalse(BuddyPlacementDiagnostics.visible)
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); settle()
            tab("Home")
            ui.runOnIdle { prefs.setEnabled(false) }; settle()
            assertFalse(BuddyPlacementDiagnostics.visible)
            assertTrue(controller.state.value.isPaused)
            ui.runOnIdle { prefs.setEnabled(true) }; settle()

            val dir = File(ui.activity.getExternalFilesDir(null), "qa/buddy-engine-02c").apply { mkdirs() }
            File(dir,"placement-observations.txt").writeText(observations.joinToString("\n"))
        } finally {
            prefs.setEnabled(original.enabled)
            prefs.setPositionFraction(original.xFraction,original.yFraction)
        }
    }
}
