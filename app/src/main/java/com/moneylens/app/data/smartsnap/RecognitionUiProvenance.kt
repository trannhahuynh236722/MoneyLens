package com.moneylens.app.data.smartsnap

internal data class RecognitionOcrText(val rawMlKit: String, val parserInput: String)

internal fun recognitionOcrText(draft: SnapDraftResult?): RecognitionOcrText =
    RecognitionOcrText(draft?.productRawOcr.orEmpty(), draft?.rawOcrPreview.orEmpty())

internal fun isCurrentRecognitionAttempt(started: String?, current: String?, result: String?): Boolean =
    started == current && started == result
