package com.moneylens.app.ui.screens.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Offset
import com.moneylens.app.ui.theme.MoneyLensDesign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.moneylens.app.data.money
import com.moneylens.app.ui.components.FigmaAsset

/** Native, accessible dialog translated from 79:2825; text and actions remain live. */
@Composable
fun ReceiptSaveSuccessDialog(
    amount: Long,
    title: String,
    onViewTransaction: () -> Unit,
    onHome: () -> Unit,
    onDismiss: () -> Unit,
    confirmedTotalDiffers: Boolean = false
) {
    val parentDensity = LocalDensity.current
    val primaryFill = with(parentDensity) {
        Brush.linearGradient(listOf(Color(0xFFE9ACBB), Color(0xFFD88EB0)),
            end = Offset(198.176.dp.toPx(), 137.931.dp.toPx()))
    }
    val secondaryFill = if (MoneyLensDesign.colors.isDark) MaterialTheme.colorScheme.surfaceVariant else Color(0xFFF3EDF9)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        CompositionLocalProvider(LocalDensity provides parentDensity) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 25.dp), contentAlignment = Alignment.Center) {
            Surface(
                Modifier.widthIn(max = 340.dp).fillMaxWidth().heightIn(max = maxHeight * .9f)
                    .testTag("receipt-save-success"),
                shape = RoundedCornerShape(30.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(start = 25.dp, end = 25.dp, top = 19.dp, bottom = 29.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    SuccessArtwork()
                    Text("Lưu giao dịch thành công!", fontSize = 18.5.sp, lineHeight = 25.sp,
                        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(7.dp))
                    Text("${money(amount)} · $title", fontSize = 12.7.sp, lineHeight = 17.sp,
                        fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center)
                    if (confirmedTotalDiffers) {
                        Text("Tổng các dòng hàng chênh lệch với số tiền đã xác nhận.",
                            color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                    }
                    Spacer(Modifier.height(11.dp))
                    Text("Đã thêm vào danh sách Giao dịch.", fontSize = 11.7.sp, lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(5.dp))
                    Text("Bạn có thể xem và chỉnh sửa sau.", fontSize = 11.7.sp, lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(29.dp))
                    Button(onClick = onViewTransaction,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
                            .background(primaryFill, RoundedCornerShape(15.dp)),
                        shape = RoundedCornerShape(15.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = Color.White),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp)
                    ) {
                        FigmaAsset("c740d.svg", Modifier.size(13.dp, 18.5.dp))
                        Spacer(Modifier.width(40.dp))
                        Text("Xem giao dịch", fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(11.dp))
                    Surface(onClick = onHome, shape = RoundedCornerShape(16.dp),
                        color = secondaryFill, modifier = Modifier.fillMaxWidth().heightIn(min = 49.dp)) {
                        Box(Modifier.padding(14.dp), contentAlignment = Alignment.Center) {
                            Text("Về trang chủ", fontSize = 13.7.sp, lineHeight = 20.sp,
                                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun SuccessArtwork() {
    // Static illustration slots from 79:2960–2969 at their original geometry.
    Box(Modifier.size(180.dp, 151.dp)) {
        FigmaAsset("75c8b.svg", Modifier.offset(21.dp, 0.dp).size(138.dp))
        FigmaAsset("925e5.svg", Modifier.offset(124.dp, 13.dp).size(26.dp))
        FigmaAsset("fa9be.svg", Modifier.offset(29.dp, 25.dp).size(14.dp))
        FigmaAsset("moneylens_buddy_white.png", Modifier.offset(24.dp, 9.dp).size(131.dp, 135.dp))
        FigmaAsset("937f0.svg", Modifier.offset(7.dp, 42.dp).size(22.dp))
        FigmaAsset("c097e.svg", Modifier.offset(154.dp, 89.dp).size(16.dp))
        FigmaAsset("1cbce.svg", Modifier.offset(121.dp, 118.dp).size(30.dp))
        FigmaAsset("6089e.svg", Modifier.offset(130.dp, 127.dp).size(14.dp, 11.dp))
    }
}
