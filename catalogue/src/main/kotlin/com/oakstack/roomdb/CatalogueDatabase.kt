package com.oakstack.roomdb

import androidx.room3.AutoMigration
import androidx.room3.ColumnTypeConverters
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.migration.AutoMigrationSpec
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * | Version | What changed | How |
 * |---|---|---|
 * | 1 | products, categories, tags | |
 * | 2 | `low_stock_at` | automatic |
 * | 3 | prices as whole numbers, foreign keys | [WholePricesAndForeignKeys] |
 * | 4 | the search index | automatic, then [FillSearchIndex] |
 */
@Database(
    entities = [
        ProductRow::class, CategoryRow::class, TagRow::class, ProductTagRow::class, ProductText::class,
    ],
    version = 4,
    autoMigrations = [AutoMigration(1, 2), AutoMigration(3, 4, FillSearchIndex::class)],
)
@ColumnTypeConverters(Converters::class)
internal abstract class CatalogueDatabase : RoomDatabase() {
    abstract fun dao(): CatalogueDao
}

/**
 * SQLite can neither change the type of a column nor add a foreign key, so both tables are built anew.
 *
 * Versions 1 and 2 had no foreign keys. Their data can contain links to products, tags and categories
 * that were deleted long ago, and with those the new constraints would be broken from the first day.
 */
internal object WholePricesAndForeignKeys : Migration(2, 3) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.run(
            """CREATE TABLE products_new (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, sku TEXT NOT NULL, name TEXT NOT NULL,
                description TEXT, price INTEGER NOT NULL, stock INTEGER NOT NULL DEFAULT 0,
                low_stock_at INTEGER NOT NULL DEFAULT 0, category_id INTEGER, created_at INTEGER NOT NULL,
                FOREIGN KEY(category_id) REFERENCES categories(id) ON UPDATE NO ACTION ON DELETE SET NULL)""",
            // Rounded, not cut off: 19.99 * 100 is 1998.9999999999998.
            """INSERT INTO products_new
                SELECT id, sku, name, description, CAST(ROUND(price * 100) AS INTEGER), stock, low_stock_at,
                       (SELECT id FROM categories WHERE id = category_id), created_at
                FROM products""",
            // The highest id ever given out, so that the id of a deleted product is not used again.
            "DELETE FROM sqlite_sequence WHERE name = 'products_new'",
            "INSERT INTO sqlite_sequence SELECT 'products_new', seq FROM sqlite_sequence WHERE name = 'products'",
            "DROP TABLE products",
            "ALTER TABLE products_new RENAME TO products",
            "CREATE UNIQUE INDEX index_products_sku ON products (sku)",
            "CREATE INDEX index_products_category_id ON products (category_id)",

            """CREATE TABLE product_tags_new (
                product_id INTEGER NOT NULL, tag_id INTEGER NOT NULL, PRIMARY KEY(product_id, tag_id),
                FOREIGN KEY(product_id) REFERENCES products(id) ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(tag_id) REFERENCES tags(id) ON UPDATE NO ACTION ON DELETE CASCADE)""",
            """INSERT INTO product_tags_new SELECT product_id, tag_id FROM product_tags
                WHERE product_id IN (SELECT id FROM products) AND tag_id IN (SELECT id FROM tags)""",
            "DROP TABLE product_tags",
            "ALTER TABLE product_tags_new RENAME TO product_tags",
            "CREATE INDEX index_product_tags_tag_id ON product_tags (tag_id)",
        )
    }

    private fun SQLiteConnection.run(vararg statements: String) = statements.forEach { execSQL(it) }
}

/**
 * Room creates the table of the index but leaves it empty. The products of everybody who updates the app
 * could then not be found, and changing one of them would damage the index.
 */
internal class FillSearchIndex : AutoMigrationSpec {
    override suspend fun onPostMigrate(connection: SQLiteConnection) {
        connection.execSQL("INSERT INTO products_fts(products_fts) VALUES('rebuild')")
    }
}
