import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/queue_and_security.dart';

/// Row 33.3: priorities, scheduling, pause and cancel are supported only when
/// the execution path supports them and confirms their result.
///
/// queue_refusal_test.dart and queue_snapshot_test.dart read the refusal list
/// reaching the view model. queue_panel_refusals_test.dart reads the panel
/// showing the host's words. None of them reads whether the action itself is
/// withheld when the host says it cannot do it, and that is the clause:
///
///  * a queued row whose payload refuses PAUSE draws no pause action, and the
///    host's reason is still on the screen rather than the control silently
///    vanishing;
///  * a refusal the row carries on its own is that job's answer;
///  * the same row with nothing refused does draw the pause, so the gate is a
///    gate and not a control that is never drawn;
///  * a job the host's own record says cannot be cancelled draws no cancel
///    action, and one that can does.
///
/// The pause button is the pause: the host declares PAUSE supported because the
/// user's own hold performs it (QueueRuntime.kt:34-38), which is why its
/// refusal has to reach this control and not only the words above the rows.

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  Map<String, Object?> queuedRow({Object? rowRefusals}) => {
        'jobId': 'j1',
        'printerId': 'p1',
        'printerName': 'Printer One',
        'state': 'QUEUED',
        'priority': 'NORMAL',
        if (rowRefusals != null) 'unsupportedOperations': rowRefusals,
      };

  Future<void> pumpPanel(WidgetTester t, Map<String, Object?> payload) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
            channel, (c) async => c.method == 'getQueueRows' ? payload : null);
    await t.pumpWidget(MaterialApp(
        home: Scaffold(
            body: SingleChildScrollView(
                child: QueuePanel(bridge: TolbaBridge(), lang: 'en')))));
    await t.pumpAndSettle();
    expect(find.text('Queue'), findsOneWidget,
        reason: 'fixture: the panel must have shown the host answer');
  }

  Finder pauseAction() => find.byKey(const ValueKey('queue-hold-action-j1'));

  testWidgets('a payload that refuses PAUSE draws no pause action', (t) async {
    await pumpPanel(t, {
      'rows': [queuedRow()],
      'unsupportedOperations': [
        {'operation': 'PAUSE', 'code': 'PAUSE_NOT_SUPPORTED', 'reason': 'This path cannot pause a job.'},
      ],
    });
    expect(pauseAction(), findsNothing,
        reason: 'the path refused PAUSE and the panel offered it anyway');
    // The reason is still on the screen: withheld is not silent.
    expect(find.text('Pause: This path cannot pause a job.'), findsOneWidget);
  });

  testWidgets('a row that refuses PAUSE draws no pause action for that job', (t) async {
    await pumpPanel(t, {
      'rows': [
        queuedRow(rowRefusals: [
          {'operation': 'PAUSE', 'code': 'PAUSE_NOT_SUPPORTED', 'reason': 'Not for this job.'},
        ]),
      ],
    });
    expect(pauseAction(), findsNothing,
        reason: "the row's own refusal was ignored and the pause was offered");
  });

  testWidgets('the same row with nothing refused does draw the pause action', (t) async {
    await pumpPanel(t, {
      'rows': [queuedRow()],
      'unsupportedOperations': <Object?>[],
    });
    expect(pauseAction(), findsOneWidget,
        reason: 'the path supports PAUSE and the panel withheld it anyway');
  });

  group('row 33.3: cancel is offered only where the host says it can', () {
    Future<void> pumpHistory(WidgetTester t, bool canCancel) async {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (c) async {
        switch (c.method) {
          case 'getJobs':
            return [
              {
                'id': 'j1',
                'documentName': 'doc.pdf',
                'printerName': 'Printer One',
                'status': 'queued',
                'canCancel': canCancel,
                'createdAt': '2026-12-12T05:00:00Z',
              }
            ];
          case 'getPrinters':
            return <Object?>[];
          default:
            return null;
        }
      });
      final bridge = TolbaBridge();
      // The screen reads bridge.jobs, and only the bridge's own refresh fills it.
      await bridge.refreshData();
      await t.pumpWidget(MaterialApp(
        theme: ThemeData(useMaterial3: true),
        locale: const Locale('ar'),
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        home: Scaffold(
            body: JobHistoryScreen(bridge: bridge, setSection: (_) {})),
      ));
      // Fixed pumps: the screen keeps an animation running, so pumpAndSettle
      // never settles here.
      await t.pump();
      await t.pump(const Duration(milliseconds: 600));
      await t.pump(const Duration(milliseconds: 400));
      expect(find.byKey(const Key('history-delete-j1')), findsOneWidget,
          reason: 'fixture: the job card must have been drawn');
    }

    Finder cancelAction() => find.descendant(
          of: find.ancestor(
              of: find.byKey(const Key('history-delete-j1')),
              matching: find.byType(Wrap)),
          matching: find.byIcon(Icons.close_rounded),
        );

    testWidgets('a job the host says cannot be cancelled draws no cancel', (t) async {
      await pumpHistory(t, false);
      expect(cancelAction(), findsNothing,
          reason: 'the host said this job cannot be cancelled and the card offered it');
    });

    testWidgets('a job the host says can be cancelled draws the cancel', (t) async {
      await pumpHistory(t, true);
      expect(cancelAction(), findsOneWidget,
          reason: 'the host said this job can be cancelled and the card withheld it');
    });
  });
}
