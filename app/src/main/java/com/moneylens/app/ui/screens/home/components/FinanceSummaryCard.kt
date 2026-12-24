package com.moneylens.app.ui.screens.home.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.ui.theme.MoneyLensError
import com.moneylens.app.ui.theme.MoneyLensSoftMint
import com.moneylens.app.ui.theme.MoneyLensSoftPink
import com.moneylens.app.ui.theme.MoneyLensSuccess
import com.moneylens.app.ui.theme.MoneyLensSurface
import com.moneylens.app.ui.theme.MoneyLensTextPrimary
import com.moneylens.app.ui.theme.MoneyLensTextSecondary

@Composable
fun FinanceSummarySection(
    income: String,
    expense: String,
    modifier: Modifier = Modifier
) {

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {

        FinanceSummaryCard(
            modifier = Modifier.weight(1f),
            title = "Thu nhập",
            amount = income,
            icon = Icons.Default.ArrowUpward,
            iconColor = MoneyLensSuccess,
            iconBackground = MoneyLensSoftMint
        )

        FinanceSummaryCard(
            modifier = Modifier.weight(1f),
            title = "Chi tiêu",
            amount = expense,
            icon = Icons.Default.ArrowDownward,
            iconColor = MoneyLensError,
            iconBackground = MoneyLensSoftPink
        )
    }
}

@Composable
private fun FinanceSummaryCard(
    title: String,
    amount: String,
    icon: ImageVector,
    iconColor: Color,
    iconBackground: Color,
    modifier: Modifier = Modifier
) {

    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 2.dp
        )
    ) {

        Column(
            modifier = Modifier.padding(14.dp)
        ) {

            Surface(
                modifier = Modifier.size(34.dp),
                shape = CircleShape,
                color = iconBackground
            ) {

                Box(
                    contentAlignment = Alignment.Center
                ) {

                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        modifier = Modifier.size(18.dp),
                        tint = iconColor
                    )
                }
            }

            Spacer(
                modifier = Modifier.size(10.dp)
            )

            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                color = MoneyLensTextSecondary
            )

            Spacer(
                modifier = Modifier.size(4.dp)
            )

            Text(
                text = amount,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = MoneyLensTextPrimary,
                maxLines = 1
            )
        }
    }
}