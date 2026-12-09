import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:tolbaprint_flutter_ui/src/widgets/text_column_row.dart';

const _name = 'HP Smart Tank 580 series';

Widget _harness({
  required double width,
  double trailingWidth = 200,
  List<Widget> leading = const <Widget>[],
  double leadingWidth = 0,
}) {
  return MaterialApp(
    home: Scaffold(
      body: Center(
        child: SizedBox(
          width: width,
          child: TextColumnRow(
            leading: leading,
            leadingWidth: leadingWidth,
            trailing: [
              SizedBox(
                width: trailingWidth,
                height: 24,
                child: const ColoredBox(key: ValueKey('trailing'), color: Colors.amber),
              ),
            ],
            text: const Text(
              _name,
              key: ValueKey('text'),
              maxLines: 2,
              overflow: TextOverflow.ellipsis,
            ),
          ),
        ),
      ),
    ),
  );
}

void main() {
  testWidgets('text column keeps its floor when the row is tight', (tester) async {
    await tester.pumpWidget(_harness(width: 300));
    final size = tester.getSize(find.byKey(const ValueKey('text')));
    expect(size.width, greaterThanOrEqualTo(kTextColumnMinWidth - 0.5));
  });

  testWidgets('trailing content is clamped instead of squeezing the text', (tester) async {
    await tester.pumpWidget(_harness(width: 300, trailingWidth: 400));
    final text = tester.getSize(find.byKey(const ValueKey('text')));
    final trailing = tester.getSize(find.byKey(const ValueKey('trailing')));
    expect(text.width, greaterThanOrEqualTo(kTextColumnMinWidth - 0.5));
    expect(trailing.width, lessThanOrEqualTo(300 - kTextColumnMinWidth));
  });

  testWidgets('text takes the room when there is room', (tester) async {
    await tester.pumpWidget(_harness(width: 600, trailingWidth: 120));
    final text = tester.getSize(find.byKey(const ValueKey('text')));
    expect(text.width, greaterThan(300));
  });

  testWidgets('declared leading content counts against the text', (tester) async {
    await tester.pumpWidget(
      _harness(
        width: 320,
        leading: const [SizedBox(width: 64, height: 24, child: ColoredBox(color: Colors.blue))],
        leadingWidth: 64,
      ),
    );
    final text = tester.getSize(find.byKey(const ValueKey('text')));
    expect(text.width, greaterThanOrEqualTo(kTextColumnMinWidth - 0.5));
    expect(text.width, lessThan(320 - 64));
  });

  testWidgets('horizontal trailing keeps a fixed field at its width', (tester) async {
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: Center(
          child: SizedBox(
            width: 300,
            child: TextColumnRow(
              minTextWidth: 120,
              trailingGap: 12,
              trailingAxis: Axis.horizontal,
              text: const Text(
                _name,
                key: ValueKey('text'),
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
              ),
              trailing: [
                SizedBox(
                  key: const ValueKey('field'),
                  width: 120,
                  child: const TextField(decoration: InputDecoration(labelText: 'Price')),
                ),
                IconButton(onPressed: () {}, icon: const Icon(Icons.delete_outline)),
              ],
            ),
          ),
        ),
      ),
    ));
    expect(tester.getSize(find.byKey(const ValueKey('field'))).width, 120);
    expect(
      tester.getSize(find.byKey(const ValueKey('text'))).width,
      greaterThanOrEqualTo(kTextColumnMinWidth - 0.5),
    );
  });
}
