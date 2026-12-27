#!/usr/bin/env python3
"""Independent synthetic printer endpoints. No product imports. Bind loopback by default."""
import argparse, contextlib, datetime, hashlib, http.server, itertools, json, os, pathlib, socket, socketserver, ssl, struct, threading, time, uuid

MAX = 32 * 1024 * 1024
def now(): return datetime.datetime.now(datetime.timezone.utc).isoformat()
def hashbytes(x): return hashlib.sha256(x).hexdigest()

class Recorder:
    def __init__(self, directory):
        self.root=pathlib.Path(directory); self.root.mkdir(parents=True, exist_ok=True)
        self.lock=threading.RLock(); self.seq=itertools.count(1)
    def event(self, protocol, event, **fields):
        with self.lock:
            record=dict(seq=next(self.seq),utc=now(),monotonic_ns=time.monotonic_ns(),protocol=protocol,event=event,**fields)
            with (self.root/"events.jsonl").open("a",encoding="utf8") as f:
                f.write(json.dumps(record,ensure_ascii=False)+"\n")
            return record
    def capture(self, protocol, printer, payload, **fields):
        with self.lock:
            ref=f"{uuid.uuid4().hex}.{protocol}.bin"
            (self.root/ref).write_bytes(payload)
            return self.event(protocol,"document",printer=printer,bytes=len(payload),sha256=hashbytes(payload),file=ref,**fields)

def ipp_attr(tag,name,value):
    name=name.encode() if isinstance(name,str) else name
    if isinstance(value,str): value=value.encode()
    if isinstance(value,int): value=struct.pack(">i",value)
    return bytes([tag])+struct.pack(">H",len(name))+name+struct.pack(">H",len(value))+value
def ipp_group(tag, attrs):
    b=bytes([tag])
    for t,n,vals in attrs:
        if not isinstance(vals,list): vals=[vals]
        for i,v in enumerate(vals): b+=ipp_attr(t,n if i==0 else "",v)
    return b
def parse_ipp(data):
    if len(data)<9: raise ValueError("short IPP request")
    ver=data[:2]; op,rid=struct.unpack(">HI",data[2:8]); pos=8; attrs={}; name=None
    while pos<len(data):
        tag=data[pos];pos+=1
        if tag==3: return ver,op,rid,attrs,data[pos:]
        if tag<0x10: name=None;continue
        if pos+2>len(data): raise ValueError("truncated name len")
        n=int.from_bytes(data[pos:pos+2],"big");pos+=2
        if pos+n+2>len(data): raise ValueError("truncated name")
        if n: name=data[pos:pos+n].decode("utf8","replace")
        pos+=n; size=int.from_bytes(data[pos:pos+2],"big");pos+=2
        if pos+size>len(data) or not name: raise ValueError("invalid value")
        v=data[pos:pos+size]; pos+=size
        if tag in (0x21,0x23) and size==4: v=int.from_bytes(v,"big",signed=True)
        elif tag==0x22 and size==1: v=bool(v[0])
        elif tag>=0x40: v=v.decode("utf8","replace")
        else: v=v.hex()
        attrs.setdefault(name,[]).append(v)
    raise ValueError("missing end-of-attributes")
def first(a,n,default=None): return a.get(n,[default])[0]

