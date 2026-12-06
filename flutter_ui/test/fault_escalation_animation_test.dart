import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/fault_next_fix_vm.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/fault_escalation_block.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/fault_web_animation.dart';

/// Only faultNextFix is used by the block; every other member is a Fake no-op that throws if touched.
class _Bridge extends Fake implements TolbaBridge {
  _Bridge(this.answer);
  final Future<FaultNextFixVm> Function(List<String> tried) answer;
  final List<List<String>> calls = <List<String>>[];

  @override
  Future<FaultNextFixVm> faultNextFix({
    String? jobId,
    String printerId = '',
    List<String> tried = const <String>[],
  }) {
    calls.add(List<String>.of(tried));
    return answer(tried);
  }
}

const _web = FaultNextFixVm(
  status: 'found',
  fixKey: 'web|r',
  source: 'web',
  meaningEn: 'The tray is jammed.',
  stepsEn: 'Open the rear cover.\nPull the paper out.\nClose the cover.',
);
const _db = FaultNextFixVm(
  status: 'found',
  fixKey: 'r2',
  source: 'db',
  stepsEn: 'Reseat the tray.\nPress OK.',
  moreLocalFixes: true,
);

Widget _host(_Bridge b, {bool reduceMotion = false, String firstFixKey = 'r'}) => MaterialApp(
      home: MediaQuery(
        data: MediaQueryData(disableAnimations: reduceMotion),
        child: Scaffold(
          body: SingleChildScrollView(
            child: FaultEscalationBlock(bridge: b, firstFixKey: firstFixKey, jobId: 'job1'),
          ),
        ),
      ),
    );

final _marker = find.byKey(const Key('fault-web-unconfirmed'));
final _notFixed = find.byKey(const Key('fault-not-fixed'));

