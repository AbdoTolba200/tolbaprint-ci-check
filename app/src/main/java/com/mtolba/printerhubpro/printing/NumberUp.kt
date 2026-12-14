package com.mtolba.printerhubpro.printing

/**
 * Row 8.39: the number-up value a job carries when the app has already laid the grid on the page.
 *
 * Two impositions of one request is the defect this guards. When the app draws four slides onto one sheet, the
 * sheet already holds four slides; a job that also says number-up 4 asks the printer to put four of those sheets
 * on one page, and the person gets sixteen quarter-size slides. So a pre-imposed job goes out as 1.
 *
 * 1 and "no attribute" are not the same instruction. An absent attribute means "printer default", and a printer
 * whose default is 2-up imposes the second grid itself; only an explicit 1 says "one of these pages per side".
 * That is why [forWire] answers 1 rather than null when the app imposed the grid, even for a job that never named
 * a count.
 *
 * This is 6.19's attribute, not a second one: that row's wire witness already proves the value reaches the job, so
 * the only thing new here is which value the deck path sets, and that is what its test drives.
 */
object NumberUp {

    /**
     * [pagesPerSheet] as the job carries it: 1 when the app imposed the grid, otherwise unchanged - including
     * null, which stays "the person asked for nothing and the printer decides".
     */
    fun forWire(pagesPerSheet: Int?, preImposed: Boolean): Int? =
        if (preImposed) 1 else pagesPerSheet
}
