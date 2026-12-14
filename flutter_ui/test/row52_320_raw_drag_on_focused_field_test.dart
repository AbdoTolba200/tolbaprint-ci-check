import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/manual_add_printer_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

/// The one thing 0145 does not model, for the state printer-sim run 49089857247 failed in.
///
/// 0145 drags the scrollable widget, which is not what the rig does: the rig sends a raw `adb shell input swipe` at
/// screen coordinates, so its pointer goes down wherever the harness picked - possibly on top of a text field. And the
/// failing step's own state was: a probe had answered, the page had moved to that answer, and the friendly name had
/// been typed into its field, which keeps focus there.
///
/// So this case puts the form in exactly that state and then drags from a raw coordinate that starts over the focused
/// field. What it answers is narrow and worth having: does the page still move when the finger comes down on the field
/// itself? It says nothing about the emulator - whether the app was the resumed activity, what the harness's swipe
/// really hit, and how the platform routed the keyevent are all outside a widget tree, and none of them is claimed here.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(channel, null));

  const double kWindowHeight = 640;
  const double kNavBarHeight = 80;

  Future<TolbaBridge> mount(WidgetTester t) async {
    t.view.physicalSize = const Size(320, kWindowHeight);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (c) async {
      switch (c.method) {
        case 'getBootstrap':
          return {
            'printers': [
              {
                'id': 'p1',
                'displayName': 'Office LaserJet Pro M404dn',
                'model': 'Laser 400',
                'onlineState': 'ONLINE',
                'readinessState': 'READY',
              }
            ],
            'jobs': const [],
            'settings': const {},
          };
        case 'getDiscoveryHistory':
          return <dynamic>[];
        case 'probeHostAddress':
          return {
            'available': true,
            'reachable': true,
            'message': '10.0.2.2:631 answered',
            'portOpen': true,
          };
        default:
          return null;
      }
    });
    final b = TolbaBridge();
    await b.bootstrap();
    b.selectPrinter('p1');
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      theme: buildTolbaTheme(Brightness.light),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        bottomNavigationBar: const SizedBox(height: kNavBarHeight),
        body: ManualAddPrinterScreen(bridge: b, setSection: (_) {}),
      ),
    ));
    await t.pump(const Duration(milliseconds: 300));
    await t.pump(const Duration(milliseconds: 300));
    return b;
  }

  ScrollPosition position(WidgetTester t) =>
      t.state<ScrollableState>(find.byType(Scrollable).first).position;

  /// One swipe the way `adb shell input swipe x1 y1 x2 y2 ms` arrives: pointer down at a screen coordinate, a stream
  /// of small moves, then up. Nothing here asks the widget tree for a target.
  Future<void> rawSwipe(WidgetTester t, Offset from, Offset to, {int steps = 10}) async {
    final g = await t.startGesture(from);
    await t.pump(const Duration(milliseconds: 16));
    final step = Offset((to.dx - from.dx) / steps, (to.dy - from.dy) / steps);
    for (var i = 0; i < steps; i++) {
      await g.moveBy(step);
      await t.pump(const Duration(milliseconds: 16));
    }
    await g.up();
    await t.pump(const Duration(milliseconds: 100));
  }

  testWidgets('320x640 manual add: a raw drag that starts on the focused field still moves the page', (t) async {
    final b = await mount(t);
    final fields = find.byType(TextFormField);
    final button = find.widgetWithText(OutlinedButton, 'Test connection');

    // The state the failing step was in: the probe has answered, and the name has been typed into its field.
    await t.enterText(fields.at(1), '10.0.2.2');
    await t.enterText(fields.at(2), 'IPP');
    await t.enterText(fields.at(3), '631');
    await t.pump(const Duration(milliseconds: 100));
    while (button.hitTestable().evaluate().isEmpty) {
      await rawSwipe(t, const Offset(160, 430), const Offset(160, 230));
    }
    await t.tap(button);
    await t.pump(const Duration(milliseconds: 400));
    await t.pump(const Duration(milliseconds: 400));

    // The probe has answered. Its verdict card is drawn below the form's own buttons, so the answer is found by going
    // to the end of the page - the probe-result state is real whether or not the screen managed to bring it into view,
    // and that is a separate question this case does not settle.
    var downs = 0;
    while (find.textContaining('answered').evaluate().isEmpty && downs < 10) {
      await rawSwipe(t, const Offset(160, 430), const Offset(160, 230));
      downs++;
    }
    expect(find.textContaining('answered').evaluate(), isNotEmpty,
        reason: 'the probe answered, so the verdict is on the page ($downs swipes to the end)');

    // Back up to the name field with raw swipes, the way the harness would, and type into it: this is the state the
    // failing step was in - a probe answer on the page, and the friendly name typed with focus left in its field.
    final name = fields.first;
    var ups = 0;
    while (name.hitTestable().evaluate().isEmpty && ups < 12) {
      await rawSwipe(t, const Offset(160, 200), const Offset(160, 400));
      ups++;
    }
    expect(name.hitTestable().evaluate(), isNotEmpty,
        reason: 'the name field is reachable again after the probe answer ($ups swipes back)');
    await t.tap(name);
    await t.pump(const Duration(milliseconds: 100));
    await t.enterText(name, 'Runner printer');
    await t.pump(const Duration(milliseconds: 200));

    // The drag 0145 does not model: the finger comes down ON the focused field, at a raw screen coordinate, and the
    // page still has to move.
    final fieldRect = t.getRect(name);
    final start = fieldRect.center;
    final before = position(t).pixels;
    await rawSwipe(t, start, start - const Offset(0, 200));
    final after = position(t).pixels;

    expect(start.dy, lessThanOrEqualTo(kWindowHeight - kNavBarHeight),
        reason: 'the drag has to start inside the page, not on the shell bar: $start');
    expect(after, greaterThan(before),
        reason: 'a swipe that starts on the focused field has to move the page like any other: '
            'start=$start fieldRect=$fieldRect before=$before after=$after');
    expect(button.hitTestable().evaluate(), isNotEmpty,
        reason: 'and the action row is what that swipe is for');

    await t.pumpWidget(const SizedBox());
    b.dispose();
  });
}
