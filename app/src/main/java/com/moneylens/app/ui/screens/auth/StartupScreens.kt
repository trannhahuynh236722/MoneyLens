package com.moneylens.app.ui.screens.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import com.moneylens.app.ui.components.*
import com.moneylens.app.ui.theme.MoneyLensDesign
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.moneylens.app.buddy.BuddyRuntimeHolder

/** Graphic introduction uses Figma's 390 x 844 artboard, proportional at compact widths.
 * Native text/actions remain separate semantics; shorter windows can scroll.
 */
@Composable
internal fun IntroStage(splash: Boolean = false, reflow: Boolean = false, content: @Composable IntroScope.() -> Unit) {
    val backdrop = if (!splash) Color.Transparent
        else if (MaterialTheme.colorScheme.background.luminance() > .5f) Color(0xFFFAFAF7)
        else MaterialTheme.colorScheme.background
    MoneyLensBackground {
        val palette = MoneyLensDesign.colors
        BoxWithConstraints(Modifier.fillMaxSize().drawWithCache {
            val brush = Brush.linearGradient(0f to palette.gradientStart, .45f to palette.gradientMid, 1f to palette.gradientEnd,
                start = Offset.Zero, end = Offset(size.width * (294.704f / 390f), size.height * (756.547f / 844f)))
            onDrawBehind { if (reflow) drawRect(brush) }
        }.background(backdrop).clipToBounds()) {
            val scale = minOf(maxWidth.value / 390f, 1.25f)
            val width = 390.dp * scale
            val extra = if (reflow) (androidx.compose.ui.platform.LocalDensity.current.fontScale - 1f).coerceAtLeast(0f) else 0f
            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.width(width).heightIn(min = ((844 + extra * 220).dp * scale) + 32.dp).navigationBarsPadding().padding(bottom = 32.dp)) {
                    IntroScope(scale, extra).content()
                }
            }
        }
    }
}

internal class IntroScope(val scale: Float, private val extra: Float = 0f) {
    fun yPosition(y: Float): Float = y + extra * (if (y >= 300f) 220f else if (y >= 190f) 120f else 0f)
    fun slot(x: Float, y: Float, w: Float, h: Float): Modifier =
        Modifier.offset((x * scale).dp, (yPosition(y) * scale).dp).size((w * scale).dp, (h * scale).dp)
    @Composable fun art(file: String, x: Float, y: Float, w: Float, h: Float = w) =
        FigmaAsset(file, slot(x, y, w, h))
    @Composable fun label(text: String, y: Float, size: Float = 14f, bold: Boolean = false,
                          muted: Boolean = false, x: Float = 24f, width: Float = 342f,
                          align: TextAlign = TextAlign.Center, lineHeight: Float = size * 1.36f) {
        Text(text, Modifier.offset((x * scale).dp, (yPosition(y) * scale).dp).width((width * scale).dp),
            color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
            fontSize = (size * scale).sp, lineHeight = (lineHeight * scale).sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, textAlign = align)
    }
    @Composable fun action(label: String, y: Float, onClick: () -> Unit, primary: Boolean = true) {
        Button(onClick, slot(24f, y, 342f, 55f).heightIn(min = 48.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                contentColor = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.secondary)) {
            Text(label, fontWeight = FontWeight.Bold, fontSize = (15 * scale).sp)
        }
    }
}

