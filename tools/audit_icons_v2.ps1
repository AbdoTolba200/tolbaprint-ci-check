# ICON V2 audit: verifies the rebuilt launcher icon pipeline.
# Checks legacy squares, adaptive layers (background/foreground/monochrome), XML wiring,
# color fallback, manifest refs, webp collisions, previews, flutter_ui copies.
# Prints per-check lines and ends with "AUDIT V2 FAILURES: N". ASCII-only.
param(
    [string]$ResRoot    = "$PSScriptRoot\..\app\src\main\res",
    [string]$Manifest   = "$PSScriptRoot\..\app\src\main\AndroidManifest.xml",
    [string]$PreviewDir = "$PSScriptRoot\..\docs\icon_previews",
    [string]$FlutterRes = "$PSScriptRoot\..\flutter_ui\.android\app\src\main\res"
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$script:failures = 0
$script:warnings = 0
function Fail([string]$msg)  { $script:failures++; Write-Host "FAIL: $msg" }
function Warn([string]$msg)  { $script:warnings++; Write-Host "WARN: $msg" }
function Pass([string]$msg)  { Write-Host "ok  : $msg" }

$cs = @'
using System;
using System.Drawing;
using System.Drawing.Imaging;
using System.Runtime.InteropServices;

public static class AuditPx {
    public static string Probe(string path, int mode) {
        // mode 0: corner+ring/white checks for legacy icons
        // mode 1: background layer: white pixel scan + corner saturation
        // mode 2: foreground layer: corner alpha, core-content radial, opaque extent
        // mode 3: monochrome: white purity + radial
        try {
            using (var b = new Bitmap(path)) {
                if (b.PixelFormat != PixelFormat.Format32bppArgb)
                    return String.Format("FMT {0}", b.PixelFormat);
                int w = b.Width, h = b.Height;
                var d = b.LockBits(new Rectangle(0,0,w,h), ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
                var buf = new byte[d.Stride * h];
                Marshal.Copy(d.Scan0, buf, 0, buf.Length);
                int stride = d.Stride;
                b.UnlockBits(d);
                var sb = new System.Text.StringBuilder();
                if (mode == 0) {
                    // corner window scales with density: the artwork squircle corner curve
                    // approaches ~103px (source px) of the image corner, so a fixed 12px
                    // window would hit legitimate opaque artwork at small sizes.
                    int cw = Math.Max(3, (int)Math.Round(w * 0.033));
                    int ch = Math.Max(3, (int)Math.Round(h * 0.033));
                    int cornerMaxA = 0;
                    foreach (var c in new int[]{0, w-cw}) foreach (var r in new int[]{0, h-ch})
                        for (int y = r; y < r+ch; y++) for (int x = c; x < c+cw; x++)
                            cornerMaxA = Math.Max(cornerMaxA, buf[y*stride + x*4 + 3]);
                    sb.AppendFormat("CORNER_A {0} ", cornerMaxA);
                    // border ring (2px): opaque pixels must not be near-white
                    int badRing = 0;
                    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                        if (x >= 2 && x < w-2 && y >= 2 && y < h-2) continue;
                        int i = y*stride + x*4;
                        if (buf[i+3] > 200) {
                            int mn = Math.Min(buf[i+2], Math.Min(buf[i+1], buf[i]));
                            if (mn >= 235) badRing++;
                        }
                    }
                    sb.AppendFormat("RING_WHITE {0}", badRing);
                } else if (mode == 1) {
                    int whitePixels = 0, cornerBad = 0;
                    int[] cs = {0, w-1};
                    int[] rs = {0, h-1};
                    foreach (int c in cs) foreach (int r in rs) {
                        int i = r*stride + c*4;
                        int mn = Math.Min(buf[i+2], Math.Min(buf[i+1], buf[i]));
                        int mx = Math.Max(buf[i+2], Math.Max(buf[i+1], buf[i]));
                        if (mx - mn < 30) cornerBad++;
                    }
                    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                        int i = y*stride + x*4;
                        int mn = Math.Min(buf[i+2], Math.Min(buf[i+1], buf[i]));
                        if (mn >= 250) whitePixels++;
                    }
                    sb.AppendFormat("WHITE_PX {0} CORNER_NEUTRAL {1}", whitePixels, cornerBad);
                } else if (mode == 2 || mode == 3) {
                    double cx = (w-1)/2.0, cy = (h-1)/2.0;
                    double maxCoreRadial = 0, maxOpaqueRadial = 0;
                    int cornerA = 0, badMono = 0, coreCount = 0;
                    int[] cs = {0, w-1}; int[] rs = {0, h-1};
                    foreach (int c in cs) foreach (int r in rs) {
                        cornerA = Math.Max(cornerA, buf[r*stride + c*4 + 3]);
                    }
                    double boxLimit = 0.39 * w;   // opaque pixels must stay within central 78%
                    int outsideBox = 0;
                    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                        int i = y*stride + x*4;
                        int a = buf[i+3];
                        if (a == 0) continue;
                        double dist = Math.Sqrt((x-cx)*(x-cx) + (y-cy)*(y-cy));
                        if (a > 128) {
                            if (dist > maxOpaqueRadial) maxOpaqueRadial = dist;
                            if (Math.Abs(x-cx) > boxLimit || Math.Abs(y-cy) > boxLimit) outsideBox++;
                        }
                        int rC = buf[i+2], gC = buf[i+1], bC = buf[i];
                        int mn = Math.Min(rC, Math.Min(gC, bC));
                        int mx = Math.Max(rC, Math.Max(gC, bC));
                        if (mode == 2) {
                            if (a > 200 && (mx - mn > 22 || mn < 170)) {
                                coreCount++;
                                if (dist > maxCoreRadial) maxCoreRadial = dist;
                            }
                        } else {
                            if (a > 200) {
                                if (mn < 245 || mx - mn > 8) badMono++;
                                if (dist > maxCoreRadial) maxCoreRadial = dist;
                            }
                        }
                    }
                    sb.AppendFormat("CORNER_A {0} CORE_RADIAL {1:F1} OPAQUE_RADIAL {2:F2} CORE_N {3} OUT_BOX {4} BAD_MONO {5}",
                        cornerA, maxCoreRadial, maxOpaqueRadial, coreCount, outsideBox, badMono);
                }
                return sb.ToString();
            }
        } catch (Exception ex) { return "ERR " + ex.Message; }
    }
}
'@
Add-Type -TypeDefinition $cs -ReferencedAssemblies System.Drawing

