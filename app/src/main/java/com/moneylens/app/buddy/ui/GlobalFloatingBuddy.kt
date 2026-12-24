package com.moneylens.app.buddy.ui

import android.view.ViewTreeObserver
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.contentDescription
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.moneylens.app.BuildConfig
import com.moneylens.app.buddy.*
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.ui.screens.home.components.rememberAreAnimatorsEnabled
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Single navigation-level host: changes screens without replacing the runtime or player. */
@Composable
fun GlobalBuddyLayout(
    route: String?,
    modifier: Modifier = Modifier,
    bottomBarVisible: Boolean = false,
    actions: Map<BuddyQuickAction, () -> Unit> = emptyMap(),
    welcomePending: Boolean = false,
    onWelcomeConsumed: () -> Unit = {},
    tourReplay: Int = 0,
    content: @Composable () -> Unit
) {
    if (!BuildConfig.DEBUG && !BuildConfig.BUDDY_RELEASE_ENABLED) { Box(modifier) { content() }; return }
    val registry = remember { BuddyPlacementRegistry() }
    val context = LocalContext.current
    val holder = remember(context) { BuddyRuntimeHolder.getInstance(context) }
    val preferences = remember(context) { BuddyPreferencesStore.getInstance(context) }
    val prefs by preferences.state.collectAsState()
    val login = AuthSessionStore.currentUser?.userId
    val sessionId = AuthSessionStore.snapshotOrNull()?.let { "$login:${it.loginId}" }
    val screen = BuddyTaskScreen.forRoute(route)
    val guideRoute = route in setOf("home", "transactions", "profile") &&
        screen != null && screen != BuddyTaskScreen.ANALYTICS
    val taskContext = remember(holder, sessionId, screen, prefs.enabled) {
        if (prefs.enabled) BuddyTaskContext(holder.homeController, sessionId, screen) else null
    }
    SideEffect {
        holder.homeController.dispatch(BuddyEvent.SessionChanged(sessionId))
        holder.homeController.setPetGuideOnly(guideRoute)
    }
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val guide = prefs.enabled && guideRoute && !imeVisible
    var tourIndex by rememberSaveable(tourReplay, prefs.tourCompleted) { mutableIntStateOf(0) }
    val tour = if (route == "home" && prefs.enabled && !prefs.tourCompleted && !imeVisible)
        BuddyTourStep.entries.getOrNull(tourIndex) else null
    val completeTour = { preferences.setTourCompleted(true) }
    CompositionLocalProvider(
        LocalBuddyPlacement provides registry,
        LocalBuddyTaskContext provides taskContext,
        LocalBuddyTourStep provides tour
    ) {
        BuddyPlacementDiagnostics.contentProbe?.invoke()
        val observeActivity = if (prefs.enabled) Modifier.observeBuddyActivity(holder.homeController) else Modifier
        Box(modifier.then(observeActivity)) {
            content()
            // Reserve the navigation area on every route so the coordinate space stays stable.
            Box(Modifier.matchParentSize().statusBarsPadding().navigationBarsPadding()
                .padding(bottom = 96.dp)) {
                GlobalFloatingBuddy(route, registry, false, guide, sessionId, actions,
                    welcomePending, onWelcomeConsumed)
            }
            if (tour != null) Box(Modifier.align(Alignment.BottomCenter)) {
                BuddyTourCard(tour, completeTour) {
                    if (tour == BuddyTourStep.MENU) completeTour() else tourIndex++
                }
            }
        }
    }
}

