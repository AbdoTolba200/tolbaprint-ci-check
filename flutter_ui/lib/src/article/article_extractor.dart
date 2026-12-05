// Article readability pass for the print-from-web path (spec row 52.23).
//
// Pure Dart, no dependencies. Takes fetched HTML and returns either the
// article text or an explicit failure. It never returns an empty document as
// if it were a result: a page that is protected, or that yields too little
// text, comes back as [ArticleFailure] with a reason the UI shows to the user.
//
// Limits (stated, not hidden): this is a heuristic over a small tolerant tag
// parser, not a browser. Pages that render their text with JavaScript yield
// little text and are reported as unreadable. Paywall detection is by markers
// in the markup and by common phrases; it will miss unmarked paywalls.

enum ArticleFailureReason { protectedPage, unreadable }

sealed class ArticleExtraction {
  const ArticleExtraction();
}

class ArticleText extends ArticleExtraction {
  const ArticleText({required this.title, required this.paragraphs});
  final String title;
  final List<String> paragraphs;

  int get wordCount => paragraphs.fold(0, (n, p) => n + _words(p));

  /// Plain text to hand to the print pipeline: title, blank line, paragraphs.
  String toPlainText() => '$title\n\n${paragraphs.join('\n\n')}';
}

class ArticleFailure extends ArticleExtraction {
  const ArticleFailure(this.reason);

  /// The UI turns this into a localized message (arb keys articleErrProtected
  /// and articleErrUnreadable). There is deliberately no English text here.
  final ArticleFailureReason reason;
}

/// Fewer words than this after cleanup is treated as "could not parse".
const int minArticleWords = 60;

int _words(String s) =>
    s.trim().isEmpty ? 0 : s.trim().split(RegExp(r'\s+')).length;

ArticleExtraction extractArticle(String html) {
  if (html.trim().isEmpty) {
    return const ArticleFailure(ArticleFailureReason.unreadable);
  }
  if (_looksProtected(html)) {
    return const ArticleFailure(ArticleFailureReason.protectedPage);
  }

  final cleaned = html
      .replaceAll(RegExp(r'<!--[\s\S]*?-->'), ' ')
      .replaceAll(
          RegExp(r'<(script|style|noscript|svg|template)\b[\s\S]*?</\1\s*>',
              caseSensitive: false),
          ' ');
  final root = _parse(cleaned);

  final scope = _findFirst(root, 'article') ??
      _findFirst(root, 'main') ??
      _findFirst(root, 'body') ??
      root;

  final title = _title(scope, root);
  final out = <String>[];
  _collect(scope, out);

  final seen = <String>{};
  final paragraphs = <String>[
    for (final p in out)
      if (seen.add(p)) p
  ];
  // The title is printed separately; drop an identical leading heading.
  if (paragraphs.isNotEmpty && paragraphs.first == title) {
    paragraphs.removeAt(0);
  }

  final result = ArticleText(title: title, paragraphs: paragraphs);
  if (result.wordCount < minArticleWords) {
    return const ArticleFailure(ArticleFailureReason.unreadable);
  }
  return result;
}

// ---------------------------------------------------------------- protection

final RegExp _protectedAttr = RegExp(
    r'''(?:class|id|data-[a-z-]+)\s*=\s*["'][^"']*\b(?:paywall|pay-wall|regwall|subscriber-only|subscribers-only|premium-wall|metered-wall)\b[^"']*["']''',
    caseSensitive: false);

final RegExp _notFreeLd = RegExp(
    r'''"isAccessibleForFree"\s*:\s*(?:false|"false")''',
    caseSensitive: false);

final RegExp _protectedPhrase = RegExp(
    r'subscribe to continue reading|subscribers? only|sign in to (?:continue|keep) reading|log in to (?:continue|keep) reading|create a free account to continue|this content is for (?:paid )?subscribers',
    caseSensitive: false);

/// HEURISTIC, NOT A PROOF. This only finds paywalls that announce themselves:
/// a paywall class or id, `isAccessibleForFree: false` in the page data, or a
/// stock phrase in the visible text. A page that hides its paywall behind
/// scripts, or that simply serves a teaser with no marker, passes this check.
/// So a successful extraction does NOT mean the page was public or complete:
/// it means no marker was found. Do not use a clean result as evidence of
/// access. A false positive is possible too (a marker class on a free page).
bool _looksProtected(String html) {
  if (_protectedAttr.hasMatch(html) || _notFreeLd.hasMatch(html)) return true;
  // Phrase check runs on visible text only, not scripts or styles.
  final visible = html
      .replaceAll(RegExp(r'<!--[\s\S]*?-->'), ' ')
      .replaceAll(
          RegExp(r'<(script|style|noscript|svg|template)\b[\s\S]*?</\1\s*>',
              caseSensitive: false),
          ' ')
      .replaceAll(RegExp(r'<[^>]*>'), ' ');
  return _protectedPhrase.hasMatch(visible);
}

// -------------------------------------------------------------------- parser

class _Node {
  _Node(this.tag, this.attrs);
  final String tag;
  final String attrs;
  final List<Object> children = []; // _Node or String
}

const Set<String> _void = {
  'area', 'base', 'br', 'col', 'embed', 'hr', 'img', 'input', 'link', 'meta',
  'param', 'source', 'track', 'wbr',
};

