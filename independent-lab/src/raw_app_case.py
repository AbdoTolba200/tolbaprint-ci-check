#!/usr/bin/env python3
"""Attempt priority RAW discovery via actual UI; guarded by observed accessibility labels.
This does not click Print, grant broad permissions, or edit app internals.
Run in SAME execution environment as the emulator, with isolated synthetic receiver.
"""
import argparse,datetime,json,pathlib,re,subprocess,sys,time,xml.etree.ElementTree as ET
sys.path.insert(0,str(pathlib.Path(__file__).parent))
from receiver import Recorder,Printer,start,stop
a=argparse.ArgumentParser();a.add_argument("--adb",default="adb");a.add_argument("--serial",default="emulator-5554");a.add_argument("--apk",required=True);a.add_argument("--commit",required=True);a.add_argument("--out",required=True);args=a.parse_args()
out=pathlib.Path(args.out);out.mkdir(parents=True,exist_ok=False)
r=Recorder(out/"receiver")
p=Printer("TolbaLab Twin","raw-A",r,["application/pdf"],"lp","none","ready","disabled")
servers=start(p,"127.0.0.1",{"raw":9100})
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
result={"case":"RAW-001","spec_ids":["PUBLIC-CASE","PUBLIC-CASE","PUBLIC-CASE","PUBLIC-CASE"],"app_acceptance":"BLOCKED","reason":"Navigation not yet verified","commit":args.commit}
import hashlib
result["apk_sha256"]=hashlib.sha256(pathlib.Path(args.apk).read_bytes()).hexdigest()
try:
    nodes,d=screenshot("start")
    # Only click visible exact semantic controls; no coordinate guesses.
    for i in range(8):
        if find(nodes,["Friendly name","IP or hostname","Test connection","الاسم الودي","IP أو Hostname","اختبار الاتصال"]) is not None:break
        for names in [["Skip","تخطي"],["Manual add","Add a printer manually","إضافة يدويًا","إضافة طابعة يدويًا"],["Advanced discovery","Printer discovery","اكتشاف متقدم"],["Printers","Saved printers","الطابعات"],["Open navigation menu","Menu"]]:
            n=find(nodes,names)
            if n is not None:tap(n);time.sleep(2);nodes,d=screenshot("navigate");break
        else:break
    name=find(nodes,["Friendly name","الاسم الودي"]);host=find(nodes,["IP or hostname","IP أو Hostname"]);proto=find(nodes,["Protocol","البروتوكول"]);port=find(nodes,["Port","المنفذ"])
    if not all(x is not None for x in [name,host,proto,port]):
        # Some Flutter WebView builds do not expose TextField labels in accessibility.
        # Preserve actual screen for human review rather than guessing.
        result["reason"]="Manual-add fields not observable by exact labels"
    else:
        nodes=enter_field(nodes,["Friendly name","الاسم الودي"],"TolbaLab","name")
        nodes=enter_field(nodes,["IP or hostname","IP أو Hostname"],"10.0.2.2","host")
        nodes=enter_field(nodes,["Protocol","البروتوكول"],"RAW","proto")
        nodes=enter_field(nodes,["Port","المنفذ"],"9100","port")
        nodes,d=screenshot("before-probe")
        button=find(nodes,["Test connection","اختبار الاتصال"])
        if button is None:
            focused=any(x.get("class","").endswith("EditText") and x.get("focused")=="true" for x in nodes)
            if focused:
                adb("shell","input","keyevent","4")
                nodes,d=screenshot("before-probe-ime-dismiss")
                button=find(nodes,["Test connection","اختبار الاتصال"])
        if button is None:raise RuntimeError("test control not visible")
        for labels,expected in [(["Friendly name","الاسم الودي"],"TolbaLab"),(["IP or hostname","IP أو Hostname"],"10.0.2.2"),(["Protocol","البروتوكول"],"RAW"),(["Port","المنفذ"],"9100")]:
            _,edit=edit_for_label(nodes,labels)
            if edit is None or edit.get("text","")!=expected:
                raise RuntimeError("manual probe value not independently visible: "+labels[0])
        r.event("lab","probe_start",action="manual UI Test connection, no Print")
        tap(button);time.sleep(30);nodes,d=screenshot("after-probe")
        r.event("lab","probe_end",action="observation complete")
        result["ui_evidence"]=str(d.relative_to(out))
        ev=[json.loads(x) for x in (out/"receiver/events.jsonl").read_text().splitlines()]
        begin=next(x["seq"] for x in ev if x["event"]=="probe_start")
        window=[x for x in ev if x["seq"]>begin]
        b=sum(x.get("bytes",0) for x in ev if x["event"]=="receive")
        c=sum(x["event"]=="connect" for x in window);closed=sum(x["event"]=="close" for x in window)
        result.update(raw_payload_bytes=b,raw_connections=c,raw_closed=closed)
        if b:result.update(app_acceptance="FAIL",reason="RAW listener received nonzero bytes during test connection; no print requested")
        elif c>0 and closed==c:
            result.update(app_acceptance="REVIEW_REQUIRED",reason="Zero bytes with reachable listener; confirm probe completed in actual app screenshot")
        else:result.update(app_acceptance="BLOCKED",reason="No completed reachable RAW connection")
except Exception as exc:result.update(app_acceptance="BLOCKED",reason=repr(exc))
finally:
    stop(servers)
    (out/"commands.json").write_text(json.dumps(commands,indent=2))
    (out/"result.json").write_text(json.dumps(result,indent=2));print(json.dumps(result,indent=2))
