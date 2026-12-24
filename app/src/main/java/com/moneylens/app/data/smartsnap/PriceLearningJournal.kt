package com.moneylens.app.data.smartsnap

import android.content.Context
import com.google.gson.Gson
import com.moneylens.app.data.FinanceStore
import com.moneylens.app.data.TransactionStore
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.remote.smartsnap.SmartSnapCommitLookupApi
import java.io.IOException
import com.moneylens.app.ui.screens.transaction.TransactionItemUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal enum class PriceLearningState { AWAITING_TRANSACTION, AWAITING_PRICE, COMPLETE, UNRECOVERABLE }

internal data class PriceCommitCorrelation(
    val clientUuid: String, val fingerprint: String, val sourceType: String, val snapId: Long?
)

internal data class PendingPriceLearning(
    val accountKey: String,
    val attemptKey: String,
    val transactionId: Long?,
    val localWalletId: String?,
    val date: String?,
    val merchant: String?,
    val prices: List<ReviewedPrice>,
    val state: PriceLearningState = PriceLearningState.AWAITING_TRANSACTION,
    val lastError: String? = null,
    val remote: PriceCommitCorrelation? = null
)

internal class PriceLearningJournal(
    private val root: File,
    private val memory: ProductMemoryRepository
) {
    constructor(context: Context) : this(
        File(context.applicationContext.noBackupFilesDir, "price_learning_v1"),
        ProductMemoryRepository(context.applicationContext)
    )

    private val gson = Gson()

    suspend fun prepare(record: PendingPriceLearning): Boolean {
        if (record.prices.isEmpty() && record.localWalletId == null) return true
        return onDisk(false) {
            val file = file(record.accountKey, record.attemptKey)
            val existing = read(file, record.accountKey)
            if (existing == null && record.prices.isNotEmpty()) {
                write(file, record)
            } else if (record.localWalletId != null && existing?.state == PriceLearningState.AWAITING_TRANSACTION) {
                // The local save path has checked that this attempt has no committed transaction.
                write(file, record)
            }
            true
        }
    }

    suspend fun confirm(
        accountKey: String, attemptKey: String, transactionId: Long,
        items: List<TransactionItemUi>, title: String, amount: BigDecimal,
        recovered: Boolean = false,
        isActive: () -> Boolean
    ) = onDisk(Unit) {
        if (!isActive()) return@onDisk
        val file = file(accountKey, attemptKey)
        val record = read(file, accountKey) ?: return@onDisk
        val verified = verify(file, record, transactionId, items, title, amount)
        learn(file, verified, isActive, preserveExistingProfile = recovered || record.state == PriceLearningState.AWAITING_PRICE)
    }

    suspend fun recover(
        accountKey: String,
        store: TransactionStore,
        finance: FinanceStore,
        isActive: () -> Boolean
    ) = replay(accountKey, isActive) { record ->
        if (accountKey != "local" || store.loading || finance.loading ||
            store.error != null || finance.error != null
        ) return@replay null
        store.transactions.firstOrNull {
            it.id == record.transactionId && localAttempt(it.idempotencyKey.orEmpty(), it.id) == record.attemptKey &&
                record.localWalletId != null && finance.state.assignments[it.id] == record.localWalletId
        }?.let { CommitEvidence(it.id, it.items, it.title, it.amount.toBigDecimal()) }
    }

    suspend fun recoverRemote(
        owner: AuthSessionSnapshot,
        pending: PendingConfirmationStore,
        api: SmartSnapCommitLookupApi,
        sessionProvider: () -> AuthSessionSnapshot?
    ) {
        val accountKey = SnapDraftResult.resolveAccountKey(owner)
        val isActive = { owner.sameLogin(sessionProvider()) }
        if (accountKey == "local" || !isActive()) return
        replay(accountKey, isActive)
        val awaiting = onDisk(emptyList()) {
            directory(accountKey).listFiles { file -> file.extension == "json" }.orEmpty().mapNotNull { file ->
                onFailure(null) { read(file, accountKey)?.takeIf { it.state == PriceLearningState.AWAITING_TRANSACTION } }
            }
        }
        // Gate 3A journals can use their original confirmation record. No evidence is inferred from transactions.
        val legacy = if (awaiting.any { it.remote == null } && isActive()) {
            pending.readCommitCorrelations(accountKey).associateBy { it.idempotencyKey }
        } else emptyMap()
        for (record in awaiting) {
            val session = sessionProvider()?.takeIf { owner.sameLogin(it) && !it.isAccessExpired() } ?: break
            val correlation = record.remote ?: legacy[record.attemptKey]?.let {
                PriceCommitCorrelation(it.draftUuid, it.payloadFingerprint, it.canonicalPayload.sourceType,
                    it.canonicalPayload.snapId)
            } ?: continue
            val response = try {
                api.lookup("Bearer ${session.accessToken}", correlation.clientUuid, record.attemptKey, correlation.fingerprint)
            } catch (_: IOException) {
                break
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                break
            }
            if (!isActive()) break
            if (!response.isSuccessful) {
                response.errorBody()?.close()
                if (response.code() in listOf(401, 403, 429) || response.code() >= 500) break
                continue
            }
            val proof = response.body() ?: continue
            val id = proof.transactionId?.takeIf { it > 0 } ?: continue
            val snapId = proof.snapId?.takeIf { it > 0 } ?: continue
            val items = proof.items ?: continue
            val title = proof.title ?: continue
            val amount = proof.amount ?: continue
            if (proof.clientUuid != correlation.clientUuid || proof.requestFingerprint != correlation.fingerprint ||
                proof.sourceType != correlation.sourceType || (correlation.snapId != null && snapId != correlation.snapId) ||
                record.prices.any { !it.matches(items, title, amount) }
            ) continue
            confirm(accountKey, record.attemptKey, id, items, title, amount, recovered = true, isActive = isActive)
        }
    }

    internal data class CommitEvidence(
        val id: Long, val items: List<TransactionItemUi>, val title: String, val amount: BigDecimal
    )

    internal suspend fun replay(
        accountKey: String,
        isActive: () -> Boolean,
        verifyLocal: (PendingPriceLearning) -> CommitEvidence? = { null }
    ) = onDisk(Unit) {
        if (!isActive()) return@onDisk
        val directory = directory(accountKey)
        if (!directory.exists()) return@onDisk
        val files = checkNotNull(directory.listFiles { file -> file.name.endsWith(".json") })
        for (file in files) {
            if (!isActive()) break
            onFailure(Unit) {
                val record = read(file, accountKey) ?: return@onFailure
                val proof = if (accountKey == "local" && record.state == PriceLearningState.AWAITING_TRANSACTION) {
                    verifyLocal(record)
                } else null
                val verified = if (proof != null) {
                    verify(file, record, proof.id, proof.items, proof.title, proof.amount)
                } else record
                learn(file, verified, isActive, preserveExistingProfile = true)
            }
        }
    }

    private fun verify(
        file: File, record: PendingPriceLearning, id: Long,
        items: List<TransactionItemUi>, title: String, amount: BigDecimal
    ): PendingPriceLearning {
        if (record.state != PriceLearningState.AWAITING_TRANSACTION || id <= 0 ||
            (record.transactionId != null && id != record.transactionId)
        ) return record
        val prices = record.prices.mapNotNull { price ->
            if (!price.matches(items, title, amount)) return@mapNotNull null
            val saved = price.lineIndex?.let { items[it] }
            if (saved == null) price else price.copy(quantity = saved.quantity, total = saved.lineTotal)
        }.filter { it.isEligible() }
        val committed = record.copy(transactionId = id, localWalletId = null)
        val verified = if (prices.isEmpty()) committed.finished(PriceLearningState.UNRECOVERABLE, "EVIDENCE_MISMATCH")
        else committed.copy(prices = prices, state = PriceLearningState.AWAITING_PRICE,
            lastError = if (prices.size == record.prices.size) null else "PARTIAL_EVIDENCE_MISMATCH")
        write(file, verified)
        return verified
    }

    private suspend fun learn(
        file: File, record: PendingPriceLearning, isActive: () -> Boolean,
        preserveExistingProfile: Boolean = false
    ) {
        if (record.state != PriceLearningState.AWAITING_PRICE) return
        var rejected = false
        try {
            for (price in record.prices) {
                if (!isActive()) return
                val learned = memory.learnConfirmedPurchase(
                    accountKey = record.accountKey,
                    productName = price.name,
                    confirmedPrice = price.price.toLong(),
                    barcodeValue = price.barcode,
                    barcodeFormat = price.barcodeFormat,
                    brand = price.brand,
                    variant = price.variant,
                    packageSize = price.packageSize,
                    packageUnit = price.packageUnit,
                    categoryId = price.categoryId,
                    categoryName = price.categoryName,
                    recognitionSource = price.recognitionSource,
                    merchantName = record.merchant,
                    purchasedDateIso = record.date,
                    matchedMemoryId = price.matchedMemoryId,
                    transactionId = checkNotNull(record.transactionId),
                    transactionItemId = price.lineIndex,
                    purchaseQuantity = price.quantity,
                    exactUnitPrice = price.price,
                    originalPrice = price.total,
                    priceSource = price.source,
                    provenance = price.provenance,
                    preserveExistingProfile = preserveExistingProfile,
                    isActive = isActive
                )
                if (learned == null) rejected = true
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            write(file, record.copy(lastError = "PRICE_WRITE_FAILED"))
            return
        }
        if (!isActive()) return
        val state = if (rejected) PriceLearningState.UNRECOVERABLE else PriceLearningState.COMPLETE
        write(file, record.finished(state, if (rejected) "EVIDENCE_REJECTED" else record.lastError
            ?.takeIf { it == "PARTIAL_EVIDENCE_MISMATCH" }))
    }

    private fun PendingPriceLearning.finished(state: PriceLearningState, error: String?) =
        copy(state = state, lastError = error, prices = emptyList(), date = null, merchant = null, localWalletId = null, remote = null)

    private fun directory(accountKey: String) = File(root, digest(accountKey))
    private fun file(accountKey: String, attemptKey: String) = File(directory(accountKey), "${digest(attemptKey)}.json")

    private fun read(path: File, accountKey: String): PendingPriceLearning? {
        if (!path.exists()) return null
        val record = checkNotNull(gson.fromJson(path.readText(), PendingPriceLearning::class.java))
        check(record.accountKey == accountKey && path == file(accountKey, record.attemptKey))
        check(record.state in PriceLearningState.entries && record.prices.all { it.isEligible() })
        if (record.state == PriceLearningState.AWAITING_PRICE) check((record.transactionId ?: 0) > 0)
        return record
    }

    private fun write(file: File, record: PendingPriceLearning) {
        val parent = checkNotNull(file.parentFile)
        check(parent.isDirectory || parent.mkdirs())
        val temp = File.createTempFile("price", ".tmp", parent)
        try {
            FileOutputStream(temp).use {
                it.write(gson.toJson(record).toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    private suspend fun <T> onDisk(fallback: T, operation: suspend () -> T): T =
        withContext(Dispatchers.IO) { mutex.withLock { onFailure(fallback, operation) } }

    private suspend fun <T> onFailure(fallback: T, operation: suspend () -> T): T = try {
        operation()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        fallback
    }

    companion object {
        private val mutex = Mutex()
        fun localAttempt(idempotencyKey: String, transactionId: Long) = "$idempotencyKey/$transactionId"
        private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
