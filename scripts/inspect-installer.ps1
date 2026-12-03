<#
.SYNOPSIS
  Gera um MSI equivalente ao instalador (mesmos recursos e app-image) só para inspecionar as tabelas,
  sem instalar nada. Útil quando não há máquina descartável para testar instalação/desinstalação reais.

.DESCRIPTION
  Usa a app-image de um build anterior (build-windows.ps1 -OutputDir <pasta>) e target\installer-resources.
  Abre o MSI somente leitura (WindowsInstaller.Installer, modo 0) e imprime CustomAction, a sequência
  de execução das ações do GameOrbit e de atualização, a tabela Upgrade e as LaunchConditions.

.EXAMPLE
  .\build-windows.ps1 -SkipMavenBuild -OutputDir $env:TEMP\go-inst -ReleaseVersion 0.1.0-beta.1-test
  .\scripts\inspect-installer.ps1 -AppImage $env:TEMP\go-inst\app-image\GameOrbit -OutDir $env:TEMP\go-msi
#>
param([Parameter(Mandatory)][string]$AppImage, [Parameter(Mandatory)][string]$OutDir, [string]$Version = "0.1.201")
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
& jpackage --resource-dir $res --type msi --name GameOrbit --app-version $Version --vendor kybiy --app-image $AppImage `
    --win-per-user-install --win-menu --win-menu-group GameOrbit --win-shortcut --win-shortcut-prompt --win-dir-chooser `
    --win-upgrade-uuid "8f3c2d1e-4b5a-4c6d-9e7f-1a2b3c4d5e6f" --dest $OutDir | Out-Null
if ($LASTEXITCODE -ne 0) { throw "jpackage falhou ($LASTEXITCODE)." }
$msi = (Get-ChildItem (Join-Path $OutDir "*.msi") | Select-Object -First 1).FullName

$wi = New-Object -ComObject WindowsInstaller.Installer
$db = $wi.OpenDatabase($msi, 0)   # 0 = read-only
function Query([string]$sql, [int]$cols) {
    $view = $db.OpenView($sql); $view.Execute()
    while ($rec = $view.Fetch()) { (1..$cols | ForEach-Object { $rec.StringData($_) }) -join " | " }
    $view.Close()
}
"== CustomAction (GameOrbit*)"; Query "SELECT Action,Type,Source,Target FROM CustomAction" 4 | Where-Object { $_ -like "GameOrbit*" }
"`n== InstallExecuteSequence (ordem)"
Query "SELECT Action,Condition,Sequence FROM InstallExecuteSequence" 3 |
    Where-Object { $_ -match "^(GameOrbit|FindRelated|RemoveExisting|InstallInitialize|InstallValidate|InstallFinalize|LaunchConditions)" } |
    Sort-Object { [int](($_ -split ' \| ')[-1]) }
"`n== Upgrade"; Query "SELECT UpgradeCode,VersionMin,VersionMax,Attributes,ActionProperty FROM Upgrade" 5
"`n== LaunchCondition"; Query "SELECT Condition,Description FROM LaunchCondition" 2
[void][Runtime.InteropServices.Marshal]::ReleaseComObject($db)
"`nMSI: $msi (não instalado)"
