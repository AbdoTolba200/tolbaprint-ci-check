#!/usr/bin/env python3
"""Black-box receiver checks using independent synthetic clients. Not TolbaPrint acceptance."""
import argparse, datetime, hashlib, http.client, json, pathlib, socket, ssl, struct, subprocess, sys, tempfile, time
sys.path.insert(0,str(pathlib.Path(__file__).resolve().parents[1]/"src"))
from receiver import Recorder, Printer, start, stop

def wait_events(root,pred,seconds=3):
    end=time.monotonic()+seconds
    while time.monotonic()<end:
        events=[json.loads(x) for x in (root/"events.jsonl").read_text().splitlines()]
        if pred(events):return events
        time.sleep(.05)
    raise AssertionError("receiver evidence missing")

def pdf(label):
    from reportlab.pdfgen.canvas import Canvas
    import io
    b=io.BytesIO();c=Canvas(b);c.drawString(72,720,label);c.showPage();c.save();return b.getvalue()
def payload(tag,name,value):
    name=name.encode()
    if isinstance(value,str):value=value.encode()
    elif isinstance(value,int):value=value.to_bytes(4,"big")
    return bytes([tag])+len(name).to_bytes(2,"big")+name+len(value).to_bytes(2,"big")+value
def request(op,uri,rid=1,doc=b"",attrs=()):
    return b"\x02\x00"+op.to_bytes(2,"big")+rid.to_bytes(4,"big")+b"\x01"+payload(0x47,"attributes-charset","utf-8")+payload(0x48,"attributes-natural-language","en")+payload(0x45,"printer-uri",uri)+b"".join(payload(*x) for x in attrs)+b"\x03"+doc
def ipp(port,op,doc=b"",attrs=(),tls=False,context=None,rid=1):
    uri=f"{'ipps' if tls else 'ipp'}://localhost:{port}/ipp/print"
    b=request(op,uri,rid,doc,attrs)
    c=(http.client.HTTPSConnection("localhost",port,timeout=3,context=context) if tls else http.client.HTTPConnection("127.0.0.1",port,timeout=3))
    try:
        c.request("POST","/ipp/print",body=b,headers={"Content-Type":"application/ipp"})
        r=c.getresponse();out=r.read()
        assert r.status==200 and out[4:8]==rid.to_bytes(4,"big")
        return int.from_bytes(out[2:4],"big"),out
    finally:c.close()
def raw(port,data=b""):
    with socket.create_connection(("127.0.0.1",port),timeout=3) as s:
        if data:s.sendall(data)
        s.shutdown(socket.SHUT_WR)
def lpd(port,queue,doc,expected=True):
    with socket.create_connection(("127.0.0.1",port),timeout=3) as s:
        s.sendall(b"\x02"+queue.encode()+b"\n");ack=s.recv(1)
        if not expected:assert ack==b"\x01";return
        assert ack==b"\x00"
        s.sendall(b"\x03"+str(len(doc)).encode()+b" dfA001lab\n")
        assert s.recv(1)==b"\x00"
        s.sendall(doc+b"\0");assert s.recv(1)==b"\x00"
def snmp(port,tag=0xa0,query="2b06010201010500",version=1):
    # Independent client constructs the request, not receiver encoder.
    oid_bytes=bytes.fromhex(query)
    body=b"\x06"+bytes([len(oid_bytes)])+oid_bytes+b"\x05\x00"
    varbind=b"\x30"+bytes([len(body)])+body
    vb=b"\x30"+bytes([len(varbind)])+varbind
    pdu=bytes.fromhex("020107020100020100")+vb
    envelope=b"\x02\x01"+bytes([version])+bytes.fromhex("04086c61622d74657374")+bytes([tag,len(pdu)])+pdu
    q=b"\x30"+bytes([len(envelope)])+envelope
    with socket.socket(socket.AF_INET,socket.SOCK_DGRAM) as s:
        s.settimeout(.6);s.sendto(q,("127.0.0.1",port));return s.recv(4096)
