package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.data.PrinterDao
import com.mtolba.printerhubpro.model.PrinterDevice

/** Narrow view of the existing printers table, so the binding logic is testable on the JVM. */
interface PrinterModelStore {
    suspend fun getById(id: String): PrinterDevice?
    suspend fun upsert(item: PrinterDevice)
}

class PrinterDaoModelStore(private val dao: PrinterDao) : PrinterModelStore {
    override suspend fun getById(id: String): PrinterDevice? = dao.getById(id)
    override suspend fun upsert(item: PrinterDevice) = dao.upsert(item)
}

sealed class ModelBindResult {
    /** [device] is the row as READ BACK from the store after the write. */
    data class Bound(val device: PrinterDevice) : ModelBindResult()
    data class Failed(val code: String, val message: String) : ModelBindResult()
}

/**
 * Row 52.12: the user confirmed a candidate model; bind it to ONE device.
 * Writes catalogModelName + modelProfileKey, then re-reads the row and only
 * reports Bound if the store returns what was written. Every other path is a Failed
 * with a code the UI shows. Touches no other row.
 */
class PrinterModelBinder(
    private val store: PrinterModelStore,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    suspend fun bind(printerId: String, modelName: String, modelProfileKey: String): ModelBindResult {
        val model = modelName.trim()
        if (model.isEmpty()) return ModelBindResult.Failed("MODEL_EMPTY", "No model was chosen.")
        val before = try {
            store.getById(printerId)
        } catch (e: Exception) {
            return ModelBindResult.Failed("READ_FAILED", e.message ?: "Could not read the device.")
        } ?: return ModelBindResult.Failed("PRINTER_NOT_FOUND", "This device is no longer saved.")

        val key = modelProfileKey.trim()
        try {
            store.upsert(
                before.copy(
                    catalogModelName = model,
                    modelProfileKey = key,
                    catalogSource = SOURCE_USER_CONFIRMED,
                    catalogResolvedAt = nowMs(),
                )
            )
        } catch (e: Exception) {
            return ModelBindResult.Failed("WRITE_FAILED", e.message ?: "The model could not be saved.")
        }

        val after = try {
            store.getById(printerId)
        } catch (e: Exception) {
            return ModelBindResult.Failed("READBACK_FAILED", e.message ?: "Could not confirm the saved model.")
        } ?: return ModelBindResult.Failed("READBACK_MISSING", "The device vanished after saving.")

        if (after.catalogModelName != model || after.modelProfileKey != key) {
            return ModelBindResult.Failed(
                "READBACK_MISMATCH",
                "The store did not keep the chosen model."
            )
        }
        return ModelBindResult.Bound(after)
    }

    companion object {
        const val SOURCE_USER_CONFIRMED = "USER_CONFIRMED"
    }
}
