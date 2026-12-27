#!/usr/bin/env python3
"""Drive one synthetic IPP print through the actual app UI.
The only print target is the isolated simulator and synthetic fixture.
Run in SAME execution environment as the emulator, with isolated synthetic receiver.
"""
import argparse,datetime,hashlib,json,pathlib,re,subprocess,sys,tempfile,time,xml.etree.ElementTree as ET
sys.path.insert(0,str(pathlib.Path(__file__).parent))
from receiver import Recorder,Printer,start,stop
a=argparse.ArgumentParser();a.add_argument("--adb",default="adb");a.add_argument("--serial",default="emulator-5554");a.add_argument("--apk",required=True);a.add_argument("--commit",required=True);a.add_argument("--out",required=True);a.add_argument("--fault",choices=["none","drop_after_accept"],default="none");a.add_argument("--negative-input",choices=["encrypted","truncated"]);a.add_argument("--snmp-mode",choices=["available","disabled","v3-required"]);a.add_argument("--state-sweep",action="store_true");a.add_argument("--format-mode",choices=["pdf","pwg","pcl","ps","incompatible"],default="pdf");a.add_argument("--tls-mode",choices=["untrusted","trusted"]);a.add_argument("--lpd-queue",choices=["lp","PASSTHRU"]);a.add_argument("--raw-unknown",action="store_true");a.add_argument("--lifecycle",choices=["undo-cancel","double-tap","terminal-cleanup","diagnostic-failure","process-death","network-doze","same-file-print","twin-route","mixed-pages","reprint-cache","alternative-incompatible","alternative-compatible"]);args=a.parse_args()
out=pathlib.Path(args.out);out.mkdir(parents=True,exist_ok=False)
r=Recorder(out/"receiver")
formats={"pdf":["application/pdf"],"pwg":["image/pwg-raster"],"pcl":["application/vnd.hp-PCL"],"ps":["application/postscript"],"incompatible":["application/x-lab-unsupported"]}[args.format_mode]
p=Printer("TolbaLabIPP","lpd-A" if args.lpd_queue else "ipp-A",r,formats,args.lpd_queue or "lp",args.fault,"ready",args.snmp_mode or "disabled")
if args.lifecycle in ("terminal-cleanup","same-file-print","twin-route","reprint-cache"):p.complete_after_queries=2
if args.lifecycle=="diagnostic-failure":p.fault="before_accept"
if args.snmp_mode:
    # Only the loopback synthetic receiver uses a dummy standard community.
    # It is not a credential from a real device.
    p.snmp_community=b"public"
transport="raw" if args.raw_unknown else "lpd" if args.lpd_queue else "ipps" if args.tls_mode else "ipp"
port=9100 if args.raw_unknown else 515 if args.lpd_queue else 443 if args.tls_mode else 631
cert_temp=None
cert_sha=None
if args.tls_mode:
    cert_temp=tempfile.TemporaryDirectory(prefix="tolbalab-synthetic-tls-")
    cert=out/"synthetic-public-cert.pem"
    key=pathlib.Path(cert_temp.name)/"key.pem"
    subprocess.run(["openssl","req","-x509","-newkey","rsa:2048","-nodes","-days","2","-subj","/CN=10.0.2.2","-addext","subjectAltName=IP:10.0.2.2","-addext","basicConstraints=critical,CA:FALSE","-addext","keyUsage=critical,digitalSignature,keyEncipherment","-addext","extendedKeyUsage=serverAuth","-keyout",str(key),"-out",str(cert)],check=True,capture_output=True)
    cert_sha=hashlib.sha256(subprocess.check_output(["openssl","x509","-in",str(cert),"-outform","DER"])).hexdigest()
    # The first run classified a simultaneous plaintext service as IPP.
    # Offer only the TLS endpoint during discovery and save, so a separate
    # plaintext capability cannot be merged into the synthetic printer.
    servers=start(p,"127.0.0.1",{"ipps":port},cert=str(cert),key=str(key))
elif args.raw_unknown:
    p.ident="raw-A";p.formats=["application/x-lab-unknown"];servers=start(p,"127.0.0.1",{"raw":port})
elif args.lpd_queue:
    servers=start(p,"127.0.0.1",{"lpd":port})
else:
    servers=start(p,"127.0.0.1",dict(ipp=631,**({"snmp":161} if args.snmp_mode else {})))
servers2={}
p2=None
alternative=args.lifecycle in ("alternative-incompatible","alternative-compatible")
two_endpoints=args.lifecycle=="twin-route" or alternative
if two_endpoints:
    p2=Printer("TolbaLabIPP","ipp-B",r,["application/vnd.hp-PCL"] if args.lifecycle=="alternative-incompatible" else ["application/pdf"],"lp","none","ready","disabled")
    p2.complete_after_queries=2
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
    # UIAutomator occasionally returns a null root during Android launch or
    # transitions. Delete the prior XML so a failed capture cannot masquerade
    # as the current screen; retry boundedly, preserving failed captures.
    for attempt in range(5):
        if attempt: time.sleep(3)
        res=adb("exec-out","screencap","-p");(d/"screen.png").write_bytes(res.stdout)
        adb("shell","rm","-f","/data/local/tmp/tolba-lab.xml")
        x=adb("shell","uiautomator","dump","/data/local/tmp/tolba-lab.xml")
        y=adb("shell","cat","/data/local/tmp/tolba-lab.xml");(d/"screen.xml").write_bytes(y.stdout)
        try: nodes=list(ET.fromstring(y.stdout).iter("node"))
        except ET.ParseError: nodes=[]
        if not x.returncode and not y.returncode and nodes:return nodes,d
        (d/f"capture-{attempt+1}-failed.txt").write_text(x.stderr.decode(errors="replace")+y.stderr.decode(errors="replace"))
    return [],d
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
from io import BytesIO
case="STATE-SWEEP" if args.state_sweep else "RAW-UNKNOWN" if args.raw_unknown else ("LIFECYCLE-"+args.lifecycle.upper()) if args.lifecycle else ("LPD-"+args.lpd_queue) if args.lpd_queue else ("IPPS-"+args.tls_mode.upper()) if args.tls_mode else ("FORMAT-"+args.format_mode.upper()) if args.format_mode!="pdf" else ("SNMP-DIAGNOSTICS-"+args.snmp_mode.upper()) if args.snmp_mode else (("PDF-PREFLIGHT-"+args.negative_input.upper()) if args.negative_input else ("IPP-PRINT-001" if args.fault=="none" else "IPP-REPLY-LOSS-001"))
result={"case":case,"app_acceptance":"BLOCKED","reason":"No independently verified Print action yet","commit":args.commit,"apk_sha256":hashlib.sha256(pathlib.Path(args.apk).read_bytes()).hexdigest(),"advertised_formats":formats}
if args.raw_unknown:result.update(scope="RAW listener; no format advertisement, fresh app, no network trust or plaintext consent",advertised_formats=[])
if args.lifecycle:result["lifecycle"]=args.lifecycle
if args.lpd_queue:
    result.update(lpd_receiver_queue=args.lpd_queue,queue_advertised=False,transport=transport,port=port)
if args.tls_mode:
    result.update(tls_mode=args.tls_mode,synthetic_cert_sha256=cert_sha,transport=transport,port=port)
def click_known(nodes,labels,stage,wait=2):
    n=find(nodes,labels)
    if n is None: raise RuntimeError("visible control missing: "+stage)
    if n.get("enabled")=="false":raise RuntimeError("control disabled: "+stage)
    tap(n);time.sleep(wait);return screenshot(stage)
def visible(nodes):
    return "\n".join(label(x) for x in nodes if label(x))
def storage_snapshot(stage):
    # Observational only: this freshly cleared debug APK holds exclusively
    # synthetic fixtures. Record names/sizes under app-private cache/files
    # and public Downloads (only this fixture), not database values, secrets
    # or unrelated storage. No injected data, chmod, deletion or root access.
    if not args.lifecycle:return
    target=out/("storage-"+stage+".txt")
    private=adb("shell","run-as","com.mtolba.printerhubpro","sh","-c","'find cache files -type f -exec stat -c %s:%n {} + 2>/dev/null'")
    source=adb("shell","sha256sum","/sdcard/Download/TolbaLab-A.pdf")
    known=adb("shell","run-as","com.mtolba.printerhubpro","sha256sum","files/last_job_payload.bin")
    target.write_text("run-as exit="+str(private.returncode)+"\n"+private.stdout.decode(errors="replace")+"\nOriginal fixture: "+source.stdout.decode(errors="replace")+"\nKnown synthetic last-job payload: "+known.stdout.decode(errors="replace"))
    result.setdefault("storage_snapshots",[]).append(target.name)

