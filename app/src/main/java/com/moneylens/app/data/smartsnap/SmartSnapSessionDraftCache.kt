package com.moneylens.app.data.smartsnap

import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory handoff cache between Camera -> Review -> Confirmation for active drafts
 * before or alongside persistent [SnapInboxStore]. Strictly keyed by (accountKey, draftUuid).
 */
object SmartSnapSessionDraftCache {
    private val cache = ConcurrentHashMap<String, SnapDraftResult>()

    private fun key(accountKey: String, draftUuid: String): String = "$accountKey::$draftUuid"

    fun put(draft: SnapDraftResult) {
        cache[key(draft.accountKey, draft.draftUuid)] = draft
    }

    fun get(accountKey: String, draftUuid: String): SnapDraftResult? =
        cache[key(accountKey, draftUuid)]

    fun remove(accountKey: String, draftUuid: String) {
        cache.remove(key(accountKey, draftUuid))
    }

    fun clearAll() {
        cache.clear()
    }
}
