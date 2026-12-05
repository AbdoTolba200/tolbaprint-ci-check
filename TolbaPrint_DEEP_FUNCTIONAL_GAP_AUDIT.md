# TolbaPrint Deep Functional Gap Audit

تاريخ التدقيق: 2026-11-18

هذا تدقيق وظيفي للكود الحالي، وليس قائمة اقتراحات ميزات جديدة. تم تتبع المسارات الظاهرة في Flutter إلى Kotlin وRoom وRust حيث أمكن، مع التمييز بين بيانات الجهاز، وبيانات قاعدة البيانات، وبيانات الكتالوج الثابتة.

## ملاحظة تنفيذية

تم أثناء هذا التدقيق إصلاح عيبين حرجين:

1. الضغط على بطاقة طابعة مكتشفة كان يغيّر `selectedPrinterId` فقط ولا ينقل المستخدم إلى الخطوة التالية. أصبح الضغط ينقل إلى `PrintSetup` عند وجود ملف، أو `PrinterDetails` عند عدم وجود ملف.
2. نتيجة تسليم البيانات دون دليل من الطابعة كانت تُحفظ كـ`SUCCESS/COMPLETED`. أصبحت حالة `UNKNOWN` غير نهائية، ولا تدخل عدادات النجاح أو وقت الإتمام أو إشعار الإكمال.

تم العثور على Rust على الجهاز في `D:\tools\rust\cargo\bin` مع `cargo-ndk 4.1.2`، وتم تعديل `build-android.ps1` ليكتشف هذا المسار ويضبط Rustup تلقائيًا في البناء غير التفاعلي.
كما أصبحت probes القدرات في Rust تسجل زمن الاستعلام المقاس (`query_time_ms`) لبروتوكولات IPP/SNMP/PJL/HTTP بدل القيمة الثابتة صفر.

## خريطة المسار الفعلي

| الطبقة | المسار الفعلي | ملاحظة التدقيق |
|---|---|---|
| Flutter UI | `flutter_ui/lib/src/app.dart` والشاشات | الواجهة الرئيسية ومسار التنقل الحاليان Flutter. |
| Flutter bridge | `flutter_ui/lib/src/bridge/tolba_bridge.dart` | يحتفظ بالاختيار محليًا ويستدعي MethodChannel؛ لا يملك مصدر حقيقة مستقلًا، لكن بعض القيم الافتراضية تُنشأ عند فشل bridge. |
| Kotlin bridge | `app/src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt` | يربط الاختيار بإجراءات Repository ويعيد snapshots. |
| Repository | `app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt` | ينسق Room، الاكتشاف، الطباعة، المراقبة والتشخيص. |
| Rust | `native/printer_core/src` | يقرأ/يفكك IPP وSNMP وPJL وRAW وLPD وبعض probes؛ ليس مصدرًا لكل بيانات شاشة التفاصيل. |
| Storage | `AppDatabase.kt`, `Models.kt`, `HistoryDao.kt`, `SettingsStore.kt` | البيانات الحية تُسقط إلى أعمدة JSON وحقول Truth، مع بقاء أجزاء من المعرفة في كتالوج ثابت. |

## شاشة Printer Details — التدقيق الجنائي

### الصورة والهوية

- الحالة: **موجودة وتعمل جزئيًا / نتائجها غير موثوقة عند عدم التطابق**.
- المسار: `PrinterDetailsScreen._loadInner` → `TolbaBridge.getPrinterVisualProfile` → `FlutterFrontendActivity` → `PrinterVisualProfileBuilder.build` → `ModelProfilesCatalog.match`.
- الدليل: `PrinterVisualProfileBuilder.kt:127-201` ينزّل صورة من `catalogImageUrl` ويخزّنها، لكنه يملك فقط تصنيف `official/trusted/representative/none`. لا يوجد مصدر صور للواجهة الخلفية أو لوحة التحكم.
- الدليل: `ModelProfilesCatalog.kt:64-108` يسمح بمطابقة alias أو family؛ مطابقة family تعيد profile لموديل عائلة، لذلك لا تثبت أن الصورة أو مكونات الصورة تخص الجهاز المتصل.
- الدليل: `FlutterUiBridgeMapper.kt:81,245-252` و`tolba_bridge.dart:397,423-433` يحسبان درجات ثقة ثابتة حسب نوع المطابقة (`0.96/0.82/0.70/0.55`) بدل تمرير درجة الدليل الفعلية في ملخص الطابعة.
- الأثر: يمكن عرض صورة/ملصق عائلة قريب مع أن صفحة التفاصيل لا تملك رقم Firmware أو رقمًا تسلسليًا أو تحققًا مستقلًا من الموديل.
- الأولوية: P1.

