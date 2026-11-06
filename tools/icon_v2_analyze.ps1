# ICON V2 analysis: find the artwork bounding box (non-white region) of the source PNG.
# Uses LockBits via compiled C# for speed. ASCII-only output.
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
public static class IconScan {
    public static string Scan(string path) {
        var bmp = new Bitmap(path);
        int w = bmp.Width, h = bmp.Height;
        var d = bmp.LockBits(new Rectangle(0,0,w,h), ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
        var buf = new byte[d.Stride * h];
        System.Runtime.InteropServices.Marshal.Copy(d.Scan0, buf, 0, buf.Length);
        int stride = d.Stride;
        bmp.UnlockBits(d);
        var sb = new StringBuilder();
        sb.AppendFormat("SOURCE {0}x{1}\n", w, h);
        foreach (int th in new int[]{235, 245, 252}) {
            int minX=w, minY=h, maxX=-1, maxY=-1;
            for (int y=0; y<h; y++) {
                int row = y*stride;
                for (int x=0; x<w; x++) {
                    int i = row + x*4;
                    int b = buf[i], g = buf[i+1], r = buf[i+2];
                    if (!(r>=th && g>=th && b>=th)) {
                        if (x<minX) minX=x;
                        if (x>maxX) maxX=x;
                        if (y<minY) minY=y;
                        if (y>maxY) maxY=y;
                    }
                }
            }
            sb.AppendFormat("TH{0}: x[{1}..{2}] y[{3}..{4}] size={5}x{6}\n",
                th, minX, maxX, minY, maxY, maxX-minX+1, maxY-minY+1);
        }
        // Strong content profile: pixel "strong" if min(r,g,b) < 200 (colored/dark, excludes light shadow).
        // First row/col (from each edge) whose strong-count >= 3% of the dimension.
        int[] rowStrong = new int[h];
        int[] colStrong = new int[w];
        for (int y=0; y<h; y++) {
            int row = y*stride;
            for (int x=0; x<w; x++) {
                int i = row + x*4;
                int mn = Math.Min(buf[i], Math.Min(buf[i+1], buf[i+2]));
                if (mn < 200) { rowStrong[y]++; colStrong[x]++; }
            }
        }
        int rowThr = (int)(w * 0.03);
        int colThr = (int)(h * 0.03);
        int top=-1, bot=-1, left=-1, right=-1;
        for (int y=0; y<h && top<0; y++) if (rowStrong[y] >= rowThr) top = y;
        for (int y=h-1; y>=0 && bot<0; y--) if (rowStrong[y] >= rowThr) bot = y;
        for (int x=0; x<w && left<0; x++) if (colStrong[x] >= colThr) left = x;
        for (int x=w-1; x>=0 && right<0; x--) if (colStrong[x] >= colThr) right = x;
        sb.AppendFormat("STRONG(3%): x[{0}..{1}] y[{2}..{3}] size={4}x{5}\n",
            left, right, top, bot, right-left+1, bot-top+1);
        // Row strong counts near edges (shadow detection): rows every 8px from edges to 120px in.
        sb.Append("ROWS top/bottom strong counts: ");
        for (int y=0; y<120; y+=16) sb.AppendFormat("y{0}={1} y{2}={3}; ", y, rowStrong[y], h-1-y, rowStrong[h-1-y]);
        sb.Append("\n");
        // Sample colors: corners, mid-edges, just-inside suspected squircle corners, below bottom edge.
        Action<int,int,string> px = (x,y,tag) => {
            int i = y*stride + x*4;
            sb.AppendFormat("{0}@({1},{2})=#{3:X2}{4:X2}{5:X2} ", tag, x, y, buf[i+2], buf[i+1], buf[i]);
        };
        px(0,0,"cornerTL"); px(w-1,0,"cornerTR"); px(0,h-1,"cornerBL"); px(w-1,h-1,"cornerBR");
        px(w/2,0,"midTop"); px(w/2,h-1,"midBot"); px(0,h/2,"midLeft"); px(w-1,h/2,"midRight");
        px(left, top, "strongTL"); px(right, bot, "strongBR");
        px(left, (top+bot)/2, "strongMidLeft"); px(right, (top+bot)/2, "strongMidRight");
        px((left+right)/2, top, "strongMidTop"); px((left+right)/2, bot, "strongMidBot");
        // sample 10px outside strong box mid-edges (possible shadow)
        px((left+right)/2, Math.Min(h-1, bot+12), "belowBot");
        px(Math.Max(0,left-12), (top+bot)/2, "leftOfMidLeft");
        sb.Append("\n");
        return sb.ToString();
    }
}
'@
Add-Type -TypeDefinition $cs -ReferencedAssemblies System.Drawing
[IconScan]::Scan($Source) | Write-Host
