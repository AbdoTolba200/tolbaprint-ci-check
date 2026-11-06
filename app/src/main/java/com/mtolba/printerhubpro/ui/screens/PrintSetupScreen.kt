package com.mtolba.printerhubpro.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.printing.PrintFlowController
import com.mtolba.printerhubpro.ui.components.SectionCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrintSetupScreen(
    printers: List<PrinterDevice>,
    controller: PrintFlowController,
    expertMode: Boolean,
    onNavigateNext: () -> Unit,
    onBack: () -> Unit
) {
    val state = controller.state

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("إعدادات الطباعة") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "رجوع")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 8.dp
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    ExtendedFloatingActionButton(
                        onClick = onNavigateNext,
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        icon = { Icon(Icons.Rounded.ArrowForward, contentDescription = null) },
                        text = { Text("المراجعة النهائية") }
                    )
                }
            }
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
                title = "خيارات الطباعة",
                subtitle = "حدد الخيارات المناسبة لمستندك",
                icon = Icons.Rounded.Tune
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    // Copies
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("عدد النسخ", style = MaterialTheme.typography.titleMedium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { if (state.copies > 1) controller.setCopies((state.copies - 1).toString()) },
                                enabled = state.copies > 1
                            ) {
                                Text("-", style = MaterialTheme.typography.titleLarge)
                            }
                            Text("${state.copies}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp))
                            IconButton(
                                onClick = { controller.setCopies((state.copies + 1).toString()) }
                            ) {
                                Text("+", style = MaterialTheme.typography.titleLarge)
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    // Color Mode
                    Text("وضع الألوان", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.capabilityState.colorModes.forEach { option ->
                            FilterChip(
                                selected = option == state.colorMode,
                                onClick = { controller.setColorMode(option) },
                                label = { Text(option.label) }
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    // Duplex
                    Text("الطباعة على الوجهين", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.capabilityState.duplexModes.forEach { option ->
                            FilterChip(
                                selected = option == state.duplexMode,
                                onClick = { controller.setDuplexMode(option) },
                                label = { Text(option.label) }
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    // Paper Size
                    Text("حجم الورق", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.capabilityState.paperSizes.forEach { option ->
                            FilterChip(
                                selected = option == state.paperSize,
                                onClick = { controller.setPaperSize(option) },
                                label = { Text(option.label) }
                            )
                        }
                    }
                }
            }
            
            if (expertMode) {
                SectionCard(title = "وضع الخبراء", subtitle = "إعدادات متقدمة") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("استخدام محرك أندرويد")
                        Switch(checked = state.useFrameworkPath, onCheckedChange = { controller.setUseFramework(it) })
                    }
                }
            }
        }
    }
}
