package com.mtolba.printerhubpro.model

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A2: the stored subnet's default is blank, which is the "derive it from the network" state. This test
 * fails on the old behaviour, where a fresh install stored "192.168.1" and swept a network the phone was
 * not on.
 */
class StoredSubnetDefaultTest {

    @Test
    fun theStoredSubnetDefaultIsBlankSoTheLiveNetworkIsUsed() {
        assertTrue(
            "a fresh install must have no stored subnet: blank means derive it from the interface",
            AppSettings().defaultSubnet.isBlank()
        )
    }
}
