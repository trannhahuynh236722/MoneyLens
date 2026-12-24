package com.moneylens.app.data

import com.moneylens.app.data.smartsnap.CategoryCandidate
import com.moneylens.app.data.smartsnap.CategoryMemoryStore
import com.moneylens.app.data.smartsnap.CategorySuggestion
import java.text.Normalizer
import java.util.Locale

/**
 * Utility for matching raw product titles or manually entered transaction names
 * into one of the predefined EXPENSE categories in MoneyLens.
 */
object CategoryAutoMatcher {

    private val CATEGORY_RULES = mapOf(
        "Ăn uống" to listOf(
            "com", "pho", "bun", "hu tieu", "mi", "chao", "lau", "nuong", "buffet", "banh", "keo",
            "snack", "do an", "thuc an", "tra sua", "ca phe", "cafe", "nuoc ngot", "sting", "pepsi",
            "coca", "nuoc suoi", "sua", "trai cay", "rau", "thit", "ca", "trung", "an sang",
            "an trua", "an toi", "an vat", "quan an", "nha hang", "lotteria", "kfc", "highlands",
            "katinat", "phuc long", "bia", "ruou"
        ),
        "Di chuyển" to listOf(
            "xang", "dau", "grab", "be", "gojek", "taxi", "xanh sm", "ve xe", "xe buyt", "bus",
            "ve may bay", "ve tau", "gui xe", "giu xe", "rua xe", "sua xe", "thay nhot", "lop xe",
            "cau duong", "etc", "ve phà", "ve pha"
        ),
        "Chăm sóc cá nhân" to listOf(
            "tay trang", "nuoc tay trang", "dau tay trang", "sua rua mat", "rua mat", "toner",
            "nuoc hoa hong", "serum", "tinh chat", "kem duong", "kem chong nang", "chong nang",
            "mat na", "mask", "tay te bao chet", "dau goi", "dau xa", "xit moc toc", "xit duong",
            "moc toc", "duong toc", "toc", "sua tam", "xa phong", "body mist", "nuoc hoa",
            "lan khu mui", "khu mui", "son", "phan", "my pham", "kem danh rang", "ban chai",
            "nuoc suc mieng", "chi nha khoa", "dao cao", "bang ve sinh", "bong tay trang",
            "cat toc", "lam mong", "nail", "spa", "goi dau", "massage", "duong the", "lotion",
            "powder", "setting powder", "compact powder", "foundation", "concealer", "cushion",
            "primer", "blush", "highlighter", "bronzer", "eyeshadow", "eyeliner", "mascara",
            "eyebrow", "lipstick", "lip gloss", "lip tint", "lip balm", "makeup", "cosmetic", "cosmetics",
            "cleanser", "micellar", "makeup remover", "essence", "ampoule", "moisturizer",
            "cream", "sunscreen", "sunblock", "spf", "sheet mask", "exfoliator", "scrub",
            "retinol", "skincare", "bha", "aha", "niacinamide",
            "shampoo", "conditioner", "hair spray", "hair mist", "hair oil", "hair mask",
            "body wash", "shower gel", "body lotion", "deodorant", "perfume", "fragrance",
            "toothpaste", "toothbrush", "mouthwash"
        ),
        "Sức khỏe" to listOf(
            "thuoc", "vitamin", "thuc pham chuc nang", "khau trang", "y te", "kham benh",
            "bac si", "benh vien", "nha khoa", "nho rang", "xet nghiem", "tiem", "vaccine",
            "bang gac", "con sat trung", "nuoc muoi sinh ly", "nho mat", "thuoc nho mat",
            "kinh can", "tap gym", "gym", "yoga", "bo loc"
        ),
        "Thời trang" to listOf(
            "ao", "quan", "vay", "dam", "giay", "dep", "sandal", "tui xach", "balo", "vi da",
            "that lung", "mu", "non", "kinh mat", "dong ho", "trang suc", "nhan", "vong",
            "day chuyen", "tat", "vo", "do lot", "ao khoac", "hoodie", "blazer", "so mi"
        ),
        "Công nghệ" to listOf(
            "sac", "cu sac", "cap sac", "day sac", "pin du phong", "sac du phong", "tai nghe",
            "loa", "chuot", "ban phim", "usb", "the nho", "o cung", "ssd", "dien thoai",
            "laptop", "ipad", "may tinh", "op lung", "cuong luc", "man hinh", "webcam",
            "phan mem", "ban quyen", "icloud", "google one", "chatgpt"
        ),
        "Nhà ở" to listOf(
            "tien nha", "thue nha", "tien tro", "phong tro", "chung cu", "noi that", "chan",
            "ga", "goi", "nem", "den", "quat", "may lanh", "dieu hoa", "tu lanh", "may giat",
            "bep", "noi", "chao", "chen", "bat", "dia", "ly", "coc", "nuoc lau san", "nuoc giat",
            "bot giat", "nuoc xa", "nuoc rua chen", "giay ve sinh", "khan giay", "tui rac",
            "choi", "cay lau nha", "sua chua", "o khoa"
        ),
        "Hóa đơn" to listOf(
            "dien", "tien dien", "nuoc", "tien nuoc", "internet", "wifi", "cap quang",
            "truyen hinh", "tien dien thoai", "nap the", "4g", "5g", "cuoc", "hoa don", "gas",
            "binh gas", "phi dich vu", "phi quan ly", "bao hiem"
        ),
        "Giải trí" to listOf(
            "xem phim", "ve phim", "cgv", "lotte cinema", "galaxy", "netflix", "spotify",
            "youtube premium", "game", "nap game", "steam", "karaoke", "bida", "bowling",
            "du lich", "khach san", "homestay", "ve tham quan", "concert", "nhac"
        ),
        "Học tập" to listOf(
            "sach", "vo", "tap", "but", "viet", "thuoc", "compa", "hoc phi", "khoa hoc",
            "gia su", "in an", "photocopy", "tai lieu", "giao trinh", "thi", "le phi thi",
            "ielts", "toeic", "vstep", "van phong pham"
        ),
        "Quà tặng" to listOf(
            "qua", "qua tang", "sinh nhat", "cuoi", "dam cuoi", "mung cuoi", "mung tho",
            "li xi", "hoa", "bo hoa", "thiep", "goi qua", "bieu", "tang"
        ),
        "Mua sắm" to listOf(
            "sieu thi", "bach hoa", "coopmart", "winmart", "emart", "aeon", "shopee", "lazada",
            "tiktok shop", "tiki", "mua sam"
        )
    )

