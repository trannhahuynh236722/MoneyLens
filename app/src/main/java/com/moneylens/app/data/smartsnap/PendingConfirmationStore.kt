package com.moneylens.app.data.smartsnap

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.moneylens.app.data.remote.smartsnap.ConfirmScanTransactionRequestDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.math.RoundingMode
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

enum class ConfirmationLifecycleState {
    DEFINITELY_NOT_SENT,
    CONFIRMING,
    OUTCOME_UNKNOWN,
    MEDIA_FINALIZATION_PENDING,
    CONFIRMED,
    DEFINITELY_REJECTED
}

data class PendingConfirmationRecord(
    val accountKey: String,
    val userId: String,
    val draftUuid: String,
    val idempotencyKey: String,
    val canonicalPayload: ConfirmScanTransactionRequestDto,
    val payloadFingerprint: String,
    val state: ConfirmationLifecycleState,
    val confirmedTransactionId: Long? = null,
    val confirmedSnapId: Long? = null,
    val lastErrorCode: String? = null,
    val lastErrorMessage: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    fun normalized(): PendingConfirmationRecord = copy(
        canonicalPayload = canonicalPayload.copy(
            amount = canonicalPayload.amount.setScale(2, RoundingMode.UNNECESSARY)
        )
    )
}

/**
 * Matches backend [SmartSnapScanTransactionFingerprint] byte-for-byte with
 * `"smart-snap-confirm-tx-v1"` framing and 4-byte big-endian length prefixes.
 */
object SmartSnapConfirmPayloadFingerprint {
    private val VERSION_PREFIX = "smart-snap-confirm-tx-v1".toByteArray(Charsets.UTF_8)

