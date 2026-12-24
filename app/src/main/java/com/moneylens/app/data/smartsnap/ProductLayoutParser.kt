package com.moneylens.app.data.smartsnap

internal enum class ProductLayoutRole {
    PRODUCT_NAME, BRAND, VARIANT, PACKAGE, MARKETING, INGREDIENTS, EXPIRY, BARCODE, PRICE, BACKGROUND, UNRESOLVED
}

internal enum class ProductLayoutReview { UNKNOWN, NEEDS_CONFIRMATION }

internal data class ProductLayoutCandidate(
    val text: String,
    val role: ProductLayoutRole,
    val box: OcrLineBox,
    val evidence: String
)

internal data class ProductLayoutResult(
    val candidates: List<ProductLayoutCandidate>,
    val productName: String? = null,
    val brand: String? = null,
    val variant: String? = null,
    val packageSize: ParsedPackageSize? = null,
    val review: ProductLayoutReview = ProductLayoutReview.UNKNOWN,
    val reasons: List<String> = emptyList()
)

/**
 * Read-only product proposals from OCR on an isolated crop. Nothing here supplies
 * financial evidence, a barcode identity, or a confirmed SKU.
 */
internal object ProductLayoutParser {
    private val productNoun = Regex(
        "^(?:TRA|NUOC|SUA|CA PHE|BANH|KEO|MI|BOT|DAU|TUONG|MY|COM|CHAO|YEN MACH|HAT DIEU|HAT HUONG DUONG|CA|THIT|XUC XICH|SOAP|COFFEE|TEA|MILK|NOODLES|COOKIES)\\s+[\\p{L}].+"
    )
    private val variantCue = Regex(
        "^(?:(?:VI|HUONG|FLAVOR|FLAVOUR)\\s+[\\p{L}][\\p{L} ]{1,30}|NGUYEN VI|RANG (?:DAM|VUA|NHE))$"
    )
    private val marketing = Regex(
        "^(?:100%|NEW\\b|BEST\\b|PREMIUM\\b|DAC BIET\\b|TU NHIEN\\b|CAO CAP\\b|CHAT LUONG\\b|KHUYEN MAI\\b|GIAM GIA\\b|TANG KEM\\b)|[!%]"
    )
    private val ingredients = Regex("^(?:THANH PHAN|INGREDIENTS|DINH DUONG|NUTRITION|BAO QUAN|HUONG DAN|XUAT XU|MADE IN|SAN XUAT)\\b")
    private val expiry = Regex("^(?:HSD|NSX|EXP|MFG|LOT|BATCH|BEST BEFORE|USE BY)\\b|^\\d{1,4}[/.-]\\d{1,2}[/.-]\\d{1,4}$")
    private val price = Regex("^(?:GIA\\s*(?::|BAN\\b|NIEM YET\\b|\\d)|(?:PRICE|RM|USD|VND)\\b)|\\d\\s*(?:VND\\b|VNĐ\\b|[₫đ]|[kK]\\b)|[₫$]", RegexOption.IGNORE_CASE)
    private val barcode = Regex("^(?:(?:BARCODE|EAN|UPC|MA VACH)\\s*[: ]\\s*\\d+|[0-9 ]{8,18})$")
    private val packageLabel = Regex(
        "^(?:(?:NET WT|NET WEIGHT|KHOI LUONG(?: TINH)?|THE TICH)\\s*[:.]?\\s*)?\\d+(?:[.,]\\d+)?\\s*[\\p{L}]+$"
    )
    private val brandPrefix = Regex("^(?:thương hiệu|nhãn hiệu|brand)\\s*:\\s*", RegexOption.IGNORE_CASE)
    private val separator = Regex("\\s*\\|\\s*|\\s+[–—-]\\s+")
    private val brandShape = Regex("^\\p{Lu}[\\p{L}\\p{M}’'-]*(?:\\s+\\p{Lu}[\\p{L}\\p{M}’'-]*){0,3}$")

