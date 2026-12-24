package com.moneylens.app.buddy

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList

/**
 * Single process-scoped holder for Buddy V2 runtime engine so recompositions on HOME
 * never allocate duplicate caches, clocks, or state controllers.
 */
internal class BuddyChatHistory(
    val offlineTurns: SnapshotStateList<BuddyChatTurn> = mutableStateListOf(),
    val onlineTurns: SnapshotStateList<BuddyChatTurn> = mutableStateListOf()
)

class BuddyRuntimeHolder private constructor(appContext: Context) {
    private var chatLoginId: Long? = null
    private var chatSessionBound = false
    private var chatHistory = BuddyChatHistory()

    @Synchronized
    internal fun chatHistoryFor(loginId: Long?): BuddyChatHistory {
        if (!chatSessionBound || chatLoginId != loginId) {
            chatLoginId = loginId
            chatSessionBound = true
            chatHistory = BuddyChatHistory()
        }
        return chatHistory
    }
    val catalog: BuddyAnimationCatalog = BuddyAnimationCatalog.fromAssets(appContext.assets)
    val repository: BuddyFrameRepository = BuddyFrameRepository(appContext.assets, catalog)
    val homeController: BuddyStateController = BuddyStateController(
        catalog = catalog,
        profile = BuddyAnimationProfile.VIRTUAL_PET
    )

    companion object {
        @Volatile
        private var instance: BuddyRuntimeHolder? = null

        fun getInstance(context: Context): BuddyRuntimeHolder {
            return instance ?: synchronized(this) {
                instance ?: BuddyRuntimeHolder(context.applicationContext).also { instance = it }
            }
        }
    }
}
