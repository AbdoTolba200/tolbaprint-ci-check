import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/brain_models.dart';
import 'brain_strings.dart';
import '../dialect/dialect_rebuild.dart';

/// What the device learned: counts per kind, the items of a kind when it is
/// opened, delete one, delete everything (after a confirm), and the learning
/// switch when the host reports one. Opened from Settings.
class MemoryScreen extends StatefulWidget {
  const MemoryScreen({super.key, required this.bridge});

  final TolbaBridge bridge;

  @override
  State<MemoryScreen> createState() => _MemoryScreenState();
}

class _MemoryScreenState extends State<MemoryScreen> with DialectRebuild<MemoryScreen> {
  MemoryStatsVm? _stats;
  final Map<String, MemoryListVm> _lists = <String, MemoryListVm>{};
  final Set<String> _open = <String>{};
  bool _busy = false;
  String? _error;

  String get _lang => Localizations.localeOf(context).languageCode;

  @override
  void initState() {
    super.initState();
    _loadStats();
  }

  Future<void> _loadStats() async {
    MemoryStatsVm s;
    try {
      s = await widget.bridge.memoryStats();
    } catch (_) {
      s = const MemoryStatsVm.none();
    }
    if (!mounted) return;
    setState(() => _stats = s);
  }

  Future<void> _loadKind(String kind) async {
    MemoryListVm l;
    try {
      l = await widget.bridge.memoryList(kind);
    } catch (_) {
      l = const MemoryListVm.none();
    }
    if (!mounted) return;
    setState(() => _lists[kind] = l);
  }

  Future<bool> _run(Future<bool> Function() op, {String? reloadKind}) async {
    if (_busy) return false;
    setState(() {
      _busy = true;
      _error = null;
    });
    bool ok;
    try {
      ok = await op();
    } catch (_) {
      ok = false;
    }
    if (!mounted) return ok;
    setState(() {
      _busy = false;
      if (!ok) _error = bs(_lang, 'memory.failed');
    });
    await _loadStats();
    if (reloadKind != null) await _loadKind(reloadKind);
    return ok;
  }

