<#
.SYNOPSIS
  Upgrade test of the packaged program and its data (previous release -> candidate) in temporary folders only.
  Safe on a computer with GameOrbit installed: it never runs an installer and never writes the registry.

.DESCRIPTION
  Uses the real GameOrbit.exe of both versions (app-images or extracted portable ZIPs) and synthetic data
  (scripts/lifecycle/LifecycleFixture.java). Layout, all under -OutDir:
    lad\Programs\GameOrbit   program (previous, then replaced by the candidate, as the installer does)
    lad\GameOrbit            data (GAMEORBIT_DATA_DIR)
    lad\GameOrbit-recovery   recovery copy made by the candidate's own --installer-recovery-copy step
    profile                  LOCALAPPDATA of the started programs

  Steps
    1  The previous version creates the data, opens it and closes itself; the schema is still the old one
    2  Recovery copy by the candidate, with a change held only in the WAL: verified and identical
    3  Program folder replaced: data identical, no program file in the data folder
    4  First start of the candidate: schema migrated, nothing lost, one automatic backup with the old content
    5  Second start: no other migration, no other backup, same data
    6  The previous version refuses the migrated database without changing it
    7  Going back: the automatic backup, restored as library.db, opens in the previous version with the old content
    8  The installed GameOrbit and its registry entries are the same as before the test (read only)

  Not covered (needs a disposable computer: .github/workflows/installer-lifecycle.yml): the .exe/MSI itself,
  replacing files in use, Start with Windows, uninstall and rollback.

.EXAMPLE
  .\scripts\upgrade-isolated-test.ps1 -PreviousAppImage C:\tmp\beta5\GameOrbit -CandidateAppImage dist\app-image\GameOrbit
