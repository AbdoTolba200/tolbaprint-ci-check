package com.mtolba.printerhubpro.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mtolba.printerhubpro.model.PrinterTlsPinEntity
import com.mtolba.printerhubpro.security.TlsPinStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

@Dao
interface TlsPinDao {
    @Query("SELECT * FROM printer_tls_pins")
    suspend fun getAll(): List<PrinterTlsPinEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(pin: PrinterTlsPinEntity)

    @Query("DELETE FROM printer_tls_pins WHERE printerId = :printerId AND hostPort = :hostPort")
    suspend fun delete(printerId: String, hostPort: String): Int

    @Query("DELETE FROM printer_tls_pins WHERE printerId = :printerId")
    suspend fun deleteForPrinter(printerId: String): Int
}

/**
 * TlsPinStore's synchronous persistence, backed by [TlsPinDao]. A write that throws reports false, so the
 * store neither claims a pin it could not save nor drops one it could not remove.
 */
class RoomTlsPinSink(private val dao: TlsPinDao) : TlsPinStore.Sink {
    override fun save(printerId: String, hostPort: String, fingerprint: String): Boolean =
        runCatching { runBlocking(Dispatchers.IO) { dao.upsert(PrinterTlsPinEntity(printerId, hostPort, fingerprint)) } }.isSuccess

    override fun remove(printerId: String, hostPort: String): Boolean =
        runCatching { runBlocking(Dispatchers.IO) { dao.delete(printerId, hostPort) } }.isSuccess
}
