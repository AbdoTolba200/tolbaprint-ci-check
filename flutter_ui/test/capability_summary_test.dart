import 'dart:convert';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/capability_summary.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/capability_summary_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart';

// The host's shape, not the reader's: FlutterUiBridgeMapper.printerCapabilities sends
// key/label/value/state/source/lastVerifiedAt/confidence. The old helper here invented id/name and
// verifiedAt, so every test in this file passed while the reader dropped every attribute the app
// actually sent. Source and time are blank unless a test sets them, which is the "engine said
// nothing" case the trace rules are about.
Map<String, dynamic> a(String key, String state, [String value = '', Map<String, dynamic> extra = const {}]) =>
    {
      'key': key,
      'label': key,
      'value': value,
      'state': state,
      'source': '',
      'lastVerifiedAt': 0,
      'confidence': 'CONFIRMED',
      ...extra,
    };

void main() {
  final now = DateTime.utc(2026, 12, 4);
  final fresh = now.subtract(const Duration(days: 1)).millisecondsSinceEpoch;

  test('row 15: sentence from confirmed capabilities only', () {
    final s = buildCapabilitySummary({
      'attributes': [
        a('color', 'supported', 'Mono'),
        a('paper', 'supported', 'A4, A5'),
        a('trays', 'supported', '1 tray'),
        a('duplex', 'unsupported'),
      ]
    }, now: now);
    expect(summarySentence('ar', s), 'أبيض وأسود فقط، ورق A4 وA5، درج واحد، طباعة على وجه واحد');
    expect(summarySentence('en', s),
        'Black and white only, Paper A4 and A5, one tray, one-sided printing');
  });

  test('row 16: an unknown attribute is omitted, never written as a negation', () {
    final s = buildCapabilitySummary({
      'attributes': [
        a('color', 'supported', 'Color, Mono'),
        a('duplex', 'unknown'),
        a('paper', 'UNKNOWN', 'A4'),
        a('trays', 'reported', '2'),
      ]
    }, now: now);
    expect(s.parts.map((p) => p.fact), [CapabilityFact.color]);
    final text = summarySentence('ar', s);
    expect(text.contains('وجه واحد'), isFalse);
    expect(text.contains('فقط'), isFalse);
  });

  test('row 18/19: verification time, staleness and per-part trace', () {
    final s = buildCapabilitySummary({
      'attributes': [
        a('color', 'supported', 'Color', {'source': 'IPP', 'lastVerifiedAt': fresh}),
        a('duplex', 'supported', 'duplex'),
      ]
    }, now: now);
    expect(s.parts[0].traceable, isTrue);
    expect(s.parts[1].traceable, isFalse, reason: 'no source or time from the engine');
    expect(s.stale, isFalse);
    final old = now.subtract(const Duration(days: 30)).millisecondsSinceEpoch;
    final s2 = buildCapabilitySummary({
      'attributes': [a('color', 'supported', 'Color', {'source': 'IPP', 'lastVerifiedAt': old})]
    }, now: now);
    expect(s2.stale, isTrue);
  });

  test('row 14: nothing confirmed gives an empty summary', () {
    expect(buildCapabilitySummary(null).isEmpty, isTrue);
    expect(buildCapabilitySummary({'attributes': []}).isEmpty, isTrue);
  });

  // The payload the host really sends. This file is FlutterUiBridgeMapper.printerCapabilities' own
  // output for one printer - key/label/value/state/source/lastVerifiedAt/confidence inside
  // attributes, and confidenceSummary beside it - not a map written by hand to fit the reader. The
  // reader's old id/name keys turned it into an empty summary while every other test here passed.
  //
  // Its duplex attribute is the second half: the host sends state SUPPORTED with the value "NONE",
  // because SUPPORTED means "this attribute has a value", not "this printer does it". Reading the
  // state alone made the card claim two-sided printing for a one-sided printer.
  test('row 15: the host\'s own payload becomes the sentence', () {
    final caps = jsonDecode(
        File('test/fixtures/host_printer_capabilities.json').readAsStringSync()) as Map<String, dynamic>;
    final s = buildCapabilitySummary(caps, now: DateTime.utc(2025, 12, 5));
    expect(summarySentence('ar', s),
        'أبيض وأسود فقط، ورق A4 وA5، درج واحد، طباعة على وجه واحد');
    expect(s.parts.map((p) => p.attributeId).toList(), [
      'supportedColorModes',
      'supportedPaperSizes',
      'supportedPaperSources',
      'supportedDuplexModes',
    ]);
    expect(s.parts.every((p) => p.traceable), isTrue,
        reason: "every part must carry the host's source and its lastVerifiedAt, which is the key "
            'the host actually sends');
    expect(s.stale, isFalse);
  });

  Widget host(String loc, Map<String, dynamic>? caps, {VoidCallback? open}) => MaterialApp(
        home: Scaffold(
          body: Directionality(
            textDirection: loc == 'ar' ? TextDirection.rtl : TextDirection.ltr,
            child: CapabilitySummaryCard(
              bridge: TolbaBridge(),
              printerId: 'p1',
              localeName: loc,
              onOpenDetails: open,
              capabilitiesOverride: () async => caps,
            ),
          ),
        ),
      );

  testWidgets('row 17: card shows the sentence, last verified, and opens details', (t) async {
    var opened = 0;
    await t.pumpWidget(host('ar', {
      'attributes': [a('color', 'supported', 'Mono', {'source': 'IPP', 'lastVerifiedAt': fresh})]
    }, open: () => opened++));
    await t.pumpAndSettle();
    expect(find.byKey(const Key('capsum-sentence')), findsOneWidget);
    expect(find.textContaining('آخر تحقق'), findsOneWidget);
    await t.tap(find.byKey(const Key('capsum-details')));
    expect(opened, 1);
  });

  testWidgets('row 14: no confirmed data shows a note, not a sentence', (t) async {
    await t.pumpWidget(host('ar', null));
    await t.pumpAndSettle();
    expect(find.byKey(const Key('capsum-none')), findsOneWidget);
    expect(find.byKey(const Key('capsum-sentence')), findsNothing);
  });

  testWidgets('row 58: the card line shows the sentence, and nothing when unknown', (t) async {
    Widget line(Map<String, dynamic>? c, String id) => MaterialApp(
        home: Scaffold(
            body: CapabilitySummaryCard(
                key: ValueKey(id), bridge: TolbaBridge(), printerId: 'p', localeName: 'ar', line: true,
                capabilitiesOverride: () async => c)));
    await t.pumpWidget(line({'attributes': [a('duplex', 'supported', 'duplex')]}, 'x'));
    await t.pumpAndSettle();
    expect(find.byKey(const Key('capsum-line')), findsOneWidget);
    await t.pumpWidget(line({'attributes': [a('duplex', 'unknown')]}, 'y'));
    await t.pumpAndSettle();
    expect(find.byKey(const Key('capsum-line')), findsNothing);
  });

  // Row 50.58: the row is about what the card shows, so this pumps the real
  // PrinterCard and not the summary component on its own. The card reads its
  // capabilities from the bridge, so the channel is answered here.
  group('row 58: the printer card itself carries the line', () {
    const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

    void answer(Map<String, dynamic>? caps) {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'getPrinterCapabilities') return caps;
        return null;
      });
    }

    tearDown(() {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    });

    PrinterSummaryVm vm(String id) => PrinterSummaryVm(
          id: id,
          displayName: 'طابعة $id',
          vendor: 'HP',
          model: 'LaserJet 400',
          family: 'laser',
          imageUrl: '',
          imageAssetKey: '',
          onlineState: 'ONLINE',
          readinessState: 'READY',
          confidenceLabel: 'مؤكد',
          confidenceScore: 1,
          connectionKind: 'network',
          primaryProtocol: 'ipp',
          ipAddress: '192.168.1.20',
          lastSeenText: 'الآن',
          hasConsumables: false,
          hasTrayData: false,
          hasLiveStatus: true,
          catalogMatchType: '',
          catalogMatchConfidence: 0,
          catalogDisplayLabel: '',
          visualRepresentative: false,
        );

    Widget card(String id) => MaterialApp(
          theme: buildTolbaTheme(Brightness.light),
          locale: const Locale('ar'),
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          supportedLocales: AppLocalizations.supportedLocales,
          home: Scaffold(
            body: SingleChildScrollView(
              child: PrinterCard(
                printer: vm(id),
                actions: PrinterCardActions(bridge: TolbaBridge()),
              ),
            ),
          ),
        );

    testWidgets('confirmed capabilities put the sentence on the card',
        (t) async {
      answer({
        'attributes': [a('color', 'supported', 'Mono')]
      });
      await t.pumpWidget(card('p1'));
      await t.pumpAndSettle();
      expect(find.byKey(const Key('card-capsum-p1')), findsOneWidget);
      expect(find.byKey(const Key('capsum-line')), findsOneWidget);
      expect(find.textContaining('أبيض وأسود'), findsOneWidget);
    });

    testWidgets('nothing confirmed draws no line on the card', (t) async {
      answer({
        'attributes': [a('color', 'unknown')]
      });
      await t.pumpWidget(card('p2'));
      await t.pumpAndSettle();
      expect(find.byKey(const Key('capsum-line')), findsNothing);
    });
  });
}
