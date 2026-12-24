package com.moneylens.app.buddy.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

internal enum class BuddyTourStep(val instruction: String) {
    CAMERA("Chạm Quét hóa đơn để mở Camera."),
    ADD("Chạm Thêm giao dịch để ghi một khoản thu hoặc chi."),
    MENU("Nhấn giữ Buddy để mở menu thao tác nhanh.")
}

internal val LocalBuddyTourStep = compositionLocalOf<BuddyTourStep?> { null }

@Composable
internal fun Modifier.buddyTourTarget(step: BuddyTourStep): Modifier =
    if (LocalBuddyTourStep.current != step) this
    else border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp))
        .testTag("buddy-tour-target-${step.name}")

@Composable
internal fun BuddyTourCard(step: BuddyTourStep, onSkip: () -> Unit, onNext: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("buddy-tour"),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text(step.instruction, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onSkip) { Text("Bỏ qua") }
                TextButton(onClick = onNext) {
                    Text(if (step == BuddyTourStep.MENU) "Hoàn tất" else "Tiếp tục")
                }
            }
        }
    }
}
