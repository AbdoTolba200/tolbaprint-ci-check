package com.mtolba.printerhubpro.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.ui.components.InfoLine
import com.mtolba.printerhubpro.ui.components.SectionCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrinterDetailsScreen(
    printer: PrinterDevice?,
    onSetDefault: (String) -> Unit,
    onDeletePrinter: (String) -> Unit,
    onSavePrinter: (PrinterDevice) -> Unit,
    onBack: () -> Unit
) {
    if (printer == null) {
        // Fallback if accessed without selected printer
        LaunchedEffect(Unit) { onBack() }
        return
    }

    var showEditDialog by remember { mutableStateOf(false) }
    var editName by remember { mutableStateOf(printer.customName.ifBlank { printer.name }) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("تفاصيل الطابعة") },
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
                title = printer.customName.ifBlank { printer.name },
                subtitle = printer.ip,
                icon = Icons.Rounded.Print
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    InfoLine("الاسم الأساسي", printer.name)
                    InfoLine("العلامة التجارية", printer.brandHint.ifBlank { "غير معروف" })
                    InfoLine("الموديل", printer.modelHint.ifBlank { "غير معروف" })
                    InfoLine(
                        "نقطة الاتصال",
                        if (printer.endpointPort > 0) "${printer.endpointHost}:${printer.endpointPort}"
                        else printer.endpointHost
                    )
                    
                    if (printer.isDefault) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "هذه الطابعة معينة كافتراضية",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            SectionCard(
                title = "إدارة الطابعة",
                subtitle = "الإعدادات والخيارات",
                icon = Icons.Rounded.Edit
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { showEditDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Text("تعديل الاسم")
                    }
                    
                    if (!printer.isDefault) {
                        FilledTonalButton(
                            onClick = { onSetDefault(printer.id) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Text("تعيين كافتراضية")
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            onDeletePrinter(printer.id)
                            onBack()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("حذف الطابعة")
                    }
                }
            }
        }
    }

    if (showEditDialog) {
        AlertDialog(
            onDismissRequest = { showEditDialog = false },
            title = { Text("تعديل اسم الطابعة") },
            text = {
                OutlinedTextField(
                    value = editName,
                    onValueChange = { editName = it },
                    label = { Text("الاسم") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onSavePrinter(printer.copy(customName = editName.trim()))
                    showEditDialog = false
                }) {
                    Text("حفظ")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditDialog = false }) {
                    Text("إلغاء")
                }
            }
        )
    }
}
