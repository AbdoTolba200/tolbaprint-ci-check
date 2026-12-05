package com.mtolba.printerhubpro.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.R
import com.mtolba.printerhubpro.ai.SmartAdvisor
import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.transportOrProtocolLabel
import com.mtolba.printerhubpro.model.transportOrProtocolLabelAr
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.ui.components.DashboardHero
import com.mtolba.printerhubpro.ui.components.GoogleCard
import com.mtolba.printerhubpro.ui.components.StateBox

@Composable
fun AlertsScreen(
    printers: List<PrinterDevice>,
    jobs: List<PrintJob>,
    expertMode: Boolean,
    onOpenPrinters: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenPrintSetup: () -> Unit,
    onOpenDiscovery: () -> Unit
) {
    val fleetInsights = remember(printers, jobs) { SmartAdvisor.fleet(printers, jobs) }
    val failedJobs = remember(jobs) {
        jobs.filter { it.status == JobStatus.FAILED.name || it.lifecycleState == JobStatus.FAILED.name }
            .sortedByDescending { it.createdAt }
            .take(8)
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.verticalScroll(rememberScrollState())
    ) {
        DashboardHero(
            eyebrow = "التنبيهات",
            title = "التنبيهات والأخطاء الذكية",
            subtitle = "كل تنبيه هنا مبني على بيانات مهام حقيقية أو تشخيصات فعلية للطابعات.",
            metrics = listOf(
                "تنبيهات" to fleetInsights.size.toString(),
                "إخفاقات حديثة" to failedJobs.size.toString(),
                "الطابعات" to printers.size.toString()
            )
        )

        GoogleCard(
            title = "تنبيهات الأسطول",
            subtitle = "تحليل محلي مباشر من حالة الطابعات وسجل المهام.",
            icon = Icons.Rounded.Notifications
        ) {
            if (fleetInsights.isEmpty()) {
                StateBox("لا توجد تنبيهات حرجة", "الحالة الحالية مستقرة، ويمكنك بدء الطباعة بثقة.")
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    fleetInsights.take(6).forEach { insight ->
                        val body = stringResource(insight.messageRes, *insight.messageArgs.toTypedArray())
                        StateBox(stringResource(insight.titleRes), body)
                    }
                }
            }
        }

        GoogleCard(
            title = "آخر الإخفاقات",
            subtitle = "تفاصيل حقيقية من سجل المهام لمعرفة سبب الفشل المحتمل.",
            icon = Icons.Rounded.BugReport
        ) {
            if (failedJobs.isEmpty()) {
                StateBox("لا توجد مهام فاشلة", "لم تُسجل إخفاقات حديثة في سجل الطباعة.")
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    failedJobs.forEach { job ->
                        StateBox(
                            title = "${job.documentName} • ${job.printerName}",
                            message = buildString {
                                appendLine("الحالة: ${job.lifecycleState.ifBlank { job.status }}")
                                appendLine("${job.transportOrProtocolLabelAr()}: ${job.transportOrProtocolLabel()}")
                                appendLine("النطاق: ${job.pageRange}")
                                append(job.message.ifBlank { "لا توجد رسالة تفصيلية" })
                            }
                        )
                    }
                }
            }
        }

        GoogleCard(
            title = "مسارات إصلاح مباشرة",
            subtitle = "كل زر يفتح شاشة تشغيل فعلية مرتبطة بالمنطق الخلفي.",
            icon = Icons.Rounded.Router
        ) {
            Button(onClick = onOpenPrinters, modifier = Modifier.fillMaxWidth()) {
                Text("تفاصيل الطابعات")
            }
            Button(onClick = onOpenDiagnostics, modifier = Modifier.fillMaxWidth()) {
                Text("التشخيص المتقدم")
            }
            Button(onClick = onOpenPrintSetup, modifier = Modifier.fillMaxWidth()) {
                Text("إعداد الطباعة")
            }
            Button(onClick = onOpenDiscovery, modifier = Modifier.fillMaxWidth()) {
                Text("إعادة الاكتشاف")
            }
            Text(
                text = "افتح تفاصيل الطابعة لسبب الفشل، ثم جرّب المسار المقترح مباشرة.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
