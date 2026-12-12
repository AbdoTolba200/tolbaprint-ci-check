import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_details_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// The recovery entry on a single job's own screen.
///
/// Before this, the recovery plan could only be reached from the history list's interrupted-sends card, so a job
/// that was not the active one had no way to be resumed from its own screen. The entry is the same sheet the failure
/// card opens, asked under the job's own submission key.
///
/// What this pins, and the mutation that must red:
///  - a failed job that carries a key offers the entry, and tapping it asks the host for the plan under THAT job's
///    key. Asking under a key built from the job's id, or under another selected job's key, reds the argument
///    assertion.
///  - a job with no key offers nothing: there is nothing to ask the host under, and a made-up key would open another
///    job's plan.
///  - a finished job offers nothing, whatever key it carries.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  final askedKeys = <String>[];

  Future<TolbaBridge> bridge({required List<Map<String, Object?>> jobs}) async {
    askedKeys.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (c) async {
      switch (c.method) {
        case 'getBootstrap':
          return {'printers': const [], 'jobs': jobs, 'settings': const {}};
        case 'getJobDetails':
          return {'lines': const []};
        case 'getRecoveryPlan':
          askedKeys.add('${(c.arguments as Map)['originalKey']}');
          return null;
        default:
          return null;
      }
    });
    final b = TolbaBridge();
    await b.bootstrap();
    return b;
  }

  // The bridge polls every 15 seconds while it is alive. A test that leaves it running fails on
  // "A Timer is still pending even after the widget tree was disposed" - which is what this file did
  // on its first CI run (49005026536). addTearDown is too late for that check, so each body stops the
  // bridge after its expectations. No assertion changes: this tears down what the test started.
  Future<void> stop(WidgetTester t, TolbaBridge b) async {
    b.dispose();
    await t.pumpWidget(const SizedBox());
  }

  Future<void> pump(WidgetTester t, TolbaBridge b) async {
    t.view.physicalSize = const Size(420, 900);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      theme: buildTolbaTheme(Brightness.light),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: AnimatedBuilder(
          animation: b,
          builder: (_, __) => JobDetailsScreen(bridge: b, setSection: (AppSection _) {}),
        ),
      ),
    ));
    await t.pump(const Duration(milliseconds: 300));
    await t.pump(const Duration(milliseconds: 300));
  }

  Map<String, Object?> job(String id, String status, String submissionKey) => {
        'id': id,
        'traceId': 'trace-$id',
        'documentName': 'report.pdf',
        'printerName': 'Office',
        'status': status,
        'submissionKey': submissionKey,
      };

  testWidgets('a failed job asks the host under its own key', (t) async {
    final b = await bridge(jobs: [
      job('j1', 'failed', 'sk-own-1'),
      job('j2', 'failed', 'sk-other-2'),
    ]);
    b.selectJob('j1');
    await pump(t, b);

    expect(find.byKey(const ValueKey('job-details-recovery')), findsOneWidget);
    await t.tap(find.byKey(const ValueKey('job-details-recovery')));
    await t.pump(const Duration(milliseconds: 400));

    expect(askedKeys, ['sk-own-1'],
        reason: 'the plan was asked for under a key that is not this job\'s own');
    await stop(t, b);
  });

  testWidgets('a job with no key offers nothing', (t) async {
    final b = await bridge(jobs: [job('j1', 'failed', '')]);
    b.selectJob('j1');
    await pump(t, b);
    expect(find.byKey(const ValueKey('job-details-recovery')), findsNothing);
    await stop(t, b);
  });

  testWidgets('a finished job offers nothing, whatever key it carries', (t) async {
    for (final state in ['done', 'completed', 'canceled', 'confirmed', 'unconfirmed']) {
      final b = await bridge(jobs: [job('j1', state, 'sk-1')]);
      b.selectJob('j1');
      await pump(t, b);
      expect(find.byKey(const ValueKey('job-details-recovery')), findsNothing,
          reason: 'a $state job offered a recovery entry');
      await stop(t, b);
    }
  });

  testWidgets('the entry is offered on the job screen itself, not only in the history', (t) async {
    final b = await bridge(jobs: [job('j1', 'paused', 'sk-1')]);
    b.selectJob('j1');
    await pump(t, b);
    expect(find.byKey(const ValueKey('job-details-recovery')), findsOneWidget);
    // The screen's own controls are still there: this added an entry, it did not replace one.
    expect(find.byKey(const ValueKey('job-details-live')), findsOneWidget);
    expect(find.byKey(const ValueKey('job-details-back')), findsOneWidget);
    await stop(t, b);
  });
}
