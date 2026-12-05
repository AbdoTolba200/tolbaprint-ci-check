package com.mtolba.printerhubpro.brain

/**
 * Row 13.3 "Chat": why a chat turn could not be answered, and which sentence says so.
 *
 * The chat surface must never show one message for three different situations. "This phone cannot
 * answer" is a claim about the phone; it is only true when nothing on the phone can answer. When the
 * reason is that answering is not turned on, or that permission for the current terms is missing,
 * the sentence says that instead, because the fix is different in each case.
 *
 * No model, no network, no copy composed here: this maps a reason the app already decided to a
 * string key the app already owns.
 */
object ChatReply {

    /** Why a turn produced no answer. Codes are the boundary contract with the surface. */
    enum class Reason(val code: String) {
        /** Answered on the device, without the online side. */
        LOCAL_ONLY("LOCAL_ONLY"),

        /** The online side was refused because permission for the current terms is missing or old. */
        CLOUD_CONSENT("CLOUD_CONSENT"),

        /** The online side is not set up: no key for the chosen provider. */
        CLOUD_NO_KEY("CLOUD_NO_KEY"),

        /** The online side was set up and permitted, and the network failed. */
        CLOUD_NETWORK("CLOUD_NETWORK"),

        /** The online side was reached and returned nothing usable. */
        CLOUD_PROVIDER_ERROR("CLOUD_PROVIDER_ERROR"),

        /** Nothing on this phone can answer: no on-device model is loaded. */
        LOCAL_NOT_READY("LOCAL_NOT_READY")
    }

    const val KEY_LOCAL_ONLY = "chat.cannot.localOnly"
    const val KEY_NOT_SET_UP = "chat.cannot.notSetUp"
    const val KEY_NOT_PERMITTED = "chat.cannot.notPermitted"

    /**
     * The sentence for a reason, or null when this build does not know the reason.
     *
     * Null means the surface shows nothing. It must never fall back to [KEY_LOCAL_ONLY]: an
     * unrecognised reason is not evidence that the phone is incapable, and saying so would be a
     * claim the app cannot back.
     */
    fun cannotKey(reason: String?): String? = when (reason) {
        Reason.LOCAL_NOT_READY.code -> KEY_LOCAL_ONLY
        Reason.CLOUD_NO_KEY.code -> KEY_NOT_SET_UP
        Reason.CLOUD_CONSENT.code -> KEY_NOT_PERMITTED
        else -> null
    }
}
