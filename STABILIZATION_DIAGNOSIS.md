# TolbaPrint — تقرير تشخيص الإنقاذ (2026-11-05)

تشخيص فعلي مبني على قراءة الكود الحي + إعادة إنتاج منطق المشكلات المُبلَّغ عنها من الهاتف. كل بند: العرض → السبب الجذري (file:line) → الإصلاح → التحقق.

## P0 — انهيار/تعليق شاشة AI Assistant
| | |
|---|---|
| **العرض** | الشاشة تنهار عند الفتح / أزرارها تموت |
| **السبب الجذري 1** | `DropdownButtonFormField(initialValue: _selectedPrinterId)` (ai_assistant_screen.dart:341): إذا كان معرّف الطابعة المحددة غير موجود في `bridge.printers` لحظة البناء (طابعة حُذفت/قائمة تحدثت) يرمي Flutter تأكيد "exactly one DropdownMenuItem with value" → **انهيار الشاشة كاملة** |
| **السبب الجذري 2** | نداءات AI (`aiHealthCheck/aiExplainPrinter/aiChat`) بلا مهلة زمنية: عند تعليق المزود يبقى `_sending/_explaining/_checkingHealth = true` للأبد → زر معطل + مؤشر "يكتب…" أبدي |
| **الإصلاح** | تطهير المعرّف المحدد مقابل القائمة الحالية قبل تمريره؛ مهلة 30 ثانية لكل نداء AI مع استعادة حالة الأزرار؛ تحصين محللات AiHealthVm/AiExplanationVm/AiChatReplyVm ضد الحقول الناقصة |
| **التحقق** | اختبارات ويدجت: فتح الشاشة بمعرّف محذوف، تعليق المزود (مهلة)، رد ناقص الحقول |

## P1 — ثقل عام وجهد واجهة (الأسباب الجذرية الأربعة)
1. **إعادة بناء MaterialApp كاملة عند كل نبضة**: `AnimatedBuilder(animation: _bridge)` يغلف كل شيء (app.dart:122-154) — كل نبضة استقصاء (15-30 ث) + كل حدث + كل إجراء يعيد بناء الشاشة النشطة بالكامل. **وثانٍ: `buildTolbaTheme()` يُستدعى مرتين داخل الباني عند كل إشعار** (بناء ThemeData من أثقل العمليات).
   → الإصلاح: رفع بناء الثيم خارج الباني (مرة واحدة لكل سطوع) + تجميع (coalescing) إشعارات الجسر في إطار واحد.
2. **BackdropFilter في GlassCard** (premium_widgets.dart:93, blur σ=14): أثمر عملية GPU في Flutter، مستخدمة في 13+ شاشة وبطاقات متعددة بالشاشة → تهنيج مستمر على الأجهزة المتوسطة.
   → الإصلاح: تعبئة شبه شفافة + حدود + لمعة علوية (بصرياً مكافئ تقريباً، بتكلفة زهيدة). توقيع الصنف كما هو.
3. **تسلسل دخول العناصر بطيء ومُعاد**: `StaggeredEntrance` تأخير `index×60ms` حتى 20 عنصراً + مدة 450ms = حتى **1.65 ثانية** محتوى غير مرئي، وتُعاد عند **كل زيارة شاشة** (التبديل ينشئ الشاشة جديدة). يطابق "الشاشات تستغرق وقتاً طويلاً حتى تصبح قابلة للاستخدام".
   → الإصلاح: سقف التأخير (أول 5 عناصر فقط، مجموع < 0.6 ث)، مدة أسرع، احترام reduce-motion (موجود).
4. **انتقالات بطيئة**: `AnimatedSwitcher(duration: TolbaMotion.slow=450ms)` لكل تبديل قسم (app_shell.dart:52) + الشاشة القديمة حية أثناء الانتقال.
   → الإصلاح: 180-220ms مع منحنى سريع.

