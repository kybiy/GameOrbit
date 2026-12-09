<#
.SYNOPSIS
  Gera um MSI equivalente ao instalador (mesmos recursos e app-image) só para inspecionar as tabelas,
  sem instalar nada. Útil quando não há máquina descartável para testar instalação/desinstalação reais.

.DESCRIPTION
  Usa a app-image de um build anterior (build-windows.ps1 -OutputDir <pasta>) e target\installer-resources.
  Abre o MSI somente leitura (WindowsInstaller.Installer, modo 0) e imprime CustomAction, a sequência
  de execução das ações do GameOrbit e de atualização, a tabela Upgrade e as LaunchConditions.

.EXAMPLE
  .\build-windows.ps1 -SkipMavenBuild -OutputDir $env:TEMP\go-inst -ReleaseVersion 0.1.0-beta.2-test
  .\scripts\inspect-installer.ps1 -AppImage $env:TEMP\go-inst\app-image\GameOrbit -OutDir $env:TEMP\go-msi
#>
param([Parameter(Mandatory)][string]$AppImage, [Parameter(Mandatory)][string]$OutDir, [string]$Version = "0.1.202")
$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot -Parent
$res = Join-Path $root "target\installer-resources"
if (-not (Test-Path (Join-Path $res "main.wxs"))) { & (Join-Path $PSScriptRoot "new-installer-resources.ps1") -OutDir $res }

if (-not ((Get-Command candle -ErrorAction SilentlyContinue) -and (Get-Command light -ErrorAction SilentlyContinue))) {
    $wix = @((Join-Path $env:LOCALAPPDATA "Programs\wix314"), (Join-Path $env:LOCALAPPDATA "Programs\WiX Toolset v3.14\bin")) +
        @(Get-ChildItem "C:\Program Files (x86)\WiX Toolset*\bin", "C:\Program Files\WiX Toolset*\bin" -ErrorAction SilentlyContinue | ForEach-Object FullName) |
        Where-Object { Test-Path (Join-Path $_ "candle.exe") } | Select-Object -First 1
    if (-not $wix) { throw "WiX 3 não encontrado." }
    $env:PATH = "$wix;$env:PATH"
}
if (Test-Path $OutDir) { Remove-Item $OutDir -Recurse -Force }
New-Item -ItemType Directory -Force $OutDir | Out-Null
# Same switches as build-windows.ps1, but --type msi so the tables can be read directly.
& jpackage --resource-dir $res --type msi --name GameOrbit --app-version $Version --vendor kybiy --app-image $AppImage --install-dir "Programs\GameOrbit" `
    --win-per-user-install --win-menu --win-menu-group GameOrbit --win-shortcut --win-shortcut-prompt --win-dir-chooser `
    --win-upgrade-uuid "8f3c2d1e-4b5a-4c6d-9e7f-1a2b3c4d5e6f" --dest $OutDir | Out-Null
if ($LASTEXITCODE -ne 0) { throw "jpackage falhou ($LASTEXITCODE)." }
$msi = (Get-ChildItem (Join-Path $OutDir "*.msi") | Select-Object -First 1).FullName

$wi = New-Object -ComObject WindowsInstaller.Installer
$db = $wi.OpenDatabase($msi, 0)   # 0 = read-only
function Query([string]$sql, [int]$cols) {
    $view = $db.OpenView($sql); [void]$view.Execute()
    while ($rec = $view.Fetch()) { (1..$cols | ForEach-Object { $rec.StringData($_) }) -join " | " }
    [void]$view.Close()
}
"== CustomAction (GameOrbit*)"; Query "SELECT Action,Type,Source,Target FROM CustomAction" 4 | Where-Object { $_ -like "GameOrbit*" }
"`n== InstallExecuteSequence (ordem)"
Query "SELECT Action,Condition,Sequence FROM InstallExecuteSequence" 3 |
    Where-Object { $_ -match "^(GameOrbit|FindRelated|RemoveExisting|InstallInitialize|InstallValidate|InstallFinalize|LaunchConditions)" } |
    Sort-Object { [int](($_ -split ' \| ')[-1]) }
