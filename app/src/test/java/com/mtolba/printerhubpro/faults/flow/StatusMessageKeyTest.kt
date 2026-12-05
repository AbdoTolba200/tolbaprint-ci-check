import com.mtolba.printerhubpro.faults.flow.StatusMessageKey
import com.mtolba.printerhubpro.faults.text.FaultDbRecord
import com.mtolba.printerhubpro.faults.text.FaultKeyKind
import com.mtolba.printerhubpro.faults.text.FaultKeyRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The strict rule for the printer's own status-message: the whole message must be the key, or nothing.
 * The two cases that matter most are here by name - a key with a trailing qualifier, and a key with a
 * negation in front of it - because if either ever starts resolving, the panel tells the user to fix a
 * fault the printer did not report.
 */
class StatusMessageKeyTest {

    private fun record(index: Int, value: String) = FaultDbRecord(
        key = FaultKeyRecord(index, "brother", "brother-mfc-l2710dw", FaultKeyKind.DISPLAY_MESSAGE, value),
        meaningEn = "meaning $index",
        meaningAr = "",
        stepsEn = listOf("step"),
        stepsAr = emptyList(),
        appAction = "guide_fix",
        sourceUrl = null,
    )

    private val records = listOf(record(1, "Jam Tray"), record(2, "No Paper"), record(3, "Paper Jam / Jam"))

    private fun match(message: String) = StatusMessageKey.strictMatch("brother-mfc-l2710dw", message, records)

    @Test
    fun `the message that is exactly the key resolves`() {
        assertEquals(1, match("Jam Tray")?.record?.recordIndex)
        assertEquals(1, match("  jam tray ")?.record?.recordIndex)
        assertEquals(2, match("NO PAPER")?.record?.recordIndex)
    }

    @Test
    fun `a key with a trailing qualifier resolves to nothing`() {
        assertNull("the key plus words after it must not match", match("Jam Tray - open the front cover"))
        assertNull(match("Paper Jam in Tray 1"))
    }

    @Test
    fun `a key with a negation in front of it resolves to nothing`() {
        assertNull("the printer says there is NO jam", match("No paper jam detected"))
        assertNull(match("No jam"))
        assertNull(match("Not jam tray"))
    }

    @Test
    fun `a message in another language resolves to nothing rather than to a neighbour`() {
        assertNull(match("Papierstau"))
        assertNull(match("انحشار ورق"))
    }

    @Test
    fun `a message for another family resolves to nothing`() {
        assertNull(StatusMessageKey.strictMatch("canon-pixma-g3410", "Jam Tray", records))
        assertNull(StatusMessageKey.strictMatch("", "Jam Tray", records))
        assertNull(StatusMessageKey.strictMatch(null, "Jam Tray", records))
    }

    @Test
    fun `an alternative the vendor writes for the same record resolves`() {
        assertEquals(3, match("Paper Jam")?.record?.recordIndex)
        assertEquals(3, match("Jam")?.record?.recordIndex)
    }
}
