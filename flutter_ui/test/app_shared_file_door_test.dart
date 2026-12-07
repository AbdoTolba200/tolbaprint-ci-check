import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/app.dart';
import 'package:tolbaprint_flutter_ui/src/models/quick_print.dart';
import 'package:tolbaprint_flutter_ui/src/screens/share_confirm_screen.dart';

/// 50.3: a file shared into the app reaches the confirm card.
///
/// The door is the app root's own, not the intake widget: app.dart listens to
/// sharedFileDoorbell, takes the one-shot pending file, and switches to
/// AppSection.shareConfirm, which pageBuilder builds as ShareConfirmScreen.
/// This drives the real root, so it goes red if that path is ever unwired.
///
/// Removal proof: delete `await _takeSharedFile();` from _bootstrap and the
/// first test fails on findsOneWidget for ShareConfirmScreen - the app stays on
/// Home and the shared file is never taken.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const EventChannel _events = EventChannel('com.mtolba.printerhubpro/events');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  Map<String, dynamic> sharedFile() => {
        'hasFile': true,
        'count': 1,
        'fileName': 'invoice.pdf',
        'mimeType': 'application/pdf',
        'sizeBytes': 2048,
        'verdict': 'ok',
        'label': 'PDF document',
        'note': '',
        'opensFirstOnly': false,
      };

  late List<String> calls;
  late bool fileWaiting;

  // Both are app-level globals: a file left pending by one test would open the
  // card in the next one before the host said anything.
  setUp(() {
    pendingSharedFile.value = null;
    shareArrived.value = false;
  });

  void mockHost() {
    calls = <String>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (c) async {
      calls.add(c.method);
      switch (c.method) {
        case 'getBootstrap':
          return {'printers': const [], 'jobs': const [], 'settings': const {}};
        case 'getUiPrefs':
          return {'hasSeenOnboarding': true};
        case 'takePendingSharedFile':
          // One-shot, like the host: the second take finds nothing.
          if (!fileWaiting) return {'hasFile': false};
          fileWaiting = false;
          return sharedFile();
      }
      return null;
    });
    addTearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null));
  }

  Future<void> unmount(WidgetTester t) async {
    await t.pumpWidget(const SizedBox());
    await t.pump();
  }

  testWidgets('AFileSharedAtLaunchReachesTheConfirmCard', (t) async {
    mockHost();
    fileWaiting = true;
    await t.pumpWidget(const TolbaPrintFlutterApp());
    await t.pumpAndSettle();
    // The door opened on the file itself, not on Home.
    expect(find.byType(ShareConfirmScreen), findsOneWidget);
    expect(find.text('invoice.pdf'), findsOneWidget);
    expect(find.byKey(const Key('share-dismiss')), findsOneWidget);
    // Taken once, before the landing section was chosen.
    expect(calls.where((m) => m == 'takePendingSharedFile').length, 1);
    await unmount(t);
    expect(t.takeException(), isNull);
  });

  testWidgets('AFileSharedWhileTheAppRunsReachesTheConfirmCard', (t) async {
    mockHost();
    fileWaiting = false;
    await t.pumpWidget(const TolbaPrintFlutterApp());
    await t.pumpAndSettle();
    // Nothing waiting: the app is on Home, no card.
    expect(find.byType(ShareConfirmScreen), findsNothing);
    // The host rings the doorbell while the app is up.
    fileWaiting = true;
    await TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.handlePlatformMessage(
      _events.name,
      const StandardMethodCodec().encodeSuccessEnvelope({'type': 'shared_file'}),
      (_) {},
    );
    await t.pumpAndSettle();
    expect(find.byType(ShareConfirmScreen), findsOneWidget);
    expect(find.text('invoice.pdf'), findsOneWidget);
    expect(calls.where((m) => m == 'takePendingSharedFile').length, 2);
    await unmount(t);
    expect(t.takeException(), isNull);
  });
}
