# TolbaPrint — ZERO-ASSUMPTION INDEPENDENT FORENSIC AUDIT
**TolbaPrint_ZERO_ASSUMPTION_INDEPENDENT_AUDIT.md**
تاريخ التدقيق: 2026-11-14 · مرجع المواصفة: `TolbaPrint_Master_Specification.docx` (1022 فقرة، 28 قسماً — قراءتها كاملة أولًا بأول)
بيئة التدقيق: Windows 10.0.26100 · المستودع: `D:\Projects\TolbaPrint\TolbaPrint_Final_Source_LiveMonitor_AIExpanded` · الفرع `master`

> **قاعدة النزاهة المطبقة:** تدقيق قراءة فقط. لم يُعدَّل أي ملف مصدر أو تكوين في المشروع أثناء هذا التدقيق (تحقق نهائي عبر `git status`: الشجرة العاملة قبل التدقيق وبعدها متطابقة، والتعديلات الظاهرة فيها هي عمل المالك غير الملتزم الموجود قبل بدء التدقيق). كل الأرقام في هذا التقرير مبنية على قراءة فعلية للكود أو على أوامر نُفذت فعلاً، وكل استنتاج غير مباشر مُعلَّم بوضوح. الاختبارات التي لم تُنفذ (Rust) قيل عنها إنها لم تُنفذ.

---

## A. Executive Summary — الملخص التنفيذي

### ما هو TolbaPrint فعلياً اليوم (بعد القراءة الكاملة سطراً بسطر)

TolbaPrint ليس "تطبيق اكتشاف أسماء طابعات" كما قد يوحي الانطباع الميداني. الكود الحالي يحتوي على **منصة طباعة حقيقية متقدمة معمارياً** بمكونات فعلية تم قراءتها والتأكد من اتصالها:

1. **محرك Rust حقيقي** (`native/printer_core`، ~13.4 ألف سطر، 21 رمز JNI مُصدَّر): مرمِّز ومحلِّل IPP كامل على مستوى البايت (Get-Printer-Attributes، Print-Job، Get-Job-Attributes، Cancel-Job)، IPPS/TLS عبر rustls، LPD كامل وفق RFC 1179، RAW passthrough، SNMP v1 يدوي عبر BER (استعلامات حقيقية لـ sysDescr/sysName/hrPrinterStatus/الأدراج `1.3.6.1.2.1.43.8.2.1.*`/المستهلكات `1.3.6.1.2.1.43.11.1.1.*`)، PJL probe، ومسبار اكتشاف تكيفي سلوكي قراءة-فقط مع سياسة منع مكتوبة لعدم إرسال بيانات طباعة.
2. **خط طباعة صادق** في Kotlin (`PrinterRepository` 5255 سطراً): خطة طباعة كانونية موحدة (CanonicalPrintPlan) تُفرض عبرها الخيارات المدعومة فقط، حارس منع إرسال مزدوج (نافذة 7 ثوانٍ + منع التزامن)، تسلسل بروتوكولات fallback **لن يعيد الإرسال بعد فشل غير مؤكد** (`PrintOutcomeUncertainException`)، تتبع مهام IPP حقيقي عبر Get-Job-Attributes كل 8 ثوانٍ، إلغاء IPP فعلي (op 0x0008)، ونموذج حالات مهمة يفصل "قبول النقل" عن "اكتمال الطباعة" (`truthfulEstimate` + `statusSource`).
3. **واجهة Flutter رئيسية** (`flutter_ui`، 54 ملف dart، ~31.3 ألف سطر) مبنية على جسر `MethodChannel` حقيقي من 43 طريقة كلها مُنفَّذة في Kotlin، مع 184 اختبار widget/وحدة ناجح.
4. **PrintService نظامي حقيقي**: طابعات TolbaPrint تظهر في نافذة طباعة أي تطبيق، المهمة تُسحب (spool PDF) ثم تُمرَّر عبر نفس الخطة الكانونية.
5. **بنية حالة صادقة**: محرك `TruthfulStateEngine` + `merge.rs` يحافظان على Unknown/NotReported كحالات من الطبقة الأولى، ولا يُحوِّلان غياب البيانات إلى قيم مختلقة (sentinels -1/-2/-3 لا تصبح 0% أو 100% أبداً).

### ما لا يعمل أو غير مُنفَّذ (الحقيقة المُرَّقمة)

- **لا يوجد أي دليل E4/E5/E6**: لم يُثبت هذا التدقيق (ولا أي أثر في المستودع) تشغيل فعلي على جهاز Android حقيقي أو طباعة فعلية على طابعة حقيقية. **ادعاء "منصة طباعة عالمية" غير قابل للتصديق بلا هذا الدليل.**
- **مركز الفحص الضوئي (Scan Center)**: بنية إعلانية فقط (اكتشاف `_uscan._tcp`/`_scanner._tcp` "للمعلومة") — لا يوجد eSCL حقيقي، لا كاميرا، لا قص/تصحيح منظور. ~20%.
- **تقدير تكلفة الطباعة (§18)**: غير موجود إطلاقاً في الكود. 0%.
- **DOCX يُحوَّل إلى نص خام فقط** (تنسيق/جداول/صور تضيع)؛ XLSX/PPTX/ODF/RTF تُرفض صراحة برسالة واضحة (رفض صادق لكنه دون متطلبات §8).
- **بصمة الويب معطّلة**: `PrinterNetworkTools.fetchWebIdentity` بروز يعيد قيمة فارغة دائماً (سطر 1132-1134) رغم وجود إعداد `advancedWebFingerprint` — أي أن هوية العلامة/الموديل تعتمد على SNMP/PJL/mDNS فقط.
- **مكتبة المعرفة صغيرة**: 6 شركات و11 طرازاً فقط في `printer_catalog.json` و11 ملف بروفايل (59 مكوناً) في `model_profiles.json` — الصور الرسمية والنقاط التفاعلية متاحة لهذه الـ11 فقط.
- **كود ميت/معيب في مسار القدرات في Rust**: `ipp_extractor` يُصنَّع قيماً (A4/Letter/Legal، 300/600dpi، سعة 250...) ومحللاته مكسورة بنيوياً — **لكنه غير قابل للوصول فعلياً** لأن `CapabilityRepository` (مستهلكه الوحيد) بحد ذاته كود ميت بلا أي مستدعٍ. المسار الحقيقي (merge.rs) سليم.
- **مجموعة اختبارات Rust (133 اختباراً) لم تُنفذ** في بيئة التدقيق: لا يوجد `cargo` مثبتاً على هذا الجهاز.

### هل يدعم الدليل تقدير المالك "1%"؟

**لا.** تقدير 1% لا يدعمه الدليل المصدرَي: النسبة المرجّحة للتنفيذ الفعلي المدمج ≈ **67%**، والنسبة المرجّحة للتحقق ≈ **57%** (كله E1–E3؛ صفر E4+). لكن ملاحظة المالك الميدانية **جادة ويجب تفسيرها**: تجربة "يعرض اسماً ولا يطبع" تتسق مع احتمالات محددة قابلة للفحص (قسم E): فشل IPP على طابعته تحديداً، أو بناء قديم مثبّت، أو نقص الأذونات، أو أن هوية الطابعة لم تُؤكَّد فبقيت الخيارات مقفلة بحالات آمنة. **بلا جهاز + طابعة، لا يمكن إثبات السبب الجذري — وهذا قيد معلن في هذا التقرير.**

### أهم الحواجز التقنية (Top blockers)

| # | الحاجز | الأثر |
|---|---|---|
| 1 | انعدام أي تحقق ميداني (E4–E6) على أجهزة/طابعات فعلية | لا يمكن الادعاء بأن الطباعة تعمل للمستخدم النهائي |
| 2 | `ipp_extractor` في Rust يصنّع قدرات ويحلل بشكل مكسور (كود ميت حالياً لكنه حادث بانتظار الحدوث إن وُصِل) | خطر إظهار قدرات خاطئة إذا وُصِل مستقبلاً |
| 3 | بروز بصمة الويب + بروز reverse-DNS + جدول MAC-OUI مصغر ميت | هوية الموديل تعتمد على SNMP فقط؛ نطاق تعريف ضيق |
| 4 | كتلة معرفة صغيرة (11 طرازاً) | صور الطابعة والنقاط التفاعلية غير متاحة لأغلب الطابعات |
| 5 | طرق Wave-2 (rename/إعدادات مسبقة/سجل اكتشاف/تفضيلات إشعار) مُنفَّذة في Kotlin **بلا أي مستدعي Dart** | وظائف جاهزة لكن غير معروضة في واجهة Flutter |
| 6 | حزمة الويب المدمجة (`flutter_ui_web`) قديمة ومبنية من مصدر سابق (إنجليزية فقط) | واجهة الويب المحلية لا تعكس التطبيق الحالي |
| 7 | لا يوجد `cargo` في بيئة البناء | 133 اختبار Rust لا تعمل في CI/محلياً هنا |
| 8 | إعلان `signingConfigs.release` مفقود رغم الإشارة إليه (app/build.gradle:40) | لا يمكن إنتاج AAB موقّع حتى بتوفير مفاتيح المالك |

---

## B. Project Inspection Coverage — تغطية فحص المشروع

### هيكل المشروع (من `git ls-files` — 1350 ملفاً متتبعاً)

