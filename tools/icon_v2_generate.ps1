# ICON V2.1 generator: rebuilds the entire launcher icon pipeline from the source artwork.
# V2.1 seam fix:
#  - BACKGROUND = 70% blend over the #078EFA->#AD89EB brand gradient of a huge-blur color field
#    derived from the artwork itself (squircle interior downscaled to 24px, upscaled back),
#    so the background locally matches the foreground cutout's edge hues (deep navy center,
#    cyan/pink glow hints). Zero white pixels (blur of artwork interior + saturated gradient).
#  - FOREGROUND feather band widened 72 -> 176 source px (~10% -> ~17% of the crop; the
#    safe-zone-mandated content scale leaves 176px as the widest band that keeps the wifi tip
#    fully opaque - the tip sits 176px from the canvas top). Enlarged cutout crop is
#    white/shadow-removed (flood min>=165 & neutral, stronger decontamination).
#  - Content safe-zone scale kept (max radial ~66-70% of canvas diameter).
#  - Legacy squares unchanged from V2.0 (full-bleed crop, flood white removal, transparent corners).
# ASCII-only output. All image work via System.Drawing + LockBits (compiled C#).
param(
    [string]$Source   = "$PSScriptRoot\icon_work\src_icon.png",
    [string]$ResRoot  = "$PSScriptRoot\..\app\src\main\res",
    [string]$FlutterRes = "$PSScriptRoot\..\flutter_ui\.android\app\src\main\res",
    [string]$PreviewDir = "$PSScriptRoot\..\docs\icon_previews"
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$cs = @'
using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;

public static class IconGen {
    // ---- geometry constants measured from the source (1254x1254) ----
    const int CropX = 61, CropY = 69, CropW = 1123, CropH = 1125;      // squircle bounds (shadow excluded) - legacy
    // V2.1 cutout: content bbox (printer+wifi+sheet) (278,180)-(940,900) + 176px margin all around.
    // Margin regions outside the squircle (top corners etc.) are white/shadow -> flood-removed.
    const int CBX0 = 278, CBY0 = 180, CBX1 = 940, CBY1 = 900;
    const int CutMargin = 176;
    const int CutX = CBX0 - CutMargin, CutY = CBY0 - CutMargin;        // 102, 4
    const int CutW = (CBX1 - CBX0) + 2 * CutMargin;                    // 1014
    const int CutH = (CBY1 - CBY0) + 2 * CutMargin;                    // 1072
    const double ContentRadialFraction = 0.312;                        // max radial extent / canvas (~64% diameter)
    static double CtrX() { return (CBX0 + CBX1) / 2.0; }               // 609
    static double CtrY() { return (CBY0 + CBY1) / 2.0; }               // 540
    // source-space max radial of content: bbox corner direction (swirl fragments reach the corner)
    static double ContentRadialSrc() {
        double dx = Math.Max(CBX1 - CtrX(), CtrX() - CBX0);            // 331
        double dy = Math.Max(CBY1 - CtrY(), CtrY() - CBY0);            // 360
        return Math.Max(Math.Sqrt(dx*dx + dy*dy), Math.Sqrt(245.0*245.0 + 360.0*360.0));
    }

    static void ClampRect(Bitmap b, out BitmapData d, out byte[] buf, Rectangle r) {
        d = b.LockBits(r, ImageLockMode.ReadWrite, PixelFormat.Format32bppArgb);
        buf = new byte[d.Stride * r.Height];
        Marshal.Copy(d.Scan0, buf, 0, buf.Length);
    }
    static void Commit(Bitmap b, BitmapData d, byte[] buf, Rectangle r) {
        Marshal.Copy(buf, 0, d.Scan0, buf.Length);
        b.UnlockBits(d);
    }

    // Flood-fill removal of light background (white margins / neutral shadow) from border seeds,
    // then lightness decontamination of the boundary band and alpha feathering.
    // floodMn/floodDiff: pixel floods if min>=floodMn && max-min<floodDiff (or min>=236, any tint).
    // deconShift/deconDen: band alpha factor = clamp01((deconShift - L) / deconDen).
    static void RemoveLightBg(Bitmap master, int floodMn, int floodDiff, int deconShift, int deconDen) {
        int w = master.Width, h = master.Height;
        BitmapData d; byte[] buf;
        ClampRect(master, out d, out buf, new Rectangle(0, 0, w, h));
        int stride = d.Stride;
        Func<int,int,bool> light = (x, y) => {
            int i = y*stride + x*4;
            int b = buf[i], g = buf[i+1], r = buf[i+2];
            int mn = Math.Min(r, Math.Min(g, b));
            int mx = Math.Max(r, Math.Max(g, b));
            return (mn >= floodMn && mx - mn < floodDiff) || mn >= 236;
        };
        var visited = new bool[w*h];
        var queue = new Queue<int>();
        Action<int,int> seed = (x, y) => {
            int idx = y*w + x;
            if (!visited[idx] && light(x, y)) { visited[idx] = true; queue.Enqueue(idx); }
        };
        for (int x = 0; x < w; x++) { seed(x, 0); seed(x, h-1); }
        for (int y = 0; y < h; y++) { seed(0, y); seed(w-1, y); }
        int[] dxs = {1,-1,0,0}, dys = {0,0,1,-1};
        while (queue.Count > 0) {
            int idx = queue.Dequeue();
            int x = idx % w, y = idx / w;
            for (int k = 0; k < 4; k++) {
                int nx = x + dxs[k], ny = y + dys[k];
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                int nidx = ny*w + nx;
                if (!visited[nidx] && light(nx, ny)) { visited[nidx] = true; queue.Enqueue(nidx); }
            }
        }
        var band = new bool[w*h];
        for (int i = 0; i < w*h; i++) if (visited[i]) band[i] = true;
        for (int pass = 0; pass < 3; pass++) {
            var nxt = (bool[])band.Clone();
            for (int y = 0; y < h; y++)
                for (int x = 0; x < w; x++) {
                    if (band[y*w+x]) continue;
                    for (int k = 0; k < 4; k++) {
                        int nx = x+dxs[k], ny = y+dys[k];
                        if (nx>=0 && ny>=0 && nx<w && ny<h && band[ny*w+nx]) { nxt[y*w+x] = true; break; }
                    }
                }
            band = nxt;
        }
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int i = y*stride + x*4, idx = y*w + x;
                if (visited[idx]) { buf[i] = 0; buf[i+1] = 0; buf[i+2] = 0; buf[i+3] = 0; continue; }
                if (band[idx]) {
                    int mn = Math.Min(buf[i+2], Math.Min(buf[i+1], buf[i]));
                    double factor = (deconShift - mn) / (double)deconDen;
                    if (factor < 0) factor = 0; if (factor > 1) factor = 1;
                    buf[i+3] = (byte)(buf[i+3] * factor);
                }
            }
        Commit(master, d, buf, new Rectangle(0, 0, w, h));
        BlurAlpha(master, 2);
    }

    static void BlurAlpha(Bitmap b, int passes) {
        int w = b.Width, h = b.Height;
        for (int p = 0; p < passes; p++) {
            BitmapData d; byte[] buf;
            ClampRect(b, out d, out buf, new Rectangle(0, 0, w, h));
            int stride = d.Stride;
            var srcA = new byte[w*h];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) srcA[y*w+x] = buf[y*stride + x*4 + 3];
            for (int y = 0; y < h; y++)
                for (int x = 0; x < w; x++) {
                    int sum = 0, n = 0;
                    for (int dy = -1; dy <= 1; dy++)
                        for (int dx = -1; dx <= 1; dx++) {
                            int nx = x+dx, ny = y+dy;
                            if (nx>=0 && ny>=0 && nx<w && ny<h) { sum += srcA[ny*w+nx]; n++; }
                        }
                    buf[y*stride + x*4 + 3] = (byte)(sum / n);
                }
            Commit(b, d, buf, new Rectangle(0, 0, w, h));
        }
    }

    public static Bitmap Resize(Bitmap b, int size) {
        var outB = new Bitmap(size, size, PixelFormat.Format32bppArgb);
        using (var g = Graphics.FromImage(outB)) {
            g.InterpolationMode = InterpolationMode.HighQualityBicubic;
            g.SmoothingMode = SmoothingMode.HighQuality;
            g.PixelOffsetMode = PixelOffsetMode.HighQuality;
            g.CompositingQuality = CompositingQuality.HighQuality;
            g.DrawImage(b, new Rectangle(0, 0, size, size), new Rectangle(0, 0, b.Width, b.Height), GraphicsUnit.Pixel);
        }
        return outB;
    }

    // Full-bleed artwork master for legacy icons (unchanged from V2.0).
    public static Bitmap MakeArtMaster(string srcPath) {
        using (var src = new Bitmap(srcPath)) {
            var master = src.Clone(new Rectangle(CropX, CropY, CropW, CropH), PixelFormat.Format32bppArgb);
            RemoveLightBg(master, 200, 18, 240, 90);   // V2.0 tolerances (crop is strictly inside the squircle)
            return master;
        }
    }

    // V2.1 cutout master: enlarged crop incl. regions outside the squircle; stronger flood + decon.
    public static Bitmap MakeCutoutMaster(string srcPath) {
        using (var src = new Bitmap(srcPath)) {
            var cut = src.Clone(new Rectangle(CutX, CutY, CutW, CutH), PixelFormat.Format32bppArgb);
            RemoveLightBg(cut, 165, 35, 220, 55);
            return cut;
        }
    }

    public static Bitmap MakeRound(Bitmap art, int size) {
        var outB = Resize(art, size);
        BitmapData d; byte[] buf;
        ClampRect(outB, out d, out buf, new Rectangle(0, 0, size, size));
        int stride = d.Stride;
        double c = (size - 1) / 2.0, R = size / 2.0;
        for (int y = 0; y < size; y++)
            for (int x = 0; x < size; x++) {
                int i = y*stride + x*4;
                double dist = Math.Sqrt((x-c)*(x-c) + (y-c)*(y-c));
                double a = (R - dist) * 1.4 + 0.5;
                if (a < 0) a = 0; if (a > 1) a = 1;
                buf[i+3] = (byte)(buf[i+3] * a);
            }
        Commit(outB, d, buf, new Rectangle(0, 0, size, size));
        return outB;
    }

    static Bitmap GradientBase(int size) {
        var outB = new Bitmap(size, size, PixelFormat.Format32bppArgb);
        BitmapData d; byte[] buf;
        ClampRect(outB, out d, out buf, new Rectangle(0, 0, size, size));
        int stride = d.Stride;
        double S = size;
        double r0 = 0x07/255.0, g0 = 0x8E/255.0, b0 = 0xFA/255.0;
        double r1 = 0xAD/255.0, g1 = 0x89/255.0, b1 = 0xEB/255.0;
        double gx = 0.50*S, gy = 0.42*S, gr = 0.55*S;
        double gr2 = 0x04/255.0, gg2 = 0x5B/255.0, gb2 = 0xD2/255.0;
        for (int y = 0; y < size; y++)
            for (int x = 0; x < size; x++) {
                int i = y*stride + x*4;
                double t = ((x / (S-1)) + (y / (S-1))) / 2.0;
                double r = r0 + (r1-r0)*t, g = g0 + (g1-g0)*t, b = b0 + (b1-b0)*t;
                double dist = Math.Sqrt((x-gx)*(x-gx) + (y-gy)*(y-gy)) / gr;
                double glow = Math.Exp(-2.0 * dist * dist) * 0.30;
                r = r + (gr2-r)*glow; g = g + (gg2-g)*glow; b = b + (gb2-b)*glow;
                buf[i]   = (byte)Math.Round(b * 255);
                buf[i+1] = (byte)Math.Round(g * 255);
                buf[i+2] = (byte)Math.Round(r * 255);
                buf[i+3] = 255;
            }
        Commit(outB, d, buf, new Rectangle(0, 0, size, size));
        return outB;
    }

    static Bitmap DrawOver(Bitmap under, Bitmap over) {
        var outB = new Bitmap(under.Width, under.Height, PixelFormat.Format32bppArgb);
        using (var g = Graphics.FromImage(outB)) {
            g.CompositingQuality = CompositingQuality.HighQuality;
            g.DrawImage(under, 0, 0, under.Width, under.Height);
            g.DrawImage(over, 0, 0, over.Width, over.Height);
        }
        return outB;
    }

    // Deterministic LockBits downscale: every source pixel bins into the destination cell
    // that contains it; cell value = area average (true box average, no GDI+ quirks).
    static Bitmap BinDownscale(Bitmap src, int target) {
        int sw = src.Width, sh = src.Height;
        var outB = new Bitmap(target, target, PixelFormat.Format32bppArgb);
        BitmapData d, d2; byte[] buf, buf2;
        ClampRect(src, out d, out buf, new Rectangle(0, 0, sw, sh));
        ClampRect(outB, out d2, out buf2, new Rectangle(0, 0, target, target));
        int stride = d.Stride, stride2 = d2.Stride;
        var sumR = new long[target*target]; var sumG = new long[target*target]; var sumB = new long[target*target];
        var countX = new int[target]; var countY = new int[target];
        for (int x = 0; x < sw; x++) { int dx = (int)((long)x * target / sw); if (dx >= target) dx = target-1; countX[dx]++; }
        for (int y = 0; y < sh; y++) { int dy = (int)((long)y * target / sh); if (dy >= target) dy = target-1; countY[dy]++; }
        for (int y = 0; y < sh; y++) {
            int dy = (int)((long)y * target / sh); if (dy >= target) dy = target-1;
            int row = y*stride;
            for (int x = 0; x < sw; x++) {
                int dx = (int)((long)x * target / sw); if (dx >= target) dx = target-1;
                int i = row + x*4, o = dy*target + dx;
                sumB[o] += buf[i]; sumG[o] += buf[i+1]; sumR[o] += buf[i+2];
            }
        }
        for (int y = 0; y < target; y++)
            for (int x = 0; x < target; x++) {
                int o = y*target + x, i2 = y*stride2 + x*4;
                int n = Math.Max(1, countX[x] * countY[y]);
                buf2[i2]   = (byte)(sumB[o] / n);
                buf2[i2+1] = (byte)(sumG[o] / n);
                buf2[i2+2] = (byte)(sumR[o] / n);
                buf2[i2+3] = 255;
            }
        Commit(outB, d2, buf2, new Rectangle(0, 0, target, target));
        src.UnlockBits(d);
        return outB;
    }

    // Bilinear upscale of the tiny color field back to full canvas (smooth huge-blur look).
    static Bitmap UpscaleBilinear(Bitmap small, int size) {
        int sw = small.Width, sh = small.Height;
        var outB = new Bitmap(size, size, PixelFormat.Format32bppArgb);
        BitmapData d, d2; byte[] buf, buf2;
        ClampRect(small, out d, out buf, new Rectangle(0, 0, sw, sh));
        ClampRect(outB, out d2, out buf2, new Rectangle(0, 0, size, size));
        int stride = d.Stride, stride2 = d2.Stride;
        double kx = (sw - 1) / (double)(size - 1), ky = (sh - 1) / (double)(size - 1);
        for (int y = 0; y < size; y++) {
            double fy = y * ky; int y0 = (int)fy; if (y0 > sh-2) y0 = sh-2; if (y0 < 0) y0 = 0;
            double ty = Math.Min(1.0, Math.Max(0.0, fy - y0));
            for (int x = 0; x < size; x++) {
                double fx = x * kx; int x0 = (int)fx; if (x0 > sw-2) x0 = sw-2; if (x0 < 0) x0 = 0;
                double tx = Math.Min(1.0, Math.Max(0.0, fx - x0));
                int i00 = y0*stride + x0*4, i10 = i00+4, i01 = i00+stride, i11 = i01+4;
                int o = y*stride2 + x*4;
                for (int c = 0; c < 4; c++) {
                    double v = (1-ty)*((1-tx)*buf[i00+c] + tx*buf[i10+c]) + ty*((1-tx)*buf[i01+c] + tx*buf[i11+c]);
                    buf2[o+c] = (byte)Math.Round(v);
                }
            }
        }
        Commit(outB, d2, buf2, new Rectangle(0, 0, size, size));
        small.UnlockBits(d);
        return outB;
    }

    static Bitmap Blend(Bitmap a, Bitmap b, double wb) {   // out = (1-wb)*a + wb*b
        int w = a.Width, h = a.Height;
        var outB = new Bitmap(w, h, PixelFormat.Format32bppArgb);
        BitmapData da, db, do_;
        byte[] ba, bb, bo;
        ClampRect(a, out da, out ba, new Rectangle(0, 0, w, h));
        ClampRect(b, out db, out bb, new Rectangle(0, 0, w, h));
        ClampRect(outB, out do_, out bo, new Rectangle(0, 0, w, h));
        for (int i = 0; i < w*h*4; i += 4) {
            bo[i]   = (byte)Math.Round((1-wb)*ba[i]   + wb*bb[i]);
            bo[i+1] = (byte)Math.Round((1-wb)*ba[i+1] + wb*bb[i+1]);
            bo[i+2] = (byte)Math.Round((1-wb)*ba[i+2] + wb*bb[i+2]);
            bo[i+3] = 255;
        }
        Commit(outB, do_, bo, new Rectangle(0, 0, w, h));
        a.UnlockBits(da); b.UnlockBits(db);
        return outB;
    }

    // V2.1 background: brand gradient + artwork-derived blur field (70% field).
    public static Bitmap MakeBackground(int size, Bitmap artMaster) {
        using (var baseB = GradientBase(size))
        using (var artScaled = Resize(artMaster, size))
        using (var composite = DrawOver(baseB, artScaled))
        using (var tiny = BinDownscale(composite, 24))
        using (var field = UpscaleBilinear(tiny, size)) {
            return Blend(baseB, field, 0.70);
        }
    }

    static void ApplyRoundedRectFade(Bitmap b, double cx, double cy, double halfW, double halfH, double radius, double fade) {
        int w = b.Width, h = b.Height;
        BitmapData d; byte[] buf;
        ClampRect(b, out d, out buf, new Rectangle(0, 0, w, h));
        int stride = d.Stride;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int i = y*stride + x*4;
                double qx = Math.Abs(x - cx) - (halfW - radius);
                double qy = Math.Abs(y - cy) - (halfH - radius);
                double ax = Math.Max(qx, 0), ay = Math.Max(qy, 0);
                double dOut = Math.Sqrt(ax*ax + ay*ay) + Math.Min(Math.Max(qx, qy), 0) - radius;
                double inside = -dOut + 0.75;
                double a = inside / fade;
                if (a < 0) a = 0; if (a > 1) a = 1;
                buf[i+3] = (byte)(buf[i+3] * a);
            }
        Commit(b, d, buf, new Rectangle(0, 0, w, h));
    }

    public static Bitmap MakeForeground(Bitmap cutout, int size, bool monochrome) {
        double k = (ContentRadialFraction * size) / ContentRadialSrc();
        double cw = cutout.Width * k, ch = cutout.Height * k;
        var canvas = new Bitmap(size, size, PixelFormat.Format32bppArgb);
        using (var g = Graphics.FromImage(canvas)) {
            g.InterpolationMode = InterpolationMode.HighQualityBicubic;
            g.SmoothingMode = SmoothingMode.HighQuality;
            g.PixelOffsetMode = PixelOffsetMode.HighQuality;
            g.CompositingQuality = CompositingQuality.HighQuality;
            g.DrawImage(cutout, new Rectangle((int)Math.Round((size-cw)/2.0), (int)Math.Round((size-ch)/2.0),
                                              (int)Math.Round(cw), (int)Math.Round(ch)),
                        new Rectangle(0, 0, cutout.Width, cutout.Height), GraphicsUnit.Pixel);
        }
        // feather: rounded-rect mask over the scaled cutout crop; fade band = 176 source px (V2.1)
        double halfW = cw/2.0, halfH = ch/2.0;
        double radius = 0.14 * Math.Max(cw, ch);
        double fade = CutMargin * k;
        ApplyRoundedRectFade(canvas, size/2.0, size/2.0, halfW, halfH, radius, fade);
        if (monochrome) {
            BitmapData d; byte[] buf;
            ClampRect(canvas, out d, out buf, new Rectangle(0, 0, size, size));
            int stride = d.Stride;
            for (int y = 0; y < size; y++)
                for (int x = 0; x < size; x++) {
                    int i = y*stride + x*4;
                    double lum = 0.299*buf[i+2] + 0.587*buf[i+1] + 0.114*buf[i];
                    double a = (lum - 40.0) / 215.0;
                    if (a < 0) a = 0; if (a > 1) a = 1;
                    buf[i] = 255; buf[i+1] = 255; buf[i+2] = 255;
                    buf[i+3] = (byte)(buf[i+3] * a);
                }
            Commit(canvas, d, buf, new Rectangle(0, 0, size, size));
        }
        return canvas;
    }

    public static void SavePng(Bitmap b, string path) {
        var dir = Path.GetDirectoryName(path);
        if (!string.IsNullOrEmpty(dir) && !Directory.Exists(dir)) Directory.CreateDirectory(dir);
        b.Save(path, ImageFormat.Png);
    }

    // ---- previews ----
    static void MaskCircle(Bitmap b) {
        int w = b.Width; BitmapData d; byte[] buf;
        ClampRect(b, out d, out buf, new Rectangle(0, 0, w, w));
        int stride = d.Stride;
        double c = (w-1)/2.0, R = w/3.0;   // launcher circle: diameter = 2/3 of canvas (72dp of 108dp)
        for (int y = 0; y < w; y++)
            for (int x = 0; x < w; x++) {
                int i = y*stride + x*4;
                double dist = Math.Sqrt((x-c)*(x-c) + (y-c)*(y-c));
                double a = (R - dist) * 1.4 + 0.5;
                if (a < 0) a = 0; if (a > 1) a = 1;
                buf[i+3] = (byte)(buf[i+3] * a);
            }
        Commit(b, d, buf, new Rectangle(0, 0, w, w));
    }

    static void MaskRounded(Bitmap b, double radiusFraction) {
        int w = b.Width; BitmapData d; byte[] buf;
        ClampRect(b, out d, out buf, new Rectangle(0, 0, w, w));
        int stride = d.Stride;
        double half = w/3.0, c = (w-1)/2.0;
        double radius = half * 2 * radiusFraction;
        for (int y = 0; y < w; y++)
            for (int x = 0; x < w; x++) {
                int i = y*stride + x*4;
                double qx = Math.Abs(x - c) - (half - radius);
                double qy = Math.Abs(y - c) - (half - radius);
                double ax = Math.Max(qx, 0), ay = Math.Max(qy, 0);
                double dOut = Math.Sqrt(ax*ax + ay*ay) + Math.Min(Math.Max(qx, qy), 0) - radius;
                double a = (-dOut) * 1.4 + 0.5;
                if (a < 0) a = 0; if (a > 1) a = 1;
                buf[i+3] = (byte)(buf[i+3] * a);
            }
        Commit(b, d, buf, new Rectangle(0, 0, w, w));
    }

    static void MaskSquircle(Bitmap b) {
        int w = b.Width; BitmapData d; byte[] buf;
        ClampRect(b, out d, out buf, new Rectangle(0, 0, w, w));
        int stride = d.Stride;
        double a = w/3.0, c = (w-1)/2.0;
        const double n = 5.0;
        for (int y = 0; y < w; y++)
            for (int x = 0; x < w; x++) {
                int i = y*stride + x*4;
                double nx = Math.Pow(Math.Abs(x - c)/a, n);
                double ny = Math.Pow(Math.Abs(y - c)/a, n);
                double v = nx + ny;
                double m = Math.Pow(v, 1.0/n);
                double alpha = (1.0 - m) * a * 2.0;
                if (alpha < 0) alpha = 0; if (alpha > 1) alpha = 1;
                buf[i+3] = (byte)(buf[i+3] * alpha);
            }
        Commit(b, d, buf, new Rectangle(0, 0, w, w));
    }

    public static void MakePreviews(string srcPath, string previewDir) {
        int S = 512;
        Directory.CreateDirectory(previewDir);
        using (var art = MakeArtMaster(srcPath)) {
            using (var leg = Resize(art, S)) { SavePng(leg, Path.Combine(previewDir, "preview_legacy.png")); }
            using (var bg = MakeBackground(S, art))
            using (var cut = MakeCutoutMaster(srcPath))
            using (var fg = MakeForeground(cut, S, false))
            using (var mono = MakeForeground(cut, S, true)) {
                using (var c = DrawOver(bg, fg)) { MaskCircle(c); SavePng(c, Path.Combine(previewDir, "preview_circle.png")); }
                using (var r = DrawOver(bg, fg)) { MaskRounded(r, 0.16); SavePng(r, Path.Combine(previewDir, "preview_rounded.png")); }
                using (var s = DrawOver(bg, fg)) { MaskSquircle(s); SavePng(s, Path.Combine(previewDir, "preview_squircle.png")); }
                using (var t = DrawOver(bg, mono)) { MaskCircle(t); SavePng(t, Path.Combine(previewDir, "preview_themed.png")); }
            }
        }
    }
}
'@
Add-Type -TypeDefinition $cs -ReferencedAssemblies System.Drawing

