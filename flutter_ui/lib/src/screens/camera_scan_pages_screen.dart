import '../widgets/a11y_labels.dart';
import 'package:flutter/material.dart';

import 'camera_strings.dart';

class CameraScanPageView {
  const CameraScanPageView({required this.id, required this.label, this.path});

  final String id;
  final String label;

  /// The photo this page is, when the caller has a file for it. The copy flow sends these paths to the
  /// host, which composes them into one document; a page without a path is only a preview entry.
  final String? path;
}

/// What the printer reported. Empty lists and false mean "not reported", and the option is then not shown.
class CameraCopyOptions {
  const CameraCopyOptions({
    this.paperSizes = const [],
    this.colorModes = const [],
    this.duplexOffered = false,
    this.maxCopies,
    this.mediaTypes = const [],
    this.qualities = const [],
  });

  final List<String> paperSizes;
  final List<String> colorModes;
  final bool duplexOffered;
  final int? maxCopies;

  /// What the printer reported for paper type and quality. Empty = not reported, and the row is not shown.
  final List<String> mediaTypes;
  final List<String> qualities;
}

class CameraCopyChoice {
  const CameraCopyChoice({
    required this.copies,
    this.paperSize,
    this.colorMode,
    required this.duplex,
    this.mediaType,
    this.quality,
  });

  final int copies;
  final String? paperSize;
  final String? colorMode;
  final bool duplex;
  final String? mediaType;
  final String? quality;
}

/// Pages from the camera with reorder and delete, then a simple copy form. Print goes to the normal send engine
/// through [onPrint]; this widget has no print path of its own.
class CameraScanPagesScreen extends StatefulWidget {
  const CameraScanPagesScreen({
    super.key,
    required this.pages,
    required this.options,
    required this.lang,
    required this.onReorder,
    required this.onDelete,
    required this.onPrint,
    this.onAddPage,
    this.banner,
  });

  final List<CameraScanPageView> pages;
  final CameraCopyOptions options;
  final String lang;
  final void Function(int oldIndex, int newIndex) onReorder;
  final void Function(String id) onDelete;
  final void Function(CameraCopyChoice choice) onPrint;

  /// Adds another page. Null = this set cannot grow from here, and no add control is shown.
  final VoidCallback? onAddPage;

  /// Shown above the list: the copy flow puts the send result and any setting it could not carry here,
  /// on the screen the user is still looking at.
  final Widget? banner;

  @override
  State<CameraScanPagesScreen> createState() => _CameraScanPagesScreenState();
}

class _CameraScanPagesScreenState extends State<CameraScanPagesScreen> {
  int _copies = 1;
  String? _paper;
  String? _color;
  bool _duplex = false;
  String? _mediaType;
  String? _quality;

  String _t(String k) => cameraText(widget.lang, k);