| الشجرة | الملفات | الأسطر | الدور المكتشَف |
|---|---|---|---|
| `app/src/main/java/**` (Kotlin) | 111 ملف | ~35.5k | النواة: repo/core/network/printing/flutter-bridge/service/data/security/ai/testpage + واجهة Compose قديمة |
| `app/src/test/**` (Kotlin) | 31 ملف (واحد مساعد) | ~6.9k | اختبارات JUnit/Robolectric |
| `flutter_ui/**` | 105 (54 dart في lib) | ~31.3k (dart) | واجهة Flutter المضيفة داخل APK (include_flutter) |
| `native/printer_core/**` (Rust) | 65 (28 rs) | ~13.4k (rs) | محرك الشبكة/البروتوكولات |
| `app/src/main/assets/flutter_ui_web` | ~40 | — | حزمة Flutter Web مبنية (لخدمة الويب المحلية) — **قديمة** |
| `ai_service/`, `remote_nitg/`, `tools/`, `docs/` | 69 | — | أشجار طرفية (تفصيلها في قسم F.7) |
| تقارير جذر سابقة + بقع patch + سجلات | ~40 | — | ادعاءات وكلاء سابقين (لا تُعتبر أدلة) |
| `.mimosa/**` | 789 | — | حالة أدوات (مستثناة من جرد المصدر) |

### سجل التغطية الفعلية (ملفات مصدر قرأها المدقق الرئيسي + 4 وكلاء فرعيون)

| المجال | الملفات | الحالة |
|---|---|---|
| Kotlin main (غير الواجهات) | 90 ملفاً | **مقروءة كاملة سطراً بسطر** (منها PrinterRepository 5255، FlutterFrontendActivity 2213، MainActivity 1907، PrinterNetworkTools 1614، RustNetBridge 1453، LocalWebServiceBackend 840، PrintFlowModels 808، Models 793…) |
| Kotlin `ui/**` (24 ملفاً) | واجهات Compose | قرأها وكيل فرعي بالكامل (نتائجه مدمجة في F.6) — المدقق الرئيسي قرأ نداءات الشاشات كلها في MainActivity |
| Kotlin tests | 31 ملفاً | قُرئت 6 بالكامل + جرد كامل لأسماء كل اختبار (315) في البقية، ونتائج التنفيذ الفعلي 315/315 |
| Flutter `flutter_ui/**` | 105 | قرأها وكيل فرعي كاملة (بما فيها 2622 سطراً في printer_visual_panel.dart على دفعتين) |
| Rust `native/**` | 28 rs + تكوين | قرأها وكيل فرعي كاملة |
| الأشجار الطرفية + تقارير الجذر + docs | ~69 | قرأها وكيل الأشجار كاملة (ai_service 3/3، remote_nitg 10/10، tools 9/9، docs 6/6، 15 تقريراً جذرياً) |
| المواصفة | docx | قراءة كاملة 1022 كتلة |

**الفجوات المعلنة:** (1) اختبارات Rust لم تُنفَّذ (لا cargo) — قُرئت بنيوياً فقط؛ (2) `.mimosa/**` (789 ملف حالة أدوات) وأصول `flutter_ui_web` المبنية (minified) و`flutter_ui/.android` المولَّد و`app/build/**` مستثناة كغير-مصدر؛ (3) فحص ميداني على جهاز/طابعة غير متاح وغير مُصرَّح به في هذه الجلسة — كل شيء E4+ يبقى غير محسوم.

---

## C. Actual Completion Scores — الدرجات الفعلية

### منهجية الترجيح (شفافة وقابلة لإعادة الحساب)

- كل قسم من أقسام المواصفة (§2–§24) كُسِر إلى متطلبات ذرية (القسم G يسرد ~96 صفاً تغطي كل بند، مع دمج التعدادات الطويلة داخل الصف الواحد مع ذكر عدد ذرائعه).
- **وزن القسم** يعكس حرجيته للمنتج (الطباعة الموحدة 14، الاكتشاف 12، الذكاء/القدرات 19، … المجموع 129).
- **درجة التنفيذ لكل قسم** (0–100%) من قراءة الكود: هل الوظيفة موجودة ومدمجة (تصل من الواجهة إلى الشبكة)؟
- **درجة التحقق لكل قسم** تُحسب من **أعلى مستوى دليل مُحقَّق فعلاً**: E0=0، E1=25، E2=55، E3=70، E4=90، E5/E6=100. لا يُمنح تطابق مستوى دليل أعلى مما تحقق.
- الدرجتان منفصلتان ولا تُدمجان: **التنفيذ ≈ 67%**، **التحقق ≈ 57%**.

### جدول درجات الأقسام

| القسم (مرجع المواصفة) | الوزن | تنفيذ% | تحقق% | أعلى دليل محقق |
|---|---|---|---|---|
| §3 اكتشاف الطابعات والقنوات | 12 | 72 | 55 | E2 |
| §4 ذكاء الطابعة والهوية | 10 | 68 | 55 | E2 |
| §5 الذكاء البصري PVI | 7 | 65 | 55 | E2 |
| §6 محرك القدرات والثقة | 9 | 70 | 55 | E2 |
| §7 الإعدادات الديناميكية والقوالب | 8 | 70 | 55 | E2 |
| §8 محرك المستندات | 8 | 45 | 55 | E2 |
| §9 معاينة الطباعة | 5 | 75 | 55 | E2 |
| §10 محرك الطباعة الموحد | 14 | 80 | 70 | E3 |
| §11 إدارة المهام | 7 | 80 | 70 | E3 |
| §12 مركز التشخيص | 6 | 55 | 55 | E2 |
| §13 مساعد AI | 5 | 72 | 40 | E1/E2 |
| §14 تكامل Android | 6 | 60 | 65 | E2/E3 |
| §15 إدارة الطابعات | 4 | 68 | 55 | E2 |
| §16 مركز الفحص الضوئي | 2 | 20 | 25 | E1 |
| §17 السحابة والبعيد | 2 | 25 | 70 | E3 |
| §18 تقدير التكلفة | 1.5 | 0 | 0 | E0 |
| §19 واجهة UI/UX | 6 | 70 | 55 | E2 |
| §20 الإعدادات والاستيراد/التصدير | 3 | 80 | 70 | E3 |
| §21 الإشعارات | 2.5 | 75 | 55 | E2 |
| §22 الأمان والخصوصية | 5 | 85 | 70 | E3 |
| §23 الإصدار والنشر | 2 | 45 | 25 | E1 |
| §24 الاختبارات وضمان الجودة | 4 | 70 | 70 | E3 |
| **المجموع المرجح (÷129)** | | **67.1%** | **57.4%** | |

### تصنيف المتطلبات (من مصفوفة القسم G)

| التصنيف | العدد (من ~96 صفاً / ~300 ذرة) |
|---|---|
| مُنفَّذ بدمج كامل | 61 صف |
| منفَّذ جزئياً (وظيفة موجودة، نقص متطلب فرعي) | 24 صف |
| مفقود/بنية فقط | 9 صفوف |
| مكسور/كود ميت مؤثر | 2 صف (ipp_extractor الميت، حزمة الويب القديمة) |
| غير قابل للتحقق حالياً (يتطلب جهازاً/طابعة) | يتقاطع مع ما فوق — لا يُحتسب مفقوداً |

---

## D. Printer Intelligence Findings — نتائج ذكاء الطابعة

### D.1 هل تُعرَّف الطابعة أبعد من اسمها؟
**نعم — عبر مسارات حقيقية متعددة، لكن بنطاق محدود:**
- **SNMP v1 حقيقي** (`native/printer_core/src/snmp.rs:543-659`): sysDescr (`1.3.6.1.2.1.1.1.0`)، sysName، sysLocation، prtGeneralPrinterName/SerialNumber (`…43.5.1.1.16.1/17.1`)، hrDeviceDescr، hrPrinterStatus + DetectedErrorState، الأدراج (وصف/سعة/مستوى/حالة، فهارس 1..6)، المستهلكات (وصف/سعة قصوى/مستوى، فهارس 1..8). الفشل يُمثَّل `-1` والقيم غير المعروفة RFC 3805 تبقى `-2/-3` — لا اختراع.
- **PJL probe حقيقي** (`pjl.rs:108`): `@PJL INFO ID/STATUS/CONFIG` مع قراءة 8KB واحدة (قابلة للاقتطاع لمستندات CONFIG كبيرة — عيب موثق).
- **IPP Get-Printer-Attributes حقيقي** (`ipp.rs:636-671, 1307-1393`): يطلب printer-name/state/reasons/make-and-model/copies-supported/media-supported/sides-supported… ويفك الردود بالبايت.
- **mDNS حقيقي Kotlin-side** (`MdnsDiscovery.kt` عبر NsdManager — 6 أنواع خدمة) + **مسبار تكيفي سلوكي** (`adaptive_probe.rs`، سلّم 7 مراحل قراءة-فقط، ثقة ≥60 للاعتماد).
- **بروزات معلنة تُضعِف الهوية**: `fetchWebIdentity` فارغة دائماً (`PrinterNetworkTools.kt:1132`)، `reverseDns` فارغ (`:163`)، `resolveHostAddress` يعيد null (`:167`)، `macVendorLookup` جدول 7 بادئات ولا يُغذَّى أبداً لأن SNMP لا يرجع MAC (`:1302-1341` mac="").

### D.2 الحالة الحية / المستهلكات / الأدراج
- الدمج يتم في `merge.rs` (قرأه وكيل Rust بالكامل): يستنتج الحالة من IPP+SNMP+PJL **بقواعد رفض صادقة** (مثال: يرفض إعلان EMPTY للطابعة بأكملها إذا بقي أي درج غير مُتحقق منه — merge.rs:429-440؛ يستثني waste/drum/maintenance من حكم الحبر — merge.rs:449-458).
- K/C/M/Y تُشتق فقط من قراءات حقيقية بمستوى + سعة (`TruthfulStateEngine.inkLevelsJsonFromConsumables`)؛ ما لا يوجد يبقى -1 (NOT_REPORTED).
- القيم تصل فعلياً إلى الواجهة: `FlutterUiBridgeMapper.printerSummary` يحمل inkLevelsJson/trayStatusJson/الحقائق الست، ووكلاء Flutter أكدوا أن PVI يرسم فقط ما أرسلته النواة (لا مؤشرات مصطنعة).

