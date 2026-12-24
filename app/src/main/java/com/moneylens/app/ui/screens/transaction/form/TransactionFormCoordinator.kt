package com.moneylens.app.ui.screens.transaction.form

import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.FinanceStore
import com.moneylens.app.data.TransactionSaveResult
import com.moneylens.app.data.TransactionStore
import com.moneylens.app.data.allCategories
import com.moneylens.app.data.defaultExpenseName
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

internal const val MAX_LOCAL_TRANSACTION_AMOUNT = 999_999_999_999_999L
internal const val MAX_AMOUNT_DIGITS = 15
internal val MAX_REMOTE_TRANSACTION_AMOUNT = BigDecimal("9999999999999.99")
val ADD_TRANSACTION_QUICK_AMOUNTS = listOf(25_000L, 50_000L, 100_000L, 200_000L)

private val STRICT_FORM_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/uuuu")
    .withResolverStyle(ResolverStyle.STRICT)

/** Formats raw VND digits using dot separators every 3 digits (e.g. "1000" -> "1.000"). */
fun formatVnd(rawDigits: String): String {
    val digits = rawDigits.filter(Char::isDigit).trimStart('0')
    if (digits.isEmpty()) return "0"
    return digits.reversed().chunked(3).joinToString(".").reversed()
}

/**
 * Sanitizes freeform local VND input (including pasted formatted text like "125.000 đ")
 * into raw integer digits within [MAX_LOCAL_TRANSACTION_AMOUNT], never throwing or overflowing.
 */
fun sanitizeLocalAmountInput(rawInput: String, previousValid: String = ""): String {
    val digitsOnly = rawInput.filter(Char::isDigit).trimStart('0')
    if (digitsOnly.isEmpty()) return ""
    if (digitsOnly.length > MAX_AMOUNT_DIGITS) {
        return previousValid.filter(Char::isDigit).trimStart('0').take(MAX_AMOUNT_DIGITS)
    }
    val numeric = digitsOnly.toLongOrNull() ?: return previousValid.filter(Char::isDigit).trimStart('0')
    if (numeric > MAX_LOCAL_TRANSACTION_AMOUNT) {
        return previousValid.filter(Char::isDigit).trimStart('0')
    }
    return digitsOnly
}

/**
 * Sanitizes freeform remote VND input allowing up to 2 decimal places (`BigDecimal` scale 2)
 * within [MAX_REMOTE_TRANSACTION_AMOUNT]. Comma `,` is normalized to `.` when appropriate.
 */
fun sanitizeRemoteAmountInput(rawInput: String, previousValid: String = ""): String {
    val normalized = rawInput.replace(',', '.').filter { it.isDigit() || it == '.' }
    if (normalized.isEmpty()) return ""

    val firstDot = normalized.indexOf('.')
    val intRaw = if (firstDot >= 0) normalized.substring(0, firstDot) else normalized
    val fracRaw = if (firstDot >= 0) normalized.substring(firstDot + 1).filter(Char::isDigit).take(2) else ""

    val cleanInt = intRaw.filter(Char::isDigit).trimStart('0').let { stripped ->
        if (stripped.isEmpty() && firstDot >= 0) "0" else stripped
    }
    if (cleanInt.length > 13) {
        return previousValid
    }
    val result = if (firstDot >= 0) "$cleanInt.$fracRaw" else cleanInt
    if (result.isEmpty()) return ""
    if (result == "0.") return result
    val decimal = result.toBigDecimalOrNull() ?: return previousValid
    if (decimal > MAX_REMOTE_TRANSACTION_AMOUNT) return previousValid
    return result
}

data class VndTransformationResult(
    val transformedText: String,
    val originalToTransformed: IntArray,
    val transformedToOriginal: IntArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VndTransformationResult) return false
        return transformedText == other.transformedText &&
            originalToTransformed.contentEquals(other.originalToTransformed) &&
            transformedToOriginal.contentEquals(other.transformedToOriginal)
    }

    override fun hashCode(): Int {
        var result = transformedText.hashCode()
        result = 31 * result + originalToTransformed.contentHashCode()
        result = 31 * result + transformedToOriginal.contentHashCode()
        return result
    }
}

/**
 * Computes grouped VND display text ("350000" -> "350.000", "45000.50" -> "45.000,50")
 * alongside strictly monotonic offset mapping arrays for Compose visual transformation.
 */
