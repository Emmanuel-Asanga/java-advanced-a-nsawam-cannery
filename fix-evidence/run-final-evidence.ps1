<#
Stage 6 (DESIGN-PROPOSAL.md section 11): final before/after evidence.

Repeats the stress steps of DIAGNOSIS.md on the corrected code, on the diagnosis machine,
with the same settings, and captures every exit code:
  Step 3   run x 3
  Step 4   stress 200 16 x 5
  Step 5A  stress 200 T x 3, T = 1 2 4 8 16 32 64
  Step 5B  stress 1 16 in 30 separate JVMs
  Step 6   stress 3000 16, default heap and -Xms2g -Xmx2g, GC log, handle count every 0.25 s
Controls:
  C1  the original code (tag baseline-original), built the same way, stress 200 16 x 3
  C2  Windows file lock: during stress 3000 16 (-Xms2g -Xmx2g) on a COPY of data/, try to
      rename a log file 40 times, for the original code and for the corrected code

Writes only target\classes (the build) and fix-evidence\final\ (all outputs + summary.txt);
C1 and C2 work in a folder under %TEMP%. Works in Windows PowerShell 5.1 and PowerShell 7.
Run:
  powershell -ExecutionPolicy Bypass -File fix-evidence\run-final-evidence.ps1
#>
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
$out = Join-Path $root 'fix-evidence\final'
New-Item -ItemType Directory -Force -Path $out | Out-Null
$summary = Join-Path $out 'summary.txt'
Set-Content -Path $summary -Value "Stage 6 final evidence - $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss K')" -Encoding ASCII
$classes = Join-Path $root 'target\classes'
$work = Join-Path $env:TEMP ("nsawam-evidence-" + (Get-Date -Format 'yyyyMMdd-HHmmss'))
New-Item -ItemType Directory -Force -Path $work | Out-Null

function Log([string]$text) {
    Write-Host $text
    Add-Content -Path $summary -Value $text -Encoding ASCII
}

# Starts a program with stdout and stderr written to fix-evidence\final\<name>.out/.err.
function Start-Captured([string]$exe, [string[]]$arguments, [string]$name, [string]$workDir = $root) {
    # Start-Process joins arguments with spaces, so quote any that contain whitespace.
    $quoted = @($arguments | ForEach-Object { if ($_ -match '\s') { '"' + $_ + '"' } else { $_ } })
    $p = Start-Process -FilePath $exe -ArgumentList $quoted -WorkingDirectory $workDir -NoNewWindow -PassThru `
        -RedirectStandardOutput (Join-Path $out "$name.out") -RedirectStandardError (Join-Path $out "$name.err")
    $null = $p.Handle   # keeps ExitCode readable after exit in Windows PowerShell 5.1
    return $p
}

function Invoke-Captured([string]$exe, [string[]]$arguments, [string]$name, [string]$workDir = $root) {
    $p = Start-Captured $exe $arguments $name $workDir
    $p.WaitForExit()
    return $p.ExitCode
}

# ---------------------------------------------------------------- stress bookkeeping
$totals = [ordered]@{}
function Add-Stress([string]$step, [string]$name, [int]$exit) {
    $text = Get-Content (Join-Path $out "$name.out") -Raw
    if ($null -eq $text) { $text = '' }
    $m = [regex]::Match($text, '--- (\d+) runs on (\d+) threads: (\d+) wrong, (\d+) with a crashed worker, (\d+) correct')
    $r = [regex]::Match($text, 'log readers opened: (\d+), closed: (\d+)')
    $f = [regex]::Match($text, 'runs where the tally failed: (\d+)')
    if (-not $totals.Contains($step)) {
        $totals[$step] = [pscustomobject]@{ Invocations = 0; Runs = 0; Wrong = 0; Crashed = 0; Failed = 0
                                            Opened = 0; Closed = 0; NonZeroExits = 0; Unparsed = 0 }
    }
    $t = $totals[$step]
    $t.Invocations++
    if ($exit -ne 0) { $t.NonZeroExits++ }
    if (-not $m.Success) {
        $t.Unparsed++
        Log ("  {0}: NO SUMMARY LINE FOUND, exit={1} (see {0}.out / {0}.err)" -f $name, $exit)
        return
    }
    $t.Runs += [int]$m.Groups[1].Value; $t.Wrong += [int]$m.Groups[3].Value; $t.Crashed += [int]$m.Groups[4].Value
    if ($r.Success) { $t.Opened += [long]$r.Groups[1].Value; $t.Closed += [long]$r.Groups[2].Value }
    $failedText = 'n/a'
    if ($f.Success) { $t.Failed += [int]$f.Groups[1].Value; $failedText = $f.Groups[1].Value }
    Log ("  {0}: {1} runs on {2} threads: {3} wrong, {4} crashed, failed {5}, readers {6}/{7}, exit={8}" -f `
        $name, $m.Groups[1].Value, $m.Groups[2].Value, $m.Groups[3].Value, $m.Groups[4].Value, $failedText,
        $r.Groups[1].Value, $r.Groups[2].Value, $exit)
}

