package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.brain.ChatReply.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatReplyTest {

    @Test
    fun eachRefusalGetsItsOwnSentence() {
        assertEquals(ChatReply.KEY_LOCAL_ONLY, ChatReply.cannotKey(Reason.LOCAL_NOT_READY.code))
        assertEquals(ChatReply.KEY_NOT_SET_UP, ChatReply.cannotKey(Reason.CLOUD_NO_KEY.code))
        assertEquals(ChatReply.KEY_NOT_PERMITTED, ChatReply.cannotKey(Reason.CLOUD_CONSENT.code))
    }

    /** "This phone cannot answer" is only said when nothing on the phone can answer. */
    @Test
    fun thePhoneIsNeverBlamedForASettingOrAPermission() {
        assertEquals(ChatReply.KEY_NOT_SET_UP, ChatReply.cannotKey(Reason.CLOUD_NO_KEY.code))
        assertEquals(ChatReply.KEY_NOT_PERMITTED, ChatReply.cannotKey(Reason.CLOUD_CONSENT.code))
        for (reason in Reason.values()) {
            if (reason == Reason.LOCAL_NOT_READY) continue
            assert(ChatReply.cannotKey(reason.code) != ChatReply.KEY_LOCAL_ONLY) {
                "${reason.code} must not claim the phone cannot answer"
            }
        }
    }

    /** An unknown reason says nothing: it is not evidence of anything. */
    @Test
    fun anUnknownReasonShowsNoSentence() {
        assertNull(ChatReply.cannotKey(null))
        assertNull(ChatReply.cannotKey(""))
        assertNull(ChatReply.cannotKey("SOMETHING_ELSE"))
        assertNull(ChatReply.cannotKey("local_not_ready"))
        assertNull(ChatReply.cannotKey("CLOUD_TIMEOUT"))
    }

    /** A reason that is a network or provider failure is not a refusal to answer at all. */
    @Test
    fun networkAndProviderFailuresAreNotCannotSentences() {
        assertNull(ChatReply.cannotKey(Reason.CLOUD_NETWORK.code))
        assertNull(ChatReply.cannotKey(Reason.CLOUD_PROVIDER_ERROR.code))
        assertNull(ChatReply.cannotKey(Reason.LOCAL_ONLY.code))
    }

    @Test
    fun theCodesAreTheOnesTheSurfaceWillSee() {
        assertEquals("LOCAL_ONLY", Reason.LOCAL_ONLY.code)
        assertEquals("CLOUD_CONSENT", Reason.CLOUD_CONSENT.code)
        assertEquals("CLOUD_NO_KEY", Reason.CLOUD_NO_KEY.code)
        assertEquals("CLOUD_NETWORK", Reason.CLOUD_NETWORK.code)
        assertEquals("CLOUD_PROVIDER_ERROR", Reason.CLOUD_PROVIDER_ERROR.code)
        assertEquals("LOCAL_NOT_READY", Reason.LOCAL_NOT_READY.code)
    }
}
