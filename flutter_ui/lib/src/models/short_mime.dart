/// 52.19c: a mime type short enough to sit in a chip on a phone.
///
/// The full type of an Office file is 71 characters - application/vnd.openxmlformats-officedocument.
/// wordprocessingml.document - and at 400dp it ran 124px past the edge of the selected-document card. A mime
/// type is not a label anyone reads: what the person needs is which format this is, and the full value is
/// still on the chip's tooltip and in the preview's own report.
String shortMimeLabel(String mime) {
  final value = mime.trim().toLowerCase();
  if (value.isEmpty) return '';
  if (value.contains('wordprocessingml')) return 'DOCX';
  if (value.contains('spreadsheetml')) return 'XLSX';
  if (value.contains('presentationml')) return 'PPTX';
  if (value == 'application/pdf') return 'PDF';
  final slash = value.lastIndexOf('/');
  if (slash >= 0 && slash < value.length - 1) return value.substring(slash + 1).toUpperCase();
  return mime.trim();
}
