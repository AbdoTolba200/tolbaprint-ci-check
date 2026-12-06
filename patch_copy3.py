import re

# 1. bridge: mediaType + quality travel with the copy job
p='lib/src/bridge/tolba_bridge.dart'
s=open(p,encoding='utf-8').read()
o='''    List<String>? colorModes,
    bool? duplexSupported,
    int? maxCopies,
  }) async {'''
assert o in s
n='''    List<String>? colorModes,
    bool? duplexSupported,
    int? maxCopies,
    String? mediaType,
    String? quality,
  }) async {'''
s=s.replace(o,n,1)
o2='''      if (maxCopies != null) 'maxCopies': maxCopies,
    });'''
assert o2 in s
n2='''      if (maxCopies != null) 'maxCopies': maxCopies,
      if (mediaType != null && mediaType.isNotEmpty) 'mediaType': mediaType,
      if (quality != null && quality.isNotEmpty) 'quality': quality,
    });'''
s=s.replace(o2,n2,1)
# drop the not-carried field: every setting this screen offers now travels
o3='''/// Result of `submitCopyPages`. [paperSizeUsed] is the page box the document was composed at, and
/// [notCarried] names any setting the user chose that this send path could not carry (duplex, today),
/// so the screen can say it instead of letting the user believe it was applied.'''
assert o3 in s
n3='''/// Result of `submitCopyPages`. [paperSizeUsed] is the page box the document was composed at; every
/// setting the screen offers travels with the job through the host's per-job overrides.'''
s=s.replace(o3,n3,1)
s=s.replace('''    this.paperSizeUsed = '',
    this.notCarried = const [],
  });''','''    this.paperSizeUsed = '',
  });''',1)
s=s.replace('''  final String paperSizeUsed;
  final List<String> notCarried;''','''  final String paperSizeUsed;''',1)
s=s.replace('''      paperSizeUsed: '${map['paperSizeUsed'] ?? ''}',
      notCarried: [for (final item in (map['notCarried'] as List?) ?? const []) '$item'],
    );''','''      paperSizeUsed: '${map['paperSizeUsed'] ?? ''}',
    );''',1)
open(p,'w',encoding='utf-8').write(s)
print('bridge ok')

# 2. the copy screen: offer the two new options, pass them, drop the not-carried sentence
p2='lib/src/screens/camera_copy_screen.dart'
s2=open(p2,encoding='utf-8').read()
o4='''    final duplexModes = [for (final s in (caps?['supportedDuplexModes'] as List?) ?? const []) '$s'.toLowerCase()];
    setState(() => _options = CameraCopyOptions(
          paperSizes: paper,
          colorModes: colour,
          duplexOffered: duplexModes.any((m) => m != 'none' && m != 'simplex'),
        ));'''
assert o4 in s2
n4='''    final duplexModes = [for (final s in (caps?['supportedDuplexModes'] as List?) ?? const []) '$s'.toLowerCase()];
    final mediaTypes = [for (final s in (caps?['supportedMediaTypes'] as List?) ?? const []) '$s'];
    final qualities = [for (final s in (caps?['supportedQualities'] as List?) ?? const []) '$s'];
    setState(() => _options = CameraCopyOptions(
          paperSizes: paper,
          colorModes: colour,
          duplexOffered: duplexModes.any((m) => m != 'none' && m != 'simplex'),
          mediaTypes: mediaTypes,
          qualities: qualities,
        ));'''
s2=s2.replace(o4,n4,1)
o5='''      paperSizes: _options.paperSizes.isEmpty ? null : _options.paperSizes,
      colorModes: _options.colorModes.isEmpty ? null : _options.colorModes,
      duplexSupported: _options.duplexOffered,
    );'''
assert o5 in s2
n5='''      paperSizes: _options.paperSizes.isEmpty ? null : _options.paperSizes,
      colorModes: _options.colorModes.isEmpty ? null : _options.colorModes,
      duplexSupported: _options.duplexOffered,
      mediaType: choice.mediaType,
      quality: choice.quality,
    );'''
s2=s2.replace(o5,n5,1)
o6='''      if (result.ok) {
        _sent = '${_t('copySent')} ${result.pageCount} ${_t('copyPagesWord')} · ${result.paperSizeUsed}';
        if (result.notCarried.contains('duplex')) _notCarried = _t('copyDuplexNotCarried');
      } else {'''
assert o6 in s2
n6='''      if (result.ok) {
        _sent = '${_t('copySent')} ${result.pageCount} ${_t('copyPagesWord')} · ${result.paperSizeUsed}';
      } else {'''
s2=s2.replace(o6,n6,1)
s2=s2.replace('''  String? _sent;
  String? _notCarried;''','''  String? _sent;''',1)
s2=s2.replace('''      _sent = null;
      _notCarried = null;
    });''','''      _sent = null;
    });''',1)
s2=s2.replace('''      if (_sent != null) _sent!,
      if (_notCarried != null) _notCarried!,
      if (_error != null) _error!,''','''      if (_sent != null) _sent!,
      if (_error != null) _error!,''',1)
open(p2,'w',encoding='utf-8').write(s2)
print('copy screen ok')

# 3. strings: two new labels, drop the not-carried sentence
p3='lib/src/screens/camera_strings.dart'
s3=open(p3,encoding='utf-8').read()
o7='''  'copyDuplexNotCarried': {
    'ar': 'الوجهان يُطلبان من إعدادات الطابعة المحفوظة، ولم تُحمَل مع هذه المهمة. غيّره من إعدادات الطابعة.',
    'en': 'Duplex comes from the saved printer settings and was not carried with this job. Change it in the printer settings.',
  },'''
assert o7 in s3
n7='''  'copyMediaType': {'ar': 'نوع الورق', 'en': 'Paper type'},
  'copyQuality': {'ar': 'الجودة', 'en': 'Quality'},'''
s3=s3.replace(o7,n7,1)
open(p3,'w',encoding='utf-8').write(s3)
print('strings ok')
