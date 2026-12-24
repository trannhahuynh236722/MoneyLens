package com.moneylens.app.smartsnap

import com.moneylens.app.data.smartsnap.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class SmartSnapQuickScanUnitTest {

    private val activeExpenseCategories = listOf(
        CategoryCandidate(categoryId = 1L, name = "Ăn uống", iconKey = "food"),
        CategoryCandidate(categoryId = 2L, name = "Di chuyển", iconKey = "car"),
        CategoryCandidate(categoryId = 3L, name = "Sức khỏe", iconKey = "health"),
        CategoryCandidate(categoryId = 4L, name = "Mua sắm", iconKey = "bag")
    )

    private val clearQuality = ImageQualityAssessment(
        isAcceptable = true,
        isBlurry = false,
        isTooDark = false,
        isTooBright = false,
        sharpnessScore = 180.0,
        averageLuma = 145.0,
        width = 1200,
        height = 1600,
        reasonVi = null
    )

    private val blurryQuality = ImageQualityAssessment(
        isAcceptable = false,
        isBlurry = true,
        isTooDark = false,
        isTooBright = false,
        sharpnessScore = 8.0,
        averageLuma = 120.0,
        width = 1200,
        height = 1600,
        reasonVi = "Ảnh hơi mờ, chưa đủ sắc nét để đọc nhanh."
    )

    @Test
    fun `scenario 1 - product scan with clear name and visible price tag extracts VISIBLE_PRICE`() = runBlocking {
        val engine = QuickScanEngine()
        val draft = engine.analyzeSignals(
            draftUuid = SnapDraftResult.newUuid(),
            accountKey = "local",
            scanType = SmartSnapScanType.PRODUCT,
            originalImagePath = "/private/original.jpg",
            quality = clearQuality,
            rawOcrText = """
                Cà phê sữa Highlands 235ml
                HSD: 12/12/2026
                Giá bán: 25.000đ
            """.trimIndent(),
            barcodes = emptyList(),
            imageLabels = listOf(ImageLabelCandidate("Drink", 0.88f)),
            availableCategories = activeExpenseCategories
        )

        assertEquals(SmartSnapSourceType.PRODUCT_SCAN, draft.resolvedSourceType)
        assertEquals("Cà phê sữa Highlands 235ml", draft.productName)
        assertEquals(25_000L, draft.suggestedAmount)
        assertEquals(AmountSource.VISIBLE_PRICE, draft.amountSource)
        assertEquals(BuddyState.NEEDS_USER_REVIEW, draft.buddyState)
        assertEquals(AnalysisStatus.PARTIAL, draft.analysisStatus)
        assertEquals("Ăn uống", draft.categoryName)
        assertFalse(draft.categoryLowConfidence)
    }

    @Test
    fun `scenario 2 - barcode scan without visible price uses PERSONAL_HISTORY strictly within same account`() = runBlocking {
        val engine = QuickScanEngine()
        val history = ScopedPurchaseHistoryLookup(
            accountKey = "user_42",
            records = listOf(
                HistoricalPurchaseRecord(
                    title = "Sữa tươi Vinamilk 1L",
                    merchant = "WinMart",
                    amount = 36_000L,
                    dateLabel = "20/11/2026",
                    accountKey = "user_42"
                )
            )
        )

        val sameAccountDraft = engine.analyzeSignals(
            draftUuid = SnapDraftResult.newUuid(),
            accountKey = "user_42",
            scanType = SmartSnapScanType.PRODUCT,
            originalImagePath = "/private/original.jpg",
            quality = clearQuality,
            rawOcrText = "Sữa tươi Vinamilk 1L\n8934673100123",
            barcodes = listOf(BarcodeCandidate("8934673100123", "EAN-13")),
            imageLabels = listOf(ImageLabelCandidate("Milk", 0.91f)),
            availableCategories = activeExpenseCategories,
            historyLookup = history
        )

        assertEquals(SmartSnapSourceType.BARCODE_SCAN, sameAccountDraft.resolvedSourceType)
        assertEquals("8934673100123", sameAccountDraft.barcodeValue)
        assertEquals(36_000L, sameAccountDraft.suggestedAmount)
        assertEquals(AmountSource.PERSONAL_HISTORY, sameAccountDraft.amountSource)
        assertEquals("20/11/2026", sameAccountDraft.historyHintDate)
        assertEquals(BuddyState.NEEDS_USER_REVIEW, sameAccountDraft.buddyState)

        // Different account must NEVER read user_42's personal history
        val otherAccountDraft = engine.analyzeSignals(
            draftUuid = SnapDraftResult.newUuid(),
            accountKey = "user_99",
            scanType = SmartSnapScanType.PRODUCT,
            originalImagePath = "/private/original.jpg",
            quality = clearQuality,
            rawOcrText = "Sữa tươi Vinamilk 1L\n8934673100123",
            barcodes = listOf(BarcodeCandidate("8934673100123", "EAN-13")),
            imageLabels = emptyList(),
            availableCategories = activeExpenseCategories,
            historyLookup = history
        )

        assertNull(otherAccountDraft.suggestedAmount)
        assertEquals(AmountSource.UNKNOWN, otherAccountDraft.amountSource)
        assertEquals(BuddyState.PRICE_NOT_IDENTIFIED, otherAccountDraft.buddyState)
    }

    @Test
    fun `scenario 3 - blurry and dark luma quality checks fail cleanly while crisp synthetic receipt passes`() = runBlocking {
        val w = 120
        val h = 120
        val blurryUniform = IntArray(w * h) { 128 }
        val blurryResult = ImagePreprocessor.assessLumaQuality(blurryUniform, w, h, 1200, 1200)
        assertFalse(blurryResult.isAcceptable)
        assertTrue(blurryResult.isBlurry)

        val darkLuma = IntArray(w * h) { 10 }
        val darkResult = ImagePreprocessor.assessLumaQuality(darkLuma, w, h, 1200, 1200)
        assertFalse(darkResult.isAcceptable)
        assertTrue(darkResult.isTooDark)

        // Crisp checkerboard/text-like strokes on clean white paper
        val crisp = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if ((x / 4 + y / 4) % 2 == 0 && y in 20..100 && x in 20..100) 20 else 245
        }
        val crispResult = ImagePreprocessor.assessLumaQuality(crisp, w, h, 1200, 1200)
        assertTrue("Crisp synthetic pattern should pass quality check: $crispResult", crispResult.isAcceptable)
        assertFalse(crispResult.isBlurry)

        // Buddy state when blurry + no extracted signals
        val engine = QuickScanEngine()
        val unclearDraft = engine.analyzeSignals(
            draftUuid = SnapDraftResult.newUuid(),
            accountKey = "local",
            scanType = SmartSnapScanType.RECEIPT,
            originalImagePath = "/private/blurry.jpg",
            quality = blurryQuality,
            rawOcrText = "",
            barcodes = emptyList(),
            imageLabels = emptyList(),
            availableCategories = activeExpenseCategories
        )
        assertEquals(BuddyState.IMAGE_NOT_CLEAR, unclearDraft.buddyState)
        assertEquals(AnalysisStatus.UNCLEAR_IMAGE, unclearDraft.analysisStatus)
    }

    @Test
    fun `scenario 4 - receipt scan extracts VN formats and ignores dates phones barcodes weights without double counting`() = runBlocking {
        val receiptSamples = listOf(
            """
            PHUC LONG COFFEE
            MST: 0312345678
            Hotline: 18006779
            Ngay: 05/12/2026
            Tra sua o long 500ml   55.000 đ
            Banh mi                35.000
            Tam tinh: 90.000
            Giam gia: 10.000
            VAT 8%: 6.400
            Tong cong: 86.400 VND
            Tien khach dua: 100.000
            Tien thua: 13.600
            """.trimIndent() to 86_400L,
            """
            QUAN PHO BO
            Pho tai   65k
            Tra da    5k
            Thanh toan: 70k
            """.trimIndent() to 70_000L,
            """
            WINMART+
            HSD: 20/12/2026
            Barcode: 8935049501234
            Sua tuoi 180ml  1 200 000 đ
            Tong thanh tien: 1,200,000
            """.trimIndent() to 1_200_000L
        )

        val engine = QuickScanEngine()
        for ((text, expectedTotal) in receiptSamples) {
            val draft = engine.analyzeSignals(
                draftUuid = SnapDraftResult.newUuid(),
                accountKey = "local",
                scanType = SmartSnapScanType.RECEIPT,
                originalImagePath = "/private/receipt.jpg",
                quality = clearQuality,
                rawOcrText = text,
                barcodes = emptyList(),
                imageLabels = emptyList(),
                availableCategories = activeExpenseCategories
            )
            assertEquals("Expected $expectedTotal for receipt:\n$text", expectedTotal, draft.suggestedAmount)
            assertEquals(AmountSource.RECEIPT_TOTAL, draft.amountSource)
        }

        // Verify subtotal, discount, tax captured separately on first sample without summing line items into total
        val parsedFirst = ReceiptScanParser.parse(receiptSamples[0].first)
        assertEquals(90_000L, parsedFirst.subtotalAmount)
        assertEquals(10_000L, parsedFirst.discountAmount)
        assertEquals(6_400L, parsedFirst.taxAmount)
        assertEquals(86_400L, parsedFirst.totalAmount)
    }

    @Test
    fun `scenario 5 - conflicting receipt totals clear suggestedAmount and trigger NEEDS_USER_REVIEW`() = runBlocking {
        val engine = QuickScanEngine()
        val draft = engine.analyzeSignals(
            draftUuid = SnapDraftResult.newUuid(),
            accountKey = "local",
            scanType = SmartSnapScanType.RECEIPT,
            originalImagePath = "/private/conflict.jpg",
            quality = clearQuality,
            rawOcrText = """
                BACH HOA XANH
                Tong cong: 145.000 đ
                Can thanh toan: 125.000 đ
            """.trimIndent(),
            barcodes = emptyList(),
            imageLabels = emptyList(),
            availableCategories = activeExpenseCategories
        )

        assertNull(draft.suggestedAmount)
        assertEquals(AmountSource.UNKNOWN, draft.amountSource)
        assertEquals(listOf(145_000L, 125_000L), draft.conflictingAmounts)
        assertEquals(BuddyState.NEEDS_USER_REVIEW, draft.buddyState)
    }

    @Test
    fun `scenario 6 and 7 - generic image labels never masquerade as brand or SKU and unknown price stays null`() = runBlocking {
        val engine = QuickScanEngine()
        val draft = engine.analyzeSignals(
            draftUuid = SnapDraftResult.newUuid(),
            accountKey = "local",
            scanType = SmartSnapScanType.PRODUCT,
            originalImagePath = "/private/bottle.jpg",
            quality = clearQuality,
            rawOcrText = "HSD: 10/10/2027\n500ml",
            barcodes = emptyList(),
            imageLabels = listOf(
                ImageLabelCandidate("Bottle", 0.89f),
                ImageLabelCandidate("Drink", 0.82f)
            ),
            availableCategories = activeExpenseCategories
        )

        assertNull(draft.productName)
        assertNull(draft.suggestedAmount)
        assertEquals(AmountSource.UNKNOWN, draft.amountSource)
        assertEquals(BuddyState.PRODUCT_NOT_IDENTIFIED, draft.buddyState)
        assertTrue(draft.genericLabels.contains("Chai / Lọ"))
        assertTrue(draft.genericLabels.contains("Đồ uống"))
    }

    @Test
    fun `scenario 8 - category suggestion only picks from active EXPENSE categories and flags low confidence`() {
        val matched = CategorySuggestionEngine.suggest(
            availableCategories = activeExpenseCategories,
            productName = "Thuốc cảm Pharmacity",
            merchantName = null,
            genericLabels = emptyList(),
            noteText = null
        )
        assertEquals(3L, matched.categoryId)
        assertEquals("Sức khỏe", matched.categoryName)
        assertFalse(matched.isLowConfidence)

        val unknown = CategorySuggestionEngine.suggest(
            availableCategories = activeExpenseCategories,
            productName = "Vật phẩm XYZ 123",
            merchantName = null,
            genericLabels = emptyList(),
            noteText = null
        )
        assertNull(unknown.categoryId)
        assertNull(unknown.categoryName)
        assertTrue(unknown.isLowConfidence)
    }

    @Test
    fun `scenario 9 - user override protection prevents late or rerun quick scan from overwriting edited fields`() {
        val existing = SnapDraftResult(
            draftUuid = "11111111-1111-4111-8111-111111111111",
            accountKey = "user_1",
            scanType = SmartSnapScanType.RECEIPT,
            resolvedSourceType = SmartSnapSourceType.RECEIPT_SCAN,
            analysisSource = AnalysisSource.QUICK_SCAN,
            analysisStatus = AnalysisStatus.SUCCESS,
            buddyState = BuddyState.RECOGNIZED_SUCCESS,
            originalImagePath = "/private/a.jpg",
            extractedTitle = "Tiêu đề tự sửa",
            suggestedAmount = 99_000L,
            amountSource = AmountSource.USER_ENTERED,
            categoryId = 4L,
            categoryName = "Mua sắm",
            categoryLowConfidence = false,
            remoteWalletId = 7L,
            transactionDateIso = "2026-12-01T10:00:00",
            note = "Ghi chú của tôi",
            userEditedFields = setOf(
                SmartSnapEditableField.TITLE,
                SmartSnapEditableField.AMOUNT,
                SmartSnapEditableField.CATEGORY,
                SmartSnapEditableField.WALLET,
                SmartSnapEditableField.DATE,
                SmartSnapEditableField.NOTE
            )
        )

        val fresh = existing.copy(
            extractedTitle = "Tên AI mới",
            suggestedAmount = 50_000L,
            amountSource = AmountSource.RECEIPT_TOTAL,
            categoryId = 1L,
            categoryName = "Ăn uống",
            categoryLowConfidence = true,
            remoteWalletId = null,
            transactionDateIso = "2026-12-05T20:00:00",
            note = "Ghi chú AI mới",
            userEditedFields = emptySet()
        )

        val merged = PriceIntelligenceEngine.mergePreservingUserEdits(existing, fresh)
        assertEquals("Tiêu đề tự sửa", merged.extractedTitle)
        assertEquals(99_000L, merged.suggestedAmount)
        assertEquals(AmountSource.USER_ENTERED, merged.amountSource)
        assertEquals(4L, merged.categoryId)
        assertEquals("Mua sắm", merged.categoryName)
        assertFalse(merged.categoryLowConfidence)
        assertEquals(7L, merged.remoteWalletId)
        assertEquals("2026-12-01T10:00:00", merged.transactionDateIso)
        assertEquals("Ghi chú của tôi", merged.note)
    }

    @Test
    fun `scenario 10 - SS-03 and SS-04 extension interfaces remain strictly disabled in SS-02`() = runBlocking {
        assertFalse(DisabledDeepAnalysisProvider.isEnabled)
        assertTrue(DisabledDeepAnalysisProvider.analyzeDeep(
            SnapDraftResult(
                draftUuid = SnapDraftResult.newUuid(),
                accountKey = "local",
                scanType = SmartSnapScanType.PRODUCT,
                resolvedSourceType = SmartSnapSourceType.PRODUCT_SCAN,
                analysisSource = AnalysisSource.QUICK_SCAN,
                analysisStatus = AnalysisStatus.PENDING,
                buddyState = BuddyState.ANALYZING,
                originalImagePath = "/private/a.jpg",
                transactionDateIso = "2026-12-05T12:00:00"
            )
        ).isFailure)
        assertNull(NoOpReferencePriceProvider.lookupReferencePrice("Sữa", "8934673100123"))
        assertFalse(DisabledSmartSnapBudgetGuard.canUseDeepAnalysis("user_1"))
    }

    @Test
    fun `scenario 11 - JVM preprocessing and quick scan parsing microbenchmark`() = runBlocking {
        val sampleLuma = IntArray(160 * 160) { idx -> if ((idx / 4) % 2 == 0) 240 else 30 }
        val engine = QuickScanEngine()

        val t0 = System.nanoTime()
        repeat(20) {
            val quality = ImagePreprocessor.assessLumaQuality(sampleLuma, 160, 160, 1200, 1600)
            engine.analyzeSignals(
                draftUuid = SnapDraftResult.newUuid(),
                accountKey = "local",
                scanType = SmartSnapScanType.RECEIPT,
                originalImagePath = "/private/bench.jpg",
                quality = quality,
                rawOcrText = "HIGHLANDS COFFEE\nNgay: 05/12/2026\nTong cong: 85.000d",
                barcodes = emptyList(),
                imageLabels = emptyList(),
                availableCategories = activeExpenseCategories,
                nowDateTime = LocalDateTime.of(2026, 12, 5, 14, 0, 0)
            )
        }
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        val avgMs = elapsedMs / 20.0
        println("BENCHMARK_JVM_QUICKSCAN: 20 iterations total=${elapsedMs}ms avg=${avgMs}ms/op")
        assertTrue("Expected fast JVM QuickScan analysis (<200ms avg), got ${avgMs}ms", avgMs < 200.0)
    }

    @Test
    fun `scenario 12 - ambiguous 1-token overlap in purchase history returns UNKNOWN while multi-token match succeeds`() = runBlocking {
        val history = ScopedPurchaseHistoryLookup(
            accountKey = "user_42",
            records = listOf(
                HistoricalPurchaseRecord(
                    title = "Sữa tươi Vinamilk 1L",
                    merchant = "WinMart",
                    amount = 36_000L,
                    dateLabel = "20/11/2026",
                    accountKey = "user_42"
                ),
                HistoricalPurchaseRecord(
                    title = "Bánh mì thịt nướng",
                    merchant = "Tiệm Bánh A",
                    amount = 25_000L,
                    dateLabel = "21/11/2026",
                    accountKey = "user_42"
                )
            )
        )
        val engine = QuickScanEngine()

        // Ambiguous stop-word / 1-token overlap ("Sữa tắm Dove" vs "Sữa tươi Vinamilk") must stay UNKNOWN
        val ambiguous = engine.analyzeSignals(
            draftUuid = SnapDraftResult.newUuid(),
            accountKey = "user_42",
            scanType = SmartSnapScanType.PRODUCT,
            originalImagePath = "/private/dove.jpg",
            quality = clearQuality,
            rawOcrText = "Sữa tắm Dove 500ml",
            barcodes = emptyList(),
            imageLabels = emptyList(),
            availableCategories = activeExpenseCategories,
            historyLookup = history
        )
        assertNull(ambiguous.suggestedAmount)
        assertEquals(AmountSource.UNKNOWN, ambiguous.amountSource)

        // Multi-token match ("Sữa tươi Vinamilk ít đường" -> tokens "tuoi" + "vinamilk") still matches cleanly
        val clearMatch = engine.analyzeSignals(
            draftUuid = SnapDraftResult.newUuid(),
            accountKey = "user_42",
            scanType = SmartSnapScanType.PRODUCT,
            originalImagePath = "/private/milk.jpg",
            quality = clearQuality,
            rawOcrText = "Sữa tươi Vinamilk ít đường",
            barcodes = emptyList(),
            imageLabels = emptyList(),
            availableCategories = activeExpenseCategories,
            historyLookup = history
        )
        assertEquals(36_000L, clearMatch.suggestedAmount)
        assertEquals(AmountSource.PERSONAL_HISTORY, clearMatch.amountSource)
    }
}
