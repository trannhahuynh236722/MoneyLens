package com.moneylens.app.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.moneylens.app.data.money
import com.moneylens.app.ui.screens.transaction.*

@Composable
fun TransactionRow(transaction: TransactionUi, sourceStyle: Boolean = false, expenseTint: Boolean = false, onClick: () -> Unit) {
    val palette = com.moneylens.app.ui.theme.MoneyLensDesign.colors
    val largeText = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f
    val income = transaction.type == TransactionTypeUi.INCOME
    val tile = when (transaction.iconKey) { "car" -> 1; "bag" -> 2; "wallet", "income" -> 4; "game", "study" -> 3; else -> 0 }
    val foreground = if (income) palette.incomeText else if (expenseTint) palette.expenseText else MaterialTheme.colorScheme.onSurface
    Surface(onClick = onClick, shape = RoundedCornerShape(17.dp), color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().heightIn(min = 63.dp).padding(horizontal = 11.dp, vertical = if (sourceStyle) 9.dp else 11.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Surface(Modifier.size(45.dp), shape = RoundedCornerShape(15.dp), color = if (sourceStyle) palette.quickColors[tile] else MaterialTheme.colorScheme.surfaceVariant) {
                Box(contentAlignment = Alignment.Center) {
                    if (sourceStyle) FigmaAsset(com.moneylens.app.ui.screens.finance.categoryAsset(if (income) "wallet" else transaction.iconKey), Modifier.size(22.dp))
                    else Text("▣", fontSize = 22.sp)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(transaction.displayTitle(), fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = if (largeText && sourceStyle) 2 else 1, overflow = TextOverflow.Ellipsis)
                val subtitleText = if (transaction.title.isBlank()) transaction.dateLabel else "${transaction.dateLabel} · ${transaction.category}"
                Text(subtitleText, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (largeText && sourceStyle) 2 else 1, overflow = TextOverflow.Ellipsis)
                if (sourceStyle && largeText) Text((if (income) "+" else "-") + money(transaction.amount), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = foreground)
            }
            if (!sourceStyle || !largeText) Text((if (transaction.type == TransactionTypeUi.INCOME) "+" else "-") + money(transaction.amount),
                fontSize = 12.sp, fontWeight = FontWeight.Bold,
                color = if (sourceStyle) foreground else if (income) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface)
        }
    }
}
