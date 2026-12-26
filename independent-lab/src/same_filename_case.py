#!/usr/bin/env python3
"""Drive two same-name synthetic PDFs through the app file picker and preview.
No printing; verify both source selections and real preview independently.
Run in SAME execution environment as the emulator, with isolated synthetic receiver.
"""
import argparse,datetime,json,pathlib,re,subprocess,sys,time,xml.etree.ElementTree as ET
sys.path.insert(0,str(pathlib.Path(__file__).parent))
from receiver import Recorder,Printer,start,stop
a=argparse.ArgumentParser();a.add_argument("--adb",default="adb");a.add_argument("--serial",default="emulator-5554");a.add_argument("--apk",required=True);a.add_argument("--commit",required=True);a.add_argument("--out",required=True);a.add_argument("--fault",choices=["none","drop_after_accept"],default="none");args=a.parse_args()
out=pathlib.Path(args.out);out.mkdir(parents=True,exist_ok=False)
commands=[];step=0
def adb(*parts,timeout=45):
    cmd=[args.adb,"-s",args.serial,*parts];t=time.monotonic()
    res=subprocess.run(cmd,capture_output=True,timeout=timeout)
    commands.append(dict(cmd=cmd,exit=res.returncode,seconds=time.monotonic()-t,utc=datetime.datetime.now(datetime.timezone.utc).isoformat(),stderr=res.stderr.decode(errors="replace")[:1000]))
    return res
def screenshot(label):
    global step
    step+=1;d=out/f"{step:02d}-{label}";d.mkdir()
    res=adb("exec-out","screencap","-p");(d/"screen.png").write_bytes(res.stdout)
    x=adb("shell","uiautomator","dump","/sdcard/tolba-lab.xml")
    y=adb("shell","cat","/sdcard/tolba-lab.xml");(d/"screen.xml").write_bytes(y.stdout)
    if x.returncode or y.returncode: return [],d
    try: nodes=list(ET.fromstring(y.stdout).iter("node"))
    except ET.ParseError:return [],d
    return nodes,d
def label(node):return " ".join((node.get("text",""),node.get("content-desc",""))).strip()
def find(nodes,labels):
    def matches(x,q):
        values=[x.get("text","").strip(),x.get("content-desc","").strip()]
        return any(v.casefold()==q.casefold() or q.casefold() in [a.strip().casefold() for a in v.splitlines()] for v in values)
    return next((x for x in nodes if any(matches(x,q) for q in labels)),None)
