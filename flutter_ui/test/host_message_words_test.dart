import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/host_message_words.dart';
import 'package:tolbaprint_flutter_ui/src/screens/diagnostics_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/preview_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/banner.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart' show isolateBidiRuns;

/// The host sends a key; the screen words it in the language the person is reading in.
///
/// "PDF preview is ready" used to be the host's English sentence drawn on an Arabic screen, and the diagnostics card
/// had the same shape. The host knows what happened to the file and nothing about the reader's language, so it now
/// sends a key beside the sentence and the screen words the key (host_message_words.dart).
///
/// What this covers: the table has both languages for every key, an unknown or empty key falls back to the host's own
/// text rather than a blank, and both screens draw the worded sentence - the preview in Arabic and in English, the
/// diagnostics card in Arabic.
///
/// What it does not cover: the Kotlin that now sends the key. This machine cannot compile it; CI runs it, and the
/// fallback here is what keeps an older host working if the two ever disagree.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

const String _hostEnglish = 'Real PDF preview is ready. You can select exact pages.';
const String _arPreview = 'معاينة PDF جاهزة. يمكنك اختيار الصفحات بدقة.';


/// The host source, found by walking up from the test's working directory (flutter_ui/). A witness that cannot find
/// it fails loudly rather than passing quietly: a scan that finds nothing would otherwise "prove" there are no
/// empty-key sites anywhere.
String _hostSource() {
  var dir = Directory.current;
  for (var i = 0; i < 6; i++) {
    final candidate = File('${dir.path}/app/src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt');
    if (candidate.existsSync()) return candidate.readAsStringSync();
    if (dir.parent.path == dir.path) break;
    dir = dir.parent;
  }
  fail('the host source FlutterFrontendActivity.kt was not found above ${Directory.current.path}, so this witness '
      'cannot say which sites send an empty key');
}

/// The body of one `userMessageKey = when { ... }` block, by brace matching from its opening brace. [from] is where
/// the search starts, so the second block in the file is read as the second block rather than as the first one again.
String _whenBlock(String source, String marker, {int from = 0}) {
  final start = source.indexOf(marker, from);
  expect(start, greaterThanOrEqualTo(0), reason: 'the host no longer carries $marker');
  var depth = 0;
  var opened = false;
  for (var i = start; i < source.length; i++) {
    final c = source[i];
    if (c == '{') {
      depth++;
      opened = true;
    } else if (c == '}') {
      depth--;
      if (opened && depth == 0) return source.substring(start, i + 1);
    }
  }
  fail('the block starting at $marker never closes');
}

