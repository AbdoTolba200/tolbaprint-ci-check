package com.mtolba.printerhubpro.network

import org.json.JSONArray
import org.json.JSONObject

/**
 * Doc 10 section 4: the facts Kotlin sends to Rust before a sweep.
 *
 * Facts only. Each field is something the platform reported or the user set: the interface
 * list as [NetworkInterfaceFacts] already builds it, the network kind, and the settings that
 * bound the work. Nothing here is a conclusion drawn from them, and nothing here compares a
 * number to a threshold - the range, whether there is one, and the sentence that says what
 * was swept all come back from Rust.
 *
 * The keys are the contract. Rust refuses a payload with an unknown field, so a key added
 * here that Rust does not know makes the call fail loudly instead of being ignored:
 * `ScanPlanBridgeTest` compares this object's whole key set against a literal for that
 * reason, and the Rust side pins the same list from the other direction.
 */
object ScanFacts {

    /**
     * The payload for one sweep.
     *
     * @param interfacesJson the interface list from [NetworkInterfaceFacts.toJson], passed
     *   through as the array Rust parses rather than rebuilt here.
     * @param sweepOverride what the user typed for this sweep, or null for none.
     * @param storedPrefix what settings hold, or null when unset. Blank counts as unset on
     *   the Rust side, which is what "unset" means once the stored default stopped being
     *   192.168.1.
     */
    fun json(
        interfacesJson: String,
        networkKind: String,
        networkConfirmed: Boolean,
        noticeAcknowledged: Boolean,
        timeoutMs: Int,
        startHost: Int,
        endHost: Int,
        channels: List<String>,
        sweepOverride: String?,
        storedPrefix: String?
    ): String {
        val channelArray = JSONArray()
        channels.forEach { channelArray.put(it) }
        return JSONObject()
            .put("interfaces", JSONArray(interfacesJson))
            .put(
                "network",
                JSONObject()
                    .put("kind", networkKind)
                    .put("confirmed", networkConfirmed)
                    .put("noticeAcknowledged", noticeAcknowledged)
            )
            .put(
                "settings",
                JSONObject()
                    .put("timeoutMs", timeoutMs)
                    .put("startHost", startHost)
                    .put("endHost", endHost)
                    .put("channels", channelArray)
            )
            // Present and null rather than omitted: an absent key and "no override" are the
            // same fact here, but Rust refuses a payload with an unknown field, so the shape
            // has to be the same every time.
            .put("sweepOverride", sweepOverride ?: JSONObject.NULL)
            .put("storedPrefix", storedPrefix ?: JSONObject.NULL)
            .toString()
    }
}
