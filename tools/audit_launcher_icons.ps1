# Audit launcher icon dimensions + sample the source PNG edge color.
# ASCII-only (see resize_launcher_icons.ps1 note); pass -Source for the Arabic-named PNG.
param(
    [string]$Source = '',
    [string]$ResRoot = "$PSScriptRoot\..\app\src\main\res"
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

if ($Source -eq '') {
    $candidates = Get-ChildItem -LiteralPath "$env:USERPROFILE\Downloads" -Filter '*.png' -File |
        Where-Object { $_.Length -gt 1MB }
    foreach ($c in $candidates) {
        $probe = [System.Drawing.Image]::FromFile($c.FullName)
        $match = ($probe.Width -eq 1254 -and $probe.Height -eq 1254)
        $probe.Dispose()
        if ($match) { $Source = $c.FullName; break }
    }
    if ($Source -eq '') { throw 'No 1254x1254 PNG found in Downloads; pass -Source explicitly.' }
}

$img = [System.Drawing.Bitmap]::FromFile($Source)
$w = $img.Width
$h = $img.Height
Write-Host ("SOURCE {0}x{1} fmt={2}" -f $w, $h, $img.PixelFormat)
$samples = @()
$x1 = [int]($w/4)
$x2 = [int]($w/2)
$x3 = [int](3*$w/4)
$x4 = $w - 1
foreach ($x in @(0, $x1, $x2, $x3, $x4)) {
    $samples += $img.GetPixel($x, 0)
    $samples += $img.GetPixel($x, $h - 1)
}
$y1 = [int]($h/4)
$y2 = [int]($h/2)
$y3 = [int](3*$h/4)
foreach ($y in @($y1, $y2, $y3)) {
    $samples += $img.GetPixel(0, $y)
    $samples += $img.GetPixel($w - 1, $y)
}
$r = [int]($samples | ForEach-Object { $_.R } | Measure-Object -Average).Average
$g = [int]($samples | ForEach-Object { $_.G } | Measure-Object -Average).Average
$b = [int]($samples | ForEach-Object { $_.B } | Measure-Object -Average).Average
$corner = $img.GetPixel(0, 0)
Write-Host ("EDGE AVG: #{0:X2}{1:X2}{2:X2}  corner: #{3:X2}{4:X2}{5:X2}" -f $r, $g, $b, $corner.R, $corner.G, $corner.B)
$img.Dispose()

$expect = @{
    'ic_launcher.png'            = @{ 'mipmap-mdpi' = 48; 'mipmap-hdpi' = 72; 'mipmap-xhdpi' = 96; 'mipmap-xxhdpi' = 144; 'mipmap-xxxhdpi' = 192 }
    'ic_launcher_round.png'      = @{ 'mipmap-mdpi' = 48; 'mipmap-hdpi' = 72; 'mipmap-xhdpi' = 96; 'mipmap-xxhdpi' = 144; 'mipmap-xxxhdpi' = 192 }
    'ic_launcher_foreground.png' = @{ 'mipmap-mdpi' = 108; 'mipmap-hdpi' = 162; 'mipmap-xhdpi' = 216; 'mipmap-xxhdpi' = 324; 'mipmap-xxxhdpi' = 432 }
}
$fail = 0
foreach ($name in $expect.Keys) {
    foreach ($dir in $expect[$name].Keys) {
        $path = Join-Path (Join-Path $ResRoot $dir) $name
        $want = $expect[$name][$dir]
        if (-not (Test-Path -LiteralPath $path)) { Write-Host ("MISSING {0}" -f $path); $fail++; continue }
        $i = [System.Drawing.Image]::FromFile($path)
        $ok = ($i.Width -eq $want -and $i.Height -eq $want)
        $verdict = 'OK'
        if (-not $ok) { $verdict = 'FAIL'; $fail++ }
        Write-Host ("{0}/{1}: {2}x{3} expect {4} {5}" -f $dir, $name, $i.Width, $i.Height, $want, $verdict)
        $i.Dispose()
    }
}
Write-Host ("AUDIT FAILURES: {0}" -f $fail)
exit $fail
