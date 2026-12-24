package com.moneylens.app.buddy.lab

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.buddy.BuddyAnimationCatalog
import com.moneylens.app.buddy.BuddyDirection
import com.moneylens.app.buddy.BuddyEvent
import com.moneylens.app.buddy.BuddyFrameRepository
import com.moneylens.app.buddy.BuddyStateController
import com.moneylens.app.buddy.ui.BuddyOverlay
import com.moneylens.app.buddy.ui.BuddySpritePlayer
import kotlinx.coroutines.delay
import java.util.Locale

private enum class LabGroup(val label: String) {
    IDLE("Idle"),
    WALK("Walk"),
    RUN("Run"),
    JUMP("Jump"),
    SLEEP("Sleep"),
    RELAX("Relax"),
    INTERACTION("Interaction"),
    FUNCTIONAL("Functional Actions"),
    ROUTES("Routes"),
    FAKE_EVENTS("Fake Events")
}

class BuddyAnimationLabActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            BuddyAnimationLabScreen()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BuddyAnimationLabScreen() {
    val context = LocalContext.current
    val catalog = remember(context) { BuddyAnimationCatalog.fromAssets(context.assets) }
    val repository = remember(context, catalog) { BuddyFrameRepository(context.assets, catalog) }
    val controller = remember(catalog) {
        BuddyStateController(catalog).apply {
            dispatch(BuddyEvent.SessionChanged("lab-session-1"))
        }
    }

    DisposableEffect(repository) {
        onDispose { repository.clear() }
    }

    val state by controller.state.collectAsState()
    var darkMode by remember { mutableStateOf(false) }
    var fxEnabled by remember { mutableStateOf(true) }
    var selectedGroup by remember { mutableStateOf(LabGroup.IDLE) }
    var lastActionLog by remember { mutableStateOf("Sẵn sàng kiểm thử Sprite Engine (60 clips / 5 FX)") }
    var opCounter by remember { mutableIntStateOf(1) }
    var cacheStats by remember { mutableStateOf(repository.stats()) }

    LaunchedEffect(state.frameIndex, state.clipId) {
        cacheStats = repository.stats()
    }

    // Periodic stats refresh when paused
    LaunchedEffect(Unit) {
        while (true) {
            delay(500)
            cacheStats = repository.stats()
        }
    }

    val colorScheme = if (darkMode) darkColorScheme() else lightColorScheme()