    private fun normalizeString(input: String): String {
        val normalized = Normalizer.normalize(input, Normalizer.Form.NFD)
            .replace("\\p{M}".toRegex(), "")
            .replace("đ", "d")
            .replace("Đ", "D")
            .lowercase(Locale.ROOT)
        return normalized.replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Finds the category name based on exact whole-word keyword rules.
     */
    fun matchToCategoryName(title: String?): String? {
        if (title.isNullOrBlank()) return null

        val normalizedTitle = normalizeString(title)
        if (normalizedTitle.isEmpty()) return null

        val paddedTitle = " $normalizedTitle "

        var bestMatch: String? = null
        var maxLength = -1
        for ((category, keywords) in CATEGORY_RULES) {
            for (keyword in keywords) {
                if (paddedTitle.contains(" $keyword ")) {
                    if (keyword.length > maxLength) {
                        maxLength = keyword.length
                        bestMatch = category
                    }
                }
            }
        }
        return bestMatch
    }

    /**
     * Suggests a category considering Personal Memory (C) -> AI Hint (A) -> Keyword Match (A) -> "Mua sắm"
     */
    fun suggest(
        availableCategories: List<CategoryCandidate>,
        productName: String?,
        accountKey: String? = null,
        categoryHint: String? = null,
        matchedMemoryCategoryName: String? = null
    ): CategorySuggestion {
        if (availableCategories.isEmpty()) {
            return CategorySuggestion(
                categoryId = null,
                categoryName = null,
                isLowConfidence = true,
                evidenceNote = "Chưa có danh mục chi tiêu khả dụng."
            )
        }

        // 1. Matched memory from parameter (HybridRecognitionEngine memory lookup result)
        if (!matchedMemoryCategoryName.isNullOrBlank()) {
            val candidate = availableCategories.find { it.name.equals(matchedMemoryCategoryName, ignoreCase = true) }
            if (candidate != null) {
                return CategorySuggestion(
                    categoryId = candidate.categoryId,
                    categoryName = candidate.name,
                    isLowConfidence = false,
                    evidenceNote = "Nhớ từ giao dịch trước đây."
                )
            }
        }

        // 1b. Fallback to CategoryMemoryStore (local persistent map)
        if (accountKey != null && !productName.isNullOrBlank()) {
            CategoryMemoryStore.lookup(accountKey, productName, availableCategories)?.let { return it }
        }

        // 2. Gemini hint (productCategoryHint)
        if (!categoryHint.isNullOrBlank()) {
            val hintNorm = normalizeString(categoryHint)
            val candidate = availableCategories.find {
                normalizeString(it.name) == hintNorm || it.name.equals(categoryHint, ignoreCase = true)
            }
            if (candidate != null) {
                return CategorySuggestion(
                    categoryId = candidate.categoryId,
                    categoryName = candidate.name,
                    isLowConfidence = false,
                    evidenceNote = "Gợi ý từ AI Cloud."
                )
            }
        }

        // 3. Auto Matcher (Keywords on whole words)
        val matchedName = matchToCategoryName(productName)
        if (matchedName != null) {
            val candidate = availableCategories.find { it.name.equals(matchedName, ignoreCase = true) }
            if (candidate != null) {
                return CategorySuggestion(
                    categoryId = candidate.categoryId,
                    categoryName = candidate.name,
                    isLowConfidence = false,
                    evidenceNote = "Gợi ý theo từ khóa."
                )
            }
        }

        // 4. Fallback to "Mua sắm"
        val fallback = availableCategories.find { it.name.equals("Mua sắm", ignoreCase = true) }
        return CategorySuggestion(
            categoryId = fallback?.categoryId,
            categoryName = fallback?.name ?: "Mua sắm",
            isLowConfidence = true,
            evidenceNote = "Không khớp quy tắc, lùi về Mua sắm."
        )
    }
}
