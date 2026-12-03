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

  overrides.wxi: bloqueia instalar uma versão mais antiga sobre uma mais nova (downgrade).

  Uso: .\scripts\new-installer-resources.ps1 -OutDir <pasta>   (falha se o main.wxs mudar de formato)
#>
param([Parameter(Mandatory)][string]$OutDir)
$ErrorActionPreference = 'Stop'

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

$runKey = 'Software\Microsoft\Windows\CurrentVersion\Run'
$approvedKey = 'Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\Run'
$declarations = @"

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
    <CustomAction Id="GameOrbitCleanupUiFlag" Property="GAMEORBIT_CLEANUP_UI" Value="--ui" />
    <CustomAction Id="GameOrbitCleanupDirectLaunch" Directory="INSTALLDIR" Execute="immediate" Return="ignore"
      ExeCommand="&quot;[INSTALLDIR]GameOrbit.exe&quot; --cleanup-direct-launch --appdata &quot;[AppDataFolder].&quot; --localappdata &quot;[LocalAppDataFolder].&quot; [GAMEORBIT_CLEANUP_UI]" />

"@
$sequence = @"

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

$utf8 = New-Object System.Text.UTF8Encoding($false)
[IO.File]::WriteAllText((Join-Path $OutDir 'main.wxs'), $wxs, $utf8)
[xml](Get-Content (Join-Path $OutDir 'main.wxs') -Raw) | Out-Null   # XML bem formado
[IO.File]::WriteAllText((Join-Path $OutDir 'overrides.wxi'), $overrides, $utf8)
Write-Output "main.wxs com limpeza de inicialização gerado em $OutDir"
