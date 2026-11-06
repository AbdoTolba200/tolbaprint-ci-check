# Probe: render candidate cutout region + full-bleed crop as small PNGs for visual check.
param(
    [string]$Source = "$PSScriptRoot\icon_work\src_icon.png",
    [string]$OutDir = "$PSScriptRoot\icon_work"
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$src = [System.Drawing.Bitmap]::FromFile($Source)

function Save-Crop([System.Drawing.Bitmap]$bmp, [int]$x, [int]$y, [int]$w, [int]$h, [int]$target, [string]$path) {
    $rect = New-Object System.Drawing.Rectangle($x, $y, $w, $h)
    $cropped = $bmp.Clone($rect, $bmp.PixelFormat)
    $out = New-Object System.Drawing.Bitmap($target, $target)
    $g = [System.Drawing.Graphics]::FromImage($out)
    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::HighQuality
    $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $g.DrawImage($cropped, 0, 0, $target, $target)
    $g.Dispose()
    $out.Save($path, [System.Drawing.Imaging.ImageFormat]::Png)
    $out.Dispose(); $cropped.Dispose()
}

# Full-bleed squircle crop (detected bounds)
Save-Crop $src 61 69 1123 1125 420 (Join-Path $OutDir 'probe_fullbleed.png')
# Candidate cutout: printer + wifi + sheet (generous central region)
Save-Crop $src 265 160 690 830 420 (Join-Path $OutDir 'probe_cutout.png')
$src.Dispose()
Write-Host "probes written to $OutDir"
