package com.moneylens.app.buddy

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.floor
import kotlin.random.Random

data class BuddyFxPlaybackState(
    val spec: BuddyFxSpec,
    val frameIndex: Int,
    val elapsedNs: Long
)

data class BuddyPlaybackState(
    val clipId: String = "idle",
    val frameIndex: Int = 0,
    val totalFrames: Int = 1,
    val frameId: String = "",
    val fps: Int = 12,
    val mode: BuddyClipMode = BuddyClipMode.LOOP,
    val activeFx: List<BuddyFxPlaybackState> = emptyList(),
    val fadeAlpha: Float = 1f,
    val isTransitioning: Boolean = false,
    val isVisible: Boolean = true,
    val isPaused: Boolean = false,
    val isMenuOpen: Boolean = false,
    val reducedMotion: Boolean = false,
    val voiceEnabled: Boolean = false,
    val fxEnabled: Boolean = true,
    val normalizedX: Float = 0.5f,
    val dockTravelWidths: Float = 0f,
    val playbackGeneration: Long = 1L,
    val activePriority: BuddyPriority = BuddyPriority.AMBIENT,
    val activeSessionId: String? = null,
    val activeOperationId: String? = null,
    val activeRouteName: String? = null
)

data class BuddyFrameSample(
    val frameIndex: Int,
    val completed: Boolean
)

enum class BuddyAnimationProfile {
    FULL,
    HOME_SAFE,
    VIRTUAL_PET
}