### الحالة الحية

- الحالة: **تعمل جزئيًا مع تحديث دوري محدود**.
- المسار: `PrinterDetailsScreen` يحمل bundle مرة واحدة عبر `getPrinterVisualProfile`, `getPrinterCapabilities`, `getPrinterDiagnostics`, ثم لا يعيد التحميل إلا من زر Refresh (`printer_details_screen.dart:65-163`). تحديث Bridge الدوري لا يعيد تحميل bundle.
- الدليل: شاشة Flutter تعتمد على snapshot عند الفتح وزر Refresh، وأضيفت الآن دورة probe خلفية كل 30 ثانية مع timeout وإلغاء عند dispose؛ لا تستبدل snapshot عند فشل probe ولا تعرض حالة مصطنعة.
- الأثر المتبقي: لا توجد جدولة تفاضلية حسب نشاط الجهاز أو تبويب الشاشة، وقد تبقى القراءة قديمة حتى دورة التحديث التالية.
- الأولوية: P1.

### المستهلكات

- الحالة: **موجودة وتعمل جزئيًا**.
- المسار: Rust merge → `TruthfulStateEngine.mergeFromRust` → `inkLevelsJson` و`trayStatusJson` → `PrinterVisualProfileBuilder.fuseComponents` → `printer_visual_panel.dart`.
- تم إصلاح مسار إسقاط القياس: `TruthfulStateEngine.kt` يحتفظ الآن بالمستهلكات غير اللونية تحت مفاتيح مستقرة داخل JSON، و`PrinterVisualProfileBuilder.kt` يطابقها مع `id/name/partNumber` للمكوّن ويعرض `live` عند وجود قياس حقيقي.
- تعرض PVI الآن مصدرًا عامًا صادقًا (`PRINTER_TELEMETRY`) ووقت آخر probe عند توفرهما، من دون اختلاق بروتوكول (IPP/SNMP/PJL) غير محفوظ في النموذج.
- ما يزال التخزين يستخدم غلاف `inkLevelsJson` القديم؛ لذلك لا تزال هناك حاجة لاحقة إلى عمود/كيان مستقل إذا أريد حفظ الحالة النصية، العمر، المصدر التفصيلي، ورقم القطعة لكل مكوّن دون ضغطها في JSON.
- الأولوية: P1.

### الأدراج والورق

- الحالة: **تعمل جزئيًا**.
- الدليل: `PrinterVisualProfileBuilder.parseTrayEntries` يقرأ `source/state/levelPercent` من JSON، لكنه لا يحفظ نوع الورق أو وزنه أو السعة الفعلية أو الدرج الافتراضي كحقول موحدة.
- الدليل: `PrintFlowModels.kt` و`PrintFlowController.kt` يتحققان من `PaperSource` المتاح، لكن لا يوجد اختيار تلقائي مبني على وزن/نوع الورق أو تحليل متطلبات المستند.
- الأثر: اختيار الدرج قد يكون صالحًا اسميًا لكنه لا يثبت أن الدرج يحمل الوسيط المطلوب أو أن الإعداد وصل للطابعة فعليًا في RAW/LPD.
- الأولوية: P1.

### الاتصال والشبكة

- الحالة: **موجودة وتعمل جزئيًا**.
- `PrinterDevice` يحفظ IP وMAC وhostname وports وresponse time، لكن لا يوجد حقل لقوة Wi‑Fi، ولا طبقة موحدة لاكتشاف تغير الشبكة/IP، ولا ربط تاريخي لتغير endpoint.
- `PrinterRepository` يحدّث `lastSeen` وtruth fields، لكن شاشة التفاصيل تعرض snapshot ولا تتابع تغيره دوريًا.
- الأثر: وجود الطابعة في القائمة قد يبقى صحيحًا بينما endpoint الحالي لم يعد قابلًا للوصول.
- الأولوية: P2.

