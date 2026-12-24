package com.moneylens.app.data.smartsnap

import java.util.Locale

data class ProductScanExtraction(
    val productName: String?,
    val brandHint: String?,
    val barcodeValue: String?,
    val barcodeFormat: String?,
    val visibleUnitPrice: Long?,
    val conflictingPrices: List<Long>,
    val genericLabels: List<String>,
    val isGenericLabelOnly: Boolean,
    val evidenceNotes: List<String>,
    val brand: String? = null,
    val variant: String? = null,
    val packageSize: String? = null,
    val packageUnit: String? = null,
    val unitFamily: PackageUnitFamily? = null,
    val normalizedUnitQuantityBase: Double? = null,
    val unresolvedTitleCandidates: List<String> = emptyList()
)

/**
 * Pure Quick Scan analyzer for packaged products / items.
 * Coordinates Barcode, OCR text, and generic Image Labeling outputs while extracting
 * structured brand, variant, and normalized package size/unit (e.g. 180ml, 1L, 500g, 80g).
 *
 * Strict rules:
 * - Generic Image Labels (e.g. "Bottle", "Drink", "Food") are NEVER treated as verified SKU/brand names.
 * - Barcodes, expiry dates (HSD/NSX/EXP/MFG), weights (g/ml/kg), and percentages are NEVER treated as prices.
 */
object ProductScanParser {

    private val NON_PRODUCT_NOISE_PREFIXES = listOf(
        "HSD", "NSX", "EXP", "MFG", "BEST BEFORE", "USE BY", "LOT", "BATCH",
        "THANH PHAN", "INGREDIENTS", "HUONG DAN", "BAO QUAN", "KHOI LUONG", "NET WT",
        "THE TICH", "MADE IN", "XUAT XU", "SAN XUAT", "GIA:", "GIA BAN", "PRICE"
    )

    private val PRICE_CONTEXT_KEYWORDS = listOf(
        "GIA", "PRICE", "VND", "VNĐ", "NIEM YET", "KHUYEN MAI", "CHI CON", "BAN LE"
    )

    private val KNOWN_BRANDS = listOf(
        "TH True Milk" to listOf("TH TRUE MILK", "TH TRUE", "TH MILK"),
        "Vinamilk" to listOf("VINAMILK"),
        "Hảo Hảo" to listOf("HAO HAO"),
        "Omachi" to listOf("OMACHI"),
        "Highlands" to listOf("HIGHLANDS"),
        "Milo" to listOf("MILO"),
        "Nescafe" to listOf("NESCAFE"),
        "Coca-Cola" to listOf("COCA COLA", "COCA-COLA", "COCACOLA"),
        "Pepsi" to listOf("PEPSI"),
        "Lavie" to listOf("LAVIE", "LA VIE"),
        "Aquafina" to listOf("AQUAFINA"),
        "C2" to listOf("TRA XANH C2", "C2"),
        "Trà Xanh Không Độ" to listOf("KHONG DO", "TRA XANH 0 DO"),
        "Chinsu" to listOf("CHINSU", "CHIN SU"),
        "Nam Ngư" to listOf("NAM NGU"),
        "Oishi" to listOf("OISHI"),
        "Orion" to listOf("ORION", "CHOCOPIE"),
        "Kinh Đô" to listOf("KINH DO"),
        "Lifebuoy" to listOf("LIFEBUOY"),
        "Sunlight" to listOf("SUNLIGHT"),
        "Comfort" to listOf("COMFORT"),
        "Omo" to listOf("OMO"),
        "Sunsilk" to listOf("SUNSILK"),
        "Clear" to listOf("CLEAR"),
        "Colgate" to listOf("COLGATE"),
        "P/S" to listOf("P/S"),
        "Nutifood" to listOf("NUTIFOOD", "NUVI"),
        "Fami" to listOf("FAMI", "VINASOY"),
        "Dutch Lady" to listOf("DUTCH LADY", "CO GAI HA LAN"),
        "Yakult" to listOf("YAKULT"),
        "Sting" to listOf("STING"),
        "Red Bull" to listOf("RED BULL", "REDBULL"),
        "Revive" to listOf("REVIVE"),
        "Number 1" to listOf("NUMBER 1")
    )

