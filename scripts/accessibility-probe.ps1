<#
  Sonda de acessibilidade SOMENTE LEITURA (UI Automation + MSAA) das janelas visíveis dos processos indicados.
  Nunca aciona, foca, clica nem move nada. Nomes são cortados em 50 caracteres e e-mail/usuário mascarados.
  Uso: .\scripts\accessibility-probe.ps1 -Out <arquivo fora do repositório> -Names LoadingBayInstaller,MarvelRivals_Launcher
  Resultado da investigação do Loading Bay: docs/DIRECT_LAUNCH.md.
#>
param([Parameter(Mandatory)][string]$Out, [string[]]$Names = @('LoadingBayInstaller', 'LoadingBayWeb', 'MarvelRivals_Launcher'))
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
Add-Type @"
using System; using System.Runtime.InteropServices; using System.Text; using System.Collections.Generic;
public static class LB {
  [DllImport("oleacc.dll")] public static extern int AccessibleObjectFromWindow(IntPtr h, uint id, ref Guid iid, [MarshalAs(UnmanagedType.IDispatch)] out object o);
  public delegate bool EnumProc(IntPtr h, IntPtr l);
  [DllImport("user32.dll")] public static extern bool EnumWindows(EnumProc cb, IntPtr l);
  [DllImport("user32.dll")] public static extern bool EnumChildWindows(IntPtr p, EnumProc cb, IntPtr l);
  [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
  [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr h);
  [DllImport("user32.dll", CharSet=CharSet.Unicode)] public static extern int GetClassName(IntPtr h, StringBuilder s, int n);
  public static string Cls(IntPtr h) { var sb = new StringBuilder(256); GetClassName(h, sb, 256); return sb.ToString(); }
  public static List<IntPtr> Tops(uint pid) { var r = new List<IntPtr>(); EnumWindows((h, l) => { uint p; GetWindowThreadProcessId(h, out p); if (p == pid && IsWindowVisible(h)) r.Add(h); return true; }, IntPtr.Zero); return r; }
  public static List<IntPtr> Kids(IntPtr top) { var r = new List<IntPtr>(); EnumChildWindows(top, (h, l) => { r.Add(h); return true; }, IntPtr.Zero); return r; }
}
"@
$user = $env:USERNAME
function Clean([string]$s) { if (-not $s) { return '' }; $s = $s -replace '[\w.+-]+@[\w-]+\.[\w.]+', '<email>'; if ($user) { $s = $s -replace [regex]::Escape($user), '<user>' }; if ($s.Length -gt 50) { $s = $s.Substring(0, 50) + '...' }; $s.Replace("`r", ' ').Replace("`n", ' ') }
$A = [System.Windows.Automation.AutomationElement]
$lines = New-Object System.Collections.Generic.List[string]
$walker = [System.Windows.Automation.TreeWalker]::RawViewWalker
function DumpUia($el, [int]$depth) {
    if ($script:n -ge 3000 -or $depth -gt 40) { return }
    $script:n++
    try {
        $c = $el.Current
        $pat = ($el.GetSupportedPatterns() | ForEach-Object { $_.ProgrammaticName -replace 'PatternIdentifiers.Pattern', '' }) -join '+'
        $lines.Add(('{0}{1} id="{2}" name="{3}" class="{4}" enabled={5} off={6} fw={7} pat={8}' -f (' ' * $depth), $c.ControlType.ProgrammaticName.Replace('ControlType.', ''), (Clean $c.AutomationId), (Clean $c.Name), (Clean $c.ClassName), $c.IsEnabled, $c.IsOffscreen, $c.FrameworkId, $pat))
    } catch { return }
    $ch = $walker.GetFirstChild($el)
    while ($ch) { DumpUia $ch ($depth + 1); $ch = $walker.GetNextSibling($ch) }
}
function WalkMsaa($acc, [string]$path, [int]$depth) {
    if ($script:m -ge 3000 -or $depth -gt 40) { return }
    $k = 0; try { $k = $acc.accChildCount } catch {}
    for ($i = 1; $i -le $k; $i++) {
        $c = $null; try { $c = $acc.accChild($i) } catch {}
        if (-not $c) { continue }
        $script:m++
        try { $lines.Add(('{0}{1} role={2} name="{3}" action="{4}" state=0x{5:X}' -f (' ' * $depth), "$path/$i", $c.accRole(0), (Clean $c.accName(0)), $c.accDefaultAction(0), [int]$c.accState(0))) } catch { continue }
        WalkMsaa $c "$path/$i" ($depth + 1)
    }
}
$iid = [Guid]'618736e0-3c3d-11cf-810c-00aa00389b71'
foreach ($p in Get-Process -Name $Names -ErrorAction SilentlyContinue) {
    foreach ($h in [LB]::Tops([uint32]$p.Id)) {
        $lines.Add("=== process=$($p.Name) hwnd=0x$($h.ToString('X')) class=$([LB]::Cls($h)) title=`"$(Clean $p.MainWindowTitle)`"")
        $lines.Add("child classes: " + (([LB]::Kids($h) | ForEach-Object { [LB]::Cls($_) } | Group-Object | ForEach-Object { "$($_.Name)x$($_.Count)" }) -join ', '))
        $lines.Add("--- UIA (raw view)"); $script:n = 0
        try { DumpUia ($A::FromHandle($h)) 0 } catch { $lines.Add("UIA error $($_.Exception.GetType().Name)") }
        foreach ($target in @($h) + @([LB]::Kids($h) | Where-Object { [LB]::Cls($_) -match 'Chrome_RenderWidgetHostHWND|CefBrowserWindow' })) {
            $lines.Add("--- MSAA hwnd=0x$($target.ToString('X')) class=$([LB]::Cls($target))"); $script:m = 0; $root = $null
            [void][LB]::AccessibleObjectFromWindow($target, [uint32]4294967292, [ref]$iid, [ref]$root)
            if ($root) { WalkMsaa $root '' 0 } ; $lines.Add("msaa nodes=$script:m")
        }
    }
}
[IO.File]::WriteAllLines($Out, $lines)
"lines=$($lines.Count)"
