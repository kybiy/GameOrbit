<#
  Gera a pasta --resource-dir do instalador: o main.wxs do próprio jpackage (extraído do JDK que
  roda o build, para não divergir da versão do JDK) + a limpeza da entrada "Iniciar com o Windows".

  Na desinstalação (não em atualizações), remove HKCU\...\Run\GameOrbit somente se o valor for
  exatamente o desta instalação ("<INSTALLDIR>GameOrbit.exe" --startup, sem diferenciar maiúsculas).
  Uma cópia portátil ou outra instalação nunca perde a sua entrada. O instalador não cria a entrada:
  a opção continua desativada por padrão. Remove também o valor GameOrbit de StartupApproved\Run
  (chave liga/desliga do Gerenciador de Tarefas), na mesma condição.

  Na desinstalação (não em atualizações), executa também "GameOrbit.exe --cleanup-direct-launch" para o
  usuário que desinstala: remove force-renderer-accessibility do launcher_settings.json do Minecraft
  somente se o registro de propriedade provar que o GameOrbit a adicionou e o Launcher estiver fechado
  (com Launcher aberto, só avisa quando há interface). Falhas são ignoradas (Return="ignore").

  Dados do usuário: a pasta de instalação (%LOCALAPPDATA%\GameOrbit) é também a pasta de dados. O
  RemoveFolderEx que o jpackage gera apagaria tudo ao atualizar ou desinstalar; as ações
  GameOrbitKeepData* o neutralizam nesta versão e na desinstalação da versão anterior (detalhes abaixo).

  overrides.wxi: bloqueia instalar uma versão mais antiga sobre uma mais nova (downgrade).

  Uso: .\scripts\new-installer-resources.ps1 -OutDir <pasta>   (falha se o main.wxs mudar de formato)
#>
# -Template: a jpackage main.wxs to use instead of the running JDK's (to check another JDK's format).
param([Parameter(Mandatory)][string]$OutDir, [string]$Template = '')
$ErrorActionPreference = 'Stop'

if ($Template) {
    if (Test-Path $OutDir) { Remove-Item $OutDir -Recurse -Force }
    New-Item -ItemType Directory -Force $OutDir | Out-Null
    $wxs = [IO.File]::ReadAllText((Resolve-Path $Template))
} else {
    $jpackage = (Get-Command jpackage -ErrorAction Stop).Source
    $jdk = Split-Path (Split-Path $jpackage -Parent) -Parent
    $jimage = Join-Path $jdk 'bin\jimage.exe'
    $modules = Join-Path $jdk 'lib\modules'
    if (-not (Test-Path $jimage) -or -not (Test-Path $modules)) { throw "jimage/lib\modules não encontrados em $jdk." }

    if (Test-Path $OutDir) { Remove-Item $OutDir -Recurse -Force }
    $extract = Join-Path $OutDir '.jdk'
    New-Item -ItemType Directory -Force $extract | Out-Null
    & $jimage extract --dir $extract --include 'regex:/jdk.jpackage/jdk/jpackage/internal/resources/main\.wxs' $modules
    if ($LASTEXITCODE -ne 0) { throw "jimage falhou ($LASTEXITCODE)." }
    $source = Join-Path $extract 'jdk.jpackage\jdk\jpackage\internal\resources\main.wxs'
    if (-not (Test-Path $source)) { throw "main.wxs do jpackage não encontrado." }
    $wxs = [IO.File]::ReadAllText($source)
    Remove-Item $extract -Recurse -Force
}