### القدرات

- الحالة: **موجودة وتعمل جزئيًا**.
- المسار: IPP/SNMP/PJL extractors في Rust → `TruthfulStateEngine` → `FlutterUiBridgeMapper.printerCapabilities` → تبويب القدرات.
- الدليل: `PrinterVisualProfileBuilder` يستخدم static profile للمكونات والسعات، بينما live capabilities تأتي من payload منفصل؛ لا توجد طبقة موحدة تثبت الفرق بين accessory مركب فعليًا وخصائص الموديل النظرية.
- الدليل: بعض خيارات الواجهة في `TolbaBridge._emptySetup` (`A4`, `SIMPLEX`, `NORMAL`) هي fallback للعرض عند فشل bridge، وليست قدرات الطابعة.
- الأثر: في حالة فشل channel قد يرى المستخدم خيارات قابلة للعرض لا تمثل الجهاز، حتى لو كانت موسومة بتحذير في بعض المسارات.
- الأولوية: P1.

## مصفوفة الوظائف الأساسية

| الوظيفة | الحالة | الدليل الفعلي | الأثر |
|---|---|---|---|
| اكتشاف LAN/mDNS/probes | موجودة وتعمل جزئيًا | `AndroidDiscoveryTools.kt`, `MdnsDiscovery.kt`, `native/printer_core/src/discovery` | لا يثبت الاكتشاف وحده قابلية الطباعة أو حداثة الحالة. |
| حفظ/حذف/إعادة تسمية/مفضلة | مكتملة نسبيًا | Bridge V2 و`PrinterRepository` | لا تزال المجموعات المخصصة غير ممثلة ككيان مستقل؛ تعتمد على category/tag. |
| الضغط على الطابعة داخل مسار الطباعة | **كان غير متصل، تم إصلاحه** | `discovery_results_screen.dart` + اختبار جديد في `printers_cluster_test.dart` | كان يسبب dead-end للمستخدم. |
| إعدادات الطباعة الديناميكية | تعمل جزئيًا | `PrintFlowController`, `PresetValidator`, `buildPrintSetupState` | لا توجد تغطية كاملة لـ resolution/margins/finishing/borderless. |
| معاينة PDF واختيار الصفحات | موجودة | `PrintDocumentHelper`, preview bridge، اختبارات PageSelection | لا تشمل workspace كاملًا للتدوير/الدمج/المستندات المتعددة. |
| DOCX | تعمل جزئيًا | `DocxTextExtractor.kt` | تتحول إلى نص؛ التنسيق والجداول والصور والهوامش لا تنتقل. |
| XLSX/PPTX | **مرفوضة قبل إنشاء جلسة الطباعة** | `UnsupportedOfficeFormat.kt` + `preparePrintSourceSession` | لا يوجد محرك طباعة حقيقي لها؛ الرفض الآن صريح قبل المعاينة/الإرسال بدل قبول bytes خام. |
| إدارة حالة المهمة | تعمل جزئيًا | `JobTrackingEngine`, `IppJobStateMapper` | لا يوجد تتبع دائم لكل نسخة/صفحة. |
| RAW/LPD دون دليل طابعة | **تم إصلاح خطأ الدلالة والتحقق** | `markTransportDeliveredEstimate`, `PrinterRepository.registerSuccess` | أصبحت `UNKNOWN` بدل `SUCCESS`; تم التحقق ضمن Android unit tests بعد تشغيل Rust. |
| إلغاء المهمة | يعمل جزئيًا | `cancelJob`, cancel signal | لا يثبت إيقاف ما تم قبوله داخل الطابعة، ولا توجد استعادة بعد crash. |
| التشخيص | يعمل جزئيًا | `DiagnosticsEngine`, diagnostics screen | لا يوجد سجل حي دائم لكل probe مع كل اختلافات protocol بصورة موحدة. |
| الإشعارات | موجودة | `PrinterEventNotifications` | تغطية الأحداث محدودة، ولا يوجد إشعار مستقل لكل حالة protocol غير المؤكدة. |
| Scan Center | **مسح eSCL مع ADF/ملف للطباعة والكاميرا منفذة، الميزات المتقدمة غير مكتملة** | `ScannerCapabilityProbe.kt`, `EslScanTransport.kt`, `captureCameraScan`, `useScannedFile`, `scan_center_screen.dart` | يتحقق من القدرات، يختار Feeder عند إثبات ADF، ينزّل مستندًا غير فارغًا أو يلتقط صورة عبر Camera Intent ويدخله لمسار الملفات/المعاينة؛ ما زالت إدارة صفحات/مستندات متعددة متقدمة بحاجة إلى تنفيذ مستقل. |
| تقدير التكلفة | **موصول بالإعدادات وبطاقة التأكيد عند توفر أسعار حقيقية** | `PrintCostEstimator.kt`, `SettingsStore.kt`, `estimatePrintCost`, `settings_screen.dart`, `print_confirm_screen.dart` | يرفض اختلاق تكلفة عند غياب أسعار المستخدم، ويفصل `ACTUAL/ESTIMATED/USER_DEFINED`; لا تزال دقة الاستهلاك الفعلي مرتبطة بما تقرؤه الطابعة. |
| Cloud/Remote printing | غير مكتمل | `LocalWebServiceBackend` خدمة محلية فقط | لا يوجد remote job lifecycle أو access control لمهام سحابية. |

