import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/dialect/arabic_dialect.dart';
import 'package:tolbaprint_flutter_ui/src/dialect/brain_dialects.dart';
import 'package:tolbaprint_flutter_ui/src/guides/guide_strings.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/brain_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/diagnostic_test.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/ai_assistant_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/brain_strings.dart';
import 'package:tolbaprint_flutter_ui/src/screens/cloud_consent_sheet.dart';
import 'package:tolbaprint_flutter_ui/src/screens/key_gated_assistant.dart';
import 'package:tolbaprint_flutter_ui/src/screens/memory_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/saved_suggestions_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/scan_center_screen.dart' show scanSavedName;
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/fault_explanation_line.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/print_request_field.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/suggestion_line.dart';

/// Suggestion surfaces, consent, saved suggestions and the key gate.
/// Real TolbaBridge + one mock channel handler (same idiom as the other
/// bridge tests). The bridge owns a polling Timer: dispose it inline.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  setUp(() {
    AiAssistantChatController.shared.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(SystemChannels.platform, (call) async => null);
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(SystemChannels.platform, null);
  });

  (TolbaBridge, Map<String, Map<Object?, Object?>>) boot(
    dynamic Function(String method, Map<Object?, Object?> args) respond, {
    Map<String, dynamic> settings = const <String, dynamic>{},
    Map<String, dynamic>? preview,
  }) {
    final calls = <String, Map<Object?, Object?>>{};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      final args = call.arguments is Map
          ? Map<Object?, Object?>.from(call.arguments as Map)
          : <Object?, Object?>{};
      if (call.method == 'getBootstrap') {
        return {
          'printers': <Map<String, dynamic>>[],
          'jobs': <Map<String, dynamic>>[],
          'settings': settings,
          if (preview != null) 'preview': preview,
        };
      }
      calls[call.method] = args;
      return respond(call.method, args);
    });
    return (TolbaBridge(), calls);
  }

  Widget harness(Widget child) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: child),
      );

  PrintSetupVm setupVm() => PrintSetupVm.fromMap({
        'defaults': {
          'paperSize': 'A4',
          'colorMode': 'AUTO',
          'duplexMode': 'SIMPLEX',
          'quality': 'NORMAL',
        },
        'paperSizes': [
          {'id': 'A4', 'label': 'A4'}
        ],
        'colorModes': [
          {'id': 'AUTO', 'label': 'Auto'},
          {'id': 'MONO', 'label': 'Mono'},
        ],
        'duplexModes': [
          {'id': 'SIMPLEX', 'label': 'One'},
          {'id': 'DUPLEX', 'label': 'Two'},
        ],
        'qualities': [
          {'id': 'NORMAL', 'label': 'Normal'}
        ],
      });

  Map<String, String> pristine() => {
        'paperSize': 'A4',
        'colorMode': 'AUTO',
        'duplexMode': 'SIMPLEX',
        'quality': 'NORMAL',
      };

  group('models', () {
    test('parse tolerantly and drop unknown suggestion keys', () {
      final s = SuggestionVm.fromMap({
        'ok': true,
        'values': {'colorMode': 'MONO', 'evil': 'x', 'quality': 5},
      });
      expect(s.values, {'colorMode': 'MONO', 'quality': '5'});
      expect(SuggestionVm.fromMap(null).hasValues, isFalse);
      expect(SuggestionVm.fromMap({'ok': true, 'values': 'bad'}).hasValues, isFalse);
      expect(FaultExplanationVm.fromMap({'ok': true, 'actionKeys': 'bad'}).actionKeys, isEmpty);
      expect(SavedItemsVm.fromMap({'ok': true, 'items': [null, 3, {'label': 'x'}]}).items, isEmpty);
    });

    test('consent is up to date only for the current version', () {
      expect(BrainConsentVm.fromMap({'ok': true, 'accepted': true, 'acceptedVersion': 1, 'currentVersion': 1}).upToDate, isTrue);
      expect(BrainConsentVm.fromMap({'ok': true, 'accepted': true, 'acceptedVersion': 1, 'currentVersion': 1, 'needsReask': true}).upToDate, isFalse);
      final gem = BrainConsentVm.fromMap({'ok': true, 'accepted': true, 'acceptedVersion': 1, 'currentVersion': 1, 'providerId': 'gemini'});
      expect(gem.coversProvider('gemini'), isTrue);
      expect(gem.coversProvider('openai'), isFalse);
      expect(gem.coversProvider(''), isFalse);
      expect(BrainConsentVm.fromMap({'ok': true, 'accepted': true, 'acceptedVersion': 1, 'currentVersion': 2}).upToDate, isFalse);
      expect(BrainConsentVm.fromMap({'ok': false, 'accepted': true, 'acceptedVersion': 1}).upToDate, isFalse);
      expect(const BrainConsentVm.unavailable().upToDate, isFalse);
    });
  });

  group('print options guide', () {
    test('drops unknown families, unknown states and empty entries', () {
      final g = PrintOptionsGuideVm.fromMap({
        'ok': true,
        'families': [
          {
            'key': 'paperSize',
            'entries': [
              {'value': 'A4', 'state': 'unchanged', 'sentAs': 'A4'},
              {'value': 'LETTER', 'state': 'invented', 'sentAs': 'LETTER'},
              {'value': '', 'state': 'unchanged'},
            ],
          },
          {
            'key': 'paperWeight',
            'entries': [
              {'value': 'A4', 'state': 'unchanged', 'sentAs': 'A4'}
            ],
          },
          {'key': 'quality', 'entries': <Object>[]},
          null,
        ],
        'finishing': ['staple', null],
      });
      expect(g.hasContent, isTrue);
      expect(g.families.length, 1);
      expect(g.families.single.key, 'paperSize');
      expect(g.families.single.entries.map((e) => e.value).toList(),
          <String>['A4', 'LETTER']);
      // A state this build does not know shows no line at all.
      expect(g.families.single.entries[1].state, '');
      expect(g.finishing, <String>['staple']);
    });

    test('nothing from the host is not content', () {
      expect(const PrintOptionsGuideVm.none().hasContent, isFalse);
      expect(
          PrintOptionsGuideVm.fromMap({'ok': true, 'families': <Object>[]})
              .hasContent,
          isFalse);
      expect(PrintOptionsGuideVm.fromMap(null).hasContent, isFalse);
    });

    test('explainOptions sends only the printer id', () async {
      final (bridge, calls) = boot((m, a) => m == 'explainOptions'
          ? {
              'ok': true,
              'families': [
                {
                  'key': 'paperSize',
                  'entries': [
                    {'value': 'A4', 'state': 'unchanged', 'sentAs': 'A4'}
                  ],
                },
              ],
              'finishing': ['staple'],
            }
          : null);
      await bridge.bootstrap();
      final guide = await bridge.explainPrintOptions('p1');
      expect(calls['explainOptions']!.keys.toSet(), {'printerId'});
      expect(calls['explainOptions']!['printerId'], 'p1');
      expect(guide.families.single.key, 'paperSize');
      expect(guide.finishing, <String>['staple']);
      bridge.dispose();
    });

    test('a failed call shows nothing', () async {
      final (bridge, calls) = boot((m, a) => {'ok': false});
      await bridge.bootstrap();
      final guide = await bridge.explainPrintOptions('p1');
      expect(guide.hasContent, isFalse);
      expect(calls.containsKey('explainOptions'), isTrue);
      bridge.dispose();
    });

    test('every option family has a name in both languages', () {
      for (final family in kOptionFamilyKeys) {
        expect(bs('ar', 'options.family.$family'), isNotEmpty, reason: family);
        expect(bs('en', 'options.family.$family'), isNotEmpty, reason: family);
      }
    });
  });

  group('printer status', () {
    Map<String, Object?> statusMap({
      String headline = 'ready',
      List<Object?>? lines,
    }) =>
        {
          'ok': true,
          'headline': headline,
          'lines': lines ??
              [
                {'key': 'online', 'state': 'ONLINE'},
                {'key': 'paper', 'state': 'READY'},
                {'key': 'toner', 'state': 'OK'},
                {'key': 'error', 'state': 'NONE'},
              ],
        };

    test('keeps the four readings in the app order', () {
      final vm = PrinterStatusVm.fromMap(statusMap(headline: 'paperJammed', lines: [
        {'key': 'error', 'state': 'NONE'},
        {'key': 'paper', 'state': 'JAMMED'},
        {'key': 'toner', 'state': 'OK'},
        {'key': 'online', 'state': 'ONLINE'},
      ]));
      expect(vm.hasContent, isTrue);
      expect(vm.headline, 'paperJammed');
      expect(vm.lines.map((l) => l.key).toList(), kStatusLineKeys);
      expect(vm.lines[1].state, 'JAMMED');
    });

    // A reading nobody gave is its own answer: it is never turned into "ready".
    test('a not-reported reading stays not reported', () {
      final vm = PrinterStatusVm.fromMap(statusMap(headline: 'partlyReported', lines: [
        {'key': 'online', 'state': 'ONLINE'},
        {'key': 'paper', 'state': 'NOT_REPORTED'},
        {'key': 'toner', 'state': 'OK'},
        {'key': 'error', 'state': 'NONE'},
      ]));
      expect(vm.hasContent, isTrue);
      expect(vm.lines[1].state, 'NOT_REPORTED');
    });

    test('drops a state that belongs to another reading, and a partial status', () {
      final wrongState = PrinterStatusVm.fromMap(statusMap(lines: [
        {'key': 'online', 'state': 'ONLINE'},
        {'key': 'paper', 'state': 'OK'},
        {'key': 'toner', 'state': 'OK'},
        {'key': 'error', 'state': 'NONE'},
      ]));
      expect(wrongState.hasContent, isFalse);
      final partial = PrinterStatusVm.fromMap(statusMap(lines: [
        {'key': 'online', 'state': 'ONLINE'},
        {'key': 'paper', 'state': 'READY'},
      ]));
      expect(partial.hasContent, isFalse);
      expect(PrinterStatusVm.fromMap(null).hasContent, isFalse);
      expect(const PrinterStatusVm.none().hasContent, isFalse);
    });

    test('an unknown headline is not content', () {
      expect(PrinterStatusVm.fromMap(statusMap(headline: 'everythingFine')).hasContent,
          isFalse);
    });

    test('explainStatus sends only the printer id', () async {
      final (bridge, calls) = boot((m, a) =>
          m == 'explainStatus' ? statusMap(headline: 'tonerLow', lines: [
            {'key': 'online', 'state': 'ONLINE'},
            {'key': 'paper', 'state': 'READY'},
            {'key': 'toner', 'state': 'LOW'},
            {'key': 'error', 'state': 'NONE'},
          ]) : null);
      await bridge.bootstrap();
      final status = await bridge.explainPrinterStatus('p1');
      expect(calls['explainStatus']!.keys.toSet(), {'printerId'});
      expect(calls['explainStatus']!['printerId'], 'p1');
      expect(status.headline, 'tonerLow');
      expect(status.hasContent, isTrue);
      bridge.dispose();
    });

    test('a failed call shows nothing', () async {
      final (bridge, _) = boot((m, a) => {'ok': false});
      await bridge.bootstrap();
      expect((await bridge.explainPrinterStatus('p1')).hasContent, isFalse);
      bridge.dispose();
    });

    test('every headline and reading has wording in both languages', () {
      for (final headline in kStatusHeadlines) {
        expect(bs('ar', 'status.headline.$headline'), isNotEmpty, reason: headline);
        expect(bs('en', 'status.headline.$headline'), isNotEmpty, reason: headline);
      }
      for (final key in kStatusLineKeys) {
        expect(bs('ar', 'status.line.$key'), isNotEmpty, reason: key);
        expect(bs('en', 'status.line.$key'), isNotEmpty, reason: key);
        for (final state in kStatusLineStates[key]!) {
          expect(bs('ar', 'status.state.$state'), isNotEmpty, reason: state);
          expect(bs('en', 'status.state.$state'), isNotEmpty, reason: state);
        }
      }
    });
  });

  group('diagnostics reading', () {
    Map<String, Object?> readingMap({
      String headline = 'ready',
      List<Object?>? causes,
      int total = 4,
      int failed = 0,
      int warned = 0,
      int unknown = 0,
      bool stale = false,
    }) =>
        {
          'ok': true,
          'headline': headline,
          'causes': causes ?? <Object>[],
          'total': total,
          'failed': failed,
          'warned': warned,
          'unknown': unknown,
          'stale': stale,
        };

    test('reads the verdict and how much failed', () {
      final r = DiagnosticsReadingVm.fromMap(readingMap(
        headline: 'networkUnreachable',
        failed: 2,
        unknown: 1,
        causes: [
          {'fault': 'network_unreachable', 'count': 2},
          {'fault': 'invented_cause', 'count': 1},
          {'fault': 'auth_failure', 'count': 0},
        ],
      ));
      expect(r.hasContent, isTrue);
      expect(r.headline, 'networkUnreachable');
      expect(r.failed, 2);
      expect(r.total, 4);
      // An unknown cause and a zero count are dropped, never shown as a guess.
      expect(r.causes.map((c) => c.fault).toList(), <String>['network_unreachable']);
    });

    test('an unknown headline is not content', () {
      expect(DiagnosticsReadingVm.fromMap(readingMap(headline: 'allGood')).hasContent, isFalse);
      expect(DiagnosticsReadingVm.fromMap({'ok': false}).hasContent, isFalse);
      expect(DiagnosticsReadingVm.fromMap(null).hasContent, isFalse);
      expect(const DiagnosticsReadingVm.none().hasContent, isFalse);
    });

    test('results from the last discovery are marked stale', () {
      final r = DiagnosticsReadingVm.fromMap(readingMap(stale: true));
      expect(r.stale, isTrue);
      expect(r.hasContent, isTrue);
    });

    test('explainDiagnostics sends codes, never the check name or its text', () async {
      final (bridge, calls) = boot((m, a) =>
          m == 'explainDiagnostics' ? readingMap(headline: 'portClosed', failed: 1) : null);
      await bridge.bootstrap();
      final tests = [
        DiagnosticTestVm.fromMap({
          'id': 't1',
          'name': 'Port 9100 reachable',
          'status': 'critical',
          'failureReason': 'connection refused on 192.168.1.9',
          'fault': 'port_closed',
          'source': 'live',
        }),
        DiagnosticTestVm.fromMap({
          'id': 't2',
          'name': 'Status reported',
          'status': 'unknown',
          'fault': 'not_determined',
          'source': 'stored',
        }),
      ];
      final reading = await bridge.explainDiagnostics(tests);
      final sent = calls['explainDiagnostics']!;
      expect(sent.keys.toSet(), {'tests'});
      final sentTests = (sent['tests']! as List).cast<Map>();
      expect(sentTests.first, {'status': 'critical', 'fault': 'port_closed', 'source': 'live'});
      expect(sentTests.last, {'status': 'unknown', 'fault': 'not_determined', 'source': 'stored'});
      // The name and the failure text stay on the device.
      expect(sent.toString().contains('192.168.1.9'), isFalse);
      expect(sent.toString().contains('Port 9100'), isFalse);
      expect(reading.headline, 'portClosed');
      bridge.dispose();
    });

    test('an empty run asks the host nothing', () async {
      final (bridge, calls) = boot((m, a) => readingMap());
      await bridge.bootstrap();
      expect((await bridge.explainDiagnostics(const [])).hasContent, isFalse);
      expect(calls.containsKey('explainDiagnostics'), isFalse);
      bridge.dispose();
    });

    test('every headline and cause has wording in both languages', () {
      for (final headline in kDiagnosticsHeadlines) {
        expect(bs('ar', 'diagnostics.headline.$headline'), isNotEmpty, reason: headline);
        expect(bs('en', 'diagnostics.headline.$headline'), isNotEmpty, reason: headline);
      }
      for (final cause in kDiagnosticsCauses) {
        expect(bs('ar', 'diagnostics.cause.$cause'), isNotEmpty, reason: cause);
        expect(bs('en', 'diagnostics.cause.$cause'), isNotEmpty, reason: cause);
      }
      for (final key in ['diagnostics.stale', 'diagnostics.failed', 'diagnostics.warned']) {
        expect(bs('ar', key), isNotEmpty, reason: key);
        expect(bs('en', key), isNotEmpty, reason: key);
      }
    });
  });

  group('strings', () {
    test('every entry has Arabic and English and no AI wording', () {
      expect(kBrainStringsNeedNativeReview, isTrue);
      for (final key in brainStringKeys) {
        expect(bs('ar', key), isNotEmpty, reason: key);
        expect(bs('en', key), isNotEmpty, reason: key);
        expect(bs('en', key).toLowerCase().contains(RegExp(r'\bai\b|assistant')), isFalse, reason: key);
        expect(bs('ar', key).contains('ذكاء'), isFalse, reason: key);
      }
      for (final f in kKnownFaultKeys) {
        expect(faultText('en', f), isNotEmpty, reason: f);
      }
      for (final a in kKnownActionKeys) {
        expect(actionText('ar', a), isNotEmpty, reason: a);
      }
    });
  });

  group('suggestion line', () {
    test('suggestSettings sends only printerId without a document', () async {
      final (bridge, calls) = boot((m, a) => {'ok': false});
      await bridge.bootstrap();
      await bridge.suggestPrintSettings('p1');
      expect(calls['suggestSettings']!.keys.toSet(), {'printerId'});
      bridge.dispose();
    });

    test('suggestSettings adds fileFormat, pageCount and kind when known', () async {
      final (bridge, calls) = boot((m, a) => m == 'suggestSettings' ? {'ok': false} : null, preview: {
        'hasSource': true,
        'fileName': 'Invoice.PDF',
        'mimeType': 'application/pdf',
        'totalPages': 3,
      });
      await bridge.bootstrap();
      await bridge.suggestPrintSettings('p1');
      final a = calls['suggestSettings']!;
      expect(a['printerId'], 'p1');
      expect(a['fileFormat'], 'pdf');
      expect(a['pageCount'], 3);
      expect(a['kind'], 'document');
      bridge.dispose();
    });

    testWidgets('pre-selects once, shows a plain line, and undo restores', (tester) async {
      final (bridge, calls) = boot((m, a) => m == 'suggestSettings'
          ? {'ok': true, 'reason': 'history', 'values': {'colorMode': 'MONO', 'duplexMode': 'DUPLEX'}}
          : null);
      await bridge.bootstrap();
      final applied = <Map<String, String>>[];
      await tester.pumpWidget(harness(SuggestionLine(
        bridge: bridge,
        printerId: 'p1',
        setup: setupVm(),
        readCurrent: pristine,
        onApply: applied.add,
      )));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(calls['suggestSettings']!['printerId'], 'p1');
      expect(applied.single, {'colorMode': 'MONO', 'duplexMode': 'DUPLEX'});
      expect(find.text(bs('ar', 'suggest.history')), findsOneWidget);
      // 50.41: a line the user can ignore, never a modal in the way.
      expect(find.byType(Dialog), findsNothing);
      await tester.tap(find.byKey(const Key('suggestion-undo')));
      await tester.pump();
      expect(applied.last, {'colorMode': 'AUTO', 'duplexMode': 'SIMPLEX'});
      expect(find.byKey(const Key('suggestion-line')), findsNothing);
      bridge.dispose();
    });

    testWidgets('does nothing when the user already changed an option', (tester) async {
      final (bridge, _) = boot((m, a) => {'ok': true, 'values': {'colorMode': 'MONO'}});
      await bridge.bootstrap();
      final applied = <Map<String, String>>[];
      await tester.pumpWidget(harness(SuggestionLine(
        bridge: bridge,
        printerId: 'p1',
        setup: setupVm(),
        readCurrent: () => {...pristine(), 'duplexMode': 'DUPLEX'},
        onApply: applied.add,
      )));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(applied, isEmpty);
      expect(find.byKey(const Key('suggestion-line')), findsNothing);
      bridge.dispose();
    });

    testWidgets('ignores values the printer does not offer, and a silent host', (tester) async {
      final (bridge, _) = boot((m, a) => {'ok': true, 'values': {'colorMode': 'NOT_OFFERED'}});
      await bridge.bootstrap();
      final applied = <Map<String, String>>[];
      await tester.pumpWidget(harness(SuggestionLine(
        bridge: bridge,
        printerId: 'p1',
        setup: setupVm(),
        readCurrent: pristine,
        onApply: applied.add,
      )));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(applied, isEmpty);
      bridge.dispose();

      final (silent, _) = boot((m, a) => null);
      await silent.bootstrap();
      await tester.pumpWidget(harness(SuggestionLine(
        key: const ValueKey('silent'),
        bridge: silent,
        printerId: 'p1',
        setup: setupVm(),
        readCurrent: pristine,
        onApply: applied.add,
      )));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(applied, isEmpty);
      silent.dispose();
    });

    testWidgets('never fills a field whose current value is unknown', (tester) async {
      // The screen does not report 'quality'. Applying over an unknown value
      // would leave Undo unable to put it back, so nothing is applied at all.
      final (bridge, _) = boot((m, a) => {'ok': true, 'values': {'colorMode': 'MONO'}});
      await bridge.bootstrap();
      final applied = <Map<String, String>>[];
      await tester.pumpWidget(harness(SuggestionLine(
        bridge: bridge,
        printerId: 'p1',
        setup: setupVm(),
        readCurrent: () => {'paperSize': 'A4', 'colorMode': 'AUTO', 'duplexMode': 'SIMPLEX'},
        onApply: applied.add,
      )));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(applied, isEmpty);
      expect(find.byKey(const Key('suggestion-line')), findsNothing);
      bridge.dispose();
    });
  });

  group('fault explanation', () {
    testWidgets('a mapped fault offers the step-by-step guide and opens it', (tester) async {
      final (bridge, _) = boot((m, a) => m == 'explainFault' ? {'ok': true, 'faultKey': 'PAPER_JAMMED', 'actionKeys': []} : null);
      await bridge.bootstrap();
      await tester.pumpWidget(harness(FaultExplanationLine(bridge: bridge, printerId: 'p1')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      await tester.tap(find.byKey(const Key('guide-open')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 400));
      expect(find.byKey(const Key('guide-text')), findsOneWidget);
      bridge.dispose();
    });

    testWidgets('an unmapped fault opens the quick-check overview guide', (tester) async {
      final (bridge, _) = boot((m, a) => m == 'explainFault' ? {'ok': true, 'faultKey': 'UNKNOWN', 'actionKeys': []} : null);
      await bridge.bootstrap();
      await tester.pumpWidget(harness(FaultExplanationLine(bridge: bridge, printerId: 'p1')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(find.byKey(const Key('fault-explanation')), findsOneWidget);
      await tester.tap(find.byKey(const Key('guide-open')));
      await tester.pumpAndSettle();
      expect(find.text(gs('ar', 'guide.troubleshoot.generic.overview.title')), findsOneWidget);
      expect(find.text(gs('ar', 'guide.ov.s1')), findsOneWidget);
      bridge.dispose();
    });

    testWidgets('shows a known fault with actions, generic line for an unmapped one, nothing on failure', (tester) async {
      final (bridge, calls) = boot((m, a) => {
            'ok': true,
            'faultKey': 'PAPER_JAMMED',
            'actionKeys': ['CLEAR_JAM', 'UNKNOWN_ACTION'],
          });
      await bridge.bootstrap();
      await tester.pumpWidget(harness(FaultExplanationLine(bridge: bridge, printerId: 'p1')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(calls['explainFault']!['printerId'], 'p1');
      expect(find.text(faultText('ar', 'PAPER_JAMMED')), findsOneWidget);
      expect(find.text(actionText('ar', 'CLEAR_JAM')), findsOneWidget);
      expect(find.textContaining('UNKNOWN'), findsNothing);
      bridge.dispose();

      final (other, _) = boot((m, a) => {'ok': true, 'faultKey': 'SOMETHING_NEW', 'actionKeys': []});
      await other.bootstrap();
      await tester.pumpWidget(harness(FaultExplanationLine(key: const ValueKey('other'), bridge: other, printerId: 'p1')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      // Unmapped key: the generic line, never nothing and never raw text.
      expect(find.text(bs('ar', 'fault.UNKNOWN')), findsOneWidget);
      expect(find.textContaining('SOMETHING_NEW'), findsNothing);
      other.dispose();

      final (failed, _) = boot((m, a) => {'ok': false});
      await failed.bootstrap();
      await tester.pumpWidget(harness(FaultExplanationLine(key: const ValueKey('failed'), bridge: failed, printerId: 'p1')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(find.byKey(const Key('fault-explanation')), findsNothing);
      failed.dispose();
    });
  });

  group('saved suggestions', () {
    testWidgets('lists, deletes one, and resets after confirmation', (tester) async {
      var items = [
        {'id': 'a1', 'kind': 'choice', 'label': 'Mono, two-sided'},
        {'id': 'b2', 'kind': 'term', 'label': 'Hello'},
      ];
      final (bridge, calls) = boot((m, a) {
        switch (m) {
          case 'listSavedSuggestions':
            return {'ok': true, 'items': items, 'totalBytes': 10};
          case 'deleteSavedSuggestion':
            items = items.where((e) => e['id'] != a['id']).toList();
            return {'ok': true};
          case 'resetSavedSuggestions':
            items = [];
            return {'ok': true};
        }
        return null;
      });
      await bridge.bootstrap();
      await tester.pumpWidget(MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: SavedSuggestionsScreen(bridge: bridge),
      ));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(find.text('Mono, two-sided'), findsOneWidget);
      await tester.tap(find.byIcon(Icons.delete_outline_rounded).first);
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      // Nothing goes until the user confirms.
      expect(calls.containsKey('deleteSavedSuggestion'), isFalse);
      await tester.tap(find.byKey(const Key('saved-delete-confirm')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(calls['deleteSavedSuggestion']!['id'], 'a1');
      expect(find.text('Mono, two-sided'), findsNothing);
      await tester.ensureVisible(find.byKey(const Key('saved-reset')));
      await tester.tap(find.byKey(const Key('saved-reset')));
      await tester.pumpAndSettle();
      expect(calls.containsKey('resetSavedSuggestions'), isFalse);
      await tester.tap(find.byKey(const Key('saved-reset-confirm')));
      await tester.pumpAndSettle();
      expect(calls.containsKey('resetSavedSuggestions'), isTrue);
      expect(find.text(bs('ar', 'saved.empty')), findsOneWidget);
      bridge.dispose();
    });

    testWidgets('cancelling the delete keeps the saved suggestion', (tester) async {
      var items = [
        {'id': 'a1', 'kind': 'choice', 'label': 'Mono, two-sided'},
      ];
      final (bridge, calls) = boot((m, a) {
        switch (m) {
          case 'listSavedSuggestions':
            return {'ok': true, 'items': items, 'totalBytes': 10};
          case 'deleteSavedSuggestion':
            items = items.where((e) => e['id'] != a['id']).toList();
            return {'ok': true};
        }
        return null;
      });
      await bridge.bootstrap();
      await tester.pumpWidget(MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: SavedSuggestionsScreen(bridge: bridge),
      ));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(find.text('Mono, two-sided'), findsOneWidget);
      await tester.tap(find.byIcon(Icons.delete_outline_rounded).first);
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      await tester.tap(find.byKey(const Key('saved-delete-cancel')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      expect(calls.containsKey('deleteSavedSuggestion'), isFalse);
      expect(find.text('Mono, two-sided'), findsOneWidget);
      bridge.dispose();
    });

    testWidgets('shows an honest unavailable note without host support', (tester) async {
      final (bridge, _) = boot((m, a) => null);
      await bridge.bootstrap();
      await tester.pumpWidget(MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: SavedSuggestionsScreen(bridge: bridge),
      ));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(find.text(bs('ar', 'saved.unavailable')), findsOneWidget);
      bridge.dispose();
    });
  });

  group('key gate', () {
    testWidgets('without a key the question screen is not shown', (tester) async {
      final (bridge, _) = boot((m, a) => m == 'getAiKeyStatus' ? {'ok': true, 'hasKey': false} : null);
      await bridge.bootstrap();
      AppSection? went;
      await tester.pumpWidget(harness(KeyGatedAssistant(bridge: bridge, setSection: (s) => went = s)));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(find.byType(AiAssistantScreen), findsNothing);
      await tester.tap(find.byKey(const Key('ask-open-settings')));
      expect(went, AppSection.settings);
      bridge.dispose();
    });

    testWidgets('with a key the question screen opens', (tester) async {
      final (bridge, _) = boot((m, a) => m == 'getAiKeyStatus' ? {'ok': true, 'hasKey': true} : null);
      await bridge.bootstrap();
      await tester.pumpWidget(harness(KeyGatedAssistant(bridge: bridge, setSection: (_) {})));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(find.byType(AiAssistantScreen), findsOneWidget);
      await tester.pumpWidget(const SizedBox.shrink());
      await tester.pump(const Duration(seconds: 31));
      bridge.dispose();
    });
  });

  group('consent sheet', () {
    for (final accept in [true, false]) {
      testWidgets(accept ? 'Accept returns true' : 'Decline returns false', (tester) async {
        bool? result;
        await tester.pumpWidget(harness(Builder(
          builder: (context) => TextButton(
            onPressed: () async => result = await showCloudConsent(context, languageCode: 'ar', providerName: 'GEMINI'),
            child: const Text('open'),
          ),
        )));
        await tester.tap(find.text('open'));
        await tester.pumpAndSettle();
        expect(find.textContaining('GEMINI'), findsOneWidget);
        await tester.tap(find.byKey(Key(accept ? 'consent-accept' : 'consent-decline')));
        await tester.pumpAndSettle();
        expect(result, accept);
      });
    }
  });

  group('settings key entry', () {
    Map<String, dynamic>? respond(String m, Map<Object?, Object?> a, {bool accepted = false}) {
      switch (m) {
        case 'getCloudConsentStatus':
          return {
            'ok': true,
            'accepted': accepted,
            'acceptedVersion': accepted ? 1 : 0,
            'currentVersion': 1,
            if (accepted) 'providerId': 'gemini',
          };
        case 'grantCloudConsent':
          return {'ok': true};
        case 'getAiKeyStatus':
          return {'ok': true, 'hasKey': false, 'providerId': ''};
        case 'getWebServiceState':
          return {'ok': true, 'webService': {'enabled': false, 'running': false, 'url': 'u'}};
        case 'saveAiApiKey':
          return {'ok': true};
      }
      return null;
    }

    Future<void> openSettings(WidgetTester tester, TolbaBridge bridge) async {
      tester.view.physicalSize = const Size(800, 6000);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);
      await tester.pumpWidget(harness(SettingsScreen(
        bridge: bridge,
        onSimpleModeChanged: (_) async {},
        onReplayOnboarding: () {},
        setSection: (_) {},
      )));
      await tester.pump();
      await tester.pump(const Duration(seconds: 1));
    }

    testWidgets('Decline never saves the key', (tester) async {
      final (bridge, calls) = boot(respond, settings: {'aiProviderId': 'gemini'});
      await bridge.bootstrap();
      await openSettings(tester, bridge);
      await tester.enterText(find.widgetWithText(TextField, 'الصق مفتاح المزود هنا'), 'k-123');
      await tester.pump();
      await tester.tap(find.text('حفظ المفتاح'));
      await tester.pump(const Duration(milliseconds: 500));
      await tester.pump(const Duration(seconds: 1)); // sheet slide-in
      await tester.tap(find.byKey(const Key('consent-decline')));
      await tester.pump(const Duration(milliseconds: 500));
      await tester.pump(const Duration(seconds: 1));
      expect(calls.containsKey('saveAiApiKey'), isFalse);
      expect(calls.containsKey('grantCloudConsent'), isFalse);
      expect(find.text(bs('ar', 'consent.declined')), findsOneWidget);
      bridge.dispose();
    });

    testWidgets('no provider chosen: key is refused before consent or save', (tester) async {
      final (bridge, calls) = boot(respond);
      await bridge.bootstrap();
      await openSettings(tester, bridge);
      // Opening the screen reads the consent status to draw its row. That is not the save
      // flow: what this test guards is that a tap on save neither asks for consent nor saves.
      calls.clear();
      await tester.enterText(find.widgetWithText(TextField, 'الصق مفتاح المزود هنا'), 'k-123');
      await tester.pump();
      await tester.tap(find.text('حفظ المفتاح'));
      await tester.pump(const Duration(milliseconds: 500));
      expect(calls.containsKey('getCloudConsentStatus'), isFalse);
      expect(calls.containsKey('saveAiApiKey'), isFalse);
      expect(find.text(bs('ar', 'provider.required')), findsOneWidget);
      bridge.dispose();
    });

    testWidgets('consent already current: key saves without the sheet', (tester) async {
      final (bridge, calls) = boot((m, a) => respond(m, a, accepted: true), settings: {'aiProviderId': 'gemini'});
      await bridge.bootstrap();
      await openSettings(tester, bridge);
      await tester.enterText(find.widgetWithText(TextField, 'الصق مفتاح المزود هنا'), 'k-123');
      await tester.pump();
      await tester.tap(find.text('حفظ المفتاح'));
      await tester.pump(const Duration(milliseconds: 500));
      await tester.pump(const Duration(seconds: 1));
      expect(find.byKey(const Key('consent-accept')), findsNothing);
      expect(calls['saveAiApiKey']!['apiKey'], 'k-123');
      bridge.dispose();
    });

    testWidgets('consent for another provider asks again and grants for the chosen one', (tester) async {
      final (bridge, calls) = boot(
        (m, a) => m == 'getCloudConsentStatus'
            ? {'ok': true, 'accepted': true, 'acceptedVersion': 1, 'currentVersion': 1, 'providerId': 'openai'}
            : respond(m, a),
        settings: {'aiProviderId': 'gemini'},
      );
      await bridge.bootstrap();
      await openSettings(tester, bridge);
      await tester.enterText(find.widgetWithText(TextField, 'الصق مفتاح المزود هنا'), 'k-123');
      await tester.pump();
      await tester.tap(find.text('حفظ المفتاح'));
      await tester.pump(const Duration(milliseconds: 500));
      await tester.pump(const Duration(seconds: 1));
      await tester.tap(find.byKey(const Key('consent-accept')));
      await tester.pump(const Duration(milliseconds: 500));
      await tester.pump(const Duration(seconds: 1));
      expect(calls['grantCloudConsent']!['providerId'], 'gemini');
      expect(calls['grantCloudConsent']!['version'], 1);
      expect(calls['saveAiApiKey']!['apiKey'], 'k-123');
      bridge.dispose();
    });

    testWidgets('needsReask re-prompts even when the version matches', (tester) async {
      final (bridge, calls) = boot(
        (m, a) => m == 'getCloudConsentStatus'
            ? {'ok': true, 'accepted': true, 'acceptedVersion': 1, 'currentVersion': 1, 'providerId': 'gemini', 'needsReask': true}
            : respond(m, a),
        settings: {'aiProviderId': 'gemini'},
      );
      await bridge.bootstrap();
      await openSettings(tester, bridge);
      await tester.enterText(find.widgetWithText(TextField, 'الصق مفتاح المزود هنا'), 'k-123');
      await tester.pump();
      await tester.tap(find.text('حفظ المفتاح'));
      await tester.pump(const Duration(milliseconds: 500));
      await tester.pump(const Duration(seconds: 1));
      expect(find.byKey(const Key('consent-accept')), findsOneWidget);
      expect(calls.containsKey('saveAiApiKey'), isFalse);
      await tester.tap(find.byKey(const Key('consent-decline')));
      await tester.pump(const Duration(seconds: 1));
      bridge.dispose();
    });

    testWidgets('host without consent support fails closed', (tester) async {
      final (bridge, calls) = boot((m, a) => m == 'getCloudConsentStatus' ? null : respond(m, a),
          settings: {'aiProviderId': 'gemini'});
      await bridge.bootstrap();
      await openSettings(tester, bridge);
      await tester.enterText(find.widgetWithText(TextField, 'الصق مفتاح المزود هنا'), 'k-123');
      await tester.pump();
      await tester.tap(find.text('حفظ المفتاح'));
      await tester.pump(const Duration(milliseconds: 500));
      expect(calls.containsKey('saveAiApiKey'), isFalse);
      expect(find.text(bs('ar', 'consent.failed')), findsOneWidget);
      bridge.dispose();
    });
  });

  group('free-text request, document kind, job failure, scan name', () {
    test('docKind is kept only when known', () {
      expect(SuggestionVm.fromMap({'ok': true, 'docKind': 'photo'}).docKind, 'photo');
      expect(SuggestionVm.fromMap({'ok': true, 'docKind': 'weird'}).docKind, '');
      expect(SuggestionVm.fromMap(null).docKind, '');
    });

    test('text direction follows the first strong letter', () {
      expect(requestTextDirection('ملون وعلى الوجهين'), TextDirection.rtl);
      expect(requestTextDirection('color, both sides'), TextDirection.ltr);
      expect(requestTextDirection('12 ملون'), TextDirection.rtl);
      expect(requestTextDirection('123 !?'), isNull);
      expect(requestTextDirection('١٢٣ ملون'), TextDirection.rtl);
      expect(requestTextDirection('١٢٣'), isNull);
    });

    test('scan name never shows a path', () {
      expect(scanSavedName(null, '/data/scans/Scan 2026-12-01.pdf'), 'Scan 2026-12-01.pdf');
      expect(scanSavedName('a/b/Receipt.pdf', '/x/y.pdf'), 'Receipt.pdf');
      expect(scanSavedName('', ''), '');
      expect(scanSavedName('x' * 200, '').length, 80);
    });

    test('interpretPrintRequest sends trimmed text and the document hints', () async {
      final (bridge, calls) = boot((m, a) => m == 'interpretRequest' ? {'ok': true, 'values': {'colorMode': 'MONO'}, 'docKind': 'form'} : null,
          preview: {'hasSource': true, 'fileName': 'a.pdf', 'mimeType': 'application/pdf', 'totalPages': 2});
      await bridge.bootstrap();
      final r = await bridge.interpretPrintRequest('p1', '  أبيض وأسود  ');
      final a = calls['interpretRequest']!;
      expect(a['printerId'], 'p1');
      expect(a['text'], 'أبيض وأسود');
      expect(a['fileFormat'], 'pdf');
      expect(a['pageCount'], 2);
      expect(r.values, {'colorMode': 'MONO'});
      expect(r.docKind, 'form');
      expect((await bridge.interpretPrintRequest('p1', '   ')).ok, isFalse);
      bridge.dispose();
    });

    testWidgets('typing a request fills offered options only, shows the kind and undoes', (tester) async {
      final (bridge, calls) = boot((m, a) => {
            'ok': true,
            'values': {'colorMode': 'MONO', 'duplexMode': 'DUPLEX', 'paperSize': 'A3'},
            'docKind': 'receipt',
          });
      await bridge.bootstrap();
      final applied = <Map<String, String>>[];
      // The screen keeps what was applied, so Undo sees the values unchanged
      // since and puts the old ones back.
      final screen = pristine();
      String kind = '';
      await tester.pumpWidget(harness(PrintRequestField(
        bridge: bridge,
        printerId: 'p1',
        setup: setupVm(),
        readCurrent: () => screen,
        onApply: (v) {
          applied.add(v);
          screen.addAll(v);
        },
        onDocKind: (k) => kind = k,
      )));
      await tester.enterText(find.byKey(const Key('request-field')), 'ملون على الوجهين');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(calls['interpretRequest']!['text'], 'ملون على الوجهين');
      // A3 is not offered by this printer: dropped.
      expect(applied.single, {'colorMode': 'MONO', 'duplexMode': 'DUPLEX'});
      expect(kind, 'receipt');
      expect(find.text(bs('ar', 'request.done')), findsOneWidget);
      await tester.tap(find.byKey(const Key('request-undo')));
      await tester.pump();
      expect(applied.last, {'colorMode': 'AUTO', 'duplexMode': 'SIMPLEX'});
      expect(find.byKey(const Key('request-result')), findsNothing);
      await tester.pump(const Duration(milliseconds: 50));
      expect(calls['memoryDismissRequest'], {'scope': 'p1'});
      bridge.dispose();
    });

    testWidgets('a Saidi request is answered in Saidi wording, a Cairene one is not', (tester) async {
      addTearDown(DialectState.reset);
      final (bridge, _) = boot((m, a) => {
            'ok': true,
            'values': {'colorMode': 'MONO'},
          });
      await bridge.bootstrap();
      await tester.pumpWidget(harness(PrintRequestField(
        bridge: bridge,
        printerId: 'p1',
        setup: setupVm(),
        readCurrent: pristine,
        onApply: (_) {},
      )));
      await tester.enterText(find.byKey(const Key('request-field')), 'عايز اطبعها اكده دلوك');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(DialectState.effective, ArabicDialect.saidi);
      expect(find.text(kBrainSaidi['request.done']!), findsOneWidget);
      expect(find.text(bs('ar', 'request.done')), findsOneWidget);
      // Switch to Cairene and send a second request through the same widget:
      // the Cairene line shows and the Saidi one is gone.
      DialectState.setPref(ArabicDialectPref.cairene);
      await tester.enterText(find.byKey(const Key('request-field')), 'عايز اطبعها أبيض وأسود');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(DialectState.effective, ArabicDialect.cairene);
      expect(find.text('تم تحديث الإعدادات من ملاحظتك'), findsOneWidget);
      expect(find.text(kBrainSaidi['request.done']!), findsNothing);
      bridge.dispose();
    });

    testWidgets('a request the host cannot match says so and changes nothing', (tester) async {
      final (bridge, _) = boot((m, a) => {'ok': false});
      await bridge.bootstrap();
      final applied = <Map<String, String>>[];
      await tester.pumpWidget(harness(PrintRequestField(
        bridge: bridge,
        printerId: 'p1',
        setup: setupVm(),
        readCurrent: pristine,
        onApply: applied.add,
      )));
      await tester.enterText(find.byKey(const Key('request-field')), 'blah');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(applied, isEmpty);
      expect(find.text(bs('ar', 'request.none')), findsOneWidget);
      bridge.dispose();
    });

    testWidgets('document kind label shows only for known kinds', (tester) async {
      await tester.pumpWidget(harness(const DocKindLabel(languageCode: 'en', docKind: 'photo')));
      expect(find.text('Looks like a photo'), findsOneWidget);
      await tester.pumpWidget(harness(const DocKindLabel(languageCode: 'en', docKind: 'nope')));
      expect(find.byKey(const Key('doc-kind')), findsNothing);
    });

    testWidgets('failed job asks explainJobFailure and shows the help', (tester) async {
      final (bridge, calls) = boot((m, a) => {
            'ok': true,
            'faultKey': 'PAPER_EMPTY',
            'actionKeys': ['REFILL_PAPER'],
          });
      await bridge.bootstrap();
      await tester.pumpWidget(harness(FaultExplanationLine(bridge: bridge, jobId: 'job-7')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(calls['explainJobFailure']!['jobId'], 'job-7');
      expect(calls.containsKey('explainFault'), isFalse);
      expect(find.text(bs('ar', 'jobfault.title')), findsOneWidget);
      expect(find.text(faultText('ar', 'PAPER_EMPTY')), findsOneWidget);
      bridge.dispose();
    });
  });

  group('host contract follow-up', () {
    test('new document kinds are kept, unlabelled ones are dropped', () {
      for (final k in ['spreadsheet', 'slides', 'id_card']) {
        expect(SuggestionVm.fromMap({'ok': true, 'docKind': k}).docKind, k);
        expect(bs('en', 'doc.$k'), isNotEmpty);
        expect(bs('ar', 'doc.$k'), isNotEmpty);
      }
      expect(SuggestionVm.fromMap({'ok': true, 'docKind': 'hologram'}).docKind, '');
    });

    test('request text is cut at 280 and the current values are sent', () async {
      final (bridge, calls) = boot((m, a) => m == 'interpretRequest' ? {'ok': false} : null);
      await bridge.bootstrap();
      await bridge.interpretPrintRequest('p1', 'x' * 400, current: {'colorMode': 'AUTO'});
      final a = calls['interpretRequest']!;
      expect((a['text'] as String).length, 280);
      expect(a['current'], {'colorMode': 'AUTO'});
      bridge.dispose();
    });

    test('a consent grant without a provider is never sent', () async {
      final (bridge, calls) = boot((m, a) => {'ok': true});
      await bridge.bootstrap();
      final r = await bridge.setCloudConsent(accepted: true, version: 1);
      expect(r.ok, isFalse);
      expect(calls.containsKey('grantCloudConsent'), isFalse);
      await bridge.setCloudConsent(accepted: true, version: 1, providerId: 'gemini');
      expect(calls['grantCloudConsent'], {'providerId': 'gemini', 'version': 1});
      bridge.dispose();
    });

    PrintSetupVm withTray() => PrintSetupVm.fromMap({
          'defaults': {'paperSize': 'A4', 'colorMode': 'AUTO', 'duplexMode': 'SIMPLEX', 'quality': 'NORMAL'},
          'paperSizes': [{'id': 'A4', 'label': 'A4'}],
          'colorModes': [{'id': 'AUTO', 'label': 'Auto'}],
          'duplexModes': [{'id': 'SIMPLEX', 'label': 'One'}],
          'qualities': [{'id': 'NORMAL', 'label': 'Normal'}],
          'inputTrays': [{'id': 'AUTO', 'label': 'Auto'}, {'id': 'TRAY2', 'label': 'Tray 2'}],
        });

    Future<List<Map<String, String>>> typeRequest(
      WidgetTester tester,
      Map<String, dynamic> reply, {
      required bool copies,
      required bool tray,
    }) async {
      final (bridge, _) = boot((m, a) => m == 'interpretRequest' ? reply : null);
      await bridge.bootstrap();
      final applied = <Map<String, String>>[];
      await tester.pumpWidget(harness(PrintRequestField(
        bridge: bridge,
        printerId: 'p1',
        setup: withTray(),
        readCurrent: () => {...pristine(), 'copies': '1', 'paperSource': 'AUTO'},
        onApply: applied.add,
        supportsCopies: copies,
        supportsTray: tray,
      )));
      await tester.enterText(find.byKey(const Key('request-field')), '3 نسخ');
      await tester.tap(find.byKey(const Key('request-go')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      bridge.dispose();
      return applied;
    }

    testWidgets('copies and tray are applied when the screen has the controls', (tester) async {
      final applied = await typeRequest(
        tester,
        {'ok': true, 'reason': 'request', 'values': {'copies': '3', 'paperSource': 'TRAY2'}},
        copies: true,
        tray: true,
      );
      expect(applied.single, {'copies': '3', 'paperSource': 'TRAY2'});
    });

    testWidgets('copies and tray are dropped without the controls or when invalid', (tester) async {
      var applied = await typeRequest(
        tester,
        {'ok': true, 'values': {'copies': '3', 'paperSource': 'TRAY2'}},
        copies: false,
        tray: false,
      );
      expect(applied, isEmpty);
      applied = await typeRequest(
        tester,
        {'ok': true, 'values': {'copies': '0', 'paperSource': 'TRAY9'}},
        copies: true,
        tray: true,
      );
      expect(applied, isEmpty);
    });
  });

  group('what the app learned', () {
    String j(Object o) => jsonEncode(o);

    // A host with a little memory, in the real MemoryDataApi shapes. Replies
    // are JSON strings and ok is the string "true".
    dynamic memoryHost(String m, Map<Object?, Object?> a, {bool withSwitch = true}) {
      switch (m) {
        case 'memoryStats':
          return j({
            'ok': 'true',
            'examples': 2,
            'glossary': 0,
            'phrases': 1,
            'prefs': 1,
            'pastPrints': 0,
            'cache': 9,
            'audit': 1,
            'approxBytes': 1234,
            if (withSwitch) 'learningEnabled': true,
          });
        case 'memoryList':
          switch (a['kind']) {
            case 'example':
              return j({
                'ok': 'true',
                'items': [
                  {'id': 'a1', 'task': 'SETTINGS', 'input': 'two sided in color', 'output': 'DUPLEX, COLOR', 'createdAt': 1764600000000},
                  {'id': 'a2', 'task': 'SETTINGS', 'input': 'black and white', 'output': 'MONO'},
                  {'task': 'x', 'input': 'no id, dropped'},
                ],
              });
            case 'audit':
              return j({
                'ok': 'true',
                'items': [
                  {'ts': 1764600000, 'event': 'CLOUD_CALL', 'task': 'ASK', 'code': 'OK'},
                ],
              });
          }
          return j({'ok': 'true', 'items': []});
        case 'memoryPhrases':
          return j({
            'ok': true,
            'items': [
              {'id': 'ph1', 'phrase': 'ملون على الوجهين', 'settings': {'colorMode': 'COLOR', 'duplexMode': 'DUPLEX'}, 'count': 3, 'createdAt': 1764600000000},
            ],
          });
        case 'memoryPhraseDelete':
          return j({'ok': true, 'deleted': true});
        case 'memoryPhrasesReset':
        case 'memoryDismissRequest':
          return j({'ok': true});
        case 'memoryDelete':
          return j({'ok': 'true', 'deleted': true});
        case 'memoryReset':
          return j({'ok': 'true'});
        case 'memorySetLearning':
          return j({'ok': true, 'learningEnabled': false});
      }
      return null;
    }

    test('stats use the host key names and the string ok', () {
      final s = MemoryStatsVm.fromMap({
        'ok': 'true',
        'examples': 3,
        'prefs': 2,
        'pastPrints': 5,
        'glossary': 0,
        'audit': 4,
        'cache': 99,
        'learningEnabled': 'false',
      });
      expect(s.ok, isTrue);
      expect(s.counts, {'example': 3, 'pref': 2, 'history': 5, 'glossary': 0, 'audit': 4});
      expect(s.learningEnabled, isFalse);
      expect(MemoryStatsVm.fromMap({'ok': 'false'}).ok, isFalse);
      expect(MemoryStatsVm.fromMap(null).ok, isFalse);
    });

    test('each kind shows readable text, not the id', () {
      MemoryItemVm one(String kind, Map<String, Object?> m) => MemoryItemVm.fromMap(kind, m);
      final ex = one('example', {'id': 'e1', 'task': 'T', 'input': 'big font', 'output': 'LARGE'});
      expect([ex.title, ex.detail], ['big font', 'LARGE']);
      final gl = one('glossary', {'id': 'g1', 'term': 'ملون', 'canonical': 'COLOR'});
      expect([gl.title, gl.detail], ['ملون', 'COLOR']);
      final pr = one('pref', {'id': 'p1', 'key': 'duplex', 'value': 'DUPLEX', 'count': 3});
      expect([pr.title, pr.detail], ['duplex', 'DUPLEX · ×3']);
      final au = one('audit', {'ts': 1764600000, 'event': 'CLOUD_CALL', 'task': 'ASK', 'code': 'OK'});
      expect([au.title, au.detail, au.deletable], ['CLOUD_CALL', 'ASK · OK', false]);
      expect(au.when, isNotEmpty);
      final hi = one('history', {'id': 'h1', 'printerId': 'pr1', 'paper': 'A4', 'color': 'MONO', 'duplex': 'DUPLEX', 'quality': 'NORMAL', 'copies': 2});
      expect([hi.title, hi.detail], ['pr1', 'A4 · MONO · DUPLEX · NORMAL · ×2']);
      final l = MemoryListVm.fromMap('example', {'ok': 'true', 'items': [null, 4, {'id': 'x', 'input': 'y'}, {'input': 'no id'}]});
      expect(l.items.single.id, 'x');
      expect(MemoryListVm.fromMap('audit', {'ok': 'true', 'items': [{'event': 'E'}]}).items.length, 1);
    });

    test('bridge decodes JSON strings, sends confirm on reset, rejects bad kinds, bad replies and audit deletes', () async {
      final (bridge, calls) = boot((m, a) => m == 'memoryStats' ? 'not json' : memoryHost(m, a));
      await bridge.bootstrap();
      expect((await bridge.memoryStats()).ok, isFalse);
      expect(await bridge.memoryReset(), isTrue);
      expect(calls['memoryReset'], {'confirm': true});
      expect((await bridge.memoryList('secrets')).ok, isFalse);
      expect(calls.containsKey('memoryList'), isFalse);
      expect(await bridge.memoryDelete('example', 'a1'), isTrue);
      expect(calls['memoryDelete'], {'kind': 'example', 'id': 'a1'});
      expect(await bridge.memoryDelete('example', ''), isFalse);
      calls.clear();
      expect(await bridge.memoryDelete('audit', 'x'), isFalse);
      expect(calls.containsKey('memoryDelete'), isFalse);
      bridge.dispose();
    });

    test('phrases use their own host methods', () async {
      final (bridge, calls) = boot(memoryHost);
      await bridge.bootstrap();
      final l = await bridge.memoryList('phrases');
      expect(calls['memoryPhrases'], {'limit': 100, 'offset': 0});
      expect(l.items.single.title, 'ملون على الوجهين');
      expect(l.items.single.detail, 'COLOR · DUPLEX · ×3');
      expect(await bridge.memoryDelete('phrases', 'ph1'), isTrue);
      expect(calls['memoryPhraseDelete'], {'id': 'ph1'});
      expect(calls.containsKey('memoryDelete'), isFalse);
      expect(await bridge.memoryPhrasesReset(), isTrue);
      expect(calls['memoryPhrasesReset'], {'confirm': true});
      await bridge.dismissRequestProposal('p1');
      expect(calls['memoryDismissRequest'], {'scope': 'p1'});
      calls.clear();
      await bridge.dismissRequestProposal('');
      expect(calls.containsKey('memoryDismissRequest'), isFalse);
      bridge.dispose();
    });

    testWidgets('learned phrases: list, delete one, reset only phrases after confirm', (tester) async {
      final (bridge, calls) = boot(memoryHost);
      await bridge.bootstrap();
      await tester.pumpWidget(harness(MemoryScreen(bridge: bridge)));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      await tester.tap(find.text('${bs('ar', 'memory.kind.phrases')} (1)'));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 400));
      expect(find.text('ملون على الوجهين'), findsOneWidget);
      await tester.ensureVisible(find.byKey(const Key('memory-phrases-reset')));
      await tester.tap(find.byKey(const Key('memory-phrases-reset')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      await tester.tap(find.byKey(const Key('memory-phrases-cancel')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      expect(calls.containsKey('memoryPhrasesReset'), isFalse);
      await tester.tap(find.byKey(const Key('memory-phrases-reset')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      await tester.tap(find.byKey(const Key('memory-phrases-confirm')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(calls['memoryPhrasesReset'], {'confirm': true});
      expect(calls.containsKey('memoryReset'), isFalse);
      bridge.dispose();
    });

    test('a delete that matched nothing is a failure', () async {
      final (bridge, _) = boot((m, a) => m == 'memoryDelete' ? j({'ok': 'true', 'deleted': false}) : null);
      await bridge.bootstrap();
      expect(await bridge.memoryDelete('example', 'zz'), isFalse);
      bridge.dispose();
    });

    testWidgets('shows counts, lists a kind, deletes one item', (tester) async {
      final (bridge, calls) = boot(memoryHost);
      await bridge.bootstrap();
      await tester.pumpWidget(harness(MemoryScreen(bridge: bridge)));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(find.text('${bs('ar', 'memory.kind.example')} (2)'), findsOneWidget);
      expect(find.text('${bs('ar', 'memory.kind.pref')} (1)'), findsOneWidget);
      expect(find.text('${bs('ar', 'memory.kind.audit')} (1)'), findsOneWidget);
      // A kind with zero items is not listed.
      expect(find.textContaining(bs('ar', 'memory.kind.glossary')), findsNothing);
      await tester.tap(find.text('${bs('ar', 'memory.kind.example')} (2)'));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 400));
      expect(calls['memoryList']!['kind'], 'example');
      expect(find.text('two sided in color'), findsOneWidget);
      expect(find.textContaining('DUPLEX, COLOR'), findsOneWidget);
      expect(find.text('no id, dropped'), findsNothing);
      await tester.tap(find.descendant(
          of: find.byKey(const ValueKey('memory-example-a1')), matching: find.byIcon(Icons.delete_outline_rounded)));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      // Nothing is deleted until the user confirms.
      expect(calls.containsKey('memoryDelete'), isFalse);
      await tester.tap(find.byKey(const Key('memory-delete-confirm')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(calls['memoryDelete'], {'kind': 'example', 'id': 'a1'});
      bridge.dispose();
    });

    testWidgets('the activity log is shown but cannot be deleted', (tester) async {
      final (bridge, calls) = boot(memoryHost);
      await bridge.bootstrap();
      await tester.pumpWidget(harness(MemoryScreen(bridge: bridge)));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      await tester.tap(find.text('${bs('ar', 'memory.kind.audit')} (1)'));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 400));
      expect(find.text('CLOUD_CALL'), findsOneWidget);
      expect(find.byIcon(Icons.delete_outline_rounded), findsNothing);
      expect(calls.containsKey('memoryDelete'), isFalse);
      bridge.dispose();
    });

    testWidgets('reset asks first: cancel does nothing, confirm sends confirm true', (tester) async {
      final (bridge, calls) = boot(memoryHost);
      await bridge.bootstrap();
      await tester.pumpWidget(harness(MemoryScreen(bridge: bridge)));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      await tester.ensureVisible(find.byKey(const Key('memory-reset')));
      await tester.tap(find.byKey(const Key('memory-reset')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      await tester.tap(find.byKey(const Key('memory-reset-cancel')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      expect(calls.containsKey('memoryReset'), isFalse);
      await tester.tap(find.byKey(const Key('memory-reset')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      await tester.tap(find.byKey(const Key('memory-reset-confirm')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(calls['memoryReset'], {'confirm': true});
      bridge.dispose();
    });

    testWidgets('the learning switch calls the host; it is hidden when the host has none', (tester) async {
      final (bridge, calls) = boot(memoryHost);
      await bridge.bootstrap();
      await tester.pumpWidget(harness(MemoryScreen(bridge: bridge)));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      await tester.tap(find.byKey(const Key('memory-learning')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(calls['memorySetLearning'], {'enabled': false});
      bridge.dispose();

      final (other, _) = boot((m, a) => memoryHost(m, a, withSwitch: false));
      await other.bootstrap();
      await tester.pumpWidget(harness(MemoryScreen(key: const ValueKey('o'), bridge: other)));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(find.byKey(const Key('memory-learning')), findsNothing);
      other.dispose();
    });

    testWidgets('deleting one item asks first: cancel keeps it', (tester) async {
      final (bridge, calls) = boot(memoryHost);
      await bridge.bootstrap();
      await tester.pumpWidget(harness(MemoryScreen(bridge: bridge)));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      await tester.tap(find.text('${bs('ar', 'memory.kind.example')} (2)'));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 400));
      await tester.tap(find.descendant(
          of: find.byKey(const ValueKey('memory-example-a1')), matching: find.byIcon(Icons.delete_outline_rounded)));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      await tester.tap(find.byKey(const Key('memory-delete-cancel')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      expect(calls.containsKey('memoryDelete'), isFalse);
      expect(find.text('two sided in color'), findsOneWidget);
      bridge.dispose();
    });

    testWidgets('a delete that matched nothing says so and keeps the item', (tester) async {
      final (bridge, calls) = boot(
          (m, a) => m == 'memoryDelete' ? j({'ok': 'true', 'deleted': false}) : memoryHost(m, a));
      await bridge.bootstrap();
      await tester.pumpWidget(harness(MemoryScreen(bridge: bridge)));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      await tester.tap(find.text('${bs('ar', 'memory.kind.example')} (2)'));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 400));
      await tester.tap(find.descendant(
          of: find.byKey(const ValueKey('memory-example-a1')), matching: find.byIcon(Icons.delete_outline_rounded)));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      await tester.tap(find.byKey(const Key('memory-delete-confirm')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 400));
      expect(calls['memoryDelete'], {'kind': 'example', 'id': 'a1'});
      expect(find.text(bs('ar', 'memory.failed')), findsOneWidget);
      expect(find.text('two sided in color'), findsOneWidget);
      bridge.dispose();
    });

    testWidgets('a reset that fails keeps the open list, not a stuck spinner', (tester) async {
      final (bridge, calls) =
          boot((m, a) => m == 'memoryReset' ? j({'ok': false}) : memoryHost(m, a));
      await bridge.bootstrap();
      await tester.pumpWidget(harness(MemoryScreen(bridge: bridge)));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      await tester.tap(find.text('${bs('ar', 'memory.kind.example')} (2)'));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 400));
      expect(find.text('two sided in color'), findsOneWidget);
      await tester.ensureVisible(find.byKey(const Key('memory-reset')));
      await tester.tap(find.byKey(const Key('memory-reset')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      await tester.tap(find.byKey(const Key('memory-reset-confirm')));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 400));
      expect(calls['memoryReset'], {'confirm': true});
      expect(find.text(bs('ar', 'memory.failed')), findsOneWidget);
      expect(find.text('two sided in color'), findsOneWidget);
      expect(find.byType(CircularProgressIndicator), findsNothing);
      bridge.dispose();
    });

    testWidgets('a host without the methods shows "not available"', (tester) async {
      final (bridge, _) = boot((m, a) => null);
      await bridge.bootstrap();
      await tester.pumpWidget(harness(MemoryScreen(bridge: bridge)));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(find.text(bs('ar', 'memory.unavailable')), findsOneWidget);
      bridge.dispose();
    });
  });
}
