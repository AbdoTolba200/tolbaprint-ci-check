package com.mtolba.printerhubpro.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.TipsAndUpdates
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mtolba.printerhubpro.ui.components.DashboardHero
import com.mtolba.printerhubpro.ui.components.GoogleCard
import com.mtolba.printerhubpro.ui.components.StateBox

@Composable
fun WelcomeSetupScreen(
    onPrepareEnvironment: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenDiscovery: () -> Unit,
    onContinue: () -> Unit,
    onSkip: () -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.verticalScroll(rememberScrollState())
    ) {
        DashboardHero(
            eyebrow = "TolbaPrint",
            title = "مرحبًا بك في TolbaPrint",
            subtitle = "اكتشف الطابعات، افهم حالتها، واطبع بثقة عبر تشخيص حقيقي.",
            metrics = listOf(
                "التهيئة" to "جاهزة",
                "الأذونات" to "مطلوبة حسب الاستخدام",
                "الهدف" to "طباعة موثوقة"
            )
        )

        GoogleCard(
            title = "لماذا نحتاج الأذونات؟",
            subtitle = "كل إذن مرتبط مباشرة بوظيفة فعلية داخل التطبيق.",
            icon = Icons.Rounded.Lock
        ) {
            StateBox("الشبكة المحلية", "مطلوبة لاكتشاف الطابعات على نفس الشبكة وفحص المنافذ.")
            StateBox("الأجهزة القريبة / Wi-Fi", "مطلوبة لاكتشاف Wi-Fi Direct في إصدارات أندرويد الحديثة.")
            StateBox("البلوتوث", "مطلوب عند اختيار مسار اكتشاف أو طباعة بلوتوث.")
            StateBox("اختيار الملفات", "لاستيراد PDF/صور/مستندات وتحضيرها للطباعة.")
            StateBox("الإشعارات", "لمتابعة حالة المهام الطويلة أثناء الطباعة.")
        }

        GoogleCard(
            title = "خطوات سريعة للبدء",
            subtitle = "نفس المسار الذهبي داخل التطبيق: اكتشاف ← إعداد ← طباعة ← متابعة.",
            icon = Icons.Rounded.TipsAndUpdates
        ) {
            Button(onClick = onPrepareEnvironment, modifier = Modifier.fillMaxWidth()) {
                Text("تهيئة البيئة")
            }
            Button(onClick = onOpenAppSettings, modifier = Modifier.fillMaxWidth()) {
                Text("فتح إعدادات التطبيق")
            }
            FilledTonalButton(onClick = onOpenDiscovery, modifier = Modifier.fillMaxWidth()) {
                Text("الانتقال إلى شاشة الاكتشاف")
            }
            Button(onClick = onContinue, modifier = Modifier.fillMaxWidth()) {
                Text("متابعة إلى الرئيسية")
            }
            FilledTonalButton(onClick = onSkip, modifier = Modifier.fillMaxWidth()) {
                Text("تخطي مؤقتًا")
            }
            Text(
                text = "يمكنك دائمًا إعادة فتح هذه الشاشة من تبويب المزيد.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
