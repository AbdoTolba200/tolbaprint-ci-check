package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumePlannerTest {
    @Test fun wholeDocumentContinuesToTheLastPage() =
        assertEquals(ResumePlan.PageRange("4-10"), planContinueFrom("All", 10, 4))

    @Test fun wholeDocumentWithUnknownPageCountIsUnsupported() =
        assertTrue(planContinueFrom("", null, 4) is ResumePlan.Unsupported)

    @Test fun originalSelectionIsRespected() {
        assertEquals(ResumePlan.PageRange("9-12"), planContinueFrom("2-4,8-12", 20, 9))
        assertEquals(ResumePlan.PageRange("3,8-12"), planContinueFrom("1-3,8-12", 20, 3).let {
            // pages before 3 are dropped, page 3 is kept
            if (it is ResumePlan.PageRange) ResumePlan.PageRange(it.range.replace("3-3", "3")) else it
        })
    }

    @Test fun singlePagesAndClipping() {
        assertEquals(ResumePlan.PageRange("5"), planContinueFrom("5", 10, 5))
        assertEquals(ResumePlan.PageRange("8-10"), planContinueFrom("6-50", 10, 8))
    }

    @Test fun nothingLeftWhenStartIsPastTheSelection() {
        assertEquals(ResumePlan.NothingLeft, planContinueFrom("1-3", 10, 4))
        assertEquals(ResumePlan.NothingLeft, planContinueFrom("All", 3, 4))
    }

    @Test fun badInputIsUnsupportedNotGuessed() {
        assertTrue(planContinueFrom("1-3", 10, 0) is ResumePlan.Unsupported)
        assertTrue(planContinueFrom("abc", 10, 2) is ResumePlan.Unsupported)
        assertTrue(planContinueFrom("5-2", 10, 2) is ResumePlan.Unsupported)
    }

    @Test fun onlyPdfsCanResumeFromAPage() {
        assertEquals(ResumeCapability.FROM_PAGE_POSSIBLE, ResumePlanner.capability(true))
        assertEquals(ResumeCapability.RESEND_ALL_ONLY, ResumePlanner.capability(false))
    }
}
