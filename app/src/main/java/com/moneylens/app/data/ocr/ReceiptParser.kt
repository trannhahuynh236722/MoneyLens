package com.moneylens.app.data.ocr

import java.text.Normalizer
import java.time.LocalDate
import java.util.regex.Pattern

data class ReceiptOcrResult(
    val merchant: String?,
    val date: String?,
    val amount: Long?,
    val note: String?,
    val rawText: String,
    val confidenceLabel: String,
    val isSuccess: Boolean
)

object ReceiptParser {

    fun parseText(rawText: String): ReceiptOcrResult {
        val trimmedRaw = rawText.trim()
        if (trimmedRaw.isBlank()) {
            return ReceiptOcrResult(
                merchant = null,
                date = null,
                amount = null,
                note = null,
                rawText = rawText,
                confidenceLabel = "Không nhận diện được",
                isSuccess = false
            )
        }

        val lines = trimmedRaw.lines().map { it.trim() }.filter { it.isNotBlank() }

        val merchant = extractMerchant(lines)
        val date = extractDate(lines)
        val (amount, isExplicitTotal) = extractAmountWithConfidence(lines)
        val note = extractNote(lines)

        val confidence = when {
            amount != null && amount > 0L && isExplicitTotal && (merchant != null || date != null) -> "Tin cậy cao"
            amount != null && amount > 0L -> "Cần kiểm tra"
            merchant != null || date != null -> "Cần kiểm tra"
            else -> "Không nhận diện được"
        }

        return ReceiptOcrResult(
            merchant = merchant,
            date = date,
            amount = amount,
            note = note,
            rawText = rawText,
            confidenceLabel = confidence,
            isSuccess = amount != null || merchant != null || date != null
        )
    }

    private fun extractMerchant(lines: List<String>): String? {
        val headerNoiseKeywords = listOf(
            "HOA DON", "HÓA ĐƠN", "BIEN LAI", "BIÊN LAI", "MA SO THUE", "MÃ SỐ THUẾ",
            "MST", "CỬA HÀNG TRƯỞNG", "WELCOME", "CHÀO MỪNG", "NGAY", "NGÀY", "SO:", "SỐ:",
            "TEL", "ĐIỆN THOẠI", "CAM ON", "CẢM ƠN", "HEN GAP LAI", "HẸN GẶP LẠI", "CHUC QUY KHACH",
            "DIA CHI", "ĐỊA CHỈ", "PHƯỜNG", "QUẬN", "TP.HCM", "HÀ NỘI"
        )

        val merchantKeywords = listOf(
            "CO.OPMART", "COOPMART", "HIGHLANDS", "PHÚC LONG", "PHUC LONG", "STARBUCKS",
            "KFC", "LOTTERIA", "CIRCLE K", "GS25", "BÁCH HÓA XANH", "BACH HOA XANH",
            "SIÊU THỊ", "SIEU THI", "CỬA HÀNG", "CUA HANG", "NHÀ HÀNG", "NHA HANG",
            "QUÁN", "QUAN", "CÀ PHÊ", "CA PHE", "COFFEE", "MART", "STORE", "BOUTIQUE", "BAKERY"
        )

        // First pass: match known merchant types
        for (i in 0 until lines.size.coerceAtMost(6)) {
            val line = lines[i]
            val normalized = removeAccents(line).uppercase()

            if (headerNoiseKeywords.any { normalized.contains(it) }) continue

            if (merchantKeywords.any { normalized.contains(it) }) {
                return cleanMerchantName(line)
            }
        }

        // Second pass: take the first non-noise, non-numeric, non-address line
        for (i in 0 until lines.size.coerceAtMost(5)) {
            val line = lines[i]
            val normalized = removeAccents(line).uppercase()

            if (headerNoiseKeywords.any { normalized.contains(it) }) continue
            if (line.length < 3) continue
            if (line.all { it.isDigit() || it.isWhitespace() || it == '-' || it == ':' || it == '.' }) continue
            if (normalized.startsWith("Q.") || normalized.startsWith("P.") || normalized.startsWith("ĐƯỜNG")) continue

            return cleanMerchantName(line)
        }

        return null
    }

