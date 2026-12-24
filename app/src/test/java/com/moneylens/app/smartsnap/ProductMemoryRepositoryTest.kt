package com.moneylens.app.smartsnap

import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.smartsnap.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ProductMemoryRepositoryTest {

    private lateinit var tempRoot: File
    private lateinit var filesDir: File
    private lateinit var smartSnapRoot: File

    @Before
    fun setup() {
        ProductMemoryCache.clearAll()
        tempRoot = Files.createTempDirectory("product_memory_test_").toFile()
        filesDir = File(tempRoot, "files").apply { mkdirs() }
        smartSnapRoot = SmartSnapPrivacyStorage.rootDir(filesDir)
    }

    @After
    fun teardown() {
        ProductMemoryCache.clearAll()
        tempRoot.deleteRecursively()
    }

    @Test
    fun similarWordingIsOnlyACandidateForPhotoRecognition() = runBlocking {
        val repository = ProductMemoryRepository(smartSnapRoot)
        repository.learnConfirmedPurchase(
            transactionId = 1,
            accountKey = "qa-photo", productName = "Bravo Apple Juice", confirmedPrice = 25_000L,
            brand = "Bravo", packageSize = "1L"
        )
        val result = repository.matchProduct(
            accountKey = "qa-photo", barcodeValue = null, productName = "Bravo Apple Drink",
            brand = "Bravo", variant = null, packageSize = null, requireExactIdentity = true
        )
        assertTrue(result is ProductMemoryMatchOutcome.AmbiguousCandidates)
        assertEquals("Bravo Apple Juice", (result as ProductMemoryMatchOutcome.AmbiguousCandidates).candidates.single().productName)
    }

    @Test
    fun `learn once and recognize again persists across restart and updates rolling average`() = runBlocking {
        val repo1 = ProductMemoryRepository(smartSnapRoot)
        val learned1 = repo1.learnConfirmedPurchase(
            transactionId = 1,
            accountKey = "user_42",
            productName = "Sữa tươi Vinamilk Ít đường 180ml",
            confirmedPrice = 8_000L,
            barcodeValue = "8934673100180",
            barcodeFormat = "EAN-13",
            brand = "Vinamilk",
            variant = "Ít đường",
            packageSize = "180ml",
            packageUnit = "ml",
            categoryId = 1L,
            categoryName = "Ăn uống",
            merchantName = "WinMart",
            purchasedDateIso = "2026-12-01T10:00:00",
            purchasedDateLabel = "01/12/2026"
        )
        assertNotNull(learned1)
        assertEquals(ProductMemoryStatus.CONFIRMED, learned1!!.confirmationStatus)
        assertEquals(8_000L, learned1.lastConfirmedPrice)
        assertEquals(8_000L, learned1.averageConfirmedPrice)

        // Second purchase of same SKU at slightly higher price updates rolling average
        val learned2 = repo1.learnConfirmedPurchase(
            transactionId = 2,
            accountKey = "user_42",
            productName = "Sữa tươi Vinamilk Ít đường 180ml",
            confirmedPrice = 10_000L,
            barcodeValue = "8934673100180",
            packageSize = "180ml",
            merchantName = "Co.opmart",
            purchasedDateLabel = "05/12/2026",
            matchedMemoryId = learned1.memoryId
        )
        assertNotNull(learned2)
        assertEquals(2, learned2!!.priceObservationCount)
        assertEquals(10_000L, learned2.lastConfirmedPrice)
        assertEquals(9_000L, learned2.averageConfirmedPrice)

        // Clear cache & construct a brand-new repository instance (simulates app restart)
        ProductMemoryCache.clearAll()
        val repo2 = ProductMemoryRepository(smartSnapRoot)

        val match = repo2.matchProduct(
            accountKey = "user_42",
            barcodeValue = "8934673100180",
            productName = "Vinamilk 180ml",
            brand = "Vinamilk",
            variant = "Ít đường",
            packageSize = "180ml"
        )
        assertTrue(match is ProductMemoryMatchOutcome.ExactMatch)
        val matched = (match as ProductMemoryMatchOutcome.ExactMatch).entry
        assertEquals(10_000L, matched.lastConfirmedPrice)
        assertEquals(9_000L, matched.averageConfirmedPrice)
        assertEquals("Co.opmart", matched.lastMerchant)
    }

    @Test
    fun `size or variant conflict triggers AMBIGUOUS instead of blind overwrite`() = runBlocking {
        val repo = ProductMemoryRepository(smartSnapRoot)
        repo.learnConfirmedPurchase(
            transactionId = 1,
            accountKey = "user_42",
            productName = "Sữa tươi Vinamilk Ít đường 180ml",
            confirmedPrice = 8_500L,
            barcodeValue = "8934673100180",
            brand = "Vinamilk",
            variant = "Ít đường",
            packageSize = "180ml",
            packageUnit = "ml"
        )

        // Same barcode or similar name, but 1L detected in OCR -> MUST return AmbiguousCandidates, not ExactMatch
        val sizeConflict = repo.matchProduct(
            accountKey = "user_42",
            barcodeValue = "8934673100180",
            productName = "Sữa tươi Vinamilk Ít đường 1L",
            brand = "Vinamilk",
            variant = "Ít đường",
            packageSize = "1L",
            unitFamily = PackageUnitFamily.VOLUME,
            normalizedUnitQuantityBase = 1000.0
        )
        assertTrue(sizeConflict is ProductMemoryMatchOutcome.AmbiguousCandidates)

        // Same size (180ml) but different variant (Không đường vs Ít đường) -> AmbiguousCandidates
        val variantConflict = repo.matchProduct(
            accountKey = "user_42",
            barcodeValue = null,
            productName = "Sữa tươi Vinamilk Không đường 180ml",
            brand = "Vinamilk",
            variant = "Không đường",
            packageSize = "180ml",
            unitFamily = PackageUnitFamily.VOLUME,
            normalizedUnitQuantityBase = 180.0
        )
        assertTrue(variantConflict is ProductMemoryMatchOutcome.AmbiguousCandidates)
    }

    @Test
    fun `anti false match rejects generic keywords brand-only and unrelated items`() = runBlocking {
        val repo = ProductMemoryRepository(smartSnapRoot)
        repo.learnConfirmedPurchase(
            transactionId = 1,
            accountKey = "user_42",
            productName = "Sữa tươi Vinamilk Ít đường 180ml",
            confirmedPrice = 8_500L,
            brand = "Vinamilk",
            variant = "Ít đường",
            packageSize = "180ml"
        )

        // Generic keyword only ("Sữa" / "Nước") -> NoMatch
        assertEquals(
            ProductMemoryMatchOutcome.NoMatch,
            repo.matchProduct("user_42", null, "Sữa", null, null, null)
        )

        // Brand only ("Vinamilk") -> never auto-ExactMatch (either AmbiguousCandidates or NoMatch)
        val brandOnly = repo.matchProduct("user_42", null, "Vinamilk", "Vinamilk", null, null)
        assertFalse(brandOnly is ProductMemoryMatchOutcome.ExactMatch)

        // Different product -> NoMatch
        assertEquals(
            ProductMemoryMatchOutcome.NoMatch,
            repo.matchProduct("user_42", null, "Mì Hảo Hảo Tôm chua cay 75g", "Hảo Hảo", "Tôm chua cay", "75g")
        )
    }

    @Test
    fun `strict accountKey isolation and logout cache clear prevent cross-account leaks`() = runBlocking {
        val repo = ProductMemoryRepository(smartSnapRoot)
        repo.learnConfirmedPurchase(
            transactionId = 1,
            accountKey = "user_42",
            productName = "Cà phê sữa Highlands 235ml",
            confirmedPrice = 25_000L,
            barcodeValue = "8936000011223",
            brand = "Highlands",
            packageSize = "235ml"
        )

        // Different account user_99 and local mode must see NOTHING
        assertTrue(repo.listEntries("user_99").isEmpty())
        assertTrue(repo.listEntries("local").isEmpty())
        assertEquals(
            ProductMemoryMatchOutcome.NoMatch,
            repo.matchProduct("user_99", "8936000011223", "Cà phê sữa Highlands 235ml", "Highlands", null, "235ml")
        )

        // AuthSessionStore.clearForLogout clears ProductMemoryCache in-memory without deleting user_42's file
        AuthSessionStore.clearForLogout()
        assertNull(ProductMemoryCache.get("user_42"))
        assertEquals(1, repo.listEntries("user_42").size)
    }

    @Test
    fun `user can edit and delete saved product memory entries`() = runBlocking {
        val repo = ProductMemoryRepository(smartSnapRoot)
        val saved = repo.learnConfirmedPurchase(
            transactionId = 1,
            accountKey = "local",
            productName = "Bánh Chocopie 12 gói",
            confirmedPrice = 54_000L,
            brand = "Orion",
            packageSize = "12 gói"
        )!!

        val updated = repo.updateEntry(
            accountKey = "local",
            memoryId = saved.memoryId,
            productName = "Bánh Orion Chocopie 12 gói",
            brand = "Orion",
            variant = "Nguyên bản",
            packageSize = "12 gói",
            lastConfirmedPrice = 56_000L
        )
        assertNotNull(updated)
        assertEquals(56_000L, updated!!.lastConfirmedPrice)
        assertEquals("Bánh Orion Chocopie 12 gói", updated.productName)

        assertTrue(repo.deleteEntry("local", saved.memoryId))
        assertTrue(repo.listEntries("local").isEmpty())
    }
}
