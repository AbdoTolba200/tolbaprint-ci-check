package com.mtolba.printerhubpro.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.ui.components.SectionCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpSupportScreen(
    onOpenDiscovery: () -> Unit,
    onOpenPrintSetup: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenWebService: () -> Unit,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("المساعدة والدعم") },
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
                title = "الأسئلة الشائعة",
                subtitle = "حلول سريعة للمشاكل المعروفة",
                icon = Icons.Rounded.Help
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    FaqItem(
                        question = "لماذا لا تظهر طابعتي؟",
                        answer = "تأكد من اتصال الهاتف والطابعة بنفس شبكة الواي فاي. إذا استمرت المشكلة، جرب استخدام البحث المتقدم."
                    )
                    FaqItem(
                        question = "فشلت عملية الطباعة، ماذا أفعل؟",
                        answer = "تحقق من مستوى الورق والحبر. يمكنك أيضاً استخدام أدوات التشخيص لفحص اتصال الطابعة."
                    )
                    FaqItem(
                        question = "هل يمكنني الطباعة من خارج المنزل؟",
                        answer = "التطبيق مصمم للعمل بشكل أساسي على الشبكة المحلية (Local Network) لضمان السرعة والأمان."
                    )
                }
            }

            SectionCard(
                title = "أدوات سريعة",
                subtitle = "الوصول المباشر للميزات",
                icon = Icons.Rounded.Build
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onOpenDiscovery, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.Search, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("البحث عن طابعات")
                    }
                    Button(onClick = onOpenDiagnostics, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.HealthAndSafety, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("التشخيص والصيانة")
                    }
                    Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.Settings, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("الإعدادات العامة")
                    }
                }
            }
        }
    }
}

@Composable
private fun FaqItem(question: String, answer: String) {
    Column {
        Text(
            text = question,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = answer,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
