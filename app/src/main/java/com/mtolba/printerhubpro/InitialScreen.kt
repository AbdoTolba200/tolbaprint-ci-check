package com.mtolba.printerhubpro

import com.mtolba.printerhubpro.model.AppScreen
import com.mtolba.printerhubpro.widget.QuickPrintWidgetProvider

/**
 * Spec 50.51: where a launch shortcut lands.
 *
 * Every shortcut the app publishes must open a journey that exists. This is the one place that decides it, so a
 * shortcut added to res/xml/shortcuts.xml without a destination here is visible as a splash rather than looking wired,
 * and the test beside it fails by name when a branch is removed.
 *
 * Read this before adding a case: [AppScreen.SCAN] in this activity means discovering devices on the network, not
 * scanning a document. Document scanning lives in the Flutter layer. A shortcut labelled «بدء مسح ضوئي» must not be
 * routed to AppScreen.SCAN, because it would open the wrong screen under the right name.
 */
object InitialScreen {

    /** The screen the app opens on, given the intent action that launched it. Null or unknown opens the splash. */
    fun forAction(action: String?): AppScreen = when (action) {
        QuickPrintWidgetProvider.ACTION_QUICK_PRINT -> AppScreen.PRINT
        ACTION_PRINT_LAST_DOCUMENT -> AppScreen.PRINT
        else -> AppScreen.SPLASH
    }

    /** 50.51: the app-icon shortcut that prints the last document. */
    const val ACTION_PRINT_LAST_DOCUMENT = "com.mtolba.printerhubpro.action.PRINT_LAST_DOCUMENT"
}