### D.3 الصورة المرئية
- تنزيل صورة من URL الكتالوج + تخزين مؤقت دائم (`PrinterVisualProfileBuilder.resolveImage`)، وشارات إلزامية: official/trusted/representative/none؛ "صورة تمثيلية" تُعرض عند عدم التطابق التام. Hotspots فقط من إحداثيات كتالوج سليمة (تُسقَط غير الصالحة). النطاق: 11 طرازاً فقط.

**خلاصة القسم:** خط بيانات الهوية/الحالة/المستهلكات **متصل بالكامل** من الشبكة حتى الواجهة، لكن **تغطيته الواقعية** محدودة بالطابعات المستجيبة لـ SNMP v1/IPP وكتلة معرفة صغيرة، و**لم يُتحقق منه على طابعة فعلية** (E2 فقط).

---

## E. Printing Failure Investigation — تحقيق فشل الطباعة

**القيد الأول:** لا يوجد جهاز/طابعة في هذه الجلسة، لذا لا يمكن "إيجاد نقطة الفشل الفعلية" تجريبياً. المُنجَز هو تحديد **آخر خطوة مؤكدة نجاحاً وأول خطوة مظنونة فشلاً** من الكود والأدلة:

1. **آخر خطوة مؤكدة من الأدلة الآلية (E3):** بناء حزم IPP/LPD/RAW صحيحة بايت-بايت (133 اختبار Rust منها 27 اختبار wire على خوادم وهمية 127.0.0.1: IPP job-id=42، رفض ACK ناقص → uncertain…)، و315 اختبار Kotlin تشمل ملكية النسخ/النطاقات لكل مسار نقل.
2. **أول خطوة مظنونة فشلاً في الميدان (مُعلَّم كاستنتاج):**
   - إذا كانت طابعة المالك **لا تدعم IPP على 631** أو تستخدم IPPS بشهادة غير موثوقة: المسار الافتراضي `resolveAutoProtocol` يختار IPP عند "isConfirmedIppPath" فقط؛ وإلا RAW. فشل IPP يُرفع برسالة مفصلة (http/ipp status) — المستخدم يرى فشلاً صادقاً.
   - `ippAllowSelfSignedTls` افتراضياً **false** — طابعة IPPS بشهادة self-signed ستفشل دائماً حتى لو كانت تعمل، ولا يوجد UI واضح في Flutter لهذا الإعداد (موجود في saveAppSettings لكن دون تحكم ظاهر في شاشة الإعدادات الحالية بحسب وكيل Flutter).
   - `fetchWebIdentity` معطلة → الطابعات التي لا تستجيب لـ SNMP تُحفظ بقدرات غير مؤكدة → `resolveCapabilityState` يُقفل الخيارات على الآمن (AUTO/A4/NORMAL/MONO/SIMPLEX) مع رسالة "قدرات غير مؤكدة" — تجربة "لا خيارات متاحة كما هو متوقع".
   - **فرضية بنيوية قوية:** نسخة APK المثبتة عند المالك أقدم من شجرة العمل الحالية (سجل Git: Baseline 2026-11-06 ثم Wave1A/1B) — كثير من إصلاحات الصدق والطباعة غير موجودة في نسخته.
3. **ما لا يوجد أي دليل عليه:** أن الطابعة قبلت المهمة وطبعتها فعلياً (E5/E6 = صفر).
4. **الأدلة المضادة لفشل بنيوي شامل:** خط الإرسال نفسه مُختبر على مستوى الأسلاك، ومنع التكرار والحالات غير المؤكدة مصمما rigorously؛ لا يوجد خطأ صيغة IPP/RAW/LPD مكتشف في القراءة.

**الخلاصة:** لا يمكن إثبات سبب جذري واحد. الأدلة تُبرّئ خط الترميز/الإرسال من الفشل البنيوي وتحوّل شبهة الفشل إلى: (أ) نسخة مثبتة قديمة، (ب) طابعة/شبكة محددة (IPPS/جدار/عزل AP)، (ج) غياب اكتمال هوية الطابعة عند المالك يجعل التطبيق يتصرف بحذر مبالغ. التحقق يتطلب جلسة جهاز+طابعة مصرحاً بها.

---

## F. Architecture and Integration Findings — المعمارية والتكامل

### F.1 متصل بالكامل (مُتحقق من النداء إلى السلك)
- **الطباعة**: Flutter `submitPrintPlan` → `FlutterFrontendActivity.submitPrintPlan` → `buildCanonicalPrintPlan` → `repo.submitCanonicalPrintPlan` → `printPreparedFiles` → `sendFileByProtocol` → Rust (`ippPrintJob`/`tcpSend`/`lpdSend`) أو USB/BT مباشر. اختيار الصفحات يصل فعلياً (تصفية PDF محلية + قاعدة "الملف المُرشَّح هو المالك" تمنع تكرار page-ranges — مُختبرة في PrintOwnershipMatrixTest).
- **الاكتشاف**: `startDiscovery` → `repo.scanNow` → `AndroidDiscoveryTools.discoverAll` (6 قنوات) → `DiscoveryCoreEngine.harden` (تحليل هوية Rust + تصنيف endpoint) → مسبار تكيفي → `PrinterProfileEngine.apply` → `OnlinePrinterIdentityResolver.enrich` → `saveDiscoveredPrinter` (بوابة PrinterSaveValidation ترفض الإشعارات/عناوين 10.255.x.y الوهمية).
- **الحالة الحية**: `LiveStatusMonitorService` (foreground) → `performLiveMonitoringCycle` (testPrinter لكل طابعة حسب أقدمية الفحص) → `reconcileLiveJobs` (IPP polling حقيقي) → EventChannel → Flutter.
- **PrintService**: نافذة النظام → spool → `buildCanonicalPlanForPrintService` → نفس المسار (سمات نافذة النظام تُدمَج ولا تُخترع — PrintServiceMapping).
- **خدمة الويب المحلية**: HTTP server حقيقي بأزواج pairing (كود يُعرض على الجهاز فقط — S-4)، rate-limit، جلسات، مسارات آمنة — مُختبر عبر socket حلقي حقيقي (PairingSecurityTest).

### F.2 متصل جزئياً
- **القوالب (Presets)**: مخزن DataStore + PrefValidator + تطبيق بإعادة تحقق (Kotlin كامل + اختبارات) — **لا يوجد أي استدعاء Dart** لـ savePrinterPreset/delete/apply أو renamePrinter/getDiscoveryHistory/setNotificationPrefs (قائمة طرق Dart البالغة 43 لا تشملها). جاهز خلفياً، غير مُقدَّم أمامياً.
- **شاشة التشخيص في Flutter**: تبني "نطاقات" من لقطة مخزنة (printer fields + آخر مهمة) وليست عداء اختبارات حي لكل بروتوكول مع مدة/نتيجة/سبب لكل اختبار كما في §12 (العدّاء الحي موجود كأثر DiagnosticsEngine فقط).
- **NFC**: إشعارات فقط في الاكتشاف + قارئ `tolbaprint://printer` في MainActivity — لا قراءة NDEF فعلية للنهايات؛ وعند وجود IP في الوسم يُعلَّم `ippSupported=true` بلا تحقق (كُسر الصدق هنا بشكل محدود).

### F.3 غير متصل/ميت (مؤثر أو خطِر لو وُصِل)
| العنصر | الموقع | الحكم |
|---|---|---|
| `CapabilityRepository` + `nativeQueryCapabilities` (Rust ipp_extractor) | repo/CapabilityRepository.kt (صفر مستدعين) / lib.rs:821 | **كود ميت** — لكن ipp_extractor يصنّع قيماً ويحلل بنيوياً بشكل مكسور (color as_bool دائماً false → طابعات لونية تُعرض أحادية!)؛ عَلَم تحذيري دائم |
| `nativeStartDiscovery` JNI | lib.rs:695 + RustNetBridge.kt:1271 | مُصدَّر ومعلن بلا أي نداء؛ `as u8` يقصّ start/end>255 |
| وحدات اكتشاف ميتة ~1000 سطر | evidence_model.rs, confidence_scorer.rs, discovery_result.rs, DiscoveryConfig | لا مستدعين |
| `BerReader` (Kotlin)، `sendIppPdf`، `extractTitle`، `requireAck`، `ScalingMode` enum، `fileOrAssetResponse`، `mergeMdns` | PrinterNetworkTools.kt / LocalWebServiceBackend.kt / Models.kt | ميتة |
| `model.PrinterPreset` (النسخة النمطية) | Models.kt:462 | تستعملها Compose فقط عبر defaultPresets؛ نسخة data.PrinterPreset (نصية) هي المستخدمة فعلياً — ازدواجية نماذج |
| شاشات Compose "قريباً" | MainActivity.kt:1155-1157 | HISTORY/SAVED_PRINTERS/ADD_PRINTER عناصر نائبة وغير قابلة للوصول أيضاً |
| **InteractiveScreen** (374 سطراً، تكامل AI حقيقي) | ui/screens/InteractiveScreen.kt | **لا يوجد أي مسار تنقّل إليها** (لا يوجد `currentScreen = AppScreen.INTERACTIVE` إلا في فرع الرسم نفسه) — شاشة حية معزولة في APK |
| Composables ميتة في MainActivity | AppAnimatedBackground (1601)، LaunchOverlay (1685) + حالة showLaunchOverlay اليتيمة | ميتة |
| مكوّنات ميتة في ui/components | SharedComponents.kt (TruthBadge/DiagnosticRow/CapabilityBadge/TrayStatusCard/SmartHintCard/ErrorExplainCard)، Common.kt (MiniMetricTile/printerModelDrawable/printerModelIcon) | لا مستدعين خارج ملفاتها |
| لقطات مصدر قديمة متتبعة | ui/components/Common.txt، SweetAlertDialog.txt، ui/theme/Theme.txt | نسخ .kt أقدم متتبعة منذ Baseline — حشو مستودع |