    private val KNOWN_VARIANTS = listOf(
        "Ít đường" to listOf("IT DUONG", "LESS SUGAR", "LOW SUGAR"),
        "Không đường" to listOf("KHONG DUONG", "NO SUGAR", "ZERO SUGAR", "ZERO"),
        "Có đường" to listOf("CO DUONG", "SWEETENED"),
        "Hương dâu" to listOf("HUONG DAU", "VI DAU", "STRAWBERRY"),
        "Socola" to listOf("SOCOLA", "CHOCOLATE", "CHOCO"),
        "Matcha" to listOf("MATCHA", "TRA XANH"),
        "Tôm chua cay" to listOf("TOM CHUA CAY"),
        "Xốt bò hầm" to listOf("XOT BO HAM", "SOT BO HAM"),
        "Sườn hầm" to listOf("SUON HAM"),
        "Nguyên chất" to listOf("NGUYEN CHAT", "100%"),
        "Cà phê sữa" to listOf("CA PHE SUA"),
        "Bạc hà" to listOf("BAC HA", "MINT"),
        "Chanh" to listOf("HUONG CHANH", "VI CHANH", "LEMON"),
        "Đào" to listOf("HUONG DAO", "VI DAO", "PEACH"),
        "Cam" to listOf("HUONG CAM", "VI CAM", "ORANGE")
    )

    private val LABEL_TRANSLATION_VI = mapOf(
        "bottle" to "Chai / Lọ",
        "drink" to "Đồ uống",
        "beverage" to "Đồ uống",
        "coffee" to "Cà phê",
        "tea" to "Trà",
        "food" to "Thực phẩm",
        "snack" to "Đồ ăn vặt",
        "fruit" to "Trái cây",
        "dairy" to "Sản phẩm từ sữa",
        "milk" to "Sữa",
        "cosmetics" to "Mỹ phẩm",
        "skin care" to "Chăm sóc da",
        "book" to "Sách / Tài liệu",
        "electronics" to "Thiết bị điện tử",
        "clothing" to "Quần áo",
        "bag" to "Túi / Phụ kiện",
        "shoe" to "Giày dép"
    )

    fun parse(
        barcodes: List<BarcodeCandidate>,
        ocrText: String,
        imageLabels: List<ImageLabelCandidate>
    ): ProductScanExtraction {
        val primaryBarcode = barcodes.firstOrNull { it.rawValue.isNotBlank() }
        val lines = ocrText.lines().map { it.trim() }.filter { it.isNotBlank() }

        val mappedLabels = imageLabels
            .sortedByDescending { it.rawScore }
            .map { candidate ->
                val lower = candidate.label.trim().lowercase()
                LABEL_TRANSLATION_VI[lower] ?: candidate.label.trim()
            }
            .distinct()
            .take(5)

        val candidateNames = mutableListOf<String>()
        val visiblePrices = linkedSetOf<Long>()

        for (line in lines) {
            val norm = ReceiptScanParser.normalizeAsciiUpper(line)
            val isNoiseLine = NON_PRODUCT_NOISE_PREFIXES.any { norm.startsWith(it) || norm.contains("$it:") }
            val hasExpiryOrWeightOnly = Regex("^(?:HSD|NSX|EXP|MFG)\\b", RegexOption.IGNORE_CASE).containsMatchIn(norm)

            val price = extractVisiblePriceCandidate(line, primaryBarcode?.rawValue)
            if (price != null && !hasExpiryOrWeightOnly) {
                visiblePrices.add(price)
            }

            if (!isNoiseLine && !hasExpiryOrWeightOnly && isPlausibleProductTitleLine(line, norm, primaryBarcode?.rawValue)) {
                candidateNames.add(line)
            }
        }

        val productName = candidateNames
            .maxByOrNull { scoreTitleLine(it, candidateNames.indexOf(it)) }
            ?.take(120)

        val combinedTextForAttributes = lines.joinToString(" ")
        val detectedBrand = detectBrand(combinedTextForAttributes)
        val detectedVariant = detectVariant(combinedTextForAttributes)
        val parsedSize = parsePackageSize(combinedTextForAttributes)

        val conflicting = if (visiblePrices.size > 1) visiblePrices.toList() else emptyList()
        val singleVisiblePrice = if (visiblePrices.size == 1) visiblePrices.first() else null

        val isGenericOnly = productName == null && primaryBarcode == null && mappedLabels.isNotEmpty()
        val notes = mutableListOf<String>()
        if (primaryBarcode != null) {
            notes.add("Đã quét mã vạch (${primaryBarcode.formatLabel}: ${primaryBarcode.rawValue}).")
        }
        if (productName != null) {
            notes.add("Tên gợi ý đọc từ chữ trên bao bì.")
        } else if (mappedLabels.isNotEmpty()) {
            notes.add("Chỉ có nhãn phân loại hình ảnh chung (${mappedLabels.joinToString(", ")}); chưa xác định thương hiệu/SKU cụ thể.")
        }
        if (parsedSize != null) {
            notes.add("Dung tích / quy cách nhận diện: ${parsedSize.packageSize}.")
        }
        if (detectedVariant != null) {
            notes.add("Biến thể nhận diện: $detectedVariant.")
        }
        if (conflicting.isNotEmpty()) {
            notes.add("Thấy nhiều mức giá khác nhau trên ảnh (${conflicting.joinToString(", ")}), cần người dùng kiểm tra.")
        } else if (singleVisiblePrice != null) {
            notes.add("Giá đơn vị nhìn thấy trên ảnh/nhãn giá.")
        }

        return ProductScanExtraction(
            productName = productName,
            brandHint = detectedBrand,
            barcodeValue = primaryBarcode?.rawValue,
            barcodeFormat = primaryBarcode?.formatLabel,
            visibleUnitPrice = singleVisiblePrice,
            conflictingPrices = conflicting,
            genericLabels = mappedLabels,
            isGenericLabelOnly = isGenericOnly,
            evidenceNotes = notes,
            brand = detectedBrand,
            variant = detectedVariant,
            packageSize = parsedSize?.packageSize,
            packageUnit = parsedSize?.packageUnit,
            unitFamily = parsedSize?.unitFamily,
            normalizedUnitQuantityBase = parsedSize?.normalizedBaseQuantity,
            unresolvedTitleCandidates = candidateNames.distinct().filter { it != productName && it != detectedBrand }
        )
    }

