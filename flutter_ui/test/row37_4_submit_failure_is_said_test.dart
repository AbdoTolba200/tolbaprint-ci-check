import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_confirm_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/banner.dart';

/// 37.4: a submit that fails is said to the person, and the screen is not left busy.
///
/// The row asks for the loading, empty, error and success states of the print flow, and for the error to
/// be shown rather than silence or a frozen screen. Three of the four already have witnesses and this
/// test does not repeat them: loading is print_summary_before_send_test.dart's "submit shows progress on
/// the button and never sends twice" (the progress indicator appears while the host holds the submit and
/// goes when it answers), success is that file's "nothing is sent before a summary the user can edit" plus
/// the navigation assertions, and the empty document state is where the picked file is shown. What none
/// of them covers is the failure: the host refuses, and the screen has to say so and hand the button back.
///
/// What this does NOT prove: that the sentence is the right sentence for the code (refusalText owns
/// that), and that the failed job leaves no tracking row (the repository owns that, and 50.89 and 50.91
/// witness it there).
///
/// Mutation: delete the InlineBanner block that renders _submitError in print_confirm_screen.dart and
/// this test reds on the banner; leave _submitting true on the failure path and it reds on the button.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  var submits = 0;
  PlatformException? submitFailure;
  final sections = <AppSection>[];

  setUp(() {
    submits = 0;
    submitFailure = null;
    sections.clear();
  });

  /// The screen is one long list and the submit button is its last child, so the default 800x600 test
  /// window never builds it. print_summary_before_send_test uses the same viewport for the same screen.
  void useTallViewport(WidgetTester tester) {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  Future<TolbaBridge> pumpScreen(WidgetTester tester) async {
    useTallViewport(tester);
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
          return <String, dynamic>{
            'hasSource': true,
            'previewKind': 'pdf',
            'fileName': 'doc.pdf',
            'mimeType': 'application/pdf',
            'sizeBytes': 1024,
            'pageSelectionSupported': true,
            'totalPages': 2,
            'selectedPages': <int>[],
            'pageRange': 'All',
            'canSubmit': true,
            'previewAvailable': true,
            'userMessage': '',
            'technicalMessage': '',
          };
        case 'getPrintSetupState':
          return <String, dynamic>{
            'fileName': 'doc.pdf',
            'mimeType': 'application/pdf',
            'pageCount': 2,
            'pageRange': 'All',
            'canSubmit': true,
            'defaults': <String, dynamic>{'protocol': 'IPP'},
          };
        case 'submitPrintPlan':
          submits++;
          final failure = submitFailure;
          if (failure != null) throw failure;
          return <String, dynamic>{'ok': true};
        case 'getUndoHoldState':
          return <String, dynamic>{'ok': true, 'state': 'NONE', 'holdId': '', 'remainingMs': 0, 'undoPossible': false};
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
    expect(bridge.preview.fileName, 'doc.pdf', reason: 'the test needs a document');
    await tester.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(
        body: PrintConfirmScreen(bridge: bridge, setSection: sections.add),
      ),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
    return bridge;
  }

  FilledButton printButton(WidgetTester tester) =>
      tester.widget<FilledButton>(find.byKey(const Key('confirm-submit')));

  Future<void> tapPrint(WidgetTester tester) async {
    await tester.tap(find.byKey(const Key('confirm-submit')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 200));
  }

  testWidgets('a refused submit is said on the screen and the button comes back',
      (tester) async {
    await pumpScreen(tester);
    submitFailure = PlatformException(code: 'PRINTER_UNREACHABLE', message: 'no route to host');

    await tapPrint(tester);
    expect(submits, 1, reason: 'the press must reach the host once');

    final banner = find.byType(InlineBanner);
    expect(banner, findsOneWidget, reason: 'a failed submit has to be said, not swallowed');
    final message = tester.widget<InlineBanner>(banner).message;
    expect(message.trim(), isNotEmpty, reason: 'an empty banner is the silence this row forbids');
    expect(message.contains('PRINTER_UNREACHABLE'), isFalse,
        reason: 'the person gets a sentence, not the host code');

    expect(printButton(tester).onPressed, isNotNull,
        reason: 'a failed submit must hand the button back, not leave it spinning');
    expect(sections, isEmpty, reason: 'a failure is not a success: nothing may navigate');
  });
}