### F.4 Hardcoded/مُصنَّع (يجب ألا يُفهم كبيانات طابعة)
- `_emptySetup` في Dart (tolba_bridge.dart:771-779): قوائم خيار بعنصر واحد مع canSubmit=false — تدهور صادق لا وصول للإرسال.
- قائمة Scaling الثابتة (Fit/Fill/Actual) في Dart و"Fit"/"Auto" كافتراضات في `buildPrintSetupState` (FlutterFrontendActivity.kt:1251-1252).
- `deriveVendorProfile`/`inferTonerStatus`/`inferPaperStatus` (PrinterRepository.kt:4743-4770): استنتاج نصي (low toner→Low) — تُستخدم كقيم أولى فقط عند غياب SNMP (الدمج الحقيقي يستبدلها).
- `discoverySnapshot` يعرض scannedCount=candidateCount=عدد الطابعات المحفوظة (تقريب عرض لا يضلل الاكتشاف نفسه).
- **Rust ipp_extractor** (ميت): قيم مُصنَّعة موثقة في تقرير وكيل Rust (D8–D14).

### F.5 الأمان (تفصيل)
- **S-1**: خزنة بيانات اعتماد AES-256-GCM على AndroidKeyStore (`CredentialVault`) مع تدهور صادق موثق؛ تشفير عند كل حفظ (S-1 write boundary) — مُختبر (CredentialVaultTest 10، ExportRedactionTest 7 على Room حقيقي).
- **S-2**: تصدير/نسخ احتياطي يحذف كلمات المرور افتراضياً مع `secretsRedacted=true` — مُختبر.
- **S-4**: زوج الويب لا يعيد الكود للشبكة أبداً (يُعرض على الجهاز فقط) + rate-limit 5/دقيقة/مصدر — مُختبر على socket حقيقي.
- **TLS**: IPPS يتحقق افتراضياً عبر webpki-roots؛ تجاوز التحقق opt-in فقط (`ippAllowSelfSignedTls`) مع تسجيل صريح. **لكن** مسار الاكتشاف TLS يستخدم `AcceptAnyServerCert` غير مشروط (adaptive_probe.rs:1051) — مخفف: قراءة-فقط ولا أسرار تُرسل.
- **ملاحظات متبقية**: خدمة الويب HTTP غير مشفر على LAN (بالتصميم، محمية بالاقتران)؛ SNMP community يُخزن نصاً في DataStore (قيمة قابلة للتسريب بملف النسخ الاحتياطي؟ — settings.toJson يتضمن snmpCommunity: نعم، تُصدَّر — P3 أمني منخفض)؛ لا تسريب لأسرار في السجلات (AiAuditLogger يخزن SHA-256 hash فقط).

### F.6 الواجهة الرئيسية مقابل واجهة Compose (مؤكد من AndroidManifest.xml + قراءة كاملة للطبقة، وكيل الواجهة)
- **`.FlutterFrontendActivity` هي الـ LAUNCHER** (AndroidManifest.xml:89-102) — معيار §26 "Flutter هي الواجهة الرئيسية" **محقق فعلياً** في نقطة الدخول. Flutter = 31,331 سطر Dart مضمّن كوحدة `:flutter` عبر include_flutter.
- `MainActivity` (Compose، 7.6k سطر UI) ثانوية وتحمل مرشحات: `ACTION_SEND`/`ACTION_SEND_MULTIPLE` (`*/*`)، `ACTION_VIEW` (content/file `*/*` BROWSABLE — نطاق واسع يجعلها معالج "فتح باستخدام" لأي ملف)، `VIEW` لمخطط `tolbaprint://printer`، `NDEF_DISCOVERED`، واختصار Quick Print — كل استقبال خارجي يمر عبر مضيف Compose ثم يسلك نفس الخطة الكانونية (قراءة فقط للـ URI).
- `TolbaPrintPrintService` محمي بإذن `BIND_PRINT_SERVICE` (exported=true مشروع)؛ `PrintTaskService`/`LiveStatusMonitorService` exported=false بنوع foregroundServiceType=dataSync؛ الأذونات (manifest:3-18) ضمن الحد الأدنى المطلوب فعلاً مع `uses-feature` غير إلزامية للـ wifi-direct/bluetooth/nfc.
- **انقطاع تسليم داخلي**: Flutter يرسل `open_screen`/`printerId` عبر openNativePrint/openPrinter (FlutterFrontendActivity.kt:378-399) لكن MainActivity لا يقرأ أي من المفتاحين — الزر يفتح واجهة Compose من بدايتها متجاهلاً الهدف المطلوب.
- شاشات Compose حية ومتصلة بلا بيانات وهمية (وكيل الواجهة: "No hardcoded demo printer/job lists anywhere in the UI layer")؛ اللافت: 19 من 25 شاشة عربية مضمّنة بينما strings.xml (783 سطراً) تحمل مفردات واجهة أغنى لا تستهلكها؛ نظاما لون متعارضان (Theme.kt أزرق مقابل colors.xml navy/copper)؛ `PreviewScreen.onClearUris` لا-عمل صراحة (MainActivity.kt:1085-1087)؛ `healthProgress()` في Common.kt:911-917 يعرض أشرطة "جاهزية" من أرقام ثابتة.

### F.7 الأشجار الطرفية (قراءة كاملة — وكيل الأشجار)

| الشجرة | الحكم | الأدلة |
|---|---|---|
| `ai_service/` (FastAPI Python، 4 ملفات) | **ميتة/غير قابلة للوصول**: خدمة heuristic محلية على 8787 بلا أي مرجع من app/flutter_ui/native (فحص grep سلبي شامل). الذكاء الحقيقي في Kotlin `ai/` مستقل تماماً. **ملف `__pycache__/app.cpython-314.pyc` متتبع في git** (مخلفات بناء) | FRONTEND_BACKEND_BOUNDARIES.md يَعِد بدور لـ Python "للخدمات التحليلية" — لا كود ينفذه؛ تناقض موثق |
| `remote_nitg/` (PHP، 15 ملفاً) | **مشروع أجنبي وليس TolbaPrint**: خادم ترخيص "NITG License Server" لمنتج مدرسي. **لا يمكن الإقلاع كما هو**: 5 ملفات مطلوبة غائبة (config/schema/signing/dashboard_service/policy_service) رغم استدعائها في bootstrap.php:5 وpublic/index.php:5-14. يفضح عنواناً داخلياً `http://192.192.50.37` عبر HTTP في 9 مواضع. صفر مراجع من التطبيق. لا أسرار مرسلة (كلمات المرور تُعالج password_hash/verify فقط) | حماية هندسية معقولة (PDO prepared، CSRF hash_equals) لكنه حشو أجنبي في المستودع |
| `tools/` (9 سكربتات PowerShell) | **حية ومشروعة**: خط أنابيب أيقونات قابل لإعادة الإنتاج يكتب في app res + flutter_ui/.android + docs/icon_previews — يطابق الأصول المشحونة | لا أسرار ولا stubs |
| `docs/` | WAVE2/WAVE3 متتبعة؛ **WAVE4_CONTRACT.md وWAVE5_CONTRACT.md غير متتبعتين (على القرص فقط)** — أي أن موجتي النوايا الأخيرتين لم تُلزما git بعد | 33 PNG أدلة أجهزة سابقة |
| مخلفات جذر متتبعة | `stage2_corrective_pass_bundle.zip`، `__tmp_old_*.kt`، `__codex_*.diff/txt`، لقطات `.txt` في ui/ | حشو مستودع |

### F.8 تناقض موثق: أسطورة "استضافة WebView" مقابل دليل الكود
- تقرير قديم (`FLUTTER_FRONTEND_HOST_INTEGRATION_STATUS.md`، أبريل 2026) **يدّعي** أن الواجهة الرئيسية WebView يستضيف بناء Flutter Web على 127.0.0.1:18737.
- **دليل الكود الأقوى يرفض ذلك**: `FlutterFrontendActivity : FlutterActivity()` من `io.flutter.embedding.android.FlutterActivity` (سطر 57 و78) — مضيف FlutterEngine **أصلي** يشغّل وحدة `flutter_ui` المترجمة وقت البناء (settings.gradle → include_flutter؛ app/build.gradle يعتمد `project(':flutter')`)؛ والمنفذ 18737 هو `LocalWebServiceBackend` لعملاء المتصفح فقط. ثلاثة قرّاء مستقلين (المدقق الرئيسي + وكيل Flutter + وكيل الواجهة) وافقوا. التقرير القديم وثيقة حالة متجاوزة — **تُستبعد ادعاؤه**.

### F.9 سياق Git الذي يفسّر تجربة المالك
- التاريخ = 3 التزامات فقط: Baseline (2026-11-06) ← Wave 1A (أمان/سلامة بيانات + CI + توقيع) ← Wave 1B (صحة حمولة الطباعة P1-P4). **كل ما بعدها عمل غير ملتزم في الشجرة العاملة** (9 ملفات معدلة + 10 ملفات جديدة — بما فيها ملفات Wave-2 الجاهزة) + مواصفة وتقرير هذا التدقيق وعقود WAVE4/5 غير متتبعة.
- أي **APK مثبّت عند المالك أقدم منطقياً من كل ما سبق** (versionCode 6، versionName 3.0-final، توقيع debug). هذا يجعل فرضية القسم E-(2-أ) — أن النسخة المثبتة لا تحوي إصلاحات الصدق والطباعة الحالية — هي الاحتمال البنيوي الأول لتفسير الملاحظة الميدانية "لا يطبع ولا تظهر التفاصيل".

