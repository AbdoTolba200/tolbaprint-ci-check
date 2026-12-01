package com.mtolba.printerhubpro.ai

/**
 * Last check before any request leaves the device through [AiService].
 * The default denies everything, so a service built without a gate cannot send.
 *
 * [structured] is true only for requests built from the brain's structural allow-list
 * (and for the key-only health check). Older free-text requests (chat, explain,
 * suggest, troubleshoot) pass false: they carry printer names, hosts and typed text
 * that the consent screen does not describe.
 */
fun interface AiConsentGate {
    fun isAllowed(providerId: String, structured: Boolean): Boolean

    companion object {
        val DENY = AiConsentGate { _, _ -> false }
    }
}
