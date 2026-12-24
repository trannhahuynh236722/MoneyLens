package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.moneylens.app.data.*
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import java.io.File
import java.util.UUID

class TestSharedPreferences : SharedPreferences {
    private val storage = mutableMapOf<String, Any?>()
    override fun getAll(): MutableMap<String, *> = storage
    override fun getString(key: String?, defValue: String?): String? = storage[key] as? String ?: defValue
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
    override fun getInt(key: String?, defValue: Int): Int = storage[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = storage[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = storage[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = storage[key] as? Boolean ?: defValue
    override fun contains(key: String?): Boolean = storage.containsKey(key)
    override fun edit(): SharedPreferences.Editor = TestEditor()
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

    inner class TestEditor : SharedPreferences.Editor {
        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply { storage[key!!] = value }
        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {}
        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply { storage[key!!] = value }
        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply { storage[key!!] = value }
        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply { storage[key!!] = value }
        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply { storage[key!!] = value }
        override fun remove(key: String?): SharedPreferences.Editor = apply { storage.remove(key) }
        override fun clear(): SharedPreferences.Editor = apply { storage.clear() }
        override fun commit(): Boolean = true
        override fun apply() {}
    }
}

class TestContext : ContextWrapper(null) {
    val tempDir = File(System.getProperty("java.io.tmpdir"), "moneylens_test_${UUID.randomUUID()}").apply { mkdirs() }
    val cacheFolder = File(tempDir, "cache").apply { mkdirs() }
    val filesFolder = File(tempDir, "files").apply { mkdirs() }
    val prefsMap = mutableMapOf<String, TestSharedPreferences>()

    override fun getCacheDir(): File = cacheFolder
    override fun getFilesDir(): File = filesFolder
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
        return prefsMap.getOrPut(name) { TestSharedPreferences() }
    }
}

open class TrackedTransactionStore(context: Context) : TransactionStore(context) {
    var insertCallCount = 0
    var saveCallCount = 0
    var deleteCallCount = 0

    init {
        loading = false
        transactions = listOf(
            TransactionUi(
                id = 1001L,
                title = "Local Cà phê sáng",
                category = "Ăn uống",
                amount = 35000L,
                type = TransactionTypeUi.EXPENSE,
                dateLabel = "2026-11-20",
                time = "07:30",
                iconKey = "restaurant"
            )
        )
    }

    override suspend fun insertNewTransaction(item: TransactionUi): TransactionSaveResult {
        insertCallCount++
        return TransactionSaveResult.Inserted(item)
    }

    override suspend fun saveTransaction(item: TransactionUi): TransactionSaveResult {
        saveCallCount++
        return TransactionSaveResult.Updated(item)
    }

    override suspend fun delete(id: Long): Boolean {
        deleteCallCount++
        return true
    }
}

open class TrackedFinanceStore(context: Context) : FinanceStore(context) {
    var assignTransactionCallCount = 0

    init {
        loading = false
        state = FinanceState(
            wallets = listOf(
                FinanceWallet("w_local_1", "Ví Tiền mặt Test", WalletKind.CASH, 1000000L, archived = false)
            )
        )
    }

    override suspend fun assignTransaction(transactionId: Long, walletId: String?): String? {
        assignTransactionCallCount++
        return super.assignTransaction(transactionId, walletId)
    }
}

fun setupTestLocalStores(): Triple<TestContext, TrackedTransactionStore, TrackedFinanceStore> {
    val context = TestContext()
    val txStore = TrackedTransactionStore(context)
    val finStore = TrackedFinanceStore(context)
    return Triple(context, txStore, finStore)
}
