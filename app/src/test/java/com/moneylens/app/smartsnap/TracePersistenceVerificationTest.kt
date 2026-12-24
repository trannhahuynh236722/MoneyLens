package com.moneylens.app.smartsnap

import com.moneylens.app.data.smartsnap.ProductRecognitionTrace
import com.moneylens.app.data.smartsnap.TraceSaveResult
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TracePersistenceVerificationTest {
    @get:Rule val folder = TemporaryFolder()

    private fun trace() = requireNotNull(ProductRecognitionTrace.create(ProductRecognitionTrace.newAttemptId(), true))

    @Test fun saveVerifiesReadBackAndRejectsDuplicate() {
        val trace = trace()
        trace.record("OCR", null, mapOf("rawOcr" to "A < B & C"))
        val saved = trace.saveVerified(folder.root) as TraceSaveResult.Saved
        val file = File(File(folder.root, ProductRecognitionTrace.DIRECTORY), saved.fileName)
        assertEquals(trace.attemptId, saved.attemptId)
        assertTrue(saved.partial)
        val bytes = file.readBytes()
        assertEquals(saved.size, bytes.size)
        assertEquals(saved.sha256, ProductRecognitionTrace.hashBytes(bytes))
        assertFalse(ProductRecognitionTrace.verify(bytes, ProductRecognitionTrace.newAttemptId(), 1))
        assertFalse(ProductRecognitionTrace.verify("{}".toByteArray(), trace.attemptId, 1))
        assertFalse(ProductRecognitionTrace.verify(bytes.toString(Charsets.UTF_8)
            .replace("\"sequence\":0", "\"sequence\":5").toByteArray(), trace.attemptId, 1))
        assertEquals(TraceSaveResult.Failed("FILE_ALREADY_EXISTS"), trace.saveVerified(folder.root))
        assertArrayEquals(bytes, file.readBytes())
    }

    @Test fun localFailuresAreTypedAndDoNotReplaceExistingFiles() {
        val trace = trace()
        assertEquals(TraceSaveResult.Failed("EMPTY_STAGES"), trace.saveVerified(folder.root))
        val occupied = File(folder.root, ProductRecognitionTrace.DIRECTORY).apply { writeText("sentinel") }
        trace.record("OCR", null, mapOf("text" to "synthetic"))
        assertEquals(TraceSaveResult.Failed("DIRECTORY_CREATE_FAILED"), trace.saveVerified(folder.root))
        assertEquals("sentinel", occupied.readText())
    }

    @Test fun sizeCapUsesPersistedByteCount() {
        val trace = trace()
        trace.record("OCR", null, mapOf("text" to "é".repeat(510_000)))
        assertEquals(TraceSaveResult.Failed("FILE_TOO_LARGE"), trace.saveVerified(folder.root))
        assertFalse(File(folder.root, ProductRecognitionTrace.DIRECTORY).exists())
    }
}
