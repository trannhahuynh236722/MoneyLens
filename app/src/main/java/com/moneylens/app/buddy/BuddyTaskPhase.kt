package com.moneylens.app.buddy

internal enum class BuddyTaskPhase(val eventKey: String) {
    RECEIPT_SCAN("receipt_ocr_started"),
    PRODUCT_SCAN("product_recognition_started"),
    PROCESSING("request_pending"),
    THINKING("user_idle_thought"),
    ANSWERING("assistant_answer_visible"),
    SUCCESS("transaction_saved_confirmed"),
    ERROR("request_failed")
}
