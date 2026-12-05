import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/brain_models.dart';
import 'package:tolbaprint_flutter_ui/src/models/failed_job_pick.dart';
import 'package:tolbaprint_flutter_ui/src/screens/diagnostics_screen.dart';

/// Diagnostics used to build the fault line with a printer id only, so it could never explain a failed job.
/// The pure tests pin the pick; the screen tests mount the real DiagnosticsScreen and look at which call
/// the real fault line makes, so removing the call site turns them red by name.
Map<String, dynamic> _job(
  String id, {
  String status = 'failed',
  String printerId = 'p1',
  int createdAtMs = 0,
  bool truthfulEstimate = false,
  String printerName = 'Office',
}) =>
    <String, dynamic>{
      'id': id,
      'traceId': 't$id',
      'documentName': 'Doc',
      'printerName': printerName,
      'status': status,
      'protocol': 'IPP',
      'createdAtText': '',
      'fileType': 'pdf',
      'pagesPrinted': 0,
      'totalPages': 5,
      'progress': 0.0,
      'explanation': '',
      'failureReason': status == 'failed' ? 'PAPER_JAM' : '',
      'canRetry': false,
      'canCancel': false,
      'truthfulEstimate': truthfulEstimate,
      'statusSource': 'PRINTER',
      'printerId': printerId,
      'createdAtMs': createdAtMs,
    };

