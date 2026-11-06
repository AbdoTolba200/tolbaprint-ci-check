param(
    [string]$OutputDir = "",
    [string]$Abis = "armeabi-v7a,arm64-v8a,x86_64",
    [switch]$DebugBuild
)

$ErrorActionPreference = "Stop"

function Resolve-ToolPath {
    param(
        [Parameter(Mandatory = $true)][string]$ToolName
    )

    $command = Get-Command $ToolName -ErrorAction SilentlyContinue
    if ($command) {
        return $command.Path
    }

    $cargoBin = Join-Path $env:USERPROFILE ".cargo\bin\$ToolName.exe"
    if (Test-Path $cargoBin) {
        return $cargoBin
    }

    throw "$ToolName is not installed or not available in PATH."
}

function Resolve-AndroidNdk {
    param(
        [Parameter(Mandatory = $true)][string]$RepoRoot
    )

    $envCandidates = @(
        $env:ANDROID_NDK_HOME,
        $env:ANDROID_NDK_ROOT
    ) | Where-Object { $_ -and (Test-Path $_) }
    # Force an array: a single pipeline match yields a scalar string, and
    # indexing a string returns its first character ("D") instead of the path.
    $envCandidates = @($envCandidates)
    if ($envCandidates.Count -gt 0) {
        return (Resolve-Path $envCandidates[0]).Path
    }

    $sdkCandidates = @()
    if ($env:ANDROID_SDK_ROOT -and (Test-Path $env:ANDROID_SDK_ROOT)) {
        $sdkCandidates += $env:ANDROID_SDK_ROOT
    }
    if ($env:ANDROID_HOME -and (Test-Path $env:ANDROID_HOME)) {
        $sdkCandidates += $env:ANDROID_HOME
    }

    $localProps = Join-Path $RepoRoot "local.properties"
    if (Test-Path $localProps) {
        $line = Get-Content $localProps | Where-Object { $_ -like "sdk.dir=*" } | Select-Object -First 1
        if ($line) {
            $raw = $line.Substring("sdk.dir=".Length).Trim()
            $raw = $raw.Replace("\:", ":").Replace("\\", "\")
            if (Test-Path $raw) {
                $sdkCandidates += $raw
            }
        }
    }

    $sdkCandidates = $sdkCandidates | Select-Object -Unique
    foreach ($sdk in $sdkCandidates) {
        $ndkRoot = Join-Path $sdk "ndk"
        if (!(Test-Path $ndkRoot)) { continue }
        $latest = Get-ChildItem $ndkRoot -Directory | Sort-Object Name -Descending | Select-Object -First 1
        if ($latest) {
            return $latest.FullName
        }
    }

    throw "Android NDK not found. Set ANDROID_NDK_HOME/ANDROID_NDK_ROOT or install NDK under <sdk>/ndk."
}

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$repoRoot = (Resolve-Path (Join-Path $scriptDir "..\..")).Path

if ([string]::IsNullOrWhiteSpace($OutputDir)) {
    $OutputDir = Join-Path $repoRoot "app\src\main\jniLibs"
}

$cargo = Resolve-ToolPath -ToolName "cargo"
$ndkPath = Resolve-AndroidNdk -RepoRoot $repoRoot

$env:ANDROID_NDK_HOME = $ndkPath
$env:ANDROID_NDK_ROOT = $ndkPath

Write-Host "Rust Android build"
Write-Host "  Cargo: $cargo"
Write-Host "  NDK:   $ndkPath"
Write-Host "  Out:   $OutputDir"
Write-Host "  ABIs:  $Abis"

& $cargo ndk --version | Out-Null

$abiList = $Abis.Split(",") | ForEach-Object { $_.Trim() } | Where-Object { $_ }
if ($abiList.Count -eq 0) {
    throw "No ABIs were provided."
}

New-Item -ItemType Directory -Force -Path $OutputDir | Out-Null

$args = @("ndk")
foreach ($abi in $abiList) {
    $args += @("-t", $abi)
}
$args += @("-o", $OutputDir, "build")
if (-not $DebugBuild) {
    $args += "--release"
}

Push-Location $scriptDir
try {
    & $cargo @args
    if ($LASTEXITCODE -ne 0) {
        throw "cargo ndk build failed with exit code $LASTEXITCODE"
    }
} finally {
    Pop-Location
}

Write-Host "Rust Android build completed."
