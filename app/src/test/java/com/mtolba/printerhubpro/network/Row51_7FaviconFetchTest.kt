package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.core.FaviconCatalog
import org.junit.Assert.assertNull
import org.junit.Test

class Row51_7FaviconFetchTest {
    @Test fun Row51_7_EmptyCatalogFetchesNothing() {
        PrinterNetworkTools.faviconCatalog = FaviconCatalog.EMPTY
        assertNull(PrinterNetworkTools.fetchFaviconBytes("192.168.1.50", web80 = true, web443 = true))
    }

    @Test fun Row51_7_NoWebPortMeansNoFetchEvenWithACatalog() {
        val cat = FaviconCatalog.parse("""{"entries":[{"vendor":"X","family":"f","sha256":"${"a".repeat(64)}"}]}""")
        PrinterNetworkTools.faviconCatalog = cat
        try {
            assertNull(PrinterNetworkTools.fetchFaviconBytes("192.168.1.50", web80 = false, web443 = false))
        } finally {
            PrinterNetworkTools.faviconCatalog = FaviconCatalog.EMPTY
        }
    }
}
