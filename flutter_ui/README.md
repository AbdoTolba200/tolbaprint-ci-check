# TolbaPrint Flutter Frontend

هذا المجلد هو **الواجهة الأمامية الموحدة** لـ TolbaPrint على الهاتف والويب.

## المعمارية الرسمية
- **Rust**: نواة التطبيق والوظائف الحقيقية والبروتوكولات والتحليل والاكتشاف والطباعة.
- **Kotlin**: طبقة Android والتعامل مع النظام والهاتف والخدمات والصلاحيات والجسر مع Rust.
- **Flutter**: الواجهة الأمامية الأساسية للهاتف + الويب، مع تصميم responsive/adaptive من نفس الكود.
- **Python**: خدمات التحليل والخلفيات الذكية وواجهات الـ AI المساندة.
- **Java**: الوظائف المحددة التي تحتاج تكاملات مساعدة أو توافقات خاصة داخل المشروع.

## ما الذي يوجد هنا الآن؟
- App shell responsive
- Onboarding / Welcome / Splash
- Dashboard
- Discovery + Discovery Results
- Printer Details
- Print Source / Setup / Preview / Confirm
- Live Job / Job History
- Alerts / Diagnostics
- Saved Printers / Manual Add
- Settings / Web Service / Help / About

## نفس الواجهة للهاتف والويب
هذه الواجهة مصممة لتعمل من **نفس الكود** على:
- Android Flutter frontend
- Web frontend

الاختلاف يكون فقط حسب حجم الشاشة:
- الموبايل: Bottom navigation + Drawer
- الشاشات الكبيرة/الويب: Navigation rail موسع + مساحات أوسع + كروت متعددة الأعمدة

## بناء نسخة الويب لتُخدم من TolbaPrint Local Web Service
عند توفر Flutter SDK:

```bash
cd flutter_ui
flutter pub get
flutter build web --release --output ../tools/flutter_web_build
```

بعد ذلك يستطيع `LocalWebServiceBackend` تفضيل ملفات `tools/flutter_web_build` كواجهة ويب موحدة بدل الواجهة القديمة البسيطة.

## ملاحظة صريحة
هذه المرحلة تبني **واجهة Flutter واسعة وقابلة للربط**، لكنها لا تعني أن add-to-app integration النهائي في Android host قد اكتمل بالكامل. ذلك يحتاج ربط host فعليًا عبر FlutterActivity/FlutterEngine داخل مشروع أندرويد.
