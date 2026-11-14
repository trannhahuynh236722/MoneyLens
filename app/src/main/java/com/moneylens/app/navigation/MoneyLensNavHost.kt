package com.moneylens.app.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.LaunchedEffect
import com.moneylens.app.ui.screens.auth.*
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.moneylens.app.ui.components.MoneyLensBottomBar
import com.moneylens.app.ui.screens.analytics.AnalyticsScreen
import com.moneylens.app.ui.screens.camera.CameraScreen
import com.moneylens.app.ui.screens.home.HomeScreen
import com.moneylens.app.ui.screens.profile.ProfileScreen
import com.moneylens.app.ui.screens.savings.*
import com.moneylens.app.ui.screens.transaction.TransactionsScreen
import com.moneylens.app.ui.screens.transaction.detail.TransactionDetailScreen
import com.moneylens.app.ui.screens.transaction.form.TransactionFormScreen

@Composable
fun MoneyLensNavHost(startDestination: String = "splash") {

    val context = androidx.compose.ui.platform.LocalContext.current
    val store = androidx.compose.runtime.remember { com.moneylens.app.data.TransactionStore(context) }
    val finance = androidx.compose.runtime.remember { com.moneylens.app.data.FinanceStore(context) }
    androidx.compose.runtime.LaunchedEffect(store) { store.load() }
    androidx.compose.runtime.LaunchedEffect(finance) { finance.load() }
    androidx.compose.runtime.CompositionLocalProvider(
        com.moneylens.app.data.LocalTransactionStore provides store,
        com.moneylens.app.data.LocalFinanceStore provides finance
    ) {
    MoneyLensNavigation(startDestination)
    }
}

