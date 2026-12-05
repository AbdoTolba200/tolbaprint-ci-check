# TolbaPrint — تقرير تدقيق المرحلة A0 (Live Core)
## Repository Audit — بلا أي تعديل على الكود

**التاريخ:** 2026-11-05
**المرجعيات الحاكمة:**
1. **Master Engineering Mission (EN)** — TolbaPrint Live Core: بروتوكولات متعددة، TLP، إدارة جلسات، سياسة Strict/Flexible Temporary Mount، جاهزية خادم مستقبلي.
2. **ملحق المواصفات الهندسية — Live Core & Server-Ready Architecture (AR)** (`TolbaPrint_Live_Core_Engineering_Addendum_AR.docx`) — يوسّع المواصفة ولا يستبدلها، ويعرّف Mount كجلسة منطقية مؤقتة وليس تثبيتاً في Firmware.

**قاعدة هذه المرحلة:** لا تنفيذ قبل اعتماد هذا التدقيق. كل ما في هذا التقرير مأخوذ من قراءة فعليّة للكود الحالي (4 عمليات فحص معمّقة متوازية + تحقّقات يدوية)، مع أرقام أسطر وملفات كدليل. أي ادعاء لا يملك دليلاً كودياً مُعلَّم صراحةً كـ«غير مُتحقَّق».

---

## 0) تسوية تعارض المصطلحات بين المرجعين (قرار معماري مطلوب للاعتماد)

المرجعان يستخدمان كلمة **Mount** بمعنيين مختلفين:

| المصطلح | تعريف Master Mission (EN) | تعريف الملحق (AR) | القرار المعتمد في هذا التدقيق |
|---|---|---|---|
| **Mount** | نشر مكوّنات TolbaPrint داخل الطابعة (Deploy/Mount/Unmount/Cleanup) | جلسة منطقية مؤقتة بين التطبيق والطابعة — **ليست تثبيتاً في Firmware** | تُفصل إلى مسارين مستقلين تحت مصطلحين منفصلين |
| **Live Session (Mount)** | — | Mount = جلسة Mount/Identify/Sync/Unmount عبر IPP/SNMP (ملحق §5، Phase A2) | هذا هو المسار الافتراضي القابل للتنفيذ فوراً، ويبقى متاحاً لكل طابعة مهما كان تصنيف النشر |
| **Deployment (نشر جانب الطابعة)** | Deploy/Mount بمكونات فعلية داخل الطابعة، مع تصنيف FULL/LIMITED/DIRECT_ONLY/UNSUPPORTED | Embedded Integration لكل موديل عبر SDK رسمي فقط (ملحق §12) | مسار منفصل مُبوَّب بتقييم توافق (Assessment)، ولا يُعرض على المستخدم إلا بعد إثبات آلية نشر موثّقة لموديل محدد |

هذه التسوية غير متناقضة مع أي من المرجعين: الملحق نفسه يؤجل التكامل المدمج إلى «منصة أو SDK رسمي يدعمه موديل محدد»، وMission PART 8 يفرض نفس البوابة. الأثر العملي الفوري: **حتى إثبات العكس، كل طابعة مكتشفة تُصنَّف `DIRECT_CONNECTION_ONLY`** — أي أن أزرار Deploy/Mount الجانبية للطابعة لا تظهر إطلاقاً، بينما Mount بمعنى «الجلسة الحية» متاح.

---

## 1) خريطة المعمارية الفعلية (Architecture Map — مُتحقَّقة)

```
┌─────────────────────── Android App (com.mtolba.printerhubpro) ───────────────────────┐
│                                                                                        │
│  FlutterFrontendActivity (MAIN/LAUNCHER, extends FlutterActivity)                      │
│   ├─ flutter_ui/ (وحدة Flutter module عبر include_flutter.groovy — عربية RTL، Cairo)  │
│   │    MethodChannel "…/flutter_bridge" (43 دالة) + EventChannel "…/events" (3 أحداث) │
│   └─ MainActivity (Compose ثانوي: Share/View intents، Widget، Deep links، NFC NDEF)   │
│                                                                                        │
│  طبقة الخدمة المشتركة (Kotlin — مصدر الحقيقة)                                          │
│   ├─ PrinterRepository (4,916 سطر — كائن جامع: اكتشاف/طباعة/مراقبة/أحداث/تصدير)        │
│   ├─ LiveStatusMonitorService (Foreground dataSync، حلقة 8/12/18/25 ث تكيفية)          │
│   ├─ TolbaPrintPrintService (نظام طباعة Android) · PrintTaskService (إشعارات تقدّم)    │
│   ├─ LocalWebServiceBackend (0.0.0.0:18737 — Bearer بعد إقران 6 أرقام)                 │
│   ├─ Room v9 (6 كيانات، MIGRATION_8_9 إضافية فقط + fallbackToDestructiveMigration)    │
│   └─ DataStore (51 مفتاح إعداد) · NsdManager mDNS (5 أنواع طباعة + _uscan)             │
│                                                                                        │
│  محرك Rust (libprinter_core.so — 3 ABIs، مبنية 2026-11-04 00:53–00:57 — أحدث من آخر .rs)│
│   ├─ 21 تصدير JNI ↔ 21 external fun في RustNetBridge.kt (تطابق 21↔21 مُتحقَّق)          │
│   ├─ IPP 1.1: Print-Job / Get-Printer-Attributes / Get-Job-Attributes / Cancel-Job     │
│   │    عبر HTTP/1.1 يدوي + rustls 0.23 (ring) + webpki-roots + خيار تجاهل self-signed  │
│   ├─ SNMP v1/v2c GET فقط (Printer-MIB + HR-MIB، أدراج 1..6، مستهلكات 1..8)             │
│   ├─ PJL استعلام لمرة واحدة (INFO ID/STATUS/CONFIG) · RAW 9100 · LPD إرسال فقط (515)   │
│   ├─ discovery/: adaptive_probe (1,660 سطر، سلّم 7 مراحل قراءة-فقط) + detector + prober │
│   └─ merge.rs (حقول صدق: online/reachability/consumables/tray/paper/error/capability)  │
│                                                                                        │
│  غير موجود اليوم (تأكيد grep شامل): جلسات حية، TLP، WebSocket، SNMPv3، اشتراكات IPP،   │
│  eSCL/AirScan، تجريد PrinterTransport، heartbeat/lease، mount/deploy/cleanup، مجموعات  │
└────────────────────────────────────────────────────────────────────────────────────────┘
```

انضباط الطبقات القائم (مطابق لمبدأ المرجعين): Flutter لا يتحدث بروتوكولات ✓ · Rust عديم الحالة ولا يملك حالة تطبيق ✓ · Kotlin لا يخترع حالة طابعة (يبنيها من مخرجات Rust + Room) ✓.

**ملاحظة معمارية جوهرية:** Rust يعمل بنموذج **طلب/استجابة عديم الحالة تماماً** (لا tokio، لا خيوط طويلة العمر، لا تخزين بين استدعاءين — تأكيد grep لـ `static mut|OnceLock|lazy_static` = صفر). هذا **ممتاز** كأساس (محرك بروتوكولات نقي)، ويعني أن Session Manager/Heartbeat/TLP-router يجب أن يعيشا في Kotlin (coroutines موجودة أصلاً) مع بقاء Rust كمحرّك عمليات متزامن، أو إضافة حلقة جلسات في Rust لاحقاً دون كسر الواجهة الحالية.

---

## 2) جرد البروتوكولات: الحالي + جدول تقييم كل بروتوكول مقترح

### 2.1 المُنفَّذ فعلياً اليوم (مع الدليل)

