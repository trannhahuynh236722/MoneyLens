package com.moneylens.app.data

import android.content.Context
import androidx.compose.runtime.*
import com.moneylens.app.ui.screens.transaction.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

sealed class TransactionSaveResult {
    data class Inserted(val item: TransactionUi) : TransactionSaveResult()
    data class Updated(val item: TransactionUi) : TransactionSaveResult()
    data class AlreadyExists(val existingItem: TransactionUi) : TransactionSaveResult()
    data class Conflict(val message: String) : TransactionSaveResult()
    data class Error(val message: String) : TransactionSaveResult()
}

/** Local transactions only; no remote synchronization or authentication is implied. */
open class TransactionStore(private val context: Context) {
    private val mutationMutex = Mutex()
    private val gson = Gson()
    private val itemListType = object : TypeToken<List<TransactionItemUi>>() {}.type
    var transactions by mutableStateOf<List<TransactionUi>>(emptyList())
        protected set
    var error by mutableStateOf<String?>(null)
        protected set
    var loading by mutableStateOf(true)
        protected set

    suspend fun load() = mutationMutex.withLock {
        try {
            transactions = withContext(Dispatchers.IO) {
                val array = JSONArray(context.getSharedPreferences("transactions", Context.MODE_PRIVATE).getString("items", "[]"))
                List(array.length()) { i ->
                    val j = array.getJSONObject(i)
                    val rawNote = j.optString("note", "")
                    val merchantVal = if (j.has("merchant")) j.optString("merchant", "") else rawNote
                    val detailNoteVal = if (j.has("detailNote")) j.optString("detailNote", "") else if (j.has("merchant")) rawNote else ""
                    val idempotencyVal = if (j.has("idempotencyKey")) j.optString("idempotencyKey", "") else ""

                    TransactionUi(
                        id = j.getLong("id"),
                        title = j.getString("title"),
                        category = j.getString("category"),
                        amount = j.getLong("amount"),
                        type = TransactionTypeUi.valueOf(j.getString("type")),
                        dateLabel = j.getString("date"),
                        time = j.getString("time"),
                        merchant = merchantVal.ifBlank { null },
                        iconKey = j.optString("icon", "restaurant"),
                        hasImage = j.optBoolean("hasImage", false),
                        note = detailNoteVal.ifBlank { null },
                        idempotencyKey = idempotencyVal.ifBlank { null },
                        items = j.optJSONArray("transactionItems")?.let {
                            gson.fromJson<List<TransactionItemUi>>(it.toString(), itemListType)
                        }.orEmpty(),
                        receiptBreakdown = j.optJSONObject("receiptBreakdown")?.let {
                            gson.fromJson(it.toString(), ReceiptBreakdownUi::class.java)
                        }
                    )
                }
            }
            error = null
        } catch (e: Exception) {
            error = "Không đọc được dữ liệu giao dịch. Dữ liệu gốc vẫn được giữ nguyên."
        } finally { loading = false }
    }

    /** Insert only: key and ID checks share the persistence mutex. */
    open suspend fun insertNewTransaction(item: TransactionUi): TransactionSaveResult = mutationMutex.withLock {
        if (loading || error != null) return@withLock TransactionSaveResult.Error("Dữ liệu chưa sẵn sàng.")
        if (item.id <= 0 || item.amount <= 0 || item.title.isBlank()) return@withLock TransactionSaveResult.Error("Giao dịch chưa hợp lệ.")
        item.idempotencyKey?.takeIf { it.isNotBlank() }?.let { key ->
            transactions.find { it.idempotencyKey == key }?.let {
                return@withLock TransactionSaveResult.AlreadyExists(it)
            }
        }
        if (transactions.any { it.id == item.id }) return@withLock TransactionSaveResult.Conflict("ID đã tồn tại.")
        if (persist((transactions + item).sortedByDescending { it.id })) TransactionSaveResult.Inserted(item)
        else TransactionSaveResult.Error("Không thể lưu giao dịch mới vào bộ nhớ.")
    }

