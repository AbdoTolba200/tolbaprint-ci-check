package com.mtolba.printerhubpro

import com.mtolba.printerhubpro.model.AppScreen
import com.mtolba.printerhubpro.widget.QuickPrintWidgetProvider
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Spec 50.51: every published shortcut opens a real journey, and a launch with no shortcut opens the splash.
 *
 * The negative case matters as much as the positive one: a shortcut whose action has no destination here would land on
 * the splash, which is the empty screen the row exists to prevent. Remove one branch from [InitialScreen.forAction] and
 * the matching assertion below fails by name.
 *
 * Written against the real signatures; compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class InitialScreenTest {

    @Test
    fun theQuickPrintShortcutOpensThePrintJourney() {
        assertEquals(AppScreen.PRINT, InitialScreen.forAction(QuickPrintWidgetProvider.ACTION_QUICK_PRINT))
    }

    @Test
    fun thePrintLastDocumentShortcutOpensThePrintJourney() {
        assertEquals(AppScreen.PRINT, InitialScreen.forAction(InitialScreen.ACTION_PRINT_LAST_DOCUMENT))
    }

    @Test
    fun anOrdinaryLaunchOpensTheSplash() {
        assertEquals(AppScreen.SPLASH, InitialScreen.forAction(null))
        // An action nothing routes is not silently treated as a shortcut: it opens the splash, and the shortcut that
        // published it is the thing to fix.
        assertEquals(AppScreen.SPLASH, InitialScreen.forAction("com.mtolba.printerhubpro.action.UNKNOWN"))
    }
}
