import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../models/brain_models.dart';
import 'brain_strings.dart';
import '../dialect/dialect_rebuild.dart';

/// Lists what this device remembered from accepted choices. The user can
/// delete one item or everything. Opened from Settings with Navigator.push.
class SavedSuggestionsScreen extends StatefulWidget {
  const SavedSuggestionsScreen({super.key, required this.bridge});

  final TolbaBridge bridge;

  @override
  State<SavedSuggestionsScreen> createState() => _SavedSuggestionsScreenState();
}

class _SavedSuggestionsScreenState extends State<SavedSuggestionsScreen> with DialectRebuild<SavedSuggestionsScreen> {
  SavedItemsVm? _data;
  bool _busy = false;
  String? _error;

  String get _lang => Localizations.localeOf(context).languageCode;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    SavedItemsVm data;
    try {
      data = await widget.bridge.listSavedSuggestions();
    } catch (_) {
      data = const SavedItemsVm.unavailable();
    }
    if (!mounted) return;
    setState(() => _data = data);
  }

  Future<void> _run(Future<BridgeOpResult> Function() op) async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _error = null;
    });
    BridgeOpResult r;
    try {
      r = await op();
    } catch (_) {
      r = const BridgeOpResult(available: true, ok: false);
    }
    if (!mounted) return;
    setState(() {
      _busy = false;
      if (!(r.available && r.ok)) _error = bs(_lang, 'saved.failed');
    });
    await _load();
  }

  Future<void> _confirmReset() async {
    final yes = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        content: Text(bs(_lang, 'saved.resetBody')),
        actions: [
          TextButton(
            key: const Key('saved-reset-cancel'),
            onPressed: () => Navigator.of(ctx).pop(false),
            child: Text(bs(_lang, 'saved.cancel')),
          ),
          TextButton(
            key: const Key('saved-reset-confirm'),
            onPressed: () => Navigator.of(ctx).pop(true),
            child: Text(bs(_lang, 'saved.reset')),
          ),
        ],
      ),
    );
    if (yes == true) await _run(widget.bridge.resetSavedSuggestions);
  }

  /// One saved suggestion is the user's own: ask before it is gone for good.
  Future<void> _confirmDelete(String id) async {
    final yes = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        content: Text(bs(_lang, 'saved.deleteBody')),
        actions: [
          TextButton(
            key: const Key('saved-delete-cancel'),
            onPressed: () => Navigator.of(ctx).pop(false),
            child: Text(bs(_lang, 'saved.cancel')),
          ),
          TextButton(
            key: const Key('saved-delete-confirm'),
            onPressed: () => Navigator.of(ctx).pop(true),
            child: Text(bs(_lang, 'saved.delete')),
          ),
        ],
      ),
    );
    if (yes != true) return;
    await _run(() => widget.bridge.deleteSavedSuggestion(id));
  }

  String _kindLabel(String kind) {
    final key = 'saved.kind.$kind';
    final text = bs(_lang, key);
    return text.isEmpty ? bs(_lang, 'saved.kind.choice') : text;
  }

  @override
  Widget build(BuildContext context) {
    final data = _data;
    Widget body;
    if (data == null) {
      body = const Center(child: CircularProgressIndicator());
    } else if (!data.available || !data.ok) {
      body = Center(child: Text(bs(_lang, 'saved.unavailable')));
    } else if (data.items.isEmpty) {
      body = Center(child: Text(bs(_lang, 'saved.empty')));
    } else {
      body = ListView(
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 12, 16, 4),
            child: Text(bs(_lang, 'saved.subtitle'),
                style: TextStyle(color: Theme.of(context).colorScheme.outline)),
          ),
          if (_error != null)
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 16),
              child: Text(_error!, style: TextStyle(color: Theme.of(context).colorScheme.error)),
            ),
          for (final item in data.items)
            ListTile(
              key: ValueKey('saved-${item.id}'),
              title: Text(item.label, maxLines: 2, overflow: TextOverflow.ellipsis),
              subtitle: Text(_kindLabel(item.kind)),
              trailing: IconButton(
                tooltip: bs(_lang, 'saved.delete'),
                icon: const Icon(Icons.delete_outline_rounded),
                onPressed: _busy ? null : () => _confirmDelete(item.id),
              ),
            ),
          Padding(
            padding: const EdgeInsets.all(16),
            child: OutlinedButton(
              key: const Key('saved-reset'),
              onPressed: _busy ? null : _confirmReset,
              child: Text(bs(_lang, 'saved.reset')),
            ),
          ),
        ],
      );
    }
    return Scaffold(
      appBar: AppBar(title: Text(bs(_lang, 'saved.title'))),
      body: SafeArea(child: body),
    );
  }
}
