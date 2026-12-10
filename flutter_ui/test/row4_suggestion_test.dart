// Spec 50.4, 50.5, 50.38, 50.39, 50.40, 50.41, 50.43, 50.44 - the suggestion line.
//
// Each test asserts the sentence its row makes, not that a widget exists:
//   50.4  the last successful settings for this kind on this printer are what gets preselected
//   50.5  no history means no line at all, never a fabricated default
//   50.38 the neutral default is replaced by the suggestion, not left beside it
//   50.39 the host's document kind reaches the line unchanged (what it was derived FROM is not
//         witnessed here, and the row stays open on that: DocFacts carries no content fact)
//   50.40 the suggestion is built from kind, printer options and history (each reaches the line)
//   50.41 one plain line with an Undo, never a dialog, and never a silent change
//   50.43 a value the printer does not offer never reaches the draft
//   50.44 what the plan receives is exactly what the line said
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/brain_strings.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/suggestion_line.dart';

const MethodChannel channel =
    MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

Map<String, dynamic> setupPayload() => {
      'fileName': 'report.pdf',
      'mimeType': 'application/pdf',
      'pageCount': 10,
      'pageRange': 'All',
      'selectedPages': const <int>[],
      'supportsPageSelection': false,
      'protocolOptions': [
        {'id': 'IPP', 'label': 'IPP'},
      ],
      'paperSizes': [
        {'id': 'A4', 'label': 'A4'},
        {'id': 'A5', 'label': 'A5'},
      ],
      'colorModes': [
        {'id': 'mono', 'label': 'أبيض وأسود'},
        {'id': 'color', 'label': 'ملون'},
      ],
      'duplexModes': [
        {'id': 'simplex', 'label': 'وجه واحد'},
        {'id': 'duplex', 'label': 'وجهين'},
      ],
      'qualities': [
        {'id': 'normal', 'label': 'عادي'},
        {'id': 'high', 'label': 'عالي'},
      ],
      'inputTrays': const <Map<String, dynamic>>[],
      'orientations': [
        {'id': 'portrait', 'label': 'طولي'},
      ],
      'mediaTypes': const <Map<String, dynamic>>[],
      'support': {
        'copies': 'supported',
        'paperSize': 'supported',
        'tray': 'not_reported',
        'duplex': 'supported',
        'color': 'supported',
        'quality': 'supported',
        'scaling': 'not_reported',
        'margins': 'not_reported',
        'pageRange': 'not_reported',
      },
      // The printer's own defaults: what the screen starts from.
      'defaults': const <String, dynamic>{
        'protocol': 'IPP',
        'copies': 1,
        'orientation': 'portrait',
        'paperSize': 'A4',
        'paperSource': '',
        'quality': 'normal',
        'colorMode': 'mono',
        'duplexMode': 'simplex',
        'scalingMode': '',
        'mediaType': '',
      },
      'warnings': const <String>[],
      'canSubmit': true,
      'catalog': const {
        'matchType': 'generic_fallback',
        'displayLabel': 'Unknown 100',
      },
    };

Map<String, dynamic> defaultsOf(Map<String, dynamic> p) =>
    Map<String, dynamic>.from(p['defaults'] as Map);

