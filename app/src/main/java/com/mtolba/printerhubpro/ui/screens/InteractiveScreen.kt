package com.mtolba.printerhubpro.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.res.stringResource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.ai.AiAvailabilitySnapshot
import com.mtolba.printerhubpro.ai.AiChatMessage
import com.mtolba.printerhubpro.ai.AiChatResponse
import com.mtolba.printerhubpro.ai.AiExplainResponse
import com.mtolba.printerhubpro.ai.SmartAdvisor
import com.mtolba.printerhubpro.ai.SmartInsight
import com.mtolba.printerhubpro.ai.InsightSeverity
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.onlineState
import com.mtolba.printerhubpro.ui.components.GoogleCard
import com.mtolba.printerhubpro.ui.components.ModernInkGauge
import com.mtolba.printerhubpro.ui.components.MetricPill
import com.mtolba.printerhubpro.ui.components.StateBox
import com.mtolba.printerhubpro.ui.components.StatusChip
import com.mtolba.printerhubpro.ui.components.parseInkLevels

@Composable
fun InteractiveScreen(
    printers: List<PrinterDevice>,
    jobs: List<PrintJob>,
    selectedPrinter: PrinterDevice?,
    expertMode: Boolean,
    aiAvailability: AiAvailabilitySnapshot?,
    aiResponse: AiExplainResponse?,
    aiLoading: Boolean,
    chatHistory: List<AiChatMessage>,
    lastChatResponse: AiChatResponse?,
    chatLoading: Boolean,
    onSelectPrinter: (PrinterDevice) -> Unit,
    onRequestAiHelp: (PrinterDevice) -> Unit,
    onSendChat: (String) -> Unit
) {
    val fleetInsights = remember(printers, jobs) { SmartAdvisor.fleet(printers, jobs) }
    val printerInsights = remember(selectedPrinter) { SmartAdvisor.printer(selectedPrinter) }
    val readinessScore = remember(selectedPrinter) { SmartAdvisor.readinessScore(selectedPrinter) }
    val expandedPicker = remember { mutableStateOf(false) }
    var chatInput by remember(selectedPrinter?.id) { mutableStateOf("") }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            GoogleCard(
                title = "المركز التفاعلي",
                subtitle = "مراقبة حية، إرشاد تشخيصي، وشات ذكي اختياري داخل حدود التطبيق.",
                icon = Icons.Rounded.Analytics
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricPill("الطابعات", printers.size.toString())
                    MetricPill("المهام", jobs.size.toString())
                    MetricPill("متصلة", printers.count { it.onlineState() == PrinterOnlineState.ONLINE }.toString())
                }
            }
        }

        item {
            GoogleCard(
                title = "جاهزية الطابعة",
                subtitle = selectedPrinter?.customName?.ifBlank { selectedPrinter.name } ?: "لم يتم اختيار طابعة",
                icon = Icons.Rounded.MonitorHeart
            ) {
                Text(
                    text = if (readinessScore >= 0) "الجاهزية: $readinessScore%" else "الجاهزية: غير معروف",
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = when {
                        readinessScore < 0 -> MaterialTheme.colorScheme.outline
                        readinessScore >= 80 -> MaterialTheme.colorScheme.primary
                        readinessScore >= 50 -> Color(0xFFE6AC00)
                        else -> MaterialTheme.colorScheme.error
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = { expandedPicker.value = !expandedPicker.value },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                ) {
                    Text(if (expandedPicker.value) "إخفاء الطابعات" else "تبديل الطابعة")
                }
                if (expandedPicker.value) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 10.dp)) {
                        printers.forEach { printer ->
                            Surface(
                                onClick = {
                                    onSelectPrinter(printer)
                                    expandedPicker.value = false
                                },
                                shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                                color = if (selectedPrinter?.id == printer.id) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(printer.customName.ifBlank { printer.name })
                                    StatusChip(printer.status, active = printer.onlineState() == PrinterOnlineState.ONLINE)
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            GoogleCard(
                title = "رؤى الأسطول",
                subtitle = "تحليل محلي حتمي على الجهاز.",
                icon = Icons.Rounded.Warning
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    fleetInsights.forEach { insight ->
                        InsightLine(insight)
                    }
                }
            }
        }

        if (selectedPrinter != null) {
            item {
                GoogleCard(
                    title = "رؤى الطابعة",
                    subtitle = "تحليل مركز للطابعة المختارة.",
                    icon = Icons.Rounded.CheckCircle
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        printerInsights.forEach { insight ->
                            InsightLine(insight)
                        }
                    }
                }
            }

            item {
                GoogleCard(
                    title = "ملخص المستلزمات",
                    subtitle = "حالات مشتقة من البروتوكول اعتمادًا على بيانات الخلفية.",
                    icon = Icons.Rounded.CheckCircle
                ) {
                    val levels = remember(selectedPrinter.inkLevelsJson) { parseInkLevels(selectedPrinter.inkLevelsJson) }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        ModernInkGauge("K", levels.k, Color.Black)
                        ModernInkGauge("C", levels.c, Color(0xFF00B8D4))
                        ModernInkGauge("M", levels.m, Color(0xFFD500F9))
                        ModernInkGauge("Y", levels.y, Color(0xFFFFEA00))
                    }
                    StateBox(
                        title = "الحالات المؤكدة",
                        message = buildString {
                            appendLine("إمكانية الوصول: ${selectedPrinter.reachabilityTruth}")
                            appendLine("الاتصال: ${selectedPrinter.onlineTruth}")
                            appendLine("المستلزمات: ${selectedPrinter.consumablesTruth}")
                            appendLine("الدرج: ${selectedPrinter.trayTruth}")
                            appendLine("الورق: ${selectedPrinter.paperTruth}")
                            append("الخطأ: ${selectedPrinter.errorTruth}")
                        }
                    )
                }
            }

            item {
                GoogleCard(
                    title = "شرح الذكاء الاصطناعي (اختياري)",
                    subtitle = "طبقة استشارية فقط. الحقيقة تبقى مشتقة من البروتوكولات.",
                    icon = Icons.Rounded.SmartToy
                ) {
                    if (aiAvailability == null) {
                        StateBox("حالة الذكاء الاصطناعي", "لم يتم التحقق من التوفر بعد.")
                    } else {
                        StateBox(
                            "توفر الذكاء الاصطناعي",
                            buildString {
                                appendLine("مفعّل: ${aiAvailability.enabled}")
                                appendLine("المزوّد: ${aiAvailability.providerId}")
                                appendLine("متاح: ${aiAvailability.available}")
                                appendLine("سليم: ${aiAvailability.healthy}")
                                append("السبب: ${aiAvailability.reason}")
                            }
                        )
                    }

                    val aiReady = aiAvailability?.available == true && aiAvailability.enabled
                    OutlinedButton(
                        onClick = { onRequestAiHelp(selectedPrinter) },
                        enabled = aiReady && !aiLoading,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (aiLoading) {
                            CircularProgressIndicator(modifier = Modifier.height(18.dp))
                        } else {
                            Text("إنشاء شرح بالذكاء الاصطناعي")
                        }
                    }

                    if (aiResponse != null) {
                        StateBox("الملخص", aiResponse.summary)
                        if (aiResponse.confirmedFacts.isNotEmpty()) {
                            StateBox(
                                "حقائق مؤكدة",
                                aiResponse.confirmedFacts.joinToString("\n") { "- ${it.key}: ${it.value} (${it.source})" }
                            )
                        }
                        if (aiResponse.inferredPossibilities.isNotEmpty()) {
                            StateBox(
                                "احتمالات مستنتجة",
                                aiResponse.inferredPossibilities.joinToString("\n") { "- ${it.key}: ${it.value} (${it.source})" }
                            )
                        }
                        if (aiResponse.unknowns.isNotEmpty()) {
                            StateBox("نقاط غير معروفة", aiResponse.unknowns.joinToString("\n") { "- $it" })
                        }
                        if (aiResponse.recommendations.isNotEmpty()) {
                            StateBox("التوصيات", aiResponse.recommendations.joinToString("\n") { "- $it" })
                        }
                        StateBox("تنبيه", aiResponse.caution)
                    }
                }
            }

            item {
                GoogleCard(
                    title = "شات TolbaPrint الذكي",
                    subtitle = "شات مقيد بحدود التطبيق والطابعة المختارة فقط.",
                    icon = Icons.Rounded.SmartToy
                ) {
                    val aiReady = aiAvailability?.available == true && aiAvailability.enabled
                    StateBox(
                        title = "حدود الشات",
                        message = "يمكنك سؤاله عن التشخيص، البروتوكول الأنسب، سبب فشل الطباعة، خطوات الفحص، أو استخدام خدمة الويب المحلية. لن يجيب خارج نطاق TolbaPrint."
                    )
                    OutlinedTextField(
                        value = chatInput,
                        onValueChange = { chatInput = it },
                        label = { Text("اكتب سؤالك عن هذه الطابعة أو عن TolbaPrint") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = {
                            val msg = chatInput.trim()
                            if (msg.isNotBlank()) {
                                onSendChat(msg)
                                chatInput = ""
                            }
                        },
                        enabled = aiReady && !chatLoading && chatInput.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (chatLoading) {
                            CircularProgressIndicator(modifier = Modifier.height(18.dp))
                        } else {
                            androidx.compose.material3.Icon(Icons.Rounded.Send, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("إرسال")
                        }
                    }
                    if (!aiReady) {
                        Text(
                            text = "فعّل مزوّد AI وجهّز المفتاح من الإعدادات أولًا لاستخدام الشات.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (chatHistory.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            chatHistory.takeLast(8).forEach { turn ->
                                Surface(
                                    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                                    color = if (turn.role == "assistant") MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant
                                ) {
                                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                                        Text(
                                            text = if (turn.role == "assistant") "المساعد" else "أنت",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(turn.text, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            }
                        }
                    }
                    lastChatResponse?.let { response ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "آخر رد من ${response.providerId} • ${response.latencyMs} ms",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (selectedPrinter == null && printers.isNotEmpty()) {
            item {
                Box(modifier = Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                    Text("اختر طابعة لفتح التشخيصات التفاعلية ومساعدة الذكاء الاصطناعي.")
                }
            }
        }
    }
}

@Composable
private fun InsightLine(insight: SmartInsight) {
    val color = when (insight.severity) {
        InsightSeverity.CRITICAL -> Color(0xFFD32F2F)
        InsightSeverity.WARNING -> Color(0xFFFFA000)
        InsightSeverity.INFO -> Color(0xFF1976D2)
        InsightSeverity.SUCCESS -> Color(0xFF388E3C)
    }
    Surface(
        color = color.copy(alpha = 0.12f),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Text(stringResource(insight.titleRes), fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(4.dp))
            Text(stringResource(insight.messageRes, *insight.messageArgs.toTypedArray()), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
