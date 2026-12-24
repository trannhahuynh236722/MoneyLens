package com.moneylens.app.smartsnap

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.moneylens.app.data.smartsnap.*
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfflineParserEvaluationTest {
    @Test fun evaluateLockedInputs() {
        val repository = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, "qa/ss06-gate4a3p2.3/ground-truth-locked.json").isFile }
        val data = File(repository, "qa/ss06-gate4a3p2.3")
        fun read(name: String) = JsonParser.parseString(File(data, name).readText()).asJsonObject
        val lock = read("dataset-manifest.json").getAsJsonObject("sha256")
        for ((name, digest) in lock.entrySet()) {
            assertEquals(digest.asString, ProductRecognitionTrace.hashBytes(File(data, name).readBytes()))
        }
        val expected = read("ground-truth-locked.json").getAsJsonArray("cases")
            .map { it.asJsonObject }.associate { it.get("id").asString to it.get("expected") }
        val v1 = mutableListOf<Map<String, Any?>>()
        val v2 = mutableListOf<Map<String, Any?>>()
        for (name in listOf("screenshot-derived-inputs.json", "synthetic-layout-fixtures.json")) {
            for (element in read(name).getAsJsonArray("fixtures")) {
                val row = element.asJsonObject
                val id = row.get("id").asString
                assertEquals(expected[id], row.get("expected"))
                val boxes = row.getAsJsonArray("lines")?.map {
                    val l = it.asJsonObject
                    OcrLineBox(l.get("text").asString, l.get("left").asInt, l.get("top").asInt,
                        l.get("right").asInt, l.get("bottom").asInt)
                }
                val text = boxes?.joinToString("\n") { it.text } ?: row.get("text").asString
                val source = row.get("source").asString
                val parsed = ProductScanParser.parse(emptyList(), text, emptyList())
                v1 += mapOf("id" to id, "source" to source, "status" to "RAN",
                    "inputHash" to ProductRecognitionTrace.hash(text), "name" to parsed.productName,
                    "brand" to parsed.brand, "variant" to parsed.variant, "size" to parsed.packageSize,
                    "unresolved" to parsed.unresolvedTitleCandidates, "price" to parsed.visibleUnitPrice,
                    "confidence" to "NOT_SUPPORTED", "review" to "NOT_SUPPORTED")
                if (boxes == null) {
                    v2 += mapOf("id" to id, "source" to source, "status" to "GEOMETRY_UNAVAILABLE")
                } else {
                    val result = ProductLayoutParser.parse(boxes, row.get("width").asInt, row.get("height").asInt)
                    val spatialInput = JsonObject().apply {
                        add("lines", row.get("lines"))
                        add("width", row.get("width"))
                        add("height", row.get("height"))
                    }
                    v2 += mapOf("id" to id, "source" to source, "status" to "RAN",
                        "inputHash" to ProductRecognitionTrace.hash(spatialInput.toString()),
                        "name" to result.productName, "brand" to result.brand, "variant" to result.variant,
                        "size" to result.packageSize?.packageSize, "review" to result.review.name,
                        "confidence" to "NOT_SUPPORTED", "price" to "NOT_SUPPORTED",
                        "candidates" to result.candidates, "reasons" to result.reasons)
                }
                assertNull("Unsupported price for $id", parsed.visibleUnitPrice)
            }
        }
        assertEquals(38, v1.size)
        assertEquals(36, v2.count { it["status"] == "RAN" })
        val output = File(repository, "app/build/reports/ss06-gate4a3p2.3")
        check(output.isDirectory || output.mkdirs())
        val gson = GsonBuilder().serializeNulls().setPrettyPrinting().create()
        File(output, "parser-v1-results.json").writeText(gson.toJson(v1))
        File(output, "parser-v2-results.json").writeText(gson.toJson(v2))
    }
}
