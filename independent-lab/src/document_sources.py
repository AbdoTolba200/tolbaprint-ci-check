"""Synthetic eSCL scanner and web article receiver for D-06. Not part of product.
HTTP subset: capability/status, ScanJobs create, NextDocument, cancellation, induced network failure.
"""
import argparse, http.server, io, json, pathlib, threading, uuid, urllib.parse
from PIL import Image,ImageDraw
from receiver import Recorder
SCAN="http://schemas.hp.com/imaging/escl/2011/05/03"; PWG="http://www.pwg.org/schemas/2010/12/sm"
CAP=f'''<?xml version="1.0"?><scan:ScannerCapabilities xmlns:scan="{SCAN}" xmlns:pwg="{PWG}">
<pwg:Version>2.0</pwg:Version><pwg:MakeAndModel>TolbaLab Scanner A</pwg:MakeAndModel>
<scan:Platen><scan:PlatenInputCaps><scan:MinWidth>1</scan:MinWidth><scan:MaxWidth>2550</scan:MaxWidth><scan:MinHeight>1</scan:MinHeight><scan:MaxHeight>3300</scan:MaxHeight><scan:SettingProfiles><scan:SettingProfile><scan:ColorModes><scan:ColorMode>RGB24</scan:ColorMode><scan:ColorMode>Grayscale8</scan:ColorMode></scan:ColorModes><scan:DocumentFormats><pwg:DocumentFormat>image/jpeg</pwg:DocumentFormat></scan:DocumentFormats><scan:SupportedResolutions><scan:DiscreteResolutions><scan:DiscreteResolution><scan:XResolution>300</scan:XResolution><scan:YResolution>300</scan:YResolution></scan:DiscreteResolution></scan:DiscreteResolutions></scan:SupportedResolutions></scan:SettingProfile></scan:SettingProfiles></scan:PlatenInputCaps></scan:Platen>
</scan:ScannerCapabilities>'''.encode()
def page(n):
    i=Image.new("RGB",(400,600),"white");d=ImageDraw.Draw(i);d.text((25,30),f"SYNTHETIC SCAN PAGE {n}",fill="black")
    d.rectangle((25,80,375,200),fill=["red","blue","green"][n%3]);b=io.BytesIO();i.save(b,format="JPEG",quality=92);return b.getvalue()
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self,*a):pass
    def send(self,status,body=b"",mime="text/plain",headers={}):
        self.send_response(status)
        self.send_header("Content-Type",mime);self.send_header("Content-Length",str(len(body)))
        for k,v in headers.items():self.send_header(k,v)
        self.end_headers()
        if body:self.wfile.write(body)
    def do_GET(self):
        s=self.server;path=urllib.parse.urlsplit(self.path).path
        s.rec.event("sources","GET",path=path)
        if path=="/eSCL/ScannerCapabilities":self.send(200,CAP,"text/xml")
        elif path=="/eSCL/ScannerStatus":
            self.send(200,f'<scan:ScannerStatus xmlns:scan="{SCAN}" xmlns:pwg="{PWG}"><pwg:State>Idle</pwg:State></scan:ScannerStatus>'.encode(),"text/xml")
        elif path.startswith("/eSCL/ScanJobs/") and path.endswith("/NextDocument"):
            jid=path.split("/")[3]
            with s.lock:
                if jid not in s.jobs:self.send(404);return
                n=s.jobs[jid];s.jobs[jid]+=1
            if s.fault=="second-page" and n==1:self.send(503);return
            if n>=s.pages:self.send(404);return
            data=page(n+1);s.rec.capture("escl","scanner-A",data,job_id=jid,page=n+1,mime="image/jpeg");self.send(200,data,"image/jpeg")
        elif path=="/article":
            self.send(200,b'<!doctype html><html><head><title>Lab article</title></head><body><nav>MENU SHOULD NOT PRINT</nav><aside>AD SHOULD NOT PRINT</aside><main><article><h1>Synthetic article title</h1><p>ARTICLE BODY ALPHA</p><p>ARTICLE BODY BETA</p><img src="/article-image.jpg"></article></main><footer>FOOTER</footer></body></html>',"text/html")
        elif path=="/article-image.jpg":self.send(200,page(1),"image/jpeg")
        elif path=="/protected":self.send(401,b"Sign in required","text/plain",{"WWW-Authenticate":'Basic realm="Synthetic Lab"'})
        elif path=="/paywall":self.send(403,b"Subscription required")
        elif path=="/empty":self.send(200,b"<html><body><nav>No article</nav></body></html>","text/html")
        else:self.send(404)
    def do_POST(self):
        s=self.server
        if self.path!="/eSCL/ScanJobs":self.send(404);return
        n=int(self.headers.get("Content-Length","0"))
        if not 0<n<512*1024:self.send(400);return
        b=self.rfile.read(n)
        if b"ScanSettings" not in b:self.send(400);return
        jid=uuid.uuid4().hex
        with s.lock:s.jobs[jid]=0
        s.rec.event("escl","create",job_id=jid,settings_bytes=len(b))
        self.send(201,headers={"Location":f"/eSCL/ScanJobs/{jid}"})
    def do_DELETE(self):
        s=self.server;jid=self.path.rsplit("/",1)[-1]
        with s.lock:present=s.jobs.pop(jid,None) is not None
        s.rec.event("escl","cancel",job_id=jid,known=present);self.send(200 if present else 404)
def start(out,port,pages=2,fault="none"):
    s=http.server.ThreadingHTTPServer(("127.0.0.1",port),H);s.rec=Recorder(out);s.jobs={};s.lock=threading.RLock();s.pages=pages;s.fault=fault
    threading.Thread(target=s.serve_forever,daemon=True).start();return s
if __name__=="__main__":
    a=argparse.ArgumentParser();a.add_argument("--out",required=True);a.add_argument("--port",type=int,default=8088);a.add_argument("--pages",type=int,default=2);a.add_argument("--fault",choices=["none","second-page"],default="none");args=a.parse_args()
    s=start(args.out,args.port,args.pages,args.fault)
    print(s.server_address,flush=True)
    try:threading.Event().wait()
    except KeyboardInterrupt:s.shutdown();s.server_close()