## P1 — بطء بدء التشغيل (Cold Start)
| | |
|---|---|
| **السبب الجذري** | `PrinterRepository` init ينجز **3 عمليات runBlocking على الموضوع الرئيسي** (PrinterRepository.kt:234-236): قراءة DataStore من القرص + `purgeUnconfirmedCapabilitySnapshots()` + `pruneHistoryOlderThan30Days()` (استعلامات وحذف قاعدة بيانات كاملة) — كل ذلك قبل ظهور أول إطار |
| **الإصلاح** | نقل الثلاثة إلى coroutine خلفية (السلوك نفسه، دون حجب)؛ فحص FlutterFrontendActivity.onCreate (نظيف حالياً) |
| **التحقق** | بناء ناجح + اختبارات الوحدة + قياس زمن البداية عبر `adb shell am start -W` عند توصيل جهاز |

## P1 — الأيقونة
| | |
|---|---|
| **العرض** | خلفية بيضاء غير مقصودة + هوامش؛ ليست adaptive احترافية |
| **السبب الجذري** | الأصل مربع squircle بهوامش بيضاء معتمة (24bpp بلا alpha)؛ الـ foreground الحالي = الصورة كاملة مصغرة 62% فوق خلفية #FDFDFD بيضاء |
| **الإصلاح** | طبقة خلفية = تدرج العلامة (#078EFA→#AD89EB) بلا أبيض؛ foreground = قصّة الطابعة بحواف ريشة داخل Safe Zone؛ طبقة monochrome للأجهزة الداعمة؛ المربعات التقليدية full-bleed بلا هوامش؛ معاينات circle/rounded/squircle/themed |
| **التحقق** | معاينات مولدة + فحص على جهاز عند توصيله |

## P2 — أزرار "لا تستجيب" (تشخيص مشترك)
- حالات انشغال عالقة (`_sending=true` للأبد) عند نداء بلا مهلة — يشمل AI ورسائل أخرى
- انهيار الـ Dropdown في AI يقتل كل أزرار الشاشة
- الانتظار الأولي 1.65 ث يبدو كأزرار ميتة أثناء دخول العناصر
→ تعالج بإصلاحات P0/P1 أعلاه + مراجعة كل شاشة في الموجة الثانية.

## حدود التشخيص الحالي (بصدق)
لا يوجد جهاز موصول عبر adb الآن → القياسات الرقمية (FPS/ذاكرة/زمن بدء) ستُؤخذ عند توصيل الهاتف. التشخيص أعلاه من الكود + إعادة إنتاج المنطق، وكل بند فيه قابل للقياس بعد الإصلاح.

## INTERACTION MATRIX (cluster C — Shell/First Screens + Printers)
موجة المراجعة التفاعلية على مستوى الكود (Phase E precursor) لشاشات: splash, onboarding, dashboard, alerts, help, about, web service, discovery, discovery results, saved printers, manual add. كل مسار ميت/عالق وُجد تم إصلاحه والتحقق منه باختبار ويدجت؛ ما يحتاج جهازًا حقيقيًا موسوم manual بصدق.

| screen | element | expected action | wired? | verification |
|---|---|---|---|---|
| splash | retry (failure state) | re-run bootstrap via app.dart onRetry | yes (pre-existing) | manual — needs real bootstrap failure; splash_test covers render |
| onboarding | skip / next / prev / dots / swipe / system back (PopScope) | page navigation; skip+finish → onDone | yes (pre-existing) | onboarding_test.dart |
| dashboard | hero Print / Details | selectPrinter BEFORE navigation, then printSource / printerDetails | yes (pre-existing fix) | s1_screens_test: "hero shows the flagged default printer…" |
| dashboard | hero refresh IconButton | refreshData (no busy gate) | yes (pre-existing) | manual — icon has no busy state by design |
| dashboard | pull-to-refresh | refreshData | **fixed** — 20s budget so a wedged tick can't spin the indicator forever (dashboard_screen.dart:190) | manual — pull gesture on device |
| dashboard | quick actions (Discover/Quick Print/Saved/Diagnostics) | setSection switch; safe with 0 printers (print flow degrades honestly downstream) | **fixed** (empty-list regression test) | s1_screens_test: "quick actions still navigate and the hero offers Discover — no .first crash" |
| dashboard | alerts preview card / View all | setSection(alerts) | yes | visual (trivial navigation) |
| dashboard | job cards / View all / jobs empty print CTA | selectJob + setSection(liveJob); CTA only when a printer exists | yes (guard pre-existing) | visual; CTA guard covered by dashboard_test.dart |
| alerts | severity pills (all/info/warning/critical) | filter list, honest empty-filter state | yes (pre-existing) | s1_screens_test: "groups all severities and filters…" |
| alerts | ActionChip jump-to-details | selectPrinter(alert printer) then navigate | **fixed** — stale-id guard: deleted printer → honest snackbar, no navigation, no dead details screen (alerts_screen.dart:41) | s1_screens_test: "jump action on a deleted printer shows honest feedback and never navigates" |
| alerts | cards without navigation target | no chip rendered (never fake) | yes (pre-existing) | visual |
| help_support | Replay tour button | setUiPrefs(hasSeenOnboarding:false) via app.dart | yes (wired by caller) | manual — full channel round trip |
| help_support | FAQ accordion ×8 | expand/collapse arb answer | yes (pre-existing) | visual (ExpansionTile) |
| help_support / about | quick links ×5 | setSection jumps | yes (pre-existing) | visual (trivial) |
| about | version footer | real bridge version or honest "unknown" | yes (pre-existing) | visual |
| web service | refresh IconButton | getWebServiceState, disable while in flight | **fixed** — 20s budget + flag reset on ALL paths; failure lands in the critical banner (web_service_screen.dart:51) | s1_screens_test: "refresh button stuck on a hung channel call resets after the 20s budget" |
| web service | start/stop PremiumButton | setWebServiceEnabled(!running) with double-tap guard (_busy) | **fixed** — 20s budget + try/catch so `_busy` can never stick; honest banner+snackbar (web_service_screen.dart:77) | s1_screens_test: existing toggle test + new "toggle button stuck on a hung start call resets after the 20s budget" |
| web service | copy URL tile | Clipboard + snackbar | yes (pre-existing) | manual — clipboard on device |
| discovery | Start scan PremiumButton | startDiscovery; disabled while scanning | **fixed** — pre-rebuild double-tap guard (_startInFlight) + 20s budget with honest timeout snack (discovery_screen.dart:79) | printers_cluster_test: "double-tapping Start fires exactly one startDiscovery call" |
| discovery | Stop scan OutlinedButton | stopDiscovery; spinner + disabled while in flight | **fixed** — try/catch/finally resets `_stopInFlight` on every path + 20s budget (discovery_screen.dart:105) | printers_cluster_test: "stop button stuck on a hung stopDiscovery call resets after the 20s budget" |
| discovery | Open results / counters / stage tracker / timeline | passive truth-only rendering | yes (pre-existing) | printers_cluster_test: stage tracker group (3 tests) |
| discovery results | Refresh search glass action | startDiscovery | **fixed** — double-tap guard + 20s budget; disabled while starting (discovery_results_screen.dart:70) | same double-tap idiom as discovery screen (guarded call site) |
| discovery results | Continue (hero gradient) | setSection(printSetup) only when preview.hasSource && printer selected | yes (pre-existing guard) | visual — disabled state visible with no file/printer |
| discovery results | search field / status+facet pills / sort dropdown | debounced filter, real predicates | yes (pre-existing) | printers_cluster_test: favorites/default filter tests |
| discovery results | card tap / overflow menu (favorite, default, rescan, test page, delete) | selectPrinter; real V2 bridge mutators with honest feedback + confirm on delete | yes (pre-existing; PrinterCardActions) | printers_cluster_test: "menu actions hit toggleFavorite / setDefaultPrinter / …", delete confirm test |
| discovery results | empty-state retry | startDiscovery | **fixed** — same guard+budget as Refresh search | code path identical to Refresh search |
| discovery results | printers list | build only visible cards | **fixed** — ListView.builder index-mapped (lazy) + glass action button blur removed + label ellipsis (discovery_results_screen.dart:244, :508) | printers_cluster_test suite green (tall-viewport rendering unchanged) |
| saved printers | search field / section pills with counts / sort | debounced query, honest counts, sort | yes (pre-existing) | printers_cluster_test: "sections show honest counts and switch correctly" |
| saved printers | card tap / overflow menu | selectPrinter; shared real-bridge actions | yes (pre-existing) | printers_cluster_test: card menu group |
| saved printers | empty library CTA / empty favorites CTA | Discover navigation / switch to All | yes (pre-existing) | printers_cluster_test: "empty library offers the Discover CTA…" |
| saved printers | printers list | build only visible cards | **fixed** — ListView.builder index-mapped (lazy) (saved_printers_screen.dart:296) | printers_cluster_test suite green |
| manual add | 5 form fields | validators (name/host/protocol/port) before any bridge call | yes (pre-existing) | printers_cluster_test: "invalid form never reaches the bridge" |
| manual add | Test connection button | probeHostAddress with loading state; disables save meanwhile | **fixed** — re-entrancy guard + 20s budget; BOTH buttons restored on timeout, honest message in probe card (manual_add_printer_screen.dart:107) | printers_cluster_test: "probe stuck on a hung channel call resets both buttons after the 20s budget" |
| manual add | Save button | saveManualPrinter → select returned printer → details | **fixed** — 20s budget; `_saving` resets on all paths; timeout lands in the honest save-error banner (manual_add_printer_screen.dart:147) | printers_cluster_test: "save stuck on a hung channel call resets the save button…" + existing probe→save flow tests |
| manual add | probe result card / add-anyway hint | passive honest display (unknown stays unknown) | yes (pre-existing) | printers_cluster_test: "unreachable probe keeps save available" |
| dashboard/alerts | Arabic long-text rows | Expanded+ellipsis everywhere | **fixed** — _SectionHeader title Expanded (dashboard_screen.dart:952); other rows audited, already guarded |

**حدود صادقة (خارج ملفات المجموعة C):**
1. `PrinterCardActions.rescan/printTestPage` busy flags live in `widgets/printer_card.dart` (not cluster C): the card spinner resets after the await, but the underlying `_invokeOp` channel call has no bridge-level timeout — a wedged native call keeps the card busy until the app cycle. The budget belongs in bridge `_invokeOp` (bridge owner) or `printer_card.dart` (widgets owner).
2. `bridge.refreshData()` (the poll tick itself) has no timeout — only the dashboard RefreshIndicator wrapper budgets it; a global budget belongs to the bridge.
3. Real-device checks (manual): RTL gestures, pull-to-refresh feel, clipboard, snackbar legibility, and long Arabic labels at small real widths.

**ملخص إصلاحات المجموعة C:** مسارات عالقة أصلحتها — discovery start/stop (حارس نقر مزدوج + مهلة 20s + إعادة ضبط الحالة على كل المسارات)، web service toggle/refresh (مهلة + try/catch)، manual add probe/save (حارس + مهلة + استعادة الزرين)، alerts stale printer-id guard، dashboard RefreshIndicator budget + عنوان قسم Expanded. أداء/متانة: BackdropFilter أُزيل من زر discovery results، ثلاث قوائم أصارت ListView.builder (lazy)، حارس فيض للنص العربي الطويل. مهل يجب أن تكون في `_invokeOp` بالجسر نفسه (مالك الجسر) — موثقة أعلاه.

---

# سجل الإصلاحات والتحقق النهائي (2026-11-05 مساءً)

## النتائج المقاسة (بيئة الآلة)
| المجموعة | قبل | بعد |
|---|---|---|
| Flutter tests | 156 | **184 ناجحاً** (+6 إنقاذ AI، +8 مسارات عالقة C، +14 D) |
| Kotlin unit tests | 244 | **244 ناجحاً** (بلا تراجع) |
| flutter analyze | 0 أخطاء | **0 أخطاء** (ملاحظتان info قديمتان) |
| Debug APK | 100MB | يُبنى ✓ (3 ABIs) |
| Release APK | غير موقّع (لا يُثبّت) | **موقّع ويُثبَّت ✓** — x86_64 31.8MB / arm64 31.5MB (R8) |
| زمن البناء الكامل | — | 41m50s (R8 + shrinkResources) |

## الإصلاحات المنفذة (مرجع سريع)
1. **AI P0**: تطهير القائمة المنسدلة ضد المعرّفات الميتة/المكررة (كان يُسقط الشاشة كلها) + مهلة 30 ثانية لكل نداء AI مع استعادة الأزرار + تحصين محللات AI VMs. اختبارات: stale-id، تعليق المزود، payload تالف.
2. **أداء Flutter**: الثيم يُبنى مرة واحدة (كان مرتين لكل إشعار)؛ GlassCard بلا BackdropFilter (كان σ=14 في 13+ شاشة)؛ دخول العناصر ≤480ms بدل 1.65s؛ انتقال الأقسام 180ms؛ تجميع إشعارات الجسر (24 موقعاً).
3. **بدء التشغيل**: عمليات runBlocking الثلاث (DataStore + تنظيف DB) نُقلت من الموضوع الرئيسي إلى coroutine خلفي بنفس الترتيب.
4. **مصفوفة التفاعل (70 عنصراً)**: إصلاح 20+ مساراً معلقاً (busy عالق بلا مهلة/finally) عبر الشاشات + انهيار Dropdown ثانٍ في التشخيص + حماية from double-tap + حماية معرّفات محذوفة.
5. **فك ترميز الصور بالحجم المعروض**: PVI canvas + مصغرات المعاينة + بطاقات الطابعات (cacheWidth DPR-aware) — لم يعد يُفك ترميز raster كامل الدقة.
6. **أزرار اللمس**: إزالة BackdropFilter متبقٍ في أزرار نتائج الاكتشاف.
7. **الأيقونة V2.1**: legacy full-bleed بلا هوامش بيضاء؛ adaptive بثلاث طبقات (خلفية تدرج مدمج بحقل ألوان مُشتق من العمل الفني + foreground ريشة داخل Safe Zone 69-71% + monochrome API 33)؛ معاينات الأقنعة الخمسة في docs/icon_previews/؛ تدقيق آلي 0 إخفاقات.

## المتبقّي (يتطلب الهاتف — موثق بصدق)
- القياسات الرقمية على الجهاز (زمن البداية الباردة عبر `am start -W`، FPS عبر `gfxinfo`، الذاكرة عبر `dumpsys meminfo`، Logcat) — **يُرجى توصيل الهاتف بـ USB مع تفعيل تصحيح USB** وسأكمل القياسات قبل/بعد فوراً.
- فحص الأيقونة على Launcher الفعلي + الأشكال المختلفة.
- الرحلة الأساسية E2E على الهاتف.
- ملاحظة توقيع Release: موقّع بمفتاح debug للاختبار فقط — التوزيع العام يتطلب keystore خاص (موثق في app/build.gradle).

---

# نتائج الجلسة الحية على الهاتف (2026-11-06 01:15-02:05)

**الجهاز المرجعي**: Samsung Galaxy A30s (SM-A307FN) — Android 11 (SDK 30)، 720×1560@60fps، 3.75GB RAM، لاسلكياً عبر adb (اقتران ناجح).

## ما اختُبر فعلياً على الجهاز (اللقطات في docs/device_screens/)

| السيناريو | النتيجة |
|---|---|
| تثبيت Release + إطلاق من الأيقونة | ✓ يعمل (phone_01/08) |
| Splash → Onboarding عربي RTL | ✓ (phone_03) — ملاحظة: أيقونة شاشة الإطلاق النظامية قديمة (P3) |
| Dashboard كامل | ✓ حالة فارغة صادقة + إجراءات سريعة + تنقل (phone_04) |
| شاشة الاكتشاف + بدء فحص حقيقي | ✓ scanning/إيقاف/اكتمال + عدادات (phone_05/06/d03/d04) |
| قنوات الاكتشاف في الإعدادات | **✓ الخمس كلها ON بعد إصلاح SettingsStore** (d06) |
| فحص فعلي اكتشف جهازاً عبر Wi-Fi Direct | **✓ الأجهزة المكتشفة (1/1)** (d15) — دليل حي لإصلاح القنوات |
| منتقي النظام + اختيار PDF | ✓ (d08/d11) |
| معاينة صفحات حقيقية عبر PdfRenderer | ✓ مصغرتان + شارات (d11) |
| تحديد الصفحات + ضغط المدى الذكي | ✓ إلغاء صفحة 2 → المدى All→1 + إجمالي 1 (d14) |
| سجل العمليات: فلاتر/بحث/فرز/تصدير | ✓ (phone_14) |
| تنبيهات/مهام فارغة صادقة | ✓ (phone_09) |
| الأيقونة على الـ Launcher الحقيقي | ✓ full-bleed بلا هوامش + شارة إشعار (phone_07) |
| PrintService في إطار الطباعة النظامي | ✓ dumpsys يظهر TolbaPrintPrintService |
| Logcat crash buffer | ✓ صفر أعطال في الجلسة كلها |
| الذاكرة | TOTAL PSS ≈ 122MB (طبيعي لتطبيق Flutter على هذا الصنف) |

## اكتشافات الجلسة أصلحتها فوراً (جاهزة في البناء النهائي)

1. **الخلل الجذري الحقيقي لقنوات الاكتشاف**: SettingsStore.kt:147-151 كان يرجع false عند غياب المفاتيح — أُصلح إلى true (Models.kt وحده لم يكن كافياً). **دليل الإصلاح الحي**: القنوات ON + اكتشاف جهاز فعلي عبر Wi-Fi Direct.
2. طلب الأذونات كان يُنفَّذ من خيط IO → صمت تام؛ نُقل إلى UI thread (runOnUiThread).
3. شاشة AI غير قابلة للوصول على الشاشات الضيقة (اللوحة الثانوية ≥600px فقط) → أُضيفت بلاطة "المساعد الذكي" في الإعدادات.
4. قياس FPS على Release يتطلب profileable → أُضيف للـ manifest.
5. ملاحظات بصرية للتلميع (P3): مستطيل أبيض مقصوص أعلى يمين الشاشات الرئيسية + أيقونة شاشة الإطلاق القديمة.

## قيود الجلسة (بصدق)

- لا طابعات فعلية: مهام الطباعة الحقيقية (IPP/RAW) وصفحة الاختبار المطبوعة لم تُختبر على عتاد — كل ما عداه اختُبر.
- زمن البداية الباردة المقاس (release قبل إصلاح Kotlin البدئي): WaitTime ≈ 6.2s على A30s — القياس النهائي بعد بناء release الكامل مع profileable.
- gfxinfo أرجع صفراً على release قبل إضافة profileable (سلوك النظام).
- اختبار شاشة AI على الجهاز مؤجل للبناء النهائي (البلاطة أُضيفت بعد النسخة المثبتة أثناء الجلسة) — إصلاح الانهيار نفسه مغطى بـ6 اختبارات ويدجت.