# User data protection. jpackage's per-user installer adds util:RemoveFolderEx on INSTALLDIR (table
# WixRemoveFolderEx, uninstall mode): it deletes the whole folder, recursively. INSTALLDIR is
# %LOCALAPPDATA%\GameOrbit, which is also GameOrbit's data folder (library.db, backups, logs, cache),
# so every upgrade (the previous version is uninstalled first) and every uninstall erased the user's
# library, playtime, settings and SteamGridDB key. Files in use were deleted at the next reboot.
# The folder path comes only from a registry search (HKCU\Software\<vendor>\GameOrbit\<version>,
# value $removeFolderProperty); WixRemoveFoldersEx skips a row whose property is empty.
#  1. GameOrbitKeepDataInOldUninstall: before InstallInitialize (so before the previous version is
#     removed), deletes that value (and nothing else) under every HKCU\Software\kybiy\GameOrbit\<key>,
#     so the uninstall of an older version (Alpha/Beta 1, whose cached MSI still has the row) finds no
#     folder to remove. reg.exe failures are ignored (no previous version = nothing to delete).
#  2. GameOrbitKeepDataInThisUninstall: right after AppSearch, clears the property in this package,
#     so its own uninstall or replacement never removes the folder. Windows Installer still removes
#     the files it installed. scripts/inspect-installer.ps1 fails if the property name ever changes.
# Since Beta 2 the program is installed in %LOCALAPPDATA%\Programs\GameOrbit (build-windows.ps1
# --install-dir), never in the data folder:
#  3. GameOrbitRejectDataDirOverlap: aborts before any change if the chosen folder is the data folder,
#     is inside it or contains it.
#  4. GameOrbitRecoveryCopy (deferred, Return="check", right after InstallFiles): the new
#     GameOrbit.exe copies the data folder to %LOCALAPPDATA%\GameOrbit-recovery\<time> (SQLite through
#     VACUUM INTO, so WAL contents are included; the SteamGridDB key stays DPAPI-sealed) and verifies
#     it. Any failure rolls the installation back.
#  5. RemoveExistingProducts runs only after InstallExecute, i.e. after that verified copy: if the
#     copy fails, the previous version is still installed and untouched.
#  6. GameOrbitFinishUpgrade (after RemoveExistingProducts): removes the program files Beta 1 may leave
#     in the data folder (only GameOrbit.exe, app and runtime of a jpackage layout: their component ids
#     equal this version's, so Windows Installer can keep them), and a "Start with Windows" entry that pointed
#     to the previous installation now points to this one; Task Manager's on/off switch is untouched.
# The Programs folder component exists only because WiX (ICE64) requires a RemoveFolder row for a
# per-user folder; it removes %LOCALAPPDATA%\Programs only if it is empty. Its Directory id is
# jpackage's id for that folder (stable across JDK 21/25); light.exe fails the build if it changes.
$removeFolderProperty = 'RM_RF48431AECBD69377EA800D62616352F20'
$programsDirId = 'dir3b50371ef2d03bb0b1971278ecbab3a3'
$runKey = 'Software\Microsoft\Windows\CurrentVersion\Run'
$approvedKey = 'Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\Run'
# Files in use (Beta 2 -> Beta 3 restart request): a running GameOrbit is two processes, the jpackage
# launcher (no window; Restart Manager type "unknown") and its child JVM (the window). Restart Manager
# refuses to close an "unknown" app unless forced (ERROR_FAIL_NOACTION_REBOOT), so every upgrade or
# uninstall while GameOrbit was open, for example in the tray after "Start with Windows", ended in
# "restart required" (Windows Installer events 1025/1310/1038 reason 1; RM event 10005).
# Forcing Restart Manager (MSIRMSHUTDOWN=1) is not used: it also force-closes any other program that
# holds one of GameOrbit's files (an antivirus, a backup tool), which is not acceptable. Restart Manager is
# not used at all (MSIRESTARTMANAGERCONTROL=Disable): even with DisableShutdown, a silent installation still
# shut down other programs holding files (installer lifecycle scenario 16, 2026-12-09). Instead:
#  - GameOrbitCloseForUpdate (immediate, after the data folder is known and before InstallValidate; upgrades
#    and uninstalls only) asks a running GameOrbit to close. If GameOrbit's instance lock in the data folder
#    is held, it writes close-for-update.request naming this installation's GameOrbit.exe. Only the instance
#    holding the lock reads it (Beta 4 and later), and it closes only if the request names its own
#    executable: it saves the library and exits normally. If no instance takes the request within 8 s
#    (an older version), it is removed. Otherwise the step waits up to 60 s for the lock to be released and the program's jar files to be closed (the process has exited).
#    It never kills anything and never fails the installation.
#  - With Restart Manager disabled, Windows Installer's own files-in-use check closes nothing. With the full
#    UI it lists the programs so the user can close them and retry, continue (a restart is then required)
#    or cancel; silently, a file still in use is replaced at the next restart and the result is 3010.
#    A GameOrbit older than Beta 4 does not read the request, so upgrading while it runs requires a restart
#    (or closing it first).
$closeScript = @'
$exe = Join-Path $dir 'GameOrbit.exe'
$req = Join-Path $data 'close-for-update.request'
$lock = Join-Path $data 'instance.lock'
function Held { if (-not (Test-Path -LiteralPath $lock)) { return $false }; try { $s = [IO.File]::Open($lock, 'Open', 'ReadWrite', 'None'); $s.Dispose(); return $false } catch { return $true } }
function JarsInUse { foreach ($j in @(Get-ChildItem -LiteralPath (Join-Path $dir 'app') -Filter *.jar -ErrorAction SilentlyContinue)) { try { $s = [IO.File]::Open($j.FullName, 'Open', 'Read', 'None'); $s.Dispose() } catch { return $true } }; return $false }
if (@(Get-Process -Name GameOrbit -ErrorAction SilentlyContinue).Count -eq 0 -or -not (Held)) { exit 0 }
try { [IO.File]::WriteAllText($req, $exe) } catch { exit 0 }
$end = (Get-Date).AddSeconds(8)
while ((Test-Path -LiteralPath $req) -and (Get-Date) -lt $end) { Start-Sleep -Milliseconds 250 }
if (Test-Path -LiteralPath $req) { Remove-Item -LiteralPath $req -ErrorAction SilentlyContinue; exit 0 }
$end = (Get-Date).AddSeconds(60)
while (((Held) -or (JarsInUse)) -and (Get-Date) -lt $end) { Start-Sleep -Milliseconds 250 }
exit 0
'@
# One line, XML-escaped; no double quotes (it is passed inside -Command "..."). The Property value is
# substituted verbatim into ExeCommand (substituted text is not formatted again).
if ($closeScript.Contains('"')) { throw 'close script must not contain double quotes' }
$closeScriptXml = [Security.SecurityElement]::Escape((($closeScript -split "`r?`n") | Where-Object { $_.Trim() }) -join '; ')
$declarations = @"

    <!-- GameOrbit: files in use (see scripts/new-installer-resources.ps1). No forced shutdown. -->
    <Property Id="MSIRESTARTMANAGERCONTROL" Value="Disable" />
    <Property Id="GAMEORBIT_CLOSE_SCRIPT" Value="$closeScriptXml" />
    <CustomAction Id="GameOrbitCloseForUpdate" Directory="TARGETDIR" Execute="immediate" Return="ignore"
      ExeCommand="&quot;[SystemFolder]WindowsPowerShell\v1.0\powershell.exe&quot; -NoProfile -NonInteractive -ExecutionPolicy Bypass -WindowStyle Hidden -Command &quot;`$dir = '[INSTALLDIR]'; `$data = '[GAMEORBIT_DATA_DIR]'; [GAMEORBIT_CLOSE_SCRIPT]&quot;" />

    <!-- GameOrbit: "Start with Windows" cleanup (see scripts/new-installer-resources.ps1). -->
    <Property Id="GAMEORBIT_RUN_VALUE">
      <RegistrySearch Id="GameOrbitRunValue" Root="HKCU" Key="$runKey" Name="GameOrbit" Type="raw" />
    </Property>
    <CustomAction Id="GameOrbitOwnRunValue" Property="GAMEORBIT_OWN_RUN_VALUE" Value="&quot;[INSTALLDIR]GameOrbit.exe&quot; --startup" />
    <CustomAction Id="GameOrbitRemoveRunValue" Directory="TARGETDIR" Execute="immediate" Return="ignore"
      ExeCommand="&quot;[SystemFolder]reg.exe&quot; delete &quot;HKCU\$runKey&quot; /v GameOrbit /f" />
    <CustomAction Id="GameOrbitRemoveApprovedValue" Directory="TARGETDIR" Execute="immediate" Return="ignore"
      ExeCommand="&quot;[SystemFolder]reg.exe&quot; delete &quot;HKCU\$approvedKey&quot; /v GameOrbit /f" />
    <!-- GameOrbit: experimental Minecraft direct launch cleanup (DirectLaunchUninstall). The installed
         GameOrbit.exe runs headless, removes force-renderer-accessibility only if GameOrbit recorded
         adding it and the launcher is closed, and always exits 0. The trailing "." keeps the folder
         properties (which end in a backslash) from escaping the closing quote. -->
    <!-- GameOrbit: keep user data (see scripts/new-installer-resources.ps1). INSTALLDIR is also the data folder. -->
    <CustomAction Id="GameOrbitKeepDataInOldUninstall" Directory="TARGETDIR" Execute="immediate" Return="ignore"
      ExeCommand="&quot;[SystemFolder]cmd.exe&quot; /d /c for /f &quot;delims=&quot; %k in ('[SystemFolder]reg.exe query HKCU\Software\kybiy\GameOrbit') do [SystemFolder]reg.exe delete &quot;%k&quot; /v $removeFolderProperty /f" />
    <CustomAction Id="GameOrbitKeepDataInThisUninstall" Property="$removeFolderProperty" Value="[GAMEORBIT_NO_FOLDER_TO_REMOVE]" />
    <CustomAction Id="GameOrbitSetDataDir" Property="GAMEORBIT_DATA_DIR" Value="[LocalAppDataFolder]GameOrbit\" />
    <CustomAction Id="GameOrbitRejectDataDirOverlap" Error="The installation folder [INSTALLDIR] cannot be GameOrbit's data folder ([GAMEORBIT_DATA_DIR]), be inside it or contain it. Choose another folder. Nothing was changed." />
    <CustomAction Id="GameOrbitInstallUiFlag" Property="GAMEORBIT_INSTALL_UI" Value="--ui" />
    <CustomAction Id="GameOrbitRecoveryCopy" Directory="INSTALLDIR" Execute="deferred" Impersonate="yes" Return="check"
      ExeCommand="&quot;[INSTALLDIR]GameOrbit.exe&quot; --installer-recovery-copy --localappdata &quot;[LocalAppDataFolder].&quot; [GAMEORBIT_INSTALL_UI]" />
    <CustomAction Id="GameOrbitFinishUpgrade" Directory="INSTALLDIR" Execute="immediate" Return="ignore"
      ExeCommand="&quot;[INSTALLDIR]GameOrbit.exe&quot; --installer-finish-upgrade --localappdata &quot;[LocalAppDataFolder].&quot;" />
    <DirectoryRef Id="$programsDirId">
      <Component Id="GameOrbitProgramsFolder" Guid="{6E1C2B7A-3D4F-4A58-9B0C-7F2E1D3C4B5A}" Win64="yes">
        <RegistryValue Root="HKCU" Key="Software\kybiy\GameOrbit\Installation" Name="ProgramsFolder" Type="integer" Value="1" KeyPath="yes" />
        <RemoveFolder Id="GameOrbitRemoveProgramsFolderIfEmpty" On="uninstall" />
      </Component>
    </DirectoryRef>
    <CustomAction Id="GameOrbitCleanupUiFlag" Property="GAMEORBIT_CLEANUP_UI" Value="--ui" />
    <CustomAction Id="GameOrbitCleanupDirectLaunch" Directory="INSTALLDIR" Execute="immediate" Return="ignore"
      ExeCommand="&quot;[INSTALLDIR]GameOrbit.exe&quot; --cleanup-direct-launch --appdata &quot;[AppDataFolder].&quot; --localappdata &quot;[LocalAppDataFolder].&quot; [GAMEORBIT_CLEANUP_UI]" />

