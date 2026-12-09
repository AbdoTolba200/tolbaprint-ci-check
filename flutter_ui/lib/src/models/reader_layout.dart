/// 52.19b: the article page settings, as one value.
///
/// The host's `ReaderLayout` is the source of this shape - the same three numbers and the same validity
/// rule - because both answers this side asks for are the host's: the page estimate and the PDF itself.
/// A layout this side accepted and the host refused would put a page count on the card for a page the
/// file does not have.
///
/// Before this, the three numbers travelled as three loose arguments on the estimate call and not at all
/// on the render call, so the width the person chose could reach the estimate and never the file.
class ReaderLayout {
  const ReaderLayout({this.marginMm = 15, this.fontPt = 11, this.pageWidthMm = 210});

  /// Margin on each side, millimetres. The host accepts 5..40.
  final int marginMm;

  /// Body type size, points. The host accepts 8..20.
  final int fontPt;

  /// Page width, millimetres. The host accepts 100..420 and needs room for the text between the margins.
  final int pageWidthMm;

  /// The host's own rule (`ReaderLayout.valid`), so this side never asks for a page the host will refuse.
  /// A page narrower than twice its margin has no text box, and printing it would be a blank sheet.
  bool get valid =>
      marginMm >= 5 &&
      marginMm <= 40 &&
      fontPt >= 8 &&
      fontPt <= 20 &&
      pageWidthMm >= 100 &&
      pageWidthMm <= 420 &&
      pageWidthMm - 2 * marginMm >= 60;

  /// The argument names the host reads, the same ones `estimateArticlePages` takes, so the estimate and
  /// the render are told the same thing by the same value.
  Map<String, dynamic> toArgs() => <String, dynamic>{
        'marginMm': marginMm,
        'fontPt': fontPt,
        'pageWidthMm': pageWidthMm,
      };

  @override
  bool operator ==(Object other) =>
      other is ReaderLayout &&
      other.marginMm == marginMm &&
      other.fontPt == fontPt &&
      other.pageWidthMm == pageWidthMm;

  @override
  int get hashCode => Object.hash(marginMm, fontPt, pageWidthMm);

  @override
  String toString() => 'ReaderLayout($marginMm mm margin, $fontPt pt type, $pageWidthMm mm wide)';
}