fun buildVndVisualMapping(original: String, allowDecimal: Boolean): VndTransformationResult {
    if (original.isEmpty()) {
        return VndTransformationResult("", intArrayOf(0), intArrayOf(0))
    }
    val dotIndex = if (allowDecimal) original.indexOf('.') else -1
    val intPart = if (dotIndex >= 0) original.substring(0, dotIndex) else original
    val tailPart = if (dotIndex >= 0) original.substring(dotIndex) else ""

    val sb = StringBuilder(original.length + 6)
    val origToTrans = IntArray(original.length + 1)
    val transToOrigList = ArrayList<Int>(original.length + 8)

    origToTrans[0] = 0
    transToOrigList.add(0)

    val intLen = intPart.length
    for (i in 0 until intLen) {
        if (i > 0 && (intLen - i) % 3 == 0) {
            sb.append('.')
            transToOrigList.add(i)
        }
        sb.append(intPart[i])
        origToTrans[i + 1] = sb.length
        transToOrigList.add(i + 1)
    }

    if (dotIndex >= 0) {
        for (j in tailPart.indices) {
            val origIdx = dotIndex + j
            val ch = if (j == 0 && tailPart[j] == '.') ',' else tailPart[j]
            sb.append(ch)
            origToTrans[origIdx + 1] = sb.length
            transToOrigList.add(origIdx + 1)
        }
    }

    return VndTransformationResult(
        transformedText = sb.toString(),
        originalToTransformed = origToTrans,
        transformedToOriginal = transToOrigList.toIntArray()
    )
}

/** Appends digit input to raw amount state without allowing dots or leading zeros. */
fun appendAmountDigits(currentRawDigits: String, input: String): String {
    val digitsOnly = input.filter(Char::isDigit)
    val sanitizedCurrent = currentRawDigits.filter(Char::isDigit).trimStart('0')
    if (digitsOnly.isEmpty()) return sanitizedCurrent
    val candidate = (sanitizedCurrent + digitsOnly).trimStart('0')
    if (candidate.isEmpty()) return ""
    if (candidate.length > MAX_AMOUNT_DIGITS) return sanitizedCurrent
    val numeric = candidate.toLongOrNull() ?: return sanitizedCurrent
    if (numeric > MAX_LOCAL_TRANSACTION_AMOUNT) return sanitizedCurrent
    return candidate
}

/** Removes the last digit from raw amount state. */
fun deleteLastAmountDigit(currentRawDigits: String): String {
    val sanitized = currentRawDigits.filter(Char::isDigit).trimStart('0')
    return if (sanitized.isEmpty()) "" else sanitized.dropLast(1)
}

/** Clears raw amount state completely. */
fun clearAmountDigits(): String = ""

/** Returns quick VND amount suggestions tailored to the selected category and transaction type. */
fun quickAmountSuggestionsForCategory(
    category: String,
    type: TransactionTypeUi,
    recentTransactions: List<TransactionUi> = emptyList()
): List<Long> {
    val normalizedCategory = category.trim().lowercase()
    val categoryPresets = if (type == TransactionTypeUi.INCOME) {
        listOf(500_000L, 1_000_000L, 2_000_000L, 5_000_000L)
    } else {
        when (normalizedCategory) {
            "ăn uống" -> listOf(25_000L, 50_000L, 100_000L, 200_000L)
            "di chuyển" -> listOf(10_000L, 20_000L, 50_000L, 100_000L)
            "mua sắm" -> listOf(50_000L, 100_000L, 200_000L, 500_000L)
            "giải trí" -> listOf(50_000L, 100_000L, 200_000L, 300_000L)
            "nhà ở" -> listOf(500_000L, 1_000_000L, 2_000_000L, 5_000_000L)
            "sức khỏe" -> listOf(50_000L, 100_000L, 200_000L, 500_000L)
            "học tập" -> listOf(50_000L, 100_000L, 200_000L, 500_000L)
            else -> listOf(10_000L, 20_000L, 50_000L, 100_000L)
        }
    }

    val frequentFromHistory = recentTransactions
        .asSequence()
        .filter {
            it.type == type &&
                it.category.trim().equals(category.trim(), ignoreCase = true) &&
                it.amount in 1L..MAX_LOCAL_TRANSACTION_AMOUNT
        }
        .groupingBy { it.amount }
        .eachCount()
        .entries
        .sortedByDescending { it.value }
        .map { it.key }
        .take(2)

    return (frequentFromHistory + categoryPresets)
        .distinct()
        .take(4)
}

data class LoadedTransactionFormState(
    val title: String,
    val amount: String,
    val category: String,
    val type: TransactionTypeUi,
    val date: String,
    val note: String,
    val recordTime: String,
    val recordIcon: String,
    val selectedWalletId: String?,
    val hasImage: Boolean,
    val missingTransaction: Boolean
)

sealed interface TransactionBuildResult {
    data class Valid(val transaction: TransactionUi) : TransactionBuildResult
    data class ValidationError(val message: String) : TransactionBuildResult
    data class MissingTransaction(val message: String) : TransactionBuildResult
}

