/// Web and other platforms without a local file system: nothing to delete.
Future<bool> discardCachedFile(String path) async => false;
