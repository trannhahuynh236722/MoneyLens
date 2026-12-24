package com.moneylens.app.data.smartsnap

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight per-account memory of "product name -> category the user confirmed".
 *
 * - Written only after a transaction is actually saved (user-confirmed choice).
 * - Lookup prefers an exact normalized name, then a strong word-overlap match.
 * - Remembered categories are only returned if they still exist in the active category list,
 *   so archived/deleted categories are never resurrected.
 * - Works purely in-memory until [attach] is called (keeps unit tests hermetic).
 */
object CategoryMemoryStore {

    private const val PREFS = "smartsnap_category_memory"
    private const val MAX_ENTRIES_PER_ACCOUNT = 400
    private const val MIN_OVERLAP_SCORE = 0.6

    internal data class Entry(val categoryId: Long?, val categoryName: String, val updatedAt: Long)

    private val cache = ConcurrentHashMap<String, MutableMap<String, Entry>>()
    @Volatile private var prefs: SharedPreferences? = null

    fun attach(context: Context) {
        if (prefs == null) {
            synchronized(this) {
                if (prefs == null) {
                    prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    cache.clear()
                }
            }
        }
    }

    /** Test helper / logout: drops in-memory state (persisted data stays per account). */
    fun clearCache() = cache.clear()

    internal fun productKey(productName: String?): String {
        if (productName.isNullOrBlank()) return ""
        val normalized = java.text.Normalizer.normalize(productName, java.text.Normalizer.Form.NFD)
            .replace("\\p{M}".toRegex(), "")
            .replace("đ", "d")
            .replace("Đ", "D")
            .lowercase(java.util.Locale.ROOT)
        return normalized.replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
    }

    private fun accountMap(accountKey: String): MutableMap<String, Entry> =
        cache.getOrPut(accountKey) { load(accountKey) }

    private fun load(accountKey: String): MutableMap<String, Entry> {
        val map = LinkedHashMap<String, Entry>()
        val raw = prefs?.getString("acct:$accountKey", null) ?: return map
        runCatching {
            val obj = JSONObject(raw)
            obj.keys().forEach { key ->
                val e = obj.getJSONObject(key)
                val id = if (e.has("id") && !e.isNull("id")) e.getLong("id") else null
                map[key] = Entry(id, e.getString("name"), e.optLong("ts", 0L))
            }
        }
        return map
    }

    private fun persist(accountKey: String, map: Map<String, Entry>) {
        val p = prefs ?: return
        val obj = JSONObject()
        map.forEach { (key, e) ->
            obj.put(key, JSONObject().apply {
                put("id", e.categoryId ?: JSONObject.NULL)
                put("name", e.categoryName)
                put("ts", e.updatedAt)
            })
        }
        p.edit().putString("acct:$accountKey", obj.toString()).apply()
    }

    /** Records the user's confirmed category for [productName]. Ignores placeholder titles. */
    fun remember(accountKey: String, productName: String?, categoryId: Long?, categoryName: String?) {
        val key = productKey(productName)
        val name = categoryName?.trim().orEmpty()
        if (key.length < 3 || name.isEmpty() || isPlaceholder(productName)) return
        val map = accountMap(accountKey)
        synchronized(map) {
            map[key] = Entry(categoryId, name, System.currentTimeMillis())
            if (map.size > MAX_ENTRIES_PER_ACCOUNT) {
                map.entries.sortedBy { it.value.updatedAt }
                    .take(map.size - MAX_ENTRIES_PER_ACCOUNT)
                    .forEach { map.remove(it.key) }
            }
            persist(accountKey, map)
        }
    }

    fun lookup(
        accountKey: String,
        productName: String?,
        availableCategories: List<CategoryCandidate>
    ): CategorySuggestion? {
        val key = productKey(productName)
        if (key.length < 3 || isPlaceholder(productName)) return null
        val map = accountMap(accountKey)
        val snapshot = synchronized(map) { map.toMap() }
        if (snapshot.isEmpty()) return null

        val exact = snapshot[key]
        val (entry, isExact) = if (exact != null) {
            exact to true
        } else {
            val words = key.split(' ').toSet()
            snapshot.entries
                .map { (k, v) -> v to overlapScore(words, k.split(' ').toSet()) }
                .filter { it.second >= MIN_OVERLAP_SCORE }
                .maxWithOrNull(compareBy<Pair<Entry, Double>> { it.second }.thenBy { it.first.updatedAt })
                ?.let { it.first to false }
                ?: return null
        }

        val resolved = availableCategories.firstOrNull { entry.categoryId != null && it.categoryId == entry.categoryId }
            ?: availableCategories.firstOrNull { it.name.trim().equals(entry.categoryName, ignoreCase = true) }
            ?: return null

        return CategorySuggestion(
            categoryId = resolved.categoryId,
            categoryName = resolved.name,
            isLowConfidence = false,
            evidenceNote = if (isExact) "Gợi ý theo lựa chọn trước đây của bạn."
            else "Gợi ý theo sản phẩm tương tự bạn từng lưu."
        )
    }

    /** Dice-like overlap requiring at least two shared meaningful words. */
    private fun overlapScore(a: Set<String>, b: Set<String>): Double {
        val shared = a.intersect(b).count { it.length >= 2 }
        if (shared < 2) return 0.0
        return (2.0 * shared) / (a.size + b.size)
    }

    private fun isPlaceholder(productName: String?): Boolean {
        val n = productName?.trim().orEmpty()
        return n.isEmpty() || n == "Sản phẩm quét nhanh" || n == "Chưa nhận diện được sản phẩm" ||
            n == "Hóa đơn AI" || n == "Sản phẩm chụp lẻ" || n.startsWith("Sản phẩm #")
    }
}
