import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/gradient_hero.dart';

/// Two Arabic sentences that carried an English word, rendered from the real screens.
///
/// 1. The settings edition line said "AI Expanded" in an Arabic screen, and
///    "الإصدار 1.4.2 (AI Expanded)" when the host reported a version.
/// 2. The confirm subtitle said "راجع ملخص المهمة ثم اضغط Print" - and the button it
///    names says «ابدأ الطباعة» in Arabic, so it pointed at a word the app never shows
///    that reader.
///
/// What this witness covers: both sentences as the screens render them in Arabic, plus
/// the property that fails on the defect - an ASCII letter inside the Arabic sentence.
///
/// What it does not cover: whether the Arabic is the best wording (a reviewer's call),
/// and the English screen, which keeps its own words on purpose.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

final RegExp _latin = RegExp(r'[A-Za-z]');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  // The host's app version, per test. Empty is the branch that showed the plain
  // edition name; a version is the branch that showed the parenthesised one.
  var appVersion = '';

  setUp(() {
    appVersion = '';
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  Map<String, dynamic> printerMap() => <String, dynamic>{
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
      };

  Map<String, dynamic> setupPayload() => <String, dynamic>{
        'fileName': 'scan.pdf',
        'mimeType': 'application/pdf',
        'pageCount': 2,
        'pageRange': 'All',
        'selectedPages': const <int>[],
        'supportsPageSelection': true,
        'protocolOptions': <dynamic>[
          <String, dynamic>{'id': 'AUTO', 'label': 'Auto'},
        ],
        'paperSizes': <dynamic>[
          <String, dynamic>{'id': 'A4', 'label': 'A4'},
        ],
        'colorModes': <dynamic>[
          <String, dynamic>{'id': 'AUTO', 'label': 'Auto'},
        ],
        'duplexModes': <dynamic>[
          <String, dynamic>{'id': 'SIMPLEX', 'label': 'Simplex'},
        ],
        'qualities': <dynamic>[
          <String, dynamic>{'id': 'NORMAL', 'label': 'Normal'},
        ],
        'inputTrays': <dynamic>[
          <String, dynamic>{'id': 'AUTO', 'label': 'Auto'},
        ],
        'orientations': <dynamic>[
          <String, dynamic>{'id': 'PORTRAIT', 'label': 'Portrait'},
        ],
        'mediaTypes': <dynamic>[
          <String, dynamic>{'id': 'Auto', 'label': 'Auto'},
        ],
        'support': <String, dynamic>{
          'copies': 'available',
          'paperSize': 'available',
          'tray': 'available',
          'duplex': 'available',
          'color': 'available',
          'quality': 'available',
          'scaling': 'available',
          'pageRange': 'available',
        },
        'defaults': <String, dynamic>{
          'protocol': 'AUTO',
          'copies': 1,
          'orientation': 'PORTRAIT',
          'paperSize': 'A4',
          'paperSource': 'AUTO',
          'quality': 'NORMAL',
          'colorMode': 'AUTO',
          'duplexMode': 'SIMPLEX',
          'scalingMode': 'Fit',
          'mediaType': 'Auto',
        },
        'warnings': const <String>[],
        'canSubmit': true,
        'catalog': <String, dynamic>{'matchType': 'exact_model', 'displayLabel': 'HP'},
        'capabilityTruth': 'CONFIRMED',
        'capabilitySource': 'ipp',
      };

  void mockHost() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      switch (call.method) {
        case 'getBootstrap':
          return <String, dynamic>{
            'printers': <dynamic>[printerMap()],
            'jobs': <dynamic>[],
            'settings': const <String, dynamic>{},
            'appVersion': appVersion,
          };
        case 'getPrinters':
          return <dynamic>[printerMap()];
        case 'getJobs':
          return <dynamic>[];
        case 'getDiscoveryState':
          return <String, dynamic>{'phase': 'idle'};
        case 'pickPrintSource':
          return <String, dynamic>{
            'hasSource': true,
            'previewKind': 'pdf',
            'fileName': 'scan.pdf',
            'mimeType': 'application/pdf',
            'sizeBytes': 2048,
            'pageSelectionSupported': true,
            'totalPages': 2,
            'selectedPages': const <int>[],
            'pageRange': 'All',
            'canSubmit': true,
            'previewAvailable': true,
            'userMessage': '',
            'technicalMessage': '',
          };
        case 'getPrintSetupState':
          return setupPayload();
        case 'getEngineFlags':
          return <String, dynamic>{'ok': true, 'flags': <String, dynamic>{}};
        default:
          return null;
      }
    });
  }

  /// The screen is one long list; a tall window keeps every card built so the
  /// assertions read the real widgets rather than a scrolled-away subtree.
  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(900, 3200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  /// The settings header's edition line: the text under the app name inside the hero card.
  /// It is read from the rendered Text rather than from a widget field, and it is found by
  /// position rather than by wording - so the old English line is still found here, and then
  /// fails the property below. That is the assertion that stands for the defect.
  String settingsEditionLine(WidgetTester tester) {
    final texts = tester
        .widgetList<Text>(find.descendant(
            of: find.byType(GradientHeroCard), matching: find.byType(Text)))
        .map((t) => t.data ?? '')
        .where((s) => s.trim().isNotEmpty)
        .toList();
    expect(texts.first, 'TolbaPrint', reason: 'the hero card must still lead with the app name');
    expect(texts.length, greaterThanOrEqualTo(2), reason: 'the hero card must still carry the edition line');
    return texts[1];
  }

  testWidgets('the Arabic confirm subtitle names the print action, with no English word in it',
      (tester) async {
    useTallViewport(tester);
    mockHost();
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    bridge.selectPrinter('p1');
    await bridge.pickPrintSource();

    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(body: PrintConfirmScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));

    // Found by the sentence's opening words rather than by the whole string: an edit that
    // glues a Latin word back into the tail is still found here, and then fails the property.
    final subtitleFinder = find.textContaining('راجع ملخص المهمة');
    expect(subtitleFinder, findsOneWidget, reason: 'the confirm header subtitle must reach the screen');
    final subtitle = tester.widget<Text>(subtitleFinder).data!;
    expect(subtitle, contains('ابدأ الطباعة'), reason: 'the subtitle must name the action the button carries');
    expect(_latin.hasMatch(subtitle), isFalse,
        reason: 'an Arabic sentence must not carry an English word: $subtitle');
    // The defect itself, spelled out: the old sentence's English verb.
    expect(subtitle.contains('Print'), isFalse, reason: 'the host-side button word is not this screen\'s word');

    // The bridge polls on a timer: tear the tree down and cancel it inside the
    // body, or the binding reports a pending timer instead of this test's result.
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });

  testWidgets('the Arabic settings header words the edition, with and without a version', (tester) async {
    useTallViewport(tester);
    mockHost();
    final bridge = TolbaBridge();
    await bridge.bootstrap();

    Future<void> pumpSettings() async {
      await tester.pumpWidget(MaterialApp(
        locale: const Locale('ar'),
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        home: Scaffold(
          body: SettingsScreen(
            bridge: bridge,
            onSimpleModeChanged: (_) async {},
            onReplayOnboarding: () {},
            setSection: (_) {},
          ),
        ),
      ));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
    }

    await pumpSettings();
    final plain = settingsEditionLine(tester);
    expect(_latin.hasMatch(plain), isFalse, reason: 'an Arabic edition name must not carry an English word: $plain');
    expect(plain, contains('نسخة موسّعة بالذكاء الاصطناعي'));
    expect(find.textContaining('AI Expanded'), findsNothing,
        reason: 'the old English edition name must be gone from the Arabic header');

    // The same sentence with the host's version in front of it: the parenthesised
    // form is where the English name used to sit.
    appVersion = '1.4.2';
    mockHost();
    final versioned = TolbaBridge();
    await versioned.bootstrap();
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(
        body: SettingsScreen(
          bridge: versioned,
          onSimpleModeChanged: (_) async {},
          onReplayOnboarding: () {},
          setSection: (_) {},
        ),
      ),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    final line = settingsEditionLine(tester);
    expect(line, contains('الإصدار 1.4.2'), reason: 'the host version must still be shown');
    expect(_latin.hasMatch(line), isFalse, reason: 'the versioned edition line must not carry an English word: $line');
    expect(line, contains('نسخة موسّعة بالذكاء الاصطناعي'));
    expect(find.textContaining('AI Expanded'), findsNothing);

    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
    versioned.dispose();
  });
}
