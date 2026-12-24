package com.moneylens.app.data

import android.content.Context
import com.moneylens.app.data.smartsnap.PendingPriceLearning
import com.moneylens.app.data.smartsnap.PriceLearningJournal
import com.moneylens.app.data.smartsnap.SnapDraftResult
import com.moneylens.app.data.smartsnap.reviewedPrices
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

sealed class ReceiptSaveResult {
    data class Success(val transactionId: Long) : ReceiptSaveResult()
    data class Error(val message: String) : ReceiptSaveResult()
}

class ReceiptSaveRepository(
    private val transactionStore: TransactionStore,
    private val financeStore: FinanceStore?,
    private val context: Context
) {
    private companion object {
        val saveMutex = Mutex()
    }

    suspend fun saveReceiptTransaction(
        draftId: Long,
        amount: Long,
        title: String,
        categoryName: String,
        dateLabel: String,
        timeLabel: String,
        merchantName: String?,
        noteText: String?,
        selectedWalletId: String?,
        photoPath: String,
        isProductScan: Boolean = false,
        items: List<com.moneylens.app.ui.screens.transaction.TransactionItemUi> = emptyList(),
        receiptBreakdown: com.moneylens.app.ui.screens.transaction.ReceiptBreakdownUi? = null,
        priceDraft: SnapDraftResult? = null
    ): ReceiptSaveResult = saveMutex.withLock {
        // 1. Store Loading & Error State Check
        if (transactionStore.loading || financeStore?.loading == true) {
            return ReceiptSaveResult.Error("Hệ thống đang tải dữ liệu. Vui lòng thử lại trong giây lát.")
        }
        if (transactionStore.error != null) {
            return ReceiptSaveResult.Error("Lỗi dữ liệu giao dịch: ${transactionStore.error}")
        }
        if (financeStore?.error != null) {
            return ReceiptSaveResult.Error("Lỗi dữ liệu tài chính: ${financeStore.error}")
        }

        val idempotencyKey = if (isProductScan) "product_$draftId" else "draft_$draftId"

        val finance = financeStore
            ?: return ReceiptSaveResult.Error("Không có dữ liệu ví.")
        if (selectedWalletId.isNullOrBlank() || finance.state.wallets.none { it.id == selectedWalletId && !it.archived }) {
            return ReceiptSaveResult.Error("Ví thanh toán không tồn tại hoặc đã bị lưu trữ.")
        }

        val journal by lazy { PriceLearningJournal(context) }

        suspend fun learnPrice(saved: TransactionUi) {
            if (priceDraft?.accountKey != "local") return
            journal.confirm("local", PriceLearningJournal.localAttempt(idempotencyKey, saved.id),
                saved.id, saved.items, saved.title, saved.amount.toBigDecimal()) { true }
        }

        suspend fun completeExisting(existing: TransactionUi): ReceiptSaveResult {
            if (existing.amount != amount || existing.title != title.trim() ||
                existing.category != categoryName.trim() || existing.dateLabel != dateLabel ||
                existing.time != timeLabel || existing.merchant != merchantName?.trim()?.ifBlank { null } ||
                existing.note != noteText?.trim()?.ifBlank { null } ||
                existing.type != TransactionTypeUi.EXPENSE || existing.hasImage != photoPath.isNotBlank()) {
                return ReceiptSaveResult.Error("Conflict: cùng khóa nhưng nội dung yêu cầu khác.")
            }
            if (existing.hasImage) {
                val ownedImage = File(context.filesDir, "receipts/receipt_${existing.id}.jpg")
                val source = File(photoPath)
                val imageMatches = withContext(Dispatchers.IO) {
                    runCatching {
                        check(ownedImage.isFile && ownedImage.length() > 0)
                        if (source.isFile) {
                            fun digest(file: File): List<Byte> {
                                val md = java.security.MessageDigest.getInstance("SHA-256")
                                file.inputStream().use { input ->
                                    val buffer = ByteArray(8192)
                                    var count = input.read(buffer)
                                    while (count >= 0) {
                                        if (count > 0) md.update(buffer, 0, count)
                                        count = input.read(buffer)
                                    }
                                }
                                return md.digest().toList()
                            }
                            check(digest(source) == digest(ownedImage))
                        }
                    }.isSuccess
                }
                if (!imageMatches) return ReceiptSaveResult.Error("Conflict: ảnh hóa đơn không khớp hoặc bị thiếu.")
            }
            val assigned = finance.state.assignments[existing.id]
            if (assigned != null && assigned != selectedWalletId) {
                return ReceiptSaveResult.Error("Conflict: giao dịch đã thuộc ví khác.")
            }
            if (assigned == null) {
                val failure = finance.assignTransaction(existing.id, selectedWalletId)
                if (failure != null) return ReceiptSaveResult.Error("Không thể gán ví ($failure).")
            }
            if (finance.state.assignments[existing.id] != selectedWalletId) {
                return ReceiptSaveResult.Error("Không xác minh được ví giao dịch.")
            }
            learnPrice(existing)
            return ReceiptSaveResult.Success(existing.id)
        }
        transactionStore.transactions.find { it.idempotencyKey == idempotencyKey }?.let {
            return completeExisting(it)
        }

        // 3. Input Validations
        val trimmedTitle = title.trim()
        if (trimmedTitle.isBlank()) {
            return ReceiptSaveResult.Error("Tên giao dịch không được để trống.")
        }
        if (amount !in 1..999_999_999_999_999L) {
            return ReceiptSaveResult.Error("Số tiền phải lớn hơn 0đ và tối đa 999.999.999.999.999đ.")
        }

        // Validate Date strictly
        val dateParts = dateLabel.split("/")
        val parsedDate = if (dateParts.size == 3) {
            val d = dateParts[0].toIntOrNull() ?: 0
            val m = dateParts[1].toIntOrNull() ?: 0
            val y = dateParts[2].toIntOrNull() ?: 0
            runCatching { LocalDate.of(y, m, d) }.getOrNull()
        } else null

        if (parsedDate == null || parsedDate.year !in 2020..2035) {
            return ReceiptSaveResult.Error("Ngày giao dịch chưa đúng định dạng dd/MM/yyyy.")
        }

        // Validate Category strictly (must exist in active EXPENSE categories)
        val financeState = financeStore?.state ?: FinanceState()
        val allCategories = financeState.allCategories(transactionStore.transactions)
        val categoryObj = allCategories.find {
            it.name.equals(categoryName.trim(), ignoreCase = true) && it.type == TransactionTypeUi.EXPENSE && !it.archived
        }
        if (categoryObj == null) {
            return ReceiptSaveResult.Error("Vui lòng chọn danh mục chi tiêu hợp lệ.")
        }

        // Validate Wallet strictly (must select an active non-archived wallet)
        if (selectedWalletId.isNull_or_blank()) {
            return ReceiptSaveResult.Error("Vui lòng chọn ví thanh toán hợp lệ trước khi lưu giao dịch.")
        }
        val walletObj = financeState.wallets.find { it.id == selectedWalletId }
        if (walletObj == null || walletObj.archived) {
            return ReceiptSaveResult.Error("Ví thanh toán đã chọn không tồn tại hoặc đã bị lưu trữ. Vui lòng chọn ví khác.")
        }

        // 4. Collision-free Unique Transaction ID
        var uniqueTxId = if (draftId > 0 && transactionStore.transactions.none { it.id == draftId }) draftId else System.currentTimeMillis()
        while (transactionStore.transactions.any { it.id == uniqueTxId }) {
            uniqueTxId++
        }

        // 5. Image Canonical Path Boundary Safety & Overwrite Protection
        val srcFile = File(photoPath)
        val cacheCanonical = runCatching { context.cacheDir.canonicalPath + File.separator }.getOrNull()
        val filesCanonical = runCatching { context.filesDir.canonicalPath + File.separator }.getOrNull()

        val isAppPrivateFile = runCatching {
            val srcCanonical = srcFile.canonicalPath
            (cacheCanonical != null && srcCanonical.startsWith(cacheCanonical)) ||
                    (filesCanonical != null && srcCanonical.startsWith(filesCanonical))
        }.getOrDefault(false)

        val destDir = File(context.filesDir, "receipts").apply { if (!exists()) mkdirs() }
        val destFile = File(destDir, "receipt_${uniqueTxId}.jpg")

        var newlyCreatedPhotoFile: File? = null
        val persistentPhotoSaved = if (photoPath.isNotBlank()) {
            val copied = withContext(Dispatchers.IO) {
                runCatching {
                    require(isAppPrivateFile && srcFile.isFile && srcFile.length() > 0)
                    // Atomic reservation: an existing destination is never ours.
                    check(destFile.createNewFile())
                    newlyCreatedPhotoFile = destFile
                    srcFile.inputStream().use { input ->
                        destFile.outputStream().use { output -> input.copyTo(output) }
                    }
                    check(destFile.length() > 0)
                }.isSuccess
            }
            if (!copied) {
                newlyCreatedPhotoFile?.delete()
                return ReceiptSaveResult.Error("Không lưu được ảnh hóa đơn; giao dịch chưa được tạo.")
            }
            true
        } else false

        // 6. Create TransactionUi object with distinct merchant, note, and idempotencyKey
        val savedItem = TransactionUi(
            id = uniqueTxId,
            title = trimmedTitle,
            category = categoryObj.name,
            amount = amount,
            type = TransactionTypeUi.EXPENSE,
            dateLabel = dateLabel,
            time = timeLabel,
            merchant = merchantName?.trim()?.ifBlank { null },
            iconKey = categoryObj.icon,
            hasImage = persistentPhotoSaved,
            note = noteText?.trim()?.ifBlank { null },
            idempotencyKey = idempotencyKey,
            items = items,
            receiptBreakdown = receiptBreakdown
        )

        // 7. Multi-step Save & Rollback Error Handling
        fun cleanUnreferencedPhoto() {
            if (transactionStore.transactions.none { it.id == uniqueTxId && it.hasImage }) {
                newlyCreatedPhotoFile?.delete()
            }
        }
        if (priceDraft?.accountKey == "local" && !journal.prepare(PendingPriceLearning(
                "local", PriceLearningJournal.localAttempt(idempotencyKey, uniqueTxId), uniqueTxId,
                selectedWalletId, priceDraft.transactionDateIso, savedItem.merchant,
                priceDraft.reviewedPrices(items, savedItem.title, amount.toBigDecimal(), categoryName = categoryObj.name)
            ))) {
            cleanUnreferencedPhoto()
            return ReceiptSaveResult.Error("Không thể lưu bằng chứng giá trước khi tạo giao dịch.")
        }
        when (val result = transactionStore.insertNewTransaction(savedItem)) {
            is TransactionSaveResult.Inserted -> Unit
            is TransactionSaveResult.AlreadyExists -> {
                cleanUnreferencedPhoto()
                return completeExisting(result.existingItem)
            }
            is TransactionSaveResult.Conflict -> {
                cleanUnreferencedPhoto()
                return ReceiptSaveResult.Error("Conflict: ${result.message}")
            }
            is TransactionSaveResult.Error -> {
                cleanUnreferencedPhoto()
                return ReceiptSaveResult.Error(result.message)
            }
            is TransactionSaveResult.Updated -> {
                // An insert implementation must never update; preserve any referenced image.
                cleanUnreferencedPhoto()
                return ReceiptSaveResult.Error("INSERT không hợp lệ: đã nhận Updated.")
            }
        }

        // Step 2: Assign transaction to Wallet in FinanceStore
        if (financeStore != null) {
            val assignError = financeStore.assignTransaction(uniqueTxId, selectedWalletId)
            if (assignError != null || financeStore.state.assignments[uniqueTxId] != selectedWalletId) {
                val rollbackOk = transactionStore.delete(uniqueTxId)
                if (rollbackOk && newlyCreatedPhotoFile != null && newlyCreatedPhotoFile!!.exists()) {
                    withContext(Dispatchers.IO) { runCatching { newlyCreatedPhotoFile!!.delete() } }
                }
                return if (rollbackOk) {
                    ReceiptSaveResult.Error("Không gán được ví cho giao dịch ($assignError). Đã hủy lưu để bảo toàn dữ liệu.")
                } else {
                    ReceiptSaveResult.Error("Không gán được ví cho giao dịch ($assignError). CẢNH BÁO: Giao dịch chưa thể tự động hủy bỏ. Vui lòng kiểm tra lại danh sách giao dịch.")
                }
            }
        }


        learnPrice(savedItem)

        // Clean up temporary cache receipt file on success ONLY if inside cacheDir
        if (isAppPrivateFile && cacheCanonical != null && runCatching { srcFile.canonicalPath.startsWith(cacheCanonical) }.getOrDefault(false)) {
            withContext(Dispatchers.IO) {
                runCatching { srcFile.delete() }
            }
        }

        return ReceiptSaveResult.Success(uniqueTxId)
    }

    private fun String?.isNull_or_blank(): Boolean = this == null || this.trim().isEmpty()
}
