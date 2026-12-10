import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/manual_add_printer_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/s1_strings.dart';

/// Row 51.43: the probe result card shows the verdict AND its reasoning - which ports were probed,
/// which answered and how long each took, what the host read, and a line when part of the probe could
/// not run.
///
/// What these tests prove: the bridge keeps the reasoning the host already sends (probedPorts,
/// openPorts with responseTimeMs and serviceHint, evidence, probeErrors) instead of dropping it at the
/// model, and the card draws each of those in the language on screen.
///
/// What they do not prove: that the host fills those keys on a real device, or that the Arabic reads
/// naturally. The host side is ProbeHostAddressSupport.buildResponse, and the wording is the app's own
/// labels (s1ProbeLabel), marked for review with the rest of s1_strings.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  Map<String, dynamic> hostPayload() => <String, dynamic>{
        'ok': true,
        'host': '192.168.1.50',
        'requestedPort': 631,
        'probedPorts': [631, 9100, 515],
        'reachable': true,
        'classification': 'IPP',
        'protocol': 'IPP',
        'confidence': 86,
        'evidence': ['ipp: attributes answered', 'fingerprint: model=HP M404'],
        'openPorts': [
          {'port': 631, 'open': true, 'responseTimeMs': 120, 'serviceHint': 'IPP'},
          {'port': 9100, 'open': false, 'responseTimeMs': 0, 'serviceHint': ''},
        ],
        'probeErrors': ['adaptiveProbe: no Rust runtime'],
      };

  Future<void> mockPayload(Map<String, dynamic> payload) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      expect(call.method, 'probeHostAddress');
      return payload;
    });
  }

  test('Row51_43TheBridgeKeepsTheReasoningTheHostAlreadySends', () async {
    await mockPayload(hostPayload());
    final r = await TolbaBridge().probeHostAddress('192.168.1.50', 631);
    expect(r.probedPorts, [631, 9100, 515]);
    expect(r.openPorts, hasLength(2));
    expect(r.openPorts.first.port, 631);
    expect(r.openPorts.first.open, isTrue);
    expect(r.openPorts.first.responseTimeMs, 120);
    expect(r.openPorts.first.serviceHint, 'IPP');
    expect(r.openPorts[1].open, isFalse);
    expect(r.evidence, hasLength(2));
    expect(r.probeErrors.single, contains('no Rust runtime'));
    expect(r.hasReasoning, isTrue);
  });

  test('Row51_43AVerdictWithNoReasoningClaimsNoReasoning', () async {
    // The old payload shape: a verdict and nothing else. The card must not invent a port or a time.
    await mockPayload(<String, dynamic>{
      'reachable': true,
      'classification': 'printer',
      'protocol': 'IPP',
      'confidence': 86,
    });
    final r = await TolbaBridge().probeHostAddress('192.168.1.50', 631);
    expect(r.hasReasoning, isFalse);
    expect(r.probedPorts, isEmpty);
    expect(r.openPorts, isEmpty);
    expect(r.evidence, isEmpty);
    expect(r.probeErrors, isEmpty);
  });

  Future<void> pumpCard(WidgetTester t, String lang, HostProbeResult result) async {
    t.view.physicalSize = const Size(500, 1600);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: SingleChildScrollView(child: ProbeResultCard(result: result)),
      ),
    ));
    await t.pumpAndSettle();
  }

  HostProbeResult resultFrom() => const HostProbeResult(
        available: true,
        reachable: true,
        classification: 'IPP',
        protocol: 'IPP',
        confidence: '86%',
        probedPorts: [631, 9100, 515],
        openPorts: [
          ProbePortVm(port: 631, open: true, responseTimeMs: 120, serviceHint: 'IPP'),
          ProbePortVm(port: 9100, open: false),
        ],
        evidence: ['ipp: attributes answered', 'fingerprint: model=HP M404'],
        probeErrors: ['adaptiveProbe: no Rust runtime'],
      );

  for (final lang in ['en', 'ar']) {
    testWidgets('Row51_43TheCardShowsWhatWasProbedAndWhatAnswered_$lang', (t) async {
      await pumpCard(t, lang, resultFrom());
      // Which ports were probed.
      expect(find.textContaining('631 · 9100 · 515'), findsOneWidget);
      // Which answered, and how long it took.
      expect(
        find.textContaining(
            s1ProbePortLine(lang, port: 631, open: true, responseTimeMs: 120, serviceHint: 'IPP')),
        findsOneWidget,
      );
      // Which did not answer.
      expect(find.textContaining(s1ProbePortLine(lang, port: 9100, open: false)), findsOneWidget);
      // What the host read.
      expect(find.textContaining(s1ProbeLabel(lang, 'hostRead')), findsOneWidget);
      expect(find.textContaining('fingerprint: model=HP M404'), findsOneWidget);
      // The line for the part that could not run.
      expect(find.textContaining(s1ProbeLabel(lang, 'incomplete')), findsOneWidget);
      expect(find.textContaining('adaptiveProbe: no Rust runtime'), findsOneWidget);
    });
  }

  testWidgets('Row51_43ACardTheHostToldNothingExtraShowsNoReasoning', (t) async {
    await pumpCard(
      t,
      'en',
      const HostProbeResult(
        available: true,
        reachable: true,
        classification: 'printer',
        protocol: 'IPP',
        confidence: '86%',
      ),
    );
    expect(find.textContaining(s1ProbeLabel('en', 'portsProbed')), findsNothing);
    expect(find.textContaining(s1ProbeLabel('en', 'hostRead')), findsNothing);
    expect(find.textContaining(s1ProbeLabel('en', 'incomplete')), findsNothing);
  });
}
