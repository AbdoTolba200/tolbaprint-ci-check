import pathlib,sys,json,io,http.client,xml.etree.ElementTree as E
from PIL import Image
sys.path.insert(0,str(pathlib.Path(__file__).resolve().parents[1]/"src"))
from document_sources import start
out=pathlib.Path(sys.argv[1]);out.mkdir(parents=True,exist_ok=False)
results=[]
for fault in ("none","second-page"):
    d=out/fault;s=start(d,0,2,fault)
    try:
        def req(method,path,body=None):
            c=http.client.HTTPConnection("127.0.0.1",s.server_address[1],timeout=4);c.request(method,path,body=body);r=c.getresponse();v=r.status,r.getheaders(),r.read();c.close();return v
        status,_,b=req("GET","/eSCL/ScannerCapabilities");assert status==200 and E.fromstring(b).tag.endswith("ScannerCapabilities")
        status,h,_=req("POST","/eSCL/ScanJobs",b"<scan:ScanSettings xmlns:scan='http://schemas.hp.com/imaging/escl/2011/05/03'/>")
        assert status==201;loc=dict(h)["Location"]
        status,_,b=req("GET",loc+"/NextDocument");assert status==200;first=Image.open(io.BytesIO(b));first.load()
        status,_,b=req("GET",loc+"/NextDocument")
        if fault=="second-page":assert status==503
        else:
            assert status==200;second=Image.open(io.BytesIO(b));second.load();assert first.tobytes()!=second.tobytes()
            assert req("GET",loc+"/NextDocument")[0]==404
        assert req("DELETE",loc)[0]==200
        assert req("GET",loc+"/NextDocument")[0]==404
        assert b"ARTICLE BODY ALPHA" in req("GET","/article")[2]
        assert req("GET","/protected")[0]==401 and req("GET","/paywall")[0]==403 and req("GET","/not-found")[0]==404
        results.append({"case":fault,"result":"PASS_RECEIVER_CONTROL","spec_ids":["PUBLIC-CASE","PUBLIC-CASE","PUBLIC-CASE"],"scope":"synthetic HTTP receiver only"})
    except Exception as exc:results.append({"case":fault,"result":"FAIL_RECEIVER_CONTROL","error":repr(exc)})
    finally:s.shutdown();s.server_close()
(out/"results.json").write_text(json.dumps(results,indent=2));print(results)
sys.exit(any(x["result"].startswith("FAIL") for x in results))
