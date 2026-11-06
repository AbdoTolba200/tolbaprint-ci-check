# Probe: isolate the MakeBackground failure step.
param(
    [string]$Source = "$PSScriptRoot\icon_work\src_icon.png"
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
. { } # no-op
$cs = @'
using System;
using System.Drawing;
using System.Drawing.Imaging;
using System.Runtime.InteropServices;
public static class ProbeGen {
    public static Bitmap GradientBase(int size) {
        var outB = new Bitmap(size, size, PixelFormat.Format32bppArgb);
        var d = outB.LockBits(new Rectangle(0,0,size,size), ImageLockMode.ReadWrite, PixelFormat.Format32bppArgb);
        var buf = new byte[d.Stride * size];
        for (int i = 0; i < buf.Length; i += 4) { buf[i]=100; buf[i+1]=150; buf[i+2]=200; buf[i+3]=255; }
        System.Runtime.InteropServices.Marshal.Copy(buf, 0, d.Scan0, buf.Length);
        outB.UnlockBits(d);
        return outB;
    }
    public static Bitmap Resize(Bitmap b, int size) {
        var outB = new Bitmap(size, size, PixelFormat.Format32bppArgb);
        using (var g = Graphics.FromImage(outB)) {
            g.InterpolationMode = System.Drawing.Drawing2D.InterpolationMode.HighQualityBicubic;
            g.DrawImage(b, new Rectangle(0, 0, size, size), new Rectangle(0, 0, b.Width, b.Height), GraphicsUnit.Pixel);
        }
        return outB;
    }
    public static Bitmap DrawOver(Bitmap under, Bitmap over) {
        var outB = new Bitmap(under.Width, under.Height, PixelFormat.Format32bppArgb);
        using (var g = Graphics.FromImage(outB)) {
            g.DrawImage(under, 0, 0, under.Width, under.Height);
            g.DrawImage(over, 0, 0, over.Width, over.Height);
        }
        return outB;
    }
    public static Bitmap HugeBlur(Bitmap src, int target) {
        var cur = (Bitmap)src.Clone();
        int step = 0;
        while (cur.Width > target * 2) {
            int n = Math.Max(target, cur.Width / 2);
            var nxt = Resize(cur, n);
            Console.WriteLine("blur step {0}: {1}->{2}", step++, cur.Width, n);
            cur.Dispose(); cur = nxt;
        }
        var fin = Resize(cur, target);
        cur.Dispose();
        return fin;
    }
    public static Bitmap Blend(Bitmap a, Bitmap b, double wb) {
        int w = a.Width, h = a.Height;
        var outB = new Bitmap(w, h, PixelFormat.Format32bppArgb);
        var da = a.LockBits(new Rectangle(0,0,w,h), ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
        var db = b.LockBits(new Rectangle(0,0,w,h), ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
        var dou = outB.LockBits(new Rectangle(0,0,w,h), ImageLockMode.WriteOnly, PixelFormat.Format32bppArgb);
        var ba = new byte[da.Stride*h]; var bb = new byte[db.Stride*h]; var bo = new byte[dou.Stride*h];
        System.Runtime.InteropServices.Marshal.Copy(da.Scan0, ba, 0, ba.Length);
        System.Runtime.InteropServices.Marshal.Copy(db.Scan0, bb, 0, bb.Length);
        for (int i = 0; i < w*h*4; i += 4) {
            bo[i]   = (byte)Math.Round((1-wb)*ba[i]   + wb*bb[i]);
            bo[i+1] = (byte)Math.Round((1-wb)*ba[i+1] + wb*bb[i+1]);
            bo[i+2] = (byte)Math.Round((1-wb)*ba[i+2] + wb*bb[i+2]);
            bo[i+3] = 255;
        }
        System.Runtime.InteropServices.Marshal.Copy(bo, 0, dou.Scan0, bo.Length);
        outB.UnlockBits(dou); a.UnlockBits(da); b.UnlockBits(db);
        return outB;
    }
    public static string Run(int size, string artPath) {
        var sb = new System.Text.StringBuilder();
        using (var art = new Bitmap(artPath)) {
            sb.AppendLine("art loaded");
            using (var baseB = GradientBase(size)) {
                sb.AppendLine("gradient ok");
                using (var artScaled = Resize(art, size)) {
                    sb.AppendLine("artScaled ok");
                    using (var composite = DrawOver(baseB, artScaled)) {
                        sb.AppendLine("composite ok");
                        using (var field = HugeBlur(composite, 24)) {
                            sb.AppendLine("field ok");
                            using (var outB = Blend(baseB, field, 0.70)) {
                                sb.AppendFormat("blend ok {0}x{1}", outB.Width, outB.Height);
                            }
                        }
                    }
                }
            }
        }
        return sb.ToString();
    }
}
'@
Add-Type -TypeDefinition $cs -ReferencedAssemblies System.Drawing
[ProbeGen]::Run(108, $Source) | Write-Host
