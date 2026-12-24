package com.moneylens.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.moneylens.app.BuildConfig
import com.moneylens.app.buddy.BuddyAssistantMode
import com.moneylens.app.buddy.BuddyChatHistory
import com.moneylens.app.buddy.buildBuddyAccountFinanceSnapshot
import com.moneylens.app.buddy.ui.BuddyAssistantScreen
import com.moneylens.app.buddy.ui.BuddyChatFixture
import java.time.YearMonth

@Composable
internal fun BuddyChatDestination(onBack: () -> Unit, history: BuddyChatHistory, fixture: BuddyChatFixture? = null) {
    BuddyAssistantScreen(BuddyAssistantMode.CHAT, onBack, history.offlineTurns, history.onlineTurns, fixture)
}

/** Opens the production Chat destination with in-memory data only in Debug. */
@Composable
internal fun BuddyChatDemoHost(onExit: () -> Unit) {
    if (!BuildConfig.DEBUG) return
    val nav = rememberNavController()
    val history = remember { BuddyChatHistory() }
    val fixture = remember {
        BuddyChatFixture(-1, buildBuddyAccountFinanceSnapshot(-1, YearMonth.now(), emptyList(), null),
            online = false, label = "Chat chính · Dữ liệu giả định")
    }
    NavHost(navController = nav, startDestination = "buddy_chat") {
        composable("buddy_chat") { BuddyChatDestination(onExit, history, fixture) }
    }
}