  @override
  Widget build(BuildContext context) {
    final o = widget.options;
    final max = o.maxCopies;
    // Per field, never one flag for all five: a control is drawn only when the printer reported
    // that field, so a printer that reported colour and nothing else left the note silent for paper,
    // and the user read "paper is not offered" as "paper is not supported". Each field the printer
    // did not report is named below instead.
    final notReported = <String>[
      if (o.paperSizes.isEmpty) _t('paper'),
      if (o.colorModes.isEmpty) _t('color'),
      if (o.mediaTypes.isEmpty) _t('copyMediaType'),
      if (o.qualities.isEmpty) _t('copyQuality'),
      if (!o.duplexOffered) _t('duplex'),
    ];
    return Directionality(
      textDirection: widget.lang == 'ar' ? TextDirection.rtl : TextDirection.ltr,
      child: Scaffold(
        appBar: AppBar(
          title: Text(_t('pagesTitle')),
          actions: [
            if (widget.onAddPage != null)
              IconButton(
                key: const Key('cameraPages.add'),
                tooltip: _t('addPage'),
                icon: const Icon(Icons.add_a_photo_outlined),
                onPressed: widget.onAddPage,
              ),
          ],
        ),
        body: Column(
          children: [
            if (widget.banner != null) widget.banner!,
            Expanded(
              child: widget.pages.isEmpty
                  ? Center(child: Text(_t('noPages'), key: const Key('cameraPages.empty')))
                  : ReorderableListView(
                      onReorder: (oldIndex, newIndex) {
                        widget.onReorder(oldIndex, newIndex > oldIndex ? newIndex - 1 : newIndex);
                      },
                      children: [
                        for (final p in widget.pages)
                          ListTile(
                            key: ValueKey(p.id),
                            title: Text(p.label),
                            trailing: IconButton(
                              key: Key('cameraPages.delete.${p.id}'),
                              tooltip: _t('delete'),
                              icon: const Icon(Icons.delete_outline),
                              onPressed: () => widget.onDelete(p.id),
                            ),
                          ),
                      ],
                    ),
            ),
            Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Text(_t('copies')),
                      IconButton(tooltip: a11yLabel(context, 'fewer'), 
                        key: const Key('cameraPages.minus'),
                        icon: const Icon(Icons.remove),
                        onPressed: _copies > 1 ? () => setState(() => _copies--) : null,
                      ),
                      Text('$_copies', key: const Key('cameraPages.copies')),
                      IconButton(tooltip: a11yLabel(context, 'more'), 
                        key: const Key('cameraPages.plus'),
                        icon: const Icon(Icons.add),
                        onPressed: (max == null || _copies < max) ? () => setState(() => _copies++) : null,
                      ),
                      // The printer's own ceiling, where a person sets the count. Nothing is shown when
                      // the printer reported none: an absent number is not a ceiling of zero, and this
                      // screen never invents one (row 52.26.a).
                      if (max != null)
                        Padding(
                          padding: const EdgeInsetsDirectional.only(start: 8),
                          child: Text(
                            '${_t('copiesCeiling')} $max',
                            key: const Key('cameraPages.copies.ceiling'),
                          ),
                        ),
                    ],
                  ),
                  if (o.paperSizes.isNotEmpty)
                    DropdownButton<String>(
                      key: const Key('cameraPages.paper'),
                      hint: Text(_t('paper')),
                      value: o.paperSizes.contains(_paper) ? _paper : null,
                      items: [for (final s in o.paperSizes) DropdownMenuItem(value: s, child: Text(s))],
                      onChanged: (v) => setState(() => _paper = v),
                    ),
                  if (o.colorModes.isNotEmpty)
                    DropdownButton<String>(
                      key: const Key('cameraPages.color'),
                      hint: Text(_t('color')),
                      value: o.colorModes.contains(_color) ? _color : null,
                      items: [for (final s in o.colorModes) DropdownMenuItem(value: s, child: Text(s))],
                      onChanged: (v) => setState(() => _color = v),
                    ),
                  if (o.mediaTypes.isNotEmpty)
                    DropdownButton<String>(
                      key: const Key('cameraPages.mediaType'),
                      hint: Text(_t('copyMediaType')),
                      value: o.mediaTypes.contains(_mediaType) ? _mediaType : null,
                      items: [for (final s in o.mediaTypes) DropdownMenuItem(value: s, child: Text(s))],
                      onChanged: (v) => setState(() => _mediaType = v),
                    ),
                  if (o.qualities.isNotEmpty)
                    DropdownButton<String>(
                      key: const Key('cameraPages.quality'),
                      hint: Text(_t('copyQuality')),
                      value: o.qualities.contains(_quality) ? _quality : null,
                      items: [for (final s in o.qualities) DropdownMenuItem(value: s, child: Text(s))],
                      onChanged: (v) => setState(() => _quality = v),
                    ),
                  if (o.duplexOffered)
                    SwitchListTile(
                      key: const Key('cameraPages.duplex'),
                      title: Text(_t('duplex')),
                      value: _duplex,
                      onChanged: (v) => setState(() => _duplex = v),
                    ),
                  if (notReported.isNotEmpty)
                    Text(
                      '${_t('optionsNotReported')}'
                      '${notReported.join(widget.lang == 'ar' ? '، ' : ', ')}.',
                      key: const Key('cameraPages.unknown'),
                    ),
                  const SizedBox(height: 8),
                  FilledButton(
                    key: const Key('cameraPages.print'),
                    onPressed: widget.pages.isEmpty
                        ? null
                        : () => widget.onPrint(
                              CameraCopyChoice(
                                copies: _copies,
                                paperSize: _paper,
                                colorMode: _color,
                                duplex: o.duplexOffered && _duplex,
                                mediaType: _mediaType,
                                quality: _quality,
                              ),
                            ),
                    child: Text(_t('print')),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}
