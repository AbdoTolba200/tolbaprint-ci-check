import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/diagnostics_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// Row 50.75, the tap-target half: every interactive element on the four main
/// screens is at least 48 by 48, at 100% and at 200% text.
///
/// The list of failures is in the assertion message rather than in a comment, so
/// a red run names the widget, its key and its measured size instead of making
/// the reader go looking. A target that is small because two controls sit too
/// close is a layout decision, not a widget one: fix it by giving them room, not
/// by shrinking what is around them.
const double kMinTarget = 48;

/// Controls whose box Material pads to a 48 tap target on its own are still
/// measured: their box is the tap target, and if it is not 48 that is the
/// finding, not an exemption.
final Map<String, Finder> _controls = <String, Finder>{
  'FilledButton': find.byType(FilledButton),
  'TextButton': find.byType(TextButton),
  'OutlinedButton': find.byType(OutlinedButton),
  'ElevatedButton': find.byType(ElevatedButton),
  'IconButton': find.byType(IconButton),
  'Checkbox': find.byType(Checkbox),
  'Switch': find.byType(Switch),
  'Radio': find.byType(Radio<Object?>),
  'ChoiceChip': find.byType(ChoiceChip),
  'FilterChip': find.byType(FilterChip),
  'ListTile': find.byType(ListTile),
};

List<String> targetViolations(WidgetTester t) {
  final out = <String>[];
  _controls.forEach((name, finder) {
    final found = finder.evaluate().toList(growable: false);
    for (var i = 0; i < found.length; i++) {
      final size = t.getSize(finder.at(i));
      if (size.width >= kMinTarget - 0.01 && size.height >= kMinTarget - 0.01) {
        continue;
      }
      final key = found[i].widget.key?.toString() ?? '';
      final line = '$name${key.isEmpty ? '' : ' $key'} '
          '${size.width.toStringAsFixed(1)}x${size.height.toStringAsFixed(1)}';
      if (!out.contains(line)) out.add(line);
    }
  });
  return out;
}

Future<void> pumpScreen(WidgetTester t, Widget screen, double scale) async {
  t.view.physicalSize = const Size(360, 740);
  t.view.devicePixelRatio = 1;
  addTearDown(t.view.reset);
  await t.pumpWidget(MaterialApp(
    theme: buildTolbaTheme(Brightness.light),
    locale: const Locale('ar'),
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    supportedLocales: AppLocalizations.supportedLocales,
    builder: (c, w) => MediaQuery(
      data: MediaQuery.of(c).copyWith(textScaler: TextScaler.linear(scale)),
      child: Directionality(textDirection: TextDirection.rtl, child: w!),
    ),
    home: Scaffold(body: screen),
  ));
  await t.pump();
  // The screens wrap their sections in StaggeredEntrance, whose entrance delays
  // run to 180 ms (motion.dart:70). A short pump tore the case down before the
  // later sections mounted at 100%, so it measured nothing at all. Pump past
  // the worst-case stagger, then let the entrance animations finish, and only
  // then measure.
  await t.pump(const Duration(milliseconds: 600));
  await t.pump(const Duration(milliseconds: 400));
}

void main() {
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  setUp(() {
    // An empty host: the screens render their empty states, so the controls that
    // are measured are the ones the screen itself draws.
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async => null);
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  final screens = <String, Widget Function()>{
    'discovery results': () =>
        DiscoveryResultsScreen(bridge: TolbaBridge(), setSection: (_) {}),
    'job history': () =>
        JobHistoryScreen(bridge: TolbaBridge(), setSection: (_) {}),
    'settings': () => SettingsScreen(
          bridge: TolbaBridge(),
          onSimpleModeChanged: (_) async {},
          onReplayOnboarding: () {},
          setSection: (_) {},
        ),
    'diagnostics': () => DiagnosticsScreen(bridge: TolbaBridge()),
  };

  for (final scale in [1.0, 2.0]) {
    final label = '${(scale * 100).round()}%';
    screens.forEach((name, build) {
      testWidgets('$name targets at $label', (t) async {
        await pumpScreen(t, build(), scale);
        expect(t.takeException(), isNull, reason: '$name overflowed at $label');
        final violations = targetViolations(t);
        expect(violations, isEmpty,
            reason: '$name at $label has targets under 48: '
                '${violations.join('; ')}');
      });
    });
  }
}