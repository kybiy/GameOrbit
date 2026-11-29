<#
  Roda os testes Maven e imprime só o resumo e as falhas (log completo em target\logs\test.log).
  Uso: .\scripts\test.ps1 [-Test NomeDoTeste[#metodo]] [-Ui] [-Full] [-MaxLines 60]
#>
param([string]$Test = "", [switch]$Ui, [switch]$Full, [int]$MaxLines = 60)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent

$mvn = (Get-Command mvn.cmd, mvn -ErrorAction SilentlyContinue | Select-Object -First 1).Source
if (-not $mvn -and $env:MAVEN_HOME) { $mvn = Join-Path $env:MAVEN_HOME 'bin\mvn.cmd' }
if (-not $mvn -or -not (Test-Path $mvn)) { $mvn = 'C:\Program Files\Apache NetBeans\java\maven\bin\mvn.cmd' }
if (-not (Test-Path $mvn)) { throw "Maven nao encontrado. Defina MAVEN_HOME ou coloque mvn no PATH." }

$logDir = Join-Path $root 'target\logs'
New-Item -ItemType Directory -Force $logDir | Out-Null
$log = Join-Path $logDir 'test.log'

$goal = 'test'; if ($Full) { $goal = 'verify' }
$mvnArgs = @('-B', '-ntp', '-f', "`"$root\pom.xml`"", $goal)
if ($Test) { $mvnArgs += "-Dtest=$Test"; $mvnArgs += '-Dsurefire.failIfNoSpecifiedTests=false' }
if ($Ui) { $mvnArgs += '-Dgameshelf.uiTest=true' }

$start = Get-Date
cmd /c "`"$mvn`" $($mvnArgs -join ' ') > `"$log`" 2>&1"
$code = $LASTEXITCODE
$secs = [int]((Get-Date) - $start).TotalSeconds

& (Join-Path $PSScriptRoot 'log-errors.ps1') -Path $log -MaxLines $MaxLines
Write-Output "exit=$code tempo=${secs}s log=$log"
exit $code
