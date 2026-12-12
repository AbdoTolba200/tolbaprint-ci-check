import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/host_message_words.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';

/// The job messages the host writes beside a key (core/JobMessageKeys.kt), worded where they are drawn.
///
/// The host composes these sentences in Arabic, so an English screen used to show Arabic - and the one the host writes
/// only in Arabic (`job.acceptedWithoutHandle`) is the mirror case the key exists for. Three cases and no fourth: a key
/// this build knows is worded; a key it does not know keeps the host's sentence exactly as sent; a row with no key
/// keeps it too. No key is ever derived from a sentence.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const MethodChannel _events = MethodChannel('com.mtolba.printerhubpro/events');

const Map<String, String> _hostSentence = {
  'job.jobGoneFromQueue': 'أفاد استعلام IPP أن الطابعة لم تعد تحتفظ بالمهمة (job-id=77)؛ اعتُبرت مكتملة.',
  'job.trackingStopped': 'توقفت المتابعة الفعلية عبر IPP بعد فشل متكرر في الوصول للطابعة؛ تُعرض آخر حالة تم تأكيدها.',
  'job.completionUnconfirmed': 'لا يمكن تأكيد اكتمال المهمة تلقائيًا لهذا البروتوكول؛ تحقق من الطابعة.',
  'job.pagesFiltered': 'تم تجهيز المستند بالصفحات المحددة فقط (ترشيح محلي).',
  'job.acceptedOverIpp': 'قبلت الطابعة المهمة عبر IPP (job-id=88) وجارٍ التحقق من حالتها فعليًا.',
  'job.acceptedWithoutHandle': 'قبلت الطابعة المهمة عبر IPP دون إرجاع job-id، لذا لا يمكن التحقق التلقائي.',
  'job.handedToTransport': 'Prepared file sent (تأكيد التسليم عبر المسار فقط؛ بروتوكول RAW لا يوفر إشارة اكتمال).',
};

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUp(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_events, (call) async => null);
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  test('every job key is worded in both languages and leaves no placeholder', () {
    const params = {
      'job.jobGoneFromQueue': {'jobId': '77'},
      'job.acceptedOverIpp': {'jobId': '88'},
      'job.handedToTransport': {'carrier': 'RAW'},
    };
    for (final key in _hostSentence.keys) {
      final en = hostMessageTextWith('en', key, params[key] ?? const {}, _hostSentence[key]!);
      final ar = hostMessageTextWith('ar', key, params[key] ?? const {}, _hostSentence[key]!);
      expect(en.trim(), isNotEmpty, reason: key);
      expect(ar.trim(), isNotEmpty, reason: key);
      expect(en, isNot(ar), reason: '$key must read in English on an English screen');
      expect(en.contains('{'), isFalse, reason: '$key left a placeholder in English');
      expect(ar.contains('{'), isFalse, reason: '$key left a placeholder in Arabic');
    }
    // The carrier is the host's neutral token, named as it was sent and never turned into a phrase.
    final transport = hostMessageTextWith(
        'en', 'job.handedToTransport', const {'carrier': 'Bluetooth'}, _hostSentence['job.handedToTransport']!);
    expect(transport, contains('Bluetooth'));
  });

  test('the transport line keeps the caveat that it is not a print confirmation', () {
    final en = hostMessageTextWith(
        'en', 'job.handedToTransport', const {'carrier': 'RAW'}, _hostSentence['job.handedToTransport']!);
    expect(en, contains('no completion signal'));
    expect(en, contains('transport only'));
  });

  test('a key this build does not know keeps the host sentence', () {
    const hostText = 'جملة كتبها المضيف ولم يعرفها هذا البناء.';
    expect(hostMessageTextWith('en', 'job.someFutureThing', const {}, hostText), hostText);
    // And it is not answered with the nearest key this build does know.
    expect(hostMessageTextWith('en', 'job.someFutureThing', const {}, hostText),
        isNot(hostMessageTextWith('en', 'job.completionUnconfirmed', const {}, hostText)));
  });

  test('a row with no key keeps the host sentence', () {
    const hostText = 'تم إرسال الملف إلى الطابعة.';
    expect(hostMessageTextWith('en', '', const {}, hostText), hostText);
  });

  test('a keyed line whose value the row did not carry keeps the host sentence', () {
    const hostText = 'أفاد استعلام IPP أن الطابعة لم تعد تحتفظ بالمهمة (job-id=77).';
    final en = hostMessageTextWith('en', 'job.jobGoneFromQueue', const {}, hostText);
    expect(en, hostText, reason: 'a line with a {jobId} left in it is a template, not a sentence');
  });

  Map<String, dynamic> job(String id, String status, String key, String sentence) => <String, dynamic>{
        'id': id,
        'traceId': 't-$id',
        'documentName': 'report.pdf',
        'printerName': 'Office LaserJet',
        'status': status,
        'protocol': 'RAW',
        'createdAtText': '16:20',
        'fileType': 'pdf',
        'pagesPrinted': 1,
        'totalPages': 3,
        'explanation': sentence,
        'messageKey': key,
        'messageParams': key == 'job.handedToTransport' ? '{"carrier":"RAW"}' : '',
        'failureReason': '',
        'canRetry': false,
        'canCancel': false,
      };

  Future<TolbaBridge> boot(List<Map<String, dynamic>> jobs) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      switch (call.method) {
        case 'getBootstrap':
          return <String, dynamic>{'printers': const [], 'jobs': jobs, 'settings': const <String, dynamic>{}};
        default:
          return null;
      }
    });
    final b = TolbaBridge();
    await b.bootstrap();
    return b;
  }

  testWidgets('history: a keyed line follows the screen language, an unkeyed one keeps the host sentence',
      (t) async {
    t.view.physicalSize = const Size(800, 2600);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = await boot([
      job('k1', 'completed', 'job.pagesFiltered', _hostSentence['job.pagesFiltered']!),
      job('k2', 'failed', '', 'جملة من المضيف بلا مفتاح.'),
    ]);
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: JobHistoryScreen(bridge: b, setSection: (_) {})),
    ));
    await t.pumpAndSettle();

    // The keyed row reads in English; the host's Arabic sentence is not on screen for it.
    expect(find.textContaining('only the pages you chose'), findsOneWidget);
    expect(find.text(_hostSentence['job.pagesFiltered']!), findsNothing);
    // The unkeyed row keeps exactly what the host said.
    expect(find.text('جملة من المضيف بلا مفتاح.'), findsOneWidget);
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('live job: the in-progress line is worded and keeps the caveat', (t) async {
    t.view.physicalSize = const Size(800, 2600);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = await boot([
      job('l1', 'printing', 'job.handedToTransport', _hostSentence['job.handedToTransport']!),
    ]);
    b.selectJob('l1');
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: LiveJobScreen(bridge: b, setSection: (_) {})),
    ));
    await t.pumpAndSettle();

    expect(find.textContaining('no completion signal'), findsOneWidget);
    expect(find.textContaining('RAW'), findsOneWidget);
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('an uncertain job keeps its class sentence even when a key rides beside it', (t) async {
    // 0137/0138 merged the uncertain class ahead of the keyed table: a job that may have printed must keep saying so in
    // the reader's language, whatever else the host wrote on the same row.
    t.view.physicalSize = const Size(800, 2600);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = await boot([
      job('u1', 'unknown', 'job.pagesFiltered', _hostSentence['job.pagesFiltered']!),
    ]);
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: JobHistoryScreen(bridge: b, setSection: (_) {})),
    ));
    await t.pumpAndSettle();
    expect(find.text('The send outcome is unconfirmed; the pages may have printed.'), findsOneWidget);
    expect(find.textContaining('only the pages you chose'), findsNothing,
        reason: 'the class outranks a key on the same row');
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('history, Arabic: the keyed line is Arabic and the unkeyed one keeps the host sentence', (t) async {
    t.view.physicalSize = const Size(800, 2600);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = await boot([
      job('k1', 'completed', 'job.pagesFiltered', _hostSentence['job.pagesFiltered']!),
      job('k2', 'failed', '', 'جملة من المضيف بلا مفتاح.'),
    ]);
    await t.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: JobHistoryScreen(bridge: b, setSection: (_) {})),
    ));
    await t.pumpAndSettle();
    // The keyed row draws the table's Arabic sentence, which is the host's own words for that key.
    expect(find.textContaining('تم تجهيز المستند بالصفحات المحددة فقط'), findsOneWidget);
    // The unkeyed row keeps exactly what the host said, in the same language.
    expect(find.text('جملة من المضيف بلا مفتاح.'), findsOneWidget);
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });

  testWidgets('live, Arabic: the in-progress line is Arabic and keeps the caveat', (t) async {
    t.view.physicalSize = const Size(800, 2600);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = await boot([
      job('l1', 'printing', 'job.handedToTransport', _hostSentence['job.handedToTransport']!),
    ]);
    b.selectJob('l1');
    await t.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: LiveJobScreen(bridge: b, setSection: (_) {})),
    ));
    await t.pumpAndSettle();
    expect(find.textContaining('تأكيد التسليم عبر المسار فقط'), findsOneWidget);
    expect(find.textContaining('لا يوفر إشارة اكتمال من الطابعة'), findsOneWidget);
    expect(find.textContaining('RAW'), findsOneWidget, reason: 'the carrier stays the neutral token');
    await t.pumpWidget(const SizedBox());
    b.dispose();
  });
}