List<JobVm> _vms(List<Map<String, dynamic>> maps) => maps.map(JobVm.fromMap).toList();

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('newestFailedJobIdFor', () {
    test('no job at all gives null: nothing is invented', () {
      expect(newestFailedJobIdFor('p1', const <JobVm>[]), isNull);
    });

    test('one failed job for the printer gives that job row id', () {
      expect(newestFailedJobIdFor('p1', _vms([_job('j7')])), 'j7');
    });

    test('with two failed jobs the newest by createdAtMs wins, whatever the list order', () {
      final jobs = _vms([_job('old', createdAtMs: 100), _job('new', createdAtMs: 900), _job('mid', createdAtMs: 500)]);
      expect(newestFailedJobIdFor('p1', jobs), 'new');
    });

    test('with no timestamps the earlier one in the list wins (the host sends newest first)', () {
      expect(newestFailedJobIdFor('p1', _vms([_job('a'), _job('b')])), 'a');
    });

    test('a failed job of another printer is ignored even when the printer name is the same', () {
      // Breaks if matching is done on printerName: both rows are called "Office".
      final jobs = _vms([_job('other', printerId: 'p2', createdAtMs: 999, printerName: 'Office')]);
      expect(newestFailedJobIdFor('p1', jobs), isNull);
    });

    test('a job with no printerId is never matched to the selected printer', () {
      final jobs = _vms([_job('orphan', printerId: '')]);
      expect(newestFailedJobIdFor('p1', jobs), isNull);
      expect(newestFailedJobIdFor('', jobs), isNull);
    });

    test('only failed jobs count: held, queued and printing are not picked', () {
      final jobs = _vms([_job('h', status: 'held'), _job('q', status: 'queued'), _job('p', status: 'printing')]);
      expect(newestFailedJobIdFor('p1', jobs), isNull);
    });

    test('the status test is case-insensitive like the live job screen', () {
      expect(newestFailedJobIdFor('p1', _vms([_job('j', status: 'FAILED')])), 'j');
    });

    test('a newer confirmed completion on the same printer hides the older failure', () {
      final jobs = _vms([_job('fail', createdAtMs: 100), _job('ok', status: 'completed', createdAtMs: 200)]);
      expect(newestFailedJobIdFor('p1', jobs), isNull);
    });

    test('a failure newer than the completion stands', () {
      final jobs = _vms([_job('fail', createdAtMs: 300), _job('ok', status: 'completed', createdAtMs: 200)]);
      expect(newestFailedJobIdFor('p1', jobs), 'fail');
    });

    test('an inferred completion (truthfulEstimate) does not hide a fault', () {
      final jobs = _vms([
        _job('fail', createdAtMs: 100),
        _job('guess', status: 'completed', createdAtMs: 200, truthfulEstimate: true),
      ]);
      expect(newestFailedJobIdFor('p1', jobs), 'fail');
    });

    test('a completion on another printer does not hide it', () {
      final jobs = _vms([_job('fail', createdAtMs: 100), _job('ok', status: 'completed', printerId: 'p2', createdAtMs: 200)]);
      expect(newestFailedJobIdFor('p1', jobs), 'fail');
    });

    test('without timestamps there is no "newer" fact, so the failure stands', () {
      expect(newestFailedJobIdFor('p1', _vms([_job('fail'), _job('ok', status: 'completed')])), 'fail');
      expect(newestFailedJobIdFor('p1', _vms([_job('fail', createdAtMs: 100), _job('ok', status: 'completed')])), 'fail');
    });

    test('only completed counts: a newer cancelled, unknown or printing job hides nothing', () {
      final jobs = _vms([
        _job('fail', createdAtMs: 100),
        _job('c', status: 'cancelled', createdAtMs: 200),
        _job('u', status: 'unknown', createdAtMs: 300),
        _job('p', status: 'printing', createdAtMs: 400),
      ]);
      expect(newestFailedJobIdFor('p1', jobs), 'fail');
    });

    test('JobVm.fromMap carries printerId and createdAtMs, and defaults them when absent', () {
      final vm = JobVm.fromMap(_job('j', printerId: 'p9', createdAtMs: 42));
      expect(vm.printerId, 'p9');
      expect(vm.createdAtMs, 42);
      final bare = JobVm.fromMap(<String, dynamic>{'id': 'x'});
      expect(bare.printerId, '');
      expect(bare.createdAtMs, 0);
    });
  });

  group('the real diagnostics screen', () {
    const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
    tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null));

    Future<_Recording> bridgeWith(List<Map<String, dynamic>> jobs) async {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        if (call.method == 'getBootstrap') {
          return <String, dynamic>{
            'printers': <Map<String, dynamic>>[
              {'id': 'p1', 'displayName': 'Office', 'onlineState': 'ONLINE', 'readinessState': 'READY'},
            ],
            'jobs': jobs,
            'settings': const <String, dynamic>{},
          };
        }
        return null;
      });
      final b = _Recording();
      await b.bootstrap();
      return b;
    }

    Future<void> mount(WidgetTester t, TolbaBridge b) async {
      t.view.physicalSize = const Size(800, 2800);
      t.view.devicePixelRatio = 1.0;
      addTearDown(t.view.reset);
      await t.pumpWidget(MaterialApp(
        locale: const Locale('en'),
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(body: DiagnosticsScreen(bridge: b)),
      ));
      await t.pumpAndSettle();
    }

    testWidgets('no failed job for the printer: the printer variant, jobId null, exactly as before', (t) async {
      final b = await bridgeWith([_job('other', printerId: 'p2'), _job('h', status: 'held')]);
      try {
        await mount(t, b);
        // Breaks if the screen makes no fault call at all (fixture did not load) or asks about a job.
        expect(b.faultPrinterCalls, <String>['p1']);
        expect(b.faultJobCalls, isEmpty);
      } finally {
        await t.pumpWidget(const SizedBox());
        b.dispose();
      }
    });

    testWidgets('one failed job for the printer: the line asks about that job row id, not the printer', (t) async {
      final b = await bridgeWith([_job('j7')]);
      try {
        await mount(t, b);
        // Breaks if the call site goes back to passing printerId only.
        expect(b.faultJobCalls, <String>['j7']);
        expect(b.faultPrinterCalls, isEmpty);
      } finally {
        await t.pumpWidget(const SizedBox());
        b.dispose();
      }
    });

    testWidgets('a newer confirmed completion: the failure is hidden and the printer variant is used', (t) async {
      final b = await bridgeWith([
        _job('fail', createdAtMs: 100),
        _job('ok', status: 'completed', createdAtMs: 200),
      ]);
      try {
        await mount(t, b);
        // Breaks if the recency rule is removed: the line would ask about job 'fail'.
        expect(b.faultJobCalls, isEmpty);
        expect(b.faultPrinterCalls, <String>['p1']);
      } finally {
        await t.pumpWidget(const SizedBox());
        b.dispose();
      }
    });

    testWidgets('two failed jobs: the newest one is explained', (t) async {
      final b = await bridgeWith([_job('old', createdAtMs: 100), _job('new', createdAtMs: 900)]);
      try {
        await mount(t, b);
        expect(b.faultJobCalls, <String>['new']);
      } finally {
        await t.pumpWidget(const SizedBox());
        b.dispose();
      }
    });
  });
}

/// The real bridge, with the four calls the diagnostics screen makes for its fault line recorded and
/// answered locally. Everything else (printers, jobs) comes from the real bootstrap and JobVm.fromMap.
class _Recording extends TolbaBridge {
  final List<String> faultJobCalls = <String>[];
  final List<String> faultPrinterCalls = <String>[];

  @override
  Future<FaultExplanationVm> explainJobFailure(String jobId) async {
    faultJobCalls.add(jobId);
    return const FaultExplanationVm.none();
  }

  @override
  Future<FaultExplanationVm> explainFault(String printerId) async {
    faultPrinterCalls.add(printerId);
    return const FaultExplanationVm.none();
  }

  @override
  Future<Map<String, dynamic>> getPrinterDiagnostics(String printerId) async => <String, dynamic>{};

  @override
  Future<PrinterDetailsVm> detailsFor(String printerId) async => PrinterDetailsVm(
        printer: printerById(printerId)!,
        summaryRows: const <DiagnosticVm>[],
        capabilities: const <DiagnosticVm>[],
        trays: const <DiagnosticVm>[],
        consumables: const <DiagnosticVm>[],
        diagnostics: const <DiagnosticVm>[],
        history: const <JobVm>[],
        networkRows: const <DiagnosticVm>[],
      );
}
