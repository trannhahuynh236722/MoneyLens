package com.moneylens.app.smartsnap

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.moneylens.app.data.smartsnap.*
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class SemanticProductEvaluationTest {
    private val gson = GsonBuilder().serializeNulls().setPrettyPrinting().create()
    private val repository = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
        .first { File(it, "qa/ss06-gate4a3p3/dataset-lock-manifest.json").isFile }

    @Test fun evaluate() {
        val previous = File(repository, "qa/ss06-gate4a3p2.3")
        val challenge = File(repository, "qa/ss06-gate4a3p3")
        val oldLock = checkedLock(previous, "dataset-manifest.json")
        val newLock = checkedLock(challenge, "dataset-lock-manifest.json")
        val oldExpected = expectations(previous)
        val newExpected = expectations(challenge)
        val output = File(repository, "app/build/reports/ss06-gate4a3p3")
        check(output.isDirectory || output.mkdirs())
        val comparison = listOf(
            Triple("R", previous, "synthetic-layout-fixtures.json"),
            Triple("N", challenge, "new-synthetic-layout-fixtures.json"),
            Triple("S", previous, "screenshot-derived-inputs.json")
        ).flatMap { (cohort, dir, file) ->
            check((if (cohort == "N") newLock else oldLock).has(file))
            read(dir, file).getAsJsonArray("fixtures").map { element ->
                evaluateRow(cohort, element.asJsonObject, if (cohort == "N") newExpected else oldExpected)
            }
        }
        assertEquals(mapOf("R" to 36, "N" to 48, "S" to 2), comparison.groupingBy { it.getValue("cohort") }.eachCount())
        File(output, "evaluation.json").writeText(gson.toJson(comparison))
    }

    private fun evaluateRow(cohort: String, row: JsonObject, expected: Map<String, JsonObject>): Map<String, Any?> {
        val id = row.get("id").asString
        assertEquals(expected.getValue(id), row.getAsJsonObject("expected"))
        val lines = row.getAsJsonArray("lines")?.mapIndexed { index, element ->
            val line = element.asJsonObject
            SemanticProductCandidate.SourceLine(
                line.get("id")?.asString ?: "L$index",
                OcrLineBox(line.get("text").asString, line.get("left").asInt, line.get("top").asInt,
                    line.get("right").asInt, line.get("bottom").asInt),
                index
            )
        }
        val boxes = lines?.map { it.box }
        val text = boxes?.joinToString("\n") { it.text } ?: row.get("text").asString
        val spatial = lines?.let {
            SemanticProductCandidate.SpatialInput(it, row.get("width").asInt, row.get("height").asInt, "ROI_PIXELS")
        }
        val v1 = ProductScanParser.parse(emptyList(), text, emptyList())
        val v2 = spatial?.let { ProductLayoutParser.parse(checkNotNull(boxes), it.width, it.height) }
        val p3 = SemanticProductCandidate.parse(spatial)
        return linkedMapOf(
            "id" to id, "cohort" to cohort, "group" to row.get("group"),
            "canonicalInputHash" to ProductRecognitionTrace.hash(gson.toJson(row.deepCopy().apply {
                remove("expected"); remove("notes")
            })),
            "expected" to expected.getValue(id),
            "v1" to fields("V1_BASELINE", "RAN", ProductRecognitionTrace.hash(text), v1.brand, v1.productName,
                v1.variant, v1.packageSize) + ("price" to v1.visibleUnitPrice),
            "v2" to fields("V2_BASELINE", if (v2 == null) "GEOMETRY_UNAVAILABLE" else "RAN",
                spatial?.let { ProductRecognitionTrace.hash(gson.toJson(listOf(it.width, it.height, boxes))) },
                v2?.brand, v2?.productName, v2?.variant, v2?.packageSize?.packageSize),
            "p3" to fields(SemanticProductCandidate.VERSION, p3.status,
                spatial?.let { ProductRecognitionTrace.hash(gson.toJson(it)) },
                p3.brand, p3.productName, p3.variant, p3.packageSize) + ("evidence" to p3)
        ).also {
            if (p3.source != null) assertEquals(lines, p3.source.lines)
        }
    }

    private fun fields(
        parser: String, status: String, hash: String?, brand: String?, name: String?, variant: String?, size: String?
    ) = mapOf("parser" to parser, "status" to status, "inputHash" to hash, "brand" to brand,
        "name" to name, "variant" to variant, "size" to size, "price" to "NOT_SUPPORTED",
        "runtime" to "JVM_OFFLINE_PURE_NO_LABELS_OR_BARCODE")

    private fun expectations(folder: File) = read(folder, "ground-truth-locked.json")
        .getAsJsonArray("cases").associate { it.asJsonObject.get("id").asString to it.asJsonObject.getAsJsonObject("expected") }

    private fun checkedLock(folder: File, name: String) = read(folder, name).getAsJsonObject("sha256").also {
        for ((file, digest) in it.entrySet()) {
            assertEquals(file, digest.asString, ProductRecognitionTrace.hashBytes(File(folder, file).readBytes()))
        }
    }

    private fun read(directory: File, name: String) =
        JsonParser.parseString(File(directory, name).readText()).asJsonObject

    @Test fun geometryAndGroupingAreStable() {
        val raw = listOf(OcrLineBox("  LÁ ", 40, 20, 140, 43), OcrLineBox("XANH", 40, 51, 145, 74),
            OcrLineBox("Trà sen", 41, 86, 151, 110))
        val source = raw.mapIndexed { i, box -> SemanticProductCandidate.SourceLine("L$i", box, i) }
        val input = SemanticProductCandidate.SpatialInput(source, 320, 240, "ROI_PIXELS")
        val result = SemanticProductCandidate.parse(input)
        assertEquals("LÁ XANH", result.brand)
        assertEquals("  LÁ ", result.source?.lines?.first()?.box?.text)
        assertEquals(listOf("L0", "L1"), result.groups.single().sourceLineIds)
        val scaled = input.copy(width = 640, height = 480, lines = source.reversed().map {
            val b = it.box
            it.copy(box = OcrLineBox(b.text, b.left * 2, b.top * 2, b.right * 2, b.bottom * 2))
        })
        assertEquals(result.groups, SemanticProductCandidate.parse(scaled).groups)
        assertEquals("GEOMETRY_UNAVAILABLE", SemanticProductCandidate.parse(null).status)
        assertEquals("INVALID_GEOMETRY", SemanticProductCandidate.parse(input.copy(frame = "SENSOR")).status)
        assertEquals("INVALID_GEOMETRY", SemanticProductCandidate.parse(input.copy(lines = source + source.first())).status)
        assertEquals("INVALID_GEOMETRY", SemanticProductCandidate.parse(input.copy(width = 1)).status)
        assertEquals("EMPTY_INPUT", SemanticProductCandidate.parse(input.copy(lines = emptyList())).status)
    }
}
