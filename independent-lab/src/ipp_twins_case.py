#!/usr/bin/env python3
"""Drive two synthetic same-name IPP endpoints through the actual app UI.
No Print action: verify distinct receiver identities and saved cards.
Run in SAME execution environment as the emulator, with isolated synthetic receiver.
"""
import argparse,datetime,json,pathlib,re,subprocess,sys,time,xml.etree.ElementTree as ET
sys.path.insert(0,str(pathlib.Path(__file__).parent))
from receiver import Recorder,Printer,start,stop
a=argparse.ArgumentParser();a.add_argument("--adb",default="adb");a.add_argument("--serial",default="emulator-5554");a.add_argument("--apk",required=True);a.add_argument("--commit",required=True);a.add_argument("--out",required=True);a.add_argument("--fault",choices=["none","drop_after_accept"],default="none");a.add_argument("--distinct-addresses",action="store_true");args=a.parse_args()
out=pathlib.Path(args.out);out.mkdir(parents=True,exist_ok=False)
r=Recorder(out/"receiver")
p=Printer("TolbaLabTwin","ipp-twin-A",r,["application/pdf"],"lp","none","ready","disabled")
p2=Printer("TolbaLabTwin","ipp-twin-B",r,["application/pdf"],"lp","none","ready","disabled")
servers=start(p,"127.0.0.1",{"ipp":631})
servers2=start(p2,"127.0.0.1",{"ipp":8631})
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

def click_known(nodes,labels,stage,wait=2):
    n=find(nodes,labels)
    if n is None: raise RuntimeError("visible control missing: "+stage)
    if n.get("enabled")=="false":raise RuntimeError("control disabled: "+stage)
    tap(n);time.sleep(wait);return screenshot(stage)
def visible(nodes):
    return "\n".join(label(x) for x in nodes if label(x))
def goto_manual(nodes):
    for i in range(8):
        if find(nodes,["Friendly name","الاسم الودي"]) is not None:return nodes
        for labels in [["Skip","تخطي"],["Manual add","Add a printer manually","إضافة يدويًا","إضافة طابعة يدويًا"],["Advanced discovery","Printer discovery","اكتشاف متقدم"],["Printers","Saved printers","الطابعات"]]:
            n=find(nodes,labels)
            if n is not None:
                tap(n);time.sleep(2);nodes,_=screenshot("manual-nav");break
        else:break
    raise RuntimeError("manual-add navigation not verified")
def scroll_form(nodes,label_to_find,stage):
    if find(nodes,label_to_find) is not None:return nodes
    # Scroll only within the app content pane found in the landscape UI.
    # Probe result is BELOW the manual form; when visible, scroll toward the
    # form (finger downward) instead of deeper into the results.
    directions=[("300","700")]*6+ [("690","270")]*6 if any("Probe result" in label(x) for x in nodes) else [("690","270")]*4+[("300","700")]*6
    for y1,y2 in directions:
        if not any("TolbaPrint" in label(x) or "Add a printer manually" in label(x) for x in nodes):break
        adb("shell","input","swipe","1100",y1,"1100",y2,"400")
        time.sleep(.7);nodes,_=screenshot(stage)
        if find(nodes,label_to_find) is not None:return nodes
    return nodes