    private fun cleanMerchantName(text: String): String {
        return text.trim()
            .replace(Regex("^(CỬA HÀNG|NHÀ HÀNG|QUÁN|CÀ PHÊ|SIÊU THỊ)\\s*-\\s*", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    private fun extractDate(lines: List<String>): String? {
        val datePattern1 = Pattern.compile("(?<!\\d)(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{2,4})(?!\\d)")
        val datePattern2 = Pattern.compile("(?<!\\d)(\\d{4})[/.-](\\d{1,2})[/.-](\\d{1,2})(?!\\d)")

        for (line in lines) {
            val matcher1 = datePattern1.matcher(line)
            if (matcher1.find()) {
                val d = matcher1.group(1)?.toIntOrNull() ?: 0
                val m = matcher1.group(2)?.toIntOrNull() ?: 0
                var y = matcher1.group(3)?.toIntOrNull() ?: 0
                if (y in 0..99) y += 2000

                val validDate = runCatching { LocalDate.of(y, m, d) }.getOrNull()
                if (validDate != null && y in 2020..2035) {
                    return String.format("%02d/%02d/%04d", d, m, y)
                }
            }

            val matcher2 = datePattern2.matcher(line)
            if (matcher2.find()) {
                val y = matcher2.group(1)?.toIntOrNull() ?: 0
                val m = matcher2.group(2)?.toIntOrNull() ?: 0
                val d = matcher2.group(3)?.toIntOrNull() ?: 0

                val validDate = runCatching { LocalDate.of(y, m, d) }.getOrNull()
                if (validDate != null && y in 2020..2035) {
                    return String.format("%02d/%02d/%04d", d, m, y)
                }
            }
        }

        return null
    }

    private fun extractAmountWithConfidence(lines: List<String>): Pair<Long?, Boolean> {
        val totalKeywords = listOf(
            "TONG CONG", "TỔNG CỘNG", "TONG TIEN", "TỔNG TIỀN", "TONG THANH TIEN", "TỔNG THÀNH TIỀN",
            "THANH TOAN", "THANH TOÁN", "CẦN THANH TOÁN", "CAN THANH TOAN", "TỔNG CẦN THANH TOÁN", "TOTAL", "AMOUNT DUE"
        )

        val excludeKeywords = listOf(
            "TAM TINH", "TẠM TÍNH", "SUBTOTAL", "GIAM GIA", "GIẢM GIÁ", "DISCOUNT",
            "VAT", "THUE", "THUẾ", "TIEN MAT", "TIỀN MẶT", "TIEN THUA", "TIỀN THỪA", "TIEN KHACH DUA", "TIỀN KHÁCH ĐƯA"
        )

        for (i in lines.indices) {
            val line = lines[i]
            val normalized = removeAccents(line).uppercase()

            val isTotalLine = totalKeywords.any { normalized.contains(it) }
            val isExcludedLine = excludeKeywords.any { normalized.contains(it) } && !normalized.contains("TỔNG CỘNG") && !normalized.contains("TONG CONG")

            if (isTotalLine && !isExcludedLine) {
                val parsed = parseCurrencyFromLine(line)
                if (parsed != null && parsed > 0L) return Pair(parsed, true)

                // Scan forward max 2 lines following total keyword
                val candidates = mutableListOf<Long>()
                for (j in i + 1 until (i + 3).coerceAtMost(lines.size)) {
                    val nextLine = lines[j]
                    val nextNormalized = removeAccents(nextLine).uppercase()
                    if (nextNormalized.contains("NGAY") || nextNormalized.contains("MST") || excludeKeywords.any { nextNormalized.contains(it) }) break

                    val nextParsed = parseCurrencyFromLine(nextLine)
                    if (nextParsed != null && nextParsed > 0L) {
                        candidates.add(nextParsed)
                    }
                }
                if (candidates.size == 1) {
                    return Pair(candidates.first(), true)
                } else if (candidates.size > 1) {
                    // Conflicting candidates: return null for user verification
                    return Pair(null, false)
                }
            }
        }

        // Strictly NO fallback to arbitrary largest number
        return Pair(null, false)
    }

    private fun parseCurrencyFromLine(line: String): Long? {
        // Strip dates first to avoid parsing 05/11/2026 as numeric currency
        val lineWithoutDates = line.replace(Regex("(?<!\\d)(\\d{1,4})[/.-](\\d{1,2})[/.-](\\d{2,4})(?!\\d)"), "")

        // Replace multi-group space separated numbers like "12 500 000 đ" or "1 200 000" or "60 000" -> strip internal spaces
        val spaceNumberRegex = Regex("\\b\\d{1,3}(?:\\s+\\d{3})+\\b")
        val normalizedSpaces = spaceNumberRegex.replace(lineWithoutDates) { match ->
            match.value.replace(" ", "")
        }

        // Exclude hotline/phone numbers starting with 1900, 1800, 09, 08, 03, 07, 05 with 8+ digits
        val lineWithoutPhones = normalizedSpaces.replace(Regex("\\b(1900|1800|09|08|03|07|05)\\d{6,8}\\b"), "")

        val cleanDigits = lineWithoutPhones.replace(Regex("[^0-9\\.,\\s]"), "").trim()
        if (cleanDigits.isBlank()) return null

        val tokens = cleanDigits.split(Regex("\\s+"))
        for (token in tokens.reversed()) {
            if (token.length < 3) continue
            // Ignore phone numbers or tax codes (e.g. 10+ digits starting with 0)
            if (token.length >= 10 && token.startsWith("0")) continue

            val numericOnly = token.replace(".", "").replace(",", "").replace(" ", "")
            val parsed = numericOnly.toLongOrNull()
            if (parsed != null && parsed in 500L..1_000_000_000L) {
                return parsed
            }
        }
        return null
    }

    private fun extractNote(lines: List<String>): String? {
        val excludeKeywords = listOf(
            "HOA DON", "HÓA ĐƠN", "BIEN LAI", "BIÊN LAI", "CẢM ƠN", "CAM ON",
            "TONG CONG", "TỔNG CỘNG", "THANH TOAN", "THANH TOÁN", "TIEN MAT", "TIỀN MẶT"
        )

        val itemLines = mutableListOf<String>()
        for (line in lines) {
            val normalized = removeAccents(line).uppercase()
            if (excludeKeywords.any { normalized.contains(it) }) continue
            if (line.length in 3..40 && line.any { it.isLetter() }) {
                itemLines.add(line)
            }
        }

        return if (itemLines.size > 1) {
            itemLines.drop(1).take(2).joinToString(", ")
        } else if (itemLines.isNotEmpty()) {
            itemLines.first()
        } else {
            null
        }
    }

    private fun removeAccents(text: String): String {
        var s = text
        val from = "àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđÀÁẠẢÃÂẦẤẬẨẪĂẰẮẶẲẴÈÉẸẺẼÊỀẾỆỂỄÌÍỊỈĨÒÓỌỎÕÔỒỐỘỔỖƠỜỚỢỞỠÙÚỤỦŨƯỪỨỰỬỮỲÝỴỶỸĐ"
        val to   = "aaaaaaaaaaaaaaaaaeeeeeeeeeeeiiiiiooooooooooooooooouuuuuuuuuuuyyyyydAAAAAAAAAAAAAAAAAEEEEEEEEEEEIIIIIOOOOOOOOOOOOOOOOOUUUUUUUUUUUYYYYYD"
        for (idx in from.indices) {
            s = s.replace(from[idx], to[idx])
        }
        return s
    }
}
