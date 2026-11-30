<#
  Extrai de um log (Maven ou do app) apenas resumo, erros e falhas, com limite de linhas.
  Uso: .\scripts\log-errors.ps1 <arquivo> [-MaxLines 60] [-Context 0]
#>
param([Parameter(Mandatory)][string]$Path, [int]$MaxLines = 60, [int]$Context = 0)
$ErrorActionPreference = 'Stop'
if (-not (Test-Path -LiteralPath $Path)) { throw "Log nao encontrado: $Path" }

$pattern = '\[ERROR\]|FAIL|Exception|Caused by|^\s+at br.com.game(orbit|shelf)|Tests run:.*(Failures: [1-9]|Errors: [1-9])|^Tests run:|BUILD (SUCCESS|FAILURE)|SEVERE|WARN.*gameorbit'
$hits = Select-String -LiteralPath $Path -Pattern $pattern -Context $Context, $Context |
    ForEach-Object { $_.Line.TrimEnd() } |
    Where-Object { $_ -notmatch '^\[ERROR\]\s*$|Re-run Maven|^\[ERROR\] -> \[Help|To see the full stack|For more information about|\[Help 1\]' } |
    Select-Object -Unique

$total = @($hits).Count
$hits | Select-Object -First $MaxLines
if ($total -gt $MaxLines) { Write-Output "... ($($total - $MaxLines) linhas omitidas; aumente -MaxLines ou abra o trecho do log)" }
if ($total -eq 0) { Write-Output "(nenhum erro encontrado em $Path)" }
