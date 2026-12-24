package com.moneylens.app.ui.screens.camera

import com.moneylens.app.data.smartsnap.BuddyState
import java.math.BigDecimal
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

internal enum class QaReviewStage { ImageSelected, Loading, Recognized, LocalRecognized, Unknown, Unavailable, Cancelled, Manual }

internal data class QaBuddyCopy(val tone: BuddyState, val title: String, val message: String)

internal fun qaBuddyCopy(stage: QaReviewStage, saved: Boolean = false): QaBuddyCopy {
    if (saved) return QaBuddyCopy(BuddyState.SAVED_SUCCESS, "Ghi nhận thành công", "Đã lưu giao dịch trong kho QA.")
    return when (stage) {
        QaReviewStage.ImageSelected -> QaBuddyCopy(BuddyState.ANALYZING, "Sẵn sàng nhận diện",
            "Ảnh đã chọn. Mình sẵn sàng nhận diện nhé!")
        QaReviewStage.Loading -> QaBuddyCopy(BuddyState.ANALYZING, "Đang phân tích",
            "Đợi mình một chút, mình đang nhận diện sản phẩm nhé!")
        QaReviewStage.Recognized -> QaBuddyCopy(BuddyState.RECOGNIZED_SUCCESS, "Đã nhận diện",
            "Mình đã nhận ra sản phẩm rồi! Bạn kiểm tra lại nhé!")
        QaReviewStage.LocalRecognized -> QaBuddyCopy(BuddyState.NEEDS_USER_REVIEW, "Cần bạn kiểm tra",
            "Mình đã đọc được thông tin trên sản phẩm. Bạn kiểm tra lại giúp mình nhé!")
        QaReviewStage.Unknown -> QaBuddyCopy(BuddyState.PRODUCT_NOT_IDENTIFIED, "Chưa nhận diện được",
            "Bạn có thể chọn ảnh khác hoặc nhập thông tin nhé!")
        QaReviewStage.Unavailable -> QaBuddyCopy(BuddyState.PRODUCT_NOT_IDENTIFIED, "AI tạm thời không khả dụng",
            "Bạn vẫn có thể nhập thông tin chi tiêu nhé!")
        QaReviewStage.Cancelled -> QaBuddyCopy(BuddyState.ANALYZING, "Đã hủy nhận diện",
            "Bạn có thể chọn ảnh khác hoặc nhập thông tin nhé!")
        QaReviewStage.Manual -> QaBuddyCopy(BuddyState.NEEDS_USER_REVIEW, "Nhập thông tin",
            "Bạn điền thông tin chi tiêu giúp mình nhé!")
    }
}

internal class QaAmountRules(
    val currency: Currency,
    private val locale: Locale
) {
    val fractionDigits = currency.defaultFractionDigits.coerceIn(0, 2)
    private val symbols = DecimalFormatSymbols.getInstance(locale)
    private val decimal = symbols.decimalSeparator
    private val group = symbols.groupingSeparator.let { if (it.isWhitespace() || Character.isSpaceChar(it)) ' ' else it }
    private val alternateDecimal = if (decimal == '.') ',' else '.'

    fun parse(raw: String): BigDecimal? {
        if (raw.length !in 1..32) return null
        val text = raw.trim().map {
            when {
                it.isDigit() -> it.digitToInt().digitToChar()
                it == '\u00a0' || it == '\u202f' -> ' '
                else -> it
            }
        }.joinToString("")
        val canonical = when {
            decimal in text -> parseDecimal(text, decimal)
            else -> integer(text) ?: parseDecimal(text, alternateDecimal)
        } ?: return null
        return canonical.toBigDecimalOrNull()?.takeIf { it.signum() > 0 && it <= maxAmount }
    }

    private fun parseDecimal(text: String, separator: Char): String? {
        if (fractionDigits == 0 || text.count { it == separator } != 1) return null
        val whole = text.substringBefore(separator)
        val fraction = text.substringAfter(separator)
        if (fraction.length !in 1..fractionDigits || !fraction.all { it in '0'..'9' }) return null
        val digits = if (whole.isEmpty()) "0" else integer(whole) ?: return null
        return "$digits.$fraction"
    }

    private fun integer(text: String): String? {
        if (text.isNotEmpty() && text.all { it in '0'..'9' }) return text
        val parts = text.split(group)
        if (parts.size < 2 || parts.first().length !in 1..3 ||
            parts.drop(1).any { it.length != 3 } ||
            parts.any { part -> part.any { it !in '0'..'9' } }
        ) return null
        return parts.joinToString("")
    }

    fun format(value: BigDecimal): String = NumberFormat.getCurrencyInstance(locale).apply {
        currency = this@QaAmountRules.currency
        minimumFractionDigits = fractionDigits
        maximumFractionDigits = fractionDigits
    }.format(value)

    private companion object {
        val maxAmount = BigDecimal("9999999999999.99")
    }
}

// The QA account API exposes a timezone and currency, with no locale field.
internal fun QaVisionAccount.amountRules(fallbackLocale: Locale = Locale.getDefault()): QaAmountRules {
    val locale = when (timeZone) {
        "Asia/Ho_Chi_Minh" -> Locale.forLanguageTag("vi-VN")
        "America/Los_Angeles" -> Locale.US
        else -> fallbackLocale
    }
    return QaAmountRules(Currency.getInstance(currency), locale)
}

internal fun qaReplayDisplayTitle(fixture: String, result: QaVisionResult): String? {
    // This one locked replay's existing response names the product "Chuột máy tính".
    // Keep the adapter's canonical title separately and leave all other titles untouched.
    return if (approvedQaReplays[fixture] == "RW-ELEC-01" &&
        result.source == "HISTORICAL_RESPONSE_REPLAY" && result.title == "Chuột"
    ) "Chuột máy tính" else result.title
}
