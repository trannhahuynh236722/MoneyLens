package com.moneylens.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneylens.app.ui.theme.MoneyLensDesign

@Composable
fun MoneyLensBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(
        LocalContentColor provides MaterialTheme.colorScheme.onBackground
    ) {
        ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .background(MoneyLensDesign.colors.background),
                content = content
            )
        }
    }
}
@Composable
fun MoneyLensCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier, shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(16.dp), content = content)
    }
}
/** The pastel fill token is not a legible text-action color on light surfaces. */
@Composable
fun MoneyLensTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(20.dp),
    colors: ButtonColors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.secondary),
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    content: @Composable RowScope.() -> Unit
) {
    TextButton(onClick, modifier, enabled, shape, colors, contentPadding = contentPadding, content = content)
}
@Composable
fun MoneyLensNotice(message: String, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("MoneyLens") },
        text = { Text(message) }, confirmButton = { TextButton(onClick = onDismiss) { Text("Đã hiểu") } })
}
