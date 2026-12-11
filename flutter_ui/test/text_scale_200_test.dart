import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/arrival_hold.dart';
import 'package:tolbaprint_flutter_ui/src/models/failure_reroute.dart';
import 'package:tolbaprint_flutter_ui/src/models/history_query.dart';
import 'package:tolbaprint_flutter_ui/src/models/printer_location.dart';
import 'package:tolbaprint_flutter_ui/src/screens/diagnostics_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/discovery_results_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/job_history_screen.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/arrival_hold_section.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/failure_reroute_card.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/history_tiles.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/printer_location_widgets.dart';

/// Row 75 and 77, for the widgets added in section 50: at 200% text size, in
/// RTL and LTR, on a narrow phone, nothing overflows and interactive controls
/// are at least 48 by 48. An overflow makes flutter_test fail the test.
Future<void> pumpAt(WidgetTester t, Widget child, TextDirection dir) async {
  t.view.physicalSize = const Size(360, 740);
  t.view.devicePixelRatio = 1;
  addTearDown(t.view.reset);
  await t.pumpWidget(MaterialApp(
    builder: (c, w) => MediaQuery(
      data: MediaQuery.of(c).copyWith(textScaler: const TextScaler.linear(2.0)),
      child: Directionality(textDirection: dir, child: w!),
    ),
    home: Scaffold(body: SingleChildScrollView(child: child)),
  ));
  await t.pump();
}

void expectTapTargets(WidgetTester t) {
  for (final type in [FilledButton, TextButton, OutlinedButton, ChoiceChip, Checkbox, Switch]) {
    for (final e in t.elementList(find.byType(type))) {
      final size = t.getSize(find.byWidget(e.widget));
      // Row 50.75: no carve-out by type. A switch or a checkbox inside a tile is aimed at through the
      // whole tile, so the target measured for those two is the tile's row - the control's own painted
      // box is 40 high in Material 3 and is not what a finger hits. Everything else is measured on the
      // control itself.
      if (type == Switch || type == Checkbox) {
        final tile = find.ancestor(of: find.byWidget(e.widget), matching: find.byType(ListTile));
        final target = tile.evaluate().isEmpty ? size : t.getSize(tile.first);
        expect(target.height >= 48, isTrue, reason: '$type row is ${target.height} high');
        expect(target.width >= 48, isTrue, reason: '$type row is ${target.width} wide');
        continue;
      }
      expect(size.height >= 48, isTrue, reason: '$type is ${size.height} high');
      expect(size.width >= 48, isTrue, reason: '$type is ${size.width} wide');
    }
  }
}

HistoryEntry he(HistoryResult r) => HistoryEntry(
    id: '1',
    documentName: 'تقرير المبيعات الشهري للربع الأخير من السنة المالية.pdf',
    printerName: 'طابعة الدور الثاني',
    docType: 'pdf',
    result: r,
    at: DateTime(2026, 12, 4));

