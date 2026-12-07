package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.core.DeviceIdentity
import com.mtolba.printerhubpro.core.DeviceIdentityDerived
import com.mtolba.printerhubpro.model.PrinterDevice

/**
 * §4.2: the two method shapes the Flutter surface needs to show what a device has proven about
 * itself, and the plain-JVM functions behind them. Nothing here writes to the device row: the
 * identity is derived at read time from evidence the row already holds, so a new discovery
 * answer changes it without a schema change.
 *
 * The host answers these two method names on its existing method channel:
 * - [METHOD_GET_DERIVED_IDENTITY] → a map with `isEmpty`, `firmware`, `technology`, `colour`,
 *   `multifunction`, `deviceType`, `manufacturer`, `model`, `serial`, `description`,
 *   `macAddress`, `hostName`, `connectionType` and `ipAddress`; each proven field is
 *   `{value, source}` and each unproven field is null. The capability values are stable tokens
 *   ([DeviceIdentity.LASER], [DeviceIdentity.COLOUR], [DeviceIdentity.MFP], …) for the UI to
 *   localise; the eight identity fields carry the device's own words.
 * - [METHOD_GET_DERIVED_IDENTITY_EXPLANATION] → a list of lines, one per proven field, each
 *   naming the evidence. An empty list means the device has proven nothing yet, which the UI
 *   shows as "not reported by this device" rather than as a blank row.
 */
object DeviceIdentityBridgeShapes {

    const val METHOD_GET_DERIVED_IDENTITY = "getDerivedIdentity"
    const val METHOD_GET_DERIVED_IDENTITY_EXPLANATION = "getDerivedIdentityExplanation"

    fun handles(method: String): Boolean =
        method == METHOD_GET_DERIVED_IDENTITY || method == METHOD_GET_DERIVED_IDENTITY_EXPLANATION

    /** The payload for one method, or null when the method is not one of these two. */
    fun payload(method: String, device: PrinterDevice): Any? = when (method) {
        METHOD_GET_DERIVED_IDENTITY -> DeviceIdentity.from(device).toBridgeMap()
        METHOD_GET_DERIVED_IDENTITY_EXPLANATION -> explanation(DeviceIdentity.from(device))
        else -> null
    }

    /** One line per proven field, naming the evidence. Empty when nothing was proven. */
    fun explanation(identity: DeviceIdentityDerived): List<String> = buildList {
        identity.firmware?.let { add("firmware ${it.value} — ${it.source}") }
        identity.technology?.let { add("technology ${it.value} — ${it.source}") }
        identity.colour?.let { add("colour ${it.value} — ${it.source}") }
        identity.multifunction?.let { add("multifunction — ${it.source}") }
        identity.deviceType?.let { add("device type ${it.value} — ${it.source}") }
        identity.manufacturer?.let { add("manufacturer ${it.value} — ${it.source}") }
        identity.model?.let { add("model ${it.value} — ${it.source}") }
        identity.serial?.let { add("serial ${it.value} — ${it.source}") }
        identity.description?.let { add("description ${it.value} — ${it.source}") }
        identity.macAddress?.let { add("MAC address ${it.value} — ${it.source}") }
        identity.hostName?.let { add("host name ${it.value} — ${it.source}") }
        identity.connectionType?.let { add("connection type ${it.value} — ${it.source}") }
        identity.ipAddress?.let { add("IP address ${it.value} — ${it.source}") }
    }
}