#>
param(
    [Parameter(Mandatory)][string]$PreviousAppImage,
    [Parameter(Mandatory)][string]$CandidateAppImage,
    [int]$PreviousSchema = 2,
    [int]$CandidateSchema = 3,
    [string]$OutDir = (Join-Path $env:TEMP ("gameorbit-upgrade-" + [guid]::NewGuid().ToString('N').Substring(0, 8)))
)
$ErrorActionPreference = 'Stop'
$PreviousAppImage = (Resolve-Path $PreviousAppImage).Path
$CandidateAppImage = (Resolve-Path $CandidateAppImage).Path
$OutDir = [IO.Path]::GetFullPath($OutDir)
$RealLocal = [Environment]::GetFolderPath('LocalApplicationData').TrimEnd('\')
foreach ($real in "$RealLocal\GameOrbit", "$RealLocal\GameOrbit-recovery", "$RealLocal\Programs\GameOrbit", "$RealLocal\GameShelf") {
    if (("$OutDir\").StartsWith("$real\", 'OrdinalIgnoreCase')) { throw "-OutDir is inside a real GameOrbit folder" }
}
if (Test-Path -LiteralPath $OutDir) { throw "-OutDir already exists: use a new folder" }

$Lad = Join-Path $OutDir 'lad'
$Data = Join-Path $Lad 'GameOrbit'
$Programs = Join-Path $Lad 'Programs\GameOrbit'
$Recovery = Join-Path $Lad 'GameOrbit-recovery'
$ProfileDir = Join-Path $OutDir 'profile'
$Expected = Join-Path $OutDir 'expected.properties'
$Fixture = Join-Path $PSScriptRoot 'lifecycle\LifecycleFixture.java'
New-Item -ItemType Directory -Force (Split-Path $Programs), $ProfileDir | Out-Null
$results = [Collections.Generic.List[object]]::new()

function Assert([bool]$ok, [string]$what) { if (-not $ok) { throw $what } }

function Fixture([string]$appImage, [string[]]$arguments) {
    $psi = New-Object Diagnostics.ProcessStartInfo 'java'
    $psi.Arguments = (@('-cp', "$appImage\app\*;$appImage\app\lib\*", $Fixture) + $arguments | ForEach-Object { "`"$_`"" }) -join ' '
    $psi.UseShellExecute = $false; $psi.RedirectStandardOutput = $true; $psi.RedirectStandardError = $true
    $p = [Diagnostics.Process]::Start($psi)
    $err = $p.StandardError.ReadToEndAsync(); $out = $p.StandardOutput.ReadToEnd(); $p.WaitForExit()
    $out -split "`r?`n" | Where-Object { $_ } | ForEach-Object { Write-Host "    $($arguments[0]): $_" }
    if ($p.ExitCode -ne 0) { throw "fixture $($arguments[0]) failed: $($out.Trim()) $(($err.Result -split "`n" | Where-Object { $_ -notmatch '^WARNING' } | Select-Object -First 3) -join ' ')" }
}

function Get-Running { @(Get-CimInstance Win32_Process -Filter "Name='GameOrbit.exe'" | Where-Object { $_.ExecutablePath -and $_.ExecutablePath.StartsWith("$OutDir\", 'OrdinalIgnoreCase') }) }

# Environment of the started programs only; this session's own variables are restored at once.
function Start-Isolated([string[]]$arguments) {
    $saved = $env:LOCALAPPDATA
    try {
        $env:LOCALAPPDATA = $ProfileDir; $env:GAMEORBIT_DATA_DIR = $Data
        return Start-Process (Join-Path $Programs 'GameOrbit.exe') -ArgumentList $arguments -PassThru
    } finally { $env:LOCALAPPDATA = $saved; Remove-Item Env:GAMEORBIT_DATA_DIR -ErrorAction SilentlyContinue }
}

# Opens the program in the tray, waits until it is saving, then asks it to close as the installer does.
function Open-AndClose {
    $log = Join-Path $Data 'logs\gameorbit.log'
    $before = if (Test-Path $log) { @(Get-Content $log).Count } else { 0 }
    $p = Start-Isolated @('--startup')
    Start-Sleep -Seconds 12
    Assert (-not $p.HasExited) "GameOrbit did not keep running (exit $($p.ExitCode))"
    [IO.File]::WriteAllText((Join-Path $Data 'close-for-update.request'), (Join-Path $Programs 'GameOrbit.exe'))
    for ($i = 0; $i -lt 60 -and (Get-Running).Count; $i++) { Start-Sleep -Milliseconds 500 }
    Assert ((Get-Running).Count -eq 0) "GameOrbit did not close when asked"
    $new = @(Get-Content $log | Select-Object -Skip $before)
    Assert (@($new | Select-String 'Closed for an update: final checkpoint saved').Count -eq 1) "the final save was not logged"
    Assert (@($new | Select-String '\bERROR\b').Count -eq 0) "errors in the log: $(@($new | Select-String '\bERROR\b')[0])"
}

function Get-RealState {
    $exe = "$RealLocal\Programs\GameOrbit\GameOrbit.exe"
    $files = if (Test-Path "$RealLocal\Programs\GameOrbit") { (Get-ChildItem "$RealLocal\Programs\GameOrbit" -Recurse -File | ForEach-Object { "$($_.FullName)|$($_.Length)|$($_.LastWriteTimeUtc.Ticks)" }) -join "`n" } else { '' }
    $run = (Get-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run' -Name GameOrbit -ErrorAction SilentlyContinue).GameOrbit
    $keys = @(Get-ChildItem 'HKCU:\Software\kybiy\GameOrbit' -ErrorAction SilentlyContinue | ForEach-Object PSChildName) -join ','
    $folders = @("$RealLocal\GameOrbit-recovery", "$RealLocal\GameShelf" | ForEach-Object { if (Test-Path $_) { (Get-Item $_).LastWriteTimeUtc.Ticks } else { 'none' } }) -join ','
    return "$(Test-Path $exe)`n$files`n$run`n$keys`n$folders"
}

function Step([string]$name, [scriptblock]$body) {
    Write-Host "`n=== $name"
    & $body
    $results.Add([pscustomobject]@{ Step = $name; Result = 'PASS' })
}

$realBefore = Get-RealState
$failure = $null
try {
    Step "1. Previous version creates, opens and closes the data (schema v$PreviousSchema)" {
        Copy-Item -LiteralPath $PreviousAppImage -Destination $Programs -Recurse
        Fixture $PreviousAppImage @('seed', $Data, $Expected, 'quiet')
        Open-AndClose
        Fixture $PreviousAppImage @('verify', $Data, $Expected)
        Assert ([bool](Select-String -LiteralPath $Expected -Pattern "^schema=$PreviousSchema$" -Quiet)) "the previous version did not write schema v$PreviousSchema"
    }
    Step "2. Recovery copy made by the candidate, with a change only in the WAL" {
        $holdOut = Join-Path $OutDir 'wal-holder.txt'
        $holder = Start-Process java -ArgumentList '-cp', "`"$PreviousAppImage\app\*;$PreviousAppImage\app\lib\*`"", "`"$Fixture`"", 'hold-wal', "`"$Data`"", "`"$Expected`"", '120' -RedirectStandardOutput $holdOut -RedirectStandardError "$holdOut.err" -WindowStyle Hidden -PassThru
        try {
            for ($i = 0; $i -lt 60 -and -not (Select-String -Path $holdOut -Pattern 'HOLDING' -Quiet -ErrorAction SilentlyContinue); $i++) { Start-Sleep -Milliseconds 500 }
            Assert ([bool](Select-String -Path $holdOut -Pattern 'HOLDING' -Quiet)) "the WAL change was not prepared"
            $saved = $env:LOCALAPPDATA
            try {
                $env:LOCALAPPDATA = $ProfileDir
                $p = Start-Process (Join-Path $CandidateAppImage 'GameOrbit.exe') -ArgumentList '--installer-recovery-copy', '--localappdata', "`"$Lad`"" -PassThru
                $null = $p.Handle   # keeps the exit code available
            } finally { $env:LOCALAPPDATA = $saved }
            Assert ($p.WaitForExit(60000)) "the recovery copy did not finish"
            Assert ($p.ExitCode -eq 0) "the recovery copy failed (exit $($p.ExitCode))"
        } finally { if (-not $holder.HasExited) { $holder.Kill(); $holder.WaitForExit() } }
        Fixture $CandidateAppImage @('verify-copy', $Recovery, $Expected)
    }
    Step "3. Program replaced by the candidate; data untouched" {
        Remove-Item -LiteralPath $Programs -Recurse -Force
        Copy-Item -LiteralPath $CandidateAppImage -Destination $Programs -Recurse
        Fixture $CandidateAppImage @('verify', $Data, $Expected)
        Assert (-not (@('GameOrbit.exe', 'app', 'runtime') | Where-Object { Test-Path (Join-Path $Data $_) })) "program files in the data folder"
    }
    Step "4. First start of the candidate: schema v$PreviousSchema -> v$CandidateSchema with a backup" {
        Open-AndClose
        Fixture $CandidateAppImage @('verify-migrated', $Data, $Expected, "$CandidateSchema", '-')
    }
    Step "5. Second start: nothing migrated again" {
        Open-AndClose
        Fixture $CandidateAppImage @('verify-migrated', $Data, $Expected, "$CandidateSchema", '-')
    }
    Step "6. The previous version refuses the migrated database and leaves it unchanged" {
        Fixture $PreviousAppImage @('refused', $Data)
    }
    Step "7. The automatic backup opens in the previous version with the old content" {
        $back = Join-Path $OutDir 'back'
        Copy-Item -LiteralPath $Data -Destination $back -Recurse
        Get-ChildItem $back -Filter 'library.db*' | Remove-Item
        Copy-Item (Get-ChildItem $back -Filter "library-before-schema-v$CandidateSchema-from-v$PreviousSchema-*.db").FullName (Join-Path $back 'library.db')
        Fixture $PreviousAppImage @('verify', $back, $Expected)
    }
} catch { $failure = $_.Exception.Message; Write-Host "  FAIL: $failure" -ForegroundColor Red }
finally {
    # Only programs started from -OutDir, never the installed GameOrbit.
    Get-Running | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
}
$same = (Get-RealState) -eq $realBefore
Write-Host "`n=== 8. Installed GameOrbit and registry entries unchanged: $same"
if ($same) { $results.Add([pscustomobject]@{ Step = '8. Installed GameOrbit unchanged'; Result = 'PASS' }) }
$results | Format-Table -AutoSize | Out-String | Write-Host
Write-Host "Files: $OutDir"
if ($failure -or -not $same) { exit 1 }
Write-Host "Isolated upgrade test passed ($($results.Count)/8)." -ForegroundColor Green
exit 0
