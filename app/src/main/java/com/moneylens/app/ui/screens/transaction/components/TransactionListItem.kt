package com.moneylens.app.ui.screens.transaction.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.displayTitle
import com.moneylens.app.ui.theme.MoneyLensError
import com.moneylens.app.ui.theme.MoneyLensSoftBlue
import com.moneylens.app.ui.theme.MoneyLensSoftMint
import com.moneylens.app.ui.theme.MoneyLensSoftPeach
import com.moneylens.app.ui.theme.MoneyLensSoftPink
import com.moneylens.app.ui.theme.MoneyLensSuccess
import com.moneylens.app.ui.theme.MoneyLensTextPrimary
import com.moneylens.app.ui.theme.MoneyLensTextSecondary
import java.text.NumberFormat
import java.util.Locale

@Composable
fun TransactionListItem(
    transaction: TransactionUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val amountFormatted = formatVnd(transaction.amount)
    val color = if (transaction.type == TransactionTypeUi.INCOME) MoneyLensSuccess else MoneyLensError
    val prefix = if (transaction.type == TransactionTypeUi.INCOME) "+" else "-"

    val (icon, bgColor) = getCategoryIconAndColor(transaction.category)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(bgColor),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MoneyLensTextPrimary
            )
        }

        Spacer(modifier = Modifier.width(16.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = transaction.displayTitle(),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = MoneyLensTextPrimary
            )
            Text(
                text = if (transaction.title.isBlank()) transaction.time else "${transaction.category} • ${transaction.time}",
                style = MaterialTheme.typography.bodySmall,
                color = MoneyLensTextSecondary
            )
        }

        Text(
            text = "$prefix$amountFormatted",
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}

fun formatVnd(amount: Long): String {
    val format = NumberFormat.getCurrencyInstance(Locale("vi", "VN"))
    return format.format(amount).replace("₫", "đ")
}

@Composable
private fun getCategoryIconAndColor(category: String): Pair<ImageVector, Color> {
    return when (category) {
        "Ăn uống" -> Icons.Default.Restaurant to MoneyLensSoftPeach
        "Di chuyển" -> Icons.Default.DirectionsCar to MoneyLensSoftBlue
        "Chăm sóc cá nhân" -> Icons.Default.Spa to MoneyLensSoftPink
        "Học tập" -> Icons.Default.School to Color(0xFFEEEAFE)
        "Thu nhập" -> Icons.Default.Payments to MoneyLensSoftMint
        else -> Icons.Default.ShoppingCart to MoneyLensSoftBlue
    }
}
