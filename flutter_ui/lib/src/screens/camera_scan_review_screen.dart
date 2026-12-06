import 'package:flutter/material.dart';

import 'camera_strings.dart';

/// One page of a finished document scan, as the host reported it: the scanner's own page file, and the page
/// number it has in the scanned document (1-based, and it does not change when another page is removed).
class CameraScannedPage {
  const CameraScannedPage({required this.fileName, required this.number});

  final String fileName;
  final int number;
}

/// The scanner's own page files from a `scanDocumentWithCamera` answer, in scanned order and
/// numbered from 1. A host that sends no `pages` list answers with an empty list, which is the honest reading:
/// the PDF is the only copy, so there is nothing to remove and the delete step is not offered. An entry without
/// a file name is dropped rather than filled in, because a page the host cannot name is a page we cannot keep.
List<CameraScannedPage> scannedPagesFromHost(Object? raw) {
  if (raw is! List) return const <CameraScannedPage>[];
  final pages = <CameraScannedPage>[];
  for (final entry in raw) {
    if (entry is! Map) continue;
    final name = entry['fileName'];
    if (name is! String || name.isEmpty) continue;
    pages.add(CameraScannedPage(fileName: name, number: pages.length + 1));
  }
  return pages;
}

/// Row 52.26, the delete half only. Google's scanner screen already reorders pages, and copies stay on the
/// confirm screen, so this screen offers exactly one edit: removing a page. It is a review, not a print step -
/// it hands back the kept page files, and the caller rebuilds the document. Nothing is rebuilt when the person
/// removes nothing: the scanned PDF stays the print source, so an untouched scan is never re-encoded.
class CameraScanReviewScreen extends StatefulWidget {
  const CameraScanReviewScreen({super.key, required this.pages, required this.lang});

  /// The scanned pages in scanned order. Never empty: the caller only opens this for two or more.
  final List<CameraScannedPage> pages;
  final String lang;

  @override
  State<CameraScanReviewScreen> createState() => _CameraScanReviewScreenState();
}

class _CameraScanReviewScreenState extends State<CameraScanReviewScreen> {
  late final List<CameraScannedPage> _pages = List<CameraScannedPage>.of(widget.pages);

  /// True once a page has been removed here. It is what decides whether the caller rebuilds at all, and it is
  /// what makes leaving without confirming a real question instead of a silent drop.
  bool get _changed => _pages.length != widget.pages.length;

  String _t(String key) => cameraText(widget.lang, key);

  Future<void> _confirmLeave() async {
    final leave = await showDialog<bool>(
      context: context,
      builder: (dialogContext) => AlertDialog(
        content: Text(_t('discardChanges'), key: const ValueKey('cameraReview.discardAsk')),
        actions: [
          TextButton(
            key: const ValueKey('cameraReview.keepEditing'),
            onPressed: () => Navigator.of(dialogContext).pop(false),
            child: Text(_t('keepEditing')),
          ),
          TextButton(
            key: const ValueKey('cameraReview.discard'),
            onPressed: () => Navigator.of(dialogContext).pop(true),
            child: Text(_t('discard')),
          ),
        ],
      ),
    );
    if (leave == true && mounted) Navigator.of(context).pop();
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return PopScope(
      // Leaving with removals that were never applied would print the page the person just deleted, so it is
      // asked, not assumed. With no removals there is nothing to lose and back is plain back.
      canPop: !_changed,
      onPopInvokedWithResult: (didPop, _) {
        if (didPop) return;
        _confirmLeave();
      },
      child: Scaffold(
        appBar: AppBar(title: Text(_t('reviewTitle'))),
        body: ListView(
          padding: const EdgeInsets.all(16),
          children: [
            Text(_t('reviewIntro'), style: theme.textTheme.bodyMedium),
            const SizedBox(height: 12),
            if (_pages.isEmpty)
              Card(
                key: const ValueKey('cameraReview.empty'),
                child: Padding(
                  padding: const EdgeInsets.all(12),
                  child: Text(_t('atLeastOnePage')),
                ),
              )
            else
              for (final page in _pages)
                Card(
                  key: ValueKey('cameraReview.page.${page.fileName}'),
                  child: ListTile(
                    leading: const Icon(Icons.description_outlined),
                    title: Text('${_t('copyPage')} ${page.number}'),
                    trailing: IconButton(
                      key: ValueKey('cameraPages.delete.${page.fileName}'),
                      tooltip: _t('removePage'),
                      icon: const Icon(Icons.delete_outline),
                      onPressed: () => setState(() => _pages.remove(page)),
                    ),
                  ),
                ),
            const SizedBox(height: 12),
            FilledButton(
              key: const ValueKey('cameraReview.usePages'),
              // With every page removed there is no document left to build. The button says so by being inert
              // instead of handing back an empty list the host would have to refuse.
              onPressed: _pages.isEmpty
                  ? null
                  : () => Navigator.of(context).pop(_pages.map((p) => p.fileName).toList(growable: false)),
              child: Text(_changed ? _t('usePages') : _t('continueToPrint')),
            ),
          ],
        ),
      ),
    );
  }
}
