package com.moneylens.app.ui.theme

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class AppearanceMode(val label: String) { SYSTEM("Theo hệ thống"), LIGHT("Sáng"), DARK("Tối") }
class AppearanceSettings(private val context: Context) {
    private val prefs = context.getSharedPreferences("moneylens_appearance", Context.MODE_PRIVATE)

    var mode by mutableStateOf(
        prefs.getString("mode", "SYSTEM")?.let { value ->
            AppearanceMode.entries.find { it.name == value }
        } ?: AppearanceMode.SYSTEM
    )
        private set

    suspend fun load() {
        val loaded = withContext(Dispatchers.IO) {
            val value = prefs.getString("mode", "SYSTEM")
            AppearanceMode.entries.find { it.name == value } ?: AppearanceMode.SYSTEM
        }
        mode = loaded
    }

    suspend fun select(value: AppearanceMode): Boolean {
        val saved = withContext(Dispatchers.IO) {
            prefs.edit().putString("mode", value.name).commit()
        }
        if (saved) mode = value
        return saved
    }
}
val LocalAppearanceSettings = staticCompositionLocalOf<AppearanceSettings?> { null }
@Composable
fun MoneyLensAppTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current.applicationContext
    val settings = remember { AppearanceSettings(context) }
    LaunchedEffect(settings) { settings.load() }
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val dark = when (settings.mode) { AppearanceMode.SYSTEM -> systemDark; AppearanceMode.DARK -> true; AppearanceMode.LIGHT -> false }
    val view = androidx.compose.ui.platform.LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            (view.context as? android.app.Activity)?.window?.let { window ->
                window.setBackgroundDrawable(
                    android.graphics.drawable.ColorDrawable(
                        if (dark) 0xFF17191E.toInt() else 0xFFFAF8F3.toInt()
                    )
                )
                androidx.core.view.WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
        }
    }
    CompositionLocalProvider(LocalAppearanceSettings provides settings) { MoneyLensTheme(darkTheme = dark, content = content) }
}
