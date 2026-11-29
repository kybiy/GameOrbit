param(
    [Parameter(Mandatory)][string]$Image,
    [Parameter(Mandatory)][string]$Results,
    [string]$ApplicationJar
)
$ErrorActionPreference = 'Stop'
if (Test-Path -LiteralPath $Results) { throw "Choose a new results directory." }
$out = (New-Item -ItemType Directory -Path $Results).FullName
$env:GAMEORBIT_PROBE = $out
$env:LOCALAPPDATA = Join-Path $out 'profile'
$bin = Split-Path (Get-Command java).Source
$copy = Join-Path $out 'GameOrbit'
Copy-Item -LiteralPath $Image -Destination $copy -Recurse
$app = Join-Path $copy 'app'
$jarName = (Get-ChildItem $app -Filter 'gameorbit-*.jar').Name
if ($ApplicationJar) { Copy-Item -LiteralPath $ApplicationJar -Destination (Join-Path $app $jarName) }
$classes = (New-Item -Type Directory -Path (Join-Path $out 'classes')).FullName
$cp = "$app\$jarName;$app\lib\*"
& "$bin\javac.exe" -encoding UTF-8 -cp $cp -d $classes "$PSScriptRoot\PortableProbe.java"
if ($LASTEXITCODE) { throw "Probe compilation failed" }
& "$bin\jar.exe" cf "$app\probe.jar" -C $classes .
if ($LASTEXITCODE) { throw "Probe packaging failed" }
& "$bin\java.exe" -cp "$classes;$cp" 'br.com.gameshelf.PortableProbe$Seed'
if ($LASTEXITCODE) { throw "Fixture creation failed" }
Copy-Item -LiteralPath "$env:SystemRoot\System32\ping.exe" -Destination "$out\FixtureGame.exe"
$cfg = Join-Path $app 'GameOrbit.cfg'
$config = [IO.File]::ReadAllText($cfg).Replace('[JavaOptions]', 'app.classpath=$APPDIR\probe.jar' + "`n`n[JavaOptions]")
[IO.File]::WriteAllText($cfg, $config + "`njava-options=-Djavafx.preloader=br.com.gameshelf.PortableProbe`njava-options=-XX:NativeMemoryTracking=summary`n")
$watch = [Diagnostics.Stopwatch]::StartNew()
$launcher = Start-Process -FilePath "$copy\GameOrbit.exe" -PassThru
# jpackage on Windows starts a second GameOrbit.exe which hosts the JVM.
$process = $null
while (!$launcher.HasExited -and !$process -and $watch.Elapsed.TotalSeconds -lt 15) {
    $child = Get-CimInstance Win32_Process -Filter "ParentProcessId=$($launcher.Id) AND Name='GameOrbit.exe'" |
        Where-Object { $_.ExecutablePath -eq $launcher.Path } | Select-Object -First 1
    if ($child) { $process = Get-Process -Id $child.ProcessId }
    else { Start-Sleep -Milliseconds 50 }
}
if (!$process) { throw "Could not identify the packaged JVM process" }
$csv = [IO.StreamWriter]::new("$out\windows.csv")
try {
    $csv.WriteLine('elapsedMs,workingSet,privateBytes,osThreads,cpuMs')
    $snapshots = [Collections.Generic.Queue[int]]::new()
    foreach ($second in @(10, 300, 900, 928, 960, 1025)) { $snapshots.Enqueue($second) }
    while (!$process.HasExited) {
        $process.Refresh()
        $csv.WriteLine(('{0},{1},{2},{3},{4}' -f $watch.ElapsedMilliseconds,$process.WorkingSet64,$process.PrivateMemorySize64,$process.Threads.Count,[long]$process.TotalProcessorTime.TotalMilliseconds))
        $csv.Flush()
        if ($snapshots.Count -and $watch.Elapsed.TotalSeconds -ge $snapshots.Peek()) {
            $second = $snapshots.Dequeue()
            & "$bin\jcmd.exe" $process.Id VM.native_memory summary scale=KB > "$out\nmt-$second.txt"
            if ($LASTEXITCODE) { throw "Native memory snapshot failed" }
        }
        if ($watch.Elapsed.TotalSeconds -gt 1120) { throw "Benchmark timed out" }
        Start-Sleep -Milliseconds 1000
    }
} finally {
    $csv.Dispose()
    if (!$process.HasExited) { $process.Kill() }
}
if ((Test-Path "$out\failure.txt") -or !(Test-Path "$out\jvm.csv")) { throw "Check probe output in $out" }
