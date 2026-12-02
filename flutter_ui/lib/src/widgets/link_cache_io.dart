import 'dart:io' show Directory, File, Platform;

/// Deletes [path] only when it lives inside the platform temp directory, which on
/// Android is the app's own cache directory. A path the engine returns that points
/// anywhere else is refused rather than deleted, and symbolic links are resolved
/// first so a link out of the cache cannot widen this.
Future<bool> discardCachedFile(String path) async {
  final trimmed = path.trim();
  if (trimmed.isEmpty) return false;
  try {
    final file = File(trimmed);
    if (!await file.exists()) return false;
    final root = await Directory.systemTemp.resolveSymbolicLinks();
    if (root.isEmpty) return false;
    final real = await file.resolveSymbolicLinks();
    final prefix = root.endsWith(Platform.pathSeparator) ? root : '$root${Platform.pathSeparator}';
    if (!real.startsWith(prefix)) return false;
    await File(real).delete();
    return true;
  } catch (_) {
    return false;
  }
}
