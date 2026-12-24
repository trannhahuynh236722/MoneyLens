package com.moneylens.app.data.smartsnap

import com.moneylens.app.data.ocr.ReceiptParser
import java.util.Locale

enum class ReceiptDocument(val labelVi: String, val canExtract: Boolean) {
    CLEAR("Đã nhận diện hóa đơn", true),
    INCOMPLETE("Hóa đơn chưa đầy đủ", true),
    POSSIBLE("Cần chọn vùng hóa đơn", false),
    UNRECOGNIZED("Chưa nhận diện được hóa đơn", false)
}

data class ReceiptScanExtraction(
    val merchant: String?,
    val date: String?,
    val totalAmount: Long?,
    val subtotalAmount: Long?,
    val discountAmount: Long?,
    val taxAmount: Long?,
    val itemSummaries: List<String>,
    val conflictingTotals: List<Long>,
    val rawText: String,
    val evidenceNotes: List<String>,
    val document: ReceiptDocument = ReceiptDocument.UNRECOGNIZED
) {
    val isReceipt: Boolean get() = document.canExtract
}

/**
 * Classifies receipt structure before Smart Receipt extracts items or Quick Scan prefills fields.
 * The legacy [ReceiptParser] supplies date parsing only.
 */
object ReceiptScanParser {

    internal enum class Role {
        HEADER, MERCHANT, RECEIPT_NUMBER, IDENTIFIER, DATE, TIME, COLUMNS, SUBTOTAL, DISCOUNT, VAT, TOTAL, PAYMENT, FOOTER, UNKNOWN
    }

    private fun labels(vararg labels: String) =
        Regex("^(?:${labels.joinToString("|")})(?=$|[^A-Z])")

    private val header = labels("HOA DON", "BIEN LAI", "PHIEU TINH TIEN", "PHIEU THANH TOAN", "BILL", "RECEIPT", "INVOICE")
    private val weakPaymentSlipTitle = Regex("""^PH?IEU\s+THA(?:N[H]?)?\s+TOAN\b""")
    private val number = labels("HD", "MA HD", "SO HD", "SO HOA DON", "HOA DON SO", "INVOICE NO", "BILL NO", "SO CT", "SO CHUNG TU", "MA DON")
    private val identifier = labels("MST", "MA SO THUE", "TEL", "HOTLINE", "DIEN THOAI", "BARCODE", "HSD", "NSX")
    private val date = labels("NGAY", "DATE")
    private val time = labels("GIO", "VAO LUC", "RA LUC", "TIME")
    private val merchant = labels("CUA HANG", "SIEU THI", "NHA HANG", "QUAN", "DIA CHI")
    private val columns = labels("TEN HANG", "TEN MON", "MAT HANG", "SAN PHAM", "DON GIA", "SO LUONG", "SL", "STT")
    private val subtotal = labels("TAM TINH", "SUBTOTAL", "TIEN HANG", "CONG TIEN HANG", "THANH TIEN")
    private val discount = labels("GIAM GIA", "CHIET KHAU", "KHUYEN MAI", "DISCOUNT", "VOUCHER")
    private val vat = labels("VAT", "THUE", "TAX", "GTGT", "DA (?:BAO )?GOM (?:VAT|THUE)", "CHUA (?:BAO GOM )?VAT", "INCL VAT", "EXCL VAT", "BAO GOM THUE", "CONG THUE")
    private val total = labels("TONG(?: CONG| TIEN| THANH TIEN| THANH TOAN| CAN THANH TOAN)", "TONG(?=\\s*[:\\d]|$)", "TONG TIEN THANH TOAN", "THANH TOAN", "CAN THANH TOAN", "PHAI THANH TOAN", "TOTAL", "AMOUNT DUE", "GRAND TOTAL")
    private val payment = labels("TIEN MAT", "TIEN THUA", "TIEN KHACH DUA", "KHACH (?:DUA|TRA|THANH TOAN)", "DA (?:TRA|THANH TOAN)", "HINH THUC THANH TOAN", "PHUONG THUC THANH TOAN", "THANH TOAN (?:BANG|TIEN MAT|THE|CHUYEN KHOAN|QR|MOMO|VNPAY|ZALOPAY)", "CHANGE", "CASH", "CHUYEN KHOAN", "VISA", "MOMO", "ZALOPAY", "VNPAY")
    private val footer = labels("CAM ON", "HEN GAP LAI", "THANK YOU", "WWW", "HTTP", "HTTPS")
    private val dateToken = Regex("""(?<!\d)\d{1,4}[/.-]\d{1,2}[/.-]\d{2,4}(?!\d)""")
    private val timeToken = Regex("""(?<!\d)\d{1,2}\s*[:hH]\s*\d{2}(?::\d{2})?(?!\d)""")
    internal val priceAtEnd = Regex("""(?<![\d.,])(?:\d{1,3}(?:[., ]\d{3})+|\d{4,7}|\d{1,4}(?:[.,]\d{1,2})?\s*k)\s*(?:₫|đ|d|vnd)?\s*$""", RegexOption.IGNORE_CASE)

