import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/app_shell.dart';

/// Widget tests for the navigation shell.
///
/// FIXTURE NOTE: the bridge here is a real, un-bootstrapped TolbaBridge used
/// purely as a type fixture (_bridgeFixture) — the shell does not read bridge
/// state and bootstrap() is never called, so no channel calls or timers run.
/// No fake printer/job data exists anywhere in these tests.
TolbaBridge _bridgeFixture() => TolbaBridge();

/// Stateful harness mirroring app.dart's section state so shell navigation
/// actually swaps the rendered page.
class _ShellHarness extends StatefulWidget {
  const _ShellHarness({required this.initialSection});

  final AppSection initialSection;

  @override
  State<_ShellHarness> createState() => _ShellHarnessState();
}

class _ShellHarnessState extends State<_ShellHarness> {
  late AppSection _section = widget.initialSection;

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: TolbaAppShell(
        bridge: _bridgeFixture(),
        destinations: AppDestination.defaultSet,
        activeSection: _section,
        pageBuilder: (context, section) => Text('page:${section.name}'),
        setSection: (section) => setState(() => _section = section),
      ),
    );
  }
}

void main() {
  testWidgets('jobs tab shows the job list screen (A2)', (tester) async {
    // Compact viewport so the bottom NavigationBar is the active shell.
    tester.view.physicalSize = const Size(400, 800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(const _ShellHarness(initialSection: AppSection.dashboard));
    await tester.pumpAndSettle();

    // Tap the bottom-nav "الوظائف" tab cell. NavigationDestination exists as
    // configuration only (never in the element tree) and its label Text is
    // not hit-testable directly, so tap the bar's 3rd-of-6 cell geometry.
    final bar = tester.getRect(find.byType(NavigationBar));
    final cellWidth = bar.width / 6;
    // The harness is Arabic, so the bar runs right to left: the 3rd cell is counted from the right edge. With five
    // cells that was also the middle, so the mirror did not matter; with six it does.
    final rtl = Directionality.of(tester.element(find.byType(NavigationBar))) == TextDirection.rtl;
    final x = rtl ? bar.right - cellWidth * 2.5 : bar.left + cellWidth * 2.5;
    await tester.tapAt(Offset(x, bar.center.dy));
    await tester.pumpAndSettle();

    expect(find.text('page:jobHistory'), findsOneWidget);
  });

  testWidgets('activeSection jobHistory renders the job list page', (tester) async {
    await tester.pumpWidget(const _ShellHarness(initialSection: AppSection.jobHistory));
    await tester.pumpAndSettle();
    expect(find.text('page:jobHistory'), findsOneWidget);
  });

  testWidgets('compact layout uses a bottom NavigationBar', (tester) async {
    tester.view.physicalSize = const Size(400, 800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(const _ShellHarness(initialSection: AppSection.dashboard));
    await tester.pumpAndSettle();

    expect(find.byType(NavigationBar), findsOneWidget);
    expect(find.byType(NavigationRail), findsNothing);
  });

  testWidgets('wide layout uses a rail and exposes the secondary destinations', (tester) async {
    tester.view.physicalSize = const Size(1200, 800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(const _ShellHarness(initialSection: AppSection.dashboard));
    await tester.pumpAndSettle();

    expect(find.byType(NavigationRail), findsOneWidget);
    // Secondary destinations that were unreachable on wide screens before B4.
    expect(find.text('التشخيص'), findsOneWidget);
    // The question screen is not a destination: it appears only with a saved
    // cloud key, so the rail must not offer it.
    expect(find.text('مساعد الذكاء'), findsNothing);
    expect(find.text('خدمة الويب'), findsOneWidget);

    await tester.tap(find.text('التشخيص'));
    await tester.pumpAndSettle();
    expect(find.text('page:diagnostics'), findsOneWidget);
  });

  testWidgets('rail shows no highlighted primary tab for a secondary section', (tester) async {
    tester.view.physicalSize = const Size(1200, 800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(const _ShellHarness(initialSection: AppSection.alerts));
    await tester.pumpAndSettle();

    // Must not crash with selectedIndex out of range; the rail simply has no
    // primary selection while a secondary destination is active.
    expect(find.byType(NavigationRail), findsOneWidget);
    expect(find.text('page:alerts'), findsOneWidget);
  });
}
