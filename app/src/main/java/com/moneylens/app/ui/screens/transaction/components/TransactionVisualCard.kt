package com.moneylens.app.ui.screens.transaction.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.displayTitle
import com.moneylens.app.ui.theme.MoneyLensError
import com.moneylens.app.ui.theme.MoneyLensSuccess
import com.moneylens.app.ui.theme.MoneyLensSurface
import com.moneylens.app.ui.theme.MoneyLensTextPrimary
import com.moneylens.app.ui.theme.MoneyLensTextSecondary

@Composable
fun TransactionVisualCard(
    transaction: TransactionUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val color = if (transaction.type == TransactionTypeUi.INCOME) MoneyLensSuccess else MoneyLensError
    val prefix = if (transaction.type == TransactionTypeUi.INCOME) "+" else "-"
    val amountFormatted = formatVnd(transaction.amount)

    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.5f)
                    .background(Color(0xFFF0F0F5)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Image,
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                    tint = MoneyLensTextSecondary.copy(alpha = 0.4f)
                )
            }

            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    text = transaction.displayTitle(),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MoneyLensTextPrimary,
                    maxLines = 1
                )
                Text(
                    text = transaction.category,
                    style = MaterialTheme.typography.bodySmall,
                    color = MoneyLensTextSecondary
                )
                
                Spacer(modifier = Modifier.height(8.dp))
                
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$prefix$amountFormatted",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = color
                    )
                    Text(
                        text = transaction.time,
                        fontSize = 10.sp,
                        color = MoneyLensTextSecondary
                    )
                }
            }
        }
    }
}