"`n== Upgrade"; Query "SELECT UpgradeCode,VersionMin,VersionMax,Attributes,ActionProperty FROM Upgrade" 5
$tables = @(Query "SELECT Name FROM _Tables" 1)
"`n== LaunchCondition"; if ($tables -contains "LaunchCondition") { Query "SELECT Condition,Description FROM LaunchCondition" 2 } else { "(sem tabela LaunchCondition neste MSI)" }

# User data protection (see new-installer-resources.ps1): every WixRemoveFolderEx row must have its
# property cleared by GameOrbitKeepDataInThisUninstall before WixRemoveFoldersEx runs, the previous
# version's value must be removed before RemoveExistingProducts, INSTALLDIR must be outside the data
# folder, and the checked recovery copy must run before the previous version is removed.
# These are table checks only: they do not prove that data survives a real upgrade (see
# scripts/installer-lifecycle-test.ps1 for that).
"`n== Proteção dos dados (WixRemoveFolderEx)"
$tables = @(Query "SELECT Name FROM _Tables" 1)
$folderProps = if ($tables -contains "WixRemoveFolderEx") { @(Query "SELECT Property FROM WixRemoveFolderEx" 1 | Where-Object { $_ }) } else { @() }
$keep = @(Query "SELECT Source,Target FROM CustomAction WHERE Action='GameOrbitKeepDataInThisUninstall'" 2)
$seq = @{}; Query "SELECT Action,Sequence FROM InstallExecuteSequence" 2 | ForEach-Object { $a, $n = $_ -split ' \| '; $seq[$a] = [int]$n }
$oldCmd = @(Query "SELECT Target FROM CustomAction WHERE Action='GameOrbitKeepDataInOldUninstall'" 1)
$problems = @()
foreach ($p in $folderProps) {
    if (-not ($keep | Where-Object { $_ -like "$p | *" })) { $problems += "propriedade $p não é limpa" }
    if (-not ($oldCmd | Where-Object { $_ -like "*/v $p /f*" })) { $problems += "valor $p da versão anterior não é removido" }
}
# Beta 2: program outside the data folder, and a verified copy of the data before the previous version goes.
$dirs = @{}; Query "SELECT Directory,Directory_Parent,DefaultDir FROM Directory" 3 | ForEach-Object { $d, $p, $n = $_ -split ' \| '; $dirs[$d] = @{ Parent = $p; Name = ($n -split '\|')[-1] } }
$chain = @(); $d = 'INSTALLDIR'; while ($d -and $dirs.ContainsKey($d) -and $chain.Count -lt 10) { $chain += "$d=$($dirs[$d].Name)"; $d = $dirs[$d].Parent }
$installParent = $dirs['INSTALLDIR'].Parent
if (-not ($dirs['INSTALLDIR'].Name -eq 'GameOrbit' -and $dirs[$installParent].Name -eq 'Programs' -and $dirs[$installParent].Parent -eq 'LocalAppDataFolder')) {
    $problems += "INSTALLDIR não é LocalAppDataFolder\Programs\GameOrbit ($($chain -join ' < '))"
}
$types = @{}; Query "SELECT Action,Type FROM CustomAction" 2 | ForEach-Object { $a, $t = $_ -split ' \| '; $types[$a] = [int]$t }
$copyType = $types['GameOrbitRecoveryCopy']
if (-not $copyType -or -not ($copyType -band 1024) -or ($copyType -band 64)) { $problems += "GameOrbitRecoveryCopy não é deferred com verificação de retorno (tipo $copyType)" }
if ($types['GameOrbitRejectDataDirOverlap'] -ne 19) { $problems += "GameOrbitRejectDataDirOverlap ausente ou não é do tipo 19 (erro)" }
$order = 'CostFinalize', 'GameOrbitSetDataDir', 'GameOrbitRejectDataDirOverlap', 'GameOrbitKeepDataInOldUninstall', 'InstallInitialize', 'InstallFiles',
    'GameOrbitRecoveryCopy', 'InstallExecute', 'RemoveExistingProducts', 'GameOrbitFinishUpgrade', 'InstallFinalize'
