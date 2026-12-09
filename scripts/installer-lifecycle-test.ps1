<#
.SYNOPSIS
  Real install / upgrade / uninstall test of the GameOrbit installer. ONLY on a disposable
  GitHub-hosted Windows runner (.github/workflows/installer-lifecycle.yml): it installs and removes
  GameOrbit, deletes %LOCALAPPDATA%\GameOrbit and writes the HKCU Run keys of the runner user.

.DESCRIPTION
  Synthetic data only (scripts/lifecycle/LifecycleFixture.java): games, playtime, sessions, favorites,
  preferences, artwork, backups, a migration marker and a random test SteamGridDB key sealed with the
  runner user's DPAPI. Only digests are compared or printed.

  "Candidate" is the installer under test (the release being prepared); "Next" is the same program with
  a higher MSI version, for the same-folder upgrade and the downgrade check.

  Scenarios
    1  Installation folder inside the data folder is rejected; nothing is installed
    2  Clean install: program in %LOCALAPPDATA%\Programs\GameOrbit, identical to the app-image
    3  Control: the Beta 1 uninstall alone (old installer) must reproduce the original data loss
    4  Beta 1 -> Candidate upgrade with a change held only in the WAL: data identical, verified recovery
       copy with the WAL change, no Beta 1 program files left in the data folder, Start with Windows moved
       to the new folder and still off in Task Manager
    5  Candidate -> Next upgrade in the same folder: data identical, program files all replaced
    6  Downgrade (Candidate over Next) is rejected; installed version and data unchanged
    7  Full uninstall keeps the data; reinstall finds preferences, credential and playtime
    8  Upgrade interrupted by a failing recovery copy: rolled back, Beta 1 still installed, data intact;
       the next attempt succeeds
    9  Upgrade while Beta 1 is running: either upgraded with data intact or refused with Beta 1 intact
   10  Database locked by another process: no verified copy, upgrade rolled back, data intact; retry works
   11  GameOrbit data lost with GameShelf migration evidence present: the app does not import GameShelf
   12  (with -OlderInstaller / -PreviousInstaller) Official earlier release -> Candidate upgrade with a change
       held only in the WAL: data, credential, playtime and Start with Windows (still off in Task Manager)
       kept, verified recovery copy; then that release is refused as a downgrade (12a older, 12b previous)
   13  (with -PreviousInstaller) Upgrade while the previous release runs as after "Start with Windows":
       Restart Manager closes it (MSIRMSHUTDOWN=1), exit 0 and no restart, every file replaced, data kept
   14  Upgrade while the Candidate runs: exit 0, no restart, data kept (reopened by Restart Manager: info)
   15  A restart that is genuinely required (a file held by a SYSTEM process during the uninstall) is not
       suppressed: either Restart Manager closed the holder (exit 0) or exit 3010 with the pending file
       operation registered; data kept either way

.PARAMETER Beta1Installer      Official Beta 1 installer (.exe, jpackage MsiWrapper: arguments go to msiexec) or .msi
.PARAMETER CandidateInstaller  Installer under test (MSI version -CandidateVersion)
.PARAMETER NextInstaller       Same program with a higher MSI version (-NextVersion)
.PARAMETER CandidateAppImage   The app-image both the Candidate and Next installers were built from
.PARAMETER PreviousInstaller   Optional: official installer of the previous release (MSI version -PreviousVersion),
                               already installed in %LOCALAPPDATA%\Programs\GameOrbit
.PARAMETER OlderInstaller      Optional: official installer of an earlier release in that folder (-OlderVersion)
#>
param(
    [Parameter(Mandatory)][string]$Beta1Installer,
    [Parameter(Mandatory)][string]$CandidateInstaller,
    [Parameter(Mandatory)][string]$NextInstaller,
    [Parameter(Mandatory)][string]$CandidateAppImage,
    [Parameter(Mandatory)][string]$OutDir,
    [Parameter(Mandatory)][string]$CandidateVersion,
    [Parameter(Mandatory)][string]$NextVersion,
    [string]$CandidateName = 'Candidate',
    [string]$PreviousInstaller = '',
    [string]$PreviousVersion = '',
    [string]$PreviousName = 'previous release',
    [string]$OlderInstaller = '',
    [string]$OlderVersion = '',
    [string]$OlderName = 'older release'
)
if ($PreviousInstaller -and -not $PreviousVersion) { throw "-PreviousVersion is required with -PreviousInstaller" }
if ($OlderInstaller -and -not $OlderVersion) { throw "-OlderVersion is required with -OlderInstaller" }
$ErrorActionPreference = "Stop"

if ($env:GITHUB_ACTIONS -ne 'true' -or $env:RUNNER_ENVIRONMENT -ne 'github-hosted') {
    throw "installer-lifecycle-test.ps1 installs, uninstalls and deletes GameOrbit data: it runs only on a disposable GitHub-hosted runner."
}

