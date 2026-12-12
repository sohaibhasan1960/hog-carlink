<#
.SYNOPSIS
  Pre-release check on the bench (02 R9, 06 R7(b)): VW ID.6 head unit profile, ID6_HD video, injected video
  faults, car data modules. Run before every release, phone on USB adb, smoke build.

.DESCRIPTION
  1. Writes the fault file of the smoke build (drop every N-th frame, decoder delay) - read only by debug/smoke
     (aa/VideoFaults, VideoFaultControl); release has no reader.
  2. Runs stand.ps1 -Hu id6 -NoView -Mode aa -Transcode on (or off with -Passthrough) for -Duration seconds
     (the HU asks 800x480, offers two car data modules). In passthrough an idle AA screen sends few frames:
     video/gap thresholds are meant for transcoding.
  3. Removes the fault file, then release_check.py reads the emulator log and the phone log: PASS/FAIL per check.
  Car data module values of the id6 profile are placeholders: pass the real ones from the phone log line
  "ГУ предлагает moduleID/flag/частота = [...]" with -CarData 'M/F/Q,M/F/Q'.

.EXAMPLE
  .\release_check.ps1 -Build
  .\release_check.ps1 -Drop 60 -Delay 30 -Duration 180
  .\release_check.ps1 -CarData '1/0/500,2/0/500' -CarSpeed 30
#>
param(
    [switch]$Build,
    [int]$Duration = 120,
    [int]$Drop = 60,          # every N-th non-IDR frame lost at the decoder input (0 = off)
    [int]$Delay = 0,          # ms before each decoder input (slow decoder)
    [string]$CarData = '',    # M/F/Q,... ; empty = profile placeholders
    [int]$CarSpeed = -1,      # >= 0: emulator sends CAR_VELOCITY after CAR_DATA_START
    [double]$MaxGap = 5,
    [string]$Out = '',
    [switch]$Passthrough      # default: transcoding (split screen path, drops exercise the transcoder recovery)
)
$ErrorActionPreference = 'Continue'
$Pkg = 'com.hog.carlink.smoke'
$Here = $PSScriptRoot
if (-not $Out) { $Out = Join-Path $Here ('out\release-' + (Get-Date -Format 'yyyyMMdd-HHmmss')) }
New-Item -ItemType Directory -Force $Out | Out-Null
$FaultFile = "/sdcard/Android/data/$Pkg/files/video_faults.txt"

function Step($msg) { Write-Host "== $msg" -ForegroundColor Cyan }

if (-not ((& adb get-state 2>$null) -eq 'device')) { throw 'No phone over adb: connect USB, unlock, allow debugging' }

Step "faults: drop=$Drop delay=$Delay"
& adb shell "mkdir -p /sdcard/Android/data/$Pkg/files && echo 'drop=$Drop delay=$Delay' > $FaultFile" | Out-Null

$huArgs = @()
if ($CarData) { $huArgs += @('--car-data', $CarData) }
if ($CarSpeed -ge 0) { $huArgs += @('--car-speed', $CarSpeed) }
$standArgs = @{ Hu = 'id6'; Mode = 'aa'; Duration = $Duration; NoView = $true; Out = $Out; HuArgs = $huArgs
    Transcode = $(if ($Passthrough) { 'off' } else { 'on' }) }
if ($Build) { $standArgs.Build = $true }
try {
    & (Join-Path $Here 'stand.ps1') @standArgs
} finally {
    Step 'faults off'
    & adb shell "rm -f $FaultFile" | Out-Null
}

Step 'release_check.py'
$env:PYTHONIOENCODING = 'utf-8'
& python (Join-Path $Here 'release_check.py') $Out --max-gap $MaxGap --expect-drop $Drop --expect-delay $Delay
exit $LASTEXITCODE