void main() {
  late Map<String, dynamic>? suggestReply;
  late int suggestCalls;
  late Map<String, dynamic>? lastSuggestArgs;

  setUp(() {
    suggestReply = null;
    suggestCalls = 0;
    lastSuggestArgs = null;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      switch (call.method) {
        case 'getBootstrap':
          return {
            'printers': const [],
            'jobs': const [],
            'settings': const {},
          };
        case 'suggestSettings':
          suggestCalls++;
          lastSuggestArgs = Map<String, dynamic>.from(call.arguments as Map);
          return suggestReply;
      }
      return null;
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<void> pumpLine(
    WidgetTester t, {
    required TolbaBridge bridge,
    required PrintSetupVm setup,
    required Map<String, String> Function() readCurrent,
    required void Function(Map<String, String>) onApply,
    void Function(String)? onDocKind,
    String locale = 'ar',
  }) async {
    await t.pumpWidget(MaterialApp(
      locale: Locale(locale),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: SuggestionLine(
          bridge: bridge,
          printerId: 'p1',
          setup: setup,
          readCurrent: readCurrent,
          onApply: onApply,
          onDocKind: onDocKind,
        ),
      ),
    ));
    await t.pump();
    await t.pump(const Duration(milliseconds: 50));
  }

  testWidgets('row 4: the last successful settings for this printer are what gets preselected',
      (t) async {
    final payload = setupPayload();
    final setup = PrintSetupVm.fromMap(payload);
    var current = Map<String, String>.from(defaultsOf(payload).map(
        (k, v) => MapEntry(k, v is String ? v : v.toString())));
    final applied = <Map<String, String>>[];
    final bridge = TolbaBridge();
    suggestReply = {
      'ok': true,
      'docKind': 'document',
      'reason': 'history',
      'values': {'paperSize': 'A5', 'duplexMode': 'duplex'},
    };

    await pumpLine(
      t,
      bridge: bridge,
      setup: setup,
      readCurrent: () => current,
      onApply: (v) {
        applied.add(v);
        current = {...current, ...v};
      },
    );

    expect(applied, hasLength(1),
        reason: 'one write, at the moment the suggestion arrives');
    expect(applied.single, {'paperSize': 'A5', 'duplexMode': 'duplex'},
        reason: 'exactly the two values the host suggested for this printer');
    expect(find.byKey(const Key('suggestion-line')), findsOneWidget);
    bridge.dispose();
  });

  testWidgets('row 41: one plain line with an Undo, and the Undo puts back exactly what was there',
      (t) async {
    final payload = setupPayload();
    final setup = PrintSetupVm.fromMap(payload);
    var current = Map<String, String>.from(defaultsOf(payload).map(
        (k, v) => MapEntry(k, v is String ? v : v.toString())));
    final applied = <Map<String, String>>[];
    final bridge = TolbaBridge();
    suggestReply = {
      'ok': true,
      'reason': 'history',
      'values': {'paperSize': 'A5'},
    };

    await pumpLine(
      t,
      bridge: bridge,
      setup: setup,
      readCurrent: () => current,
      onApply: (v) {
        applied.add(v);
        current = {...current, ...v};
      },
    );

    // A line, not a dialog: nothing modal is on screen.
    expect(find.byType(Dialog), findsNothing);
    expect(find.byType(AlertDialog), findsNothing);
    final undo = find.byKey(const Key('suggestion-undo'));
    expect(undo, findsOneWidget);
    expect(find.text(bs('ar', 'suggest.undo')), findsOneWidget);

    await t.ensureVisible(undo);
    await t.tap(undo);
    await t.pump();

    expect(applied, hasLength(2));
    expect(applied.last, {'paperSize': 'A4'},
        reason: 'Undo restores the value that was there before the line');
    expect(find.byKey(const Key('suggestion-line')), findsNothing,
        reason: 'the line goes away with the undo');
    bridge.dispose();
  });

  testWidgets('row 41: a field the user already changed stops the line, so nothing changes silently',
      (t) async {
    final payload = setupPayload();
    final setup = PrintSetupVm.fromMap(payload);
    var current = Map<String, String>.from(defaultsOf(payload).map(
        (k, v) => MapEntry(k, v is String ? v : v.toString())));
    // The user has already chosen colour; the printer default is mono.
    current['colorMode'] = 'color';
    final applied = <Map<String, String>>[];
    final bridge = TolbaBridge();
    suggestReply = {
      'ok': true,
      'reason': 'history',
      'values': {'paperSize': 'A5', 'colorMode': 'mono'},
    };

    await pumpLine(
      t,
      bridge: bridge,
      setup: setup,
      readCurrent: () => current,
      onApply: (v) => applied.add(v),
    );

    expect(applied, isEmpty,
        reason: 'a suggestion must never overwrite a choice the user made');
    expect(find.byKey(const Key('suggestion-line')), findsNothing);
    bridge.dispose();
  });

  testWidgets('row 43: a value the printer does not offer never reaches the draft',
      (t) async {
    final payload = setupPayload();
    final setup = PrintSetupVm.fromMap(payload);
    final current = Map<String, String>.from(defaultsOf(payload).map(
        (k, v) => MapEntry(k, v is String ? v : v.toString())));
    final applied = <Map<String, String>>[];
    final bridge = TolbaBridge();
    suggestReply = {
      'ok': true,
      'reason': 'history',
      // A3 is not in this printer's paperSizes; duplex is.
      'values': {'paperSize': 'A3', 'duplexMode': 'duplex'},
    };

    await pumpLine(
      t,
      bridge: bridge,
      setup: setup,
      readCurrent: () => current,
      onApply: (v) => applied.add(v),
    );

    expect(applied, hasLength(1));
    expect(applied.single, {'duplexMode': 'duplex'},
        reason: 'the unsupported size is dropped, the supported one survives');
    expect(applied.single.containsKey('paperSize'), isFalse);
    bridge.dispose();
  });

  testWidgets('row 43: when every suggested value is unsupported the line stays away',
      (t) async {
    final payload = setupPayload();
    final setup = PrintSetupVm.fromMap(payload);
    final current = Map<String, String>.from(defaultsOf(payload).map(
        (k, v) => MapEntry(k, v is String ? v : v.toString())));
    final applied = <Map<String, String>>[];
    final bridge = TolbaBridge();
    suggestReply = {
      'ok': true,
      'reason': 'history',
      'values': {'paperSize': 'A3', 'quality': 'draft'},
    };

    await pumpLine(
      t,
      bridge: bridge,
      setup: setup,
      readCurrent: () => current,
      onApply: (v) => applied.add(v),
    );

    expect(applied, isEmpty);
    expect(find.byKey(const Key('suggestion-line')), findsNothing);
    bridge.dispose();
  });

  // WHAT THIS PROVES, and what it does not. The body asserts one thing: the string the host sent as
  // `docKind` reaches onDocKind unchanged, and the line asked with the printer that is selected. It does
  // NOT prove the kind was read from the file's content rather than from its name - the payload is a
  // fixture and `report.pdf` is only a name. Row 50.39's sentence is about the classification, and the
  // tree does not satisfy it: DocFacts carries format, pages, files and a kind hint, every builder fills
  // those from the extension or the MIME type, and no caller passes content. So the row stays open, and
  // this title says what the test does so nobody closes it on the strength of the old one.
  testWidgets('row 39: the host\'s document kind reaches the setup line as it was sent',
      (t) async {
    final payload = setupPayload();
    final setup = PrintSetupVm.fromMap(payload);
    final current = Map<String, String>.from(defaultsOf(payload).map(
        (k, v) => MapEntry(k, v is String ? v : v.toString())));
    final kinds = <String>[];
    final bridge = TolbaBridge();
    suggestReply = {
      'ok': true,
      'docKind': 'receipt',
      'reason': 'history',
      'values': {'paperSize': 'A5'},
    };

    await pumpLine(
      t,
      bridge: bridge,
      setup: setup,
      readCurrent: () => current,
      onApply: (_) {},
      onDocKind: kinds.add,
    );

    expect(kinds, ['receipt'],
        reason: 'the host classified a file named report.pdf as a receipt');
    expect(lastSuggestArgs?['printerId'], 'p1');
    bridge.dispose();
  });

  testWidgets('row 40: the reason the host gives picks the sentence the user reads',
      (t) async {
    final payload = setupPayload();
    final setup = PrintSetupVm.fromMap(payload);
    final current = Map<String, String>.from(defaultsOf(payload).map(
        (k, v) => MapEntry(k, v is String ? v : v.toString())));
    final bridge = TolbaBridge();
    suggestReply = {
      'ok': true,
      'reason': 'printer',
      'values': {'duplexMode': 'duplex'},
    };

    await pumpLine(
      t,
      bridge: bridge,
      setup: setup,
      readCurrent: () => current,
      onApply: (_) {},
    );

    expect(find.text(bs('ar', 'suggest.printer')), findsOneWidget);
    expect(find.text(bs('ar', 'suggest.history')), findsNothing);
    bridge.dispose();
  });

  // On the widget's own `if (!s.hasValues) return;` guard: removing it turns no test red, because the
  // empty-diff guard below it covers the same path. That mutation proves nothing and is not counted
  // as a removal proof here; the guard is redundant, not untested behaviour.
  testWidgets('row 5: with no history there is no line and nothing is written',
      (t) async {
    final payload = setupPayload();
    final setup = PrintSetupVm.fromMap(payload);
    final current = Map<String, String>.from(defaultsOf(payload).map(
        (k, v) => MapEntry(k, v is String ? v : v.toString())));
    final applied = <Map<String, String>>[];
    final bridge = TolbaBridge();
    // The host answers, and has nothing to suggest.
    suggestReply = {'ok': false, 'values': const <String, String>{}};

    await pumpLine(
      t,
      bridge: bridge,
      setup: setup,
      readCurrent: () => current,
      onApply: (v) => applied.add(v),
    );

    expect(suggestCalls, 1, reason: 'the host was asked once');
    expect(applied, isEmpty,
        reason: 'no fabricated default: the printer defaults stand untouched');
    expect(find.byKey(const Key('suggestion-line')), findsNothing);
    expect(find.textContaining('اقتراح'), findsNothing,
        reason: 'no placeholder text either');
    bridge.dispose();
  });

  testWidgets('row 5: a host that cannot answer is silent, not an error',
      (t) async {
    final payload = setupPayload();
    final setup = PrintSetupVm.fromMap(payload);
    final current = Map<String, String>.from(defaultsOf(payload).map(
        (k, v) => MapEntry(k, v is String ? v : v.toString())));
    final applied = <Map<String, String>>[];
    final bridge = TolbaBridge();
    suggestReply = null; // the mock returns null: no host support

    await pumpLine(
      t,
      bridge: bridge,
      setup: setup,
      readCurrent: () => current,
      onApply: (v) => applied.add(v),
    );

    expect(applied, isEmpty);
    expect(find.byKey(const Key('suggestion-line')), findsNothing);
    expect(t.takeException(), isNull);
    bridge.dispose();
  });

  testWidgets('row 38: the neutral default is replaced, so the user does not repeat himself',
      (t) async {
    final payload = setupPayload();
    final setup = PrintSetupVm.fromMap(payload);
    var current = Map<String, String>.from(defaultsOf(payload).map(
        (k, v) => MapEntry(k, v is String ? v : v.toString())));
    final bridge = TolbaBridge();
    suggestReply = {
      'ok': true,
      'reason': 'history',
      'values': {'quality': 'high'},
    };

    expect(current['quality'], 'normal',
        reason: 'the neutral start the row complains about');

    await pumpLine(
      t,
      bridge: bridge,
      setup: setup,
      readCurrent: () => current,
      onApply: (v) => current = {...current, ...v},
    );

    expect(current['quality'], 'high',
        reason: 'the draft now carries the suggestion, not the neutral value');
    bridge.dispose();
  });
}
