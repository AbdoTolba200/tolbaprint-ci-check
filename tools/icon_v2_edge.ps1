# ICON V2 edge refinement: detect squircle boundary via saturation (colored) pixels,
# excluding neutral gray drop shadow. Prints bbox + edge transition strips.
param(
    [string]$Source = "$PSScriptRoot\icon_work\src_icon.png"
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$cs = @'
using System;
using System.Drawing;
using System.Drawing.Imaging;
using System.Text;
public static class EdgeScan {
    static byte[] buf; static int stride;
    static string Hex(int x, int y) {
        int i = y*stride + x*4;
        return String.Format("#{0:X2}{1:X2}{2:X2}", buf[i+2], buf[i+1], buf[i]);
    }
    public static string Scan(string path) {
        var bmp = new Bitmap(path);
        int w = bmp.Width, h = bmp.Height;
        var d = bmp.LockBits(new Rectangle(0,0,w,h), ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
        stride = d.Stride;
        buf = new byte[stride * h];
        System.Runtime.InteropServices.Marshal.Copy(d.Scan0, buf, 0, buf.Length);
        bmp.UnlockBits(d);
        var sb = new StringBuilder();
        // "artwork pixel": saturated (max-min > 22) or dark (min < 170)
        Func<int,int,bool> art = (x,y) => {
            int i = y*stride + x*4;
            int r = buf[i+2], g = buf[i+1], b = buf[i];
            int mx = Math.Max(r, Math.Max(g,b)), mn = Math.Min(r, Math.Min(g,b));
            return (mx - mn) > 22 || mn < 170;
        };
        int minX=w, minY=h, maxX=-1, maxY=-1;
        for (int y=0; y<h; y++)
            for (int x=0; x<w; x++)
                if (art(x,y)) {
                    if (x<minX) minX=x; if (x>maxX) maxX=x;
                    if (y<minY) minY=y; if (y>maxY) maxY=y;
                }
        sb.AppendFormat("ART bbox: x[{0}..{1}] y[{2}..{3}] size={4}x{5}\n", minX, maxX, minY, maxY, maxX-minX+1, maxY-minY+1);
        // robust per-row/col with 2% threshold to ignore stray antialias specks
        int rowThr = (int)(w*0.02), colThr = (int)(h*0.02);
        int[] rowC = new int[h]; int[] colC = new int[w];
        for (int y=0; y<h; y++) { int rc=0; for (int x=0; x<w; x++) if (art(x,y)) rc++; rowC[y]=rc; }
        for (int x=0; x<w; x++) { int cc=0; for (int y=0; y<h; y++) if (art(x,y)) cc++; colC[x]=cc; }
        int top=-1,bot=-1,left=-1,right=-1;
        for (int y=0; y<h && top<0; y++) if (rowC[y]>=rowThr) top=y;
        for (int y=h-1; y>=0 && bot<0; y--) if (rowC[y]>=rowThr) bot=y;
        for (int x=0; x<w && left<0; x++) if (colC[x]>=colThr) left=x;
        for (int x=w-1; x>=0 && right<0; x--) if (colC[x]>=colThr) right=x;
        sb.AppendFormat("ART2%(row/col): x[{0}..{1}] y[{2}..{3}] size={4}x{5}\n", left, right, top, bot, right-left+1, bot-top+1);
        // transition strips
        sb.Append("LEFT strip y=627 x=40..80: ");
        for (int x=40; x<=80; x+=2) sb.AppendFormat("{0}:{1} ", x, Hex(x,627));
        sb.Append("\nRIGHT strip y=627 x=1160..1200: ");
        for (int x=1160; x<=1200; x+=2) sb.AppendFormat("{0}:{1} ", x, Hex(x,627));
        sb.Append("\nTOP strip x=627 y=40..90: ");
        for (int y=40; y<=90; y+=2) sb.AppendFormat("{0}:{1} ", y, Hex(627,y));
        sb.Append("\nBOT strip x=627 y=1160..1245: ");
        for (int y=1160; y<=1245; y+=2) sb.AppendFormat("{0}:{1} ", y, Hex(627,y));
        sb.Append("\n");
        return sb.ToString();
    }
}
'@
Add-Type -TypeDefinition $cs -ReferencedAssemblies System.Drawing
[EdgeScan]::Scan($Source) | Write-Host
