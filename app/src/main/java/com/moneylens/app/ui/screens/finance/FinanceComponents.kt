package com.moneylens.app.ui.screens.finance

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.text.font.FontWeight
import com.moneylens.app.data.*
import com.moneylens.app.ui.components.*
import kotlinx.coroutines.launch

internal val categoryBackgrounds = listOf(
    Color(0xFFFFE9CF), Color(0xFFE3F1FF), Color(0xFFFBE2EC), Color(0xFFEEE6FF),
    Color(0xFFE3F3ED), Color(0xFFFFE9D5), Color(0xFFE7E6F0)
)
internal fun categoryAsset(icon: String) = when (icon) {
    "food" -> "50d64.svg"; "car" -> "fd77d.svg"; "bag" -> "bce62.svg"
    "game" -> "763a6.svg"; "home" -> "e52c3.svg"; "health" -> "0c385.svg"
    "study" -> "4d6dd.svg"; "wallet" -> "dbce8.svg"; else -> "ff415.svg"
}
@Composable
internal fun CategoryBadge(category: FinanceCategory, modifier: Modifier = Modifier.size(42.dp)) {
    Surface(modifier, shape = RoundedCornerShape(13.dp), color = categoryBackgrounds[category.color.coerceIn(0, 6)]) {
        Box(contentAlignment = Alignment.Center) {
            FigmaAsset(categoryAsset(category.icon), Modifier.size(22.dp))
        }
    }
}
@Composable
internal fun FinancePage(title: String, subtitle: String, onBack: () -> Unit, content: LazyListScope.() -> Unit) {
    MoneyLensBackground {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(22.dp, 24.dp, 22.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.size(40.dp).semantics { contentDescription = "Quay lại" }) {
                        FigmaAsset("2d88a.svg", Modifier.size(9.dp, 18.dp), MaterialTheme.colorScheme.onBackground)
                    }
                    Text(title, fontSize = 23.sp, lineHeight = 31.sp, fontWeight = FontWeight.Bold)
                }
                Text(subtitle, fontSize = 11.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp))
            }
            content()
        }
    }
}
@Composable
internal fun FinanceHealth(finance: FinanceStore) {
    val scope = rememberCoroutineScope()
    if (finance.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    finance.error?.let {
        MoneyLensCard(Modifier.fillMaxWidth()) {
            Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
            MoneyLensTextButton(onClick = { scope.launch { finance.load() } }) { Text("Thử đọc lại") }
        }
    }
}

@Composable
internal fun FinanceOption(title: String, value: String, icon: String = "wallet", testTag: String? = null, onClick: () -> Unit) {
    val modifier = if (testTag != null) Modifier.semantics { this.testTag = testTag } else Modifier
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(17.dp), color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CategoryBadge(FinanceCategory("option", title, com.moneylens.app.ui.screens.transaction.TransactionTypeUi.EXPENSE, icon, 3),
                Modifier.size(36.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 13.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
                Text(value, fontSize = 11.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 23.sp)
        }
    }
}
@Composable
internal fun <T> FinancePicker(label: String, value: T, options: List<T>, text: (T) -> String, onSelect: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(13.dp),
            contentPadding = PaddingValues(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 10.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(text(value), fontSize = 13.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurface)
            }
            Text("⌄", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(text(option), fontSize = 13.sp) }, onClick = { onSelect(option); expanded = false })
            }
        }
    }
}
