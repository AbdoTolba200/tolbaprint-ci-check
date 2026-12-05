import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/web_service_screen.dart';

/// The web service is plain HTTP. Both places that can turn it on say so, in the exact words the owner gave.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  const en = 'This service uses plain HTTP, not HTTPS. Turn it on only on a Wi-Fi network you trust. Anyone on the same network can reach it, and a pairing code is needed to use it.';
  const ar = 'تعمل هذه الخدمة عبر HTTP العادي وليس HTTPS. شغّلها فقط على شبكة Wi-Fi تثق بها. يمكن لأي شخص على الشبكة نفسها الوصول إليها، ويلزم رمز اقتران لاستخدامها.';

  Future<void> pump(WidgetTester t, String lang, Widget Function(TolbaBridge) screen) async {
    t.view.physicalSize = const Size(800, 6000);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, (c) async => null);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (c) async => throw MissingPluginException(c.method));
    addTearDown(() {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null);
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, null);
    });
    final b = TolbaBridge();
    addTearDown(b.dispose);
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(body: screen(b)),
    ));
    await t.pump(const Duration(seconds: 2));
    await t.pump(const Duration(seconds: 1));
  }

  for (final (lang, text) in [('en', en), ('ar', ar)]) {
    testWidgets('WebServiceScreenWarnsAboutPlainHttpNextToTheSwitch_$lang', (t) async {
      await pump(t, lang, (b) => AnimatedBuilder(animation: b, builder: (_, __) => WebServiceScreen(bridge: b)));
      expect(find.text(isolateBidiRuns(text)), findsOneWidget);
      expect(find.byKey(const Key('web-toggle')), findsOneWidget);
      final warn = t.getTopLeft(find.byKey(const Key('web-http-warning'))).dy;
      expect(warn, lessThan(t.getTopLeft(find.byKey(const Key('web-toggle'))).dy));
      expect(t.takeException(), isNull);
    });

    testWidgets('SettingsWebSectionWarnsAboutPlainHttpNextToTheSwitch_$lang', (t) async {
      await pump(t, lang, (b) => SettingsScreen(bridge: b, onSimpleModeChanged: (_) async {}, onReplayOnboarding: () {}, setSection: (_) {}));
      expect(find.text(isolateBidiRuns(text)), findsOneWidget);
      expect(t.takeException(), isNull);
    });
  }
}
