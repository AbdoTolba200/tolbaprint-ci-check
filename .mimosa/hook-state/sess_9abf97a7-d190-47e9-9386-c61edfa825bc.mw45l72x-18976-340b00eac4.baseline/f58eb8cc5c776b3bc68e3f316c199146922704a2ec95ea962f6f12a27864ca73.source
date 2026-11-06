package com.mtolba.printerhubpro.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.core.web.LocalWebServiceBackend
import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.ui.components.DashboardHero
import com.mtolba.printerhubpro.ui.components.GoogleCard
import com.mtolba.printerhubpro.ui.components.StateBox

@Composable
fun WebServiceScreen(
    settings: AppSettings,
    runtimeState: LocalWebServiceBackend.RuntimeState,
    webConsoleHintUrl: String,
    onSaveSettings: (AppSettings) -> Unit,
    onOpenConsole: (String) -> Unit,
    onOpenSettings: () -> Unit
) {
    val enabled = remember(settings.localWebServiceEnabled) { mutableStateOf(settings.localWebServiceEnabled) }
    val requirePairing = remember(settings.localWebServicePairingRequired) { mutableStateOf(settings.localWebServicePairingRequired) }
    val port = remember(settings.localWebServicePort) { mutableStateOf(settings.localWebServicePort.toString()) }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.verticalScroll(rememberScrollState())
    ) {
        DashboardHero(
            eyebrow = "خدمة الويب",
            title = "خدمة الويب المحلية",
            subtitle = "التحكم الفعلي في تشغيل الخدمة المحلية وإعدادات الوصول والأمان.",
            metrics = listOf(
                "الحالة" to if (runtimeState.running) "تعمل" else "متوقفة",
                "المنفذ" to runtimeState.port.toString(),
                "الجلسات" to runtimeState.activeSessions.toString()
            )
        )

        GoogleCard(
            title = "التحكم في الخدمة",
            subtitle = "أي تعديل هنا يُحفظ فعليًا في إعدادات التطبيق ويعيد تهيئة الخدمة.",
            icon = Icons.Rounded.Router
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("تفعيل خدمة الويب المحلية")
                Switch(checked = enabled.value, onCheckedChange = { enabled.value = it })
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("طلب اقتران قبل الوصول")
                Switch(checked = requirePairing.value, onCheckedChange = { requirePairing.value = it })
            }
            OutlinedTextField(
                value = port.value,
                onValueChange = { port.value = it },
                label = { Text("المنفذ") },
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    onSaveSettings(
                        settings.copy(
                            localWebServiceEnabled = enabled.value,
                            localWebServicePairingRequired = requirePairing.value,
                            localWebServicePort = port.value.toIntOrNull()?.coerceIn(1025, 65535) ?: 18737
                        )
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Text("حفظ وتشغيل الإعدادات")
            }
        }

        GoogleCard(
            title = "وضع التشغيل الحالي",
            subtitle = "قراءة مباشرة من Runtime الفعلي لخدمة الويب.",
            icon = Icons.Rounded.OpenInBrowser
        ) {
            StateBox(
                title = "حالة الخدمة",
                message = buildString {
                    appendLine("تعمل: ${runtimeState.running}")
                    appendLine("مفعلة: ${runtimeState.enabled}")
                    appendLine("المضيف: ${runtimeState.host}")
                    appendLine("المنفذ: ${runtimeState.port}")
                    appendLine("الجلسات النشطة: ${runtimeState.activeSessions}")
                    if (runtimeState.pairingCode.isNotBlank()) {
                        appendLine("رمز الاقتران: ${runtimeState.pairingCode}")
                    }
                    if (runtimeState.lastError.isNotBlank()) {
                        append("آخر خطأ: ${runtimeState.lastError}")
                    }
                }
            )
            Button(onClick = { onOpenConsole(webConsoleHintUrl) }, modifier = Modifier.fillMaxWidth()) {
                Text("فتح رابط التحكم المحلي")
            }
            Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                Text("فتح الإعدادات العامة")
            }
            Text(
                text = "يمكنك فتح الرابط من أي جهاز على نفس الشبكة لإرسال ملفات للطباعة.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