void main() {
  for (final dir in [TextDirection.rtl, TextDirection.ltr]) {
    final name = dir == TextDirection.rtl ? 'rtl' : 'ltr';

    testWidgets('row 75/77: hold section at 200% $name', (t) async {
      await pumpAt(t, HoldUntilSection(localeName: 'ar', onHold: (_) {}), dir);
      await t.tap(find.byKey(const Key('hold-until-switch')));
      await t.pump();
      await t.enterText(find.byKey(const Key('hold-value-field')),
          'شبكة المكتب الرئيسية');
      await t.pump();
      expect(t.takeException(), isNull);
      expectTapTargets(t);
    });

    testWidgets('row 75/77: held tile at 200% $name', (t) async {
      final h = ArrivalHold(
          id: 'a',
          condition: HoldCondition.network('شبكة المكتب الرئيسية'),
          createdAt: DateTime(2026, 12, 4));
      await pumpAt(
          t, HeldJobTile(hold: h, localeName: 'ar', onCancel: () {}), dir);
      expect(t.takeException(), isNull);
    });

    testWidgets('row 75/77: failure card at 200% $name', (t) async {
      await pumpAt(
          t,
          FailureRerouteCard(
              localeName: 'ar',
              counts: const FailureCounts(confirmed: 2, unconfirmed: 1, notSent: 7),
              reason: 'الطابعة غير متصلة بالشبكة حاليًا.',
              diffs: diffPlan(const PlanNeeds(paper: 'A4', color: true, duplex: true),
                  const PrinterTraits(papers: {'Letter'}, color: false)),
              onOpenDiagnostics: () {},
              onReroute: (_) {}),
          dir);
      expect(t.takeException(), isNull);
      expectTapTargets(t);
    });

    testWidgets('row 75/77: history tile and filters at 200% $name', (t) async {
      await pumpAt(
          t,
          Column(children: [
            HistoryFilterBar(
                localeName: 'ar',
                filter: const HistoryFilter(),
                printers: const ['طابعة الدور الثاني'],
                docTypes: const ['pdf'],
                onChanged: (_) {}),
            HistoryGroupTile(
                group: HistoryGroup([he(HistoryResult.unconfirmed)]),
                localeName: 'ar',
                recheck: (_) async => const PrinterNow(
                    exists: true, online: false, supportsDocType: true),
                onReprint: (_) {}),
          ]),
          dir);
      expect(t.takeException(), isNull);
    });

    testWidgets('row 75/77: location lines at 200% $name', (t) async {
      await pumpAt(
          t,
          const Column(children: [
            PrinterNoteLine(
                note: 'الدور الثاني، غرفة 204، بجوار المصعد الرئيسي للمبنى',
                localeName: 'ar',
                emphasis: true),
            DistanceLine(estimate: WalkEstimate(300), localeName: 'ar'),
          ]),
          dir);
      expect(t.takeException(), isNull);
    });
  }

  // Row 77: the main screens themselves at 200%, in both directions. An overflow
  // fails the test in flutter_test, which is exactly what the row asks about:
  // text that is cut off or elements that overlap. The TalkBack half of this row
  // is stopped by the scope decision and is deliberately not tested here.
  group('row 77: main screens at 200%', () {
    const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

    setUp(() {
      // An empty host: every read answers nothing, so the screens show their
      // empty states instead of failing on a missing platform channel.
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async => null);
    });

    tearDown(() {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    });

    Future<void> pumpScreen(
        WidgetTester t, Widget screen, TextDirection dir) async {
      t.view.physicalSize = const Size(360, 740);
      t.view.devicePixelRatio = 1;
      addTearDown(t.view.reset);
      await t.pumpWidget(MaterialApp(
        theme: buildTolbaTheme(Brightness.light),
        locale: Locale(dir == TextDirection.rtl ? 'ar' : 'en'),
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        builder: (c, w) => MediaQuery(
          data: MediaQuery.of(c)
              .copyWith(textScaler: const TextScaler.linear(2.0)),
          child: Directionality(textDirection: dir, child: w!),
        ),
        home: Scaffold(body: screen),
      ));
      await t.pump();
      await t.pump(const Duration(milliseconds: 50));
    }

    for (final dir in [TextDirection.rtl, TextDirection.ltr]) {
      final name = dir == TextDirection.rtl ? 'rtl' : 'ltr';

      testWidgets('discovery results at 200% $name', (t) async {
        await pumpScreen(
            t,
            DiscoveryResultsScreen(bridge: TolbaBridge(), setSection: (_) {}),
            dir);
        expect(t.takeException(), isNull);
      });

      testWidgets('job history at 200% $name', (t) async {
        await pumpScreen(
            t, JobHistoryScreen(bridge: TolbaBridge(), setSection: (_) {}), dir);
        expect(t.takeException(), isNull);
      });

      testWidgets('settings at 200% $name', (t) async {
        await pumpScreen(
            t,
            SettingsScreen(
              bridge: TolbaBridge(),
              onSimpleModeChanged: (_) async {},
              onReplayOnboarding: () {},
              setSection: (_) {},
            ),
            dir);
        expect(t.takeException(), isNull);
      });

      testWidgets('diagnostics at 200% $name', (t) async {
        await pumpScreen(t, DiagnosticsScreen(bridge: TolbaBridge()), dir);
        expect(t.takeException(), isNull);
      });
    }
  });
}
