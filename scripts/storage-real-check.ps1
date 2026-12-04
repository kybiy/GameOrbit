<#
  Conferencia real e somente leitura da pagina Armazenamento (Beta 3).
  Detecta os jogos deste computador com os detectores normais (sem abrir o banco do GameOrbit), mede
  cada pasta com dois percursos independentes (Win32 nativo e NIO), compara com o tamanho que o
  Steam/a Epic registram e cronometra uma atualizacao completa com o agendador do app (cache em pasta
  temporaria). Nada e escrito fora de -OutDir e de uma pasta temporaria.
  Uso: .\scripts\storage-real-check.ps1 -OutDir <pasta nova fora do repositorio>
  Requer as classes compiladas (rode antes .\scripts\test.ps1 -Test StorageServiceTest ou -Full).
#>
param([Parameter(Mandatory)][string]$OutDir)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
if (Test-Path -LiteralPath $OutDir) { throw "Escolha uma pasta nova para -OutDir." }
$classes = Join-Path $root 'target\classes'
$tests = Join-Path $root 'target\test-classes'
if (-not (Test-Path (Join-Path $tests 'br\com\gameorbit\storage\StorageRealCheck.class'))) { throw "Compile os testes antes." }
$m2 = Join-Path $env:USERPROFILE '.m2\repository'
$jars = @(Get-ChildItem -Path (Join-Path $m2 'net\java\dev\jna') -Recurse -Filter '*.jar' |
    Where-Object { $_.Name -match '^jna(-platform)?-5\.15\.0\.jar$' } | ForEach-Object FullName)
if ($jars.Count -lt 2) { throw "JNA 5.15.0 nao encontrado em $m2" }
$cp = (@($classes, $tests) + $jars) -join ';'
$java = (Get-Command java).Source
$watch = [Diagnostics.Stopwatch]::StartNew()
& $java --enable-native-access=ALL-UNNAMED -Xms16m -XX:+UseSerialGC -cp $cp br.com.gameorbit.storage.StorageRealCheck $OutDir
if ($LASTEXITCODE) { throw "Conferencia falhou ($LASTEXITCODE)" }
Write-Output ("tempo total={0:N1}s" -f $watch.Elapsed.TotalSeconds)
Get-Content (Join-Path $OutDir 'summary.txt')
