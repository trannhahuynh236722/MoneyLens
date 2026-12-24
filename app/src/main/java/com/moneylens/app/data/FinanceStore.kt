package com.moneylens.app.data

import android.content.Context
import androidx.compose.runtime.*
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** Versioned metadata only. Never edits transactions/items or invents wallet assignments. */
open class FinanceStore(private val context: Context) {
    private companion object { val storageMutex = Mutex() }
    private val mutex = storageMutex
    private var originalDocument: String? = null
    var state by mutableStateOf(FinanceState())
        protected set
    var loading by mutableStateOf(true)
        protected set
    var error by mutableStateOf<String?>(null)
        protected set

    suspend fun load() = mutex.withLock {
        loading = true
        try {
            val loaded = withContext(Dispatchers.IO) {
                val raw = context.getSharedPreferences("moneylens_finance", Context.MODE_PRIVATE).getString("document_v1", null)
                raw to (raw?.let(::decodeFinanceState) ?: FinanceState())
            }
            originalDocument = loaded.first
            state = loaded.second
            error = null
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (_: Exception) {
            error = "Không đọc được dữ liệu tài chính hoặc phiên bản chưa được hỗ trợ. Dữ liệu gốc vẫn được giữ nguyên; chưa thể lưu thay đổi."
        } finally { loading = false }
    }

    private suspend fun mutate(change: (FinanceState) -> FinanceState): String? = mutex.withLock {
        if (loading) return@withLock "Đang đọc dữ liệu. Vui lòng chờ."
        error?.let { return@withLock it }
        try {
            val latest = withContext(Dispatchers.IO) {
                context.getSharedPreferences("moneylens_finance", Context.MODE_PRIVATE).getString("document_v1", null)
                    ?.let(::decodeFinanceState) ?: FinanceState()
            }
            val updated = change(latest)
            val saved = withContext(Dispatchers.IO) {
                val preferences = context.getSharedPreferences("moneylens_finance", Context.MODE_PRIVATE)
                val edit = preferences.edit()
                if (!preferences.contains("rollback_before_first_change_v1")) {
                    edit.putString("rollback_before_first_change_v1", originalDocument ?: "{\"version\":1,\"initiallyAbsent\":true}")
                }
                edit.putString("document_v1", encodeFinanceState(updated)).commit()
            }
            if (!saved) "Không lưu được dữ liệu tài chính. Vui lòng thử lại."
            else { state = updated; null }
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (invalid: IllegalArgumentException) { invalid.message ?: "Thông tin chưa hợp lệ."
        } catch (_: Exception) { "Không lưu được dữ liệu tài chính. Vui lòng thử lại." }
    }

    suspend fun saveWallet(wallet: FinanceWallet, makeDefault: Boolean) = mutate { current ->
        require(wallet.id.isNotBlank()) { "Mã ví chưa hợp lệ." }
        val name = wallet.name.trim()
        require(name.isNotBlank() && name.length <= 50) { "Tên ví cần từ 1 đến 50 ký tự." }
        require(wallet.openingBalance in 0..999_999_999_999_999L) { "Số dư ban đầu phải từ 0 đến 999.999.999.999.999đ." }
        require(current.wallets.none { it.id != wallet.id && it.name.equals(name, true) }) { "Tên ví đã tồn tại." }
        val updated = wallet.copy(name = name)
        current.copy(wallets = current.wallets.filterNot { it.id == wallet.id } + updated,
            defaultWalletId = when {
                makeDefault && !wallet.archived -> wallet.id
                current.defaultWalletId == wallet.id && !makeDefault -> null
                else -> current.defaultWalletId
            })
    }

    suspend fun archiveWallet(id: String, archived: Boolean) = mutate { current ->
        require(current.wallets.any { it.id == id }) { "Không tìm thấy ví." }
        current.copy(wallets = current.wallets.map { if (it.id == id) it.copy(archived = archived) else it },
            defaultWalletId = if (archived && current.defaultWalletId == id) null else current.defaultWalletId)
    }

    open suspend fun assignTransaction(transactionId: Long, walletId: String?) = mutate { current ->
        require(transactionId > 0) { "Giao dịch chưa hợp lệ." }
        require(walletId == null || current.wallets.any { it.id == walletId && (!it.archived || current.assignments[transactionId] == walletId) }) {
            "Ví đã được lưu trữ hoặc không còn tồn tại. Hãy chọn ví khác."
        }
        current.copy(assignments = if (walletId == null) current.assignments - transactionId else current.assignments + (transactionId to walletId))
    }

    suspend fun transfer(from: String, to: String, amount: Long, transactions: List<TransactionUi>) = mutate { current ->
        require(from != to) { "Ví nguồn và ví nhận phải khác nhau." }
        require(listOf(from, to).all { id -> current.wallets.any { it.id == id && !it.archived } }) { "Chọn hai ví đang sử dụng." }
        require(amount in 1..999_999_999_999_999L) { "Nhập số tiền chuyển hợp lệ, lớn hơn 0." }
        require(current.walletBalance(from, transactions) >= amount) { "Ví nguồn không đủ số dư." }
        current.copy(transfers = current.transfers + WalletTransfer(UUID.randomUUID().toString(), from, to, amount, LocalDate.now().toString()))
    }

    suspend fun saveCategory(category: FinanceCategory, makeDefault: Boolean, transactions: List<TransactionUi>) = mutate { current ->
        require(category.id.isNotBlank()) { "Mã danh mục chưa hợp lệ." }
        val name = category.name.trim()
        require(name.isNotBlank() && name.length <= 30 && !name.contains('|')) { "Tên danh mục cần từ 1 đến 30 ký tự và không chứa dấu |." }
        val all = current.allCategories(transactions)
        val old = all.find { it.id == category.id }
        if (old == null || old.name != name || old.type != category.type) {
            require(all.none { it.id != category.id && it.type == category.type && it.name.equals(name, true) }) { "Danh mục cùng tên đã tồn tại." }
        }
        if (old != null && old.type != category.type && !old.archived) {
            require(all.any { it.id != old.id && it.type == old.type && !it.archived }) { "Cần giữ ít nhất một danh mục đang dùng cho mỗi loại." }
        }
        if (old != null && transactions.any { it.type == old.type && it.category == old.name }) {
            require(old.name == name && old.type == category.type) {
                "Danh mục đã có giao dịch: có thể đổi biểu tượng, màu hoặc lưu trữ. Để đổi tên/loại, hãy tạo danh mục mới; lịch sử được giữ nguyên."
            }
        }
        require(category.color in 0..6) { "Màu danh mục chưa hợp lệ." }
        val updated = category.copy(name = name)
        current.copy(categories = current.categories.filterNot { it.id == category.id } + updated,
            defaultExpenseCategoryId = when {
                makeDefault && category.type == TransactionTypeUi.EXPENSE && !category.archived -> category.id
                current.defaultExpenseCategoryId == category.id && (!makeDefault || category.type != TransactionTypeUi.EXPENSE || category.archived) ->
                    all.firstOrNull { it.id != category.id && !it.archived && it.type == TransactionTypeUi.EXPENSE }?.id ?: category.id
                else -> current.defaultExpenseCategoryId
            })
    }

    suspend fun archiveCategory(id: String, archived: Boolean, transactions: List<TransactionUi>) = mutate { current ->
        val all = current.allCategories(transactions)
        val item = all.find { it.id == id } ?: throw IllegalArgumentException("Không tìm thấy danh mục.")
        require(!archived || all.any { it.id != id && it.type == item.type && !it.archived }) { "Cần giữ ít nhất một danh mục đang dùng cho mỗi loại." }
        val categories = current.categories.filterNot { it.id == id } + item.copy(archived = archived)
        current.copy(categories = categories, defaultExpenseCategoryId =
            if (archived && current.defaultExpenseCategoryId == id) all.first { it.id != id && !it.archived && it.type == TransactionTypeUi.EXPENSE }.id
            else current.defaultExpenseCategoryId)
    }

    suspend fun saveBudget(month: String, categoryId: String?, limit: Long, note: String, transactions: List<TransactionUi> = emptyList()) = mutate { current ->
        YearMonth.parse(month)
        require(limit in 1..999_999_999_999_999L) { "Ngân sách phải lớn hơn 0 và tối đa 999.999.999.999.999đ." }
        val category = current.allCategories(transactions).find { it.id == categoryId && it.type == TransactionTypeUi.EXPENSE }
        require(categoryId == null || category != null) { "Chọn danh mục chi tiêu hợp lệ." }
        current.copy(
            categories = if (category != null && current.categories.none { it.id == categoryId }) current.categories + category else current.categories,
            budgets = current.budgets.filterNot { it.month == month && it.categoryId == categoryId } + MonthlyBudget(month, categoryId, limit, note.trim()))
    }

    suspend fun removeBudget(month: String, categoryId: String?) = mutate { current ->
        current.copy(budgets = current.budgets.filterNot { it.month == month && it.categoryId == categoryId })
    }

    open suspend fun saveSavingsGoal(goal: SavingsGoal) = mutate { current ->
        require(goal.id.isNotBlank()) { "Mã mục tiêu chưa hợp lệ." }
        val name = goal.name.trim()
        require(name.isNotBlank() && name.length <= 50) { "Tên mục tiêu cần từ 1 đến 50 ký tự." }
        require(goal.targetAmount in 1..999_999_999_999_999L) { "Số tiền mục tiêu phải lớn hơn 0 và tối đa 999.999.999.999.999đ." }
        require(goal.initialAmount in 0..999_999_999_999_999L) { "Số tiền ban đầu phải từ 0 đến 999.999.999.999.999đ." }
        LocalDate.parse(goal.targetDate)
        require(goal.color in 0..6) { "Màu mục tiêu chưa hợp lệ." }
        val updated = goal.copy(name = name, note = goal.note.trim())
        current.copy(savingsGoals = current.savingsGoals.filterNot { it.id == goal.id } + updated)
    }

    open suspend fun archiveSavingsGoal(goalId: String, archived: Boolean) = mutate { current ->
        require(current.savingsGoals.any { it.id == goalId }) { "Không tìm thấy mục tiêu." }
        current.copy(
            savingsGoals = current.savingsGoals.map {
                if (it.id == goalId) it.copy(archived = archived) else it
            }
        )
    }

    open suspend fun deleteSavingsGoal(goalId: String) = mutate { current ->
        require(current.savingsGoals.any { it.id == goalId }) { "Không tìm thấy mục tiêu." }
        current.copy(
            savingsGoals = current.savingsGoals.filterNot { it.id == goalId },
            savingsContributions = current.savingsContributions.filterNot { it.goalId == goalId }
        )
    }

    open suspend fun addGoalContribution(contribution: GoalContribution) = mutate { current ->
        require(contribution.id.isNotBlank()) { "Mã đóng góp chưa hợp lệ." }
        val goal = current.savingsGoals.find { it.id == contribution.goalId }
            ?: throw IllegalArgumentException("Mục tiêu không tồn tại.")
        require(!goal.archived) { "Mục tiêu đã được lưu trữ. Không thể thêm đóng góp mới." }
        require(contribution.amount in 1..999_999_999_999_999L) { "Số tiền đóng góp phải lớn hơn 0đ." }
        LocalDate.parse(contribution.date)
        val updated = contribution.copy(note = contribution.note.trim())
        current.copy(savingsContributions = current.savingsContributions.filterNot { it.id == contribution.id } + updated)
    }

    open suspend fun deleteGoalContribution(contributionId: String) = mutate { current ->
        current.copy(savingsContributions = current.savingsContributions.filterNot { it.id == contributionId })
    }
}

val LocalFinanceStore = staticCompositionLocalOf<FinanceStore?> { null }

internal fun encodeFinanceState(state: FinanceState): String = JSONObject().apply {
    put("version", 1)
    put("categories", JSONArray().apply { state.categories.forEach { c -> put(JSONObject().apply {
        put("id", c.id); put("name", c.name); put("type", c.type.name); put("icon", c.icon); put("color", c.color); put("archived", c.archived)
    }) } })
    put("wallets", JSONArray().apply { state.wallets.forEach { w -> put(JSONObject().apply {
        put("id", w.id); put("name", w.name); put("kind", w.kind.name); put("opening", w.openingBalance); put("icon", w.icon); put("archived", w.archived)
    }) } })
    put("budgets", JSONArray().apply { state.budgets.forEach { b -> put(JSONObject().apply {
        put("month", b.month); put("categoryId", b.categoryId ?: JSONObject.NULL); put("limit", b.limit); put("note", b.note)
    }) } })
    put("assignments", JSONObject().apply { state.assignments.forEach { (id, wallet) -> put(id.toString(), wallet) } })
    put("transfers", JSONArray().apply { state.transfers.forEach { t -> put(JSONObject().apply {
        put("id", t.id); put("from", t.fromWallet); put("to", t.toWallet); put("amount", t.amount); put("date", t.date)
    }) } })
    put("savingsGoals", JSONArray().apply { state.savingsGoals.forEach { g -> put(JSONObject().apply {
        put("id", g.id); put("name", g.name); put("targetAmount", g.targetAmount); put("initialAmount", g.initialAmount)
        put("targetDate", g.targetDate); put("icon", g.icon); put("color", g.color); put("note", g.note); put("archived", g.archived)
    }) } })
    put("savingsContributions", JSONArray().apply { state.savingsContributions.forEach { c -> put(JSONObject().apply {
        put("id", c.id); put("goalId", c.goalId); put("amount", c.amount); put("date", c.date); put("note", c.note); put("walletId", c.walletId ?: JSONObject.NULL)
    }) } })
    put("defaultWalletId", state.defaultWalletId ?: JSONObject.NULL)
    put("defaultExpenseCategoryId", state.defaultExpenseCategoryId)
}.toString()

internal fun decodeFinanceState(raw: String): FinanceState {
    val root = JSONObject(raw)
    require(root.getInt("version") == 1)
    fun rows(key: String): List<JSONObject> = if (root.has(key)) root.getJSONArray(key).let { array -> List(array.length()) { array.getJSONObject(it) } } else emptyList()
    val assignments = if (root.has("assignments")) root.getJSONObject("assignments") else JSONObject()
    val state = FinanceState(
        categories = rows("categories").map { FinanceCategory(it.getString("id"), it.getString("name"), TransactionTypeUi.valueOf(it.getString("type")),
            it.getString("icon"), it.getInt("color"), it.getBoolean("archived")) }.ifEmpty { builtInCategories() },
        wallets = rows("wallets").map { FinanceWallet(it.getString("id"), it.getString("name"), WalletKind.valueOf(it.getString("kind")),
            it.getLong("opening"), it.getString("icon"), it.getBoolean("archived")) },
        budgets = rows("budgets").map { MonthlyBudget(it.getString("month"), if (it.isNull("categoryId")) null else it.getString("categoryId"), it.getLong("limit"), it.getString("note")) },
        assignments = assignments.keys().asSequence().associate { it.toLong() to assignments.getString(it) },
        transfers = rows("transfers").map { WalletTransfer(it.getString("id"), it.getString("from"), it.getString("to"), it.getLong("amount"), it.getString("date")) },
        savingsGoals = rows("savingsGoals").map {
            SavingsGoal(
                id = it.getString("id"),
                name = it.getString("name"),
                targetAmount = it.getLong("targetAmount"),
                initialAmount = if (it.has("initialAmount")) it.getLong("initialAmount") else 0L,
                targetDate = it.getString("targetDate"),
                icon = if (it.has("icon")) it.getString("icon") else "target",
                color = if (it.has("color")) it.getInt("color") else 0,
                note = if (it.has("note")) it.getString("note") else "",
                archived = if (it.has("archived")) it.getBoolean("archived") else false
            )
        },
        savingsContributions = rows("savingsContributions").map {
            GoalContribution(
                id = it.getString("id"),
                goalId = it.getString("goalId"),
                amount = it.getLong("amount"),
                date = it.getString("date"),
                note = if (it.has("note")) it.getString("note") else "",
                walletId = if (it.isNull("walletId")) null else it.getString("walletId")
            )
        },
        defaultWalletId = if (root.has("defaultWalletId") && !root.isNull("defaultWalletId")) root.getString("defaultWalletId") else null,
        defaultExpenseCategoryId = if (root.has("defaultExpenseCategoryId")) root.getString("defaultExpenseCategoryId") else "food"
    )
    require(state.categories.map { it.id }.distinct().size == state.categories.size)
    require(state.wallets.map { it.id }.distinct().size == state.wallets.size)
    require(state.categories.all { it.id.isNotBlank() && it.name.isNotBlank() && it.color in 0..6 })
    require(state.wallets.all { it.id.isNotBlank() && it.name.isNotBlank() && it.openingBalance in 0..999_999_999_999_999L })
    require(state.assignments.keys.all { it > 0 } && state.assignments.values.all { id -> state.wallets.any { it.id == id } })
    require(state.budgets.map { it.month to it.categoryId }.distinct().size == state.budgets.size)
    state.budgets.forEach {
        YearMonth.parse(it.month)
        require(it.limit in 1..999_999_999_999_999L)
        require(it.categoryId == null || state.categories.any { category -> category.id == it.categoryId && category.type == TransactionTypeUi.EXPENSE })
    }
    state.transfers.forEach {
        LocalDate.parse(it.date)
        require(it.amount in 1..999_999_999_999_999L && it.fromWallet != it.toWallet)
        require(state.wallets.any { wallet -> wallet.id == it.fromWallet } && state.wallets.any { wallet -> wallet.id == it.toWallet })
    }
    state.savingsGoals.forEach {
        LocalDate.parse(it.targetDate)
        require(it.id.isNotBlank() && it.name.isNotBlank() && it.targetAmount in 1..999_999_999_999_999L)
    }
    state.savingsContributions.forEach {
        LocalDate.parse(it.date)
        require(it.id.isNotBlank() && it.goalId.isNotBlank() && it.amount in 1..999_999_999_999_999L)
    }
    return state
}
