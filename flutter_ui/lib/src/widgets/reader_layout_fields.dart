import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../models/reader_layout.dart';
import '../theme/app_theme.dart';
import 'field_label.dart';

/// 52.19c: the article page control.
///
/// The row promises a person can set the page width and the margins of the article they print. Before
/// this there was no control anywhere in the app: every estimate and every rendered file ran on the
/// defaults, so the promise was met by a value nobody could reach.
///
/// Two rules decide everything here:
///  - A page the host would refuse is never applied. `ReaderLayout.valid` is the host's own rule, and the
///    control states the same rule rather than a looser one, so the number on screen is a page the file
///    can actually have. An invalid entry says why and leaves the last valid page in force.
///  - What this control emits is one [ReaderLayout], the same value the estimate and the render are both
///    told. It never emits a width without the margins that go with it.
const Map<String, Map<String, String>> _rl = {
  'title': {'ar': 'صفحة المقال', 'en': 'Article page'},
  'subtitle': {
    'ar': 'العرض والهوامش المستخدمة في العدّ وفي الملف',
    'en': 'The width and margins used for the count and for the file',
  },
  'widthLabel': {'ar': 'عرض الصفحة (مم)', 'en': 'Page width (mm)'},
  'marginLabel': {'ar': 'الهامش (مم)', 'en': 'Margin (mm)'},
  'invalidNumber': {'ar': 'أدخل رقمًا', 'en': 'Enter a number'},
  'invalidWidth': {
    'ar': 'العرض من 100 إلى 420 مم',
    'en': 'The width is 100 to 420 mm',
  },
  'invalidMargin': {
    'ar': 'الهامش من 5 إلى 40 مم',
    'en': 'The margin is 5 to 40 mm',
  },
  'invalidBox': {
    'ar': 'العرض أضيق من أن يتسع للنص بين الهامشين',
    'en': 'The page is too narrow for the text between its margins',
  },
};

String rlText(String lang, String key) => _rl[key]![lang == 'en' ? 'en' : 'ar']!;

class ReaderLayoutFields extends StatefulWidget {
  const ReaderLayoutFields({
    super.key,
    required this.layout,
    required this.onChanged,
    required this.lang,
  });

  /// The page in force. The parent holds it, because the same value is handed to the estimate and to the
  /// render; this widget is a view of it and never a second copy.
  final ReaderLayout layout;

  /// Called only with a page the host accepts.
  final void Function(ReaderLayout layout) onChanged;

  final String lang;

  @override
  State<ReaderLayoutFields> createState() => _ReaderLayoutFieldsState();
}

class _ReaderLayoutFieldsState extends State<ReaderLayoutFields> {
  late final TextEditingController _width =
      TextEditingController(text: widget.layout.pageWidthMm.toString());
  late final TextEditingController _margin =
      TextEditingController(text: widget.layout.marginMm.toString());
  String _error = '';

  @override
  void didUpdateWidget(ReaderLayoutFields old) {
    super.didUpdateWidget(old);
    // The parent is the owner. If it hands back a different page, the fields follow it.
    if (widget.layout != old.layout) {
      if (_width.text != widget.layout.pageWidthMm.toString()) {
        _width.text = widget.layout.pageWidthMm.toString();
      }
      if (_margin.text != widget.layout.marginMm.toString()) {
        _margin.text = widget.layout.marginMm.toString();
      }
    }
  }

  @override
  void dispose() {
    _width.dispose();
    _margin.dispose();
    super.dispose();
  }

  /// Reads both fields and either applies the page or says why it will not. Never applies a page the host
  /// would refuse: a refusal here is the app keeping its own promise rather than the host's.
  void _read() {
    final widthText = _width.text.trim();
    final marginText = _margin.text.trim();
    final width = int.tryParse(widthText);
    final margin = int.tryParse(marginText);
    final String error;
    if (width == null || margin == null) {
      error = rlText(widget.lang, 'invalidNumber');
    } else if (width < 100 || width > 420) {
      error = rlText(widget.lang, 'invalidWidth');
    } else if (margin < 5 || margin > 40) {
      error = rlText(widget.lang, 'invalidMargin');
    } else if (width - 2 * margin < 60) {
      error = rlText(widget.lang, 'invalidBox');
    } else {
      error = '';
    }
    setState(() => _error = error);
    if (error.isNotEmpty) return;
    final next = ReaderLayout(
      marginMm: margin!,
      fontPt: widget.layout.fontPt,
      pageWidthMm: width!,
    );
    // The rule that decides is the model's, not this widget's list of cases: if the two ever disagree the
    // host's rule wins and nothing is applied.
    if (!next.valid) {
      setState(() => _error = rlText(widget.lang, 'invalidBox'));
      return;
    }
    if (next != widget.layout) widget.onChanged(next);
  }

  Widget _field({
    required Key key,
    required String label,
    required TextEditingController controller,
  }) =>
      Expanded(
        child: TextField(
          key: key,
          controller: controller,
          keyboardType: TextInputType.number,
          inputFormatters: <TextInputFormatter>[FilteringTextInputFormatter.digitsOnly],
          onChanged: (_) => _read(),
          decoration: InputDecoration(label: fieldLabel(label)),
        ),
      );

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Column(
      key: const ValueKey('reader-layout-fields'),
      crossAxisAlignment: CrossAxisAlignment.start,
      children: <Widget>[
        Text(rlText(widget.lang, 'title'),
            style: theme.textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w800)),
        const SizedBox(height: 4),
        Text(rlText(widget.lang, 'subtitle'), style: theme.textTheme.bodySmall),
        const SizedBox(height: 12),
        Row(
          children: <Widget>[
            _field(
              key: const ValueKey('reader-page-width'),
              label: rlText(widget.lang, 'widthLabel'),
              controller: _width,
            ),
            const SizedBox(width: 12),
            _field(
              key: const ValueKey('reader-page-margin'),
              label: rlText(widget.lang, 'marginLabel'),
              controller: _margin,
            ),
          ],
        ),
        if (_error.isNotEmpty) ...<Widget>[
          const SizedBox(height: 8),
          Row(
            key: const ValueKey('reader-layout-error'),
            children: <Widget>[
              const Icon(Icons.error_outline_rounded, size: 16, color: TolbaColors.warningStrong),
              const SizedBox(width: 6),
              Expanded(
                child: Text(
                  _error,
                  style: theme.textTheme.bodySmall?.copyWith(color: TolbaColors.warningStrong),
                ),
              ),
            ],
          ),
        ],
      ],
    );
  }
}
