package com.moneylens.app.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.LaunchedEffect
import com.moneylens.app.ui.screens.auth.*
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.moneylens.app.ui.components.MoneyLensBottomBar
import com.moneylens.app.ui.screens.analytics.ManHinhThongKe
import com.moneylens.app.ui.screens.camera.CameraScreen
import com.moneylens.app.ui.screens.home.ManHinhTrangChu
import com.moneylens.app.ui.screens.profile.ProfileScreen
import com.moneylens.app.ui.screens.savings.*
import com.moneylens.app.ui.screens.transaction.ManHinhGiaoDich
import com.moneylens.app.ui.screens.transaction.detail.ManHinhChiTietGiaoDich
import com.moneylens.app.ui.screens.transaction.form.ManHinhBieuMauGiaoDich

@Composable
fun MoneyLensNavHost(startDestination: String = "splash") {

    val context = androidx.compose.ui.platform.LocalContext.current
    val store = androidx.compose.runtime.remember { com.moneylens.app.data.TransactionStore(context) }
    val finance = androidx.compose.runtime.remember { com.moneylens.app.data.FinanceStore(context) }
    androidx.compose.runtime.LaunchedEffect(store) { store.load() }
    androidx.compose.runtime.LaunchedEffect(finance) { finance.load() }
    val priceJournal = androidx.compose.runtime.remember(context) {
        com.moneylens.app.data.smartsnap.PriceLearningJournal(context)
    }
    val auth = com.moneylens.app.data.auth.AuthSessionStore
    val session = auth.snapshotOrNull()
    androidx.compose.runtime.SideEffect {
        com.moneylens.app.ui.components.TabProjectionCache.sessionChanged(session?.loginId)
    }
    LaunchedEffect(priceJournal, store.loading, finance.loading, session?.loginId) {
        if (session == null && !store.loading && !finance.loading) {
            priceJournal.recover("local", store, finance) { auth.snapshotOrNull() == null }
        }
    }
    LaunchedEffect(priceJournal, session?.loginId) {
        if (session != null) {
            priceJournal.recoverRemote(session, com.moneylens.app.data.smartsnap.PendingConfirmationStore(context),
                com.moneylens.app.data.remote.ApiClient.smartSnapCommitLookupApi) { auth.snapshotOrNull() }
        }
    }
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
    fun openCameraFlow(scanMode: com.moneylens.app.data.smartsnap.SmartSnapScanType = com.moneylens.app.data.smartsnap.SmartSnapScanType.RECEIPT) {
        val hasCamera = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.CAMERA
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val target = if (hasCamera) {
            if (scanMode == com.moneylens.app.data.smartsnap.SmartSnapScanType.RECEIPT) {
                MoneyLensDestination.Camera.route
            } else {
                "camera/${scanMode.name}"
            }
        } else {
            if (scanMode == com.moneylens.app.data.smartsnap.SmartSnapScanType.RECEIPT) {
                "permission/camera"
            } else {
                "permission/camera/${scanMode.name}"
            }
        }
        navController.navigate(target) {
            launchSingleTop = true
        }
    }

    var homeScrollToTopSignal by rememberSaveable {
        mutableIntStateOf(0)
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    var buddyWelcomeLoginId by rememberSaveable { mutableStateOf<Long?>(null) }
    var buddyReplay by rememberSaveable { mutableIntStateOf(0) }
    val savingsSession = com.moneylens.app.data.auth.AuthSessionStore.snapshotOrNull()
    val activeLoginId = savingsSession?.loginId
    val chatHistory = androidx.compose.runtime.remember(activeLoginId) {
        com.moneylens.app.buddy.BuddyRuntimeHolder.getInstance(context).chatHistoryFor(activeLoginId)
    }
    val localSavingsFinance = com.moneylens.app.data.LocalFinanceStore.current
    val remoteSavingsFinance = androidx.compose.runtime.remember(savingsSession?.loginId) {
        savingsSession?.let { com.moneylens.app.data.RemoteSavingsStore(context, com.moneylens.app.data.remote.ApiClient.savingsApi, it) }
    }
    LaunchedEffect(remoteSavingsFinance) { remoteSavingsFinance?.loadRemote() }
    androidx.compose.runtime.DisposableEffect(remoteSavingsFinance) {
        onDispose { remoteSavingsFinance?.clearAccountState() }
    }
    val savingsFinance = remoteSavingsFinance ?: localSavingsFinance

    // Danh sách các màn hình Top-Level hiển thị Bottom Bar
    // Camera cũng là tab cấp 1 — bottom bar luôn hiển thị khi ở Camera
    val topLevelRoutes = listOf(
        MoneyLensDestination.Home.route,
        MoneyLensDestination.Transactions.route,
        MoneyLensDestination.Camera.route,
        "camera/{scanMode}",
        MoneyLensDestination.Analytics.route,
        MoneyLensDestination.Profile.route,
        "snap_inbox"
    )
    val tabRoutes = setOf(
        MoneyLensDestination.Home.route, MoneyLensDestination.Transactions.route,
        MoneyLensDestination.Analytics.route, MoneyLensDestination.Profile.route
    )

    // Chỉ hiển thị Bottom Bar cho các màn hình top-level
    var splashVisible by rememberSaveable { mutableStateOf(startDestination == "splash") }
    val showBottomBar = currentRoute in topLevelRoutes && !splashVisible

    // Camera is now a top-level tab with the bottom bar — it should NOT be treated
    // as an introduction/full-screen overlay so insets are handled normally.
    val authRoutes = currentRoute == "welcome" || currentRoute == "login" ||
        currentRoute == "register" || currentRoute?.startsWith("register_otp") == true ||
        currentRoute == "password_reset" || currentRoute?.startsWith("auth_success") == true
    val introduction = currentRoute == "splash" || currentRoute == "onboarding/{page}" ||
        currentRoute?.startsWith("permission/") == true || authRoutes
    com.moneylens.app.buddy.ui.GlobalBuddyLayout(
        currentRoute, Modifier.fillMaxSize(), bottomBarVisible = showBottomBar,
        welcomePending = buddyWelcomeLoginId != null && buddyWelcomeLoginId == activeLoginId,
        onWelcomeConsumed = { buddyWelcomeLoginId = null },
        tourReplay = buddyReplay,
        actions = if (com.moneylens.app.BuildConfig.DEBUG) mapOf(
            com.moneylens.app.buddy.BuddyQuickAction.CHAT_AI to {
                navController.navigate("buddy_chat") { launchSingleTop = true }
            },
            com.moneylens.app.buddy.BuddyQuickAction.SAVINGS_GOALS to {
                navController.navigate("savings_goals") { launchSingleTop = true }
            },
            com.moneylens.app.buddy.BuddyQuickAction.ADD_TRANSACTION to {
                val destination = if (com.moneylens.app.data.auth.AuthSessionStore.snapshotOrNull() != null)
                    MoneyLensDestination.RemoteAddTransaction else MoneyLensDestination.AddTransaction
                navController.navigate(destination.route)
            },
            com.moneylens.app.buddy.BuddyQuickAction.SCAN_RECEIPT to {
                openCameraFlow(com.moneylens.app.data.smartsnap.SmartSnapScanType.RECEIPT)
            }
        ) else emptyMap()
    ) {
    com.moneylens.app.ui.components.MoneyLensBackground {
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets = if (introduction) WindowInsets(0, 0, 0, 0) else WindowInsets.systemBars,
        bottomBar = {
            if (showBottomBar) {
                MoneyLensBottomBar(
                    currentRoute = if (currentRoute == "camera/{scanMode}") MoneyLensDestination.Camera.route else currentRoute,
                    onNavigate = { destination ->
                        if (currentRoute != destination.route) NavigationFrameProbe.begin(destination.route)
                        if (com.moneylens.app.BuildConfig.DEBUG) {
                            val buddy = com.moneylens.app.buddy.BuddyRuntimeHolder.getInstance(context).homeController
                            if (buddy.state.value.isMenuOpen) {
                                buddy.dispatch(com.moneylens.app.buddy.BuddyEvent.MenuClose)
                            }
                        }
                        if (destination == MoneyLensDestination.Home && currentRoute == destination.route) {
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
                        } else if (destination == MoneyLensDestination.Home &&
                            currentRoute != destination.route &&
                            navController.popBackStack(MoneyLensDestination.Home.route, inclusive = false, saveState = true)
                        ) {
                            // Keep the existing Home entry and its retained state.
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

        androidx.compose.foundation.layout.Box(
            Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding)
        ) {
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.fillMaxSize(),
            enterTransition = {
                if (initialState.destination.route == "splash" ||
                    (initialState.destination.route in tabRoutes && targetState.destination.route in tabRoutes))
                    androidx.compose.animation.EnterTransition.None
                else fadeIn(animationSpec = tween(180))
            },
            exitTransition = {
                if (initialState.destination.route in tabRoutes && targetState.destination.route in tabRoutes)
                    androidx.compose.animation.ExitTransition.None
                else fadeOut(animationSpec = tween(90))
            },
            popEnterTransition = {
                if (initialState.destination.route in tabRoutes && targetState.destination.route in tabRoutes)
                    androidx.compose.animation.EnterTransition.None else fadeIn(animationSpec = tween(180))
            },
            popExitTransition = {
                if (initialState.destination.route in tabRoutes && targetState.destination.route in tabRoutes)
                    androidx.compose.animation.ExitTransition.None else fadeOut(animationSpec = tween(90))
            }
        ) {

            composable("splash", exitTransition = { androidx.compose.animation.ExitTransition.None }) {
                androidx.compose.runtime.DisposableEffect(Unit) {
                    splashVisible = true
                    onDispose { splashVisible = false }
                }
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
                        navController.navigate("welcome") { popUpTo(navController.graph.id); launchSingleTop = true }
                    }
                }
                OnboardingScreen(page,
                    onNext = { if (page < 2) navController.navigate("onboarding/${page + 1}") else finish() },
                    onSkip = finish)
                startup.message?.let { com.moneylens.app.ui.components.MoneyLensNotice(it, startup::dismiss) }
            }
            composable(
                route = "welcome",
                enterTransition = { fadeIn(tween(260)) + slideInHorizontally(tween(260)) { it / 6 } },
                exitTransition = { fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { -it / 8 } },
                popEnterTransition = { fadeIn(tween(240)) + slideInHorizontally(tween(240)) { -it / 8 } },
                popExitTransition = { fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { it / 6 } }
            ) {
                WelcomeScreen(
                    onLogin = { navController.navigate("login") },
                    onRegister = { navController.navigate("register") },
                    onLocalMode = { enterLocalMode() }
                )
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
            composable(
                route = "permission/camera/{scanMode}",
                arguments = listOf(navArgument("scanMode") { type = NavType.StringType; defaultValue = "RECEIPT" })
            ) { entry ->
                val scanMode = entry.arguments?.getString("scanMode").orEmpty()
                PermissionScreen(PermissionEducation.CAMERA,
                    onBack = { navController.popBackStack() },
                    onContinue = {
                        navController.navigate("camera/$scanMode") {
                            popUpTo("permission/camera/{scanMode}") { inclusive = true }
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
            composable(
                route = "login",
                enterTransition = { fadeIn(tween(260)) + slideInHorizontally(tween(260)) { it / 5 } },
                exitTransition = { fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { -it / 6 } },
                popEnterTransition = { fadeIn(tween(240)) + slideInHorizontally(tween(240)) { -it / 6 } },
                popExitTransition = { fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { it / 5 } }
            ) { backStackEntry ->
                val registeredNotice by backStackEntry.savedStateHandle
                    .getStateFlow<String?>("registered_notice", null)
                    .collectAsState()
                com.moneylens.app.ui.screens.auth.LoginScreen(
                    onBack = { if (!navController.popBackStack()) enterLocalMode() },
                    onLocalMode = { enterLocalMode() },
                    onRegister = { navController.navigate("register") },
                    onForgotPassword = { navController.navigate("password_reset") },
                    onAuthenticated = {
                        if (com.moneylens.app.BuildConfig.DEBUG) {
                            buddyWelcomeLoginId = com.moneylens.app.data.auth.AuthSessionStore.snapshotOrNull()?.loginId
                        }
                        enterLocalMode()
                    },
                    initialNotice = registeredNotice,
                    onNoticeConsumed = {
                        backStackEntry.savedStateHandle.remove<String>("registered_notice")
                    }
                )
            }
            composable(
                route = "register",
                enterTransition = { fadeIn(tween(260)) + slideInHorizontally(tween(260)) { it / 5 } },
                exitTransition = { fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { -it / 6 } },
                popEnterTransition = { fadeIn(tween(240)) + slideInHorizontally(tween(240)) { -it / 6 } },
                popExitTransition = { fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { it / 5 } }
            ) {
                com.moneylens.app.ui.screens.auth.RegistrationScreen(
                    onBack = { navController.popBackStack() },
                    onLogin = {
                        if (!navController.popBackStack("login", false)) {
                            navController.navigate("login") { launchSingleTop = true }
                        }
                    },
                    onRegistered = { email ->
                        navController.navigate(
                            "auth_success?mode=register&email=${android.net.Uri.encode(email)}"
                        )
                    },
                    onOtpRequested = { registrationId, email, expiresInSeconds ->
                        navController.navigate(
                            "register_otp?registrationId=${android.net.Uri.encode(registrationId)}&email=${android.net.Uri.encode(email)}&expiresIn=$expiresInSeconds"
                        )
                    }
                )
            }
            composable(
                route = "register_otp?registrationId={registrationId}&email={email}&expiresIn={expiresIn}",
                arguments = listOf(
                    navArgument("registrationId") { type = NavType.StringType; defaultValue = "" },
                    navArgument("email") { type = NavType.StringType; defaultValue = "" },
                    navArgument("expiresIn") { type = NavType.LongType; defaultValue = 300L }
                ),
                enterTransition = { fadeIn(tween(260)) + slideInHorizontally(tween(260)) { it / 5 } },
                exitTransition = { fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { -it / 6 } },
                popEnterTransition = { fadeIn(tween(240)) + slideInHorizontally(tween(240)) { -it / 6 } },
                popExitTransition = { fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { it / 5 } }
            ) { backStackEntry ->
                val registrationId = backStackEntry.arguments?.getString("registrationId").orEmpty()
                val email = backStackEntry.arguments?.getString("email").orEmpty()
                val expiresIn = backStackEntry.arguments?.getLong("expiresIn") ?: 300L

                com.moneylens.app.ui.screens.auth.OtpVerificationScreen(
                    registrationId = registrationId,
                    email = email,
                    initialExpiresInSeconds = expiresIn,
                    onBack = { navController.popBackStack() },
                    onVerified = { verifiedEmail ->
                        navController.navigate(
                            "auth_success?mode=register_verified&email=${android.net.Uri.encode(verifiedEmail)}"
                        ) {
                            popUpTo("register") { inclusive = true }
                        }
                    },
                    onNavigateToRegister = {
                        navController.popBackStack("register", false)
                    }
                )
            }
            composable(
                route = "password_reset",
                enterTransition = { fadeIn(tween(260)) + slideInHorizontally(tween(260)) { it / 5 } },
                exitTransition = { fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { -it / 6 } },
                popEnterTransition = { fadeIn(tween(240)) + slideInHorizontally(tween(240)) { -it / 6 } },
                popExitTransition = { fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { it / 5 } }
            ) {
                com.moneylens.app.ui.screens.auth.PasswordResetScreen(
                    onBack = { navController.popBackStack() },
                    onResetSuccess = { email ->
                        navController.navigate(
                            "auth_success?mode=password_reset&email=${android.net.Uri.encode(email)}"
                        ) {
                            popUpTo("password_reset") { inclusive = true }
                        }
                    }
                )
            }
            composable(
                route = "auth_success?mode={mode}&email={email}",
                arguments = listOf(
                    navArgument("mode") { type = NavType.StringType; defaultValue = "register_verified" },
                    navArgument("email") { type = NavType.StringType; defaultValue = "" }
                ),
                enterTransition = { fadeIn(tween(280)) + slideInHorizontally(tween(280)) { it / 5 } },
                exitTransition = { fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { -it / 6 } },
                popEnterTransition = { fadeIn(tween(240)) + slideInHorizontally(tween(240)) { -it / 6 } },
                popExitTransition = { fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { it / 5 } }
            ) { backStackEntry ->
                val mode = AuthSuccessMode.fromRouteArg(backStackEntry.arguments?.getString("mode"))
                val email = backStackEntry.arguments?.getString("email").orEmpty()
                AuthSuccessScreen(
                    mode = mode,
                    email = email,
                    onPrimaryAction = {
                        if (mode == AuthSuccessMode.LOGIN) {
                            enterLocalMode()
                        } else if (!navController.popBackStack("login", false)) {
                            navController.navigate("login") {
                                popUpTo("auth_success?mode={mode}&email={email}") { inclusive = true }
                                launchSingleTop = true
                            }
                        }
                    },
                    onLocalMode = { enterLocalMode() }
                )
            }
            // =================================================
            // HOME
            // =================================================
            composable(route = MoneyLensDestination.Home.route) {
                // The screen is retained in the tab layer below.
            }


            // =================================================
            // TRANSACTIONS
            // =================================================
            composable(route = MoneyLensDestination.Transactions.route) {
                // The screen is retained in the tab layer below.
            }

            // =================================================
            // REMOTE TRANSACTIONS (CLOUD CRUD)
            // =================================================
            composable(route = MoneyLensDestination.RemoteTransactions.route) {
                com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionsScreen(
                    onBack = { navController.popBackStack() },
                    onLogin = { navController.navigate("login") },
                    onTransactionClick = { id ->
                        navController.navigate(MoneyLensDestination.RemoteTransactionDetail.createRoute(id))
                    },
                    onAddTransaction = {
                        navController.navigate(MoneyLensDestination.RemoteAddTransaction.route)
                    }
                )
            }

            composable(
                route = MoneyLensDestination.RemoteTransactionDetail.route,
                arguments = listOf(navArgument("transactionId") { type = NavType.LongType })
            ) { backStackEntry ->
                val id = backStackEntry.arguments?.getLong("transactionId") ?: 0L
                com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionDetailScreen(
                    transactionId = id,
                    onBack = { navController.popBackStack() },
                    onEdit = { editId ->
                        navController.navigate(MoneyLensDestination.RemoteEditTransaction.createRoute(editId))
                    },
                    onDelete = { navController.popBackStack() },
                    onLogin = { navController.navigate("login") },
                    onOpenRemoteWallets = { navController.navigate("wallets") }
                )
            }

            composable(route = MoneyLensDestination.RemoteAddTransaction.route) {
                com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionFormScreen(
                    transactionId = null,
                    onBack = { navController.popBackStack() },
                    onSave = { navController.popBackStack() },
                    onOpenProductScan = { openCameraFlow(com.moneylens.app.data.smartsnap.SmartSnapScanType.PRODUCT) },
                    onOpenReceiptScan = { openCameraFlow(com.moneylens.app.data.smartsnap.SmartSnapScanType.RECEIPT) }
                )
            }

            composable(
                route = MoneyLensDestination.RemoteEditTransaction.route,
                arguments = listOf(navArgument("transactionId") { type = NavType.LongType })
            ) { backStackEntry ->
                val id = backStackEntry.arguments?.getLong("transactionId") ?: 0L
                com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionFormScreen(
                    transactionId = id,
                    onBack = { navController.popBackStack() },
                    onSave = { navController.popBackStack() }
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
                ManHinhChiTietGiaoDich(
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
                ManHinhBieuMauGiaoDich(
                    initialCategory = entry.arguments?.getString("category") ?: "",
                    onTransfer = { navController.navigate("wallets?transfer=true") },
                    onManageWallets = { navController.navigate("wallets") },
                    onOpenProductScan = { openCameraFlow(com.moneylens.app.data.smartsnap.SmartSnapScanType.PRODUCT) },
                    onOpenReceiptScan = { openCameraFlow(com.moneylens.app.data.smartsnap.SmartSnapScanType.RECEIPT) },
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
                ManHinhBieuMauGiaoDich(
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
                        initialScanType = com.moneylens.app.data.smartsnap.SmartSnapScanType.RECEIPT,
                        onManualEntry = {
                            navController.navigate(MoneyLensDestination.AddTransaction.route) {
                                popUpTo(MoneyLensDestination.Home.route)
                            }
                        },
                        onRequestPermission = {
                            navController.navigate("permission/camera")
                        },
                        onOpenInbox = {
                            navController.navigate("snap_inbox") { launchSingleTop = true }
                        },
                        onReviewPhoto = { photoPath ->
                            navController.navigate("receipt_review?photoPath=" + android.net.Uri.encode(photoPath))
                        },
                        onReviewSmartSnap = { photoPath, scanType, draftUuid ->
                            navController.navigate(
                                "receipt_review?photoPath=" + android.net.Uri.encode(photoPath) +
                                    "&scanType=" + scanType.name +
                                    "&draftUuid=" + android.net.Uri.encode(draftUuid)
                            )
                        }
                    )
                }
            }
            composable(
                route = "camera/{scanMode}",
                arguments = listOf(navArgument("scanMode") { type = NavType.StringType; defaultValue = "RECEIPT" })
            ) { entry ->
                val rawMode = entry.arguments?.getString("scanMode").orEmpty()
                val initialMode = runCatching {
                    com.moneylens.app.data.smartsnap.SmartSnapScanType.valueOf(rawMode)
                }.getOrDefault(com.moneylens.app.data.smartsnap.SmartSnapScanType.RECEIPT)
                val hasCamera = androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.CAMERA
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                if (!hasCamera) {
                    androidx.compose.runtime.LaunchedEffect(rawMode) {
                        navController.navigate("permission/camera/$rawMode") {
                            popUpTo("camera/{scanMode}") { inclusive = true }
                        }
                    }
                } else {
                    CameraScreen(
                        initialScanType = initialMode,
                        onManualEntry = {
                            val isLoggedIn = com.moneylens.app.data.auth.AuthSessionStore.snapshotOrNull() != null
                            navController.navigate(
                                if (isLoggedIn) MoneyLensDestination.RemoteAddTransaction.route
                                else MoneyLensDestination.AddTransaction.route
                            ) {
                                popUpTo(MoneyLensDestination.Home.route)
                            }
                        },
                        onRequestPermission = {
                            navController.navigate("permission/camera/$rawMode")
                        },
                        onOpenInbox = {
                            navController.navigate("snap_inbox") { launchSingleTop = true }
                        },
                        onReviewPhoto = { photoPath ->
                            navController.navigate(
                                "receipt_review?photoPath=" + android.net.Uri.encode(photoPath) +
                                    "&scanType=" + initialMode.name
                            )
                        },
                        onReviewSmartSnap = { photoPath, scanType, draftUuid ->
                            navController.navigate(
                                "receipt_review?photoPath=" + android.net.Uri.encode(photoPath) +
                                    "&scanType=" + scanType.name +
                                    "&draftUuid=" + android.net.Uri.encode(draftUuid)
                            )
                        }
                    )
                }
            }
            composable(
                route = "receipt_review?photoPath={photoPath}&scanType={scanType}&draftUuid={draftUuid}",
                arguments = listOf(
                    navArgument("photoPath") { type = NavType.StringType; defaultValue = "" },
                    navArgument("scanType") { type = NavType.StringType; defaultValue = "RECEIPT" },
                    navArgument("draftUuid") { type = NavType.StringType; defaultValue = "" }
                )
            ) { entry ->
                val rawPath = entry.arguments?.getString("photoPath") ?: ""
                var path = rawPath
                while (path.contains("%3A") || path.contains("%5C") || path.contains("%2F") || path.contains("%20")) {
                    val dec = android.net.Uri.decode(path)
                    if (dec == path) break
                    path = dec
                }
                val scanType = runCatching {
                    com.moneylens.app.data.smartsnap.SmartSnapScanType.valueOf(
                        entry.arguments?.getString("scanType").orEmpty()
                    )
                }.getOrDefault(com.moneylens.app.data.smartsnap.SmartSnapScanType.RECEIPT)
                val draftUuid = entry.arguments?.getString("draftUuid").orEmpty().ifBlank { null }

                fun navigateToReviewCamera(mode: com.moneylens.app.data.smartsnap.SmartSnapScanType) {
                    val granted = androidx.core.content.ContextCompat.checkSelfPermission(
                        context, android.Manifest.permission.CAMERA
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    navController.navigate(if (granted) "camera/${mode.name}" else "permission/camera/${mode.name}") {
                        popUpTo(entry.destination.id) { inclusive = true }
                    }
                }

                com.moneylens.app.ui.screens.camera.ReceiptReviewScreen(
                    photoPath = path,
                    scanType = scanType,
                    draftUuid = draftUuid,
                    onBack = { navController.popBackStack() },
                    onRetake = {
                        if (navController.previousBackStackEntry?.destination?.route == "camera/{scanMode}") {
                            navController.popBackStack()
                        } else {
                            navigateToReviewCamera(scanType)
                        }
                    },
                    onCaptureProduct = {
                        navigateToReviewCamera(com.moneylens.app.data.smartsnap.SmartSnapScanType.PRODUCT)
                    },
                    onSavedToInbox = {
                        navController.navigate("snap_inbox") {
                            popUpTo(MoneyLensDestination.Home.route)
                            launchSingleTop = true
                        }
                    },
                    onConfirmSmartSnap = { snapshot ->
                        com.moneylens.app.data.smartsnap.SmartSnapSessionDraftCache.put(snapshot)
                        val displayDate = runCatching {
                            java.time.LocalDateTime.parse(snapshot.transactionDateIso)
                                .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                        }.getOrDefault("")
                        val titleArg = snapshot.extractedTitle?.takeIf { it.isNotBlank() }
                            ?: snapshot.productName.orEmpty()
                        val route = "ai_confirmation?photoPath=" + android.net.Uri.encode(snapshot.originalImagePath) +
                                "&amount=" + snapshot.suggestedAmount?.toString().orEmpty() +
                                "&merchant=" + android.net.Uri.encode(snapshot.merchantName.orEmpty()) +
                                "&title=" + android.net.Uri.encode(titleArg) +
                                "&date=" + android.net.Uri.encode(displayDate) +
                                "&note=" + android.net.Uri.encode(snapshot.note.orEmpty()) +
                                "&scanType=" + snapshot.scanType.name +
                                "&draftUuid=" + android.net.Uri.encode(snapshot.draftUuid)
                        navController.navigate(route) {
                            popUpTo(entry.destination.id) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                    onConfirmDraft = { draft ->
                        val route = "ai_confirmation?photoPath=" + android.net.Uri.encode(path) +
                                "&amount=" + draft.amount?.toString().orEmpty() +
                                "&merchant=" + android.net.Uri.encode(draft.merchant.orEmpty()) +
                                "&date=" + android.net.Uri.encode(draft.date.orEmpty()) +
                                "&note=" + android.net.Uri.encode(draft.note.orEmpty()) +
                                "&scanType=" + scanType.name
                        navController.navigate(route) {
                            popUpTo(entry.destination.id) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                )
            }
            composable(
                route = "ai_confirmation?photoPath={photoPath}&amount={amount}&merchant={merchant}&title={title}&date={date}&note={note}&scanType={scanType}&draftUuid={draftUuid}",
                arguments = listOf(
                    navArgument("photoPath") { type = NavType.StringType; defaultValue = "" },
                    navArgument("amount") { type = NavType.StringType; defaultValue = "" },
                    navArgument("merchant") { type = NavType.StringType; defaultValue = "" },
                    navArgument("title") { type = NavType.StringType; defaultValue = "" },
                    navArgument("date") { type = NavType.StringType; defaultValue = "" },
                    navArgument("note") { type = NavType.StringType; defaultValue = "" },
                    navArgument("scanType") { type = NavType.StringType; defaultValue = "RECEIPT" },
                    navArgument("draftUuid") { type = NavType.StringType; defaultValue = "" }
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
                var titleArg = entry.arguments?.getString("title").orEmpty()
                while (titleArg.contains("%3A") || titleArg.contains("%5C") || titleArg.contains("%2F") || titleArg.contains("%20")) {
                    val dec = android.net.Uri.decode(titleArg)
                    if (dec == titleArg) break
                    titleArg = dec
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
                val scanType = runCatching {
                    com.moneylens.app.data.smartsnap.SmartSnapScanType.valueOf(
                        entry.arguments?.getString("scanType").orEmpty()
                    )
                }.getOrDefault(com.moneylens.app.data.smartsnap.SmartSnapScanType.RECEIPT)
                val draftUuid = entry.arguments?.getString("draftUuid").orEmpty().ifBlank { null }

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
                    scanType = scanType,
                    draftUuid = draftUuid,
                    initialTitle = titleArg.ifBlank { null },
                    onBack = { navController.popBackStack() },
                    onRetake = {
                        if (navController.previousBackStackEntry?.destination?.route == "camera/{scanMode}") {
                            navController.popBackStack()
                        } else {
                            val granted = androidx.core.content.ContextCompat.checkSelfPermission(
                                context, android.Manifest.permission.CAMERA
                            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                            navController.navigate(if (granted) "camera/${scanType.name}" else "permission/camera/${scanType.name}") {
                                popUpTo(entry.destination.id) { inclusive = true }
                            }
                        }
                    },
                    onSavedToInbox = {
                        navController.navigate("snap_inbox") {
                            popUpTo(MoneyLensDestination.Home.route)
                            launchSingleTop = true
                        }
                    },
                    onViewTransaction = { id ->
                        navController.navigate(MoneyLensDestination.TransactionDetail.createRoute(id)) {
                            popUpTo(navController.graph.startDestinationId)
                            launchSingleTop = true
                        }
                    },
                    onViewRemoteTransaction = { id ->
                        navController.navigate(MoneyLensDestination.RemoteTransactionDetail.createRoute(id)) {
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
                    },
                    onOpenDraftReview = { draft ->
                        com.moneylens.app.data.smartsnap.SmartSnapSessionDraftCache.put(draft)
                        navController.navigate(
                            "receipt_review?photoPath=" + android.net.Uri.encode(draft.originalImagePath) +
                                "&scanType=" + draft.scanType.name +
                                "&draftUuid=" + android.net.Uri.encode(draft.draftUuid)
                        )
                    }
                )
            }
            composable("finance_options") {
                com.moneylens.app.ui.screens.finance.FinanceOptionsScreen(
                    onBack = { navController.popBackStack() },
                    onWallets = { navController.navigate("wallets") },
                    onBudgets = { navController.navigate("budgets") },
                    onCategories = { navController.navigate("categories") })
            }
            composable("categories") {
                com.moneylens.app.ui.screens.finance.ManHinhDanhMuc(
                    onBack = { navController.popBackStack() },
                    onLogin = { navController.navigate("login") }
                )
            }
            composable("budgets") {
                com.moneylens.app.ui.screens.finance.ManHinhNganSach(
                    onBack = { navController.popBackStack() },
                    onLogin = { navController.navigate("login") }
                )
            }
            composable("wallets?transfer={transfer}",
                arguments = listOf(navArgument("transfer") { type = NavType.BoolType; defaultValue = false })) { entry ->
                com.moneylens.app.ui.screens.finance.ManHinhVi(
                    onBack = { navController.popBackStack() },
                    initialTransfer = entry.arguments?.getBoolean("transfer") ?: false,
                    onLogin = { navController.navigate("login") },
                    onOpenRemoteTransfer = {
                        navController.navigate(MoneyLensDestination.RemoteWalletTransfers.createRoute(historyOnly = false))
                    },
                    onOpenRemoteTransferHistory = {
                        navController.navigate(MoneyLensDestination.RemoteWalletTransfers.createRoute(historyOnly = true))
                    }
                )
            }
            composable(
                route = MoneyLensDestination.RemoteWalletTransfers.route,
                arguments = listOf(navArgument("history") { type = NavType.BoolType; defaultValue = false })
            ) { entry ->
                com.moneylens.app.ui.screens.finance.remote.RemoteWalletTransfersScreen(
                    initialShowHistory = entry.arguments?.getBoolean("history") ?: false,
                    onBack = { navController.popBackStack() },
                    onLogin = { navController.navigate("login") }
                )
            }
            composable("spending_calendar") {
                com.moneylens.app.ui.screens.analytics.SpendingCalendarScreen(
                    onBack = { navController.popBackStack() },
                    onTransactionClick = { id -> navController.navigate(MoneyLensDestination.TransactionDetail.createRoute(id)) })
            }
            if (com.moneylens.app.BuildConfig.DEBUG) {
                composable("buddy_chat") {
                    androidx.compose.runtime.CompositionLocalProvider(com.moneylens.app.data.LocalFinanceStore provides savingsFinance) {
                        BuddyChatDestination(onBack = { navController.popBackStack() }, history = chatHistory)
                    }
                }

            }
            composable(route = MoneyLensDestination.Analytics.route) {
                // The screen is retained in the tab layer below.
            }
            composable(route = MoneyLensDestination.Profile.route) {
                // The screen is retained in the tab layer below.
            }


            // =================================================
            // SAVINGS GOALS MODULE (68:311, 68:414, 68:483, 68:550)
            // =================================================
            composable("savings_goals") {
                androidx.compose.runtime.CompositionLocalProvider(com.moneylens.app.data.LocalFinanceStore provides savingsFinance) {
                SavingsGoalsScreen(
                    onBack = { navController.popBackStack() },
                    onCreateGoal = { navController.navigate("savings_goal_add") },
                    onGoalClick = { goalId -> navController.navigate("savings_goal_detail/$goalId") },
                    onDepositClick = { goalId -> navController.navigate("savings_goal_deposit/$goalId") }
                )
                }
            }
            composable("savings_goal_add") {
                androidx.compose.runtime.CompositionLocalProvider(com.moneylens.app.data.LocalFinanceStore provides savingsFinance) {
                SavingsGoalFormScreen(
                    onBack = { navController.popBackStack() },
                    onSaveSuccess = { navController.popBackStack() }
                )
                }
            }
            composable(
                route = "savings_goal_edit/{goalId}",
                arguments = listOf(navArgument("goalId") { type = NavType.StringType })
            ) { entry ->
                val id = entry.arguments?.getString("goalId") ?: ""
                androidx.compose.runtime.CompositionLocalProvider(com.moneylens.app.data.LocalFinanceStore provides savingsFinance) {
                SavingsGoalFormScreen(
                    goalId = id,
                    onBack = { navController.popBackStack() },
                    onSaveSuccess = { navController.popBackStack() }
                )
                }
            }
            composable(
                route = "savings_goal_detail/{goalId}",
                arguments = listOf(navArgument("goalId") { type = NavType.StringType })
            ) { entry ->
                val id = entry.arguments?.getString("goalId") ?: ""
                androidx.compose.runtime.CompositionLocalProvider(com.moneylens.app.data.LocalFinanceStore provides savingsFinance) {
                SavingsGoalDetailScreen(
                    goalId = id,
                    onBack = { navController.popBackStack() },
                    onEditGoal = { goalId -> navController.navigate("savings_goal_edit/$goalId") },
                    onDepositClick = { goalId -> navController.navigate("savings_goal_deposit/$goalId") }
                )
                }
            }
            composable(
                route = "savings_goal_deposit/{goalId}",
                arguments = listOf(navArgument("goalId") { type = NavType.StringType })
            ) { entry ->
                val id = entry.arguments?.getString("goalId") ?: ""
                androidx.compose.runtime.CompositionLocalProvider(com.moneylens.app.data.LocalFinanceStore provides savingsFinance) {
                SavingsGoalDepositScreen(
                    goalId = id,
                    onBack = { navController.popBackStack() },
                    onDepositSuccess = { navController.popBackStack() }
                )
                }
            }
        }
        RetainedMoneyLensTabs(
            navController, currentRoute, backStackEntry, activeLoginId, homeScrollToTopSignal,
            onReplayBuddyTour = {
                buddyReplay++
                enterLocalMode()
            }
        )
        }
    }
    }
    }
}

/** Keep visited tab compositions alive while only placing the active tab in the layout. */
@Composable
private fun RetainedMoneyLensTabs(
    navController: androidx.navigation.NavHostController,
    route: String?,
    currentEntry: androidx.navigation.NavBackStackEntry?,
    loginId: Long?,
    homeScrollToTopSignal: Int,
    onReplayBuddyTour: () -> Unit
) {
    val owner = runCatching { navController.getBackStackEntry(MoneyLensDestination.Home.route) }.getOrNull()
        ?: currentEntry?.takeIf { route in setOf(
            MoneyLensDestination.Home.route, MoneyLensDestination.Transactions.route,
            MoneyLensDestination.Analytics.route, MoneyLensDestination.Profile.route
        ) }
        ?: return
    androidx.compose.runtime.key(loginId, owner) {
        var homeVisited by remember { mutableStateOf(false) }
        var profileVisited by remember { mutableStateOf(false) }
        val homeActive = route == MoneyLensDestination.Home.route
        val profileActive = route == MoneyLensDestination.Profile.route
        var transactionsVisited by remember { mutableStateOf(false) }
        var analyticsVisited by remember { mutableStateOf(false) }
        val transactionsActive = route == MoneyLensDestination.Transactions.route
        val analyticsActive = route == MoneyLensDestination.Analytics.route
        SideEffect {
            if (homeActive) homeVisited = true
            if (profileActive) profileVisited = true
            if (transactionsActive) transactionsVisited = true
            if (analyticsActive) analyticsVisited = true
        }
        if (homeActive || homeVisited) {
            RetainedTabLayer(homeActive) {
                CompositionLocalProvider(
                    androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner provides owner,
                    com.moneylens.app.buddy.ui.LocalBuddyTaskContext provides
                        if (homeActive) com.moneylens.app.buddy.ui.LocalBuddyTaskContext.current else null
                ) {
                    if (homeActive) NavigationFrameProbe(MoneyLensDestination.Home.route)
                    val context = androidx.compose.ui.platform.LocalContext.current
                    Box(modifier = Modifier.fillMaxSize()) {
                        ManHinhTrangChu(
                            homeScrollToTopSignal = homeScrollToTopSignal,
                            onOpenCalendar = { navController.navigate("spending_calendar") },
                            onOpenBudget = { navController.navigate("budgets") },
                            onOpenNotifications = { navController.navigate("notification_settings") },
                            onTransactionClick = { id -> navController.navigate(MoneyLensDestination.TransactionDetail.createRoute(id)) },
                            onRemoteTransactionClick = { id -> navController.navigate(MoneyLensDestination.RemoteTransactionDetail.createRoute(id)) },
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
                                val isLoggedIn = com.moneylens.app.data.auth.AuthSessionStore.snapshotOrNull() != null
                                navController.navigate(
                                    if (isLoggedIn) MoneyLensDestination.RemoteAddTransaction.route
                                    else MoneyLensDestination.AddTransaction.route
                                )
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
                }
            }
        }
        if (profileActive || profileVisited) {
            RetainedTabLayer(profileActive) {
                CompositionLocalProvider(
                    androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner provides owner,
                    com.moneylens.app.buddy.ui.LocalBuddyTaskContext provides
                        if (profileActive) com.moneylens.app.buddy.ui.LocalBuddyTaskContext.current else null
                ) {
                    if (profileActive) NavigationFrameProbe(MoneyLensDestination.Profile.route)
                    ProfileScreen(
                        onLogin = { navController.navigate("login") },
                        onFinance = { navController.navigate("finance_options") },
                        onCategories = { navController.navigate("categories") },
                        onSavingsGoals = { navController.navigate("savings_goals") },
                        onReplayIntroduction = { navController.navigate("onboarding/0") },
                        onReplayBuddyTour = onReplayBuddyTour,
                        onNotifications = { navController.navigate("notification_settings") },
                        onPrivacy = { navController.navigate("permission/privacy") },
                        onSecurity = { navController.navigate("account_security") },
                        onInbox = { navController.navigate("snap_inbox") },
                        onRemoteTransactions = { navController.navigate(MoneyLensDestination.RemoteTransactions.route) }
                    )
                }
            }
        }
        if (transactionsActive || transactionsVisited) {
            RetainedTabLayer(transactionsActive) {
                CompositionLocalProvider(
                    androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner provides owner,
                    com.moneylens.app.buddy.ui.LocalBuddyTaskContext provides
                        if (transactionsActive) com.moneylens.app.buddy.ui.LocalBuddyTaskContext.current else null
                ) {
                    if (transactionsActive) NavigationFrameProbe(MoneyLensDestination.Transactions.route)
                    val context = androidx.compose.ui.platform.LocalContext.current
                    ManHinhGiaoDich(
                        onTransactionClick = { navController.navigate(MoneyLensDestination.TransactionDetail.createRoute(it)) },
                        onAddTransaction = {
                            val loggedIn = com.moneylens.app.data.auth.AuthSessionStore.snapshotOrNull() != null
                            navController.navigate(if (loggedIn) MoneyLensDestination.RemoteAddTransaction.route else MoneyLensDestination.AddTransaction.route)
                        },
                        onOpenCamera = {
                            val permitted = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED
                            navController.navigate(if (permitted) MoneyLensDestination.Camera.route else "permission/camera")
                        },
                        onLogin = { navController.navigate("login") },
                        onRemoteTransactionClick = { navController.navigate(MoneyLensDestination.RemoteTransactionDetail.createRoute(it)) },
                        onAddRemoteTransaction = { navController.navigate(MoneyLensDestination.RemoteAddTransaction.route) }
                    )
                }
            }
        }
        if (analyticsActive || analyticsVisited) {
            RetainedTabLayer(analyticsActive) {
                val buddyContext = com.moneylens.app.buddy.ui.LocalBuddyTaskContext.current
                CompositionLocalProvider(com.moneylens.app.buddy.ui.LocalBuddyTaskContext provides if (analyticsActive) buddyContext else null) {
                    if (analyticsActive) NavigationFrameProbe(MoneyLensDestination.Analytics.route)
                    ManHinhThongKe(onOpenCalendar = { navController.navigate("spending_calendar") })
                }
            }
        }
    }
}

@Composable
private fun RetainedTabLayer(active: Boolean, content: @Composable () -> Unit) {
    Layout(content = content, modifier = Modifier.fillMaxSize()) { measurables, constraints ->
        // Keep the measured layout available when switching back to a visited tab.
        val placeables = measurables.map { it.measure(constraints) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            if (active) placeables.forEach { it.placeRelative(0, 0) }
        }
    }
}
