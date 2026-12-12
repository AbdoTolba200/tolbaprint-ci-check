import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations_ar.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations_en.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/preview_screen.dart';

/// The Arabic range hint now teaches a word the field takes, and shows the English one as an accepted alternative.
///
/// The hint used to read "All أو 1-3,6" in Arabic: the only word it taught a reader was an English token. The field
/// always took the Arabic word too - PrintDocumentHelper.parsePageRange compares the trimmed text against "all" and
/// «الكل» - so the sentence was the thing that was wrong, not the parser. This asserts the sentence: the Arabic word
/// comes first, and "All" appears quoted as an alternative rather than as the instruction.
///
/// What this covers: the two hint strings as the app builds them, and that the preview screen hands its range field
/// the Arabic one. A hint is not painted while the field has text, so the screen assertion reads the field's own
/// decoration - the string the screen gave it - rather than painted pixels, and it is named as such here.
///
/// What it does not cover: that the Kotlin parser accepts «الكل». That is a JVM test in the same patch
/// (PageSelectionLogicTest), which CI runs and this machine cannot.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  Map<String, dynamic> previewPayload() => <String, dynamic>{
        'hasSource': true,
        'previewKind': 'pdf',
        'fileName': 'report-q4.pdf',
        'mimeType': 'application/pdf',
        'sizeBytes': 184320,
        'pageSelectionSupported': true,
        'totalPages': 6,
        'selectedPages': const <int>[1, 2, 3],
        'pageRange': '1-3',
        'canSubmit': true,
        'previewAvailable': true,
        'userMessage': '',
        'technicalMessage': '',
      };

  void mockHost() {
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
  }

  /// The property the defect fails: the Arabic word is taught first, and the English one is offered as an accepted
  /// alternative in quotes.
  void expectTeachesArabicFirst(String hint) {
    expect(hint.contains('«الكل»'), isTrue, reason: 'the hint must teach the Arabic word: $hint');
    expect(hint.contains('"All"'), isTrue, reason: 'the English token must still be shown as accepted, in quotes: $hint');
    expect(hint.indexOf('«الكل»'), lessThan(hint.indexOf('"All"')),
        reason: 'the Arabic word must come first, the English one as the alternative: $hint');
    // The old shape: the English token standing alone as the instruction.
    expect(hint.startsWith('All '), isFalse, reason: 'the hint must not lead with the English-only token: $hint');
  }

  test('both Arabic range hints teach «الكل» first and show "All" as the accepted alternative', () {
    final ar = AppLocalizationsAr();
    expectTeachesArabicFirst(ar.previewRangeHint);
    expectTeachesArabicFirst(ar.setupRangeHint);
    // The page examples are unchanged: the field still takes the same syntax it always did.
    expect(ar.previewRangeHint.contains('1-3,6'), isTrue);
    expect(ar.setupRangeHint.contains('1-3,6'), isTrue);
  });

  test('the English hints are untouched', () {
    final en = AppLocalizationsEn();
    expect(en.previewRangeHint, 'All or 1-3,6');
    expect(en.setupRangeHint, 'e.g. All or 1-3,6');
  });

  testWidgets('the Arabic preview screen hands its range field the hint that teaches the Arabic word',
      (tester) async {
    tester.view.physicalSize = const Size(900, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    mockHost();
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    await bridge.refreshPreviewState(silent: true);

    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(body: PreviewScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    const expected = '«الكل» أو 1-3,6، ويُقبل أيضًا "All"';
    final field = find.byWidgetPredicate(
        (w) => w is TextField && w.decoration?.hintText == expected);
    expect(field, findsOneWidget,
        reason: 'the preview range field must carry the Arabic hint that teaches «الكل»');
    expectTeachesArabicFirst(expected);

    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });
}
