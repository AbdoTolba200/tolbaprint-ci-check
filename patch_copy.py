import re

# 1. CameraCopyOptions + CameraCopyChoice + the two dropdowns
p='lib/src/screens/camera_scan_pages_screen.dart'
s=open(p,encoding='utf-8').read()

o1='''class CameraCopyOptions {
  const CameraCopyOptions({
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
n1='''class CameraCopyOptions {
  const CameraCopyOptions({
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

o2='''class CameraCopyChoice {
  const CameraCopyChoice({required this.copies, this.paperSize, this.colorMode, required this.duplex});

  final int copies;
  final String? paperSize;
  final String? colorMode;
  final bool duplex;
}'''
assert o2 in s
n2='''class CameraCopyChoice {
  const CameraCopyChoice({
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

# the duplex row in the form: add media type and quality rows right after it
o4='''                  if (o.duplexOffered)
                    CheckboxListTile('''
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
                    CheckboxListTile('''
s=s.replace(o4,n4,1)
open(p,'w',encoding='utf-8').write(s)
print('pages screen ok')

# 2. the print callback passes the two new values
o5='''widget.onPrint(CameraCopyChoice(
'''
if o5 in s:
    print('found onPrint construction')