class Printer:
    def __init__(self, name, ident, rec, formats, queue, fault, state, snmp):
        self.name=name;self.ident=ident;self.rec=rec;self.formats=formats;self.queue=queue
        self.fault=fault;self.state=state;self.snmp=snmp;self.jobs={};self.lock=threading.RLock()
        self.uuid=str(uuid.uuid5(uuid.NAMESPACE_DNS,ident+".tolbaprint.test"))
        self.complete_after_queries=0
        self.job_queries={}
    def printer_attrs(self, uri):
        reasons={"ready":"none","busy":"none","paper-out":"media-empty","jam":"media-jam","toner-low":"toner-low"}
        state={"ready":3,"busy":4,"paper-out":5,"jam":5,"toner-low":3}.get(self.state,3)
        return [
            (0x42,"printer-name",self.name),(0x41,"printer-info",self.name),
            (0x41,"printer-make-and-model","Synthetic Lab Printer "+self.ident),
            (0x45,"printer-uuid","urn:uuid:"+self.uuid),(0x45,"printer-uri-supported",uri),
            (0x44,"uri-authentication-supported","none"),(0x44,"uri-security-supported","tls" if uri.startswith("ipps:") else "none"),
            (0x23,"printer-state",state),(0x44,"printer-state-reasons",reasons.get(self.state,"none")),
            (0x22,"printer-is-accepting-jobs",b"\x01"),(0x21,"queued-job-count",len(self.jobs)),
            (0x44,"ipp-versions-supported",["1.1","2.0"]),
            (0x23,"operations-supported",[2,4,5,6,8,9,10,11]),
            (0x49,"document-format-supported",self.formats),
            (0x49,"document-format-default",self.formats[0]),
            (0x44,"media-supported",["iso_a4_210x297mm","na_letter_8.5x11in"]),
            (0x44,"media-default","iso_a4_210x297mm"),(0x44,"sides-supported",["one-sided","two-sided-long-edge","two-sided-short-edge"]),
            (0x44,"sides-default","one-sided"),(0x44,"print-color-mode-supported",["monochrome","color"]),
            (0x44,"print-color-mode-default","color"),(0x22,"color-supported",b"\x01"),
            (0x33,"copies-supported",struct.pack(">ii",1,99)),(0x21,"copies-default",1),
            (0x32,"printer-resolution-supported",struct.pack(">iiB",300,300,3)),
            (0x47,"charset-configured","utf-8"),(0x47,"charset-supported","utf-8"),
            (0x48,"natural-language-configured","en"),(0x48,"generated-natural-language-supported",["en","ar"]),
            (0x44,"compression-supported","none"),
            (0x41,"printer-device-id","MFG:TolbaLab;MDL:"+self.ident+";CMD:"+",".join([x for x,fmt in [("PDF","application/pdf"),("PWGRaster","image/pwg-raster"),("PCL","application/vnd.hp-PCL"),("POSTSCRIPT","application/postscript")] if fmt in self.formats] or ["UNKNOWN"])+";"),
            *([(0x44,"pwg-raster-document-type-supported",["srgb_8","sgray_8"]),(0x32,"pwg-raster-document-resolution-supported",struct.pack(">iiB",300,300,3)),(0x44,"pwg-raster-document-sheet-back","normal")] if "image/pwg-raster" in self.formats else [])
        ]
    def newjob(self,attrs):
        jid=len(self.jobs)+1
        self.jobs[jid]={"attrs":attrs,"state":5,"accepted":False}
        return jid
    def jobattrs(self,jid,uri):
        j=self.jobs[jid]
        return [(0x21,"job-id",jid),(0x45,"job-uri",uri.rstrip("/")+"/jobs/"+str(jid)),
                (0x23,"job-state",j["state"]),(0x44,"job-state-reasons","job-printing" if j["state"]==5 else "none"),
                (0x42,"job-name",first(j["attrs"],"job-name","synthetic-job"))]

