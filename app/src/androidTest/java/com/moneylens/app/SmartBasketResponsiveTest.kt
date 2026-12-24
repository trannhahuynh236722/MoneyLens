package com.moneylens.app

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.moneylens.app.data.smartsnap.BasketDraft
import com.moneylens.app.data.smartsnap.BasketItemDraft
import com.moneylens.app.data.smartsnap.BasketReviewState
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.ui.screens.camera.SmartBasketReviewCard
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SmartBasketResponsiveTest {
    @get:Rule val compose = createComposeRule()

    @Test fun scanButtonFitsSupportedWidthsAndFontScales() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val before = InstrumentationRegistry.getArguments().getString("phase") == "before"
        val width = mutableStateOf(320)
        val scale = mutableStateOf(1.5f)
        var clicks = 0
        compose.setContent {
            MoneyLensTheme {
                val baseDensity = LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(baseDensity, scale.value)) {
                    Box(Modifier.requiredWidth(width.value.dp)) {
                        SmartBasketReviewCard(null, null, null, false, { clicks++ }, {}, {}, {})
                    }
                }
            }
        }
        val context = instrumentation.targetContext
        val output = File(context.filesDir, if (before) "basket-before.png" else "basket-after.png")
        output.outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        if (!before) {
            for (size in listOf(320, 360, 393, 412)) for (font in listOf(1f, 1.3f, 1.5f)) {
                compose.runOnIdle { width.value = size; scale.value = font }
                val text = compose.onNodeWithText("Quét giỏ hàng", useUnmergedTree = true)
                val layout = mutableListOf<TextLayoutResult>()
                text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
                assertEquals("$size dp / $font font scale", 1, layout.single().lineCount)
                compose.onNodeWithText("Quét giỏ hàng").performClick()
            }
            compose.runOnIdle { assertEquals(12, clicks) }
        }
    }
    @Test fun editRowKeepsUnknownPriceUntilUserEntersIt() {
        val state = mutableStateOf(BasketDraft(
            "qa-basket", "qa", listOf(BasketItemDraft(displayName = "Món QA")),
            emptyList(), "qa", false, 0, BasketReviewState.PARTIAL_UNKNOWN_PRICE
        ))
        compose.setContent {
            MoneyLensTheme {
                Box(Modifier.requiredWidth(320.dp).verticalScroll(rememberScrollState())) {
                    SmartBasketReviewCard(state.value, null, null, false, {}, {}, { state.value = it }, {})
                }
            }
        }
        compose.onNodeWithText("Món QA").assertExists()
        compose.onNodeWithContentDescription("Tăng SL").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(null, state.value.items.single().unitPriceVnd)
            assertEquals(2, state.value.items.single().quantity)
        }
        compose.onNode(hasSetTextAction() and hasText("Đơn giá (Chưa xác định)")).performScrollTo().performTextInput("12000")
        compose.runOnIdle { assertEquals(24_000L, state.value.knownTotalVnd) }
    }

}
