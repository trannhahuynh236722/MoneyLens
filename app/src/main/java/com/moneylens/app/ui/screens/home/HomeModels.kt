package com.moneylens.app.ui.screens.home

import androidx.compose.ui.graphics.vector.ImageVector

data class SavingGoalUi(
    val title: String,
    val currentAmount: String,
    val targetAmount: String,
    val remainingAmount: String,
    val progress: Float,
    val expectedDate: String
)

data class SmartInsightUi(
    val title: String,
    val description: String
)

data class HomeTransactionUi(
    val id: Long,
    val title: String,
    val category: String,
    val amount: String,
    val isIncome: Boolean,
    val icon: ImageVector
)
