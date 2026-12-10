package com.mtolba.printerhubpro.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.model.AppScreen
import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.ui.components.JobCard
import com.mtolba.printerhubpro.ui.components.PrinterCardSimple
import com.mtolba.printerhubpro.ui.components.SectionCard
import java.util.Calendar

@Composable
fun HomeScreen(
    printers: List<PrinterDevice>,
    jobs: List<PrintJob>,
    settings: AppSettings,
    onNavigate: (AppScreen) -> Unit,
    /// 50.51: printing starts in the app's one print flow, which lives in the Flutter shell. The Compose
    /// screens that used to hold it are gone, so this is a door rather than a journey.
    onStartPrint: () -> Unit,
    onFavorite: (String) -> Unit,
    onOpenDefault: (PrinterDevice) -> Unit
) {
    val realPrinters = printers.filter { it.category != "Notice" }
    val defaultPrinter = realPrinters.firstOrNull { it.id == settings.lastPrinterId }
        ?: realPrinters.firstOrNull { it.isDefault }
        ?: realPrinters.firstOrNull()
        
    val recentJobs = jobs.take(3)
    
    val greeting = remember {
        when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> "صباح الخير"
            in 12..16 -> "نهارك سعيد"
            in 17..22 -> "مساء الخير"
            else -> "أهلاً بك"
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp)
    ) {
        // 1. Greeting & Quick Action
        Column(modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)) {
            Text(
                text = greeting,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "ماذا تريد أن تطبع اليوم؟",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Button(
            onClick = onStartPrint,
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
            shape = MaterialTheme.shapes.large
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(24.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("طباعة ملف جديد", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }

        // 2. Default Printer Status
        if (defaultPrinter != null) {
            SectionCard(
                title = "الطابعة الحالية",
                subtitle = "جاهزة لاستقبال الأوامر",
                icon = Icons.Rounded.Print
            ) {
                PrinterCardSimple(
                    printer = defaultPrinter,
                    onClick = { onNavigate(AppScreen.PRINTERS) },
                    onDetails = { onOpenDefault(defaultPrinter) }
                )
            }
        } else {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                onClick = { onNavigate(AppScreen.SCAN) }
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(Icons.Rounded.Print, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("لم يتم تحديد طابعة", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("انقر للبحث عن طابعات في الشبكة", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // 3. Recent Activity
        if (recentJobs.isNotEmpty()) {
            SectionCard(
                title = "النشاط الأخير",
                subtitle = "أحدث عمليات الطباعة",
                icon = Icons.Rounded.History
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    recentJobs.forEach { job ->
                        JobCard(job = job)
                    }
                    if (jobs.size > 3) {
                        TextButton(
                            onClick = { onNavigate(AppScreen.JOBS) },
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        ) {
                            Text("عرض كل المهام")
                        }
                    }
                }
            }
        }
    }
}
