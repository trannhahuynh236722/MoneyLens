package com.moneylens.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.moneylens.app.navigation.MoneyLensNavHost

class MainActivity : ComponentActivity() {

    override fun onCreate(
        savedInstanceState: Bundle?
    ) {
        super.onCreate(savedInstanceState)

        if (BuildConfig.DEBUG) {
            com.moneylens.app.navigation.NavigationFrameProbe.runId =
                intent.getStringExtra("nav_probe_run")
            if (intent.hasExtra("nav_probe_buddy")) {
                com.moneylens.app.buddy.BuddyPreferencesStore.getInstance(this)
                    .setEnabled(intent.getBooleanExtra("nav_probe_buddy", true))
            }
        }

        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false

        setContent {

            com.moneylens.app.ui.theme.MoneyLensAppTheme {

                if (BuildConfig.DEBUG && intent.getBooleanExtra("buddy_chat_demo", false)) {
                    com.moneylens.app.navigation.BuddyChatDemoHost(onExit = { finish() })
                } else MoneyLensNavHost()
            }
        }
    }
}
