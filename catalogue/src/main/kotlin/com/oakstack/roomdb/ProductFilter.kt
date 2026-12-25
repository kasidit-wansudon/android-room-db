package com.oakstack.roomdb

import androidx.room3.RoomRawQuery
import java.text.Normalizer

/** What [Catalogue.products] should show. All conditions have to be met. */
public data class ProductFilter(
    /** Every word has to occur in the name, the SKU or the description, also in the middle of a word. */
    val text: String = "",
    val categoryId: Long? = null,
    /** The product has to have all of them. */
    val tags: Set<String> = emptySet(),
    /** Only products that have to be ordered again. */
    val lowStockOnly: Boolean = false,
    val limit: Int = 100,
)

internal fun ProductFilter.toQuery(): RoomRawQuery {
    val words = text.composed().split(WHITESPACE).map { word -> word.filterNot(Char::isISOControl) }
        .filter(String::isNotEmpty).distinct().take(MAX_WORDS)
    // The index knows groups of three characters. A shorter word is not in it and has to be looked for in the rows.
    val (indexed, short) = words.partition { it.codePointCount(0, it.length) >= 3 }

    val conditions = mutableListOf<String>()
    val arguments = mutableListOf<Any>()
    fun where(condition: String, vararg values: Any) {
        conditions += condition
        arguments.addAll(values)
    }

    if (indexed.isNotEmpty()) {
        // In quotes the text is only text. Without them "AND", "*", "-" or "sku:" would be commands of FTS5.
        where("products_fts MATCH ?", indexed.joinToString(" ") { "\"${it.replace("\"", "\"\"")}\"" })
    }
    short.forEach { word ->
        val pattern = "%${word.replace(LIKE_COMMANDS) { "\\" + it.value }}%"
        where("""(p.name LIKE ? ESCAPE '\' OR p.sku LIKE ? ESCAPE '\' OR p.description LIKE ? ESCAPE '\')""", pattern, pattern, pattern)
    }
    categoryId?.let { where("p.category_id = ?", it) }
    if (lowStockOnly) where("p.stock <= p.low_stock_at")
    tags.mapTo(mutableSetOf(), ::normalTag).forEach { tag ->
        where("p.id IN (SELECT product_id FROM product_tags JOIN tags ON tags.id = tag_id WHERE tags.name = ?)", tag)
    }

    val sql = buildString {
        append("SELECT p.id, p.sku, p.name, p.price, p.stock, p.low_stock_at, c.name AS category FROM products p ")
        append("LEFT JOIN categories c ON c.id = p.category_id ")
        if (indexed.isNotEmpty()) append("JOIN products_fts ON products_fts.rowid = p.id ")
        if (conditions.isNotEmpty()) conditions.joinTo(this, " AND ", prefix = "WHERE ", postfix = " ")
        append("ORDER BY ")
        // A hit in the name counts more than one in the description. Smaller is better in FTS5.
        if (indexed.isNotEmpty()) append("bm25(products_fts, 10.0, 5.0, 1.0), ")
        append("p.name COLLATE NOCASE, p.id LIMIT ?")
    }
    arguments += limit.toLong()

    return RoomRawQuery(sql) { statement ->
        arguments.forEachIndexed { index, value ->
            if (value is Long) statement.bindLong(index + 1, value) else statement.bindText(index + 1, value as String)
        }
    }
}

/** Tags differ only by their letters: " Sale" and "sale" are the same. */
internal fun normalTag(tag: String): String = tag.trim().lowercase()

/**
 * "é" can be one character or an "e" with an accent after it. The index drops such an accent, so "fé" in the
 * second form looks long enough for it and is not. Text is therefore saved and looked for in the first form.
 */
internal fun String.composed(): String = Normalizer.normalize(this, Normalizer.Form.NFC)

private const val MAX_WORDS = 20
private val WHITESPACE = Regex("""[\s\p{Z}]+""")
private val LIKE_COMMANDS = Regex("[%_\\\\]")