void main() {
  testWidgets('a web fix shows the marker on EVERY frame of its arrival, and the card', (t) async {
    final b = _Bridge((_) async => _web);
    await t.pumpWidget(_host(b));
    await t.tap(_notFixed);
    await t.pump(); // searching
    await t.pump(); // answer lands, reveal starts
    // Breaks if the marker moves inside the reveal or is built after the steps: a frame would show steps
    // without it.
    for (var i = 0; i < 14; i++) {
      expect(_marker, findsOneWidget, reason: 'frame $i of the reveal');
      expect(find.byKey(const Key('fault-web-card')), findsOneWidget);
      await t.pump(const Duration(milliseconds: 50));
    }
    await t.pumpAndSettle();
    expect(find.text('Found online - unconfirmed'), findsOneWidget);
    expect(find.byKey(const Key('fault-next-local')), findsNothing);
    for (var i = 0; i < 3; i++) {
      expect(find.byKey(Key('fault-web-step-$i')), findsOneWidget);
    }
  });

  testWidgets('the web steps really animate in: invisible at the first frame, opaque at the end', (t) async {
    final b = _Bridge((_) async => _web);
    await t.pumpWidget(_host(b));
    await t.tap(_notFixed);
    await t.pump();
    await t.pump();
    double opacityOfLast() => t
        .widget<Opacity>(find
            .ancestor(of: find.byKey(const Key('fault-web-step-2')), matching: find.byType(Opacity))
            .first)
        .opacity;
    // Breaks if FaultWebReveal is removed or returns its child: there is no Opacity ancestor, or it is 1.
    expect(opacityOfLast(), lessThan(0.5));
    await t.pumpAndSettle();
    expect(opacityOfLast(), 1.0);
  });

  testWidgets('a table fix offered the same way shows neither the marker nor the web card', (t) async {
    final b = _Bridge((_) async => _db);
    await t.pumpWidget(_host(b));
    await t.tap(_notFixed);
    await t.pumpAndSettle();
    expect(find.byKey(const Key('fault-next-local')), findsOneWidget);
    expect(_marker, findsNothing);
    expect(find.byKey(const Key('fault-web-card')), findsNothing);
    expect(find.byKey(const Key('fault-web-unconfirmed-why')), findsNothing);
    // A table fix is drawn at once: no reveal wrapper around its steps.
    expect(
        find.ancestor(of: find.byKey(const Key('fault-web-step-0')), matching: find.byType(FaultWebReveal)),
        findsNothing);
  });

  testWidgets('searching shows the moving animation, and under reduced motion only the still frame', (t) async {
    final c = Completer<FaultNextFixVm>();
    final b = _Bridge((_) => c.future);
    await t.pumpWidget(_host(b));
    await t.tap(_notFixed);
    await t.pump();
    expect(find.byKey(FaultWebSearchAnimation.frameKey), findsOneWidget);
    expect(find.byKey(FaultWebSearchAnimation.stillKey), findsNothing);
    c.complete(_web);
    await t.pumpAndSettle();

    final c2 = Completer<FaultNextFixVm>();
    final b2 = _Bridge((_) => c2.future);
    await t.pumpWidget(_host(b2, reduceMotion: true));
    await t.tap(_notFixed);
    await t.pump();
    // Breaks if reduced motion is ignored: the still key would be absent and a controller would be running.
    expect(find.byKey(FaultWebSearchAnimation.stillKey), findsOneWidget);
    c2.complete(_web);
    await t.pump();
    // Under reduced motion the steps are there on the first frame, fully opaque.
    expect(find.byKey(const Key('fault-web-step-2')), findsOneWidget);
    // FaultWebReveal stays in the tree but returns its child as it is: no animation and no opacity above the line.
    expect(find.ancestor(of: find.byKey(const Key('fault-web-step-2')), matching: find.byType(TweenAnimationBuilder<double>)),
        findsNothing);
    expect(find.ancestor(of: find.byKey(const Key('fault-web-step-2')), matching: find.byType(Opacity)), findsNothing);
    expect(_marker, findsOneWidget);
  });

  testWidgets('the tried list shows the host words, never a raw key', (t) async {
    const answer = FaultNextFixVm(
      status: 'found',
      fixKey: 'r2',
      source: 'db',
      stepsEn: 'Reseat the tray.',
      triedLabelsEn: 'Jam Tray\na fix from the maker\'s page',
      moreLocalFixes: true,
    );
    final b = _Bridge((_) async => answer);
    await t.pumpWidget(_host(b, firstFixKey: 'brother|model|display_message|Jam Tray#2'));
    await t.tap(_notFixed);
    await t.pumpAndSettle();
    expect(b.calls.single.single, contains('|'));
    // Breaks if the block goes back to printing the keys it sends: those carry '|' and a '#2' suffix.
    expect(find.text('Jam Tray'), findsOneWidget);
    expect(find.text("a fix from the maker's page"), findsOneWidget);
    expect(find.textContaining('|'), findsNothing);
    expect(find.textContaining('#'), findsNothing);
  });

  testWidgets('rejecting the web fix sends its key back and ends on the exhausted hand-off', (t) async {
    final b = _Bridge((tried) async => tried.contains('web|r')
        ? const FaultNextFixVm(status: 'exhausted')
        : _web);
    await t.pumpWidget(_host(b));
    await t.tap(_notFixed);
    await t.pumpAndSettle();
    expect(_marker, findsOneWidget);
    await t.tap(_notFixed);
    await t.pumpAndSettle();
    // Breaks if the block stops sending the web key it was given, or has no exhausted state.
    expect(b.calls, <List<String>>[<String>['r'], <String>['r', 'web|r']]);
    expect(find.byKey(const Key('fault-exhausted')), findsOneWidget);
    expect(find.byKey(const Key('fault-web-handoff')), findsOneWidget);
    expect(_marker, findsNothing);
    expect(find.byKey(const Key('fault-web-nofix')), findsNothing, reason: 'exhausted is not "nothing found"');
  });
}