"@
$sequence = @"

      <Custom Action="GameOrbitKeepDataInThisUninstall" After="AppSearch" />
      <Custom Action="GameOrbitKeepDataInOldUninstall" Before="InstallInitialize" />
      <Custom Action="GameOrbitSetDataDir" After="CostFinalize" />
      <Custom Action="GameOrbitCloseForUpdate" After="GameOrbitSetDataDir">JP_UPGRADABLE_FOUND OR REMOVE="ALL"</Custom>
      <Custom Action="GameOrbitRejectDataDirOverlap" After="GameOrbitSetDataDir">NOT REMOVE AND (INSTALLDIR ~&lt;&lt; GAMEORBIT_DATA_DIR OR GAMEORBIT_DATA_DIR ~&lt;&lt; INSTALLDIR)</Custom>
      <Custom Action="GameOrbitInstallUiFlag" After="GameOrbitRejectDataDirOverlap">UILevel >= 5</Custom>
      <Custom Action="GameOrbitRecoveryCopy" After="InstallFiles">NOT REMOVE</Custom>
      <Custom Action="GameOrbitFinishUpgrade" After="RemoveExistingProducts">NOT REMOVE</Custom>

      <Custom Action="GameOrbitOwnRunValue" After="CostFinalize">REMOVE="ALL"</Custom>
      <Custom Action="GameOrbitRemoveRunValue" After="GameOrbitOwnRunValue">REMOVE="ALL" AND NOT UPGRADINGPRODUCTCODE AND GAMEORBIT_RUN_VALUE AND GAMEORBIT_RUN_VALUE ~= GAMEORBIT_OWN_RUN_VALUE</Custom>
      <Custom Action="GameOrbitRemoveApprovedValue" After="GameOrbitRemoveRunValue">REMOVE="ALL" AND NOT UPGRADINGPRODUCTCODE AND GAMEORBIT_RUN_VALUE AND GAMEORBIT_RUN_VALUE ~= GAMEORBIT_OWN_RUN_VALUE</Custom>
      <Custom Action="GameOrbitCleanupUiFlag" After="GameOrbitRemoveApprovedValue">REMOVE="ALL" AND UILevel >= 5</Custom>
      <Custom Action="GameOrbitCleanupDirectLaunch" After="GameOrbitCleanupUiFlag">REMOVE="ALL" AND NOT UPGRADINGPRODUCTCODE</Custom>
