"""Independent payload inspection: pypdf for PDF and libcups for PWG raster.
PWG is decoded by libcups (not the TolbaPrint renderer). Bounded input/rows/pages.
"""
import argparse,ctypes as C,ctypes.util,hashlib,json,os,pathlib
U=C.c_uint; F=C.c_float
def fields(names,typ):return [(n,typ) for n in names.split()]
class Header(C.Structure):
    _fields_=fields("MediaClass MediaColor MediaType OutputType",C.c_char*64)+fields("AdvanceDistance AdvanceMedia Collate CutMedia Duplex",U)+[("HWResolution",U*2),("ImagingBoundingBox",U*4)]+fields("InsertSheet Jog LeadingEdge",U)+[("Margins",U*2)]+fields("ManualFeed MediaPosition MediaWeight MirrorPrint NegativePrint NumCopies Orientation OutputFaceUp",U)+[("PageSize",U*2)]+fields("Separations TraySwitch Tumble cupsWidth cupsHeight cupsMediaType cupsBitsPerColor cupsBitsPerPixel cupsBytesPerLine cupsColorOrder cupsColorSpace cupsCompression cupsRowCount cupsRowFeed cupsRowStep cupsNumColors",U)+[("cupsBorderlessScalingFactor",F),("cupsPageSize",F*2),("cupsImagingBBox",F*4),("cupsInteger",U*16),("cupsReal",F*16),("cupsString",(C.c_char*64)*16)]+fields("cupsMarkerType cupsRenderingIntent cupsPageSizeName",C.c_char*64)
def cups():
    lib=C.CDLL(C.util.find_library("cups") or "libcups.so.2")
    for name,args,ret in [
        ("cupsRasterOpen",[C.c_int,C.c_int],C.c_void_p),
        ("cupsRasterClose",[C.c_void_p],None),
        ("cupsRasterReadHeader2",[C.c_void_p,C.POINTER(Header)],U),
        ("cupsRasterReadPixels",[C.c_void_p,C.c_void_p,U],U),
        ("cupsRasterWriteHeader2",[C.c_void_p,C.POINTER(Header)],U),
        ("cupsRasterWritePixels",[C.c_void_p,C.c_void_p,U],U),
    ]:
        fn=getattr(lib,name);fn.argtypes=args;fn.restype=ret
    return lib
def raster(p, outdir=None):
    lib=cups();fd=os.open(p,os.O_RDONLY);ptr=lib.cupsRasterOpen(fd,0)
    if not ptr:os.close(fd);raise ValueError("libcups cannot open raster")
    pages=[]
    try:
        while len(pages)<200:
            h=Header()
            if not lib.cupsRasterReadHeader2(ptr,C.byref(h)):break
            n,w,height=int(h.cupsBytesPerLine),int(h.cupsWidth),int(h.cupsHeight)
            if not(0<n<=4_000_000 and 0<w<=100_000 and 0<height<=100_000 and n*height<=128_000_000):raise ValueError("raster page outside bounded limits")
            buf=C.create_string_buffer(n);digest=hashlib.sha256();pixels=bytearray() if outdir else None
            for _ in range(height):
                if lib.cupsRasterReadPixels(ptr,buf,n)!=n:raise ValueError("truncated raster pixels")
                digest.update(buf.raw)
                if pixels is not None:pixels.extend(buf.raw)
            page=dict(index=len(pages)+1,width=w,height=height,dpi=list(h.HWResolution),bytes_per_line=n,bits_per_color=h.cupsBitsPerColor,bits_per_pixel=h.cupsBitsPerPixel,colorspace=h.cupsColorSpace,colors=h.cupsNumColors,color_order=h.cupsColorOrder,copies=h.NumCopies,duplex=bool(h.Duplex),tumble=bool(h.Tumble),pixels_sha256=digest.hexdigest())
            if pixels is not None and h.cupsColorOrder==0 and h.cupsBitsPerColor==8 and h.cupsBitsPerPixel in (8,24) and n==w*(h.cupsBitsPerPixel//8):
                from PIL import Image
                path=pathlib.Path(outdir)/f"raster-{len(pages)+1}.png";path.parent.mkdir(parents=True,exist_ok=True)
                Image.frombytes("RGB" if h.cupsBitsPerPixel==24 else "L",(w,height),bytes(pixels)).save(path)
                page["preview"]=str(path)
            pages.append(page)
        if not pages:raise ValueError("no decodable raster pages")
        if len(pages)>=200:raise ValueError("page limit exceeded")
        return pages
    finally:lib.cupsRasterClose(ptr);os.close(fd)
def make_raster_control(path):
    lib=cups();fd=os.open(path,os.O_CREAT|os.O_WRONLY|os.O_TRUNC,0o600);r=lib.cupsRasterOpen(fd,3)
    if not r:raise RuntimeError("cannot create PWG")
    try:
        for shade in (20,180):
            h=Header();h.MediaClass=b"PwgRaster";h.cupsWidth=16;h.cupsHeight=12;h.cupsBitsPerColor=8;h.cupsBitsPerPixel=8;h.cupsBytesPerLine=16;h.cupsColorSpace=18;h.cupsNumColors=1;h.HWResolution[:]=(300,300);h.NumCopies=1
            assert lib.cupsRasterWriteHeader2(r,C.byref(h))
            for i in range(12):
                buf=C.create_string_buffer(bytes([shade+i])*16)
                assert lib.cupsRasterWritePixels(r,buf,16)==16
    finally:lib.cupsRasterClose(r);os.close(fd)
def inspect(p,out):
    p=pathlib.Path(p)
    if p.stat().st_size>128_000_000:raise ValueError("input exceeds limit")
    with p.open("rb") as f:magic=f.read(8)
    if magic.startswith(b"%PDF"):
        from pypdf import PdfReader
        r=PdfReader(p,strict=True)
        if r.is_encrypted:raise ValueError("encrypted PDF")
        pages=[{"index":i+1,"width_pt":float(page.mediabox.width),"height_pt":float(page.mediabox.height),"text":page.extract_text()[:500]} for i,page in enumerate(r.pages)]
        fmt="pdf"
    elif magic[:4] in (b"RaS2",b"2SaR"):
        fmt="pwg_or_cups_v2_raster";pages=raster(p,out)
    else:raise ValueError("unrecognized/unsupported format; not accepted")
    return dict(file=p.name,bytes=p.stat().st_size,sha256=hashlib.sha256(p.read_bytes()).hexdigest(),format=fmt,pages=pages)
if __name__=="__main__":
    a=argparse.ArgumentParser();a.add_argument("file");a.add_argument("--outdir");a.add_argument("--make-control",action="store_true");args=a.parse_args()
    if args.make_control:make_raster_control(args.file)
    print(json.dumps(inspect(args.file,args.outdir),ensure_ascii=False,indent=2))
