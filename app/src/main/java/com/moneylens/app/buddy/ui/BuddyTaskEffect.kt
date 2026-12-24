package com.moneylens.app.buddy.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import com.moneylens.app.buddy.BuddyStateController
import com.moneylens.app.buddy.BuddyTaskPhase
import java.util.UUID

internal enum class BuddyTaskScreen {
    CAMERA, REVIEW, CONFIRM, FORM, ANALYTICS, CHAT, TRANSLATE;

    companion object {
        fun forRoute(route: String?): BuddyTaskScreen? = when (route?.substringBefore('?')?.substringBefore('/')) {
            "camera" -> CAMERA
            "receipt_review" -> REVIEW
            "ai_confirmation" -> CONFIRM
            "transaction_add", "transaction_edit", "remote_transaction_add", "remote_transaction_edit" -> FORM
            "analytics" -> ANALYTICS
            "buddy_chat" -> CHAT
            "buddy_translate" -> TRANSLATE
            else -> null
        }
    }
}

internal data class BuddyTaskContext(
    val controller: BuddyStateController,
    val sessionId: String?,
    val screen: BuddyTaskScreen?
)

internal val LocalBuddyTaskContext = compositionLocalOf<BuddyTaskContext?> { null }

internal class BuddyTaskScope(private val context: BuddyTaskContext) {
    private var operationId: String? = null
    private var previous: BuddyTaskPhase? = null
    private var disposed = false

    fun show(phase: BuddyTaskPhase?) {
        if (disposed || phase == previous) return
        val id = operationId
        when {
            phase == null -> {
                if (id != null) context.controller.updatePetTask(id, context.sessionId, null)
            }
            id == null || previous == null || previous == BuddyTaskPhase.ERROR -> {
                operationId = UUID.randomUUID().toString().also {
                    context.controller.startPetTask(it, context.sessionId, phase)
                }
            }
            else -> context.controller.updatePetTask(id, context.sessionId, phase)
        }
        previous = phase
    }

    fun saved(transactionKey: String? = null) {
        if (disposed) return
        val id = operationId ?: return
        context.controller.confirmPetSave(id, context.sessionId, transactionKey ?: id)
    }

    fun dispose() {
        disposed = true
        operationId?.let { context.controller.cancelPetTask(it, context.sessionId) }
    }
}

@Composable
internal fun rememberBuddyTask(screen: BuddyTaskScreen): BuddyTaskScope? {
    val context = LocalBuddyTaskContext.current?.takeIf { it.screen == screen } ?: return null
    val scope = remember(context) { BuddyTaskScope(context) }
    DisposableEffect(scope) { onDispose { scope.dispose() } }
    return scope
}

@Composable
internal fun BuddyTaskEffect(screen: BuddyTaskScreen, phase: BuddyTaskPhase?) {
    val task = rememberBuddyTask(screen)
    SideEffect { task?.show(phase) }
}
