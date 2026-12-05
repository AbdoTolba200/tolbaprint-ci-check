import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/live_job_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// Layout sweep, batch 1 (rows 19.1/19.3): live job and job history at 320x640, in ar and en,
/// at normal and 2x text scale. Any layout exception (tester.takeException) fails the test.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));

  Map<String, dynamic> job(String id, String status, {bool cancel = false, bool retry = false}) => {
        'id': id, 'traceId': 't$id', 'documentName': 'A fairly long document name for the quarterly report.pdf',
        'printerName': 'Office LaserJet Pro M404dn', 'status': status, 'protocol': 'IPP',
        'createdAtText': '2026-12-04 14:00', 'fileType': 'pdf', 'pagesPrinted': 1, 'totalPages': 5, 'progress': 0.2,
        'explanation': 'The printer is working on this job and reported no problem so far.',
        'failureReason': status == 'failed' ? 'The printer reported a paper jam in tray 2.' : '',
        'canRetry': retry, 'canCancel': cancel, 'truthfulEstimate': false, 'statusSource': 'PRINTER',
      };

  Future<TolbaBridge> bridge() async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async {
      if (c.method == 'getBootstrap') {
        return {
          'printers': [
            {'id': 'p1', 'displayName': 'Office LaserJet Pro M404dn', 'onlineState': 'ONLINE', 'readinessState': 'READY'}
          ],
          'jobs': [job('j1', 'printing', cancel: true), job('j2', 'failed', retry: true), job('j3', 'completed')],
          'settings': const {},
        };
      }
      if (c.method == 'getPresetAdjustmentsForJob') {
        return {'jobId': 'j1', 'recorded': true, 'adjustments': [
          {'field': 'duplex', 'from': 'LONG', 'to': 'OFF', 'reason': 'This printer has no duplex unit, so it prints one side.'}
        ]};
      }
      throw MissingPluginException('unhandled ${c.method}');
    });
    final b = TolbaBridge();
    await b.bootstrap();
    b.selectJob('j1');
    return b;
  }

  /// Pumps [screen] at [size] and returns the first layout exception, if any. The tree is torn
  /// down afterwards unless [keepTree] is set, so a test can look at the widgets it rendered.
  /// The exception is returned rather than asserted here: the caller's message is the one that
  /// should carry it, and a bare expect() prints only the one-line summary, not the widget chain
  /// that says which RenderFlex overflowed.
  /// The error the framework reported, plus the details behind it. A bare FlutterError.toString()
  /// carries only "A RenderFlex overflowed by N pixels" - the creator chain that names the widget
  /// is in the details, so the test keeps them.

  Future<({Object? error, String? details, TolbaBridge bridge})> run(WidgetTester t, String lang,
      double scale, Widget Function(TolbaBridge) screen,
      {Size size = const Size(320, 640), bool keepTree = false}) async {
    // Rendered NOW, while the tree is alive: a RenderFlex that has been disposed can no longer
    // say which widget it was, and the whole point of keeping the details is the creator chain.
    final captured = <String>[];
    final previousOnError = FlutterError.onError;
    FlutterError.onError = (details) {
      captured.add(details.toString());
      previousOnError?.call(details);
    };
    t.view.physicalSize = size;
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = await bridge();
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      theme: buildTolbaTheme(Brightness.light),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      builder: (context, child) => MediaQuery(data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(scale)), child: child!),
      home: Scaffold(body: AnimatedBuilder(animation: b, builder: (_, __) => screen(b))),
    ));
    await t.pump(const Duration(milliseconds: 300));
    await t.pump(const Duration(milliseconds: 300));
    final e = t.takeException();
    FlutterError.onError = previousOnError;
    if (!keepTree) {
      await t.pumpWidget(const SizedBox());
      b.dispose();
    }
    return (
      error: e,
      details: captured.isEmpty ? null : captured.join('\n---\n'),
      bridge: b,
    );
  }

  for (final lang in ['en', 'ar']) {
    for (final scale in [1.0, 2.0]) {
      testWidgets('Layout320LiveJobHasNoLayoutException_${lang}_x$scale', (t) async {
        final r = await run(t, lang, scale, (b) => LiveJobScreen(bridge: b, setSection: (_) {}));
        if (r.error != null) fail('${r.error}\n${r.details ?? ''}');
      });
      testWidgets('Layout320JobHistoryHasNoLayoutException_${lang}_x$scale', (t) async {
        final r = await run(t, lang, scale, (b) => JobHistoryScreen(bridge: b, setSection: (_) {}));
        if (r.error != null) fail('${r.error}\n${r.details ?? ''}');
      });
    }
  }

  // The width he actually holds. A fix that only proves itself at the failing width is how the
  // 20px overflow got in, so this asserts both that nothing overflows at 411dp and that the chip's
  // label still fits on one line rather than wrapping or being clipped.
  for (final lang in ['en', 'ar']) {
    testWidgets('HistoryCardAtNormalPhoneWidth_$lang', (t) async {
      final r = await run(t, lang, 1.0, (b) => JobHistoryScreen(bridge: b, setSection: (_) {}),
          size: const Size(411, 891), keepTree: true);
      // Nothing overflows at the width he actually holds either.
      if (r.error != null) fail('${r.error}\n${r.details ?? ''}');
      final chip = find.byKey(const Key('job-chip'));
      expect(chip, findsWidgets);
      final label = t.renderObject<RenderParagraph>(
          find.descendant(of: chip.first, matching: find.byType(RichText)));
      expect(label.didExceedMaxLines, isFalse, reason: 'the chip label was ellipsized');
      // One line of a 10pt label is about 14px; a wrapped label would be two.
      expect(label.size.height, lessThan(20), reason: 'the chip label wrapped at 411dp');
      // The bridge polls on a timer; a tree left standing with it running fails the next test.
      await t.pumpWidget(const SizedBox());
      r.bridge.dispose();
    });
  }
}
