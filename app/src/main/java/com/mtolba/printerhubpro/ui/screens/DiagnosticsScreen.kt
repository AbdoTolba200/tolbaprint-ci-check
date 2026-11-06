package com.mtolba.printerhubpro.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.ui.components.InfoLine
import com.mtolba.printerhubpro.ui.components.SectionCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(
    printers: List<PrinterDevice>,
    selectedPrinter: PrinterDevice?,
    onSelectPrinter: (PrinterDevice) -> Unit,
    onTestPrinter: (PrinterDevice) -> Unit,
    onPrintTestPage: (PrinterDevice) -> Unit,
    onBack: () -> Unit
) {
    val realPrinters = printers.filter { it.category != "Notice" }
    var printerMenu by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("التشخيص والصيانة") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "رجوع")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SectionCard(
                title = "اختيار الطابعة",
                subtitle = "حدد الطابعة التي تريد فحصها",
                icon = Icons.Rounded.Print
            ) {
                ExposedDropdownMenuBox(
                    expanded = printerMenu,
                    onExpandedChange = { printerMenu = !printerMenu }
                ) {
                    OutlinedTextField(
                        value = selectedPrinter?.customName?.ifBlank { selectedPrinter.name } ?: "اختر طابعة",
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("الطابعة المستهدفة") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = printerMenu) },
                        modifier = Modifier.menuAnchor().fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium
                    )
                    DropdownMenu(
                        expanded = printerMenu,
                        onDismissRequest = { printerMenu = false }
                    ) {
                        realPrinters.forEach { printer ->
                            DropdownMenuItem(
                                text = { Text(printer.customName.ifBlank { printer.name }) },
                                onClick = {
                                    onSelectPrinter(printer)
                                    printerMenu = false
                                }
                            )
                        }
                    }
                }
            }

            if (selectedPrinter != null) {
                SectionCard(
                    title = "أدوات الفحص",
                    subtitle = "تحقق من حالة الطابعة واتصالها",
                    icon = Icons.Rounded.HealthAndSafety
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { onTestPrinter(selectedPrinter) },
                            modifier = Modifier.weight(1f),
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Icon(Icons.Rounded.Wifi, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("فحص الاتصال")
                        }
                        
                        Button(
                            onClick = { onPrintTestPage(selectedPrinter) },
                            modifier = Modifier.weight(1f),
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Icon(Icons.Rounded.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("طباعة اختبار")
                        }
                    }
                }

                SectionCard(
                    title = "الحالة الحالية",
                    subtitle = "آخر تحديث لحالة الطابعة",
                    icon = Icons.Rounded.Info
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        InfoLine("IP", selectedPrinter.ip)
                        InfoLine("الحالة", selectedPrinter.healthSummary.ifBlank { "غير معروف" })
                        InfoLine("مستوى الحبر", if (selectedPrinter.inkLevelsJson.isNotBlank()) "متوفر" else "غير متاح")
                        InfoLine("البروتوكولات", selectedPrinter.connectionType.ifBlank { "غير محدد" })
                        
                        if (selectedPrinter.lastStatusDetails.isNotBlank()) {
                            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                            Text("تفاصيل فنية:", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                text = selectedPrinter.lastStatusDetails,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Text(
                        text = "الرجاء اختيار طابعة من القائمة لعرض أدوات التشخيص.",
                        modifier = Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }
}