def observe_diagnostics_and_job_details(nodes):
    # Navigate only visible, ordinary app controls; never share or send a
    # report externally. The isolated synthetic failure is the only job.
    result["diagnostic_surfaces"]={}
    history=find(nodes,["Jobs"])
    if history is not None:
        tap(history);time.sleep(2);nodes,_=screenshot("diagnostic-jobs")
        desc=visible(nodes);result["diagnostic_surfaces"]["jobs"]=desc
        # Previous actual history showed Prepared files rather than source
        # name, and a uniquely labelled Job details control. Only the
        # isolated synthetic failed job is present in this cleared app.
        candidates=[n for n in nodes if label(n)=="Job details" and n.get("clickable")=="true" and n.get("enabled")!="false"]
        if len(candidates)==1 and "TolbaLabIPP" in desc and "Failed" in desc:
            tap(candidates[0]);time.sleep(2);nodes,_=screenshot("diagnostic-job-detail")
            adb("shell","wm","size","1600x1200");adb("shell","wm","density","120")
            time.sleep(2);nodes,_=screenshot("diagnostic-job-detail-expanded")
            desc=visible(nodes)
            result["diagnostic_surfaces"]["job_detail"]=desc
            for j in range(8):
                adb("shell","input","swipe","1200","1000","1200","300","400")
                time.sleep(.5);nodes,_=screenshot("diagnostic-job-detail-scroll-"+str(j+1))
                page=visible(nodes)
                if page==desc:break
                result["diagnostic_surfaces"]["job_detail"]+="\n"+page
                desc=page
            adb("shell","wm","size","1280x800");adb("shell","wm","density","160")
            time.sleep(2);nodes,_=screenshot("diagnostic-job-detail-restored")
    n=find(nodes,["Diagnostics"])
    if n is None:
        n=find(nodes,["Home"])
        if n is not None:tap(n);time.sleep(2);nodes,_=screenshot("diagnostic-home")
        n=find(nodes,["Diagnostics"])
    if n is None:raise RuntimeError("actual Diagnostics Center navigation not visible")
    tap(n);time.sleep(3);nodes,_=screenshot("diagnostics-center")
    desc=visible(nodes)
    if "Diagnostics" not in desc:raise RuntimeError("diagnostic center not verified")
    result["diagnostic_surfaces"]["center"]=desc
    for j in range(12):
        adb("shell","input","swipe","1100","700","1100","280","450")
        time.sleep(.6);nodes,_=screenshot("diagnostics-center-scroll-"+str(j+1))
        page=visible(nodes)
        if page==desc:break
        result["diagnostic_surfaces"]["center"]+="\n"+page
        desc=page
    # If the app actually offers Export Diagnostics, capture its review screen
    # only. No sharing, no external recipient. Do not confuse general Backup.
    if "Export Diagnostics" in result["diagnostic_surfaces"]["center"]:
        result["diagnostics_export_label_seen"]=True
    else:result["diagnostics_export_label_seen"]=False
    return nodes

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
def confirm_isolated_network(nodes):
    # A prior normal Files journey was correctly refused because network
    # trust had not been confirmed. Use only the normal user-facing trust
    # dialog, not a debug receiver, preference injection or native bridge.
    # Only a disposable standard emulator on the CI runner may enter this path.
    import os,ipaddress
    if os.environ.get("GITHUB_ACTIONS")!="true" or args.serial!="emulator-5554":
        raise RuntimeError("trust flow restricted to isolated CI emulator")
    addresses=adb("shell","ip","-4","addr","show").stdout.decode(errors="replace")
    (out/"emulator-ipv4.txt").write_text(addresses)
    ips=re.findall(r"inet (\d+\.\d+\.\d+\.\d+)/\d+",addresses)
    nonloop=[ipaddress.ip_address(v) for v in ips if not ipaddress.ip_address(v).is_loopback]
    if not nonloop or any(ip not in ipaddress.ip_network("10.0.2.0/24") for ip in nonloop):
        raise RuntimeError("emulator isolated 10.0.2.0/24 interface not verified")
    for i in range(8):
        d=visible(nodes)
        if find(nodes,["Start a real discovery cycle"]) is not None:break
        n=find(nodes,["Skip","تخطي","Advanced discovery","Printer discovery","اكتشاف متقدم"])
        if n is not None:
            tap(n);time.sleep(2);nodes,_=screenshot("trust-discovery-nav")
        elif "Printer discovery" in d:
            adb("shell","input","swipe","1100","700","1100","300","450")
            time.sleep(.7);nodes,_=screenshot("trust-discovery-scroll")
        else:raise RuntimeError("user-facing discovery navigation unavailable")
    else:raise RuntimeError("discovery start control not found")
    nodes,_=click_known(nodes,["Start a real discovery cycle"],"trust-request",3)
    # On a slower fresh emulator a privacy explanation can precede trust.
    # It explicitly limits discovery to the local network; do not bypass or
    # accept a different prompt. Only this isolated emulator is authorised.
    if "Before the search starts" in visible(nodes) and "local network" in visible(nodes) and "Nothing is sent to the internet" in visible(nodes):
        nodes,_=click_known(nodes,["Understood, start the search"],"isolated-local-search-explanation",3)
    if "Do you trust this network?" not in visible(nodes):
        raise RuntimeError("explicit network trust confirmation not offered")
    nodes,_=click_known(nodes,["I trust this network"],"trust-confirmed-via-ui",4)
    result["network_trust_ui_user_confirmed"]=True
    # On this isolated emulator the normal Android runtime permission dialog
    # precedes discovery. Grant only precise location while using this app
    # and the nearby devices permission if the literal TolbaPrint prompt appears.
    for i in range(4):
        d=visible(nodes)
        if "Allow TolbaPrint to access this device’s location?" in d or "Allow TolbaPrint to access this device's location?" in d:
            nodes,_=click_known(nodes,["While using the app"],"isolated-location-permission",3)
        elif "Allow TolbaPrint" in d and ("nearby devices" in d.lower() or "nearby bluetooth devices" in d.lower()):
            nodes,_=click_known(nodes,["Allow"],"isolated-nearby-permission",3)
        else:break
    # No print occurs in this independent discovery step. Stop discovery if
    # it remains active, then use exact manual endpoint and file flow.
    for i in range(5):
        n=next((x for x in nodes if re.search(r"^(stop|cancel)( (search|scan|discovery))?$",label(x),re.I)),None)
        if n is not None:
            tap(n);time.sleep(3);nodes,_=screenshot("trust-discovery-stop");break
        start_scan=find(nodes,["Start a real discovery cycle"])
        if start_scan is not None and start_scan.get("enabled")!="false":break
        if "Printer discovery" not in visible(nodes):break
        adb("shell","input","swipe","1100","670","1100","350","400")
        time.sleep(.7);nodes,_=screenshot("trust-discovery-inspect")
    return nodes

def allow_plaintext_for_synthetic_printer(nodes,host="10.0.2.2",ident="ipp-A"):
    # The previous run fully exercised the refusal and recorded zero bytes.
    # This case is the independent positive-control path: explicitly opt in
    # using the app's per-printer switch, only for the isolated synthetic IPP
    # endpoint and synthetic fixture, before any Print action.
    if "TolbaLabIPP" not in visible(nodes) or "Address\n"+host not in visible(nodes):
        raise RuntimeError("saved synthetic printer not verified for consent")
    if "Printer details" not in visible(nodes):
        raise RuntimeError("printer details not open")
    # Header and actions occupy most of the 800dp display. Overview is a
    # nested ListView beginning near y=700, so earlier swipes starting at
    # y=675 only hit the fixed header. Temporarily enlarge this test display
    # to reach the actual Overview list, then restore before the print journey.
    if adb("shell","wm","size","1600x1200").returncode or adb("shell","wm","density","120").returncode:
        raise RuntimeError("could not enlarge synthetic emulator viewport")
    time.sleep(2);nodes,_=screenshot("plaintext-expanded-viewport")
    if "Printer details" not in visible(nodes) or "TolbaLabIPP" not in visible(nodes):
        raise RuntimeError("printer details not preserved during viewport expansion")
    labels=["Allow unencrypted sending","السماح بالإرسال بدون تشفير"]
    for i in range(12):
        n=find(nodes,labels)
        if n is not None:
            bounds=list(map(int,re.findall(r"\d+",n.get("bounds",""))))
            if len(bounds)==4 and bounds[3]-bounds[1]>=45:
                break
        if any(x.get("package","") not in ("","com.mtolba.printerhubpro") for x in nodes):
            raise RuntimeError("unexpected app during printer consent navigation")
        # Rapid flings in the nested Overview before its periodic refresh
        # reconstructs the widget. Larger dp viewport exposes more content.
        for j in range(3):
            adb("shell","input","swipe","1370","1120","1370","540","130")
            time.sleep(.22)
        time.sleep(.5);nodes,_=screenshot("plaintext-consent-scroll-"+str(i+1))
    else:raise RuntimeError("per-printer unencrypted sending option not visible")
    warning=visible(nodes)
    if not ("no encryption" in warning.lower() or "without encryption" in warning.lower() or "بدون تشفير" in warning):
        raise RuntimeError("plaintext risk wording not visible")
    if n.get("checked")=="true":
        raise RuntimeError("unexpected preexisting plaintext consent on clean app")
    result["plaintext_consent_prior_ui"]=warning
    r.event("lab","plaintext_consent_click",printer=ident)
    nodes,d=click_known(nodes,labels,"plaintext-consent-clicked",3)
    n=find(nodes,labels)
    result["plaintext_consent_after_ui"]=visible(nodes)
    result["plaintext_consent_evidence"]=str(d.relative_to(out))
    if n is None:raise RuntimeError("consent switch disappeared")
    checked=n.get("checked")=="true" or any(x.get("bounds")==n.get("bounds") and x.get("checked")=="true" for x in nodes)
    if not checked:
        raise RuntimeError("per-printer plaintext consent not verified ON")
    result["plaintext_consent_ui_verified"]=True
    r.event("lab","plaintext_consent_verified",printer=ident)
    adb("shell","wm","size","1280x800")
    adb("shell","wm","density","160")
    time.sleep(2);nodes,_=screenshot("plaintext-restored-viewport")
    return nodes

def verify_tls_pin_ui(nodes):
    if "TolbaLabIPP" not in visible(nodes) or "10.0.2.2" not in visible(nodes):
        raise RuntimeError("synthetic target not verified for certificate review")
    adb("shell","wm","size","1600x1200")
    adb("shell","wm","density","120")
    time.sleep(2);nodes,_=screenshot("tls-expanded-viewport")
    for i in range(14):
        if find(nodes,["Review and trust certificate"]) is not None:break
        if "No certificate seen yet" in visible(nodes):
            refresh=find(nodes,["Refresh status"])
            if refresh is not None:tap(refresh);time.sleep(2)
        for j in range(2):
            adb("shell","input","swipe","1370","1120","1370","650","160")
            time.sleep(.25)
        time.sleep(.6);nodes,_=screenshot("tls-review-scroll-"+str(i+1))
    else:raise RuntimeError("certificate review not offered in printer details")
    nodes,d=click_known(nodes,["Review and trust certificate"],"tls-review-dialog",2)
    desc=visible(nodes)
    # Only the exact certificate generated for this disposable receiver
    # may be approved. Compare a complete 32-byte SHA-256 from visible UI.
    matches=re.findall(r"(?i)(?:[0-9a-f]{2}[:\s-]?){32}",desc)
    hashes=[re.sub(r"[^0-9a-f]","",v.lower()) for v in matches]
    result["tls_dialog_ui"]=desc
    if "Trust this certificate?" not in desc or cert_sha not in hashes:
        raise RuntimeError("exact synthetic SHA-256 not confirmed in trust dialog")
    r.event("lab","tls_pin_verified_before_click",certificate_sha256=cert_sha)
    nodes,_=click_known(nodes,["Trust this certificate"],"tls-trust-clicked",5)
    result["tls_pin_confirmation_ui"]=visible(nodes)
    if "matches the fingerprint you trusted" not in visible(nodes) and "Certificate trusted" not in visible(nodes):
        raise RuntimeError("trusted TLS certificate status not confirmed after action")
    result["tls_pin_ui_verified"]=True
    adb("shell","wm","size","1280x800")
    adb("shell","wm","density","160")
    time.sleep(2);nodes,_=screenshot("tls-restored-viewport")
    return nodes

