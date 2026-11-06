package com.mtolba.printerhubpro.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.core.web.LocalWebServiceBackend
import com.mtolba.printerhubpro.ui.components.DashboardHero
import com.mtolba.printerhubpro.ui.components.GoogleCard
import com.mtolba.printerhubpro.ui.components.InfoLine
import com.mtolba.printerhubpro.ui.components.StateBox

@Composable
fun AboutSystemScreen(
    appVersionName: String,
    appVersionCode: Long,
    rustRuntimeStatus: String,
    webRuntimeState: LocalWebServiceBackend.RuntimeState,
    lastUpdatedText: String,
    onCopyReport: (String) -> Unit,
    onOpenDiagnostics: () -> Unit
) {
    val report = buildString {
        appendLine("TolbaPrint")
        appendLine("VersionName=$appVersionName")
        appendLine("VersionCode=$appVersionCode")
        appendLine("RustRuntime=$rustRuntimeStatus")
        appendLine("WebServiceRunning=${webRuntimeState.running}")
        appendLine("WebServicePort=${webRuntimeState.port}")
        appendLine("WebServiceSessions=${webRuntimeState.activeSessions}")
        appendLine("WebServiceError=${webRuntimeState.lastError}")
        append("LastUpdated=$lastUpdatedText")
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.verticalScroll(rememberScrollState())
    ) {
        DashboardHero(
            eyebrow = "حول",
            title = "حول التطبيق والنظام",
            subtitle = "بيانات حقيقية من حالة التطبيق الحالية والمحرك المحلي وخدمة الويب.",
            metrics = listOf(
                "الإصدار" to appVersionName,
                "Rust" to rustRuntimeStatus,
                "Web" to if (webRuntimeState.running) "Running" else "Stopped"
            )
        )

        GoogleCard(
            title = "معلومات التطبيق",
            subtitle = "نسخة التطبيق وحالة مكونات التشغيل.",
            icon = Icons.Rounded.Info
        ) {
            InfoLine("Version Name", appVersionName)
            InfoLine("Version Code", appVersionCode.toString())
            InfoLine("Rust Runtime", rustRuntimeStatus)
            InfoLine("Web Service Running", webRuntimeState.running.toString())
            InfoLine("Web Service Port", webRuntimeState.port.toString())
            InfoLine("Active Sessions", webRuntimeState.activeSessions.toString())
            InfoLine("Last Updated", lastUpdatedText)
            if (webRuntimeState.lastError.isNotBlank()) {
                StateBox("آخر خطأ خدمة الويب", webRuntimeState.lastError)
            }
        }

        GoogleCard(
            title = "تقارير النظام",
            subtitle = "نسخ تقرير حالة جاهز للمشاركة مع الدعم.",
            icon = Icons.Rounded.SystemUpdateAlt
        ) {
            StateBox("ملخص التقرير", report)
            Button(onClick = { onCopyReport(report) }, modifier = Modifier.fillMaxWidth()) {
                Text("نسخ تقرير النظام")
            }
            Button(onClick = onOpenDiagnostics, modifier = Modifier.fillMaxWidth()) {
                Text("فتح التشخيص المتقدم")
            }
            Text(
                text = "هذا التقرير مبني من حالة التشغيل الفعلية، وليس بيانات تجميلية.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
