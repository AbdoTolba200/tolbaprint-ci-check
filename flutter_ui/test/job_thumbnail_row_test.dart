
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';

/// Spec 50.65: «خط زمني بمصغرات الصفحة الأولى» - the timeline carries the first page's thumbnail - and the rule that
/// comes with it: nothing here may look like a page when there is no page.
///
/// The widget already draws four distinct states. This test is the reach proof: that the history ROW asks for the right
/// one from the job it was given. Make the row pass `thumbnail: null` for every job and the image case fails by name;
/// make the "no thumbnail" state draw a picture and the none case fails.
///
/// One 1x1 PNG, so "bytes were saved and decoded" is a real decode rather than a stub.
const String _onePixelPng =
    'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const MethodChannel channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  Map<String, Object?> job(String id, {Map<String, Object?> extra = const <String, Object?>{}}) =>
      <String, Object?>{
        'id': id,
        'documentName': 'doc-$id.pdf',
        'printerName': 'Printer One',
        'status': 'completed',
        'createdAtText': '2026-12-05T09:00:00',
        'fileType': 'pdf',
        'totalPages': 2,
        'pagesPrinted': 2,
        ...extra,
      };

  setUp(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (MethodCall call) async {
      switch (call.method) {
        case 'getJobs':
          return <Object?>[
            // No thumbnail recorded for this job: text, never a picture of a page.
            job('none'),
            // Bytes were sent but could not be read.
            job('failed', extra: <String, Object?>{'thumbnailError': 'decode failed'}),
            // Real bytes: this row must draw the image.
            job('image', extra: <String, Object?>{'thumbnail': _onePixelPng}),
            // An image exists but was not sent with this row: its own sentence.
            job('notloaded', extra: <String, Object?>{'thumbnailNotLoaded': true}),
          ];
        case 'getPrinters':
          return <Object?>[
            <String, Object?>{'id': 'prn-1', 'displayName': 'Printer One'},
          ];
        case 'getDiscoveryState':
          return <String, Object?>{};
        default:
          return null;
      }
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  testWidgets('the history row draws the thumbnail state the job actually has', (tester) async {
    // 50.65's timeline entries sit beside the open action now (p42), so a row is
    // taller than it was when this surface was chosen. Four rows have to be laid
    // out for the fourth state to exist at all.
    await tester.binding.setSurfaceSize(const Size(600, 4200));
    addTearDown(() => tester.binding.setSurfaceSize(null));

    final TolbaBridge bridge = TolbaBridge();
    await bridge.refreshData();
    await tester.pumpWidget(MaterialApp(
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(body: JobHistoryScreen(bridge: bridge, setSection: (AppSection _) {})),
    ));
    await tester.pump();
    // Four rows enter through StaggeredEntrance: 150ms fade, delays 0/60/120/180ms. Pump past all of
    // them, or the test ends with the entrance timers still pending and fails on that alone.
    await tester.pump(const Duration(milliseconds: 250));

    // Each job has a different state, so each state key appears exactly once.
    expect(find.byKey(const Key('job-thumb-none')), findsOneWidget,
        reason: 'a job with no thumbnail says so in words');
    expect(find.byKey(const Key('job-thumb-failed')), findsOneWidget,
        reason: 'bytes that could not be read are a failure, not an absence');
    expect(find.byKey(const Key('job-thumb-image')), findsOneWidget,
        reason: 'a job with real bytes must draw the image');
    expect(find.byKey(const Key('job-thumb-notloaded')), findsOneWidget,
        reason: 'an image that was not sent is its own state');
    bridge.dispose();
  });
}
