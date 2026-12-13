package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 34.26.b, the carrying half: the order the person picked reaches the job options, with the list the printer
 * advertised beside it, and nothing is invented on the way.
 *
 * The engine refuses to encode a keyword the printer did not advertise, which is the right place for that refusal -
 * but it can only refuse if the app tells it what the printer advertised, so both travel together. The last test
 * here reads the JSON the bridge actually hands the engine, not the fields it was built from.
 */
class Row34_26bPageDeliveryCarryTest {

    private val advertised = """{"page-delivery-supported":["standard","reverse-order"]}"""

    @Test
    fun nothingChosenSendsNothing() {
        assertEquals("", PageDelivery.chosen(null, PageDelivery.reported(advertised)))
        assertEquals("", PageDelivery.chosen("", PageDelivery.reported(advertised)))
        assertEquals("", PageDelivery.chosen("   ", PageDelivery.reported(advertised)))
    }

    @Test
    fun aChosenKeywordIsSentUnchanged() {
        val reported = PageDelivery.reported(advertised)
        assertEquals("standard", PageDelivery.chosen("standard", reported))
        assertEquals("reverse-order", PageDelivery.chosen("reverse-order", reported))
        assertEquals("reverse-order", PageDelivery.chosen("  Reverse-Order  ", reported))
    }

    @Test
    fun aKeywordThePrinterDidNotAdvertiseIsNotSent() {
        // same-order-reverse is a real keyword, and this printer did not offer it: the job prints in the file's
        // order rather than the app sending a request the printer cannot honour.
        assertEquals("", PageDelivery.chosen("same-order-reverse", PageDelivery.reported(advertised)))
    }

    @Test
    fun aWordThatIsNotAKeywordIsNotSent() {
        assertEquals("", PageDelivery.chosen("shuffle", PageDelivery.reported(advertised)))
        assertEquals("", PageDelivery.chosen("standard-reverse", PageDelivery.reported(advertised)))
    }

    @Test
    fun theJobOptionsCarryTheOrderAndTheAdvertisedList() {
        val json = JSONObject(
            RustNetBridge.ippJobOptionsJson(
                RustNetBridge.IppJobOptions(
                    pageDelivery = "reverse-order",
                    pageDeliverySupported = PageDelivery.reported(advertised),
                )
            )
        )
        assertEquals("reverse-order", json.optString("pageDelivery"))
        assertEquals(
            listOf("standard", "reverse-order"),
            (0 until json.getJSONArray("pageDeliverySupported").length())
                .map { json.getJSONArray("pageDeliverySupported").getString(it) }
        )
    }

    @Test
    fun anUntouchedJobSendsNeitherKey() {
        val json = JSONObject(RustNetBridge.ippJobOptionsJson(RustNetBridge.IppJobOptions()))
        assertFalse("no order chosen must send no page-delivery attribute", json.has("pageDelivery"))
        assertFalse(
            "and no advertised list means the engine has nothing to check against, which it must be able to see",
            json.has("pageDeliverySupported")
        )
        assertTrue(json.length() >= 0)
    }
}