## بيانات ثابتة أو غير حقيقية يجب ضبطها

1. درجات `catalogMatchConfidence` في ملخص Flutter ثابتة حسب الفئة وليست نتيجة القياس الفعلي.
2. `ModelProfilesCatalog` مصدر ثابت للمكونات، السعات، أرقام القطع، ونقاط الصورة؛ هذه معلومات مواصفات وليست قراءة للجهاز.
3. `TolbaBridge._emptySetup` يعيد قوائم خيارات فارغة الآن عند فشل bridge؛ القيم الافتراضية القديمة لم تعد تُعامل كـcapabilities قابلة للإرسال.
4. `PrinterProfileEngine` يبني `smartRecommendation` من flags البروتوكول والزمن، وليس من اختبار توافق فعلي للمهمة أو مورد الورق.
5. القيم `inkLevelsJson` الافتراضية `-1` سليمة كـNot Reported، لكن المسار المنفصل للمكونات غير K/C/M/Y لا يملك sentinels محفوظة؛ فيظهر المكوّن بلا live payload.

## عيوب مرتبة حسب الخطورة

### P0

- أي مسار يستمر في تحويل transport delivery إلى success يجب أن يمنع؛ الإصلاح الحالي في `JobTrackingEngine` و`PrinterRepository` يحتاج اختبار build بعد تثبيت Rust toolchain.
- **تم الإصلاح:** fallback UI يصبح غير قابل للإرسال عند فقد capability payload، والـnative bridge يرفض `CAPABILITIES_UNKNOWN` حتى مع استدعاء مباشر.

### P1

- توسيع اختبارات mapping لتغطي جميع أنواع المكوّنات غير K/C/M/Y، وإضافة بروتوكول مصدر تفصيلي لكل قياس.
- جعل شاشة التفاصيل تعيد probe تلقائيًا مع timestamp/source لكل component (منجز حاليًا بالمصدر العام `PRINTER_TELEMETRY`؛ الإلغاء/التزامن ما زال مطلوبًا).
- تمرير match confidence الفعلية من `ModelProfilesCatalog.MatchResult` بدل درجات summary الثابتة.
- إكمال إخراج DOCX/XLSX/PPTX أو إبقاء الرفض ظاهرًا قبل الدخول إلى مسار المعاينة والطباعة؛ تم تنفيذ الرفض المبكر للامتدادات غير المدعومة.
- إصلاح اختيار الدرج حسب متطلبات المهمة والتحقق من honoring لكل protocol.

### P2

