package com.mtolba.printerhubpro.network

import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * 51.8: what is left of this reader in Kotlin is the TLS socket read, so that is what this test
 * covers. The subject-DN shapes and the values they must produce moved with the parse into
 * native/printer_core/src/protocol_readers.rs, in a_subject_dn_yields_its_common_name_and_organization,
 * a_subject_value_is_not_mistaken_for_another_attribute and an_empty_subject_is_not_usable.
 */
class TlsIdentityReaderTest {

    @Test
    fun aClosedPortIsNotAnError() {
        val identity = TlsIdentityReader.read("127.0.0.1", 1, 200)
        assertFalse(identity.isUsable)
    }
}
