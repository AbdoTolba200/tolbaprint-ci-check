# TolbaPrint — إغلاق كامل + Release Candidate (وفق توجيه ZERO-KNOWN-DEFECTS)

## Context
التدقيق الميداني (3 مستكشفين) أثبت: `CanonicalPrintPlan` موجود لكنه يغطي 2 من 7 مسارات إرسال (PrintService/submitPrint/retry/quick/web على افتراضيات الطابعة)؛ PrintService يقرأ copies فقط ويتجاهل لون/دمج/ورق حوار النظام؛ نتيجة "غير مؤكدة" غائبة (انقطاع بعد الإرسال = فشل صريح)؛ عيب مضاعفة صفحات IPP (page-ranges تُطبق على PDF مفلتر أصلاً)؛ Rust `crate-type=cdylib` يمنع اختبارات التكامل؛ Flutter بلا caching/shimmer/widget-tests، إعادة بناء كاملة كل 5 ثوانٍ، 6 شاشات stub، مستهلكات غير معروضة رغم توفر البيانات، `attributes` غير مستهلكة. قراراك: DOCX حقيقي فقط (POI+PDFBox)، عربي فقط في RC.

## Wave A — P0 توحيد مسار الطباعة + النتائج غير المؤكدة (أنا)
1. **توحيد المسارات** (الملفات: `printing/PrintFlowModels.kt`, `repo/PrinterRepository.kt`, `service/TolbaPrintPrintService.kt`, `FlutterFrontendActivity.kt`):
   - `TolbaPrintPrintService`: قراءة `PrintAttributes` (colorMode/duplex/mediaSize→PaperSize/orientation/copies) → `buildCanonicalPrintPlan(executionPath=ANDROID_PRINT_SERVICE)` → السماح بها في `submitCanonicalPrintPlan` (إسقاط الرفض الحالي، مسار DIRECT_BACKEND).
   - `repo.submitPrint` (ويب/legacy): بناء خطة داخلية (DIRECT_BACKEND) بنفس التحقق — سلوك نفسه، تحقق موحد.
   - `retryJob/reprintLastJob`: المرور عبر مسار الخطة (يضيف الحارس والتحقق الناقصين).
2. **إصلاح مضاعفة IPP**: في `submitCanonicalPrintPlan`/`buildPreparedSelectionForSubmit` — عندما `fromPageFiltering=true` ⇒ `pageRange="All"` في effectivePayload.
3. **نتيجة غير مؤكدة**: `ipp.rs` حقل `outcome:"failed"|"uncertain"` (فشل قراءة الرد بعد كتابة الجسم = uncertain) + `net.rs` tcp_send: bytesSent>0 مع خطأ = uncertain؛ Kotlin `IppOperationResult.outcome` + `sendFileByProtocol`: uncertain ⇒ لا fallback ولا إعادة إرسال، حالة المهمة SUBMITTED برسالة «نتيجة الإرسال غير مؤكدة — قد تكون طُبعت؛ أعد المحاولة يدوياً بعد التحقق» + `statusSource="TRANSPORT"`.
4. **Capability validation** (§4.4): `enforceCanonicalPayload` يبقى المصدر + رفض صريح مع سبب في plan.limitations المعروضة.

## Wave A+ — بيئة الاختبار البروتوكولية الحقيقية (أجنتس، ملفات منفصلة)
- `Cargo.toml`: إضافة `"rlib"` لـ crate-type.
- `native/printer_core/tests/`: خوادم وهمية حقيقية بـ `std::net::TcpListener` على 127.0.0.1: `fake_ipp_server` (ردود: ok+job-id / rejected 0x040B / busy / malformed / انقطاع منتصف الجسم / response-after-delay)، `fake_raw_server` (قراءة N بايت + قطع اختياري)، `fake_lpd_server` (ack صحيح/خاطئ/انقطاع). مصفوفة §5: قبول/رفض/إكمال polling/إلغاء/timeout/ليس 2xx/جسم تالف — عبر المحرك الحقيقي بالكامل.
- قيود موثقة: TLS server حقيقي خارج النطاق؛ طبقة JNI تُختبر على الجهاز فقط.