@Composable
private fun GlobalFloatingBuddy(
    route: String?, registry: BuddyPlacementRegistry, reservedDock: Boolean, guide: Boolean,
    sessionId: String?, actions: Map<BuddyQuickAction, () -> Unit>,
    welcomePending: Boolean, onWelcomeConsumed: () -> Unit
) {
    val context = LocalContext.current
    val holder = remember { BuddyRuntimeHolder.getInstance(context) }
    val preferences = remember { BuddyPreferencesStore.getInstance(context) }
    val prefs by preferences.state.collectAsState()
    val density = LocalDensity.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val animatorsEnabled = rememberAreAnimatorsEnabled()
    var focused by remember { mutableStateOf(view.hasWindowFocus()) }
    var resumed by remember { mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    val settled = true
    var root by remember { mutableStateOf(Rect.Zero) }
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val floating = route in setOf("home", "transactions", "analytics", "profile")
    val suppressedRoute = route in setOf("camera", "receipt_review", "transaction_form", "remote_transaction_form")
    val supported = floating || guide
    val taskId by remember(holder) { holder.homeController.state.map { it.activeOperationId }.distinctUntilChanged() }
        .collectAsState(initial = null)
    val normalSize = with(density) { 92.dp.toPx() }
    val size = normalSize
    val margin = with(density) { 8.dp.toPx() }
    var dragPreference by remember { mutableStateOf<Offset?>(null) }
    val preferred = Offset(
        root.left + margin + (root.width - size - 2 * margin).coerceAtLeast(0f) * prefs.xFraction,
        root.top + margin + (root.height - size - 2 * margin).coerceAtLeast(0f) * prefs.yFraction
    )
    val contentBounds = root
    fun clampPosition(point: Offset): Offset = Offset(
        point.x.coerceIn(root.left + margin, (root.right - size - margin).coerceAtLeast(root.left + margin)),
        point.y.coerceIn(root.top + margin, (root.bottom - size - margin).coerceAtLeast(root.top + margin))
    )
    // Root bounds and the user's saved position are the only inputs to placement.
    val placement = if (root.width >= size + 2 * margin && root.height >= size + 2 * margin)
        clampPosition(dragPreference ?: preferred) else null
    val displaySize = 92.dp
    val masterReady by produceState(false, holder) {
        value = holder.repository.loadCharacterFrame(holder.catalog.masterFrameId) != null
    }
    val visible = supported && !suppressedRoute && prefs.enabled && focused && resumed && !imeVisible && settled &&
        placement != null && masterReady && registry.blockers == 0 && registry.focusedInputs == 0
    SideEffect {
        holder.homeController.updateDockLane(null)
        BuddyPlacementDiagnostics.hostCompositions++
        BuddyPlacementDiagnostics.mode = if (placement != null) "PERSISTENT" else null
        BuddyPlacementDiagnostics.contentViewport = contentBounds
        BuddyPlacementDiagnostics.hiddenReason = when {
            !supported -> "ROUTE"; !prefs.enabled -> "DISABLED"; !focused -> "WINDOW_FOCUS"
            !resumed -> "BACKGROUND"; imeVisible -> "IME"; registry.blockers > 0 -> "MODAL"; registry.focusedInputs > 0 -> "INPUT_FOCUS"; !settled -> "TRANSITION"
            !masterReady -> "MASTER_UNAVAILABLE"; placement == null -> "WINDOW_TOO_SMALL"; else -> null
        }
        BuddyPlacementDiagnostics.route = route
        BuddyPlacementDiagnostics.visible = visible
        BuddyPlacementDiagnostics.viewport = root
        BuddyPlacementDiagnostics.buddy = if (visible && placement != null)
            Rect(placement.x, placement.y, placement.x + size, placement.y + size) else null
        BuddyPlacementDiagnostics.obstacleProvider = { registry.regions.values.toList() }
        BuddyPlacementDiagnostics.obstacleUpdates = { registry.updates }
    }
    DisposableEffect(holder) {
        BuddyPlacementDiagnostics.activeHosts++
        BuddyPlacementDiagnostics.peakHosts = maxOf(BuddyPlacementDiagnostics.peakHosts,BuddyPlacementDiagnostics.activeHosts)
        onDispose {
            BuddyPlacementDiagnostics.activeHosts--
            BuddyPlacementDiagnostics.obstacleProvider = null
            BuddyPlacementDiagnostics.obstacleUpdates = null
        }
    }
    LaunchedEffect(prefs.enabled) {
        if (!prefs.enabled) holder.homeController.dispatch(BuddyEvent.ScreenRouteChanged(route.orEmpty(), isTeardown = true))
    }
    LaunchedEffect(animatorsEnabled) { holder.homeController.dispatch(BuddyEvent.ReducedMotionChanged(!animatorsEnabled)) }
    LaunchedEffect(visible, resumed) {
        holder.homeController.dispatch(BuddyEvent.VisibilityChanged(visible))
        holder.homeController.dispatch(BuddyEvent.AppLifecycleChanged(resumed && visible))
    }
    var loginGreeted by rememberSaveable(route) { mutableStateOf(false) }
    LaunchedEffect(route, visible, welcomePending) {
        if (visible && route == "login" && !loginGreeted) {
            loginGreeted = true
            holder.homeController.playWelcome(authenticated = false)
        }
        if (route == "home" && welcomePending && (visible || !prefs.enabled)) {
            onWelcomeConsumed()
            if (visible) holder.homeController.playWelcome(authenticated = true)
        }
    }
    DisposableEffect(view, lifecycleOwner) {
        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { focused = it }
        val observer = LifecycleEventObserver { _, _ ->
            resumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        view.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            view.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
            lifecycleOwner.lifecycle.removeObserver(observer)
            holder.homeController.dispatch(BuddyEvent.VisibilityChanged(false))
        }
    }
    val point = placement ?: root.topLeft
    val actualPoint = { point }
    val latestPoint by rememberUpdatedState(actualPoint)
    val menuOpen by remember(holder) { holder.homeController.state.map { it.isMenuOpen }.distinctUntilChanged() }
        .collectAsState(initial = false)
    val dismissMenu = { holder.homeController.dispatch(BuddyEvent.MenuClose) }
    // Root itself never consumes pointers. Only the placed 104dp hitbox does.
    Box(Modifier.fillMaxSize().onGloballyPositioned { val bounds = it.boundsInWindow(); if (root != bounds) root = bounds }) {
            Box(
                Modifier.absoluteOffset {
                    val actual = actualPoint()
                    IntOffset((actual.x - root.left).roundToInt(), (actual.y - root.top).roundToInt())
                }
                    .size(displaySize)
                    .clipToBounds()
                    .buddyTourTarget(BuddyTourStep.MENU)
                    .graphicsLayer {
                        val actual = actualPoint()
                        val x = actual.x - root.left
                        val y = actual.y - root.top
                        translationX = x - x.roundToInt()
                        translationY = y - y.roundToInt()
                        alpha = if (visible) 1f else 0f
                    }
                    .then(if (visible && floating && taskId == null) Modifier
                    .semantics {
                        contentDescription = "MoneyLens Buddy"
                        onClick { holder.homeController.dispatch(BuddyEvent.Tap); true }
                        onLongClick { holder.homeController.dispatch(BuddyEvent.MenuOpen); true }
                    }
                    .pointerInput(holder, root) {
                        detectBuddyPetGestures(
                            react = holder.homeController::dispatch,
                            startDrag = { dragPreference = latestPoint() },
                            drag = { delta -> dragPreference = clampPosition((dragPreference ?: latestPoint()) + delta) },
                            endDrag = { committed ->
                                if (committed) dragPreference?.let { position ->
                                    preferences.setPositionFraction(
                                        ((position.x - root.left - margin) / (root.width - size - 2 * margin).coerceAtLeast(1f)).coerceIn(0f, 1f),
                                        ((position.y - root.top - margin) / (root.height - size - 2 * margin).coerceAtLeast(1f)).coerceIn(0f, 1f)
                                    )
                                }
                                dragPreference = null
                            }
                        )
                    } else if (visible) Modifier.semantics { contentDescription = "MoneyLens Buddy" } else Modifier)
            ) {
                BuddySpritePlayer(holder.catalog, holder.repository, holder.homeController, displaySize = displaySize)
            }
            if (visible && menuOpen) {
                val displayPx = with(density) { displaySize.toPx() }
                BuddyRadialMenu(actualPoint() - root.topLeft + Offset(displayPx / 2, displayPx / 2),
                    displayPx, actions, dismissMenu)
            }
    }
}
