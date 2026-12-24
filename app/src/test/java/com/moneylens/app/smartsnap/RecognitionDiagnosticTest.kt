package com.moneylens.app.smartsnap

import com.moneylens.app.data.smartsnap.RecognitionDiagnostic as D
import com.moneylens.app.data.smartsnap.ReceiptRecognition
import org.junit.Assert.assertEquals
import org.junit.Test

class RecognitionDiagnosticTest {
    @Test fun distinguishesFailures() {
        assertEquals(D.OCR_UNRECOGNIZED, D.receipt(ReceiptRecognition.UNRECOGNIZED))
        assertEquals(D.UNKNOWN, D.receipt(null))
        assertEquals(D.CLOUD_DISABLED, D.cloud(503, "HYBRID_PROVIDER_DISABLED"))
        assertEquals(D.SERVICE_UNAVAILABLE, D.cloud(503))
        assertEquals(D.RATE_LIMITED, D.cloud(429))
        assertEquals(D.NETWORK_FAILURE, D.cloud(null, networkFailure = true))
        assertEquals(D.AUTH_REQUIRED, D.cloud(401))
        assertEquals(D.UNKNOWN, D.cloud(500))
    }
}