def main():
    a=argparse.ArgumentParser();a.add_argument("--out",required=True);args=a.parse_args()
    root=pathlib.Path(args.out);root.mkdir(parents=True,exist_ok=False)
    cert=root/"synthetic-cert.pem";key=root/"synthetic-key.pem"
    subprocess.run(["openssl","req","-x509","-newkey","rsa:2048","-nodes","-days","2","-subj","/CN=localhost","-addext","subjectAltName=DNS:localhost,IP:127.0.0.1","-keyout",str(key),"-out",str(cert)],check=True,capture_output=True)
    results=[]
    def run(case,ids,fn,preset=None):
        d=root/case;rec=Recorder(d)
        p=Printer("TolbaLab Twin","A",rec,["application/pdf","image/pwg-raster"],"lp","none","ready","available")
        if preset:preset(p)
        servers=start(p,"127.0.0.1",{"ipp":0,"ipps":0,"raw":0,"lpd":0,"snmp":0},str(cert),str(key))
        ports={k:v.server_address[1] for k,v in servers.items()}
        try:
            detail=fn(p,ports,d) or ""
            status="PASS_RECEIVER_CONTROL";error=""
        except Exception as e:
            status="FAIL_RECEIVER_CONTROL";error=repr(e);detail=""
        finally:stop(servers)
        results.append({"case":case,"spec_ids":ids,"level":"receiver-control-only","status":status,"details":detail,"error":error,"evidence":case+"/events.jsonl"})
        print(case,status,error,flush=True)
    def rawzero(p,ports,d):
        raw(ports["raw"])
        ev=wait_events(d,lambda es:any(x["event"]=="close" for x in es))
        assert sum(x.get("bytes",0) for x in ev if x["protocol"]=="raw" and x["event"]=="receive")==0
        b=b"TOLBALAB CONTROL - SYNTHETIC ONLY\n"
        raw(ports["raw"],b)
        ev=wait_events(d,lambda es:any(x["event"]=="document" for x in es))
        docs=[x for x in ev if x["event"]=="document"]
        assert len(docs)==1 and docs[0]["sha256"]==hashlib.sha256(b).hexdigest()
        assert (d/docs[0]["file"]).read_bytes()==b
        return "connection-only 0 bytes; deliberate control captured exact bytes and SHA"
    run("RAW-zero-control",["PUBLIC-CASE","PUBLIC-CASE","PUBLIC-CASE","PUBLIC-CASE"],rawzero)
    def normal(p,ports,d):
        st,b=ipp(ports["ipp"],11);assert st==0 and b"application/pdf" in b and b"printer-uuid" in b
        doc=pdf("Synthetic page A")
        st,out=ipp(ports["ipp"],2,doc,[(0x49,"document-format","application/pdf"),(0x42,"job-name","same.pdf")],rid=17)
        assert st==0 and b"job-id" in out
        ev=wait_events(d,lambda es:any(x["event"]=="document" for x in es))
        captured=(d/next(x["file"] for x in ev if x["event"]=="document")).read_bytes()
        assert captured==doc
        from pypdf import PdfReader
        import io
        assert "Synthetic page A" in PdfReader(io.BytesIO(captured)).pages[0].extract_text()
        return "Get-Printer-Attributes and Print-Job over HTTP; PDF independently parsed"
    run("IPP-discovery-print",["PUBLIC-CASE","PUBLIC-CASE","PUBLIC-CASE","PUBLIC-CASE"],normal)
    def incompatible(p,ports,d):
        st,b=ipp(ports["ipp"],11);assert st==0 and b"image/pwg-raster" in b and b"application/pdf" not in b
        st,_=ipp(ports["ipp"],4,attrs=[(0x49,"document-format","application/pdf")])
        assert st==0x040a
        ev=wait_events(d,lambda es:any(x.get("status")==0x040a for x in es))
        assert not any(x["event"]=="document" for x in ev)
    run("IPP-invalid-format",["PUBLIC-CASE","PUBLIC-CASE","PUBLIC-CASE"],incompatible,lambda p:setattr(p,"formats",["image/pwg-raster"]))
    def lost(p,ports,d):
        doc=pdf("Reply loss synthetic")
        for rid in (21,22):
            try:ipp(ports["ipp"],2,doc,[(0x49,"document-format","application/pdf")],rid=rid)
            except (http.client.RemoteDisconnected,ConnectionResetError,TimeoutError):pass
            else:raise AssertionError("reply expected to drop")
        ev=wait_events(d,lambda es:sum(x["event"]=="reply_dropped" for x in es)==2)
        docs=[x for x in ev if x["event"]=="document"]
        assert len(docs)==2 and docs[0]["sha256"]==docs[1]["sha256"]
        return "intentional duplicate client control: receiver recorded both; no receiver-side suppression"
    run("IPP-drop-after-accept",["PUBLIC-CASE","PUBLIC-CASE"],lost,lambda p:setattr(p,"fault","drop_after_accept"))
    def tls(p,ports,d):
        c=ssl.create_default_context(cafile=str(cert));st,_=ipp(ports["ipps"],11,tls=True,context=c);assert st==0
        try:ipp(ports["ipps"],11,tls=True,context=ssl.create_default_context())
        except ssl.SSLCertVerificationError:pass
        else:raise AssertionError("untrusted certificate accepted")
    run("IPPS-trusted-untrusted",["PUBLIC-CASE","PUBLIC-CASE","PUBLIC-CASE"],tls)
    def lp(p,ports,d):
        doc=pdf("LPD")
        lpd(ports["lpd"],"bad",doc,False)
        lpd(ports["lpd"],p.queue,doc)
        ev=wait_events(d,lambda es:any(x["event"]=="document" for x in es))
        docs=[x for x in ev if x["event"]=="document"]
        assert len(docs)==1 and docs[0]["sha256"]==hashlib.sha256(doc).hexdigest()
        assert any(x.get("stage")=="queue" and x.get("code")==1 for x in ev)
    run("LPD-lp",["PUBLIC-CASE","PUBLIC-CASE"],lp)
    run("LPD-PASSTHRU",["PUBLIC-CASE","PUBLIC-CASE"],lp,lambda p:setattr(p,"queue","PASSTHRU"))
    def sn(p,ports,d):
        resp=snmp(ports["snmp"]);assert b"TolbaLab Twin" in resp and b"\xa2" in resp
    run("SNMP-available",["PUBLIC-CASE"],sn)
    def sn_next(p,ports,d):
        # v1 GETNEXT from sysDescr must advance to the next actual object,
        # while a walk past the final object terminates with noSuchName.
        resp=snmp(ports["snmp"],0xa1,"2b06010201010100",0)
        assert bytes.fromhex("06082b06010201010500") in resp and b"TolbaLab Twin" in resp
        last=snmp(ports["snmp"],0xa1,"2b060102012b0b0101090101",0)
        assert bytes.fromhex("020107020102020101") in last
        ev=wait_events(d,lambda es:sum(x["protocol"]=="snmp" and x["event"]=="response" for x in es)==2)
        responses=[x for x in ev if x["protocol"]=="snmp" and x["event"]=="response"]
        assert responses[0]["answers"][0]["oid"]=="1.3.6.1.2.1.1.5.0" and responses[1]["error_status"]==2
        return "SNMPv1 GETNEXT advances to strictly next OID; end-of-walk noSuchName"
    run("SNMP-getnext-termination",["PUBLIC-CASE"],sn_next)
    def timeout(p,ports,d):
        try:snmp(ports["snmp"])
        except socket.timeout:pass
        else:raise AssertionError("expected timeout")
        st,_=ipp(ports["ipp"],11);assert st==0
        ev=wait_events(d,lambda es:any(x["protocol"]=="snmp" and x["event"]=="request" for x in es))
        assert not any(x["protocol"]=="snmp" and x["event"]=="response" for x in ev)
    run("SNMP-disabled",["PUBLIC-CASE"],timeout,lambda p:setattr(p,"snmp","disabled"))
    run("SNMP-v3-required-silence",["PUBLIC-CASE"],timeout,lambda p:setattr(p,"snmp","v3-required"))
    def state_test(p,ports,d):
        st,b=ipp(ports["ipp"],11);assert st==0
        expected={"busy":b"none","paper-out":b"media-empty","jam":b"media-jam","toner-low":b"toner-low"}[p.state]
        assert expected in b
        assert b"printer-state" in b
    for state in ("busy","paper-out","jam","toner-low"):
        run("IPP-state-"+state,["PUBLIC-CASE","PUBLIC-CASE","PUBLIC-CASE","PUBLIC-CASE"],state_test,lambda p,s=state:setattr(p,"state",s))
    def cancel(p,ports,d):
        st,_=ipp(ports["ipp"],2,pdf("Cancellation synthetic"),[(0x49,"document-format","application/pdf")])
        assert st==0
        st,_=ipp(ports["ipp"],8,attrs=[(0x21,"job-id",1)])
        assert st==0x0401
        st,out=ipp(ports["ipp"],9,attrs=[(0x21,"job-id",1)])
        assert st==0 and b"job-state" in out
    run("IPP-cancel-rejected",["PUBLIC-CASE","PUBLIC-CASE"],cancel,lambda p:setattr(p,"fault","cancel_rejected"))
    def raw_midstream(p,ports,d):
        with socket.create_connection(("127.0.0.1",ports["raw"]),timeout=2) as s:
            s.sendall(b"SYNTHETIC FIRST SEGMENT")
            s.settimeout(2)
            assert s.recv(1)==b""
        ev=wait_events(d,lambda es:any(x.get("termination")=="forced_disconnect" for x in es))
        assert any(x["event"]=="document" and x["bytes"]>0 for x in ev)
    run("RAW-forced-disconnect",["PUBLIC-CASE","PUBLIC-CASE"],raw_midstream,lambda p:setattr(p,"fault","midstream"))
    def before_accept(p,ports,d):
        st,_=ipp(ports["ipp"],2,pdf("Synthetic rejected"),[(0x49,"document-format","application/pdf")])
        assert st==0x0502
        ev=wait_events(d,lambda es:any(x.get("status")==0x0502 for x in es))
        assert any(x.get("document_bytes",0)>0 for x in ev)
        assert not any(x["event"]=="document" for x in ev)
        return "wire bytes reached receiver; acceptance denied; not zero-content"
    run("IPP-before-accept-reject",["PUBLIC-CASE","PUBLIC-CASE"],before_accept,lambda p:setattr(p,"fault","before_accept"))
    def twins():
        d=root/"same-name-twins";r=Recorder(d)
        p=Printer("TolbaLab Twin","A",r,["application/pdf"],"lp","none","ready","available")
        q=Printer("TolbaLab Twin","B",r,["application/pdf"],"PASSTHRU","none","ready","available")
        s=start(p,"127.0.0.1",{"ipp":0});t=start(q,"127.0.0.1",{"ipp":0})
        try:
            a=s["ipp"].server_address[1];b=t["ipp"].server_address[1]
            _,r1=ipp(a,11);_,r2=ipp(b,11);assert p.uuid!=q.uuid and p.uuid.encode() in r1 and q.uuid.encode() in r2
            for port,label in [(a,"A"),(b,"B")]:ipp(port,2,pdf(label),[(0x42,"job-name","same.pdf"),(0x49,"document-format","application/pdf")])
            ev=wait_events(d,lambda es:sum(x["event"]=="document" for x in es)==2)
            docs=[x for x in ev if x["event"]=="document"]
            assert len({x["printer"] for x in docs})==2 and len({x["sha256"] for x in docs})==2
            status="PASS_RECEIVER_CONTROL";error=""
        except Exception as e:status="FAIL_RECEIVER_CONTROL";error=repr(e)
        finally:stop(s);stop(t)
        results.append(dict(case="same-name-twins",spec_ids=["PUBLIC-CASE","PUBLIC-CASE","PUBLIC-CASE"],level="receiver-control-only",status=status,error=error,evidence="same-name-twins/events.jsonl"))
        print("same-name-twins",status,error,flush=True)
    twins()
    key.unlink() # never package even a synthetic TLS private key
    (root/"results.json").write_text(json.dumps(results,indent=2))
    return int(any(x["status"].startswith("FAIL") for x in results))
if __name__=="__main__":sys.exit(main())