| البروتوكول | التغطية الفعلية | الدليل | الفجوة مقابل Live Core |
|---|---|---|---|
| **IPP 1.1** | 4 عمليات فقط: Print-Job (0x0002)، Get-Job-Attributes (0x0009)، Cancel-Job (0x0008)، Get-Printer-Attributes (0x000B) | `ipp.rs:10-13,259` | لا Create-Job/Send-Document، لا Get-Jobs، لا Validate-Job، **لا Get-Notifications ولا اشتراكات إطلاقاً** |
| **IPPS/TLS** | rustls 0.23 + ring + webpki-roots؛ خيار `allow_self_signed_tls` (افتراضي false) | `Cargo.toml:21-22`، `ipp.rs:949-987` | لا تحقق hostname مخصص؛ لا pinning (مقبول للمرحلة) |
| **SNMP v1/v2c** | GET فقط (0xA0)، UDP 161، OIDs ثابتة: sysDescr/sysName/sysLocation، prtGeneral(اسم/سيريال)، hrDeviceDescr/hrPrinterStatus/hrDetectedErrorState، أدراج `prtInput.{18,9,10,11}` للفهارس 1..6، مستهلكات `prtMarkerSupplies.{6,8,9}` للفهارس 1..8 — قراءات مفردة لا جداول (walk) | `snmp.rs:112-121,283-287,361-364,595-610,608` | **لا v3، لا SET، لا GETNEXT/GETBULK، لا Traps** — أي لا أحداث SNMP |
| **PJL** | استعلام واحد مدمج: `@PJL INFO ID/STATUS/CONFIG` ثم قراءة واحدة 8KB | `pjl.rs:21,108,125-142` | لا USTATUS (أحداث لحظية)، لا INFO VARIABLES، لا SET — استعلام قصير فقط |
| **RAW 9100** | `tcp_send` إرسال واحد بلا قراءة راجعة | `net.rs:108` | لا تأكيد قبول (موثَّق بصدق كذلك) |
| **LPD/LPR** | إرسال مهمة كاملة RFC 1179 على منفذ 515 ثابت، مع دلالة «uncertain» عند فقد الـ ACK الأخير | `net.rs:176-279,219` | لا استعلام حالة طابور (0x03/0x04)، لا حذف مهام (0x05) |
| **mDNS/DNS-SD** | Kotlin فقط: NsdManager، أنواع `_ipp/_ipps/_printer/_pdl-datastream/_scanner._tcp` + `_uscan._tcp`، نافذة 2–8 ث، دمج بالاسم، صدق UNKNOWN | `MdnsDiscovery.kt:40-254`، `MdnsParsing.kt:47-56,143-171` | لا mDNS في Rust (سليم معمارياً)؛ لا اشتراك مستمر (نافذة زمنية فقط) |
| **HTTP/HTTPS** | Rust: GET يدوي للنصوص (كشف قدرات) **يتخطى HTTPS صراحة**؛ استطلاعات HTTP داخل الاكتشاف | `http_extractor.rs:119-168 (121-124)` | HTTPS غير مدعوم في مستخرج القدرات |
| **USB/BT SPP** | إرسال حقيقي: UsbManager bulk-OUT، Bluetooth RFCOMM مع تأطير PJL لكل نسخة | `PrinterNetworkTools.kt:855-904` | استهلاك/استعلام حالة عبر USB غير موجود |
| **Wi-Fi Direct/BT/NFC** | اكتشاف فقط (peers/paired/Notice cards) + NDEF intent | `AndroidDiscoveryTools.kt:60-318`، Manifest:130-134 | طباعة عبر هذه القنوات غير موجودة |

### 2.2 جدول تقييم البروتوكولات المقترحة (وفق متطلبات Mission PART 25)

| البروتوكول | الغرض | اشتراط دعم الطابعة | ثنائي الاتجاه | أحداث لحظية | إدارة مهام | نشر | مصادقة/تشفير | حدوده الفعلية | كيفية الاختبار |
|---|---|---|---|---|---|---|---|---|---|
| **IPP/IPPS 1.1→2.0** | الواجهة القياسية: قدرات، مهام، (اشتراكات عند الدعم) | نعم — إلزامي للطباعة الشبكية المنظمة | نعم (طلب/استجابة) | فقط عبر Get-Notifications/اشتراكات — **حسب دعم الطابعة، يجب فحصها قبل التمكين** | نعم (الأقوى) | لا | Basic/Digest حسب الطابعة + TLS عبر IPPS | تختلف السمات والأحداث بين المصنّعات؛ IPP Everywhere جزئي | توسيع `ipp_wire` بخوادم مزيفة تشمل Get-Jobs/اشتراكات + اختبار عتاد |
| **SNMP v3 (وv2c)** | مراقبة الحالة/المستهلكات/الأدراج | اختياري — يُستكشف عند توفره | نصف (GET فقط عملياً) | Traps/Informs نادر الدعم ومنفصل | لا | لا | v3: USM authPriv (فريد من نوعه هنا) | الجداول تحتاج walk؛ الأدوية المحمية تعيد NoSuchName | خادم SNMP مزيف (غير موجود اليوم — فجوة اختبار) + عتاد |
| **PJL** | استعلامات حالة + USTATUS للأحداث عند الدعم | اختياري (أساساً Laserjet/طابعات لغات PCL) | نعم عند تمكين USTATUS | نعم عبر USTATUS (يحتاج قناة مفتوحة مستمرة) | جزئي (JOB states) | لا | لا يوجد | سلوكيات خاصة بالمصنّع؛ قراءة إضافية قد تعطل بعض الأجهزة | توسيع `pjl` wire tests بخادم مزيف يرد بايتات USTATUS |
| **RAW 9100** | نقل بيانات طباعة موثوق-البساطة | شائع جداً | لا | لا | لا (إرسال فقط) | لا | لا شيء | كتابة ناجحة ≠ طباعة (قاعدة صادقة قائمة) | `raw_wire` موجودة (5 اختبارات) |
| **LPD/LPR** | قنوات طبع قديمة + استعلام طابور عند الدعم | قديم/نادر | نصف | لا | إرسال فقط (+قائمة طابور اختيارية) | لا | لا شيء | منفذ 515 ثابت في الكود — يلزم جعله قابلاً للتهيئة | `lpd_wire` موجودة (5) + توسيع لأوامر الحالة |
| **WebSocket** | قناة TLP ثنائية الاتجاه دائمة — **فقط نحو نقاط موثّقة فعلاً** | لا تتحدث أي طابعة WebSocket معنا اليوم؛ المصادر الوحيدة المشروعة: TolbaPrint Agent منشور، Gateway/Print Server مستقبلي، SDK مزوّد موثّق | نعم | نعم (تصميم TLP فوقه) | عبر TLP | عبر TLP (للطباعة عبر Gateway) | TLS + مصادقة جلسة | **لا يوجد أي مسار مثبت اليوم** — انظر §8 | اختبارات وحدة للإطار + خادم مزيف؛ لا يُمكَّن ضد أي جهاز قبل إثبات |
| **mDNS/DNS-SD** | اكتشاف + دمج قدرات | شبه شامل للطابعات الحديثة | استجابة فقط | نعم (إشعارات TTL/تغييرات) — يحتاج listener مستمر | لا | لا | لا (نص عادي) | لا يثبت وحده قابلية الطباعة (قاعدة قائمة ✓) | `MdnsParsingTest` (20 اختبار) موجودة |
| **HTTP/HTTPS REST** | صفحات إدارة + واجهات موثّقة فقط | حسب الموديل | نصف | لا (poll) | لا | لا | Basic + TLS | الواجهات غير الموثقة ليست API مستقراً (قاعدة المرجعين) | `http_extractor` موجود (HTTP فقط) — يلزم HTTPS |
| **Vendor SDK** | تكامل موديل محدد (وأساس أي Deploy مستقبلي) | موديل محدد + ترخيص | حسب SDK | حسب SDK | حسب SDK | **القناة الوحيدة الممكنة للنشر** | حسب SDK | لا SDK واحد في المستودع اليوم؛ بناؤه عمل مؤجل لما بعد A1 | لكل Adapter عقده الاختباري الخاص + عتاد الموديل |
| **eSCL/AirScan** | مسح شبكي موحّد | `_uscan._tcp` موجود أصلاً في mDNS | نعم | جزئي (حالة مهمة مسح) | مهمات مسح | لا | TLS اختياري | منفصل تماماً عن الطباعة (قاعدة الملحق §11) | من الصفر: خادم eSCL مزيف + عتاد |
| **USB/BT (طباعة مباشرة)** | طابعات بلا شبكة | كابل/إقران | نصف | لا | لا | لا | لا | حدود 8/32MiB مطبقة بالفعل | `TransportPayloadHygieneTest` (5) |

