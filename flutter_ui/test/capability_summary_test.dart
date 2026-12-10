import 'dart:convert';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/capability_summary.dart';
import 'package:tolbaprint_flutter_ui/src/screens/capabilities_screen.dart';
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

    // "From the confirmed capabilities only": an attribute the engine has not
    // confirmed never reaches the sentence, even when its key is one the
    // summary knows how to word. Without this, the sentence test above would
    // stay green while an unknown capability was written as a fact.
    final unconfirmed = buildCapabilitySummary({
      'attributes': [a('duplex', 'unknown'), a('color', 'supported', 'Color')]
    }, now: now);
    expect(unconfirmed.parts.map((p) => p.fact), [CapabilityFact.color]);
    expect(summarySentence('ar', unconfirmed).contains('وجه'), isFalse);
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

  // Row 18's second half: the sentence is rebuilt when the capabilities behind
  // it change. The bridge raises its own signal when a sweep brings new
  // capabilities, and the card has to read again instead of keeping the
  // sentence the previous answer produced.
  testWidgets('row 18: a capability change rebuilds the sentence', (t) async {
    var reads = 0;
    final bridge = TolbaBridge();
    final answers = <Map<String, dynamic>?>[
      {
        'attributes': [
          a('color', 'supported', 'Mono', {'source': 'IPP', 'lastVerifiedAt': fresh})
        ]
      },
      {
        'attributes': [
          a('color', 'supported', 'Color', {'source': 'IPP', 'lastVerifiedAt': fresh})
        ]
      },
    ];
    await t.pumpWidget(MaterialApp(
      home: Scaffold(
        body: CapabilitySummaryCard(
          bridge: bridge,
          printerId: 'p1',
          localeName: 'ar',
          capabilitiesOverride: () async => answers[reads++],
        ),
      ),
    ));
    await t.pumpAndSettle();
    expect(reads, 1);
    expect(find.textContaining('أبيض وأسود فقط'), findsOneWidget);

    bridge.capabilityTick.value++;
    await t.pumpAndSettle();
    expect(reads, 2, reason: 'the card read the capabilities again');
    expect(find.textContaining('أبيض وأسود فقط'), findsNothing);
    expect(find.textContaining('طباعة ملونة وأبيض وأسود'), findsOneWidget);
  });

  // Row 19's traceability half: each phrase can be followed back to the
  // attribute it came from, carrying that attribute's own source and
  // verification day, and a phrase the engine sent without either says so
  // instead of borrowing the neighbouring phrase's source.
  testWidgets('row 19: each phrase carries its own source and day, or says none',
      (t) async {
    await t.pumpWidget(host('ar', {
      'attributes': [
        a('color', 'supported', 'Mono', {'source': 'IPP', 'lastVerifiedAt': fresh}),
        a('trays', 'supported', '2'),
      ]
    }));
    await t.pumpAndSettle();
    final trace = find.byKey(const Key('capsum-trace'));
    expect(trace, findsOneWidget);
    await t.tap(trace);
    await t.pumpAndSettle();
    expect(find.textContaining('IPP'), findsOneWidget);
    expect(find.textContaining('المصدر أو وقت التحقق غير مسجّل بعد'), findsOneWidget);
    // And the trace itself must not carry that sentence as well. The block
    // above the trace is the one place it appears; this keeps the duplicate
    // dead rather than only absent, so bringing it back fails here.
    expect(
        find.descendant(
            of: trace, matching: find.textContaining('غير مسجّل بعد')),
        findsNothing,
        reason: 'the not-recorded sentence belongs to the unsourced block, '
            'and the trace repeating it is the duplicate that made this card '
            'say the same thing twice');
  });

  // And the tile itself is guarded, not only its children: when every phrase in
  // the payload is unsourced the trace has nothing of its own to say, so it is
  // not drawn. Removing the conditional in the card builds a tile that opens
  // onto an empty list, and this is the test that fails when that happens.
  testWidgets('row 19: no trace is drawn when no phrase carries a source',
      (t) async {
    await t.pumpWidget(host('ar', {
      'attributes': [
        a('trays', 'supported', '2'),
        a('color', 'supported', 'Mono'),
      ]
    }));
    await t.pumpAndSettle();
    expect(find.byKey(const Key('capsum-trace')), findsNothing,
        reason: 'every phrase is unsourced, so the trace has nothing to add to '
            'the unsourced block and must not be built at all');
    expect(find.byKey(const Key('capsum-unsourced')), findsOneWidget,
        reason: 'the sentence still has to be said once, by the block');
    expect(find.textContaining('غير مسجّل بعد'), findsOneWidget);
  });

  // Row 19: the phrase the engine sent without a source is not left standing
  // as a fact. It stays in the sentence and the card names it as unsourced, in
  // the same view, without a tap.
  testWidgets('row 19: an unsourced phrase is not shown as a fact', (t) async {
    await t.pumpWidget(host('ar', {
      'attributes': [
        a('color', 'supported', 'Mono', {'source': 'IPP', 'lastVerifiedAt': fresh}),
        a('trays', 'supported', '2'),
      ]
    }));
    await t.pumpAndSettle();
    expect(find.byKey(const Key('capsum-unsourced')), findsOneWidget);
    final line = t.widget<Text>(find.byKey(const Key('capsum-unsourced')));
    expect(line.data, contains('2 أدراج'));
    expect(line.data, contains('المصدر أو وقت التحقق غير مسجّل بعد'));
    expect(line.data, isNot(contains('أبيض وأسود')));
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
    // 50.19: the card line shows only what it can source, so the payload the
    // host really sends carries a source and a verification time.
    await t.pumpWidget(line({
      'attributes': [
        a('duplex', 'supported', 'duplex', {'source': 'IPP', 'lastVerifiedAt': fresh})
      ]
    }, 'x'));
    await t.pumpAndSettle();
    expect(find.byKey(const Key('capsum-line')), findsOneWidget);
    await t.pumpWidget(line({'attributes': [a('duplex', 'unknown')]}, 'y'));
    await t.pumpAndSettle();
    expect(find.byKey(const Key('capsum-line')), findsNothing);
    // Same phrase, but the engine sent no source: the line says nothing rather
    // than asserting a capability nobody recorded.
    await t.pumpWidget(line({'attributes': [a('duplex', 'supported', 'duplex')]}, 'z'));
    await t.pumpAndSettle();
    expect(find.byKey(const Key('capsum-line')), findsNothing);
  });

  // Row 50.58: the row is about what the card shows, so this pumps the real
  // PrinterCard and not the summary component on its own. The card reads its
  // capabilities from the bridge, so the channel is answered here.
  // Row 14: the complaint is that the matrix is accurate and unreadable to a
  // non-technical user. The answer is one plain sentence at the top of the
  // matrix screen itself, built from the payload that screen is showing.
  group('row 14: the capabilities screen opens with the plain sentence', () {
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

    testWidgets('the sentence is on the matrix screen, above the rows',
        (t) async {
      t.view.physicalSize = const Size(900, 2400);
      t.view.devicePixelRatio = 1.0;
      addTearDown(t.view.reset);
      answer({
        'attributes': [
          a('colorModes', 'supported', 'Mono',
              {'label': 'أوضاع الألوان', 'source': 'IPP', 'lastVerifiedAt': fresh}),
        ],
      });
      await t.pumpWidget(MaterialApp(
        locale: const Locale('ar'),
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        home: CapabilitiesScreen(bridge: TolbaBridge(), printerId: 'p1'),
      ));
      await t.pumpAndSettle();

      final summary = find.byKey(const ValueKey('capabilities-summary'));
      expect(summary, findsOneWidget,
          reason: 'the matrix page itself opens with the plain sentence');
      expect(find.textContaining('أبيض وأسود فقط'), findsOneWidget);
      final row = find.text('أوضاع الألوان');
      expect(row, findsOneWidget, reason: 'the matrix row is below it');
      expect(t.getTopLeft(summary).dy, lessThan(t.getTopLeft(row).dy),
          reason: 'the sentence comes before the matrix, not after it');
    });
  });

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
        'attributes': [
          a('color', 'supported', 'Mono', {'source': 'IPP', 'lastVerifiedAt': fresh})
        ]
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

  test('the tray count follows the sources the host sends, not the first digit', () {
    String sentenceFor(String value) => summarySentence(
        'ar',
        buildCapabilitySummary({
          'attributes': [a('supportedPaperSources', 'supported', value)]
        }, now: now));

    // The host's shape is a list of source names. AUTO is the device's own "pick anything" entry
    // and names no drawer, so it is not one of the trays the sentence counts.
    expect(sentenceFor('AUTO,tray-1'), 'درج واحد');
    expect(sentenceFor('Tray 1,Tray 2,Tray 3'), '3 أدراج');
    // Only AUTO: the printer named no drawer at all, so the sentence says nothing about trays
    // instead of inventing the one the old first-digit read reported.
    expect(sentenceFor('AUTO'), '');
    // A payload stored by an older build that sent the number itself still reads as a count.
    expect(sentenceFor('2'), '2 أدراج');
  });
}
