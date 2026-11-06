package com.mtolba.printerhubpro.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.ui.components.SectionCard

@Composable
fun MoreScreen(
    onOpenHistory: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenWebService: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHelp: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenAlerts: () -> Unit,
    onOpenWelcome: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)) {
            Text(
                text = "المزيد",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "الوصول السريع لجميع الأدوات والإعدادات",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SectionCard(
            title = "الأدوات والإدارة",
            subtitle = "إدارة المهام والتنبيهات المتقدمة",
            icon = Icons.Rounded.Build
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MenuActionRow("سجل المهام", "استعرض المهام السابقة", Icons.Rounded.History, onOpenHistory)
                MenuActionRow("التنبيهات الذكية", "التوصيات والأخطاء", Icons.Rounded.NotificationsActive, onOpenAlerts)
                MenuActionRow("التشخيص والصيانة", "فحص اتصال وقدرات الطابعات", Icons.Rounded.HealthAndSafety, onOpenDiagnostics)
                MenuActionRow("خدمة الويب المحلية", "إعدادات الخدمة", Icons.Rounded.Router, onOpenWebService)
            }
        }

        SectionCard(
            title = "الإعدادات والدعم",
            subtitle = "تخصيص التطبيق والمساعدة",
            icon = Icons.Rounded.Settings
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MenuActionRow("الإعدادات العامة", "التخصيص والخيارات", Icons.Rounded.Settings, onOpenSettings)
                MenuActionRow("المساعدة والدعم", "حلول المشاكل الشائعة", Icons.Rounded.Help, onOpenHelp)
                MenuActionRow("الترحيب والتهيئة", "شرح الأذونات", Icons.Rounded.ManageAccounts, onOpenWelcome)
                MenuActionRow("حول التطبيق", "الإصدار والمعلومات التقنية", Icons.Rounded.Info, onOpenAbout)
            }
        }
        
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun MenuActionRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
