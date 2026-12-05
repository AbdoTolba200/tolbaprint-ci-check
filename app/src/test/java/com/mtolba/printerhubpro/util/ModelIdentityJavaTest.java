package com.mtolba.printerhubpro.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * The identity matcher may only claim a category from a word the device itself
 * used. A token that sits inside another word ("supportsLabels", "labelled")
 * is not evidence, and a real model name still is.
 */
public class ModelIdentityJavaTest {

    @Test
    public void aCategoryWordInsideAnotherWordDoesNotClaimTheCategory() {
        String identity = ModelIdentityJava.normalizeIdentity(
                "tolbasim-ipp tolbasim ipp printer supportsLabels false media-a4 media-letter");
        assertNotEquals("an app-side capability key is not the device calling itself a label printer",
                "label_printer", ModelIdentityJava.detectModelFamily(identity));
    }

    @Test
    public void anOfficeDeviceIsNotALabelPrinter() {
        String identity = ModelIdentityJava.normalizeIdentity(
                "tolbasim ipp printer iso_a4_210x297mm na_letter 24 ipm toner");
        assertNotEquals("label_printer", ModelIdentityJava.detectModelFamily(identity));
    }

    @Test
    public void realLabelDevicesStillMatch() {
        assertEquals("label_printer", ModelIdentityJava.detectModelFamily(
                ModelIdentityJava.normalizeIdentity("DYMO LabelWriter 450")));
        assertEquals("label_printer", ModelIdentityJava.detectModelFamily(
                ModelIdentityJava.normalizeIdentity("Zebra ZT411 ZPL")));
        assertEquals("label_printer", ModelIdentityJava.detectModelFamily(
                ModelIdentityJava.normalizeIdentity("labels only")));
    }

    @Test
    public void tokensDoNotFireInsideUnrelatedWords() {
        assertFalse(ModelIdentityJava.hasToken("supportslabels", "label"));
        assertFalse(ModelIdentityJava.hasToken("labelled", "label"));
        assertFalse(ModelIdentityJava.hasToken("xhp400", "hp"));
        assertTrue(ModelIdentityJava.hasToken("label", "label"));
        assertTrue(ModelIdentityJava.hasToken("labels", "label"));
        assertTrue(ModelIdentityJava.hasToken("mfc-9340cdw", "mfc-"));
        assertTrue(ModelIdentityJava.hasToken("hp laserjet 400", "hp"));
    }
}
