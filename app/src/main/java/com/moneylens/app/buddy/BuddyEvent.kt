package com.moneylens.app.buddy

enum class BuddyQuickAction(val label: String) {
    CHAT_AI("Chat AI"),
    ADD_TRANSACTION("Thêm giao dịch"),
    SCAN_RECEIPT("Quét hóa đơn"),
    SAVINGS_GOALS("Mục tiêu tiết kiệm")
}

enum class BuddyDirection {
    LEFT,
    RIGHT
}

enum class BuddyPriority(val rank: Int) {
    AMBIENT(0),
    GREETING_RESPONSE(1),
    MENU_GESTURE(2),
    FUNCTIONAL_TASK(3),
    ROUTE_TEARDOWN(4),
    APP_INACTIVE(5)
}

sealed interface BuddyEvent {
    // Lifecycle & settings
    data class AppLifecycleChanged(val isResumed: Boolean) : BuddyEvent
    data class VisibilityChanged(val visible: Boolean) : BuddyEvent
    data class ReducedMotionChanged(val enabled: Boolean) : BuddyEvent
    data class VoiceEnabledChanged(val enabled: Boolean) : BuddyEvent
    data class ScreenRouteChanged(val routeKey: String, val isTeardown: Boolean = false) : BuddyEvent
    data class SessionChanged(val sessionId: String?) : BuddyEvent
    data class SavingsReaction(val eventId: String, val clipId: String) : BuddyEvent

    // Functional events (correlated by operationId + sessionId)
    data class ReceiptOcrStarted(val operationId: String, val sessionId: String) : BuddyEvent
    data class ProductRecognitionStarted(val operationId: String, val sessionId: String) : BuddyEvent
    data class RequestPending(val operationId: String, val sessionId: String) : BuddyEvent
    data class UserIdleThought(val operationId: String, val sessionId: String) : BuddyEvent
    data class AiAnalysisStarted(val operationId: String, val sessionId: String) : BuddyEvent
    data class VoiceListeningActive(
        val operationId: String,
        val sessionId: String,
        val hasMicPermission: Boolean
    ) : BuddyEvent
    data class AssistantAnswerVisible(val operationId: String, val sessionId: String) : BuddyEvent
    data class TransactionFormOpen(val operationId: String, val sessionId: String) : BuddyEvent
    data class TranslationOpen(val operationId: String, val sessionId: String) : BuddyEvent
    data class AnalyticsOpen(val operationId: String, val sessionId: String) : BuddyEvent
    data class BudgetHint(val operationId: String, val sessionId: String) : BuddyEvent
    data class TransactionSavedConfirmed(val operationId: String, val sessionId: String) : BuddyEvent
    data class RequestFailed(val operationId: String, val sessionId: String) : BuddyEvent
    data class OnboardingStepActive(val operationId: String, val sessionId: String) : BuddyEvent
    data class CancelOperation(val operationId: String, val sessionId: String) : BuddyEvent

    // User interactions & gestures
    data object Tap : BuddyEvent
    data object Happy : BuddyEvent
    data object PetStart : BuddyEvent
    data object PetEnd : BuddyEvent
    data object MenuOpen : BuddyEvent
    data object MenuClose : BuddyEvent
    data class FollowGaze(val direction: BuddyDirection) : BuddyEvent
    data object GreetOnce : BuddyEvent
    data object Startle : BuddyEvent
    data object Attention : BuddyEvent
    data object HopSmall : BuddyEvent

    // Ambient & locomotion
    data class AmbientTick(val idleDurationMs: Long, val isUserBusyInput: Boolean) : BuddyEvent
    data class StartWalk(val direction: BuddyDirection) : BuddyEvent
    data class StartRun(val direction: BuddyDirection) : BuddyEvent
    data object StopLocomotion : BuddyEvent
    data object WakeFromAmbient : BuddyEvent
    data class AmbientInputChanged(val active: Boolean) : BuddyEvent

    // Debug / Lab direct clip or route trigger
    data class PlayDirectClip(val clipId: String, val fxEnabled: Boolean = true) : BuddyEvent
    data class PlayRoute(val routeName: String) : BuddyEvent
}
