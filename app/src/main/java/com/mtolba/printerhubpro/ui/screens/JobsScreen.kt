package com.mtolba.printerhubpro.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.R
import com.mtolba.printerhubpro.core.JobTrackingEngine
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.ui.components.ActionTileRow
import com.mtolba.printerhubpro.ui.components.DashboardHero
import com.mtolba.printerhubpro.ui.components.JobCard
import com.mtolba.printerhubpro.ui.components.MetricCard
import com.mtolba.printerhubpro.ui.components.SectionCard
import com.mtolba.printerhubpro.ui.components.StateBox
import kotlinx.coroutines.delay

@Composable
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
fun JobsScreen(
    jobs: List<PrintJob>,
    expertMode: Boolean,
    onDeleteJob: (String) -> Unit,
    onClearJobs: () -> Unit,
    onExportCsv: () -> Unit,
    onExportJson: () -> Unit,
    onExportHtml: () -> Unit
) {
    val query = remember { mutableStateOf("") }
    val statusFilter = remember { mutableStateOf("ALL") }
    val liveEventsState = remember { mutableStateOf(JobTrackingEngine.snapshotAll()) }

    LaunchedEffect(Unit) {
        while (true) {
            liveEventsState.value = JobTrackingEngine.snapshotAll()
            delay(800)
        }
    }

    val liveByTrace = liveEventsState.value.associateBy { it.traceId }
    val todayCount = jobs.count { System.currentTimeMillis() - it.createdAt < 24L * 60L * 60L * 1000L }
    val successRatio = if (jobs.isEmpty()) 0 else (jobs.count { it.status == "SUCCESS" } * 100 / jobs.size)
    val mostUsedPrinter = jobs.groupingBy { it.printerName }.eachCount().maxByOrNull { it.value }?.key ?: "-"
    val activeFailures = jobs.count { it.status == "FAILED" }

    val jobsWithLive = jobs.map { job ->
        val live = liveByTrace[job.traceId] ?: return@map job
        val mappedStatus = if (live.state.name == "COMPLETED") "SUCCESS" else live.state.name
        job.copy(
            status = mappedStatus,
            lifecycleState = live.state.name,
            progressPercent = live.progressPercent,
            truthfulEstimate = live.truthfulEstimate,
            statusSource = live.statusSource,
            message = live.message,
            submittedAt = if (job.submittedAt > 0L) job.submittedAt else live.updatedAt
        )
    }
    val filtered = jobsWithLive.filter {
        val q = query.value.trim()
        val textOk = q.isBlank() || listOf(
            it.documentName,
            it.printerName,
            it.printerIp,
            it.protocolUsed,
            it.status,
            it.message,
            it.presetName,
            it.targetGroup,
            it.pageRange
        ).any { field -> field.contains(q, true) }
        val statusOk = statusFilter.value == "ALL" || it.status == statusFilter.value
        textOk && statusOk
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.verticalScroll(rememberScrollState())
    ) {
        DashboardHero(
            eyebrow = stringResource(R.string.nav_jobs),
            title = stringResource(R.string.jobs_title),
            subtitle = stringResource(R.string.jobs_timeline_subtitle),
            metrics = listOf(
                stringResource(R.string.home_metric_today_jobs) to todayCount.toString(),
                stringResource(R.string.home_metric_success_rate) to "$successRatio%",
                "مباشر" to liveEventsState.value.size.toString(),
                stringResource(R.string.home_metric_failed_jobs) to activeFailures.toString()
            )
        )

        SectionCard(stringResource(R.string.common_search_and_filter), stringResource(R.string.jobs_search_hint)) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                OutlinedTextField(
                    value = query.value,
                    onValueChange = { query.value = it },
                    label = { Text(stringResource(R.string.common_search)) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    listOf(
                        "ALL" to stringResource(R.string.common_all),
                        "SUCCESS" to stringResource(R.string.job_status_success),
                        "FAILED" to stringResource(R.string.job_status_failed),
                        "PENDING" to stringResource(R.string.job_status_pending),
                        "PRINTING" to "جارٍ الطباعة",
                        "SPOOLING" to "جارٍ التجهيز"
                    ).forEach { (value, label) ->
                        FilterChip(
                            selected = statusFilter.value == value,
                            onClick = { statusFilter.value = value },
                            label = { Text(label) },
                            shape = androidx.compose.foundation.shape.CircleShape
                        )
                    }
                }
            }
        }

        SectionCard("التتبع المباشر", "حالة حية من انتقالات الانتظار والإرسال والتجهيز والطباعة.") {
            val liveEvents = liveEventsState.value
            if (liveEvents.isEmpty()) {
                StateBox("لا توجد أحداث نشطة", "ابدأ مهمة طباعة لرؤية تحديثات التتبع المباشر.")
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    liveEvents.take(10).forEach { event ->
                        val progress = if (event.progressPercent >= 0) "${event.progressPercent}%" else "--"
                        val sourceLabel = event.statusSource.toArabicStatusSource()
                        Text(
                            text = "${event.state.toArabicLabel()} | $progress | $sourceLabel",
                            style = MaterialTheme.typography.labelLarge
                        )
                        Text(
                            text = "${event.traceId} - ${event.message}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricCard(
                modifier = Modifier.weight(1f),
                title = stringResource(R.string.jobs_most_used_printer),
                value = mostUsedPrinter,
                icon = Icons.Rounded.Print
            )
            MetricCard(
                modifier = Modifier.weight(1f),
                title = stringResource(R.string.jobs_results_count),
                value = filtered.size.toString(),
                icon = Icons.AutoMirrored.Rounded.ViewList
            )
        }

        SectionCard(stringResource(R.string.jobs_export_and_manage), stringResource(R.string.jobs_export_subtitle)) {
            ActionTileRow(
                items = listOf(
                    Triple(null, "CSV", stringResource(R.string.jobs_export_csv_note)),
                    Triple(null, "JSON", stringResource(R.string.jobs_export_json_note)),
                    Triple(null, "HTML", stringResource(R.string.jobs_export_html_note)),
                    Triple(null, "مسح", stringResource(R.string.jobs_clear_history_note))
                ),
                titles = listOf(
                    stringResource(R.string.jobs_export_csv),
                    stringResource(R.string.jobs_export_json),
                    stringResource(R.string.jobs_export_html),
                    stringResource(R.string.jobs_clear_history)
                ),
                onClick = { index ->
                    when (index) {
                        0 -> onExportCsv()
                        1 -> onExportJson()
                        2 -> onExportHtml()
                        3 -> onClearJobs()
                    }
                }
            )
        }

        SectionCard(stringResource(R.string.jobs_recent_activity), stringResource(R.string.jobs_recent_activity_subtitle)) {
            if (filtered.isEmpty()) {
                StateBox(stringResource(R.string.jobs_no_matches_title), stringResource(R.string.jobs_no_matches_body))
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    filtered.forEach { job ->
                        JobCard(job = job, onClick = { onDeleteJob(job.id) })
                    }
                }
            }
        }
    }
}

private fun com.mtolba.printerhubpro.model.JobStatus.toArabicLabel(): String = when (name) {
    "QUEUED" -> "في الانتظار"
    "SUBMITTED" -> "تم الإرسال"
    "SPOOLING" -> "جارٍ التجهيز"
    "PRINTING" -> "جارٍ الطباعة"
    "COMPLETED" -> "مكتملة"
    "FAILED" -> "فشلت"
    // 50.9: a job the user cancelled inside the hold window is not "unknown". It is the one status the
    // user chose, and the log has to say so in their words.
    "CANCELED" -> "ملغاة"
    else -> "غير معروف"
}

private fun String.toArabicStatusSource(): String = when (trim().lowercase()) {
    "framework", "android_framework" -> "إطار أندرويد"
    "direct", "backend", "direct_backend" -> "المسار المباشر"
    "ui", "user" -> "واجهة المستخدم"
    "app" -> "التطبيق"
    else -> this
}