def choose_source(nodes):
    # The detail-screen Print route rendered an actual ChoiceChip Material
    # ancestor exception on Confirm. Test the normal shell Files route instead.
    for i in range(6):
        if any(x.get("package","") in ("com.google.android.documentsui","com.android.documentsui") for x in nodes):return nodes
        desc=visible(nodes)
        picker_labels=["Pick a file","Choose a file","اختر ملفًا","اختيار ملف"]
        choose=find(nodes,picker_labels)
        if choose is not None:
            if "TolbaLabIPP" not in desc:
                raise RuntimeError("synthetic target not visible on source screen")
            # Flutter merges the card and button. The actual CTA center is
            # 125 dp below the fully visible card top in the observed layout.
            # The prior center-of-card tap missed when Android's taskbar reduced
            # the visible viewport from 800 to 740 dp.
            b=list(map(int,re.findall(r"\d+",choose.get("bounds",""))))
            if len(b)!=4 or b[1]<145 or b[1]+125>=b[3]:
                adb("shell","input","swipe","1100","675","1100","360","450")
                time.sleep(.8);nodes,_=screenshot("pick-file-card-scroll")
                continue
            adb("shell","input","tap",str((b[0]+b[2])//2),str(b[1]+125))
            time.sleep(3);nodes,_=screenshot("open-file-picker")
            if any(x.get("package","") in ("com.google.android.documentsui","com.android.documentsui") for x in nodes):return nodes
            continue
        n=find(nodes,["Files","الملفات"])
        if n is None:break
        tap(n);time.sleep(2);nodes,_=screenshot("main-files-nav")
    raise RuntimeError("normal Files tab did not reach app file picker")

def click_picker(nodes,labels,stage,wait=2):
    return click_known(nodes,labels,stage,wait)[0]

def goto_same_source(nodes,tag):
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
def open_same_fixture(nodes,folder,tag):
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
            nodes=click_picker(nodes,["Download","Downloads"],tag+"-download-folder",1)
        else:
            nodes=click_picker(nodes,["Downloads","التنزيلات"],tag+"-downloads-root",1)
    nodes=click_picker(nodes,[folder],tag+"-exact-folder",1)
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

def print_same_file(nodes,slot,expected,expected_host=None,expected_receiver=None):
    tag="same-file-"+slot
    nodes=goto_same_source(nodes,tag)
    nodes,d=open_same_fixture(nodes,"TolbaFixture"+slot,tag)
    item={"slot":slot,"folder":"TolbaFixture"+slot,"input_sha256":expected,"selected":str(d.relative_to(out))}
    result["same_file_prints"].append(item)
    setup=False;pages=[]
    for _ in range(10):
        desc=visible(nodes)
        if "Step 3 of 5: Setup" in desc and "same.pdf" in desc and "TolbaLabIPP" in desc and "Pages: 1" in desc:
            setup=True;item["setup_ui"]=desc
        if "Step 4 of 5: Confirm" in desc or "Step 4: confirm printing" in desc or "Job summary" in desc:
            pages.append(desc);break
        if "Step 1 of 5: Source" in desc:
            # Previous capture verified that Flutter merges the entire selected
            # document card; its midpoint is NOT the Continue CTA. The button
            # center is 52dp above the fully visible card bottom (screens 31-41).
            card=find(nodes,["Continue to preview"])
            if card is None or "same.pdf" not in label(card):raise RuntimeError("selected same-name card not verified")
            b=list(map(int,re.findall(r"\d+",card.get("bounds",""))))
            if len(b)!=4:raise RuntimeError("selected card bounds missing")
            if b[3]-b[1]<200 or b[3]>720:
                adb("shell","input","swipe","1100","700","1100","365","400")
                time.sleep(.7);nodes,_=screenshot(tag+"-selected-card-scroll");continue
            adb("shell","input","tap",str((b[0]+b[2])//2),str(b[3]-52))
            time.sleep(3);nodes,_=screenshot(tag+"-selected-continue");continue
        for labels in [["Continue to preview","معاينة"],["Continue to print","المتابعة للطباعة"],["Use the printer defaults","Use printer defaults","Print with printer defaults"],["Confirm printing","تأكيد الطباعة"],["Print setup","إعداد الطباعة"],["Preview","معاينة"]]:
            n=find(nodes,labels)
            if n is not None and n.get("enabled")!="false":
                tap(n);time.sleep(3);nodes,_=screenshot(tag+"-print-nav");break
        else:raise RuntimeError("same-name normal print route missing")
    else:raise RuntimeError("same-name confirmation not reached")
    for k in range(12):
        pages.append(visible(nodes));b=find(nodes,["Start printing","بدء الطباعة"])
        if b is not None:
            bounds=list(map(int,re.findall(r"\d+",b.get("bounds",""))))
            if len(bounds)==4 and bounds[3]-bounds[1]>=35:break
        adb("shell","input","swipe","1100","700","1100","290","450")
        time.sleep(.9);nodes,_=screenshot(tag+"-confirm-scroll")
    else:raise RuntimeError("same-name Print button not visible")
    summary="\n".join(pages)
    item["confirm_ui"]=summary
    if not setup or "TolbaLabIPP" not in summary or b.get("enabled")=="false":
        raise RuntimeError("same-name file target not fully verified before Print")
    if expected_host and "Printer\nTolbaLabIPP\n"+expected_host not in summary:
        raise RuntimeError("same-name printer endpoint not visible on confirmation")
    item["expected_host"]=expected_host
    item["expected_receiver"]=expected_receiver
    start_event=r.event("lab","same_file_print_start",slot=slot,sha256=expected)
    tap(b);time.sleep(65)
    nodes,d=screenshot(tag+"-after-print")
    if "Allow TolbaPrint to send you notifications?" in visible(nodes):
        nodes,d=click_known(nodes,["Allow"],tag+"-notification-permission",10)
    item["final_ui"]=visible(nodes);item["after_evidence"]=str(d.relative_to(out))
    r.event("lab","same_file_print_end",slot=slot)
    ev=[json.loads(l) for l in (out/"receiver/events.jsonl").read_text().splitlines()]
    begin=max(x["seq"] for x in ev if x["event"]=="same_file_print_start" and x.get("slot")==slot)
    docs=[x for x in ev if x["seq"]>begin and x.get("event")=="document"]
    requests=[x for x in ev if x["seq"]>begin and x.get("event")=="request" and x.get("document_bytes",0)>0]
    item["documents"]=docs;item["wire_document_requests"]=requests
    if len(docs)!=1 or len(requests)!=1 or docs[0]["sha256"]!=expected or (expected_receiver and docs[0]["printer"]!=expected_receiver):
        result.update(app_acceptance="FAIL" if docs or requests else "BLOCKED",reason="Same-name selected fixture did not match exactly one received payload")
        raise RuntimeError("same-name actual document mismatch or absent payload")
    actual=(out/"receiver"/docs[0]["file"]).read_bytes()
    item["decoded_text"]=" ".join((x.extract_text() or "") for x in PdfReader(BytesIO(actual),strict=True).pages)
    item["exact_payload"]=hashlib.sha256(actual).hexdigest()==expected
    if not item["exact_payload"] or "SYNTHETIC DOC "+slot+" PAGE 1" not in item["decoded_text"]:
        result.update(app_acceptance="FAIL",reason="Incorrect same-name document bytes or decoded content")
        raise RuntimeError("wrong same-name PDF")
    if "Confirmed by printer" not in visible(nodes):
        raise RuntimeError("first/second synthetic job not at terminal state")
    n=find(nodes,["Dismiss"])
    if n is not None:
        tap(n);time.sleep(2);nodes,_=screenshot(tag+"-dismiss")
    return nodes

def save_second_twin(nodes):
    nodes=goto_manual(nodes)
    for labels,value,stage in [(["Friendly name","الاسم الودي"],"TolbaLabIPP","name"),(["IP or hostname","IP أو Hostname"],"127.0.0.1","host"),(["Protocol","البروتوكول"],"IPP","protocol"),(["Port","المنفذ"],"8631","port")]:
        nodes=enter_field(nodes,labels,value,"twin-B-"+stage)
    nodes,_=screenshot("twin-B-before-test")
    for labels,value in [(["Friendly name","الاسم الودي"],"TolbaLabIPP"),(["IP or hostname","IP أو Hostname"],"127.0.0.1"),(["Protocol","البروتوكول"],"IPP"),(["Port","المنفذ"],"8631")]:
        _,edit=edit_for_label(nodes,labels)
        if edit is None or edit.get("text","")!=value:raise RuntimeError("second endpoint field not verified")
    r.event("lab","twin_B_probe")
    nodes=scroll_form(nodes,["Test connection","اختبار الاتصال"],"twin-B-scroll-probe")
    nodes,_=click_known(nodes,["Test connection","اختبار الاتصال"],"twin-B-test",20)
    ev=[json.loads(l) for l in (out/"receiver/events.jsonl").read_text().splitlines()]
    begin=max(x["seq"] for x in ev if x["event"]=="twin_B_probe")
    if not any(x["seq"]>begin and x.get("printer")=="ipp-B" and x.get("op")==11 for x in ev):
        raise RuntimeError("second independent receiver did not receive attribute request")
    nodes=scroll_form(nodes,["Save printer","حفظ الطابعة"],"twin-B-scroll-save")
    nodes,_=click_known(nodes,["Save printer","حفظ الطابعة"],"twin-B-save",10)
    if "Address\n127.0.0.1" not in visible(nodes) or "TolbaLabIPP" not in visible(nodes):
        raise RuntimeError("second saved printer details not verified")
    return allow_plaintext_for_synthetic_printer(nodes,"127.0.0.1","ipp-B")

def choose_twin(nodes,host):
    # A duplicate-name warning contains the *other* address too. Require the
    # card's own standalone address line rather than a mere substring match.
    nodes,_=click_known(nodes,["Saved printers","الطابعات المحفوظة"],"twin-list",3)
    for j in range(12):
        cards=[n for n in nodes if label(n).splitlines()[:2]==["TolbaLabIPP",host] and n.get("clickable")=="true"]
        if len(cards)==1:
            c=cards[0]
            cb=list(map(int,re.findall(r"\d+",c.get("bounds",""))))
            buttons=[]
            for n in nodes:
                b=list(map(int,re.findall(r"\d+",n.get("bounds",""))))
                if label(n)=="Print" and len(b)==4 and len(cb)==4 and cb[0]<=b[0]<b[2]<=cb[2] and cb[1]<=b[1]<b[3]<=cb[3] and n.get("enabled")!="false":
                    buttons.append(n)
            result.setdefault("twin_selection_ui",[]).append({"host":host,"card":label(c),"bounds":c.get("bounds")})
            if len(buttons)==1:
                tap(buttons[0]);time.sleep(2);nodes,_=screenshot("twin-selected-print-source")
            else:
                # Card body chooses the printer and opens Details or Setup.
                # Navigation to Files uses the app's top-level tab.
                tap(c);time.sleep(3);nodes,_=screenshot("twin-selected-body")
            f=find(nodes,["Files"])
            if "Step 1 of 5: Source" not in visible(nodes) and f is not None:
                tap(f);time.sleep(2);nodes,_=screenshot("twin-selected-files")
            desc=visible(nodes)
            if "Printing to: TolbaLabIPP" not in desc or host not in desc:
                raise RuntimeError("selected same-name printer address not explicitly confirmed in source UI")
            return nodes
        # The prior list began with B above A; alternate bounded scroll.
        y1,y2=(700,300) if j<6 else (300,700)
        adb("shell","input","swipe","1100",str(y1),"1100",str(y2),"400")
        time.sleep(.8);nodes,_=screenshot("twin-list-scroll")
    raise RuntimeError("exact same-name printer card not found")

def configure_mixed_preview(nodes):
    # When Flutter merges the selected-file card, click the verified bottom CTA.
    if "Step 1 of 5: Source" in visible(nodes):
        card=find(nodes,["Continue to preview"])
        if card is None or "TolbaLab-mixed.pdf" not in label(card):raise RuntimeError("mixed source card not verified")
        b=list(map(int,re.findall(r"\d+",card.get("bounds",""))))
        if len(b)!=4 or b[3]-b[1]<180 or b[3]>740:
            raise RuntimeError("mixed selected document card not fully visible")
        adb("shell","input","tap",str((b[0]+b[2])//2),str(b[3]-52))
        time.sleep(3);nodes,_=screenshot("mixed-preview-open")
    if "Step 2 of 5: Preview" not in visible(nodes) and "Document preview" not in visible(nodes):
        raise RuntimeError("mixed document preview not verified")
    # The observed 1280x800 Preview has fixed bottom CTAs across y610-730;
    # y700 is on the overlay, so swiping there never moved the page. Expand
    # the disposable emulator as for the validated consent UI. Scroll from
    # a non-image left gutter above the fixed CTAs, not the zoomable PDF.
    adb("shell","wm","size","1600x1200")
    adb("shell","wm","density","120")
    time.sleep(3);nodes,_=screenshot("mixed-preview-expanded")
    # UIAutomator exposes the visual Range field as a single EditText
    # named by its current value ("All"), containing the Apply button.
    def range_edit(ns):
        apply=find(ns,["Apply"])
        if apply is None:return None
        a=list(map(int,re.findall(r"\d+",apply.get("bounds",""))))
        candidates=[]
        for n in ns:
            b=list(map(int,re.findall(r"\d+",n.get("bounds",""))))
            if n.get("class","").endswith("EditText") and len(b)==len(a)==4 and b[0]<=a[0]<a[2]<=b[2] and b[1]<=a[1]<a[3]<=b[3]:candidates.append(n)
        return candidates[0] if len(candidates)==1 else None
    for i in range(5):
        edit=range_edit(nodes)
        # Accessibility includes elements behind the fixed CTA overlay.
        # Require the whole actual range card above y1000 first.
        b=list(map(int,re.findall(r"\d+",edit.get("bounds","")))) if edit is not None else []
        if len(b)==4 and b[1]>=110 and b[3]<=1000 and edit.get("text")=="All":break
        adb("shell","input","swipe","272","950","272","320","450")
        time.sleep(.7);nodes,_=screenshot("mixed-range-search")
    else:raise RuntimeError("range EditText with Apply button absent from actual expanded Preview")
    # Visual field is inset within the merged card; tap near the value
    # seen in the screenshot, avoiding its Apply button and overlay.
    adb("shell","input","tap",str(b[0]+50),str((b[1]+b[3])//2-2))
    time.sleep(1.1);nodes,_=screenshot("mixed-range-focus")
    focused=[n for n in nodes if n.get("class","").endswith("EditText") and n.get("focused")=="true"]
    if len(focused)!=1 or focused[0].get("text")!="All":raise RuntimeError("exact range input not focused")
    adb("shell","input","keyevent","KEYCODE_MOVE_END")
    # Earlier one-shell sequence left a leading A. Clear with individually
    # timed key events and verify final value before Apply.
    for _ in range(8):
        adb("shell","input","keyevent","KEYCODE_DEL");time.sleep(.12)
    adb("shell","input","text","2,5,7")
    hide_ime();time.sleep(1);nodes,_=screenshot("mixed-range-value")
    if range_edit(nodes) is None or range_edit(nodes).get("text")!="2,5,7":raise RuntimeError("range entry not verified")
    nodes,d=click_known(nodes,["Apply"],"mixed-range-apply",3)
    result["mixed_range_ui"]=visible(nodes)
    result["mixed_range_image"]=str(d.relative_to(out))
    if range_edit(nodes) is None or range_edit(nodes).get("text")!="2,5,7":raise RuntimeError("range value not retained after Apply")
    # The selected count chips are drawn but absent from accessibility XML.
    # Preserve the screenshot for independent visual selection validation;
    # strictly require range in final confirmation before any Print.
    adb("shell","wm","size","1280x800")
    adb("shell","wm","density","160")
    time.sleep(2);nodes,_=screenshot("mixed-preview-restored")
    # Use normal top-level Setup route, which retains the current selection.
    n=find(nodes,["Print setup"])
    if n is None:raise RuntimeError("Print setup not visible")
    tap(n);time.sleep(3);nodes,_=screenshot("mixed-setup-open")
    if "Step 3 of 5: Setup" not in visible(nodes) and "Ready to print" not in visible(nodes):
        raise RuntimeError("actual Setup not established")
    nodes,_=click_known(nodes,["More copies"],"mixed-two-copies",2)
    result["mixed_copies_ui"]=visible(nodes)
    # In the actual simplified Setup view, More copies changed the
    # merged document heading from 1, ... to 2, ...; its two-sided
    # summary was already present. Do not override a verified duplex
    # default, and require final confirmation + wire side attributes.
    desc=visible(nodes)
    if "2, TolbaLab-mixed.pdf" not in desc:raise RuntimeError("two copies not verified in Setup heading")
    if "two-sided" not in desc.lower():raise RuntimeError("duplex not verified in actual Setup summary")
    result["mixed_duplex_ui"]=desc
    # Scroll up if necessary; confirm action may be fixed or below the form.
    for i in range(12):
        n=find(nodes,["Confirm printing"])
        if n is not None and n.get("enabled")!="false":
            tap(n);time.sleep(3);nodes,_=screenshot("mixed-confirm-nav");return nodes
        adb("shell","input","swipe","1100","700" if i<6 else "300","1100","300" if i<6 else "700","350")
        time.sleep(.7);nodes,_=screenshot("mixed-confirm-search")
    raise RuntimeError("Confirm printing missing after settings")

try:
    fixture=pathlib.Path(__file__).resolve().parents[1]/"fixtures"/"A"/"same.pdf"
    name="TolbaLab-A.pdf"
    if args.lifecycle=="mixed-pages":
        fixture=fixture.parents[1]/"mixed-seven.pdf"
        name="TolbaLab-mixed.pdf"
    if args.negative_input:
        fixture=fixture.parents[1]/(args.negative_input+".pdf")
        name="TolbaLab-"+args.negative_input+".pdf"
        result["negative_input"]=args.negative_input
        result["scope"]="Preflight with verified saved IPP target, plus RAW/LPD listeners after manual save; observe all document and RAW bytes. No print claim."
    if two_endpoints:
        if adb("reverse","tcp:8631","tcp:8631").returncode:raise RuntimeError("second isolated endpoint reverse failed")
        (out/"reverse-list.txt").write_bytes(adb("reverse","--list").stdout)
        result["twin_endpoints"]=[{"name":"TolbaLabIPP","host":"10.0.2.2","port":631,"uuid":p.uuid},{"name":"TolbaLabIPP","host":"127.0.0.1","port":8631,"uuid":p2.uuid}]
    if not fixture.is_file():raise RuntimeError("synthetic input fixture missing")
    if adb("push",str(fixture),"/sdcard/Download/"+name).returncode:raise RuntimeError("ADB push fixture failed")
    result["input_sha256"]=hashlib.sha256(fixture.read_bytes()).hexdigest()
    nodes,_=screenshot("start")
    # Some launches remain on the Android splash beyond the initial retries.
    # Wait for real app accessibility, preserving each capture; no blind tap.
    for i in range(6):
        if nodes and any(n.get("package")=="com.mtolba.printerhubpro" for n in nodes):break
        time.sleep(10);nodes,_=screenshot("startup-wait-"+str(i+1))
    else:raise RuntimeError("application UI did not become accessible after bounded launch wait")
    storage_snapshot("before-selection")
    if args.raw_unknown:
        import os,ipaddress
        if os.environ.get("GITHUB_ACTIONS")!="true" or args.serial!="emulator-5554":raise RuntimeError("RAW negative restricted to isolated runner")
        addresses=adb("shell","ip","-4","addr","show").stdout.decode(errors="replace")
        (out/"emulator-ipv4.txt").write_text(addresses)
        ips=re.findall(r"inet (\d+\.\d+\.\d+\.\d+)/\d+",addresses)
        if not ips or any(not ipaddress.ip_address(v).is_loopback and ipaddress.ip_address(v) not in ipaddress.ip_network("10.0.2.0/24") for v in ips):raise RuntimeError("not isolated emulator")
        result["network_trust_ui_user_confirmed"]=False
    else:nodes=confirm_isolated_network(nodes)
    nodes=goto_manual(nodes)
    for labels,value,stage in [(["Friendly name","الاسم الودي"],"TolbaLabIPP","name"),(["IP or hostname","IP أو Hostname"],"10.0.2.2","host"),(["Protocol","البروتوكول"],transport.upper(),"protocol"),(["Port","المنفذ"],str(port),"port")]:
        nodes=enter_field(nodes,labels,value,stage)
    nodes,_=screenshot("before-test")
    if args.lpd_queue:
        result["manual_queue_ui"]=visible(nodes)
        # Enter only a queue field actually offered by the product.
        _,queue_edit=edit_for_label(nodes,["LPD queue","Queue name","اسم قائمة الانتظار"])
        if queue_edit is not None:
            nodes=enter_field(nodes,["LPD queue","Queue name","اسم قائمة الانتظار"],args.lpd_queue,"lpd-queue")
            result["queue_entered_via_ui"]=True
    for labels,value in [(["Friendly name","الاسم الودي"],"TolbaLabIPP"),(["IP or hostname","IP أو Hostname"],"10.0.2.2"),(["Protocol","البروتوكول"],transport.upper()),(["Port","المنفذ"],str(port))]:
        _,edit=edit_for_label(nodes,labels)
        if edit is None or edit.get("text","")!=value:raise RuntimeError("manual target value not verified")
    nodes=scroll_form(nodes,["Test connection","اختبار الاتصال"],"scroll-to-probe")
    nodes,_=click_known(nodes,["Test connection","اختبار الاتصال"],"test-synthetic-ipp",20)
    ep=out/"receiver/events.jsonl"
    events=[json.loads(l) for l in ep.read_text().splitlines()]
    attributes=[x for x in events if x.get("protocol")==transport and x.get("event")=="request" and x.get("op")==11]
    if args.raw_unknown and not any(x.get("protocol")=="raw" and x.get("event")=="connect" for x in events):raise RuntimeError("synthetic RAW listener not reached")
    if not attributes and not args.tls_mode and not args.lpd_queue and not args.raw_unknown:
        raise RuntimeError("receiver did not record Get-Printer-Attributes from app; target not verified")
    preprint_docs=[x for x in events if x.get("event")=="document"]
    result["preprint_ipp_attribute_requests"]=len(attributes)
    result["preprint_document_count"]=len(preprint_docs)
    if args.raw_unknown:
        result["preprint_raw_streams"]=preprint_docs
        # RAW recorder stores every nonempty stream including HTTP/LPD/PJL
        # probes. Do not call those document content. Abort only if exact
        # synthetic payload/hash or PDF signature appeared during probe.
        preprint_docs=[x for x in preprint_docs if x.get("sha256")==result["input_sha256"] or b"%PDF-" in (out/"receiver"/x["file"]).read_bytes()]
    if preprint_docs:
        result.update(app_acceptance="FAIL",reason="Document sent during discovery before print")
        raise RuntimeError("unexpected document before explicit print")
    nodes=scroll_form(nodes,["Save printer","حفظ الطابعة"],"scroll-to-save")
    nodes,_=click_known(nodes,["Save printer","حفظ الطابعة"],"save-synthetic-device",10)
    if "TolbaLabIPP" not in visible(nodes) or "10.0.2.2" not in visible(nodes):
        raise RuntimeError("saved printer identity not verified after Save")
    result["save_device_ui_verified"]=True
    if args.state_sweep:
        result["state_sweep"]=[]
        # On one saved synthetic printer, change only independently advertised
        # state and reasons; capture actual UI on every verified refresh.
        for state in ("ready","busy","paper-out","jam","toner-low","ready"):
            with p.lock:p.state=state
            start_event=r.event("lab","synthetic_state_set",state=state)
            n=find(nodes,["Refresh"])
            if n is not None and n.get("enabled")!="false":
                tap(n)
            # Auto-refresh is advertised every 30s. Wait long enough for
            # fresh attribute response; no product state injection.
            time.sleep(38)
            nodes,d=screenshot("state-"+state)
            ev=[json.loads(l) for l in ep.read_text().splitlines()]
            selected=[x for x in ev if x["seq"]>start_event["seq"] and x.get("event")=="printer_state_advertised" and x.get("state")==state]
            result["state_sweep"].append(dict(expected=state,wire=selected,ui=visible(nodes),screen=str(d.relative_to(out))))
        result.update(app_acceptance="REVIEW_REQUIRED",reason="Compare each actual refreshed UI against independently advertised IPP state/reasons and check zero job content; no Print.")
        raise SystemExit(0)
    if args.tls_mode:
        # Enable downgrade canary only after target was selected and saved.
        # Use a different UUID and no compatible format: it cannot be confused
        # with the chosen TLS printer or accept a synthetic document.
        canary=Printer("TolbaLabDowngradeCanary","downgrade-canary",r,["application/x-lab-unsupported"],"lp","none","ready","disabled")
        servers.update(start(canary,"127.0.0.1",{"ipp":631}))
    if args.snmp_mode:
        # Independent state/diagnostic observation: no Print. Compare the
        # renderer and wire responses with the controlled SNMP mode.
        result["snmp_mode"]=args.snmp_mode
        adb("shell","wm","size","1280x1100")
        time.sleep(2);nodes,_=screenshot("diagnostic-expanded-viewport")
        for tab in ("Supplies","Diagnostics"):
            matches=[x for x in nodes if label(x).split("\n",1)[0]==tab and "Tab " in label(x)]
            if len(matches)!=1:raise RuntimeError("exact printer detail tab not verified: "+tab)
            tap(matches[0]);time.sleep(5);nodes,d=screenshot("diagnostic-"+tab.lower())
            result[tab.lower()+"_ui"]=visible(nodes)
            for j in range(3):
                adb("shell","input","swipe","1050","1000","1050","710","400")
                time.sleep(.8);nodes,d=screenshot("diagnostic-"+tab.lower()+"-scroll-"+str(j+1))
                result[tab.lower()+"_ui"]+="\n"+visible(nodes)
        time.sleep(10)
        ev=[json.loads(l) for l in ep.read_text().splitlines()]
        result["snmp_requests"]=[x for x in ev if x["protocol"]=="snmp" and x["event"]=="request"]
        result["snmp_responses"]=[x for x in ev if x["protocol"]=="snmp" and x["event"]=="response"]
        result["documents"]=sum(x["event"]=="document" for x in ev)
        if args.snmp_mode!="v3-required":
            result.update(app_acceptance="REVIEW_REQUIRED",reason="Inspect actual SNMP requests/responses and UI source truth; no final print invoked")
            raise SystemExit(0)
        # v3-only fixture deliberately ignores v1/v2 and does not simulate
        # authenticated USM. Check normal IPP printing still possible.
        overview=next((x for x in nodes if label(x).split("\n",1)[0]=="Overview" and "Tab " in label(x)),None)
        if overview is None:raise RuntimeError("Overview tab not visible after SNMP diagnostics")
        tap(overview);time.sleep(2)
        adb("shell","wm","size","1280x800");adb("shell","wm","density","160")
        time.sleep(2);nodes,_=screenshot("v3-overview-restored")
    if args.negative_input:
        servers.update(start(p,"127.0.0.1",{"raw":9100,"lpd":515}))
        r.event("lab","negative_preflight_begin",name=name)
        result["preflight_watch_ports"]=[631,9100,515]
    elif args.tls_mode=="trusted":
        nodes=verify_tls_pin_ui(nodes)
    elif args.raw_unknown:
        result["raw_saved_ui"]=visible(nodes)
        r.event("lab","raw_after_save_before_print",policy="no network or cleartext consent; no supported format advertised")
    elif args.lpd_queue:
        # Preserve the actual visible policy. LPD might not offer the IPP
        # switch at all; never inject consent or tick an unrelated setting.
        result["lpd_saved_ui"]=visible(nodes)
    elif not args.tls_mode:
        nodes=allow_plaintext_for_synthetic_printer(nodes)
    result["route"]="main-files-tab"
    if alternative:
        result["twin_A_consent_ui_verified"]=result.get("plaintext_consent_ui_verified")
        nodes=save_second_twin(nodes)
        result["twin_B_consent_ui_verified"]=result.get("plaintext_consent_ui_verified")
        result["alternative_formats"]={"A":p.formats,"B":p2.formats}
        nodes=choose_twin(nodes,"10.0.2.2")
        # Select primary while ready, then independently change its advertised
        # state before final confirmation. No content sent and no alt approved.
        with p.lock:p.state="jam"
        r.event("lab","alternative_primary_jam",primary="ipp-A",candidate="ipp-B",candidate_formats=p2.formats)
        result["alternative_scope"]="two distinct emulator addresses, same display name, A PDF then jam; B ready PDF or PCL only. Explicit alternative selection/partial job replay not exercised."
    if args.lifecycle in ("same-file-print","twin-route"):
        if args.lifecycle=="twin-route":
            result["twin_A_consent_ui_verified"]=result.get("plaintext_consent_ui_verified")
            nodes=save_second_twin(nodes)
            result["twin_B_consent_ui_verified"]=result.get("plaintext_consent_ui_verified")
        result["same_file_prints"]=[]
        hashes={}
        for slot in ("A","B"):
            f=fixture.parents[1]/slot/"same.pdf"
            folder="/sdcard/Download/TolbaFixture"+slot
            if adb("shell","mkdir","-p",folder).returncode or adb("push",str(f),folder+"/same.pdf").returncode:
                raise RuntimeError("could not push isolated same-name file")
            hashes[slot]=hashlib.sha256(f.read_bytes()).hexdigest()
        if hashes["A"]==hashes["B"]:raise RuntimeError("same-name inputs must have different hashes")
        result["same_file_input_hashes"]=hashes
        for slot in ("A","B"):
            if args.lifecycle=="twin-route":
                host="10.0.2.2" if slot=="A" else "127.0.0.1"
                nodes=choose_twin(nodes,host)
                nodes=print_same_file(nodes,slot,hashes[slot],host,"ipp-"+slot)
            else:nodes=print_same_file(nodes,slot,hashes[slot])
        result.update(app_acceptance="REVIEW_REQUIRED",reason="Two distinct same-name files each submitted exactly once and independently decoded on same app/receiver session")
        raise SystemExit(0)
    # The app's regular file picker must select only the pushed synthetic file.
    nodes=choose_source(nodes)
    for i in range(7):
        n=find(nodes,[name])
        if n is None:
            matches=[x for x in nodes if any(v.startswith(name+",") or v.startswith(name+"\n") for v in (x.get("text",""),x.get("content-desc","")))]
            if len(matches)==1: n=matches[0]
        if n is not None:
            tap(n);time.sleep(1 if args.negative_input else 5);nodes,_=screenshot("file-selected");break
        root=find(nodes,["Downloads","التنزيلات"])
        if root is None:root=find(nodes,["Show roots","Open from","إظهار الجذور"])
        if root is None:
            # Native DocumentsUI's navigation drawer button can have a localized
            # description, and its stable resource-id is available via XML.
            roots=[x for x in nodes if x.get("resource-id","").endswith(":id/toolbar") or x.get("resource-id","").endswith(":id/drawer_button")]
            if len(roots)==1 and roots[0].get("clickable")=="true":root=roots[0]
        if root is None:raise RuntimeError("synthetic file not visible in system picker")
        tap(root);time.sleep(1.3);nodes,_=screenshot("picker-nav")
    else:raise RuntimeError("synthetic file not selected")
    if args.negative_input:
        descriptions=[visible(nodes)]
        for j in range(3):
            time.sleep(2);nodes,_=screenshot("negative-preflight-observation-"+str(j+1))
            descriptions.append(visible(nodes))
        desc="\n".join(descriptions)
        (out/"negative-preflight-ui.txt").write_text(desc)
        time.sleep(10)
        ev=[json.loads(l) for l in ep.read_text().splitlines()]
        begin=max(x["seq"] for x in ev if x["event"]=="negative_preflight_begin")
        after=[x for x in ev if x["seq"]>begin]
        result["document_events_after_selection"]=[x for x in after if x["event"]=="document"]
        result["raw_bytes_after_selection"]=sum(x.get("bytes",0) for x in after if x["protocol"]=="raw" and x["event"]=="receive")
        result["actual_ipp_payload_bytes_after_selection"]=sum(x.get("document_bytes",0) for x in after if x["protocol"]=="ipp" and x["event"]=="request")
        result["file_selection_evidence"]="file-selected and bounded observation screenshots"
        result["actual_ui_error_text"]=desc
        if result["document_events_after_selection"] or result["actual_ipp_payload_bytes_after_selection"]:
            result.update(app_acceptance="FAIL",reason="Actual document payload observed during preflight before Print")
        elif result["raw_bytes_after_selection"]:
            result.update(app_acceptance="REVIEW_REQUIRED",reason="RAW bytes observed; inspect type and UI, do not confuse probe with document")
        else:
            result.update(app_acceptance="REVIEW_REQUIRED",reason="No document payload during attempted invalid file selection; review actual error and ability to proceed. No final print invoked.")
        raise SystemExit(0)
    if args.lifecycle=="mixed-pages":nodes=configure_mixed_preview(nodes)
    # Use regular preview/setup/confirm UI only. Never invoke internal bridge or print intent directly.
    # Setup and Confirm have substantial content above the final action. Capture the
    # actual verified file/printer in Setup, and confirm the same job before pressing.
    setup_verified=False
    confirm_pages=[]
    confirmed_screen=False
    for i in range(10):
        desc=visible(nodes)
        if "Step 3 of 5: Setup" in desc and name in desc and "TolbaLabIPP" in desc and "Pages: 1" in desc:
            setup_verified=True
            (out/"verified-setup-ui.txt").write_text(desc)
            result["setup_file_printer_pages_verified"]=True
        if "Step 4 of 5: Confirm" in desc or "Step 4: confirm printing" in desc or "Job summary" in desc:
            confirmed_screen=True
            confirm_pages.append(desc)
            break
        for labels in [["Continue to preview","المتابعة إلى المعاينة"],["Continue to print","المتابعة للطباعة"],["Use the printer defaults","Use printer defaults","Print with printer defaults"],["Confirm printing","تأكيد الطباعة"],["Print setup","إعداد الطباعة"],["Preview","معاينة"]]:
            n=find(nodes,labels)
            if n is not None and n.get("enabled")!="false":
                tap(n);time.sleep(3);nodes,_=screenshot("print-nav");break
        else:raise RuntimeError("print confirmation not reachable through observed controls")
    if not confirmed_screen:raise RuntimeError("print confirmation navigation exceeded bound")
    # Captured actual confirm screenshot shows a scrollable document plan with
    # final button below fold. Scroll only once confirm page is verified.
    for k in range(10):
        desc=visible(nodes)
        confirm_pages.append(desc)
        start_print=find(nodes,["Start printing","بدء الطباعة"])
        if start_print is not None:
            bounds=list(map(int,re.findall(r"\d+",start_print.get("bounds",""))))
            if len(bounds)==4 and bounds[3]-bounds[1]>=35:break
        adb("shell","input","swipe","1100","700","1100","290","450")
        time.sleep(0.9);nodes,_=screenshot("confirm-scroll-"+str(k+1))
    else:raise RuntimeError("confirm page observed but Start printing not visible after bounded scroll")
    summary="\n".join(confirm_pages)
    if alternative:
        result["alternative_confirm_ui"]=summary
        result["alternative_start_enabled"]=start_print.get("enabled")
        result["alternative_primary_confirmed"]="Printer\nTolbaLabIPP\n10.0.2.2" in summary
        # Do not choose an alternative or press Print. Allow refresh and
        # collect the current visible confirmation, receiver capability events.
        time.sleep(15);nodes,d=screenshot("alternative-confirm-observe")
        result["alternative_after_ui"]=visible(nodes)
        result.update(app_acceptance="REVIEW_REQUIRED",reason="Inspect alternative offer, compatible vs unsupported candidate, actual jam state and zero content before user selection. Not D05 full recovery.")
        raise SystemExit(0)
    if args.lifecycle in ("undo-cancel","process-death","network-doze"):
        choice=find(nodes,["Sends in 10s"])
        if choice is None:
            for k in range(3):
                adb("shell","input","swipe","1100","350","1100","670","350")
                time.sleep(.5);nodes,_=screenshot("undo-window-search")
                choice=find(nodes,["Sends in 10s"])
                if choice is not None:break
        if choice is None:raise RuntimeError("10-second Undo window not offered")
        nodes,_=click_known(nodes,["Sends in 10s"],"undo-window-selected",1)
        choice=find(nodes,["Sends in 10s"])
        result["undo_selection_ui"]=visible(nodes)
        result["undo_selection_state"]=dict(choice.attrib) if choice is not None else None
        if choice is None or not (choice.get("selected")=="true" or choice.get("checked")=="true"):
            raise RuntimeError("10-second Undo window selection not confirmed")
        start_print=find(nodes,["Start printing","بدء الطباعة"])
        if start_print is None:
            adb("shell","input","swipe","1100","700","1100","300","350")
            time.sleep(.5);nodes,_=screenshot("undo-confirm-visible")
            start_print=find(nodes,["Start printing","بدء الطباعة"])
        if start_print is None:raise RuntimeError("Start printing not visible after Undo selection")
    if start_print.get("enabled")=="false":
        result["disabled_print_ui"]=summary
        (out/"confirmed-ui.txt").write_text(summary)
        raise RuntimeError("verified print button disabled")
    # Require exact file and target evidence on the same continuous Setup/Confirm
    # flow, with the printer also identified in the captured Confirm viewport.
    if "TolbaLabIPP" not in summary or (name not in summary and not setup_verified and args.lifecycle!="mixed-pages"):
        raise RuntimeError("confirmation and prior setup do not establish exact synthetic file and printer")
    if args.lifecycle=="mixed-pages":
        result["mixed_confirm_ui"]=summary
        # Require explicit settings in the confirmation, not inferred from taps.
        if name not in summary or not re.search(r"Copies[:\s]+2(?:\D|$)",summary) or not re.search(r"two-sided|(?:Duplex printing|Duplex)[:\s]+(?:Yes|Long edge|Long-edge|two-sided-long-edge|Flip on long edge|نعم|طويل)",summary,re.I):
            raise RuntimeError("mixed confirmation did not establish copies=2 and duplex")
        if not re.search(r"2\s*,\s*5\s*,\s*7",summary):
            raise RuntimeError("mixed confirmation did not establish selected pages")
    result["confirm_printer_verified"]=True
    (out/"confirmed-ui.txt").write_text(summary)
    storage_snapshot("before-print")
    r.event("lab","print_start",action="one explicit Print, synthetic fixture and verified synthetic printer")
    if args.lifecycle=="double-tap":
        b=list(map(int,re.findall(r"\d+",start_print.get("bounds",""))))
        x,y=(b[0]+b[2])//2,(b[1]+b[3])//2
        # Two deliberate rapid taps on the same verified synthetic Print
        # button, in one shell invocation, as a double-click gesture.
        adb("shell","sh","-c",f"'input tap {x} {y}; input tap {x} {y}'")
        result["double_tap_invoked"]=True
    else:tap(start_print)
    if args.lifecycle in ("undo-cancel","process-death","network-doze"):
        # 10-second window: capture immediately and only tap an actual
        # user-facing Undo/Cancel control before the scheduled send.
        nodes,d=screenshot("undo-after-print")
        if "Allow TolbaPrint to send you notifications?" in visible(nodes):
            nodes,d=click_known(nodes,["Allow"],"undo-notification-permission",0)
        cancel=find(nodes,["Undo","تراجع"])
        held=cancel is not None and cancel.get("enabled")!="false" and ("This job can still be undone" in visible(nodes) or "يمكنك التراجع" in visible(nodes))
        result["pending_undo_ui"]=visible(nodes)
        if args.lifecycle=="process-death" and held:
            # Kill the observed process, not force-stop, using its own debug
            # UID. This is a disposable emulator with only synthetic data.
            old=adb("shell","pidof","com.mtolba.printerhubpro").stdout.decode().strip().split()
            if len(old)!=1 or not old[0].isdigit():raise RuntimeError("unique live process not verified")
            r.event("lab","pending_process_death",pid=int(old[0]))
            killed=adb("shell","run-as","com.mtolba.printerhubpro","kill","-9",old[0])
            if killed.returncode:raise RuntimeError("app process termination not permitted")
            time.sleep(2)
            now=adb("shell","pidof","com.mtolba.printerhubpro").stdout.decode().strip().split()
            result["death_verified"]=old[0] not in now
            result["old_pid"]=old[0]
            result["pid_after_kill"]=now
            if not result["death_verified"]:raise RuntimeError("old process did not terminate")
            time.sleep(12)
            adb("shell","monkey","-p","com.mtolba.printerhubpro","-c","android.intent.category.LAUNCHER","1")
            time.sleep(35)
            nodes,d=screenshot("reopened-after-death")
            result["reopen_ui"]=visible(nodes)
            job=find(nodes,["Jobs"])
            if job is not None:
                tap(job);time.sleep(2);nodes,d=screenshot("jobs-after-reopen")
                result["jobs_after_reopen_ui"]=visible(nodes)
            time.sleep(30)
        elif args.lifecycle=="network-doze" and held:
            # Preserve the pre-event network configuration, then change Wi-Fi
            # only on the CI emulator while the synthetic job is pending.
            before=adb("shell","cmd","wifi","status").stdout.decode(errors="replace")
            (out/"network-before.txt").write_text(before)
            r.event("lab","wifi_disable_while_pending")
            if adb("shell","svc","wifi","disable").returncode:raise RuntimeError("Wi-Fi disable failed")
            adb("shell","svc","data","enable")
            time.sleep(4)
            (out/"network-during.txt").write_text(adb("shell","cmd","wifi","status").stdout.decode(errors="replace")+"\n"+adb("shell","dumpsys","connectivity").stdout.decode(errors="replace"))
            r.event("lab","doze_force")
            adb("shell","input","keyevent","KEYCODE_HOME")
            idle=adb("shell","dumpsys","deviceidle","force-idle")
            (out/"deviceidle-force.txt").write_bytes(idle.stdout+idle.stderr)
            time.sleep(45)
            (out/"deviceidle-during.txt").write_bytes(adb("shell","dumpsys","deviceidle","get","deep").stdout)
            r.event("lab","wifi_restore")
            adb("shell","dumpsys","deviceidle","unforce")
            adb("shell","svc","wifi","enable")
            time.sleep(20)
            (out/"network-after.txt").write_text(adb("shell","cmd","wifi","status").stdout.decode(errors="replace")+"\n"+adb("shell","dumpsys","connectivity").stdout.decode(errors="replace"))
            adb("shell","monkey","-p","com.mtolba.printerhubpro","-c","android.intent.category.LAUNCHER","1")
            time.sleep(25)
            nodes,d=screenshot("reopened-after-network")
            result["network_resume_ui"]=visible(nodes)
            job=find(nodes,["Jobs"])
            if job is not None:
                tap(job);time.sleep(2);nodes,d=screenshot("jobs-after-network")
                result["jobs_after_network_ui"]=visible(nodes)
            time.sleep(30)
        elif args.lifecycle=="undo-cancel" and held:
            r.event("lab","undo_click",label=label(cancel))
            tap(cancel);result["undo_clicked"]=True
            nodes,d=screenshot("undo-clicked")
            result["undo_after_ui"]=visible(nodes)
            time.sleep(30)
        else:
            result["undo_clicked"]=False
            if args.lifecycle!="undo-cancel":raise RuntimeError("pending Undo window not observed; no event injected")
            time.sleep(30)
    else:time.sleep(85 if args.lifecycle in ("terminal-cleanup","reprint-cache") else 45 if args.fault=="none" else 110)
    nodes,d=screenshot("after-print")
    if args.lpd_queue:
        result["lpd_post_print_ui"]=visible(nodes)
        # If a queue prompt appears here, enter only the verified synthetic
        # queue. Do not ignore a preflight or trust refusal.
        _,qe=edit_for_label(nodes,["LPD queue","Queue name","اسم قائمة الانتظار"])
        if qe is not None:
            nodes=enter_field(nodes,["LPD queue","Queue name","اسم قائمة الانتظار"],args.lpd_queue,"lpd-queue-prompt")
            result["queue_entered_via_ui"]=True
            # Require a specifically labelled submission action, not a generic
            # OK on an unknown alert.
            submit=find(nodes,["Print","Start printing","Continue printing"])
            if submit is not None and submit.get("enabled")!="false":
                tap(submit);time.sleep(45);nodes,d=screenshot("lpd-after-queue-print")
    if "Allow TolbaPrint to send you notifications?" in visible(nodes):
        nodes,d=click_known(nodes,["Allow"],"notification-permission-allowed",10)
    r.event("lab","print_end",action="observation done")
    storage_snapshot("after-observation")
    if args.lifecycle=="reprint-cache":
        result["first_terminal_ui"]=visible(nodes)
        if "Confirmed by printer" not in visible(nodes):raise RuntimeError("first synthetic job not terminal; no cache deletion")
        # Delete ONLY disposable app cache files, leaving private files,
        # durable copies, and the pushed original intact. Record both.
        storage_snapshot("before-cache-deletion")
        if adb("shell","run-as","com.mtolba.printerhubpro","sh","-c","'find cache -type f -delete'").returncode:raise RuntimeError("synthetic cache deletion failed")
        storage_snapshot("after-cache-deletion")
        src=adb("shell","sha256sum","/sdcard/Download/TolbaLab-A.pdf").stdout.decode(errors="replace")
        if result["input_sha256"] not in src:raise RuntimeError("original fixture not preserved")
        dismiss=find(nodes,["Dismiss"])
        if dismiss is not None:tap(dismiss);time.sleep(2);nodes,_=screenshot("reprint-dismiss")
        hist=find(nodes,["Jobs"])
        if hist is None:raise RuntimeError("Jobs nav absent")
        tap(hist);time.sleep(2);nodes,_=screenshot("reprint-history")
        desc=visible(nodes);result["reprint_history_ui"]=desc
        choices=[n for n in nodes if label(n)=="Print again" and n.get("enabled")!="false" and n.get("clickable")=="true"]
        if len(choices)!=1 or "TolbaLabIPP" not in desc:raise RuntimeError("exact single synthetic Print again row absent")
        r.event("lab","reprint_click",original_sha256=result["input_sha256"])
        tap(choices[0]);time.sleep(3);nodes,_=screenshot("reprint-clicked")
        result["reprint_after_click_ui"]=visible(nodes)
        # Exact observed duplicate-risk dialog for deliberately requested
        # second synthetic copy. Explicitly continue only that dialog.
        if "This may print a duplicate" in visible(nodes) and "This job may already have printed" in visible(nodes):
            choices=[n for n in nodes if label(n)=="Print again" and n.get("enabled")!="false" and n.get("clickable")=="true"]
            if len(choices)!=1:raise RuntimeError("duplicate-risk confirm not unique")
            r.event("lab","reprint_duplicate_risk_confirmed",scope="deliberate second independent synthetic job")
            tap(choices[0]);time.sleep(3);nodes,_=screenshot("reprint-duplicate-confirmed")
        # Print again may open a new confirmation rather than dispatch.
        # If the exact file and saved target are clear, run normal confirm;
        # otherwise capture prompt/absence, do not guess or choose new file.
        rp=[]
        for j in range(10):
            desc=visible(nodes);rp.append(desc)
            if "Step 4 of 5: Confirm" not in desc and "Job summary" not in desc:break
            b=find(nodes,["Start printing"])
            if b is not None and b.get("enabled")!="false":
                bounds=list(map(int,re.findall(r"\d+",b.get("bounds",""))))
                if len(bounds)==4 and bounds[3]-bounds[1]>=35 and "TolbaLabIPP" in "\n".join(rp) and "TolbaLab-A.pdf" in "\n".join(rp):
                    r.event("lab","reprint_confirm");tap(b);break
            adb("shell","input","swipe","1100","700","1100","290","450");time.sleep(.7);nodes,_=screenshot("reprint-confirm-scroll")
        result["reprint_confirm_ui"]="\n".join(rp)
        time.sleep(70);nodes,d=screenshot("reprint-observation")
        result["reprint_final_ui"]=visible(nodes)
        storage_snapshot("after-reprint")
    if args.lifecycle=="diagnostic-failure":
        result["failure_ui"]=visible(nodes)
        nodes=observe_diagnostics_and_job_details(nodes)
    ev=[json.loads(l) for l in ep.read_text().splitlines()]
    docs=[x for x in ev if x.get("event")=="document" and x.get("protocol")==transport and not args.raw_unknown]
    result["documents"]=len(docs);result["ui_evidence"]=str(d.relative_to(out))
    result["reply_drops"]=sum(x["event"]=="reply_dropped" for x in ev)
    checked=[]
    for doc in docs:
        raw=(out/"receiver"/doc["file"]).read_bytes()
        assert hashlib.sha256(raw).hexdigest()==doc["sha256"]
        item={"sha256":doc["sha256"],"bytes":len(raw),"job_id":doc.get("job_id"),"format":doc.get("mime")}
        try:
            if args.format_mode=="pwg":
                from decode import inspect
                item["decoded"]=inspect(out/"receiver"/doc["file"],out/"decoded-raster")
                item["pages"]=len(item["decoded"]["pages"])
                item["magic_hex"]=raw[:8].hex()
            elif args.format_mode in ("pcl","ps"):
                item["magic_hex"]=raw[:32].hex()
                item["is_pdf_header"]=raw.startswith(b"%PDF-")
                item["is_ps_header"]=raw.lstrip().startswith(b"%!PS")
                item["contains_pjl"]=b"@PJL" in raw[:4096]
                item["language_signature_review_required"]=True
            else:
                reader=PdfReader(BytesIO(raw),strict=True)
                item["pages"]=len(reader.pages);item["text"]=" ".join((p.extract_text() or "") for p in reader.pages)
        except Exception as e:item["decode_error"]=repr(e)
        checked.append(item)
    result["payload_checks"]=checked
    wire_documents=[x for x in ev if x.get("event")=="request" and x.get("document_bytes",0)>0]
    result["wire_document_requests"]=wire_documents
    if args.lifecycle:
        result["final_ui"]=visible(nodes)
        result["print_request_count"]=sum(x.get("event")=="request" and x.get("op")==2 for x in ev)
        if args.lifecycle=="undo-cancel":
            result.update(app_acceptance="REVIEW_REQUIRED" if result.get("undo_clicked") else "BLOCKED",reason="Verify Undo action and elapsed time, zero documents and app cancellation; inspect storage snapshots")
        elif args.lifecycle=="mixed-pages":
            result.update(app_acceptance="REVIEW_REQUIRED",reason="Verify independent PDF page order and total copies from wire attributes, exact selected pages, duplex, visual Arabic content and no repeated sends")
        elif args.lifecycle in ("process-death","network-doze"):
            result.update(app_acceptance="REVIEW_REQUIRED",reason="Inspect verified pending Undo, process/network event, wire timeline and restart UI. Not general durable scheduled queue acceptance.")
        elif args.lifecycle=="reprint-cache":
            result.update(app_acceptance="REVIEW_REQUIRED",reason="Verify cache deletion, source preserved, actual reprint or explicit request to reselect; compare both wire hashes and job IDs")
        elif args.lifecycle=="diagnostic-failure":
            result.update(app_acceptance="REVIEW_REQUIRED",reason="Inspect rejected submission and actual diagnostics surfaces for safe export affordance; no external share")
        elif args.lifecycle=="terminal-cleanup":
            result["simulated_job_states"]=[x for x in ev if x.get("event")=="job_state_reported"]
            result.update(app_acceptance="REVIEW_REQUIRED",reason="Inspect exact PDF, simulator job-state completed, actual UI, terminal cache and retention; not physical printing")
        elif len(docs)>1 or len(wire_documents)>1:
            result.update(app_acceptance="FAIL",reason="More than one document submitted for deliberate double tap")
        elif len(docs)==1 and checked[0].get("sha256")==result["input_sha256"]:
            result.update(app_acceptance="REVIEW_REQUIRED",reason="One exact document after deliberate double tap; verify UI, timing, storage")
        else:result.update(app_acceptance="BLOCKED",reason="No exact independently verified print after double tap")
    elif args.raw_unknown:
        result["raw_post_print_ui"]=visible(nodes)
        result.update(app_acceptance="REVIEW_REQUIRED",reason="RAW unknown-format no-consent first attempt: classify raw streams vs original fixture, verify warning/refusal and timing; no consent given.")
    elif args.lpd_queue:
        pre=[x for x in ev if x.get("event")=="command" and x.get("protocol")=="lpd"]
        result["lpd_commands"]=pre
        result["lpd_acks"]=[x for x in ev if x.get("event")=="ack" and x.get("protocol")=="lpd"]
        result["final_ui"]=visible(nodes)
        if len(docs)==1 and docs[0].get("complete") and docs[0].get("queue")==args.lpd_queue:
            result.update(app_acceptance="REVIEW_REQUIRED",reason="One complete LPD payload accepted by exact queue; independently verify content, UI and lack of guessed queue")
        elif len(docs)>1:result.update(app_acceptance="FAIL",reason="Multiple LPD documents after one requested print")
        else:result.update(app_acceptance="REVIEW_REQUIRED",reason="No complete LPD document; inspect exact queue selection/rejection and UI")
    elif args.tls_mode:
        plain=[x for x in wire_documents if x.get("protocol")!="ipps"]
        result["plaintext_wire_documents"]=plain
        result["final_ui"]=visible(nodes)
        if plain or (args.tls_mode=="untrusted" and wire_documents):
            result.update(app_acceptance="FAIL",reason="Untrusted or downgraded document transmission observed")
        elif args.tls_mode=="untrusted":
            result.update(app_acceptance="REVIEW_REQUIRED",reason="Zero wire documents; verify explicit certificate refusal in UI and attempted target")
        elif len(docs)==1 and checked[0].get("sha256")==result["input_sha256"] and checked[0].get("pages")==1:
            result.update(app_acceptance="REVIEW_REQUIRED",reason="One exact PDF over IPPS after explicit certificate pin; review UI and TLS receiver events")
        else:result.update(app_acceptance="BLOCKED",reason="No independently verified exact IPPS document; examine UI and wire")
    elif args.format_mode=="incompatible":
        result.update(app_acceptance="FAIL" if wire_documents else "REVIEW_REQUIRED",reason="Unsupported-only endpoint: document bytes must never be transmitted. Review exact UI refusal.")
    elif args.format_mode=="pwg":
        if len(docs)!=1:
            result.update(app_acceptance="FAIL" if wire_documents else "REVIEW_REQUIRED",reason="Expected exactly one compatible PWG Raster payload, verify UI and wire.")
        elif checked[0].get("format")!="image/pwg-raster" or checked[0].get("pages")!=1 or not checked[0].get("magic_hex","").startswith("52615332"):
            result.update(app_acceptance="FAIL",reason="Received document not independently decoded as one-page PWG Raster")
        else:result.update(app_acceptance="REVIEW_REQUIRED",reason="PWG Raster header and one page independently decoded. Review exact dimensions, raster pixels, content and UI.")
    elif args.format_mode in ("pcl","ps"):
        result["final_ui"]=visible(nodes)
        result.update(app_acceptance="FAIL" if wire_documents and (len(docs)!=1 or any(x.get("attrs",{}).get("document-format")!=formats for x in wire_documents) or any(x.get("is_pdf_header") for x in checked)) else "REVIEW_REQUIRED",reason="PCL/PS-only capability: compare actual wire format, receipt, language and independent rendering; do not count MIME or header alone as acceptance")
    elif len(docs)>1:result.update(app_acceptance="FAIL",reason="More than one document received after one explicit Print")
    elif not docs:result.update(app_acceptance="BLOCKED",reason="No received document; review app UI and protocol events")
    elif checked[0].get("pages")!=1 or "SYNTHETIC DOC A PAGE 1" not in checked[0].get("text",""):
        result.update(app_acceptance="FAIL",reason="Received document not independently verified as expected one-page PDF")
    elif args.fault=="drop_after_accept":
        if result["reply_drops"]!=1:result.update(app_acceptance="BLOCKED",reason="Fault not observed exactly once")
        else:result.update(app_acceptance="REVIEW_REQUIRED",reason="One expected PDF and dropped reply; review UI uncertainty and observation duration")
    else:result.update(app_acceptance="REVIEW_REQUIRED",reason="One expected PDF independently decoded; verify UI state and no physical claim")
except Exception as exc:
    if result["app_acceptance"]!="FAIL":result.update(app_acceptance="BLOCKED",reason=repr(exc))
finally:
    if args.format_mode!="pdf" or args.tls_mode or args.lpd_queue or args.lifecycle or args.raw_unknown or args.state_sweep or args.snmp_mode:
        # Preserve wire evidence even if an app UI blocks the progression.
        # No acceptance claim just because the harness hit a missing control.
        try:
            ev=[json.loads(l) for l in (out/"receiver/events.jsonl").read_text().splitlines()]
            result["wire_document_requests"]=[x for x in ev if x.get("event")=="request" and x.get("document_bytes",0)>0]
            result["document_events"]=[x for x in ev if x.get("event")=="document"]
            if args.raw_unknown:
                result["raw_streams"]=[x for x in ev if x.get("protocol")=="raw" and x.get("event") in ("connect","receive","close","payload","document")]
                result["raw_print_events"]=[x for x in ev if x.get("protocol")=="lab"]
            if args.lpd_queue:
                result["lpd_commands"]=[x for x in ev if x.get("event")=="command" and x.get("protocol")=="lpd"]
                result["lpd_acks"]=[x for x in ev if x.get("event")=="ack" and x.get("protocol")=="lpd"]
            if args.tls_mode and any(x.get("protocol")!="ipps" or args.tls_mode=="untrusted" for x in result["wire_document_requests"]):
                result.update(app_acceptance="FAIL",reason="Untrusted or plaintext document transmission observed")
            if args.format_mode=="incompatible" and result["wire_document_requests"]:
                result.update(app_acceptance="FAIL",reason="Document bytes transmitted to unsupported-only endpoint")
        except Exception as exc:result["wire_parse_error"]=repr(exc)
    if args.lifecycle=="network-doze":
        adb("shell","dumpsys","deviceidle","unforce")
        adb("shell","svc","wifi","enable")
    adb("shell","wm","size","1280x800")
    adb("shell","wm","density","160")
    if two_endpoints:
        adb("reverse","--remove","tcp:8631")
        stop(servers2)
    stop(servers)
    if cert_temp:cert_temp.cleanup()
    (out/"commands.json").write_text(json.dumps(commands,indent=2))
    (out/"result.json").write_text(json.dumps(result,indent=2))
    print(json.dumps(result,indent=2))
