p='lib/src/screens/camera_scan_pages_screen.dart'
s=open(p,encoding='utf-8').read()

o1='''  const CameraCopyOptions({
    this.paperSizes = const [],
    this.colorModes = const [],
    this.duplexOffered = false,
    this.maxCopies,
  });

  final List<String> paperSizes;
  final List<String> colorModes;
  final bool duplexOffered;
  final int? maxCopies;
}'''
assert o1 in s
n1='''  const CameraCopyOptions({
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
}'''
s=s.replace(o1,n1,1)

o2='''  const CameraCopyChoice({required this.copies, this.paperSize, this.colorMode, required this.duplex});

  final int copies;
  final String? paperSize;
  final String? colorMode;
  final bool duplex;
}'''
assert o2 in s
n2='''  const CameraCopyChoice({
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
}'''
s=s.replace(o2,n2,1)

o3='''  int _copies = 1;
  String? _paper;
  String? _color;
  bool _duplex = false;'''
assert o3 in s
n3='''  int _copies = 1;
  String? _paper;
  String? _color;
  bool _duplex = false;
  String? _mediaType;
  String? _quality;'''
s=s.replace(o3,n3,1)

o4='''                  if (o.duplexOffered)
                    SwitchListTile('''
assert o4 in s
n4='''                  if (o.mediaTypes.isNotEmpty)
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
                    SwitchListTile('''
s=s.replace(o4,n4,1)

o5='''                              CameraCopyChoice(
                                copies: _copies,
                                paperSize: _paper,
                                colorMode: _color,
                                duplex: o.duplexOffered && _duplex,
                              ),'''
assert o5 in s
n5='''                              CameraCopyChoice(
                                copies: _copies,
                                paperSize: _paper,
                                colorMode: _color,
                                duplex: o.duplexOffered && _duplex,
                                mediaType: _mediaType,
                                quality: _quality,
                              ),'''
s=s.replace(o5,n5,1)

o6='''    final reported = o.paperSizes.isNotEmpty || o.colorModes.isNotEmpty || o.duplexOffered;'''
assert o6 in s
n6='''    final reported = o.paperSizes.isNotEmpty ||
        o.colorModes.isNotEmpty ||
        o.duplexOffered ||
        o.mediaTypes.isNotEmpty ||
        o.qualities.isNotEmpty;'''
s=s.replace(o6,n6,1)
open(p,'w',encoding='utf-8').write(s)
print('pages screen ok')
