import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/article/article_fetcher.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/article_print_card.dart';

/// Row 52.20: the engine's page estimate reaches the card before anything is
/// rendered, and it is labelled as an estimate.
///
/// Two assertions, on purpose. The first fails if the number stops reaching the
/// screen; the second fails if the number is shown bare, which is worse than
/// showing nothing because it reads as a promise. A third case holds the card to
/// silence when the host cannot estimate at all, so "no estimate" is never
/// filled in with a guess.
///
/// What must turn these red: removing the estimate call from the card; dropping
/// the qualifier Text; rendering before the estimate is shown; or inventing a
/// number when the host answered null.
String fixture(String name) => File('test/fixtures/article/$name').readAsStringSync();

class Harness {
  Harness(this.html, {this.estimateResult});
  final String html;
  final ArticlePageEstimate? estimateResult;

  int renders = 0;
  int ready = 0;
  int estimates = 0;
  String estimatedText = '';

  Future<ArticleFetchResult> fetch(String url) async => ArticleFetched(html: html, finalUrl: url);

  Future<ArticlePageEstimate?> estimate(String text) async {
    estimates++;
    estimatedText = text;
    return estimateResult;
  }

  Future<Map<String, dynamic>> render(String title, List<String> p) async {
    renders++;
    return {'ok': true, 'outputPath': '/cache/a.pdf', 'pages': 1};
  }

  Future<Map<String, dynamic>?> use(String path) async => {'ok': true};
}

Future<void> open(WidgetTester t, Harness h, {String lang = 'en'}) async {
  await t.pumpWidget(MaterialApp(
    locale: Locale(lang),
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    supportedLocales: AppLocalizations.supportedLocales,
    home: Scaffold(body: SingleChildScrollView(
      child: ArticlePrintCard(
        fetch: h.fetch,
        render: h.render,
        useFile: h.use,
        estimate: h.estimate,
        onReady: () => h.ready++,
      ),
    )),
  ));
  await t.enterText(find.byKey(const ValueKey('article-field')), 'https://example.com/story');
  await t.tap(find.byKey(const ValueKey('article-go')));
  await t.pumpAndSettle();
}

String? _text(WidgetTester t, String key) {
  final f = find.byKey(ValueKey(key));
  return f.evaluate().isEmpty ? null : t.widget<Text>(f).data;
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  testWidgets('the estimate is on the card, labelled, and nothing has been rendered yet', (t) async {
    final h = Harness(fixture('clean_article.html'),
        estimateResult: const ArticlePageEstimate(ok: true, pages: 7, estimated: true));
    final en = await AppLocalizations.delegate.load(const Locale('en'));

    await open(t, h);

    // 1. The number the engine gave is on the screen, and it is the engine's.
    expect(h.estimates, 1, reason: 'the card asked the engine once');
    expect(_text(t, 'article-estimate'), en.articleEstimateAbout(7),
        reason: 'the number the host gave is the number the person reads');
    // 2. It says it is an estimate.
    expect(_text(t, 'article-estimate-label'), en.articleEstimateLabel,
        reason: 'a bare number reads as a promise');
    // And nothing was rendered to produce it.
    expect(h.renders, 0, reason: 'the estimate comes before the render, not out of it');
    expect(h.ready, 0);
  });

  testWidgets('the same button then renders, once, and hands the PDF on', (t) async {
    final h = Harness(fixture('clean_article.html'),
        estimateResult: const ArticlePageEstimate(ok: true, pages: 7, estimated: true));
    await open(t, h);
    expect(h.renders, 0);

    await t.tap(find.byKey(const ValueKey('article-go')));
    await t.pumpAndSettle();

    expect(h.renders, 1);
    expect(h.ready, 1);
  });

  testWidgets('a host that cannot estimate gets no number on the card, not a guess', (t) async {
    final h = Harness(fixture('clean_article.html'), estimateResult: null);
    await open(t, h);

    expect(h.estimates, 1);
    expect(find.byKey(const ValueKey('article-estimate')), findsNothing);
    expect(find.byKey(const ValueKey('article-estimate-label')), findsNothing);
    // The card is still usable: silence is not a dead end.
    expect(find.byKey(const ValueKey('article-ready')), findsOneWidget);
    expect(h.renders, 0);
  });

  testWidgets('an exact count is not called an estimate', (t) async {
    final h = Harness(fixture('clean_article.html'),
        estimateResult: const ArticlePageEstimate(ok: true, pages: 4, estimated: false));
    final en = await AppLocalizations.delegate.load(const Locale('en'));
    await open(t, h);

    expect(_text(t, 'article-estimate'), en.articleEstimateExact(4));
    expect(find.byKey(const ValueKey('article-estimate-label')), findsNothing,
        reason: 'a laid-out count is not an estimate and must not be hedged as one');
  });
}