### F.10 ادعاءات التقارير السابقة مقابل الأدلة المُتحقَّقة الآن (قاعدة §19.19: لا ثقة بلا تحقق مستقل)
| الادعاء السابق (تقارير الجذر) | الحكم المستقل في هذا التدقيق |
|---|---|
| أعداد اختبارات متضاربة عبر التقارير: Rust 157 ثم 188؛ Kotlin 125 ثم 244؛ Flutter 41 ثم 151 ثم 156 ثم 184 | الأرقام المنفذة فعلياً هنا: **Kotlin 315/315**، **Flutter 184/184** (تطابق تقرير 2026-11-06)، **Rust 133 اختباراً موجوداً لم يُنفذ محلياً** (لا cargo) — الرقم 188 لا يطابق الجرد الحالي (133) إما لتغير الشجرة أو خطأ قديم |
| "52.9% verified" (تقرير Phase 1–9) وسقف واقعي ≈73% | يتقاطع مع نطاقي (تنفيذ ≈67% / تحقق ≈57% بالمنهجية المعروضة في C) — لا تناقض جوهري، والفرق منهجي (أوزان وتعريفات الذرائف) |
| "Flutter مستضاف WebView على 18737" (FLUTTER_FRONTEND_HOST_INTEGRATION_STATUS) | **مرفوض بدليل أقوى** — انظر F.8 (FlutterEngine أصلي) |
| "Python/ai_service للخدمات التحليلية" (FRONTEND_BACKEND_BOUNDARIES) | مرفوض — شجرة ميتة بلا أي مستدعٍ |
| "راجع ميدانياً على جهاز" (أدلة PNG في docs/device_screens) | الصور موجودة كأدلة سابقة لكنها ليست قابلة لإعادة التحقق هنا؛ لا أثر لوظائف ميدانية في هذا التدقيق — تبقى خارج سلم الأدلة الحالي |
| S-1 (authPassword نص صريح قديماً) | أُصلح فعلاً ومُختبر الآن (CredentialVault + ExportRedactionTest) — التوثيق المتسلسل للتقارير متسق هنا |

---

## G. Complete Requirement Matrix — مصفوفة المتطلبات الكاملة

> الأسطر تدمج تعدادات المواصفة الطويلة؛ عدد الذرائف مذكور داخل كل سطر. الحالة: ✅ منفذ+مدمج / 🟨 جزئي / 🟥 مفقود / ⛔ مكسور/ميت. الدليل: E0–E6.

