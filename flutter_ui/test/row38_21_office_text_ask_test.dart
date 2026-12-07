import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';

/// Spec 38.21, the screen half: the office text-route ask on the confirm step.
///
/// The engine's route for an Office file the printer did not promise is TEXT: the
/// send prints the extracted text, not the file. The screen must say so and ask,
/// and Print must stay off until the question is answered. A decline sends nothing.
///
/// The mutation this file is written against is deleting the new clause from the
/// `canSubmitNow` expression in `_PrintConfirmScreenState.build`. The first test
/// then finds Print enabled with no answer, which is the defect the row removes;
/// the second finds a decline that never had to hold Print back.
const MethodChannel _channel =
    MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

/// The engine's own sentence for a text route (OfficePrintPlan.TEXT_NOTE). The
/// screen prints it verbatim, so the two cannot disagree about what is lost.
const String _engineTextNote =
    'الطابعة لم تعلن أنها تقبل هذا النوع، فاستخرجنا النص وطبعناه؛ التنسيق والجداول والصور والألوان لا تُطبع.';

const String _statementEn = 'This file will print as text only.';
const String _bodyEn =
    'Formatting, tables, images and colour are not printed. If no text can be extracted from the file, the job is refused and nothing prints.';
const String _printAnswerEn = 'Print the text';
const String _otherFileAnswerEn = 'Choose another file';
const String _hintEn = 'Answer above to continue.';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  // The engine's route for the file on screen, changed between pumps.
  var route = 'TEXT';
  // The host's own answer to "does this still need the user's yes". Null is the
  // host that does not say, which is what the screen has to fall back on.
  bool? needsApproval;
  // The document the pick answers with: a different name is a different file.
  var fileName = 'report.docx';
  // Every submit the screen sent, and the arguments the last one carried.
  var submits = 0;
  var lastSubmit = <String, dynamic>{};
  AppSection? wentTo;

  setUp(() {
    route = 'TEXT';
    needsApproval = null;
    fileName = 'report.docx';
    submits = 0;
    lastSubmit = <String, dynamic>{};
    wentTo = null;
  });

  /// The screen is one long list and Print is its last child, so the default
  /// 800x600 test window never builds it. print_confirm_hold_test uses the same
  /// window for the same screen; the ask adds one card, so this is taller.
  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  Map<String, dynamic> previewState() => <String, dynamic>{
        'hasSource': true,
        'previewKind': 'office',
        'fileName': fileName,
        'mimeType':
            'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
        'sizeBytes': 2048,
        'pageSelectionSupported': false,
        'totalPages': 3,
        'selectedPages': <int>[],
        'pageRange': 'All',
        'canSubmit': true,
        'previewAvailable': true,
        'userMessage': '',
        'technicalMessage': '',
      };

  Future<TolbaBridge> pumpScreen(WidgetTester tester, {String locale = 'en'}) async {
    useTallViewport(tester);
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    // The handler is per test: drop it so a later test cannot inherit it.
    addTearDown(() =>
        tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_channel, null));
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      switch (call.method) {
        case 'getPrinters':
          return <dynamic>[
            <String, dynamic>{
              'id': 'p1',
              'displayName': 'Office HP',
              'vendor': 'HP',
              'model': 'M404',
              'family': 'laser',
              'imageUrl': '',
              'imageAssetKey': 'generic',
              'onlineState': 'online',
              'readinessState': 'ready',
              'confidenceLabel': '',
              'confidenceScore': 1.0,
              'connectionKind': 'lan',
              'primaryProtocol': 'IPP',
              'ipAddress': '10.0.0.5',
              'lastSeenText': '',
              'hasConsumables': false,
              'hasTrayData': false,
              'hasLiveStatus': false,
              'catalogMatchType': 'generic_fallback',
              'catalogMatchConfidence': 0.0,
              'catalogDisplayLabel': 'Printer',
              'visualRepresentative': false,
            }
          ];
        case 'getJobs':
          return <dynamic>[];
        case 'getDiscoveryState':
          return <String, dynamic>{'phase': 'idle'};
        case 'pickPrintSource':
          return previewState();
        case 'getPrintSetupState':
          return <String, dynamic>{
            'fileName': fileName,
            'mimeType':
                'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
            'pageCount': 3,
            'pageRange': 'All',
            'canSubmit': true,
            'defaults': <String, dynamic>{},
          };
        // The engine's route for the file on screen: the one fact this screen
        // cannot derive, and the reason the ask appears at all.
        case 'officeRouteNote':
          return <String, dynamic>{
            'ok': true,
            'note': route == 'TEXT' ? _engineTextNote : '',
            'route': route,
            // Absent when the host does not say, which is a real host answer: the
            // recorded-outcome path and an older host both leave it out.
            if (needsApproval != null) 'needsUserApproval': needsApproval,
          };
        case 'submitPrintPlan':
          submits++;
          lastSubmit = Map<String, dynamic>.from(call.arguments as Map);
          return <String, dynamic>{
            'submitted': true,
            'job': <String, dynamic>{'id': 'J1'},
          };
        case 'getEngineFlags':
          return <String, dynamic>{'ok': true, 'flags': <String, dynamic>{}};
        case 'takeDroppedUndoHolds':
          return <dynamic>[];
        default:
          // Anything else behaves like an older host: the bridge treats it as
          // unavailable and the screen shows nothing extra.
          throw MissingPluginException('no mock for ${call.method}');
      }
    });
    await bridge.refreshData();
    bridge.selectPrinter('p1');
    await bridge.pickPrintSource();
    // The screen reads the route from the bridge, so it has to be there before the
    // first build: the pick's own refresh is fire-and-forget.
    await bridge.refreshOfficeNote(bridge.preview.fileName);
    expect(bridge.officeRoute, route, reason: 'the test needs the engine route');
    await tester.pumpWidget(MaterialApp(
      locale: Locale(locale),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      // The screen is a body, and the app shell always puts it inside a Scaffold.
      home: Scaffold(
        // The shell rebuilds the screen when the bridge changes; the test does the
        // same, so a route or a document that arrives after the first build still
        // reaches the screen.
        body: AnimatedBuilder(
          animation: bridge,
          builder: (_, __) =>
              PrintConfirmScreen(bridge: bridge, setSection: (section) => wentTo = section),
        ),
      ),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    return bridge;
  }

  FilledButton printButton(WidgetTester tester) =>
      tester.widget<FilledButton>(find.byKey(const Key('confirm-submit')));

  /// A Text's line, whether it is plain or rich: reading `data` alone would return
  /// null for a rich one.
  String textOf(WidgetTester tester, String key) {
    final text = tester.widget<Text>(find.byKey(ValueKey(key)));
    return text.data ?? text.textSpan?.toPlainText() ?? '';
  }

  testWidgets('38.21: a text route with no answer keeps Print off, and the answer turns it on',
      (tester) async {
    await pumpScreen(tester);

    expect(find.byKey(const ValueKey('office-text-ask')), findsOneWidget);
    expect(textOf(tester, 'office-text-engine-note'), _engineTextNote,
        reason: 'the engine note is printed verbatim, not paraphrased by the screen');
    expect(textOf(tester, 'office-text-statement'), _statementEn);
    expect(textOf(tester, 'office-text-body'), _bodyEn);
    expect(find.text(_printAnswerEn), findsOneWidget);
    expect(find.text(_otherFileAnswerEn), findsOneWidget);
    expect(textOf(tester, 'office-text-hint'), _hintEn);

    expect(printButton(tester).onPressed, isNull,
        reason: 'the question is unanswered: this is the clause the mutation removes');

    await tester.tap(find.byKey(const ValueKey('office-text-print')));
    await tester.pump();

    expect(printButton(tester).onPressed, isNotNull,
        reason: 'an answered text route is a printable job');
    expect(find.byKey(const ValueKey('office-text-hint')), findsNothing,
        reason: 'the hint says why Print is off, so it goes when Print is not off');

    await tester.tap(find.byKey(const Key('confirm-submit')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));

    expect(submits, 1);
    expect(lastSubmit['officeTextApproved'], isTrue,
        reason: 'the answer rides on the submit as an explicit true, never absent');
  });

  testWidgets('38.21: choosing another file answers nothing and sends nothing', (tester) async {
    await pumpScreen(tester);
    expect(printButton(tester).onPressed, isNull);

    await tester.tap(find.byKey(const ValueKey('office-text-choose-another')));
    await tester.pump();

    expect(submits, 0, reason: 'a decline submits nothing at all');
    expect(wentTo, AppSection.printSource,
        reason: 'the other answer takes the user back to the file');
    expect(printButton(tester).onPressed, isNull,
        reason: 'the question is still open, so Print stays off');
    expect(textOf(tester, 'office-text-hint'), _hintEn);
    expect(find.byKey(const ValueKey('office-text-ask')), findsOneWidget);
  });

  testWidgets('38.21: a TEXT route the host already approves asks nothing', (tester) async {
    // The host's own policy (SEND_TEXT, or a printer it trusts for this file) has
    // already decided the text print: the screen says what will be lost and asks
    // nothing, and the submit still carries an explicit true.
    needsApproval = false;
    await pumpScreen(tester);

    expect(find.byKey(const ValueKey('office-text-ask')), findsOneWidget,
        reason: 'the loss is still stated: the file is still printed as its text');
    expect(textOf(tester, 'office-text-statement'), _statementEn);
    expect(find.byKey(const ValueKey('office-text-print')), findsNothing,
        reason: 'the host did not ask, so the screen must not');
    expect(find.byKey(const ValueKey('office-text-choose-another')), findsNothing);
    expect(find.byKey(const ValueKey('office-text-hint')), findsNothing);
    expect(printButton(tester).onPressed, isNotNull,
        reason: 'nothing is being asked, so nothing holds Print back');

    await tester.tap(find.byKey(const Key('confirm-submit')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));

    expect(submits, 1);
    expect(lastSubmit['officeTextApproved'], isTrue,
        reason: 'the host approved the text print; a false here would make the engine refuse it');
  });

  testWidgets('38.21: an explicit needsUserApproval true still asks', (tester) async {
    needsApproval = true;
    await pumpScreen(tester);

    expect(find.byKey(const ValueKey('office-text-print')), findsOneWidget);
    expect(find.byKey(const ValueKey('office-text-hint')), findsOneWidget);
    expect(printButton(tester).onPressed, isNull,
        reason: 'the host asked, so Print waits for the answer');
  });

  testWidgets('38.21: a file that is not on the text route is not asked about', (tester) async {
    route = 'NATIVE';
    await pumpScreen(tester);

    expect(find.byKey(const ValueKey('office-text-ask')), findsNothing);
    expect(find.byKey(const ValueKey('office-text-hint')), findsNothing);
    expect(printButton(tester).onPressed, isNotNull,
        reason: 'no question, so nothing holds Print back');
  });

  testWidgets('38.21: an answer does not carry to another document', (tester) async {
    final bridge = await pumpScreen(tester);
    await tester.tap(find.byKey(const ValueKey('office-text-print')));
    await tester.pump();
    expect(printButton(tester).onPressed, isNotNull);

    // Another file, same printer: the yes was about the first one.
    fileName = 'budget.docx';
    await bridge.pickPrintSource();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));

    expect(printButton(tester).onPressed, isNull,
        reason: 'a yes given for one file must never approve another');
    expect(textOf(tester, 'office-text-hint'), _hintEn);
  });

  testWidgets('38.21: the ask speaks Arabic on the Arabic screen', (tester) async {
    await pumpScreen(tester, locale: 'ar');

    expect(textOf(tester, 'office-text-statement'), 'سيُطبع هذا الملف كنص فقط.');
    expect(textOf(tester, 'office-text-body'),
        'لا تُطبع التنسيقات والجداول والصور والألوان. وإذا لم يُستخرج أي نص من الملف، يُرفض الأمر ولا يُطبع شيء.');
    expect(find.text('طباعة النص'), findsOneWidget);
    expect(find.text('اختيار ملف آخر'), findsOneWidget);
    expect(textOf(tester, 'office-text-hint'), 'أجب على السؤال أعلاه للمتابعة.');
    expect(printButton(tester).onPressed, isNull);
  });
}
