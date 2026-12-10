import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/job_origin.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/history_tiles.dart';

/// Where a job came from, on the row: a job another app's print dialog spooled through the Android print
/// service says so, and every other row says nothing at all.
///
/// The reach proof is that the ROW asks the job's own recorded origin, and that the copy exists in both
/// languages. Draw the line for every job and the "app" case fails by name; read the field as a yes/no and the
/// unrecorded case fails, because an unrecorded row would claim the job started here.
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
            // Spooled by another app's print dialog: the row says where it came from.
            job('word', extra: <String, Object?>{'origin': jobOriginPrintService}),
            // Started in this app: the origin line is not this row's business.
            job('app', extra: <String, Object?>{'origin': jobOriginApp}),
            // A row that recorded nothing (every row written before the field existed).
            job('none'),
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

  testWidgets('only the print-service row says it came from another app', (tester) async {
    await tester.binding.setSurfaceSize(const Size(600, 3200));
    addTearDown(() => tester.binding.setSurfaceSize(null));

    final TolbaBridge bridge = TolbaBridge();
    await bridge.refreshData();
    await tester.pumpWidget(MaterialApp(
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(body: JobHistoryScreen(bridge: bridge, setSection: (AppSection _) {})),
    ));
    await tester.pump();
    // Three rows enter through StaggeredEntrance (150ms fade, delays 0/60/120ms). Pump past all of them.
    await tester.pump(const Duration(milliseconds: 250));

    expect(find.byKey(const Key('job-origin-line')), findsOneWidget,
        reason: 'exactly one job was spooled by another app, so exactly one row says so');
    expect(find.text(historyText('en', 'fromPrintDialog')), findsOneWidget,
        reason: 'the line is the origin sentence, not a status word borrowed from the badge');
    bridge.dispose();
  });

  test('the origin line exists in both languages and claims only the origin', () {
    // A key with no translation renders as the key itself on one of the two languages, which is how a line
    // ends up shipping as "fromPrintDialog".
    expect(historyText('ar', 'fromPrintDialog'), isNot('fromPrintDialog'));
    expect(historyText('en', 'fromPrintDialog'), isNot('fromPrintDialog'));
    expect(historyText('ar', 'fromPrintDialog').trim(), isNotEmpty);
    expect(historyText('en', 'fromPrintDialog').trim(), isNotEmpty);
  });

  test('a job is a print-service job only when the host recorded that, never by default', () {
    JobVm vm(String origin) => JobVm.fromMap(<dynamic, dynamic>{
          'id': 'j',
          'documentName': 'doc.pdf',
          'printerName': 'Printer One',
          'status': 'completed',
          'origin': origin,
        });

    expect(jobCameFromAnotherAppsPrintDialog(vm(jobOriginPrintService)), isTrue);
    expect(jobCameFromAnotherAppsPrintDialog(vm(jobOriginApp)), isFalse);
    // Empty is "not recorded": the row draws nothing rather than claiming the job started here.
    expect(jobCameFromAnotherAppsPrintDialog(vm('')), isFalse);
    // A value a newer host writes and this build does not know is not this fact either.
    expect(jobCameFromAnotherAppsPrintDialog(vm('carrier_pigeon')), isFalse);
  });
}
