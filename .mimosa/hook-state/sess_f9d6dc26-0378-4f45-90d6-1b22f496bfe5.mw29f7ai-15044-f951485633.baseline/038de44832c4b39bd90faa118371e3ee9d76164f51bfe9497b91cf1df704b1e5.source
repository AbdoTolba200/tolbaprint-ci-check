package com.mtolba.printerhubpro.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.ui.components.PrinterCardSimple

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChoosePrinterScreen(
    printers: List<PrinterDevice>,
    selectedPrinter: PrinterDevice?,
    onSelectPrinter: (PrinterDevice) -> Unit,
    onNavigateNext: () -> Unit,
    onBack: () -> Unit,
    onNavigateScan: () -> Unit
) {
    val realPrinters = printers.filter { it.category != "Notice" }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("اختر طابعة") },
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
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (realPrinters.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        modifier = Modifier.size(64.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "لا توجد طابعات متاحة",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "قم بالبحث عن طابعات في شبكتك للمتابعة",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(24.dp))
                    Button(onClick = onNavigateScan) {
                        Text("البحث عن طابعات")
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(realPrinters) { printer ->
                        PrinterCardSimple(
                            printer = printer,
                            selected = selectedPrinter?.id == printer.id,
                            onClick = {
                                onSelectPrinter(printer)
                                onNavigateNext()
                            },
                            onDetails = null
                        )
                    }
                }
            }
        }
    }
}
