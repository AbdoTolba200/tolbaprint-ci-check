package com.mtolba.printerhubpro.ai

/**
 * Last check before any request leaves the device through [AiService].
 * The default denies everything, so a service built without a gate cannot send.
 *
 * [structured] is true only for requests built from the brain's structural allow-list
 * (and for the key-only health check). Free-text requests (chat, explain, suggest,
 * troubleshoot) pass false: they carry the printer's name and model, its status, its recent
 * attempts and the text the user typed, with the network address stripped before sending.
 * Those are separate data classes, listed on the consent screen, and the gate asks for them
 * explicitly.
 */
fun interface AiConsentGate {
    fun isAllowed(providerId: String, structured: Boolean): Boolean

    companion object {
        val DENY = AiConsentGate { _, _ -> false }
    }
}