# Runs java and samples the process handle count every 0.25 s until it exits.
function Invoke-Sampled([string[]]$arguments, [string]$name) {
    $p = Start-Captured 'java' $arguments $name
    $samples = New-Object System.Collections.Generic.List[string]
    $samples.Add('elapsed_ms,handles')
    $clock = [System.Diagnostics.Stopwatch]::StartNew()
    while (-not $p.HasExited) {
        try { $p.Refresh(); $samples.Add(('{0},{1}' -f $clock.ElapsedMilliseconds, $p.HandleCount)) } catch { }
        Start-Sleep -Milliseconds 250
    }
    $p.WaitForExit()
    Set-Content -Path (Join-Path $out "$name-handles.csv") -Value $samples -Encoding ASCII
    $counts = @($samples | Select-Object -Skip 1 | ForEach-Object { [int]($_.Split(',')[1]) } | Where-Object { $_ -gt 0 })
    if ($counts.Count -ge 3) {
        $third = [math]::Max(1, [math]::Floor($counts.Count / 3))
        $first = ($counts | Select-Object -First $third | Measure-Object -Average).Average
        $last = ($counts | Select-Object -Last $third | Measure-Object -Average).Average
        $stats = $counts | Measure-Object -Minimum -Maximum
        Log ("  {0}: {1} handle samples over {2:N1} s: min {3}, max {4}, mean of first third {5:N0}, last third {6:N0}" -f `
            $name, $counts.Count, ($clock.ElapsedMilliseconds / 1000), $stats.Minimum, $stats.Maximum, $first, $last)
    }
    return $p.ExitCode
}

# ---------------------------------------------------------------- environment and build
Log ''
Log '== Environment'
Log ("  commit: {0}" -f (& git rev-parse HEAD))
$dirty = & git status --porcelain -- src
if ($dirty) { Log "  WARNING: uncommitted changes under src/: $dirty" } else { Log '  src/ matches the commit (no local changes)' }
$null = Invoke-Captured 'java' @('-version') '00-java-version'
Get-Content (Join-Path $out '00-java-version.err') | ForEach-Object { Log "  $_" }
Log ("  logical CPUs: {0}" -f [Environment]::ProcessorCount)

Log ''
Log '== Build: javac --release 21 -d target\classes src\main\java\BatchTally.java'
$exit = Invoke-Captured 'javac' @('--release', '21', '-d', 'target/classes', 'src/main/java/BatchTally.java') '00-build'
Log "  javac exit=$exit"
if ($exit -ne 0) { throw 'Build failed; see fix-evidence\final\00-build.err' }
$major = & javap -v (Join-Path $classes 'BatchTally.class') | Select-String 'major version'
Log "  class file: $($major.Line.Trim())  (65 = Java 21)"

$expected = (Get-Content (Join-Path $root 'data\EXPECTED.txt') -Raw).Trim().Split(',')
Log ("  EXPECTED.txt: grand {0}, held {1}, notes {2}" -f $expected[0], $expected[1], $expected[2])

# ---------------------------------------------------------------- Step 3
Log ''
Log '== Step 3: run x 3'
foreach ($i in 1..3) {
    $name = "03-run-$i"
    $exit = Invoke-Captured 'java' @('-cp', 'target/classes', 'BatchTally', 'run') $name
    $text = Get-Content (Join-Path $out "$name.out") -Raw
    $ok = $text -match "Held cases: $($expected[1]) \($($expected[2]) held runs\)" -and
          $text -match "Grand shippable total: $($expected[0])"
    Log ("  {0}: matches EXPECTED.txt: {1}, exit={2}" -f $name, $ok, $exit)
}

# ---------------------------------------------------------------- Step 4
Log ''
Log '== Step 4: stress 200 16 x 5'
foreach ($i in 1..5) {
    $name = "04-stress-default-$i"
    $exit = Invoke-Captured 'java' @('-cp', 'target/classes', 'BatchTally', 'stress') $name
    Add-Stress 'Step 4' $name $exit
}

# ---------------------------------------------------------------- Step 5A
Log ''
Log '== Step 5A: stress 200 T x 3'
foreach ($threads in 1, 2, 4, 8, 16, 32, 64) {
    foreach ($repeat in 1..3) {
        $name = "05-stress-t$threads-r$repeat"
        $exit = Invoke-Captured 'java' @('-cp', 'target/classes', 'BatchTally', 'stress', '200', "$threads") $name
        Add-Stress 'Step 5A' $name $exit
    }
}

# ---------------------------------------------------------------- Step 5B
Log ''
Log '== Step 5B: stress 1 16 in 30 separate JVMs'
foreach ($jvm in 1..30) {
    $name = "05B-cold-jvm-{0:D2}" -f $jvm
    $exit = Invoke-Captured 'java' @('-cp', 'target/classes', 'BatchTally', 'stress', '1', '16') $name
    Add-Stress 'Step 5B' $name $exit
}

# ---------------------------------------------------------------- Step 6
Log ''
Log '== Step 6: stress 3000 16, GC log, handle count every 0.25 s'
$exit = Invoke-Sampled @('-Xlog:gc:file=fix-evidence/final/06-A-default-heap-gc.log', '-cp', 'target/classes',
                         'BatchTally', 'stress', '3000', '16') '06-A-default-heap'
Add-Stress 'Step 6' '06-A-default-heap' $exit
$exit = Invoke-Sampled @('-Xms2g', '-Xmx2g', '-Xlog:gc:file=fix-evidence/final/06-B-large-heap-gc.log', '-cp',
                         'target/classes', 'BatchTally', 'stress', '3000', '16') '06-B-large-heap'
Add-Stress 'Step 6' '06-B-large-heap' $exit

# ---------------------------------------------------------------- C1: original code, same build
Log ''
Log '== Control C1: original code (tag baseline-original), javac --release 21, stress 200 16 x 3'
$baseSrc = Join-Path $work 'baseline-src'
$baseClasses = Join-Path $work 'baseline-classes'
New-Item -ItemType Directory -Force -Path $baseSrc, $baseClasses | Out-Null
$original = & git show baseline-original:src/main/java/BatchTally.java
Set-Content -Path (Join-Path $baseSrc 'BatchTally.java') -Value $original -Encoding ASCII
$exit = Invoke-Captured 'javac' @('--release', '21', '-d', $baseClasses, (Join-Path $baseSrc 'BatchTally.java')) 'C1-build'
Log "  javac exit=$exit"
foreach ($i in 1..3) {
    $name = "C1-original-stress-default-$i"
    $exit = Invoke-Captured 'java' @('-cp', $baseClasses, 'BatchTally', 'stress') $name
    Add-Stress 'C1 original code' $name $exit
}

# ---------------------------------------------------------------- C2: Windows file lock
Log ''
Log '== Control C2: rename a log file 40 times during stress 3000 16 (-Xms2g -Xmx2g), on a copy of data\'
Log '   (runs disturbed by the renames are expected to be wrong or failed; only the rename results count)'
foreach ($variant in @(@{ Label = 'original'; Classes = $baseClasses }, @{ Label = 'corrected'; Classes = $classes })) {
    $copy = Join-Path $work "data-copy-$($variant.Label)"
    New-Item -ItemType Directory -Force -Path $copy | Out-Null
    Copy-Item -Path (Join-Path $root 'data') -Destination $copy -Recurse
    $target = Join-Path $copy 'data\LINE_A_shift01.log'
    $name = "C2-$($variant.Label)-stress"
    $p = Start-Captured 'java' @('-Xms2g', '-Xmx2g', '-cp', $variant.Classes, 'BatchTally', 'stress', '3000', '16') $name $copy
    Start-Sleep -Seconds 3
    $renamed = 0; $blocked = 0; $messages = @{}
    foreach ($attempt in 1..40) {
        if ($p.HasExited) { break }
        try {
            Rename-Item -Path $target -NewName 'LINE_A_shift01.renamed' -ErrorAction Stop
            Rename-Item -Path (Join-Path $copy 'data\LINE_A_shift01.renamed') -NewName 'LINE_A_shift01.log' -ErrorAction Stop
            $renamed++
        } catch {
            $blocked++
            $messages[$_.Exception.Message] = $true
        }
        Start-Sleep -Milliseconds 250
    }
    if (-not $p.HasExited) { Stop-Process -Id $p.Id -Force }
    Log ("  {0} code: rename succeeded {1}, blocked {2} (of {3} attempts)" -f $variant.Label, $renamed, $blocked, ($renamed + $blocked))
    foreach ($msg in $messages.Keys) { Log "    blocked because: $msg" }
}

# ---------------------------------------------------------------- totals
Log ''
Log '== Totals per step'
foreach ($step in $totals.Keys) {
    $t = $totals[$step]
    Log ("  {0}: {1} invocations, {2} runs, {3} wrong, {4} with a crashed worker, {5} failed, readers {6}/{7}, non-zero exits {8}, unparsed {9}" -f `
        $step, $t.Invocations, $t.Runs, $t.Wrong, $t.Crashed, $t.Failed, $t.Opened, $t.Closed, $t.NonZeroExits, $t.Unparsed)
}
Log ''
Log "Done. All outputs are in fix-evidence\final\. Temporary copies are in $work (safe to delete)."