## Wave B — المستندات + Visualization + Flutter (أجنتس + أنا)
- **أجنتس**: `DocxPdfConverter` — Apache POI (android-compatible) + PDFBox-android: DOCX→PDF best-effort (خطوط/جداول/صور/هوامش) في `sendFileByProtocol` (بديل مسار النص، مع رسالة «تحويل تقريبي») + تقرير تراخيص/حجم. الباقي مرفوض صراحة كما هو.
- **أنا**: (1) Flutter perf: استبدال root `AnimatedBuilder` بـ scoped listeners، `ListView.builder` + keys، FutureBuilder keyed، تقليل BackdropFilter، إصلاح shouldRepaint؛ (2) `cached_network_image` + `shimmer` (مكتبتان جديدتان فقط)؛ (3) عرض المستهلكات/الأدراج: كشف `inkLevelsJson`/`trayStatusJson` من mapper + بطاقات ألوان حقيقية + قائمة مكونات جانبية (لا نقاط عشوائية — §8.2) + تنبيهات من truth data فقط؛ (4) رندر `attributes`/`confidenceSummary` في تفاصيل الطابعة؛ (5) JobHistory: بحث/فلتر/ترتيب/حذف/تصدير JSON؛ (6) إحياء الستوب: ManualAdd (إضافة يدوية عبر جسر)، SavedPrinters (إجراءات)، WebService QR حقيقي، Alerts إجراءات، About/Help بمحتوى حقيقي + `bridge.appVersion`؛ (7) Semantics أساسية.

## Wave C — P1 + جودة
- إشعارات انتقال حالة الطابعة (offline/online/toner/ورق) مع نافذة منع تكرار؛ export/import الطابعات من Flutter (جسر لـ repo الموجود)؛ تحديث القدرات الدوري عند `lastCapabilitiesSync` قديم.
- جودة: `cargo clippy` صفر تحذيرات حرجة، `dart format`، تدقيق pubspec، إزالة dead-code المؤكد (`printFiles*` بلا مستدعيات — مع الاحتفاظ بواجهة LocalWebBackendApi)، صفر TODO حرج، golden tests للشاشات الرئيسية (`flutter test --update-goldens` = أدلة UI حقيقية PNG).

## Wave D — Release Candidate + تقارير §18
- Builds: debug + release + **AAB unsigned** + SHA-256 لكل artifact + فحص APK + provenance .so 3/3.
- التقارير: A) Feature Completion Matrix بحالاتها الثلاث (IMPLEMENTED+VERIFIED / IMPLEMENTED NOT VERIFIED / MISSING) لكل وظيفة بملفاتها واختباراتها؛ B) مخطط Print Pipeline موثقاً بجميع المسارات السبعة؛ C) أعداد الاختبارات مع «ما اختبره فعلاً»؛ D) أدلة UI (goldens + قيد المحاكي المحجوب nested-virt)؛ E) artifacts + signing status (keystore يُطلب آخر شيء فقط)؛ F) Remaining Limitations مصنفة (برمجية/خدمة خارجية/جهاز/طابعة/بروتوكول).

## Verification إجمالاً
- بعد كل موجة: `cargo test` (62 + matrix جديد)، `testDebugUnitTest` (122+)، `flutter analyze` 0 أخطاء + golden tests، `assembleDebug/Release` + provenance.
- الإغلاق النهائي: صفر اختبارات فاشلة، صفر عيوب حرجة معروفة، كل قيد غير قابل للاختبار آلياً مسجل في تقرير F — بلا أي طلب اختبار منك قبل تسليم RC واحد.

## قيود معلنة سلفاً (تُدرج في التقرير)
المحاكي محجوب (nested virtualization) ⇒ لقطات جهاز حقيقي تُستبدل بـ goldens؛ XLSX/PPTX رفض صادق في RC؛ إنجليزي مؤجل؛ جودة تحويل DOCX best-effort.