    // Only normalize a label prefix. OCR substitutions must never change a monetary token.
    private val labelGlyphs = mapOf('0' to 'O', '1' to 'I', '|' to 'I', '5' to 'S', '4' to 'A')
    private val noisyTime = Regex("""^(?:(?:G[I]?[O]?|IO)\s*(?:VA[O]?|RA|IN)|VAO LUC|RA LUC)\b""")
    private val noisyNumber = Regex("""^(?:(?:S[O]?\s+|MA\s+)?H\s*D|SO PHIEU|SO BILL)\s*[:#.\-]?\s*\d""")
    private val noisyPayment = Regex("""^(?:T[I]?EN\s+(?:MA[T]?|TH[U]?A|KHA[CH]+)|KHA[CH]+\s+(?:DU[A]?|TR[A]?)|THA[NH]+\s+T[O]?A[N]?\s+(?:QR|THE|BAN[G]?|T[I]?EN)|DA\s+THA[NH]+\s+T[O]?A[N]?)\b""")
    private val noisySummary = Regex("""^(?:TO[N]?G\s+(?:CO[N]?G|THA[NH]+\s+T[O]?A[N]?|T[I]?EN)|CAN\s+THA[NH]+\s+T[O]?A[N]?)\b""")
    private val retailLabel = labels("BANG GIA", "BAO GIA", "GIA BAN", "GIA NIEM YET", "GIA KHUYEN MAI", "GIA", "PRICE", "KHOI LUONG", "THANH PHAN")

    internal fun possibleItemName(text: String): Boolean {
        val name = text.trim().trimEnd(':', '-', '.', ',', '|').trim()
        val letters = name.count(Char::isLetter)
        return letters >= 2 && letters >= name.count(Char::isDigit) &&
            name.split(Regex("""\s+""")).any { word -> word.count(Char::isLetter) >= 2 && word.none(Char::isDigit) } &&
            !name.endsWith(':') && !text.trimEnd().endsWith(':') &&
            !normalizeAsciiUpper(name).matches(Regex("VND|VN D|KG|ML|PCS|CAI|CHAI|HOP"))
    }

