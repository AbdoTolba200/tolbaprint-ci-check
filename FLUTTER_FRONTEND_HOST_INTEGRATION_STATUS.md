# TolbaPrint Flutter Frontend Host Integration

## ما الذي تم هنا؟
- تم تحويل **مشغّل التطبيق الرئيسي** إلى `FlutterFrontendActivity`.
- هذه الـ Activity تستضيف واجهة **Flutter Web** داخل `WebView` على العنوان المحلي `http://127.0.0.1:18737/`.
- نفس الواجهة تُستخدم على الهاتف والويب من نفس كود Flutter داخل `flutter_ui/`.
- يبقى:
  - **Rust** = النواة والوظائف الحقيقية.
  - **Kotlin** = طبقة Android والخدمات والجهاز والهاتف.
  - **Flutter** = الواجهة الأمامية.
  - **Python / Java** = وظائفهما المحددة الحالية.

## كيف تُبنى الواجهة؟
### الخيار 1: تلقائي من Gradle
أضف مسار Flutter SDK إلى `local.properties`:

```properties
flutter.sdk=C:\src\flutter
```

ثم عند البناء سيحاول Gradle تشغيل:

```bash
cd flutter_ui
flutter pub get
flutter build web --release --output ../app/src/main/assets/flutter_ui_web
```

### الخيار 2: يدويًا قبل بناء Android
```bash
cd flutter_ui
flutter pub get
flutter build web --release --output ../app/src/main/assets/flutter_ui_web
```
ثم:
```bash
./gradlew assembleDebug
```

## ملاحظة صريحة
هذا المسار يدمج Flutter كواجهة **فعليًا** داخل التطبيق عبر WebView + Local Web Service، وليس عبر FlutterEngine/FlutterActivity الأصليين.
هذا اختيار عملي داخل البيئة الحالية حتى تصبح الواجهة Flutter موحدة للهاتف والويب بنفس الكود.
