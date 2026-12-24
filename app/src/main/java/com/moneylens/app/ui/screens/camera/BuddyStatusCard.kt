package com.moneylens.app.ui.screens.camera

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.data.smartsnap.AmountSource
import com.moneylens.app.data.smartsnap.BuddyState
import com.moneylens.app.data.smartsnap.CloudAnalysisPhase
import com.moneylens.app.data.smartsnap.ReceiptRecognition
import com.moneylens.app.data.smartsnap.ReceiptDocument
import com.moneylens.app.data.smartsnap.HybridRecognitionState
import com.moneylens.app.ui.theme.MoneyLensDesign

/**
 * Replaceable Buddy assistant card using clean Material status icons.
 * Communicates honest recognition, Product Memory, Price Memory, & review states without fake confidence percentages.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BuddyStatusCard(
    buddyState: BuddyState,
    detailMessage: String? = null,
    amountSource: AmountSource? = null,
    hybridState: HybridRecognitionState? = null,
    priceComparisonSummary: String? = null,
    modifier: Modifier = Modifier,
    receiptRecognition: ReceiptRecognition? = null,
    receiptDocument: ReceiptDocument? = null,
    titleOverride: String? = null,
    cloudPhase: CloudAnalysisPhase? = null
) {
    val colors = MoneyLensDesign.colors
    val displayState = if (receiptRecognition != null && receiptRecognition != ReceiptRecognition.MATCHED &&
        buddyState != BuddyState.ANALYZING && buddyState != BuddyState.SAVED_SUCCESS
    ) BuddyState.NEEDS_USER_REVIEW else buddyState
    val badgeBg = when (displayState) {
        BuddyState.RECOGNIZED_SUCCESS, BuddyState.SAVED_SUCCESS -> Color(0xFFE5F5ED)
        BuddyState.IMAGE_SELECTED, BuddyState.ANALYZING, BuddyState.LOCAL_FALLBACK -> colors.lightBlueSurface
        BuddyState.IMAGE_NOT_CLEAR, BuddyState.PRODUCT_NOT_IDENTIFIED,
        BuddyState.PRICE_NOT_IDENTIFIED, BuddyState.CLOUD_AI_UNAVAILABLE,
        BuddyState.MANUAL_ENTRY, BuddyState.NEEDS_USER_REVIEW -> Color(0xFFFCEDCD)
    }
    val badgeText = when (displayState) {
        BuddyState.RECOGNIZED_SUCCESS, BuddyState.SAVED_SUCCESS -> Color(0xFF1B6B40)
        BuddyState.IMAGE_SELECTED, BuddyState.ANALYZING, BuddyState.LOCAL_FALLBACK -> colors.primaryAccessible
        BuddyState.IMAGE_NOT_CLEAR, BuddyState.PRODUCT_NOT_IDENTIFIED,
        BuddyState.PRICE_NOT_IDENTIFIED, BuddyState.CLOUD_AI_UNAVAILABLE,
        BuddyState.MANUAL_ENTRY, BuddyState.NEEDS_USER_REVIEW -> Color(0xFF8A5400)
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("buddy-status-card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(badgeBg)
                    .border(1.dp, colors.border, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                val statusIcon = when (displayState) {
                    BuddyState.RECOGNIZED_SUCCESS, BuddyState.SAVED_SUCCESS -> Icons.Outlined.CheckCircle
                    BuddyState.IMAGE_SELECTED, BuddyState.ANALYZING, BuddyState.LOCAL_FALLBACK -> Icons.Outlined.AutoAwesome
                    else -> Icons.Outlined.WarningAmber
                }
                Icon(
                    imageVector = statusIcon,
                    contentDescription = "Trợ lý Buddy MoneyLens",
                    tint = badgeText,
                    modifier = Modifier.size(22.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FlowRow(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Buddy",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = colors.textPrimary,
                        modifier = Modifier.align(Alignment.CenterVertically)
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = badgeBg
                    ) {
                        Text(
                            text = if (cloudPhase in setOf(CloudAnalysisPhase.ANALYZING,
                                CloudAnalysisPhase.SUCCEEDED, CloudAnalysisPhase.FAILED_FALLBACK)
                            ) displayState.titleVi else titleOverride ?: when {
                                receiptRecognition == ReceiptRecognition.TOTAL_MISMATCH -> receiptRecognition.labelVi
                                receiptDocument == ReceiptDocument.POSSIBLE -> receiptDocument.labelVi
                                receiptDocument == ReceiptDocument.INCOMPLETE -> receiptDocument.labelVi
                                else -> receiptRecognition?.labelVi ?: displayState.titleVi
                            },
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = badgeText,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    if (receiptRecognition == null && hybridState != null &&
                        buddyState != BuddyState.ANALYZING && cloudPhase !in setOf(
                            CloudAnalysisPhase.SUCCEEDED, CloudAnalysisPhase.FAILED_FALLBACK)) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colors.lightBlueSurface.copy(alpha = 0.75f)
                        ) {
                            Text(
                                text = hybridState.labelVi,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.primaryAccessible,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                Text(
                    text = detailMessage?.takeIf { it.isNotBlank() } ?: displayState.messageVi,
                    fontSize = 12.sp,
                    lineHeight = 16.5.sp,
                    color = colors.textSecondary
                )

                if (!priceComparisonSummary.isNullOrBlank()) {
                    Text(
                        text = priceComparisonSummary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFF1B6B40)
                    )
                }

                if (amountSource != null) {
                    Text(
                        text = "Nguồn giá: ${amountSource.labelVi}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.primaryAccessible
                    )
                }
            }
        }
    }
}
