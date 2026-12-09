// Row 52.19b: the reader's page settings reach the file, not only the estimate.
//
// The defect: `renderArticleToPdf` carried a title and the paragraphs and nothing else, so the host laid
// every article out on A4 whatever the person had chosen. `pageWidthMm` existed, reached
// `estimateArticlePages`, and stopped there - the card could show a page count for a page the PDF would
// never have. These cases hold the width to the render call, and hold the estimate and the render to the
// same numbers.
//
// What must turn them red: dropping the layout from the render call's arguments; sending it on the render
// and not on the estimate (or the other way round); changing the defaults on one call and not the other.
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/reader_layout.dart';

const MethodChannel _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

/// Records what the bridge sends, and answers like the host.
class Host {
  final List<MethodCall> calls = <MethodCall>[];

  Map<String, dynamic>? argsFor(String method) {
    for (final c in calls) {
      if (c.method == method) return (c.arguments as Map).cast<String, dynamic>();
    }
    return null;
  }

  Future<TolbaBridge> attach(WidgetTester tester) async {
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'renderArticleToPdf':
          return <String, dynamic>{'ok': true, 'outputPath': '/tmp/article.pdf', 'pages': 3};
        case 'estimateArticlePages':
          return <String, dynamic>{'ok': true, 'pages': 2, 'estimated': true};
        default:
          return null;
      }
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(_channel, null));
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    return bridge;
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('the layout this side holds is the host rule', () {
    test('accepts what the host accepts and refuses what it refuses', () {
      // The same six cases ArticleExtractorTests pins on the host side.
      expect(const ReaderLayout().valid, isTrue);
      expect(const ReaderLayout(marginMm: 2).valid, isFalse);
      expect(const ReaderLayout(fontPt: 30).valid, isFalse);
      expect(const ReaderLayout(pageWidthMm: 148).valid, isTrue);
      expect(const ReaderLayout(pageWidthMm: 50).valid, isFalse);
      expect(const ReaderLayout(marginMm: 40, pageWidthMm: 130).valid, isFalse,
          reason: 'a page narrower than twice its margin has no text box');
    });

    test('carries the three host argument names', () {
      expect(const ReaderLayout(pageWidthMm: 150).toArgs(),
          <String, dynamic>{'marginMm': 15, 'fontPt': 11, 'pageWidthMm': 150});
    });
  });

  testWidgets('the render call is told a page width at all', (tester) async {
    // The head-red case: this is the call shape that exists at the head, with no layout named. At the head
    // the arguments are {title, paragraphs} and nothing else, so the host cannot know the page.
    final host = Host();
    final bridge = await host.attach(tester);
    final reply = await bridge.renderArticlePdf('Title', <String>['body']);
    expect(reply['ok'], isTrue);
    final args = host.argsFor('renderArticleToPdf');
    expect(args, isNotNull);
    expect(args!.containsKey('pageWidthMm'), isTrue,
        reason: 'the render call sent no page width, so the host laid the file out on its own default');
    expect(args['pageWidthMm'], 210);
    expect(args['marginMm'], 15);
    expect(args['fontPt'], 11);
  });

  testWidgets('a chosen page width reaches the render call', (tester) async {
    final host = Host();
    final bridge = await host.attach(tester);
    await bridge.renderArticlePdf('Title', <String>['body'],
        layout: const ReaderLayout(pageWidthMm: 150, marginMm: 20, fontPt: 13));
    final args = host.argsFor('renderArticleToPdf')!;
    expect(args['pageWidthMm'], 150);
    expect(args['marginMm'], 20);
    expect(args['fontPt'], 13);
  });

  testWidgets('the estimate and the render are told the same page', (tester) async {
    // The pair is the row: a card that promises two pages for a page the file does not have is the defect
    // this closes, and it comes back the moment the two calls are given different numbers.
    final host = Host();
    final bridge = await host.attach(tester);
    const layout = ReaderLayout(pageWidthMm: 148, marginMm: 18, fontPt: 12);
    await bridge.estimateArticlePages(text: 'body text', layout: layout);
    await bridge.renderArticlePdf('Title', <String>['body'], layout: layout);
    final estimate = host.argsFor('estimateArticlePages')!;
    final render = host.argsFor('renderArticleToPdf')!;
    for (final key in <String>['marginMm', 'fontPt', 'pageWidthMm']) {
      expect(render[key], estimate[key], reason: '$key differs between the estimate and the render');
    }
    expect(render['pageWidthMm'], 148);
  });

  testWidgets('no text means no render call at all', (tester) async {
    // Control on the same entry point: an implementation that always answers ok would pass the cases above
    // and fail this one, and so would one that sends a render for an empty article.
    final host = Host();
    final bridge = await host.attach(tester);
    final reply = await bridge.renderArticlePdf('Title', const <String>[]);
    expect(reply['ok'], isFalse);
    expect(reply['reason'], 'NO_TEXT');
    expect(host.argsFor('renderArticleToPdf'), isNull);
  });
}