$UpgradeCode = '{8F3C2D1E-4B5A-4C6D-9E7F-1A2B3C4D5E6F}'
$Lad = $env:LOCALAPPDATA.TrimEnd('\')
$Data = Join-Path $Lad 'GameOrbit'
$Recovery = Join-Path $Lad 'GameOrbit-recovery'
$Programs = Join-Path $Lad 'Programs\GameOrbit'
$Legacy = Join-Path $Lad 'GameShelf'
$RunKey = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run'
$ApprovedKey = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\Run'
$Disabled = [byte[]](3, 0, 0, 0, 0x63, 0x93, 0x80, 0x86, 0xD3, 0x41, 0xDD, 1)
$Fixture = Join-Path $PSScriptRoot 'lifecycle\LifecycleFixture.java'
New-Item -ItemType Directory -Force $OutDir | Out-Null
$Expected = Join-Path $OutDir 'expected.properties'
$Results = [System.Collections.Generic.List[object]]::new()
$wi = New-Object -ComObject WindowsInstaller.Installer

function Installed() {
    $out = @()
    foreach ($code in $wi.RelatedProducts($UpgradeCode)) { $out += [pscustomobject]@{ Code = $code; Version = $wi.ProductInfo($code, 'VersionString') } }
    return $out
}

function Invoke-Installer([string]$installer, [string]$name, [string[]]$extra = @()) {
    $log = Join-Path $OutDir "$name.log"
    $common = @('/qn', '/norestart', '/l*v', "`"$log`"") + $extra
    $p = if ($installer -like '*.msi') { Start-Process msiexec.exe -ArgumentList (@('/i', "`"$installer`"") + $common) -PassThru }
         else { Start-Process $installer -ArgumentList $common -PassThru }
    if (-not $p.WaitForExit(900000)) { $p.Kill(); throw "$name did not finish in 15 minutes (installer waiting for input?)" }
    Write-Host "  $name -> exit $($p.ExitCode)"
    return $p.ExitCode
}

function Uninstall-All([string]$name) {
    foreach ($p in Installed) {
        $log = Join-Path $OutDir "$name-$($p.Version).log"
        $proc = Start-Process msiexec.exe -ArgumentList @('/x', $p.Code, '/qn', '/norestart', '/l*v', "`"$log`"") -PassThru
        if (-not $proc.WaitForExit(900000)) { $proc.Kill(); throw "uninstall of $($p.Version) did not finish" }
        Write-Host "  uninstall $($p.Version) -> exit $($proc.ExitCode)"
        if ($proc.ExitCode -notin 0, 3010) { throw "uninstall of $($p.Version) failed ($($proc.ExitCode))" }
    }
}

function Stop-GameOrbit() {
    Get-Process GameOrbit -ErrorAction SilentlyContinue | Stop-Process -Force
    Start-Sleep -Seconds 2
}

function Reset-Runner() {
    Stop-GameOrbit
    Uninstall-All "reset"
    foreach ($d in $Data, $Recovery, $Programs, $Legacy) { if (Test-Path -LiteralPath $d) { Remove-Item -LiteralPath $d -Recurse -Force } }
    Remove-ItemProperty $RunKey -Name GameOrbit -ErrorAction SilentlyContinue
    Remove-ItemProperty $ApprovedKey -Name GameOrbit -ErrorAction SilentlyContinue
}

function Fixture([string]$mode, [string]$target, [string]$appDir, [string]$expected = $Expected) {
    $cp = "$appDir\app\*;$appDir\app\lib\*"
    $out = & java -cp $cp $Fixture $mode $target $expected 2>$null
    $code = $LASTEXITCODE
    $out | ForEach-Object { Write-Host "    fixture $mode`: $_" }
    if ($code -ne 0) { throw "fixture $mode failed for $target ($code): $($out -join '; ')" }
}

function Assert([bool]$ok, [string]$what) { if (-not $ok) { throw $what } }

function Assert-SameTree([string]$expected, [string]$actual) {
    $hash = { param($root) Get-ChildItem -LiteralPath $root -Recurse -File | ForEach-Object { "$($_.FullName.Substring($root.Length).TrimStart('\'))|$((Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash)" } | Sort-Object }
    # jpackage packaging metadata, not program content: the MSI writes app\.package and never installs
    # the app-image's app\.jpackage.xml. Every other file must match by path and SHA-256.
    $metadata = '^app\\\.package\|', '^app\\\.jpackage\.xml\|'
    $keep = { param($line) -not ($metadata | Where-Object { $line -match $_ }) }
    $diff = Compare-Object @(& $hash $expected | Where-Object { & $keep $_ }) @(& $hash $actual | Where-Object { & $keep $_ })
    Assert (-not $diff) "installed files differ from the app-image: $(@($diff | Select-Object -First 5 | ForEach-Object { "$($_.SideIndicator) $(($_.InputObject -split '\|')[0])" }) -join ', ')"
}

function Assert-NoProgramInData() {
    $left = @('GameOrbit.exe', 'app', 'runtime') | Where-Object { Test-Path -LiteralPath (Join-Path $Data $_) }
    Assert (-not $left) "program files left in the data folder: $($left -join ', ')"
}

# The RemoveFolderEx path comes from HKCU\Software\kybiy\GameOrbit\<version>\RM_RF*. After an upgrade only the
# installed version may have one (jpackage writes it at install time; this package clears it before it can run
# and the next upgrade deletes it first), and no value may point at, into or above the data folder.
function Assert-RemoveFolderValuesSafe([string]$installedVersion) {
    $dataDir = $Data.TrimEnd('\') + '\'
    foreach ($key in Get-ChildItem 'HKCU:\Software\kybiy\GameOrbit' -ErrorAction SilentlyContinue) {
        $props = Get-ItemProperty $key.PSPath
        foreach ($name in @($props.PSObject.Properties.Name | Where-Object { $_ -like 'RM_RF*' })) {
            $path = ([string]$props.$name).TrimEnd('\') + '\'
            Write-Host "    $($key.PSChildName)\$name = $path"
            Assert ($key.PSChildName -eq $installedVersion) "RemoveFolderEx value left under version $($key.PSChildName)"
            Assert (-not ($path.StartsWith($dataDir, 'OrdinalIgnoreCase') -or $dataDir.StartsWith($path, 'OrdinalIgnoreCase'))) "RemoveFolderEx value points at the data folder: $path"
        }
    }
}

# Keeps a change only in the WAL, with the connection open, while the installer runs.
function Start-WalHolder([string]$appDir) {
    $out = Join-Path $OutDir "wal-holder-$([guid]::NewGuid().ToString('N').Substring(0,6)).txt"
    $p = Start-Process java -ArgumentList @('-cp', "`"$appDir\app\*;$appDir\app\lib\*`"", "`"$Fixture`"", 'hold-wal', "`"$Data`"", "`"$Expected`"", '900') -RedirectStandardOutput $out -RedirectStandardError "$out.err" -NoNewWindow -PassThru
    for ($i = 0; $i -lt 120 -and -not (Select-String -Path $out -Pattern 'HOLDING' -Quiet -ErrorAction SilentlyContinue); $i++) {
        if ($p.HasExited) { throw "WAL holder exited ($($p.ExitCode)): $(Get-Content $out, "$out.err" -ErrorAction SilentlyContinue)" }
        Start-Sleep -Milliseconds 500
    }
    Assert (Select-String -Path $out -Pattern 'HOLDING' -Quiet) "WAL holder did not start"
    Write-Host "    $(Get-Content $out | Select-String HOLDING)"
    Assert ((Get-Item (Join-Path $Data 'library.db-wal')).Length -gt 0) "no WAL content before the upgrade"
    return $p
}

function Assert-RecoveryCopies([int]$min) {
    $copies = @(Get-ChildItem $Recovery -Directory -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'recovery-manifest.properties') })
    Assert ($copies.Count -ge $min -and $copies.Count -le 3) "verified recovery copies: $($copies.Count) (expected $min..3)"
}

# Files Windows will replace or delete at the next restart (HKLM Session Manager), only those in $root.
function Get-PendingRenames([string]$root, [string[]]$except = @()) {
    $ops = (Get-ItemProperty 'HKLM:\SYSTEM\CurrentControlSet\Control\Session Manager' -Name PendingFileRenameOperations -ErrorAction SilentlyContinue).PendingFileRenameOperations
    return @($ops | Where-Object { $_ -and $_.IndexOf($root, [StringComparison]::OrdinalIgnoreCase) -ge 0 } | Where-Object { $_ -notin $except })
}

function Get-RunningFrom([string]$folder) {
    return @(Get-CimInstance Win32_Process -Filter "Name='GameOrbit.exe'" | Where-Object { $_.ExecutablePath -and $_.ExecutablePath.StartsWith($folder, 'OrdinalIgnoreCase') })
}

# Installs an official release in %LOCALAPPDATA%\Programs\GameOrbit with synthetic data and Start with
# Windows on but turned off in Task Manager.
function Install-OfficialWithData([string]$installer, [string]$version, [string]$name) {
    Assert ((Invoke-Installer $installer "$($name -replace '\W', '')-install") -in 0, 3010) "$name install failed"
    Assert (@(Installed | Where-Object Version -eq $version).Count -eq 1) "$name ($version) is not installed"
    Assert (Test-Path (Join-Path $Programs 'GameOrbit.exe')) "$name is not in %LOCALAPPDATA%\Programs\GameOrbit"
    Assert-NoProgramInData
    Fixture seed $Data $Programs
    Set-ItemProperty $RunKey -Name GameOrbit -Value "`"$Programs\GameOrbit.exe`" --startup"
    New-Item $ApprovedKey -Force -ErrorAction SilentlyContinue | Out-Null
    Set-ItemProperty $ApprovedKey -Name GameOrbit -Value $Disabled -Type Binary   # turned off in Task Manager
}

function Assert-StartupKept() {
    $run = (Get-ItemProperty $RunKey -Name GameOrbit -ErrorAction SilentlyContinue).GameOrbit
    Assert ($run -eq "`"$Programs\GameOrbit.exe`" --startup") "Run value after upgrade: $run"
    $approved = (Get-ItemProperty $ApprovedKey -Name GameOrbit -ErrorAction SilentlyContinue).GameOrbit
    Assert ($approved -and -not (Compare-Object $approved $Disabled)) "Task Manager's 'disabled' was not kept"
}

# Starts the installed GameOrbit as "Start with Windows" does and lets it settle.
function Start-InstalledApp([int]$seconds) {
    $app = Start-Process (Join-Path $Programs 'GameOrbit.exe') -ArgumentList '--startup' -PassThru
    Start-Sleep -Seconds $seconds
    Assert (-not $app.HasExited) "GameOrbit did not keep running (exit $($app.ExitCode))"
    Assert ((Get-RunningFrom $Programs).Count -ge 1) "no GameOrbit process from $Programs"
    Fixture snapshot $Data $Programs   # what the running app has written so far is the data to keep
}

function Install-Beta1WithData() {
    Assert ((Invoke-Installer $Beta1Installer 'beta1-install') -in 0, 3010) "Beta 1 install failed"
    Assert (@(Installed | Where-Object Version -eq '0.1.201').Count -eq 1) "Beta 1 is not installed"
    Assert (Test-Path (Join-Path $Data 'GameOrbit.exe')) "Beta 1 is not in %LOCALAPPDATA%\GameOrbit"
    Fixture seed $Data $Data
    Set-ItemProperty $RunKey -Name GameOrbit -Value "`"$Data\GameOrbit.exe`" --startup"
    New-Item $ApprovedKey -Force -ErrorAction SilentlyContinue | Out-Null
    Set-ItemProperty $ApprovedKey -Name GameOrbit -Value $Disabled -Type Binary   # turned off in Task Manager
}

function Scenario([string]$name, [scriptblock]$body) {
    Write-Host "`n=== $name"
    try { & $body; $Results.Add([pscustomobject]@{ Scenario = $name; Result = 'PASS'; Detail = '' }) }
    catch {
        Write-Host "  FAIL: $($_.Exception.Message)"
        $appLog = Join-Path $Data 'logs\gameorbit.log'
        if (Test-Path $appLog) { Copy-Item $appLog (Join-Path $OutDir ("gameorbit-" + ($name -replace '[^0-9A-Za-z]+', '-') + ".log")) }
        $Results.Add([pscustomobject]@{ Scenario = $name; Result = 'FAIL'; Detail = $_.Exception.Message }) }
}

Reset-Runner

Scenario "1. Installation folder inside the data folder is rejected" {
    $code = Invoke-Installer $CandidateInstaller 'overlap' @("INSTALLDIR=`"$Data\`"")
    Assert ($code -notin 0, 3010) "installing into the data folder was accepted"
    Assert (-not (Installed)) "a product was installed"
    Assert (-not (Test-Path (Join-Path $Data 'GameOrbit.exe'))) "program files were written to the data folder"
}

Scenario "2. Clean install" {
    Reset-Runner
    Assert ((Invoke-Installer $CandidateInstaller 'candidate-clean') -in 0, 3010) "install failed"
    Assert ((Installed).Version -eq $CandidateVersion) "$CandidateVersion is not installed"
    Assert-SameTree $CandidateAppImage $Programs
    Assert-NoProgramInData
    Assert (-not (Test-Path $Recovery)) "a recovery copy was made with no data"
}

Scenario "3. Control: Beta 1 uninstall with the old installer reproduces the original data loss" {
    Reset-Runner
    Install-Beta1WithData
    Uninstall-All 'beta1-uninstall'
    $lost = -not (Test-Path (Join-Path $Data 'library.db'))
    Write-Host "  Beta 1 uninstall removed library.db: $lost; remaining in the data folder: $(@(Get-ChildItem $Data -Recurse -File -ErrorAction SilentlyContinue).Count) files"
    Assert $lost "the control did not reproduce the Beta 1 data loss: the test would not detect it"
}

Scenario "4. Beta 1 -> $CandidateName upgrade" {
    Reset-Runner
    Install-Beta1WithData
    $holder = Start-WalHolder $CandidateAppImage   # never the installed Beta 1 jars: that would lock its app folder
    try { $code = Invoke-Installer $CandidateInstaller 'beta1-to-candidate' } finally { if (-not $holder.HasExited) { $holder.Kill(); $holder.WaitForExit() } }
    Assert ($code -in 0, 3010) "upgrade failed ($code)"
    Assert-RecoveryCopies 1
    $now = @(Installed)
    Assert ($now.Count -eq 1 -and $now[0].Version -eq $CandidateVersion) "installed after upgrade: $($now.Version -join ', ')"
    Fixture verify $Data $Programs
    Fixture verify-copy $Recovery $Programs
    Assert-NoProgramInData
    Assert-SameTree $CandidateAppImage $Programs
    Assert-RemoveFolderValuesSafe $CandidateVersion
    $run = (Get-ItemProperty $RunKey -Name GameOrbit -ErrorAction SilentlyContinue).GameOrbit
    Assert ($run -eq "`"$Programs\GameOrbit.exe`" --startup") "Run value after upgrade: $run"
    $approved = (Get-ItemProperty $ApprovedKey -Name GameOrbit -ErrorAction SilentlyContinue).GameOrbit
    Assert ($approved -and -not (Compare-Object $approved $Disabled)) "Task Manager's 'disabled' was not kept"
}

Scenario "5. $CandidateName -> next version (test build) in the same folder" {
    Assert ((Invoke-Installer $NextInstaller 'candidate-to-next') -in 0, 3010) "upgrade failed"
    $now = @(Installed)
    Assert ($now.Count -eq 1 -and $now[0].Version -eq $NextVersion) "installed after upgrade: $($now.Version -join ', ')"
    Assert-SameTree $CandidateAppImage $Programs
    Fixture verify $Data $Programs
    Fixture verify-copy $Recovery $Programs
    $copies = @(Get-ChildItem $Recovery -Directory | Where-Object { Test-Path (Join-Path $_.FullName 'recovery-manifest.properties') })
    Assert ($copies.Count -ge 2 -and $copies.Count -le 3) "verified copies: $($copies.Count)"
}

Scenario "6. Downgrade is rejected" {
    $code = Invoke-Installer $CandidateInstaller 'downgrade'
    Assert ($code -notin 0, 3010) "the downgrade was accepted"
    $now = @(Installed)
    Assert ($now.Count -eq 1 -and $now[0].Version -eq $NextVersion) "installed after downgrade attempt: $($now.Version -join ', ')"
    Fixture verify $Data $Programs
}

Scenario "7. Full uninstall keeps data; reinstall recovers it" {
    Uninstall-All 'full-uninstall'
    Assert (-not (Installed)) "still installed"
    Assert (-not (Test-Path (Join-Path $Programs 'GameOrbit.exe'))) "program left after uninstall"
    Assert (Test-Path (Join-Path $Data 'library.db')) "the data folder was removed"
    Assert-RecoveryCopies 1
    Fixture verify $Data $CandidateAppImage
    Fixture verify-copy $Recovery $CandidateAppImage
    Assert ((Invoke-Installer $NextInstaller 'reinstall') -in 0, 3010) "reinstall failed"
    Assert ((Installed).Version -eq $NextVersion) "not reinstalled"
    Assert-SameTree $CandidateAppImage $Programs
    Fixture verify $Data $Programs
    Assert-RecoveryCopies 1
}

Scenario "8. Interrupted upgrade (recovery copy fails) is rolled back" {
    Reset-Runner
    Install-Beta1WithData
    Set-Content -LiteralPath $Recovery -Value 'blocks the recovery folder'   # a file where the folder must go
    $code = Invoke-Installer $CandidateInstaller 'interrupted-upgrade'
    Assert ($code -notin 0, 3010) "the upgrade succeeded without a recovery copy"
    $now = @(Installed)
    Assert ($now.Count -eq 1 -and $now[0].Version -eq '0.1.201') "installed after the failed upgrade: $($now.Version -join ', ')"
    Assert (Test-Path (Join-Path $Data 'GameOrbit.exe')) "Beta 1 program missing after rollback"
    Assert (-not (Test-Path (Join-Path $Programs 'GameOrbit.exe'))) "$CandidateName files left after rollback"
    Fixture verify $Data $Data
    Remove-Item -LiteralPath $Recovery -Force
    Assert ((Invoke-Installer $CandidateInstaller 'retry-upgrade') -in 0, 3010) "the retried upgrade failed"
    Fixture verify $Data $Programs
    Fixture verify-copy $Recovery $Programs
}

Scenario "9. Upgrade while Beta 1 is running" {
    Reset-Runner
    Install-Beta1WithData
    $app = Start-Process (Join-Path $Data 'GameOrbit.exe') -PassThru
    Start-Sleep -Seconds 30
    Assert (-not $app.HasExited) "Beta 1 did not keep running (exit $($app.ExitCode))"
    Fixture snapshot $Data $Data   # what the running app has written so far is the data to keep
    $code = Invoke-Installer $CandidateInstaller 'upgrade-while-running'
    Stop-GameOrbit
    $now = @(Installed)
    if ($code -in 0, 3010) {
        Assert ($now.Count -eq 1 -and $now[0].Version -eq $CandidateVersion) "installed after upgrade: $($now.Version -join ', ')"
        Fixture verify $Data $Programs
        Fixture verify-copy $Recovery $Programs
        Assert-SameTree $CandidateAppImage $Programs
        $left = @('GameOrbit.exe', 'app', 'runtime') | Where-Object { Test-Path -LiteralPath (Join-Path $Data $_) }
        $Results.Add([pscustomobject]@{ Scenario = '9a. (info) running Beta 1'; Result = 'INFO'; Detail = "upgrade exit $code; program files still in the data folder while it ran: $(if ($left) { $left -join ', ' } else { 'none' })" })
        # Files in use could not be removed by the installer; the installed app finishes it at its next start.
        $next = Start-Process (Join-Path $Programs 'GameOrbit.exe') -PassThru
        for ($i = 0; $i -lt 120 -and (@('GameOrbit.exe', 'app', 'runtime') | Where-Object { Test-Path -LiteralPath (Join-Path $Data $_) }); $i++) { Start-Sleep -Milliseconds 500 }
        Stop-GameOrbit
        Assert-NoProgramInData
        Assert (Test-Path (Join-Path $Data 'library.db')) "the database is missing after the app started"
        Fixture verify-copy $Recovery $Programs
    } else {
        Assert ($now.Count -eq 1 -and $now[0].Version -eq '0.1.201') "failed upgrade left: $($now.Version -join ', ')"
        Fixture verify $Data $Data
        $Results.Add([pscustomobject]@{ Scenario = '9a. (info) running Beta 1'; Result = 'INFO'; Detail = "upgrade refused (exit $code), Beta 1 and data intact" })
    }
}

Scenario "10. Upgrade with the database locked by another process is rolled back" {
    Reset-Runner
    Install-Beta1WithData
    $lock = [IO.File]::Open((Join-Path $Data 'library.db'), 'Open', 'ReadWrite', 'None')
    try { $code = Invoke-Installer $CandidateInstaller 'upgrade-db-locked' } finally { $lock.Dispose() }
    Assert ($code -notin 0, 3010) "the upgrade succeeded without a verified copy of a locked database"
    $now = @(Installed)
    Assert ($now.Count -eq 1 -and $now[0].Version -eq '0.1.201') "installed after the failed upgrade: $($now.Version -join ', ')"
    Assert (-not (Test-Path (Join-Path $Programs 'GameOrbit.exe'))) "$CandidateName files left after rollback"
    Assert (-not @(Get-ChildItem $Recovery -Directory -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'recovery-manifest.properties') })) "a copy was marked verified"
    Fixture verify $Data $Data
    Assert ((Invoke-Installer $CandidateInstaller 'retry-after-lock') -in 0, 3010) "retry after unlocking failed"
    Fixture verify $Data $Programs
    Fixture verify-copy $Recovery $Programs
}

Scenario "11. Stale GameShelf data is not migrated over lost GameOrbit data" {
    # State after scenario 10: Candidate installed, data and a verified recovery copy present.
    Stop-GameOrbit
    $legacyExpected = Join-Path $OutDir 'legacy-expected.properties'
    Fixture seed $Legacy $Programs $legacyExpected
    New-Item -ItemType Directory (Join-Path $Legacy 'backup-before-gameorbit-20261126-120000-abcdef') -Force | Out-Null   # left by a Beta 1 migration
    Remove-Item -LiteralPath $Data -Recurse -Force   # GameOrbit data lost (as with the Beta 1 installer)
    $app = Start-Process (Join-Path $Programs 'GameOrbit.exe') -PassThru
    $log = Join-Path $Data 'logs\gameorbit.log'
    $warned = { (Test-Path -LiteralPath $log) -and (Select-String -LiteralPath $log -Pattern 'not imported again' -Quiet) }
    for ($i = 0; $i -lt 240 -and -not (& $warned); $i++) { Start-Sleep -Milliseconds 500 }
    Start-Sleep -Seconds 5
    Stop-GameOrbit
    Assert (& $warned) "no 'not imported again' warning in the app log (app started: $(-not $app.HasExited -or $app.ExitCode -eq -1))"
    Fixture absent $Data $Programs 'custom:1'   # a game only the GameShelf copy has after the data loss
    Assert (-not (Test-Path (Join-Path $Data '.migrated-from-gameshelf'))) "a migration marker was written"
    Fixture verify $Legacy $Programs $legacyExpected   # GameShelf untouched
    Assert-RecoveryCopies 1
}

function Test-OfficialUpgrade([string]$label, [string]$installer, [string]$version, [string]$name) {
    Scenario "$label. $name (official) -> $CandidateName upgrade; downgrade back refused" {
        Reset-Runner
        Install-OfficialWithData $installer $version $name
        $holder = Start-WalHolder $CandidateAppImage   # never the installed jars: that would lock its app folder
        try { $code = Invoke-Installer $CandidateInstaller "$($name -replace '\W', '')-to-candidate" } finally { if (-not $holder.HasExited) { $holder.Kill(); $holder.WaitForExit() } }
        Assert ($code -in 0, 3010) "upgrade failed ($code)"
        Assert-RecoveryCopies 1
        $now = @(Installed)
        Assert ($now.Count -eq 1 -and $now[0].Version -eq $CandidateVersion) "installed after upgrade: $($now.Version -join ', ')"
        Fixture verify $Data $Programs
        Fixture verify-copy $Recovery $Programs
        Assert-NoProgramInData
        Assert-SameTree $CandidateAppImage $Programs
        Assert-RemoveFolderValuesSafe $CandidateVersion
        Assert-StartupKept

        $code = Invoke-Installer $installer "downgrade-to-$($name -replace '\W', '')"
        Assert ($code -notin 0, 3010) "the downgrade to $name was accepted"
        $now = @(Installed)
        Assert ($now.Count -eq 1 -and $now[0].Version -eq $CandidateVersion) "installed after the downgrade attempt: $($now.Version -join ', ')"
        Assert-SameTree $CandidateAppImage $Programs
        Fixture verify $Data $Programs
    }
}
if ($OlderInstaller) { Test-OfficialUpgrade '12a' $OlderInstaller $OlderVersion $OlderName }
if ($PreviousInstaller) { Test-OfficialUpgrade '12b' $PreviousInstaller $PreviousVersion $PreviousName }


# --- Upgrades while GameOrbit runs (Beta 2 -> Beta 3 on a real computer asked for a Windows restart: GameOrbit
# was open in the tray and its windowless jpackage launcher kept Restart Manager from closing it). ---

# GameOrbit as "Start with Windows" opens it: the exact Run command line, seeded with startup.minimized=true,
# so it goes to the tray. Fails if a GameOrbit window is visible.
function Start-FromRunKey([int]$seconds) {
    $cmd = (Get-ItemProperty $RunKey -Name GameOrbit).GameOrbit
    Assert ($cmd -like '*GameOrbit.exe*--startup*') "unexpected Run value: $cmd"
    Start-Process (Join-Path $Programs 'GameOrbit.exe') -ArgumentList '--startup' | Out-Null
    Start-Sleep -Seconds $seconds
    $procs = Get-RunningFrom $Programs
    Assert ($procs.Count -ge 1) "GameOrbit is not running"
    $visible = @($procs | ForEach-Object { Get-Process -Id $_.ProcessId -ErrorAction SilentlyContinue } | Where-Object { $_.MainWindowHandle -ne [IntPtr]::Zero })
    Assert ($visible.Count -eq 0) "GameOrbit shows a window; expected only the tray ($($visible.MainWindowTitle -join ', '))"
}

# A "game" GameOrbit tracks: the seeded manual game local:lifecycle (C:\Games\Tracked\tracked.exe), a copy
# of ping.exe. The file exists before GameOrbit starts, as an installed game's would. A copy left running by
# an earlier scenario is stopped first.
function New-TrackedGameFile() {
    Get-Process tracked -ErrorAction SilentlyContinue | Where-Object { $_.Path -like 'C:\Games\Tracked\*' } | Stop-Process -Force
    New-Item -ItemType Directory -Force 'C:\Games\Tracked' | Out-Null
    Copy-Item "$env:SystemRoot\System32\PING.EXE" 'C:\Games\Tracked\tracked.exe' -Force
}
function Start-TrackedGame() {
    return Start-Process 'C:\Games\Tracked\tracked.exe' -ArgumentList '-n', '3000', '127.0.0.1' -WindowStyle Hidden -PassThru
}

# Unrelated processes that must survive the installation: a console process and a GUI application.
function Start-Sentinels() {
    $console = Start-Process powershell.exe -ArgumentList '-NoProfile', '-Command', 'Start-Sleep -Seconds 1800' -WindowStyle Hidden -PassThru
    $gui = Start-Process notepad.exe -PassThru
    return @($console, $gui)
}

function Assert-NoWindowsRestart([datetime]$since, [int]$code) {
    Assert ($code -ne 1641) "the installer started a Windows restart (1641)"
    $restart = @(Get-WinEvent -FilterHashtable @{ LogName = 'System'; Id = 1074; StartTime = $since } -ErrorAction SilentlyContinue)
    Assert ($restart.Count -eq 0) "a restart or shutdown was requested: $($restart[0].Message)"
}

# Upgrade while GameOrbit runs in the tray after "Start with Windows", with a game being tracked.
# $expectShutdownLog: the closed version logs its Windows-requested shutdown (Beta 4 and later).
function Test-RunningUpgrade([string]$label, [string]$installer, [string]$expectedVersion, [string[]]$extra, [bool]$expectShutdownLog, [bool]$expectRelaunch) {
    New-TrackedGameFile
    Start-FromRunKey 30
    $gameStart = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    $game = Start-TrackedGame
    $sentinels = Start-Sentinels
    Start-Sleep -Seconds 45   # the game is tracked; a running app is reopened only after 60 s
    # Precondition, so a later failure means the upgrade lost playtime, not that tracking never began.
    $tracked = & java -cp "$Programs\app\*;$Programs\app\lib\*" $Fixture played $Data 'local:lifecycle' $gameStart 2>$null
    Write-Host "    tracked before the upgrade: $tracked"
    if ($LASTEXITCODE -ne 0) { $sentinels + $game | Where-Object { -not $_.HasExited } | ForEach-Object { $_.Kill() } }
    Assert ($LASTEXITCODE -eq 0) "test setup: GameOrbit did not track the game before the upgrade ($tracked)"
    Fixture snapshot $Data $Programs   # everything but the tracked session must survive unchanged
    $before = @(Get-RunningFrom $Programs | ForEach-Object ProcessId)
    $baseline = Get-PendingRenames $Programs
    $log = Join-Path $Data 'logs\gameorbit.log'
    $logBefore = if (Test-Path $log) { (Get-Content $log).Count } else { 0 }
    $since = Get-Date
    $installStart = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    try {
        $code = Invoke-Installer $installer "$label-running" $extra
        $pending = Get-PendingRenames $Programs $baseline
        Start-Sleep -Seconds 20   # Restart Manager reopens registered applications after the installation
        $after = @(Get-RunningFrom $Programs)
        $alive = @($sentinels | Where-Object { -not $_.HasExited })
        $gameAlive = -not $game.HasExited
    } finally {
        $sentinels + $game | Where-Object { -not $_.HasExited } | ForEach-Object { $_.Kill() }
    }
    $newLines = if (Test-Path $log) { @(Get-Content $log | Select-Object -Skip $logBefore) } else { @() }
    Assert ($code -eq 0) "exit $code (3010 = restart required: the running GameOrbit was not closed)"
    Assert-NoWindowsRestart $since $code
    Assert ($pending.Count -eq 0) "file operations left for the next restart: $($pending -join ', ')"
    Assert ($alive.Count -eq 2) "an unrelated process was terminated by the installer"
    Assert $gameAlive "the tracked game was terminated by the installer"
    Assert (-not (@($after | ForEach-Object ProcessId) | Where-Object { $_ -in $before })) "the previous GameOrbit process kept running"
    $now = @(Installed)
    Assert ($now.Count -eq 1 -and $now[0].Version -eq $expectedVersion) "installed after upgrade: $($now.Version -join ', ')"
    Assert-SameTree $CandidateAppImage $Programs

    # Relaunch: one GameOrbit (launcher + its JVM) at most; a second start must not add an instance.
    if ($expectRelaunch) {
        Assert ($after.Count -ge 1) "GameOrbit was not reopened after the upgrade"
        $extraStart = Start-Process (Join-Path $Programs 'GameOrbit.exe') -PassThru
        Start-Sleep -Seconds 15
        $instances = @(Get-RunningFrom $Programs)
        $launchers = @($instances | Where-Object { $p = $_.ParentProcessId; -not ($instances | Where-Object ProcessId -eq $p) })
        Assert ($launchers.Count -eq 1) "GameOrbit instances after the relaunch and a second start: $($launchers.Count)"
        Assert $extraStart.HasExited "the second start did not hand over to the running instance and exit"
    }
    Stop-GameOrbit

    # Data: unchanged except the tracked session; SQLite consistent; playtime of the running game kept.
    # Allowed to change while GameOrbit runs: the tracked session and the game's total, and the time of the
    # last update check (written by the app itself). Everything else, every other setting included, must match.
    $running = 'session,game,setting.update.lastCheck'
    $vx = & java -cp "$Programs\app\*;$Programs\app\lib\*" $Fixture verify-except $Data $Expected $running 2>$null
    Assert ($LASTEXITCODE -eq 0) "data changed beyond the tracked session: $vx"
    $played = & java -cp "$Programs\app\*;$Programs\app\lib\*" $Fixture played $Data 'local:lifecycle' $gameStart 2>$null
    Write-Host "    played: $played"
    Assert ($LASTEXITCODE -eq 0) "no recorded session for the tracked game, or integrity_check failed: $played"
    $seconds = [long](([regex]::Match("$played", 'seconds=(\d+)')).Groups[1].Value)
    $expectedSeconds = [math]::Floor(($installStart - $gameStart) / 1000)
    Assert ($seconds -ge $expectedSeconds - 12) "tracked playtime $seconds s, expected about $expectedSeconds s before the installer closed GameOrbit"
    # The installer's recovery copy was taken after the snapshot, while the game was still being tracked.
    $vc = & java -cp "$Programs\app\*;$Programs\app\lib\*" $Fixture verify-copy-except $Recovery $Expected $running 2>&1 |
        ForEach-Object { "$_" } | Where-Object { $_ -notmatch '^WARNING:' }
    $vcCode = $LASTEXITCODE
    Get-ChildItem $Recovery -Directory -ErrorAction SilentlyContinue | ForEach-Object {
        $m = Join-Path $_.FullName 'recovery-manifest.properties'
        Write-Host "    recovery copy $($_.Name): $(if (Test-Path $m) { (Select-String -Path $m -Pattern '^status=').Line } else { 'no manifest' })"
    }
    Assert ($vcCode -eq 0) "the installer's recovery copy differs: $(($vc | Select-Object -Last 6) -join ' | ')"
    Assert-StartupKept
    $shutdown = @($newLines | Select-String 'Shutdown requested by Windows: final checkpoint saved')
    if ($expectShutdownLog) { Assert ($shutdown.Count -ge 1) "no 'final checkpoint saved' in the log: the shutdown routine did not complete" }
    $relaunched = @($newLines | Select-String 'GameOrbit initialized').Count
    $Results.Add([pscustomobject]@{ Scenario = "$label (info)"; Result = 'INFO'; Detail = "exit $code; tracked $seconds s of ~$expectedSeconds s; shutdown logged: $($shutdown.Count); processes after: $($after.Count); started after install: $relaunched" })
}

if ($PreviousInstaller) {
    Scenario "13. Upgrade while $PreviousName runs in the tray after Start with Windows, a game being tracked" {
        Reset-Runner
        Install-OfficialWithData $PreviousInstaller $PreviousVersion $PreviousName
        Test-RunningUpgrade '13' $CandidateInstaller $CandidateVersion @() $false $false
    }
}

# REINSTALLMODE=amus makes Windows Installer replace every file even though the next-test build has the same
# program files, so files in use by the running candidate must really be released.
Scenario "14. Upgrade while $CandidateName runs in the tray after Start with Windows, a game being tracked" {
    Reset-Runner
    Assert ((Invoke-Installer $CandidateInstaller 'candidate-for-running') -in 0, 3010) "install failed"
    Fixture seed $Data $Programs
    Set-ItemProperty $RunKey -Name GameOrbit -Value "`"$Programs\GameOrbit.exe`" --startup"
    New-Item $ApprovedKey -Force -ErrorAction SilentlyContinue | Out-Null
    Set-ItemProperty $ApprovedKey -Name GameOrbit -Value $Disabled -Type Binary   # turned off in Task Manager, as in 13
    Test-RunningUpgrade '14' $NextInstaller $NextVersion @('REINSTALLMODE=amus') $true $true
}
# A process Restart Manager may not close (SYSTEM, session 0) holds a program file while GameOrbit is
# uninstalled. Either it was closed anyway (exit 0, nothing pending) or the restart is requested (3010)
# with the file operation registered. Exit 0 with a file operation left for a restart would be a
# suppressed restart and fails.
Scenario "15. A genuinely required restart is reported, not suppressed" {
    Reset-Runner
    Assert ((Invoke-Installer $CandidateInstaller 'candidate-for-held-file') -in 0, 3010) "install failed"
    Fixture seed $Data $Programs
    $jar = (Get-ChildItem (Join-Path $Programs 'app') -Filter '*.jar' | Select-Object -First 1).FullName
    $hold = "`$f = [IO.File]::Open('$($jar -replace "'", "''")', 'Open', 'Read', 'Read'); Start-Sleep -Seconds 900"
    $task = 'GameOrbitLifecycleHeldFile'
    $action = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument "-NoProfile -NonInteractive -EncodedCommand $([Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($hold)))"
    Register-ScheduledTask -TaskName $task -Action $action -Principal (New-ScheduledTaskPrincipal -UserId 'SYSTEM' -LogonType ServiceAccount -RunLevel Highest) -Force | Out-Null
    try {
        Start-ScheduledTask -TaskName $task
        $held = $false
        for ($i = 0; $i -lt 60 -and -not $held; $i++) {
            Start-Sleep -Milliseconds 500
            try { $s = [IO.File]::Open($jar, 'Open', 'ReadWrite', 'ReadWrite'); $s.Dispose() } catch { $held = $true }
        }
        Assert $held "the SYSTEM process did not open $jar"
        $baseline = Get-PendingRenames $Programs
        $log = Join-Path $OutDir 'uninstall-held-file.log'
        $p = Start-Process msiexec.exe -ArgumentList @('/x', (Installed)[0].Code, '/qn', '/norestart', '/l*v', "`"$log`"") -PassThru
        if (-not $p.WaitForExit(900000)) { $p.Kill(); throw "uninstall did not finish" }
        $code = $p.ExitCode
        $pending = Get-PendingRenames $Programs $baseline
        $stillHeld = (Get-ScheduledTask -TaskName $task).State -eq 'Running'
        Write-Host "  uninstall with a held file -> exit $code; holder running: $stillHeld; pending: $($pending.Count)"
        Assert ($code -in 0, 3010) "uninstall failed ($code)"
        Assert (-not (Installed)) "still installed"
        if ($code -eq 0) { Assert ($pending.Count -eq 0) "exit 0 with file operations left for the next restart (suppressed restart): $($pending -join ', ')" }
        else { Assert ($pending.Count -gt 0) "exit 3010 without a pending file operation in $Programs" }
        Assert (Test-Path (Join-Path $Data 'library.db')) "the data folder was removed"
        Fixture verify $Data $CandidateAppImage
        $Results.Add([pscustomobject]@{ Scenario = '15a. (info) held file'; Result = 'INFO'; Detail = "exit $code; holder still running: $stillHeld; file operations pending for the restart: $($pending.Count)" })
    } finally {
        Stop-ScheduledTask -TaskName $task -ErrorAction SilentlyContinue
        Unregister-ScheduledTask -TaskName $task -Confirm:$false -ErrorAction SilentlyContinue
    }
}
Reset-Runner

$summary = @("## Installer lifecycle", "", "| Scenario | Result | Detail |", "|---|---|---|") +
    ($Results | ForEach-Object { "| $($_.Scenario) | $($_.Result) | $($_.Detail -replace '\|', '/') |" }) +
    @("", "Not covered: power loss or a killed msiexec in the middle of the transaction; signed installers; other Windows versions than the runner's.")
$summary | Set-Content (Join-Path $OutDir 'lifecycle-summary.md') -Encoding utf8
if ($env:GITHUB_STEP_SUMMARY) { $summary | Add-Content $env:GITHUB_STEP_SUMMARY -Encoding utf8 }
$summary | ForEach-Object { Write-Host $_ }
if ($Results | Where-Object Result -eq 'FAIL') { exit 1 }
