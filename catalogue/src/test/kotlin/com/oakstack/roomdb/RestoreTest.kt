package com.oakstack.roomdb

import androidx.room3.Room
import androidx.room3.testing.MigrationTestHelper
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class RestoreTest {
    private val context = RuntimeEnvironment.getApplication()
    private val live = context.getDatabasePath("catalogue.db")
    private val scratch = File(context.cacheDir, "scratch.db")
    private val catalogue = Catalogue(context)

    @get:Rule val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(), scratch, BundledSQLiteDriver(), CatalogueDatabase::class,
    )

    @After fun close() = runBlocking { catalogue.close() }

    private suspend fun add(name: String, stock: Int = 0) = catalogue.save(ProductDraft(name, name, Money(100), openingStock = stock))
    private suspend fun names() = catalogue.products().first().map { it.name }
    private suspend fun backup() = ByteArrayOutputStream().also { catalogue.backup(it) }.toByteArray()

    /** A backup that somebody has changed by hand. */
    private fun ByteArray.edited(change: (SQLiteConnection) -> Unit): ByteArray {
        scratch.writeBytes(this)
        BundledSQLiteDriver().open(scratch.path).use(change)
        return scratch.readBytes()
    }

    /** The file has to be refused, and nothing may be different afterwards. */
    private suspend inline fun <reified E : Throwable> assertRefused(file: InputStream): E {
        val before = catalogue.products().first()
        val error = assertFailsWith<E> { catalogue.restore(file) }
        assertEquals(before, catalogue.products().first())
        add("written after the refusal").also { catalogue.delete(it) }
        assertEquals(emptyList(), live.parentFile!!.list()!!.filter { "-restore" in it || "-blank" in it })
        return error
    }

    private suspend inline fun <reified E : Throwable> assertRefused(file: ByteArray): E = assertRefused(file.inputStream())

    @Test fun `brings back everything and drops what came later`() = runBlocking {
        add("Tea")
        val coffee = catalogue.save(ProductDraft("C1", "Coffee", Money(4550), tags = setOf("hot"), openingStock = 7))
        val file = backup()
        val saved = catalogue.product(coffee).first()
        catalogue.delete(coffee)
        add("Later")

        catalogue.restore(file.inputStream())

        assertEquals(listOf("Coffee", "Tea"), names())
        assertEquals(saved, catalogue.product(coffee).first())
        assertEquals(listOf("Coffee"), catalogue.products(ProductFilter("coff")).first().map { it.name })
        assertEquals(emptyList(), context.cacheDir.list()!!.filter { it.startsWith("backup") })
    }

    @Test fun `the restored data is still there after the app was killed`() = runBlocking {
        add("Tea")
        val file = backup()
        catalogue.restore(file.inputStream())
        add("After the restore")
        val nextStart = Catalogue(context) // without closing the first one
        assertEquals(listOf("After the restore", "Tea"), nextStart.products().first().map { it.name })
        nextStart.close()
    }

    @Test fun `a list on the screen changes to the restored data and goes on from there`() = runBlocking {
        add("Tea")
        val file = backup()
        add("Coffee")
        val lists = Channel<List<String>>(Channel.UNLIMITED)
        val watching = launch(Dispatchers.IO) { catalogue.products().collect { list -> lists.send(list.map { it.name }) } }
        withTimeout(10.seconds) {
            assertEquals(listOf("Coffee", "Tea"), lists.receive())
            catalogue.restore(file.inputStream())
            assertEquals(listOf("Tea"), lists.receive())
            add("Milk")
            assertEquals(listOf("Milk", "Tea"), lists.receive())
        }
        watching.cancel()
    }

    @Test fun `a backup from version 1 is migrated`() = runBlocking {
        helper.createDatabase(1).use {
            it.execSQL("INSERT INTO products VALUES (1, 'OLD', 'Old tea', NULL, 19.99, 5, NULL, 0)")
        }
        add("Coffee")
        catalogue.restore(scratch.inputStream())
        val product = catalogue.products(ProductFilter("tea")).first().single()
        assertEquals("Old tea" to Money(1999), product.name to product.price)
        assertEquals(listOf("Old tea"), names())
    }

    @Test fun `files that are no backup are refused`() = runBlocking<Unit> {
        add("Tea")
        assertRefused<RestoreException.NotABackup>(ByteArray(0)) // for SQLite an empty file is a valid, empty database
        assertRefused<RestoreException.NotABackup>("PK a zip file or whatever".toByteArray())
        assertRefused<RestoreException.NotABackup>(ByteArray(100_000) { it.toByte() })
        scratch.delete()
        assertRefused<RestoreException.NotABackup>(ByteArray(0).edited { it.execSQL("CREATE TABLE notes (text TEXT)") })
        scratch.delete()
        assertRefused<RestoreException.NotABackup>(
            ByteArray(0).edited {
                it.execSQL("CREATE TABLE notes (text TEXT)")
                it.execSQL("PRAGMA user_version = 4")
            },
        )
        assertRefused<RestoreException.NotABackup>(
            backup().edited { it.execSQL("UPDATE room_master_table SET identity_hash = 'another app'") },
        )
    }

    @Test fun `a backup of a newer app is refused`() = runBlocking {
        add("Tea")
        val file = backup().edited { it.execSQL("PRAGMA user_version = 5") }
        assertEquals(5, assertRefused<RestoreException.FromNewerApp>(file).version)
    }

    @Test fun `damaged backups are refused`() = runBlocking<Unit> {
        repeat(30) { add("Product $it") }
        val file = backup()
        assertRefused<RestoreException.Damaged>(file.copyOf(file.size / 2))
        assertRefused<RestoreException.Damaged>(file.clone().also { it.fill(0x55, fromIndex = 4096 * 2, toIndex = 4096 * 4) })
        // One letter in one row. SQLite reads the file without complaint, only an index no longer fits.
        val letter = String(file, Charsets.ISO_8859_1).indexOf("Product 17")
        assertRefused<RestoreException.Damaged>(file.clone().also { it[letter] = 'X'.code.toByte() })
        val broken = file.edited {
            it.execSQL("INSERT INTO tags VALUES (1, 'sale')")
            it.execSQL("PRAGMA foreign_keys = OFF")
            it.execSQL("INSERT INTO product_tags VALUES (12345, 1)")
        }
        assertRefused<RestoreException.Damaged>(broken)
    }

    @Test fun `a trigger that came with the file never runs`() = runBlocking<Unit> {
        add("Tea")
        val empties = "BEGIN DELETE FROM products; END"
        assertRefused<RestoreException.NotABackup>(
            backup().edited { it.execSQL("CREATE TRIGGER evil AFTER INSERT ON tags $empties") },
        )
        val name = "room_fts_content_sync_products_fts_AFTER_INSERT"
        val disguised = backup().edited {
            it.execSQL("DROP TRIGGER $name")
            it.execSQL("CREATE TRIGGER $name AFTER INSERT ON products $empties")
        }
        assertRefused<RestoreException.NotABackup>(disguised)
        assertRefused<RestoreException.NotABackup>(
            backup().edited { it.execSQL("CREATE VIEW v AS SELECT * FROM products") },
        )
    }

    @Test fun `a transfer that breaks off or is cancelled changes nothing`() = runBlocking {
        add("Tea")
        val half = backup().let { it.copyOf(it.size / 2) }
        assertRefused<IOException>(
            object : ByteArrayInputStream(half) {
                override fun read(b: ByteArray, off: Int, len: Int) =
                    super.read(b, off, len).also { if (it < 0) throw IOException("connection lost") }
            },
        )
        val endless = object : InputStream() {
            override fun read() = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int { Thread.sleep(1); return 1 }
        }
        val restoring = launch(Dispatchers.IO) { catalogue.restore(endless) }
        delay(100)
        restoring.cancel()
        withTimeout(5.seconds) { restoring.join() }
        assertEquals(listOf("Tea"), names())
    }

    @Test fun `the app works while a slow file arrives`() = runBlocking {
        add("Tea")
        val file = backup()
        val rest = CountDownLatch(1)
        val slow = object : ByteArrayInputStream(file) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (pos > 0) rest.await(10, TimeUnit.SECONDS)
                return super.read(b, off, len)
            }
        }
        val restoring = launch(Dispatchers.IO) { catalogue.restore(slow) }
        delay(100)
        withTimeout(5.seconds) {
            add("Sold meanwhile")
            assertEquals(listOf("Sold meanwhile", "Tea"), names())
        }
        rest.countDown()
        restoring.join()
        assertEquals(listOf("Tea"), names())
    }

    @Test fun `two restores at once do not mix`() = runBlocking {
        val files = listOf("Tea", "Coffee").map { name -> add(name).let { id -> backup().also { catalogue.delete(id) } } }
        repeat(5) {
            files.map { file -> launch(Dispatchers.IO) { catalogue.restore(file.inputStream()) } }.joinAll()
            assertEquals(1, names().size)
        }
    }

    @Test fun `a database that cannot be opened any more can be replaced`() = runBlocking {
        add("Tea")
        val file = backup()
        add("Later")
        val log = File(live.path + "-wal")
        val oldLog = log.readBytes().also { assertTrue(it.isNotEmpty()) }
        catalogue.close()
        val fromNewerApp = file.edited { it.execSQL("PRAGMA user_version = 5") }
        for (unusable in listOf(ByteArray(8192) { 0x55 }, fromNewerApp)) {
            live.writeBytes(unusable)
            log.writeBytes(oldLog) // left behind by a crash; it would be played into the restored file
            val nextStart = Catalogue(context)
            nextStart.restore(file.inputStream())
            assertEquals(listOf("Tea"), nextStart.products().first().map { it.name })
            nextStart.close()
        }
    }

    @Test fun `while another process reads the database it is not replaced`() = runBlocking {
        add("Tea")
        val file = backup()
        BundledSQLiteDriver().open(live.path).use { other ->
            other.execSQL("BEGIN")
            other.column("SELECT name FROM products")
            add("Coffee")
            assertRefused<IOException>(file)
            other.execSQL("COMMIT")
        }
        catalogue.restore(file.inputStream())
        assertEquals(listOf("Tea"), names())
    }

    private fun otherDatabase(beforeOpening: () -> Unit = {}) = RestorableDatabase(context, "other.db") { path ->
        if (path.endsWith("other.db")) beforeOpening()
        Room.databaseBuilder(context, CatalogueDatabase::class.java, path)
    }

    @Test fun `a list that opens in the moment of the exchange waits for it`() = runBlocking {
        var opened = 0
        val exchanging = CountDownLatch(1)
        val go = CountDownLatch(1)
        val database = otherDatabase {
            if (++opened == 2) { // the old one is closed, the new one is not there yet
                exchanging.countDown()
                go.await(10, TimeUnit.SECONDS)
            }
        }
        val file = ByteArrayOutputStream().also { database.backup(it) }.toByteArray()
        val restoring = launch(Dispatchers.IO) { database.restore(file.inputStream()) }
        assertTrue(exchanging.await(10, TimeUnit.SECONDS))
        val list = async(Dispatchers.IO) { database.observe("products") { it.dao().categories() }.first() }
        delay(100)
        go.countDown()
        assertEquals(emptyList(), list.await())
        restoring.join()
        database.close()
    }

    @Test fun `a caller who runs out of time does not block the database`() = runBlocking {
        val database = otherDatabase()
        val finish = CompletableDeferred<Unit>()
        val writing = launch(Dispatchers.IO) { database.use { room -> room.useWriterConnection { finish.await() } } }
        delay(100)
        // Not a child of the test: with the fault of Room it would never end.
        val impatient = CoroutineScope(Dispatchers.IO).launch {
            withTimeoutOrNull(50) { database.use { it.dao().delete(1) } }
            withTimeoutOrNull(50) { database.observe("tags") { }.collect { } }
        }
        withTimeoutOrNull(5.seconds) { impatient.join() }
        assertTrue(impatient.isCompleted, "Room still tries to get a connection")
        finish.complete(Unit)
        writing.join()
        withTimeout(5.seconds) { database.use { it.dao().delete(1) } }
        database.close()
    }

    @Test fun `backups and restores in the middle of work`() = runBlocking {
        val id = add("Tea", stock = 1000)
        val start = backup()
        val work = (1..8).map {
            launch(Dispatchers.IO) {
                while (isActive) {
                    catalogue.changeStock(id, -1)
                    catalogue.changeStock(id, +1)
                    catalogue.products(ProductFilter("tea")).first()
                }
            }
        }
        withTimeout(60.seconds) {
            repeat(10) {
                catalogue.restore(backup().inputStream())
                catalogue.restore(start.inputStream())
            }
        }
        assertTrue(work.all { it.isActive }, "nobody has noticed anything")
        work.forEach { it.cancel() }
        work.joinAll()
        assertEquals(listOf("Tea"), names())
    }
}
