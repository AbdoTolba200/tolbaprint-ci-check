/// The notices that ship with any Icecat photograph the app shows.
///
/// The Open Content License (version 1.4, 11 February 2026) permits distributing the content in any medium, but only
/// with the notice below published conspicuously on each copy, the notices referring to the licence kept intact, a
/// copy of the licence given to whoever receives the content, and no warranty claimed. The Open Icecat Fair Use Policy
/// adds that the "AS IS" disclaimer must be included explicitly. So the strings live here, in one place, and the
/// credits screen renders them rather than paraphrasing them.
///
/// The text is reproduced verbatim from https://iceclog.com/open-content-license/ (read 2026-12-09). It is the
/// authoritative wording in English; the Arabic around it on the screen is a label, not a translation of the terms.
library;

/// The year in the notice is the year of the data sheet the content came from.
const int kIcecatNoticeYear = 2026;

/// The exact database-right notice clause 1 requires: "Database Right data-sheet [Year] Icecat. All rights reserved."
String get kIcecatDatabaseRightNotice =>
    'Database Right data-sheet $kIcecatNoticeYear Icecat. All rights reserved.';

/// Where the licence and the notice came from, shown next to them so a reader can check them.
const String kIcecatLicenseSourceUrl = 'https://iceclog.com/open-content-license/';
const String kIcecatFairUseSourceUrl = 'https://iceclog.com/open-icecat-fair-use-policy/';

