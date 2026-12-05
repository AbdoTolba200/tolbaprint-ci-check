# TolbaPrint Source

تم تحويل الأساس القديم إلى نسخة أكبر باسم **TolbaPrint**.

## ما تم إضافته فعليًا داخل السورس
- إعادة تسمية التطبيق إلى **TolbaPrint**
- إضافة عبارة:
  - **تم التطوير بواسطة : Abdul-Rahman Tolba Mohamed**
- تخزين محلي حقيقي:
  - **Room Database** للطابعات وسجل المهام
  - **DataStore** للإعدادات العامة وآخر مهمة وآخر طابعة
- إدارة الطابعات:
  - إضافة وتعديل وحذف
  - مفضلة
  - طابعة افتراضية
  - تصنيف
  - ملاحظات
  - اختبار اتصال / Ping
  - فحص المنافذ المفتوحة
  - فتح صفحة الطابعة
  - نسخ IP
  - مشاركة عنوان الطابعة
- اكتشاف الطابعات:
  - Scan للشبكة حسب مدى IP
  - فحص RAW / IPP / LPD / Web
  - محاولة معرفة الشركة والموديل من صفحة الويب والبصمة الظاهرة
  - حفظ المكتشف مباشرة
- الطباعة:
  - طباعة نصوص
  - طباعة ملفات عبر RAW / IPP / LPD
  - PDF / صور / ملفات متعددة
  - Quick print
  - إعادة طباعة آخر مهمة قابلة للإعادة
  - صفحة اختبار
- إعدادات الطباعة لكل طابعة:
  - مصدر الورق
  - عدد النسخ
  - الاتجاه
  - حجم الورق
  - الجودة
  - ألوان / أبيض وأسود
  - Duplex بشكل عام
  - هوامش وخيارات إضافية
- سجل المهام:
  - اسم الملف
  - التاريخ والوقت
  - الطابعة المستخدمة
  - البروتوكول
  - النجاح أو الفشل
  - رسالة الخطأ
  - بحث / فلترة
  - حذف
  - تصدير CSV
- أدوات إضافية:
  - Export / Import للطابعات
  - Backup / Restore
  - استقبال الملفات مباشرة من Share / Open In على أندرويد

## ملاحظات مهمة جدًا
- أوامر **PJL/PCL** الموجودة هنا هي أوامر عامة لتحسين التوافق، لكنها قد تحتاج تخصيص إضافي لبعض الموديلات.
- الإرسال عبر **IPP** هنا ما زال Best-Effort وليس IPP stack كاملًا لكل الشركات.
- مفاتيح **mDNS / Bonjour** و **SNMP** موجودة في الإعدادات كأساس منظم للتوسعة، لكن لم يتم بناء محرك discovery متخصص كامل لهما داخل هذه النسخة.
- بعض الطابعات تقبل PDF/Images خام مباشرة، وبعضها يحتاج لغة صفحة معينة أو تحويل مسبق حسب الشركة.

## ملفات مهمة
- `app/src/main/java/com/mtolba/printerhubpro/MainActivity.kt`
- `app/src/main/java/com/mtolba/printerhubpro/model/Models.kt`
- `app/src/main/java/com/mtolba/printerhubpro/data/*`
- `app/src/main/java/com/mtolba/printerhubpro/network/PrinterNetworkTools.kt`
- `app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt`
- `app/src/main/java/com/mtolba/printerhubpro/ui/screens/*`


## تحديث المرحلة الثانية
- استخدام الصورة المرفقة كأيقونة للتطبيق.
- إضافة شاشة Health / Status.
- إضافة mDNS / Bonjour discovery بشكل Best-Effort.
- إضافة SNMP metadata Best-Effort عبر community قابل للتعديل.
- إضافة Presets لكل طابعة.
- تحسين Fallback بين RAW / IPP / LPD أثناء الطباعة.


تحديث المرحلة الرابعة: تمت إضافة تبويبات تفاصيل للطابعة، تصدير CSV/JSON/HTML للمهام، recent files/settings، multi-target للفavorites، وتحسينات إضافية في الواجهة والسجل.

## تحديث متعدد اللغات (Kotlin + Java + Rust + JS + Python)
- **Kotlin**: التطبيق الأساسي وواجهات Compose.
- **Rust**: نواة `native/printer_core` عبر JNI لأداء أعلى في normalization/scoring.
- **JavaScript**: لوحة تفاعلية داخل WebView في `assets/interactive` مع Popups على نمط SweetAlert.
- **Python**: خدمة `ai_service` للتحليل والتوصية الذكية عبر API.

## تحديث Print Server على أندرويد
- تمت إضافة **Android Print Service** داخل التطبيق حتى تظهر طابعات TolbaPrint في تطبيقات PDF والمحررات بعد تفعيل الخدمة من إعدادات النظام.
- تمت إضافة زر مباشر في الإعدادات لفتح شاشة:
  - **تفعيل خدمة الطباعة في النظام**
- تمت إضافة:
  - Popup خيارات طباعة منبثق قبل الإرسال
  - وضع واجهة أساسي + خيارات متقدمة للمستخدم العادي
  - صور طابعات حسب الموديل + دليل أعطال مصور متحرك
  - شاشة مستقلة **Print Setup** مدمجة من نسخة Stage1 مع:
    - Preview صفحات PDF
    - اختيار المدى/الصفحات قبل الإرسال
    - عرض الخيارات الديناميكية حسب قدرات الطابعة
    - تحذير ذكي عند رصد درج ورق فارغ مع اقتراح درج بديل