$legacySizes = @{ 'mipmap-mdpi' = 48; 'mipmap-hdpi' = 72; 'mipmap-xhdpi' = 96; 'mipmap-xxhdpi' = 144; 'mipmap-xxxhdpi' = 192 }
$adaptiveSizes = @{ 'mipmap-mdpi' = 108; 'mipmap-hdpi' = 162; 'mipmap-xhdpi' = 216; 'mipmap-xxhdpi' = 324; 'mipmap-xxxhdpi' = 432 }

Write-Host "=== 1. legacy launcher squares ==="
foreach ($entry in $legacySizes.GetEnumerator()) {
    $dir = $entry.Key; $size = $entry.Value
    foreach ($name in 'ic_launcher.png', 'ic_launcher_round.png') {
        $p = Join-Path $ResRoot "$dir\$name"
        if (-not (Test-Path $p)) { Fail "missing $dir/$name"; continue }
        $img = [System.Drawing.Bitmap]::FromFile($p)
        $fmtOk = ($img.PixelFormat -eq [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
        $dimOk = ($img.Width -eq $size -and $img.Height -eq $size)
        $img.Dispose()
        if (-not $dimOk) { Fail "$dir/$name wrong dims (want ${size}x${size})"; continue }
        if (-not $fmtOk) { Fail "$dir/$name not 32bpp ARGB" }
        $probe = [AuditPx]::Probe($p, 0)
        $cornerA = [int]($probe -replace '.*CORNER_A (\d+).*', '$1')
        $ringW = [int]($probe -replace '.*RING_WHITE (\d+).*', '$1')
        if ($cornerA -gt 0) { Fail "$dir/$name corner alpha leak ($cornerA)" } else { Pass "$dir/$name ${size}px corners transparent" }
        if ($ringW -gt 0) { Fail "$dir/$name has $ringW near-white opaque pixels in border ring" }
    }
}

Write-Host "=== 2. adaptive background layers (no white anywhere) ==="
foreach ($entry in $adaptiveSizes.GetEnumerator()) {
    $dir = $entry.Key; $size = $entry.Value
    $p = Join-Path $ResRoot "$dir\ic_launcher_background.png"
    if (-not (Test-Path $p)) { Fail "missing $dir/ic_launcher_background.png"; continue }
    $img = [System.Drawing.Bitmap]::FromFile($p); $dimOk = ($img.Width -eq $size -and $img.Height -eq $size); $img.Dispose()
    if (-not $dimOk) { Fail "$dir background wrong dims (want ${size}x${size})"; continue }
    $probe = [AuditPx]::Probe($p, 1)
    $whitePx = [int]($probe -replace '.*WHITE_PX (\d+).*', '$1')
    $cornerNeutral = [int]($probe -replace '.*CORNER_NEUTRAL (\d+).*', '$1')
    if ($whitePx -gt 0) { Fail "$dir background has $whitePx pure-white pixels" } else { Pass "$dir background ${size}px zero white" }
    if ($cornerNeutral -gt 0) { Fail "$dir background corners not gradient-saturated ($cornerNeutral of 4)" }
}

Write-Host "=== 3. adaptive foreground layers (safe zone + no corner seams) ==="
foreach ($entry in $adaptiveSizes.GetEnumerator()) {
    $dir = $entry.Key; $size = $entry.Value
    $p = Join-Path $ResRoot "$dir\ic_launcher_foreground.png"
    if (-not (Test-Path $p)) { Fail "missing $dir/ic_launcher_foreground.png"; continue }
    $img = [System.Drawing.Bitmap]::FromFile($p); $dimOk = ($img.Width -eq $size -and $img.Height -eq $size); $img.Dispose()
    if (-not $dimOk) { Fail "$dir foreground wrong dims (want ${size}x${size})"; continue }
    $probe = [AuditPx]::Probe($p, 2)
    $cornerA = [int]($probe -replace '.*CORNER_A (\d+).*', '$1')
    $coreRadial = [double]($probe -replace '.*CORE_RADIAL ([\d.]+).*', '$1')
    $coreN = [int]($probe -replace '.*CORE_N (\d+).*', '$1')
    $outBox = [int]($probe -replace '.*OUT_BOX (\d+).*', '$1')
    if ($cornerA -gt 0) { Fail "$dir foreground corners not transparent (A=$cornerA)" }
    if ($coreN -lt 50) { Fail "$dir foreground core content missing (N=$coreN)" }
    if ($coreRadial -gt 0.36 * $size) { Fail "$dir foreground core outside safe zone (radial $coreRadial > $([math]::Round(0.36*$size,1)))" }
    elseif ($coreRadial -lt 0.22 * $size) { Fail "$dir foreground core too small (radial $coreRadial)" }
    else { Pass "$dir foreground core radial $coreRadial px ($([math]::Round(200*$coreRadial/$size,1))% diameter)" }
    if ($outBox -gt 0) { Fail "$dir foreground has $outBox opaque pixels beyond central 78% box" }
}

Write-Host "=== 4. monochrome layers (white silhouette) ==="
foreach ($entry in $adaptiveSizes.GetEnumerator()) {
    $dir = $entry.Key; $size = $entry.Value
    $p = Join-Path $ResRoot "$dir\ic_launcher_monochrome.png"
    if (-not (Test-Path $p)) { Fail "missing $dir/ic_launcher_monochrome.png"; continue }
    $img = [System.Drawing.Bitmap]::FromFile($p); $dimOk = ($img.Width -eq $size -and $img.Height -eq $size); $img.Dispose()
    if (-not $dimOk) { Fail "$dir monochrome wrong dims (want ${size}x${size})"; continue }
    $probe = [AuditPx]::Probe($p, 3)
    $badMono = [int]($probe -replace '.*BAD_MONO (\d+).*', '$1')
    $coreRadial = [double]($probe -replace '.*CORE_RADIAL ([\d.]+).*', '$1')
    if ($badMono -gt 0) { Fail "$dir monochrome has $badMono non-white opaque pixels" }
    if ($coreRadial -gt 0.36 * $size) { Fail "$dir monochrome content outside safe zone (radial $coreRadial)" }
    else { Pass "$dir monochrome ${size}px white silhouette, radial $coreRadial" }
}

Write-Host "=== 5. adaptive XML wiring ==="
foreach ($name in 'ic_launcher.xml', 'ic_launcher_round.xml') {
    $p = Join-Path $ResRoot "mipmap-anydpi-v26\$name"
    if (-not (Test-Path $p)) { Fail "missing mipmap-anydpi-v26/$name"; continue }
    $xml = Get-Content $p -Raw
    foreach ($req in '<background android:drawable="@mipmap/ic_launcher_background" />',
                     '<foreground android:drawable="@mipmap/ic_launcher_foreground" />',
                     '<monochrome android:drawable="@mipmap/ic_launcher_monochrome" />') {
        if ($xml -notmatch [regex]::Escape($req)) { Fail "$name missing: $req" }
    }
    Pass "$name background+foreground+monochrome wired"
}

Write-Host "=== 6. color fallback (not white) ==="
$colorsPath = Join-Path $ResRoot "values\colors.xml"
$colorsRaw = Get-Content $colorsPath -Raw
if ($colorsRaw -notmatch '<color name="ic_launcher_background">#([0-9A-Fa-f]{6})</color>') {
    Fail "colors.xml has no ic_launcher_background color"
} else {
    $hex = $Matches[1]
    $r = [Convert]::ToInt32($hex.Substring(0,2),16); $g = [Convert]::ToInt32($hex.Substring(2,2),16); $b = [Convert]::ToInt32($hex.Substring(4,2),16)
    if ($r -ge 240 -and $g -ge 240 -and $b -ge 240) { Fail "ic_launcher_background color #$hex is white-ish" }
    else { Pass "ic_launcher_background color #$hex" }
}

Write-Host "=== 7. manifest wiring ==="
$manifestRaw = Get-Content $Manifest -Raw
if ($manifestRaw -notmatch 'android:icon="@mipmap/ic_launcher"') { Fail "manifest android:icon not @mipmap/ic_launcher" }
if ($manifestRaw -notmatch 'android:roundIcon="@mipmap/ic_launcher_round"') { Fail "manifest android:roundIcon missing" }
Pass "manifest icon/roundIcon refs verified"

Write-Host "=== 8. no webp collisions ==="
$webps = Get-ChildItem -Path $ResRoot -Recurse -Filter 'ic_launcher*.webp' -File -ErrorAction SilentlyContinue
if ($webps) { foreach ($w in $webps) { Fail "webp collision: $($w.FullName)" } } else { Pass "no ic_launcher*.webp in res" }

Write-Host "=== 9. previews ==="
foreach ($name in 'preview_circle.png','preview_rounded.png','preview_squircle.png','preview_themed.png','preview_legacy.png') {
    $p = Join-Path $PreviewDir $name
    if (-not (Test-Path $p)) { Fail "missing preview $name"; continue }
    $img = [System.Drawing.Bitmap]::FromFile($p)
    $ok = ($img.Width -eq 512 -and $img.Height -eq 512)
    $img.Dispose()
    if ($ok) { Pass "preview $name 512px" } else { Fail "preview $name wrong dims" }
}

Write-Host "=== 10. flutter_ui/.android legacy copies ==="
foreach ($entry in $legacySizes.GetEnumerator()) {
    $p = Join-Path $FlutterRes "$($entry.Key)\ic_launcher.png"
    if (-not (Test-Path $p)) { Fail "missing flutter_ui mipmap-$($entry.Key)/ic_launcher.png"; continue }
    $img = [System.Drawing.Bitmap]::FromFile($p)
    $ok = ($img.Width -eq $entry.Value -and $img.Height -eq $entry.Value)
    $img.Dispose()
    if ($ok) { Pass "flutter_ui $($entry.Key) $($entry.Value)px" } else { Fail "flutter_ui $($entry.Key) wrong dims" }
}

Write-Host ""
Write-Host ("AUDIT V2 FAILURES: {0}  WARNINGS: {1}" -f $script:failures, $script:warnings)
if ($script:failures -gt 0) { exit 1 }