    fun parse(lines: List<OcrLineBox>, width: Int, height: Int): ProductLayoutResult {
        val cropLines = lines.filter { it.left in 0 until it.right && it.right <= width &&
            it.top in 0 until it.bottom && it.bottom <= height && it.text.isNotBlank() }
            .sortedWith(compareBy(OcrLineBox::top, OcrLineBox::left))
        if (containsReceiptEvidence(cropLines.joinToString("\n") { it.text })) {
            return ProductLayoutResult(emptyList(), reasons = listOf("RECEIPT_EVIDENCE"))
        }
        val classified = cropLines.flatMap(::classify)
        val metadata = classified.filter { it.role == ProductLayoutRole.INGREDIENTS }
        val candidates = classified.map { candidate ->
            if (candidate.role in setOf(ProductLayoutRole.UNRESOLVED, ProductLayoutRole.PRODUCT_NAME,
                    ProductLayoutRole.PACKAGE, ProductLayoutRole.VARIANT) &&
                metadata.any { header -> inMetadataColumn(header.box, candidate.box) }
            ) candidate.copy(role = ProductLayoutRole.BACKGROUND, evidence = "METADATA_COLUMN")
            else candidate
        }
        val names = candidates.filter { it.role == ProductLayoutRole.PRODUCT_NAME }.distinctBy { normalized(it.text) }
        val name = names.singleOrNull()
        val panel = if (name == null) emptyList() else panelAround(name, candidates)
        val packages = (if (name == null && names.isEmpty()) candidates else panel)
            .filter { it.role == ProductLayoutRole.PACKAGE }
            .mapNotNull { ProductScanParser.parsePackageSize(it.text) }
            .distinctBy { it.unitFamily to it.normalizedBaseQuantity }
        val size = packages.singleOrNull()
        val variants = panel.filter { it.role == ProductLayoutRole.VARIANT }.distinctBy { normalized(it.text) }
        val explicitBrands = panel.filter { it.role == ProductLayoutRole.BRAND }.distinctBy { normalized(it.text) }
        val layoutBrands = if (name == null || size == null || explicitBrands.isNotEmpty()) emptyList() else
            panel.filter { it.role == ProductLayoutRole.UNRESOLVED && brandShape.matches(it.text) &&
                !looksGeneric(it.text) && !sameText(it.text, name.text) }
                .map { it.copy(role = ProductLayoutRole.BRAND, evidence = "ALIGNED_WITH_PRODUCT_AND_PACKAGE") }
                .distinctBy { normalized(it.text) }
        val brand = (explicitBrands.ifEmpty { layoutBrands }).singleOrNull()
        val review = if (names.isEmpty() && candidates.none {
                it.role == ProductLayoutRole.UNRESOLVED || it.role == ProductLayoutRole.BRAND
            }) ProductLayoutReview.UNKNOWN else ProductLayoutReview.NEEDS_CONFIRMATION
        return ProductLayoutResult(
            candidates = candidates.map { candidate ->
                layoutBrands.firstOrNull { it.box == candidate.box && it.text == candidate.text } ?: candidate
            },
            productName = name?.text, brand = brand?.text, variant = variants.singleOrNull()?.text,
            packageSize = size, review = review,
            reasons = buildList {
                if (name == null) add(if (names.size > 1) "COMPETING_PRODUCT_NAMES" else "NO_PRODUCT_ROLE_EVIDENCE")
                if (brand == null) add("NO_UNIQUE_BRAND_EVIDENCE")
                if (variants.size > 1) add("COMPETING_VARIANTS")
                if (packages.size > 1) add("COMPETING_PACKAGE_SIZES")
                if (review == ProductLayoutReview.NEEDS_CONFIRMATION) add("LAYOUT_IS_NOT_SKU_VERIFICATION")
            }
        )
    }

    private fun classify(box: OcrLineBox): List<ProductLayoutCandidate> {
        if ('\n' in box.text || '\r' in box.text) {
            return listOf(ProductLayoutCandidate(box.text, ProductLayoutRole.UNRESOLVED, box, "NO_LINE_GEOMETRY"))
        }
        val text = box.text.trim().replace(Regex("\\s+"), " ")
        val parts = separator.split(text)
        if (parts.size == 2) {
            val separated = parts.map { classifyText(it, box) }
            if (separated.any { it.role == ProductLayoutRole.PRODUCT_NAME }) return separated
        }
        return listOf(classifyText(text, box))
    }

