import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/dashboard_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/gradient_hero.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_card.dart' show PrinterVisual;

/// The printer's name on the dashboard is whole, and the card still puts it beside the tile when it fits.
///
/// The hero gave the name whatever was left after a fixed 76 dp tile and 16 dp of spacing: 188 dp on a 360 dp phone.
/// The app's headline style needs 212 dp for "Office HP", so every ordinary printer name was ellipsised at scale 1.0
/// in both languages, and the gap widened as text scaled up. The card now measures the name and, when it does not fit
/// beside the tile, gives it the whole card width on its own line and lets it wrap.
///
/// What this covers: the real dashboard at a phone width and at a wide one, in both languages, at 1.0 and 2.0 text
/// scale - that the name is not ellipsised, that it is not squeezed into a narrower box than the card gives it, and
/// that the one-line layout survives where the name does fit.
/// What it does not cover: a device's own font metrics, and the rest of the hero's layout below the name.
const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  Map<String, dynamic> printer(String name) => <String, dynamic>{
        'id': 'p1',
        'displayName': name,
        'vendor': 'HP',
        'model': 'LaserJet Pro M404dn',
        'onlineState': 'ONLINE',
        'readinessState': 'READY',
        'connectionKind': 'network',
        'primaryProtocol': 'IPP',
        'ipAddress': '192.168.1.50',
        'isDefault': true,
      };

  Future<TolbaBridge> pumpDashboard(WidgetTester tester, String locale, double scale, double width,
      String name) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      if (call.method == 'getBootstrap') {
        return <String, dynamic>{
          'printers': <Map<String, dynamic>>[printer(name)],
          'jobs': <dynamic>[],
          'settings': const <String, dynamic>{},
        };
      }
      return null;
    });
    tester.view.physicalSize = Size(width, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    await tester.pumpWidget(MaterialApp(
      locale: Locale(locale),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      builder: (context, child) => MediaQuery(
        data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(scale)),
        child: child!,
      ),
      home: Scaffold(body: DashboardScreen(bridge: bridge, setSection: (_) {})),
    ));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    return bridge;
  }

  double wantedWidth(WidgetTester tester, Text text, double scale) {
    final painter = TextPainter(
      text: TextSpan(text: text.data, style: text.style),
      textDirection: TextDirection.ltr,
      maxLines: 1,
      textScaler: TextScaler.linear(scale),
    )..layout();
    final w = painter.width;
    painter.dispose();
    return w;
  }

  testWidgets('at a phone width the name is whole, on its own line, in Arabic and in English', (tester) async {
    for (final locale in ['ar', 'en']) {
      for (final scale in [1.0, 2.0]) {
        const name = 'Office HP';
        final bridge = await pumpDashboard(tester, locale, scale, 360, name);
        final nameFinder = find.text(name);
        expect(nameFinder, findsOneWidget);
        final text = tester.widget<Text>(nameFinder);
        final rect = tester.getRect(nameFinder);
        final card = tester.getRect(find.byType(GradientHeroCard).first);

        expect(text.overflow, isNot(TextOverflow.ellipsis),
            reason: 'the name must not be cut at $locale/$scale');
        expect(text.maxLines, isNull, reason: 'the name is allowed to wrap rather than being cut at $locale/$scale');
        // The box it gets is the whole card width, never a slice of it: it takes what it needs when that fits, and
        // the full width when it does not (and then it wraps, which the overflow check above already covers).
        final wanted = wantedWidth(tester, text, scale);
        final available = card.width - 48;
        expect(rect.width, greaterThanOrEqualTo((wanted < available ? wanted : available) - 0.5),
            reason: 'the name is squeezed into a narrower box than the card gives it at $locale/$scale: '
                'has ${rect.width}, wanted $wanted, available $available');
        expect(rect.left, greaterThanOrEqualTo(card.left - 0.5), reason: 'the name must stay inside the card');
        expect(rect.right, lessThanOrEqualTo(card.right + 0.5), reason: 'the name must stay inside the card');

        await tester.pumpWidget(const SizedBox());
        bridge.dispose();
      }
    }
  });

  testWidgets('a long name at 2x text scale wraps inside the card instead of being cut', (tester) async {
    for (final locale in ['ar', 'en']) {
      const name = 'HP LaserJet Pro M404dn — الطابق الثالث';
      final bridge = await pumpDashboard(tester, locale, 2.0, 360, name);
      final nameFinder = find.text(name);
      final text = tester.widget<Text>(nameFinder);
      final rect = tester.getRect(nameFinder);
      final card = tester.getRect(find.byType(GradientHeroCard).first);
      expect(text.overflow, isNot(TextOverflow.ellipsis), reason: 'a long name must wrap, not be cut ($locale)');
      expect(rect.right, lessThanOrEqualTo(card.right + 0.5), reason: 'and it must wrap inside the card ($locale)');
      expect(rect.height, greaterThan(40), reason: 'more than one line was needed, so it must have wrapped ($locale)');
      await tester.pumpWidget(const SizedBox());
      bridge.dispose();
    }
  });

  testWidgets('a short name on a wide screen keeps the one-line layout beside the tile', (tester) async {
    const name = 'Office HP';
    final bridge = await pumpDashboard(tester, 'en', 1.0, 900, name);
    final nameFinder = find.text(name);
    final text = tester.widget<Text>(nameFinder);
    final nameRect = tester.getRect(nameFinder);
    final tile = tester.getRect(find.byType(PrinterVisual).first);
    expect(text.maxLines, 1, reason: 'where the name fits beside the tile, the card keeps one line');
    expect(nameRect.left, greaterThan(tile.right),
        reason: 'the name sits beside the tile on a wide screen, not under it');
    await tester.pumpWidget(const SizedBox());
    bridge.dispose();
  });
}
