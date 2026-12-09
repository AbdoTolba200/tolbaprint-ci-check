import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/article/article_extractor.dart';
import 'package:tolbaprint_flutter_ui/src/article/article_fetcher.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/article_print_card.dart';

String fixture(String name) =>
    File('test/fixtures/article/$name').readAsStringSync();

class Harness {
  Harness(this.html, {this.fetchResult, this.renderResult, this.useResult});
  final String? html;
  final ArticleFetchResult? fetchResult;
  final Map<String, dynamic>? renderResult;
  final Map<String, dynamic>? useResult;
  int renders = 0;
  int uses = 0;
  int ready = 0;
  List<String> renderedParagraphs = [];

  Future<ArticleFetchResult> fetch(String url) async =>
      fetchResult ?? ArticleFetched(html: html!, finalUrl: url);

  Future<Map<String, dynamic>> render(String title, List<String> p) async {
    renders++;
    renderedParagraphs = p;
    return renderResult ?? {'ok': true, 'outputPath': '/cache/a.pdf', 'pages': 1};
  }

  Future<Map<String, dynamic>?> use(String path) async {
    uses++;
    return useResult ?? {'ok': true};
  }
}

Future<void> run(WidgetTester t, Harness h, {String lang = 'en'}) async {
  await t.pumpWidget(MaterialApp(
    locale: Locale(lang),
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    supportedLocales: AppLocalizations.supportedLocales,
    home: Scaffold(
      body: SingleChildScrollView(
        child: ArticlePrintCard(
          fetch: h.fetch,
          render: h.render,
          useFile: h.use,
          onReady: () => h.ready++,
        ),
      ),
    ),
  ));
  await t.enterText(find.byKey(const ValueKey('article-field')), 'https://example.com/story');
  await t.tap(find.byKey(const ValueKey('article-go')));
  await t.pumpAndSettle();
  // Row 52.20: extraction now stops at the estimate so the person sees it before
  // anything is rendered; the same button continues from there.
  if (find.byKey(const ValueKey('article-ready')).evaluate().isNotEmpty) {
    await t.tap(find.byKey(const ValueKey('article-go')));
    await t.pumpAndSettle();
  }
}

String? message(WidgetTester t) {
  final f = find.byKey(const ValueKey('article-message'));
  return f.evaluate().isEmpty ? null : t.widget<Text>(f).data;
}

void main() {
  testWidgets('paywalled page shows the refusal and hands nothing on', (t) async {
    final h = Harness(fixture('paywalled.html'));
    await run(t, h);
    final en = await AppLocalizations.delegate.load(const Locale('en'));
    expect(message(t), en.articleErrProtected);
    expect(h.renders, 0);
    expect(h.uses, 0);
    expect(h.ready, 0);
  });

  testWidgets('the refusal is Arabic in the Arabic UI', (t) async {
    final h = Harness(fixture('paywalled.html'));
    await run(t, h, lang: 'ar');
    final ar = await AppLocalizations.delegate.load(const Locale('ar'));
    final en = await AppLocalizations.delegate.load(const Locale('en'));
    expect(message(t), ar.articleErrProtected);
    expect(message(t), isNot(en.articleErrProtected));
    expect(message(t), matches(RegExp(r'[\u0600-\u06FF]')));
  });

  testWidgets('ad-heavy page renders only the article and continues', (t) async {
    final h = Harness(fixture('ad_heavy.html'));
    await run(t, h);
    expect(message(t), isNull);
    expect(h.renders, 1);
    expect(h.renderedParagraphs.join(' '), contains('signal failures'));
    expect(h.renderedParagraphs.join(' '), isNot(contains('Buy now')));
    expect(h.uses, 1);
    expect(h.ready, 1);
  });

  testWidgets('an unreadable page says so and renders nothing', (t) async {
    final h = Harness('<html><body><p>Hi</p></body></html>');
    await run(t, h);
    final en = await AppLocalizations.delegate.load(const Locale('en'));
    expect(message(t), en.articleErrUnreadable);
    expect(h.renders, 0);
    expect(h.ready, 0);
  });

  testWidgets('a fetch failure shows its own message', (t) async {
    final h = Harness(null,
        fetchResult: const ArticleFetchFailed(ArticleFetchProblem.accessRefused, status: 403));
    await run(t, h);
    final en = await AppLocalizations.delegate.load(const Locale('en'));
    expect(message(t), en.articleErrAccess);
    expect(h.renders, 0);
  });

  testWidgets('a failed PDF render is reported, nothing is opened', (t) async {
    final h = Harness(fixture('clean_article.html'),
        renderResult: {'ok': false, 'reason': 'RENDER_FAILED'});
    await run(t, h);
    final en = await AppLocalizations.delegate.load(const Locale('en'));
    expect(message(t), en.articleErrRender);
    expect(h.uses, 0);
    expect(h.ready, 0);
  });

  testWidgets('a print flow that cannot open the PDF is reported', (t) async {
    final h = Harness(fixture('clean_article.html'));
    final hh = Harness(fixture('clean_article.html'));
    // useResult null means the host could not open it.
    final nullUse = _NullUse(hh);
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(
        body: ArticlePrintCard(
          fetch: h.fetch,
          render: h.render,
          useFile: nullUse.use,
          onReady: () => h.ready++,
        ),
      ),
    ));
    await t.enterText(find.byKey(const ValueKey('article-field')), 'https://example.com/s');
    await t.tap(find.byKey(const ValueKey('article-go')));
    await t.pumpAndSettle();
    // Row 52.20: the first tap stops at the estimate; the second renders.
    if (find.byKey(const ValueKey('article-ready')).evaluate().isNotEmpty) {
      await t.tap(find.byKey(const ValueKey('article-go')));
      await t.pumpAndSettle();
    }
    final en = await AppLocalizations.delegate.load(const Locale('en'));
    expect(message(t), en.articleErrUse);
    expect(h.ready, 0);
  });

  testWidgets('a bad link never reaches the network', (t) async {
    final h = Harness(fixture('clean_article.html'));
    await t.pumpWidget(MaterialApp(
      locale: const Locale('en'),
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      supportedLocales: AppLocalizations.supportedLocales,
      home: Scaffold(
        body: ArticlePrintCard(
          fetch: (u) async => throw StateError('fetch must not run'),
          render: h.render,
          useFile: h.use,
          onReady: () => h.ready++,
        ),
      ),
    ));
    await t.enterText(find.byKey(const ValueKey('article-field')), 'not a link');
    await t.tap(find.byKey(const ValueKey('article-go')));
    await t.pumpAndSettle();
    final en = await AppLocalizations.delegate.load(const Locale('en'));
    expect(message(t), en.articleErrInvalid);
  });

  test('every failure has a non-empty message in Arabic and English', () async {
    for (final code in ['ar', 'en']) {
      final l = await AppLocalizations.delegate.load(Locale(code));
      for (final r in ArticleFailureReason.values) {
        expect(articleFailureText(l, r).trim(), isNotEmpty, reason: '$code $r');
      }
      for (final p in ArticleFetchProblem.values) {
        expect(articleFetchText(l, p).trim(), isNotEmpty, reason: '$code $p');
      }
    }
  });
}

class _NullUse {
  _NullUse(this.h);
  final Harness h;
  Future<Map<String, dynamic>?> use(String path) async => null;
}
