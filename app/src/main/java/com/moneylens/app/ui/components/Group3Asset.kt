package com.moneylens.app.ui.components

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/** Missing downloads must not crash a frontend destination. No replacement artwork is invented. */
@Composable
fun Group3Asset(file: String, modifier: Modifier = Modifier, tint: Color? = null) {
    val context = LocalContext.current
    val available = remember(context, file) {
        runCatching { context.assets.open("figma/$file").use { it.available() > 0 } }.getOrDefault(false)
    }
    if (available) FigmaAsset(file, modifier, tint)
    else androidx.compose.foundation.layout.Spacer(modifier)
}