def tap(node):
    b=list(map(int,re.findall(r"\d+",node.get("bounds",""))))
    if len(b)!=4 or b[0]>=b[2] or b[1]>=b[3]:raise ValueError("bad node bounds")
    adb("shell","input","tap",str((b[0]+b[2])//2),str((b[1]+b[3])//2))
def edit_for_label(nodes, labels):
    control=find(nodes,labels)
    if control is None:return None,None
    edit=next((x for x in nodes if x.get("class","").endswith("EditText")
               and x.get("bounds")==control.get("bounds")),None)
    return control,edit
def hide_ime():
    ime=adb("shell","dumpsys","input_method").stdout.decode(errors="replace")
    if re.search(r"(?:mInputShown|mShowRequested|mIsInputViewShown)\s*=\s*true",ime):
        adb("shell","input","keyevent","4")
        time.sleep(0.6)
def enter_field(nodes,labels,value,stage):
    # In actual run, host lost the first character while focus was settling.
    # Read the matching EditText, wait for focus, clear any erroneous entry,
    # and check the actual UI value before going to the next field.
    for attempt in range(3):
        control,edit=edit_for_label(nodes,labels)
        if control is None or edit is None:
            hide_ime();nodes,_=screenshot(stage+"-reacquire")
            control,edit=edit_for_label(nodes,labels)
        if control is None or edit is None:
            raise RuntimeError("missing labelled EditText for "+stage)
        if edit.get("text","")==value:return nodes
        tap(edit);time.sleep(1.1)
        focused,_=screenshot(stage+"-focus")
        fc,fe=edit_for_label(focused,labels)
        if fe is None or fe.get("focused")!="true":
            nodes=focused;continue
        old=fe.get("text","")
        if old:
            adb("shell","input","keyevent","KEYCODE_MOVE_END")
            adb("shell","input","keyevent",*(["KEYCODE_DEL"]*len(old)))
        time.sleep(0.35)
        adb("shell","input","text",value.replace(" ","%s"))
        time.sleep(0.6)
        hide_ime()
        nodes,_=screenshot(stage+"-verify-"+str(attempt+1))
        _,current=edit_for_label(nodes,labels)
        if current is not None and current.get("text","")==value:return nodes
    raise RuntimeError("could not reliably enter "+stage)


import hashlib
from pypdf import PdfReader
result={"case":"FILES-SAME-NAME-001","app_acceptance":"BLOCKED","reason":"Both previews not verified","commit":args.commit,"apk_sha256":hashlib.sha256(pathlib.Path(args.apk).read_bytes()).hexdigest(),"selections":[]}
def click_known(nodes,labels,stage,wait=2):
    n=find(nodes,labels)
    if n is None or n.get("enabled")=="false":raise RuntimeError("visible control not available: "+stage)
    tap(n);time.sleep(wait);return screenshot(stage)[0]
def visible(nodes): return "\n".join(label(x) for x in nodes if label(x))
def goto_source(nodes,tag):
    for attempt in range(6):
        n=find(nodes,["Pick a file","Choose a file","Change file","Change the file","اختر ملفًا","اختيار ملف"])
        if n is not None:
            # The selected-file screen merges the Change file CTA into a
            # card accessibility node. Scroll until the entire card is visible,
            # then tap its lower button (actual screenshot shows this layout).
            if "Change file" in label(n) or "Change the file" in label(n):
                adb("shell","input","swipe","1100","710","1100","350","450")
                time.sleep(.8);nodes,_=screenshot(tag+"-change-file-scroll")
                n=find(nodes,["Change file","Change the file"])
                if n is None:raise RuntimeError("Change file CTA not visible after scroll")
                b=list(map(int,re.findall(r"\d+",n.get("bounds",""))))
                if len(b)!=4 or b[3]>=800 or b[3]-b[1]<45:raise RuntimeError("Change file card not fully visible")
                # The card contains a second outlined button, Use the last
                # document; the Change file CTA is above it, not at card bottom.
                last=find(nodes,["Use the last document"])
                if last is None:raise RuntimeError("secondary control not visible for safe CTA targeting")
                lb=list(map(int,re.findall(r"\d+",last.get("bounds",""))))
                cy=lb[1]-44
                if len(lb)!=4 or not b[1]<cy<b[3] or cy<145:
                    raise RuntimeError("Change file CTA geometry not verified")
                adb("shell","input","tap",str((b[0]+b[2])//2),str(cy))
            else:
                b=list(map(int,re.findall(r"\d+",n.get("bounds",""))))
                if len(b)!=4 or b[1]<145 or b[1]+125>=b[3]:
                    adb("shell","input","swipe","1100","680","1100","350","450")
                    time.sleep(.8);nodes,_=screenshot(tag+"-initial-card-scroll");continue
                adb("shell","input","tap",str((b[0]+b[2])//2),str(b[1]+125))
            time.sleep(3);nodes,_=screenshot(tag+"-picker")
            if not any(x.get("package","") in ("com.google.android.documentsui","com.android.documentsui") for x in nodes):
                raise RuntimeError("native file picker not opened")
            return nodes
        f=find(nodes,["Files","الملفات"])
        if f is not None:
            tap(f);time.sleep(2);nodes,_=screenshot(tag+"-files");continue
        skip=find(nodes,["Skip","تخطي"])
        if skip is not None:
            tap(skip);time.sleep(2);nodes,_=screenshot(tag+"-skip");continue
        if "Document preview" in visible(nodes):
            adb("shell","input","keyevent","4");time.sleep(2);nodes,_=screenshot(tag+"-back");continue
        raise RuntimeError("Files navigation not observed")
    raise RuntimeError("file picker not reached")
def open_fixture(nodes,folder,tag):
    # Explicitly select the internal-storage root and Download folder first.
    # Never pick an ambiguous same.pdf from Recent.
    # When Android reopens the previous fixture folder, the breadcrumb
    # directly above the file list safely returns to Download. Do not tap
    # the root name in the old underlying view after opening the drawer.
    crumbs=[]
    for x in nodes:
        b=list(map(int,re.findall(r"\d+",x.get("bounds",""))))
        if label(x)=="Download" and len(b)==4 and 80<=b[1]<=140:crumbs.append(x)
    if len(crumbs)==1:
        tap(crumbs[0]);time.sleep(1.2);nodes,_=screenshot(tag+"-download-breadcrumb")
    else:
        n=find(nodes,["Show roots","إظهار الجذور"])
        if n is not None:
            tap(n);time.sleep(1.0);nodes,_=screenshot(tag+"-roots")
        roots=[]
        for x in nodes:
            b=list(map(int,re.findall(r"\d+",x.get("bounds",""))))
            if label(x) in ("sdk_gphone64_x86_64","Internal storage") and len(b)==4 and b[0]<100 and b[1]>200:roots.append(x)
        if len(roots)==1:
            tap(roots[0]);time.sleep(1.0);nodes,_=screenshot(tag+"-internal-storage")
            nodes=click_known(nodes,["Download","Downloads"],tag+"-download-folder",1)
        else:
            nodes=click_known(nodes,["Downloads","التنزيلات"],tag+"-downloads-root",1)
    nodes=click_known(nodes,[folder],tag+"-exact-folder",1)
    # Breadcrumb/title near top must match the selected folder; do not accept
    # a folder label appearing among an unrelated directory listing.
    top=[]
    for x in nodes:
        b=list(map(int,re.findall(r"\d+",x.get("bounds",""))))
        if len(b)==4 and b[1]<145 and label(x):top.append(label(x))
    if not any(folder==v or folder in v.splitlines() for v in top):
        raise RuntimeError("selected folder header not verified: "+folder)
    choices=[x for x in nodes if x.get("text","").strip()=="same.pdf" or x.get("content-desc","").strip()=="same.pdf"]
    if len(choices)!=1:raise RuntimeError("file leaf not uniquely visible in verified folder")
    tap(choices[0]);time.sleep(4);return screenshot(tag+"-select-file")

try:
    base=pathlib.Path(__file__).resolve().parents[1]/"fixtures"
    for slot in ["A","B"]:
        folder="TolbaFixture"+slot
        p=base/slot/"same.pdf"
        if not p.is_file():raise RuntimeError("fixture missing")
        if adb("shell","mkdir","-p","/sdcard/Download/"+folder).returncode:raise RuntimeError("fixture directory could not be created")
        if adb("push",str(p),"/sdcard/Download/"+folder+"/same.pdf").returncode:raise RuntimeError("fixture push failed")
        expected_text=" ".join(x.extract_text() or "" for x in PdfReader(p).pages)
        result["selections"].append({"slot":slot,"folder":folder,"filename":"same.pdf","input_sha256":hashlib.sha256(p.read_bytes()).hexdigest(),"expected_text":expected_text})
    nodes,_=screenshot("start")
    for item in result["selections"]:
        slot=item["slot"];tag="file-"+slot
        nodes=goto_source(nodes,tag)
        nodes,d=open_fixture(nodes,item["folder"],tag)
        # The app may open Preview directly; otherwise use the observed CTA.
        if "Document preview" not in visible(nodes):
            nodes=click_known(nodes,["Continue to preview","معاينة","Preview"],tag+"-continue-preview",3)
        if "Document preview" not in visible(nodes) or "same" not in visible(nodes).casefold():
            raise RuntimeError("expected preview not visible for "+slot)
        nodes,d=screenshot(tag+"-preview")
        item["preview_evidence"]=str(d.relative_to(out))
        item["preview_ui"]=visible(nodes)
        # Make the top of the rendered page visible, using a bounded scroll
        # after the verified preview screen only (not a print or edit action).
        for i in range(2):
            adb("shell","input","swipe","1100","700","1100","320","450")
            time.sleep(.8);nodes,d=screenshot(tag+"-render-"+str(i+1))
        item["render_evidence_dir"]=str(d.relative_to(out))
        item["selected"]=True
    if all(v.get("selected") for v in result["selections"]):
        result.update(app_acceptance="REVIEW_REQUIRED",reason="Both identical filenames selected from verified distinct folders in one app run. Compare actual rendered image contents; no print claim.")
except Exception as exc:result.update(app_acceptance="BLOCKED",reason=repr(exc))
finally:
    (out/"commands.json").write_text(json.dumps(commands,indent=2))
    (out/"result.json").write_text(json.dumps(result,indent=2))
    print(json.dumps(result,indent=2))
