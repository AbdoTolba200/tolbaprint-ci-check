import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/queue_and_security.dart';

/// 33.3 reach: the queue panel the diagnostics screen mounts shows the operations the queue refuses, with the host's
/// own reason. The real TolbaBridge and the real panel are driven through the platform channel; if the panel went back
/// to reading only the rows, or the bridge stopped parsing unsupportedOperations, these fail.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null));

  Future<void> pump(WidgetTester t, Object? queueRows) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (c) async => c.method == 'getQueueRows' ? queueRows : null);
    await t.pumpWidget(MaterialApp(home: Scaffold(body: SingleChildScrollView(child: QueuePanel(bridge: TolbaBridge(), lang: 'en')))));
    await t.pumpAndSettle();
    expect(find.text('Queue'), findsOneWidget, reason: 'fixture: the panel must have shown the host answer');
  }

  testWidgets('a refused operation is shown with the reason the host gave', (t) async {
    await pump(t, {
      'rows': <Object?>[],
      'unsupportedOperations': [
        {'operation': 'PAUSE', 'code': 'NOT_SUPPORTED', 'reason': 'Pausing a queued job is not built.'},
        {'operation': 'PRIORITY', 'code': 'NOT_SUPPORTED'},
      ],
    });
    expect(find.text('Not available for queued jobs'), findsOneWidget);
    expect(find.text('Pause: Pausing a queued job is not built.'), findsOneWidget);
    // No reason sent: only the refusal and the host's code, never an invented reason.
    expect(find.text('Priority: not supported (NOT_SUPPORTED)'), findsOneWidget);
  });

  testWidgets('a host that sent no refusals gets no refusal section', (t) async {
    await pump(t, {'rows': <Object?>[]});
    expect(find.byKey(const ValueKey('queue-refusals-title')), findsNothing);
  });
}