    private fun classifyText(text: String, box: OcrLineBox): ProductLayoutCandidate {
        val norm = normalized(text)
        fun candidate(role: ProductLayoutRole, evidence: String, value: String = text) =
            ProductLayoutCandidate(value, role, box, evidence)
        return when {
            expiry.containsMatchIn(norm) -> candidate(ProductLayoutRole.EXPIRY, "DATE_OR_LOT")
            ingredients.containsMatchIn(norm) -> candidate(ProductLayoutRole.INGREDIENTS, "METADATA_HEADING")
            price.containsMatchIn(text) || price.containsMatchIn(norm) -> candidate(ProductLayoutRole.PRICE, "PRICE_CUE")
            barcode.matches(norm) -> candidate(ProductLayoutRole.BARCODE, "DIGITS_OR_BARCODE_LABEL")
            marketing.containsMatchIn(norm) -> candidate(ProductLayoutRole.MARKETING, "PROMOTIONAL_CUE")
            packageLabel.matches(norm) && ProductScanParser.parsePackageSize(text) != null ->
                candidate(ProductLayoutRole.PACKAGE, "NUMBER_AND_SUPPORTED_UNIT")
            variantCue.matches(norm) || ProductScanParser.detectVariant(text)?.let { sameText(it, text) } == true ->
                candidate(ProductLayoutRole.VARIANT, "FLAVOR_OR_STYLE_PHRASE")
            brandPrefix.containsMatchIn(text) && text.replace(brandPrefix, "").any(Char::isLetter) ->
                candidate(ProductLayoutRole.BRAND, "EXPLICIT_BRAND_LABEL", text.replace(brandPrefix, ""))
            text.endsWith("™") || text.endsWith("®") ->
                candidate(ProductLayoutRole.BRAND, "TRADEMARK_MARK", text.dropLast(1).trim())
            productNoun.matches(norm) -> candidate(ProductLayoutRole.PRODUCT_NAME, "PRODUCT_TYPE_PHRASE")
            ProductScanParser.detectBrand(text)?.let { sameText(it, text) } == true ->
                candidate(ProductLayoutRole.BRAND, "KNOWN_BRAND_EXACT")
            looksGeneric(text) -> candidate(ProductLayoutRole.BACKGROUND, "GENERIC_CATEGORY")
            else -> candidate(ProductLayoutRole.UNRESOLVED, "INSUFFICIENT_ROLE_EVIDENCE")
        }
    }

    private fun panelAround(name: ProductLayoutCandidate, candidates: List<ProductLayoutCandidate>): List<ProductLayoutCandidate> {
        val column = candidates.filter { it.role in setOf(
            ProductLayoutRole.PRODUCT_NAME, ProductLayoutRole.BRAND, ProductLayoutRole.VARIANT,
            ProductLayoutRole.PACKAGE, ProductLayoutRole.UNRESOLVED
        ) && aligned(name.box, it.box) }
        val index = column.indexOf(name)
        val above = column.take(index).asReversed()
        val below = column.drop(index + 1)
        fun connected(neighbors: List<ProductLayoutCandidate>): List<ProductLayoutCandidate> {
            var previous = name.box
            return neighbors.takeWhile { candidate ->
                val near = samePanel(previous, candidate.box)
                previous = candidate.box
                near
            }
        }
        return connected(above).asReversed() + name + connected(below)
    }

    private fun aligned(a: OcrLineBox, b: OcrLineBox): Boolean {
        val overlap = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val narrower = minOf(a.right - a.left, b.right - b.left)
        return overlap >= narrower * 0.5
    }

    private fun samePanel(a: OcrLineBox, b: OcrLineBox): Boolean {
        val gap = maxOf(a.top, b.top) - minOf(a.bottom, b.bottom)
        val height = maxOf(a.bottom - a.top, b.bottom - b.top)
        return aligned(a, b) && gap <= height * 4
    }

    private fun inMetadataColumn(header: OcrLineBox, line: OcrLineBox): Boolean =
        line.top >= header.bottom && samePanel(header, line) &&
            kotlin.math.abs(line.left - header.left) <= header.bottom - header.top

    private fun looksGeneric(text: String) = normalized(text) in setOf(
        "DRINK", "FOOD", "BOTTLE", "SNACK", "PRODUCT", "DO UONG", "THUC PHAM", "TRA", "SUA", "NUOC", "CA PHE", "BANH"
    )

    private fun sameText(a: String, b: String) = normalized(a) == normalized(b)
    private fun normalized(text: String) = ReceiptScanParser.normalizeAsciiUpper(text.trim())
}