/// The Open Content License, version 1.4, verbatim.
const String kIcecatOpenContentLicense = '''
Open Content License

This document is the license (the "License") under which Open Icecat Content (OIC) is made available for use.

LICENSE

Terms and Conditions for Copying, Distributing, and Modifying Items other than copying, distributing, and modifying the OIC with which this License was distributed (such as using, etc.) are outside the scope of this License.

1. You may copy and distribute exact replicas of the OIC as you receive it, in any medium, provided that you conspicuously and appropriately publish on each copy an appropriate copyright/database right notice ("Database Right data-sheet [Year] Icecat. All rights reserved.") and disclaimer of warranty; keep intact all the notices that refer to this License and to the absence of any warranty; and give any other recipients of the OIC a copy of this License along with the OIC. You may at your option charge a fee for the media and/or handling involved in creating a unique copy of the OIC for use offline, you may at your option offer instructional support for the OIC in exchange for a fee, or you may at your option offer warranty in exchange for a fee. You may not charge a fee for the OIC itself. You may not charge a fee for the sole service of providing access to and/or use of the OIC via a network (e.g. the Internet), whether it be via the world wide web, FTP, or any other method.

2. You may modify your copy or copies of the OIC or any portion of it, thus forming works based on the Content, and distribute such modifications or work under the terms of Section 1 above, provided that you also meet all of these conditions: a) You must cause the modified content to carry prominent notices stating that you changed it, the exact nature and content of the changes, and the date of any change. b) You must cause any work that you distribute or publish, that in whole or in part contains or is derived from the OIC or any part thereof, to be licensed as a whole at no charge to all third parties under the terms of this License, unless otherwise permitted under applicable Fair Use law.

These requirements apply to the modified work as a whole. If identifiable sections of that work are not derived from the OIC, and can be reasonably considered independent and separate works in themselves, then this License, and its terms, do not apply to those sections when you distribute them as separate works. But when you distribute the same sections as part of a whole which is a work based on the OIC, the distribution of the whole must be on the terms of this License, whose permissions for other licensees extend to the entire whole, and thus to each and every part regardless of who wrote it. Exceptions are made to this requirement to release modified works free of charge under this License only in compliance with Fair Use law where applicable.

3. You are not required to accept this License, since you have not signed it. However, nothing else grants you permission to copy, distribute or modify the OIC. These actions are prohibited by law if you do not accept this License. Therefore, by distributing or translating the OIC, or by deriving works herefrom, you indicate your acceptance of this License to do so, and all its terms and conditions for copying, distributing or translating the OIC.

4. You are aware that you should store and use the most recent (versions of) OIC in your environment as the OIC is regularly updated, to avoid communicating wrong, incomplete or otherwise outdated OIC to your audience.

NO WARRANTY

5. BECAUSE THE OIC IS LICENSED FREE OF CHARGE, THERE IS NO WARRANTY FOR THE OIC, TO THE EXTENT PERMITTED BY APPLICABLE LAW. EXCEPT WHEN OTHERWISE STATED IN WRITING THE COPYRIGHT HOLDERS AND/OR OTHER PARTIES PROVIDE THE OIC "AS IS" WITHOUT WARRANTY OF ANY KIND, EITHER EXPRESSED OR IMPLIED, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE. THE ENTIRE RISK OF USE OF THE OIC IS WITH YOU. SHOULD THE OIC PROVE FAULTY, INACCURATE, OR OTHERWISE UNACCEPTABLE YOU ASSUME THE COST OF ALL NECESSARY REPAIR OR CORRECTION.

6. IN NO EVENT UNLESS REQUIRED BY APPLICABLE LAW OR AGREED TO IN WRITING WILL ANY COPYRIGHT HOLDER, OR ANY OTHER PARTY WHO MAY MIRROR AND/OR REDISTRIBUTE THE OIC AS PERMITTED ABOVE, BE LIABLE TO YOU FOR DAMAGES, INCLUDING ANY GENERAL, SPECIAL, INCIDENTAL OR CONSEQUENTIAL DAMAGES ARISING OUT OF THE USE OR INABILITY TO USE THE OIC, EVEN IF SUCH HOLDER OR OTHER PARTY HAS BEEN ADVISED OF THE POSSIBILITY OF SUCH DAMAGES.

USAGE

7. For downloading and using this OIC you will register for a free Open Icecat account. By downloading and using this free OIC you give permission that usage information regarding their OIC is provided to the respective copyright holders on their request. Privacy-sensitive details will be excluded from this usage information unless you give explicit permission for sharing this.

8. You will actively encourage relevant copyright holders, typically brand owners, to provide their product content and other content under this OIC as well, and for this reason become sponsor of Open Icecat.

9. You will conform to Icecat's Fair Use Policy and use reasonable, commercial endeavors to avoid harming Icecat's goodwill, business reputation, and operations. The fair use of OIC includes the complete avoidance of: spamming; ripping; intellectual property violations; forging of message headers to mask the originator; privacy violations; illegal or unauthorized access to other computers or networks; distribution of internet viruses, worms, trojan horses, or other destructive software; facilitating a violation of this fair use policy;other illegal activities; engaging in other activities, whether lawful or unlawful, that Icecat determines to be harmful to its subscribers, operations, reputation, goodwill, or customer relations; excessive downloading, i.e., more than 1 million data-sheet downloads per month. For the complete and updated Icecat fair user policy, we refer to: Icecat Fair Use Policy.

10. Notwithstanding any open, public, or share-alike provisions of this License, the permission to copy, redistribute, or modify OIC is strictly conditional upon the data NOT being utilized for machine learning training, algorithmic model generation, or automated synthetic content creation. Any downstream commercial use of this data inside a generative AI framework immediately voids this License, transforming the access into an unauthorized use subject to standard commercial syndication rates.

Version 1.4, February 11, 2026.''';

/// The "AS IS" disclaimer the Fair Use Policy asks to be included explicitly. It is clause 5 of the licence above,
/// quoted on its own so the requirement is met in the place a reader looks for it.
const String kIcecatAsIsDisclaimer =
    'Open Icecat content is provided "AS IS", without warranty of any kind, express or implied, including but not '
    'limited to the implied warranties of merchantability and fitness for a particular purpose. The entire risk of use '
    'is with you. Icecat and its licensors are not liable for any damages arising out of the use or inability to use '
    'the content.';

/// The exact attribution line a photograph from the open catalogue is shown with, built from the four provenance
/// fields so the screen and the data cannot disagree.
String icecatPhotoAttribution({
  required String sourceTitle,
  required String? tiedBy,
  required String? checkedAt,
}) {
  final tie = (tiedBy == null || tiedBy.trim().isEmpty) ? '' : ', tied by $tiedBy';
  final checked = (checkedAt == null || checkedAt.trim().isEmpty) ? '' : ', checked $checkedAt';
  return '$sourceTitle$tie$checked. $kIcecatDatabaseRightNotice';
}