- حفظ تاريخ endpoint/IP وتغير الشبكة وقوة الإشارة عند توفرها.
- إضافة اختبارات Android instrumented ومسار integration حقيقي؛ اختبارات الوحدة أصبحت قابلة للتشغيل، بينما الاختبار الميداني الحقيقي ما زال يحتاج أجهزة.
- إضافة اختبارات عدم وجود dead controls لكل زر وإجراء داخل تفاصيل الطابعة.

## خطة الإصلاح المرتبطة بالكود

1. (منفذ) تفعيل Rust/Cargo في البناء غير التفاعلي وتشغيل `:app:buildRustCore` و`testDebugUnitTest` بعد إصلاح حالة UNKNOWN.
2. إضافة نموذج `ComponentTelemetryEntity` أو payload موحد يحفظ الحالة، المستوى، السعة، رقم القطعة، المصدر التفصيلي، ووقت القراءة لكل مستهلك/درج.
3. (منفذ جزئياً) تعديل `TruthfulStateEngine` وطبقة PVI لعدم إسقاط drum/fuser/waste/maintenance؛ المتبقي هو توسيع الاختبار إلى جميع الأنواع وتحسين مصدر القياس من العام إلى بروتوكول موثق.
4. تمرير `MatchResult.matchConfidence` إلى Flutter، وإظهار `family/representative` كبيانات غير مؤكدة حتى مع وجود صورة.
5. (منفذ جزئياً) إضافة refresh cadence محدود لشاشة التفاصيل، مع timeout وإلغاء المؤقت عند dispose؛ المتبقي إلغاء probe السابق إذا بدأ refresh يدوي متزامن.
6. (منفذ) جعل fallback setup غير قابل للإرسال عندما تكون القدرات `UNKNOWN` وإضافة حارس native لمسار الإرسال.
7. توسيع مصفوفة اختبارات الطباعة لتشمل اختيار الدرج، حالة UNKNOWN، فقد الاتصال بعد قبول IPP، وبيانات المكونات.

## الاختبارات والأدلة الحالية

- يوجد اختبار Rust للبروتوكولات وwire formats، واختبارات Kotlin وFlutter للوحدات وبعض الشاشات.
- أضيف اختبار Flutter لمسار الضغط على الطابعة في `flutter_ui/test/printers_cluster_test.dart`.
- أضيفت assertions لحالة `UNKNOWN` في `JobLifecycleCancelTest.kt`.
- تحقق `:app:compileDebugKotlin -x :app:buildRustCore` بنجاح بعد إضافة مسار الرفض المبكر والتحديث الدوري.
- تحقق اختبار `TruthfulStateEngineInkLevelsTest` بنجاح بعد منع تصنيف `waste toner` كقناة K والاحتفاظ به كمستهلك مستقل.
- تحقق `flutter test test/pvi_screen_test.dart` بالكامل (15 اختبارًا)، بما في ذلك شاشة التفاصيل بعد إضافة دورة التحديث الخلفية.
- تحقق `PrintCostEstimatorTest` بالكامل، مع حالات عدم اختلاق تكلفة، نموذج المستخدم، والاستهلاك المقاس.
- تحقق `ScannerCapabilityProbeTest` بالكامل، مع XML eSCL صالح واستجابة فارغة غير متاحة.
- تم تشغيل `:app:buildRustCore` بنجاح، ثم `:app:testDebugUnitTest` للاختبارات المستهدفة بنجاح.
- لا توجد اختبارات فعلية لطابعة/ماسح حقيقي داخل المستودع؛ لذلك تبقى قراءة SNMP supplies، eSCL، USB/Bluetooth، والدقة الفعلية غير قابلة للإثبات دون أجهزة.

## الخلاصة

المشروع ليس مجرد واجهة شكلية: مسار الاكتشاف والطباعة وIPP/SNMP وPVI موجود بدرجات مختلفة. تم إصلاح إسقاط telemetry غير K/C/M/Y، وإضافة تحديث دوري للتفاصيل، وضبط بناء Rust غير التفاعلي، وإضافة واجهة Scan Center صادقة لعرض قدرات eSCL/AirScan. تبقى صحة القراءة على أجهزة فعلية، إنشاء ScanJob/تنزيل المستند، والطباعة السحابية بحاجة إلى اختبارات/تنفيذ مستقل.
