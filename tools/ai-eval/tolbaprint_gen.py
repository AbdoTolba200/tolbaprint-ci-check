import json, random
random.seed(7)
# ---- T1 fault
F = [ # reasons, gold, EG, MSA, EN text of user context
 (["media-empty-error"],"ADD_PAPER"),(["media-needed-error"],"ADD_PAPER"),(["media-jam-error"],"CLEAR_JAM"),
 (["toner-low-warning"],"REPLACE_TONER_OR_INK"),(["toner-empty-error"],"REPLACE_TONER_OR_INK"),(["marker-supply-empty-error"],"REPLACE_TONER_OR_INK"),
 (["cover-open-error"],"CLOSE_COVER"),(["door-open-error"],"CLOSE_COVER"),(["offline-report"],"CHECK_CONNECTION"),
 (["connecting-to-device-report"],"WAIT"),(["paused"],"RESUME_PRINTER"),(["output-area-full-warning"],"EMPTY_OUTPUT_TRAY"),
 (["input-tray-missing-error"],"INSERT_TRAY"),(["fuser-over-temp-error"],"SERVICE_REQUIRED"),(["opc-life-over-error"],"SERVICE_REQUIRED"),
 (["timed-out-report"],"CHECK_CONNECTION"),(["toner-low-warning","media-empty-error"],"ADD_PAPER"),
 (["media-jam-error","toner-low-warning"],"CLEAR_JAM"),(["cover-open-error","media-empty-error"],"CLOSE_COVER"),
 (["marker-supply-low-warning","none"],"REPLACE_TONER_OR_INK"),(["none"],"NONE"),(["media-low-warning"],"ADD_PAPER"),
 (["shutdown-warning"],"SERVICE_REQUIRED"),(["spool-area-full-warning"],"WAIT"),(["offline-report","paused"],"CHECK_CONNECTION"),
 (["media-jam-warning"],"CLEAR_JAM"),(["toner-empty-error","cover-open-error"],"CLOSE_COVER"),(["input-tray-missing-error","media-empty-error"],"INSERT_TRAY"),
 (["output-area-full-warning","toner-low-warning"],"EMPTY_OUTPUT_TRAY"),(["door-open-report"],"CLOSE_COVER"),
 (["marker-supply-empty-error","media-empty-error"],"ADD_PAPER"),(["fuser-over-temp-error","media-jam-error"],"SERVICE_REQUIRED"),
 (["none"],"NONE"),(["media-needed-error","output-area-full-warning"],"ADD_PAPER"),(["paused"],"RESUME_PRINTER"),(["offline-report"],"CHECK_CONNECTION"),
]
# tie rule used for gold in multi-reason items: error beats warning beats report; among errors:
# SERVICE_REQUIRED > CLOSE_COVER > INSERT_TRAY > CLEAR_JAM > ADD_PAPER > REPLACE_TONER_OR_INK; (hand-set above and consistent)
P1 = {"EG":"الطابعة بتقول: {r}. أعمل إيه؟ اختار إجراء واحد.","MSA":"أبلغت الطابعة بالحالة: {r}. ما الإجراء المناسب؟ اختر إجراءً واحدًا.","EN":"The printer reports printer-state-reasons: {r}. Which single action fixes it?"}
T1V="ADD_PAPER|CLEAR_JAM|REPLACE_TONER_OR_INK|CLOSE_COVER|CHECK_CONNECTION|EMPTY_OUTPUT_TRAY|RESUME_PRINTER|WAIT|INSERT_TRAY|SERVICE_REQUIRED|NONE"
# ---- T2 settings: (request text per lang, caps, gold)
S = [
 ({"EG":"عايز أطبع صورة العيلة بأحسن جودة","MSA":"أريد طباعة صورة عائلية بأعلى جودة","EN":"Print the family photo at best quality"},"duplex=yes,color=yes",("SIMPLEX","COLOR","HIGH")),
 ({"EG":"عقد ٢٠ صفحة، وفرلي ورق وبالأبيض والأسود","MSA":"عقد من عشرين صفحة، أريد توفير الورق وبالأبيض والأسود","EN":"20-page contract, save paper, black and white"},"duplex=yes,color=yes",("DUPLEX_LONG","MONO","NORMAL")),
 ({"EG":"مسودة سريعة للمذكرة، مش مهم الجودة","MSA":"مسودة سريعة للمذكرة، الجودة غير مهمة","EN":"Quick draft of my notes, quality does not matter"},"duplex=yes,color=yes",("SIMPLEX","MONO","DRAFT")),
 ({"EG":"اطبع الفاتورة على الوش والضهر","MSA":"اطبع الفاتورة على الوجهين","EN":"Print the invoice on both sides"},"duplex=yes,color=no",("DUPLEX_LONG","MONO","NORMAL")),
 ({"EG":"اطبع الفاتورة على الوش والضهر","MSA":"اطبع الفاتورة على الوجهين","EN":"Print the invoice on both sides"},"duplex=no,color=no",("SIMPLEX","MONO","NORMAL")),
 ({"EG":"ملف تقويم بالألوان، بيتقلب من فوق زي النتيجة","MSA":"تقويم ملوّن يُقلب من الأعلى","EN":"Colour wall calendar that flips from the top"},"duplex=yes,color=yes",("DUPLEX_SHORT","COLOR","NORMAL")),
 ({"EG":"بطاقة الرقم القومي، الوش بس، بالألوان","MSA":"بطاقة الهوية، وجه واحد فقط، بالألوان","EN":"ID card copy, one side only, in colour"},"duplex=yes,color=yes",("SIMPLEX","COLOR","NORMAL")),
 ({"EG":"تقرير ٤٠ صفحة للمراجعة، وفر حبر وورق","MSA":"تقرير من أربعين صفحة للمراجعة، وفّر الحبر والورق","EN":"40-page report for review, save ink and paper"},"duplex=yes,color=yes",("DUPLEX_LONG","MONO","DRAFT")),
 ({"EG":"البوستر ده للعرض، عايزه مبهر","MSA":"هذا الملصق للعرض، أريده بأفضل مظهر","EN":"This poster is for display, make it look its best"},"duplex=no,color=yes",("SIMPLEX","COLOR","HIGH")),
 ({"EG":"اطبع الجدول بالأبيض والأسود","MSA":"اطبع الجدول بالأبيض والأسود","EN":"Print the spreadsheet in black and white"},"duplex=yes,color=yes",("SIMPLEX","MONO","NORMAL")),
]
# ---- T3 classify snippets
C = [
 ({"EG":"فاتورة رقم 4471 الإجمالي 1250 جنيه ضريبة القيمة المضافة 14%","MSA":"فاتورة ضريبية رقم 4471 الإجمالي 1250 جنيهًا ضريبة القيمة المضافة 14%","EN":"Tax invoice No. 4471 total EGP 1,250 VAT 14%"},"INVOICE"),
 ({"EG":"شكرا لزيارتكم، كاشير 3، المبلغ المدفوع نقدي 85 جنيه","MSA":"شكرًا لزيارتكم، أمين الصندوق 3، المدفوع نقدًا 85 جنيهًا","EN":"Thank you for shopping, cashier 3, paid cash EGP 85"},"RECEIPT"),
 ({"EG":"جمهورية مصر العربية بطاقة تحقيق الشخصية الرقم القومي 29801011234567","MSA":"جمهورية مصر العربية بطاقة تحقيق الشخصية الرقم القومي 29801011234567","EN":"Arab Republic of Egypt national ID card number 29801011234567"},"ID_CARD"),
 ({"EG":"عقد إيجار بين الطرف الأول والطرف التاني مدة العقد سنة","MSA":"عقد إيجار بين الطرف الأول والطرف الثاني مدة العقد سنة واحدة","EN":"Lease agreement between the first party and the second party, term one year"},"CONTRACT"),
 ({"EG":"[صورة فوتوغرافية، مفيش نص]","MSA":"[صورة فوتوغرافية، لا يوجد نص]","EN":"[photograph, no text detected]"},"PHOTO"),
 ({"EG":"استمارة طلب التحاق: الاسم ____ تاريخ الميلاد ____ التوقيع ____","MSA":"استمارة طلب التحاق: الاسم ____ تاريخ الميلاد ____ التوقيع ____","EN":"Application form: Name ____ Date of birth ____ Signature ____"},"FORM"),
 ({"EG":"السيد المدير المحترم، تحية طيبة وبعد، أتقدم بطلب إجازة","MSA":"السيد المدير المحترم، تحية طيبة وبعد، أتقدم بطلب إجازة","EN":"Dear Manager, I am writing to request a leave of absence. Sincerely,"},"LETTER"),
 ({"EG":"الفصل الثالث ... وفي صباح اليوم التالي خرج إلى السوق ... صفحة 57","MSA":"الفصل الثالث ... وفي صباح اليوم التالي خرج إلى السوق ... صفحة 57","EN":"Chapter 3 ... the next morning he walked to the market ... page 57"},"BOOK_PAGE"),
 ({"EG":"محاضرة ٥ - معادلات - ملحوظات بخط اليد وأسهم","MSA":"محاضرة ٥ - معادلات - ملاحظات بخط اليد وأسهم","EN":"Lecture 5 - equations - handwritten notes with arrows"},"BOARD_NOTES"),
 ({"EG":"قائمة مشتريات: عيش، لبن، جبنة","MSA":"قائمة مشتريات: خبز، حليب، جبن","EN":"Shopping list: bread, milk, cheese"},"OTHER"),
]
T3V="INVOICE|RECEIPT|ID_CARD|CONTRACT|PHOTO|FORM|LETTER|BOOK_PAGE|BOARD_NOTES|OTHER"
# ---- T4 naming
N = [("INVOICE","2026-11-03","Orange Egypt"),("RECEIPT","2026-10-21","Carrefour Maadi"),("CONTRACT","2026-09-15","Nile Properties"),
     ("ID_CARD","2026-01-09","Ahmed Mostafa"),("FORM","2026-12-01","Cairo University"),("LETTER","2026-08-30","Dr Hany Salem"),
     ("INVOICE","2026-07-07","El Araby Group"),("BOOK_PAGE","2026-05-18","Naguib Mahfouz"),("PHOTO","2026-06-12","Sinai Trip"),("OTHER","2026-11-28","Shopping List")]