@Composable
fun SplashScreen() {
    IntroStage(splash = true) {
        art("ca765.svg", -96f, 74f, 255f)
        art("5d6c8.svg", 258f, 265f, 173f)
        art("b4770.svg", 190f, 36f, 94f)
        val context = LocalContext.current
        val buddy = remember(context) { BuddyRuntimeHolder.getInstance(context) }
        val master by produceState<android.graphics.Bitmap?>(null, buddy) {
            value = buddy.repository.loadCharacterFrame(buddy.catalog.masterFrameId)
        }
        master?.let { Image(it.asImageBitmap(), null, slot(54f, 194f, 284f, 284f)) }
        Row(Modifier.offset((67 * scale).dp, (479 * scale).dp)) {
            Text("Money", fontSize = (45 * scale).sp, fontWeight = FontWeight.ExtraBold)
            Text("Lens", fontSize = (45 * scale).sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
        }
        label("Snap. Spend. Remember.", 548f, 16f, muted = true)
        LinearProgressIndicator(Modifier.offset((121 * scale).dp, (677 * scale).dp)
            .size((148 * scale).dp, (9 * scale).dp), color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.secondaryContainer)
        label("Chụp một khoảnh khắc,\nghi nhớ mọi khoản chi.", 735f, 17f, muted = true)
    }
}

@Composable
fun OnboardingScreen(page: Int, onNext: () -> Unit, onSkip: () -> Unit) {
    IntroStage(reflow = true) {
        art("1d78a.svg", 262f, -18f, 192f)
        TextButton(onSkip, slot(286f, 54f, 88f, 48f), contentPadding = PaddingValues(0.dp)) { Text("Bỏ qua", color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, fontSize = (14 * scale).sp) }
        when (page) {
            0 -> {
                label("Quản lý tiền\ndễ dàng hơn", 139f, 31f, true)
                label("Thu chi rõ ràng, dễ kiểm soát\nngân sách trong một nơi.", 238f, 16f, muted = true, lineHeight = 26f)
                art("ca5f4.svg", 23f, 333f, 335f)
                art("1479b.svg", 148f, 377f, 187f)
                Surface(slot(151f, 385f, 180f, 152f), shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface) {}
                Text("Thống kê chi tiêu", slot(167f, 406f, 148f, 24f),
                    fontSize = (13 * scale).sp, fontWeight = FontWeight.Bold)
                val heights = listOf(63f, 78f, 93f, 63f, 78f)
                val colors = listOf(0xFFE9ACBB, 0xFFC9DCEB, 0xFF8FBC93, 0xFFFCEBBF, 0xFFDDD4F2)
                heights.forEachIndexed { index, h ->
                    Box(slot(172f + index * 27, 554f - h, 15f, h)
                        .background(Color(colors[index]), RoundedCornerShape(5.dp)))
                }
                art("65157.svg", 20.73f, 647.55f, 64.73f, 70.45f)
                art("836d7.svg", 109f, 547f, 90f)
                art("63148.svg", 70.25f, 636.89f, 128.75f, 90.11f)
                art("aed5e.svg", 19f, 590.49f, 43.78f, 68.11f)
                art("25e6c.svg", 26.42f, 547f, 82.58f, 68.54f)
                art("b2d5b.svg", 280f, 72f, 285f, 286f)
            }
            1 -> {
                label("Chụp thay vì nhập\nnhanh hơn mỗi ngày", 146f, 28f, true)
                label("Chụp hóa đơn để AI gợi ý thông tin.\nBạn kiểm tra rồi mới lưu giao dịch.", 254f, 14f, muted = true, lineHeight = 23f)
                art("bc24b.svg", 42f, 356f, 290f)
                art("32502.svg", 45f, 376f, 76f)
                art("88d38.svg", 56f, 400f, 278f, 234f)
                art("1fae5.svg", 281f, 385f, 72f)
                FigmaAsset("defba.svg", slot(55f, 410f, 112f, 146f).rotate(-10f))
                art("a9fa8.svg", 246f, 423f, 77f, 91f)
                art("moneylens_buddy_white.png", 106f, 373f, 195f, 225f)
                art("f6e00.svg", 302f, 376f, 34f)
                art("8ac39.svg", 57f, 378f, 20f)
                art("0eea1.svg", 300f, 535f, 24f)
                Surface(slot(42f, 623f, 303f, 66f), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) {}
                art("5235a.svg", 62f, 643f, 18f, 26f)
                repeat(3) { line -> art("13e79.svg", 68f, 649f + line * 6, 9f, 1.7f) }
                label("Nhận diện hóa đơn", 639f, 15f, true, x = 93f, width = 230f, align = TextAlign.Left)
                label("Luôn xác nhận trước khi lưu", 664f, 11f, muted = true, x = 93f, width = 230f, align = TextAlign.Left)
            }
            else -> {
                label("Nhớ bạn đã mua gì", 140f, 27f, true)
                label("Lưu giao dịch kèm hình ảnh,\ntìm lại khoản chi chỉ trong vài giây.", 197f, 14f, muted = true, lineHeight = 24f)
                art("a4ea5.svg", 44f, 322f, 292f)
                MemoryCard(35f, yPosition(329f), "ceb0d.svg", "Cafe", null, scale)
                art("cafe-original.png.base64", 84f, 356f, 34f)
                MemoryCard(222f, yPosition(347f), "0b85f.svg", "Shopping", "e3d5e.png", scale)
                MemoryCard(202f, yPosition(550f), "c6ad9.svg", "Hóa đơn", "f13fb.png", scale)
            }
        }
        Row(Modifier.offset((164 * scale).dp, ((753 + (androidx.compose.ui.platform.LocalDensity.current.fontScale - 1f).coerceAtLeast(0f) * 220) * scale).dp), horizontalArrangement = Arrangement.spacedBy((13 * scale).dp)) {
            repeat(3) { index -> Box(Modifier.size((9 * scale).dp).background(
                if (index == page) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)) }
        }
        FilledIconButton(onNext, slot(316f, 732f, 52f, 52f).sizeIn(minWidth = 48.dp, minHeight = 48.dp),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary)) {
            FigmaAsset("f554b.svg", Modifier.size(25.dp).then(Modifier.semantics { contentDescription = "Tiếp tục" }))
        }
    }
}

@Composable
private fun MemoryCard(x: Float, y: Float, tile: String, title: String, image: String?, scale: Float) {
    val scope = IntroScope(scale)
    val large = (androidx.compose.ui.platform.LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)
    Surface(scope.slot(x, y, 131f, 125f + large * 45f), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(22.dp)) {}
    scope.art(tile, x + 12, y + 12, 107f, 70f)
    if (image == "e3d5e.png") scope.art(image, x + 24f, y + 14f, 75f, 59.2f)
    if (image == "f13fb.png") scope.art(image, x + 35f, y + 21f, 51f)
    Text(title, Modifier.offset(((x + 15) * scale).dp, ((y + 95) * scale).dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = (13 * scale).sp, maxLines = 1, fontWeight = FontWeight.Bold)
}
