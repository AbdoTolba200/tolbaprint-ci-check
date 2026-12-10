import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/saved_presets_bar.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  late List<Map<String, dynamic>> presets;
  late List<MethodCall> calls;

  setUp(() {
    presets = [
      {'name': 'Draft A4', 'quality': 'DRAFT', 'copies': 1},
    ];
    calls = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      final args = call.arguments is Map
          ? (call.arguments as Map).cast<Object?, Object?>()
          : const <Object?, Object?>{};
      switch (call.method) {
        case 'getPrinterPresets':
          return {'ok': true, 'presets': presets};
        case 'savePrinterPreset':
          final preset = (args['preset'] as Map).cast<Object?, Object?>();
          presets = [
            ...presets,
            {for (final e in preset.entries) e.key.toString(): e.value},
          ];
          return {'ok': true, 'presets': presets};
        case 'deletePrinterPreset':
          final name = args['presetName'];
          presets = [
            for (final p in presets)
              if (p['name'] != name) p,
          ];
          return {'ok': true, 'presets': presets};
      }
      return null;
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<TolbaBridge> pumpBar(
    WidgetTester tester, {
    required void Function(Map<String, dynamic>) onApply,
    String printerId = 'p1',
  }) async {
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: SavedPresetsBar(
          bridge: bridge,
          printerId: printerId,
          locale: 'en',
          currentValues: () => const {'quality': 'NORMAL', 'copies': 2},
          onApply: onApply,
        ),
      ),
    ));
    await tester.pumpAndSettle();
    return bridge;
  }

  testWidgets('lists the host presets and applies one on tap', (tester) async {
    Map<String, dynamic>? applied;
    await pumpBar(tester, onApply: (p) => applied = p);
    expect(find.text('Draft A4'), findsOneWidget);
    await tester.tap(find.text('Draft A4'));
    await tester.pumpAndSettle();
    expect(applied?['quality'], 'DRAFT');
  });

  testWidgets('saving sends the current values under the typed name', (tester) async {
    await pumpBar(tester, onApply: (_) {});
    await tester.tap(find.text('Save current settings'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byKey(const ValueKey('saved-preset-name')), 'Mine');
    await tester.tap(find.byKey(const ValueKey('saved-preset-save')));
    await tester.pumpAndSettle();

    final save = calls.lastWhere((c) => c.method == 'savePrinterPreset');
    final args = (save.arguments as Map).cast<Object?, Object?>();
    final preset = (args['preset'] as Map).cast<Object?, Object?>();
    expect(preset['name'], 'Mine');
    expect(preset['quality'], 'NORMAL');
    expect(preset['copies'], 2);
    expect(find.text('Mine'), findsOneWidget);
  });

  testWidgets('an empty name saves nothing and says so', (tester) async {
    await pumpBar(tester, onApply: (_) {});
    await tester.tap(find.text('Save current settings'));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('saved-preset-save')));
    await tester.pumpAndSettle();
    expect(calls.any((c) => c.method == 'savePrinterPreset'), isFalse);
    expect(find.text('Give the preset a name'), findsOneWidget);
  });

  testWidgets('deleting asks first and only then calls the host', (tester) async {
    await pumpBar(tester, onApply: (_) {});
    await tester.tap(find.byTooltip('Delete'));
    await tester.pumpAndSettle();
    expect(find.text('Delete this preset?'), findsOneWidget);
    expect(calls.any((c) => c.method == 'deletePrinterPreset'), isFalse);

    await tester.tap(find.widgetWithText(FilledButton, 'Delete'));
    await tester.pumpAndSettle();
    expect(calls.any((c) => c.method == 'deletePrinterPreset'), isTrue);
    expect(find.text('Draft A4'), findsNothing);
  });

  testWidgets('a failed delete keeps the preset and says the host reason', (tester) async {
    // This used to assert the bar's own generic line for a host that had sent 'NOPE', which was a test
    // asserting the defect: the host's reason was dropped and every failure read the same. The bar now
    // shows the reason the host sent, so that is what this asserts.
    const hostReason = 'The host could not rewrite the preset list';
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getPrinterPresets') return {'ok': true, 'presets': presets};
      if (call.method == 'deletePrinterPreset') return {'ok': false, 'error': hostReason};
      return null;
    });
    await pumpBar(tester, onApply: (_) {});
    await tester.tap(find.byTooltip('Delete'));
    await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(FilledButton, 'Delete'));
    await tester.pumpAndSettle();
    expect(find.text('Draft A4'), findsOneWidget);
    expect(find.text(hostReason), findsOneWidget);
    expect(find.text('Could not delete the preset'), findsNothing);
  });

  testWidgets('a printer change drops the old list before the new one arrives',
      (tester) async {
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    final secondLoad = Completer<Object?>();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method != 'getPrinterPresets') return null;
      final id = (call.arguments as Map)['printerId'];
      if (id == 'p2') return await secondLoad.future;
      return {'ok': true, 'presets': presets};
    });

    Widget host(String printerId) => MaterialApp(
          home: Scaffold(
            body: SavedPresetsBar(
              bridge: bridge,
              printerId: printerId,
              locale: 'en',
              currentValues: () => const {'quality': 'NORMAL'},
              onApply: (_) {},
            ),
          ),
        );

    await tester.pumpWidget(host('p1'));
    await tester.pumpAndSettle();
    expect(find.text('Draft A4'), findsOneWidget);

    await tester.pumpWidget(host('p2'));
    await tester.pump();
    expect(find.text('Draft A4'), findsNothing);

    secondLoad.complete({'ok': true, 'presets': const []});
    await tester.pumpAndSettle();
    expect(find.text('Draft A4'), findsNothing);
  });
}
