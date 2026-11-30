<#
  Gera a pasta --resource-dir do instalador: o main.wxs do próprio jpackage (extraído do JDK que
  roda o build, para não divergir da versão do JDK) + a limpeza da entrada "Iniciar com o Windows".

  Na desinstalação (não em atualizações), remove HKCU\...\Run\GameOrbit somente se o valor for
  exatamente o desta instalação ("<INSTALLDIR>GameOrbit.exe" --startup, sem diferenciar maiúsculas).
  Uma cópia portátil ou outra instalação nunca perde a sua entrada. O instalador não cria a entrada:
  a opção continua desativada por padrão.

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
$declarations = @"

    <!-- GameOrbit: "Start with Windows" cleanup (see scripts/new-installer-resources.ps1). -->
    <Property Id="GAMEORBIT_RUN_VALUE">
      <RegistrySearch Id="GameOrbitRunValue" Root="HKCU" Key="$runKey" Name="GameOrbit" Type="raw" />
    </Property>
    <CustomAction Id="GameOrbitOwnRunValue" Property="GAMEORBIT_OWN_RUN_VALUE" Value="&quot;[INSTALLDIR]GameOrbit.exe&quot; --startup" />
    <CustomAction Id="GameOrbitRemoveRunValue" Directory="TARGETDIR" Execute="immediate" Return="ignore"
      ExeCommand="&quot;[SystemFolder]reg.exe&quot; delete &quot;HKCU\$runKey&quot; /v GameOrbit /f" />

"@
$sequence = @"

      <Custom Action="GameOrbitOwnRunValue" After="CostFinalize">REMOVE="ALL"</Custom>
      <Custom Action="GameOrbitRemoveRunValue" After="GameOrbitOwnRunValue">REMOVE="ALL" AND NOT UPGRADINGPRODUCTCODE AND GAMEORBIT_RUN_VALUE AND GAMEORBIT_RUN_VALUE ~= GAMEORBIT_OWN_RUN_VALUE</Custom>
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
Write-Output "main.wxs com limpeza de inicialização gerado em $OutDir"
