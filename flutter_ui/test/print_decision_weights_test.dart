import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/print_decision.dart';

Map<String, Object?> _base(Object? eligible) => {
      'chosenPrinterId': 'p1',
      'chosenPrinterName': 'P1',
      'eligible': eligible,
    };

void main() {
  test('a candidate without weights has an empty list', () {
    final vm = PrintDecisionVm.fromMap(_base([
      {'printerId': 'p1', 'name': 'P1', 'score': 3, 'reasons': <String>[]},
    ]))!;
    expect(vm.eligible.single.weights, isEmpty);
  });

  test('weights are parsed in order with their numbers kept as sent', () {
    final vm = PrintDecisionVm.fromMap(_base([
      {
        'printerId': 'p1',
        'name': 'P1',
        'weights': [
          {'dimension': 'queue', 'weight': 2, 'points': -4.5},
          {'dimension': 'color', 'weight': 1.5, 'points': 3},
        ],
      },
    ]))!;
    final w = vm.eligible.single.weights;
    expect(w.map((e) => e.dimension), ['queue', 'color']);
    expect(w[0].weight, 2);
    expect(w[0].points, -4.5);
    expect(w[1].weight, 1.5);
    expect(w[1].points, 3);
  });

  test('a malformed weight is dropped, never turned into zero', () {
    final vm = PrintDecisionVm.fromMap(_base([
      {
        'printerId': 'p1',
        'name': 'P1',
        'weights': [
          {'dimension': 'queue', 'weight': 'x', 'points': 1},
          {'dimension': '  ', 'weight': 1, 'points': 1},
          {'dimension': 'duplex', 'weight': 1},
          'junk',
          {'dimension': 'ok', 'weight': 0, 'points': 0},
        ],
      },
    ]))!;
    expect(vm.eligible.single.weights.map((e) => e.dimension), ['ok']);
  });

  test('a weights value that is not a list gives an empty list; rejected candidates carry none from the host', () {
    final vm = PrintDecisionVm.fromMap({
      ..._base([
        {'printerId': 'p1', 'name': 'P1', 'weights': 'nope'},
      ]),
      'rejected': [
        {'printerId': 'p2', 'name': 'P2', 'reasons': ['r']},
      ],
    })!;
    expect(vm.eligible.single.weights, isEmpty);
    expect(vm.rejected.single.weights, isEmpty);
  });
}
