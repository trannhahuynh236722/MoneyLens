package com.moneylens.app.navigation

sealed class MoneyLensDestination(
    val route: String,
    val title: String
) {

    data object Home : MoneyLensDestination(
        route = "home",
        title = "Trang chủ"
    )

    data object Transactions : MoneyLensDestination(
        route = "transactions",
        title = "Giao dịch"
    )

    data object Camera : MoneyLensDestination(
        route = "camera",
        title = "MoneyLens"
    )

    data object Analytics : MoneyLensDestination(
        route = "analytics",
        title = "Thống kê"
    )

    data object Profile : MoneyLensDestination(
        route = "profile",
        title = "Cá nhân"
    )

    // =================================================
    // TRANSACTION SCREENS
    // =================================================

    data object TransactionDetail : MoneyLensDestination(
        route = "transaction_detail/{transactionId}",
        title = "Chi tiết giao dịch"
    ) {
        fun createRoute(transactionId: Long) = "transaction_detail/$transactionId"
    }

    data object AddTransaction : MoneyLensDestination(
        route = "transaction_add",
        title = "Thêm giao dịch"
    )

    data object EditTransaction : MoneyLensDestination(
        route = "transaction_edit/{transactionId}",
        title = "Chỉnh sửa giao dịch"
    ) {
        fun createRoute(transactionId: Long) = "transaction_edit/$transactionId"
    }
}
