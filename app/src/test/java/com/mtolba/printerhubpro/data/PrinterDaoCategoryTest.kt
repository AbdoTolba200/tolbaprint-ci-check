package com.mtolba.printerhubpro.data

import androidx.room.Room
import com.mtolba.printerhubpro.model.PrinterDevice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Spec 15.2: printers carry a class (Office, Home, Network, USB, Color, Monochrome, or a
 * custom group). The column is the existing free-text `category`; these queries read and
 * write it as stored and derive nothing. Real in-memory Room, because the behaviour is SQL.
 */
@RunWith(RobolectricTestRunner::class)
class PrinterDaoCategoryTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: PrinterDao

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.printerDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun printer(id: String, name: String, category: String) =
        PrinterDevice(id = id, name = name, ip = "192.0.2.$id".take(11), category = category)

    @Test
    fun observeByCategoryReturnsOnlyThatCategoryInTheUsualOrder() = runBlocking {
        dao.upsert(printer("1", "Zeta", "Office"))
        dao.upsert(printer("2", "alpha", "Office"))
        dao.upsert(printer("3", "Beta", "Home"))
        val names = dao.observeByCategory("Office").first().map { it.name }
        assertEquals(listOf("alpha", "Zeta"), names)
    }

    @Test
    fun observeByCategoryMatchesTheStoredTextExactlyAndOtherwiseIsEmpty() = runBlocking {
        dao.upsert(printer("1", "A", "Office"))
        assertEquals(emptyList<PrinterDevice>(), dao.observeByCategory("Offices").first())
        assertEquals(emptyList<PrinterDevice>(), dao.observeByCategory("").first())
    }

    @Test
    fun getCategoriesListsEachStoredCategoryOnceSortedWithoutInventingAny() = runBlocking {
        dao.upsert(printer("1", "A", "Office"))
        dao.upsert(printer("2", "B", "Office"))
        dao.upsert(printer("3", "C", "USB"))
        dao.upsert(printer("4", "D", "Home"))
        assertEquals(listOf("Home", "Office", "USB"), dao.getCategories())
    }

    @Test
    fun getCategoriesOnAnEmptyTableIsEmpty() = runBlocking {
        assertEquals(emptyList<String>(), dao.getCategories())
    }

    @Test
    fun updateCategoryChangesOnlyThatPrinterAndReportsHowManyRowsMoved() = runBlocking {
        dao.upsert(printer("1", "A", "Office"))
        dao.upsert(printer("2", "B", "Office"))
        assertEquals(1, dao.updateCategory("1", "Home"))
        assertEquals("Home", dao.getById("1")?.category)
        assertEquals("Office", dao.getById("2")?.category)
        assertEquals("an unknown id changes nothing", 0, dao.updateCategory("nope", "Home"))
    }
}