"@

# Downgrade protection: jpackage allows installing an older version over a newer one by default
# (JpAllowDowngrades, see its overrides.wxi). An older GameOrbit cannot open a newer database (Alpha 3
# shows no window at all with schema v2), so the installer refuses it with jpackage's own message.
$overrides = @"
<?xml version="1.0" encoding="utf-8"?>
<!-- GameOrbit: refuse downgrades (generated by scripts/new-installer-resources.ps1). -->
<Include xmlns="http://schemas.microsoft.com/wix/2006/wi">
  <?ifdef JpAllowDowngrades ?>
    <?undef JpAllowDowngrades ?>
  <?endif?>
</Include>
"@

$open = '<InstallExecuteSequence>'
if (([regex]::Matches($wxs, [regex]::Escape($open))).Count -ne 1 -or $wxs -notmatch 'INSTALLDIR') {
    throw "Formato inesperado do main.wxs do jpackage; revise scripts/new-installer-resources.ps1."
}
$index = $wxs.IndexOf($open)
$wxs = $wxs.Substring(0, $index) + $declarations.TrimStart("`r", "`n") + '    ' + $open + $sequence + $wxs.Substring($index + $open.Length)

# The previous version is removed only after this one is installed and the recovery copy verified (5).
$earlyRemove = '<RemoveExistingProducts Before="CostInitialize"/>'
$feature = '<ComponentGroupRef Id="Files"/>'   # present in the JDK 21 and JDK 25 templates
if (([regex]::Matches($wxs, [regex]::Escape($earlyRemove))).Count -ne 1 -or ([regex]::Matches($wxs, [regex]::Escape($feature))).Count -ne 1) {
    throw "Formato inesperado do main.wxs do jpackage (RemoveExistingProducts/Feature); revise scripts/new-installer-resources.ps1."
}
$wxs = $wxs.Replace($earlyRemove, '<InstallExecute Before="InstallFinalize"/>' + "`r`n      " + '<RemoveExistingProducts After="InstallExecute"/>')
$wxs = $wxs.Replace($feature, $feature + "`r`n      " + '<ComponentRef Id="GameOrbitProgramsFolder"/>')

$utf8 = New-Object System.Text.UTF8Encoding($false)
[IO.File]::WriteAllText((Join-Path $OutDir 'main.wxs'), $wxs, $utf8)
[xml](Get-Content (Join-Path $OutDir 'main.wxs') -Raw) | Out-Null   # XML bem formado
[IO.File]::WriteAllText((Join-Path $OutDir 'overrides.wxi'), $overrides, $utf8)
Write-Output "main.wxs com limpeza de inicialização gerado em $OutDir"
