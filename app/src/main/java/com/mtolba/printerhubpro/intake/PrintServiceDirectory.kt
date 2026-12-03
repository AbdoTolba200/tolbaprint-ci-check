package com.mtolba.printerhubpro.intake

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import org.xmlpull.v1.XmlPullParser

/**
 * Row 3.1: list the print services installed on the phone and open a service's own
 * "add printers" screen.
 *
 * Two honest limits, kept here so nobody reads more into this than it does:
 *
 *  1. Android offers no public API to enumerate the printers a print service knows about.
 *     The only route is to open the service's own add-printers screen, so that is all
 *     [addPrintersIntent] does. This file never claims a printer exists because a service does.
 *  2. `PrintManager.getPrintServices(ALL_SERVICES)` and `PrintServiceInfo.createAddPrintersIntent`
 *     are hidden/system APIs (they need a signature permission), so an ordinary app cannot call
 *     them. The same facts are read the way the framework reads them: the services that declare
 *     the `android.printservice.PrintService` action, and the `addPrintersActivity` attribute of
 *     the service's `android.printservice` meta-data XML.
 *
 * "Opened" means the activity was resolved and startActivity did not throw. It does not mean
 * the user added anything.
 */
data class PrintServiceEntry(
    val id: String,
    val name: String,
    val packageName: String,
    /** Fully qualified class of the service's add-printers screen, or null when it declares none. */
    val addPrintersActivity: String?,
    val enabledInSystem: Boolean,
    val isSelf: Boolean,
) {
    val advertisesAddPrinters: Boolean get() = !addPrintersActivity.isNullOrBlank()

    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "name" to name,
        "packageName" to packageName,
        "advertisesAddPrinters" to advertisesAddPrinters,
        "isSelf" to isSelf,
    )
}

object PrintServiceDirectory {
    const val PRINT_SERVICE_ACTION = "android.printservice.PrintService"
    const val PRINT_SERVICE_META = "android.printservice"
    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

    /** Reads `android:addPrintersActivity` off the root `<print-service>` element. */
    fun addPrintersActivityFrom(parser: XmlPullParser, servicePackage: String): String? {
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                if (parser.name != "print-service") return null
                val raw = parser.getAttributeValue(ANDROID_NS, "addPrintersActivity")?.trim()
                    ?: return null
                if (raw.isEmpty()) return null
                return qualify(raw, servicePackage)
            }
            event = parser.next()
        }
        return null
    }

    /** ".Foo" and "Foo" are relative to the service's package; a dotted name is already full. */
    fun qualify(name: String, servicePackage: String): String = when {
        name.startsWith(".") -> servicePackage + name
        name.contains('.') -> name
        else -> "$servicePackage.$name"
    }

    fun list(context: Context): List<PrintServiceEntry> {
        val pm = context.packageManager
        val resolved = try {
            pm.queryIntentServices(Intent(PRINT_SERVICE_ACTION), PackageManager.GET_META_DATA)
        } catch (_: Exception) {
            emptyList()
        }
        return resolved.mapNotNull { info ->
            val si = info.serviceInfo ?: return@mapNotNull null
            val label = runCatching { si.loadLabel(pm).toString() }.getOrDefault(si.packageName)
            val addActivity = runCatching {
                si.loadXmlMetaData(pm, PRINT_SERVICE_META)?.use { addPrintersActivityFrom(it, si.packageName) }
            }.getOrNull()
            PrintServiceEntry(
                id = ComponentName(si.packageName, si.name).flattenToShortString(),
                name = label.ifBlank { si.packageName },
                packageName = si.packageName,
                addPrintersActivity = addActivity,
                // Whether the user switched the service on is a system setting no ordinary app can read.
                // Reported as true only for the app's own service. Everything else is "not known".
                enabledInSystem = si.packageName == context.packageName,
                isSelf = si.packageName == context.packageName,
            )
        }.sortedWith(compareByDescending<PrintServiceEntry> { it.isSelf }.thenBy { it.name.lowercase() })
    }

    fun addPrintersIntent(entry: PrintServiceEntry): Intent? {
        val activity = entry.addPrintersActivity?.takeIf { it.isNotBlank() } ?: return null
        return Intent().apply {
            component = ComponentName(entry.packageName, activity)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /** Result map for the bridge. `opened` is false with a reason whenever the screen did not start. */
    fun open(context: Context, packageName: String): Map<String, Any?> {
        val entry = list(context).firstOrNull { it.packageName == packageName }
            ?: return mapOf("ok" to true, "opened" to false, "reason" to "SERVICE_NOT_FOUND")
        val intent = addPrintersIntent(entry)
            ?: return mapOf("ok" to true, "opened" to false, "reason" to "NO_ADD_PRINTERS_SCREEN")
        if (intent.resolveActivity(context.packageManager) == null) {
            return mapOf("ok" to true, "opened" to false, "reason" to "SCREEN_NOT_RESOLVABLE")
        }
        return try {
            context.startActivity(intent)
            mapOf("ok" to true, "opened" to true, "reason" to "")
        } catch (e: Exception) {
            mapOf("ok" to true, "opened" to false, "reason" to (e.javaClass.simpleName))
        }
    }
}