---

## 3) تحليل الاكتشاف الحالي (Discovery)

**التدفق الفعلي:** `scanNow` (`PrinterRepository.kt:727-830`) → `AndroidDiscoveryTools.discoverAll` (قنوات LAN/mDNS/WiFiDirect/BT/NFC/USB مع دمج بالهوية `:320-368`) → `DiscoveryCoreEngine.harden` → للمرشحين غير المؤكدين: `RustNetBridge.adaptiveProbeMany(ip, [endpointPort,631,9100,515])` (`:751-767`) → تبني النتيجة فقط إذا `isPrinterRelated && confidence ≥ 60` (`:768-786`) → `PrinterProfileEngine.apply` → إثراء هوية عبر الإنترنت اختيارياً.

**نقاط قوة (مبنية على الأدلة):**
- سلّم `adaptive_probe.rs` (1,660 سطر) قراءة-فقط ومستقل عن المنفذ: banner → TLS → HTTP GET → IPP Get-Printer-Attributes → LPD ack probe → raw candidate. اختبارات wire تتحقق بايت-ببايت أن **لا حزمة طباعة تُرسل أثناء الاكتشاف** (`adaptive_probe_wire.rs:292`).
- mDNS حقيقي بدمج أنواع وصدق UNKNOWN (`MdnsParsing.kt:185-186,225-226`).
- حماية تكرار من 4 طبقات (قيد إرسال 7 ثوانٍ + سجل اكتشاف 60 ث + دمج IP + دمج مرشحين).

**نقاط ضعف تخص Live Core:**
1. `network_scanner.rs` «ping sweep» هو TCP-connect تسلسلي وليس ICMP/ARP — `arp_scan` عائد `Vec::new()` فارغ (`network_scanner.rs:103-107`).
2. هياكل `DiscoverySession/DiscoveryReport/DiscoveredPrinter/ConfidenceScorer/evidence_model` **بنية ميتة** غير موصولة بـ JNI (تأكيد grep) — توحي بقدرات غير موجودة؛ يجب إما توصيلها أو حذفها في A1.
3. الاكتشاف ينتج `sessionId` رخيصة تُهمل (`lib.rs:721`) — لا وجود لجلسة اكتشاف طويلة العمر.
4. `identity.rs` مطابقة سلاسل نصية ضعيفة (مثل أسماء Lexmark "ms"/"cx" كأجزاء نصية `identity.rs:36`) — خطر إيجابيات كاذبة؛ المطابق الأدق بالحدود الكلمية موجود في `adaptive_probe.rs:1180-1242` فقط.
5. لا أعِد اكتشاف دوري (network change/reconnect) — الاكتشاف فعَل مستخدم.

---

## 4) مراجعة قاعدة البيانات (Database Review)

- **Room v9** (`AppDatabase.kt:43`)، 6 كيانات: `PrinterDevice, PrintJob, JobEventEntity, SupplySnapshotEntity, DiagnosticRunEntity, DiscoveryRecordEntity`، 3 DAOs (printer/printJob/history).
- **MIGRATION_8_9 إضافية فقط** (4 جداول تاريخ + فهارس، `AppDatabase.kt:59-100`) — مُغطاة باختبار هجرة Robolectric (`AppDatabaseMigrationTest`).
- **`fallbackToDestructiveMigration()` حاضر** (`AppDatabase.kt:113`) كشبكة أخيرة — **يجب تقييدها قبل أي إصدار** لأن Live Core سيضيف v10/v11.
- **فجوة جوهرية:** مخطط `app/schemas/` يحتوي **نسخة 9 فقط** — لا يمكن بناء اختبارات هجرة من v1..v8، وأي مستخدم قديم على v≤8 يعتمد مساراً غير مُختبَر.
- `printers` عريضة جداً (93 عموداً حسب التدقيق السابق — لم يُعَد عدّها فردياً هنا) وتحمل لقطات JSON؛ التاريخ طُبّع في v9 ✓.
- **أمان تخزين:** `authUser/authPassword` للطابعة **نص صريح في Room** (`Models.kt:309-311`) **ودون أي استخدام فعلي في أي مسار نقل** (grep تأكيد) — إما تُحذف أو تُنقل إلى Keystore قبل أن يبدأ أي استخدام لها (انظر §16).

---

## 5) تحليل خط أنابيب الطباعة (Print Pipeline)

- **ترتيب fallback:** confirmed-IPP → RAW → LPD → IPP (`Models.kt:559-582`، `PrinterRepository.kt:2932-2942`)، وUSB/BT خارج القائمة حسب نوع الاتصال. الـ fallback **فقط** لأخطاء ما قبل الإرسال المثبتة؛ `SocketTimeout` والنتائج غير المؤكدة والإلغاءات **لا** تُبدّل بروتوكولاً (`PrintSubmissionGuard` + `PrinterRepository.kt:3260-3268`) — مطابق لقاعدة «لا إعادة إرسال تلقائي لمهمة غير مؤكدة».
- **مصفوفة ملكية النسخ/النطاق** مُرمَّزة في `TransportOwnership.kt` (IPP attribute واحد / تكرار تأطير PJL للـ RAW/USB/BT / مهمة LPD لكل نسخة / إطار Android يطبّع copies=1) — مغطاة بـ `PrintOwnershipMatrixTest` (11 اختبار).
- **حالات المهمة الصادقة:** `JobStatus` (9 قيم، `Models.kt:41-51`) + 12 `statusSource` مميِّز المصدر (`JobTrackingEngine.kt:44-55`)، وmapper RFC 8011 (`IppJobStateMapper.kt:33-92`؛ الحالة 9 = دليل مباشر، 7/8 نهاية صادقة، الاستدلال المقشود دائماً estimate=true).
- **استطلاع IPP:** 8 ث نشط/15 ث عند فشل، حد 8 فشلات متتالية، توقف بعد 30 دقيقة، سعة 64 مهمة متتبعة (`PrinterRepository.kt:202-230,1248-1367`) — لكن **السجل في الذاكرة فقط**: بعد موت العملية تُجمَّد مهام IPP غير المنتهية في آخر حالة صادقة (`:1203-1205`) وتُستأنف فقط بفعل مستخدم.
- **قرار تصميمي لـ A3/A9 (Job State Sync):** لا يوجد Get-Jobs في Rust — التتبع يعتمد Get-Job-Attributes لكل مهمة بمعرّف معروف. إضافة `Get-Jobs (0x000A)` تفتح **مطابقة المهمات المعتمدة قبل موت العملية** (reconciliation حقيقي بعد restart) وتُغطي الفجوة الوحيدة المتبقية في قاعدة «لا مهام معلّقة زائفة».

---

## 6) قدرات الجلسة والاتصال الحالية مقابل المطلوب

| متطلب Live Core | الموجود اليوم (أقرب مكافئ) | الحكم |
|---|---|---|
| session_id دائم للجلسة | `DiscoverySessionStart.sessionId` لكل نداء اكتشاف (يُرمى)، `requestId` لكل مهمة | ✗ لا جلسة طابعة |
| heartbeat / lease | حلقة `performLiveMonitoringCycle` تكيفية 8/12/18/25 ث (`PrinterRepository.kt:1145-1186`) + استطلاع مهمات IPP 8/15 ث — **بدون مفهوم lease ولا انتهاء جلسة** | ◐ نصف |
| حالة جلسة مستقلة عن حالة الطابعة | لا يوجد؛ `onlineTruth/reachabilityTruth` حالات جهاز لا جلسة | ✗ |
| منع جلسات متعارضة | لا يوجد (كل نداء probe مستقل) | ✗ |
| إعادة اتصال عند تغيّر الشبكة | لا listener لنبض الشبكة يغيّر سلوك المراقبة؛ Flutter يعيد الجذب عند resume فقط | ✗ |
| أحداث لحظية موحّدة | EventChannel واحد باسم حدث 3: `jobs_update`, `printers_update` (**معطَّل حالياً** `LiveStatusMonitorService.kt:59-64`), `monitoring_snapshot` | ◐ نصف ضيق |
| تنبيه offline/toner | قنوات إشعار موجودة (`tolbaprint_job_events`, `tolbaprint_printer_alerts`) لكن تنبيهات حالة الطابعة تتطلب تتبع تحولات حالة غير موجود بعد | ◐ |
| مزامنة snapshot مع DB | لقطات حالة/قدرات/تشخيص تُكتب في Room + جداول تاريخ v9 ✓ | ✓ (أساس جيد) |
| استعادة عند الإقلاع | لا sweep تسوية عند بدء التطبيق؛ فقط تقليم تاريخ 30 يوماً وتجميد حالات غير مؤكدة | ✗ |

