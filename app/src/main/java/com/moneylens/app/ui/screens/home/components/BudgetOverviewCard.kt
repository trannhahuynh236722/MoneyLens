package com.moneylens.app.ui.screens.home.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.ui.theme.MoneyLensLavender
import com.moneylens.app.ui.theme.MoneyLensPurple
import com.moneylens.app.ui.theme.MoneyLensSurface
import com.moneylens.app.ui.theme.MoneyLensTextPrimary
import com.moneylens.app.ui.theme.MoneyLensTextSecondary

@Composable
fun BudgetOverviewCard(
    month: String,
    spentAmount: String,
    totalBudget: String,
    remainingAmount: String,
    progress: Float,
    modifier: Modifier = Modifier
) {

    val safeProgress = if (progress.isNaN()) 0f else progress.coerceAtLeast(0f)
    val percent = (safeProgress * 100).toInt()

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 2.dp
        )
    ) {

        Column(
            modifier = Modifier.padding(16.dp)
        ) {

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {

                Text(
                    text = "Ngân sách $month",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MoneyLensTextPrimary
                )

                Text(
                    text = "$percent%",
                    fontWeight = FontWeight.Bold,
                    color = MoneyLensPurple
                )
            }

            Spacer(
                modifier = Modifier.height(12.dp)
            )

            LinearProgressIndicator(
                progress = {
                    progress.coerceIn(
                        minimumValue = 0f,
                        maximumValue = 1f
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(
                        RoundedCornerShape(100.dp)
                    ),
                color = MoneyLensPurple,
                trackColor = MoneyLensLavender
            )

            Spacer(
                modifier = Modifier.height(12.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {

                Column {

                    Text(
                        text = "Đã chi",
                        fontSize = 11.sp,
                        color = MoneyLensTextSecondary
                    )

                    Text(
                        text = spentAmount,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MoneyLensTextPrimary
                    )
                }

                Column {

                    Text(
                        text = "Ngân sách",
                        fontSize = 11.sp,
                        color = MoneyLensTextSecondary
                    )

                    Text(
                        text = totalBudget,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MoneyLensTextPrimary
                    )
                }

                Column {

                    Text(
                        text = "Còn lại",
                        fontSize = 11.sp,
                        color = MoneyLensTextSecondary
                    )

                    Text(
                        text = remainingAmount,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MoneyLensPurple
                    )
                }
            }
        }
    }
}