import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/office_note_text.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';

/// Row 50.85, office half: the Office route note in the language in use.
///
/// The host sends the note as Arabic prose, so an English card read an Arabic paragraph above its
/// own English sentence. The host already names the route and says whether a text route still wants
/// the user's yes, so three fixed sentences are wordable without a new field. This file witnesses
/// that they are worded, that the Arabic is the host's own byte for byte, and that anything the app
/// cannot word keeps the host's words instead of an invented sentence.
///
/// The mutation this file is written against is `return worded ?? widget.bridge.officeNote;` becoming
/// `return widget.bridge.officeNote;` - the English card then reads the Arabic paragraph again, which
/// is the defect the row removes.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

/// OfficePrintPlan.TEXT_NOTE, the host's own Arabic, as the test's fake host sends it.
const String _hostTextNote =
    'الطابعة لم تعلن أنها تقبل هذا النوع، فاستخرجنا النص وطبعناه؛ التنسيق والجداول والصور والألوان لا تُطبع.';

const String _hostAskNote =
    'طباعة النص ليست طباعة الملف؛ لن أطبعها بدلًا منه قبل موافقتك: اطبع النص، أو احفظ الملف بصيغة PDF.';

final RegExp _arabic = RegExp(r'[\u0600-\u06FF]');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('the table words what the host names', () {
    test('NATIVE is worded in both languages, and they differ', () {
      final ar = OfficeNoteText.forRoute('ar', 'NATIVE');
      final en = OfficeNoteText.forRoute('en', 'NATIVE');
      expect(ar, OfficeNoteText.nativeAr);
      expect(en, OfficeNoteText.nativeEn);
      expect(en, isNot(ar));
    });

    test('a TEXT route that does not ask is the loss alone', () {
      expect(OfficeNoteText.forRoute('ar', 'TEXT', needsUserApproval: false), OfficeNoteText.textAr);
      expect(OfficeNoteText.forRoute('en', 'TEXT', needsUserApproval: false), OfficeNoteText.textEn);
    });

    test('a TEXT route that still asks carries the ask after the loss', () {
      expect(OfficeNoteText.forRoute('ar', 'TEXT', needsUserApproval: true),
          '${OfficeNoteText.textAr} ${OfficeNoteText.askAr}');
      expect(OfficeNoteText.forRoute('en', 'TEXT', needsUserApproval: true),
          '${OfficeNoteText.textEn} ${OfficeNoteText.askEn}');
    });

    test('a host that did not say whether it still asks is not a host that said no', () {
      // The two TEXT sentences differ in whether they ask, so silence falls back to the host's own
      // note rather than dropping a question the host still wanted asked.
      expect(OfficeNoteText.forRoute('en', 'TEXT'), isNull);
      expect(OfficeNoteText.forRoute('ar', 'TEXT', needsUserApproval: null), isNull);
    });

    test('a route this table does not know is not worded, it falls back', () {
      // Route.Refused is built per case from the format label and the policy, so only the host can
      // say it until it sends the case as data. Same for a route name that does not exist.
      for (final route in ['REFUSED', 'NOT_OFFICE', '', 'text', 'NATIVE ']) {
        expect(OfficeNoteText.forRoute('en', route, needsUserApproval: false), isNull,
            reason: 'route "$route" must fall back to the host\'s own note');
      }
    });

    test('the English sentences are English, and carry no Arabic', () {
      for (final en in [OfficeNoteText.nativeEn, OfficeNoteText.textEn, OfficeNoteText.askEn]) {
        expect(_arabic.hasMatch(en), isFalse, reason: 'an English sentence holds no Arabic: $en');
        expect(en.trim(), isNotEmpty);
      }
    });

    test('the Arabic is the host\'s own, byte for byte, read out of OfficePrintPlan.kt', () {
      // This is the check that fails the day the host's Arabic changes and this table does not -
      // the failure nobody would notice on a screen, because the screen would still read Arabic.
      final source = File('../app/src/main/java/com/mtolba/printerhubpro/printing/OfficePrintPlan.kt');
      expect(source.existsSync(), isTrue, reason: 'the host source is the authority for the Arabic');
      final kt = source.readAsStringSync();
      String constant(String name) {
        final m = RegExp('const val $name\\s*=\\s*\\n?\\s*"((?:[^"\\\\]|\\\\.)*)"').firstMatch(kt);
        expect(m, isNotNull, reason: 'OfficePrintPlan.kt still declares $name');
        return m!.group(1)!;
      }

      expect(OfficeNoteText.nativeAr, constant('NATIVE_NOTE'));
      expect(OfficeNoteText.textAr, constant('TEXT_NOTE'));
      expect(OfficeNoteText.askAr, constant('TEXT_ASK_NOTE'));
      // The host composes the asking note as "$TEXT_NOTE $TEXT_ASK_NOTE"; so does the table.
      expect(
        OfficeNoteText.forRoute('ar', 'TEXT', needsUserApproval: true),
        '${constant('TEXT_NOTE')} ${constant('TEXT_ASK_NOTE')}',
      );
    });
  });

  group('the confirm card draws the worded note', () {
    var route = 'TEXT';
    bool? needsApproval;

    setUp(() {
      route = 'TEXT';
      needsApproval = false;
    });

    Map<String, dynamic> previewState() => <String, dynamic>{
          'hasSource': true,
          'previewKind': 'office',
          'fileName': 'report.docx',
          'mimeType':
              'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
          'sizeBytes': 2048,
          'pageSelectionSupported': false,
          'totalPages': 3,
          'selectedPages': <int>[],
          'pageRange': 'All',
          'canSubmit': true,
          'previewAvailable': true,
          'userMessage': '',
          'technicalMessage': '',
        };

    Future<TolbaBridge> pumpScreen(WidgetTester tester, {String locale = 'en'}) async {
      tester.view.physicalSize = const Size(800, 3200);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);
      final bridge = TolbaBridge();
      addTearDown(bridge.dispose);
      addTearDown(() =>
          tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_channel, null));
      tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
        switch (call.method) {
          case 'getPrinters':
            return <dynamic>[
              <String, dynamic>{
                'id': 'p1',
                'displayName': 'Office HP',
                'vendor': 'HP',
                'model': 'M404',
                'family': 'laser',
                'imageUrl': '',
                'imageAssetKey': 'generic',
                'onlineState': 'online',
                'readinessState': 'ready',
                'confidenceLabel': '',
                'confidenceScore': 1.0,
                'connectionKind': 'lan',
                'primaryProtocol': 'IPP',
                'ipAddress': '10.0.0.5',
                'lastSeenText': '',
                'hasConsumables': false,
                'hasTrayData': false,
                'hasLiveStatus': false,
                'catalogMatchType': 'generic_fallback',
                'catalogMatchConfidence': 0.0,
                'catalogDisplayLabel': 'Printer',
                'visualRepresentative': false,
              }
            ];
          case 'getJobs':
            return <dynamic>[];
          case 'getDiscoveryState':
            return <String, dynamic>{'phase': 'idle'};
          case 'pickPrintSource':
            return previewState();
          case 'getPrintSetupState':
            return <String, dynamic>{
              'fileName': 'report.docx',
              'mimeType':
                  'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
              'pageCount': 3,
              'pageRange': 'All',
              'canSubmit': true,
              'defaults': <String, dynamic>{},
            };
          case 'officeRouteNote':
            return <String, dynamic>{
              'ok': true,
              // The host's own note, in Arabic, whatever the app's language is.
              'note': route == 'TEXT'
                  ? (needsApproval == true ? '$_hostTextNote $_hostAskNote' : _hostTextNote)
                  : '',
              'route': route,
              if (needsApproval != null) 'needsUserApproval': needsApproval,
            };
          case 'getEngineFlags':
            return <String, dynamic>{'ok': true, 'flags': <String, dynamic>{}};
          case 'takeDroppedUndoHolds':
            return <dynamic>[];
          default:
            throw MissingPluginException('no mock for ${call.method}');
        }
      });
      await bridge.refreshData();
      bridge.selectPrinter('p1');
      await bridge.pickPrintSource();
      await bridge.refreshOfficeNote(bridge.preview.fileName);
      await tester.pumpWidget(MaterialApp(
        locale: Locale(locale),
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        home: Scaffold(
          body: AnimatedBuilder(
            animation: bridge,
            builder: (_, __) => PrintConfirmScreen(bridge: bridge, setSection: (_) {}),
          ),
        ),
      ));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 200));
      return bridge;
    }

    String textOf(WidgetTester tester, String key) {
      final text = tester.widget<Text>(find.byKey(ValueKey(key)));
      return text.data ?? text.textSpan?.toPlainText() ?? '';
    }

    testWidgets('the English card words the note instead of printing the host\'s Arabic',
        (tester) async {
      await pumpScreen(tester);
      final shown = textOf(tester, 'office-text-engine-note');
      expect(shown, OfficeNoteText.textEn,
          reason: 'the card says the loss in the language it is speaking');
      expect(_arabic.hasMatch(shown), isFalse,
          reason: 'an English card does not read an Arabic paragraph above its own sentence');
    });

    testWidgets('the asking TEXT route words the ask once, in the app language', (tester) async {
      needsApproval = true;
      await pumpScreen(tester);
      final shown = textOf(tester, 'office-text-engine-note');
      expect(shown, '${OfficeNoteText.textEn} ${OfficeNoteText.askEn}');
      expect(_arabic.hasMatch(shown), isFalse);
    });

    testWidgets('a host that did not say keeps its own words, verbatim', (tester) async {
      needsApproval = null;
      await pumpScreen(tester);
      expect(textOf(tester, 'office-text-engine-note'), _hostTextNote,
          reason: 'silence about the ask is not permission to word the note differently');
    });

    testWidgets('the Arabic card still says exactly what the host said', (tester) async {
      await pumpScreen(tester, locale: 'ar');
      expect(textOf(tester, 'office-text-engine-note'), _hostTextNote);
    });
  });
}
