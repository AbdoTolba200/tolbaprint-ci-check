package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.data.ReleaseScope
import com.mtolba.printerhubpro.data.ReleaseScope.Record
import com.mtolba.printerhubpro.data.ReleaseScope.Scope
import com.mtolba.printerhubpro.data.ReleaseScope.Stage
import com.mtolba.printerhubpro.data.ReleaseScope.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Row40_ReleaseScopeTest {
    private val full = mapOf(Stage.IMPLEMENT to "Foo.kt", Stage.INTEGRATE to "BarTest#a", Stage.VERIFY to "Samsung SL-M2020, firmware 1.2, ci run 123")
    private val v1 = ReleaseScope.items.filter { it.scope == Scope.V1 }

    /** The gate asks for at least one named real printer. The spec's "3 to 4" count is not the rule. */
    private val printer = listOf("Samsung SL-M2020")

    @Test fun listsAreTheSpecClausesInOrderWithNothingAddedOrMoved() {
        assertEquals(listOf(
            "الاكتشاف عبر Wi-Fi/LAN وManual IP", "تعريف الموديل", "استخراج القدرات من IPP وSNMP وDevice ID",
            "إعدادات طباعة ديناميكية", "معاينة PDF مع اختيار الصفحات", "إرسال عبر IPP وRAW", "متابعة حالة المهمة", "تشخيص أساسي"),
            v1.map { it.specText })
        assertEquals(listOf("الصورة التفاعلية للطابعة", "الأدراج والمستهلكات", "مساعد الذكاء الاصطناعي", "Presets", "الإشعارات"),
            ReleaseScope.items.filter { it.scope == Scope.V1_1 }.map { it.specText })
        assertEquals(listOf("الاستكمال متعدد الطابعات", "مركز المسح الضوئي", "تقدير التكلفة", "الطباعة السحابية"),
            ReleaseScope.items.filter { it.scope == Scope.V2 }.map { it.specText })
        assertEquals(setOf("40.3", "40.4", "40.5"), ReleaseScope.items.map { it.specRow }.toSet())
        assertEquals(ReleaseScope.items.size, ReleaseScope.items.map { it.id }.toSet().size)
    }

    @Test fun anItemIsDoneOnlyWithAllThreeStagesEvidenced() {
        val id = v1[0].id
        assertEquals(Status.DONE, ReleaseScope.report(id, listOf(Record(id, full))).status)
        for (drop in Stage.values()) {
            val r = ReleaseScope.report(id, listOf(Record(id, full - drop)))
            assertEquals(Status.IN_PROGRESS, r.status)
            assertEquals(listOf(drop), r.missing)
        }
        assertEquals(Stage.values().toList(), ReleaseScope.report(id, emptyList()).missing)
    }

    @Test fun placeholderEvidenceDoesNotCount() {
        for (bad in listOf(null, "", "  ", "todo", "TBD", "n/a", "done", "ok", "-", "abc")) assertFalse("'$bad'", ReleaseScope.isEvidence(bad))
        assertTrue(ReleaseScope.isEvidence("RowX#test"))
        val id = v1[0].id
        assertEquals(Status.IN_PROGRESS, ReleaseScope.report(id, listOf(Record(id, full + (Stage.VERIFY to "done")))).status)
    }

    @Test fun nonV1ItemsAreNeverDoneEvenWithFullEvidence() {
        for (it in ReleaseScope.items.filter { i -> i.scope != Scope.V1 }) {
            val r = ReleaseScope.report(it.id, listOf(Record(it.id, full)))
            assertEquals(Status.NOT_IN_V1, r.status)
            assertEquals(emptyList<Stage>(), r.missing)
        }
    }

    @Test fun anItemInNoListIsUndeclaredNotComplete() {
        val r = ReleaseScope.report("something.new", listOf(Record("something.new", full)))
        assertEquals(Status.UNDECLARED, r.status); assertEquals(Scope.UNDECLARED, r.scope)
    }

    @Test fun evidenceForAnotherItemDoesNotCarryOver() {
        assertEquals(Status.IN_PROGRESS, ReleaseScope.report(v1[1].id, listOf(Record(v1[0].id, full))).status)
    }

    @Test fun releaseNeedsEveryV1ItemDoneAndAtLeastOneNamedPrinter() {
        val all = v1.map { Record(it.id, full) }
        assertTrue(ReleaseScope.releaseReady(all, listOf("Samsung SL-M2020")).ready)
        assertTrue("two named printers release", ReleaseScope.releaseReady(all, listOf("A", "B")).ready)
        assertTrue("five named printers do not block", ReleaseScope.releaseReady(all, listOf("A", "B", "C", "D", "E")).ready)
        assertTrue("the same printer named twice is one printer", ReleaseScope.releaseReady(all, listOf("A", "a", " ")).ready)
        assertFalse(ReleaseScope.releaseReady(all, emptyList()).ready)
        assertFalse(ReleaseScope.releaseReady(all, listOf("   ", "")).ready)
        val one = ReleaseScope.releaseReady(all.drop(1), printer)
        assertFalse(one.ready); assertEquals(1, one.blockers.size)
    }

    @Test fun anEmptyPrinterSetIsOneBlockerNotOnePerItem() {
        val all = v1.map { Record(it.id, full) }
        assertEquals("every item is done with evidence, so the only thing missing is the printer",
            Status.DONE, ReleaseScope.report(v1[0].id, all).status)
        val none = ReleaseScope.releaseReady(all, emptyList())
        assertFalse(none.ready)
        assertEquals(1, none.blockers.size)
        assertTrue(none.blockers[0].contains("real printers"))
    }

    @Test fun thePrintersTheSpecCountsAreKeptAsTextButDoNotSetTheGate() {
        assertEquals("مثبتة على 3 إلى 4 طابعات حقيقية", ReleaseScope.V1_DEVICE_SENTENCE)
        assertEquals(1, ReleaseScope.MIN_NAMED_PRINTERS)
        val all = v1.map { Record(it.id, full) }
        assertTrue("one printer releases even though the spec counts three to four", ReleaseScope.releaseReady(all, printer).ready)
    }

    @Test fun noV1DeclaredIsNeverReady() {
        assertFalse(ReleaseScope.releaseReady(emptyList(), printer, declared = emptyList()).ready)
    }
}