    fun compute(
        userId: String,
        request: ConfirmScanTransactionRequestDto
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val normalizedUserId = userId.trim()
        require(normalizedUserId.isNotEmpty()) { "userId must not be blank" }

        updateField(digest, VERSION_PREFIX)
        updateField(digest, normalizedUserId.toByteArray(Charsets.UTF_8))
        updateField(digest, request.clientUuid.toByteArray(Charsets.US_ASCII))
        updateOptionalField(digest, request.snapId?.toString())
        updateField(digest, request.sourceType.toByteArray(Charsets.US_ASCII))
        updateField(digest, "EXPENSE".toByteArray(Charsets.US_ASCII))
        updateField(digest, request.title.toByteArray(Charsets.UTF_8))
        updateField(
            digest,
            request.amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString().toByteArray(Charsets.US_ASCII)
        )
        updateField(digest, request.transactionDate.toByteArray(Charsets.US_ASCII))
        updateField(digest, request.categoryId.toString().toByteArray(Charsets.US_ASCII))
        updateOptionalField(digest, request.walletId?.toString())
        updateOptionalField(digest, request.merchantName)
        updateOptionalField(digest, request.note)

        val legacy = digest.digest().toHex()
        val items = request.items.orEmpty()
        val breakdown = request.receiptBreakdown
        if (items.isEmpty() && breakdown == null) return legacy

        updateOptionalField(digest, "smart-snap-confirm-tx-v2")
        updateOptionalField(digest, legacy)
        updateOptionalField(digest, items.size.toString())
        items.forEach { item ->
            updateOptionalField(digest, item.itemName.trim())
            updateOptionalField(digest, item.unit?.trim())
            updateOptionalField(digest, item.quantity?.setScale(3)?.toPlainString())
            updateOptionalField(digest, item.unitPrice?.setScale(2)?.toPlainString())
            val total = if (item.quantity != null && item.unitPrice != null) {
                item.quantity.multiply(item.unitPrice).setScale(2, RoundingMode.HALF_UP)
                    .subtract(item.discountAmount ?: java.math.BigDecimal.ZERO)
            } else item.lineTotal
            updateOptionalField(digest, total?.setScale(2)?.toPlainString())
            updateOptionalField(digest, item.discountAmount?.setScale(2)?.toPlainString())
        }
        updateOptionalField(digest, breakdown?.vatMode)
        if (breakdown != null) {
            updateOptionalField(digest, breakdown.subtotalAmount?.setScale(2)?.toPlainString())
            updateOptionalField(digest, breakdown.discountAmount?.setScale(2)?.toPlainString())
            updateOptionalField(digest, breakdown.taxAmount?.setScale(2)?.toPlainString())
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex(): String =
        joinToString("") { byte ->
            val v = byte.toInt() and 0xFF
            Character.forDigit(v ushr 4, 16).toString() + Character.forDigit(v and 0x0F, 16)
        }
    private fun updateOptionalField(digest: MessageDigest, value: String?) {
        if (value == null) {
            digest.update(0.toByte())
        } else {
            digest.update(1.toByte())
            updateField(digest, value.toByteArray(Charsets.UTF_8))
        }
    }

    private fun updateField(digest: MessageDigest, bytes: ByteArray) {
        digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
        digest.update(bytes)
    }
}

/**
 * Durable confirmation journal inside `filesDir/smart_snap/pending_confirmations_v1.json`.
 * - Atomic temp write + fsync + rename before dispatching any network POST.
 * - Reconciles stuck `CONFIRMING` records not in [activeInFlightUuids] to `OUTCOME_UNKNOWN`
 *   on startup/read so process death never leaves ambiguous records unlocked.
 */
class PendingConfirmationStore internal constructor(
    private val storeFile: File
) {
    constructor(context: Context) : this(
        storeFile = File(SmartSnapPrivacyStorage.rootDir(context.applicationContext.filesDir), FILE_NAME)
    )

    private val gson = Gson()
    private val listType = object : TypeToken<List<PendingConfirmationRecord>>() {}.type
    private val mutex: Mutex = mutexFor(storeFile)

    suspend fun getRecord(
        accountKey: String,
        draftUuid: String,
        activeInFlightUuids: Set<String> = emptySet()
    ): PendingConfirmationRecord? = mutex.withLock {
        withContext(Dispatchers.IO) {
            val all = reconcileStuckConfirmingLocked(activeInFlightUuids)
            all.firstOrNull { it.accountKey == accountKey && it.draftUuid == draftUuid }
        }
    }

    internal suspend fun readCommitCorrelations(accountKey: String): List<PendingConfirmationRecord> =
        mutex.withLock {
            withContext(Dispatchers.IO) { readAllLocked().filter { it.accountKey == accountKey } }
        }

    suspend fun getRecordsForAccount(
        accountKey: String,
        activeInFlightUuids: Set<String> = emptySet()
    ): List<PendingConfirmationRecord> = mutex.withLock {
        withContext(Dispatchers.IO) {
            reconcileStuckConfirmingLocked(activeInFlightUuids)
                .filter { it.accountKey == accountKey }
                .sortedByDescending { it.updatedAtMillis }
        }
    }

    suspend fun reconcileStuckConfirming(
        activeInFlightUuids: Set<String> = emptySet()
    ): List<PendingConfirmationRecord> = mutex.withLock {
        withContext(Dispatchers.IO) {
            reconcileStuckConfirmingLocked(activeInFlightUuids)
        }
    }

    suspend fun upsert(record: PendingConfirmationRecord): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val normalized = record.normalized().copy(updatedAtMillis = System.currentTimeMillis())
                val all = readAllLocked().toMutableList()
                val idx = all.indexOfFirst { it.draftUuid == normalized.draftUuid }
                if (idx >= 0) {
                    if (all[idx].accountKey != normalized.accountKey) {
                        error("Cross-account confirmation record ownership mismatch")
                    }
                    all[idx] = normalized
                } else {
                    all.add(normalized)
                }
                writeAllLocked(all)
                true
            }.getOrDefault(false)
        }
    }

    suspend fun deleteRecord(accountKey: String, draftUuid: String): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val all = readAllLocked()
                val filtered = all.filterNot { it.accountKey == accountKey && it.draftUuid == draftUuid }
                if (filtered.size == all.size) return@runCatching false
                writeAllLocked(filtered)
                true
            }.getOrDefault(false)
        }
    }

    private fun reconcileStuckConfirmingLocked(activeInFlightUuids: Set<String>): List<PendingConfirmationRecord> {
        val current = readAllLocked()
        var changed = false
        val now = System.currentTimeMillis()
        val reconciled = current.map { rec ->
            if (rec.state == ConfirmationLifecycleState.CONFIRMING && rec.draftUuid !in activeInFlightUuids) {
                changed = true
                rec.copy(
                    state = ConfirmationLifecycleState.OUTCOME_UNKNOWN,
                    lastErrorMessage = rec.lastErrorMessage
                        ?: "Phiên gửi trước bị gián đoạn. Giữ nguyên mã đối soát và dữ liệu cũ.",
                    updatedAtMillis = now
                )
            } else {
                rec
            }
        }
        if (changed) {
            runCatching { writeAllLocked(reconciled) }
        }
        return reconciled
    }

    private fun readAllLocked(): List<PendingConfirmationRecord> {
        if (!storeFile.exists() || storeFile.length() == 0L) return emptyList()
        return runCatching {
            val raw = storeFile.readText(Charsets.UTF_8)
            if (raw.isBlank()) emptyList()
            else gson.fromJson<List<PendingConfirmationRecord>>(raw, listType).orEmpty()
                .filter { it.accountKey.isNotBlank() && it.draftUuid.isNotBlank() && it.idempotencyKey.isNotBlank() }
                .map { it.normalized() }
        }.getOrDefault(emptyList())
    }

    private fun writeAllLocked(records: List<PendingConfirmationRecord>) {
        storeFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val tmpFile = File(storeFile.parentFile, "${storeFile.name}.tmp")
        val json = gson.toJson(records)
        FileOutputStream(tmpFile).use { out ->
            out.write(json.toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        if (storeFile.exists()) storeFile.delete()
        check(tmpFile.renameTo(storeFile)) { "Không thể lưu trạng thái đối soát xác nhận." }
    }

    companion object {
        private const val FILE_NAME = "pending_confirmations_v1.json"
        private val mutexes = ConcurrentHashMap<String, Mutex>()

        private fun mutexFor(file: File): Mutex {
            val key = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
            return mutexes.getOrPut(key) { Mutex() }
        }
    }
}
