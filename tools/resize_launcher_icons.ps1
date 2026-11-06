# TolbaPrint launcher icon generator (Mission B).
# Source: user-provided 1254x1254 opaque neon 3D printer PNG.
# Generates ic_launcher.png / ic_launcher_round.png per density, plus adaptive
# foreground PNGs (108dp canvas, artwork ~62% centered in the safe zone).
# NOTE: keep this file ASCII-only (Windows PowerShell reads BOM-less ps1 as ANSI);
# pass the source path via -Source (it contains non-ASCII characters).
# Usage: powershell -NoProfile -ExecutionPolicy Bypass -File tools\resize_launcher_icons.ps1 -Source "<path>"
param(
    [string]$Source = '',
    [string]$ResRoot = "$PSScriptRoot\..\app\src\main\res"
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

if ($Source -eq '') {
    # ASCII-only auto-detection: the unique 1254x1254 PNG in the Downloads folder.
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
if (-not (Test-Path -LiteralPath $Source)) { throw "Source PNG not found: $Source" }
$src = [System.Drawing.Image]::FromFile($Source)
Write-Host ("Source: {0}x{1} fmt={2}" -f $src.Width, $src.Height, $src.PixelFormat)

function Convert-ToPng {
    param(
        [System.Drawing.Image]$Image,
        [string]$OutPath,
        [int]$Size,
        [int]$Artwork = 0
    )
    $bmp = New-Object System.Drawing.Bitmap($Size, $Size)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::HighQuality
    $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $g.CompositingQuality = [System.Drawing.Drawing2D.CompositingQuality]::HighQuality
    if ($Artwork -le 0 -or $Artwork -ge $Size) {
        $g.DrawImage($Image, 0, 0, $Size, $Size)
    } else {
        $off = [int](($Size - $Artwork) / 2)
        $g.DrawImage($Image, $off, $off, $Artwork, $Artwork)
    }
    $g.Dispose()
    $dir = Split-Path -Parent $OutPath
    if (-not (Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Path $dir | Out-Null }
    $bmp.Save($OutPath, [System.Drawing.Imaging.ImageFormat]::Png)
    $bmp.Dispose()
    Write-Host ("Wrote {0} ({1}x{2})" -f $OutPath, $Size, $Size)
}

# Launcher icon (full-bleed square) + round variant. The source is opaque with its
# own background, so we keep it opaque (no transparency conversion).
$launcher = [ordered]@{
    'mipmap-mdpi'    = 48
    'mipmap-hdpi'    = 72
    'mipmap-xhdpi'   = 96
    'mipmap-xxhdpi'  = 144
    'mipmap-xxxhdpi' = 192
}
foreach ($k in $launcher.Keys) {
    $px = $launcher[$k]
    $dir = Join-Path $ResRoot $k
    # Resource-name collision: a density folder must not hold BOTH png and webp for
    # the same resource name (aapt2 "duplicate resource" breaks the build).
    Get-ChildItem -LiteralPath $dir -Filter 'ic_launcher*.webp' -ErrorAction SilentlyContinue |
        ForEach-Object { Write-Host ("Removing colliding webp: " + $_.FullName); Remove-Item -LiteralPath $_.FullName -Force }
    Convert-ToPng -Image $src -OutPath (Join-Path $dir 'ic_launcher.png') -Size $px
    Convert-ToPng -Image $src -OutPath (Join-Path $dir 'ic_launcher_round.png') -Size $px
}

# Adaptive foreground: 108dp canvas per density, artwork ~62% of the canvas so the
# visible 72dp safe-zone circle keeps the artwork inside the mask.
$fg = [ordered]@{
    'mipmap-mdpi'    = 108
    'mipmap-hdpi'    = 162
    'mipmap-xhdpi'   = 216
    'mipmap-xxhdpi'  = 324
    'mipmap-xxxhdpi' = 432
}
foreach ($k in $fg.Keys) {
    $px = $fg[$k]
    $art = [int][math]::Round($px * 0.62)
    $dir = Join-Path $ResRoot $k
    Convert-ToPng -Image $src -OutPath (Join-Path $dir 'ic_launcher_foreground.png') -Size $px -Artwork $art
}

$src.Dispose()
Write-Host 'Icon generation complete.'