for ($i = 1; $i -lt $order.Count; $i++) {
    if (-not ($seq[$order[$i - 1]] -and $seq[$order[$i]] -and $seq[$order[$i - 1]] -lt $seq[$order[$i]])) { $problems += "sequência: $($order[$i - 1]) deveria vir antes de $($order[$i])" }
}
"Pasta do programa: $($chain -join ' < ')"
"Ordem: " + (($order | ForEach-Object { "$_=$($seq[$_])" }) -join ' ')
if ($folderProps.Count -gt 0) {
    if (-not ($seq['AppSearch'] -lt $seq['GameOrbitKeepDataInThisUninstall'] -and $seq['GameOrbitKeepDataInThisUninstall'] -lt $seq['WixRemoveFoldersEx'])) { $problems += "GameOrbitKeepDataInThisUninstall fora de AppSearch < ação < WixRemoveFoldersEx" }
    if (-not ($seq['GameOrbitKeepDataInOldUninstall'] -lt $seq['RemoveExistingProducts'])) { $problems += "GameOrbitKeepDataInOldUninstall não roda antes de RemoveExistingProducts" }
}
"Linhas WixRemoveFolderEx: $($folderProps -join ', ')"
# Files in use: no forced shutdown. MSIRMSHUTDOWN (1 or 2 force-close programs holding files) must be
# absent; Restart Manager is not used (Disable); GameOrbitCloseForUpdate asks GameOrbit itself
# to close before InstallValidate checks files in use.
$rmShutdown = @(Query "SELECT Value FROM Property WHERE Property='MSIRMSHUTDOWN'" 1 | Where-Object { $_ })   # COM calls emit empty values in PowerShell 7
$rmControl = @(Query "SELECT Value FROM Property WHERE Property='MSIRESTARTMANAGERCONTROL'" 1 | Where-Object { $_ })
"MSIRMSHUTDOWN: $(if ($rmShutdown) { $rmShutdown -join ',' } else { '(ausente)' }); MSIRESTARTMANAGERCONTROL: $($rmControl -join ',')"
if ($rmShutdown) { $problems += "MSIRMSHUTDOWN presente ($($rmShutdown -join ',')): fecharia à força outros programas" }
if (($rmControl -join ',') -ne 'Disable') { $problems += "MSIRESTARTMANAGERCONTROL diferente de Disable (o Restart Manager fecharia outros programas na instalação silenciosa)" }
if (-not ($seq['GameOrbitCloseForUpdate'] -and $seq['GameOrbitCloseForUpdate'] -lt $seq['InstallValidate'])) { $problems += "GameOrbitCloseForUpdate ausente ou depois de InstallValidate" }
$closeCa = @(Query "SELECT Target FROM CustomAction WHERE Action='GameOrbitCloseForUpdate'" 1 | Where-Object { $_ }) -join ''
$closeScript = @(Query "SELECT Value FROM Property WHERE Property='GAMEORBIT_CLOSE_SCRIPT'" 1 | Where-Object { $_ }) -join ''
if ($closeScript -match 'Stop-Process|Kill\(|taskkill' -or $closeCa -match 'Stop-Process|taskkill') { $problems += "o fechamento para atualização não pode encerrar processos" }
"Sequência: AppSearch=$($seq['AppSearch']) KeepDataInThisUninstall=$($seq['GameOrbitKeepDataInThisUninstall']) KeepDataInOldUninstall=$($seq['GameOrbitKeepDataInOldUninstall']) RemoveExistingProducts=$($seq['RemoveExistingProducts']) WixRemoveFoldersEx=$($seq['WixRemoveFoldersEx'])"
[void][Runtime.InteropServices.Marshal]::ReleaseComObject($db)
if ($problems) { throw "Instalador reprovado (dados do usuário ou arquivos em uso): $($problems -join '; ')" }
"Tabelas conferidas: nenhuma linha WixRemoveFolderEx pode apagar a pasta de dados, programa fora dela, cópia verificada antes de remover a versão anterior (não substitui o teste real de instalação)."
"`nMSI: $msi (não instalado)"