    internal fun parseLayoutCandidate(lines: List<OcrLineBox>, width: Int, height: Int): ProductLayoutResult =
        ProductLayoutParser.parse(lines, width, height)

    fun detectBrand(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val norm = " ${ReceiptScanParser.normalizeAsciiUpper(text)} "
        for ((displayBrand, patterns) in KNOWN_BRANDS) {
            if (patterns.any { pattern -> norm.contains(" $pattern ") || norm.contains(pattern) && pattern.length >= 4 }) {
                return displayBrand
            }
        }
        return null
    }

    fun detectVariant(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val norm = ReceiptScanParser.normalizeAsciiUpper(text)
        for ((displayVariant, patterns) in KNOWN_VARIANTS) {
            if (patterns.any { pattern -> norm.contains(pattern) }) {
                return displayVariant
            }
        }
        return null
    }

    /**
     * Parses package sizes such as "180ml", "1L", "1.5 lít", "500g", "1kg", "80gr", "4 hộp", "6 lon".
     * Rejects expiry dates or prices.
     */
    fun parsePackageSize(text: String?): ParsedPackageSize? {
        if (text.isNullOrBlank()) return null
        val cleaned = ReceiptScanParser.normalizeAsciiUpper(text)
            .replace(Regex("(?:HSD|NSX|EXP|MFG)[:\\s]*[0-9/\\-.]+"), " ")

        val unitRegex = Regex(
            "\\b(\\d{1,4}(?:[.,]\\d{1,3})?)\\s*(ML|CL|DL|LITRES|LITERS|LITRE|LITER|LIT|L|MG|KG|GRAMS|GRAM|GRS|GR|G|GOI|HOP|CHAI|LON|VIEN|TUYP|CAI|PACK|ITEMS?)\\b"
        )
        val match = unitRegex.find(cleaned) ?: return null
        val rawNumber = match.groupValues[1].replace(',', '.').toBigDecimalOrNull() ?: return null
        if (rawNumber.signum() <= 0) return null
        val rawUnit = match.groupValues[2]

        val (canonicalUnit, family, multiplier) = when (rawUnit) {
            "ML" -> Triple("ml", PackageUnitFamily.VOLUME, 1.0)
            "CL" -> Triple("cl", PackageUnitFamily.VOLUME, 10.0)
            "DL" -> Triple("dl", PackageUnitFamily.VOLUME, 100.0)
            "L", "LIT", "LITRE", "LITER", "LITRES", "LITERS" -> Triple("L", PackageUnitFamily.VOLUME, 1000.0)
            "MG" -> Triple("mg", PackageUnitFamily.WEIGHT, 0.001)
            "G", "GR", "GRS", "GRAM", "GRAMS" -> Triple("g", PackageUnitFamily.WEIGHT, 1.0)
            "KG" -> Triple("kg", PackageUnitFamily.WEIGHT, 1000.0)
            "GOI" -> Triple("gói", PackageUnitFamily.COUNT, 1.0)
            "HOP" -> Triple("hộp", PackageUnitFamily.COUNT, 1.0)
            "CHAI" -> Triple("chai", PackageUnitFamily.COUNT, 1.0)
            "LON" -> Triple("lon", PackageUnitFamily.COUNT, 1.0)
            "VIEN" -> Triple("viên", PackageUnitFamily.COUNT, 1.0)
            "TUYP" -> Triple("tuýp", PackageUnitFamily.COUNT, 1.0)
            "CAI", "ITEM", "ITEMS" -> Triple("cái", PackageUnitFamily.COUNT, 1.0)
            "PACK" -> Triple("lốc", PackageUnitFamily.COUNT, 1.0)
            else -> return null
        }

        val numDisplay = rawNumber.stripTrailingZeros().toPlainString()
        val sizeDisplay = if (family == PackageUnitFamily.COUNT) "$numDisplay $canonicalUnit" else "$numDisplay$canonicalUnit"
        return ParsedPackageSize(
            packageSize = sizeDisplay,
            packageUnit = canonicalUnit,
            unitFamily = family,
            normalizedBaseQuantity = rawNumber.toDouble() * multiplier
        )
    }