    MaterialTheme(colorScheme = colorScheme) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "MoneyLens Buddy V2 — Animation Lab (Debug)",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )

                    // Diagnostics HUD
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val usedMb = cacheStats.usedBytes / (1024f * 1024f)
                            val maxMb = cacheStats.maxBytes / (1024f * 1024f)
                            Text(
                                text = "Clip: ${state.clipId} [${state.frameIndex}/${state.totalFrames}] • ${state.fps} FPS • ${state.mode}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Cache: %.2f / %.1f MiB | Hits=%d Miss=%d Evict=%d MasterFB=%d",
                                    usedMb, maxMb, cacheStats.hits, cacheStats.misses,
                                    cacheStats.evictions, cacheStats.masterFallbackCount
                                ),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Gen=%d | X=%.2f | Alpha=%.2f | FX=%d | Paused=%s | RedMot=%s",
                                    state.playbackGeneration, state.normalizedX, state.fadeAlpha,
                                    state.activeFx.size, state.isPaused, state.reducedMotion
                                ),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                            Text(
                                text = "Log: $lastActionLog",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    // Stage Preview Box (with anchor & locomotion track)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (darkMode) Color(0xFF14181F) else Color(0xFFF3F6FA),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(190.dp)
                    ) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.BottomCenter
                        ) {
                            // Ground line indicator
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp)
                                    .padding(horizontal = 16.dp)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
                            )
                            BuddySpritePlayer(
                                catalog = catalog,
                                repository = repository,
                                controller = controller,
                                displaySize = 164.dp,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                    }

                    // Toggles Row
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LabSwitch("Dark Mode", darkMode) { darkMode = it }
                        LabSwitch("Reduced Motion", state.reducedMotion) {
                            controller.dispatch(BuddyEvent.ReducedMotionChanged(it))
                        }
                        LabSwitch("FX Layer", fxEnabled) {
                            fxEnabled = it
                            controller.dispatch(BuddyEvent.PlayDirectClip(state.clipId, fxEnabled = it))
                        }
                        LabSwitch("Pause (BG)", state.isPaused) {
                            controller.dispatch(BuddyEvent.AppLifecycleChanged(!it))
                        }
                        LabSwitch("Visible", state.isVisible) {
                            controller.dispatch(BuddyEvent.VisibilityChanged(it))
                        }
                    }

                    // Category tabs
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LabGroup.entries.forEach { group ->
                            FilterChip(
                                selected = selectedGroup == group,
                                onClick = { selectedGroup = group },
                                label = { Text(group.label) }
                            )
                        }
                    }

                    // Group content
                    when (selectedGroup) {
                        LabGroup.ROUTES -> {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                catalog.routes.keys.forEach { routeName ->
                                    OutlinedButton(onClick = {
                                        lastActionLog = "Play route: $routeName"
                                        controller.dispatch(BuddyEvent.PlayRoute(routeName))
                                    }) {
                                        Text(routeName, fontSize = 12.sp)
                                    }
                                }
                            }
                        }

                        LabGroup.FAKE_EVENTS -> {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val session = state.activeSessionId ?: "lab-session-1"
                                FakeEventButton("OCR Started") {
                                    val op = "ocr-${opCounter++}"
                                    lastActionLog = "Fake Event: ReceiptOcrStarted ($op)"
                                    controller.dispatch(BuddyEvent.ReceiptOcrStarted(op, session))
                                }
                                FakeEventButton("Processing + Spinner") {
                                    val op = "proc-${opCounter++}"
                                    lastActionLog = "Fake Event: RequestPending ($op)"
                                    controller.dispatch(BuddyEvent.RequestPending(op, session))
                                }
                                FakeEventButton("AI Analysis + Flame") {
                                    val op = "ai-${opCounter++}"
                                    lastActionLog = "Fake Event: AiAnalysisStarted ($op)"
                                    controller.dispatch(BuddyEvent.AiAnalysisStarted(op, session))
                                }
                                FakeEventButton("AI Speaking") {
                                    val op = "speak-${opCounter++}"
                                    lastActionLog = "Fake Event: AssistantAnswerVisible ($op)"
                                    controller.dispatch(BuddyEvent.AssistantAnswerVisible(op, session))
                                }
                                FakeEventButton("Tx Saved (Once)") {
                                    val op = "save-${opCounter++}"
                                    lastActionLog = "Fake Event: TransactionSavedConfirmed ($op)"
                                    controller.dispatch(BuddyEvent.TransactionSavedConfirmed(op, session))
                                }
                                FakeEventButton("Error") {
                                    val op = "err-${opCounter++}"
                                    lastActionLog = "Fake Event: RequestFailed ($op)"
                                    controller.dispatch(BuddyEvent.RequestFailed(op, session))
                                }
                                FakeEventButton("Cancel Op") {
                                    val op = state.activeOperationId ?: "none"
                                    lastActionLog = "Fake Event: CancelOperation ($op)"
                                    controller.dispatch(BuddyEvent.CancelOperation(op, session))
                                }
                                FakeEventButton("Account Switch") {
                                    val nextSession = "lab-session-${opCounter++}"
                                    lastActionLog = "Fake Event: SessionChanged -> $nextSession"
                                    controller.dispatch(BuddyEvent.SessionChanged(nextSession))
                                }
                                FakeEventButton("Walk Right") {
                                    lastActionLog = "Locomotion: StartWalk RIGHT"
                                    controller.dispatch(BuddyEvent.StartWalk(BuddyDirection.RIGHT))
                                }
                                FakeEventButton("Run Left") {
                                    lastActionLog = "Locomotion: StartRun LEFT"
                                    controller.dispatch(BuddyEvent.StartRun(BuddyDirection.LEFT))
                                }
                            }
                        }

                        else -> {
                            val clips = clipsForGroup(catalog, selectedGroup)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                clips.forEach { clipId ->
                                    OutlinedButton(onClick = {
                                        lastActionLog = "Play clip: $clipId"
                                        controller.dispatch(BuddyEvent.PlayDirectClip(clipId, fxEnabled))
                                    }) {
                                        Text(clipId, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(140.dp))
                }

                // Live interactive floating BuddyOverlay on top of Lab
                BuddyOverlay(
                    catalog = catalog,
                    repository = repository,
                    controller = controller,
                    onQuickAction = { action ->
                        lastActionLog = "QuickMenu selected (mock): ${action.label}"
                    },
                    buddySize = 104.dp
                )
            }
        }
    }
}

@Composable
private fun LabSwitch(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(label, fontSize = 12.sp)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun FakeEventButton(
    label: String,
    onClick: () -> Unit
) {
    OutlinedButton(onClick = onClick) {
        Text(label, fontSize = 12.sp)
    }
}

private fun clipsForGroup(catalog: BuddyAnimationCatalog, group: LabGroup): List<String> {
    val all = catalog.allClipIds()
    return when (group) {
        LabGroup.IDLE -> all.filter { it in setOf("idle", "blink") }
        LabGroup.WALK -> all.filter { it.startsWith("walk_") || it.startsWith("sit_to_stand_") || it.startsWith("stand_to_sit_") }
        LabGroup.RUN -> all.filter { it.startsWith("run_") }
        LabGroup.JUMP -> all.filter { it in setOf("jump_happy", "hop_small", "success") }
        LabGroup.SLEEP -> all.filter { it in setOf("drowsy", "yawn", "lie_down", "curl_up", "sleep_loop", "wake_up", "stretch", "return_idle") }
        LabGroup.RELAX -> all.filter { it.startsWith("relax") }
        LabGroup.INTERACTION -> all.filter {
            it in setOf(
                "greeting_wave", "tap_reaction", "pet_enter", "pet_loop", "pet_exit",
                "curious_right", "curious_left", "startle", "attention",
                "menu_enter", "menu_hold", "menu_exit"
            )
        }
        LabGroup.FUNCTIONAL -> all.filter {
            it in setOf(
                "receipt_scan", "receipt_scan_steady", "product_scan",
                "processing", "thinking", "ai_analysis", "ai_analysis_steady",
                "listening", "ai_speaking", "ai_speaking_steady",
                "add_transaction", "translate", "analytics", "budget", "error", "onboarding"
            )
        }
        LabGroup.ROUTES, LabGroup.FAKE_EVENTS -> emptyList()
    }
}
