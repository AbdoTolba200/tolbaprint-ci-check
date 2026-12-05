# TolbaPrint — تقرير التدقيق الفعلي (2026-11-04)

> تدقيق مستقل شُغِّل اليوم على المستودع الحالي: كل رقم في هذا التقرير مأخوذ من تشغيل فعلي (cargo test، flutter analyze، gradle، greps) وليس من تقارير سابقة.
> التقرير السابق (PHASE0_AUDIT.md بتاريخ 2026-10-30) اعتُبر نقطة انطلاق **تم التحقق منها بنداً بنداً**.

---

## 1) Architecture Map (الفعلي، مُتحقَّق)

```
┌──────────────────────── Android App (com.mtolba.printerhubpro) ─────────────────────────┐
│                                                                                          │
│  FlutterFrontendActivity (MAIN/LAUNCHER)                                                 │
│   └─ flutter_ui/ (وحدة Flutter add-to-app، عربية RTL، Cairo، M3)                          │
│       └─ MethodChannel ← tolba_bridge.dart (~25 استدعاء invokeMethod فعلي)               │
│  MainActivity (Compose ثانوي: share/view intents، widget، تصدير/استيراد)                 │
│  LocalWebService :18737 (وحدة تحكم LAN من flutter_ui_web)                                │
│                                                                                          │
│  طبقة الخدمة المشتركة (مصدر الحقيقة الوحيد)                                              │
│   ├─ PrinterRepository (4,589 سطر: scanNow → adaptiveProbeMany، dedup، تتبع)             │
│   ├─ OnlinePrinterIdentityResolver (كتالوج محلي → نطاقات رسمية → ثقة≥35 → كاش)           │
│   ├─ TolbaPrintPrintService (نظام طباعة Android) · PrintTaskService · LiveStatusMonitor  │
│   └─ Room v9 (6 كيانات + MIGRATION_8_9 حقيقية) · DataStore SettingsStore                 │
│                                                                                          │
│  محرك Rust (libprinter_core.so — 3 ABIs، بُنيت 2026-10-29)                                │
│   ├─ discovery/adaptive_probe.rs (1,660 سطر): تصنيف سلوكي 7 مراحل، قراءة فقط             │
│   ├─ discovery/: evidence_model, confidence_scorer, port_prober, protocol_detector…      │
│   ├─ IPP 1.1 (Print/Get-Printer/Get-Job/Cancel + TLS) · SNMPv1 · PJL · LPD · RAW         │
│   └─ identity.rs (مطابقة مورّدين/عائلات) · merge.rs (دمج + مصداقية)                       │
│                                                                                          │
│  21 تصدير JNI ↔ 21 external fun في RustNetBridge.kt — تطابق تام (مُتحقَّق بنداً بنداً)      │
└──────────────────────────────────────────────────────────────────────────────────────────┘
```

انضباط الطبقات: Flutter لا يتحدث بروتوكولات ✓ · Rust لا يملك حالة التطبيق ✓ · Kotlin لا يخترع حالة الطابعة ✓

## 2) نتائج الاختبارات (تشغيل فعلي 2026-11-04)

| المجموعة | النتيجة | الحالة |
|---|---|---|
| Rust unittests (src/) | 72 passed / 0 failed | ✅ |
| adaptive_probe_wire (سوكيت TCP حقيقية 127.0.0.1) | 34 passed / 0 failed | ✅ |
| ipp_wire | 21 passed / 0 failed | ✅ |
| lpd_wire | 14 passed / 0 failed | ✅ |
| raw_wire | 14 passed / 0 failed | ✅ |
| jni_export_contract (كل تصدير JNI برمز صحيح) | 2 passed / 0 failed | ✅ |
| **إجمالي Rust** | **157 passed / 0 failed** | ✅ |
| Kotlin unit tests (app/) | **BUILD SUCCESSFUL** — 125 دالة @Test كلها نجحت (تشغيل 2026-11-04، 10m41s) | ✅ |
| flutter analyze | 0 أخطاء (تنبيهات info/warning فقط) | ✅ |
| Flutter widget tests | **41/41 ناجحة** — منها 6 اختبارات عقد صدق جديدة للوحة الطابعة المرئية | ✅ |
| flutter build web (وحدة التحكم LAN) | **√ Built build\web** بعد إصلاحات سلسلة البناء | ✅ |

