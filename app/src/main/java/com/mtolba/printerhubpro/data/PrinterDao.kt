package com.mtolba.printerhubpro.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mtolba.printerhubpro.model.PrinterDevice
import kotlinx.coroutines.flow.Flow

@Dao
interface PrinterDao {
    @Query("SELECT * FROM printers ORDER BY isDefault DESC, isFavorite DESC, name COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<PrinterDevice>>

    @Query("SELECT * FROM printers")
    suspend fun getAllOnce(): List<PrinterDevice>

    @Query("SELECT * FROM printers WHERE category = :category ORDER BY isDefault DESC, isFavorite DESC, name COLLATE NOCASE ASC")
    fun observeByCategory(category: String): Flow<List<PrinterDevice>>

    @Query("SELECT DISTINCT category FROM printers ORDER BY category COLLATE NOCASE ASC")
    suspend fun getCategories(): List<String>

    @Query("UPDATE printers SET category = :category WHERE id = :id")
    suspend fun updateCategory(id: String, category: String): Int

    @Query("SELECT * FROM printers WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): PrinterDevice?

    @Query("SELECT * FROM printers WHERE ip = :ip LIMIT 1")
    suspend fun getByIp(ip: String): PrinterDevice?

    @Query("SELECT * FROM printers WHERE isDefault = 1 LIMIT 1")
    suspend fun getDefaultPrinter(): PrinterDevice?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: PrinterDevice)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMany(items: List<PrinterDevice>)

    @Query("DELETE FROM printers WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("UPDATE printers SET isFavorite = CASE WHEN isFavorite = 1 THEN 0 ELSE 1 END WHERE id = :id")
    suspend fun toggleFavorite(id: String)

    @Query("UPDATE printers SET isDefault = 0")
    suspend fun clearDefault()

    @Query("DELETE FROM printers")
    suspend fun clearAll()

    /**
     * 50.84: the capability cleanup as one statement. The condition travels in the WHERE clause, so there is
     * no gap between a read and a write for another writer's change to fall into, and only the seven lists
     * and the sync stamp are written - every other column on the row is left exactly as it stands.
     *
     * 50.83: [truth] is the value a device uses to say it cannot do this at all. A row whose answer was
     * unknown or never reported is not matched, because its lists are the best data the app has, not stale
     * data to be thrown away.
     */
    @Query(
        "UPDATE printers SET supportedPaperSources = '', supportedPaperSizes = '', supportedQualities = '', " +
            "supportedColorModes = '', supportedDuplexModes = '', supportedResolutions = '', " +
            "supportedMediaTypes = '', lastCapabilitiesSync = 0 " +
            "WHERE capabilityTruth = :truth AND (" +
            "supportedPaperSources <> '' OR supportedPaperSizes <> '' OR supportedQualities <> '' OR " +
            "supportedColorModes <> '' OR supportedDuplexModes <> '' OR supportedResolutions <> '' OR " +
            "supportedMediaTypes <> '')"
    )
    suspend fun clearOptionSnapshotForTruth(truth: String): Int
}