    private fun extractVisiblePriceCandidate(line: String, barcodeValue: String?): Long? {
        val norm = ReceiptScanParser.normalizeAsciiUpper(line)
        if (barcodeValue != null && line.contains(barcodeValue)) return null
        if (Regex("\\b(?:HSD|NSX|EXP|MFG|LOT|MST|TEL)\\b").containsMatchIn(norm)) return null

        // Require either currency/price indicator OR formatted thousands separator (e.g. 45.000 / 45,000 / 45k)
        val hasPriceCue = PRICE_CONTEXT_KEYWORDS.any { norm.contains(it) } ||
            line.contains('đ', ignoreCase = true) ||
            Regex("\\d+[.,]\\d{3}").containsMatchIn(line) ||
            Regex("\\b\\d{1,4}[kK]\\b").containsMatchIn(line)
        if (!hasPriceCue) return null

        return ReceiptScanParser.extractVietnamesePriceFromLine(line)
    }

    private fun isPlausibleProductTitleLine(line: String, normUpper: String, barcodeValue: String?): Boolean {
        if (line.length < 3) return false
        if (barcodeValue != null && line.contains(barcodeValue)) return false
        if (!line.any { it.isLetter() }) return false
        if (line.all { it.isDigit() || it.isWhitespace() || it in setOf('.', ',', '-', '/', ':', 'đ', 'Đ') }) return false
        if (Regex("^\\d+(?:[.,]\\d+)?\\s*(?:g|kg|ml|l|lit|%|vnd|đ)$", RegexOption.IGNORE_CASE).matches(normUpper)) return false
        if (PRICE_CONTEXT_KEYWORDS.any { normUpper.startsWith(it) }) return false
        return true
    }

    private fun scoreTitleLine(line: String, orderIndex: Int): Int {
        val letterCount = line.count { it.isLetter() }
        val digitCount = line.count { it.isDigit() }
        val topBonus = (6 - orderIndex).coerceAtLeast(0) * 4
        return letterCount * 2 - digitCount + topBonus
    }
}

internal fun ProductScanExtraction.withoutUnlinkedPrice(): ProductScanExtraction =
    if (productName == null && barcodeValue == null) copy(visibleUnitPrice = null, conflictingPrices = emptyList()) else this

private val explicitProductPrice = Regex("""\b(?:GIA\s+(?:BAN|NIEM\s+YET)|DON\s+GIA|PRICE|VND)\b|\d\s*[₫đ](?=\s|$)""", RegexOption.IGNORE_CASE)

internal fun ProductScanExtraction.requireObservedPriceLabel(text: String): ProductScanExtraction {
    val labeled = text.lineSequence().filter { explicitProductPrice.containsMatchIn(ReceiptScanParser.normalizeAsciiUpper(it)) ||
        explicitProductPrice.containsMatchIn(it) }
        .mapNotNull(ReceiptScanParser::extractVietnamesePriceFromLine).toSet()
    return copy(
        visibleUnitPrice = visibleUnitPrice?.takeIf { it in labeled },
        conflictingPrices = conflictingPrices.filter { it in labeled }
    )
}
