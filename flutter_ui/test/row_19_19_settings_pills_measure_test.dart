import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/pill_selector.dart';

/// Row 19.19: the appearance control on the settings screen neither overlaps nor overflows, and
/// every option it offers stays readable - at 320dp and at 200% text.
///
/// This measures rectangles, not presence. For each size the test takes the pills' own rects, the
/// label's own rect and the label's render object, and asserts:
///   - no two pills intersect;
///   - each label sits wholly inside the pill that carries it, which is what "not clipped at the
///     box boundary" means as a measurement;
///   - the label was not truncated (RenderParagraph.didExceedMaxLines is false);
///   - nothing overflowed the layout (no FlutterError was thrown during the pump).
///
/// Three options, because the host keeps three: the stored value is themeMode (light, dark, system)
/// with darkMode kept as its derived mirror (SettingsStore.themeMode, ThemeModeSetting.stored). The
/// count is asserted, so a control that loses one of them fails here by name instead of measuring the
/// two that are left.
const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const _events = MethodChannel('com.mtolba.printerhubpro/events');

Future<TolbaBridge> _start() async {
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  messenger.setMockMethodCallHandler(_events, (c) async {
    if (c.method == 'listen' || c.method == 'cancel') return null;
    throw MissingPluginException();
  });
  messenger.setMockMethodCallHandler(_channel, (c) async {
    if (c.method == 'getBootstrap') {
      return <String, Object?>{
        'printers': <Object?>[],
        'settings': {'suggestionsEnabled': true, 'darkMode': false},
      };
    }
    if (c.method == 'saveAppSettings') {
      return <String, Object?>{...Map<String, Object?>.from(c.arguments as Map)};
    }
    throw MissingPluginException();
  });
  addTearDown(() {
    messenger.setMockMethodCallHandler(_channel, null);
    messenger.setMockMethodCallHandler(_events, null);
  });
  final bridge = TolbaBridge();
  await bridge.bootstrap();
  return bridge;
}

Future<void> _pumpSettings(
  WidgetTester tester,
  TolbaBridge bridge, {
  required Size size,
  required double textScale,
}) async {
  tester.view.physicalSize = size;
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.reset);
  await tester.pumpWidget(MaterialApp(
    locale: const Locale('ar'),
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

/// The pills' rects and the rect of each label, measured from the widgets that are on screen.
void _measure(WidgetTester tester) {
  final selector = find.byType(PillSelector<ThemeMode>);
  expect(selector, findsOneWidget, reason: 'the appearance control is on the settings screen');
  final pills = find.descendant(of: selector, matching: find.byType(InkWell));
  final pillRects = [for (final e in pills.evaluate()) tester.getRect(find.byWidget(e.widget))];
  expect(pillRects.length, 3,
      reason: 'Light, Dark and Automatic - the three states the host stores');
  for (var i = 0; i < pillRects.length; i++) {
    for (var j = i + 1; j < pillRects.length; j++) {
      final overlap = pillRects[i].intersect(pillRects[j]);
      expect(overlap.width <= 0 || overlap.height <= 0, isTrue,
          reason: 'pill $i ${pillRects[i]} intersects pill $j ${pillRects[j]}');
    }
  }
  // Each label belongs to its own pill: take the label inside the pill's own subtree and compare
  // rects. The label text is the app's own word for the option, in the app's own language, so this
  // measures the string a person reads rather than an English one chosen by the test.
  final labels = <String>[];
  for (var i = 0; i < pillRects.length; i++) {
    final pill = find.byWidget(pills.evaluate().elementAt(i).widget);
    final label = find.descendant(of: pill, matching: find.byType(Text));
    expect(label, findsOneWidget, reason: 'pill $i carries exactly one label');
    labels.add((tester.widget<Text>(label)).data ?? '');
    final labelRect = tester.getRect(label);
    final pillRect = pillRects[i];
    expect(
      labelRect.left >= pillRect.left - 0.5 &&
          labelRect.top >= pillRect.top - 0.5 &&
          labelRect.right <= pillRect.right + 0.5 &&
          labelRect.bottom <= pillRect.bottom + 0.5,
      isTrue,
      reason: 'the label "${labels.last}" ${labelRect} is clipped by its pill ${pillRect}',
    );
    final paragraph = tester.renderObject<RenderParagraph>(label);
    expect(paragraph.didExceedMaxLines, isFalse,
        reason: 'the label "${labels.last}" was truncated to fit');
    // The rect above is the box the label was given, not the room its glyphs needed: a label can sit
    // inside a box that is too short for it. The intrinsic height at that width is what the text
    // needs, so a box shorter than that is the clip this row is about.
    final needed = paragraph.getMaxIntrinsicHeight(paragraph.size.width);
    expect(paragraph.size.height, greaterThanOrEqualTo(needed - 0.5),
        reason: 'the label "${labels.last}" needs ${needed}dp but was given '
            '${paragraph.size.height}dp, so it is clipped by its pill');
    expect(labelRect.width, greaterThan(0));
    expect(labelRect.height, greaterThan(0));
  }
  expect(labels.toSet().length, 3,
      reason: 'the three pills name three different options, so all three were measured');
}

void main() {
  for (final c in const <({String name, Size size, double scale})>[
    (name: '320dp at the default scale', size: Size(320, 3000), scale: 1),
    (name: '320dp at 200% text', size: Size(320, 3000), scale: 2),
    (name: '800dp at 200% text', size: Size(800, 6000), scale: 2),
  ]) {
    testWidgets('row 19.19: the appearance pills measure clean at ${c.name}', (tester) async {
      final bridge = await _start();
      await _pumpSettings(tester, bridge, size: c.size, textScale: c.scale);

      expect(tester.takeException(), isNull, reason: 'nothing overflowed the layout');
      _measure(tester);

      await tester.pumpWidget(const SizedBox());
      bridge.dispose();
    });
  }
}