$sw = [System.Diagnostics.Stopwatch]::StartNew()
$artMaster = [IconGen]::MakeArtMaster($Source)
Write-Host ("art master: {0}x{1} ({2}s)" -f $artMaster.Width, $artMaster.Height, [int]$sw.Elapsed.TotalSeconds)
$cutout = [IconGen]::MakeCutoutMaster($Source)
Write-Host ("cutout master: {0}x{1} ({2}s)" -f $cutout.Width, $cutout.Height, [int]$sw.Elapsed.TotalSeconds)

$legacy = @{ 'mipmap-mdpi' = 48; 'mipmap-hdpi' = 72; 'mipmap-xhdpi' = 96; 'mipmap-xxhdpi' = 144; 'mipmap-xxxhdpi' = 192 }
$adaptive = @{ 'mipmap-mdpi' = 108; 'mipmap-hdpi' = 162; 'mipmap-xhdpi' = 216; 'mipmap-xxhdpi' = 324; 'mipmap-xxxhdpi' = 432 }

# remove any webp collisions
Get-ChildItem -Path $ResRoot -Recurse -Filter 'ic_launcher*.webp' -File -ErrorAction SilentlyContinue | ForEach-Object {
    Write-Host "removing webp collision: $($_.FullName)"
    $_.Delete()
}

