// Row 52.19c: the page control on the source step.
//
// The row promises a person can set the page width and the margins of the article they print. The control
// is the part that makes the promise reachable: it holds the same ReaderLayout the estimate and the render
// are both told (52.19b), and it refuses a page the host's own rule refuses instead of applying it and
// letting the host print something else.
//
// What must turn these red: applying an invalid page instead of refusing it; refusing a page the host
// accepts; emitting a layout that drops the margin; letting the fields drift from the page in force.
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/reader_layout.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/reader_layout_fields.dart';

/// The parent in these tests is the source step: it owns the page and passes it back down.
class Host extends StatefulWidget {
  const Host({super.key});

  @override
  State<Host> createState() => HostState();
}

class HostState extends State<Host> {
  ReaderLayout layout = const ReaderLayout();
  final List<ReaderLayout> applied = <ReaderLayout>[];

  @override
  Widget build(BuildContext context) => MaterialApp(
        home: Scaffold(
          body: SingleChildScrollView(
            child: ReaderLayoutFields(
              layout: layout,
              lang: 'en',
              onChanged: (next) {
                applied.add(next);
                setState(() => layout = next);
              },
            ),
          ),
        ),
      );
}

Future<HostState> pump(WidgetTester tester) async {
  await tester.pumpWidget(const Host());
  await tester.pump();
  return tester.state<HostState>(find.byType(Host));
}

Future<void> typeInto(WidgetTester tester, String key, String value) async {
  await tester.enterText(find.byKey(ValueKey(key)), value);
  await tester.pump();
}

void main() {
  testWidgets('the fields start on the page in force', (tester) async {
    await pump(tester);
    expect(find.text('210'), findsOneWidget);
    expect(find.text('15'), findsOneWidget);
  });

  testWidgets('a page the host accepts is applied, margins and all', (tester) async {
    final host = await pump(tester);
    await typeInto(tester, 'reader-page-width', '148');
    expect(host.applied.length, 1);
    expect(host.applied.last.pageWidthMm, 148);
    expect(host.applied.last.marginMm, 15, reason: 'the margin that was on screen must travel with the width');
    expect(host.applied.last.valid, isTrue);
    expect(find.byKey(const ValueKey('reader-layout-error')), findsNothing);
  });

  testWidgets('a width the rule rejects is refused, not applied', (tester) async {
    final host = await pump(tester);
    await typeInto(tester, 'reader-page-width', '50');
    expect(host.applied, isEmpty, reason: 'a 50mm page is outside ReaderLayout.valid and must not be applied');
    expect(find.byKey(const ValueKey('reader-layout-error')), findsOneWidget);
    expect(find.text('The width is 100 to 420 mm'), findsOneWidget);
    // The page in force is still the one that was there before the refusal.
    expect(host.layout, const ReaderLayout());
  });

  testWidgets('a page too narrow for its own margins is refused', (tester) async {
    // 100mm wide with 30mm margins leaves 40mm of text box, under the host's 60mm floor. The 30mm margin on
    // its own is a page the host accepts, so it is applied first and is what stays in force.
    final host = await pump(tester);
    await typeInto(tester, 'reader-page-margin', '30');
    expect(host.layout.marginMm, 30);
    final before = host.applied.length;
    await typeInto(tester, 'reader-page-width', '100');
    expect(host.applied.length, before, reason: 'the 100mm page must not be applied');
    expect(host.applied.every((l) => l.pageWidthMm != 100), isTrue);
    expect(find.text('The page is too narrow for the text between its margins'), findsOneWidget);
    expect(host.layout.pageWidthMm, 210);
    expect(host.layout.marginMm, 30);
  });

  testWidgets('a margin outside the rule is refused', (tester) async {
    final host = await pump(tester);
    await typeInto(tester, 'reader-page-margin', '45');
    expect(host.applied, isEmpty);
    expect(find.text('The margin is 5 to 40 mm'), findsOneWidget);
  });

  testWidgets('the error clears when a good page follows it', (tester) async {
    final host = await pump(tester);
    await typeInto(tester, 'reader-page-width', '50');
    expect(find.byKey(const ValueKey('reader-layout-error')), findsOneWidget);
    await typeInto(tester, 'reader-page-width', '148');
    expect(find.byKey(const ValueKey('reader-layout-error')), findsNothing);
    expect(host.applied.single.pageWidthMm, 148);
  });
}