    /** Manual editing only; never used by the receipt insert flow. */
    open suspend fun saveTransaction(item: TransactionUi): TransactionSaveResult = mutationMutex.withLock {
        if (loading) return@withLock TransactionSaveResult.Error("Đang tải dữ liệu giao dịch. Vui lòng thử lại.")
        if (error != null) return@withLock TransactionSaveResult.Error("Lỗi dữ liệu giao dịch: $error")
        if (item.amount <= 0 || (item.title.isBlank() && item.category.isBlank())) {
            return@withLock TransactionSaveResult.Error("Số tiền phải lớn hơn 0 và danh mục không rỗng.")
        }

        if (transactions.any { it.id != item.id && !item.idempotencyKey.isNullOrBlank() && it.idempotencyKey == item.idempotencyKey }) {
            return@withLock TransactionSaveResult.Conflict("Khóa giao dịch đã tồn tại.")
        }
        // 1. UPDATE check: if item.id exists in transactions -> update existing transaction
        val existingById = transactions.find { it.id == item.id }
        if (existingById != null) {
            val edited = item.copy(items = existingById.items, receiptBreakdown = existingById.receiptBreakdown)
            val updated = transactions.map { if (it.id == item.id) edited else it }.sortedByDescending { it.id }
            return if (persist(updated)) TransactionSaveResult.Updated(edited)
            else TransactionSaveResult.Error("Không thể cập nhật giao dịch vào bộ nhớ.")
        }

        // 2. INSERT check: check idempotencyKey
        val key = item.idempotencyKey
        if (key != null && key.isNotBlank()) {
            val existingByKey = transactions.find { it.idempotencyKey == key }
            if (existingByKey != null) {
                // Existing record with same idempotencyKey found! Return AlreadyExists
                return@withLock TransactionSaveResult.AlreadyExists(existingByKey)
            }
        }

        // 3. Perform INSERT
        val updated = (transactions + item).sortedByDescending { it.id }
        return if (persist(updated)) TransactionSaveResult.Inserted(item)
        else TransactionSaveResult.Error("Không thể lưu giao dịch mới vào bộ nhớ.")
    }

    /** Preserve all result variants; callers must decide which operation succeeded. */
    open suspend fun save(item: TransactionUi): TransactionSaveResult = saveTransaction(item)

    open suspend fun delete(id: Long): Boolean = mutationMutex.withLock {
        if (loading || error != null) return@withLock false
        val deletedItem = transactions.find { it.id == id }
        val success = persist(transactions.filterNot { it.id == id })
        if (success) {
            if (deletedItem?.hasImage == true) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val receiptFile = File(context.filesDir, "receipts/receipt_${id}.jpg")
                        if (receiptFile.exists()) receiptFile.delete()
                    }
                }
            }
            runCatching {
                com.moneylens.app.data.smartsnap.TransactionMediaRepository(context)
                    .deleteMediaForTransaction("local", id)
            }
        }
        success
    }

    private suspend fun persist(updated: List<TransactionUi>): Boolean {
        return try {
            val success = withContext(Dispatchers.IO) {
                val array = JSONArray()
                updated.forEach { item ->
                    array.put(JSONObject().apply {
                        put("id", item.id)
                        put("title", item.title)
                        put("category", item.category)
                        put("amount", item.amount)
                        put("type", item.type.name)
                        put("date", item.dateLabel)
                        put("time", item.time)
                        put("note", item.merchant ?: "") // Backward compatibility key
                        put("merchant", item.merchant ?: "")
                        put("detailNote", item.note ?: "")
                        put("icon", item.iconKey)
                        put("hasImage", item.hasImage)
                        put("idempotencyKey", item.idempotencyKey ?: "")
                        if (item.items.isNotEmpty()) {
                            put("transactionItems", JSONArray(gson.toJson(item.items)))
                        }
                        item.receiptBreakdown?.let { put("receiptBreakdown", JSONObject(gson.toJson(it))) }
                    })
                }
                context.getSharedPreferences("transactions", Context.MODE_PRIVATE).edit().putString("items", array.toString()).commit()
            }
            if (success) transactions = updated
            success
        } catch (e: Exception) { false }
    }
}

val LocalTransactionStore = staticCompositionLocalOf<TransactionStore> { error("TransactionStore is missing") }
fun money(amount: Long): String = java.text.NumberFormat.getIntegerInstance(java.util.Locale.forLanguageTag("vi-VN")).format(amount) + "đ"
