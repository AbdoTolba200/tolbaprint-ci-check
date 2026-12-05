import 'dart:typed_data';

import 'package:flutter/material.dart';

const Map<String, Map<String, String>> _thumbText = {
  'none': {'en': 'No preview saved', 'ar': 'لا توجد معاينة محفوظة'},
  'failed': {'en': "Couldn't load preview", 'ar': 'تعذر تحميل المعاينة'},
  'notloaded': {'en': 'Preview not loaded yet', 'ar': 'لم تُحمَّل المعاينة بعد'},
};

String _t(String locale, String key) =>
    _thumbText[key]![locale] ?? _thumbText[key]!['ar']!;

/// 50.65: the first-page image a job saved, in the history row.
///
/// Four states, each its own widget key so a test can tell them apart:
///  * `job-thumb-image`: bytes were saved and decoded.
///  * `job-thumb-none`: no thumbnail was saved for this job. Text, not a
///    picture of a page: nothing here may look like a document.
///  * `job-thumb-failed`: bytes were present but could not be read or decoded.
class JobThumbnail extends StatelessWidget {
  const JobThumbnail({
    super.key,
    required this.thumbnail,
    required this.localeName,
    this.unreadable = false,
    this.notLoaded = false,
  });

  final Uint8List? thumbnail;
  final bool unreadable;

  /// An image exists but was not sent with this row. Its own sentence: it is
  /// neither "none saved" nor "failed".
  final bool notLoaded;
  final String localeName;

  static const double width = 64;
  static const double height = 84;

  Widget _note(BuildContext context, Key key, IconData icon, String text) {
    final cs = Theme.of(context).colorScheme;
    return Container(
      key: key,
      width: width,
      height: height,
      padding: const EdgeInsets.all(4),
      decoration: BoxDecoration(
        color: cs.surfaceContainerHighest,
        borderRadius: BorderRadius.circular(10),
      ),
      child: Column(
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          Icon(icon, size: 18, color: cs.onSurfaceVariant),
          const SizedBox(height: 4),
          Text(
            text,
            textAlign: TextAlign.center,
            maxLines: 3,
            overflow: TextOverflow.ellipsis,
            style: TextStyle(fontSize: 9, color: cs.onSurfaceVariant),
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final failed = _note(context, const Key('job-thumb-failed'),
        Icons.broken_image_rounded, _t(localeName, 'failed'));
    if (unreadable) return failed;
    final bytes = thumbnail;
    if ((bytes == null || bytes.isEmpty) && notLoaded) {
      return _note(context, const Key('job-thumb-notloaded'),
          Icons.image_search_rounded, _t(localeName, 'notloaded'));
    }
    if (bytes == null || bytes.isEmpty) {
      return _note(context, const Key('job-thumb-none'),
          Icons.hide_image_outlined, _t(localeName, 'none'));
    }
    return ClipRRect(
      key: const Key('job-thumb-image'),
      borderRadius: BorderRadius.circular(10),
      child: SizedBox(
        width: width,
        height: height,
        child: Image.memory(
          bytes,
          fit: BoxFit.cover,
          gaplessPlayback: true,
          errorBuilder: (context, error, stack) => failed,
        ),
      ),
    );
  }
}