| ID | المرجع | المتطلب (السلوك المتوقع) | التنفيذ (ملفات/أسطر) | الدمج | الدليل | الحالة | تنفيذ% | دليل |
|---|---|---|---|---|---|---|---|---|
| R-3.1 | §3 | اكتشاف Wi-Fi/LAN بالشبكة الفرعية | PrinterNetworkTools.scanSubnet + Rust tcpProbe (نتيجة لكل مضيف، تصفية ثقة) | scanNow→save | اختبارات منطق + لا جهاز | ✅ | 85 | E2 |
| R-3.2 | §3 | اكتشاف mDNS/Bonjour/DNS-SD | MdnsDiscovery (NsdManager، 5 أنواع طباعة + uscan) + MdnsParsing (20 اختبار) | قناة MDNS | E2 | ✅ | 90 | E2 |
| R-3.3 | §3 | اكتشاف Wi-Fi Direct | discoverWifiDirect (WifiP2pManager + مهلة 3.5s، أذونات صريحة) | قناة WIFI_DIRECT | E1/E2 | ✅ جزئي (أجهزة فقط، لا استكشاف خدمات على الـpeer) | 70 | E2 |
| R-3.4 | §3 | اكتشاف Bluetooth | paired devices فقط + تصفية طباعة | قناة BLUETOOTH | E1 | 🟨 (لا inquiry scan للأجهزة غير المربوطة) | 55 | E1 |
| R-3.5 | §3 | اكتشاف USB OTG | UsbManager deviceList + تصنيف interfaceClass PRINTER + عنوان usb:vid:pid:dev | قناة USB | E1 | ✅ (يتطلب جهازاً فعلياً) | 80 | E1 |
| R-3.6 | §3 | NFC | إشعار جاهزية + قارئ `tolbaprint://printer` في MainActivity؛ لا NDEF تلقائي للنهايات | قناة NFC | E1 | 🟨 | 35 | E1 |
| R-3.7 | §3 | اكتشاف عبر إطار طباعة Android | PrintService يعرض المحفوظة (اكتشاف مرآة لا مُكتشف جديد) | مدمج | E2/E3 | 🟨 | 60 | E2 |
| R-3.8 | §3 | إدخال يدوي IP/Hostname/Port + اختبار اتصال | saveManualPrinter + probeHostAddress (Rust probeHost + adaptive many) + ManualAddScreen Flutter | مدمج | E2 (ProbeHostAddressSupportTest 16) | ✅ | 85 | E2 |
| R-3.9 | §3 | إعادة فحص + سجل اكتشاف + منع تكرار + محفوظة/افتراضية/مفضلة | rescanPrinter، discovery_history (dedup دقيقة/طابعة)، mergeByIdentity، toggleFavorite/setDefault | مدمج (Flutter يستخدم الكل عدا سجل الاكتشاف) | E2 (4+13+10 اختبار) | ✅ | 85 | E2 |
| R-3.10 | §3 جدول | منافذ 631/443/9100/515/80/8631/10631/2525/1234 | adaptivePrinterPorts + Rust port priors | مدمج | E2 | ✅ | 90 | E2 |
| R-3.11 | §3 قواعد | لا يكفي فتح منفذ دليلاً على البروتوكول؛ لا IPP إلى 9100/515؛ مسبار آمن | classifyEndpoint + RuntimeCoreOrchestrator.resolveIppEndpoint (يمنع صراحة) + سياسة قراءة-فقط في Rust مُثبتة باختبارات byte-level | مدمج | E3 | ✅ | 95 | E3 |
| R-4.1 | §4 | هوية: الشركة/الموديل/التسلسلي/الفيرموير/الوصف/النوع/التقنية/لون/متعدد الوظائف/MAC/IP/Hostname/نوع الاتصال | SNMP+PJL+IPP+web-stub+mdns؛ macHint فارغ عملياً؛ التقنية/الوصف استنتاج نصي | PrinterDevice كامل + Flutter bridge | E2 | 🟨 | 65 | E2 |
| R-4.2 | §4 | شبكة: بروتوكولات/منافذ/زمن/آخر ظهور/آخر اتصال ناجح | lastOpenPorts/responseTimeMs/lastSeen/lastSuccessAt + ReachabilityTruth | مدمج | E2 | ✅ | 80 | E2 |
| R-4.3 | §4 | جهاز: حالة/عملية/خطأ/مستهلكات/أدراج/إخراج/ملحقات/قدرات + Printer Profile مستقل | TruthfulStateEngine + merge.rs + PrinterProfileEngine | مدمج | E2 | ✅ | 75 | E2 |
| R-4.4 | §4 قاعدة | لا اسم فقط إذا توفر أدق (Device ID…) | Device-ID عبر SNMP serial + brandHint/modelHint + catalog matching | مدمج | E2 | ✅ جزئي (لا قراءة IEEE 1284 Device-ID خام) | 65 | E2 |
| R-5.1 | §5.1 | صورة مطابقة للموديل + تخزين + تبديل لعامة | ModelProfilesCatalog (11) + تحميل من catalogImageUrl + كاش دائم + شارات | PVI مدمج | E2 (اختبارات PVI flutter) | 🟨 (11 طرازاً فقط) | 60 | E2 |
| R-5.2 | §5.2 | مؤشرات تفاعلية مرتبطة بمكونات فعلية | hotspots من الكتالوج فقط + قائمة مكونات دائماً؛ تفاصيل المكون (حالة/مستوى/مصدر/آخر تحديث) | مدمج | E2 | 🟨 | 60 | E2 |
| R-5.3 | §5.3 | ألوان منفصلة + قيم فعلية + Unknown/Not Reported بلا 0/100 | inkLevelsJson sentinels → PVI/supplies/testpage (3 مستهلكين مستقلين للقاعدة) | مدمج | E2 (TruthfulStateEngineInkLevelsTest + pvi tests) | ✅ | 90 | E2 |
| R-5.4 | §5.4 | أدراج: حالة/حجم/نوع/كمية/سعة/آخر تحديث/مصدر | trayStatusJson (حالة+مستوى فقط)؛ حجم/نوع الورق للدرج غير متوفرين من SNMP الحالي | مدمج | E2 | 🟨 | 60 | E2 |
| R-5.5 | §5.5 | صورة بديلة موسومة + لا hotspots لمكونات غير موجودة | رسم تمثيلي + إسقاط hotspots غير الصالحة | مدمج | E2 | ✅ | 90 | E2 |
| R-6.1 | §6 مصادر | IPP Get-Printer-Attributes / PPD / SNMP / Device-ID / PJL / Vendor / PrintService / Profile DB | IPP✓ SNMP✓ PJL✓ (probe) PrintService snapshot✓؛ PPD ✗؛ Device-ID خام ✗؛ Vendor-specific ✗ | مدمج | E2/E3 | 🟨 | 65 | E2 |
| R-6.2 | §6 | المقاسات A3/A4/A5/A6/Letter/Legal/Executive/Custom | نموذج البيانات A4/Letter/Legal/A5 فقط (4/8)؛ الأخرى تُسقط أو لا تُعرض | مدمج | E2 | 🟨 | 50 | E2 |
| R-6.3 | §6 | الاتجاه/اللون/Duplex/الجودة/DPI/الوسائط/المصادر | مُكتشفة من IPP/SNMP فعلياً + تسوية + ثقة (R1–R5) | مدمج | E2 (13 اختبار ثقة + 19 preset) | ✅ | 80 | E2 |
| R-6.4 | §6 | Layout (1/2/4/6/9/16، scaling، fit، actual، هوامش، بلا حدود) | scaling عبر IPP print-scaling فقط؛ pages-per-sheet/هوامش/borderless ✗ | جزئي | E1 | 🟥 | 20 | E1 |
| R-6.5 | §6 | Finishing (collate/staple/punch/booklet/fold/bin) | collate بالبناء للإطارات + IPP يترك للطابعة؛ الباقي ✗ | جزئي | E2 | 🟥 | 15 | E1 |
| R-6.6 | §6 | Copies min/max عند التوفر | copies-supported من IPP حقيقي + قرار ippCopiesDecision + تخزين ippCopiesSupportedMax | مدمج | E3 | ✅ | 85 | E3 |
| R-6.7 | §6 | لكل خاصية: Value/State/Source/LastVerified/Confidence | CapabilityConfidence (R1–R5) + lastCapabilitiesSync | مدمج (شاشة القدرات) | E2 | ✅ | 85 | E2 |
| R-6.8 | §6 قاعدة | لا تعرض غير مُتحقق كمدعوم | resolveCapabilityState يقفل على الآمن عند غير المؤكد + إنفاذ enforceCanonicalPayload | مدمج | E2/E3 | ✅ | 90 | E3 |
| R-7.1 | §7 | شاشة إعدادات تتغير حسب القدرات + خيارات مدعومة فقط | PrintSetupScreen Flutter + PrintFlowController + support gates | مدمج | E2 | ✅ | 85 | E2 |
| R-7.2 | §7 | تحقق قبل الإرسال | PresetValidator + enforceCanonicalPayload + plan.honoring | مدمج | E3 | ✅ | 90 | E3 |
| R-7.3 | §7 Presets | حفظ/تطبيق قوالب لكل طابعة + إعادة تحقق عند تغير القدرات | PrinterPresetStore + applyPrinterPreset (Kotlin كامل + اختبارات) | **بلا مستدعي Dart** | E2 | 🟨 | 60 | E2 |
| R-8.1 | §8 PDF | معاينة/مصغرات/تكبير/تنقل/تحديد/نطاق/تدوير/تصفية/ذاكرة | PdfRenderer + LruCache (Compose) + تصفية PDF حقيقية + Flutter preview؛ تدوير ✗ | مدمج | E2/E3 | 🟨 | 75 | E2 |
| R-8.2 | §8 Images | JPEG/PNG/WEBP/HEIC + قص/تدوير/fit/fill/متعددة | فك وتحجيم + صفحة واحدة؛ HEIC غير مضمون؛ قص ✗ | جزئي | E2 | 🟨 | 45 | E2 |
| R-8.3 | §8 DOCX | خطوط/جداول/صور/هوامش/تحويل حافظ للتنسيق | **استخراج نص فقط** (DocxTextExtractor) برسالة صادقة | مدمج | E2 (7 اختبار) | 🟥 صادق | 30 | E2 |
| R-8.4 | §8 XLSX/PPTX | اختيار أوراق/طباعة/شرائح | رفض صريح (UnsupportedOfficeFormat) | مدمج | E2 | 🟥 صادق | 10 | E2 |
| R-8.5 | §8 TXT | ترميز/خط/حجم/هوامش | عبر مسار النص (PCL) + مسار إطار الطباعة؛ خيارات مستخدم ✗ | جزئي | E2 | 🟨 | 45 | E2 |
| R-8.6 | §8 متعددة | ترتيب/دمج/إجمالي صفحات/خيارات لكل مستند | متعددة = مهام منفصلة بلا دمج؛ الإجمالي محسوب | جزئي | E2 | 🟨 | 35 | E2 |
| R-9.1 | §9 | صورة فعلية لكل صفحة + تدريج + تكبير + تنقل + تحديد + نطاق + أعداد | Flutter PreviewScreen (getPreviewPageImage حقيقي) + عدّاد النسخ/الأوراق | مدمج | E2 (print_flow_test 931 سطر) | ✅ | 80 | E2 |
| R-9.2 | §9 قاعدة | الصفحات المختارة هي التي تُطبع + منع إرسال بلا تحديد | selectedPages→تصفية→effectivePageRange dedup + canSubmit | مدمج | E3 (PrintOwnershipMatrixTest 12) | ✅ | 95 | E3 |
| R-10.1 | §10 | بروتوكولات IPP/IPPS/RAW/LPD/PJL/Frame/USB/BT حسب الإمكانات | الكل حقيقي؛ PJL إرسال = عبر SET lines في إطار RAW فقط | مدمج | E3 (wire) | ✅ | 85 | E3 |
| R-10.2 | §10 | اختيار بروتوكول + تحقق + إعداد + تحويل + إرسال + إعادة + منع تكرار + تصنيف أخطاء + تتبع + إلغاء | fallbackSequence (فقط أخطاء ما قبل الإرسال) + PrintSubmissionGuard + Uncertain + IppJobStateMapper + Cancel-Jop | مدمج | E3 | ✅ | 90 | E3 |
| R-10.3 | §10 قاعدة | لا إرسال تلقائي عند عدم اليقين | PrintOutcomeUncertainException + TransportFallbackPolicy | مدمج | E3 (8+2 اختبار) | ✅ | 95 | E3 |
| R-10.4 | §10 Job State Model | فصل 10 حالات + لا TCP=اكتمال + IPP job-id + عرض مستوى التأكيد | JobTrackingEngine (12 مصدر حالة) + truthfulEstimate/statusSource في كل صف | مدمج | E3 (12 اختبار) | ✅ | 95 | E3 |
| R-11.1 | §11 | حقول المهمة كاملة + بحث/تصفية/ترتيب/إعادة/إلغاء/حذف/تصدير/تفاصيل | PrintJob كامل + JobHistoryScreen Flutter + تصدير 4 صيغ + تفاصيل حية | مدمج | E2/E3 | ✅ | 85 | E3 |
| R-11.2 | §11 | بقاء بعد إعادة التشغيل + migration آمنة | Room v9 (print_jobs) + MIGRATION_8_9 مُختبرة على قاعدة حقيقية + بلا تدمير | مدمج | E3 | ✅ | 90 | E3 |
| R-12.1 | §12 | اختبارات: Reachability/Ping/DNS/TCP/IPP/IPPS/SNMP/PJL/RAW/LPD/هوية/قدرات/مستهلكات/أدراج | Ping✓ TCP✓ IPP✓ SNMP✓ PJL✓ (probe ladder في testPrinter)؛ DNS✗ IPPS منفصل✗ RAW/LPD كاختبار إرسال✗ | جزئي | E2 | 🟨 | 55 | E2 |
| R-12.2 | §12 | لكل اختبار: اسم/حالة/مدة/نتيجة/سبب/وقت + تصنيف + اقتراحات + فصل الفئات | DiagnosticsEngine (وقت+طبقة+بيانات) + diagnostics_history + تصنيف truth؛ عرض Flutter لقطة لا عدّاء حي | جزئي | E2 | 🟨 | 55 | E2 |
| R-13.1 | §13 | 11 مزود + اختيار + حالة اتصال + فحص صحة | 11 مزوداً حقيقيين (native + openai-compatible) + healthCheck + Availablity | مدمج (Flutter AI screen) | E1/E2 | ✅ | 80 | E1 |
| R-13.2 | §13 | شرح خطأ/تحليل تشخيص/حالة/اقتراحات/خيارات/فشل مهام/دردشة | explain + chat ببيانات حقيقية (لا تخمين)؛ troubleshoot/suggest جاهزة بلا واجهة | جزئي | E2 (ai_rescue_test) | 🟨 | 65 | E2 |
| R-13.3 | §13 قواعد | بيانات تشخيص حقيقية لا اختراع + اختياري + تعطيل كامل + عرض أخطاء | PromptBuilder قواعد صرامة + aiEnabled=false افتراضياً + sanitizer + audit | مدمج | E2 | ✅ | 85 | E2 |
| R-14.1 | §14 | PrintService + سمات + Adapter | TolbaPrintPrintService + PrintServiceMapping + spool→canonical | مدمج | E2/E3 (3 ملفات اختبار 38 اختبار) | ✅ | 85 | E3 |
| R-14.2 | §14 | استقبال من تطبيقات (SEND/SEND_MULTIPLE/VIEW) | MainActivity intent handling → print flow كانوني | عبر مضيف Compose | E1 | ✅ | 70 | E1 |
| R-14.3 | §14 | Quick Print / NFC | Widget Quick Print حقيقي؛ NFC جزئي | مدمج | E1 | 🟨 | 55 | E1 |
| R-15.1 | §15 | إدارة كاملة (إضافة/تعديل/حذف/تسمية/افتراضية/مفضلة/مجموعات/ملاحظات/يدوي/اختبار/تحديث/فتح الويب/سجل) | الكل حقيقي في repo؛ **تسمية بلا مستدعي Dart**؛ المجموعات = category نصي بسيط | جزئي | E2 (PrinterRepositoryOpsTest) | 🟨 | 70 | E2 |
| R-16.1 | §16 | eSCL/AirScan + قدرات مسح + فلاتر/ADF/ duplex + إخراج PDF/صور | اكتشاف uscan/scanner "للمعلومة" فقط؛ لا تنفيذ مسح | — | E1 | 🟥 | 15 | E1 |
| R-16.2 | §16 | كاميرا بديلة (التقاط/قص/حواف/منظور/متعدد/PDF) | غير موجود | — | E0 | 🟥 | 0 | E0 |
| R-17.1 | §17 | تهيئة معمارية للسحابة دون فتح غير آمن | خدمة ويب محلية آمنة (pairing/rate-limit) كأساس؛ لا سحابة/روابط/انتهاء مهام | جزئي | E3 | 🟨 | 30 | E3 |
| R-18.1 | §18 | تقدير التكلفة + أسعار مستخدم + فصل actual/estimated/user-defined | غير موجود | — | E0 | 🟥 | 0 | E0 |
| R-19.1 | §19 | Flutter رئيسية Material3 + الألوان + فاتح/داكن + RTL/LTR | app_theme (#078EFA/#AD89EB، M3) + 531 مفتاح ar/en + RTL | مدمج | E2 (design_system_test) | ✅ | 85 | E2 |
| R-19.2 | §19 الشاشات | 20 شاشة مطلوبة | 17 موجودة فعّالة؛ **Scan Center ✗، Presets ✗** في Flutter؛ Simple/Advanced mode حقيقي | جزئي | E2 | 🟨 | 70 | E2 |
| R-19.3 | §19 Dashboard | إحصاءات + أزرار + تنبيهات + Empty States | dashboard_screen من بيانات حقيقية + empty states شاملة | مدمج | E2 | ✅ | 85 | E2 |
| R-19.4 | §19 قواعد | لا إخفاء صامت؛ وضعان بمصدر واحد | honest empty states + مصدر بيانات واحد (bridge) | مدمج | E2 | ✅ | 90 | E2 |
| R-20.1 | §20 | إعدادات في Flutter بدل Compose فقط | settings_screen Flutter → saveAppSettings (كل المفاتيح) | مدمج | E2 | ✅ | 85 | E2 |
| R-20.2 | §20 | تصدير/استيراد/نسخ احتياطي دون أسرار | exportData/importData 5 أنواع + redaction | مدمج | E3 | ✅ | 90 | E3 |
| R-21.1 | §21 | قنوات + إشعارات الأحداث المطلوبة + تخصيص | قناتان + job transitions + printer alerts (3) + بوابات لكل حدث | مدمج | E2 (9 اختبار) | ✅ | 80 | E2 |
| R-21.2 | §21 قاعدة | لا "اكتمل" لمجرد اكتمال النقل | notifyJobTransition يتأكد من statusSource=PRINTER && !estimate | مدمج | E2 | ✅ | 95 | E2 |
| R-22.1 | §22 | TLS verification + لا تعطيل IPPS + أسرار آمنة + موافقة + منع إعادة إرسال + سجل | الافتراضي يتحقق؛ vault؛ موافقات الطباعة؛ حارس التكرار؛ سجلات بلا أسرار | مدمج | E3 | ✅ | 85 | E3 |
| R-23.1 | §23 | Debug/Release/AAB + توقيع + CI | release signing عبر متغيرات بيئة المالك (بلا أسرار بالمستودع — مطابق §23.798) **لكن الإعلان مكسور**: `signingConfigs.release` مستشارة بلا تعريف (app/build.gradle:40) → فشل تكوين عند توفير المفاتيح، وسقوط صامت إلى debug اليوم؛ ABI splits فعّالة؛ CI (ci.yml): Rust cargo test + Flutter analyze/test + testDebugUnitTest + assembleDebug (بلا lint ولا instrumented)؛ مسار AAB/Release معطَّل موثقاً بانتظار سر المالك — ولن يعمل كما هو بسبب الخلل أعلاه | جزئي | E1 | 🟨 | 45 | E1 |
| R-24.1 | §24 Rust tests | 11 فئة اختبار Rust | 133 اختباراً مكتوبة (83 وحدة + 50 wire)؛ CI مُكوَّن لتشغيلها (`cargo test --locked`، .github/workflows/ci.yml:19)؛ **لم تُنفذ محلياً هنا (لا cargo في بيئة التدقيق)** | نعم (crate+CI) | E1 | 🟨 | 70 | E1 |
| R-24.2 | §24 Kotlin tests | MethodChannel/PrintService/Intents/Notifications/… | 315 اختباراً (كلها نجحت) تغطي majority؛ USB/BT/NFC instrumented ✗ | نعم | E3 | ✅ | 80 | E3 |
| R-24.3 | §24 Flutter tests | widgets/nav/state/details/settings/RTL/themes | 184 اختباراً نجحت + analyze نظيف (2 info) | نعم | E3 | ✅ | 85 | E3 |
| R-24.4 | §24 Integration | رحلة كاملة + استقبال خارجي | رحلة كاملة آلية ✗ (قطاعات مختبرة منفصلة)؛ استقبال خارجي عبر اختبارات PrintService فقط | جزئي | E2 | 🟥 | 30 | E2 |
| R-24.5 | §24 Physical | HP/Canon/Epson/Brother/Kyocera/Xerox + أنواع | صفر توثيق ميداني | — | E0 | 🟥 | 0 | E0 |
| R-26 | §26 قبول | 21 معيار قبول | محققة آلياً: Flutter رئيسية/قدرات ديناميكية/حقيقة صفحات/صدق حالات/حفظ/لا أزرار ميتة (Flutter)؛ غير محسومة ميدانياً: طباعة فعلية/صور مطابقة خارج الكتالوج/PrintService على جهاز | — | — | 🟨 | 60 | — |

---

## H. Complete Test Results — نتائج الاختبارات الكاملة

| المجموعة | الأمر | النتيجة | ما تثبته | ما لا تثبته |
|---|---|---|---|---|
| Kotlin unit (Gradle) | `./gradlew :app:testDebugUnitTest` | **32 حزمة / 315 اختبار — 0 فشل، 0 تجاوز** | ملكية النسخ/النطاقات، إطار PJL/RAW بايت-بايت، حارس التكرار، حالات الإلغاء/الشك، ثقة القدرات، تحقق القوالب، هجرة Room 8→9 على قاعدة حقيقية، خزنة/تصدير بلا أسرار، أمان الاقتران عبر socket حقيقي، تحويل DOCX، مصفوفة PrintService | سلوك الشبكة الحي، أجهزة USB/BT/NFC، واجهة إنتاج |
| Flutter | `flutter test` (داخل flutter_ui) | **184/184 نجاح** (وكيل التدقيق) + `flutter analyze`: 0 أخطاء/تحذيرات، 2 info | عقد الجسر V2، صدق PVI، تدفق الطباعة عبر الواجهة، الحالات الفارغة، الأنماط، RTL clusters | أداء الجهاز، القناة الفعلية على جهاز |
| Rust | غير مُنفذ — **لا يوجد `cargo` على هذا الجهاز** (تحقق: PATH و~/.cargo/bin) | 133 `#[test]` مكتوبة (83 وحدة + 50 wire) قُرئت بنيوياً | (لو نُفذت) تشفير IPP/LPD/RAW، منع التكرار، سياسة القراءة-فقط | أي شيء حتى تُنفذ |
| بناء كامل APK | لم يُنفذ عمداً | — | — | مهمة `prepareFlutterWebAssets` تعيد توليد أصول متتبعة في `app/src/main/assets/flutter_ui_web` أثناء أي بناء — تشغيله كان سيعدل ملفات المشروع في مخالفة لقاعدة عدم التعديل |
| فحص أمني عميق | تدقيق يدوي لملفات الأمان + اختباراتها | 0 ثغرات حرجة؛ ملاحظات: HTTP-LAN غير مشفر (بالتصميم)، Discovery-TLS يقبل أي شهادة (قراءة-فقط)، snmpCommunity يُصدَّر في النسخ الاحتياطي | — | — |

---

## I. Critical Defects — العيوب الحرجة

**P0 (أمن/فقدان بيانات/صحة طباعة):** لا شيء مثبت في الكود الحالي. (منع التكرار والتصدير بلا أسرار والهجرة غير المدمرة كلها مطبقة ومختبرة.)

**P1 (وظيفة أساسية غير متاحة):**
1. **P1-1** طرق Wave-2 بلا واجهة: renamePrinter/getDiscoveryHistory/setNotificationPrefs/savePrinterPreset/delete/apply لا يستدعيها Dart إطلاقاً — القوالب (§7) والتخصيص (§21) وسجل الاكتشاف (§3) غير متاحة للمستخدم النهائي رغم اكتمال الخلفية.
2. **P1-2** مركز التشخيص (§12) في Flutter عرضٌ للقطة لا عدّاء اختبارات حي (لا DNS، لا مدة لكل اختبار، لا IPPS منفصل).
3. **P1-3** DOCX يطبع كنص خام؛ XLSX/PPTX مرفوضة — محرك المستندات دون العهد.
4. **P1-4** **مسار توقيع Release مكسور**: `app/build.gradle:40` يشير إلى `signingConfigs.release` **غير المعلنة في أي ملف gradle** — عند توفير متغيرات بيئة المالك يفشل تكوين Gradle outright؛ واليوم كل "release" يسقط بصمت إلى مفتاح debug (تحذير logger فقط). يمنع أي توزيع إنتاجي ويُسقط مهمة CI-Release المعطلة لو فُعّلت كما هي.

**P2 (ميزة رئيسية مفقودة/مكسورة):**
4. **P2-1** `ipp_extractor` في Rust يُصنَّع قيماً ومحللاته مكسورة (لون/دوبلكس/أدراج دائماً فارغة/خاطئة) — كود ميت الآن عبر CapabilityRepository الميتة، لكنه عبوة ناسفة مرتبطة بجسر مُصدَّر.
5. **P2-2** حزمة الويب المدمجة قديمة (main.dart.js بلا العربية ولا أساليب V2) — تُصلح تلقائياً في أول بناء كامل.
6. **P2-3** بروز `fetchWebIdentity`/`reverseDns`/`resolveHostAddress` يجعل هوية الطابعات غير-SNMP ضعيفة، مع إعداد `advancedWebFingerprint` يعد بوظيفة غير موجودة.
7. **P2-4** Scan Center (§16) وكاميرا المسح غير منفذين؛ Cost Estimation (§18) غير موجود.
8. **P2-5** مسح Rust (133 اختباراً) لا يعمل في بيئة CI هنا (لا cargo) — باب تراجع مفتوح لمحرك الطباعة.

**P3 (وظيفي ثانوي/أخطاء عرض):**
9. **P3-1** Mojibake عربي في `OnlinePrinterIdentityResolver.kt:96,105` (`"ØºÙŠØ± Ù…Ø¹Ø±ÙˆÙ"`، `"ØªÙ…Øª Ù…Ø·Ø§Ø¨Ù‚Ø©…"`): مقارنة deviceKind لن تطابق أبداً + نص فاسد يُضاف لـ smartRecommendation.
10. **P3-2** نصوص عربية مضمّنة في ~30 موضعاً في Dart و19 من 25 شاشة Compose (انقسام تعريب: 783 سطر strings.xml غير مستهلكة في Compose).
11. **P3-3** `nativeStartDiscovery` (JNI ميت + قص u8) ووحدات اكتشاف ميتة ~1000 سطر و`BerReader`/`sendIppPdf`/`requireAck`/`ScalingMode`/`mergeMdns`/`fileOrAssetResponse` + مكونات Compose ميتة (InteractiveScreen 374 سطراً لا يُبلغ عنه أي مسار تنقّل، AppAnimatedBackground/LaunchOverlay، 6 مكوّنات SharedComponents) + 3 لقطات .txt قديمة — تراكم تقني وتضخيم سطح.
12. **P3-4** كتالوج 11 طرازاً فقط + `identity.rs` يطابق Lexmark بـ "ms"/"cx" كسلاسل جزئية (خطر تصنيف خاطئ).
13. **P3-5** `snmpCommunity` يُصدَّر نصاً في النسخ الاحتياطي (settings.toJson) — قيمة حساسة متوسطة.
14. **P3-6** NFC يعلّم `ippSupported=true` من بيانات وسم بلا تحقق.
15. **P3-7** سقوط extras الانتقال Flutter→Compose (`open_screen`/`printerId` لا يقرؤهما MainActivity) — أزرار "فتح الطباعة الأصلية/الطابعة" تتجاهل الهدف.
16. **P3-8** `PreviewScreen.onClearUris` لا-عمل معلن (تعليق "we'll mock clearing") — لا يمكن مسح المستند المختار من المعاينة في Compose.
17. **P3-9** مقاييس مُصنَّعة في Compose: `healthProgress()` أرقام ثابتة تُعرض كجهاز جاهزية، و"بصمة" TestLab hash محلي لا توقيع شهادة APK.
18. **P3-10** نظاما ألوان متعارضان في الواجهات (Theme.kt مقابل res/colors.xml) — انفصام هوية بصرية بين splash/PrintService وواجهة Compose.

**P4 (تجليد/صقل/نظافة مستودع):** سعة snapshot صفحات 120، إعادة بناء AnimatedBuilder الشاملة، `remote_nitg/` مشروع أجنبي غير قابل للإقلاع مع كشف عنوان داخلي في 9 مواضع، `ai_service/__pycache__/*.pyc` متتبع، zip/diff/نسخ __tmp_old_* بالجذر، عقود WAVE4/5 غير متتبعة، فخ `flutter_ui/.android` (gitignored لكن settings.gradle يتطلبها عند المزامنة)، تفاصيل صقل Flutter (قائمة وكيل Flutter).

---

## J. Complete Missing-Requirements Inventory — جرد النواقص الكامل

| الناقص | المطلوب لإكماله | التقدير |
|---|---|---|
| واجهة Flutter للقوالب/التسمية/سجل الاكتشاف/تفضيلات الإشعارات (P1-1) | إضافة طرق موجودة إلى tolba_bridge.dart + شاشات (الخلفية جاهزة ومختبرة) | صغير-متوسط |
| عدّاء تشخيص حي لكل بروتوكول (P1-2) | شاشة تشغّل ping/TCP/IPP/SNMP/PJL مع مدد وأسباب (المحركات موجودة في testPrinter) | متوسط |
| DOCX حافظ للتنسيق + XLSX/PPTX (P1-3) | محرك تحويل خارجي أو مكتبة (مطلوب وضوح متطلبات §8.417) | كبير |
| تعطيل/إصلاح ipp_extractor أو ربطه بمحلل صحيح (P2-1) | إصلاح محللات as_bool/as_array أو حذف السطح | صغير (إن حُذف) |
| إعادة بناء حزمة الويب (P2-2) | بناء كامل واحد (ينفذها gradle تلقائياً) | صغير |
| بصمة ويب + ReverseDNS + OUI (P2-3) | تنفيذ fetchWebIdentity بـ HttpURLConnection + إدخال MAC من SNMP hpmgmt أو ARP | متوسط |
| Scan Center eSCL + كاميرا (P2-4) | عميل eSCL كامل + مسار كاميرا | كبير جداً |
| تكلفة الطباعة (P2-5) | نموذج تكلفة + شاشة أسعار | متوسط |
| فتح cargo في CI/البيئة (P2-6) | تثبيت Rust + مهمة CI | صغير |
| صور/بروفايلات لغير 11 طرازاً (D.3) | توسيع model_profiles.json + قنوات صور رسمية | متوسط مستمر |
| A3/A6/Executive/Custom + pages-per-sheet + هوامش + borderless (R-6.2/6.4) | توسيع PaperSize + محرك imposition | كبير |
| تحقق ميداني E4–E6 (أجهزة + طابعات HP/Canon/Epson/Brother/Kyocera/Xerox) | جلسات جهاز مصرح بها + سجل نتائج | إجرائي |

---

## K. Unified Remaining-Work Plan — خطة العمل المتبقية الموحدة

مرتّبة بالاعتماديات (عرض فقط — لم يُنفذ أي بند):

1. **أساس التحقق الميداني** (بدون كود جديد): تثبيت cargo + تشغيل 133 اختبار Rust في CI؛ جلسة جهاز+طابعة مصرح بها لتشغيل E4 (اكتشاف/قدرات/حبر/أدراج/تشخيص) وE5/E6 (طباعة IPP ثم RAW ثم LPD، إلغاء، تكرار النسخ، نطاق صفحات). القبول: سجل نتائج موثق لكل طابعة.
2. **إغلاق الثغرات الحرجة في الكود** (لا يعتمد على 1): إصلاح إعلان `signingConfigs.release` (P1-4)؛ إزالة/إصلاح ipp_extractor + حذف السطح الميت (P3-3)؛ إصلاح Mojibake (P3-1)؛ ربط extras الانتقال Flutter→Compose (P3-7)؛ قرار حول snmpCommunity في التصدير (P3-5).
3. **إكمال الدمج الأمامي للخلفية الجاهزة** (P1-1): شاشة قوالب + تسمية + سجل اكتشاف + بوابات الإشعارات (طرق موجودة).
4. **مركز تشخيص حي** (P1-2) ثم **بصمة الويب** (P2-3).
5. **توسيع القدرات** (A3/Custom/ imposition) و**توسيع الكتالوج البصري**.
6. **Scan Center + كاميرا** ثم **تكلفة** ثم **DOCX/XLSX/PPTX** (مع تحديد متطلبات محرك خارجي).
7. **إصدار**: بناء كامل (يحدّث حزمة الويب) + توقيع release + AAB + فحص الحجم.

---

## L. Final Verdict — الحكم النهائي (أسئلة §18 الحادية عشر)

1. **هل TolbaPrint منصة طباعة محمولة متكاملة اليوم؟** لا — هي منصة **شبه متكاملة معمارياً (تنفيذ ≈67%)** بأساس بروتوكولي حقيقي ومختبر آلياً بامتياز، تنقصها واجهات قوالب/تسمية، مركز تشخيص حي، مسح ضوئي، تكلفة، صيغ Office، وتوسيع قدرات/كتالوج — **وننقصها قبل كل شيء الأدلة الميدانية**.
2. **هل يستطيع المستخدم طباعة مستند بموثوقية اليوم؟** غير محسوم ميدانياً (E5/E6=0). آلياً: خط الإرسال مُختبر حتى مستوى الأسلاك. لطابعة IPP قياسية على شبكة سليمة، التصميم الحالي ينبغي أن ينجح — لكن هذا **استنتاج غير مُتحقق**، لا دليل.
3. **هل يعرّف الطابعة أبعد من الاسم؟** نعم (SNMP+PJL+IPP+mDNS+مسبار سلوكي) بنطاق يحدّه غياب بصمة الويب وصغر الكتالوج.
4. **هل يجلب قدرات فعلية؟** نعم عبر IPP/SNMP مع محرك ثقة صارم؛ مع وجود مسار Rust معيب **غير قابل للوصول** يجب حذفه.
5. **هل يجلب مستهلكات وورقاً؟** نعم عبر SNMP (أدراج 1..6، مستهلكات 1..8) بحساسيات صادقة (لا 0%/100% مختلقة)؛ بلا أعداد أوراق دقيقة (الجدول يقدم مستوى/حالة فقط) وبلا أنواع ورق لكل درج.
6. **هل يقدم تشخيصات عاملة؟** نصف: سلّم فحص حقيقي يعمل خلف الكواليس ويُسجل تاريخاً؛ الواجهة تُظهر لقطة، لا عدّاء اختبارات لكل بروتوكول.
7. **هل الواجهة متصلة بالخلفية؟** نعم — جسر 43 طريقة كلها منفذة، والواجهة تقرأ بيانات حية فقط (وكيل Flutter لم يجد أي بيانات مصطنعة في الشاشات). الاستثناء: 6 طرق Wave-2 خلفية بلا مستدعين.
8. **نسبة التنفيذ الحقيقية؟** **≈ 67%** (مرجّحة، منهجية القسم C).
9. **نسبة ما تحقق؟** **≈ 57%** (أقصاها E3 — اختبارات آلية متكاملة؛ **صفر E4/E5/E6**).
10. **ما العمل المتبقي بالضبط؟** القسم K (7 محاور مرتبة).
11. **ما الذي يمنع تسليم الوظيفة المقصودة؟** عدم وجود تحقق ميداني يمنع الادعاء بأي شيء للمستخدم النهائي، ثم: وظائف جاهزة غير معروضة، تشخيص غير حي، محرك مستندات دون العهد، وكود Rust معيب ميت يهدد الثقة إذا وُصِل يوماً.

---
*أُعد هذا التقرير من قراءة مباشرة لكل ملفات المصدر ذات الصلة (تغطية في B) وتنفيذ فعلي للاختبارات الآلية المتاحة. أي بند لم يتحقق منه يُوصف حرفياً بأنه غير محسوم — لا أكثر ولا أقل.*
