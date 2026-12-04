import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart' show AppSection;
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/last_document.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_source_screen.dart';

/// Spec 50.2: reuse the last document in one tap. The host answers; the app
/// moves to the preview only on a real source, and says why otherwise.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  late Object? reply;
  var calls = 0;

  setUp(() {
    calls = 0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {'printers': const [], 'jobs': const [], 'settings': const {}};
      }
      if (call.method == 'useLastDocument') {
        calls++;
        if (reply is Exception) throw reply as Exception;
        return reply;
      }
      return null;
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<(TolbaBridge, List<AppSection>)> pump(WidgetTester t) async {
    t.view.physicalSize = const Size(800, 3200);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = TolbaBridge();
    await b.bootstrap();
    final went = <AppSection>[];
    await t.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: PrintSourceScreen(bridge: b, setSection: went.add)),
    ));
    await t.pumpAndSettle();
    return (b, went);
  }

  Future<void> tapLast(WidgetTester t) async {
    final f = find.byKey(const Key('source-use-last-document'));
    await t.ensureVisible(f);
    await t.tap(f);
    await t.pumpAndSettle();
  }

  testWidgets('a real source goes to the preview in one tap', (t) async {
    reply = {'ok': true, 'hasSource': true, 'fileName': 'old.pdf'};
    final (b, went) = await pump(t);
    await tapLast(t);
    expect(calls, 1);
    expect(b.preview.hasSource, isTrue);
    expect(b.preview.fileName, 'old.pdf');
    expect(went, [AppSection.preview]);
    b.dispose();
  });

  for (final c in const {
    'LAST_DOCUMENT_NONE': 'لا يوجد مستند سابق بعد. اختر مستندًا.',
    'LAST_DOCUMENT_MISSING': 'آخر مستند لم يعد موجودًا على الجهاز. اختر مستندًا.',
    'LAST_DOCUMENT_NOT_SERVABLE': 'تعذّر فتح آخر مستند. اختر مستندًا.',
  }.entries) {
    testWidgets('${c.key}: says why and stays here', (t) async {
      reply = {'ok': false, 'code': c.key};
      final (b, went) = await pump(t);
      await tapLast(t);
      expect(find.text(c.value), findsOneWidget);
      expect(went, isEmpty);
      expect(b.preview.hasSource, isFalse);
      b.dispose();
    });
  }

  testWidgets('ok without a source, an empty reply and an error are failures', (t) async {
    final (b, went) = await pump(t);
    for (final r in <Object?>[
      {'ok': true, 'hasSource': false},
      null,
      PlatformException(code: 'X'),
    ]) {
      reply = r;
      await tapLast(t);
      expect(find.text('تعذّر استخدام آخر مستند. اختر مستندًا.'), findsOneWidget);
      ScaffoldMessenger.of(t.element(find.byType(PrintSourceScreen))).clearSnackBars();
      await t.pumpAndSettle();
    }
    expect(went, isEmpty);
    b.dispose();
  });

  test('code mapping', () {
    expect(lastDocumentFailure('LAST_DOCUMENT_NONE'), LastDocumentFailure.none);
    expect(lastDocumentFailure('x'), LastDocumentFailure.unknown);
  });
}
