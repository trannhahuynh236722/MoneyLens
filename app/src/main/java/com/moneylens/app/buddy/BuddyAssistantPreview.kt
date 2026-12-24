package com.moneylens.app.buddy

import java.util.Locale
import kotlinx.coroutines.delay

internal enum class BuddyAssistantMode(val title: String) {
    CHAT("Chat AI"),
    TRANSLATE("Dịch nhanh")
}

internal enum class BuddyTranslationDirection(val label: String, val example: String, val outputLocale: Locale) {
    EN_VI("Anh sang Việt", "Good morning", Locale.forLanguageTag("vi-VN")),
    VI_EN("Việt sang Anh", "Cảm ơn", Locale.US)
}

internal sealed interface BuddyAssistantResult {
    data class Reply(val text: String, val locale: Locale) : BuddyAssistantResult
    data class Unsupported(val message: String) : BuddyAssistantResult
}

/** Offline fixtures. No account, transaction store, network client, or persistence is available here. */
internal object BuddyAssistantPreview {
    const val CAMERA_PROMPT = "Mở camera như thế nào?"
    const val ADD_PROMPT = "Thêm giao dịch như thế nào?"

    private val translations = mapOf(
        "hello" to "Xin chào",
        "good morning" to "Chào buổi sáng",
        "thank you" to "Cảm ơn",
        "goodbye" to "Tạm biệt"
    )

    suspend fun respond(
        mode: BuddyAssistantMode,
        input: String,
        direction: BuddyTranslationDirection
    ): BuddyAssistantResult {
        delay(650)
        val normalized = normalize(input)
        return when (mode) {
            BuddyAssistantMode.CHAT -> {
                val reply = when (normalized) {
                    normalize(CAMERA_PROMPT) -> "Trên Home, chạm Camera hoặc chọn Quét hóa đơn trong phần Thêm nhanh."
                    normalize(ADD_PROMPT) -> "Trên Home, chọn Thêm. Bạn tự kiểm tra và xác nhận giao dịch trong biểu mẫu."
                    else -> return BuddyAssistantResult.Unsupported("Chế độ thử nghiệm chỉ trả lời hai câu hỏi mẫu phía trên.")
                }
                BuddyAssistantResult.Reply(reply, Locale.forLanguageTag("vi-VN"))
            }
            BuddyAssistantMode.TRANSLATE -> {
                val reply = when (direction) {
                    BuddyTranslationDirection.EN_VI -> translations[normalized]
                    BuddyTranslationDirection.VI_EN -> translations.entries
                        .firstOrNull { normalize(it.value) == normalized }?.key?.replaceFirstChar { it.titlecase(Locale.ROOT) }
                } ?: return BuddyAssistantResult.Unsupported("Câu này chưa có trong bộ mẫu thử nghiệm. Hãy thử câu mẫu phía trên.")
                BuddyAssistantResult.Reply(reply, direction.outputLocale)
            }
        }
    }

    private fun normalize(input: String) = input.trim().trimEnd('.', '?', '!').trimEnd().lowercase(Locale.ROOT)
}