@Composable
private fun MoneyLensNavigation(startDestination: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val navController = rememberNavController()
    val startup: StartupViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    fun enterLocalMode() {
        navController.navigate(MoneyLensDestination.Home.route) {
            popUpTo(navController.graph.id)
            launchSingleTop = true
        }
    }

    var homeScrollToTopSignal by rememberSaveable {
        mutableIntStateOf(0)
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    // Danh sách các màn hình Top-Level hiển thị Bottom Bar
    // Camera cũng là tab cấp 1 — bottom bar luôn hiển thị khi ở Camera
    val topLevelRoutes = listOf(
        MoneyLensDestination.Home.route,
        MoneyLensDestination.Transactions.route,
        MoneyLensDestination.Camera.route,
        MoneyLensDestination.Analytics.route,
        MoneyLensDestination.Profile.route,
        "snap_inbox"
    )

    // Chỉ hiển thị Bottom Bar cho các màn hình top-level
    val showBottomBar = currentRoute in topLevelRoutes

    // Camera is now a top-level tab with the bottom bar — it should NOT be treated
    // as an introduction/full-screen overlay so insets are handled normally.
    val introduction = currentRoute == "splash" || currentRoute == "onboarding/{page}" ||
        currentRoute?.startsWith("permission/") == true
    com.moneylens.app.ui.components.MoneyLensBackground {
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets = if (introduction) WindowInsets(0, 0, 0, 0) else WindowInsets.systemBars,
        bottomBar = {
            if (showBottomBar) {
                MoneyLensBottomBar(
                    currentRoute = currentRoute,
                    onNavigate = { destination ->
                        if (destination == MoneyLensDestination.Home) {
                            homeScrollToTopSignal++
                        }
                        if (destination == MoneyLensDestination.Camera) {
                            val hasCamera = androidx.core.content.ContextCompat.checkSelfPermission(
                                context,
                                android.Manifest.permission.CAMERA
                            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                            val target = if (hasCamera) MoneyLensDestination.Camera.route else "permission/camera"
                            if (currentRoute != target) {
                                navController.navigate(target) {
                                    popUpTo(MoneyLensDestination.Home.route) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        } else if (currentRoute != destination.route) {
                            navController.navigate(destination.route) {
                                popUpTo(MoneyLensDestination.Home.route) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    }
                )
            }
        }
    ) { innerPadding ->

        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding),
            enterTransition = { fadeIn(animationSpec = tween(180)) },
            exitTransition = { fadeOut(animationSpec = tween(90)) },
            popEnterTransition = { fadeIn(animationSpec = tween(180)) },
            popExitTransition = { fadeOut(animationSpec = tween(90)) }
        ) {

            composable("splash") {
                SplashScreen()
                LaunchedEffect(startup.nextRoute) {
                    startup.nextRoute?.let { target ->
                        navController.navigate(target) { popUpTo("splash") { inclusive = true } }
                    }
                }
            }
            composable("onboarding/{page}",
                arguments = listOf(navArgument("page") { type = NavType.IntType })) { entry ->
                val page = entry.arguments?.getInt("page")?.coerceIn(0, 2) ?: 0
                val finish = {
                    startup.complete {
                        navController.navigate("login") { popUpTo(navController.graph.id); launchSingleTop = true }
                    }
                }
                OnboardingScreen(page,
                    onNext = { if (page < 2) navController.navigate("onboarding/${page + 1}") else finish() },
                    onSkip = finish)
                startup.message?.let { com.moneylens.app.ui.components.MoneyLensNotice(it, startup::dismiss) }
            }
            composable("permission/camera") {
                PermissionScreen(PermissionEducation.CAMERA,
                    onBack = { navController.popBackStack() },
                    onContinue = {
                        navController.navigate(MoneyLensDestination.Camera.route) {
                            popUpTo("permission/camera") { inclusive = true }
                        }
                    })
            }
            composable("permission/notifications") {
                PermissionScreen(PermissionEducation.NOTIFICATIONS,
                    onBack = { navController.popBackStack() },
                    onContinue = { navController.popBackStack() })
            }
            composable("permission/privacy") {
                PermissionScreen(PermissionEducation.AI_PRIVACY,
                    onBack = { navController.popBackStack() },
                    onContinue = { navController.popBackStack() })
            }
            composable("login") {
                com.moneylens.app.ui.screens.auth.LoginScreen(
                    onBack = { if (!navController.popBackStack()) enterLocalMode() },
                    onLocalMode = { enterLocalMode() },
                    onRegister = { navController.navigate("register") },
                    onForgotPassword = { navController.navigate("password_reset") },
                    onAuthenticated = { enterLocalMode() }
                )
            }
            composable("register") {
                com.moneylens.app.ui.screens.auth.RegistrationScreen(
                    onBack = { navController.popBackStack() },
                    onLogin = { navController.popBackStack("login", false) }
                )
            }
            composable("password_reset") {
                com.moneylens.app.ui.screens.auth.PasswordResetScreen(onBack = { navController.popBackStack() })
            }
            // =================================================
            // HOME
            // =================================================
            composable(route = MoneyLensDestination.Home.route) {
                HomeScreen(
                    homeScrollToTopSignal = homeScrollToTopSignal,
                    onOpenCalendar = { navController.navigate("spending_calendar") },
                    onOpenBudget = { navController.navigate("budgets") },
                    onTransactionClick = { id -> navController.navigate(MoneyLensDestination.TransactionDetail.createRoute(id)) },
                    onQuickCategory = { category ->
                        navController.navigate("transaction_add?category=" + android.net.Uri.encode(category))
                    },
                    onOpenCamera = {
                        val hasCamera = androidx.core.content.ContextCompat.checkSelfPermission(
                            context,
                            android.Manifest.permission.CAMERA
                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        navController.navigate(if (hasCamera) MoneyLensDestination.Camera.route else "permission/camera")
                    },
                    onAddTransaction = {
                        navController.navigate(MoneyLensDestination.AddTransaction.route)
                    },
                    onOpenTransactions = {
                        navController.navigate(MoneyLensDestination.Transactions.route) {
                            popUpTo(MoneyLensDestination.Home.route) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                )
            }

            // =================================================
            // TRANSACTIONS
            // =================================================
            composable(route = MoneyLensDestination.Transactions.route) {
                TransactionsScreen(
                    onTransactionClick = { id ->
                        navController.navigate(MoneyLensDestination.TransactionDetail.createRoute(id))
                    },
                    onAddTransaction = {
                        navController.navigate(MoneyLensDestination.AddTransaction.route)
                    },
                    onOpenCamera = {
                        val hasCamera = androidx.core.content.ContextCompat.checkSelfPermission(
                            context,
                            android.Manifest.permission.CAMERA
                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        navController.navigate(if (hasCamera) MoneyLensDestination.Camera.route else "permission/camera")
                    }
                )
            }

            // =================================================
            // TRANSACTION DETAIL
            // =================================================
            composable(
                route = MoneyLensDestination.TransactionDetail.route,
                arguments = listOf(navArgument("transactionId") { type = NavType.LongType })
            ) { backStackEntry ->
                val id = backStackEntry.arguments?.getLong("transactionId") ?: 0L
                TransactionDetailScreen(
                    transactionId = id,
                    onBack = { navController.popBackStack() },
                    onEdit = {
                        navController.navigate(MoneyLensDestination.EditTransaction.createRoute(id))
                    },
                    onDelete = { navController.popBackStack() }
                )
            }

            // =================================================
            // ADD TRANSACTION
            // =================================================
            composable(route = "transaction_add?category={category}",
                arguments = listOf(navArgument("category") { type = NavType.StringType; defaultValue = "" })) { entry ->
                TransactionFormScreen(
                    initialCategory = entry.arguments?.getString("category") ?: "",
                    onTransfer = { navController.navigate("wallets?transfer=true") },
                    onManageWallets = { navController.navigate("wallets") },
                    onBack = { navController.popBackStack() },
                    onSave = { navController.popBackStack() }
                )
            }

            // =================================================
            // EDIT TRANSACTION
            // =================================================
            composable(
                route = MoneyLensDestination.EditTransaction.route,
                arguments = listOf(navArgument("transactionId") { type = NavType.LongType })
            ) { backStackEntry ->
                val id = backStackEntry.arguments?.getLong("transactionId") ?: 0L
                TransactionFormScreen(
                    transactionId = id,
                    onTransfer = { navController.navigate("wallets?transfer=true") },
                    onManageWallets = { navController.navigate("wallets") },
                    onBack = { navController.popBackStack() },
                    onSave = { navController.popBackStack() }
                )
            }

            // =================================================
            // OTHERS
            // =================================================
            composable(route = MoneyLensDestination.Camera.route) {
                val hasCamera = androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.CAMERA
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                if (!hasCamera) {
                    androidx.compose.runtime.LaunchedEffect(Unit) {
                        navController.navigate("permission/camera") {
                            popUpTo(MoneyLensDestination.Camera.route) { inclusive = true }
                        }
                    }
                } else {
                    CameraScreen(
                        onManualEntry = {
                            navController.navigate(MoneyLensDestination.AddTransaction.route) {
                                popUpTo(MoneyLensDestination.Home.route)
                            }
                        },
                        onRequestPermission = {
                            navController.navigate("permission/camera")
                        },
                        onReviewPhoto = { photoPath ->
                            navController.navigate("receipt_review?photoPath=" + android.net.Uri.encode(photoPath))
                        }
                    )
                }
            }
            composable(
                route = "receipt_review?photoPath={photoPath}",
                arguments = listOf(navArgument("photoPath") { type = NavType.StringType; defaultValue = "" })
            ) { entry ->
                val rawPath = entry.arguments?.getString("photoPath") ?: ""
                var path = rawPath
                while (path.contains("%3A") || path.contains("%5C") || path.contains("%2F") || path.contains("%20")) {
                    val dec = android.net.Uri.decode(path)
                    if (dec == path) break
                    path = dec
                }
                com.moneylens.app.ui.screens.camera.ReceiptReviewScreen(
                    photoPath = path,
                    onBack = { navController.popBackStack() },
                    onRetake = { navController.popBackStack() },
                    onConfirmDraft = { draft ->
                        val route = "ai_confirmation?photoPath=" + android.net.Uri.encode(path) +
                                "&amount=" + (draft.amount ?: 0L) +
                                "&merchant=" + android.net.Uri.encode(draft.merchant.orEmpty()) +
                                "&date=" + android.net.Uri.encode(draft.date.orEmpty()) +
                                "&note=" + android.net.Uri.encode(draft.note.orEmpty())
                        navController.navigate(route)
                    }
                )
            }
            composable(
                route = "ai_confirmation?photoPath={photoPath}&amount={amount}&merchant={merchant}&date={date}&note={note}",
                arguments = listOf(
                    navArgument("photoPath") { type = NavType.StringType; defaultValue = "" },
                    navArgument("amount") { type = NavType.StringType; defaultValue = "0" },
                    navArgument("merchant") { type = NavType.StringType; defaultValue = "" },
                    navArgument("date") { type = NavType.StringType; defaultValue = "" },
                    navArgument("note") { type = NavType.StringType; defaultValue = "" }
                )
            ) { entry ->
                val rawPath = entry.arguments?.getString("photoPath") ?: ""
                var photoPath = rawPath
                while (photoPath.contains("%3A") || photoPath.contains("%5C") || photoPath.contains("%2F") || photoPath.contains("%20")) {
                    val dec = android.net.Uri.decode(photoPath)
                    if (dec == photoPath) break
                    photoPath = dec
                }
                val amountStr = entry.arguments?.getString("amount") ?: "0"
                val amount = amountStr.toLongOrNull()?.takeIf { it > 0L }
                var merchant = entry.arguments?.getString("merchant").orEmpty()
                while (merchant.contains("%3A") || merchant.contains("%5C") || merchant.contains("%2F") || merchant.contains("%20")) {
                    val dec = android.net.Uri.decode(merchant)
                    if (dec == merchant) break
                    merchant = dec
                }
                var date = entry.arguments?.getString("date").orEmpty()
                while (date.contains("%3A") || date.contains("%5C") || date.contains("%2F") || date.contains("%20")) {
                    val dec = android.net.Uri.decode(date)
                    if (dec == date) break
                    date = dec
                }
                var note = entry.arguments?.getString("note").orEmpty()
                while (note.contains("%3A") || note.contains("%5C") || note.contains("%2F") || note.contains("%20")) {
                    val dec = android.net.Uri.decode(note)
                    if (dec == note) break
                    note = dec
                }

                val initialDraft = com.moneylens.app.data.ocr.ReceiptOcrResult(
                    merchant = merchant.ifBlank { null },
                    date = date.ifBlank { null },
                    amount = amount,
                    note = note.ifBlank { null },
                    rawText = "",
                    confidenceLabel = "Bóc tách AI",
                    isSuccess = true
                )

                com.moneylens.app.ui.screens.camera.AiConfirmationScreen(
                    photoPath = photoPath,
                    initialDraft = initialDraft,
                    onBack = { navController.popBackStack() },
                    onViewTransaction = { id ->
                        navController.navigate(MoneyLensDestination.TransactionDetail.createRoute(id)) {
                            popUpTo(navController.graph.startDestinationId)
                            launchSingleTop = true
                        }
                    },
                    onSaveSuccess = {
                        navController.navigate(MoneyLensDestination.Home.route) {
                            popUpTo(navController.graph.startDestinationId) { inclusive = true }
                        }
                    }
                )
            }
            composable("notification_settings") {
                com.moneylens.app.ui.screens.profile.NotificationSettingsScreen(
                    onBack = { navController.popBackStack() },
                    onPermission = { navController.navigate("permission/notifications") })
            }
            composable("account_security") {
                com.moneylens.app.ui.screens.profile.AccountSecurityScreen(onBack = { navController.popBackStack() })
            }
            composable("snap_inbox") {
                com.moneylens.app.ui.screens.camera.SnapInboxScreen(
                    onBack = { navController.popBackStack() },
                    onCapture = {
                        val granted = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        navController.navigate(if (granted) "camera" else "permission/camera")
                    })
            }
            composable("finance_options") {
                com.moneylens.app.ui.screens.finance.FinanceOptionsScreen(
                    onBack = { navController.popBackStack() },
                    onWallets = { navController.navigate("wallets") },
                    onBudgets = { navController.navigate("budgets") },
                    onCategories = { navController.navigate("categories") })
            }
            composable("categories") {
                com.moneylens.app.ui.screens.finance.CategoriesScreen(onBack = { navController.popBackStack() })
            }
            composable("budgets") {
                com.moneylens.app.ui.screens.finance.BudgetScreen(onBack = { navController.popBackStack() })
            }
            composable("wallets?transfer={transfer}",
                arguments = listOf(navArgument("transfer") { type = NavType.BoolType; defaultValue = false })) { entry ->
                com.moneylens.app.ui.screens.finance.WalletsScreen(
                    onBack = { navController.popBackStack() },
                    initialTransfer = entry.arguments?.getBoolean("transfer") ?: false)
            }
            composable("spending_calendar") {
                com.moneylens.app.ui.screens.analytics.SpendingCalendarScreen(
                    onBack = { navController.popBackStack() },
                    onTransactionClick = { id -> navController.navigate(MoneyLensDestination.TransactionDetail.createRoute(id)) })
            }
            composable(route = MoneyLensDestination.Analytics.route) {
                AnalyticsScreen(onOpenCalendar = { navController.navigate("spending_calendar") })
            }
            composable(route = MoneyLensDestination.Profile.route) {
                ProfileScreen(
                    onLogin = { navController.navigate("login") },
                    onFinance = { navController.navigate("finance_options") },
                    onCategories = { navController.navigate("categories") },
                    onSavingsGoals = { navController.navigate("savings_goals") },
                    onReplayIntroduction = { navController.navigate("onboarding/0") },
                    onNotifications = { navController.navigate("notification_settings") },
                    onPrivacy = { navController.navigate("permission/privacy") },
                    onSecurity = { navController.navigate("account_security") },
                    onInbox = { navController.navigate("snap_inbox") }
                )
            }

            // =================================================
            // SAVINGS GOALS MODULE (68:311, 68:414, 68:483, 68:550)
            // =================================================
            composable("savings_goals") {
                SavingsGoalsScreen(
                    onBack = { navController.popBackStack() },
                    onCreateGoal = { navController.navigate("savings_goal_add") },
                    onGoalClick = { goalId -> navController.navigate("savings_goal_detail/$goalId") },
                    onDepositClick = { goalId -> navController.navigate("savings_goal_deposit/$goalId") }
                )
            }
            composable("savings_goal_add") {
                SavingsGoalFormScreen(
                    onBack = { navController.popBackStack() },
                    onSaveSuccess = { navController.popBackStack() }
                )
            }
            composable(
                route = "savings_goal_edit/{goalId}",
                arguments = listOf(navArgument("goalId") { type = NavType.StringType })
            ) { entry ->
                val id = entry.arguments?.getString("goalId") ?: ""
                SavingsGoalFormScreen(
                    goalId = id,
                    onBack = { navController.popBackStack() },
                    onSaveSuccess = { navController.popBackStack() }
                )
            }
            composable(
                route = "savings_goal_detail/{goalId}",
                arguments = listOf(navArgument("goalId") { type = NavType.StringType })
            ) { entry ->
                val id = entry.arguments?.getString("goalId") ?: ""
                SavingsGoalDetailScreen(
                    goalId = id,
                    onBack = { navController.popBackStack() },
                    onEditGoal = { goalId -> navController.navigate("savings_goal_edit/$goalId") },
                    onDepositClick = { goalId -> navController.navigate("savings_goal_deposit/$goalId") }
                )
            }
            composable(
                route = "savings_goal_deposit/{goalId}",
                arguments = listOf(navArgument("goalId") { type = NavType.StringType })
            ) { entry ->
                val id = entry.arguments?.getString("goalId") ?: ""
                SavingsGoalDepositScreen(
                    goalId = id,
                    onBack = { navController.popBackStack() },
                    onDepositSuccess = { navController.popBackStack() }
                )
            }
        }
    }
    }
}
