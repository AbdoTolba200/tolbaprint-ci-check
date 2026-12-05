# TolbaPrint - Stage 2

تم في هذه النسخة:
- استخدام الصورة المرفقة كأيقونة للتطبيق داخل `res/drawable/tolbaprint_icon.png` وربطها من `AndroidManifest.xml`.
- إضافة شاشة `Health / Status`.
- إضافة اكتشاف mDNS / Bonjour بشكل Best-Effort.
- إضافة جمع بيانات SNMP بشكل Best-Effort باستخدام Community قابل للتعديل.
- إضافة Presets سريعة لكل طابعة.
- تحسين Fallback للطباعة بين RAW / IPP / LPD.
- تحسين بطاقة الطابعة لإظهار SNMP وPreset والحالة.
- تحديث إعدادات التطبيق لتشمل SNMP Community وProtocol Fallback وAdvanced Web Fingerprint.

## ملاحظات مهمة
- تم الحفاظ على اسم التطبيق الظاهر للمستخدم: **TolbaPrint**.
- المعرف الداخلي/الحزمة البرمجية لم يتم تغييره لتقليل كسر المشروع الحالي.
- mDNS وSNMP تم تنفيذهما بطريقة عملية ومباشرة داخل الكود، لكنهما يظلان Best-Effort لأن دعم الطابعات يختلف من شركة لأخرى.
