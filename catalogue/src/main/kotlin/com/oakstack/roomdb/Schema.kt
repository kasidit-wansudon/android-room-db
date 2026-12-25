package com.oakstack.roomdb

import androidx.room3.ColumnInfo
import androidx.room3.ColumnTypeConverter
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Fts5
import androidx.room3.FtsOptions
import androidx.room3.Index
import androidx.room3.PrimaryKey
import kotlin.time.Instant

@Entity(
    tableName = "products",
    indices = [Index("sku", unique = true), Index("category_id")],
    foreignKeys = [
        ForeignKey(CategoryRow::class, ["id"], ["category_id"], onDelete = ForeignKey.SET_NULL),
    ],
)
internal data class ProductRow(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val sku: String,
    val name: String,
    val description: String?,
    val price: Money,
    @ColumnInfo(defaultValue = "0") val stock: Int,
    @ColumnInfo("low_stock_at", defaultValue = "0") val lowStockAt: Int,
    @ColumnInfo("category_id") val categoryId: Long?,
    @ColumnInfo("created_at") val createdAt: Instant,
)

@Entity(tableName = "categories", indices = [Index("name", unique = true)])
internal data class CategoryRow(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val name: String,
    val icon: String?,
)

@Entity(tableName = "tags", indices = [Index("name", unique = true)])
internal data class TagRow(@PrimaryKey(autoGenerate = true) val id: Long, val name: String)

@Entity(
    tableName = "product_tags",
    primaryKeys = ["product_id", "tag_id"],
    indices = [Index("tag_id")],
    foreignKeys = [
        ForeignKey(ProductRow::class, ["id"], ["product_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(TagRow::class, ["id"], ["tag_id"], onDelete = ForeignKey.CASCADE),
    ],
)
internal data class ProductTagRow(
    @ColumnInfo("product_id") val productId: Long,
    @ColumnInfo("tag_id") val tagId: Long,
)

/**
 * The search index over [ProductRow]. It stores no text of its own; Room keeps it in step with triggers.
 *
 * Trigrams instead of words, because Thai is written without spaces: for a tokenizer that splits at
 * spaces, "กาแฟคั่วเข้ม" is one word and searching for "คั่ว" finds nothing.
 */
@Fts5(
    tokenizer = FtsOptions.TOKENIZER_TRIGRAM,
    tokenizerArgs = ["remove_diacritics", "1"],
    contentEntity = ProductRow::class,
    contentRowId = "id",
)
@Entity(tableName = "products_fts")
internal data class ProductText(
    @PrimaryKey @ColumnInfo("rowid") val id: Long,
    val name: String,
    val sku: String,
    val description: String?,
)

internal class Converters {
    @ColumnTypeConverter fun toMoney(minorUnits: Long): Money = Money(minorUnits)
    @ColumnTypeConverter fun fromMoney(money: Money): Long = money.minorUnits
    @ColumnTypeConverter fun toInstant(millis: Long): Instant = Instant.fromEpochMilliseconds(millis)
    @ColumnTypeConverter fun fromInstant(instant: Instant): Long = instant.toEpochMilliseconds()
}
