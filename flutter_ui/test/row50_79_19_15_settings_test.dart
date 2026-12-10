import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/pill_selector.dart';

/// Row 19.15: the settings screen, on a 320dp phone at 200% text, lays out
/// without an overflow and its appearance pills do not sit on top of each
/// other.
const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const _events = MethodChannel('com.mtolba.printerhubpro/events');

class _Host {
  _Host(this.bridge, this.calls);
  final TolbaBridge bridge;
  final List<MethodCall> calls;
}

Future<_Host> _start(WidgetTester tester) async {
  final calls = <MethodCall>[];
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  messenger.setMockMethodCallHandler(_events, (c) async {
    if (c.method == 'listen' || c.method == 'cancel') return null;
    throw MissingPluginException();
  });
  messenger.setMockMethodCallHandler(_channel, (c) async {
    calls.add(c);
    if (c.method == 'getBootstrap') {
      return <String, Object?>{
        'printers': <Object?>[],
        'settings': {'suggestionsEnabled': true, 'darkMode': false},
      };
    }
    if (c.method == 'saveAppSettings') {
      final patch = Map<String, Object?>.from(c.arguments as Map);
      return <String, Object?>{...patch};
    }
    throw MissingPluginException();
  });
  final bridge = TolbaBridge();
  await tester.runAsync(() => bridge.bootstrap());
  // The channel handlers are cleared in a teardown because they are not timers. The bridge itself is
  // released by the test body through _close: the binding checks for pending timers before teardowns
  // run, so a bridge disposed there is still holding its ticker when the check fires.
  addTearDown(() {
    messenger.setMockMethodCallHandler(_channel, null);
    messenger.setMockMethodCallHandler(_events, null);
  });
  return _Host(bridge, calls);
}

/// The bridge rule: unmount the screen, then release the bridge, inside the test body.
Future<void> _close(WidgetTester tester, TolbaBridge bridge) async {
  await tester.pumpWidget(const SizedBox());
  bridge.dispose();
}

Future<void> _pumpSettings(WidgetTester tester, TolbaBridge bridge, {Size size = const Size(800, 6000), double textScale = 1}) async {
  tester.view.physicalSize = size;
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.reset);
  await tester.pumpWidget(MaterialApp(
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    supportedLocales: AppLocalizations.supportedLocales,
    builder: (context, child) => MediaQuery(
      data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(textScale)),
      child: child!,
    ),
    home: Scaffold(
      body: SettingsScreen(
        bridge: bridge,
        onSimpleModeChanged: (_) async {},
        onReplayOnboarding: () {},
        setSection: (_) {},
      ),
    ),
  ));
  for (var i = 0; i < 3; i++) {
    await tester.pump(const Duration(milliseconds: 600));
  }
}

void main() {
  testWidgets('row 19.15: 320dp at 200% text lays out with no overflow', (tester) async {
    final host = await _start(tester);
    await _pumpSettings(tester, host.bridge, size: const Size(320, 3000), textScale: 2);
    expect(tester.takeException(), isNull);
    // Three states, because the host keeps three now: the stored value is themeMode ('light' | 'dark' |
    // 'system') with darkMode kept as its derived mirror. This test used to assert that Automatic was
    // gone, which was true while the host stored one boolean - the screen offering a state the host could
    // not keep would have been the defect. The host gained the third value, so the control offers it.
    expect(find.text('Light'), findsOneWidget);
    expect(find.text('Dark'), findsOneWidget);
    expect(find.text('Automatic'), findsOneWidget);
    await _close(tester, host.bridge);
  });

  testWidgets('row 19.15: the appearance pills do not overlap each other at 320dp and 200% text',
      (tester) async {
    final host = await _start(tester);
    await _pumpSettings(tester, host.bridge, size: const Size(320, 3000), textScale: 2);
    final selector = find.byType(PillSelector<ThemeMode>);
    expect(selector, findsOneWidget);
    final pills = find.descendant(of: selector, matching: find.byType(InkWell));
    expect(pills.evaluate().length, 3, reason: 'Light, Dark and Automatic');
    final rects = [for (final e in pills.evaluate()) tester.getRect(find.byWidget(e.widget))];
    for (var i = 0; i < rects.length; i++) {
      for (var j = i + 1; j < rects.length; j++) {
        final overlap = rects[i].intersect(rects[j]);
        expect(overlap.width <= 0 || overlap.height <= 0, isTrue,
            reason: 'pill $i $rects[i] overlaps pill $j $rects[j]'.replaceFirst('$rects', ''));
      }
    }
    await _close(tester, host.bridge);
  });
}
