package com.moneylens.app.data.sync

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.moneylens.app.data.TransactionRequest
import java.math.BigDecimal
import java.time.LocalDateTime
import java.util.UUID

data class PendingTransactionItem(
    val clientUuid: String,
    val ownerUserId: String,
    val transactionType: String,
    val title: String,
    val amount: String,
    val transactionDate: String,
    val categoryId: Long?,
    val note: String?,
    val createdAtMillis: Long
) {
    fun toTransactionRequest(): TransactionRequest = TransactionRequest(
        transactionType = transactionType,
        title = title,
        amount = BigDecimal(amount),
        transactionDate = LocalDateTime.parse(transactionDate),
        categoryId = categoryId,
        note = note
    )
}

interface PendingSyncStorage {
    fun readRaw(): String
    fun writeRaw(raw: String)
}

internal class SharedPrefsPendingSyncStorage(context: Context) : PendingSyncStorage {
    private val prefs = context.applicationContext
        .getSharedPreferences("moneylens_pending_tx_sync", Context.MODE_PRIVATE)

    override fun readRaw(): String = prefs.getString("queue", "[]") ?: "[]"

    override fun writeRaw(raw: String) {
        prefs.edit().putString("queue", raw).apply()
    }
}

/**
 * Thread-safe persistent queue for transactions created while authenticated and offline.
 * Every record is strictly scoped by [ownerUserId] so one account never syncs another account's drafts.
 */
class PendingTransactionSyncStore internal constructor(
    private val storage: PendingSyncStorage
) {
    constructor(context: Context) : this(SharedPrefsPendingSyncStorage(context))

    private val lock = Any()

    fun enqueue(
        ownerUserId: String,
        request: TransactionRequest,
        clientUuid: String = UUID.randomUUID().toString(),
        nowMillis: Long = System.currentTimeMillis()
    ): PendingTransactionItem = synchronized(lock) {
        val item = PendingTransactionItem(
            clientUuid = clientUuid,
            ownerUserId = ownerUserId,
            transactionType = request.transactionType,
            title = request.title,
            amount = request.amount.toPlainString(),
            transactionDate = request.transactionDate.toString(),
            categoryId = request.categoryId,
            note = request.note,
            createdAtMillis = nowMillis
        )
        val all = readAllLocked().toMutableList()
        all.add(item)
        writeAllLocked(all)
        item
    }

    fun getForUser(ownerUserId: String): List<PendingTransactionItem> = synchronized(lock) {
        readAllLocked().filter { it.ownerUserId == ownerUserId }
    }

    fun countForUser(ownerUserId: String): Int = synchronized(lock) {
        readAllLocked().count { it.ownerUserId == ownerUserId }
    }

    fun removeByUuid(ownerUserId: String, clientUuid: String): Boolean = synchronized(lock) {
        val all = readAllLocked()
        val updated = all.filterNot { it.ownerUserId == ownerUserId && it.clientUuid == clientUuid }
        if (updated.size == all.size) return@synchronized false
        writeAllLocked(updated)
        true
    }

    private val gson = Gson()
    private val listType = object : TypeToken<List<PendingTransactionItem>>() {}.type

    private fun readAllLocked(): List<PendingTransactionItem> {
        val raw = storage.readRaw()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            gson.fromJson<List<PendingTransactionItem>>(raw, listType)
        }.getOrNull().orEmpty().filter {
            !it.clientUuid.isNullOrBlank() && !it.ownerUserId.isNullOrBlank()
        }
    }

    private fun writeAllLocked(items: List<PendingTransactionItem>) {
        storage.writeRaw(gson.toJson(items))
    }
}
