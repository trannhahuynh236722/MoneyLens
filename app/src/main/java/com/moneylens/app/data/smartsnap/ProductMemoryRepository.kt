package com.moneylens.app.data.smartsnap

import android.content.Context
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

enum class ProductMemoryStatus {
    CONFIRMED
}

data class ProductMemoryEntry(
    val memoryId: String,
    val accountKey: String,
    val productIdentityKey: String,
    val barcodeValue: String? = null,
    val barcodeFormat: String? = null,
    val productName: String,
    val brand: String? = null,
    val variant: String? = null,
    val packageSize: String? = null,
    val packageUnit: String? = null,
    val unitFamily: PackageUnitFamily? = null,
    val normalizedUnitQuantityBase: Double? = null,
    val categoryId: Long? = null,
    val categoryName: String? = null,
    val recognitionSource: String = "CONFIRMED_USER",
    val confirmationStatus: ProductMemoryStatus = ProductMemoryStatus.CONFIRMED,
    val lastConfirmedPrice: Long,
    val averageConfirmedPrice: Long,
    val priceObservationCount: Int = 1,
    val lastMerchant: String? = null,
    val lastPurchasedDateIso: String? = null,
    val lastPurchasedDateLabel: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis(),
    val observations: List<PriceObservation>? = null,
    val imageTransactionId: Long? = null,
    val deletionMarker: Boolean? = null
)

sealed interface ProductMemoryMatchOutcome {
    data object NoMatch : ProductMemoryMatchOutcome
    data class ExactMatch(
        val entry: ProductMemoryEntry,
        val matchReason: String
    ) : ProductMemoryMatchOutcome

    data class AmbiguousCandidates(
        val candidates: List<ProductMemoryEntry>,
        val reasonVi: String
    ) : ProductMemoryMatchOutcome
}

object ProductMemoryCache {
    private val byAccount = ConcurrentHashMap<String, List<ProductMemoryEntry>>()

    fun get(accountKey: String): List<ProductMemoryEntry>? = byAccount[accountKey]

    fun put(accountKey: String, entries: List<ProductMemoryEntry>) {
        byAccount[accountKey] = entries
    }

    fun clearAccount(accountKey: String) {
        byAccount.remove(accountKey)
    }

    fun clearAll() {
        byAccount.clear()
    }
}

/**
 * Persistent "Learn Once, Recognize Again" personal product memory store.
 *
 * Security & correctness invariants:
 * - Stored inside `filesDir/smart_snap/product_memory_v1.json` (excluded from Android Cloud Backup & Device Transfer).
 * - Strictly isolated by [accountKey]; account A can NEVER read or overwrite account B's entries.
 * - Unconfirmed drafts are NEVER auto-promoted; only confirmed purchases enter memory.
 * - Never matches solely on generic product keywords ("Sữa", "Nước", "Bánh"), shared brand alone, color, or price.
 * - Detects package size / variant conflicts (e.g., 180ml vs 1L) and yields AMBIGUOUS instead of falsely matching.
 */