class IPP(http.server.BaseHTTPRequestHandler):
    protocol_version="HTTP/1.1"
    def log_message(self,*a): pass
    def setup(self):
        super().setup(); self.connection.settimeout(8)
        if isinstance(self.connection,ssl.SSLSocket):
            self.server.printer.rec.event("ipps","tls_session",printer=self.server.printer.ident,tls_version=self.connection.version(),cipher=self.connection.cipher()[0])
    def read_body(self):
        if self.headers.get("Transfer-Encoding","").lower()=="chunked":
            b=bytearray()
            while True:
                n=int(self.rfile.readline(128).split(b";")[0],16)
                if n==0: 
                    while self.rfile.readline(8192) not in (b"\r\n",b"\n",b""): pass
                    return bytes(b)
                if len(b)+n>MAX: raise ValueError("body too large")
                part=self.rfile.read(n)
                if len(part)!=n or self.rfile.read(2)!=b"\r\n": raise ValueError("truncated chunk")
                b.extend(part)
        n=int(self.headers.get("Content-Length","0"))
        if n<0 or n>MAX: raise ValueError("body too large")
        b=self.rfile.read(n)
        if len(b)!=n: raise ValueError("short body")
        return b
    def do_GET(self):
        self.send_error(405,"Use IPP POST")
    def do_POST(self):
        p=self.server.printer;proto=self.server.proto
        try:
            data=self.read_body()
            ver,op,rid,a,payload=parse_ipp(data)
        except Exception as e:
            p.rec.event(proto,"bad_request",printer=p.ident,error=type(e).__name__)
            self.send_error(400);return
        # No authentication or personal data in this synthetic lab; keep only named test attributes.
        safe={k:a[k] for k in a if k in {"document-format","printer-uri","job-id","job-name","copies","sides","media","print-color-mode","last-document","requested-attributes","page-ranges","multiple-document-handling","number-up","orientation-requested"}}
        p.rec.event(proto,"request",printer=p.ident,op=op,request_id=rid,attrs=safe,wire_bytes=len(data),document_bytes=len(payload),document_sha256=hashbytes(payload) if payload else None)
        uri=first(a,"printer-uri",f"{proto}://{self.headers.get('Host','localhost')}/ipp/print")
        status=0; groups=[]; drop=False
        with p.lock:
            jid=first(a,"job-id")
            if not jid and first(a,"job-uri"):
                try: jid=int(first(a,"job-uri").rsplit("/",1)[-1])
                except ValueError: pass
            if op==11:
                attrs=p.printer_attrs(uri)
                groups=[ipp_group(4,attrs)]
                p.rec.event(proto,"printer_state_advertised",printer=p.ident,request_id=rid,state=p.state,printer_state=next(v for _,k,v in attrs if k=="printer-state"),printer_state_reasons=next(v for _,k,v in attrs if k=="printer-state-reasons"))
                p.rec.event(proto,"advertised_formats",printer=p.ident,request_id=rid,formats=p.formats,uri=uri)
            elif op in (2,4,5,6):
                fmt=first(a,"document-format",p.formats[0])
                if fmt not in p.formats: status=0x040A
                elif op==4: pass
                elif op==5:
                    jid=p.newjob(a);groups=[ipp_group(2,p.jobattrs(jid,uri))]
                elif op==6 and jid not in p.jobs: status=0x0406
                else:
                    if op==2: jid=p.newjob(a)
                    if p.fault=="before_accept": status=0x0502
                    elif not payload: status=0x0400
                    else:
                        # Capture every body, including duplicate submissions. Never deduplicate at receiver.
                        p.rec.capture(proto,p.ident,payload,job_id=jid,request_id=rid,mime=fmt,attrs=safe)
                        p.jobs[jid]["accepted"]=True
                        groups=[ipp_group(2,p.jobattrs(jid,uri))]
                        drop=p.fault=="drop_after_accept"
                        if p.fault=="midstream":
                            # Explicitly distinct from wire truncation: body received, acceptance ambiguous.
                            drop=True
            elif op==9:
                if jid not in p.jobs: status=0x0406
                elif p.fault=="drop_after_accept": status=0x0502
                else:
                    p.job_queries[jid]=p.job_queries.get(jid,0)+1
                    if p.complete_after_queries and p.job_queries[jid]>=p.complete_after_queries:
                        p.jobs[jid]["state"]=9
                    groups=[ipp_group(2,p.jobattrs(jid,uri))]
                    p.rec.event(proto,"job_state_reported",printer=p.ident,job_id=jid,state=p.jobs[jid]["state"],query_count=p.job_queries[jid])
            elif op==10:
                if p.fault=="drop_after_accept": status=0x0502
                else: groups=[ipp_group(2,p.jobattrs(j,uri)) for j in p.jobs]
            elif op==8:
                if jid not in p.jobs: status=0x0406
                elif p.fault=="cancel_rejected": status=0x0401
                else: p.jobs[jid]["state"]=7
            else: status=0x0501
        if drop:
            p.rec.event(proto,"reply_dropped",printer=p.ident,request_id=rid,job_id=jid)
            self.close_connection=True
            with contextlib.suppress(OSError): self.connection.shutdown(socket.SHUT_RDWR)
            return
        response=ver+struct.pack(">HI",status,rid)+ipp_group(1,[(0x47,"attributes-charset","utf-8"),(0x48,"attributes-natural-language","en")])+b"".join(groups)+b"\x03"
        p.rec.event(proto,"response",printer=p.ident,request_id=rid,status=status,job_id=jid)
        self.send_response(200);self.send_header("Content-Type","application/ipp");self.send_header("Content-Length",str(len(response)));self.end_headers();self.wfile.write(response)