void _pinEmptyKeySites() {
  final host = _hostSource();
  const marker = 'userMessageKey = when {';
  final first = host.indexOf(marker);
  final second = host.indexOf(marker, first + 1);
  final blocks = <String, String>{
    'preview': _whenBlock(host, marker),
    'diagnostics': _whenBlock(host, marker, from: second),
  };
  // Two blocks in the file, and both are read here: the preview session's and the diagnostics snapshot's.
  expect(marker.allMatches(host).length, 2,
      reason: 'a third site that words a message must be read here too, not added and left unwatched');
  expect(blocks.length, 2);

  var emptySites = 0;
  for (final entry in blocks.entries) {
    final body = entry.value;
    // Every key the host can send must have a sentence in this table, or the screen silently falls back to the
    // host's own words - the defect this whole change removes.
    for (final m in RegExp(r'"((?:preview|diagnostics)\.[A-Za-z]+)"').allMatches(body)) {
      final key = m.group(1)!;
      expect(hostMessageWords.containsKey(key), isTrue,
          reason: 'the host sends $key and this table has no sentence for it');
    }
    emptySites += RegExp(r'->\s*""').allMatches(body).length;
  }
  // Two sites are allowed to send an empty key, and each is a sentence this build cannot word better than the host:
  // the text-page preview's message carries its own page count, and the device's own status text is the device's
  // words. A third empty site is a decision nobody made, so it fails here rather than quietly showing English.
  expect(emptySites, 2,
      reason: 'the number of empty-key sites changed. If the new one is deliberate, add its reason here; if it is '
          'not, it will show the host sentence on a screen in the other language');
  expect(blocks['preview']!.contains('textLayout != null -> ""'), isTrue,
      reason: 'the text-page preview is one of the two sites allowed to send an empty key');
  expect(blocks['diagnostics']!.contains('printer.lastStatusDetails.isNotBlank() -> ""'), isTrue,
      reason: 'the device\'s own status text is the other site allowed to send an empty key');
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  test('every keyed sentence exists in both languages, and the two are not the same text', () {
    expect(hostMessageWords, isNotEmpty);
    hostMessageWords.forEach((key, words) {
      final ar = words['ar'] ?? '';
      final en = words['en'] ?? '';
      expect(ar.trim(), isNotEmpty, reason: '$key has no Arabic');
      expect(en.trim(), isNotEmpty, reason: '$key has no English');
      expect(ar, isNot(en), reason: '$key is the same sentence in both languages');
    });
  });

  test('the host sends only keys this table words, and the empty-key sites are the two named ones', () {
    _pinEmptyKeySites();
  });

  test('a key this build does not know falls back to the host text, and nothing is blanked', () {
    expect(hostMessageWord('ar', 'preview.someFutureKey'), isNull);
    expect(hostMessageWord('ar', ''), isNull);
    expect(hostMessageWord('ar', '   '), isNull);
    expect(hostMessageText('ar', 'preview.someFutureKey', 'host words'), 'host words');
    expect(hostMessageText('ar', '', 'host words'), 'host words');
    // A known key in a language the table does not carry still answers with English, never with a blank.
    expect(hostMessageText('fr', 'preview.pdfReady', 'host words'), contains('PDF'));
  });

  Map<String, dynamic> previewPayload() => <String, dynamic>{
        'hasSource': true,
        'previewKind': 'pdf_single',
        'fileName': 'report-q4.pdf',
        'mimeType': 'application/pdf',
        'sizeBytes': 184320,
        'pageSelectionSupported': true,
        'totalPages': 6,
        'selectedPages': const <int>[1, 2, 3],
        'pageRange': '1-3',
        'canSubmit': true,
        'previewAvailable': true,
        // The host's own English sentence, and the key beside it. The screen must use the key.
        'userMessage': _hostEnglish,
        'userMessageKey': 'preview.pdfReady',
        'technicalMessage': '',
      };

  Future<void> pumpPreview(WidgetTester tester, String locale) async {
    tester.view.physicalSize = const Size(900, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      switch (call.method) {
        case 'getPrinters':
          return <dynamic>[];
        case 'getJobs':
          return <dynamic>[];
        case 'getDiscoveryState':
          return <String, dynamic>{'phase': 'idle'};
        case 'getPreviewState':
          return previewPayload();
        default:
          return null;
      }
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    await bridge.refreshPreviewState(silent: true);
    await tester.pumpWidget(MaterialApp(
      locale: Locale(locale),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(body: PreviewScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    addTearDown(() {});
    _bridgesToDispose.add(bridge);
  }

  testWidgets('the Arabic preview screen words the key, and never shows the host English sentence',
      (tester) async {
    await pumpPreview(tester, 'ar');
    // Drawn through BidiText, which wraps the Latin run ("PDF") in isolates so it keeps its order inside the Arabic
    // line; the rendered string therefore carries those invisible marks, and the expectation is built the same way.
    expect(find.text(isolateBidiRuns(_arPreview)), findsOneWidget,
        reason: 'the Arabic sentence for the key must be what the screen draws');
    expect(find.text(_hostEnglish), findsNothing,
        reason: 'the host sentence is the defect this replaces');
    await _disposeBridges(tester);
  });

  testWidgets('the English preview screen words the same key in English', (tester) async {
    await pumpPreview(tester, 'en');
    expect(find.text(_hostEnglish), findsOneWidget);
    expect(find.text(isolateBidiRuns(_arPreview)), findsNothing);
    await _disposeBridges(tester);
  });

  testWidgets('the Arabic diagnostics card words the key instead of the host English sentence', (tester) async {
    tester.view.physicalSize = const Size(900, 4000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    const hostSentence = 'Printer appears offline. Check power, network cable/Wi-Fi, and endpoint availability.';
    const arSentence = 'الطابعة تبدو غير متصلة. تحقق من الطاقة وكابل الشبكة أو Wi-Fi ومن صلاحية العنوان.';
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      switch (call.method) {
        case 'getBootstrap':
          return <String, dynamic>{
            'printers': <dynamic>[
              <String, dynamic>{
                'id': 'p1',
                'displayName': 'Office HP',
                'vendor': 'HP',
                'model': 'M404',
                'onlineState': 'OFFLINE',
                'readinessState': 'UNKNOWN',
                'connectionKind': 'network',
                'ipAddress': '10.0.0.5',
              },
            ],
            'jobs': <dynamic>[],
            'settings': const <String, dynamic>{},
          };
        case 'getPrinters':
          return <dynamic>[
            <String, dynamic>{
              'id': 'p1',
              'displayName': 'Office HP',
              'vendor': 'HP',
              'model': 'M404',
              'onlineState': 'OFFLINE',
              'readinessState': 'UNKNOWN',
              'connectionKind': 'network',
              'ipAddress': '10.0.0.5',
            },
          ];
        case 'getJobs':
          return <dynamic>[];
        case 'getDiscoveryState':
          return <String, dynamic>{'phase': 'idle'};
        case 'getPrinterDiagnostics':
          return <String, dynamic>{
            'userMessage': hostSentence,
            'userMessageKey': 'diagnostics.offline',
            'likelyCause': '',
            'suggestedSteps': <dynamic>[],
            'domains': <dynamic>[],
            'technical': '',
          };
        default:
          return null;
      }
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    bridge.selectPrinter('p1');
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(body: DiagnosticsScreen(bridge: bridge)),
    ));
    await tester.pump();
    await tester.pump(const Duration(seconds: 1));
    await tester.pump(const Duration(seconds: 1));

    final cardBanner = find.byType(InlineBanner).first;
    expect(find.descendant(of: cardBanner, matching: find.text(isolateBidiRuns(arSentence))), findsOneWidget,
        reason: 'the diagnostics card must word the key in Arabic');
    expect(find.descendant(of: cardBanner, matching: find.textContaining(hostSentence)), findsNothing,
        reason: 'the host English sentence must not reach the card');
    // The same payload's message is repeated lower down by TolbaBridge.detailsFor in a "User diagnostics" row, and
    // that row now words it from the same key (diagnostic_row_language_test.dart covers the row itself). So this is
    // the whole screen, not just the card: no English sentence of the host's is left anywhere on it.
    expect(find.textContaining(hostSentence), findsNothing,
        reason: 'the host English sentence must not be anywhere on the Arabic screen');
    bridge.dispose();
  });
}

final List<TolbaBridge> _bridgesToDispose = <TolbaBridge>[];

Future<void> _disposeBridges(WidgetTester tester) async {
  // The bridge polls on a timer: tear the tree down and cancel it inside the body,
  // or the binding reports a pending timer instead of this test's result.
  await tester.pumpWidget(const SizedBox());
  for (final b in _bridgesToDispose) {
    b.dispose();
  }
  _bridgesToDispose.clear();
}