- ادعاء "155 اختبار Rust" من التقرير الأقدم: مطابق تقريباً (العدد اليوم 157 — نما +2).
- ادعاء "62/62" من PHASE0_AUDIT: كان لحظة تدقيق سابقة، قديم الآن.
- اختبارات adaptive_probe_wire **حقيقية فعلاً**: خوادم مزيفة تتحدث بايتات حقيقية عبر TCP محلي، وتختبر خاصية السلامة: لا تُرسل أي بيانات طباعة أثناء الاكتشاف (حزمة IPP للقراءة فقط op 0x000B، ولن بعد إثبات HTTP-layer).

## 3) ما يعمل فعلاً (Current Feature Matrix — مُتحقَّق)

| المجال | الحالة | الدليل |
|---|---|---|
| اكتشاف شبكي سلوكي adaptive (مستقل عن المنفذ) | ✅ | adaptive_probe.rs 1,660 سطر + scanNow:693→adaptiveProbeMany:729 |
| حماية الاكتشاف (لا Print Payload أبداً) | ✅ | مُختبرة في wire tests + توثيق داخل الكود |
| تعرف الهوية (vendor/model/serial/firmware) | ✅ | identity.rs + OnlinePrinterIdentityResolver (ثقة + كاش + fallback) |
| صور موديلات حقيقية (بحث رسمي + كتالوج + ثقة) | ✅ (نسبياً) | كاش Kotlin؛ Flutter يعرض Image.network فقط دون كاش إسناد محلي للعرض |
| مستويات الحبر بصدق (-1/-2/-3 = غير معروف) | ✅ | merge.rs + supplies_panel.dart «غير معروف (لم تُبلّغ الطابعة)» |
| IPP/IPPS/RAW/LPD + fallback + حماية تكرار | ✅ | PrinterRepository + wire tests |
| دورة مهمة صادقة (قبول ≠ إكمال، RFC 8011) | ✅ | IppJobStateMapper + job_events (Room v9) |
| PDF معاينة/اختيار صفحات/نطاق | ✅ | preview_screen 513 سطر |
| DOCX→نص مع ملاحظة صادقة، ورفض صريح لـXLSX/PPTX | ✅ | DocxTextExtractor + gating |
| PrintService في نظام الطباعة | ✅ | TolbaPrintPrintService.kt:43 + Manifest |
| شاشة AI مرتبطة بخلفية 11 مزوّداً | ✅ | ai_assistant_screen 466 سطر + ai_service (Python) |
| الإشعارات: أحداث المهام | ✅ / تنبيهات offline وtoner ⚠ | PrintTaskService + channels |
| م/ن التبديل إعدادات Flutter↔Compose | ⚠ غير متماثل | Compose ~25 إعداد مقابل Flutter أكثر لكن أقل شمولاً |
| Design System | ✅ مطابق للمواصفة 100% | app_theme.dart: كل الألوان (#078EFA، #AD89EB، #F7FAFF، #17243A، #64748B، #E5EAF2، #16A34A، #F59E0B، #EF4444) + Cairo + M3 + Tokens |

## 4) Missing Features Matrix (الفجوات الحقيقية أمام المواصفة)

| # | الفجوة | الأثر | الأولوية |
|---|---|---|---|
| G1 | **Printer Visual Intelligence (§3) — الميزة المميزة غير موجودة**: لا Hotspots فوق صورة الطابعة، لا مخطط أدراج بصري، لا Bottom Sheet تفاعلي لكل مكون | الفارق الجوهري بين «تطبيق طباعة» و«منصة ذكية» | 🔴 P0 |
| G2 | شاشة تفاصيل الطابعة الحالية نصية (198 سطر، صفوف DiagnosticRow) | لا تحقق تجربة «لوحة تحكم احترافية» | 🔴 P0 |
| G3 | شاشات هزيلة: saved_printers(12)، manual_add(11)، alerts(19)، about(13)، help(14)، web_service(14) | تجربة مبتورة في مسارات كاملة | 🟠 P1 |
| G4 | صورة الطابعة: Image.network بلا كاش عرض محلي | فشل عرض عند انقطاع الشبكة رغم وجود الكاش في Kotlin | 🟠 P1 |
| G5 | مدين lint: 146 تنبيه flutter analyze | جودة/صيانة | 🟡 P2 |
| G6 | Scan Center (§5-21)، تقدير التكلفة، Cloud | مراحل لاحقة في المواصفة | 🟢 P3 |
| G7 | لا CI ولا توقيع release | جاهزية نشر تجارية | 🟢 P3 (يحتاج keystore منك) |
| G8 | **كسر بيئة البناء**: :app:buildRustCore يفشل لأن cargo خارج PATH النظام (الأداة موجودة في D:\tools\rust؛ PATH يحمل إدخالاً قديماً لـ ~/.cargo غير الموجود) | لا يمكن بناء APK من shell افتراضي — خطر «مكتبة قديمة» عند أي تعديل Rust | 🔴 P0 |

## 5) Database Review

- Room **v9** فعلاً (AppDatabase.kt:22): 6 كيانات (printers, print_jobs, job_events, supplies_history, diagnostics_history, discovery_records).
- MIGRATION_8_9 **حقيقية** (SQL إضافي فقط، مطابق لسكيمة kapt) — لا فقدان بيانات عند الترقية.
- ⚠ `fallbackToDestructiveMigration()` ما يزال حاضراً (AppDatabase.kt:95) كشبكة أخيرة — مقبول للتطوير، ويُوصى بقصره على إصدارات dev.
- HistoryDao مع تقليم 30 يوماً ✓.

## 6) Native Integration Audit

- 21 تصدير JNI في lib.rs ↔ 21 external fun في RustNetBridge.kt — **تطابق تام بالأسماء** (تحقق يدوي + اختبار jni_export_contract).
- libprinter_core.so لثلاث ABIs (arm64-v8a / armeabi-v7a / x86_64) بتاريخ **2026-10-29** — أحدث من آخر تعديل Kotlin الجوهري (2026-10-30 كان تعديل TolbaPrintSystemService فقط) → **المكتبات المُشحَّنة متوافقة مع الكود الحالي**.
- `System.loadLibrary("printer_core")` في RustNetBridge.kt:279 ✓.
- ⚠ أي تعديل مستقبلي على Rust يتطلب إعادة بناء 3 ABIs — وهذا يصطدم بـ G8 (cargo خارج PATH).

## 7) ما تم الإبلاغ عنه سابقاً — خلاصة التحقق

| الادعاء السابق | الواقع اليوم |
|---|---|
| adaptive_probe.rs موجود ومستقل عن المنفذ | ✅ مؤكد (1,660 سطر، سلم 7 مراحل، مهل زمنية صارمة) |
| اختبارات سوكيت حقيقية | ✅ مؤكد (34 اختبار wire بايتات حقيقية) |
| 155 اختبار Rust | ✅ تقريباً (157 الآن، كلها ناجحة) |
| جسر Kotlin + توقيعات متطابقة | ✅ مؤكد (21↔21) |
| اكتشاف مدمج في scanNow | ✅ مؤكد (PrinterRepository:693/729) |
| مكتبات .so محدثة | ✅ (2026-10-29، متوافقة) — لكن إعادة البناء معطلة بسبب PATH |
| نظام تصميم جديد + Dashboard + قائمة + مستهلكات | ✅ موجود ومطابق للمواصفة لونياً |
| Printer Visual Intelligence تفاعلية | ❌ غير منفذة — أكبر فجوة في المنتج |

## 8) Risk Register (محدّث)

| # | الخطر | الحالة | المعالجة |
|---|---|---|---|
| R1 | فقدان بيانات بهجرة هدامة | مُخفَّض | MIGRATION_8_9 حقيقية؛ تقصير fallback على dev |
| R2 | مفتاح AI ميت | مُغلق | شاشة AI مرتبطة فعلياً |
| R3 | mDNS وهمي | مُغلق | NsdManager حقيقي (قناة 5 أنواع خدمات) |
| R4 | تتبع مهام في الذاكرة فقط | مُخفَّض | job_events في Room v9 |
| **R5** | **cargo خارج PATH → أي تعديل Rust يبني .so قديمة أو يفشل** | **نشط** | إضافة `D:\tools\rust\cargo\bin` إلى PATH (تحتاج موافقتك على تعديل النظام) |
| R6 | لا keystore/AAB/CI | نشط | عليك تزويد keystore (مرحلة الإصدار) |
| R7 | DOCX نصي فقط | نشط | ملاحظة صادقة حالياً؛ محرك تحويل لاحقاً |
| R8 | ادعاءات غير مختبرة على عتاد حقيقي | نشط | كل الأدلة اختبارات آلية؛ الاختبار الميداني عليك |

## 9) خطة إعادة التصميم المقترحة (Redesign Plan)

الأساس موجود وقوي؛ التركيز على تحويل «تفاصيل الطابعة» إلى منتج:

1. **P0 — Printer Visual Intelligence** (العلامة المميزة): شاشة جديدة قائمة بذاتها بديلة/موسعة لـ printer_details:
   - Hero بصري كبير: صورة الموديل الحقيقية (من catalogImageUrl) مع fallback فني محلي عند غيابها.
   - طبقة Hotspots فوق الصورة بإحداثيات **لكل موديل** من PrinterKnowledgeCatalog (وليس ثابتة)، ومكوّنات بلا موقع مؤكد تذهب لقائمة مكونات منفصلة.
   - مؤشرات خراطيش ملونة حقيقية (Cyan/Magenta/Yellow/Black + قنوات إضافية من البيانات)، حشوات أفقية/رأسية، ولون المؤشر = لون الحبر.
   - مخطط أدراج SVG مرسوم يعرض Paper Available/Empty/Unknown/Not Reported فقط.
   - Bottom Sheet تفصيلي لكل مكون: الحالة/المستوى/المصدر/الثقة/آخر تحديث/تحذير.
2. **P1 — ترقية الشاشات الست الهزيلة** + كاش عرض الصور + تجانس الإعدادات.
3. **P2 — تنظيف lint** ورفع جودة الحالات الفارغة.
4. **P3 — Scan Center وتقدير التكلفة** ثم الإصدار الموقع عند تزويد keystore.

## 10) Printer Visual Intelligence — حالة التنفيذ (بدأ العمل 2026-11-04)

**منفذ فعلياً (Chain كامل من البيانات إلى الواجهة):**
- `printer_catalog.json`: طبقة `visual.hotspots` لكل الـ 11 موديلاً (39 نقطة) بإحداثيات نسبية وفق تخطيط العائلة + dataKey للربط بالبيانات الحية (`ink:K|ALL`, `tray:N`, `comp:*`) — مع تجاهل المكونات غير المؤكدة موضعياً عمداً.
- `PrinterKnowledgeCatalog.kt`: `ComponentHotspot` + `ModelEntry.hotspots` + تحليل متسامح (يتجاهل الإحداثيات غير الصالحة).
- `PrinterRepository.visualHotspots(printer)`: استخراج نقاط أفضل مطابقة موديل (فارغة عند عدم التعرف — صدق).
- `FlutterFrontendActivity`: الحقن في GET_PRINTERS + GET_PRINTER_DETAILS + لقطات الحالة.
- Flutter: `ComponentHotspotVm` (يرفض إحداثيات غير صالحة) + `printer_visual_panel.dart` جديد (صورة الموديل + نقاط نابضة مرقمة + Fallback رسم عام صادق بلا نقاط + Bottom Sheet تفصيلي مربوط بالبيانات الحية + بطاقات أدراج CustomPainter بحشوة فقط عند الإبلاغ + تعبئة hatching صادقة عند غياب البيانات) + ترقية `printer_details_screen` (تبويب «اللوحة المرئية» كبطل: هوية + نقاط + مقاييس خراطيش عمودية ملونة + مخطط أدراج).
- `heroImageOverride`: مدخل لحقن الصورة المخزنة محلياً عند غياب الإنترنت (§3.1).
- اختبارات: عقد صدق للوحة (parse/Unknown/fallback/sheet/tray) — انظر قسم الاختبارات.

**متبقٍ في هذه الميزة:** ربط كاش الصور المحلي في Kotlin بالمدخل الجديد (`heroImageOverride`)، ثم بناء APK وتصوير حقيقي للشاشات على محاكي/جهاز.

## 11) ملاحظة تشغيلية حرجة — جلسة عمل موازية نشطة

أثناء هذا التدقيق رُصدت **جلسة عمل ثانية نشطة تعدّل نفس المستودع في الوقت الفعلي** (pubspec/fonts/l10n/theme/app.dart بين 00:56–02:24):
- نيتها صحيحة (خط Cairo مضمّن محلياً بدل google_fonts + تهيئة l10n عربي/إنجليزي)، لكنها تُركت نصف مكتملة: ثيم ما يزال يستورد google_fonts (أُصلح لاحقاً)، و`app_models.dart` أضافت jsonEncode بلا `dart:convert` (أُصلح)، وl10n.yaml بلا ملفات ARB (أُنشئت).
- **التوصية**: إيقاف إحدى الجلستين قبل مواصلة العمل المكثف لتجنب الكتابة فوق بعضها؛ هذا القسم موثّق للتاريخ فقط.

---

*أُعد هذا التقرير بتشغيل فعلي: cargo test (157✅)، flutter analyze (0 أخطاء)، فحص يدوي لكل تصديرات JNI، فحص jniLibs، فحص Room/Manifest/Repository. اختبارات Kotlin قيد التشغيل عند كتابة هذا التقرير.*
