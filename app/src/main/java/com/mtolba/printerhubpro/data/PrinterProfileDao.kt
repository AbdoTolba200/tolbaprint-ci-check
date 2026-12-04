package com.mtolba.printerhubpro.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mtolba.printerhubpro.model.PrinterProfileEntity

@Dao
interface PrinterProfileDao {
    @Query("SELECT * FROM printer_profiles WHERE printerId = :printerId LIMIT 1")
    suspend fun get(printerId: String): PrinterProfileEntity?

    @Query("SELECT * FROM printer_profiles")
    suspend fun getAll(): List<PrinterProfileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: PrinterProfileEntity)

    @Query("DELETE FROM printer_profiles WHERE printerId = :printerId")
    suspend fun deleteForPrinter(printerId: String): Int
}
