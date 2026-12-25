# android-room-db

A product catalogue on [Room 3](https://developer.android.com/jetpack/androidx/releases/room3): products,
categories and tags with full-text search, three migrations, and a backup that can be restored while the
app is running.

<img src="docs/shop.png" width="640" alt="The sample app: a list of products, and the same list searched for a Thai word">

*Drawn by the test environment (Robolectric), not taken from a phone.*

## Run the sample

Needs JDK 17 or newer, the Android SDK with platform 36 (`ANDROID_HOME` set) and an emulator or phone with
Android 8 or newer.

```bash
./gradlew :shop:installDebug
adb shell am start -n com.oakstack.roomdb.shop/.MainActivity
```

A new installation starts with [a database of version 1](shop/seed.sql) from the assets, so the first start
already runs all migrations. Search for `คั่ว`, `ชา` or `roast dark`, sell something with −, and try *Back up* and *Restore*.

## Use the catalogue

```kotlin
val catalogue = Catalogue(context)          // one per process

val drinks = catalogue.addCategory("Drinks")
val id = catalogue.save(
    ProductDraft("CF-101", "กาแฟคั่วเข้ม", Money(28500), categoryId = drinks, tags = setOf("thai"), openingStock = 14),
)
catalogue.products(ProductFilter("คั่ว", lowStockOnly = false)).collect { list -> show(list) }
catalogue.changeStock(id, -1)               // OutOfStockException instead of a negative number
```

The library is not published anywhere; copy the module `catalogue`.

## What there is to see

**Search that knows Thai.** Thai has no spaces between words. The usual tokenizer takes `กาแฟคั่วเข้ม` for one
word and does not find `คั่ว` in it. The FTS5 index here consists of groups of three characters. Words of one
or two characters, which it cannot hold, are looked for with `LIKE` in the same query. Whatever a person
types is text: `50%`, `"`, `AND` and `sku:` have no special meaning.
[ProductFilter.kt](catalogue/src/main/kotlin/com/oakstack/roomdb/ProductFilter.kt)

**Migrations of data, not only of tables.** [CatalogueDatabase.kt](catalogue/src/main/kotlin/com/oakstack/roomdb/CatalogueDatabase.kt)

| | Change | What would go wrong |
|---|---|---|
| 1 → 2 | a new column, automatic | |
| 2 → 3 | prices from `REAL` to whole numbers, foreign keys | 19.99 × 100 cut off is 1998; links to rows deleted long ago break the new keys |
| 3 → 4 | the search index | the migration that Room 3.0.3 generates creates it empty, so no old product would be found |

**Backup and restore.** [RestorableDatabase.kt](catalogue/src/main/kotlin/com/oakstack/roomdb/RestorableDatabase.kt)
knows nothing about products and works for any Room 3 database:

```kotlin
val database = RestorableDatabase(context, "my.db") { path ->
    Room.databaseBuilder(context, MyDatabase::class.java, path).addMigrations(/* ... */)
}
database.use { it.myDao().insert(row) }
database.observe("my_table") { it.myDao().all() }     // a Flow that goes on after a restore
database.backup(outputStream)
database.restore(inputStream)
```

A backup is one consistent file, also when the app is writing at that moment. A file to restore is copied beside the
database, checked, and migrated if it is from an older version. The app can be used meanwhile. Only then the
file takes the place of the old one, in one step.
Refused are other files, damaged ones, those of a newer app, and any with a trigger or view that is not the
app's own: it would run with every later write. After a refusal the old data is untouched.

**A way around a fault in Room 3.0.3.** When a `withTimeout` runs out while Room waits for a connection, Room
tries again for ever and nobody gets a connection any more. `RestorableDatabase` hides the timeout from Room, and
a test shows that the database goes on. Room 3.1, a release candidate in December 2026, repairs it.

**Two people, one last piece.** The stock is checked in the same statement that changes it. Saving an edited
product never writes the stock, because the number in an open form may be old.

## Tables

```sql
products     (id, sku UNIQUE, name, description, price, stock, low_stock_at, category_id → categories, created_at)
categories   (id, name UNIQUE, icon)
tags         (id, name UNIQUE)
product_tags (product_id → products, tag_id → tags)
products_fts USING fts5(name, sku, description, content=products, tokenize='trigram remove_diacritics 1')
```

`price` is in the smallest unit (satang, cents), `created_at` in milliseconds. The exact SQL of every version
is in [catalogue/schemas](catalogue/schemas).

## Tests

```bash
./gradlew testDebugUnitTest
```

They run on the computer with the real SQLite in its desktop build: all migrations with awkward old data, 100
sales of 30 pieces at once, callers that run out of time, damaged and hostile backup files, restores in the middle of other work, and the
sample app from the first start to a restore.

```bash
./gradlew :catalogue:connectedDebugAndroidTest     # needs an emulator or phone
```

checks search, backup and restore with the SQLite that is in the app. It has passed on an emulator with
Android 17, where the sample was also used by hand. That was before the last changes to restoring, waiting and
reading amounts, which have only been tested on the computer. Nothing here has been run on a phone.

## Limits

- A restore replaces everything, it does not merge. Backups are not encrypted.
- One process only. An app whose services run in a process of their own cannot use this as it is.
- Words of one or two characters are compared letter by letter: only A to Z ignore case, and accents count.
  They also read every row, which is fine for the products of a shop and not for millions.
- FTS5 is not in every Android, so the app brings its own SQLite. The Database Inspector of Android Studio
  cannot look into that one. A backup opens in any SQLite tool.
- Amounts have two decimals, with a point. `12,50` is refused and not read as 1250.

## License

MIT, see [LICENSE](LICENSE).
