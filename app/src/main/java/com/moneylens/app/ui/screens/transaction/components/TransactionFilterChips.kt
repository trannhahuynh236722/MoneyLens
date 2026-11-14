package com.moneylens.app.ui.screens.transaction.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.theme.MoneyLensPurple
import com.moneylens.app.ui.theme.MoneyLensSurface

@Composable
fun TransactionFilterChips(
    selectedType: TransactionTypeUi?,
    onTypeSelected: (TransactionTypeUi?) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = selectedType == null,
            onClick = { onTypeSelected(null) },
            label = { Text("Tất cả") },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MoneyLensPurple,
                selectedLabelColor = Color.White
            )
        )
        FilterChip(
            selected = selectedType == TransactionTypeUi.EXPENSE,
            onClick = { onTypeSelected(TransactionTypeUi.EXPENSE) },
            label = { Text("Chi tiêu") },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MoneyLensPurple,
                selectedLabelColor = Color.White
            )
        )
        FilterChip(
            selected = selectedType == TransactionTypeUi.INCOME,
            onClick = { onTypeSelected(TransactionTypeUi.INCOME) },
            label = { Text("Thu nhập") },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MoneyLensPurple,
                selectedLabelColor = Color.White
            )
        )
    }
}