**خلاصة:** الحلقة الحالية هي «مراقبة تكيفية بلا جلسة». A3 (Session Manager) يبني فوقها مباشرة: نفس الحلقة تصبح heartbeat الجلسة، و`monitoring_snapshot` يصبح SESSION_STATUS، وتُضاف طبقة session_id/lease/حالة.

---

## 7) قدرات النشر والتكامل المدمج الحالية

- **لا يوجد أي شيء**: grep شامل لـ mount/deploy/assess/cleanup/unmount في Kotlin = لا تطابقات ذات معنى (فقط تنظيف ملفات مؤقتة `PrinterRepository.kt:4303,4307`)، وفي Flutter = صفر تطابقات، وفي Rust = صفر.
- لا SDK مزوّد واحد في المستودع؛ لا تقييم منصات مدمجة؛ لا توثيق نشر لمدى واحد.
- **الاستنتاج الصادق (Deployment Feasibility Matrix):**

| التصنيف (Mission §8.1) | قابل للتنفيذ اليوم؟ | السبب |
|---|---|---|
| FULL_TEMPORARY_MOUNT_SUPPORTED | **لا — صفر موديلات** | لا آلية نشر موثّقة مُنفَّذة ولا مُتحقَّق منها على أي موديل |
| LIMITED_DEPLOYMENT_SUPPORTED | **لا** | نفس السبب (ويشترط موافقة Flexible صريحة) |
| DIRECT_CONNECTION_ONLY | **نعم — الوضع الافتراضي لكل طابعة** | جميع وظائف الاتصال المباشر موجودة وتعمل (§2.1) |
| UNSUPPORTED_OR_UNKNOWN | نعم — يُطبَّق حين تفشل المطابقة/الهوية | منطق الثقة ≥60 موجود في الاكتشاف |

التزاماً بقاعدة المرجعين: **لا يجوز عرض Deploy في الواجهة قبل أن يُنتج محرّك التقييم (A4) تصنيفاً أفضل من DIRECT_CONNECTION_ONLY لموديل محدد بدليل موثّق + اختبار عتاد.** حتى ذلك الحين تكون ميزة Deploy غائبة عن الواجهة عمداً — وهذا هو السلوك الصحيح.

---

## 8) تحليل جدوى WebSocket

1. **لا طابعة تجارية تتحدث WebSocket معنا** — لا نقطة نهاية موثّقة، ولا دليل في المستودع. إنشاء endpoint من أداهة محظور صراحة (Mission §5.1: «Do not invent a WebSocket endpoint»).
2. المستهلكون المشروعون المستقبليون: (a) **TolbaPrint Agent** منشور على طابعة مدمجة (بعد مسار Deploy المُبوَّب)، (b) **TolbaPrint Print Server** (خارج نطاق الإصدار الحالي)، (c) Gateways/SDK مزوّدين موثّقون مستقبلاً.
3. **كلفة تقنية:** Rust اليوم بلا async runtime وبلا أي مكتبة ws (تأكيد Cargo.lock). إدخال tokio+tungstenite يعني تغيير شكل المحرك. **التوصية: تأجيل WebSocket**؛ تصميم `PrinterTransport` بحيث يكون `WebSocketTransport` عضواً لاحقاً بلا تغيير الواجهات، وإبقاء TLP محايداً للنقل (JSON فوق الجسور الحالية).
4. ملاحظة ذات صلة: `/api/jobs/stream` في خدمة الويب المحلية يعيد JSON `mode: polling-ready` وليس SSE/WS (`LocalWebServiceBackend.kt:~453`) — ترقية هذا المسار إلى SSE تسبق أي حديث عن WS لأنها تحل نفس المشكلة محلياً بكلفة أقل.

---

## 9) استراتيجية تقييم توافق النشر (Deployment Compatibility Strategy)

محرك التقييم المقترح (A4) — **قراءة-فقط**، بلا أي كتابة على الطابعة:

1. **مصدر الحقيقة 1 — الهوية الدقيقة:** vendor/model/firmware من IPP `printer-make-and-model` + SNMP sysDescr/serial + PJL INFO ID + كتالوج `printer_catalog.json` (11 موديل مُعرَّف). بدون مطابقة موديل دقيقة → UNSUPPORTED_OR_UNKNOWN.
2. **مصدر الحقيقة 2 — قاعدة معرفة النشر (جديدة، ثابتة في الأصول):** ملف `deployment_profiles.json` يُوثّق لكل موديل مدعوم رسمياً: منصة SDK، متطلبات توقيع/ترخيص، عمليات install/activate/deactivate/remove/expire المتاحة ووثائقها، وحدود التنظيف. **يبدأ فارغاً** — لا يُضاف إليه سوى مدخلات موثّقة من مصادر رسمية.
3. **فحوصات شبكية قراءة-فقط** عند توفر مدخل: هل خدمة الإدارة الرسمية تستجيب؟ (مثال مستقبلي فقط).
4. **الإخراج:** أحد التصنيفات الأربعة + قائمة الأدلة + قائمة الفجوات، تُعرض في شاشة «تقييم توافق النشر» (جديدة في Flutter) — **ولا يظهر زر Deploy إلا للتصنيفين FULL/LIMITED** (وLIMITED يتطلب تفعيل Flexible + إقراراً صريحاً).

---

## 10) تصميم Strict مقابل Flexible Mount

بما أن «Mount» بمعنى الجلسة الحية (الملحق) لا يثبّت شيئاً في الطابعة، فإن سياسة Strict/Flexible تنطبق **حصراً على مسار Deployment الجانبي للطابعة**:

- **STRICT (افتراضي):** يُعرض فقط للتصنيف FULL_TEMPORARY_MOUNT_SUPPORTED، ويتطلب: هوية موديل/firmware مؤكدة + آلية نشر رسمية + إلغاء تنشيط موثّق + إزالة/انتهاء مضمونة + قدرة تحقق من التنظيف. عند Unmount: تسلسل تنظيف كامل (§12 أدناه) وتحقق مستقل؛ أي فشل تحقق → `CLEANUP_FAILED/CLEANUP_UNKNOWN` بلا تجميل.
- **FLEXIBLE (اختياري صريح):** للتصنيف LIMITED، مع شاشة إقرار تعرض: ما قد يبقى على الطابعة، ضمانات الإلغاء/الإزالة، وجود انتهاء تلقائي (lease/heartbeat timeout)، إمكانية التنظيف اليدوي. لا تبديل صامت بين الوضعين أبداً.
- **تخزين التفضيل:** مفتاح DataStore جديد `mountPolicy` (STRICT افتراضياً)؛ التفضيل المحفوظ لا يخوّل شيئاً بذاته — كل Deploy يحتاج تأكيداً صريحاً في شاشته الخاصة (مطابق Mission §9.3).

**الواقع الحالي:** بما أن التصنيف الأقصى المتاح اليوم هو DIRECT_CONNECTION_ONLY، فإن كلا الوضعين **غير قابلين للتفعيل عملياً** حتى تظهر أول آلية نشر موثّقة — والتنفيذ الصحيح لـ A5/A6 هو بناء البنية والحالة والشاشات مع بقاءها «غير قابلة للوصول» بلا موديلات مؤهلة. لا يوجد تاريخ لإتاحة الوضعين قبل اختبار عتاد فعلي.

---

## 11) جدوى Unmount والتنظيف (Unmount & Cleanup Feasibility)

**للمسار الحي (Mount = جلسة):** ممكنة بالكامل اليوم — Unmount = إيقاف الاستطلاع/الاشتراكات/القلوب + إغلاق المقابس + تحديث الحالة + تسجيل نهاية الجلسة. كل المكوّنات التطبيقية (ForeGround Services، حلقات، EventChannel) تملك مسارات إيقاف قائمة يمكن ربطها.