sealed interface FormSaveOutcome {
    data class Saved(val transaction: TransactionUi) : FormSaveOutcome
    data class PartialSuccessWalletFailed(val transaction: TransactionUi, val message: String) : FormSaveOutcome
    data class ValidationError(val message: String) : FormSaveOutcome
    data class MissingTransaction(val message: String) : FormSaveOutcome
    data class StorageError(val message: String) : FormSaveOutcome
}

fun loadTransactionFormInitialState(
    transactionId: Long?,
    initialCategory: String,
    transactions: List<TransactionUi>,
    financeState: FinanceState,
    defaultDate: String
): LoadedTransactionFormState {
    if (transactionId != null) {
        val original = transactions.find { it.id == transactionId }
        if (original == null) {
            return LoadedTransactionFormState(
                title = "",
                amount = "",
                category = "",
                type = TransactionTypeUi.EXPENSE,
                date = defaultDate,
                note = "",
                recordTime = "00:00",
                recordIcon = "restaurant",
                selectedWalletId = null,
                hasImage = false,
                missingTransaction = true
            )
        }
        return LoadedTransactionFormState(
            title = original.title,
            amount = original.amount.toString().filter(Char::isDigit).trimStart('0'),
            category = original.category,
            type = original.type,
            date = original.dateLabel,
            note = original.note.orEmpty(),
            recordTime = original.time,
            recordIcon = original.iconKey,
            selectedWalletId = financeState.assignments[original.id],
            hasImage = original.hasImage,
            missingTransaction = false
        )
    }

    val resolvedCategory = if (initialCategory.isBlank()) {
        financeState.defaultExpenseName(transactions)
    } else {
        initialCategory
    }
    val resolvedIcon = financeState.allCategories(transactions)
        .find { it.name == resolvedCategory && it.type == TransactionTypeUi.EXPENSE }
        ?.icon ?: "food"
    val defaultWallet = financeState.defaultWalletId?.takeIf { id ->
        financeState.wallets.any { it.id == id && !it.archived }
    }
    return LoadedTransactionFormState(
        title = "",
        amount = "",
        category = resolvedCategory,
        type = TransactionTypeUi.EXPENSE,
        date = defaultDate,
        note = "",
        recordTime = "00:00",
        recordIcon = resolvedIcon,
        selectedWalletId = defaultWallet,
        hasImage = false,
        missingTransaction = false
    )
}

fun buildValidatedTransactionForSave(
    transactionId: Long?,
    draftId: Long,
    existingTransactions: List<TransactionUi>,
    title: String,
    amountText: String,
    category: String,
    type: TransactionTypeUi,
    date: String,
    note: String,
    recordTime: String,
    recordIcon: String,
    hasImage: Boolean = false
): TransactionBuildResult {
    val original = if (transactionId != null) {
        existingTransactions.find { it.id == transactionId }
            ?: return TransactionBuildResult.MissingTransaction("Không tìm thấy giao dịch cần chỉnh sửa.")
    } else {
        null
    }

    val trimmedTitle = title.trim()

    val parsedAmount = amountText.trim().toLongOrNull()
    if (parsedAmount == null || parsedAmount <= 0L) {
        return TransactionBuildResult.ValidationError("Nhập số tiền lớn hơn 0.")
    }
    if (parsedAmount > MAX_LOCAL_TRANSACTION_AMOUNT) {
        return TransactionBuildResult.ValidationError("Số tiền tối đa là 999.999.999.999.999đ.")
    }

    val trimmedCategory = category.trim()
    if (trimmedCategory.isBlank()) {
        return TransactionBuildResult.ValidationError("Vui lòng chọn danh mục hợp lệ.")
    }

    val trimmedDate = date.trim()
    if (trimmedDate.isBlank()) {
        return TransactionBuildResult.ValidationError("Ngày giao dịch không được để trống.")
    }
    if (original == null || trimmedDate != original.dateLabel) {
        val validDate = runCatching { LocalDate.parse(trimmedDate, STRICT_FORM_DATE_FORMAT) }.isSuccess
        if (!validDate) {
            return TransactionBuildResult.ValidationError("Ngày giao dịch chưa đúng định dạng dd/MM/yyyy.")
        }
    }

    val sanitizedNote = note.trim().ifBlank { null }
    val built = if (original != null) {
        original.copy(
            title = trimmedTitle,
            category = trimmedCategory,
            amount = parsedAmount,
            type = type,
            dateLabel = trimmedDate,
            hasImage = original.hasImage || hasImage,
            note = sanitizedNote
        )
    } else {
        TransactionUi(
            id = draftId,
            title = trimmedTitle,
            category = trimmedCategory,
            amount = parsedAmount,
            type = type,
            dateLabel = trimmedDate,
            time = recordTime,
            merchant = null,
            iconKey = recordIcon,
            hasImage = hasImage,
            note = sanitizedNote,
            idempotencyKey = null
        )
    }
    return TransactionBuildResult.Valid(built)
}

