package com.oakstack.roomdb

import android.content.Context
import androidx.room3.ColumnInfo
import androidx.room3.Room
import java.io.InputStream
import java.io.OutputStream
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow

/** A line in the list of products. */
public data class ProductSummary(
    val id: Long,
    val sku: String,
    val name: String,
    val price: Money,
    val stock: Int,
    @ColumnInfo("low_stock_at") val lowStockAt: Int,
    val category: String?,
) {
    val isLow: Boolean get() = stock <= lowStockAt
}

public data class Product(
    val id: Long,
    val sku: String,
    val name: String,
    val description: String?,
    val price: Money,
    val stock: Int,
    val lowStockAt: Int,
    val categoryId: Long?,
    val category: String?,
    val tags: Set<String>,
    val createdAt: Instant,
)

/** [products] is the number of products in it. */
public data class Category(val id: Long, val name: String, val icon: String?, val products: Int)

/** A new product, or with the [id] of an existing one the change of it. */
public data class ProductDraft(
    val sku: String,
    val name: String,
    val price: Money,
    val id: Long = 0,
    val description: String? = null,
    val lowStockAt: Int = 0,
    val categoryId: Long? = null,
    val tags: Set<String> = emptySet(),
    /** Only for a new product. */
    val openingStock: Int = 0,
)

public class SkuTakenException(public val sku: String) : Exception("Another product has the SKU $sku")
public class ProductGoneException(public val id: Long) : Exception("There is no product $id")
public class OutOfStockException(public val available: Int) : Exception("Only $available in stock")

/**
 * The products of a shop. One object per file and process; every function may be called from any thread.
 *
 * @param seedAsset a database in the assets of the app that a new installation starts with. It may be of an
 * older version than the app: it is migrated like the database of a user.
 */
public class Catalogue(
    context: Context,
    fileName: String = "catalogue.db",
    seedAsset: String? = null,
    private val clock: Clock = Clock.System,
) {
    private val database = RestorableDatabase(context, fileName) { path ->
        Room.databaseBuilder(context, CatalogueDatabase::class.java, path)
            .addMigrations(WholePricesAndForeignKeys)
            .apply { if (seedAsset != null) createFromAsset(seedAsset) }
    }

    /** The products that fit the filter, best hit first. Emits again after every change, also after a [restore]. */
    public fun products(filter: ProductFilter = ProductFilter()): Flow<List<ProductSummary>> {
        val query = filter.toQuery()
        return database.observe("products", "categories", "product_tags", "tags") { it.dao().search(query) }
    }

    /** Null while there is no such product. */
    public fun product(id: Long): Flow<Product?> =
        database.observe("products", "categories", "product_tags", "tags") { it.dao().product(id)?.toProduct() }

    public fun categories(): Flow<List<Category>> = database.observe("categories", "products") { it.dao().categories() }

    public fun tags(): Flow<List<String>> = database.observe("tags") { it.dao().tags() }

    /**
     * Writes a product with its tags, all or nothing, and returns its id.
     *
     * The stock of an existing product stays as it is. The number in an open form is old as soon as
     * somebody sells a piece, and saving the form would undo the sale. Use [changeStock].
     */
    public suspend fun save(draft: ProductDraft): Long {
        val clean = draft.copy(
            sku = draft.sku.trim().composed(),
            name = draft.name.trim().composed(),
            description = draft.description?.trim()?.composed()?.ifEmpty { null },
            tags = draft.tags.map(::normalTag).filter(String::isNotEmpty).toSet(),
        )
        require(clean.sku.isNotEmpty() && clean.name.isNotEmpty()) { "A product needs a SKU and a name" }
        require(clean.price.minorUnits >= 0 && clean.openingStock >= 0) { "Price and stock cannot be negative" }
        return database.use { it.dao().save(clean, clock.now()) }
    }

    /** Adds or, with a negative number, takes away. Never goes below zero, no matter how many sell at once. */
    public suspend fun changeStock(id: Long, by: Int): Int = database.use { it.dao().changeStock(id, by) }

    public suspend fun delete(productId: Long): Boolean = database.use { it.dao().delete(productId) }

    /** Returns the id of the category with this name, which may have existed before. */
    public suspend fun addCategory(name: String, icon: String? = null): Long {
        require(name.isNotBlank()) { "A category needs a name" }
        return database.use { it.dao().addCategory(CategoryRow(0, name.trim(), icon)) }
    }

    /** Its products stay, without a category. */
    public suspend fun deleteCategory(id: Long): Boolean = database.use { it.dao().deleteCategory(id) > 0 }

    /** See [RestorableDatabase.backup]. */
    public suspend fun backup(output: OutputStream): Unit = database.backup(output)

    /** See [RestorableDatabase.restore]. */
    public suspend fun restore(input: InputStream): Unit = database.restore(input)

    /** Only needed in tests. In an app the database stays open as long as the process lives. */
    public suspend fun close(): Unit = database.close()

    private fun ProductWithRelations.toProduct() = Product(
        product.id, product.sku, product.name, product.description, product.price, product.stock, product.lowStockAt,
        category?.id, category?.name, tags.map { it.name }.toSortedSet(), product.createdAt,
    )
}
