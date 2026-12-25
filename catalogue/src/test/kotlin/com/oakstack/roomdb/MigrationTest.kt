package com.oakstack.roomdb

import androidx.room3.testing.MigrationTestHelper
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MigrationTest {
    private val file = RuntimeEnvironment.getApplication().getDatabasePath("old.db").also { it.parentFile!!.mkdirs() }

    @get:Rule val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(), file, BundledSQLiteDriver(), CatalogueDatabase::class,
    )

    /** What was in the database before, and which rows are there after all migrations. */
    private fun migrate(vararg oldData: String, check: (SQLiteConnection) -> Unit) = runBlocking {
        helper.createDatabase(1).use { old -> oldData.forEach(old::execSQL) }
        // One version after the other; the helper compares the tables with the exported schema every time.
        for (version in 2..3) helper.runMigrationsAndValidate(version, listOf(WholePricesAndForeignKeys)).close()
        helper.runMigrationsAndValidate(4, emptyList()).use(check)
    }

    private fun product(id: Int, name: String = "Product $id", price: String = "1.0", category: Int? = null) =
        "INSERT INTO products VALUES ($id, 'SKU-$id', '$name', NULL, $price, 5, $category, 1700000000000)"

    @Test fun `prices become whole numbers without losing a unit`() = migrate(
        product(1, price = "19.99"), product(2, price = "0.29"), product(3, price = "1.15"),
        product(4, price = "1250"), product(5, price = "0"), product(6, price = "9999999.99"),
    ) { db ->
        assertEquals(listOf("1999", "29", "115", "125000", "0", "999999999"), db.column("SELECT price FROM products ORDER BY id"))
        assertEquals(listOf("integer"), db.column("SELECT DISTINCT typeof(price) FROM products"))
    }

    @Test fun `everything else stays the same`() = migrate(
        "INSERT INTO categories VALUES (3, 'Coffee', 'cup')",
        "INSERT INTO tags VALUES (8, 'sale')",
        product(7, name = "Drip bag", category = 3),
        "INSERT INTO product_tags VALUES (7, 8)",
    ) { db ->
        assertEquals(
            listOf("7|SKU-7|Drip bag|5|0|3|1700000000000"),
            db.column("SELECT concat_ws('|', id, sku, name, description, stock, low_stock_at, category_id, created_at) FROM products"),
        )
        assertEquals(listOf("7|8"), db.column("SELECT product_id || '|' || tag_id FROM product_tags"))
    }

    @Test fun `links to deleted rows do not survive`() = migrate(
        "INSERT INTO tags VALUES (1, 'sale')",
        product(1, category = 99),
        "INSERT INTO product_tags VALUES (1, 1), (1, 99), (99, 1)",
    ) { db ->
        assertEquals(emptyList(), db.column("SELECT * FROM pragma_foreign_key_check"))
        assertEquals(listOf("1"), db.column("SELECT count(*) FROM products WHERE category_id IS NULL"))
        assertEquals(listOf("1|1"), db.column("SELECT product_id || '|' || tag_id FROM product_tags"))
    }

    @Test fun `the id of a deleted product is not given out again`() = migrate(
        product(1), product(50), "DELETE FROM products WHERE id = 50",
    ) { db ->
        db.execSQL("INSERT INTO products (sku, name, price, created_at) VALUES ('new', 'New', 1, 0)")
        assertEquals(listOf("51"), db.column("SELECT id FROM products WHERE sku = 'new'"))
    }

    @Test fun `products from before the search index are found`() = migrate(product(1, name = "กาแฟคั่วเข้ม"), product(2)) { db ->
        assertEquals(listOf("1"), db.column("SELECT rowid FROM products_fts WHERE products_fts MATCH '\"คั่ว\"'"))
        db.execSQL("INSERT INTO products_fts(products_fts, rank) VALUES('integrity-check', 1)") // throws if it does not fit the products
    }
}

internal fun SQLiteConnection.column(sql: String): List<String> = prepare(sql).use { rows ->
    buildList { while (rows.step()) add(rows.getText(0)) }
}
