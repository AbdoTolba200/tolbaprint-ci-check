import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/recovery_printer_picker.dart';

/// Row 50.45, reroute half: the picker offers only the printers the planner itself accepted for this job, shows
/// the plan's own mismatch count for each, and offers nothing when there is nothing to choose.
///
/// The host is mocked at the platform channel, the same way bridge_v2_test.dart does it, so what runs is the real
/// bridge, the real payload parse and the real widget.
///
/// Written, not run: there is no Dart toolchain where this was written, so the first execution is CI's.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  final calls = <MethodCall>[];

  /// Printer ids the planner accepts, mapped to how many mismatches it reports for that printer.
  Map<String, int> accepted = {};
  const printers = {'prn-2': 'Printer Two', 'prn-3': 'Printer Three', 'prn-4': 'Printer Four'};

  setUp(() {
    calls.clear();
    accepted = {'prn-2': 2};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      if (call.method != 'getRecoveryPlan') {
        return <String, Object?>{'ok': true};
      }
      final args = call.arguments as Map<dynamic, dynamic>;
      final preferred = args['preferredTargetPrinterId'] as String?;
      final honoured = preferred != null && accepted.containsKey(preferred);
      return <String, Object?>{
        'ok': true,
        'plan': <String, Object?>{
          'jobId': 'job',
          'targetPrinterId': honoured ? preferred : null,
          'targetPrinterName': honoured ? printers[preferred] : null,
          'toResend': <Object?>[],
          'confirmed': <Object?>[],
          'unknown': <Object?>[],
          'copiesCompleted': 0,
          'copiesUntouched': <Object?>[],
          'duplicateRisk': false,
          'needsUserApproval': true,
          'autoContinueAllowed': false,
          'orderPreserved': true,
          'evidenceLevel': 'JOB',
          'evidenceStale': false,
          'mismatches': <Object?>[
            for (var i = 0; i < (honoured ? accepted[preferred]! : 0); i++)
              <String, Object?>{
                'setting': 'setting$i',
                'original': 'a',
                'replacement': 'b',
                'material': false,
              },
          ],
          'reasons': <Object?>[],
          'audit': <Object?>[],
          'idempotencyKeys': <Object?>[],
        },
        'evidenceGaps': <Object?>[],
        'preferredTargetPrinterId': preferred,
        'preferredTargetUsed': honoured,
        'preferredTargetRefused': preferred != null && !honoured,
      };
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<void> pump(
    WidgetTester tester, {
    String? currentTarget,
    bool enabled = true,
    void Function(String)? onPicked,
  }) async {
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: SingleChildScrollView(
            child: RecoveryPrinterPicker(
              bridge: TolbaBridge(),
              submissionKey: 'sub-1',
              printers: printers,
              currentTargetPrinterId: currentTarget,
              arabic: true,
              enabled: enabled,
              onPicked: onPicked ?? (_) {},
            ),
          ),
        ),
      ),
    );
    // Two pumps, not pumpAndSettle: the bridge schedules its own periodic work and settling on it would wait for
    // timers that never stop. One pump builds the widget, the second resolves the futures the picker awaited.
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 20));
  }

  testWidgets('only a printer the planner accepted is offered', (tester) async {
    await pump(tester);
    expect(find.byKey(const Key('recovery-pick-prn-2')), findsOneWidget);
    expect(find.byKey(const Key('recovery-pick-prn-3')), findsNothing);
    expect(find.byKey(const Key('recovery-pick-prn-4')), findsNothing);
  });

  testWidgets('the entry states the plan\'s mismatch count for that printer and nothing else', (tester) async {
    await pump(tester);
    final text = tester.widget<Text>(find.descendant(
      of: find.byKey(const Key('recovery-pick-prn-2')),
      matching: find.byType(Text),
    )).data!;
    expect(text, contains('Printer Two'));
    expect(text, contains('إعدادان يختلفان'));
  });

  testWidgets('the printer the plan already continues on is not offered again', (tester) async {
    await pump(tester, currentTarget: 'prn-2');
    expect(find.byKey(const Key('recovery-pick-prn-2')), findsNothing);
    expect(find.byKey(const Key('recovery-pick-title')), findsNothing);
  });

  testWidgets('picking a printer reports its id', (tester) async {
    String? picked;
    await pump(tester, onPicked: (id) => picked = id);
    await tester.tap(find.byKey(const Key('recovery-pick-prn-2')));
    expect(picked, 'prn-2');
  });

  testWidgets('nothing acceptable renders nothing rather than an empty list', (tester) async {
    accepted = {};
    await pump(tester);
    expect(find.byKey(const Key('recovery-pick-title')), findsNothing);
  });

  testWidgets('each candidate is asked with its own id as the preference', (tester) async {
    await pump(tester);
    final asked = calls
        .where((call) => call.method == 'getRecoveryPlan')
        .map((call) => (call.arguments as Map<dynamic, dynamic>)['preferredTargetPrinterId'])
        .toList();
    expect(asked, containsAll(<String>['prn-2', 'prn-3', 'prn-4']));
    expect(asked, isNot(contains(null)));
  });
}
