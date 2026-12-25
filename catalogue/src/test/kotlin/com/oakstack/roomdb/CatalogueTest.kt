package com.oakstack.roomdb

import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class CatalogueTest {
    private var now = Instant.fromEpochMilliseconds(1_700_000_000_000)
    private val catalogue = Catalogue(
        RuntimeEnvironment.getApplication(),
        clock = object : Clock { override fun now() = now },
    )

    @After fun close() = runBlocking { catalogue.close() }

    private suspend fun add(
        name: String, sku: String = name, description: String? = null, tags: Set<String> = emptySet(),
        stock: Int = 0, lowStockAt: Int = 0, category: Long? = null,
    ) = catalogue.save(
        ProductDraft(
            sku, name, Money(100), description = description, tags = tags,
            openingStock = stock, lowStockAt = lowStockAt, categoryId = category,
        ),
    )

    private suspend fun search(text: String) = names(ProductFilter(text))
    private suspend fun names(filter: ProductFilter) = catalogue.products(filter).first().map { it.name }

    // Search

    @Test fun `finds Thai in the middle of a phrase without spaces`() = runBlocking {
        add("กาแฟคั่วเข้ม", sku = "C1")
        add("ชาเขียวญี่ปุ่น", sku = "T1")
        assertEquals(listOf("กาแฟคั่วเข้ม"), search("คั่ว"))
        assertEquals(listOf("ชาเขียวญี่ปุ่น"), search("เขียว"))
    }

    @Test fun `words shorter than the index can hold are found too`() = runBlocking {
        add("ชาเขียว", sku = "T1", description = "มัทฉะ")
        add("กาแฟ", sku = "C1")
        assertEquals(listOf("ชาเขียว"), search("ชา"))
        assertEquals(listOf("ชาเขียว"), search("ชา มัทฉะ"))
        assertEquals(emptyList(), search("ชา กาแฟ"))
    }

    @Test fun `all words have to occur, in whichever column`() = runBlocking {
        add("Drip bag", sku = "DB-250", description = "Dark roast from Chiang Rai")
        add("Dark chocolate", sku = "CH-1")
        assertEquals(listOf("Drip bag"), search("dark DRIP"))
        assertEquals(listOf("Drip bag"), search("dark ".repeat(30) + "drip"), "repeating a word does not push others out")
        assertEquals(listOf("Drip bag"), search("roast 250"))
        assertEquals(listOf("Dark chocolate", "Drip bag"), search("dark"), "a hit in the name comes first")
    }

    @Test fun `accents do not matter`() = runBlocking {
        add("Café crème")
        assertEquals(listOf("Café crème"), search("cafe creme"))
        add("re\u0301ve") // an e and an accent after it, as some keyboards and files have it
        for (text in listOf("r\u00e9", "re\u0301", "re\u0301v", "reve")) assertEquals(listOf("r\u00e9ve"), search(text), text)
    }

    @Test fun `what looks like a command is only text`() = runBlocking {
        add("50% off", sku = "A")
        add("5000 pieces", sku = "B")
        add("say \"hello\"", sku = "C")
        assertEquals(listOf("50% off"), search("0%"))
        assertEquals(listOf("50% off"), search("50%"))
        assertEquals(listOf("say \"hello\""), search("\"hello\""))
        assertEquals(listOf("say \"hello\""), search("\""))
        for (text in listOf("* OR", "AND", "sku:B", "-off", "(((", "NEAR(a b)", "\\", "_", "a\u0000bc", "' OR 1=1 --", (36..1295).joinToString(" ") { it.toString(36) })) {
            assertEquals(emptyList(), search(text), text.take(20))
        }
    }

    @Test fun `the index follows every change`() = runBlocking {
        val id = add("Espresso", sku = "E1")
        catalogue.save(ProductDraft("E1", "Ristretto", Money(100), id))
        assertEquals(emptyList(), search("Espresso"))
        assertEquals(listOf("Ristretto"), search("ristr"))
        catalogue.delete(id)
        assertEquals(emptyList(), search("ristr"))
    }

    @Test fun `filters are combined`() = runBlocking {
        val drinks = catalogue.addCategory("Drinks")
        add("Tea hot", tags = setOf("new", "sale"), category = drinks, stock = 2, lowStockAt = 3)
        add("Tea iced", tags = setOf("new"), category = drinks, stock = 9, lowStockAt = 3)
        add("Tea pot", tags = setOf("new", "sale"), stock = 3, lowStockAt = 3)
        assertEquals(listOf("Tea hot", "Tea iced"), names(ProductFilter(categoryId = drinks)))
        assertEquals(listOf("Tea hot", "Tea pot"), names(ProductFilter(tags = setOf("Sale ", "new"))))
        assertEquals(listOf("Tea hot", "Tea pot"), names(ProductFilter(lowStockOnly = true)))
        assertEquals(listOf("Tea hot"), names(ProductFilter("tea", drinks, setOf("sale"), lowStockOnly = true)))
        assertEquals(2, names(ProductFilter("tea", limit = 2)).size)
    }

    // Writing

    @Test fun `saving a form keeps the stock and the date, and replaces the tags`() = runBlocking {
        val id = add("Tea", stock = 10, tags = setOf("old", "both"))
        val created = now
        now += 5.seconds
        catalogue.changeStock(id, -3) // sold while the form was open
        catalogue.save(ProductDraft("Tea", "Green tea", Money(4550), id, tags = setOf("Both", "new "), openingStock = 10))

        val product = catalogue.product(id).first()!!
        assertEquals(7, product.stock)
        assertEquals(created, product.createdAt)
        assertEquals(Money(4550), product.price)
        assertEquals(setOf("both", "new"), product.tags)
        assertEquals(listOf("both", "new"), catalogue.tags().first(), "nobody uses the tag any more")
    }

    @Test fun `a taken SKU changes nothing`() = runBlocking {
        add("Tea", sku = "T1", tags = setOf("hot"))
        val coffee = add("Coffee", sku = "C1", tags = setOf("strong"))
        assertFailsWith<SkuTakenException> { add("Other", sku = " T1 ") }
        assertFailsWith<SkuTakenException> { catalogue.save(ProductDraft("T1", "Coffee", Money(1), coffee, tags = setOf("x"))) }
        assertEquals("C1", catalogue.product(coffee).first()!!.sku)
        assertEquals(listOf("hot", "strong"), catalogue.tags().first())
    }

    @Test fun `only one of many gets the SKU`() = runBlocking {
        val refused = AtomicInteger()
        (1..50).map {
            async(Dispatchers.IO) {
                try { add("Tea $it", sku = "T1") } catch (_: SkuTakenException) { refused.incrementAndGet() }
            }
        }.awaitAll()
        assertEquals(49 to 1, refused.get() to names(ProductFilter()).size)
    }

    @Test fun `a deleted product does not come back`() = runBlocking {
        val id = add("Tea")
        catalogue.delete(id)
        assertFailsWith<ProductGoneException> { catalogue.save(ProductDraft("Tea", "Tea", Money(1), id, tags = setOf("x"))) }
        assertFailsWith<ProductGoneException> { catalogue.changeStock(id, 1) }
        assertNull(catalogue.product(id).first())
        assertEquals(emptyList(), catalogue.tags().first())
    }

    @Test fun `the last pieces are sold once`() = runBlocking {
        val id = add("Tea", stock = 30)
        val sold = AtomicInteger()
        val refused = AtomicInteger()
        (1..100).map {
            async(Dispatchers.IO) {
                try {
                    catalogue.changeStock(id, -1)
                    sold.incrementAndGet()
                } catch (_: OutOfStockException) {
                    refused.incrementAndGet()
                }
            }
        }.awaitAll()
        assertEquals(30 to 70, sold.get() to refused.get())
        assertEquals(0, catalogue.product(id).first()!!.stock)
        assertEquals(0, assertFailsWith<OutOfStockException> { catalogue.changeStock(id, -1) }.available)
    }

    @Test fun `products survive their category`() = runBlocking {
        val drinks = catalogue.addCategory("Drinks")
        assertEquals(drinks, catalogue.addCategory(" Drinks "), "the same name is the same category")
        val id = add("Tea", category = drinks)
        assertEquals(listOf("Drinks" to 1), catalogue.categories().first().map { it.name to it.products })
        catalogue.deleteCategory(drinks)
        assertNull(catalogue.product(id).first()!!.category)
    }

    @Test fun `a list emits again when something in it changes`() = runBlocking {
        val lists = Channel<List<Int>>(Channel.UNLIMITED)
        val watching = launch(Dispatchers.IO) { catalogue.products().collect { list -> lists.send(list.map { it.stock }) } }
        withTimeout(10.seconds) {
            assertEquals(emptyList(), lists.receive())
            val id = add("Tea", stock = 1)
            assertEquals(listOf(1), lists.receive())
            catalogue.changeStock(id, 4)
            assertEquals(listOf(5), lists.receive())
        }
        watching.cancel()
    }

    @Test fun `amounts are read exactly or not at all`() {
        assertEquals(Money(125050), Money.parse(" 1,250.5 "))
        assertEquals("1250.50", Money(125050).toString())
        assertEquals("0.05", Money(5).toString())
        assertEquals(Money(1234567_00), Money.parse("1,234,567"))
        for (text in listOf("", ".", ",", "abc", "1.005", "NaN", "1e3", "12,50", "1,2,3", "1,2345", "99999999999999999999")) assertNull(Money.parse(text), text)
    }
}
