# Release scope: MVP cut line (spec section 40)

Source: the user's document, "خط قطع النسخة الأولى (MVP Cut Line)". The three lists are copied as written.
Status columns say what is true today. Nothing below has been verified on a real printer.

## The lists

- V1: الاكتشاف عبر Wi-Fi/LAN وManual IP، تعريف الموديل، استخراج القدرات من IPP وSNMP وDevice ID، إعدادات طباعة ديناميكية، معاينة PDF مع اختيار الصفحات، إرسال عبر IPP وRAW، متابعة حالة المهمة، وتشخيص أساسي، مثبتة على 3 إلى 4 طابعات حقيقية.
- V1.1: الصورة التفاعلية للطابعة، الأدراج والمستهلكات، مساعد الذكاء الاصطناعي، Presets، الإشعارات.
- V2: الاستكمال متعدد الطابعات، مركز المسح الضوئي، تقدير التكلفة، الطباعة السحابية.

## What is in and out (40.1, 40.2)

- V1 is the only scope a release is judged against. When V1 is done and verified, the release ships.
  New features go to V1.1 or V2, not into V1. That is the stop-expanding rule 40.2 asks for.
- Everything not in V1 is declared out of scope for the first release. "Out of scope" is not
  "done": a V1.1 or V2 item is reported as not implemented or deferred, never as complete.
- Cloud printing, remote print and secure file transfer (spec 17.1) are V2, so they are out of scope here.

## Three stages per V1 item (40.6)

Each V1 item must pass Implementation, Integration, Verification, with evidence attached.

| Stage | Meaning | Evidence that counts |
|---|---|---|
| Implementation | the code exists in the tree | file and symbol |
| Integration | it is reachable from the UI through the bridge | a test or a screen that calls it |
| Verification | it worked on 3 to 4 real printers | a recorded run: model, firmware, date, result (docs/TEST_MATRIX.md, section 24.36) |

## V1 status today

| V1 item | Implementation / integration | Verification on real printers |
|---|---|---|
| Wi-Fi/LAN discovery and Manual IP | code exists (Rust discovery, Kotlin bridge) | none |
| Model identification | code exists | none |
| Capabilities from IPP, SNMP, Device ID | code exists | none |
| Dynamic print settings | code exists | none |
| PDF preview with page selection | code exists | none |
| Send over IPP and RAW | code exists; wire tests against simulators | none |
| Job status tracking | code exists | none |
| Basic diagnostics | partial | none |

"Code exists" is from file names and matrix notes, not from running anything. The Verification
column stays "none" until docs/TEST_MATRIX.md section 24.36 has real rows.
