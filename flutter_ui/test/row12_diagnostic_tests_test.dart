import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/diagnostic_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/diagnostic_tests_section.dart';

Map<String, dynamic> t(String id, String status,
        {String fault = 'none', String source = 'live', int ts = 1000, String reason = ''}) =>
    {
      'id': id,
      'name': 'T-$id',
      'status': status,
      'durationMs': 12,
      'result': 'res-$id',
      'failureReason': reason,
      'fault': fault,
      'timestampMs': ts,
      'source': source,
    };

Widget host(List<DiagnosticTestVm> tests, {String lang = 'en', double scale = 1}) => MaterialApp(
      home: MediaQuery(
        data: MediaQueryData(textScaler: TextScaler.linear(scale)),
        child: Scaffold(body: SingleChildScrollView(child: DiagnosticTestsSection(tests: tests, lang: lang))),
      ),
    );

void main() {
  test('Row12_2AllFourteenTestsParseWithTheirIds', () {
    const ids = ['reachability', 'ping', 'dns', 'tcp_ports', 'ipp', 'ipps', 'snmp', 'pjl', 'raw', 'lpd', 'identity', 'capability', 'supplies', 'trays'];
    final tests = DiagnosticTestVm.listFrom([for (final i in ids) t(i, 'healthy')]);
    expect(tests.map((e) => e.id).toList(), ids);
  });

  test('Row12_4UnknownIsNeverCriticalAndUnrecognisedCodesAreUnknown', () {
    expect(diagnosticTestStatusFrom('unknown'), DiagnosticTestStatus.unknown);
    expect(diagnosticTestStatusFrom('banana'), DiagnosticTestStatus.unknown);
    expect(diagnosticTestStatusFrom(null), DiagnosticTestStatus.unknown);
    final all = DiagnosticTestVm.listFrom([t('a', 'unknown'), t('b', 'unknown')]);
    expect(rollUpDiagnosticTests(all), DiagnosticTestStatus.unknown);
    final mixed = DiagnosticTestVm.listFrom([t('a', 'unknown'), t('b', 'healthy')]);
    expect(rollUpDiagnosticTests(mixed), DiagnosticTestStatus.healthy);
    expect(rollUpDiagnosticTests(const []), DiagnosticTestStatus.unknown);
  });

  test('Row12_5SevenCausesStayDistinct', () {
    const codes = ['printer_offline', 'network_unreachable', 'port_closed', 'protocol_unsupported', 'auth_failure', 'printer_error', 'status_not_reported'];
    final faults = codes.map(diagnosticFaultFrom).toSet();
    expect(faults.length, 7);
    final labels = faults.map((f) => diagnosticFaultLabel(f, 'en')).toSet();
    expect(labels.length, 7);
    expect(diagnosticFaultFrom('???'), DiagnosticFault.notDetermined);
  });

  testWidgets('Row12_3EachTestShowsNameStatusDurationResultReasonTimestamp', (tester) async {
    final tests = DiagnosticTestVm.listFrom([t('ipp', 'warning', fault: 'port_closed', reason: 'closed on purpose', ts: 3723000)]);
    await tester.pumpWidget(host(tests));
    expect(find.text('T-ipp'), findsOneWidget);
    expect(find.text('Warning'), findsWidgets);
    expect(find.text('res-ipp'), findsOneWidget);
    expect(find.text('closed on purpose'), findsOneWidget);
    expect(find.text('Port closed'), findsOneWidget);
    expect(find.textContaining('12 ms'), findsOneWidget);
  });

  testWidgets('Row12_3StoredValueIsLabelledAndMissingTimeIsSaidNotInvented', (tester) async {
    final tests = DiagnosticTestVm.listFrom([t('identity', 'healthy', source: 'stored', ts: 0)]);
    await tester.pumpWidget(host(tests));
    expect(find.textContaining('Stored from the last discovery'), findsOneWidget);
    expect(find.textContaining('Read time not recorded'), findsOneWidget);
  });

  testWidgets('Row12_4StatusIsAnIconPlusAWordNotColourAlone', (tester) async {
    final tests = DiagnosticTestVm.listFrom([t('a', 'critical'), t('b', 'unknown')]);
    await tester.pumpWidget(host(tests));
    expect(find.byIcon(Icons.error_outline), findsOneWidget);
    expect(find.byIcon(Icons.help_outline), findsOneWidget);
    expect(find.text('Critical'), findsWidgets);
    expect(find.text('Unknown'), findsWidgets);
  });

  testWidgets('Row12_1NothingDrawnWhenHostSentNoTests', (tester) async {
    await tester.pumpWidget(host(const []));
    expect(find.byType(Card), findsNothing);
  });

  testWidgets('Row12_3ArabicLabelsAndTwoHundredPercentScaleDoNotOverflow', (tester) async {
    final tests = DiagnosticTestVm.listFrom([t('ipp', 'healthy'), t('snmp', 'unknown', fault: 'status_not_reported')]);
    await tester.pumpWidget(host(tests, lang: 'ar', scale: 2));
    expect(find.text('سليم'), findsWidgets);
    expect(find.text('الحالة غير مُبلَّغ عنها'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