import hashlib
case="IPP-TWIN-002" if args.distinct_addresses else "IPP-TWIN-001"
host_b="127.0.0.1" if args.distinct_addresses else "10.0.2.2"
result={"case":case,"app_acceptance":"BLOCKED","reason":"No distinct saved cards verified","commit":args.commit,"apk_sha256":hashlib.sha256(pathlib.Path(args.apk).read_bytes()).hexdigest(),"endpoints":[{"label":"TolbaLabTwin","uri":"ipp://10.0.2.2:631/ipp/print","uuid":p.uuid},{"label":"TolbaLabTwin","uri":f"ipp://{host_b}:8631/ipp/print","uuid":p2.uuid}],"limit":"Two emulator-visible addresses via host NAT and ADB reverse; distinct ports and UUIDs; loopback route may be refused by app policy. No physical printer." if args.distinct_addresses else "Same emulator host address, distinct ports and distinct simulated device UUIDs; no physical printer."}
def save_endpoint(nodes,port,ident,host):
    nodes=goto_manual(nodes)
    for labels,value,stage in [(["Friendly name","الاسم الودي"],"TolbaLabTwin","name"),(["IP or hostname","IP أو Hostname"],"10.0.2.2","host"),(["Protocol","البروتوكول"],"IPP","protocol"),(["Port","المنفذ"],str(port),"port")]:
        nodes=enter_field(nodes,labels,value,ident+"-"+stage)
    nodes,_=screenshot(ident+"-before-test")
    for labels,value in [(["Friendly name","الاسم الودي"],"TolbaLabTwin"),(["IP or hostname","IP أو Hostname"],host),(["Protocol","البروتوكول"],"IPP"),(["Port","المنفذ"],str(port))]:
        _,edit=edit_for_label(nodes,labels)
        if edit is None or edit.get("text","")!=value:raise RuntimeError("unverified twin endpoint field "+labels[0])
    r.event("lab","twin_probe_start",endpoint=ident,port=port,host=host)
    nodes=scroll_form(nodes,["Test connection","اختبار الاتصال"],ident+"-scroll-probe")
    nodes,_=click_known(nodes,["Test connection","اختبار الاتصال"],ident+"-test",20)
    ev=[json.loads(x) for x in (out/"receiver/events.jsonl").read_text().splitlines()]
    begin=max(x["seq"] for x in ev if x["event"]=="twin_probe_start")
    msgs=[x for x in ev if x["seq"]>begin and x.get("printer")==ident and x.get("op")==11]
    if not msgs:raise RuntimeError("matching twin receiver got no attributes request")
    nodes=scroll_form(nodes,["Save printer","حفظ الطابعة"],ident+"-scroll-save")
    nodes,_=click_known(nodes,["Save printer","حفظ الطابعة"],ident+"-save",10)
    result.setdefault("save_actions",[]).append({"receiver":ident,"port":port,"host":host,"attribute_requests":len(msgs),"saved_name_visible":"TolbaLabTwin" in visible(nodes)})
    return nodes
try:
    if args.distinct_addresses:
        reverse=adb("reverse","tcp:8631","tcp:8631")
        if reverse.returncode:raise RuntimeError("ADB reverse for isolated second destination failed")
        (out/"reverse-list.txt").write_bytes(adb("reverse","--list").stdout)
    nodes,_=screenshot("start")
    nodes=save_endpoint(nodes,631,"ipp-twin-A","10.0.2.2")
    nodes=save_endpoint(nodes,8631,"ipp-twin-B",host_b)
    nodes,_=click_known(nodes,["Saved printers","الطابعات المحفوظة"],"inspect-saved-twins",4)
    # Preserve exact accessible card evidence; count distinct card bounds
    # with the known common name (a duplicate label within one card is not a second card).
    cards=[x for x in nodes if "TolbaLabTwin" in label(x) and ("10.0.2.2" in label(x) or "127.0.0.1" in label(x) or "Generic Network Printer" in label(x))]
    seen={x.get("bounds"):label(x) for x in cards}
    result["visible_distinct_cards"]=seen
    ev=[json.loads(x) for x in (out/"receiver/events.jsonl").read_text().splitlines()]
    result["documents"]=sum(x["event"]=="document" for x in ev)
    result["attribute_requests"]={n:sum(x.get("printer")==n and x.get("event")=="request" and x.get("op")==11 for x in ev) for n in ("ipp-twin-A","ipp-twin-B")}
    if result["documents"]!=0:result.update(app_acceptance="FAIL",reason="Document payload appeared during discovery/save without print")
    elif len(seen)>=2:result.update(app_acceptance="REVIEW_REQUIRED",reason="Two observed card regions with same name; review exact endpoints/card boundaries and distinct receiver IDs.")
    else:result.update(app_acceptance="REVIEW_REQUIRED",reason="Fewer than two observed cards after both saves; inspect full list and UI save evidence before deciding.")
except Exception as exc:result.update(app_acceptance="BLOCKED",reason=repr(exc))
finally:
    if args.distinct_addresses:
        adb("reverse","--remove","tcp:8631")
    stop(servers);stop(servers2)
    (out/"commands.json").write_text(json.dumps(commands,indent=2))
    (out/"result.json").write_text(json.dumps(result,indent=2))
    print(json.dumps(result,indent=2))
