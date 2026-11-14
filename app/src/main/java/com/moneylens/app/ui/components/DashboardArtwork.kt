package com.moneylens.app.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneylens.app.ui.theme.MoneyLensDesign

/** Original background vectors, kept at their Figma viewport proportions. */
@Composable
fun DashboardArtwork(account: Boolean = false) {
    val dark = MoneyLensDesign.colors.isDark
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = maxWidth.value / 390f
        FigmaAsset(
            if (account) { if (dark) "9bdba.svg" else "f0a93.svg" }
            else { if (dark) "8b1d3.svg" else "b82b9.svg" },
            Modifier.wrapContentSize(androidx.compose.ui.Alignment.TopStart, unbounded = true).offset(((if (account) -160f else -91f) * scale).dp,
                (((if (account) -27f else -71f) * scale) - 36f).dp)
                .requiredSize(((if (account) 658f else 579f) * scale).dp, ((if (account) 871f else 915f) * scale).dp)
        )
    }
}
