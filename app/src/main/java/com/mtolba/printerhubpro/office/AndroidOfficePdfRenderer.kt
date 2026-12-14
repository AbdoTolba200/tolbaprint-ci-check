package com.mtolba.printerhubpro.office

import android.graphics.Typeface
import java.io.File

/** The caller chooses the app's PDF typeface; this adapter does not own context or transport. */
internal class AndroidOfficePdfRenderer(private val typeface: Typeface) : OfficePdfPreparation.Renderer {
    override fun docx(document: DocxDocument, output: File): OfficePdfPreparation.Rendered =
        OfficePdfPainter.paintDocx(document, output, typeface).let {
            OfficePdfPreparation.Rendered(it.pages, it.notes)
        }

    override fun xlsx(workbook: XlsxWorkbook, output: File): OfficePdfPreparation.Rendered =
        OfficePdfPainter.paintXlsx(workbook, output, typeface).let {
            OfficePdfPreparation.Rendered(it.pages, it.notes)
        }
}
