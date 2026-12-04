package com.mtolba.printerhubpro.printing

import org.junit.Ignore
import org.junit.Test

/**
 * Area C rows that need a device, a second app or a real printer. Each test is skipped and names the
 * hardware it needs. None of them is a pass.
 */
class AreaCDeviceRowsTest {

    @Ignore("Needs an Android device and a second app: TolbaPrint listed in the system print dialog (14.1, 14.2)")
    @Test
    fun `row 14-1 and 14-2 TolbaPrint appears in another app's print dialog and the job reaches the printer`() = Unit

    @Ignore("Needs an Android device: Share, Open With, ACTION_SEND, ACTION_SEND_MULTIPLE, ACTION_VIEW, Quick Settings tile and NFC tag (14.3)")
    @Test
    fun `row 14-3 share, open with, quick print tile and NFC each start a print journey that completes`() = Unit

    @Ignore("Needs the owner's large modern printer on the network: select it from the print flow and watch a job created and accepted (37.1, 37.6)")
    @Test
    fun `row 37-1 and 37-6 selecting the reported large printer creates a job and reaches an accepted state`() = Unit

    @Ignore("Needs a device and a printer: select from Discovery, the printer list, Quick Print and the Android PrintService (37.7)")
    @Test
    fun `row 37-7 printer selection works from discovery, list, quick print and print service`() = Unit
}