**للمسار الجانبي (Deploy):** غير ممكن التحقق منه اليوم لغياب أي آلية نشر. البنية المطلوبة عند ظهورها (أُثبتت كمتطلبات لا كقدرات):
1. سجل `mount_records` يحمل معرّف كل مكوّن نُشِر + دليل إنشائه (evidence) — الشرط الدخولي لأي Deploy.
2. تسلسل Unmount بالترتيب: منع عمليات جديدة → إنهاء طلبات تحكم معلقة → إيقاف اشتراكات/heartbeat → إلغاء تنشيط → إزالة → إبطال بيانات دخول مؤقتة → **تحقق مستقل** (قراءة حالة الطابعة لإثبات الإزالة، لا الاكتفاء بنجاح أمر الإزالة).
3. **حماية بيانات الطابعة (غير قابلة للتفاوض):** لا حذف لطابعات أخرى/إعدادات/مهام موجودة/سجلات لا تملكها TolbaPrint — الحذف مقصور على معرّفات المكوّنات المسجلة في mount_record الحالي.
4. **موت العملية:** Android قد يقتل التطبيق دون تنظيف — الاستعادة: lease/انتهاء طابعة-جانب إن وُجد + تسوية عند الإقلاع (§12.5 في المرجع) + عرض `MANUAL_CLEANUP_REQUIRED` بصدق.
5. **Cleanup Recovery Center:** شاشة تسرّد سجلات mount غير المحسومة وتقترح: إعادة محاولة تنظيف / تعليمات يدوية — تُبنى في A6 وتعمل حتى لو كانت قائمتها فارغة دائماً (لغياب Deploy).

---

## 12) مواصفة TLP المقترحة (Proposed TolbaPrint Live Protocol)

**الموقع المعماري:** TLP ليس بروتوكولاً على الشبكة نحو الطابعات؛ الطابعات تتكلم IPP/SNMP/PJL/… . TLP هو **عقد الرسائل الداخلي** بين طبقات TolbaPrint (Flutter ⇄ Kotlin ⇄ Rust، ومستقبلاً Print Server ⇄ Agent) — طبقة الترجمة من عمليات TLP إلى بروتوكولات الطابعة تعيش في Adapter Layer.

**الصيغة:** JSON (v1) — CBOR/MessagePack مؤجل حتى ظهور قياس فعلي يبرره (متطلب صريح في المرجع).

**المغلّف (Envelope):**
```jsonc
{
  "tlp_version": 1,
  "message_id": "uuid-v4",
  "correlation_id": "uuid|null",      // لطلب/استجابة
  "session_id": "uuid|null",          // جلسة حية عند وجودها
  "printer_id": "معرّف دائم للطابعة",  // مستقل عن الجلسة
  "mount_id": "uuid|null",            // عند وجود Deployment
  "message_type": "REQUEST|RESPONSE|EVENT|ERROR",
  "operation": "SESSION_OPEN | SESSION_CLOSE | SESSION_STATUS | PRINTER_IDENTIFY |
                PRINTER_CAPABILITIES | PRINTER_STATUS | PRINTER_HEALTH |
                JOB_SUBMIT | JOB_STATUS | JOB_CANCEL | JOB_LIST |
                EVENT_SUBSCRIBE | EVENT_UNSUBSCRIBE |
                DEPLOYMENT_ASSESS | MOUNT_START | MOUNT_STOP | CLEANUP_VERIFY",
  "timestamp": "epoch-ms",
  "payload": { /* حسب العملية */ },
  "status": "OK|ACCEPTED|REJECTED|FAILED|UNKNOWN|STALE",
  "error": { "code": "…", "message": "…", "retriable": false } | null,
  "capabilities": { /* إعلان قدرات الطرف المُرسِل */ }
}
```

**قواعد صلبة:**
1. كل RESPONSE يحمل `correlation_id` — لا استجابات بلا سياق.
2. كل قيمة حالة تحمل `{source_protocol, occurred_at, confidence, truthful_estimate}` — تمديد مباشر لحقول الصدق القائمة (`statusSource`، `truthfulEstimate`).
3. Unknown ≠ Unsupported ≠ Stale — ثلاث حالات منفصلة إلزامياً (قاعدة الملحق §15).
4. الرسائل أحداث-موجهة للسجل (append-only) حيث تُخزَّن.
5. التحقق من النسخة: رفض `tlp_version` غير المدعوم برسالة ERROR صريحة.

**قنوات الترحيل الفورية:** MethodChannel/EventChannel الحالية (تغليف الرسائل داخل payloads الحالية بدل إعادة تصميم الجسر) — الحدثان `jobs_update`/`monitoring_snapshot` يتحولان تدريجياً إلى `EVENT_NOTIFICATION`، وتُفعَّل `printers_update` (`LiveStatusMonitorService.kt:59-64`) عند جاهزية الدفع لكل طابعة.

---

## 13) تجريد النقل المقترح (Proposed Transport Abstraction)

في Rust (بلا تغيير كسر للكود الحالي — الموجود يُغلَّف):

```rust
pub trait PrinterTransport {
    fn id(&self) -> &'static str;                       // "ipp" | "snmp" | "pjl" | "lpd" | "raw" | "ws" | "vendor:*"
    fn capabilities(&self) -> TransportCapabilities;     // bidirectional, persistent, events, job_mgmt, auth, tls
    fn connect(&mut self, ep: &Endpoint) -> Result<ConnState, TlpError>;
    fn request(&mut self, op: &TlpRequest) -> Result<TlpResponse, TlpError>;
    fn poll_events(&mut self) -> Result<Vec<TlpEvent>, TlpError>; // empty إن لا دعم
    fn close(&mut self) -> Result<(), TlpError>;
    // لا subscribe/heartbeat إلزامياً — من يعجز عنه يعلن ذلك في capabilities()
}
```

**قرارات:**
1. **المرحلة الأولى (A1/A2):** الموجود يُغلَّف كما هو — `IppTransport` فوق دوال `ipp.rs`، `SnmpTransport` فوق `snmp.rs`، إلخ. لا إعادة كتابة، ولا async runtime.
2. **Session Manager في Kotlin** (coroutines جاهزة): يملك دورة حياة الجلسة، heartbeat، lease، إعادة الاتصال، ويستدعي Rust متزامناً — Rust يبقى محرّك عمليات صادق بلا حالة. هذا يحفظ مبدأ «Rust لا يملك حالة التطبيق» ويجنّب إعادة بناء المحرك حول tokio.
3. `WebSocketTransport`/`VendorTransport`/`GatewayTransport` أعضاء مستقبليون لنفس الـ trait — لا شيء في الواجهة يفترض وجودهم.
4. لكل عملية: رفض صريح `UNSUPPORTED` بدل تقليد الدعم (موجود جزئياً اليوم عبر حقول الصدق — يُعمَّم).

---

## 14) آلات الحالة المقترحة (Session & Mount State Machines)

### 14.1 آلة حالة الجلسة الحية (وفق الملحق §5.1)

```
IDLE ──open──▶ MOUNTING ──▶ IDENTIFYING ──▶ SYNCHRONIZING ──▶ ACTIVE
                │ (فحص هوية/بروتوكول)                    │ (snapshot → DB)
                ▼                                        ▼
              FAILED ◀──فشل مصادقة/تحقق              DEGRADED ◀─فقد مصدر/انقطاع مؤقت─┐
                │                                        │  (آخر تحديث معروض بصدق)      │
                ▼                                        ├──تعافي──▶ ACTIVE             │
             UNMOUNTING ◀──طلب مستخدم من ACTIVE/DEGRADED─┘                              │
                │                                                                        │
                ├──تنظيف مكتمل──▶ IDLE (سجل مغلق محفوظ)                                  │
                └──فشل/قتل عملية──▶ EXPIRED (lease منتهٍ؛ تسوية عند الإقلاع) ◀────────────┘
```
- قواعد: لا `ACTIVE` قبل بناء snapshot متزامن مع DB؛ heartbeat منتهٍ → `EXPIRED` (ليس FAILED)؛ جلسة واحدة نشطة لكل طابعة (تعارض → إعادة توحيد وفق سياسة واضحة).
- **مراسٍ قائمة للربط:** حلقة المراقبة = heartbeat؛ `pollIppJobState` = مزامنة مهام؛ جداول التاريخ v9 = سجل الأحداث.

