package com.moneylens.app.ui.screens.home.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.ui.theme.MoneyLensPurple
import com.moneylens.app.ui.theme.MoneyLensSoftBlue
import com.moneylens.app.ui.theme.MoneyLensSoftMint
import com.moneylens.app.ui.theme.MoneyLensSoftPeach
import com.moneylens.app.ui.theme.MoneyLensTextPrimary
import com.moneylens.app.ui.theme.MoneyLensTextSecondary

@Composable
fun QuickActions(
    onScanReceipt: () -> Unit,
    onAddTransaction: () -> Unit,
    onOpenGoals: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier
) {

    Column(
        modifier = modifier.fillMaxWidth()
    ) {

        Text(
            text = "Thao tác nhanh",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MoneyLensTextPrimary
        )

        Spacer(
            modifier = Modifier.height(12.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {

            QuickActionButton(
                modifier = Modifier.weight(1f),
                title = "Quét\nhóa đơn",
                icon = Icons.Default.CameraAlt,
                backgroundColor = Color(0xFFEEEAFE),
                iconColor = MoneyLensPurple,
                onClick = onScanReceipt
            )

            QuickActionButton(
                modifier = Modifier.weight(1f),
                title = "Thêm\ngiao dịch",
                icon = Icons.Default.Add,
                backgroundColor = MoneyLensSoftPeach,
                iconColor = Color(0xFFF59E0B),
                onClick = onAddTransaction
            )

            QuickActionButton(
                modifier = Modifier.weight(1f),
                title = "Mục tiêu",
                icon = Icons.Default.Flag,
                backgroundColor = MoneyLensSoftMint,
                iconColor = Color(0xFF2EAF67),
                onClick = onOpenGoals
            )

            QuickActionButton(
                modifier = Modifier.weight(1f),
                title = "Xem thêm",
                icon = Icons.Default.MoreHoriz,
                backgroundColor = MoneyLensSoftBlue,
                iconColor = Color(0xFF3982F6),
                onClick = onMore
            )
        }
    }
}

@Composable
private fun QuickActionButton(
    title: String,
    icon: ImageVector,
    backgroundColor: Color,
    iconColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {

        Surface(
            onClick = onClick,
            modifier = Modifier.size(54.dp),
            shape = RoundedCornerShape(18.dp),
            color = backgroundColor
        ) {

            Box(
                contentAlignment = Alignment.Center
            ) {

                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    modifier = Modifier.size(24.dp),
                    tint = iconColor
                )
            }
        }

        Spacer(
            modifier = Modifier.height(7.dp)
        )

        Text(
            text = title,
            fontSize = 10.sp,
            lineHeight = 13.sp,
            textAlign = TextAlign.Center,
            color = MoneyLensTextSecondary,
            maxLines = 2
        )
    }
}