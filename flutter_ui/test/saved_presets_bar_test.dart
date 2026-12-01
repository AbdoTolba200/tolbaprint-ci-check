import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/saved_presets_bar.dart';

void main() {
  testWidgets('renders nothing when the host gives no presets', (tester) async {
    final bridge = TolbaBridge();
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: SavedPresetsBar(
          bridge: bridge,
          printerId: 'p1',
          locale: 'en',
          currentValues: () => const {'quality': 'NORMAL'},
          onApply: (_) {},
        ),
      ),
    ));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('saved-preset-add')), findsNothing);
  });
}
