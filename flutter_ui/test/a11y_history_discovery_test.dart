import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/numeral_style.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';

/// Spec 50.76 (screen reader names), history card and discovery screen. This proves the semantics tree, not
/// what TalkBack speaks: the TalkBack and 200% text walk stays a device measure.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  // The bridge's polling timer is stopped in the test body (try/finally, after the screen is unmounted), never in
  // addTearDown: Flutter 3.47.7 (CI) checks for pending timers before addTearDown callbacks run, 3.50.1 after.
  Future<TolbaBridge> boot(Map<String, dynamic> extra) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {'printers': const [], 'jobs': const [], 'settings': const {}, ...extra};
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    return b;
  }

  Future<void> mount(WidgetTester t, Widget w, {String lang = 'ar'}) async {
    t.view.physicalSize = const Size(800, 2800);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: w),
    ));
    await t.pump(const Duration(milliseconds: 500));
    await t.pump(const Duration(milliseconds: 500));
  }

  final job = {
    'id': 'a', 'traceId': 't-a', 'documentName': 'Doc a', 'printerName': 'Office HP',
    'status': 'completed', 'protocol': 'IPP', 'createdAtText': '2026-11-04 09:00:00',
    'fileType': 'pdf', 'pagesPrinted': 1, 'totalPages': 1, 'progress': 1.0,
    'explanation': '', 'failureReason': '', 'canRetry': false, 'canCancel': false,
    'statusSource': 'PRINTER',
  };

  for (final lang in ['ar', 'en']) {
    testWidgets('history card: the tap action carries the open-live hint ($lang)', (t) async {
      final handle = t.ensureSemantics();
      final b = await boot({'jobs': [job]});
      try {
        await mount(t, JobHistoryScreen(bridge: b, setSection: (_) {}), lang: lang);
        final l10n = lookupAppLocalizations(Locale(lang));
        final hints = <String?>[];
        for (final n in t.widgetList<Semantics>(find.byType(Semantics))) {
          hints.add(n.properties.hintOverrides?.onTapHint);
        }
        expect(hints, contains(l10n.jobDetailsOpenLive));
        // The merged card node still carries the document name, so the hint is not the only thing read.
        expect(find.bySemanticsLabel(RegExp('Doc a')), findsWidgets);
      } finally {
        await t.pumpWidget(const SizedBox());
        b.dispose();
      }
      handle.dispose();
    });

    testWidgets('discovery: each count tile is one item, label then value ($lang)', (t) async {
      final handle = t.ensureSemantics();
      final b = await boot({
        'discovery': {'phase': 'idle', 'scannedCount': 7, 'candidateCount': 3, 'confirmedCount': 2}
      });
      try {
        await mount(t, DiscoveryScreen(bridge: b, setSection: (_) {}), lang: lang);
        final l10n = lookupAppLocalizations(Locale(lang));
        for (final e in {l10n.discScanned: '7', l10n.discCandidates: '3', l10n.discConfirmed: '2'}.entries) {
          final node = t.getSemantics(find.bySemanticsLabel(e.key).first);
          expect(node.label, e.key);
          // The spoken value goes through the same transform as the coverage line (bridge.numeralText).
          expect(node.value, b.numeralText(e.value), reason: e.key);
        }
      } finally {
        await t.pumpWidget(const SizedBox());
        b.dispose();
      }
      handle.dispose();
    });

    testWidgets('discovery: the running scan bar has a spoken name ($lang)', (t) async {
      final handle = t.ensureSemantics();
      final b = await boot({'discovery': {'phase': 'scanning'}});
      try {
        await mount(t, DiscoveryScreen(bridge: b, setSection: (_) {}), lang: lang);
        final l10n = lookupAppLocalizations(Locale(lang));
        final bars = t.widgetList<LinearProgressIndicator>(find.byType(LinearProgressIndicator));
        expect(bars, isNotEmpty);
        expect(bars.first.semanticsLabel, l10n.discCurrentPhase('scanning'));
      } finally {
        await t.pumpWidget(const SizedBox());
        b.dispose();
      }
      handle.dispose();
    });

    testWidgets('discovery: with Arabic-Indic numerals the tile value and the digits shown agree ($lang)', (t) async {
      final handle = t.ensureSemantics();
      final b = await boot({
        'discovery': {'phase': 'idle', 'scannedCount': 7, 'candidateCount': 3, 'confirmedCount': 2}
      });
      try {
        b.numerals.value = NumeralStyle.hindi;
        await mount(t, DiscoveryScreen(bridge: b, setSection: (_) {}), lang: lang);
        final l10n = lookupAppLocalizations(Locale(lang));
        final node = t.getSemantics(find.bySemanticsLabel(l10n.discScanned).first);
        expect(node.value, '\u0667');
        expect(node.value, b.numeralText('7'));
        expect(find.text('\u0667'), findsOneWidget);
      } finally {
        await t.pumpWidget(const SizedBox());
        b.dispose();
      }
      handle.dispose();
    });
  }
}
