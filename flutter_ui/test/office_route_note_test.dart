import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_source_screen.dart';

/// 8.30-8.32: the Office route sentence the screen shows is the host's own, printed verbatim. The
/// screen keeps its own reading of the extension only for a file the host has no note for, so a
/// screen that starts composing its own office promise again fails here.
///
/// Bridge mocking follows print_flow_test.dart: a mock MethodChannel handler plus a real TolbaBridge
/// bootstrapped from labelled fixture payloads. The bridge owns a polling Timer, so it is disposed
/// inside each test body.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  const hostNativeNote =
      'أُرسل الملف الأصلي كما هو، والطابعة تتولى معالجته. الطابعة أعلنت أنها تقبل هذا النوع، لكننا لا نستطيع ضمان شكل الطباعة.';
  const screenOwnSheetsNote =
      'يُطبع النص فقط: كل صف في سطر، والخلايا مفصولة بعلامة جدولة؛ التنسيق والألوان والصور لا تُطبع.';

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Map<String, dynamic> printerMap(String id, String name) => {
        'id': id,
        'displayName': name,
        'model': 'Laser 400',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
      };

  Map<String, dynamic> officePreview() => {
        'hasSource': true,
        'previewKind': 'xlsx',
        'fileName': 'q3.xlsx',
        'mimeType': 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
        'sizeBytes': 4096,
        'pageSelectionSupported': false,
        'totalPages': 0,
        'selectedPages': const <int>[],
        'pageRange': '',
        'canSubmit': true,
        'previewAvailable': true,
        'userMessage': '',
        'technicalMessage': 'ok',
        'known': true,
      };

  void setHandler({
    required List<Map<String, dynamic>> printers,
    String Function(MethodCall call)? officeNote,
    void Function(MethodCall call)? onOfficeNote,
  }) {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': printers,
          'jobs': const <Map<String, dynamic>>[],
          'settings': const <String, dynamic>{},
          'preview': officePreview(),
        };
      }
      if (call.method == 'getPreviewState') return officePreview();
      if (call.method == 'officeRouteNote') {
        onOfficeNote?.call(call);
        final note = officeNote?.call(call) ?? '';
        return {
          'ok': true,
          'route': note.isEmpty ? 'NOT_OFFICE' : 'NATIVE',
          'note': note,
        };
      }
      return null;
    });
  }

  Future<TolbaBridge> bootstrappedBridge({
    required List<Map<String, dynamic>> printers,
    String Function(MethodCall call)? officeNote,
    void Function(MethodCall call)? onOfficeNote,
  }) async {
    setHandler(
      printers: printers,
      officeNote: officeNote,
      onOfficeNote: onOfficeNote,
    );
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    return bridge;
  }

  /// The real shell rebuilds on bridge notifications; the harness does the same, so a note that
  /// arrives after the first frame is rendered instead of being asserted against a stale build.
  Widget harness(TolbaBridge bridge) => MaterialApp(
        locale: const Locale('ar'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: AnimatedBuilder(
            animation: bridge,
            builder: (context, _) => PrintSourceScreen(
              bridge: bridge,
              setSection: (AppSection _) {},
            ),
          ),
        ),
      );

  testWidgets('the screen prints the host sentence verbatim, not its own',
      (tester) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final bridge = await bootstrappedBridge(
      printers: [printerMap('p1', 'Office LaserJet')],
      officeNote: (_) => hostNativeNote,
    );
    bridge.selectPrinter('p1');

    await tester.pumpWidget(harness(bridge));
    // StaggeredEntrance schedules its own entrance timers (up to 300ms of stagger plus a 180ms
    // animation), so pump past them or the binding fails the test for a pending timer rather than
    // for anything this test asserts.
    await tester.pump(const Duration(milliseconds: 600));

    expect(find.text(hostNativeNote), findsOneWidget);
    expect(find.text(screenOwnSheetsNote), findsNothing);

    bridge.dispose();
  });

  testWidgets('with no host note the screen keeps its own message',
      (tester) async {
    tester.view.physicalSize = const Size(800, 2800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final bridge = await bootstrappedBridge(
      printers: [printerMap('p1', 'Office LaserJet')],
      officeNote: (_) => '',
    );
    bridge.selectPrinter('p1');

    await tester.pumpWidget(harness(bridge));
    // StaggeredEntrance schedules its own entrance timers (up to 300ms of stagger plus a 180ms
    // animation), so pump past them or the binding fails the test for a pending timer rather than
    // for anything this test asserts.
    await tester.pump(const Duration(milliseconds: 600));

    expect(find.text(screenOwnSheetsNote), findsOneWidget);
    expect(find.text(hostNativeNote), findsNothing);

    bridge.dispose();
  });

  test('selecting another printer asks the host again for that printer', () async {
    final asked = <String>[];
    final bridge = await bootstrappedBridge(
      printers: [printerMap('p1', 'Office LaserJet'), printerMap('p2', 'Rear Office')],
      officeNote: (call) => call.arguments['printerId'] == 'p2' ? 'P2 note' : 'P1 note',
      onOfficeNote: (call) => asked.add(call.arguments['printerId'] as String),
    );

    bridge.selectPrinter('p1');
    await pumpEventQueue();
    expect(bridge.officeNote, 'P1 note');

    bridge.selectPrinter('p2');
    await pumpEventQueue();
    expect(bridge.officeNote, 'P2 note');
    expect(asked, ['p1', 'p2']);

    bridge.dispose();
  });
}
