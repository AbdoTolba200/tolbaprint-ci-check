package com.mtolba.printerhubpro.printing

import org.junit.Assert.*
import org.junit.Test

class PrintRecoveryDuplexCountTest {
    private fun plan(pages: Int, copies: Int, confirmed: Int, selected: Int? = null): PrintRecoveryPlanner.Plan {
        val perCopy = selected ?: pages
        val progress = (0 until perCopy * copies).map { index ->
            PrintRecoveryPlanner.UnitProgress(
                PrintRecoveryPlanner.UnitKey(index / perCopy, index % perCopy, index),
                if (index < confirmed) PrintRecoveryPlanner.UnitState.CONFIRMED
                else PrintRecoveryPlanner.UnitState.NOT_STARTED,
                "page-report"
            )
        }
        return PrintRecoveryPlanner.plan("job", JobNeeds(pages = pages, copies = copies,
            selectedPages = selected, wantsDuplex = true), progress, "p", false,
            listOf(PrinterSnapshot("p", "Printer", supportsDuplex = true,
                trays = listOf(ReportedTray("one", "Tray 1", levelPercent = 90)))))
    }

    @Test fun `two document pages complete one duplex copy not half a copy`() {
        assertEquals(1, plan(2, 1, 2).copiesCompleted)
    }

    @Test fun `twenty pages times five copies with sixty five confirmed completes three copies`() {
        val result = plan(20, 5, 65)
        assertEquals(3, result.copiesCompleted)
        assertEquals(35, result.toResend.size)
        assertEquals(listOf(4), result.copiesUntouched)
    }

    @Test fun `odd page duplex copy is complete after its last document page`() {
        assertEquals(1, plan(3, 1, 3).copiesCompleted)
    }

    @Test fun `selected document pages determine the duplex copy size`() {
        assertEquals(1, plan(20, 2, 3, selected = 3).copiesCompleted)
    }
}