class BuddyStateController(
    private val catalog: BuddyAnimationCatalog,
    private val random: Random = Random.Default,
    private val profile: BuddyAnimationProfile = BuddyAnimationProfile.FULL
) {
    private val _state = MutableStateFlow(
        initialState(catalog)
    )
    val state: StateFlow<BuddyPlaybackState> = _state.asStateFlow()

    private var clipElapsedNs: Long = 0L
    private var fxElapsedNs: Long = 0L
    private var lastTickNs: Long? = null
    private var oneShotCompletionFiredForGen: Long = -1L

    private var routeQueue: ArrayDeque<String> = ArrayDeque()
    private var currentRouteName: String? = null
    private var pendingRouteStartAfterMaster: String? = null
    private var skipFirstFrameOfCurrentClip: Boolean = false

    // Single-sprite fade-through transition state
    private enum class FadePhase { NONE, FADING_OUT, FADING_IN }
    private var fadePhase: FadePhase = FadePhase.NONE
    private var fadeElapsedMs: Float = 0f
    private var pendingClipAfterFadeOut: String? = null
    private var pendingFxEnabledAfterFadeOut: Boolean = true

    // Session & operation deduplication
    private val confirmedSaveOperations = mutableSetOf<String>()
    private val savingsReactionGate = SavingsReactionGate()
    private var greetedInSession: Boolean = false
    private var ambientTier: Int = 0 // 0=idle, 1=drowsy, 2=relax, 3=sleep
    private var nextBlinkDelayMs: Long = randomBlinkDelayMs()
    private var idleMasterAccumulatedMs: Long = 0L

    private var petTaskTerminal: BuddyTaskPhase? = null
    private var petGuideOnly = false

    internal fun playWelcome(authenticated: Boolean) {
        val current = state.value
        if (profile != BuddyAnimationProfile.VIRTUAL_PET || !current.isVisible || current.isPaused ||
            current.reducedMotion || current.activeOperationId != null) return
        resetPetInteraction()
        petAmbient.reset()
        switchClipImmediate(
            if (authenticated) "jump_happy" else "greeting_wave",
            BuddyPriority.GREETING_RESPONSE,
            fxEnabled = false
        )
    }

    internal fun setPetGuideOnly(guideOnly: Boolean) {
        if (petGuideOnly == guideOnly) return
        petGuideOnly = guideOnly
        if (guideOnly) {
            petAmbient.reset()
            if (state.value.activeOperationId == null) resetPetInteraction()
        }
    }

    internal fun startPetTask(operationId: String, sessionId: String?, phase: BuddyTaskPhase) {
        if (profile != BuddyAnimationProfile.VIRTUAL_PET || sessionId != state.value.activeSessionId || phase == BuddyTaskPhase.SUCCESS) return
        playPetTask(operationId, phase)
    }

    internal fun updatePetTask(operationId: String, sessionId: String?, phase: BuddyTaskPhase?) {
        if (!ownsPetTask(operationId, sessionId) || petTaskTerminal != null || phase == BuddyTaskPhase.SUCCESS) return
        if (phase == null) finishPetTask() else if (catalog.clipIdForEvent(phase.eventKey) != state.value.clipId) {
            playPetTask(operationId, phase)
        }
    }

    internal fun confirmPetSave(operationId: String, sessionId: String?, transactionKey: String) {
        if (!ownsPetTask(operationId, sessionId) || petTaskTerminal != null) return
        if (!confirmedSaveOperations.add(transactionKey) || state.value.reducedMotion) {
            finishPetTask()
            return
        }
        playPetTask(operationId, BuddyTaskPhase.SUCCESS)
    }

    internal fun cancelPetTask(operationId: String, sessionId: String?) {
        if (ownsPetTask(operationId, sessionId) && petTaskTerminal != BuddyTaskPhase.SUCCESS) finishPetTask()
    }

    private fun ownsPetTask(operationId: String, sessionId: String?) =
        profile == BuddyAnimationProfile.VIRTUAL_PET &&
            state.value.activeOperationId == operationId && state.value.activeSessionId == sessionId

    private fun playPetTask(operationId: String, phase: BuddyTaskPhase) {
        val clip = catalog.clipIdForEvent(phase.eventKey) ?: run {
            finishPetTask()
            return
        }
        resetPetInteraction()
        petAmbient.reset()
        petTaskTerminal = phase.takeIf { it == BuddyTaskPhase.SUCCESS || it == BuddyTaskPhase.ERROR }
        if (petTaskTerminal != null && state.value.reducedMotion) {
            finishPetTask()
            return
        }
        _state.update { it.copy(activeOperationId = operationId) }
        switchClipImmediate(clip, BuddyPriority.FUNCTIONAL_TASK, fxEnabled = false)
    }

    private fun finishPetTask() {
        petTaskTerminal = null
        _state.update { it.copy(activeOperationId = null) }
        switchClipImmediate("idle", BuddyPriority.AMBIENT, fxEnabled = false)
    }

    private var petReleasePending = false
    private var queuedPetReaction: String? = null
    private val petAmbient = BuddyPetAmbient()
    private val dockMotion = BuddyDockMotion(catalog)
    private var petInputActive = false
    private data class DockRequest(val run: Boolean, val direction: BuddyDirection)
    private var pendingDockRequest: DockRequest? = null

    internal fun updateDockLane(lane: BuddyDockMotion.Lane?) {
        if (profile != BuddyAnimationProfile.VIRTUAL_PET) return
        if (dockMotion.lane != lane) pendingDockRequest = null
        val cancelled = dockMotion.place(lane)
        if (cancelled) resetPetInteraction()
        if (_state.value.dockTravelWidths != dockMotion.offset) {
            _state.update { it.copy(dockTravelWidths = dockMotion.offset) }
        }
    }

    private fun playDockStep(step: BuddyDockMotion.Step) {
        switchClipImmediate(step.clip, BuddyPriority.AMBIENT, fxEnabled = false,
            skipFirstFrame = !step.loop && _state.value.frameId == catalog.clips[step.clip]?.frames?.firstOrNull())
    }

    fun dispatch(event: BuddyEvent) {
        if (profile == BuddyAnimationProfile.VIRTUAL_PET && handlePetEvent(event)) return
        when (event) {
            is BuddyEvent.AppLifecycleChanged -> {
                val shouldPause = !event.isResumed
                if (shouldPause) {
                    lastTickNs = null
                }
                _state.update { it.copy(isPaused = shouldPause || !it.isVisible) }
            }

            is BuddyEvent.VisibilityChanged -> {
                if (!event.visible) {
                    lastTickNs = null
                }
                _state.update {
                    it.copy(
                        isVisible = event.visible,
                        isPaused = !event.visible || it.isPaused,
                        isMenuOpen = if (!event.visible) false else it.isMenuOpen
                    )
                }
            }

            is BuddyEvent.ReducedMotionChanged -> {
                _state.update { current ->
                    if (event.enabled) {
                        fadePhase = FadePhase.NONE
                        pendingClipAfterFadeOut = null
                        current.copy(
                            reducedMotion = true,
                            fadeAlpha = 1f,
                            isTransitioning = false,
                            frameIndex = 0,
                            frameId = catalog.resolveClip(current.clipId)?.frames?.firstOrNull()
                                ?: catalog.masterFrameId
                        )
                    } else {
                        current.copy(reducedMotion = false)
                    }
                }
            }

            is BuddyEvent.VoiceEnabledChanged -> {
                _state.update { it.copy(voiceEnabled = event.enabled) }
            }

            is BuddyEvent.ScreenRouteChanged -> {
                if (event.isTeardown) {
                    cancelAndReturnToIdle(clearRoute = true)
                }
            }

            is BuddyEvent.SessionChanged -> {
                val changed = event.sessionId != _state.value.activeSessionId
                if (changed) {
                    confirmedSaveOperations.clear()
                    greetedInSession = false
                    routeQueue.clear()
                    currentRouteName = null
                    pendingRouteStartAfterMaster = null
                    _state.update {
                        it.copy(
                            activeSessionId = event.sessionId,
                            activeOperationId = null,
                            activePriority = BuddyPriority.AMBIENT,
                            isMenuOpen = false
                        )
                    }
                    switchClipImmediate("idle", fxEnabled = true, priority = BuddyPriority.AMBIENT)
                }
            }

            is BuddyEvent.ReceiptOcrStarted -> handleFunctionalEvent(
                event.operationId, event.sessionId,
                catalog.clipIdForEvent("receipt_ocr_started") ?: "receipt_scan_steady"
            )

            is BuddyEvent.ProductRecognitionStarted -> handleFunctionalEvent(
                event.operationId, event.sessionId,
                catalog.clipIdForEvent("product_recognition_started") ?: "product_scan"
            )

            is BuddyEvent.RequestPending -> handleFunctionalEvent(
                event.operationId, event.sessionId,
                catalog.clipIdForEvent("request_pending") ?: "processing"
            )

            is BuddyEvent.UserIdleThought -> handleFunctionalEvent(
                event.operationId, event.sessionId,
                catalog.clipIdForEvent("user_idle_thought") ?: "thinking"
            )

            is BuddyEvent.AiAnalysisStarted -> handleFunctionalEvent(
                event.operationId, event.sessionId,
                catalog.clipIdForEvent("ai_analysis_started") ?: "ai_analysis_steady"
            )

            is BuddyEvent.VoiceListeningActive -> {
                if (!event.hasMicPermission) return
                handleFunctionalEvent(
                    event.operationId, event.sessionId,
                    catalog.clipIdForEvent("voice_listening_active") ?: "listening"
                )
            }

            is BuddyEvent.AssistantAnswerVisible -> handleFunctionalEvent(
                event.operationId, event.sessionId,
                catalog.clipIdForEvent("assistant_answer_visible") ?: "ai_speaking_steady"
            )

            is BuddyEvent.TransactionFormOpen -> handleFunctionalEvent(
                event.operationId, event.sessionId,
                catalog.clipIdForEvent("transaction_form_open") ?: "add_transaction"
            )

            is BuddyEvent.TranslationOpen -> handleFunctionalEvent(
                event.operationId, event.sessionId,
                catalog.clipIdForEvent("translation_open") ?: "translate"
            )

            is BuddyEvent.AnalyticsOpen -> handleFunctionalEvent(
                event.operationId, event.sessionId,
                catalog.clipIdForEvent("analytics_open") ?: "analytics"
            )

            is BuddyEvent.BudgetHint -> handleFunctionalEvent(
                event.operationId, event.sessionId,
                catalog.clipIdForEvent("budget_hint") ?: "budget"
            )

            is BuddyEvent.TransactionSavedConfirmed -> {
                if (!isSessionValid(event.sessionId)) return
                if (!confirmedSaveOperations.add(event.operationId)) return
                handleFunctionalEvent(
                    event.operationId, event.sessionId,
                    catalog.clipIdForEvent("transaction_saved_confirmed") ?: "jump_happy"
                )
            }

            is BuddyEvent.RequestFailed -> handleFunctionalEvent(
                event.operationId, event.sessionId,
                catalog.clipIdForEvent("request_failed") ?: "error"
            )

            is BuddyEvent.OnboardingStepActive -> handleFunctionalEvent(
                event.operationId, event.sessionId,
                catalog.clipIdForEvent("onboarding_step_active") ?: "onboarding"
            )

            is BuddyEvent.CancelOperation -> {
                if (!isSessionValid(event.sessionId)) return
                val activeOp = _state.value.activeOperationId
                if (activeOp == null || activeOp == event.operationId) {
                    cancelAndReturnToIdle(clearRoute = true)
                }
            }

            BuddyEvent.Tap -> {
                if (!canAcceptPriority(BuddyPriority.MENU_GESTURE)) return
                ambientTier = 0
                if (profile == BuddyAnimationProfile.HOME_SAFE) {
                    switchClipImmediate("tap_reaction", BuddyPriority.MENU_GESTURE, fxEnabled = false)
                } else {
                    switchClipWithTransition("tap_reaction", BuddyPriority.MENU_GESTURE)
                }
            }

            BuddyEvent.Happy -> Unit

            BuddyEvent.PetStart -> {
                if (profile == BuddyAnimationProfile.HOME_SAFE) return
                if (!canAcceptPriority(BuddyPriority.MENU_GESTURE)) return
                ambientTier = 0
                startRouteInternal("pet", BuddyPriority.MENU_GESTURE)
            }

            BuddyEvent.PetEnd -> {
                if (profile == BuddyAnimationProfile.HOME_SAFE) return
                if (currentRouteName == "pet" || _state.value.clipId == "pet_loop") {
                    routeQueue.clear()
                    enqueueOrPlay("pet_exit", BuddyPriority.MENU_GESTURE)
                }
            }

            BuddyEvent.MenuOpen -> {
                if (profile == BuddyAnimationProfile.HOME_SAFE) return
                if (!canAcceptPriority(BuddyPriority.MENU_GESTURE)) return
                ambientTier = 0
                _state.update { it.copy(isMenuOpen = true) }
                startRouteInternal("menu", BuddyPriority.MENU_GESTURE)
            }

            BuddyEvent.MenuClose -> {
                if (profile == BuddyAnimationProfile.HOME_SAFE) return
                _state.update { it.copy(isMenuOpen = false) }
                if (currentRouteName == "menu" || _state.value.clipId == "menu_hold") {
                    routeQueue.clear()
                    enqueueOrPlay("menu_exit", BuddyPriority.MENU_GESTURE)
                }
            }

            is BuddyEvent.FollowGaze -> {
                if (profile == BuddyAnimationProfile.HOME_SAFE) return
                if (!canAcceptPriority(BuddyPriority.MENU_GESTURE)) return
                val clip = if (event.direction == BuddyDirection.LEFT) "curious_left" else "curious_right"
                switchClipWithTransition(clip, BuddyPriority.MENU_GESTURE)
            }

            BuddyEvent.GreetOnce -> {
                if (profile == BuddyAnimationProfile.HOME_SAFE) return
                if (greetedInSession || !canAcceptPriority(BuddyPriority.GREETING_RESPONSE)) return
                greetedInSession = true
                switchClipWithTransition("greeting_wave", BuddyPriority.GREETING_RESPONSE)
            }

            BuddyEvent.Startle -> {
                if (profile == BuddyAnimationProfile.HOME_SAFE) return
                if (!canAcceptPriority(BuddyPriority.GREETING_RESPONSE)) return
                switchClipWithTransition("startle", BuddyPriority.GREETING_RESPONSE)
            }

            BuddyEvent.Attention -> {
                if (profile == BuddyAnimationProfile.HOME_SAFE) return
                if (!canAcceptPriority(BuddyPriority.GREETING_RESPONSE)) return
                switchClipWithTransition("attention", BuddyPriority.GREETING_RESPONSE)
            }

            BuddyEvent.HopSmall -> {
                if (profile == BuddyAnimationProfile.HOME_SAFE) return
                if (!canAcceptPriority(BuddyPriority.GREETING_RESPONSE)) return
                switchClipWithTransition("hop_small", BuddyPriority.GREETING_RESPONSE)
            }

            is BuddyEvent.AmbientTick -> {
                if (profile == BuddyAnimationProfile.HOME_SAFE) return
                if (!canAcceptPriority(BuddyPriority.AMBIENT)) return
                if (event.isUserBusyInput || _state.value.clipId != "idle") return
                val targetTier = when {
                    event.idleDurationMs >= 120_000L -> 3
                    event.idleDurationMs >= 60_000L -> 2
                    event.idleDurationMs >= 30_000L -> 1
                    else -> 0
                }
                if (targetTier > ambientTier) {
                    ambientTier = targetTier
                    when (targetTier) {
                        1 -> switchClipWithTransition("drowsy", BuddyPriority.AMBIENT)
                        2 -> startRouteInternal("relax", BuddyPriority.AMBIENT)
                        3 -> startRouteInternal("sleep", BuddyPriority.AMBIENT)
                    }
                }
            }

            BuddyEvent.WakeFromAmbient -> {
                ambientTier = 0
                if (_state.value.activePriority == BuddyPriority.AMBIENT) {
                    when (_state.value.clipId) {
                        "sleep_loop" -> {
                            routeQueue.clear()
                            routeQueue.addLast("stretch")
                            routeQueue.addLast("return_idle")
                            routeQueue.addLast("idle")
                            switchClipWithTransition("wake_up", BuddyPriority.AMBIENT)
                        }
                        "relax_loop" -> {
                            routeQueue.clear()
                            routeQueue.addLast("idle")
                            switchClipWithTransition("relax_exit", BuddyPriority.AMBIENT)
                        }
                        else -> cancelAndReturnToIdle(clearRoute = true)
                    }
                }
            }

            is BuddyEvent.AmbientInputChanged -> Unit

            is BuddyEvent.StartWalk -> {
                if (profile == BuddyAnimationProfile.HOME_SAFE) return
                if (!canAcceptPriority(BuddyPriority.AMBIENT)) return
                val route = if (event.direction == BuddyDirection.RIGHT) "walk_right" else "walk_left"
                startRouteInternal(route, BuddyPriority.AMBIENT)
            }

            is BuddyEvent.StartRun -> {
                if (profile == BuddyAnimationProfile.HOME_SAFE) return
                if (!canAcceptPriority(BuddyPriority.AMBIENT)) return
                val route = if (event.direction == BuddyDirection.RIGHT) "run_right" else "run_left"
                startRouteInternal(route, BuddyPriority.AMBIENT)
            }

            BuddyEvent.StopLocomotion -> {
                val clip = _state.value.clipId
                if (clip.startsWith("walk_loop_") || clip.startsWith("run_loop_")) {
                    // Let routeQueue advance to stop -> stand_to_sit -> idle
                    advanceRouteQueue()
                }
            }

            is BuddyEvent.SavingsReaction -> {
                val current = _state.value
                if (profile != BuddyAnimationProfile.VIRTUAL_PET ||
                    event.clipId !in setOf("jump_happy", "tap_reaction", "startle", "error") ||
                    !savingsReactionGate.accept(event.eventId, current.isVisible, current.isPaused, current.reducedMotion)) return
                if (event.clipId == "error") {
                    playPetTask(event.eventId, BuddyTaskPhase.ERROR)
                } else {
                    resetPetInteraction()
                    petAmbient.reset()
                    routeQueue.clear()
                    currentRouteName = null
                    switchClipImmediate(event.clipId, BuddyPriority.FUNCTIONAL_TASK, fxEnabled = false)
                }
            }

            is BuddyEvent.PlayDirectClip -> {
                routeQueue.clear()
                currentRouteName = null
                pendingRouteStartAfterMaster = null
                _state.update { it.copy(activeOperationId = null, activeRouteName = null) }
                switchClipWithTransition(
                    event.clipId,
                    BuddyPriority.FUNCTIONAL_TASK,
                    fxEnabled = event.fxEnabled
                )
            }

            is BuddyEvent.PlayRoute -> {
                startRouteInternal(event.routeName, BuddyPriority.FUNCTIONAL_TASK)
            }
        }
    }

    /**
     * Advances playback using a monotonic clock timestamp in nanoseconds (e.g. System.nanoTime()).
     * Never compensates background time: the first frame after resume resets the baseline.
     */
    fun onFrameTick(nowNs: Long) {
        val current = _state.value
        if (current.isPaused || !current.isVisible) {
            lastTickNs = null
            return
        }

        val prevNs = lastTickNs
        lastTickNs = nowNs
        if (prevNs == null) return

        val deltaNs = (nowNs - prevNs).coerceIn(0L, 100_000_000L) // cap single-frame delta at 100ms
        val deltaMs = deltaNs / 1_000_000f
        if (profile == BuddyAnimationProfile.VIRTUAL_PET && !petGuideOnly && current.activeOperationId == null && !current.reducedMotion && !current.isMenuOpen) {
            petAmbient.advance((nowNs - prevNs).coerceAtLeast(0L), current.clipId)
        }

        // 1. Handle single-sprite fade-through transition
        if (fadePhase != FadePhase.NONE) {
            if (current.reducedMotion) {
                fadePhase = FadePhase.NONE
                pendingClipAfterFadeOut?.let { target ->
                    switchClipImmediate(target, current.activePriority, pendingFxEnabledAfterFadeOut)
                }
                pendingClipAfterFadeOut = null
                return
            }
            fadeElapsedMs += deltaMs
            when (fadePhase) {
                FadePhase.FADING_OUT -> {
                    val outMs = catalog.defaultTransition.outMs.coerceAtLeast(1).toFloat()
                    val progress = (fadeElapsedMs / outMs).coerceIn(0f, 1f)
                    if (progress >= 1f) {
                        val target = pendingClipAfterFadeOut ?: "idle"
                        pendingClipAfterFadeOut = null
                        fadePhase = FadePhase.FADING_IN
                        fadeElapsedMs = 0f
                        switchClipImmediate(target, _state.value.activePriority, pendingFxEnabledAfterFadeOut)
                        _state.update { it.copy(fadeAlpha = 0f, isTransitioning = true) }
                    } else {
                        _state.update { it.copy(fadeAlpha = 1f - progress, isTransitioning = true) }
                    }
                }
                FadePhase.FADING_IN -> {
                    val inMs = catalog.defaultTransition.inMs.coerceAtLeast(1).toFloat()
                    val progress = (fadeElapsedMs / inMs).coerceIn(0f, 1f)
                    if (progress >= 1f) {
                        fadePhase = FadePhase.NONE
                        fadeElapsedMs = 0f
                        _state.update { it.copy(fadeAlpha = 1f, isTransitioning = false) }
                    } else {
                        _state.update { it.copy(fadeAlpha = progress, isTransitioning = true) }
                    }
                }
                FadePhase.NONE -> Unit
            }
        }

        // If reduced motion is enabled, hold static representative frame
        if (_state.value.reducedMotion) return

        val snapshot = _state.value
        val clip = catalog.resolveClip(snapshot.clipId) ?: return
        val frameCount = clip.frames.size.coerceAtLeast(1)

        clipElapsedNs += deltaNs
        fxElapsedNs += deltaNs
        // The manifest error pose loops. Show at least one complete loop before yielding to Idle.
        if (petTaskTerminal == BuddyTaskPhase.ERROR &&
            clipElapsedNs >= maxOf(1_000_000_000L, frameCount * 1_000_000_000L / clip.fps)) {
            finishPetTask()
            return
        }

        val sample = computeFrameSample(
            elapsedNs = clipElapsedNs,
            fps = clip.fps,
            frameCount = frameCount,
            mode = clip.mode,
            skipFirstFrame = skipFirstFrameOfCurrentClip
        )

        // Locomotion X update ONLY during actual locomotion phases (never during sit_to_stand / stand_to_sit / idle)
        val updatedX = if (profile == BuddyAnimationProfile.VIRTUAL_PET) snapshot.normalizedX
            else updateLocomotionX(snapshot.normalizedX, clip.id, deltaNs)
        if (dockMotion.current != null) {
            val duration = clip.frames.size * 1_000_000_000f / clip.fps
            val before = (clipElapsedNs - deltaNs).coerceAtLeast(0L)
            val end = clipElapsedNs.coerceAtMost(duration.toLong())
            dockMotion.advance((end - before).coerceAtLeast(0L) / 1_000_000_000f,
                (before / duration).coerceIn(0f,1f), (end / duration).coerceIn(0f,1f))
        }

        // Update FX frames independently
        val updatedFx = if (snapshot.fxEnabled) {
            catalog.fxForClip(clip.id).map { fxSpec ->
                val fxSample = computeFrameSample(
                    elapsedNs = fxElapsedNs,
                    fps = fxSpec.fps,
                    frameCount = fxSpec.frames.size.coerceAtLeast(1),
                    mode = fxSpec.mode
                )
                BuddyFxPlaybackState(
                    spec = fxSpec,
                    frameIndex = fxSample.frameIndex,
                    elapsedNs = fxElapsedNs
                )
            }
        } else {
            emptyList()
        }

        val frameIndex = if (petAmbient.reversed) frameCount - 1 - sample.frameIndex else sample.frameIndex
        val frameId = clip.frames.getOrNull(frameIndex) ?: catalog.masterFrameId

        _state.update { old ->
            val sameFxFrame = old.activeFx.size == updatedFx.size &&
                old.activeFx.zip(updatedFx).all { (before, after) ->
                    before.spec.id == after.spec.id && before.frameIndex == after.frameIndex
                }
            if (old.frameIndex == frameIndex && old.totalFrames == frameCount &&
                old.frameId == frameId && sameFxFrame && old.normalizedX == updatedX &&
                old.dockTravelWidths == dockMotion.offset) old
            else old.copy(
                frameIndex = frameIndex,
                totalFrames = frameCount,
                frameId = frameId,
                activeFx = updatedFx,
                normalizedX = updatedX,
                dockTravelWidths = dockMotion.offset
            )
        }

        if (profile == BuddyAnimationProfile.VIRTUAL_PET) {
            if (dockMotion.current?.loop == true && clipElapsedNs >= clip.frames.size * 1_000_000_000L / clip.fps) {
                dockMotion.leaveLoop()?.let { playDockStep(it) }
                return
            }
            val ambientStep = petAmbient.onPose(clip.id, frameId == clip.frames.firstOrNull())
            if (ambientStep != null) {
                playAmbientStep(ambientStep)
                return
            }
            if (clip.id == "pet_loop" && petReleasePending && frameId == clip.frames.firstOrNull()) {
                petReleasePending = false
                switchClipImmediate("pet_exit", BuddyPriority.MENU_GESTURE, fxEnabled = false, skipFirstFrame = true)
                return
            }
            if (clip.id == "idle" && frameId == catalog.masterFrameId) {
                queuedPetReaction?.let {
                    queuedPetReaction = null
                    playPetReaction(it)
                    return
                }
            }
            if (clip.id == "idle" && frameId == catalog.masterFrameId && !petInputActive) {
                pendingDockRequest?.let { request ->
                    pendingDockRequest = null
                    dockMotion.start(request.run, request.direction)?.let { step ->
                        playDockStep(step)
                        return
                    }
                }
            }
            dockMotion.auto(deltaNs, clip.id == "idle" && frameId == catalog.masterFrameId,
                !snapshot.isMenuOpen && !petInputActive && petAmbient.canStroll && (clip.id == "idle" || clip.id == "blink"))?.let {
                playDockStep(it)
                return
            }
        }

        // Master-phase triggers when in idle
        if (clip.id == "idle" && sample.frameIndex == 0) {
            val pendingRoute = pendingRouteStartAfterMaster
            if (pendingRoute != null) {
                pendingRouteStartAfterMaster = null
                executeRouteNow(pendingRoute, snapshot.activePriority)
                return
            }
            idleMasterAccumulatedMs += (deltaNs / 1_000_000L)
            if (snapshot.activePriority == BuddyPriority.AMBIENT && idleMasterAccumulatedMs >= nextBlinkDelayMs) {
                idleMasterAccumulatedMs = 0L
                nextBlinkDelayMs = randomBlinkDelayMs()
                switchClipImmediate("blink", BuddyPriority.AMBIENT, fxEnabled = false)
                return
            }
        } else if (clip.id == "idle") {
            idleMasterAccumulatedMs += (deltaNs / 1_000_000L)
        }

        // Handle one-shot completion exactly once per generation
        if (clip.mode == BuddyClipMode.ONE_SHOT && sample.completed &&
            oneShotCompletionFiredForGen != snapshot.playbackGeneration
        ) {
            oneShotCompletionFiredForGen = snapshot.playbackGeneration
            onOneShotCompleted(snapshot.clipId)
        }
    }

    private fun onOneShotCompleted(completedClipId: String) {
        if (profile == BuddyAnimationProfile.VIRTUAL_PET && state.value.activeOperationId != null) {
            if (petTaskTerminal != null) finishPetTask()
            return
        }
        if (dockMotion.current != null) {
            dockMotion.next()?.let { playDockStep(it); return }
        }
        if (profile == BuddyAnimationProfile.VIRTUAL_PET) {
            petAmbient.onClipEnd()?.let {
                playAmbientStep(it)
                return
            }
        }
        if (routeQueue.isNotEmpty()) {
            val nextClip = routeQueue.removeFirst()
            val join = currentRouteName?.let { r ->
                catalog.findRouteJoin(r, completedClipId, nextClip)
            }
            val sharedPetPose = profile == BuddyAnimationProfile.VIRTUAL_PET &&
                catalog.resolveClip(completedClipId)?.frames?.lastOrNull() == catalog.resolveClip(nextClip)?.frames?.firstOrNull()
            val skipFirst = (sharedPetPose || (join != null && join.exact &&
                join.policy == "skip_shared_entry_on_next_clip")) &&
                (catalog.resolveClip(nextClip)?.frames?.size ?: 0) > 1
            switchClipImmediate(
                clipIdOrAlias = nextClip,
                priority = _state.value.activePriority,
                fxEnabled = _state.value.fxEnabled,
                skipFirstFrame = skipFirst
            )
            return
        }

        // If a functional one-shot (like jump_happy) or blink completed, return to idle
        currentRouteName = null
        _state.update {
            it.copy(
                activeOperationId = null,
                activePriority = BuddyPriority.AMBIENT,
                activeRouteName = null
            )
        }
        if (profile == BuddyAnimationProfile.VIRTUAL_PET && completedClipId == "pet_exit") {
            petReleasePending = false
        }
        // Blink starts and ends on Master V2 phase: join directly without fade-through
        if (completedClipId == "blink" || profile != BuddyAnimationProfile.FULL) {
            switchClipImmediate("idle", BuddyPriority.AMBIENT, fxEnabled = profile == BuddyAnimationProfile.FULL)
        } else {
            switchClipWithTransition("idle", BuddyPriority.AMBIENT)
        }
    }

    private fun handlePetEvent(event: BuddyEvent): Boolean {
        if ((petGuideOnly || state.value.activeOperationId != null) && when (event) {
                is BuddyEvent.VisibilityChanged, is BuddyEvent.SessionChanged,
                is BuddyEvent.ScreenRouteChanged, is BuddyEvent.ReducedMotionChanged,
                is BuddyEvent.AppLifecycleChanged -> false
                else -> true
            }) return true
        when (event) {
            is BuddyEvent.VisibilityChanged -> {
                if (!event.visible) suspendPetInteraction()
                return false
            }
            is BuddyEvent.SessionChanged, is BuddyEvent.ScreenRouteChanged -> {
                if (event is BuddyEvent.SessionChanged && event.sessionId == state.value.activeSessionId) return true
                if (state.value.activeOperationId != null) finishPetTask()
                petAmbient.reset()
                resetPetInteraction()
                return false
            }
            is BuddyEvent.ReducedMotionChanged -> {
                if (event.enabled) {
                    petAmbient.reset()
                    if (petTaskTerminal != null) finishPetTask()
                    if (state.value.activeOperationId == null) resetPetInteraction()
                }
                return false
            }
            is BuddyEvent.AppLifecycleChanged -> {
                if (!event.isResumed) suspendPetInteraction()
                return false
            }
            is BuddyEvent.AmbientInputChanged -> {
                petAmbient.inputChanged(event.active)
                petInputActive = event.active
                if (event.active) {
                    pendingDockRequest = null
                    dockMotion.interact()
                }
                return true
            }
            BuddyEvent.WakeFromAmbient -> {
                petAmbient.wake()
                dockMotion.interact()
                return true
            }
            BuddyEvent.MenuOpen -> {
                val current = _state.value
                if (!current.isVisible || current.isPaused || current.isMenuOpen) return true
                pendingDockRequest = null
                dockMotion.interact()
                petAmbient.wake()
                _state.update { it.copy(isMenuOpen = true) }
                if (!current.reducedMotion) {
                    if (current.clipId == "idle" && current.frameId == catalog.masterFrameId) {
                        playPetReaction("menu_enter")
                    } else {
                        queuedPetReaction = "menu_enter"
                    }
                }
                return true
            }
            BuddyEvent.MenuClose -> {
                _state.update { it.copy(isMenuOpen = false) }
                if (queuedPetReaction == "menu_enter") queuedPetReaction = null
                when (_state.value.clipId) {
                    "menu_enter" -> {
                        routeQueue.clear()
                        routeQueue.addLast("menu_exit")
                    }
                    "menu_hold" -> switchClipImmediate("menu_exit", BuddyPriority.MENU_GESTURE, fxEnabled = false)
                }
                return true
            }
            is BuddyEvent.StartWalk, is BuddyEvent.StartRun -> {
                val current = _state.value
                if (current.isVisible && !current.isPaused && !current.reducedMotion && !petInputActive &&
                    dockMotion.lane != null && dockMotion.current == null &&
                    (current.clipId == "idle" || current.clipId == "blink")) {
                    val direction = (event as? BuddyEvent.StartWalk)?.direction ?: (event as BuddyEvent.StartRun).direction
                    if (current.clipId == "idle" && current.frameId == catalog.masterFrameId) {
                        dockMotion.start(event is BuddyEvent.StartRun, direction)?.let(::playDockStep)
                    } else {
                        pendingDockRequest = DockRequest(event is BuddyEvent.StartRun, direction)
                    }
                }
                return true
            }
            BuddyEvent.StopLocomotion -> {
                pendingDockRequest = null
                dockMotion.stop()
                return true
            }
            BuddyEvent.PetEnd -> {
                when (_state.value.clipId) {
                    "pet_enter" -> {
                        routeQueue.clear()
                        routeQueue.addLast("pet_exit")
                    }
                    "pet_loop" -> petReleasePending = true
                }
                if (queuedPetReaction == "pet_enter") queuedPetReaction = null
                return true
            }
            else -> Unit
        }

        val clip = when (event) {
            BuddyEvent.Tap -> "tap_reaction"
            BuddyEvent.PetStart -> "pet_enter"
            BuddyEvent.Happy -> "jump_happy"
            BuddyEvent.Startle -> "startle"
            is BuddyEvent.FollowGaze -> if (event.direction == BuddyDirection.LEFT) "curious_left" else "curious_right"
            else -> return true
        }
        val current = _state.value
        if (!current.isVisible || current.isPaused || current.reducedMotion || current.isMenuOpen) return true
        petAmbient.wake()
        dockMotion.interact()
        if ((current.clipId == "idle" && current.frameId == catalog.masterFrameId) ||
            (event == BuddyEvent.PetStart && current.clipId in setOf("idle", "blink"))) {
            playPetReaction(clip)
        } else if (clip != current.clipId) {
            queuedPetReaction = clip
        }
        return true
    }

    private fun playPetReaction(clip: String) {
        routeQueue.clear()
        currentRouteName = when (clip) {
            "pet_enter" -> "pet"
            "menu_enter" -> "menu"
            else -> null
        }
        when (clip) {
            "pet_enter" -> routeQueue.addLast("pet_loop")
            "menu_enter" -> routeQueue.addLast("menu_hold")
        }
        switchClipImmediate(clip, BuddyPriority.MENU_GESTURE, fxEnabled = false, skipFirstFrame = true)
    }

    private fun playAmbientStep(step: BuddyPetAmbient.Step) {
        switchClipImmediate(step.clip, BuddyPriority.AMBIENT, fxEnabled = false, reverse = step.reverse)
    }

    private fun suspendPetInteraction() {
        petAmbient.releaseInput()
        petInputActive = false
        val cancelled = dockMotion.cancel()
        if (cancelled || _state.value.activePriority == BuddyPriority.MENU_GESTURE) resetPetInteraction()
        queuedPetReaction = null
    }

    private fun resetPetInteraction() {
        dockMotion.cancel()
        _state.update { it.copy(isMenuOpen = false) }
        pendingDockRequest = null
        queuedPetReaction = null
        petReleasePending = false
        routeQueue.clear()
        currentRouteName = null
        if (_state.value.clipId != "idle") switchClipImmediate("idle", BuddyPriority.AMBIENT, fxEnabled = false)
    }

    private fun advanceRouteQueue() {
        if (routeQueue.isNotEmpty()) {
            val currentClip = _state.value.clipId
            val nextClip = routeQueue.removeFirst()
            val join = currentRouteName?.let { r -> catalog.findRouteJoin(r, currentClip, nextClip) }
            val skipFirst = join != null && join.exact &&
                join.policy == "skip_shared_entry_on_next_clip" &&
                (catalog.resolveClip(nextClip)?.frames?.size ?: 0) > 1
            switchClipImmediate(nextClip, _state.value.activePriority, _state.value.fxEnabled, skipFirst)
        }
    }

    private fun handleFunctionalEvent(
        operationId: String,
        sessionId: String,
        clipId: String
    ) {
        if (profile == BuddyAnimationProfile.HOME_SAFE) return
        if (!isSessionValid(sessionId)) return
        if (!canAcceptPriority(BuddyPriority.FUNCTIONAL_TASK)) return
        routeQueue.clear()
        currentRouteName = null
        pendingRouteStartAfterMaster = null
        _state.update {
            it.copy(
                activeOperationId = operationId,
                activePriority = BuddyPriority.FUNCTIONAL_TASK,
                activeRouteName = null
            )
        }
        switchClipWithTransition(clipId, BuddyPriority.FUNCTIONAL_TASK, fxEnabled = true)
    }

    private fun startRouteInternal(routeName: String, priority: BuddyPriority) {
        val steps = catalog.routes[routeName] ?: return
        if (steps.isEmpty()) return

        // If currently in idle and not at master phase, wait for master phase for ambient routes
        val current = _state.value
        val join = catalog.findRouteJoin(routeName, "idle", steps.drop(1).firstOrNull() ?: steps.first())
        if (priority == BuddyPriority.AMBIENT && current.clipId == "idle" &&
            join != null && current.frameIndex != join.exitFrameIndex
        ) {
            pendingRouteStartAfterMaster = routeName
            return
        }
        executeRouteNow(routeName, priority)
    }

    private fun executeRouteNow(routeName: String, priority: BuddyPriority) {
        val steps = catalog.routes[routeName] ?: return
        if (steps.isEmpty()) return
        currentRouteName = routeName
        routeQueue.clear()

        val first = steps.first()
        val remaining = if (first == _state.value.clipId && steps.size > 1) {
            steps.drop(1)
        } else {
            steps
        }
        if (remaining.isEmpty()) return
        val head = remaining.first()
        remaining.drop(1).forEach { routeQueue.addLast(it) }

        val join = catalog.findRouteJoin(routeName, _state.value.clipId, head)
        val skipFirst = join != null && join.exact &&
            join.policy == "skip_shared_entry_on_next_clip" &&
            (catalog.resolveClip(head)?.frames?.size ?: 0) > 1

        _state.update { it.copy(activeRouteName = routeName) }
        switchClipImmediate(head, priority, fxEnabled = true, skipFirstFrame = skipFirst)
    }

    private fun enqueueOrPlay(clipId: String, priority: BuddyPriority) {
        routeQueue.clear()
        routeQueue.addLast("idle")
        switchClipImmediate(clipId, priority, fxEnabled = true)
    }

    private fun cancelAndReturnToIdle(clearRoute: Boolean) {
        if (clearRoute) {
            routeQueue.clear()
            currentRouteName = null
            pendingRouteStartAfterMaster = null
        }
        _state.update {
            it.copy(
                activeOperationId = null,
                activePriority = BuddyPriority.AMBIENT,
                activeRouteName = null,
                isMenuOpen = false
            )
        }
        switchClipWithTransition("idle", BuddyPriority.AMBIENT)
    }

    private fun switchClipWithTransition(
        clipIdOrAlias: String,
        priority: BuddyPriority,
        fxEnabled: Boolean = true
    ) {
        val resolvedId = catalog.resolveClipId(clipIdOrAlias)
        val current = _state.value
        if (current.clipId == resolvedId && fadePhase == FadePhase.NONE) {
            _state.update { it.copy(activePriority = priority, fxEnabled = fxEnabled) }
            return
        }
        if (current.reducedMotion || current.isPaused) {
            switchClipImmediate(resolvedId, priority, fxEnabled)
            return
        }
        fadePhase = FadePhase.FADING_OUT
        fadeElapsedMs = 0f
        pendingClipAfterFadeOut = resolvedId
        pendingFxEnabledAfterFadeOut = fxEnabled
        _state.update {
            it.copy(
                activePriority = priority,
                isTransitioning = true
            )
        }
    }

    private fun switchClipImmediate(
        clipIdOrAlias: String,
        priority: BuddyPriority,
        fxEnabled: Boolean = true,
        skipFirstFrame: Boolean = false,
        reverse: Boolean = false
    ) {
        val clip = catalog.resolveClip(clipIdOrAlias) ?: return
        clipElapsedNs = 0L
        fxElapsedNs = 0L
        skipFirstFrameOfCurrentClip = skipFirstFrame
        val initialIndex = when {
            reverse -> clip.frames.lastIndex.coerceAtLeast(0)
            skipFirstFrame && clip.frames.size > 1 -> 1
            else -> 0
        }
        val initialFrameId = clip.frames.getOrNull(initialIndex) ?: catalog.masterFrameId
        val nextGen = _state.value.playbackGeneration + 1L
        val fxStates = if (fxEnabled) {
            catalog.fxForClip(clip.id).map { fxSpec ->
                BuddyFxPlaybackState(spec = fxSpec, frameIndex = 0, elapsedNs = 0L)
            }
        } else {
            emptyList()
        }

        _state.update {
            it.copy(
                clipId = clip.id,
                frameIndex = initialIndex,
                totalFrames = clip.frames.size.coerceAtLeast(1),
                frameId = initialFrameId,
                fps = clip.fps,
                mode = clip.mode,
                activeFx = fxStates,
                fxEnabled = fxEnabled,
                playbackGeneration = nextGen,
                activePriority = priority
            )
        }
    }

    private fun updateLocomotionX(currentX: Float, clipId: String, deltaNs: Long): Float {
        val dtSec = deltaNs / 1_000_000_000f
        val velocity = when (clipId) {
            "walk_start_right", "walk_loop_right", "walk_stop_right" ->
                catalog.locomotion.walkDisplayWidthsPerSec
            "walk_start_left", "walk_loop_left", "walk_stop_left" ->
                -catalog.locomotion.walkDisplayWidthsPerSec
            "run_start_right", "run_loop_right", "run_stop_right" ->
                catalog.locomotion.runDisplayWidthsPerSec
            "run_start_left", "run_loop_left", "run_stop_left" ->
                -catalog.locomotion.runDisplayWidthsPerSec
            else -> 0f
        }
        if (velocity == 0f) return currentX
        return (currentX + velocity * dtSec).coerceIn(0.08f, 0.92f)
    }

    private fun isSessionValid(sessionId: String): Boolean {
        val currentSession = _state.value.activeSessionId ?: return true
        return currentSession == sessionId
    }

    private fun canAcceptPriority(incoming: BuddyPriority): Boolean {
        val current = _state.value
        if (!current.isVisible || current.isPaused) return false
        return incoming.rank >= current.activePriority.rank
    }

    private fun randomBlinkDelayMs(): Long = random.nextLong(3_000L, 6_001L)

    companion object {
        fun computeFrameSample(
            elapsedNs: Long,
            fps: Int,
            frameCount: Int,
            mode: BuddyClipMode,
            skipFirstFrame: Boolean = false
        ): BuddyFrameSample {
            val safeCount = frameCount.coerceAtLeast(1)
            val effectiveFps = fps.coerceAtLeast(1)
            val startOffset = if (skipFirstFrame && safeCount > 1) 1 else 0
            val rawTick = floor(elapsedNs.coerceAtLeast(0L).toDouble() * effectiveFps / 1_000_000_000.0).toInt()
            return when (mode) {
                BuddyClipMode.LOOP -> {
                    val idx = (rawTick + startOffset) % safeCount
                    BuddyFrameSample(frameIndex = idx, completed = false)
                }
                BuddyClipMode.ONE_SHOT -> {
                    val shifted = rawTick + startOffset
                    val idx = shifted.coerceIn(0, safeCount - 1)
                    val completed = shifted >= safeCount
                    BuddyFrameSample(frameIndex = idx, completed = completed)
                }
            }
        }

        private fun initialState(catalog: BuddyAnimationCatalog): BuddyPlaybackState {
            val idle = catalog.resolveClip("idle")
            return BuddyPlaybackState(
                clipId = idle?.id ?: "idle",
                frameIndex = 0,
                totalFrames = idle?.frames?.size?.coerceAtLeast(1) ?: 1,
                frameId = idle?.frames?.firstOrNull() ?: catalog.masterFrameId,
                fps = idle?.fps ?: 12,
                mode = idle?.mode ?: BuddyClipMode.LOOP
            )
        }
    }
}
