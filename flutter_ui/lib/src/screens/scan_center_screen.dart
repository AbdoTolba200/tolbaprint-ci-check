import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../navigation/app_destinations.dart';

/// Truthful scanner surface. It exposes only capabilities returned by the
/// native eSCL/AirScan probe. Single-page acquisition, ADF selection, camera
/// capture, and hand-off to the print-source flow are exposed only when the
/// corresponding real capability/intent succeeds.
class ScanCenterScreen extends StatefulWidget {
  const ScanCenterScreen({super.key, required this.bridge, required this.setSection});

  final TolbaBridge bridge;
  final void Function(AppSection) setSection;

  @override
  State<ScanCenterScreen> createState() => _ScanCenterScreenState();
}

class _ScanCenterScreenState extends State<ScanCenterScreen> {
  String? _printerId;
  Map<String, dynamic>? _capabilities;
  bool _loading = false;
  bool _scanning = false;
  bool _cameraBusy = false;
  String? _error;

  @override
  void initState() {
    super.initState();
    _printerId = widget.bridge.selectedPrinterId ??
        (widget.bridge.printers.isNotEmpty ? widget.bridge.printers.first.id : null);
    _load();
  }

  Future<void> _load() async {
    final id = _printerId;
    if (id == null || id.isEmpty) {
      setState(() => _error = 'لا توجد طابعة محددة لفحص إمكانيات المسح.');
      return;
    }
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      final result = await widget.bridge.getScannerCapabilities(id)
          .timeout(const Duration(seconds: 20));
      if (!mounted) return;
      setState(() {
        _capabilities = result;
        _loading = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _loading = false;
        _error = 'تعذر الاستعلام عن إمكانيات الماسح: $e';
      });
    }
  }

  List<String> _strings(String key) {
    final value = _capabilities?[key];
    if (value is List) return value.map((item) => item.toString()).where((s) => s.isNotEmpty).toList();
    return const [];
  }

  Future<void> _scanOnePage() async {
    final id = _printerId;
    if (id == null || id.isEmpty || _scanning) return;
    setState(() => _scanning = true);
    final result = await widget.bridge.scanOnePage(
      id,
      useAdf: _capabilities?['adf'] == true,
    ).timeout(
      const Duration(seconds: 45),
      onTimeout: () => const {'available': true, 'ok': false, 'reason': 'TIMEOUT'},
    );
    if (!mounted) return;
    setState(() => _scanning = false);
    String message;
    if (result['ok'] == true) {
      final path = result['outputPath']?.toString() ?? '';
      final preview = await widget.bridge.useScannedFile(path);
      if (!mounted) return;
      if (preview != null) {
        message = 'اكتمل المسح وتمت إضافة المستند إلى مسار الملفات.';
        widget.setSection(AppSection.printSource);
      } else {
        message = 'اكتمل المسح: $path';
      }
    } else {
      message = 'تعذر المسح: ${result['reason'] ?? 'UNKNOWN'}';
    }
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(message)));
  }

  Future<void> _captureCamera() async {
    if (_cameraBusy) return;
    setState(() => _cameraBusy = true);
    final result = await widget.bridge.captureCameraScan();
    if (!mounted) return;
    setState(() => _cameraBusy = false);
    if (result != null && result['fileName'] != null) {
      widget.setSection(AppSection.printSource);
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('تم التقاط الصورة وإضافتها إلى مسار الملفات.')),
      );
    } else {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('تعذر التقاط الصورة أو تم إلغاء الكاميرا.')),
      );
    }
  }

  @override
  Widget build(BuildContext context) {
    final available = _capabilities?['available'] == true;
    final theme = Theme.of(context);
    return Scaffold(
      appBar: AppBar(title: const Text('مركز المسح')),
      body: RefreshIndicator(
        onRefresh: _load,
        child: ListView(
          padding: const EdgeInsets.all(20),
          children: [
            Text('إمكانيات المسح الفعلية', style: theme.textTheme.headlineSmall),
            const SizedBox(height: 8),
            const Text('يتم عرض ما أكدته الطابعة عبر eSCL/AirScan فقط؛ لا يتم إنشاء حالة ماسح افتراضية.'),
            const SizedBox(height: 20),
            if (_loading) const Center(child: Padding(padding: EdgeInsets.all(32), child: CircularProgressIndicator())),
            if (!_loading && _error != null) _StatusCard(icon: Icons.error_outline, text: _error!, color: theme.colorScheme.error),
            if (!_loading && _error == null && !available)
              _StatusCard(
                icon: Icons.document_scanner_outlined,
                text: (_capabilities?['reason']?.toString().isNotEmpty == true)
                    ? _capabilities!['reason'].toString()
                    : 'لم تُثبت الطابعة دعم المسح عبر eSCL/AirScan.',
              ),
            if (!_loading && available) ...[
              _StatusCard(icon: Icons.check_circle_outline, text: 'تم اكتشاف ماسح حقيقي عبر ${_capabilities?['protocol'] ?? 'eSCL'}.'),
              const SizedBox(height: 12),
              _CapabilitySection(title: 'الدقة (DPI)', values: _strings('resolutionsDpi')),
              _CapabilitySection(title: 'أوضاع الألوان', values: _strings('colorModes')),
              _CapabilitySection(title: 'أحجام الصفحات', values: _strings('pageSizes')),
              _CapabilitySection(title: 'مصادر الورق', values: [
                if (_capabilities?['flatbed'] == true) 'Flatbed',
                if (_capabilities?['adf'] == true) 'ADF',
                if (_capabilities?['duplex'] == true) 'Duplex',
              ]),
              const SizedBox(height: 12),
              FilledButton.icon(
                onPressed: _scanning ? null : _scanOnePage,
                icon: _scanning
                    ? const SizedBox(width: 18, height: 18, child: CircularProgressIndicator(strokeWidth: 2))
                    : const Icon(Icons.document_scanner_outlined),
                label: Text(_scanning ? 'جارٍ المسح…' : 'مسح صفحة واحدة'),
              ),
              const SizedBox(height: 10),
              OutlinedButton.icon(
                onPressed: _cameraBusy ? null : _captureCamera,
                icon: _cameraBusy
                    ? const SizedBox(width: 18, height: 18, child: CircularProgressIndicator(strokeWidth: 2))
                    : const Icon(Icons.camera_alt_outlined),
                label: Text(_cameraBusy ? 'جارٍ فتح الكاميرا…' : 'التقاط من الكاميرا'),
              ),
              const SizedBox(height: 12),
              const _StatusCard(icon: Icons.info_outline, text: 'يتم حفظ المستند الناتج في مساحة التطبيق المحلية. إدارة المستندات متعددة الصفحات المتقدمة ما زالت تحتاج مسارًا مستقلًا.'),
            ],
          ],
        ),
      ),
    );
  }
}

class _StatusCard extends StatelessWidget {
  const _StatusCard({required this.icon, required this.text, this.color});
  final IconData icon;
  final String text;
  final Color? color;
  @override
  Widget build(BuildContext context) => Card(
        child: Padding(
          padding: const EdgeInsets.all(16),
          child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
            Icon(icon, color: color),
            const SizedBox(width: 12),
            Expanded(child: Text(text)),
          ]),
        ),
      );
}

class _CapabilitySection extends StatelessWidget {
  const _CapabilitySection({required this.title, required this.values});
  final String title;
  final List<String> values;
  @override
  Widget build(BuildContext context) {
    if (values.isEmpty) return const SizedBox.shrink();
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text(title, style: Theme.of(context).textTheme.titleMedium),
          const SizedBox(height: 8),
          Wrap(spacing: 8, runSpacing: 8, children: values.map((v) => Chip(label: Text(v))).toList()),
        ]),
      ),
    );
  }
}