final RegExp _tagRe = RegExp(
    r'''<(/?)([a-zA-Z][a-zA-Z0-9]*)((?:"[^"]*"|'[^']*'|[^>"'])*)>''');

_Node _parse(String html) {
  final root = _Node('#root', '');
  final stack = <_Node>[root];
  var pos = 0;
  for (final m in _tagRe.allMatches(html)) {
    if (m.start > pos) stack.last.children.add(html.substring(pos, m.start));
    pos = m.end;
    final closing = m.group(1) == '/';
    final tag = m.group(2)!.toLowerCase();
    final attrs = m.group(3) ?? '';
    if (closing) {
      final i = stack.lastIndexWhere((n) => n.tag == tag);
      if (i > 0) stack.removeRange(i, stack.length);
    } else {
      final node = _Node(tag, attrs);
      stack.last.children.add(node);
      if (!_void.contains(tag) && !attrs.trimRight().endsWith('/')) {
        stack.add(node);
      }
    }
  }
  if (pos < html.length) stack.last.children.add(html.substring(pos));
  return root;
}

_Node? _findFirst(_Node n, String tag) {
  if (_isJunk(n)) return null;
  if (n.tag == tag) return n;
  for (final c in n.children) {
    if (c is _Node) {
      final f = _findFirst(c, tag);
      if (f != null) return f;
    }
  }
  return null;
}

// ------------------------------------------------------------------- cleanup

const Set<String> _junkTags = {
  'nav', 'aside', 'footer', 'form', 'iframe', 'button', 'figure', 'select',
  'dialog', 'audio', 'video', 'canvas',
};

const Set<String> _junkWords = {
  'ad', 'ads', 'advert', 'advertisement', 'adslot', 'sponsored', 'promo',
  'promoted', 'cookie', 'cookies', 'consent', 'newsletter', 'share',
  'sharing', 'social', 'sidebar', 'related', 'recommended', 'comments',
  'comment', 'banner', 'popup', 'modal', 'subscribe', 'breadcrumb',
  'breadcrumbs', 'outbrain', 'taboola',
};

final RegExp _classIdRe =
    RegExp(r'''\b(?:class|id)\s*=\s*(?:"([^"]*)"|'([^']*)')''',
        caseSensitive: false);

bool _isJunk(_Node n) {
  if (_junkTags.contains(n.tag)) return true;
  final a = n.attrs.toLowerCase();
  if (RegExp(r'\bhidden\b').hasMatch(a) || a.contains('aria-hidden="true"')) {
    return true;
  }
  if (RegExp(r'''role\s*=\s*["'](?:navigation|banner|complementary|contentinfo|dialog)["']''')
      .hasMatch(a)) {
    return true;
  }
  for (final m in _classIdRe.allMatches(n.attrs)) {
    final v = (m.group(1) ?? m.group(2) ?? '').toLowerCase();
    for (final w in v.split(RegExp(r'[^a-z0-9]+'))) {
      if (_junkWords.contains(w)) return true;
    }
  }
  return false;
}

const Set<String> _blocks = {'h1', 'h2', 'h3', 'h4', 'p', 'li', 'blockquote', 'pre'};

final RegExp _boilerplateLine = RegExp(
    r'^(advertisement|sponsored|sign up|subscribe|read more|related|share|follow us|click here|all rights reserved)',
    caseSensitive: false);

void _collect(_Node n, List<String> out) {
  for (final c in n.children) {
    if (c is! _Node || _isJunk(c)) continue;
    if (_blocks.contains(c.tag)) {
      final t = _text(c);
      if (t.isEmpty) continue;
      final w = _words(t);
      final isHeading = c.tag.startsWith('h');
      if (!isHeading && w < 4) continue;
      if (w < 8 && _boilerplateLine.hasMatch(t)) continue;
      out.add(t);
    } else {
      _collect(c, out);
    }
  }
}

String _title(_Node scope, _Node root) {
  final h1 = _findFirst(scope, 'h1');
  if (h1 != null) {
    final t = _text(h1);
    if (t.isNotEmpty) return t;
  }
  final tt = _findFirst(root, 'title');
  if (tt != null) {
    final t = _text(tt);
    if (t.isNotEmpty) return t;
  }
  return 'Untitled article';
}

String _text(_Node n) {
  final b = StringBuffer();
  void walk(_Node x) {
    for (final c in x.children) {
      if (c is String) {
        b.write(c);
      } else if (c is _Node) {
        if (_isJunk(c)) continue;
        if (c.tag == 'br') b.write(' ');
        walk(c);
        b.write(' ');
      }
    }
  }

  walk(n);
  return _decode(b.toString()).replaceAll(RegExp(r'\s+'), ' ').trim();
}

String _decode(String s) {
  return s
      .replaceAllMapped(RegExp(r'&#x([0-9a-fA-F]+);'),
          (m) => String.fromCharCode(int.parse(m.group(1)!, radix: 16)))
      .replaceAllMapped(RegExp(r'&#(\d+);'),
          (m) => String.fromCharCode(int.parse(m.group(1)!)))
      .replaceAll('&nbsp;', ' ')
      .replaceAll('&lt;', '<')
      .replaceAll('&gt;', '>')
      .replaceAll('&quot;', '"')
      .replaceAll('&apos;', "'")
      .replaceAll('&amp;', '&');
}
