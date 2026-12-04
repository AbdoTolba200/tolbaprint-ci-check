import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/shared_file_intake.dart';

/// 50.3 failure path: a shared file is offered, a failed open shows the host's message with Retry and Dismiss,
/// Retry asks the host again, Dismiss drops the file. Written against a mocked host channel, not run on device.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  Map<String, dynamic> pending({int count = 1, String label = 'PDF document', String note = ''}) => {
        'hasFile': true,
        'count': count,
        'fileName': 'invoice.pdf',
        'mimeType': 'application/pdf',
        'sizeBytes': 2048,
        'verdict': 'ok',
        'label': label,
        'note': note,
        'opensFirstOnly': count > 1,
      };

  Future<(TolbaBridge, List<String>)> pump(
    WidgetTester t,
    String lang, {
    required Object? Function(int attempt) onConfirm,
    Map<String, dynamic>? file,
    VoidCallback? onOpened,
  }) async {
    t.view.physicalSize = const Size(320, 640);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final calls = <String>[];
    var attempts = 0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async {
      calls.add(c.method);
      if (c.method == 'getBootstrap') return {'printers': const [], 'jobs': const [], 'settings': const {}};
      if (c.method == 'takePendingSharedFile') return calls.where((m) => m == 'dismissSharedFile').isEmpty ? (file ?? pending()) : {'hasFile': false};
      if (c.method == 'confirmSharedFile') return onConfirm(++attempts);
      return null;
    });
    addTearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));
    final b = TolbaBridge();
    await b.bootstrap();
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: SharedFileIntake(bridge: b, onOpened: onOpened, child: const Text('home'))),
    ));
    b.sharedFileDoorbell.value++;
    await t.pumpAndSettle();
    return (b, calls);
  }

  Future<void> done(WidgetTester t, TolbaBridge b) async {
    await t.pumpWidget(const SizedBox());
    b.dispose();
  }

  for (final lang in ['en', 'ar']) {
    testWidgets('SharedFileIsOfferedWithItsNameAndTheHostsLabel_$lang', (t) async {
      final (b, _) = await pump(t, lang, onConfirm: (_) => {'hasSource': true}, file: pending(note: 'Scanned copy'));
      final l = AppLocalizations.of(t.element(find.byKey(const Key('shared-intake-dialog'))));
      expect(find.text(l.sharedIntakeTitle), findsOneWidget);
      expect(find.byKey(const Key('shared-intake-name')), findsOneWidget);
      expect(find.text('invoice.pdf'), findsOneWidget);
      expect(find.text('PDF document'), findsOneWidget);
      expect(find.text('Scanned copy'), findsOneWidget);
      expect(find.byKey(const Key('shared-intake-first-only')), findsNothing);
      expect(find.byKey(const Key('shared-intake-error')), findsNothing);
      expect(t.takeException(), isNull);
      await done(t, b);
    });

    testWidgets('AFailedOpenShowsTheHostMessageWithRetryAndDismissThenRetrySucceeds_$lang', (t) async {
      var opened = 0;
      final (b, calls) = await pump(
        t,
        lang,
        onOpened: () => opened++,
        onConfirm: (attempt) {
          if (attempt == 1) throw PlatformException(code: 'OPEN_FAILED', message: 'The file is no longer readable');
          return {'hasSource': true, 'fileName': 'invoice.pdf'};
        },
      );
      final l = AppLocalizations.of(t.element(find.byKey(const Key('shared-intake-dialog'))));
      await t.tap(find.byKey(const Key('shared-intake-open')));
      await t.pumpAndSettle();
      // The host's own words, with both ways out; the dialog stays up and nothing counts as opened.
      expect(find.text('The file is no longer readable'), findsOneWidget);
      expect(find.byKey(const Key('shared-intake-dismiss')), findsOneWidget);
      expect(find.descendant(of: find.byKey(const Key('shared-intake-open')), matching: find.text(l.retryAction)), findsOneWidget);
      expect(opened, 0);
      // Retry asks the host again.
      await t.tap(find.byKey(const Key('shared-intake-open')));
      await t.pumpAndSettle();
      expect(calls.where((m) => m == 'confirmSharedFile').length, 2);
      expect(find.byKey(const Key('shared-intake-dialog')), findsNothing);
      expect(opened, 1);
      expect(t.takeException(), isNull);
      await done(t, b);
    });

    testWidgets('AFailureWithNoHostMessageSaysSoPlainly_$lang', (t) async {
      final (b, _) = await pump(t, lang, onConfirm: (_) => {'hasSource': false});
      final l = AppLocalizations.of(t.element(find.byKey(const Key('shared-intake-dialog'))));
      await t.tap(find.byKey(const Key('shared-intake-open')));
      await t.pumpAndSettle();
      expect(find.text(l.sharedIntakeFailed), findsOneWidget);
      expect(t.takeException(), isNull);
      await done(t, b);
    });

    testWidgets('DismissDropsThePendingFileAndNeverOpensIt_$lang', (t) async {
      var opened = 0;
      final (b, calls) = await pump(t, lang, onOpened: () => opened++, onConfirm: (_) => throw PlatformException(code: 'X', message: 'nope'));
      await t.tap(find.byKey(const Key('shared-intake-open')));
      await t.pumpAndSettle();
      await t.tap(find.byKey(const Key('shared-intake-dismiss')));
      await t.pumpAndSettle();
      expect(calls.where((m) => m == 'dismissSharedFile').length, 1);
      expect(find.byKey(const Key('shared-intake-dialog')), findsNothing);
      expect(opened, 0);
      expect(t.takeException(), isNull);
      await done(t, b);
    });

    testWidgets('SeveralSharedFilesSaysOnlyTheFirstOpens_$lang', (t) async {
      final (b, _) = await pump(t, lang, onConfirm: (_) => {'hasSource': true}, file: pending(count: 3));
      final l = AppLocalizations.of(t.element(find.byKey(const Key('shared-intake-dialog'))));
      expect(find.text(l.sharedIntakeFirstOnly(3)), findsOneWidget);
      expect(t.takeException(), isNull);
      await done(t, b);
    });
  }

  testWidgets('NoPendingFileShowsNothing', (t) async {
    t.view.physicalSize = const Size(320, 640);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async {
      if (c.method == 'getBootstrap') return {'printers': const [], 'jobs': const [], 'settings': const {}};
      if (c.method == 'takePendingSharedFile') return {'hasFile': false};
      return null;
    });
    addTearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));
    final b = TolbaBridge();
    await b.bootstrap();
    await t.pumpWidget(MaterialApp(
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(body: SharedFileIntake(bridge: b, child: const Text('home'))),
    ));
    b.sharedFileDoorbell.value++;
    await t.pumpAndSettle();
    expect(find.byKey(const Key('shared-intake-dialog')), findsNothing);
    expect(find.text('home'), findsOneWidget);
    await done(t, b);
  });
}
