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
| Verification | it worked on a named real printer | a recorded run: model, firmware, date, result (the generated matrix page, section 24.36) |

## V1 status today

The verification column changes only when a real printer run happened, and no row may be edited
to say otherwise. Every row below reads "none" because no such run has been recorded yet.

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

## The gate in code (40.6)

`data/ReleaseScope.kt` holds the same three lists, one item per spec clause (a compound clause such as "IPP وRAW" is one
item, not split), and `Row40_ReleaseScopeTest` asserts them against the spec text. It refuses; it does not measure.

- An item is DONE only when implement, integrate and verify each carry an evidence reference someone can open: a test
  class and method, a CI run number, a log file, a report row. Placeholders (todo, tbd, n/a, done, ok, "-") are not evidence.
  Evidence recorded for one item does not count for another.
- V1.1, V2 and out-of-scope items never reach DONE, however much evidence they collect. They are reported as not in V1.
- An item that is in none of the three lists is UNDECLARED: not complete, and it needs a scope decision.
- V1 is release-ready only when every V1 item is DONE and at least one real printer is named. One is enough and any number
  above it is fine: the count in 40.3 ("3 إلى 4 طابعات حقيقية") is not the gate. The printer set stays empty until the models
  are known, so the gate is red for that reason rather than for a count.

The evidence the stages table above names (file and symbol; a test or screen; a recorded run) is what goes into each of the
three evidence references. The gate checks that a reference exists, not that it is true.

## The gate against today's status table

Every V1 item is IN_PROGRESS under the gate. "code exists" in the table above is a note from file names and matrix notes. It
carries no evidence reference, so the gate counts none of the three stages as evidenced yet.

| V1 item (gate id) | implement | integrate | verify |
|---|---|---|---|
| Wi-Fi/LAN discovery and Manual IP (`v1.discovery`) | no reference | no reference | no reference |
| Model identification (`v1.model-identification`) | no reference | no reference | no reference |
| Capabilities from IPP, SNMP, Device ID (`v1.capabilities`) | no reference | no reference | no reference |
| Dynamic print settings (`v1.dynamic-settings`) | no reference | no reference | no reference |
| PDF preview with page selection (`v1.pdf-preview`) | no reference | no reference | no reference |
| Send over IPP and RAW (`v1.send`) | no reference | no reference | no reference |
| Job status tracking (`v1.job-status`) | no reference | no reference | no reference |
| Basic diagnostics (`v1.basic-diagnostics`) | no reference | no reference | no reference |

"no reference" means nothing is recorded here, not "n/a". The real printers V1 is proven on are **not named yet**; the owner
names them, and one named printer is all the gate asks for. The gate stays red until these references exist and a printer
is named.

## V1.1 and V2, declared not in V1 (40.4, 40.5)

| Scope | Items (spec clauses) | Status |
|---|---|---|
| V1.1 | الصورة التفاعلية للطابعة، الأدراج والمستهلكات، مساعد الذكاء الاصطناعي، Presets، الإشعارات | out of scope for the first release |
| V2 | الاستكمال متعدد الطابعات، مركز المسح الضوئي، تقدير التكلفة، الطباعة السحابية | out of scope for the first release |

Code may exist for some of these. That does not move them into V1 and does not make them complete.
