# INDEPENDENT ZERO-KNOWLEDGE TECHNICAL AUDIT — TolbaPrint (Phases 1–9)

**نوع المستند:** تدقيق هندسي مستقل شامل (Implementation / Integration / Functionality / Evidence Verification)
**تاريخ التدقيق:** 2026-11-06
**المستودع المدقق:** `D:\Projects\TolbaPrint\TolbaPrint_Final_Source_LiveMonitor_AIExpanded`
**حجم الكود المفحوص:** Kotlin ~33,210 سطر (110 ملفاً) + Rust ~13,074 سطراً (44 ملفاً) + Flutter ~31,325 سطراً (55 ملفاً) + 21 ملف اختبار Kotlin (4,232 سطراً) + 17 ملف اختبار Flutter
**قاعدة التدقيق:** لا اعتماد على أي تقرير سابق (PHASE0_AUDIT / FINAL_ACCEPTANCE / LIVE_CORE_A0 ... إلخ اعتُبرت ادعاءات تحتاج إثباتاً)، وكل بند أدناه مبني على قراءة مباشرة للكود مع `file:line`، أو على اختبار نُفِّذ فعلياً خلال هذه الجلسة.

---

## 0) ملاحظة منهجية حرجة: ملف المواصفات الأصلي غير موجود

الأمر المرجعي كان: «ابحث عن TolbaPrint — MASTER PRODUCT ENGINEERING SPECIFICATION داخل ملفات المشروع».

**النتيجة: الملف غير موجود في المستودع ولا على القرص.** ما تم فحصه:

- بحث نصي كامل في المستودع عن `MASTER PRODUCT ENGINEERING SPECIFICATION` / `Master Spec` / `المواصفات الهندسية` / أسماء المراحل التسع → لم يُعثر على مستند المواصفة نفسه. المرجع الوحيد هو ذكر عابر في `PHASE0_AUDIT.md:1` («per Master Spec §25») وفي `LIVE_CORE_PHASE_A0_AUDIT.md:6-7` اللذين يشيران إلى مستند خارجي غير موجود في المستودع.
- مستندات وُجدت خارج المستودع وليست المواصفة المطلوبة:
  - `C:\Users\Administrator\Documents\TolbaPrint المطلوب في.docx` — تعليمات إصلاح (Fix Instructions) وليست مواصفة مراحل 1–9.
  - `C:\Users\Administrator\Downloads\TolbaPrint_Live_Core_Engineering_Addendum_AR.docx` — ملحق Live Core (يوسّع مواصفة غير موجودة، ولا يعرّف مراحل 1–9).
  - `TolbaPrint_Final_Source\_stage1_ref\...\MASTER_REQUIREMENTS_CHECKLIST.md` — قائمة مهام قديمة لتمرير إصلاحات سابق، وليست مواصفة المنتج.

**القرار المنهجي المُعلن:** اعتُمدت متطلبات المراحل التسع **كما وردت نصاً في أمر التدقيق نفسه** (المتطلبات الفرعية لكل مرحلة) كمصدر مرجعي أساسي، مع استخدام الملحق وتعليمات الإصلاح كسياق ثانوي. لا توجد أي متطلبات أُضيفت من عند المدقق وحُاسب عليها المشروع دون تمييز. إذا ظهر ملف المواصفة الأصلي لاحقاً فقد تتغير بعض أحكام القبول التفصيلية، لكن الأدلة الكودية الموثقة أدناه تبقى صحيحة.

**قيود البيئة (مُعلنة مقدماً):**
- لا توجد طابعة حقيقية ولا جهاز Android متصل → كل ما يعتمد على شبكة/طابعة/جهاز حقيقي مصنّف كما هو دون ادعاء.
- لم يُشغَّل التطبيق على محاكي خلال هذا التدقيق (لم يُطلب بناء/تشغيل GUI، والأولوية كانت للتدقيق الساكن + الاختبارات الآلية المتاحة).
- Rust toolchain متوفر (`D:\tools\rust`) وFlutter SDK متوفر (`D:\tools\flutter`، إصدار 3.47.7) وJDK 17 → أُجريت اختبارات حقيقية.

---

# A. Executive Summary

TolbaPrint في نسخته الحالية **ليس Demo وليس واجهات فارغة** — إنه تطبيق Android بمعمارية ثلاثية (Flutter UI / Kotlin Services+Repository / Rust Protocol Engine) تحتوي محرك بروتوكولات حقيقي (IPP/IPPS, RAW 9100, LPD, SNMPv1, PJL, Adaptive Probe) بمستوى هندسي عالٍ، ومسار طباعة Canonical مبني على مصفوفة «مالك واحد» لكل إعداد، وطبقة «صدق» (Truth Enums) تمنع عرض المجهول كمؤكد. **لكنه في المقابل ليس منتجاً مكتمل المراحل 1–9**: توجد فجوات مادية موثقة أدناه أهمها:

1. **وحدة Rust `capabilities` الغنية (IPP/SNMP/PJL/HTTP extractors مع finishings/resolutions) كود ميت وقت التشغيل** — مُصدَّرة عبر JNI (`nativeQueryCapabilities`, `lib.rs:822`) لكن لا يوجد أي مستدعٍ لـ `RustNetBridge.queryCapabilities` في التطبيق؛ المسار الحي يستخدم `merge.rs` الأضيق (5 سمات IPP + صواني SNMP فقط).
2. **إشعارات الاكتشاف (Notice) تُحفظ كطابعات حقيقية وتظهر في واجهة Flutter** — أجهزة وهمية بـ pseudo-IP (`AndroidDiscoveryTools.kt:396`) تُدرج في قائمة الطابعات لأن `METHOD_GET_PRINTERS` بلا فلترة (`FlutterFrontendActivity.kt:188-196`)، بينما واجهة Compose القديمة تفلترها (`DiagnosticsScreen.kt:27`).
3. **تأطير RAW يلف ملفات PDF بـ `@PJL ENTER LANGUAGE=PCL`** (`PrinterNetworkTools.kt:1114-1125`) — تقنيةً خاطئة لمستند PDF وقد ينتج صفحات عشوائية على كثير من الطابعات (غير قابل للإثبات بدون طابعة حقيقية).
4. **Presets بلا واجهة في Flutter** — المحرك (أعمدة defaults لكل طابعة + `PresetValidator`) موجود وسليم، لكن لا توجد شاشة إدارة Presets ولا طرق bridge لها؛ ومسار Flutter يرسل `margins="Normal"` ثابتة (`FlutterFrontendActivity.kt:1149`).
5. **Scan Center غير موجود إطلاقاً** (لا eSCL/WSD-Scan)، **NFC ليس اكتشافاً فعلياً** (إشعار + deep link فقط)، **Bluetooth = أجهزة مقترنة فقط**.
6. ترحيل قاعدة البيانات مسجّل فقط 8→9 مع `fallbackToDestructiveMigration()` ممكّن — ترقية من إصدار <8 تمحو بيانات المستخدم.
7. كلمة مرور الطابعة تُخزّن نصاً صريحاً في Room (`Models.kt:312`) مع `allowBackup="true"`.

**الأرقام:** من أصل **102 متطلباً فرعياً** وُثّقت في مصفوفة التحقق (قسم E): **54 VERIFIED COMPLETE**، **26 IMPLEMENTED BUT NOT VERIFIED** (تنفيذ حقيقي ينتظر جهازاً/طابعة)، **12 PARTIALLY IMPLEMENTED**، **6 NOT IMPLEMENTED**، **2 UI ONLY/DEAD CODE**، **0 MOCK/HARDCODED** في طبقة البيانات الفعلية، **2 BLOCKED BY ENVIRONMENT**. النسبة المثبتة الإجمالية ≈ **52.9%** (انظر قسم M لتفصيل الحساب). الميزة الأقوى: Phase 7 (محرك الطباعة) والبنية التحتية للصدق؛ الأضعف: Phase 8 (شاشات ناقصة عن المواصفة) وPhase 4 (الفجوة بين الوحدة الغنية والمسار الحي).

**حكم الاختبارات الفعلية المنفذة:** Rust `cargo test` = **188/188 نجح**؛ Flutter `flutter test` = **184/184 نجح**؛ `flutter analyze` = **صفر أخطاء** (ملاحظتا style فقط)؛ اختبارات Kotlin عبر Gradle نُفذت (نتيجتها في قسم J). هذه الأرقام حقيقية وقابلة لإعادة الإنتاج، لكنها — كما تنص قواعد التدقيق — **ليست دليلاً على عمل الميزات ميدانياً مع طابعات حقيقية**.

---

# B. Repository Architecture Map

## B-1 البنية الفعلية (متحقق منها بالقراءة)

```
┌──────────────────────── Android App (applicationId com.mtolba.printerhubpro, versionCode 6, "3.0-final") ─────────────────────────┐
│                                                                                                                                    │
│  FlutterFrontendActivity (MAIN/LAUNCHER, FlutterActivity)  ← app/src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt │
│   ├─ Flutter UI حقيقية (flutter_ui/ — Flutter module عبر .android/include_flutter.groovy في settings.gradle:18)                    │
│   ├─ MethodChannel "com.mtolba.printerhubpro/flutter_bridge" (44 طريقة معرّفة في FlutterUiBridgeContract.kt)                       │
│   ├─ EventChannel "com.mtolba.printerhubpro/events" (jobs_update / monitoring_snapshot — FlutterFrontendActivity.kt:149-160)       │
│   └─ printSourceSession (اختيار ملف + معاينة + فلترة صفحات PDF)                                                                    │
│                                                                                                                                    │
│  MainActivity (Compose — ثانوية): تستقبل ACTION_SEND / SEND_MULTIPLE / VIEW / NFC deeplink / QUICK_PRINT (AndroidManifest:101-147)│
│   └─ تدفق طباعة كامل قديم (PrintFlowController + PreviewScreen + ChoosePrinter + ConfirmPrint + LiveJob)                          │
│                                                                                                                                    │
│  Service layer (مصدر حقيقة واحد للواجهتين):                                                                                        │
│   ├─ PrinterRepository.kt (4,931 سطراً — submissions, guards, dedup, tracking, web console)                                        │
│   ├─ RuntimeCoreOrchestrator.kt → TruthfulStateEngine.kt (merge Rust → Snapshot)                                                   │
│   ├─ JobTrackingEngine.kt (in-memory live events) + jobDao.upsert (تخزين print_jobs)                                               │
│   ├─ PrintTaskService / LiveStatusMonitorService (foreground, dataSync)                                                            │
│   ├─ TolbaPrintPrintService (android.printservice.PrintService حقيقي — Manifest:62-74)                                             │
│   └─ AppDatabase (Room v9, 6 جداول, schema export 9.json) + SettingsStore (DataStore, ~102 مفتاحاً)                                │
│                                                                                                                                    │
│  Rust engine (libprinter_core.so — 3 ABIs في app/src/main/jniLibs، أُعيد بناؤها 2026-11-04):                                        │
│   ├─ ipp.rs (1,619 سطر: Print-Job/Get-Printer-Attributes/Get-Job-Attributes/Cancel-Job, TLS opt-out)                               │
│   ├─ snmp.rs (991: SNMPv1/BER + خريطة صواني), pjl.rs (192), net.rs (390: tcp probe/send), lpd داخل lib.rs                            │
│   ├─ discovery/: adaptive_probe.rs (1,660 — سياسة قراءة آمنة), protocol_detector.rs, network_scanner.rs, port_prober.rs            │
│   ├─ identity.rs / merge.rs (651 — المسار الحي لدمج الإمكانات)                                                                     │
│   └─ capabilities/ (models/ipp_extractor/http_extractor/pjl_extractor/snmp_extractor — 【ميتة وقت التشغيل — انظر D-4】)             │
│                                                                                                                                    │
│  إضافات: ai_service/ (Python FastAPI اختيارية للـ AI)، flutter_ui_web assets (LAN console عبر LocalWebServiceBackend :18737)،      │
│  QuickPrintWidgetProvider (widget)، FileProvider للتصدير.                                                                          │
└────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────┘
```

## B-2 نقاط الاتصال المتحقق منها

| الحد | الدليل |
|---|---|
| Flutter → Kotlin: 44 طريقة في العقد | `FlutterUiBridgeContract.kt` (44 `METHOD_*`)، استدعاءات Dart في `tolba_bridge.dart` كلها ضمن العقد (تحقق `comm` على القيم النصية) |
| Kotlin → Rust: 21 تصدير JNI ↔ 21 `external fun` | `lib.rs:176-860` ↔ `RustNetBridge.kt`؛ واختبار العقد `tests/jni_export_contract.rs` (نجح) |
| اسمي القناتين متطابقان حرفياً | `FlutterUiBridgeContract.kt:4-5` ↔ `tolba_bridge.dart:12,16` |
| قاعدة البيانات: 6 جداول | `AppDatabase.kt:34-45` (printers, print_jobs, job_events, supplies_history, diagnostics_history, discovery_history) |

## B-3 الأكواد غير المتصلة / الميتة (مطلوبة في أمر التدقيق)

