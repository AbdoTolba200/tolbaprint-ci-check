import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/manual_add_printer_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/s1_strings.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';

/// Row 50.85 on the manual add screen: when the connection check cannot run at all, the bridge
/// reports a key and the screen words it in the language on screen. Before this the bridge built an
/// Arabic sentence itself (and put the host's exception inside it), so an English screen showed
/// Arabic and a transport message reached the verdict card.
///
/// Bridge mocking follows the idiom in printers_cluster_test.dart: a mock MethodChannel handler plus
/// a real TolbaBridge. The bridge owns a polling timer, so it is disposed inside the test body.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Widget harness(TolbaBridge bridge) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: ManualAddPrinterScreen(bridge: bridge, setSection: (_) {}),
        ),
      );

  Future<void> fillForm(WidgetTester tester) async {
    await tester.enterText(find.widgetWithText(TextFormField, 'الاسم الودي'), 'Copy Room HP');
    await tester.enterText(find.widgetWithText(TextFormField, 'IP أو Hostname'), '192.168.1.77');
    await tester.enterText(find.widgetWithText(TextFormField, 'البروتوكول'), 'IPP');
    await tester.enterText(find.widgetWithText(TextFormField, 'المنفذ'), '9100');
    await tester.pump();
  }

  testWidgets(
      'a probe the host build cannot run is worded here, in the language on screen',
      (tester) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'probeHostAddress') {
        // A host build that predates the probe method answers exactly like this.
        throw MissingPluginException();
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();
    await fillForm(tester);

    final testConnection = find.text('اختبار الاتصال');
    await tester.ensureVisible(testConnection);
    await tester.pumpAndSettle();
    await tester.tap(testConnection);
    await tester.pumpAndSettle();

    // The card words the bridge's key in Arabic, and the exception is nowhere on screen.
    const wording = 'فحص الاتصال اليدوي غير متاح في نسخة التطبيق المثبت حالياً.';
    final card = find.byType(ProbeResultCard);
    expect(card, findsOneWidget);
    expect(find.descendant(of: card, matching: find.text(wording)), findsOneWidget);
    final snack = tester.widget<Text>(
      find.descendant(of: find.byType(SnackBar), matching: find.byType(Text)).first,
    );
    expect(snack.data, wording);
    expect(snack.data, contains('غير متاح'));
    expect(snack.textDirection, TextDirection.rtl);
    expect(find.textContaining('MissingPluginException'), findsNothing);

    // The same key carries English, so an English screen is not left holding an Arabic sentence.
    expect(s1('en', 'probeUnavailableInBuild'),
        'Checking a connection by hand is not available in the installed app build.');
    expect(s1('ar', 'probeFailed').isNotEmpty, isTrue);
    expect(s1('en', 'probeFailed').isNotEmpty, isTrue);

    bridge.dispose();
  });

  // ---- 51.78: the third answer has its own sentence, and it is not the refusal sentence ----

  /// The engine can answer "I never asked" - nothing answered, or the phone could not send. That
  /// reply carries `reachable: null` and, when it can, a reason. Before this the card drew it as a
  /// refusal: the warning colour and the sentence that says the device did not respond. Both were
  /// the screen asserting something the app had not learned.
  testWidgets('an unknown answer is worded as "could not ask", never as a refusal',
      (tester) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'probeHostAddress') {
        // A real reply from the engine for a probe it never sent: no answer, no reason.
        return <String, dynamic>{
          'ok': true,
          'host': '192.168.1.77',
          'reachable': null,
          'portOpen': false,
        };
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();
    await fillForm(tester);

    final testConnection = find.text('اختبار الاتصال');
    await tester.ensureVisible(testConnection);
    await tester.pumpAndSettle();
    await tester.tap(testConnection);
    await tester.pumpAndSettle();

    const couldNotAsk =
        'لم يستطع التطبيق إجراء الفحص، فلم يُسأل الجهاز. تأكد من أن الهاتف على شبكة الطابعة.';
    const refused = 'لم يستجب الجهاز للفحص — تأكد من العنوان والمنفذ.';

    final card = find.byType(ProbeResultCard);
    expect(card, findsOneWidget);
    expect(
      find.descendant(of: card, matching: find.text(couldNotAsk)),
      findsOneWidget,
      reason: 'an unknown answer gets the sentence that says the app could not ask',
    );
    expect(
      find.descendant(of: card, matching: find.text(refused)),
      findsNothing,
      reason: 'the refusal sentence claims the device did not respond, which is not what happened',
    );
    // The icon is the same claim in one glyph, and it does not move when the palette does: the help
    // icon means "we do not know", the cancel icon means "it said no".
    expect(
      find.descendant(of: card, matching: find.byIcon(Icons.help_outline_rounded)),
      findsOneWidget,
      reason: 'an unknown answer wears the help icon',
    );
    expect(
      find.descendant(of: card, matching: find.byIcon(Icons.cancel_outlined)),
      findsNothing,
      reason: 'an unknown answer must not wear the refusal icon',
    );

    bridge.dispose();
  });

  /// The other half of the icon claim: a host that answered and refused keeps the definite
  /// negative. Without this, moving the help icon to "unknown" could have left the refusal wearing
  /// it too, and the two would look the same again.
  testWidgets('a refusal wears the refusal icon, not the help icon', (tester) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'probeHostAddress') {
        // The host answered and nothing is listening: a fact about the host, not about the app.
        return <String, dynamic>{
          'ok': true,
          'host': '192.168.1.77',
          'reachable': false,
          'portOpen': false,
        };
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();
    await fillForm(tester);

    final testConnection = find.text('اختبار الاتصال');
    await tester.ensureVisible(testConnection);
    await tester.pumpAndSettle();
    await tester.tap(testConnection);
    await tester.pumpAndSettle();

    final card = find.byType(ProbeResultCard);
    expect(
      find.descendant(of: card, matching: find.byIcon(Icons.cancel_outlined)),
      findsOneWidget,
      reason: 'a refusal is a definite negative and wears the cancel icon',
    );
    expect(
      find.descendant(of: card, matching: find.byIcon(Icons.help_outline_rounded)),
      findsNothing,
      reason: 'the help icon now means "we do not know", which is not what a refusal says',
    );

    bridge.dispose();
  });

  /// 51.49: a port that produced no answer is named, with the state the engine gave it, in the
  /// language on screen. The phone-side failure gets its own fragment: telling someone their printer
  /// refused when their phone could not send is the defect the row exists to remove.
  testWidgets('a port the phone could not send to is named, and not as a refusal', (tester) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'probeHostAddress') {
        return <String, dynamic>{
          'ok': true,
          'host': '192.168.1.77',
          'reachable': null,
          'portFailures': <Map<String, dynamic>>[
            <String, dynamic>{'port': 8080, 'state': 'couldNotSend'},
            <String, dynamic>{'port': 9100, 'state': 'refused'},
          ],
        };
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();
    await fillForm(tester);

    final testConnection = find.text('اختبار الاتصال');
    await tester.ensureVisible(testConnection);
    await tester.pumpAndSettle();
    await tester.tap(testConnection);
    await tester.pumpAndSettle();

    final card = find.byType(ProbeResultCard);
    expect(
      find.descendant(of: card, matching: find.text(isolateBidiRuns('8080: لم يستطع الهاتف الإرسال'))),
      findsOneWidget,
      reason: 'the phone-side failure is named as the phone\'s, for that port',
    );
    expect(
      find.descendant(of: card, matching: find.text(isolateBidiRuns('9100: رفض الجهاز الاتصال'))),
      findsOneWidget,
      reason: 'a refused port is named as a refusal, for that port',
    );

    bridge.dispose();
  });

  testWidgets('when the engine names the reason, the card prints the engine\'s sentence',
      (tester) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    const hostReason = 'لا يمكن الإرسال: لا يملك الهاتف عنواناً على هذه الشبكة.';
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'probeHostAddress') {
        return <String, dynamic>{
          'ok': true,
          'host': '192.168.1.77',
          'reachable': null,
          'reachableReason': hostReason,
          'portOpen': false,
        };
      }
      return null;
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();

    await tester.pumpWidget(harness(bridge));
    await tester.pumpAndSettle();
    await fillForm(tester);

    final testConnection = find.text('اختبار الاتصال');
    await tester.ensureVisible(testConnection);
    await tester.pumpAndSettle();
    await tester.tap(testConnection);
    await tester.pumpAndSettle();

    final card = find.byType(ProbeResultCard);
    expect(
      find.descendant(of: card, matching: find.text(hostReason)),
      findsOneWidget,
      reason: 'the host said which unknown it was, so its sentence wins over the generic one',
    );
    expect(
      find.descendant(
        of: card,
        matching: find.text(
          'لم يستطع التطبيق إجراء الفحص، فلم يُسأل الجهاز. تأكد من أن الهاتف على شبكة الطابعة.',
        ),
      ),
      findsNothing,
    );

    bridge.dispose();
  });
}
