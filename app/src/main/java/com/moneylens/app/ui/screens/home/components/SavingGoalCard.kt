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
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.ui.theme.MoneyLensLavender
import com.moneylens.app.ui.theme.MoneyLensPurple
import com.moneylens.app.ui.theme.MoneyLensSoftBlue
import com.moneylens.app.ui.theme.MoneyLensSurface
import com.moneylens.app.ui.theme.MoneyLensTextPrimary
import com.moneylens.app.ui.theme.MoneyLensTextSecondary

@Composable
fun SavingGoalCard(
    title: String,
    currentAmount: String,
    targetAmount: String,
    remainingAmount: String,
    progress: Float,
    expectedDate: String,
    modifier: Modifier = Modifier
) {

    val safeProgress = progress.coerceIn(0f, 1f)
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
                verticalAlignment = Alignment.CenterVertically
            ) {

                Surface(
                    modifier = Modifier.size(46.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = MoneyLensSoftBlue
                ) {

                    Box(
                        contentAlignment = Alignment.Center
                    ) {

                        Icon(
                            imageVector = Icons.Default.Flag,
                            contentDescription = null,
                            tint = MoneyLensPurple
                        )
                    }
                }

                Spacer(
                    modifier = Modifier.size(12.dp)
                )

                Column(
                    modifier = Modifier.weight(1f)
                ) {

                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MoneyLensTextPrimary
                    )

                    Spacer(
                        modifier = Modifier.height(3.dp)
                    )

                    Text(
                        text = "$currentAmount / $targetAmount",
                        fontSize = 12.sp,
                        color = MoneyLensTextSecondary
                    )
                }

                Text(
                    text = "$percent%",
                    fontWeight = FontWeight.Bold,
                    color = MoneyLensPurple
                )
            }

            Spacer(
                modifier = Modifier.height(14.dp)
            )

            LinearProgressIndicator(
                progress = {
                    safeProgress
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(
                        RoundedCornerShape(100.dp)
                    ),
                color = MoneyLensPurple,
                trackColor = MoneyLensLavender
            )

            Spacer(
                modifier = Modifier.height(10.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {

                Column {

                    Text(
                        text = "Còn thiếu",
                        fontSize = 11.sp,
                        color = MoneyLensTextSecondary
                    )

                    Text(
                        text = remainingAmount,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MoneyLensTextPrimary
                    )
                }

                Column(
                    horizontalAlignment = Alignment.End
                ) {

                    Text(
                        text = "Dự kiến hoàn thành",
                        fontSize = 11.sp,
                        color = MoneyLensTextSecondary
                    )

                    Text(
                        text = expectedDate,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MoneyLensPurple
                    )
                }
            }
        }
    }
}