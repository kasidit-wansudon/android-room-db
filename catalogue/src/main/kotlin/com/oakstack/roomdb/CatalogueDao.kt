package com.oakstack.roomdb

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Embedded
import androidx.room3.Insert
import androidx.room3.Junction
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.RawQuery
import androidx.room3.Relation
import androidx.room3.RoomRawQuery
import androidx.room3.Transaction
import androidx.room3.Update
import kotlin.time.Instant

/** A product with the category it belongs to and all its tags. */
internal data class ProductWithRelations(
    @Embedded val product: ProductRow,
    @Relation(parentColumns = ["category_id"], entityColumns = ["id"])
    val category: CategoryRow?,
    @Relation(
        parentColumns = ["id"],
        entityColumns = ["id"],
        associateBy = Junction(ProductTagRow::class, parentColumns = ["product_id"], entityColumns = ["tag_id"]),
    )
    val tags: List<TagRow>,
)

/** The columns that a form may overwrite. The stock is not among them, see [Catalogue.save]. */
internal data class ProductEdit(
    val id: Long,
    val sku: String,
    val name: String,
    val description: String?,
    val price: Money,
    @ColumnInfo("low_stock_at") val lowStockAt: Int,
    @ColumnInfo("category_id") val categoryId: Long?,
)

@Dao
internal abstract class CatalogueDao {
    @RawQuery
    abstract suspend fun search(query: RoomRawQuery): List<ProductSummary>

    @Transaction
    @Query("SELECT * FROM products WHERE id = :id")
    abstract suspend fun product(id: Long): ProductWithRelations?

    @Query(
        """SELECT c.id, c.name, c.icon, COUNT(p.id) AS products
           FROM categories c LEFT JOIN products p ON p.category_id = c.id
           GROUP BY c.id ORDER BY c.name COLLATE NOCASE""",
    )
    abstract suspend fun categories(): List<Category>

    @Query("SELECT name FROM tags ORDER BY name")
    abstract suspend fun tags(): List<String>

    /** The checks and the write are one transaction, so nobody can take the SKU in between. */
    @Transaction
    open suspend fun save(draft: ProductDraft, now: Instant): Long {
        val owner = idOfSku(draft.sku)
        if (owner != null && owner != draft.id) throw SkuTakenException(draft.sku)
        val id = with(draft) {
            if (id == 0L) {
                insert(ProductRow(0, sku, name, description, price, openingStock, lowStockAt, categoryId, now))
            } else {
                val changed = update(ProductEdit(id, sku, name, description, price, lowStockAt, categoryId))
                if (changed == 0) throw ProductGoneException(id)
                id
            }
        }
        unlinkTags(id)
        draft.tags.forEach { tag ->
            insert(TagRow(0, tag))
            linkTag(id, tag)
        }
        deleteUnusedTags()
        return id
    }

    @Transaction
    open suspend fun changeStock(id: Long, by: Int): Int {
        // The condition is part of the update. Reading, checking and writing one after the other sells the last piece twice.
        val changed = addToStock(id, by)
        val stock = stock(id) ?: throw ProductGoneException(id)
        if (changed == 0) throw OutOfStockException(available = stock)
        return stock
    }

    @Query("UPDATE products SET stock = stock + :by WHERE id = :id AND stock + :by BETWEEN 0 AND 2147483647")
    protected abstract suspend fun addToStock(id: Long, by: Int): Int

    @Query("SELECT stock FROM products WHERE id = :id")
    protected abstract suspend fun stock(id: Long): Int?

    @Query("SELECT id FROM products WHERE sku = :sku")
    protected abstract suspend fun idOfSku(sku: String): Long?

    @Insert
    protected abstract suspend fun insert(product: ProductRow): Long

    // Not INSERT OR REPLACE: that deletes the old row first, and with it the tags.
    @Update(entity = ProductRow::class)
    protected abstract suspend fun update(product: ProductEdit): Int

    @Transaction
    open suspend fun delete(productId: Long): Boolean {
        val deleted = deleteProduct(productId)
        deleteUnusedTags()
        return deleted > 0
    }

    @Transaction
    open suspend fun addCategory(category: CategoryRow): Long {
        insert(category)
        return idOfCategory(category.name)
    }

    @Query("DELETE FROM products WHERE id = :id")
    protected abstract suspend fun deleteProduct(id: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insert(tag: TagRow): Long

    @Query("INSERT INTO product_tags SELECT :productId, id FROM tags WHERE name = :tag")
    protected abstract suspend fun linkTag(productId: Long, tag: String)

    @Query("DELETE FROM product_tags WHERE product_id = :productId")
    protected abstract suspend fun unlinkTags(productId: Long)

    @Query("DELETE FROM tags WHERE id NOT IN (SELECT tag_id FROM product_tags)")
    protected abstract suspend fun deleteUnusedTags()

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insert(category: CategoryRow): Long

    @Query("SELECT id FROM categories WHERE name = :name")
    protected abstract suspend fun idOfCategory(name: String): Long

    @Query("DELETE FROM categories WHERE id = :id")
    abstract suspend fun deleteCategory(id: Long): Int
}
