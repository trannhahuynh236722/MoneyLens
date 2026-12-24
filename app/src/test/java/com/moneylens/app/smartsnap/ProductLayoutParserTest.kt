package com.moneylens.app.smartsnap

import com.moneylens.app.data.smartsnap.*
import org.junit.Assert.*
import org.junit.Test

class ProductLayoutParserTest {
    @Test fun unknownBrandBelowProductWithLargeLogoNeedsConfirmation() {
        val result = parse(
            line("Sữa hạnh nhân", 70, 105, 80, 260),
            line("Lam Viễn™", 125, 190, 95, 244),
            line("Vị quế", 215, 242, 115, 227),
            line("310 ml", 269, 292, 110, 225)
        )
        assertEquals("Sữa hạnh nhân", result.productName)
        assertEquals("Lam Viễn", result.brand)
        assertEquals("Vị quế", result.variant)
        assertEquals(310.0, requireNotNull(result.packageSize).normalizedBaseQuantity, 0.0)
        assertEquals(ProductLayoutReview.NEEDS_CONFIRMATION, result.review)
    }

    @Test fun titleCaseUnknownBrandCanUseAlignedPackageAndProductEvidence() {
        val result = parse(line("Nước táo", 55, 100), line("Lâm Tuyền", 140, 170), line("330 ml", 204, 229))
        assertEquals("Lâm Tuyền", result.brand)
        assertTrue(result.candidates.any { it.evidence == "ALIGNED_WITH_PRODUCT_AND_PACKAGE" })
        assertNull(parse(line("Nước táo", 55, 100), line("Lâm Tuyền", 140, 170)).brand)
    }

    @Test fun namesAndBrandsOnOneLineRequireAnExplicitSeparator() {
        val result = parse(line("Bánh quy | Thương hiệu: Sao Khuê", 50, 89), line("120 g", 105, 132))
        assertEquals("Bánh quy", result.productName)
        assertEquals("Sao Khuê", result.brand)
        assertEquals("Nước táo Lam Tuyền", parse(line("Nước táo Lam Tuyền", 50, 89)).productName)
        assertNull(parse(line("Nước táo Lam Tuyền", 50, 89)).brand)
    }

    @Test fun largeMarketingAndOtherColumnsDoNotBecomeIdentity() {
        val result = parse(
            line("PREMIUM!", 20, 95, 16, 255),
            line("Mì gạo", 114, 150, 65, 255),
            line("Hương tiêu", 160, 191, 65, 246),
            line("150 g", 211, 235, 65, 155),
            line("INGREDIENTS", 100, 128, 370, 590),
            line("Bột mì", 137, 167, 370, 570),
            line("HSD 08/2027", 200, 220, 370, 540)
        )
        assertEquals("Mì gạo", result.productName)
        assertNull(result.brand)
        assertEquals("Hương tiêu", result.variant)
        assertTrue(result.candidates.any { it.role == ProductLayoutRole.MARKETING })
        assertTrue(result.candidates.any { it.evidence == "METADATA_COLUMN" })
        assertTrue(result.candidates.any { it.role == ProductLayoutRole.EXPIRY })
    }

    @Test fun competingNamesAndUnmarkedTextAreNotPromoted() {
        val ambiguous = parse(line("Suối Vàng", 50, 100), line("Đồng Xanh", 140, 190), line("25 cl", 240, 280))
        assertNull(ambiguous.productName)
        assertNull(ambiguous.brand)
        assertEquals(ProductLayoutReview.NEEDS_CONFIRMATION, ambiguous.review)
        assertEquals(2, ambiguous.candidates.count { it.role == ProductLayoutRole.UNRESOLVED })
        val competing = parse(line("Trà nhài", 50, 100), line("Nước cam", 115, 155))
        assertNull(competing.productName)
        assertTrue("COMPETING_PRODUCT_NAMES" in competing.reasons)
    }

    @Test fun rejectsOutOfCropPriceAndBarcodeAndDoesNotTreatInCropCuesAsIdentity() {
        val result = parse(line("Bánh quy", 50, 100), line("200 g", 120, 155),
            line("45.000 đ", 130, 160, 610, 710), line("8938505974198", 410, 440, 280, 661))
        assertEquals("Bánh quy", result.productName)
        assertEquals(2, result.candidates.size)
        val cues = parse(line("45.000 đ", 60, 82), line("8938505974198", 105, 130), line("Bottle", 195, 230))
        assertNull(cues.productName)
        assertNull(cues.brand)
        assertEquals(ProductLayoutReview.UNKNOWN, cues.review)
        assertEquals(setOf(ProductLayoutRole.PRICE, ProductLayoutRole.BARCODE, ProductLayoutRole.BACKGROUND),
            cues.candidates.map { it.role }.toSet())
    }

    private fun line(text: String, top: Int, bottom: Int, left: Int = 90, right: Int = 230) =
        OcrLineBox(text, left, top, right, bottom)

    private fun parse(vararg boxes: OcrLineBox) =
        ProductScanParser.parseLayoutCandidate(boxes.toList().reversed(), 640, 560)
}