### 14.2 آلة حالة Mount الجانبي (Deployment — معطّلة بلا تصنيف مؤهل)

```
NOT_ASSESSED ──▶ ASSESSING ──▶ UNSUPPORTED ──▶ (Direct Connection فقط)
                    │
                    └─▶ ELIGIBLE ──▶ AWAITING_USER_APPROVAL ──▶ DEPLOYING ──▶ DEPLOYED
                                       (شاشة إقرار: Strict أو Flexible صراحة)      │
                                                                                  ▼
        CLEANUP_VERIFIED ◀── CLEANING ◀── UNMOUNTING ── MOUNTED ── DEGRADED ──▶ EXPIRED
        CLEANUP_PENDING / CLEANUP_FAILED / CLEANUP_UNKNOWN (تُعرض بصدق ولا تُخفى)
```
- قواعد Mission §11: `MOUNTED` لا تُعلن إلا بعد تحقق فعلي؛ نجاح أمر النشر ≠ mount مكتمل؛ `CONNECTED` ≠ `MOUNTED` (جلسة حية بلا نشر هي الحالة الافتراضية للجميع اليوم).

---

## 15) تغييرات نموذج البيانات المقترحة (Room v10 — إضافية بالكامل)

1. **`printer_sessions`**: `session_id PK, printer_id FK منطقي, transport_type, state, started_at, last_heartbeat_at, lease_expires_at, ended_at, end_reason, last_sync_at, connection_quality, supported_operations_json`.
2. **`mount_records`**: حقول Mission §11.1 كاملة (`mount_id PK, printer_id, session_id, deployment_method, deployment_version, deployed_components_json, policy_mode, created_at, last_heartbeat_at, lease_expiration, cleanup_policy, cleanup_capability, mount_state, cleanup_state, verification_evidence_json`) — **تبقى فارغة حتى أول Deploy حقيقي**.
3. **`printer_events`**: `event_id PK, printer_id, session_id, source_protocol, event_type, occurred_at, received_at, confidence, truthful_estimate, raw_reference, payload_json, delivery_state` — امتداد طبيعي لجدول `job_events` القائم.
4. **`printer_groups` + `printer_group_members`**: مجموعات محلية (N:M)، طابعة بعدة مجموعات دون تكرار هويتها (الملحق §10).
5. أعمدة إضافية على `PrinterDevice` (إضافية): `permanent_printer_uid` (هوية ثابتة عبر IP متغيّر: vendor+model+serial أو بصمة)، `deployment_classification`, `deployment_assessed_at`.
6. **هوية الطابعة الدائمة:** مفاتيح مطابقة IP موجودة اليوم؛ تُستكمل بالـ uid أعلاه ليبقى سجل الطابعة ثابتاً عبر تغيّر IP/إعادة اكتشاف (متطلب Mission PART 7).
7. DataStore إضافيات: `mountPolicy` (STRICT)، `sessionLeaseSeconds`، `liveEventsEnabled`، `snmpV3Enabled` + بيانات USM (Keystore).
8. **Migration 9→10 إضافية حصراً + تصدير schema + اختبار هجرة + تقييد `fallbackToDestructiveMigration` على إصدارات dev فقط.**

نماذج Rust المقابلة (serde): `TlpEnvelope`, `SessionReport`, `EventEnvelope`, `DeploymentAssessment` — تُعرَّف في A1 وتُرجع عبر JNI كـ JSON كما هو متَّبع.

---

## 16) التقييم الأمني (Security Assessment)

| # | النتيجة | الدليل | الخطورة | المعالجة |
|---|---|---|---|---|
| S1 | بيانات دخول الطابعة **نص صريح** في Room، تُصدَّر/تُستورد ضمن JSON | `Models.kt:309-311`، `PrinterRepository.kt:4621,4810` | 🔴 | إمّا إزالتها (لعدم استخدامها إطلاقاً) أو نقلها إلى Keystore قبل أي استخدام؛ إخفاؤها من التصدير فوراً |
| S2 | SNMP community نص صريح في DataStore (افتراضي `public`) | `SettingsStore.kt:30,97,152` | 🟠 | نقله إلى مخزن مشفّر عند تمكين SNMP؛ v3 لاحقاً يجعل النقطة موضعية |
| S3 | LocalWebService يرصد على **0.0.0.0:18737** (يبدو موجهاً لخدمة LAN عبر المتصفح — قرار مقصود) مع إقران 6 أرقام وBearer | `LocalWebServiceBackend.kt:41-46,559-578` | 🟠 | إبقاء الإقران افتراضياً ✓، وإضافة قفل ربط اختياري على 127.0.0.1، وتوثيق انكشاف LAN صراحة في شاشة الويب |
| S4 | خيار تجاهل شهادات TLS (self-signed) افتراضه false ✓ وموجود في الإعدادات | `ipp.rs:949-987`، `SettingsStore.kt:169` | 🟢 (مقبول) | إبقاؤه اختيارياً مع تحذير ظاهر عند التمكين |
| S5 | مفاتيح AI في EncryptedSharedPreferences/Keystore — الاستخدام الوحيد لـ Keystore حالياً | `AiSecureStore.kt:10-19` | 🟢 | توسيع النمط نفسه على S1/S2 |
| S6 | لا TrustManager مخصص في Kotlin؛ TLS كلها داخل Rust | تأكيد grep | 🟢 | جيد — يبقي نقطة تحقق واحدة |
| S7 | التصدير/الاستيراد يشمل بيانات حساسة دون تشفير ملف | `PrinterRepository.kt:2249-2357` | 🟡 | تشفير ملف التصدير بكلمة سر مستخدم قبل الإصدار |
| S8 | لا تتبع تدقيق (audit log) لعمليات المصادقة/الأوامر الإدارية | لا يوجد | 🟠 (مطلوب في الملحق §9) | يستوفى عبر `printer_events` + سجل أحداث المهمة (append-only) |
| S9 | TLP المستقبلي: منع تسريب بيانات دخول/محتوى مستندات إلى `privacy_log` | `privacyLogEnabled` موجود | 🟡 | قاعدة فلترة إلزامية في A1 |

---

## 17) سجل المخاطر (Risk Register)

