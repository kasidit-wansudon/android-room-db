package com.oakstack.roomdb

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/** The unit tests use the SQLite for desktops. This one checks that the one in the app can do the same. */
@RunWith(AndroidJUnit4::class)
class DeviceTest {
    @Test
    fun searchBackupAndRestore() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("device-test.db")
        val catalogue = Catalogue(context, "device-test.db")
        suspend fun search(text: String) = catalogue.products(ProductFilter(text)).first().map { it.name }

        catalogue.save(ProductDraft("C1", "กาแฟคั่วเข้ม", Money(28500), tags = setOf("thai")))
        assertEquals(listOf("กาแฟคั่วเข้ม"), search("คั่ว"))
        val backup = ByteArrayOutputStream().also { catalogue.backup(it) }.toByteArray()

        catalogue.save(ProductDraft("T1", "ชาเขียว", Money(39000)))
        assertFailsWith<RestoreException.Damaged> { catalogue.restore(backup.copyOf(backup.size / 2).inputStream()) }
        assertEquals(listOf("ชาเขียว"), search("เขียว"))

        catalogue.restore(backup.inputStream())
        assertEquals(listOf("กาแฟคั่วเข้ม"), search(""))
        catalogue.close()
        assertEquals(true, context.deleteDatabase("device-test.db"))
    }
}