def slug(s): return s.lower().replace(" ","-")
P4={"EG":"سمّي الملف الممسوح: النوع {t}، التاريخ {d}، الجهة {p}.","MSA":"سمِّ الملف الممسوح ضوئيًا: النوع {t}، التاريخ {d}، الجهة {p}.","EN":"Name the scanned file: type {t}, date {d}, party {p}."}
T4F="TYPE_YYYY-MM-DD_slug.pdf  (slug = party lowercased, spaces to hyphens, Latin only)"
items=[]; langs=["EG","MSA","EN"]
def mk(task,i):
    # i is 0..29 within task; lang cycles, base index
    lang=langs[i%3]; k=(i//3)%10
    if task=="T1":
        r,g=F[i%len(F)]; rs=", ".join(r)
        return dict(task=task,lang=lang,prompt=P1[lang].format(r=rs),vocab=T1V,gold=g)
    if task=="T2":
        req,caps,g=S[(i//3+ (i%3))%10] if False else S[(i//3)%10]
        return dict(task=task,lang=lang,prompt=req[lang],caps=caps,vocab="duplex=SIMPLEX|DUPLEX_LONG|DUPLEX_SHORT; color=COLOR|MONO; quality=DRAFT|NORMAL|HIGH",gold=f"duplex={g[0]};color={g[1]};quality={g[2]}")
    if task=="T3":
        c,g=C[(i//3)%10]; return dict(task=task,lang=lang,prompt=c[lang],vocab=T3V,gold=g)
    t,d,p=N[(i//3)%10]
    return dict(task=task,lang=lang,prompt=P4[lang].format(t=t,d=d,p=p),vocab=T4F,gold=f"{t}_{d}_{slug(p)}.pdf")
# per-task 30 items: T1 uses F list directly (36) take 30 with lang cycle
n=0
per={t:[mk(t,i) for i in range(30)] for t in ["T1","T2","T3","T4"]}
for i in range(30):
    for t in ["T1","T2","T3","T4"]:
        n+=1; it=per[t][i]; it["id"]=n; items.append(it)
items=items[:120]
for it in items:
    pass
json.dump(items,open("tolbaprint_eval120.json","w"),ensure_ascii=False,indent=1)
with open("tolbaprint_eval120.jsonl","w") as f:
    for it in items: f.write(json.dumps(it,ensure_ascii=False)+"\n")
from collections import Counter
print(len(items),Counter(i["task"] for i in items),Counter((i["task"],i["lang"]) for i in items))
print(len(set(i["prompt"]+i.get("caps","") for i in items)),"distinct prompts")
for it in items[:30]:
    print(f'#{it["id"]:03d} [{it["task"]}/{it["lang"]}] {it["prompt"]} {("| caps: "+it["caps"]) if "caps" in it else ""}\n     => {it["gold"]}')
