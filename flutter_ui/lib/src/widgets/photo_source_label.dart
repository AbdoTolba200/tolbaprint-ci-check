/// Human wording for where a printer's image comes from (PviImageVm.source:
/// official | trusted | user | representative | device | none), shown in the
/// printer photo sheet. Plain statements only; never claims a verified model
/// when the source does not say so.
String photoSourceLabel({required bool ar, required String source}) {
  switch (source.toLowerCase()) {
    case 'user':
      return ar ? 'صورتك الخاصة' : 'Your own photo';
    case 'official':
      return ar ? 'صورة رسمية من الشركة المصنعة' : 'Official manufacturer image';
    case 'trusted':
      return ar ? 'صورة من مصدر موثوق' : 'Image from a trusted source';
    case 'device':
      return ar ? 'صورة من الطابعة نفسها' : 'Image reported by the printer';
    case 'representative':
      return ar ? 'صورة تمثيلية عامة (ليست طرازك بالتحديد)' : 'Generic representative image (not your exact model)';
    default:
      return ar ? 'لا توجد صورة بعد' : 'No image yet';
  }
}

/// The "use the automatic image" action only means something when a user
/// photo is currently set.
bool canClearUserPhoto(String source) => source.toLowerCase() == 'user';
