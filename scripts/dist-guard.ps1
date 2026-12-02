# Dot-source: . "$PSScriptRoot\dist-guard.ps1"
# Assert-FolderFree <path>: throws BEFORE anything is deleted when the folder is in use, so a
# package that is running (e.g. a test GameOrbit.exe in the tray) is never left half-deleted.

function Get-FolderUsers([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path)) { return @() }
    $root = (Resolve-Path -LiteralPath $Path).Path.TrimEnd('\') + '\'
    @(Get-CimInstance Win32_Process -ErrorAction SilentlyContinue | Where-Object {
        $_.ExecutablePath -and $_.ExecutablePath.StartsWith($root, [StringComparison]::OrdinalIgnoreCase)
    })
}

function Get-LockedFiles([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path)) { return @() }
    $locked = New-Object System.Collections.Generic.List[string]
    foreach ($f in Get-ChildItem -LiteralPath $Path -Recurse -File -Force -ErrorAction SilentlyContinue) {
        try {
            # Read access (jpackage marks GameOrbit.exe read-only); sharing None fails while anyone holds it.
            $s = [System.IO.File]::Open($f.FullName, 'Open', 'Read', 'None')
            $s.Dispose()
        } catch {
            $locked.Add($f.FullName)
        }
    }
    $locked
}

function Assert-FolderFree([string]$Path) {
    $users = Get-FolderUsers $Path
    if ($users.Count -gt 0) {
        $list = ($users | ForEach-Object { "$($_.Name) (PID $($_.ProcessId))" }) -join ', '
        throw "Pasta em uso por processos que rodam dela: $list. Feche-os antes de gerar o pacote. Nada foi apagado: $Path"
    }
    $locked = @(Get-LockedFiles $Path)
    if ($locked.Count -gt 0) {
        $first = ($locked | Select-Object -First 5) -join '; '
        throw "Arquivos bloqueados por outro processo ($($locked.Count)): $first. Nada foi apagado: $Path"
    }
}