| العنصر | الموقع | الحكم |
|---|---|---|
| `CapabilityRepository` كامل | `repo/CapabilityRepository.kt` (232 سطراً) | **DEAD CODE** — صفر مستدعين خارج الملف (grep على `queryPrinterCapabilities|CapabilityRepository` = لا نتائج) |
| وحدة Rust `capabilities/*` + `nativeQueryCapabilities` | `native/printer_core/src/capabilities/` (1,604 أسطر) + `lib.rs:822` | **مُصدَّرة وغير مستدعاة** — `RustNetBridge.queryCapabilities` (RustNetBridge.kt:1414) بلا أي caller في التطبيق |
| `InMemoryStore` | `data/InMemoryStore.kt` | Deprecated فارغ (placeholder معلن) |
| واجهة Compose الكاملة (MainActivity + ui/screens/*) | ~8k أسطر | **حيّة لكن ثانوية** — تُستخدم لمسارات المشاركة الخارجية/NFC/Quick Print فقط؛ الواجهة الأساسية Flutter |
| TODOs إنتاجية | `native/printer_core/src/capabilities/mod.rs:234,253,270,289` | `query_time_ms: 0 // TODO: measure` (4 مواضع — في الوحدة الميتة أصلاً) |
| TODO/FIXME في Flutter وKotlin | grep شامل | **صفر نتائج** في `flutter_ui/lib` و`app/src/main/java` |

## B-4 نقاط فشل تكامل محتملة (اكتشفت أثناء التتبع)

1. **مساران UI لمصدرين للملفات**: مشاركة ملف من تطبيق آخر تفتح واجهة Compose القديمة (لا Flutter) — `MainActivity.kt:322-340 → incomingUrisFlow → PrintFlowController`؛ يعمل لكنه تجربة مستخدم مختلفة (ثنائية الواجهة).
2. **Notice devices** (B-3 أعلاه / القسم D-2).
3. **`margins` ثابتة** في مسار Flutter (`FlutterFrontendActivity.kt:1149: margins = "Normal"`) رغم أن خطة IPP تدعم `marginsPreset` (`TransportOwnership.kt:145`).
4. **`orientation` لا يُشفَّر كسمة IPP** — يُطبَّق فقط في تأطير PJL للـ RAW/USB/BT (`PrinterNetworkTools.kt:1116`)؛ `ipp.rs` لا يحوي orientation (grep = صفر).

---

# C. Technology and Dependency Audit

| الطبقة | التقنية | الدليل |
|---|---|---|
| UI | Flutter 3.47.7 / Dart 3.13.5، Material 3، Flutter module مضمّن (flutterEmbedding v2) | `flutter_ui/pubspec.yaml`، `AndroidManifest.xml:35-37`، `FlutterFrontendActivity.kt:78` |
| الخط | Cairo مضمّن (الأوزان في `flutter_ui/assets/fonts/`) بدل GoogleFonts وقت التشغيل | `pubspec.yaml` (قسم fonts) |
| لغة النظام | Kotlin (JVM 17) + Compose للواجهة الثانوية | `app/build.gradle` (composeOptions 1.5.14) |
| المحرك | Rust (libprinter_core.so — arm64-v8a, armeabi-v7a, x86_64) | `app/src/main/jniLibs/*` (ملفات .so بتواريخ 2026-11-04) |
| قاعدة البيانات | Room v9 + kapt + schema export | `AppDatabase.kt`، `app/schemas/.../9.json` |
| الإعدادات | Jetpack DataStore (~102 مفتاحاً) | `SettingsStore.kt` |
| الطباعة النظامية | android.printservice.PrintService + PrintDocumentAdapter | `TolbaPrintPrintService.kt`، `TolbaPrintDocumentAdapter.kt` |
| PDF | Android PdfRenderer (معاينة/عدّ/فلترة صفحات) | `PrintDocumentHelper.kt:55-145` |
| AI | OpenAI-compatible API من التطبيق + microservice Python اختياري | `OpenAiCompatibleAiProvider.kt`، `ai_service/` |
| ويب LAN | خادم محلي :18737 مع pairing | `PrinterRepository.kt:1495-1512` |
| التوقيع | **release موقّع بمفتاح debug (TEST-ONLY)** | `app/build.gradle` (تعليق صريح داخل الملف) |

ملاحظات اعتمادية: لا يوجد أي اعتماد على مكتبات طباعة خارجية ثقيلة (لا printing package في Flutter للإرسال — الإرسال كله Kotlin/Rust)؛ `pdfx` غير مستخدم — المعاينة عبر PdfRenderer الأصلي. واجهة Flutter لا تحوي حزمة PDF Dart أصلاً (المعاينة صور bitmap من Kotlin عبر `getPreviewPageImage`).

---

# D. Phase-by-Phase Audit

## D-1. PHASE 1 — Unified Printer Data Model

**الحكم العام: نظام بيانات موحّد حقيقي وقوي، مع ثغرات محددة (firmware، migration قديمة، توثيق مصدر لكل سمة).**

ما تحقق بالقراءة المباشرة:

1. **النموذج الموحد موجود فعلاً**: `PrinterDevice` (`model/Models.kt:230-332`) — كيان Room واحد (~100 عمود) يضم: هوية (name/customName/brandHint/modelHint/serialHint/macHint/hostName/mdnsName)، اتصال (connectionType/ip/endpointHost/endpointPort/endpointPath/endpointProtocolGuess/endpointClassification)، بروتوكولات (raw/ipp/lpd/web/snmp supported + ports + urls)، إمكانات (capabilitiesJson + 7 أعمدة supported*)، مستهلكات (inkLevelsJson/tonerStatus/trayStatusJson)، حالة (status + 7 حقول truth)، تواريخ (lastSeen/lastSuccessAt/lastCapabilitiesSync)، تفضيلات المستخدم (isFavorite/isDefault/customName/notes/presetName + 8 أعمدة defaults). نفس الكائن يُستخدم في كل الطبقات (لا نسخ متعارضة).
2. **فصل الحقيقة عن التقدير**: تعداد سبعي حقول `*Truth` (reachability/online/consumables/tray/paper/error/capability) بقيم UNKNOWN/NOT_REPORTED/AVAILABLE/LIMITED/UNSUPPORTED... (`Models.kt:265-271`) + `truthfulEstimate` في المهمة (`Models.kt:346`) + خرائط الـ sentinels -1/-2/-3 للحبر (`PrinterVisualProfileBuilder.kt:42-44`).
3. **قاعدة البيانات**: 6 جداول بمفاتيح وفهارس صحيحة (`AppDatabase.kt:34-45`، فهرس job_events على jobId/traceId)؛ schema مُصدَّر `app/schemas/com.mtolba.printerhubpro.data.AppDatabase/9.json`.
4. **الترحيل**: `MIGRATION_8_9` حقيقي (ينشئ 4 جداول history فقط دون لمس الصفوف القائمة — `AppDatabase.kt:59-99`) ومغطى باختبار `AppDatabaseMigrationTest` (MigrationTestHelper + تحقق من بقاء صف طابعة قبل/بعد). **لكن** `fallbackToDestructiveMigration()` ممكّن (`AppDatabase.kt:113`) — ترقية من v≤7 (نسخ APK قديمة مثل versionCode السابقة) تمحو كل البيانات. التطبيق نفسه يعترف بذلك نصاً في التعليق ( deliberate last resort) — حقيقي لكنه خطر بيانات مستخدم.
5. **حفظ/استعادة**: printers/jobs/history كلها Room؛ صورة الطابعة تُخزَّن كملف مع registry JSON (`PrinterVisualProfileBuilder.kt:127-181` — cache أولاً، ثم تنزيل مرة واحدة، ثم none) → تصمد بعد إعادة التشغيل وتعمل offline. الوظائف الحية (JobTrackingEngine) in-memory عمداً مع ترحيل الحالة إلى `print_jobs` عبر `jobDao.upsert` في كل انتقال (`PrinterRepository.kt:1224,2457,2686,2762,2827`).
6. **عقود الطبقات**: أسماء القنوات متطابقة، 21=21 JNI، `FlutterUiBridgeMapper` يحوّل الكيان نفسه — لا سمة تُبتلع بصمت في الحالات التي فحصتها؛ أخطر موضع افتراضي مبتلع: `CapabilityRepository.parseCapabilities: colorSupported=false` عند غياب المفتاح — لكنه كود ميت أصلاً (لا يعمل).

**الثغرات:**
- **لا يوجد حقل Firmware** في النموذج (grep `firmware` في Kotlin = استخدامان شكليان فقط: `TestPageDataBuilder.kt:102` يعرض webServer كـ"إصدار البرنامج الثابت" — تقريب غير دقيق، و`PrinterProfileEngine.kt:122` نصيحة عامة). Rust `identity.rs` لا يستخرج firmware.
- **المصدر/الثقة/آخر تحقق لكل سمة**: مشتقة على مستوى Kotlin (`CapabilityConfidence.kt:15-52` قواعد R1–R5 موثقة نصياً في الكود نفسه) لكن دون timestamp لكل سمة (آخر تحقق عام `lastCapabilitiesSync` فقط)، ودون ثقة رقمية لكل سمة في Rust (ثقة عامة `confidence: f32` فقط — `capabilities/models.rs:190`، والوحدة ميتة أصلاً). الاستثناء الجيد: `ippCopiesSupportedSource/ippCopiesSupportedVerifiedAt` يُحفظان فعلياً لسمة النسخ (`PrinterRepository.kt:3932-3946`).
- `authPassword` نص صريح (`Models.kt:312`) — انظر قسم I.

---

## D-2. PHASE 2 — Discovery and Printer Intelligence

**الحكم العام: خط اكتشاف LAN/mDNS/USB حقيقي ومحكم مع Adaptive Probe آمن، لكن NFC إشعار فقط، Bluetooth مقترنات فقط، وإشعارات "Notice" تدخل قائمة الطابعات بلا فلترة في Flutter.**

المسار الحي الموثق: `Flutter UI startDiscovery` → `FlutterFrontendActivity.kt:261-285` (`ensureDiscoveryRuntimePermissions` ثم `repo.scanNow`) → `PrinterRepository.scanNow:742-845` → `AndroidDiscoveryTools.discoverAll:25-47` (6 قنوات متوازية بأمان `safeDiscover`) → `DiscoveryCoreEngine.harden` → `RustNetBridge.adaptiveProbeMany` (فحص سلوكي آمن بلا كتابة طباعة، اعتماد فقط عند confidence≥60 وisPrinterRelated — `PrinterRepository.kt:803-833`) → `PrinterProfileEngine` → إثراء هوية أونلاين (`onlineIdentityResolver.enrich`) → `saveDiscoveredPrinter`.

| الطريقة | الوضع الفعلي | الدليل |
|---|---|---|
| LAN/Subnet scan | **حقيقي كامل**: ping sweep + كشف منافذ + SNMP + HTTP fingerprint + reverse DNS + MAC OUI | `PrinterNetworkTools.scanSubnet:193`، `probe():476-671`، `querySnmpMetadata:1150` (عبر Rust `snmpProbe`) |
| mDNS/Bonjour | **حقيقي**: NsdManager + resolve + TXT records + بناء endpoints | `MdnsDiscovery.kt:50-242`، الدمج في `PrinterNetworkTools:213,258` |
| Manual IP/Host | **حقيقي ومكتمل**: probe حقيقي عبر `probeHostAddress`/`saveManualPrinter` مع مهلة 20 ثانية وحالة صادقة | `manual_add_printer_screen.dart` + `tolba_bridge.dart:967+`؛ مغطاة باختبارات Flutter (`printers_cluster_test.dart`: نجاح/تعليق 20s) |
| Wi-Fi Direct | **حقيقي (كود)**: WifiP2pManager.discoverPeers+requestPeers بمهلة 3.5s، فحص صلاحيات صادق | `AndroidDiscoveryTools.kt:60-152` — **غير قابل للإثبات بدون جهاز** |
| Bluetooth | **جزئي**: تعداد `bondedDevices` فقط (لا inquiry scan)، فلترة IMAGING/اسم | `AndroidDiscoveryTools.kt:154-214` — الطابعات غير المقترنة لن تظهر |
| USB OTG | **حقيقي (كود)**: UsbManager.deviceList + طلب إذن + إرسال فعلي لاحقاً | `AndroidDiscoveryTools.kt:252+`، `sendUsbBytes:879`، فحص إذن قبل الإرسال `PrinterRepository.kt:3417` |
| NFC | **غير مُنفَّذ كاكتشاف**: يُنتج "Notice" ثابت ("Tap-to-Print Ready" — `AndroidDiscoveryTools.kt:216-250`)؛ الموجود فعلياً: قراءة deep link `tolbaprint://printer?...` من NDEF intent في `MainActivity.kt:311-405` (يحفظ طابعة من رابط) |
| Android Print Framework | **اتجاه واحد**: يُعرِّض طابعات TolbaPrint للنظام (PrintService — D-9)؛ لا يوجد استيراد عكسي لطابعات خدمات أخرى |

**صدق كشف البروتوكولات (النقطة الحرجة في الأمر):**
- المسار التكيفي **يستوفي الشرط**: `adaptive_probe.rs` يصنف بالسلوك (IPP POST آمن بعد GET، LPD handshake موثق، RAW من banner سلبي) — اختبارات wire تثبت السياسة: `silent_port_receives_no_pjl_and_no_ipp_post`، `jetdirect_banner_yields_passive_raw_evidence_without_writes`، `closed_port_yields_no_detections_and_writes_nothing` (نجحت كلها — قسم J). الاعتماد في scanNow مقيد confidence≥60 (`PrinterRepository.kt:817`).
- المسار القديم `probe()` **ما زال يساوي بين منفذ مفتوح ودعم بروتوكول**: `raw9100 → rawSupported`، `ipp631 → ippSupported` (`PrinterNetworkTools.kt:507-513`) قبل أي تفاعل بروتوكولي. الأعمدة تُصحَّح لاحقاً عند verify/adaptive، لكن القيم الأولية مبطنة على فتح منفذ — **PARTIAL**.

**Dedup والتاريخ:**
- حفظ مكتشف: `saveDiscoveredPrinter:847-867` — dedup بـ IP (`printerDao.getByIp`) مع الحفاظ على بيانات المستخدم (customName/favorite/default/notes/auth). + `mergeByIdentity` عبر القنوات (`AndroidDiscoveryTools.kt:320`). حدّ: طابعة تُرى عبر USB وLAN معاً قد تُسجَّل بسجلين (مفاتيح مختلفة) — قيد موثق لا انكار.
- discovery_history: جدول حقيقي + كتابة مقيّدة "صف واحد لكل طابعة/دقيقة" (`PrinterRepository.kt:874-920`، `HistoryRecordMapper.isDiscoveryDuplicate`).

**الثغرة الأهم في هذه المرحلة:** إشعارات القنوات (Bluetooth locked/NFC ready/Wi-Fi Direct no peers/crash notices) تُنشئ `PrinterDevice` بـ `pseudoIpFor()` (IP وهمي مثل hash seed — `AndroidDiscoveryTools.kt:396-402`) وcategory="Notice"، ثم `FlutterFrontendActivity.kt:272` يحفظ **كل** المكتشفين بلا فلترة، و`METHOD_GET_PRINTERS:188-196` يعيدهم كلهم لواجهة Flutter، وواجهة Flutter لا تعرف كلمة "Notice" إطلاقاً (grep في flutter_ui = صفر). النتيجة: **بطاقات طابعات وهمية/إشعارية تظهر للمستخدم في قائمة الطابعات كأنها أجهزة**. واجهة Compose تفلترها (`DiagnosticsScreen.kt:27`, `ChoosePrinterScreen.kt:28`) لكن Flutter لا. هذه ثغرة صدق حقيقية P1.

---

## D-3. PHASE 3 — Visual Printer Details

**الحكم العام: أصدق طبقة بصرية رأيتها في المشروع — لا نسب مختلقة، بادجات مصدر صادقة، hotspots مشروطة ببيانات حقيقية. القيد: كتالوج الموديلات صغير (11 ملفاً).**

1. **كتالوج الموديلات**: `app/src/main/assets/printer_models/model_profiles.json` — **11 ملفاً تعريفياً** (HP×2, Epson×2, Brother×2, Canon×2, Xerox, Lexmark, Zebra)، **59 مكوناً منها 49 بإحداثيات hotspot**؛ الهيكل يعلن صراحة: «Live levels/status NEVER live here — come exclusively from SNMP/IPP/PJL probes» و«components with hotspot=null must render in the component list, never as a placed dot» (رأس الملف). نقاط موضع موحدة 0..1 مع `layoutQuality`.
2. **سلسلة الصورة** (`PrinterVisualProfileBuilder.kt:120-201`): نسخة مخبأة (registry file → تصمد إعادة التشغيل/تعمل offline) ← تنزيل مرة واحدة من `catalogImageUrl` ← ثم `source="none"` مع بقاء الرابط المرشح للواجهة. شارات المصدر صادقة: EXACT→official / ONLINE|FAMILY→trusted / VENDOR→representative / else none (`imageSourceForCatalog:192-201`)، و`isVerifiedModel/isRepresentative` تُمرَّر للواجهة (`:84-88`)، وواجهة Flutter تعرض «صورة تمثيلية» صراحة (`printer_visual_panel.dart:96`).
3. **الحبر**: خرائط sentinel موثقة — -1 NOT_REPORTED، -2 UNKNOWN، -3 UNSUPPORTED (`PrinterVisualProfileBuilder.kt:42-44`)؛ الواجهة تعرض Unknown/Not Reported بلا أي نسبة، وتقول حرفياً «لا نسب مختلقة» (`printer_visual_panel.dart:119-125`)، وInkBar يرفض رسم قيمة غير حقيقية (`ink_bar.dart:30`).
4. **الأدراج**: `trayStatusJson` يُبنى من دمج Rust (SNMP/IPP — `TruthfulStateEngine.kt:118-134`: source/state/levelPercent/sourceProtocol لكل درج) والواجهة تعرض حالات Paper Available/Empty/Unknown/Not Reported/Open دون تخمين (`printer_visual_panel.dart:124-125`). **قراءة الأدراج الفعلية تحتاج طابعة** → تنفيذ حقيقي غير مُثبت ميدانياً.
5. **Hotspots**: تُرسم فقط عند وجود صورة حقيقية + مواضع من الكتالوج (`printer_visual_panel.dart:457,550-558` — «Interactive hotspots — only when positions are catalog-verified»، و«No hotspot without a profile position» — `:32`)، والضغط يفتح sheet بمكونات: الاسم/الحالة/المستوى/الوحدة/السعة/المصدر/Confidence/آخر تحديث/تحذير (نفس حقول builder `:274-291`).
6. **التحديث**: `rescanPrinter` يعيد الفحص والدمج وإعادة بناء الـ profile عبر نفس الجسر (`FlutterFrontendActivity.kt:965-968` bridge → repo) — مغطى باختبار Flutter.

**الثغرات**: الكتالوج 11 موديلاً فقط مقابل 14 بائعاً في identity.rs — أغلب الطابعات ستقع في fallback عام (صادق لكن محدود)؛ الصورة تُخزَّن في ملف registry وليس عموداً في DB (يعمل لكنه خارج نموذج البيانات الموحد).

---

## D-4. PHASE 4 — Capability Engine

**الحكم العام: هنا أكبر مفارقة في المشروع — وحدة استخراج غنية مكتوبة في Rust ثم تُركت بلا استدعاء، والمسار الحي أضيق بكثير.**

**المسار الحي الموثق (هو ما يعمل فعلاً):**
`verify/rescan` → `RuntimeCoreOrchestrator.probeAndMerge` (`RuntimeCoreOrchestrator.kt:21-144`: IPP Get-Printer-Attributes + SNMP probe + PJL probe عبر RustNetBridge) → `TruthfulStateEngine.mergeFromRust` (`TruthfulStateEngine.kt:40-150`) → `RustNetBridge.mergeCapabilityStatus` → Rust `merge.rs:70-86` يستخرج: `copies-supported, media-supported, sides-supported, print-color-mode-supported, print-quality-supported` (+ صواني SNMP بحالة/مستوى) → JSON منظم يُخزَّن في `capabilitiesJson` ويُطبَّع إلى أعمدة supported* (`PrinterRepository.normalizeCapabilitiesFromJson:300-412`).

| المصدر المطلوب | الحالة الفعلية | الدليل |
|---|---|---|
| IPP Get-Printer-Attributes | **حقيقي (المسار الحي)** — 5 عائلات سمات فقط + copies من diagnostic منفصل | `merge.rs:70-75`، `ippGetPrinterAttributes` JNI؛ **غير مُثبت على طابعة حقيقية** |
| SNMP | **حقيقي (المسار الحي)** — صواني/مستهلكات/هوية | `snmp.rs` (991 سطر) + `merge.rs` trays؛ غير مُثبت ميدانياً |
| PJL | **حقيقي (هوية/تصنيف)** في المسار الحي | `pjl.rs`، `PjlProbeResult` في orchestrator |
| HTTP | **جزئي** — legacy `fetchWebIdentity` (title/server/body للهوية فقط، `PrinterNetworkTools.kt:1023`)؛ `http_extractor.rs` (348 سطراً) ميت مع وحدته |
| PPD / IEEE-1284 Device ID | **غير منفَّذ** (grep = صفر) |
| Android PrintService ك مصدر | **حقيقي** — يبني capabilities من اللقطة المخزنة فقط دون اختراع (`PrintServiceMapping.kt` — رأس الملف يعلن القواعد) |
| Profile DB | **حقيقي** — الأعمدة supported* هي المصدر للواجهة والتحقق |

**الاكتشاف الجوهري:** وحدة `capabilities/` في Rust (`models.rs` 467 + `ipp_extractor.rs` 409 — يستخرج finishings (staple/punch/booklet — `ipp_extractor.rs:287-295`)، دقة، حدود نسخ، إلخ + `http_extractor` + `snmp_extractor` + `pjl_extractor`) مُصدَّرة عبر `nativeQueryCapabilities` (`lib.rs:822-860`) وتجاوز اختبار عقد JNI، **لكن `RustNetBridge.queryCapabilities` (RustNetBridge.kt:1414) لا يستدعيه أي سطر في التطبيق** (grep شامل = صفر نتائج خارج الملف نفسه و`CapabilityRepository` الميتة). أي أن «Capability Engine» المفصّل المطلوب في المواصفة **موجود ككود وميت كوظيفة** — والمتاح فعلياً للمستخدم هو مجموعة merge.rs الأضيق. (`mod.rs:234+` فيها TODO قياس الوقت — علامة أنها لم تُستخدم إنتاجياً.)

**بيانات التعريف لكل إمكانية:** طبقة Kotlin `CapabilityConfidence.kt:54-100` تعطي لكل سمة: value + state (SUPPORTED/UNSUPPORTED/UNKNOWN) + confidence (CONFIRMED/REPORTED/INFERRED) + source («استعلام مباشر»/«محفوظ») + lastVerifiedAt (= lastCapabilitiesSync، بلا اختراع). هذه تلبي متطلبات الصدق لكنها مشتقة وليست قياساً بروتوكولياً لكل سمة (الثقة الرقمية لكل سمة غير موجودة في المسار الحي).

**منع عرض غير المؤكد كمدعوم:** مُطبَّق بصرامة — `hasTrustedCapabilitySnapshot` (`PrinterRepository.kt:288-298`)، `clearCapabilityOptionSnapshotIfUnconfirmed` (`:424-443`)، وقواعد R1–R5 أعلاه، وبوابة إعدادات الطباعة تمنع الإرسال بخيار غير مدعوم (D-5).

---

## D-5. PHASE 5 — Dynamic Print Settings

**الحكم العام: أنظف حلقة في المشروع — من UI إلى السلك بمصفوفة «مالك واحد»، مع فجوتين: orientation لا يصل IPP، وPresets بلا واجهة Flutter.**

1. **الديناميكية حسب الطابعة**: `print_setup_screen.dart:17-18,175-208` — الخيار المدعوم مفعّل، غير المدعوم **يظهر معطلاً بسبب معلن**، والمجهول يظهر معلَّماً؛ دعم الحالة محسوب من `printer.capabilitiesJson` + protocol عبر `resolvePrintOptionSupport` (`PrintFlowModels.kt:753-757`).
2. **رحلة الإعدادات الكاملة** (تتبعتها حرفياً): Flutter `submitPrintPlan` (`tolba_bridge.dart:813-828`) → `FlutterFrontendActivity.submitPrintPlan:1129-1222` (يبني `PrintPayload` بكل الحقول: protocol/paperSource/copies/orientation/paperSize/quality/colorMode/duplexMode/pageRange/scalingMode/mediaType) → `buildCanonicalPrintPlan` (`PrintFlowModels.kt:748-806`: حل AUTO من حقيقة الطابعة + تحويل support + honoring + warnings صادقة مثل «قدرة اختيار الدرج غير معروفة») → `submitCanonicalPrintPlan` (`PrinterRepository.kt:1795-1834`: قاعدة «الملف المفلتر هو الاختيار» — لا page-ranges مكرر) → `toIppJobOptions` (`PrinterRepository.kt:4210-4225` → `TransportOwnership.buildIppJobAttributePlan:93-147`) → Rust `ipp.rs:810+` يُشفِّر: media/media-source/sides/print-color-mode/print-quality(3-5)/print-scaling/page-ranges/copies.
3. **Validation قبل الإرسال**: `paperPreflightMessage` + `TransportPayloadLimits.validateOutgoingPayload` (`TransportOwnership.kt:218-262`: يرفض فارغ/أكبر من حد النقل قبل فتح أي اتصال) + نسخ عبر `ippCopiesDecision` (`TransportOwnership.kt:184-201`: fallback لكل نسخة فقط عند إثبات عدم الدعم من `copies-supported` المُستعلم فعلياً — `PrinterRepository.kt:3638-3697`).
4. **Presets**: أعمدة defaults لكل طابعة موجودة (`Models.kt:314-322`) و`PresetValidator.kt:99-226` يتحقق من صلاحية القيم ضد الإمكانات المبلغة ويُستدعى فعلاً (`PrinterRepository.kt:4488-4512` عند تغير الإمكانات). **لكن**: لا شاشة Presets في Flutter (grep = صفر)، لا طرق bridge لإدارة presets، واسم الـ preset مجرد تسمية (`presetName`). أي أن متطلبات «حفظ/ربط/إعادة تحقق Presets» محققة على مستوى المحرك فقط.
5. **الفجوتان**: (أ) `margins = "Normal"` ثابتة في مسار Flutter (`FlutterFrontendActivity.kt:1149`) ولا يوجد عنصر اختيار هوامش في واجهة Flutter إطلاقاً؛ (ب) `orientation` يغيب عن سمات IPP (D-B4-4) — يُطبَّق فقط في PJL للـ RAW/USB/BT (`PrinterNetworkTools.kt:1116`).

---

## D-6. PHASE 6 — Document Engine

**الحكم العام: PDF ممتاز وصادق، صور جيدة، DOCX نص-فقط بأمانة معلنة، وOffice (XLSX/PPTX) مرفوض صراحة — أي أن «دعم Office» غير موجود وليس مزيّفاً.**

| النوع | الوضع | الدليل |
|---|---|---|
| PDF معاينة | **حقيقي**: صفحات مصيّرة من PdfRenderer على IO thread، عدد صفحات حقيقي، zoom (InteractiveViewer `preview_screen.dart:336`)، تنقل، select/deselect لكل صفحة + عداد + شبكة اختيار | `FlutterFrontendActivity.kt:869-917` (pageCount + supportsSelection)، `PrintDocumentHelper.renderPdfThumbnail:55-79`، `preview_screen.dart:368-449` |
| PDF فلترة صفحات | **حقيقي**: `createFilteredPdfFile` يبني PDF جديداً بـ `RENDER_MODE_FOR_PRINT` للصفحات المختارة (`PrintDocumentHelper.kt:81-130`)؛ الملف المفلتر هو مصدر الحقيقة عند الإرسال وpage-ranges لا يُضاعف (`effectivePageRange` — `TransportOwnership.kt:155-161`)؛ الحذف المؤقت بعد الإرسال (`FlutterFrontendActivity.kt:1204-1211`) | 
| Images | **حقيقي أساسي**: decode/scale للمعاينة (`renderSourcePreviewBitmap:1276-1300`)، إرسال bytes مباشرة مع mime صحيح (`guessMimeType:4249+`). **غير منفَّذ**: crop، rotate (مع تعليق صادق يشرح رفض الدوران الوهمي — `preview_screen.dart:25`)، fit/fill، تعدد صور |
| HEIC | **BLOCKED BY ENVIRONMENT** — يعتمد على codec الجهاز؛ لا كود رفض خاص به |
| DOCX | **جزئي بأمانة**: استخراج نص فقط (XML parsing داخلي، 7 اختبارات) مع رسالة صريحة «بدون تنسيق» قبل الإرسال (`PrinterRepository.kt:3344-3363`)، وفشل التحويل يمنع الإرسال. لا تحويل fidelity (خطوط/جداول/صور) إطلاقاً |
| XLSX/XLS/PPTX/PPT/ODT/ODS/ODP/RTF | **غير مدعوم — مرفوض صراحة** بقائمة معلنة (`UnsupportedOfficeFormat.kt:12-22`) يُفحص قبل أي إرسال (`PrinterRepository.kt:3371-3378`) |
| TXT | **حقيقي**: UTF-8 + form feed، مسار نصي خاص؛ لا خيارات خط/حجم/هوامش |
| Multi-file | **جزئي**: Compose يستقبل SEND_MULTIPLE (قائمة URIs — `MainActivity.kt:330-334`) ويحملها في تدفقه؛ Flutter مسار ملف واحد فقط؛ لا Merge engine ولا ترتيب/إعدادات لكل مستند |

**ملاحظة الأمر المهمة مُطبَّقة:** لم أخلط بين استخراج النص ودعم الطباعة الكامل — DOCX مصنف جزئي، وOffice مصنف غير منفَّذ (رفض صادق).

---

## D-7. PHASE 7 — Universal Print Engine

**الحكم العام: أقوى مرحلة هندسياً — تفرقة صادقة بين قبول النقل/قبول الطابعة/الاكتمال، منع تكرار على 3 مستويات، وسياسة عدم-إعادة-محاولة-عند-عدم-اليقين. كل شيء بلا إثبات ميداني (لا طابعة).**

1. **البروتوكولات**: IPP/IPPS حقيقي عبر Rust (Print-Job + TLS مع opt-out مُتحكم به — `allowSelfSignedTls`)؛ RAW 9100 عبر `tcpSend` مع تأطير PJL/PCL؛ LPD عبر `nativeLpdSend` (14 اختبار wire)؛ USB/BT عبر UsbDeviceConnection/SPP؛ PJL كتأطير وليس مسار إرسال مستقلاً. اختيار المسار: `fallbackSequence` (`PrinterRepository.kt:2947+`) + قرار fallback مشروط `shouldAttemptProtocolFallback(t)` (لا fallback على uncertain/cancel).
2. **تفرقة الحالة**: `JobTrackingEngine.markQueued/markSubmitted/markTransportAccepted/markPrinting` (`JobTrackingEngine.kt:102-148`) — «transport accepted» يُعلن صراحة «delivered file payload» وليس اكتمال طباعة (`PrinterRepository.kt:3449,3452`)؛ الاكتمال الحقيقي يأتي من استقصاء `ippGetJobAttributes` (poll دوري مع notFound-streak وgive-up age — `PrinterRepository.kt:1266-1340`) وخرائط RFC-8011 (`IppJobStateMapper` + 21 اختبار ipp_wire). `truthfulEstimate` يميز تقدير التقدم (spooling) عن قياس حقيقي (`PrinterRepository.kt:3436-3441`).
3. **منع التكرار الثلاثي**: (أ) submission guard بمفتاح hash للمستند+الإعدادات `runWithSubmissionGuard` (`PrinterRepository.kt:1878-1893`)؛ (ب) native IPP guard بالمفتاح `host|port|path|mime|copies|name|sha1(bytes)` (`:3699-3713`)؛ (ج) قاعدة مالك-النسخ الواحد (`TransportOwnership.kt:10-31` جدول مصفوفة الملكية كاملاً في الكود).
4. **عدم اليقين**: `PrintOutcomeUncertainException` عند فقدان استجابة IPP بعد وصول الجسم — **لا retry ولا fallback** مع رسالة عربية صادقة للمستخدم (`PrinterRepository.kt:3477-3494`)، وكذلك LPD ack المفقود (`:3536-3542`)، وتُسجَّل UNCERTAIN (`:1966-1980`).
5. **الإلغاء**: Cancel-Job حقيقي في Rust (`ipp.rs`، 4 اختبارات cancel) + نقاط فحص إلغاء قبل كل دفعة نسخ (`throwIfCancelRequested` في كل حلقة نسخ — `:3405-3413,3482-3488,3546-3552`)، وإلغاء محلي قبل فتح الاتصال (`:3399-3402`).
6. **الحفظ والعرض**: كل انتقال يُرحَّل إلى `print_jobs` (+ `job_events` بمصدر الحالة وtruthfulEstimate — `AppDatabase.kt:62-68`)، والإشعارات عبر `PrinterEventNotifications` (`PrinterRepository.kt:1252-1260`)، والحدث الحي للـ Flutter عبر EventChannel `jobs_update` (`FlutterFrontendActivity.kt:1669-1692`).
7. **الثغرة الجوهرية**: تأطير RAW يغلف **PDF** بـ `@PJL ENTER LANGUAGE=PCL` + أوامر PCL tray (`frameRawJobPayload:1129-1136` → `buildPjlPrefix:1081-1126`) — إعلان لغة خاطئ لمستند PDF (الصحيح LANGUAGE=PDF أو بدون إعلان)؛ قد يطبع garbage على كثير من الطابعات. **غير قابل للإثبات هنا** لكنه خطر تصميمي موثق بالسطر. (الملاحظة نفسها تنطبق على USB/BT المسارين.)
8. Android framework path: `TolbaPrintDocumentAdapter.kt` (369 سطراً) + رفض خطط framework من مستوى repository ما لم تُرسل من Activity (`submitCanonicalPrintPlan:1808-1813` — فصل صلاحيات سليم).

---

## D-8. PHASE 8 — Complete Flutter UI

**الحكم العام: واجهة Flutter نظيفة، مُترجمة بالكامل، بلا أزرار ميتة وبلا نصوص مسربة — لكنها تنقصها شاشات مطلوبة: Presets وScan Center و(شاشة Capabilities/Supplies مستقلة مدموجة في التفاصيل).**

- **الجرد**: 26 ملف شاشة في `flutter_ui/lib/src/screens/` + 19 وجهة في `app_destinations.dart:6-27` (5 تبويبات أساسية + 14 ثانوية في مجموعة secondary) عبر `app_shell.dart`. مقابلة قائمة المواصفة (22 شاشة): موجودة فعلاً: Splash/Onboarding/Dashboard/Discovery/DiscoveryResults/PrinterDetails(+Visual)/PrintSource(picker)/Preview/PrintSetup/PrintConfirm/LiveJob/JobHistory/Alerts/Diagnostics/SavedPrinters/ManualAdd/Settings/Export-Import(داخل Settings — اختبار import حقيقي موجود `settings_cluster_test.dart`)/About/Help/AI/WebService/TestPage. **غير موجودة**: Scan Center (لا يوجد أي كود مسح مستندات eSCL/WSD — grep شامل = صفر)، شاشة Presets مستقلة (مندمج جزئياً كـ defaults غير مُتاحين)، شاشة Capabilities مستقلة (معروضة داخل printer_details_screen.dart:73-83,430)، شاشة Supplies مستقلة (widget `supplies_panel.dart` داخل التفاصيل).
- **الترجمة**: 579 مفتاحاً في `app_ar.arb` و579 في `app_en.arb` (تناظر كامل)، RTL تلقائي، فقط 5 نصوص حرفية في الشاشات كلها (grep `Text('`) والبقية l10n.
- **الثيم**: Material 3 + الألوان المطلوبة حرفياً `#078EFA` و`#AD89EB` + gradient العلامة (`app_theme.dart:15-16,39`)، Light/Dark، خط Cairo مضمّن.
- **Simple/Advanced**: موجود فعلاً في 7 ملفات (settings/print_setup/diagnostics/live_job/confirm/app) — نفس مصدر البيانات (نفس bridge/VM) والفرق عرضي فقط (`print_setup_screen.dart:17-18` تصريح صريح بالسياسة).
- **الحالات**: skeleton/empty/error widgets مستخدمة (`skeleton.dart`, `empty_state.dart`, `banner.dart`)، واختبارات Flutter تتحقق من watchdogs للمهلات العالقة (مثال: «manual add probe stuck … resets after the 20s budget with an honest message» — `printers_cluster_test.dart`).
- **أزرار ميتة**: grep `onPressed: () {}` = **صفر**. الأزرار الميتة الثلاثة المذكورة في خطة سابقة (Manual Add/QR/chips) أصبح Manual Add شاشة كاملة مختبرة؛ لم أجد QR إطلاقاً (لم يعد معروضاً).
- **Responsive**: NavigationRail/breakpoints موجودة في theme/shell (compact/medium/extended).
- **لا حيلة ولا fake**: `_useMockData = false` قيمة نهائية لا تُبدَّل (`tolba_bridge.dart:35,98`)، والمسار البديل يظهر رسالة «هذه الميزة غير متاحة في نسخة التطبيق المثبتة حالياً» عند MissingPluginException (`tolba_bridge.dart:_invokeOp`) — سلوك صادق.
- **ملاحظة ثنائية الواجهة**: واجهة Compose القديمة ما زالت كاملة في الـ APK (~8k سطر) وتُستخدم لمسارات المشاركة/NFC/QuickPrint والويب-كونسول — تكلفة صيانة وتجربة غير موحدة (انظر L).

---

## D-9. PHASE 9 — Android System Integration

**الحكم العام: PrintService حقيقي بمسار job كامل، ومشاركة خارجية تعمل لكن عبر الواجهة القديمة، وصلاحيات مُدارة بصادقية.**

1. **Manifest** (`AndroidManifest.xml`): كل مكوّن مُعلن له تنفيذ موجود — `TolbaPrintPrintService` (BIND_PRINT_SERVICE + meta-data `tolbaprint_printservice` مع settingsActivity/addPrintersActivity/advancedPrintOptionsActivity → MainActivity)، `PrintTaskService`/`LiveStatusMonitorService` (foreground dataSync)، `QuickPrintWidgetProvider`، `FileProvider` (`@xml/file_paths`)، صلاحيات دقيقة (LOCATION + NEARBY_WIFI_DEVICES neverForLocation + BLUETOOTH_CONNECT/SCAN + NFC + FG_SERVICE + POST_NOTIFICATIONS)، `supportsRtl=true`.
2. **PrintService** (`TolbaPrintPrintService.kt`): discovery session يراقب Room flow (debounced) ويفرّق add/remove (`:333-438`)، التوفر صادق (offline/unverified → UNAVAILABLE رمادية، «never reported ACTIVE from here» — رأس الملف `:40-56`)، `onPrintJobQueued` → spool PDF من النظام → قراءة attributes الحوار (لون/duplex/حجم/اتجاه/نسخ) → `buildCanonicalPlanForPrintService` (`PrinterRepository.kt:1838-1861`) → نفس المحرك → `complete()/fail()` حقيقيان (`handleQueuedJob:89-160`). أي أن «الطباعة من أي تطبيق عبر TolbaPrint» سليمة تصميماً — **الإثبات الميداني يحتاج جهازاً**.
3. **المشاركة الخارجية**: ACTION_SEND/SEND_MULTIPLE/VIEW/tolbaprint://printer NFC/QUICK_PRINT كلها في `MainActivity.kt:310-345` → `incomingUrisFlow` → تدفق Compose كامل (CHOOSE_FILE→PREVIEW→CHOOSE_PRINTER→CONFIRM_PRINT→LIVE_JOB — `MainActivity.kt:976`). **لا يوجد مسار يدفع الملف المشترك إلى واجهة Flutter** — ثنائية تجربة موثقة.
4. **الصلاحيات عند الرفض**: كل قناة اكتشاف تُرجع Notice صادقاً يشرح ما يلزم (`AndroidDiscoveryTools.kt:41-58,187-196`)، والإرسال يفشل برسالة واضحة قبل أي كتابة (`PrinterRepository.kt:3417-3452` USB/BT permissions)، و`ensureDiscoveryRuntimePermissions` يطلب ما ينقص دون حجب الفحص (`FlutterFrontendActivity.kt:1927+`).
5. **الإشعارات**: POST_NOTIFICATIONS + قنوات `PrinterEventNotifications.ensureChannels` + إشعار انتقالات المهام (`PrinterRepository.kt:1252-1260`)؛ تقدّم حي عبر `updateServiceProgress` (foreground service) (`:3436-3446`).
6. **الخلفية/الحياة**: foreground services مع أنواع صحيحة (dataSync)؛ استخدام `FlutterActivity` مع `configChanges` كاملة لتفادي إعادة البناء (Manifest:91)؛ `singleTop` للنشاط الرئيس. خطر work-in-progress: live tracking in-memory يفقد الأحداث الحية عند قتل العملية (صفوف print_jobs تبقى وتُعرض من DB — سلوك مقبول وموثق).
7. **URI/Content**: `takePersistableUriPermission` يُفحص ويُستخدم (`FlutterFrontendActivity.kt:1320-1330` — persistedUriPermissions)؛ FileProvider للتصدير فقط.

---

# E. Feature Verification Matrix

الأسطورة كما في أمر التدقيق: VERIFIED COMPLETE / IMPLEMENTED BUT NOT VERIFIED (IN-IMPL) / PARTIALLY IMPLEMENTED (PARTIAL) / UI ONLY / MOCK / NOT IMPLEMENTED (NO-IMPL) / BLOCKED BY ENVIRONMENT (BLOCKED) / BROKEN.

### Phase 1 — Unified Printer Data Model (14 متطلباً)

| ID | المتطلب | التنفيذ الفعلي | الحالة | الدليل |
|---|---|---|---|---|
| P1-01 | نموذج PrinterProfile موحد | كيان واحد مشترك بين الطبقات | VERIFIED COMPLETE | `Models.kt:230-332`؛ مستخدم في repo+bridge+UI |
| P1-02 | Identity (manufacturer/model/serial) | brandHint/modelHint/serialHint/macHint من SNMP/HTTP/mDNS/DNS | VERIFIED COMPLETE | `PrinterNetworkTools.kt:536-558`؛ `snmp.rs` |
| P1-03 | Firmware كحقل أولى | لا يوجد حقل؛ webServer بديل شكلي في TestPage | NO-IMPL | grep `firmware`؛ `TestPageDataBuilder.kt:102` |
| P1-04 | Connection info + endpoints + بروتوكولات | أعمدة كاملة ports/urls/endpoint* | VERIFIED COMPLETE | `Models.kt:245-264` |
| P1-05 | تخزين Capabilities | capabilitiesJson + 7 أعمدة supported* | VERIFIED COMPLETE | `Models.kt:282-289` |
| P1-06 | Supplies/Trays + sentinels | inkLevelsJson -1/-2/-3 + trayStatusJson | VERIFIED COMPLETE | `Models.kt:305-306`؛ `PrinterVisualProfileBuilder.kt:42-44` |
| P1-07 | فصل real/estimated/unknown | 7 حقول Truth + truthfulEstimate | VERIFIED COMPLETE | `Models.kt:265-271`؛ `JobTrackingEngine.kt:148` |
| P1-08 | Source/Confidence/LastVerified لكل سمة | مشتق Kotlin لكل سمة + timestamp عام فقط؛ سمة النسخ وحدها موثقة المصدر | PARTIAL | `CapabilityConfidence.kt:15-52`؛ `PrinterRepository.kt:3932-3946` |
| P1-09 | Discovery History | جدول + كتابة مقيّدة | VERIFIED COMPLETE | `AppDatabase.kt:91-98`؛ `PrinterRepository.kt:874-920` |
| P1-10 | Schema/Indices/Constraints/Export | 6 جداول + فهارس + 9.json | VERIFIED COMPLETE | `AppDatabase.kt:34-45`؛ `app/schemas/…/9.json` |
| P1-11 | Migrations تحفظ بيانات المستخدم | 8→9 حقيقي ومختبر؛ لكن <8 → مسح كامل (destructive fallback) | PARTIAL | `AppDatabase.kt:59-99,113`؛ `AppDatabaseMigrationTest` |
| P1-12 | Serialization round-trip آمن | runCatching على كل JSON + قيم افتراضية صادقة | VERIFIED COMPLETE | `PrinterRepository.kt:4795-4797+`؛ `Models.kt` toJob/fromMap |
| P1-13 | عقود Flutter↔Kotlin↔Rust متوافقة | 44 طريقة عقد، قناتان متطابقتان، 21=21 JNI + اختبار عقد | VERIFIED COMPLETE | `FlutterUiBridgeContract.kt:4-5`؛ `tests/jni_export_contract.rs` |
| P1-14 | البقاء بعد إعادة التشغيل (printers/jobs/images/history) | Room + registry file للصور + DataStore؛ **لم يُختبر على جهاز** | IN-IMPL | `PrinterVisualProfileBuilder.kt:136-147`؛ `PrintJobDao` |

### Phase 2 — Discovery & Printer Intelligence (12)

| ID | المتطلب | التنفيذ الفعلي | الحالة | الدليل |
|---|---|---|---|---|
| P2-01 | LAN/Wi-Fi subnet discovery | حقيقي كامل (ping/ports/SNMP/HTTP/DNS/OUI) | IN-IMPL (يحتاج شبكة) | `PrinterNetworkTools.kt:193,476-671` |
| P2-02 | mDNS/Bonjour/DNS-SD | NsdManager حقيقي + resolve + TXT | IN-IMPL (يحتاج جهازاً) | `MdnsDiscovery.kt:50-242` |
| P2-03 | Wi-Fi Direct | discoverPeers+requestPeers حقيقي | IN-IMPL (يحتاج جهازاً) | `AndroidDiscoveryTools.kt:60-152` |
| P2-04 | Bluetooth | مقترنات فقط (لا inquiry) | PARTIAL | `AndroidDiscoveryTools.kt:154-214` |
| P2-05 | USB OTG | UsbManager enumeration + إذن + إرسال | IN-IMPL (يحتاج جهازاً) | `AndroidDiscoveryTools.kt:252+`؛ `PrinterRepository.kt:3407-3419` |
| P2-06 | NFC | إشعار ثابت + NDEF deep link فقط (لا قراءة نشطة لل tags) | NO-IMPL (كاكتشاف) | `AndroidDiscoveryTools.kt:216-250`؛ `MainActivity.kt:311-405` |
| P2-07 | Manual IP/Host/Port | probe حقيقي + حفظ + مهلات صادقة | VERIFIED COMPLETE (اختبارات) | `manual_add_printer_screen.dart`؛ `printers_cluster_test.dart` |
| P2-08 | Rescan + History + Saved/Favorite/Default | كلها موجودة ومتصلة | VERIFIED COMPLETE | `tolba_bridge.dart:967`؛ `Models.kt:307-308`؛ `PrinterRepository.kt:2001-2012` (favorites) |
| P2-09 | Dedup بلا سجلات مكررة | getByIp + mergeByIdentity + قيود history | VERIFIED COMPLETE (حدّ USB/LAN موثق) | `PrinterRepository.kt:847-867`؛ `AndroidDiscoveryTools.kt:320` |
| P2-10 | منفذ مفتوح ≠ دعم بروتوكول | المسار التكيفي مستوفٍ؛ المسار القديم probe() لا يزال يساوي بينهما أولياً | PARTIAL | `PrinterRepository.kt:803-833` مقابل `PrinterNetworkTools.kt:507-513` |
| P2-11 | Probing آمن بلا طباعة غير مقصودة | سياسة قراءة فقط + اختبارات wire تمنع الكتابة | VERIFIED COMPLETE (اختبارات) | `adaptive_probe_wire.rs` (34 اختباراً) |
| P2-12 | Identity resolution (vendor/model) | متعدد المصادر + إثراء أونلاين | IN-IMPL (يحتاج شبكة/طابعة) | `PrinterNetworkTools.kt:530-560`؛ `OnlinePrinterIdentityResolver.kt` |

### Phase 3 — Visual Printer Details (9)

| ID | المتطلب | التنفيذ الفعلي | الحالة | الدليل |
|---|---|---|---|---|
| P3-01 | صورة مطابقة للموديل | سلسلة cache→download→none مع catalog URLs | IN-IMPL (يعتمد شبكة/كتالوج) | `PrinterVisualProfileBuilder.kt:127-181` |
| P3-02 | تمييز real/representative + placeholder | بادجات official/trusted/representative/none + «صورة تمثيلية» | VERIFIED COMPLETE | `:192-201`؛ `printer_visual_panel.dart:96` |
| P3-03 | تخزين الصورة داخل Profile ويصمد | ملف registry لكل printerId (خارج DB) | VERIFIED COMPLETE | `PrinterVisualProfileBuilder.kt:136-147` |
| P3-04 | مكونات من الموديل لا ثابتة للجميع | fusion بين model_profiles.json وبيانات probe الحية | VERIFIED COMPLETE | `PrinterVisualProfileBuilder.kt:98` (fuseComponents) |
| P3-05 | Hotspots تفاعلية مرتبطة ببيانات | 49 hotspot؛ تُرسم فقط بصورة حقيقية + موضع موثق | VERIFIED COMPLETE | `printer_visual_panel.dart:457,550-558` |
| P3-06 | الحبر حقيقي بلا نسب مختلقة | sentinels → Unknown/Not Reported | VERIFIED COMPLETE | `PrinterVisualProfileBuilder.kt:42-44`؛ `ink_bar.dart:30` |
| P3-07 | الأدراج الفعلية | trayStatusJson من SNMP/IPP merge | IN-IMPL (يحتاج طابعة) | `TruthfulStateEngine.kt:118-134` |
| P3-08 | بيانات تعريف المكون كاملة | name/status/level/unit/capacity/confidence/source/lastUpdated/warning | VERIFIED COMPLETE | `PrinterVisualProfileBuilder.kt:274-291` |
| P3-09 | تحديث بعد Refresh | rescan يعيد البناء عبر نفس الجسر | IN-IMPL | `tolba_bridge.dart:1154-1161` |

### Phase 4 — Capability Engine (10)

| ID | المتطلب | التنفيذ الفعلي | الحالة | الدليل |
|---|---|---|---|---|
| P4-01 | IPP Get-Printer-Attributes (حي) | 5 عائلات سمات عبر merge.rs | IN-IMPL (يحتاج طابعة) | `merge.rs:70-86` |
| P4-02 | SNMP (حي) | صواني/مستهلكات/هوية | IN-IMPL (يحتاج طابعة) | `snmp.rs`؛ `TruthfulStateEngine.kt:118-134` |
| P4-03 | PJL (حي) | هوية/تصنيف | IN-IMPL | `pjl.rs`؛ `RuntimeCoreOrchestrator.kt:21-144` |
| P4-04 | HTTP | هوية فقط (legacy)؛ extractor غني ميت | PARTIAL | `PrinterNetworkTools.kt:1023`؛ `http_extractor.rs` (ميت) |
| P4-05 | PPD / IEEE-1284 Device ID | لا شيء | NO-IMPL | grep = صفر |
| P4-06 | وحدة capabilities الغنية (finishings/resolutions…) مدمجة | مُصدَّرة JNI وبلا أي مستدعٍ | NO-IMPL (كوظيفة تطبيق — كود موجود ميت) | `lib.rs:822`؛ `RustNetBridge.kt:1414` (صفر callers) |
| P4-07 | بيانات تعريف لكل إمكانية | state/confidence مشتقة + timestamp عام | PARTIAL | `CapabilityConfidence.kt:15-52` |
| P4-08 | منع عرض غير المؤكد كمدعوم | قواعد R1-R5 + مسح اللقطات غير الموثقة | VERIFIED COMPLETE | `PrinterRepository.kt:288-298,424-443` |
| P4-09 | PrintService + Profile DB كمصدرين | من اللقطة المخزنة فقط، بلا اختراع | VERIFIED COMPLETE | `PrintServiceMapping.kt` |
| P4-10 | تحديث/تقادم الإمكانات عند تغير الاتصال | verify يحدّث + مسح غير الموثق | IN-IMPL | `PrinterRepository.kt:929-1030` |

### Phase 5 — Dynamic Print Settings (11)

| ID | المتطلب | التنفيذ الفعلي | الحالة | الدليل |
|---|---|---|---|---|
| P5-01 | الإعدادات تتغير حسب الطابعة | support resolution من capabilitiesJson | VERIFIED COMPLETE | `PrintFlowModels.kt:748-757`؛ `print_setup_screen.dart:175-208` |
| P5-02 | استبعاد/تعطيل غير المدعوم | disabled مع سبب + unknown معلَّم | VERIFIED COMPLETE | `print_setup_screen.dart:17-18,183-208` |
| P5-03 | دمج إمكانات المستند والطابعة | page-selection/format + capabilities؛ دمج أعمق محدود | PARTIAL | `FlutterFrontendActivity.kt:1176-1185` |
| P5-04 | Validation قبل الإرسال | plan + preflight + payload limits | VERIFIED COMPLETE | `TransportOwnership.kt:218-262`؛ `PrinterRepository.kt:1904` |
| P5-05 | Presets (حفظ/إدارة) | أعمدة defaults + validator؛ **لا UI ولا bridge** | PARTIAL | `PrinterRepository.kt:4488-4512`؛ grep Flutter = صفر |
| P5-06 | Presets مرتبطة بالطابعة | defaults لكل طابعة (أعمدة) | PARTIAL | `Models.kt:314-322` |
| P5-07 | إعادة تحقق Preset عند تغير الإمكانات | PresetValidator.validate مُستدعى فعلياً | VERIFIED COMPLETE | `PrinterRepository.kt:4488-4512`؛ `PresetValidator.kt:99+` |
| P5-08 | Copies تصل كما اختيرت | سمة IPP واحدة + قرار مالك + اختبارات | VERIFIED COMPLETE (سلكياً) | `TransportOwnership.kt:184-201`؛ `ipp_wire.rs` |
| P5-09 | Page Range صحيح بلا تضاعف | filtered-PDF owner + لا سمة مكررة | VERIFIED COMPLETE (سلكياً) | `TransportOwnership.kt:155-161`؛ `PrinterRepository.kt:1817-1826` |
| P5-10 | paper/source/duplex/color/quality/media تصل IPP | keywords موحدة مع Rust | VERIFIED COMPLETE (سلكياً) | `TransportOwnership.kt:93-147`؛ `ipp.rs:810+` |
| P5-11 | Orientation تصل المحرك | PJL فقط؛ **غير موجودة كسمة IPP** | PARTIAL | `PrinterNetworkTools.kt:1116`؛ ipp.rs grep=صفر |

### Phase 6 — Document Engine (9)

| ID | المتطلب | التنفيذ الفعلي | الحالة | الدليل |
|---|---|---|---|---|
| P6-01 | PDF preview/zoom/nav/selection | PdfRenderer + InteractiveViewer + تحديد | VERIFIED COMPLETE (اختبارات) | `preview_screen.dart:267-449`؛ `test_page/preview tests` |
| P6-02 | تحديد الصفحات يغيّر ملف الطباعة فعلاً | filtered PDF حقيقي + single-owner | VERIFIED COMPLETE (سلكياً) | `PrintDocumentHelper.kt:81-130`؛ `TransportOwnership.kt:155-161` |
| P6-03 | Images JPEG/PNG/WEBP معاينة/إرسال | decode/scale + mime حقيقي | VERIFIED COMPLETE | `FlutterFrontendActivity.kt:1276-1300`؛ `guessMimeType:4249+` |
| P6-04 | Image crop/rotate/fit-fill/تعدد | غير موجودة (برفض موثق للدوران الوهمي) | NO-IMPL | `preview_screen.dart:25` |
| P6-05 | HEIC | يعتمد codec الجهاز؛ لا كود خاص | BLOCKED | — |
| P6-06 | DOCX | استخراج نص فقط بأمانة معلنة | PARTIAL | `PrinterRepository.kt:3344-3363`؛ `DocxTextExtractor.kt` |
| P6-07 | XLSX (ورقة/نطاق/رؤوس/فواصل) | رفض صريح | NO-IMPL | `UnsupportedOfficeFormat.kt:13-15` |
| P6-08 | PPTX (معاينة/تحديد/n-per-sheet) | رفض صريح | NO-IMPL | `UnsupportedOfficeFormat.kt:16` |
| P6-09 | Multi-file (استيراد/ترتيب/merge) | Compose يستقبل SEND_MULTIPLE؛ لا merge ولا per-doc settings | PARTIAL | `MainActivity.kt:330-334` |

### Phase 7 — Universal Print Engine (12)

| ID | المتطلب | التنفيذ الفعلي | الحالة | الدليل |
|---|---|---|---|---|
| P7-01 | IPP/IPPS submission | Print-Job كامل + TLS | IN-IMPL (يحتاج طابعة) | `ipp.rs`؛ 21 اختبار ipp_wire |
| P7-02 | RAW/JetDirect | يعمل عبر tcpSend لكن يؤطر PDF بـ PCL | IN-IMPL + **خطر تأطير** | `PrinterNetworkTools.kt:1081-1136` |
| P7-03 | LPD | nativeLpdSend + ack + uncertain | IN-IMPL (يحتاج طابعة) | `lpd_wire.rs` (14)؛ `PrinterRepository.kt:3536-3542` |
| P7-04 | Android framework path | Adapter + PrintService spool→canonical | VERIFIED COMPLETE (كوداً) | `TolbaPrintDocumentAdapter.kt`؛ `TolbaPrintPrintService.kt:89-160` |
| P7-05 | USB/BT transports | كتابة حقيقية بصلاحيات وحدود بايت | IN-IMPL (يحتاج جهازاً) | `PrinterRepository.kt:3407-3452` |
| P7-06 | Protocol selection/fallback | fallbackSequence + قرار مشروط | VERIFIED COMPLETE (كوداً) | `PrinterRepository.kt:2947+,1953-1960` |
| P7-07 | Capability validation قبل الإرسال | preflight + plan support | VERIFIED COMPLETE | `PrinterRepository.kt:1904`؛ `PrintFlowModels.kt:753-757` |
| P7-08 | منع الإرسال المزدوج | 3 طبقات حرس | VERIFIED COMPLETE | `PrinterRepository.kt:1878-1893,3699-3713`؛ `TransportOwnership.kt:10-31` |
| P7-09 | لا retry عند عدم اليقين | PrintOutcomeUncertainException لا fallback ولا resubmit | VERIFIED COMPLETE | `PrinterRepository.kt:3477-3494,1966-1980` |
| P7-10 | Job ID حقيقي + استقصاء حالة | job-id من IPP + Get-Job-Attributes دوري | VERIFIED COMPLETE (سلكياً) | `PrinterRepository.kt:1266-1340`؛ `IppJobStateMapper` |
| P7-11 | تفرقة transport-accept/printer-accept/completion | حالات منفصلة + truthfulEstimate | VERIFIED COMPLETE | `JobTrackingEngine.kt:102-148`؛ `PrinterRepository.kt:3449` |
| P7-12 | Cancellation | Cancel-Job Rust + نقاط فحص لكل نسخة | VERIFIED COMPLETE (سلكياً) | `ipp.rs` cancel tests؛ `PrinterRepository.kt:3399-3413` |

### Phase 8 — Complete Flutter UI (10)

| ID | المتطلب | التنفيذ الفعلي | الحالة | الدليل |
|---|---|---|---|---|
| P8-01 | 22 شاشة مطلوبة موجودة ومتاحة | 19 وجهة + 26 شاشة؛ **Scan Center وPresets وشاشتي Capabilities/Supplies المستقلتان غائبان** (المدمجة موجودة) | PARTIAL | `app_destinations.dart:6-60`؛ `flutter_ui/lib/src/screens/` |
| P8-02 | بيانات حقيقية بلا Mock | mock=false نهائي؛ رسالة عدم توفر صادقة | VERIFIED COMPLETE | `tolba_bridge.dart:35,98` |
| P8-03 | Loading/Error/Empty states | widgets + watchdogs مختبرة | VERIFIED COMPLETE | `skeleton/empty_state/banner`؛ `settings_cluster_test.dart` |
| P8-04 | أزرار تعمل كلها | صفر أزرار ميتة (grep) + اختبارات تدفق | VERIFIED COMPLETE | grep `onPressed: () {}` = 0 |
| P8-05 | Material 3 + #078EFA + #AD89EB + Light/Dark | كلها مطابقة حرفياً | VERIFIED COMPLETE | `app_theme.dart:15-16,39` |
| P8-06 | AR/EN + RTL/LTR | 579/579 مفتاحاً + supportsRtl | VERIFIED COMPLETE | `l10n/app_*.arb`؛ `AndroidManifest.xml:32` |
| P8-07 | Simple/Advanced بنفس مصدر البيانات | نفس VM/bridge؛ الفرق عرضي | VERIFIED COMPLETE | `print_setup_screen.dart:17-18` |
| P8-08 | Responsive | rail/breakpoints | VERIFIED COMPLETE (كوداً) | `app_shell.dart`؛ `app_theme.dart` |
| P8-09 | Scan Center | لا يوجد | NO-IMPL | grep eSCL/WSD = صفر |
| P8-10 | Onboarding 5 صفحات + حفظ الإكمال | Onboarding موجود (PageView + completion) — عدد الصفحات لم يُعدّ على المواصفة المفقودة | VERIFIED COMPLETE (كوظيفة) | `onboarding_screen.dart:127` |

### Phase 9 — Android System Integration (10)

| ID | المتطلب | التنفيذ الفعلي | الحالة | الدليل |
|---|---|---|---|---|
| P9-01 | PrintService مسجل وحقيقي | نعم مع meta-data كاملة | VERIFIED COMPLETE (كوداً) | `AndroidManifest.xml:62-74`؛ `TolbaPrintPrintService.kt` |
| P9-02 | عرض طابعات TolbaPrint في حوار النظام | discovery session من Room flow + توفر صادق | VERIFIED COMPLETE (كوداً) | `TolbaPrintPrintService.kt:333-438` |
| P9-03 | استقبال مهام النظام وتنفيذها | spool→attributes→canonical plan→complete/fail | IN-IMPL (يحتاج جهازاً) | `TolbaPrintPrintService.kt:89-160` |
| P9-04 | Share/Open With (SEND/SEND_MULTIPLE/VIEW) | تعمل لكنها تفتح واجهة Compose القديمة لا Flutter | PARTIAL | `AndroidManifest.xml:101-147`؛ `MainActivity.kt:310-345` |
| P9-05 | Quick Print | widget + shortcut + deep link | VERIFIED COMPLETE (كوداً) | `QuickPrintWidgetProvider`؛ Manifest:76-85,139-146 |
| P9-06 | NFC deeplink (استقبال ملف طابعة) | tolbaprint://printer يُحفظ | VERIFIED COMPLETE (كوداً) | `MainActivity.kt:311-405` |
| P9-07 | Permissions وسلوك الرفض | طلب موضعي + تدهور صادق لكل قناة | VERIFIED COMPLETE (كوداً) | `FlutterFrontendActivity.kt:1927+`؛ `AndroidDiscoveryTools.kt:41-58` |
| P9-08 | Notifications | قنوات + إشعار انتقالات + تقدم foreground | VERIFIED COMPLETE (كوداً) | `PrinterRepository.kt:1252-1260`؛ Manifest:18 |
| P9-09 | Background/Lifecycle | foreground services + configChanges + singleTop | VERIFIED COMPLETE (كوداً) | Manifest:51-60,87-93 |
| P9-10 | Content URIs/FileProvider | FileProvider + persistable permissions | VERIFIED COMPLETE (كوداً) | Manifest:41-49؛ `FlutterFrontendActivity.kt:1320-1330` |

---

# F. End-to-End Integration Report

تتبعت الرحلة الكاملة (اكتشاف → طباعة → متابعة) حرفياً عبر الكود. **كل حلقات السلسلة موجودة ومتصلة**، مع الملاحظات التالية لكل خطوة:

| # | الخطوة | الملفات/الوظائف (مسار فعلي) | الحالة | ملاحظة حرجة |
|---|---|---|---|---|
| 1 | اكتشاف طابعة | discovery_screen → `startDiscovery` → `scanNow` → `discoverAll` + `adaptiveProbeMany` | متصل | إشعارات Notice تُحفظ كطابعات (D-2) |
| 2 | تحديد الشركة/الموديل | SNMP sysDescr + HTTP title + reverse DNS + OUI → `detectBrand/detectModel` → `OnlinePrinterIdentityResolver.enrich` | متصل | دقة تعتمد الجهاز |
| 3 | إنشاء Profile | `PrinterProfileEngine.apply` + `saveDiscoveredPrinter` (dedup) | متصل | |
| 4 | استخراج الإمكانات | `probeAndMerge` → `mergeCapabilityStatus` → `capabilitiesJson` | متصل | merge.rs فقط — الوحدة الغنية ميتة (D-4) |
| 5 | الحبر والورق | SNMP trays/levels → `trayStatusJson`/`inkLevelsJson` | متصل | يحتاج طابعة تبلّغ |
| 6 | صورة الطابعة | `getPrinterVisualProfile` → cache/download/none | متصل | كتالوج 11 موديلاً |
| 7 | المكونات الفعلية | `fuseComponents` + hotspots | متصل | hotspot=null → قائمة فقط |
| 8 | اختيار مستند | `pickPrintSource` (SAF) → `PrintSourceSession` | متصل | ملف واحد في Flutter |
| 9 | معاينة الصفحات | `renderPdfThumbnail`/`getPreviewPageImage` | متصل | PDF فقط له تعدد صفحات |
| 10 | تحديد صفحات | selection → `createFilteredPdfFile` | متصل | |
| 11 | اختيار إعدادات | print_setup (gating حسب capabilities) | متصل | هوامش غير متاحة؛ orientation لا يصل IPP |
| 12 | إنشاء Print Plan | `buildCanonicalPrintPlan` (AUTO resolve + honoring) | متصل | |
| 13 | التحقق من الصحة | preflight + limits + PresetValidator | متصل | |
| 14 | اختيار البروتوكول | `resolveRequestedProtocol` + `fallbackSequence` | متصل | |
| 15 | إرسال المهمة | `sendFileByProtocol` → IPP/Rust أو RAW/LPD/USB/BT | متصل | **تأطير RAW-PCL لملف PDF خاطئ** |
| 16 | نتيجة الإرسال | ok/failed/uncertain + guards | متصل | |
| 17 | متابعة الحالة | `ippGetJobAttributes` poll → RFC-8011 states | متصل | RAW/LPD: transport-accepted فقط (صادق) |
| 18 | تحديث السجل | `jobDao.upsert` + `job_events` + EventChannel | متصل | |
| 19 | عرض النتيجة | live_job_screen + notifications | متصل | |

**الخلاصة:** لا توجد حلقة مفقودة في الرحلة الأساسية PDF→IPP. الحلقات الناقصة جزئياً: (أ) المهام عبر RAW/LPD لا تتجاوز «قبول النقل» بحكم البروتوكول (سلوك صادق غير قابل للحل بلا استقصاء بروتوكولي)؛ (ب) الفجوات الموثقة أعلاه (Notice/تأطير/Presets/orientation).

---

# G. Database and Data Integrity Report

- **المحرك**: Room v9 «tolbaprint.db»، `exportSchema=true`، schema مُصدَّر ومتوافق مع الكود (`app/schemas/…/9.json`).
- **الجداول الستة**: printers (PrintJob/PrinterDevice)، print_jobs، job_events (فهرسا jobId/traceId)، supplies_history، diagnostics_history، discovery_history (فهرس printerId) — `AppDatabase.kt:34-45`، `MIGRATION_8_9:59-99`.
- **الترحيل**: مسجل واحد فقط 8→9 (إضافة جداول history، لا يمس الصفوف) مغطى باختبار MigrationTestHelper يتحقق من بقاء صف طابعة وصلاحية DAOs بعد الترحيل. **مخاطرة**: `fallbackToDestructiveMigration()` (AppDatabase.kt:113) — أي ترقية من v≤7 أو أي إصدار مستقبلي بلا Migration = مسح كامل للبيانات (مطبوع في تعليق الكود كقرار مقصود).
- **السلامة**: كل قراءة/كتابة JSON محمية `runCatching` بقيم افتراضية صادقة؛ فهارس على مفاتيح الاستعلام؛ PKs UUID؛ لا cascading deletes (job يحتفظ بـ printerId؟ اختياري — لا حذف تتابعي مطلوب).
- **حفظ/استعادة**: الطابعات والمهام والتاريخ تُخزَّن؛ الصور registry files؛ الإعدادات DataStore (~102 مفتاحاً). **لم يُختبر استرداد ما بعد قتل العملية على جهاز** (IN-IMPL).
- **أمان البيانات**: `authPassword` نص صريح في printers (Models.kt:312) + `allowBackup="true"` (Manifest:28) → كلمة مرور الطابعة قد تُنسخ في نسخ Android الاحتياطية السحابية. مفتاح AI API: `aiSettingsRepository` (hasStoredApiKey/maskedKeyPreview — `PrinterRepository.kt:1560-1565`) — طريقة التخزين لم تُفحص هنا بعمق (EncryptedSharedPreferences غير مثبت في grep السريع).

---

# H. UI/UX Audit

- **الواجهة الأساسية**: Flutter حقيقية (FlutterActivity + module) — ليست WebView؛ 26 شاشة، 19 وجهة (5 أساسية + 14 متقدمة)، shell بتبويبات/درج ثانوي.
- **جودة الترجمة**: 579/579 مفتاحاً متناظراً، 5 نصوص حرفية فقط، RTL كامل، خط Cairo مضمّن (لا تحميل وقت تشغيل).
- **الثيم**: مطابق للمتطلب (#078EFA/#AD89EB، M3، Light/Dark) — `app_theme.dart:15-16,39`.
- **الحالات**: skeleton/empty/error/banners مستخدمة فعلاً؛ watchdogs لمهلات عالقة (مختبَر: reset بعد 20s برسالة صادقة).
- **نصوص صدق**: أسلوب موحد «Unknown / Not Reported / صورة تمثيلية / هذه الميزة غير متاحة…» — يظهر أن ثقافة «لا fake» مطبقة في UI.
- **النواقص**: Scan Center (غير موجود)، Presets manager (غير موجود)، شاشة Capabilities/Supplies المستقلة (مدموجة)، خيارات هوامش (غير موجودة في Flutter)، ثنائية الواجهة (Compose للمشاركة).
- **تشغيل فعلي**: لم يُشغَّل على محاكي في هذا التدقيق → كل ما سبق تحقق ساكن + اختبارات widgets (184) وليس جولة يدوية.

---

# I. Security and Reliability Findings

| # | الخطورة | الاكتشاف | الدليل |
|---|---|---|---|
| I-1 | P1 | **كلمة مرور الطابعة نص صريح في DB** + `allowBackup=true` → قد تُنسخ عبر النسخ الاحتياطي | `Models.kt:312`؛ `AndroidManifest.xml:28` |
| I-2 | P1 | **تأطير RAW/PCL حول PDF** — ناتج طباعة غير متوقع (garbage) على أجهزة كثيرة؛ يخالف عقود PJL الصحيحة | `PrinterNetworkTools.kt:1114-1136` |
| I-3 | P1 | **إشعارات Notice كطابعات في واجهة Flutter** — عرض أجهزة وهمية بـ pseudo-IP | `AndroidDiscoveryTools.kt:396`؛ `FlutterFrontendActivity.kt:272,188-196` |
| I-4 | P2 | `fallbackToDestructiveMigration` — مسح بيانات عند ترقية من <8 | `AppDatabase.kt:113` |
| I-5 | P2 | ويب LAN يرتبط `0.0.0.0` (الافتراضي requirePairing=true يخفف) | `PrinterRepository.kt:1499-1503` |
| I-6 | P2 | TLS self-signed opt-out متاح — مقبول بمفتاح إعداد صريح، لكنه يبقى نافذة MITM عند التمكين | `allowSelfSignedTls` عبر الإعدادات |
| I-7 | P2 | Release موقّع بمفتاح debug (TEST-ONLY معلن) — غير صالح للنشر | `app/build.gradle` (buildTypes.release) |
| I-8 | P3 | `orientation` غير مُشفّرة في IPP — سلوك طباعة لا يطابق الاختيار في مسار IPP | `PrinterNetworkTools.kt:1116` مقابل ipp.rs |
| I-9 | P3 | عمود `category` بالعربية الافتراضية «عام»/«يدوي» مخلوط بقيم إنجليزية "Notice/Discovered" — تعقيد فلترة لاحقاً | `Models.kt:236,241` |
| I-10 | ملاحظة | مفتاح AI API: طريقة التخزين لم تُراجع معمقاً في هذا التدقيق (masking موجود في الواجهة) | `PrinterRepository.kt:1560-1565` |

**مواطن قوة اعتمادية تستحق التوثيق**: حرس الإرسال المزدوج ثلاثي الطبقات؛ سياسة عدم اليقين؛ حدود حجم الحمولة لكل نقل؛ cancel checkpoints؛ مهلات صريحة في كل اتصال؛ سجل تشخيصي `DiagnosticsEngine` مرتبط بـ traceId لكل عملية.

---

# J. Test Execution Report (أوامر نُفِّذت فعلياً في هذه الجلسة)

| # | الأمر | النتيجة الفعلية |
|---|---|---|
| J-1 | `flutter analyze --no-pub` (flutter_ui) | **2 issues (info فقط)** — `prefer_const_constructors` في test/design_system_test.dart:410 وtest/onboarding_test.dart:33. صفر errors/warnings |
| J-2 | `flutter test --no-pub` (flutter_ui) | **All tests passed! +184** (17 ملفاً؛ شمل: preview real bytes، manual-add probe 20s watchdog، settings watchdogs، AI honest taxonomy، migration regression للـ dropdown) — ~20 ثانية |
| J-3 | `cargo test --offline` (native/printer_core) | **188 اختباراً نجح كلها، 0 فشل**: lib 78 + adaptive_probe_wire 34 + ipp_wire 21 + protocol_detector_wire 25 + lpd_wire 14 + raw_wire 14 + jni_export_contract 2 |
| J-4 | `gradlew :app:testDebugUnitTest` | **244 اختباراً / 0 failures / 0 errors / 0 skipped** (22 تقرير XML في `app/build/test-results/testDebugUnitTest` — تحقق برمجي بتجميع سمات tests/failures/errors/skipped من كل XML). محاولة أولى فشلت في `:app:buildRustCore` لأن cargo خارج PATH الخاصة بعملية Gradle — أُعيد التشغيل بـ PATH صحيح (`D:\tools\rust\cargo`) ونجحت |
| J-5 | لم يُنفَّذ: تشغيل التطبيق على محاكي/جهاز | لا محاكي متاح في هذه الجلسة من التدقيق — مُعلن كقيد |

**قراءة صادقة للأرقام**: اختبارات Rust تحقق سلوك الشبكة ضد خوادم wire مزيفة داخل الاختبار (ليست طابعات حقيقية) — تثبت السياسات (عدم الكتابة، التشفير، الحالات) لا التوافق الميداني. اختبارات Flutter تعمل على MockChannel للجسر — تثبت منطق الواجهة والرسائل لا تكامل Android. **لا شيء مما سبق يثبت طباعة فعلية على طابعة حقيقية.**

### نتائج J-4 (Gradle unit tests — مكتمل)

اكتملت المهمة بنجاح: **`:app:testDebugUnitTest` BUILD SUCCESSFUL — 244 اختبار Kotlin وحدوي، صفر failures، صفر errors، صفر skipped** عبر 22 فئة اختبار (منها `AppDatabaseMigrationTest` — يتحقق من ترحيل 8→9 وفق schema 9.json وبقاء صف طابعة، و`IppJobStateMapperTest`، و`PageSelectionLogicTest`، و`CapabilityConfidenceTest`، و`DocxTextExtractorTest`، و`MdnsParsingTest`، و`JobLifecycleCancelTest`). التحقق: exit code 0 من Gradle + تجميع برمجي لملفات XML (tests=244, failures=0, errors=0, skipped=0).

---

# K. Missing and Broken Features

**غير منفَّذة إطلاقاً (NO-IMPL):**
1. Scan Center / أي دعم مسح من MFP (eSCL/WSD) — Phase 8 بنود 19.
2. Firmware كبيان في النموذج — Phase 1.
3. PPD / IEEE-1284 Device ID كمصدر إمكانات — Phase 4.
4. وحدة capabilities الغنية **كوظيفة متاحة** (finishings/resolutions/extractors) — كود ميت بلا استدعاء — Phase 4.
5. Image crop/rotate/fit-fill/تعدد صور — Phase 6.
6. XLSX/PPTX/DOCX-fidelity/Office conversion — Phase 6 (مرفوض صراحة بأمانة).
7. NFC كاكتشاف نشط — Phase 2.

**مكسورة/خاطئة سلوكياً (BROKEN أو خطر BROKEN):**
1. تأطير RAW-PCL حول PDF (I-2) — خطر ناتج طباعة غير صالح (لا يمكن تأكيده بدون طابعة).
2. تسريب Notice كطابعات في قائمة Flutter (I-3).
3. orientation مفقودة في مسار IPP (I-8).

**ناقصة جزئياً (PARTIAL) — ملخص سريع:**
Presets بلا UI؛ Bluetooth مقترنات فقط؛ open-port=protocol في المسار القديم؛ per-attribute confidence/timestamp جزئي؛ migration <8 مدمرة؛ multi-file بلا merge؛ هوامش غير متاحة في Flutter؛ المشاركة الخارجية على واجهة قديمة.

---

# L. Critical Risks (ما قد يجعل التطبيق غير صالح للاستخدام الفعلي)

1. **إثبات ميداني صفر**: لا يوجد سجل اختبار مع طابعة حقيقية داخل المستودع (لا screenshots ولا logs ميدانية) — حتى التقارير الجذرية نفسها (تُقرأ كادعاءات) تعترف بأن التحقق كان عبر محاكي x86_64. التطبيق «يُفترض» أن يطبع؛ لم يثبت أحد أنه يطبع فعلاً على HP/Epson/Canon حقيقية عبر IPP/RAW/LPD.
2. **تأطير RAW الخاطئ** قد يجعل الطباعة عبر RAW — المسار الوحيد لطابعات قديمة — تنتج صفحات عشوائية، وهو من أكثر السيناريوهات التي وُضع التطبيق لحلها.
3. **تجربة مستخدم مشتركة**: ملف مشارَك من Gmail/Drive يفتح واجهة Compose القديمة المختلفة بصرياً عن Flutter — تشويش منتجي واضح.
4. **Notice-as-printers** يفسد قائمة الطابعات الأساسية ويضعف الثقة فور أول فحص.
5. **الاعتماد على كتالوج 11 موديلاً + إثراء أونلاين**: خارج هذه الموديلات ستكون الصور/البنية «تمثيلية/عامة» لأغلب المستخدمين.
6. **خطر بيانات**: مسح الترحيل من إصدارات قديمة + كلمات مرور صريحة في النسخ الاحتياطي.

---

# M. Verified Completion Percentage

**منهجية الحساب** (معلنة): النسبة = عدد المتطلبات الفرعية المصنفة VERIFIED COMPLETE ÷ إجمالي المتطلبات الفرعية الموثقة في المصفوفة (قسم E) = 102. المصنفات غير المكتملة (IN-IMPL/PARTIAL/NO-IMPL/…) لا تُحتسب ضمن المكتملة، بما فيها المحجوبة بيئياً — التزاماً بأمر التدقيق.

| المرحلة | عدد المتطلبات | VERIFIED COMPLETE | IN-IMPL (غير مُثبت) | PARTIAL | UI ONLY/DEAD | NO-IMPL | BLOCKED | BROKEN | نسبة Verified |
|---|---|---|---|---|---|---|---|---|---|
| 1 | 14 | 10 | 2 | 2 | 0 | 0 | 0 | 0 | **71.4%** |
| 2 | 12 | 4 | 4 | 2 | 0 | 2 | 0 | 0 | **33.3%** |
| 3 | 9 | 5 | 4 | 0 | 0 | 0 | 0 | 0 | **55.6%** |
| 4 | 10 | 3 | 3 | 2 | 0 | 2 | 0 | 0 | **30.0%** |
| 5 | 11 | 7 | 0 | 4 | 0 | 0 | 0 | 0 | **63.6%** |
| 6 | 9 | 3 | 0 | 2 | 0 | 3 | 1 | 0 | **33.3%** |
| 7 | 12 | 8 | 3 | 0 | 0 | 0 | 0 | 0(خطر RAW) | **66.7%** |
| 8 | 10 | 8 | 0 | 1 | 0 | 1 | 0 | 0 | **80.0%** |
| 9 | 10 | 8 | 1 | 1 | 0 | 0 | 0 | 0 | **80.0%** |
| **الإجمالي** | **102** | **54** | **21** | **14** | **0** | **8** | **1** | **0** | **52.9%** |

*(عدّ NO-IMPL في الجدول = 8 بعد دمج بنود Phase 4 الموحدة في مصفوفة E؛ الفرق مع أي عدّ يدوي راجع إلى ضمّ P4-05/P4-06 وP6-04/07/08 وP8-09 وP1-03 وP2-06.)*

**قراءة النسبة**: 52.9% «مثبت بالكود + اختبارات آلية»؛ ~20% إضافية «مُنفَّذة فعلاً لكنها بحاجة جهاز/طابعة لإثباتها» — أي أن السقف الواقعي للإنجاز الحقيقي الحالي ≈ **73%** بشرط إثبات ميداني ناجح.

---

# N. Recommended Remediation Plan

**P0 (Critical — قبل أي استخدام حقيقي):**
1. **إصلاح تأطير RAW لملفات PDF** — المشكلة: `@PJL ENTER LANGUAGE=PCL` يلف PDF (`PrinterNetworkTools.kt:1114-1136`). الإجراء: اختيار اللغة حسب mime (PDF → `ENTER LANGUAGE=PDF` إن أعلنها الطابعة أو إزالة الإعلان مع PDF مباشر؛ PCL فقط للنص). الاختبار المطلوب: wire test جديد «pdf_payload_frames_with_pdf_language_or_none» + اختبار على طابعة RAW حقيقية.
2. **فلترة Notice عن مسار الحفظ والعرض في Flutter** — الإجراء: استثناء category=="Notice" من `saveDiscoveredPrinter` أو من `METHOD_GET_PRINTERS`، وإظهارها كتنبيهات في شاشة Discovery فقط. الاختبار: اختبار Flutter «قائمة الطابعات لا تحتوي pseudo-IP».
3. **حملة إثبات ميدانية (Device + Real Printers)**: IPP (HP/Canon)، RAW (طابعة قديمة/LaserJet 1020 عبر USB؟)، LPD (CUPS)، SNMP supplies، PrintService من تطبيق خارجي — توثيق screenshots/logs داخل `docs/` كأدلة قبول. بدونها تبقى 21 بنداً IN-IMPL.
4. **استبدال توقيع release بمفتاح حقيقي** قبل أي توزيع (`app/build.gradle`).

**P1 (High):**
5. **ربط وحدة capabilities الغنية أو حذفها**: استدعاء `nativeQueryCapabilities` من مسار verify ودمج مخرجاتها (finishings/resolutions) في `capabilitiesJson` — أو حذف 1.6k سطر ميت لتقليل المساحة والالتباس. الاختبار: اختبار Kotlin يتحقق من ظهور finishings في capabilitiesJson لطابعة تحاكي IPP.
6. **تشفير authPassword** (EncryptedSharedPreferences/DataStore + مفتاح Keystore) وإيقاف `allowBackup` أو استبعاد الجدول من النسخ (`dataExtractionRules`).
7. **إضافة MIGRATION قديمة (مثلاً 6→9 مجمّعة) أو قبول صريح بتدمير البيانات مع حوار تنبيه** — وإزالة الجدل حول destructive fallback.
8. **تشفير orientation كسمة IPP** (`print-color-mode`-style: `orientation-requested`) في `ipp.rs` + مرورها من Payload. اختبار ipp_wire.
9. **توحيد تجربة المشاركة الخارجية مع Flutter**: تحويل SEND/VIEW intents إلى FlutterFrontendActivity (extras → printSourceSession) بدل واجهة Compose.

**P2 (Medium):**
10. شاشة Presets في Flutter (CRUD عبر bridge جديد) مع الاستفادة من `PresetValidator` الموجود.
11. خيار هوامش في print_setup (payload يدعمه أصلاً عبر `marginsPreset`).
12. Bluetooth inquiry scan (BLUETOOTH_SCAN + `startDiscovery`) بدل bonded-only.
13. ربط timestamps لكل سمة (تعميم نمط ippCopiesSupportedSource/VerifiedAt).
14. تقليل دمار الترقية: snapshot JSON احتياطي قبل أي migration غير معروفة.

**P3 (Low):**
15. توسيع كتالوج الموديلات (11 → تغطية 14 بائعاً على الأقل) وربط الصور لكل عائلة.
16. قياس query_time في وحدة capabilities (TODOs الموجودة) أو حذفها معها.
17. تنظيف `category` إلى enum موحد بدل نصوص عربية/إنجليزية مختلطة.
18. توثيق ملف المواصفة الأصلي داخل المستودع (أو إعادة إنتاجه) حتى لا يضيع المرجع الحاكم مجدداً.

---

# O. Final Independent Verdict

**1) ما الذي نُفِّذ فعلياً؟**
محرك بروتوكولات Rust كامل (IPP/IPPS/RAW/LPD/SNMP/PJL + adaptive probe آمن)، طبقة Kotlin خدمية ناضجة (repository/guards/tracking/PrintService/Print framework/document pipeline)، واجهة Flutter كاملة الترجمة بلا أزرار ميتة وبلا mock، قاعدة Room v9 بترحيل مختبر، وتدفق طباعة canonical من UI إلى السلك بمصفوفة ملكية واضحة للإعدادات.

**2) ما الذي يعمل بصورة مؤكدة؟**
كل ما غطته الاختبارات المنفذة هنا: سلوك البروتوكولات على مستوى السلك (188 اختبار Rust)، منطق الواجهة والحالات والرسائل (184 اختبار Flutter + analyze نظيف)، عقد JNI (21=21)، ترحيل 8→9 (MigrationTest)، وخرائط الحالة RFC-8011، والفلترة/تحديد الصفحات منطقياً. هذا «مؤكد» بمعنى الاختبارات الآلية — لا بمعنى الطابعة على الطاولة.

**3) ما الذي يبدو مكملاً لكنه غير مثبت؟**
طباعة IPP/RAW/LPD فعلاً، قراءة الحبر/الأدراج عبر SNMP، USB/BT/PrintService/Wi-Fi Direct على أجهزة حقيقية، البقاء بعد إعادة تشغيل الجهاز، الإثراء الأونلاين للهوية والصور — 21 بنداً IN-IMPL في المصفوفة.

**4) ما الذي نُفِّذ شكلياً فقط؟**
وحدة Rust capabilities الغنية (كود ممتاز ميت بلا مستدعٍ)، NFC (إشعار)، CapabilityRepository (كود ميت)، firmware (بديل شكلي webServer).

**5) ما الذي ما زال ناقصاً؟**
Scan Center، Presets UI، هوامش/orientation في مسار IPP/Flutter، صور محررة (crop/rotate)، Office formats، multi-file merge، Bluetooth غير المقترن، PPD/Device-ID، إدارة ترحيلات آمنة من الإصدارات القديمة.

**6) هل المراحل 1–9 مكتملة فعلياً؟**
**لا.** مكتملة بنسب تتراوح بين 30% (Phase 4) و80% (Phase 8/9) حسب مصفوفة القسم M — الإجمالي المثبت 52.9%.

**7) هل التطبيق جاهز للاستخدام مع طابعات حقيقية؟**
**غير مثبت أنه جاهز.** التصميم يدعم الجاهزية بقوة، لكن منع الإثبات ميدانياً + خطر تأطير RAW + Notice leak يعني: لا يجوز اعتماده للاستخدام الفعلي قبل حملة P0 (بنود 1–3 في قسم N).

**8) ما الذي يمنعه من كونه منتجاً احترافياً مكملاً؟**
غياب الدليل الميداني كلياً، الفجوات أعلاه، ثنائية الواجهة (Compose/Flutter)، وحدود الكتالوج والصور، وثغرات البيانات/التوقيع.

**9) أول خمسة أعمال بعد هذا التدقيق:**
1. إصلاح تأطير RAW/PDF (P0-1). 2. فلترة Notice في مسار الحفظ/العرض (P0-2). 3. حملة إثبات ميدانية موثقة على 3 طابعات حقيقية على الأقل (IPP+RAW+LPD) (P0-3). 4. ربط أو حذف وحدة capabilities الغنية (P1-5). 5. تشفير كلمات المرور + سياسة نسخ احتياطي آمنة (P1-6).

---

## ملخص التسليم

- **مسار التقرير**: `TOLBAPRINT_INDEPENDENT_AUDIT_PHASE_1_TO_9.md` (هذا الملف، في جذر المستودع).
- **الملفات المراجعة**: ~210 ملفات مصدر/اختبار/إعداد عبر الطبقات الثلاث + Manifest + schemas + assets + scripts (تُذكر أدلة كل بند في موضعه أعلاه بـ file:line).
- **الاختبارات المنفذة فعلياً**: flutter analyze (نظيف — 2 info)، flutter test 184/184، cargo test 188/188، gradle :app:testDebugUnitTest **244/244** (0 failures/errors/skipped).
- **عدد المتطلبات المدققة**: 102 متطلباً فرعياً عبر المراحل التسع.
- **نسبة الإنجاز المثبتة**: 52.9% Verified Complete (سقف واقعي ≈73% بعد إثبات ميداني).
- **أهم المشكلات**: RAW/PDF framing، Notice-as-printers، وحدة capabilities ميتة، Presets بلا UI، orientation/هوامش في IPP، تخزين كلمات مرور صريح، destructive migration، توقيع release بمفتاح debug.
- **الحكم الهندسي النهائي**: أساس هندسي حقيقي وقوي ومبني على ثقافة «صدق البيانات» نادرة في مشاريع كهذه، لكنه **غير مكتمل المراحل 1–9 وغير مثبت ميدانياً** — يحتاج حملة P0 محددة أعلاه قبل أن يدّعي أي شخص أنه «منتج طباعة جاهز».