    internal fun role(line: String): Role {
        val normal = normalizeAsciiUpper(line).trim().replace(Regex("""\s+"""), " ")
        val amountStart = priceAtEnd.find(line)?.range?.first ?: normal.length
        val prefix = normalizeAsciiUpper(line.take(amountStart)).trim().replace(Regex("""\s+"""), " ").map { labelGlyphs[it] ?: it }.joinToString("")
        return when {
            noisyNumber.containsMatchIn(normal) || number.containsMatchIn(normal) || number.containsMatchIn(prefix) -> Role.RECEIPT_NUMBER
            header.containsMatchIn(normal) || header.containsMatchIn(prefix) -> Role.HEADER
            identifier.containsMatchIn(normal) -> Role.IDENTIFIER
            payment.containsMatchIn(normal) || noisyPayment.containsMatchIn(prefix) -> Role.PAYMENT
            total.containsMatchIn(normal) || noisySummary.containsMatchIn(prefix) -> Role.TOTAL
            subtotal.containsMatchIn(normal) -> Role.SUBTOTAL
            discount.containsMatchIn(normal) -> Role.DISCOUNT
            vat.containsMatchIn(normal) -> Role.VAT
            footer.containsMatchIn(normal) -> Role.FOOTER
            date.containsMatchIn(normal) || dateToken.containsMatchIn(line) -> Role.DATE
            time.containsMatchIn(normal) || noisyTime.containsMatchIn(prefix) || timeToken.containsMatchIn(line) -> Role.TIME
            columns.containsMatchIn(normal) &&
                (!normal.startsWith("SAN PHAM ") || priceAtEnd.find(line) == null) -> Role.COLUMNS
            retailLabel.containsMatchIn(normal) -> Role.IDENTIFIER
            merchant.containsMatchIn(normal) -> Role.MERCHANT
            else -> Role.UNKNOWN
        }
    }

    fun parse(rawText: String): ReceiptScanExtraction = SmartReceiptEngine.parse(rawText).toExtraction()

