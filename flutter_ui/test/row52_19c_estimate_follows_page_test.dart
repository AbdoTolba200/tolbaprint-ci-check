// Row 52.19c: the count on the card follows the page, and the mime chip fits a phone.
//
// Two halves of the same row. The count half is the completion of 52.19b: one ReaderLayout reaches the
// estimate and the file, and if the card kept a count taken for the old page the two would disagree again
// at the UI level. The chip half is the overflow the render found: a 71-character Office mime type ran past
// the edge of the selected-document card at 400dp.
//
// What must turn these red: dropping the re-ask on a layout change; re-asking when the page did not change;
// shortening the mime label by clipping instead of by naming the format.
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/article/article_fetcher.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/reader_layout.dart';
import 'package:tolbaprint_flutter_ui/src/models/short_mime.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/article_print_card.dart';

String fixture(String name) => File('test/fixtures/article/$name').readAsStringSync();

/// A host whose count depends on the page it was asked about, so a stale count is visible as a wrong number.
class Host {
  Host(this.html);
  final String html;
  int estimates = 0;
  ReaderLayout? askedWith;

  Future<ArticleFetchResult> fetch(String url) async => ArticleFetched(html: html, finalUrl: url);

  Future<ArticlePageEstimate?> estimate(String text) async {
    estimates++;
    // The page in force when the question was asked: a narrower page means more pages.
    final pages = askedWith?.pageWidthMm == 148 ? 9 : 4;
    return ArticlePageEstimate(ok: true, pages: pages, estimated: true);
  }

  Future<Map<String, dynamic>> render(String title, List<String> p) async =>
      <String, dynamic>{'ok': true, 'outputPath': '/cache/a.pdf', 'pages': 1};

  Future<Map<String, dynamic>?> use(String path) async => <String, dynamic>{'ok': true};
}

/// The parent in these tests is the source step: it owns the page.
class Page extends StatefulWidget {
  const Page({super.key, required this.host});
  final Host host;

  @override
  State<Page> createState() => PageState();
}

class PageState extends State<Page> {
  ReaderLayout layout = const ReaderLayout();

  void choose(ReaderLayout next) => setState(() => layout = next);

  @override
  Widget build(BuildContext context) => MaterialApp(
        locale: const Locale('en'),
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        home: Scaffold(
          body: SingleChildScrollView(
            child: ArticlePrintCard(
              fetch: widget.host.fetch,
              render: widget.host.render,
              useFile: widget.host.use,
              estimate: (text) {
                widget.host.askedWith = layout;
                return widget.host.estimate(text);
              },
              layout: layout,
              onReady: () {},
            ),
          ),
        ),
      );
}

Future<PageState> open(WidgetTester t, Host host) async {
  await t.pumpWidget(Page(host: host));
  await t.enterText(find.byKey(const ValueKey('article-field')), 'https://example.com/story');
  await t.tap(find.byKey(const ValueKey('article-go')));
  await t.pumpAndSettle();
  return t.state<PageState>(find.byType(Page));
}

String? textOf(WidgetTester t, String key) {
  final f = find.byKey(ValueKey(key));
  return f.evaluate().isEmpty ? null : t.widget<Text>(f).data;
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  testWidgets('changing the page after a count re-asks, and the card shows the count for the page in force',
      (t) async {
    final host = Host(fixture('clean_article.html'));
    final page = await open(t, host);
    final en = await AppLocalizations.delegate.load(const Locale('en'));
    expect(host.estimates, 1);
    expect(textOf(t, 'article-estimate'), en.articleEstimateAbout(4),
        reason: 'A4 is 4 pages in this host');

    page.choose(const ReaderLayout(pageWidthMm: 148));
    await t.pumpAndSettle();

    expect(host.estimates, 2, reason: 'the page changed, so the count must be asked again');
    expect(host.askedWith?.pageWidthMm, 148);
    expect(textOf(t, 'article-estimate'), en.articleEstimateAbout(9),
        reason: 'the number on the card must be the number for the page in force, not the old one');
  });

  testWidgets('a rebuild with the same page asks nothing', (t) async {
    final host = Host(fixture('clean_article.html'));
    final page = await open(t, host);
    expect(host.estimates, 1);
    page.choose(const ReaderLayout());
    await t.pumpAndSettle();
    expect(host.estimates, 1, reason: 'the page did not change, so there is nothing to ask again');
  });

  group('the mime chip label fits a phone', () {
    test('an Office type names the format, not the whole mime', () {
      expect(
        shortMimeLabel(
            'application/vnd.openxmlformats-officedocument.wordprocessingml.document'),
        'DOCX',
      );
      expect(
        shortMimeLabel(
            'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'),
        'XLSX',
      );
      expect(
        shortMimeLabel(
            'application/vnd.openxmlformats-officedocument.presentationml.presentation'),
        'PPTX',
      );
    });

    test('anything else keeps its own subtype, upper case, and never the prefix', () {
      expect(shortMimeLabel('application/pdf'), 'PDF');
      expect(shortMimeLabel('image/jpeg'), 'JPEG');
      expect(shortMimeLabel('image/png'), 'PNG');
      expect(shortMimeLabel(''), '');
    });

    test('every label is short enough for the chip at 400dp', () {
      // The chip had 298dp for icon, gap, padding and text: about 30 characters at 11.5pt bold.
      for (final mime in <String>[
        'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
        'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
        'application/vnd.openxmlformats-officedocument.presentationml.presentation',
        'application/pdf',
        'image/jpeg',
      ]) {
        expect(shortMimeLabel(mime).length, lessThanOrEqualTo(30), reason: mime);
      }
    });
  });
}