foreach ($entry in $legacy.GetEnumerator()) {
    $dir = Join-Path $ResRoot $entry.Key
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    $size = $entry.Value
    $sq = [IconGen]::Resize($artMaster, $size)
    [IconGen]::SavePng($sq, (Join-Path $dir 'ic_launcher.png')); $sq.Dispose()
    $rd = [IconGen]::MakeRound($artMaster, $size)
    [IconGen]::SavePng($rd, (Join-Path $dir 'ic_launcher_round.png')); $rd.Dispose()
}
Write-Host "legacy squares done ($([int]$sw.Elapsed.TotalSeconds)s)"

foreach ($entry in $adaptive.GetEnumerator()) {
    $dir = Join-Path $ResRoot $entry.Key
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    $size = $entry.Value
    $bg = [IconGen]::MakeBackground($size, $artMaster)
    [IconGen]::SavePng($bg, (Join-Path $dir 'ic_launcher_background.png')); $bg.Dispose()
    $fg = [IconGen]::MakeForeground($cutout, $size, $false)
    [IconGen]::SavePng($fg, (Join-Path $dir 'ic_launcher_foreground.png')); $fg.Dispose()
    $mo = [IconGen]::MakeForeground($cutout, $size, $true)
    [IconGen]::SavePng($mo, (Join-Path $dir 'ic_launcher_monochrome.png')); $mo.Dispose()
}
$artMaster.Dispose(); $cutout.Dispose()
Write-Host "adaptive layers done ($([int]$sw.Elapsed.TotalSeconds)s)"

# flutter_ui/.android legacy copies (same resource names)
if (Test-Path (Split-Path $FlutterRes -Parent)) {
    foreach ($entry in $legacy.GetEnumerator()) {
        $srcFile = Join-Path $ResRoot "$($entry.Key)\ic_launcher.png"
        $dstDir = Join-Path $FlutterRes $entry.Key
        New-Item -ItemType Directory -Force -Path $dstDir | Out-Null
        Copy-Item $srcFile (Join-Path $dstDir 'ic_launcher.png') -Force
        $srcRound = Join-Path $ResRoot "$($entry.Key)\ic_launcher_round.png"
        if (Test-Path $srcRound) { Copy-Item $srcRound (Join-Path $dstDir 'ic_launcher_round.png') -Force }
    }
    Write-Host "flutter_ui/.android icons synced"
} else {
    Write-Host "flutter_ui/.android res not found; skipped"
}

[IconGen]::MakePreviews($Source, $PreviewDir)
Write-Host "previews done ($([int]$sw.Elapsed.TotalSeconds)s)"
Write-Host "GENERATE OK"
