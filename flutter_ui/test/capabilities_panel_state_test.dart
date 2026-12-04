import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/capabilities_screen.dart';

/// One attribute exactly as FlutterUiBridgeMapper.printerCapabilities emits it
/// at ref ai-integration-engine: the state travels under "state". A test that
/// builds its payload with the key it expects to read cannot catch the two
/// sides drifting apart, so this fixture copies the engine's key shape.
Map<String, dynamic> _attribute(String label, String state, {String value = ''}) {
  return <String, dynamic>{
    'key': label,
    'label': label,
    'value': value,
    'state': state,
    'source': 'saved',
    'lastVerifiedAt': 0,
    'confidence': 'REPORTED',
  };
}

Widget _host(Widget child, {Locale locale = const Locale('en')}) {
  return MaterialApp(
    locale: locale,
    home: Scaffold(
      body: SizedBox(height: 2400, child: child),
    ),
  );
}

void main() {
  testWidgets('groups the engine\'s attributes by their "state" key',
      (tester) async {
    tester.view.physicalSize = const Size(1200, 3000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(_host(CapabilitiesPanel(
      capabilities: <String, dynamic>{
        'printerId': 'p1',
        'capabilityTruth': 'AVAILABLE',
        'capabilitiesJson': '{}',
        'attributes': <Map<String, dynamic>>[
          _attribute('أحجام الورق', 'SUPPORTED', value: 'A4'),
          _attribute('الطباعة على الوجهين', 'UNSUPPORTED'),
          _attribute('الدقة', 'UNKNOWN'),
        ],
        'confidenceSummary': '1 خاصية مؤكدة، 0 مبلَّغة، 2 غير معروفة',
      },
      legacyRows: const <DiagnosticVm>[],
    )));
    await tester.pumpAndSettle();

    expect(find.text('Supported (1)'), findsOneWidget);
    expect(find.text('Unsupported (1)'), findsOneWidget);
    expect(find.text('Unknown (1)'), findsOneWidget);
    // The pre-fix build read "status", found nothing, and filed all three
    // attributes under Unknown - a printer that reported A4 showed as unknown.
    expect(find.text('Unknown (3)'), findsNothing);
    expect(find.text('A4'), findsOneWidget);
  });

  testWidgets('a null payload says so and leaves no bare heading',
      (tester) async {
    await tester.pumpWidget(_host(const CapabilitiesPanel(
      capabilities: null,
      legacyRows: <DiagnosticVm>[],
    )));
    await tester.pumpAndSettle();

    expect(find.textContaining('no capability payload'), findsOneWidget);
    expect(find.text('Capabilities'), findsNothing);
  });

  testWidgets('legacy rows keep their heading when no attributes arrive',
      (tester) async {
    await tester.pumpWidget(_host(const CapabilitiesPanel(
      capabilities: <String, dynamic>{'attributes': <dynamic>[]},
      legacyRows: <DiagnosticVm>[
        DiagnosticVm(
          title: 'Color modes',
          summary: 'Supported color options',
          technicalValue: 'mono, color',
          status: 'confirmed',
        ),
      ],
    )));
    await tester.pumpAndSettle();

    expect(find.text('Capabilities'), findsOneWidget);
    expect(find.text('Color modes'), findsOneWidget);
    expect(find.textContaining('no capability payload'), findsNothing);
  });

  testWidgets(
      'every attribute shows its own state, source, confidence and verified time (6.36)',
      (tester) async {
    tester.view.physicalSize = const Size(1200, 3000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(_host(CapabilitiesPanel(
      capabilities: <String, dynamic>{
        'printerId': 'p1',
        'capabilitiesJson': '{}',
        'attributes': <Map<String, dynamic>>[
          <String, dynamic>{
            'key': 'duplex',
            'label': 'Duplex',
            'value': 'two-sided',
            'state': 'SUPPORTED',
            'source': 'IPP',
            'lastVerifiedAt': 1700000000000,
            'confidence': 'CONFIRMED',
          },
          _attribute('Resolution', 'UNKNOWN'),
        ],
        'confidenceSummary': 'x',
      },
      legacyRows: const <DiagnosticVm>[],
    )));
    await tester.pumpAndSettle();

    // The state chip reads "state": a supported attribute is not labelled Unknown.
    expect(find.text('Supported'), findsWidgets);
    expect(find.text('IPP · CONFIRMED · 2023-11-14T22:13:20.000Z'),
        findsOneWidget);
    // Never verified (time 0): a dash, not a made-up time.
    expect(find.text('saved · REPORTED · —'), findsOneWidget);
  });
}
