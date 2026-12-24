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

    data object RemoteTransactions : MoneyLensDestination(
        route = "remote_transactions",
        title = "Giao dịch máy chủ"
    )

    data object RemoteTransactionDetail : MoneyLensDestination(
        route = "remote_transaction_detail/{transactionId}",
        title = "Chi tiết giao dịch máy chủ"
    ) {
        fun createRoute(transactionId: Long) = "remote_transaction_detail/$transactionId"
    }

    data object RemoteAddTransaction : MoneyLensDestination(
        route = "remote_transaction_add",
        title = "Thêm giao dịch máy chủ"
    )

    data object RemoteEditTransaction : MoneyLensDestination(
        route = "remote_transaction_edit/{transactionId}",
        title = "Sửa giao dịch máy chủ"
    ) {
        fun createRoute(transactionId: Long) = "remote_transaction_edit/$transactionId"
    }

    data object RemoteWalletTransfers : MoneyLensDestination(
        route = "remote_wallet_transfers?history={history}",
        title = "Chuyển ví máy chủ"
    ) {
        fun createRoute(historyOnly: Boolean = false) = "remote_wallet_transfers?history=$historyOnly"
    }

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