suspend fun saveLocalTransactionForm(
    store: TransactionStore,
    finance: FinanceStore?,
    transactionId: Long?,
    draftId: Long,
    title: String,
    amountText: String,
    category: String,
    type: TransactionTypeUi,
    date: String,
    note: String,
    recordTime: String,
    recordIcon: String,
    selectedWalletId: String?,
    pendingAttachmentPath: String? = null,
    receiptsRootDir: File? = null
): FormSaveOutcome {
    if (store.loading || finance?.loading == true) {
        return FormSaveOutcome.StorageError("Đang tải dữ liệu giao dịch. Vui lòng thử lại.")
    }
    store.error?.let { err ->
        return FormSaveOutcome.StorageError("Lỗi dữ liệu giao dịch: $err")
    }

    val existingOriginal = transactionId?.let { id -> store.transactions.find { it.id == id } }
    val canAttachNewImage = !pendingAttachmentPath.isNullOrBlank() &&
        receiptsRootDir != null &&
        existingOriginal?.hasImage != true

    val buildResult = buildValidatedTransactionForSave(
        transactionId = transactionId,
        draftId = draftId,
        existingTransactions = store.transactions,
        title = title,
        amountText = amountText,
        category = category,
        type = type,
        date = date,
        note = note,
        recordTime = recordTime,
        recordIcon = recordIcon,
        hasImage = canAttachNewImage
    )

    val savedItem = when (buildResult) {
        is TransactionBuildResult.Valid -> buildResult.transaction
        is TransactionBuildResult.ValidationError -> return FormSaveOutcome.ValidationError(buildResult.message)
        is TransactionBuildResult.MissingTransaction -> return FormSaveOutcome.MissingTransaction(buildResult.message)
    }

    // Re-check existence immediately prior to persistence when editing so missing records cannot insert.
    if (transactionId != null && store.transactions.none { it.id == transactionId }) {
        return FormSaveOutcome.MissingTransaction("Không tìm thấy giao dịch cần chỉnh sửa.")
    }

    var copiedReceiptFile: File? = null
    if (canAttachNewImage) {
        val src = File(pendingAttachmentPath)
        if (!src.isFile || src.length() <= 0L) {
            return FormSaveOutcome.StorageError("Không đọc được ảnh đã chọn. Vui lòng chọn hoặc chụp lại ảnh.")
        }
        val copied = runCatching {
            val receiptsDir = File(receiptsRootDir, "receipts").apply { if (!exists()) mkdirs() }
            val dest = File(receiptsDir, "receipt_${savedItem.id}.jpg")
            src.inputStream().use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            check(dest.isFile && dest.length() > 0L)
            copiedReceiptFile = dest
        }.isSuccess
        if (!copied) {
            copiedReceiptFile?.delete()
            return FormSaveOutcome.StorageError("Không lưu được ảnh đính kèm. Giao dịch chưa được tạo.")
        }
    }

    return when (val result = store.save(savedItem)) {
        is TransactionSaveResult.Inserted, is TransactionSaveResult.Updated -> {
            if (copiedReceiptFile != null && !pendingAttachmentPath.isNullOrBlank()) {
                runCatching { File(pendingAttachmentPath).delete() }
            }
            val currentAssigned = finance?.state?.assignments?.get(savedItem.id)
            val assignErr = if (finance != null && currentAssigned != selectedWalletId) {
                finance.assignTransaction(savedItem.id, selectedWalletId)
            } else {
                null
            }
            if (assignErr != null) {
                FormSaveOutcome.PartialSuccessWalletFailed(
                    savedItem,
                    "Đã lưu giao dịch, nhưng chưa cập nhật được ví: $assignErr"
                )
            } else {
                FormSaveOutcome.Saved(savedItem)
            }
        }
        is TransactionSaveResult.AlreadyExists -> {
            copiedReceiptFile?.delete()
            FormSaveOutcome.StorageError("Giao dịch đã tồn tại với khóa này.")
        }
        is TransactionSaveResult.Conflict -> {
            copiedReceiptFile?.delete()
            FormSaveOutcome.StorageError(result.message)
        }
        is TransactionSaveResult.Error -> {
            copiedReceiptFile?.delete()
            FormSaveOutcome.StorageError(result.message)
        }
    }
}
