package com.mtolba.printerhubpro.core.catalog

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.Executors

/** One catalog per process, stored in app-private storage, refreshed on a background thread only. */
object OpenPrintingCatalogHolder {
    /**
     * The identity index bundled in the APK: identities only, no capabilities. It answers only while no downloaded
     * catalog is installed, so it cannot override or age out a download.
     */
    private const val BUNDLED_INDEX_ASSET = "catalog/index.json"
    @Volatile private var instance: OpenPrintingCatalog? = null
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "catalog-refresh").apply { isDaemon = true } }

    fun get(context: Context): OpenPrintingCatalog =
        instance ?: synchronized(this) {
            instance ?: OpenPrintingCatalog(
                root = File(context.applicationContext.filesDir, "printer_catalog"),
                http = UrlConnectionCatalogHttp(),
                log = { Log.i("OpenPrintingCatalog", it) },
                bundledIndexText = { readBundledIndex(context) }
            ).also { instance = it }
        }

    /** Read at most once per process, by OpenPrintingCatalog itself. An unreadable asset is the same as no bundle. */
    private fun readBundledIndex(context: Context): String? = runCatching {
        context.applicationContext.assets.open(BUNDLED_INDEX_ASSET).bufferedReader().use { it.readText() }
    }.getOrElse {
        Log.w("OpenPrintingCatalog", "bundled index unreadable: " + it.javaClass.simpleName)
        null
    }

    /** Fire and forget. Does nothing unless a download or refresh is due; never blocks the caller. */
    fun refreshInBackground(context: Context) {
        val catalog = get(context)
        runCatching { executor.execute { catalog.refreshIfDue() } }
    }
}