class TCP(socketserver.ThreadingTCPServer):
    allow_reuse_address=True;daemon_threads=True
class Raw(socketserver.BaseRequestHandler):
    def handle(self):
        p=self.server.printer;cid=uuid.uuid4().hex; b=bytearray();self.request.settimeout(5)
        p.rec.event("raw","connect",printer=p.ident,connection=cid)
        end="eof"
        try:
            while len(b)<MAX:
                chunk=self.request.recv(min(65536,MAX-len(b)))
                if not chunk:break
                b.extend(chunk);p.rec.event("raw","receive",printer=p.ident,connection=cid,bytes=len(chunk),sha256=hashbytes(chunk))
                if p.fault=="midstream":end="forced_disconnect";break
            else:end="limit"
        except socket.timeout:end="timeout"
        except OSError:end="socket_error"
        if b:p.rec.capture("raw",p.ident,bytes(b),connection=cid,termination=end)
        p.rec.event("raw","close",printer=p.ident,connection=cid,bytes=len(b),termination=end)

class LPD(socketserver.StreamRequestHandler):
    def setup(self):super().setup();self.connection.settimeout(5)
    def ack(self,p,stage,ok):
        p.rec.event("lpd","ack",printer=p.ident,stage=stage,code=0 if ok else 1)
        self.wfile.write(b"\x00" if ok else b"\x01");self.wfile.flush()
    def handle(self):
        p=self.server.printer
        try:
            line=self.rfile.readline(1024)
            if not line:return
            queue=line[1:].rstrip(b"\n").decode("ascii","replace")
            p.rec.event("lpd","command",printer=p.ident,command=line[:1].hex(),queue=queue)
            if line[:1] in (b"\x03",b"\x04"):
                # RFC 1179 short/long queue status: ASCII response, no ACK.
                q=queue.split(" ",1)[0]
                msg=(b"no entries\n" if q==p.queue else b"unknown printer\n")
                self.wfile.write(msg);self.wfile.flush()
                p.rec.event("lpd","queue_status",printer=p.ident,queue=q,known=q==p.queue,bytes=len(msg))
                return
            if line[:1]!=b"\x02" or queue!=p.queue:
                self.ack(p,"queue",False);return
            self.ack(p,"queue",True)
            while True:
                line=self.rfile.readline(1024)
                if not line:return
                cmd=line[:1]; parts=line[1:].rstrip(b"\n").split(b" ",1)
                if cmd not in (b"\x02",b"\x03") or len(parts)!=2:
                    self.ack(p,"file_header",False);return
                n=int(parts[0]); name=parts[1]
                if n<0 or n>MAX or not name or any(x<32 or x>126 for x in name):
                    self.ack(p,"file_header",False);return
                if p.fault=="before_accept":self.ack(p,"file_header",False);return
                self.ack(p,"file_header",True)
                data=self.rfile.read(n); terminator=self.rfile.read(1)
                if cmd==b"\x03" and data:p.rec.capture("lpd",p.ident,data,queue=queue,declared_bytes=n,complete=len(data)==n and terminator==b"\0")
                else:p.rec.event("lpd","control",printer=p.ident,bytes=len(data),sha256=hashbytes(data))
                if p.fault=="drop_after_accept" and cmd==b"\x03":
                    p.rec.event("lpd","reply_dropped",printer=p.ident);return
                self.ack(p,"file_data",len(data)==n and terminator==b"\0")
        except (ValueError,OSError) as e:p.rec.event("lpd","error",printer=p.ident,error=type(e).__name__)

