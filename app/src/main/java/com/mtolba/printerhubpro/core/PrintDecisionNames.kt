package com.mtolba.printerhubpro.core

/**
 * The printer name a decision message may interpolate.
 *
 * The Flutter side sends no printer name on `revalidatePrintDecision` - it sends an id and the
 * engine holds the rest - so a handler that reads only a `name` argument interpolates null and the
 * message comes out with a hole in it. The order is: whatever the bridge did send, then the stored
 * printer's own name, then the id. The id is ugly but it is never blank and never null, and a
 * message that names a printer by id is a message a user can still act on.
 */
object PrintDecisionNames {

    fun resolve(bridgeName: String?, storedName: String?, printerId: String): String {
        bridgeName?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        storedName?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return printerId.trim()
    }
}