| # | الخطر | الدليل/الحالة | الأثر | المعالجة المقترحة |
|---|---|---|---|---|
| R1 | **لا يوجد Git إطلاقاً** (مستودع بلا نسخ) | تأكيد: لا `.git` | 🔴 كارثي للتراجع | تهيئة git محلي + commit أساسي قبل A1 (قرار يخصك) |
| R2 | جلسات عمل متوازية تعدّل نفس الشجرة — **تأكد حياً أثناء هذا التدقيق**: تعديل ملفَي اختبار في 00:28 فجر 2026-11-05 أثناء تشغيل الاختبارات، ففشل تصريف ثم نجا بعد دقائق، و3 اختبارات حمراء قيد التطوير | هذا التقرير §21 | 🔴 | إيقاف الجلسات المتوازية قبل A1 (شرط لا بد منه) |
| R3 | **بناء Rust معطّل في shell نظيف**: cargo موجود في `D:\tools\rust` لكن PATH لا يحويه، و`RUSTUP_HOME/CARGO_HOME` غير مضبوطين نظامياً — `cargo` يفشل بـ "no default toolchain" (جرّبته فعلياً ونجح فقط بعد ضبط البيئة يدوياً)؛ بينما `build-android.ps1:9-25` يبحث في PATH و`%USERPROFILE%\.cargo\bin` فقط | 🔴 (تأكيد تجريبي) | أي تعديل Rust مستقبلي = فشل بناء أو .so قديمة | إضافة `D:\tools\rust\cargo\bin` إلى PATH + ضبط `RUSTUP_HOME/CARGO_HOME` (بموافقتك) أو ترقيع build-android.ps1 ليفحص `D:\tools\rust` |
| R4 | `fallbackToDestructiveMigration()` نشط | `AppDatabase.kt:113` | 🔴 مع v10 قادمة | تقييده على dev + مخططات هجرة موقّعة |
| R5 | مخطط Room يُصدَّر للنسخة 9 فقط — لا خط أساس للهجرات الأقدم | `app/schemas/` | 🟠 | توثيق القيد؛ منع أي هجرة غير إضافية قبل تصحيح الخط |
| R6 | `PrinterRepository` كائن جامع 4,916 سطراً | مقاس | 🟠 | في A3: استخراج `SessionManager` و`LiveMonitorEngine` منه دون تغيير سلوك (مغطاة باختبارات) |
| R7 | **صفر تحقق عتاد فعلي** — كل الأدلة اختبارات آلية على خوادم مزيفة محلية | موثَّق بصدق في التقارير السابقة | 🔴 لادعاءات Live Core | خطة عتاد إلزامية في كل مرحلة قبل «Verified» |
| R8 | قناة الأحداث ضيقة: `printers_update` معطَّلة؛ الويب polling فقط | `LiveStatusMonitorService.kt:59-64` | 🟠 | تفعيلها في A4 بعد تجهيز الدفع لكل طابعة |
| R9 | تتبع مهام IPP في الذاكرة (يجمّد بعد موت العملية) | `PrinterRepository.kt:202-230,1203-1205` | 🟠 | A3: إبقاء التتبع في Room + Get-Jobs للتحصين |
| R10 | مطابقة هوية ضعيفة (سلاسل فرعية) → إيجابيات كاذبة محتملة | `identity.rs:36,34` | 🟡 | اعتماد المطابق بالحدود الكلمية من `adaptive_probe.rs:1180-1242` |
| R11 | بنية Rust ميتة توحي بقدرات وهمية (`DiscoverySession`, `evidence_model` …) | تأكيد grep | 🟡 | حذف/توصيل في A1 (لا تُبنى ميزات فوقها) |
| R12 | لا توقيع/لا CI؛ إصدار unsigned | `app/build.gradle` بلا signingConfigs | 🟡 | مرحلة الإصدار (يحتاج keystore منك) |
| R13 | لغتان للأStrings في Flutter (gen-l10n + خرائط يدوية) | `s1_strings.dart` مقابل `l10n/` | 🟡 | توحيد تدريجي عند شاشات Live Core الجديدة |
| R14 | `remote_nitg/` (PHP ناقص 4 ملفات مطلوبة) و`ai_service/` (نموذج قديم بلا استدعاء) ملفات يتيمة في المستودع | فحص فعلي | 🟢 | أرشفتها خارج الشجرة (بموافقتك) |
| R15 | ملف `mtolba.lnk` داخل شجرة المصدر + ~4.6MB لقطات/سجلات بالجذر | فحص فعلي | 🟢 | تنظيف عند تهيئة Git |
| R16 | `flutter_ui/.android` مطلوب للبناء لكنه مستثنى في `.gitignore` | `settings.gradle:21` | 🟠 | توثيق خطوة `flutter pub get` الإلزامية قبل أي sync |

---

## 18) مصفوفة الميزات الحالية والناقصة (Current & Missing Features vs Live Core)

### 18.1 الموجود والعملي (مُتحقَّق كودياً)

اكتشاف شبكي سلوكي قراءة-فقط + mDNS + USB/BT/WiFiDirect/NFC-اكتشاف؛ هوية/قدرات/مستهلكات/أدراج بصدق (-1/-2/-3 و`NOT_REPORTED`)؛ طباعة IPP/IPPS/RAW/LPD/USB/BT مع fallback آمن وحماية تكرار ومصفوفة ملكية نسخ/نطاق؛ دورة مهمة صادقة (قبول≠طباعة، استطلاع IPP، إلغاء بمسجل إشارات)؛ PrintService في نظام Android؛ مراقبة حية تكيفية بForeground service؛ جداول تاريخ v9؛ خدمة ويب LAN محلية بإقران؛ واجهة Flutter كاملة (26 شاشة، ~30.5k سطر، PVI بصري بHotspots مُتحقَّقة المواضع، لوحة حية، متابعة مهمة حية، إعدادات شاملة)؛ تصميم M3 + Cairo + RTL + l10n ar/en؛ AI متعدد المزودين بمفتاح مشفّر؛ اختبارات: **188 Rust** (78 وحدة + 110 wire على مقابس حقيقية — عدد مُقاس بتشغيل فعلي) + **244 @Test Kotlin/21 ملف** + **~156 اختبار Flutter/16 ملف**.

### 18.2 الفجوات أمام Live Core (Missing Features Matrix)

| # | الفجوة | المرجع | الأولوية |
|---|---|---|---|
| G1 | لا نموذج جلسة (session_id/lease/hb/حالات) ولا تسوية إقلاع | ملحق §5 | 🔴 A3 |
| G2 | لا TLP ولا تجريد PrinterTransport | Mission PART 4/6 | 🔴 A1 |
| G3 | لا أحداث لحظية موحّدة (لا اشتراكات IPP، لا USTATUS، لا Traps؛ `printers_update` معطلة) | ملحق §6 / Mission PART 14 | 🔴 A4 |
| G4 | لا SNMPv3 / walk / SET؛ لا Get-Jobs/Create-Job/Send-Document/Validate-Job في IPP | Mission §5.3-5.4 | 🟠 A2/A9 |
| G5 | لا محرك تقييم نشر ولا Deploy UI ولا Strict/Flexible | Mission PART 8-12 | 🟠 A4-A6 (بوابة عتاد) |
| G6 | لا مجموعات طابعات (لا نموذج ولا UI) ولا محرك مطابقة | ملحق §8/§10 | 🟠 A5 |
| G7 | لا Secure Print (إفراج بمصادقة) ولا سجل تدقيق عمليات إدارية | ملحق §9 | 🟠 A5 |
| G8 | لا eSCL/AirScan ولا كاميرا-مسح | ملحق §11 | 🟢 A6 |
| G9 | لا WebSocket (قرار: تأجيل — §8) | Mission §5.1 | 🟢 مؤجل بقرار |
| G10 | لا هوية دائمة للطابعة عبر تغيّر IP | Mission PART 7 | 🔴 A1 (رخيصة ومؤسِّسة) |
| G11 | تتبع مهام بعد موت العملية (تجميد) | ملحق §5.3 | 🟠 A3 |
| G12 | CI/توقيع/إصدار | — | 🟢 لاحقاً |

---

## 19) مصفوفة توافق الطابعات (ما المُتحقَّق فعلاً)

- **معرفة ثابتة داخلية:** 11 موديلاً في `model_profiles.json` (HP LaserJet Pro M404dn، HP OfficeJet Pro 9020، Epson EcoTank L3250، Epson L3110، Brother MFC-L2710DW، Brother HL-L2350DW، Canon iR-2425، Canon PIXMA G3410، Xerox WorkCentre 6515، Lexmark MS421dn، Zebra ZD420) + 14 مورّداً و16 عائلة في `identity.rs` + كتالوج `printer_catalog.json`.
- **تحقق عتاد فعلي:** **لا شيء مسجّل في المستودع** — كل الأدلة اختبارات على خوادم مزيفة محلية (127.0.0.1). هذا بند صدق إلزامي: أي عبارة «مُتحقَّق على طابعة» قبل وجود سجل اختبار ميداني موثّق مرفوض.
- نتيجة عملية: أي ميزة Live Core تُسلَّم بحالة «Implemented + Tested(automated)» فقط، وتبقى «Not hardware-verified» حتى تسليمك نتائج اختبار ميداني موثّقة.

---

## 20) خطة التنفيذ المرحلية الموحَّدة (تسوية Mission A0–A12 مع الملحق A0–A8)

> القاعدة: مرحلة = كود + بناء فعلي + اختبارات + تقرير (Mission PART 24). لا تبدأ مرحلة قبل اعتماد ناتج السابقة.

