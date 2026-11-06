# TolbaPrint launcher icon generator (Mission B).
# Source: opaque 24bpp RGB square PNG (own background baked in - no transparency work).
# Outputs (all under -ResRoot):
#   mipmap-<d>/ic_launcher.png          plain high-quality resize (48/72/96/144/192 px)
#   mipmap-<d>/ic_launcher_round.png    circle-cropped resize, same px sizes
#   mipmap-<d>/ic_launcher_foreground.png  adaptive foreground, 108dp canvas
#                                       (108/162/216/324/432 px), artwork scaled to
#                                       62% centered so it sits inside the safe zone,
#                                       canvas filled with the sampled backdrop color
# Prints the sampled background color as hex on the last line:  BG=#RRGGBB
param(
    [Parameter(Mandatory = $true)][string]$SourcePath,
    [Parameter(Mandatory = $true)][string]$ResRoot
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

if (-not (Test-Path -LiteralPath $SourcePath)) { throw "Source not found: $SourcePath" }

$src = [System.Drawing.Bitmap]::FromFile($SourcePath)
try {
    if ($src.Width -ne $src.Height) { throw "Source is not square: $($src.Width)x$($src.Height)" }
    Write-Host "Source: $($src.Width)x$($src.Height) PixelFormat=$($src.PixelFormat)"

    # ---- Sample the edge/corner color for a seamless adaptive-icon backdrop ----
    $samples = @(
        @{X = 2; Y = 2}, @{X = $src.Width - 3; Y = 2},
        @{X = 2; Y = $src.Height - 3}, @{X = $src.Width - 3; Y = $src.Height - 3},
        @{X = [int]($src.Width / 2); Y = 1}, @{X = 1; Y = [int]($src.Height / 2)}
    )
    $r = 0; $g = 0; $b = 0
    foreach ($s in $samples) {
        $p = $src.GetPixel($s.X, $s.Y)
        $r += $p.R; $g += $p.G; $b += $p.B
    }
    $n = $samples.Count
    $bgColor = [System.Drawing.Color]::FromArgb(255, [int]($r / $n), [int]($g / $n), [int]($b / $n))
    $bgHex = '{0:X2}{1:X2}{2:X2}' -f $bgColor.R, $bgColor.G, $bgColor.B
    Write-Host "Sampled backdrop: #$bgHex"

    function New-Resized([System.Drawing.Bitmap]$image, [int]$size) {
        $bmp = New-Object System.Drawing.Bitmap($size, $size)
        $bmp.SetResolution(96, 96)
        $g = [System.Drawing.Graphics]::FromImage($bmp)
        try {
            $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
            $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::HighQuality
            $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
            $g.DrawImage($image, (New-Object System.Drawing.Rectangle(0, 0, $size, $size)))
        } finally { $g.Dispose() }
        return $bmp
    }

    function New-RoundResized([System.Drawing.Bitmap]$image, [int]$size) {
        # Centered circle crop; corners filled with the sampled backdrop so the crop
        # blends with the artwork background instead of showing black/white corners.
        $bmp = New-Object System.Drawing.Bitmap($size, $size)
        $bmp.SetResolution(96, 96)
        $g = [System.Drawing.Graphics]::FromImage($bmp)
        try {
            $g.Clear($bgColor)
            $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
            $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::HighQuality
            $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
            $path = New-Object System.Drawing.Drawing2D.GraphicsPath
            $path.AddEllipse(0, 0, $size, $size)
            $g.SetClip($path)
            $g.DrawImage($image, (New-Object System.Drawing.Rectangle(0, 0, $size, $size)))
        } finally {
            $g.Dispose()
            if ($path) { $path.Dispose() }
        }
        return $bmp
    }

    function New-Foreground([System.Drawing.Bitmap]$image, [int]$canvasPx) {
        # Adaptive-icon foreground: 108dp canvas, artwork at 62% centered inside the
        # safe zone. Canvas filled with the sampled backdrop color (source is opaque,
        # so the visible circle is backdrop ring + artwork, seamlessly matching).
        $bmp = New-Object System.Drawing.Bitmap($canvasPx, $canvasPx)
        $bmp.SetResolution(96, 96)
        $g = [System.Drawing.Graphics]::FromImage($bmp)
        try {
            $g.Clear($bgColor)
            $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
            $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::HighQuality
            $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
            $art = [int][Math]::Round($canvasPx * 0.62)
            $offset = [int](($canvasPx - $art) / 2)
            $g.DrawImage($image, (New-Object System.Drawing.Rectangle($offset, $offset, $art, $art)))
        } finally { $g.Dispose() }
        return $bmp
    }

    # density -> (launcher px, foreground 108dp px)
    $densities = @(
        @{Dir = 'mipmap-mdpi';    Launch = 48;  Fore = 108},
        @{Dir = 'mipmap-hdpi';    Launch = 72;  Fore = 162},
        @{Dir = 'mipmap-xhdpi';   Launch = 96;  Fore = 216},
        @{Dir = 'mipmap-xxhdpi';  Launch = 144; Fore = 324},
        @{Dir = 'mipmap-xxxhdpi'; Launch = 192; Fore = 432}
    )

    foreach ($d in $densities) {
        $dir = Join-Path $ResRoot $d.Dir
        if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Path $dir | Out-Null }

        # Resource-name collision guard: a .webp with the same name breaks the build.
        foreach ($name in @('ic_launcher', 'ic_launcher_round', 'ic_launcher_foreground')) {
            foreach ($ext in @('.webp', '.jpg')) {
                $stale = Join-Path $dir ("$name$ext")
                if (Test-Path -LiteralPath $stale) {
                    Write-Host "Deleting conflicting $stale"
                    Remove-Item -LiteralPath $stale -Force
                }
            }
        }

        $launch = New-Resized $src $d.Launch
        $launch.Save((Join-Path $dir 'ic_launcher.png'), [System.Drawing.Imaging.ImageFormat]::Png)
        $launch.Dispose()

        $round = New-RoundResized $src $d.Launch
        $round.Save((Join-Path $dir 'ic_launcher_round.png'), [System.Drawing.Imaging.ImageFormat]::Png)
        $round.Dispose()

        $fore = New-Foreground $src $d.Fore
        $fore.Save((Join-Path $dir 'ic_launcher_foreground.png'), [System.Drawing.Imaging.ImageFormat]::Png)
        $fore.Dispose()

        Write-Host ("{0}: ic_launcher.png {1}px, ic_launcher_round.png {1}px (circle), ic_launcher_foreground.png {2}px" -f $d.Dir, $d.Launch, $d.Fore)
    }

    Write-Host "BG=$bgHex"
} finally {
    $src.Dispose()
}