class ProductMemoryRepository internal constructor(
    private val smartSnapRootDir: File
) {
    constructor(context: Context) : this(SmartSnapPrivacyStorage.rootDir(context.applicationContext.filesDir))

    private val memoryFile = File(smartSnapRootDir, "product_memory_v1.json")
    private val gson = GsonBuilder().serializeNulls().create()

    suspend fun listEntries(accountKey: String): List<ProductMemoryEntry> = withContext(Dispatchers.IO) {
        mutex.withLock {
            loadAccountEntriesLocked(accountKey)
                .sortedByDescending { it.updatedAtMillis }
        }
    }

    suspend fun findById(accountKey: String, memoryId: String): ProductMemoryEntry? = withContext(Dispatchers.IO) {
        mutex.withLock {
            loadAccountEntriesLocked(accountKey).firstOrNull { it.memoryId == memoryId }
        }
    }

    /** Reconcile only against a complete, successful transaction read for this account. */
    internal suspend fun reconcileProducts(accountKey: String, transactions: List<ConfirmedProductTransaction>) =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val all = loadAllEntriesLocked()
                val byId = transactions.associateBy { it.id }
                var changed = false
                val updated = all.map { entry ->
                    if (entry.accountKey != accountKey || entry.deletionMarker == true) return@map entry
                    val history = entry.observations.orEmpty().map observationMap@{ observation ->
                        if (!observation.isConfirmedVndPurchase()) return@observationMap observation
                        val tx = byId[observation.transactionId]
                        val sameTitle = tx != null && ReceiptScanParser.normalizeAsciiUpper(tx.title.trim()) ==
                            ReceiptScanParser.normalizeAsciiUpper(entry.productName.trim())
                        val validAmount = tx?.amount?.let {
                            runCatching { it.longValueExact() > 0 }.getOrDefault(false)
                        } == true
                        val next = if (!sameTitle || !validAmount) {
                            observation.copy(deleted = true)
                        } else {
                            val current = requireNotNull(tx)
                            observation.copy(
                                unitPrice = current.amount, originalPrice = current.amount,
                                purchasedDateIso = current.date,
                                source = if (current.amount.compareTo(observation.unitPrice) != 0)
                                    PriceObservationSource.USER_CONFIRMED else observation.source,
                                provenance = if (current.amount.compareTo(observation.unitPrice) != 0)
                                    ReceiptFieldProvenance.USER_CONFIRMED else observation.provenance,
                                normalizedUnitPrice = normalizePurchasePrice(current.amount, observation.packageSize)
                            )
                        }
                        if (next != observation) changed = true
                        next
                    }
                    val result = entry.withObservations(history)
                    val latest = result.activeObservations.firstOrNull { it.isConfirmedVndPurchase() }
                    val tx = latest?.transactionId?.let(byId::get)
                    val withCategory = if (tx == null) result else result.copy(
                        categoryId = tx.categoryId, categoryName = tx.categoryName
                    )
                    if (withCategory != entry) changed = true
                    withCategory
                }
                if (changed) {
                    persistAllEntriesLocked(updated)
                    ProductMemoryCache.put(accountKey, updated.filter { it.accountKey == accountKey && it.deletionMarker != true })
                }
            }
        }

    suspend fun findPurchaseEntry(accountKey: String, transactionId: Long): ProductMemoryEntry? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching {
                    loadAccountEntriesLocked(accountKey).firstOrNull { entry ->
                        entry.activeObservations.any { it.transactionId == transactionId && it.transactionItemId == null }
                    }
                }.getOrNull()
            }
        }

    suspend fun matchProduct(
        accountKey: String,
        barcodeValue: String?,
        productName: String?,
        brand: String?,
        variant: String?,
        packageSize: String?,
        unitFamily: PackageUnitFamily? = null,
        normalizedUnitQuantityBase: Double? = null,
        requireExactIdentity: Boolean = false
    ): ProductMemoryMatchOutcome = withContext(Dispatchers.IO) {
        mutex.withLock {
            val entries = loadAccountEntriesLocked(accountKey)
                .filter { it.confirmationStatus == ProductMemoryStatus.CONFIRMED }
                .filter { entry -> entry.activeObservations.any { it.isConfirmedVndPurchase() } }
                .map { entry -> entry.withObservations(entry.observations.orEmpty().map { observation ->
                    if (observation.isConfirmedVndPurchase()) observation else observation.copy(deleted = true)
                }) }
            if (entries.isEmpty()) return@withContext ProductMemoryMatchOutcome.NoMatch

            val cleanBarcode = barcodeValue?.trim()?.takeIf { it.length >= 6 }
            val currentParsedSize = packageSize?.let { ProductScanParser.parsePackageSize(it) }
            val resolvedFamily = unitFamily ?: currentParsedSize?.unitFamily
            val resolvedQtyBase = normalizedUnitQuantityBase ?: currentParsedSize?.normalizedBaseQuantity
            val cleanVariant = variant?.trim()?.takeIf { it.isNotBlank() }
                ?: ProductScanParser.detectVariant(productName)
            val cleanBrand = brand?.trim()?.takeIf { it.isNotBlank() }
                ?: ProductScanParser.detectBrand(productName)

            // 1. Exact Barcode Lookup (with strict size/variant conflict protection)
            if (cleanBarcode != null) {
                val barcodeMatches = entries.filter { it.barcodeValue.equals(cleanBarcode, ignoreCase = true) }
                if (barcodeMatches.size == 1) {
                    val candidate = barcodeMatches.first()
                    if (hasExplicitSizeOrVariantConflict(candidate, cleanVariant, resolvedFamily, resolvedQtyBase)) {
                        return@withContext ProductMemoryMatchOutcome.AmbiguousCandidates(
                            candidates = barcodeMatches,
                            reasonVi = "Mã vạch khớp với ${candidate.productName} (${candidate.packageSize ?: "quy cách cũ"}), nhưng dung tích hoặc biến thể trên ảnh có sự khác biệt."
                        )
                    }
                    return@withContext ProductMemoryMatchOutcome.ExactMatch(
                        entry = candidate,
                        matchReason = "Khớp chính xác mã vạch từ Bộ nhớ sản phẩm"
                    )
                } else if (barcodeMatches.size > 1) {
                    return@withContext ProductMemoryMatchOutcome.AmbiguousCandidates(
                        candidates = barcodeMatches,
                        reasonVi = "Có ${barcodeMatches.size} biến thể/quy cách gắn với mã vạch $cleanBarcode."
                    )
                }
            }

            // 2. Structured Identity Lookup (normalized brand + variant + size, or full normalized name + size)
            val candidateIdentityKey = buildIdentityKey(
                barcodeValue = null,
                productName = productName,
                brand = cleanBrand,
                variant = cleanVariant,
                packageSize = currentParsedSize?.packageSize ?: packageSize
            )
            if (candidateIdentityKey != null && !productName.isNullOrBlank() &&
                !cleanBrand.isNullOrBlank() && !cleanVariant.isNullOrBlank() &&
                resolvedFamily != null && resolvedQtyBase != null) {
                val exactIdentityMatches = entries.filter { entry ->
                    if (cleanBarcode != null && entry.barcodeValue != null &&
                        !entry.barcodeValue.equals(cleanBarcode, ignoreCase = true)) return@filter false
                    if (entry.unitFamily != resolvedFamily || entry.normalizedUnitQuantityBase == null ||
                        abs(entry.normalizedUnitQuantityBase - resolvedQtyBase) > 0.000001) return@filter false
                    buildIdentityKey(
                        barcodeValue = null,
                        productName = entry.productName,
                        brand = entry.brand,
                        variant = entry.variant,
                        packageSize = ProductScanParser.parsePackageSize(
                            listOfNotNull(entry.packageSize, entry.packageUnit).joinToString(" ")
                        )?.packageSize ?: entry.packageSize
                    ) == candidateIdentityKey
                }
                if (exactIdentityMatches.size == 1) {
                    return@withContext ProductMemoryMatchOutcome.ExactMatch(
                        entry = exactIdentityMatches.first(),
                        matchReason = "Khớp tên, biến thể và quy cách từ Bộ nhớ sản phẩm"
                    )
                }
            }

            // 3. Multi-feature token overlap (>= 2 distinct meaningful tokens; never brand-only or generic keyword)
            val queryTokens = meaningfulTokens(
                listOfNotNull(productName, cleanBrand, cleanVariant).joinToString(" ")
            )
            if (queryTokens.isEmpty()) {
                return@withContext ProductMemoryMatchOutcome.NoMatch
            }

            // Brand-only guard: if query only contains brand token(s) and no distinctive SKU/variant tokens, surface candidates as AMBIGUOUS instead of matching.
            val brandTokens = cleanBrand?.let { meaningfulTokens(it) }.orEmpty()
            val nonBrandQueryTokens = queryTokens - brandTokens
            if (brandTokens.isNotEmpty() && nonBrandQueryTokens.isEmpty()) {
                val sameBrandEntries = entries.filter { entry ->
                    entry.brand.equals(cleanBrand, ignoreCase = true) ||
                        meaningfulTokens(entry.productName).containsAll(brandTokens)
                }
                if (sameBrandEntries.isNotEmpty()) {
                    return@withContext ProductMemoryMatchOutcome.AmbiguousCandidates(
                        candidates = sameBrandEntries.take(4),
                        reasonVi = "Chỉ mới nhận diện được thương hiệu $cleanBrand, chưa rõ biến thể hoặc dung tích cụ thể."
                    )
                }
                return@withContext ProductMemoryMatchOutcome.NoMatch
            }

            val scored = mutableListOf<Pair<ProductMemoryEntry, Int>>()
            val sizeConflicts = mutableListOf<ProductMemoryEntry>()

            for (entry in entries) {
                val entryTokens = meaningfulTokens(
                    listOfNotNull(entry.productName, entry.brand, entry.variant).joinToString(" ")
                )
                val overlapCount = queryTokens.count { it in entryTokens }
                // Require at least 2 distinct non-stopword matching tokens, OR exact multi-word name match with >= 1 non-brand token
                val entryNonBrand = entryTokens - (entry.brand?.let { meaningfulTokens(it) }.orEmpty())
                val nonBrandOverlap = nonBrandQueryTokens.count { it in entryNonBrand }

                if (overlapCount >= 2 && nonBrandOverlap >= 1) {
                    if (hasExplicitSizeOrVariantConflict(entry, cleanVariant, resolvedFamily, resolvedQtyBase)) {
                        sizeConflicts.add(entry)
                    } else {
                        val sizeBonus = if (resolvedFamily != null &&
                            entry.unitFamily == resolvedFamily &&
                            resolvedQtyBase != null &&
                            entry.normalizedUnitQuantityBase != null &&
                            abs(entry.normalizedUnitQuantityBase - resolvedQtyBase) <= resolvedQtyBase * 0.05
                        ) 3 else 0
                        scored.add(entry to (overlapCount * 2 + sizeBonus))
                    }
                }
            }

            if (scored.isEmpty() && sizeConflicts.isNotEmpty()) {
                return@withContext ProductMemoryMatchOutcome.AmbiguousCandidates(
                    candidates = sizeConflicts.take(4),
                    reasonVi = "Sản phẩm gần giống trong Bộ nhớ có dung tích/biến thể khác với ảnh hiện tại."
                )
            }

            if (scored.isEmpty()) {
                return@withContext ProductMemoryMatchOutcome.NoMatch
            }

            val sorted = scored.sortedByDescending { it.second }
            val topScore = sorted.first().second
            val tiedOrMultipleVariants = sorted.filter { it.second >= topScore - 1 }.map { it.first }

            return@withContext ProductMemoryMatchOutcome.AmbiguousCandidates(
                    candidates = tiedOrMultipleVariants.take(4),
                    reasonVi = "Có sản phẩm tương tự trong Bộ nhớ. Hãy xác nhận đúng biến thể và quy cách."
                )
        }
    }

    /**
     * Learns or updates a confirmed product entry ONLY after the user confirmed and saved a transaction.
     */
    suspend fun learnConfirmedPurchase(
        accountKey: String,
        productName: String,
        confirmedPrice: Long,
        barcodeValue: String? = null,
        barcodeFormat: String? = null,
        brand: String? = null,
        variant: String? = null,
        packageSize: String? = null,
        packageUnit: String? = null,
        categoryId: Long? = null,
        categoryName: String? = null,
        recognitionSource: String = "CONFIRMED_USER",
        merchantName: String? = null,
        purchasedDateIso: String? = null,
        purchasedDateLabel: String? = null,
        matchedMemoryId: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
        transactionId: Long? = null,
        transactionItemId: Int? = null,
        purchaseQuantity: BigDecimal? = null,
        exactUnitPrice: BigDecimal = confirmedPrice.toBigDecimal(),
        originalPrice: BigDecimal? = exactUnitPrice,
        priceSource: PriceObservationSource = PriceObservationSource.USER_CONFIRMED,
        provenance: ReceiptFieldProvenance = ReceiptFieldProvenance.USER_CONFIRMED,
        preserveExistingProfile: Boolean = false,
        isActive: () -> Boolean = { true }
    ): ProductMemoryEntry? = withContext(Dispatchers.IO) {
        val cleanName = productName.trim()
        if (accountKey.isBlank() || cleanName.length < 2 || exactUnitPrice.signum() <= 0
            || originalPrice?.signum()?.let { it < 0 } == true || purchaseQuantity?.signum()?.let { it <= 0 } == true
            || priceSource in setOf(PriceObservationSource.PERSONAL_HISTORY, PriceObservationSource.REFERENCE_ESTIMATE)
            || provenance !in setOf(ReceiptFieldProvenance.OBSERVED, ReceiptFieldProvenance.USER_CONFIRMED)
        ) return@withContext null

        val parsedSize = ProductScanParser.parsePackageSize(listOfNotNull(packageSize, packageUnit).joinToString(" "))
            ?: ProductScanParser.parsePackageSize(cleanName)
        val resolvedBrand = brand?.trim()?.takeIf { it.isNotBlank() }
            ?: ProductScanParser.detectBrand(cleanName)
        val resolvedVariant = variant?.trim()?.takeIf { it.isNotBlank() }
            ?: ProductScanParser.detectVariant(cleanName)
        val resolvedSize = parsedSize?.packageSize ?: packageSize?.trim()?.takeIf { it.isNotBlank() }
        val resolvedUnit = packageUnit?.trim()?.takeIf { it.isNotBlank() } ?: parsedSize?.packageUnit
        val cleanBarcode = barcodeValue?.trim()?.takeIf { it.length >= 6 }

        val identityKey = buildIdentityKey(
            barcodeValue = cleanBarcode,
            productName = cleanName,
            brand = resolvedBrand,
            variant = resolvedVariant,
            packageSize = resolvedSize
        ) ?: return@withContext null

        mutex.withLock {
            val all = loadAllEntriesLocked().toMutableList()
            if (!isActive()) return@withLock null
            if (transactionId != null) {
                all.firstOrNull { entry ->
                    entry.accountKey == accountKey && entry.observations.orEmpty().any {
                        it.transactionId == transactionId && it.transactionItemId == transactionItemId
                    }
                }?.let { return@withLock it }
            }
            val existingIdx = all.indexOfFirst { entry ->
                entry.accountKey == accountKey && entry.deletionMarker != true && (
                    (matchedMemoryId != null && entry.memoryId == matchedMemoryId &&
                        !hasExplicitSizeOrVariantConflict(entry, resolvedVariant, parsedSize?.unitFamily,
                            parsedSize?.normalizedBaseQuantity)) ||
                        entry.productIdentityKey == identityKey ||
                        (cleanBarcode != null &&
                            entry.barcodeValue.equals(cleanBarcode, ignoreCase = true) &&
                            !hasExplicitSizeOrVariantConflict(
                                entry,
                                resolvedVariant,
                                parsedSize?.unitFamily,
                                parsedSize?.normalizedBaseQuantity
                            ))
                    )
            }

            val savedEntry = if (existingIdx >= 0) {
                val old = all[existingIdx]
                if (preserveExistingProfile) old.copy(updatedAtMillis = nowMillis) else old.copy(
                    productIdentityKey = identityKey,
                    barcodeValue = cleanBarcode ?: old.barcodeValue,
                    barcodeFormat = barcodeFormat ?: old.barcodeFormat,
                    productName = cleanName,
                    brand = resolvedBrand ?: old.brand,
                    variant = resolvedVariant ?: old.variant,
                    packageSize = resolvedSize ?: old.packageSize,
                    packageUnit = resolvedUnit ?: old.packageUnit,
                    unitFamily = parsedSize?.unitFamily ?: old.unitFamily,
                    normalizedUnitQuantityBase = parsedSize?.normalizedBaseQuantity ?: old.normalizedUnitQuantityBase,
                    categoryId = categoryId ?: old.categoryId,
                    categoryName = categoryName ?: old.categoryName,
                    recognitionSource = recognitionSource,
                    confirmationStatus = ProductMemoryStatus.CONFIRMED,
                    lastConfirmedPrice = confirmedPrice,
                    lastMerchant = merchantName?.trim()?.takeIf { it.isNotBlank() } ?: old.lastMerchant,
                    lastPurchasedDateIso = purchasedDateIso ?: old.lastPurchasedDateIso,
                    lastPurchasedDateLabel = purchasedDateLabel ?: old.lastPurchasedDateLabel,
                    updatedAtMillis = nowMillis
                )
            } else {
                ProductMemoryEntry(
                    memoryId = UUID.randomUUID().toString().lowercase(Locale.ROOT),
                    accountKey = accountKey,
                    productIdentityKey = identityKey,
                    barcodeValue = cleanBarcode,
                    barcodeFormat = barcodeFormat,
                    productName = cleanName,
                    brand = resolvedBrand,
                    variant = resolvedVariant,
                    packageSize = resolvedSize,
                    packageUnit = resolvedUnit,
                    unitFamily = parsedSize?.unitFamily,
                    normalizedUnitQuantityBase = parsedSize?.normalizedBaseQuantity,
                    categoryId = categoryId,
                    categoryName = categoryName,
                    recognitionSource = recognitionSource,
                    confirmationStatus = ProductMemoryStatus.CONFIRMED,
                    lastConfirmedPrice = confirmedPrice,
                    averageConfirmedPrice = confirmedPrice,
                    priceObservationCount = 1,
                    lastMerchant = merchantName?.trim()?.takeIf { it.isNotBlank() },
                    lastPurchasedDateIso = purchasedDateIso,
                    lastPurchasedDateLabel = purchasedDateLabel,
                    createdAtMillis = nowMillis,
                    updatedAtMillis = nowMillis
                )
            }

            val observation = PriceObservation(
                UUID.randomUUID().toString(), accountKey, savedEntry.memoryId, transactionId, transactionItemId,
                nowMillis, purchasedDateIso ?: purchasedDateLabel?.let {
                    runCatching { java.time.LocalDate.parse(it, java.time.format.DateTimeFormatter.ofPattern("dd/MM/uuuu")).toString() }
                        .getOrNull()
                }, merchantName, purchaseQuantity, originalPrice, resolvedSize,
                resolvedUnit, exactUnitPrice, if (purchaseQuantity != null) {
                    val paidPerPackage = originalPrice?.divide(purchaseQuantity, java.math.MathContext.DECIMAL128)
                        ?: exactUnitPrice
                    normalizePurchasePrice(paidPerPackage, resolvedSize)
                } else null,
                source = priceSource, provenance = provenance,
                userEdited = provenance == ReceiptFieldProvenance.USER_CONFIRMED
            )
            val imageTransaction = if (preserveExistingProfile) savedEntry.imageTransactionId ?: transactionId
                else transactionId ?: savedEntry.imageTransactionId
            val updated = savedEntry.copy(imageTransactionId = imageTransaction)
                .withObservations(savedEntry.observations.orEmpty() + observation)
            if (existingIdx >= 0) all[existingIdx] = updated else all.add(updated)
            persistAllEntriesLocked(all)
            ProductMemoryCache.put(accountKey, all.filter { it.accountKey == accountKey && it.deletionMarker != true })
            updated
        }
    }

    suspend fun updateEntry(
        accountKey: String,
        memoryId: String,
        productName: String,
        brand: String?,
        variant: String?,
        packageSize: String?,
        lastConfirmedPrice: Long
    ): ProductMemoryEntry? = withContext(Dispatchers.IO) {
        val cleanName = productName.trim()
        if (cleanName.isEmpty() || lastConfirmedPrice <= 0L) return@withContext null
        val parsedSize = packageSize?.let { ProductScanParser.parsePackageSize(it) }

        mutex.withLock {
            val all = loadAllEntriesLocked().toMutableList()
            val idx = all.indexOfFirst { it.accountKey == accountKey && it.memoryId == memoryId }
            if (idx < 0) return@withContext null

            val old = all[idx]
            val newSize = packageSize?.trim()?.takeIf { it.isNotBlank() }
            val newBrand = brand?.trim()?.takeIf { it.isNotBlank() }
            val newVariant = variant?.trim()?.takeIf { it.isNotBlank() }
            val identityKey = buildIdentityKey(old.barcodeValue, cleanName, newBrand, newVariant, newSize)
                ?: old.productIdentityKey

            val latest = old.activeObservations.firstOrNull()
            val history = if (latest != null && latest.unitPrice.compareTo(lastConfirmedPrice.toBigDecimal()) != 0) {
                old.observations.orEmpty().map {
                    if (it.observationId == latest.observationId) it.corrected(lastConfirmedPrice.toBigDecimal())
                    else it
                }
            } else old.observations.orEmpty()
            val updated = old.copy(
                productIdentityKey = identityKey,
                productName = cleanName,
                brand = newBrand,
                variant = newVariant,
                packageSize = newSize,
                packageUnit = parsedSize?.packageUnit ?: old.packageUnit,
                unitFamily = parsedSize?.unitFamily ?: old.unitFamily,
                normalizedUnitQuantityBase = parsedSize?.normalizedBaseQuantity ?: old.normalizedUnitQuantityBase,
                lastConfirmedPrice = lastConfirmedPrice,
                updatedAtMillis = System.currentTimeMillis()
            ).withObservations(history)
            all[idx] = updated
            persistAllEntriesLocked(all)
            ProductMemoryCache.put(accountKey, all.filter { it.accountKey == accountKey && it.deletionMarker != true })
            updated
        }
    }

    suspend fun deleteEntry(accountKey: String, memoryId: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val all = loadAllEntriesLocked().toMutableList()
            val index = all.indexOfFirst {
                it.accountKey == accountKey && it.memoryId == memoryId && it.deletionMarker != true
            }
            if (index < 0) return@withLock false
            val markers = all[index].observations.orEmpty().filter { it.transactionId != null }.map {
                PriceObservation(it.observationId, accountKey, memoryId, it.transactionId, it.transactionItemId,
                    0, null, null, null, null, null, null, BigDecimal.ZERO, null,
                    source = it.source, provenance = it.provenance, deleted = true)
            }
            if (markers.isEmpty()) all.removeAt(index)
            else all[index] = ProductMemoryEntry(
                memoryId, accountKey, "", productName = "", lastConfirmedPrice = 0, averageConfirmedPrice = 0,
                priceObservationCount = 0, observations = markers, deletionMarker = true
            )
            persistAllEntriesLocked(all)
            ProductMemoryCache.put(accountKey, all.filter { it.accountKey == accountKey && it.deletionMarker != true })
            true
        }
    }

    suspend fun updateObservation(accountKey: String, memoryId: String, observationId: String, unitPrice: BigDecimal): Boolean {
        if (unitPrice.signum() <= 0 || unitPrice > BigDecimal("9999999999999.99")
            || unitPrice.stripTrailingZeros().scale() > 2) return false
        return changeObservation(accountKey, memoryId, observationId) { it.corrected(unitPrice) }
    }

    suspend fun deleteObservation(accountKey: String, memoryId: String, observationId: String): Boolean =
        changeObservation(accountKey, memoryId, observationId) {
            it.copy(deleted = true, purchasedDateIso = null, merchant = null, quantity = null,
                originalPrice = null, packageSize = null, packageUnit = null, unitPrice = BigDecimal.ZERO,
                normalizedUnitPrice = null)
        }

    private suspend fun changeObservation(
        accountKey: String, memoryId: String, observationId: String,
        change: (PriceObservation) -> PriceObservation
    ): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val all = loadAllEntriesLocked().toMutableList()
            val index = all.indexOfFirst { it.accountKey == accountKey && it.memoryId == memoryId }
            if (index < 0) return@withLock false
            val entry = all[index]
            if (entry.activeObservations.none { it.observationId == observationId }) return@withLock false
            all[index] = entry.copy(updatedAtMillis = System.currentTimeMillis())
                .withObservations(entry.observations.orEmpty().map {
                    if (it.observationId == observationId) change(it) else it
                })
            persistAllEntriesLocked(all)
            ProductMemoryCache.put(accountKey, all.filter { it.accountKey == accountKey && it.deletionMarker != true })
            true
        }
    }

    private fun hasExplicitSizeOrVariantConflict(
        stored: ProductMemoryEntry,
        incomingVariant: String?,
        incomingFamily: PackageUnitFamily?,
        incomingQtyBase: Double?
    ): Boolean {
        if (!stored.variant.isNullOrBlank() && !incomingVariant.isNullOrBlank()) {
            val sVar = ReceiptScanParser.normalizeAsciiUpper(stored.variant)
            val iVar = ReceiptScanParser.normalizeAsciiUpper(incomingVariant)
            if (sVar != iVar) return true
        }
        if (stored.unitFamily != null && incomingFamily != null) {
            if (stored.unitFamily != incomingFamily) return true
            val sQty = stored.normalizedUnitQuantityBase
            if (sQty != null && incomingQtyBase != null && sQty > 0.0) {
                if (abs(sQty - incomingQtyBase) > 0.000001) return true
            }
        }
        return false
    }

    private fun buildIdentityKey(
        barcodeValue: String?,
        productName: String?,
        brand: String?,
        variant: String?,
        packageSize: String?
    ): String? {
        val normName = productName?.let { ReceiptScanParser.normalizeAsciiUpper(it).trim() }.orEmpty()
        val normBrand = brand?.let { ReceiptScanParser.normalizeAsciiUpper(it).trim() }.orEmpty()
        val normVariant = variant?.let { ReceiptScanParser.normalizeAsciiUpper(it).trim() }.orEmpty()
        val normSize = packageSize?.let { ReceiptScanParser.normalizeAsciiUpper(it).replace(" ", "") }.orEmpty()
        val normBarcode = barcodeValue?.trim()?.lowercase(Locale.ROOT).orEmpty()

        if (normBarcode.isBlank() && normName.isBlank()) return null
        return listOf(normBarcode, normBrand, normName, normVariant, normSize).joinToString("|")
    }

    private fun meaningfulTokens(text: String): Set<String> {
        return ReceiptScanParser.normalizeAsciiUpper(text)
            .lowercase(Locale.ROOT)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 2 && it !in GENERIC_STOP_WORDS }
            .toCollection(LinkedHashSet())
    }

    private fun loadAccountEntriesLocked(accountKey: String): List<ProductMemoryEntry> {
        val accountEntries = loadAllEntriesLocked().filter { it.accountKey == accountKey && it.deletionMarker != true }
        ProductMemoryCache.put(accountKey, accountEntries)
        return accountEntries
    }

    private fun loadAllEntriesLocked(): List<ProductMemoryEntry> {
        if (!memoryFile.isFile || memoryFile.length() == 0L) return emptyList()
        val raw = memoryFile.readText(StandardCharsets.UTF_8)
        val type = object : TypeToken<List<ProductMemoryEntry>>() {}.type
        return requireNotNull(gson.fromJson<List<ProductMemoryEntry>>(raw, type)).map { it.withLegacyObservation() }
    }

    private fun persistAllEntriesLocked(entries: List<ProductMemoryEntry>) {
        if (!smartSnapRootDir.exists()) smartSnapRootDir.mkdirs()
        val tempFile = File(smartSnapRootDir, "product_memory_v1.tmp")
        val json = gson.toJson(entries)
        FileOutputStream(tempFile).use { out ->
            out.write(json.toByteArray(StandardCharsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
        Files.move(tempFile.toPath(), memoryFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private companion object {
        val mutex = Mutex()
        val GENERIC_STOP_WORDS = setOf(
            "sua", "nuoc", "banh", "goi", "chai", "hop", "mua", "hang",
            "san", "pham", "loai", "tui", "thung", "lon", "vien", "cai",
            "combo", "set", "kem", "bot", "dau", "tra", "ca", "phe",
            "com", "thit", "rau", "cu", "qua", "tuoi", "ngon", "moi", "va"
        )
    }
}

internal val ProductMemoryEntry.activeObservations: List<PriceObservation>
    get() = observations.orEmpty().asReversed().filter {
        !it.deleted && it.accountKey == accountKey && it.memoryId == memoryId
    }.sortedWith(priceObservationOrder)

private fun ProductMemoryEntry.withLegacyObservation(): ProductMemoryEntry {
    if (observations != null || lastConfirmedPrice <= 0L) return this
    val price = lastConfirmedPrice.toBigDecimal()
    return copy(observations = listOf(PriceObservation(
        "legacy:$memoryId", accountKey, memoryId, null, null, updatedAtMillis,
        lastPurchasedDateIso, lastMerchant, null, price, packageSize, packageUnit, price, null,
        source = PriceObservationSource.PERSONAL_HISTORY, provenance = ReceiptFieldProvenance.UNKNOWN
    )))
}

private fun ProductMemoryEntry.withObservations(history: List<PriceObservation>): ProductMemoryEntry {
    val entry = copy(observations = history)
    val active = entry.activeObservations
    val latest = active.firstOrNull()
    return entry.copy(
        lastConfirmedPrice = latest?.unitPrice?.toLong() ?: 0,
        averageConfirmedPrice = meanPrice(active.map { it.unitPrice }, 0)?.toLong() ?: 0,
        priceObservationCount = active.size,
        lastMerchant = latest?.merchant,
        lastPurchasedDateIso = latest?.purchasedDateIso,
        lastPurchasedDateLabel = latest?.purchasedDateIso?.take(10)
    )
}

private fun PriceObservation.corrected(price: BigDecimal) = copy(
    unitPrice = price,
    normalizedUnitPrice = if (quantity != null) normalizePurchasePrice(price, packageSize) else null,
    userEdited = true
)
