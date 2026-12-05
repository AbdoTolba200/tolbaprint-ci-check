package com.mtolba.printerhubpro.core.catalog

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.Executors

/** One catalog per process, stored in app-private storage, refreshed on a background thread only. */
object OpenPrintingCatalogHolder {
    @Volatile private var instance: OpenPrintingCatalog? = null
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "catalog-refresh").apply { isDaemon = true } }

    fun get(context: Context): OpenPrintingCatalog =
        instance ?: synchronized(this) {
            instance ?: OpenPrintingCatalog(
                root = File(context.applicationContext.filesDir, "printer_catalog"),
                http = UrlConnectionCatalogHttp(),
                log = { Log.i("OpenPrintingCatalog", it) }
            ).also { instance = it }
        }

    /** Fire and forget. Does nothing unless a download or refresh is due; never blocks the caller. */
    fun refreshInBackground(context: Context) {
        val catalog = get(context)
        runCatching { executor.execute { catalog.refreshIfDue() } }
    }
}