    internal fun parseSummary(rawText: String): ReceiptScanExtraction {
        val lines = rawText.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        val roles = lines.map(::role)
        val totals = linkedSetOf<Long>()
        var subtotalAmount: Long? = null
        var discountAmount: Long? = null
        var taxAmount: Long? = null

        for ((index, line) in lines.withIndex()) {
            val lineRole = roles[index]
            if (lineRole !in setOf(Role.TOTAL, Role.SUBTOTAL, Role.DISCOUNT, Role.VAT)) continue
            val amount = summaryAmount(lines, index) ?: continue
            when (lineRole) {
                Role.TOTAL -> totals.add(amount)
                Role.SUBTOTAL -> if (subtotalAmount == null) subtotalAmount = amount
                Role.DISCOUNT -> if (discountAmount == null) discountAmount = amount
                Role.VAT -> if (taxAmount == null) taxAmount = amount
                else -> Unit
            }
        }

        val hasHeader = Role.HEADER in roles
        val hasWeakTitle = lines.any { weakPaymentSlipTitle.containsMatchIn(normalizeAsciiUpper(it)) }
        val hasMetadata = roles.any { it == Role.RECEIPT_NUMBER || it == Role.DATE || it == Role.TIME }
        val hasTable = Role.COLUMNS in roles
        val firstSummary = roles.indexOfFirst { it == Role.TOTAL || it == Role.SUBTOTAL }
        val hasSummary = firstSummary >= 0
        val hasMoneySummary = totals.isNotEmpty() || subtotalAmount != null
        val firstBody = roles.indexOfFirst {
            it in setOf(Role.HEADER, Role.RECEIPT_NUMBER, Role.IDENTIFIER, Role.DATE, Role.TIME, Role.COLUMNS, Role.SUBTOTAL, Role.TOTAL)
        }
        val itemRows = (0 until (if (hasSummary) firstSummary else lines.size)).count { index ->
            val line = lines[index]
            roles[index] == Role.UNKNOWN && priceAtEnd.find(line)?.range?.first?.let { start ->
                possibleItemName(line.take(start))
            } == true
        }
        val hasStoreHeader = firstBody > 0 && roles.first() in setOf(Role.UNKNOWN, Role.MERCHANT) &&
            possibleItemName(lines.first()) && priceAtEnd.find(lines.first()) == null
        val hasFiscalId = Role.RECEIPT_NUMBER in roles
        val hasDatedSession = Role.DATE in roles && Role.TIME in roles
        val hasContact = roles.any { it == Role.IDENTIFIER }
        val looksLikeRetailListing = lines.any { line ->
            val normalized = normalizeAsciiUpper(line).trim()
            retailLabel.containsMatchIn(normalized) &&
                !(normalized.startsWith("GIA BAN") && Regex("""\b(SL|T[. ]?TIEN)\b""").containsMatchIn(normalized))
        }
        val hasTruncatedRow = lines.any { line ->
            Regex("""\p{L}.+\s\d{1,3}[.,]\d{2}$""").containsMatchIn(line)
        }
        val separateSections = hasFiscalId || hasDatedSession ||
            itemRows > 0 && (hasTable || hasMetadata || hasStoreHeader &&
                (hasContact || roles.first() == Role.MERCHANT || hasTruncatedRow)) || itemRows >= 2
        val hasTableAndHeader = hasHeader && (hasMetadata || hasTable || hasMoneySummary || itemRows > 0)
        val hasStructuredReceipt = !looksLikeRetailListing && (
            hasFiscalId && (hasTable || itemRows > 0) ||
            hasDatedSession && (hasTable || itemRows > 0)
        )
        val repeatsSummary = hasStoreHeader && totals.size > 1
        val hasStructuredSummary = hasMoneySummary && (!looksLikeRetailListing || hasFiscalId || hasDatedSession) &&
            (separateSections || repeatsSummary)
        val document = when {
            hasTableAndHeader || hasStructuredReceipt || hasStructuredSummary ->
                if (totals.size == 1) ReceiptDocument.CLEAR else ReceiptDocument.INCOMPLETE
            hasHeader || (!looksLikeRetailListing && (hasFiscalId || hasTable && (hasMetadata || itemRows > 0) ||
                hasWeakTitle && lines.any { priceAtEnd.find(it) != null })) ->
                ReceiptDocument.POSSIBLE
            else -> ReceiptDocument.UNRECOGNIZED
        }
        val isReceipt = document.canExtract
        val merchantHeader = lines.take(firstBody.coerceIn(0, 5)).filterIndexed { index, line ->
            (roles[index] == Role.UNKNOWN || roles[index] == Role.MERCHANT) &&
                !normalizeAsciiUpper(line).startsWith("DIA CHI") &&
                possibleItemName(line) && line.count(Char::isLetter) >= 3 && priceAtEnd.find(line) == null
        }
        val base = if (isReceipt) ReceiptParser.parseText(lines.joinToString("\n")) else null
        val conflicting = totals.toList().takeIf { isReceipt && it.size > 1 }.orEmpty()
        val totalAmount = totals.singleOrNull()?.takeIf { isReceipt }
        val notes = when {
            document == ReceiptDocument.POSSIBLE -> listOf("Có dấu hiệu hóa đơn. Hãy chụp gần hơn và để hóa đơn chiếm phần lớn khung hình.")
            !isReceipt -> listOf("Chưa nhận diện được hóa đơn. Hãy chụp lại, chụp sản phẩm hoặc nhập thủ công.")
            conflicting.isNotEmpty() -> listOf("Có nhiều mức tổng thanh toán khác nhau. Vui lòng xác nhận số tiền.")
            totalAmount != null -> listOf("Lấy từ dòng tổng thanh toán trên hóa đơn.")
            else -> listOf("Hóa đơn chưa đầy đủ. Chưa đọc được tổng thanh toán in trên hóa đơn.")
        }
        return ReceiptScanExtraction(
            merchant = merchantHeader.firstOrNull()?.takeIf { isReceipt },
            date = base?.date,
            totalAmount = totalAmount,
            subtotalAmount = subtotalAmount?.takeIf { isReceipt },
            discountAmount = discountAmount?.takeIf { isReceipt },
            taxAmount = taxAmount?.takeIf { isReceipt },
            itemSummaries = emptyList(),
            conflictingTotals = conflicting,
            rawText = rawText,
            evidenceNotes = notes,
            document = document
        )
    }

    internal fun summaryAmount(lines: List<String>, index: Int): Long? {
        val labelLine = lines[index]
        val inline = priceAtEnd.find(labelLine)?.value?.let(::extractVietnamesePriceFromLine)
        return inline ?: lines.getOrNull(index + 1)
            ?.takeIf { role(it) == Role.UNKNOWN && priceAtEnd.matches(it) }
            ?.let(::extractVietnamesePriceFromLine)
    }

