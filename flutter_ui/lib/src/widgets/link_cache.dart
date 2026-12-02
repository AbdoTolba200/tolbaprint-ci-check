/// Deleting a file the app cached for printing, without importing dart:io into
/// a file that may also compile for the web.
import 'link_cache_stub.dart' if (dart.library.io) 'link_cache_io.dart' as impl;

/// Deletes [path] if it exists. Returns true when the file is gone afterwards.
/// Never throws: a cache file the app cannot delete is not worth an error the
/// user has to read.
Future<bool> discardCachedFile(String path) => impl.discardCachedFile(path);