def tlv(t,b):
    n=len(b); ln=bytes([n]) if n<128 else bytes([0x80+(n.bit_length()+7)//8])+n.to_bytes((n.bit_length()+7)//8,"big")
    return bytes([t])+ln+b
def readtlv(data,pos=0):
    if pos+2>len(data):raise ValueError("short BER")
    t,n=data[pos:pos+2];pos+=2
    if n&128:
        sz=n&127
        if not 0<sz<=4 or pos+sz>len(data):raise ValueError("invalid BER len")
        n=int.from_bytes(data[pos:pos+sz],"big");pos+=sz
    if pos+n>len(data):raise ValueError("truncated BER")
    return t,data[pos:pos+n],pos+n
def children(b):
    out=[];i=0
    while i<len(b):
        t,v,i=readtlv(b,i);out.append((t,v))
    return out
def oi(n):
    k=max(1,(n.bit_length()+8)//8);return tlv(2,n.to_bytes(k,"big",signed=True))
def oid(s):
    nums=list(map(int,s.split(".")));result=bytearray()
    for n in [nums[0]*40+nums[1]]+nums[2:]:
        parts=[n&127];n>>=7
        while n:parts.insert(0,0x80|(n&127));n>>=7
        result.extend(parts)
    return bytes(result)
def oid_tuple(raw):
    groups=[];acc=0;unfinished=False
    for b in raw:
        acc=(acc<<7)|(b&127);unfinished=bool(b&128)
        if not unfinished:groups.append(acc);acc=0
    if unfinished or not groups:raise ValueError("invalid OID")
    x=groups[0];a=min(x//40,2)
    return (a,x-40*a,*groups[1:])

class SNMP(socketserver.BaseRequestHandler):
    def handle(self):
        dat,sock=self.request;p=self.server.printer
        try:
            outer=children(readtlv(dat)[1]);ver=int.from_bytes(outer[0][1],"big")
            p.rec.event("snmp","request",printer=p.ident,version=ver,bytes=len(dat))
            if p.snmp!="available" or ver not in (0,1):return
            comm=outer[1][1];tag,v=outer[2]
            if comm!=getattr(p,"snmp_community",b"lab-test") or tag not in (0xa0,0xa1):return
            req=children(v);binds=children(req[3][1]);ans=[]
            values={"1.3.6.1.2.1.1.1.0":tlv(4,b"TolbaLab Synthetic Printer"),
                    "1.3.6.1.2.1.1.5.0":tlv(4,p.name.encode()),
                    "1.3.6.1.2.1.25.3.5.1.1.1":oi(3),
                    "1.3.6.1.2.1.43.11.1.1.2.1.1":oi(1),
                    "1.3.6.1.2.1.43.11.1.1.3.1.1":oi(1),
                    "1.3.6.1.2.1.43.11.1.1.4.1.1":oi(3),
                    "1.3.6.1.2.1.43.11.1.1.5.1.1":oi(3),
                    "1.3.6.1.2.1.43.11.1.1.6.1.1":tlv(4,b"Synthetic Black Toner"),
                    "1.3.6.1.2.1.43.11.1.1.7.1.1":oi(19),
                    "1.3.6.1.2.1.43.11.1.1.8.1.1":oi(100),
                    "1.3.6.1.2.1.43.11.1.1.9.1.1":oi(50)}
            mib={tuple(map(int,k.split("."))):v for k,v in values.items()}
            keys=sorted(mib);err=idx=0;queries=[];answers=[]
            for i,(_,bind) in enumerate(binds,1):
                qraw=children(bind)[0][1];q=oid_tuple(qraw)
                queries.append(".".join(map(str,q)))
                key=q if tag==0xa0 and q in mib else (next((k for k in keys if k>q),None) if tag==0xa1 else None)
                if key is None:
                    if ver==0:
                        err=2;idx=i;break
                    response_oid=qraw;val=tlv(0x82 if tag==0xa1 else 0x80,b"")
                    answers.append({"oid":".".join(map(str,q)),"exception":"endOfMibView" if tag==0xa1 else "noSuchObject"})
                else:
                    response_oid=oid(".".join(map(str,key)));val=mib[key]
                    answers.append({"oid":".".join(map(str,key)),"value_ber_hex":val.hex()})
                ans.append(tlv(0x30,tlv(6,response_oid)+val))
            if err:
                ans=[tlv(0x30,bind) for _,bind in binds]
                answers=[]
            resp=tlv(0x30,tlv(2,outer[0][1])+tlv(4,comm)+tlv(0xa2,tlv(2,req[0][1])+oi(err)+oi(idx)+tlv(0x30,b"".join(ans))))
            sock.sendto(resp,self.client_address);p.rec.event("snmp","response",printer=p.ident,bytes=len(resp),pdu="getNext" if tag==0xa1 else "get",queries=queries,answers=answers,error_status=err,error_index=idx)
        except (ValueError,IndexError,OSError) as e:p.rec.event("snmp","bad_request",printer=p.ident,error=type(e).__name__)

class UDP(socketserver.ThreadingUDPServer):allow_reuse_address=True;daemon_threads=True
def start(p,host,ports,cert=None,key=None):
    servers={}
    for proto,port in ports.items():
        if port is None:continue
        addr=(host,port)
        if proto in ("ipp","ipps"):
            server=http.server.ThreadingHTTPServer(addr,IPP);server.daemon_threads=True
            if proto=="ipps":
                ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);ctx.load_cert_chain(cert,key)
                server.socket=ctx.wrap_socket(server.socket,server_side=True)
        elif proto=="raw":server=TCP(addr,Raw)
        elif proto=="lpd":server=TCP(addr,LPD)
        else:server=UDP(addr,SNMP)
        server.printer=p;server.proto=proto;servers[proto]=server
        threading.Thread(target=server.serve_forever,daemon=True).start()
        p.rec.event(proto,"listen",printer=p.ident,host=host,port=server.server_address[1])
    return servers
def stop(servers):
    for s in servers.values(): s.shutdown();s.server_close()

def main():
    a=argparse.ArgumentParser()
    a.add_argument("--out",required=True);a.add_argument("--host",default="127.0.0.1")
    a.add_argument("--name",default="TolbaLab Twin");a.add_argument("--id",default="A")
    a.add_argument("--formats",default="application/pdf,image/pwg-raster")
    a.add_argument("--queue",default="lp");a.add_argument("--fault",choices=["none","before_accept","drop_after_accept","midstream","cancel_rejected"],default="none")
    a.add_argument("--state",choices=["ready","busy","paper-out","jam","toner-low"],default="ready")
    a.add_argument("--snmp-mode",choices=["available","disabled","v3-required"],default="available")
    for k,d in [("ipp",8631),("ipps",8443),("raw",9100),("lpd",1515),("snmp",1161)]:a.add_argument("--"+k,type=int,default=d)
    a.add_argument("--cert");a.add_argument("--key");a.add_argument("--allow-lab-network",action="store_true")
    args=a.parse_args()
    if args.host not in ("127.0.0.1","127.0.0.2","::1") and not args.allow_lab_network: a.error("non-loopback binding requires --allow-lab-network on isolated lab")
    rec=Recorder(args.out);p=Printer(args.name,args.id,rec,args.formats.split(","),args.queue,args.fault,args.state,args.snmp_mode)
    ports={k:getattr(args,k) for k in ("ipp","ipps","raw","lpd","snmp")}
    if not (args.cert and args.key):ports["ipps"]=None
    ss=start(p,args.host,ports,args.cert,args.key)
    print(json.dumps({k:s.server_address for k,s in ss.items()}),flush=True)
    try:
        while True:time.sleep(1)
    except KeyboardInterrupt:pass
    finally:stop(ss)
if __name__=="__main__": main()