    /**
     * Parses VND price tokens such as:
     * - "125.000", "125,000", "125 000 đ", "1.200.000 VND"
     * - "125k" / "45K"
     * Rejects dates, phone numbers, barcodes (>=8 uninterrupted digits without thousand separators),
     * weights (500g, 250ml), and percentages (8%, 10%).
     */
    internal fun extractVietnamesePriceFromLine(line: String): Long? {
        val noDates = line.replace(dateToken, " ")
        val noUnits = noDates.replace(timeToken, " ").replace(Regex("\\b\\d+(?:[.,]\\d+)?\\s*(?:g|kg|ml|l|lit|%|pcs|hop|chai|lon)\\b", RegexOption.IGNORE_CASE), " ")
        val noPhones = noUnits.replace(Regex("\\b(?:1900|1800|09|08|03|07|05)\\d{6,8}\\b"), " ")
        // Strip long contiguous barcode/MST sequences (8+ raw digits without separators)
        val noBarcodes = noPhones.replace(Regex("\\b\\d{8,14}\\b"), " ")

        // Support shorthand like 125k or 45.5k -> 125000 / 45500
        val kMatch = Regex("(?<!\\d)(\\d{1,4})(?:[.,](\\d{1,2}))?\\s*[kK]\\b").findAll(noBarcodes).lastOrNull()
        if (kMatch != null) {
            val whole = kMatch.groupValues[1].toLongOrNull() ?: 0L
            val fracStr = kMatch.groupValues[2]
            val fracVal = when (fracStr.length) {
                1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                else -> 0L
            }
            val amount = whole * 1000L + fracVal
            if (amount in 500L..1_000_000_000L) return amount
        }

        // Collapse space-grouped thousands like "60 000" or "1 200 000"
        val spaceCollapsed = Regex("\\b\\d{1,3}(?:\\s+\\d{3})+\\b").replace(noBarcodes) {
            it.value.replace(" ", "")
        }

        val groupedMatches = Regex("(?:(?<!\\d)\\d{1,3}(?:[.,]\\d{3})+(?!\\d)|\\b\\d{4,7}\\b)")
            .findAll(spaceCollapsed)
            .toList()
        for (match in groupedMatches.reversed()) {
            val cleaned = match.value.replace(".", "").replace(",", "").replace(" ", "")
            val parsed = cleaned.toLongOrNull()
            if (parsed != null && parsed in 500L..1_000_000_000L) {
                return parsed
            }
        }
        return null
    }

    internal fun normalizeAsciiUpper(text: String): String {
        val from = "àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđÀÁẠẢÃÂẦẤẬẨẪĂẰẮẶẲẴÈÉẸẺẼÊỀẾỆỂỄÌÍỊỈĨÒÓỌỎÕÔỒỐỘỔỖƠỜỚỢỞỠÙÚỤỦŨƯỪỨỰỬỮỲÝỴỶỸĐ"
        val to   = "aaaaaaaaaaaaaaaaaeeeeeeeeeeeiiiiiooooooooooooooooouuuuuuuuuuuyyyyydAAAAAAAAAAAAAAAAAEEEEEEEEEEEIIIIIOOOOOOOOOOOOOOOOOUUUUUUUUUUUYYYYYD"
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val idx = from.indexOf(ch)
            sb.append(if (idx >= 0) to[idx] else ch)
        }
        return sb.toString().uppercase(Locale.ROOT)
    }
}

internal fun SmartReceiptResult.toExtraction() = ReceiptScanExtraction(
    merchant = merchant,
    date = date,
    totalAmount = reconciliation.printedTotalVnd,
    subtotalAmount = subtotalVnd,
    discountAmount = discountVnd,
    taxAmount = taxVnd,
    itemSummaries = lineItems.map { it.rawLine },
    conflictingTotals = conflictingTotals,
    rawText = rawText,
    evidenceNotes = evidenceNotes,
    document = documentClass
)
