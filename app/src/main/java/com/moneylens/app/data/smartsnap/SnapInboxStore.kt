package com.moneylens.app.data.smartsnap

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.moneylens.app.data.auth.AuthSessionSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Persistent local draft storage for Smart Snap Inbox.
 * - Uses atomic temp-file write + rename inside app-private filesDir (`smart_snap/drafts_v1.json`).
 * - Strictly isolates drafts per [accountKey] ("local" vs "user_<id>").
 * - Never writes unconfirmed drafts into TransactionStore or FinanceStore.
 * - Never auto-submits drafts in background when network reconnects.
 */
class SnapInboxStore internal constructor(
    private val storeFile: File,
    private val mediaFilesDir: File
) {
    constructor(context: Context) : this(
        storeFile = File(SmartSnapPrivacyStorage.rootDir(context.filesDir), "drafts_v1.json"),
        mediaFilesDir = context.filesDir
    )

    private val mutex = Mutex()
    private val gson = Gson()
    private val listType = object : TypeToken<List<SnapDraftResult>>() {}.type

    suspend fun getDraftsForAccount(accountKey: String): List<SnapDraftResult> = mutex.withLock {
        withContext(Dispatchers.IO) {
            readAllLocked()
                .filter { it.accountKey == accountKey }
                .sortedByDescending { it.updatedAtMillis }
        }
    }

    suspend fun getDraft(accountKey: String, draftUuid: String): SnapDraftResult? = mutex.withLock {
        withContext(Dispatchers.IO) {
            readAllLocked().firstOrNull { it.accountKey == accountKey && it.draftUuid == draftUuid }
        }
    }

    suspend fun saveOrUpdateDraft(draft: SnapDraftResult): SnapDraftResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            val all = readAllLocked().toMutableList()
            val updatedDraft = draft.copy(
                updatedAtMillis = System.currentTimeMillis()
            )
            val existingIdx = all.indexOfFirst { it.draftUuid == draft.draftUuid }
            if (existingIdx >= 0) {
                // Prevent cross-account overwrite of an existing draft UUID
                if (all[existingIdx].accountKey != draft.accountKey) {
                    throw IllegalStateException("Draft ownership mismatch")
                }
                all[existingIdx] = updatedDraft
            } else {
                all.add(updatedDraft)
            }
            writeAllLocked(all)
            updatedDraft
        }.also {
            SnapInboxEvents.notifyChanged()
        }
    }

    suspend fun deleteDraft(accountKey: String, draftUuid: String): Boolean = mutex.withLock {
        val removed = withContext(Dispatchers.IO) {
            val all = readAllLocked()
            val filtered = all.filterNot { it.accountKey == accountKey && it.draftUuid == draftUuid }
            if (filtered.size == all.size) return@withContext false
            writeAllLocked(filtered)
            SmartSnapPrivacyStorage.deleteDraftMedia(mediaFilesDir, accountKey, draftUuid)
            true
        }
        if (removed) SnapInboxEvents.notifyChanged()
        removed
    }

    suspend fun countForAccount(accountKey: String): Int = mutex.withLock {
        withContext(Dispatchers.IO) {
            readAllLocked().count { it.accountKey == accountKey }
        }
    }

    suspend fun clearInMemoryViewOnLogout() {
        SnapInboxEvents.notifyChanged()
    }

    private fun readAllLocked(): List<SnapDraftResult> {
        if (!storeFile.exists() || storeFile.length() == 0L) return emptyList()
        return runCatching {
            val raw = storeFile.readText(Charsets.UTF_8)
            if (raw.isBlank()) emptyList()
            else gson.fromJson<List<SnapDraftResult>>(raw, listType).orEmpty()
                .filter { it.draftUuid.isNotBlank() && it.accountKey.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    private fun writeAllLocked(items: List<SnapDraftResult>) {
        storeFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val tempFile = File(storeFile.parentFile, "${storeFile.name}.tmp")
        val json = gson.toJson(items)
        FileOutputStream(tempFile).use { out ->
            out.write(json.toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        if (storeFile.exists()) storeFile.delete()
        check(tempFile.renameTo(storeFile)) { "Không thể lưu danh sách Snap Inbox." }
    }
}

object SnapInboxEvents {
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun notifyChanged() {
        _revision.value = _revision.value + 1L
    }

    fun activeAccountKey(session: AuthSessionSnapshot?): String =
        SnapDraftResult.resolveAccountKey(session)
}
