package com.mtolba.printerhubpro.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.printing.CanonicalPrintPlan
import com.mtolba.printerhubpro.printing.PrintFlowController
import com.mtolba.printerhubpro.ui.components.InfoLine
import com.mtolba.printerhubpro.ui.components.SectionCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmPrintScreen(
    controller: PrintFlowController,
    onSubmitPrint: (CanonicalPrintPlan) -> Unit,
    onBack: () -> Unit
) {
    val state = controller.state
    val effectivePlan = remember(state) { controller.effectivePlan() }
    val request = remember(state.printer) { state.printer?.let { controller.buildCanonicalPlan() } }
    
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("تأكيد الطباعة") },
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
                    modifier = Modifier.fillMaxWidth().padding(16.dp)
                ) {
                    Button(
                        onClick = { request?.let(onSubmitPrint) },
                        enabled = request != null && !state.submission.busy,
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        shape = MaterialTheme.shapes.large
                    ) {
                        Icon(if (state.submission.busy) Icons.Rounded.CheckCircle else Icons.Rounded.Print, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (state.submission.busy) "جارٍ الإرسال..." else "إرسال إلى الطابعة",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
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
                title = "ملخص المهمة",
                subtitle = "مراجعة أخيرة قبل الطباعة",
                icon = Icons.Rounded.CheckCircle
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    InfoLine("الطابعة", state.printer?.customName?.ifBlank { state.printer.name } ?: "غير محددة")
                    InfoLine("الملف", state.documentPreview.fileNames.firstOrNull() ?: "مستند")
                    if (state.pageSelection.hasPageSelection) {
                        val pagesText = if (state.pageSelection.selectedPages.size == state.pageSelection.totalPages) {
                            "الكل (${state.pageSelection.totalPages} صفحة)"
                        } else {
                            "${state.pageSelection.selectedPages.size} من ${state.pageSelection.totalPages} (${state.pageSelection.pageRangeText})"
                        }
                        InfoLine("الصفحات", pagesText)
                    }
                    InfoLine("عدد النسخ", effectivePlan.payload.copies.toString())
                    InfoLine("وضع الألوان", effectivePlan.payload.colorMode.label)
                    InfoLine("الوجهين", effectivePlan.payload.duplexMode.label)
                    InfoLine("حجم الورق", effectivePlan.payload.paperSize.label)
                    
                    if (state.useFrameworkPath) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "ملاحظة: سيتم فتح نافذة الطباعة الخاصة بالنظام لتأكيد هذه المهمة.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    
                    state.submission.lastError?.let { error ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "آخر خطأ: $error",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}
