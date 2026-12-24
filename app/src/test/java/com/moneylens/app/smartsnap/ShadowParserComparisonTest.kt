package com.moneylens.app.smartsnap

import com.google.gson.JsonParser
import com.moneylens.app.data.smartsnap.*
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class ShadowParserComparisonTest {
    private val id = ProductRecognitionTrace.newAttemptId()
    private val text = "Đồi\nMây\nTrà sen\n250 g"
    private val lines = text.lines().mapIndexed { i, line ->
        SemanticProductCandidate.SourceLine("L$i", OcrLineBox(line, 30, 25 + i * 34, 145, 48 + i * 34), i)
    }
    private val input = ShadowOcrEvidence(id, text, text,
        SemanticProductCandidate.SpatialInput(lines, 640, 480, "ROI_PIXELS", id, text),
        null, null, null, null)
    private val v1 = ProductScanParser.parse(emptyList(), text, emptyList())

    @Test fun realParsersAndPersistenceUseSameAttempt() {
        val comparison = ShadowParserEvaluator.compare(input, v1, emptyList(), emptyList())
        assertEquals("COMPLETE", comparison.status)
        assertEquals(listOf("V1", "V2", "P3"), comparison.results.map { it.parser })
        assertEquals(v1.productName ?: "UNKNOWN", comparison.results[0].fields["Tên sản phẩm"])
        assertEquals("Đồi Mây", comparison.results[2].fields["Thương hiệu"])
        assertEquals(3, comparison.results.map { it.inputHash }.distinct().size)
        val trace = checkNotNull(ProductRecognitionTrace.create(id, true))
        trace.record("PARSER", ProductRecognitionTrace.hash(text), mapOf("threeWayComparisonV1" to comparison))
        val root = Files.createTempDirectory("parser-comparison-test").toFile()
        try {
            val saved = trace.saveVerified(root) as TraceSaveResult.Saved
            val file = root.resolve(ProductRecognitionTrace.DIRECTORY).resolve("attempt-$id.json")
            assertEquals(saved.sha256, ProductRecognitionTrace.hashBytes(file.readBytes()))
            val payload = JsonParser.parseString(file.readText()).asJsonObject
                .getAsJsonArray("stages")[0].asJsonObject.getAsJsonObject("evidence")
                .getAsJsonObject("threeWayComparisonV1")
            assertEquals(id, payload.get("attemptId").asString)
            assertEquals(comparison.evidenceHash, payload.get("evidenceHash").asString)
            assertEquals(3, payload.getAsJsonArray("results").size())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun missingGeometryAndIndependentFailuresRemainPartial() {
        val missing = ShadowParserEvaluator.compare(input.copy(spatial = null), v1, emptyList(), emptyList())
        assertEquals("PARTIAL", missing.status)
        assertEquals(listOf("RAN", "GEOMETRY_UNAVAILABLE", "GEOMETRY_UNAVAILABLE"), missing.results.map { it.status })
        assertTrue(missing.results.drop(1).all { it.evidence == null && it.fields.isEmpty() })
        val layoutFailure = ShadowParserEvaluator.compare(input, v1, emptyList(), emptyList(),
            layoutParser = { _, _, _ -> error("layout fixture failure") })
        assertEquals(listOf("RAN", "FAILED", "RAN"), layoutFailure.results.map { it.status })
        val semanticFailure = ShadowParserEvaluator.compare(input, v1, emptyList(), emptyList(),
            semanticParser = { error("semantic fixture failure") })
        assertEquals(listOf("RAN", "RAN", "FAILED"), semanticFailure.results.map { it.status })
        assertThrows(CancellationException::class.java) {
            ShadowParserEvaluator.compare(input, v1, emptyList(), emptyList(),
                semanticParser = { throw CancellationException() })
        }
    }
}
