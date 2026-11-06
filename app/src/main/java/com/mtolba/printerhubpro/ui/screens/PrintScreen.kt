package com.mtolba.printerhubpro.ui.screens

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Scanner
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.ui.components.DashboardHero
import com.mtolba.printerhubpro.ui.components.GoogleCard
import com.mtolba.printerhubpro.ui.components.InfoLine
import com.mtolba.printerhubpro.ui.components.PrinterCard
import com.mtolba.printerhubpro.ui.components.StateBox

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrintScreen(
    printers: List<PrinterDevice>,
    selectedPrinter: PrinterDevice?,
    settings: AppSettings,
    sharedUris: List<Uri>,
    expertMode: Boolean,
    onSelectPrinter: (PrinterDevice) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onOpenPrinterDetails: (PrinterDevice) -> Unit,
    onPickPdf: () -> Unit,
    onPickImage: () -> Unit,
    onPickFiles: () -> Unit,
    onOpenPrintSetup: () -> Unit,
    onQuickPrint: (String) -> Unit,
    onPrintTestPage: (PrinterDevice) -> Unit,
    onReprintLast: () -> Unit
) {
    val printerMenu = remember { mutableStateOf(false) }
    val quickText = remember(settings.quickTextTemplate) { mutableStateOf(settings.quickTextTemplate) }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.verticalScroll(rememberScrollState())
    ) {
        DashboardHero(
            eyebrow = "الطباعة",
            title = "مركز أوامر الطباعة",
            subtitle = "اختر طابعة وملفًا ثم انتقل إلى مسار الإعداد الموحد.",
            metrics = listOf(
                "الطابعات" to printers.size.toString(),
                "الملفات" to sharedUris.size.toString(),
                "الإعداد" to "موحد"
            )
        )

        GoogleCard(title = "الطابعة", subtitle = "شاشة الإعداد تستخدم الحقيقة الفعلية لقدرات هذه الطابعة من الخلفية.", icon = Icons.Rounded.Print) {
            ExposedDropdownMenuBox(
                expanded = printerMenu.value,
                onExpandedChange = { printerMenu.value = !printerMenu.value }
            ) {
                OutlinedTextField(
                    value = selectedPrinter?.customName?.ifBlank { selectedPrinter.name } ?: "اختر طابعة",
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("الطابعة المستهدفة") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = printerMenu.value) },
                    modifier = Modifier.menuAnchor().fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                )
                DropdownMenu(expanded = printerMenu.value, onDismissRequest = { printerMenu.value = false }) {
                    printers.filter { it.category != "Notice" }.forEach { printer ->
                        DropdownMenuItem(
                            text = { Text(printer.customName.ifBlank { printer.name }) },
                            onClick = {
                                onSelectPrinter(printer)
                                printerMenu.value = false
                            }
                        )
                    }
                }
            }

            selectedPrinter?.let {
                Spacer(modifier = Modifier.height(10.dp))
                PrinterCard(
                    printer = it,
                    selected = true,
                    isFavorite = it.isFavorite,
                    expertMode = expertMode,
                    onClick = { onOpenPrinterDetails(it) },
                    onToggleFavorite = { onToggleFavorite(it.id) }
                )
                InfoLine("حقيقة القدرات", it.capabilityTruth)
                InfoLine("نقطة الاتصال", listOf(it.endpointHost.ifBlank { it.ip }, it.endpointPort.takeIf { port -> port > 0 }?.toString()).filterNotNull().joinToString(":"))
            } ?: StateBox("لا توجد طابعة مختارة", "اختر طابعة مكتشفة قبل فتح شاشة الإعداد.")
        }

        GoogleCard(title = "المستند", subtitle = "المعاينة واختيار الصفحات متاحان داخل مسار الإعداد الموحد.", icon = Icons.Rounded.Description) {
            if (sharedUris.isEmpty()) {
                StateBox("لا يوجد مستند محدد", "اختر PDF أو صورة أو ملفًا للمتابعة.")
            } else {
                StateBox(
                    "المستندات المختارة",
                    sharedUris.joinToString("\n") { uri -> "- ${uri.lastPathSegment ?: uri.toString()}" }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                FilledTonalButton(onClick = onPickPdf, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp)) {
                    Text("PDF")
                }
                FilledTonalButton(onClick = onPickImage, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp)) {
                    Text("صورة")
                }
                FilledTonalButton(onClick = onPickFiles, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp)) {
                    Text("ملفات")
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = onOpenPrintSetup,
                enabled = selectedPrinter != null && sharedUris.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text("فتح إعداد الطباعة")
            }
        }

        GoogleCard(title = "إجراءات سريعة", subtitle = "تعمل هذه الإجراءات عبر خدمات الطباعة الخلفية دون خيارات محلية.", icon = Icons.Rounded.Scanner) {
            OutlinedTextField(
                value = quickText.value,
                onValueChange = { quickText.value = it },
                label = { Text("نص الطباعة السريعة") },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                FilledTonalButton(
                    onClick = { onQuickPrint(quickText.value) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("طباعة سريعة")
                }
                FilledTonalButton(
                    onClick = { selectedPrinter?.let(onPrintTestPage) },
                    enabled = selectedPrinter != null,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("صفحة اختبار")
                }
            }
            FilledTonalButton(
                onClick = onReprintLast,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text("إعادة طباعة آخر مهمة")
            }
            Text(
                text = "عدد النسخ والأدراج والوجهان والألوان ونطاق الصفحات والمعاينة والبروتوكول تُضبط من مكان واحد.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
