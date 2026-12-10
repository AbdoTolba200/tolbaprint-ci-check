import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';

/// Row 50.79: "follow the system" is a choice the app keeps, not one that lasts for the session.
///
/// The theme used to be stored as a single boolean, so a third value had nowhere to live: choosing it
/// lasted until the app was closed and then read back as light. These are the witnesses that the third
/// value is what the host stores, what the app reads on the next launch, and what the app then does -
/// follow the device, rather than fall back to a mode nobody chose.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
    TestWidgetsFlutterBinding.instance.platformDispatcher.clearPlatformBrightnessTestValue();
  });

  group('read on the next launch', () {
    test('the stored third value is read as follow-the-system', () {
      final settings = AppSettingsVm.fromMap({'themeMode': 'system', 'darkMode': false});
      expect(settings.themeMode, ThemeMode.system);
    });

    test('a stored mode wins over the boolean beside it', () {
      final settings = AppSettingsVm.fromMap({'themeMode': 'system', 'darkMode': true});
      expect(settings.themeMode, ThemeMode.system);
    });

    test('a host that predates the third value is read from its boolean', () {
      expect(AppSettingsVm.fromMap({'darkMode': true}).themeMode, ThemeMode.dark);
      expect(AppSettingsVm.fromMap({'darkMode': false}).themeMode, ThemeMode.light);
      expect(AppSettingsVm.fromMap(const {}).themeMode, ThemeMode.light);
    });

    test('a value this build does not know reads as light, never as a mode nobody chose', () {
      expect(AppSettingsVm.fromMap({'themeMode': 'purple', 'darkMode': true}).themeMode, ThemeMode.light);
    });
  });

  group('what the third value does to the app', () {
    Future<void> pumpApp(WidgetTester tester, ThemeMode mode) async {
      await tester.pumpWidget(MaterialApp(
        theme: ThemeData(brightness: Brightness.light),
        darkTheme: ThemeData(brightness: Brightness.dark),
        themeMode: mode,
        home: Builder(
          builder: (context) => Text('brightness:${Theme.of(context).brightness.name}'),
        ),
      ));
      await tester.pumpAndSettle();
    }

    testWidgets('follow-the-system follows a dark device', (tester) async {
      TestWidgetsFlutterBinding.instance.platformDispatcher.platformBrightnessTestValue = Brightness.dark;
      await pumpApp(tester, AppSettingsVm.fromMap({'themeMode': 'system'}).themeMode);
      expect(find.text('brightness:dark'), findsOneWidget);
    });

    testWidgets('follow-the-system follows a light device', (tester) async {
      TestWidgetsFlutterBinding.instance.platformDispatcher.platformBrightnessTestValue = Brightness.light;
      await pumpApp(tester, AppSettingsVm.fromMap({'themeMode': 'system'}).themeMode);
      expect(find.text('brightness:light'), findsOneWidget);
    });

    testWidgets('a fixed dark choice stays dark on a light device', (tester) async {
      TestWidgetsFlutterBinding.instance.platformDispatcher.platformBrightnessTestValue = Brightness.light;
      await pumpApp(tester, AppSettingsVm.fromMap({'themeMode': 'dark'}).themeMode);
      expect(find.text('brightness:dark'), findsOneWidget);
    });
  });

  group('saved', () {
    testWidgets('choosing follow-the-system sends the mode itself to the host', (tester) async {
      final calls = <MethodCall>[];
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
        calls.add(call);
        return null;
      });
      final bridge = TolbaBridge();
      addTearDown(bridge.dispose);
      bridge.updateThemeMode(ThemeMode.system);
      await tester.pump();

      final save = calls.lastWhere((c) => c.method == 'saveAppSettings');
      final args = (save.arguments as Map).cast<Object?, Object?>();
      expect(args['themeMode'], 'system');
      // The boolean goes with it, because a host that predates the third value reads only that.
      expect(args['darkMode'], false);
      expect(bridge.settings.themeMode, ThemeMode.system);
    });
  });
}
