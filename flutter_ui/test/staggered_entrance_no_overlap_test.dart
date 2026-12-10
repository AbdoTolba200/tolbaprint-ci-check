import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/screens/about_system_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/alerts_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/dashboard_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/diagnostics_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/help_support_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/print_source_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/motion.dart';

/// An entrance may fade a card in; it may not slide it down over the block beneath it.
///
/// The slide is a fraction of the card's own height (0.18 by default), applied inside the entrance, so
/// the card is painted that far below where it finally sits. On a scrolling list the block underneath is
/// already laid out and painted, so for the length of the entrance the two overlap - measured on this
/// tree at up to 39px on the dashboard, 29px on help, 24px on print source and 9px on about.
///
/// What this proves: on each screen below, no card that is still sliding is painted into the block
/// underneath it. The painted position is read from the entrance's own FractionalTranslation, because
/// the entrance's outer box never moves - reading that box is how a sweep comes back all zeros.
const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
const _events = MethodChannel('com.mtolba.printerhubpro/events');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  final screens = <String, Widget Function(TolbaBridge)>{
    'dashboard': (b) => DashboardScreen(bridge: b, setSection: (_) {}),
    'help': (b) => HelpSupportScreen(bridge: b, setSection: (_) {}, onReplayOnboarding: () {}),
    'print source': (b) => PrintSourceScreen(bridge: b, setSection: (_) {}),
    'about': (b) => AboutSystemScreen(bridge: b, setSection: (_) {}),
    'alerts': (b) => AlertsScreen(bridge: b, setSection: (_) {}),
    'diagnostics': (b) => DiagnosticsScreen(bridge: b),
  };

  for (final screen in screens.entries) {
    testWidgets('${screen.key}: no card slides over the block below it', (tester) async {
      final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(_events, (c) async {
        if (c.method == 'listen' || c.method == 'cancel') return null;
        throw MissingPluginException();
      });
      messenger.setMockMethodCallHandler(_channel, (c) async {
        if (c.method == 'getBootstrap') {
          return <String, Object?>{
            'printers': [
              {
                'id': 'p1',
                'displayName': 'Printer one',
                'onlineState': 'ONLINE',
                'readinessState': 'READY',
                'isDefault': true,
              }
            ],
            'settings': {'darkMode': false},
          };
        }
        if (c.method == 'getQueueRows') return {'rows': <Object?>[]};
        if (c.method == 'getPreviewState') {
          return <String, Object?>{
            'known': true,
            'hasSource': true,
            'previewKind': 'pdf',
            'fileName': 'report.pdf',
            'mimeType': 'application/pdf',
            'sizeBytes': 2048,
            'pageSelectionSupported': true,
            'totalPages': 3,
            'selectedPages': <Object?>[],
            'pageRange': 'All',
            'canSubmit': true,
            'previewAvailable': true,
            'userMessage': '',
            'technicalMessage': '',
          };
        }
        if (c.method == 'getPrintSetupState') {
          return <String, Object?>{
            'fileName': 'report.pdf',
            'mimeType': 'application/pdf',
            'pageCount': 3,
            'pageRange': 'All',
            'selectedPages': <Object?>[],
            'supportsPageSelection': true,
            'canSubmit': true,
          };
        }
        throw MissingPluginException();
      });
      final bridge = TolbaBridge();
      await tester.runAsync(() => bridge.bootstrap());
      bridge.selectPrinter('p1');
      tester.view.physicalSize = const Size(360, 740);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);

      await tester.pumpWidget(MaterialApp(
        locale: const Locale('en'),
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        builder: (context, child) => Directionality(textDirection: TextDirection.rtl, child: child!),
        home: Scaffold(body: screen.value(bridge)),
      ));

      final entrances = find.byType(StaggeredEntrance);
      expect(entrances, findsWidgets,
          reason: '${screen.key} must actually animate something, or this test proves nothing');

      // The painted offset on the first frame: the fraction the entrance is still translated by.
      double? fractionAt(int i) {
        final t = find.descendant(of: entrances.at(i), matching: find.byType(FractionalTranslation));
        if (t.evaluate().isEmpty) return null;
        return tester.widget<FractionalTranslation>(t.first).translation.dy;
      }

      await tester.pump(const Duration(milliseconds: 1));
      final count = entrances.evaluate().length;
      final fractions = <double?>[for (var i = 0; i < count; i++) fractionAt(i)];
      for (var i = 0; i < 6; i++) {
        await tester.pump(const Duration(milliseconds: 120));
      }
      final rects = <Rect>[for (var i = 0; i < count; i++) tester.getRect(entrances.at(i))];

      for (var i = 0; i + 1 < count; i++) {
        final f = fractions[i];
        if (f == null) continue;
        final paintedBottom = rects[i].bottom + f * rects[i].height;
        expect(paintedBottom, lessThanOrEqualTo(rects[i + 1].top + 0.5),
            reason: '${screen.key}: block $i is painted '
                '${(paintedBottom - rects[i + 1].top).toStringAsFixed(1)}px into the block below it '
                'while its entrance runs');
      }

      await tester.pumpWidget(const SizedBox());
      bridge.dispose();
      messenger.setMockMethodCallHandler(_channel, null);
      messenger.setMockMethodCallHandler(_events, null);
    });
  }
}