  Future<void> _confirmReset() async {
    final yes = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        content: Text(bs(_lang, 'memory.resetBody')),
        actions: [
          TextButton(
            key: const Key('memory-reset-cancel'),
            onPressed: () => Navigator.of(ctx).pop(false),
            child: Text(bs(_lang, 'memory.cancel')),
          ),
          TextButton(
            key: const Key('memory-reset-confirm'),
            onPressed: () => Navigator.of(ctx).pop(true),
            child: Text(bs(_lang, 'memory.reset')),
          ),
        ],
      ),
    );
    if (yes != true) return;
    final ok = await _run(widget.bridge.memoryReset);
    if (!mounted || !ok) return;
    // A reset that failed changes nothing on screen but the error line. A
    // reset that worked reloads the kinds that stay open: an ExpansionTile
    // keeps its expansion, so dropping the lists would leave a spinner that
    // nothing ever clears.
    final open = _open.toList();
    setState(() => _lists.clear());
    for (final kind in open) {
      await _loadKind(kind);
    }
  }

  Future<void> _confirmDelete(String kind, MemoryItemVm item) async {
    final yes = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        content: Text(bs(_lang, 'memory.deleteBody')),
        actions: [
          TextButton(
            key: const Key('memory-delete-cancel'),
            onPressed: () => Navigator.of(ctx).pop(false),
            child: Text(bs(_lang, 'memory.cancel')),
          ),
          TextButton(
            key: const Key('memory-delete-confirm'),
            onPressed: () => Navigator.of(ctx).pop(true),
            child: Text(bs(_lang, 'memory.delete')),
          ),
        ],
      ),
    );
    if (yes != true) return;
    await _run(() => widget.bridge.memoryDelete(kind, item.id), reloadKind: kind);
  }

  Future<void> _confirmResetPhrases() async {
    final yes = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        content: Text(bs(_lang, 'memory.resetPhrasesBody')),
        actions: [
          TextButton(
            key: const Key('memory-phrases-cancel'),
            onPressed: () => Navigator.of(ctx).pop(false),
            child: Text(bs(_lang, 'memory.cancel')),
          ),
          TextButton(
            key: const Key('memory-phrases-confirm'),
            onPressed: () => Navigator.of(ctx).pop(true),
            child: Text(bs(_lang, 'memory.resetPhrases')),
          ),
        ],
      ),
    );
    if (yes != true) return;
    await _run(widget.bridge.memoryPhrasesReset, reloadKind: 'phrases');
  }

  Widget? _subtitle(MemoryItemVm item) {
    final text = [item.detail, item.when].where((e) => e.isNotEmpty).join('\n');
    return text.isEmpty
        ? null
        : Text(text, maxLines: 3, overflow: TextOverflow.ellipsis);
  }

  Widget _kindTile(String kind, int count) {
    final list = _lists[kind];
    return ExpansionTile(
      key: PageStorageKey<String>('memory-$kind'),
      title: Text('${bs(_lang, 'memory.kind.$kind')} ($count)'),
      onExpansionChanged: (open) {
        if (open) {
          _open.add(kind);
          if (list == null) _loadKind(kind);
        } else {
          _open.remove(kind);
        }
      },
      children: [
        if (list == null)
          const Padding(
            padding: EdgeInsets.all(12),
            child: CircularProgressIndicator(),
          )
        else if (!list.ok)
          ListTile(title: Text(bs(_lang, 'memory.unavailable')))
        else if (list.items.isEmpty)
          ListTile(title: Text(bs(_lang, 'memory.empty')))
        else
          for (final item in list.items)
            ListTile(
              key: ValueKey(
                'memory-$kind-${item.id.isEmpty ? '${item.when}-${item.title}' : item.id}',
              ),
              title: Text(
                item.title,
                maxLines: 2,
                overflow: TextOverflow.ellipsis,
              ),
              subtitle: _subtitle(item),
              // The activity log is read-only.
              trailing: !item.deletable
                  ? null
                  : IconButton(
                      tooltip: bs(_lang, 'memory.delete'),
                      icon: const Icon(Icons.delete_outline_rounded),
                      onPressed: _busy ? null : () => _confirmDelete(kind, item),
                    ),
            ),
        if (kind == 'phrases' &&
            list != null &&
            list.ok &&
            list.items.isNotEmpty)
          Align(
            alignment: AlignmentDirectional.centerStart,
            child: TextButton(
              key: const Key('memory-phrases-reset'),
              onPressed: _busy ? null : _confirmResetPhrases,
              child: Text(bs(_lang, 'memory.resetPhrases')),
            ),
          ),
      ],
    );
  }

  @override
  Widget build(BuildContext context) {
    final stats = _stats;
    final scheme = Theme.of(context).colorScheme;
    Widget body;
    if (stats == null) {
      body = const Center(child: CircularProgressIndicator());
    } else if (!stats.ok) {
      body = Center(child: Text(bs(_lang, 'memory.unavailable')));
    } else {
      final learning = stats.learningEnabled;
      body = ListView(
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 12, 16, 4),
            child: Text(
              bs(_lang, 'memory.subtitle'),
              style: TextStyle(color: scheme.outline),
            ),
          ),
          if (_error != null)
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 16),
              child: Semantics(
                liveRegion: true,
                child: Text(_error!, style: TextStyle(color: scheme.error)),
              ),
            ),
          if (learning != null)
            SwitchListTile(
              key: const Key('memory-learning'),
              title: Text(bs(_lang, 'memory.learning')),
              subtitle: learning ? null : Text(bs(_lang, 'memory.learningOff')),
              value: learning,
              onChanged: _busy
                  ? null
                  : (v) => _run(() => widget.bridge.setLearningEnabled(v)),
            ),
          if (stats.total == 0)
            Padding(
              padding: const EdgeInsets.all(24),
              child: Center(child: Text(bs(_lang, 'memory.empty'))),
            )
          else ...[
            for (final kind in kMemoryKinds)
              if ((stats.counts[kind] ?? 0) > 0)
                _kindTile(kind, stats.counts[kind]!),
            Padding(
              padding: const EdgeInsets.all(16),
              child: OutlinedButton(
                key: const Key('memory-reset'),
                onPressed: _busy ? null : _confirmReset,
                child: Text(bs(_lang, 'memory.reset')),
              ),
            ),
          ],
        ],
      );
    }
    return Scaffold(
      appBar: AppBar(title: Text(bs(_lang, 'memory.title'))),
      body: SafeArea(child: body),
    );
  }
}
