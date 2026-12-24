package com.moneylens.app.smartsnap

import com.moneylens.app.data.smartsnap.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class Ss04aUnitFocusAndVisualMemoryTest {

    private lateinit var tempRoot: File
    private lateinit var smartSnapRoot: File

    @Before
    fun setup() {
        tempRoot = Files.createTempDirectory("ss04a_test_").toFile()
        smartSnapRoot = SmartSnapPrivacyStorage.rootDir(File(tempRoot, "files").apply { mkdirs() })
    }

    @After
    fun teardown() {
        tempRoot.deleteRecursively()
    }

    @Test
    fun `package unit normalization handles dl cl litre comma decimal and keeps weight separate from volume`() {
        val dl = ProductScanParser.parsePackageSize("Arla Sommar Gräddfil 3 DL")!!
        assertEquals("dl", dl.packageUnit)
        assertEquals(PackageUnitFamily.VOLUME, dl.unitFamily)
        assertEquals(300.0, dl.normalizedBaseQuantity, 0.01)

        val lDot = ProductScanParser.parsePackageSize("Coca-Cola 1.5 L")!!
        assertEquals("L", lDot.packageUnit)
        assertEquals(1500.0, lDot.normalizedBaseQuantity, 0.01)

        val lComma = ProductScanParser.parsePackageSize("Sữa tươi 1,5 litre")!!
        assertEquals("L", lComma.packageUnit)
        assertEquals(1500.0, lComma.normalizedBaseQuantity, 0.01)

        val kg = ProductScanParser.parsePackageSize("Gạo ST25 1 kg")!!
        assertEquals("kg", kg.packageUnit)
        assertEquals(PackageUnitFamily.WEIGHT, kg.unitFamily)
        assertEquals(1000.0, kg.normalizedBaseQuantity, 0.01)

        assertNotEquals(dl.unitFamily, kg.unitFamily)
        assertNull(ProductScanParser.parsePackageSize("HSD 12/12/2026 8934673100180"))
    }

    @Test
    fun `smart product focus filters neighboring shelf text and supports user ROI override`() {
        val shelfLines = listOf(
            OcrLineBox("nnocent", 760, 40, 880, 75),      // small neighbor in top-right background
            OcrLineBox("28.95", 800, 90, 890, 120),       // shelf price tag
            OcrLineBox("Tropicana", 260, 380, 620, 450),  // prominent foreground product
            OcrLineBox("PRESSED", 290, 470, 580, 520),
            OcrLineBox("APPLE", 300, 530, 560, 580),
            OcrLineBox("1 litre", 220, 720, 380, 760)
        )

        val autoFocused = SmartProductFocus.focusProductOcr(shelfLines, 900, 900)
        assertFalse(autoFocused.focusedOcrText.contains("nnocent"))
        assertTrue(autoFocused.focusedOcrText.contains("Tropicana"))
        assertTrue(autoFocused.filteredOutLineCount >= 1)

        val userOverride = SmartProductFocus.focusProductOcr(
            shelfLines,
            900,
            900,
            userRoi = NormalizedProductRoi(0.70f, 0.0f, 1.0f, 0.25f)
        )
        assertTrue(userOverride.focusedOcrText.contains("nnocent"))
        assertFalse(userOverride.focusedOcrText.contains("Tropicana"))
    }

    @Test
    fun `visual memory enforces account isolation delete cascade and model version compatibility`() = runBlocking {
        val repo = ProductVisualMemoryRepository(smartSnapRoot)
        val v1 = ImageEmbeddingVector(
            values = floatArrayOf(1f, 0f, 0f, 0f),
            modelVersion = "mobilenet_v3_small-v1",
            preprocessingVersion = "roi-v1",
            inferenceMs = 18L
        )
        repo.saveEmbedding(
            VisualMemoryRecord(
                memoryId = "mem_1",
                accountKey = "acc_1",
                productName = "Bravo Apple Juice",
                brand = "Bravo",
                variant = "Apple",
                packageSize = null,
                modelVersion = v1.modelVersion,
                preprocessingVersion = v1.preprocessingVersion,
                vector = v1.values,
                updatedAtIso = "2026-12-06T19:45:00"
            )
        )

        // Same account, compatible version -> returns candidate requiring user confirmation
        val hits = repo.findTopCandidates("acc_1", v1, topK = 3)
        assertEquals(1, hits.size)
        assertTrue(hits[0].requiresUserConfirmation)
        assertEquals(1.0f, hits[0].cosineSimilarity, 0.001f)

        // Different account -> strictly isolated (0 hits)
        assertTrue(repo.findTopCandidates("acc_2", v1, topK = 3).isEmpty())

        // Incompatible model version -> never compared (0 hits)
        val v2 = v1.copy(modelVersion = "mobilenet_v3_small-v2")
        assertTrue(repo.findTopCandidates("acc_1", v2, topK = 3).isEmpty())

        // Delete cascade removes vector
        assertTrue(repo.deleteByMemoryId("acc_1", "mem_1"))
        assertTrue(repo.findTopCandidates("acc_1", v1, topK = 3).isEmpty())
    }
}