| المرحلة | المحتوى | مرجع الملحق | بوابة القبول الأساسية |
|---|---|---|---|
| **A0 (هذا التقرير)** | تدقيق شامل + تصميم مقترح | Phase A0 | اعتمادك |
| **A1 — العقود ونماذج البيانات** | TLP v1 (JSON) + `PrinterTransport` trait + نماذج Rust serde + Room v10 (sessions/mounts/events/groups/uid) + Migration إضافية + تقييد destructive + تنظيف البنية الميتة (R11) + هوية دائمة للطابعة | A1 | بناء ✓ + اختبار هجرة ✓ + اختبار عقد TLP |
| **A2 — تجريد الاتصال المباشر** | تغليف IPP/SNMP/PJL/LPD/RAW في Transports دون تغيير سلوك + Get-Jobs (0x000A) + إدخالات اختيارية: SNMP walk، IPPS في http_extractor | A2 | اختبارات wire الجديدة خضراء + لا انحدار في suites القائمة |
| **A3 — Session Manager MVP** | Mount/Identify/Sync/Unmount كجلسة حية (بمعنى الملحق) + heartbeat/lease + منع تعارض + تسوية إقلاع + تتبع مهام محفوظ | A2/A3 (ملحق) | قبوليات الملحق §15 (1,2,3,4,5,9) |
| **A4 — الأحداث والاستطلاع الذكي** | تفعيل `printers_update` + `printer_events` + تحوّل تنبيهات offline/toner + (اختياري) USTATUS listener للطابعات الداعمة + SSE محلي | A7 (Mission) | أحداث تصل Flutter خلال ≤2 ث من التحوّل (على عتاد) |
| **A5 — المطابقة والمجموعات وSecure Print** | شروط إلزامية/تفضيلية منفصلة + شرح أسباب الاستبعاد + مجموعات + إفراج آمن + سجل تدقيق | A4/A5 (ملحق) | قبولية المطابقة مع تفسير الأسباب |
| **A6 — محرك تقييم النشر + Strict/Flexible (بوابة)** | `deployment_profiles.json` (يبدأ فارغاً) + تصنيفات + شاشات Assess/إقرار + Cleanup Recovery Center؛ **يبقى Deploy غير ظاهر حتى أول موديل موثّق ومُختبَر** | A4-A6 (Mission) | قبوليات Mission 1-22 تُختبر على مستوى الوحدة/الواجهة بحالات «DIRECT_ONLY لكل شيء» |
| **A7 — أول Adapter مدمج (مشروط)** | لا يبدأ إلا بعد اختيارك لموديل/عائلة لديها SDK رسمي متاح لنا ترخيصاً — وإلا تبقى المرحلة معلقة بلا كود | A7 (ملحق) | إثبات على عتاد الموديل نفسه |
| **A8 — Scan Workflows** | eSCL عبر `_uscan` الموجود + قدرات ماسح منفصلة + كاميرا كمسار مستقل | A6 (ملحق) | اختبار مسح على أجهزة متوافقة فعلياً |
| **A9 — جودة بروتوكولات متقدمة** | SNMPv3 (USM)، IPP Create-Job/Send-Document/Validate-Job/اشتراكات حيث يُدعم | — | wire tests + عتاد |
| **A10 — أمن وAudit نهائي** | S1/S2/S7/S8/S9 + مراجعة صلاحيات | A5 (ملحق) | فحص أمني موثّق |
| **A11 — اندماج وانحدار** | تشغيل كل suites + اختبار دورة حياة Android (موت عملية، خروج طبيعي، فقد شبكة) | A11 (Mission) | قبوليات Mission 23-35 |
| **A12 — جاهزية الخادم** | التحقق من أن TLP/النماذج/الـTransports تُبنى دون Android APIs (فصل فعلي، لا سيرفر الآن) | A8 (ملحق) | بناء crate نواة مستهدَف مستقبلاً بلا وسيط Android |

---

## 21) ما جرى فحصه فعلياً لإعداد هذا التقرير (Evidence Base)

1. **4 عمليات فحص معمّقة متوازية (قراءة كاملة)**: Rust crate (كل ملفات src/tests)، طبقة Kotlin (Manifest، الرِجبُوس، المستودع، الخدمات، DB، الإعدادات، الأحداث، الأمان، الاختبارات)، طبقة Flutter (pubspec، الجسر، كل الشاشات، الثيم، l10n، الاختبارات)، وبنية البناء/الأصول/المجلدات الملحقة.
2. **تحقّقات يدوية موجَّهة:** تطابق 21↔21 JNI (grep)، Room v9 + سطر 113 (grep)، عقد الأحداث الثلاثة (grep)، محاولة `cargo test` من shell نظيف (فشلت → أثبتت R3، ثم نجحت بعد ضبط بيئة يدوي — النتائج أدناه)، وتشغيل Flutter widget tests.
3. **تقارير سابقة استُخدمت كادعاءات ثم عُرِّض بعضها للتحقق:** PHASE0_AUDIT (2026-10-30)، AUDIT_REPORT_2026-11-04، RELIABILITY_REPORT، PVI_DESIGN — ما تعارض مع الكود صُحِّح هنا، وما أكده الكود اعتُمد.

### نتائج التشغيل الفعلي لهذا التدقيق (2026-11-05، لقطة زمنية)

| المجموعة | النتيجة المقاسة | ملاحظة |
|---|---|---|
| **Rust `cargo test`** | **188 passed / 0 failed** (78 وحدة + 110 wire) | تشغيل كامل نظيف |
| **Kotlin `:app:testDebugUnitTest`** | **244 tests، 3 failures** — كلها في `PrinterSessionDifferTest` (أسطر 134/189/225) | الملفان `PrinterSessionSnapshotTest/PrinterSessionDifferTest` عُدِّلا **في 00:28 أثناء تشغيل التدقيق نفسه** — أي أن شجرة العمل تحت تعديل جارٍ من جلسة موازية؛ الـ3 إخفاقات توقّعات اختبارية جديدة لم يستوفِها `PrinterSessionDiffer` الحالي بعد (عمل قيد التنفيذ، لا انحداراً مثبتاً في كود قديم) |
| Flutter `flutter test` | **151 passed / 5 failed** من 156 — الإخفاقات الخمسة كلها في `test_page_screen_test.dart` (إحداها Timeout بعد 10 دقائق) | نفس العنقود قيد التعديل الموازي (`test_page_screen.dart`، `test_page_strings.dart`، `TestPagePdfRenderer.kt` مُعدَّلة ليل 2026-11-04) — لا إخفاقات في أي مساحة تتعلق بـ Live Core (الجسر، اللوحة، النماذج، طباعة، اكتشاف) |

**إثبات R2 الحي:** أول تشغيل للاختبارات Kotlin فشل تصريفاً (`PrinterSessionSnapshotTest.kt:264:27 Cannot find a parameter with this name: modelHint`) بسبب التقاط حالة منتصف-تعديل؛ وبعد دقائق صار التصريف ناجحاً (UP-TO-DATE) — أي أن جلسة موازية عدّلت وبنيت أثناء التدقيق فعلياً.

> ملاحظة عدّ: تقارير أمس ذكرت 157 Rust و185 Kotlin — الفروق سببها اختبارات أُضيفت لاحقاً وطريقة العدّ (@Test مقابل executed).

---

## 22) ما يلزم من قرارات منك قبل A1

1. **اعتماد تسوية المصطلحين** (§0): Mount = جلسة حية (افتراضي)، Deploy = مسار مُبوَّب منفصل.
2. **تهيئة Git وcommit أساس** (R1) + إيقاف الجلسات المتوازية (R2).
3. **موافقة على إصلاح بيئة بناء Rust** (R3): PATH/RUSTUP_HOME/CARGO_HOME أو ترقيع `build-android.ps1`.
4. **الموافقة على تقييد `fallbackToDestructiveMigration`** على إصدارات dev (R4).
5. (اختياري الآن) أرشفة `remote_nitg/` و`ai_service/` خارج الشجرة (R14) وتنظيف الجذر (R15).
6. **خطة عتاد:** قائمة الطابعات الفعلية المتاحة لك لبدء سجل تحقق ميداني (بدونه تبقى كل النتائج «Not hardware-verified»).

---

*أُعد هذا التقرير بلا أي تعديل على كود المشروع — تدقيق A0 فقط، وفق Mission PART 25 والملحق §14. الخطوة التالية بعد اعتمادك: Phase A1.*
