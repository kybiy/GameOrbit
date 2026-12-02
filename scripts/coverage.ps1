<#
.SYNOPSIS
  Resume a cobertura do JaCoCo (target\site\jacoco\jacoco.csv) sem abrir o relatório inteiro.

.DESCRIPTION
  O relatório é gerado pelo Maven na fase verify (jacoco-maven-plugin no pom.xml):
    .\scripts\test.ps1 -Full -Ui        (clean verify com testes de interface)
  Relatório completo: target\site\jacoco\index.html (também publicado como artefato do CI).
  Este script imprime o total (linhas e ramos), os componentes críticos e as classes com mais
  linhas não cobertas. Classes internas são somadas à classe de topo.

.EXAMPLE
  .\scripts\coverage.ps1 -Top 15
#>
param([int]$Top = 15, [string]$Csv = "")
$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot -Parent
if (-not $Csv) { $Csv = Join-Path $root "target\site\jacoco\jacoco.csv" }
if (-not (Test-Path $Csv)) { throw "Relatório não encontrado: $Csv. Rode .\scripts\test.ps1 -Full -Ui antes." }

# Components whose bugs lose data, hide playtime or affect the user's system.
$critical = @('GameDatabase', 'Library', 'DataMigration', 'Backups', 'InstanceGuard', 'Playtime', 'ProcessMatcher',
    'JavaProcessRules', 'StartupRegistration', 'Credential', 'DetectionRunner', 'UpdateService', 'DiagnosticSanitizer')

$rows = Import-Csv $Csv | ForEach-Object {
    [pscustomobject]@{
        Class = "$($_.PACKAGE).$(($_.CLASS -split '\.')[0])"
        LineMissed = [int]$_.LINE_MISSED; LineCovered = [int]$_.LINE_COVERED
        BranchMissed = [int]$_.BRANCH_MISSED; BranchCovered = [int]$_.BRANCH_COVERED
    }
} | Group-Object Class | ForEach-Object {
    $lm = ($_.Group | Measure-Object LineMissed -Sum).Sum; $lc = ($_.Group | Measure-Object LineCovered -Sum).Sum
    $bm = ($_.Group | Measure-Object BranchMissed -Sum).Sum; $bc = ($_.Group | Measure-Object BranchCovered -Sum).Sum
    [pscustomobject]@{
        Class = $_.Name; Simple = ($_.Name -split '\.')[-1]; Lines = $lm + $lc; Missed = $lm
        LinePct = if ($lm + $lc) { [math]::Round(100 * $lc / ($lm + $lc), 1) } else { 100 }
        BranchPct = if ($bm + $bc) { [math]::Round(100 * $bc / ($bm + $bc), 1) } else { $null }
    }
}

function Pct($covered, $total) { if ($total) { [math]::Round(100 * $covered / $total, 1) } else { 100 } }
$lt = ($rows | Measure-Object Lines -Sum).Sum; $lmiss = ($rows | Measure-Object Missed -Sum).Sum
$all = Import-Csv $Csv
$bmiss = ($all | Measure-Object BRANCH_MISSED -Sum).Sum; $bcov = ($all | Measure-Object BRANCH_COVERED -Sum).Sum
Write-Output ("Total: linhas {0}% ({1}/{2}), ramos {3}%, classes {4}" -f (Pct ($lt - $lmiss) $lt), ($lt - $lmiss), $lt, (Pct $bcov ($bcov + $bmiss)), @($rows).Count)

Write-Output "`nComponentes críticos:"
$rows | Where-Object { $critical -contains $_.Simple } | Sort-Object LinePct |
    Format-Table @{n='Classe';e={$_.Simple}}, @{n='Linhas';e={$_.Lines}}, @{n='Não cobertas';e={$_.Missed}}, @{n='Linhas %';e={$_.LinePct}}, @{n='Ramos %';e={$_.BranchPct}} -AutoSize | Out-String -Width 200 | Write-Output

Write-Output "Mais linhas não cobertas (top $Top):"
$rows | Sort-Object Missed -Descending | Select-Object -First $Top |
    Format-Table @{n='Classe';e={$_.Class}}, @{n='Linhas';e={$_.Lines}}, @{n='Não cobertas';e={$_.Missed}}, @{n='Linhas %';e={$_.LinePct}} -AutoSize | Out-String -Width 200 | Write-Output
