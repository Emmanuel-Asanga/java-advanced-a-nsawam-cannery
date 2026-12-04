<#
Quality pass: re-verification after the refactoring (QUALITY-PASS.md).

The quality pass split the single BatchTally.java into packages and refactored it without
changing behaviour. This script repeats the stage 6 stress steps (run-final-evidence.ps1) on
the refactored code, with the same settings, and checks that every result is the same:
  Step 3   run x 3
  Step 4   stress 200 16 x 5
  Step 5A  stress 200 T x 3, T = 1 2 4 8 16 32 64
  Step 5B  stress 1 16 in 30 separate JVMs
  Step 6   stress 3000 16, default heap and -Xms2g -Xmx2g, GC log, handle count every 0.25 s
Byte-identity checks on the report:
  B1  every `run` output is byte-identical to the ORIGINAL code (tag baseline-original) run
      on 1 thread (on 1 thread the original's result is correct; its 8-thread result is not)
  B2  every `run` output is byte-identical to the stage 6 `run` output (fix-evidence\final)
Regression check:
  Every step must give the same totals as stage 6: the same number of runs, 0 wrong, 0 with
  a crashed worker, 0 failed, readers opened = closed, every exit code 0.

Controls C1 and C2 of stage 6 are not repeated: C1 measures the original code, which the
quality pass did not change, and C2 (file locks) is covered by readers opened = closed.

Writes only target\quality-pass-classes (the build) and fix-evidence\quality-pass\ (all
outputs + summary.txt); the original code is built in a folder under %TEMP%.
Works in Windows PowerShell 5.1 and PowerShell 7. Run from anywhere:
  powershell -ExecutionPolicy Bypass -File fix-evidence\run-quality-pass-evidence.ps1
#>
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
$out = Join-Path $root 'fix-evidence\quality-pass'
New-Item -ItemType Directory -Force -Path $out | Out-Null
$summary = Join-Path $out 'summary.txt'
Set-Content -Path $summary -Value "Quality pass evidence - $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss K')" -Encoding ASCII
$classes = Join-Path $root 'target\quality-pass-classes'
$mainClass = 'com.amalitech.cannery.app.BatchTally'
$work = Join-Path $env:TEMP ("nsawam-quality-pass-" + (Get-Date -Format 'yyyyMMdd-HHmmss'))
New-Item -ItemType Directory -Force -Path $work | Out-Null
$regressions = New-Object System.Collections.Generic.List[string]

function Log([string]$text) {
    Write-Host $text
    Add-Content -Path $summary -Value $text -Encoding ASCII
}

function Regression([string]$text) {
    $regressions.Add($text)
    Log "  REGRESSION: $text"
}

# Starts a program with stdout and stderr written to fix-evidence\quality-pass\<name>.out/.err.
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

# True when two files have exactly the same bytes.
function Test-SameBytes([string]$a, [string]$b) {
    $x = [System.IO.File]::ReadAllBytes($a)
    $y = [System.IO.File]::ReadAllBytes($b)
    if ($x.Length -ne $y.Length) { return $false }
    for ($i = 0; $i -lt $x.Length; $i++) { if ($x[$i] -ne $y[$i]) { return $false } }
    return $true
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
Log '== Build: javac --release 21 -Xlint:all -Werror -d target\quality-pass-classes <every file in src\main\java>'
if (Test-Path $classes) { Remove-Item -Recurse -Force $classes }
$sources = @(Get-ChildItem -Recurse -Path (Join-Path $root 'src\main\java') -Filter '*.java' | ForEach-Object { $_.FullName })
Log ("  {0} source files" -f $sources.Count)
$exit = Invoke-Captured 'javac' (@('--release', '21', '-Xlint:all', '-Werror', '-d', $classes) + $sources) '00-build'
Log "  javac exit=$exit"
if ($exit -ne 0) { throw 'Build failed; see fix-evidence\quality-pass\00-build.err' }
$major = & javap -v (Join-Path $classes 'com\amalitech\cannery\app\BatchTally.class') | Select-String 'major version'
Log "  class file: $($major.Line.Trim())  (65 = Java 21)"

$expected = (Get-Content (Join-Path $root 'data\EXPECTED.txt') -Raw).Trim().Split(',')
Log ("  EXPECTED.txt: grand {0}, held {1}, notes {2}" -f $expected[0], $expected[1], $expected[2])

# ---------------------------------------------------------------- Step 3
Log ''
Log '== Step 3: run x 3'
foreach ($i in 1..3) {
    $name = "03-run-$i"
    $exit = Invoke-Captured 'java' @('-cp', $classes, $mainClass, 'run') $name
    $text = Get-Content (Join-Path $out "$name.out") -Raw
    $ok = $text -match "Held cases: $($expected[1]) \($($expected[2]) held runs\)" -and
          $text -match "Grand shippable total: $($expected[0])"
    Log ("  {0}: matches EXPECTED.txt: {1}, exit={2}" -f $name, $ok, $exit)
    if (-not $ok -or $exit -ne 0) { Regression "$name does not match EXPECTED.txt or exit is not 0" }
}

# ---------------------------------------------------------------- B1 and B2: byte identity
Log ''
Log '== B1: run output byte-identical to the original code on 1 thread'
$baseSrc = Join-Path $work 'baseline-src'
$baseClasses = Join-Path $work 'baseline-classes'
New-Item -ItemType Directory -Force -Path $baseSrc, $baseClasses | Out-Null
# The only change to the original: its run mode uses 1 thread instead of 8, where it is correct.
$original = (& git show baseline-original:src/main/java/BatchTally.java) -replace 'long grand = tally\(8\);', 'long grand = tally(1);'
if (-not ($original -match 'long grand = tally\(1\);')) { throw 'Could not switch the original run mode to 1 thread' }
Set-Content -Path (Join-Path $baseSrc 'BatchTally.java') -Value $original -Encoding ASCII
$exit = Invoke-Captured 'javac' @('--release', '21', '-d', $baseClasses, (Join-Path $baseSrc 'BatchTally.java')) 'B1-build-original'
Log "  javac (original, 1 thread) exit=$exit"
$exit = Invoke-Captured 'java' @('-cp', $baseClasses, 'BatchTally', 'run') 'B1-original-1-thread-run'
Log "  original run on 1 thread: exit=$exit"
foreach ($i in 1..3) {
    $same = Test-SameBytes (Join-Path $out "03-run-$i.out") (Join-Path $out 'B1-original-1-thread-run.out')
    Log ("  03-run-{0}.out byte-identical to the original on 1 thread: {1}" -f $i, $same)
    if (-not $same) { Regression "03-run-$i.out differs from the original's 1-thread report" }
}

Log ''
Log '== B2: run output byte-identical to the stage 6 run output'
$stage6 = Join-Path $root 'fix-evidence\final\03-run-1.out'
if (Test-Path $stage6) {
    foreach ($i in 1..3) {
        $same = Test-SameBytes (Join-Path $out "03-run-$i.out") $stage6
        Log ("  03-run-{0}.out byte-identical to fix-evidence\final\03-run-1.out: {1}" -f $i, $same)
        if (-not $same) { Regression "03-run-$i.out differs from the stage 6 report" }
    }
} else {
    Log '  fix-evidence\final\03-run-1.out not found: B2 skipped'
}

# ---------------------------------------------------------------- Step 4
Log ''
Log '== Step 4: stress 200 16 x 5'
foreach ($i in 1..5) {
    $name = "04-stress-default-$i"
    $exit = Invoke-Captured 'java' @('-cp', $classes, $mainClass, 'stress') $name
    Add-Stress 'Step 4' $name $exit
}

# ---------------------------------------------------------------- Step 5A
Log ''
Log '== Step 5A: stress 200 T x 3'
foreach ($threads in 1, 2, 4, 8, 16, 32, 64) {
    foreach ($repeat in 1..3) {
        $name = "05-stress-t$threads-r$repeat"
        $exit = Invoke-Captured 'java' @('-cp', $classes, $mainClass, 'stress', '200', "$threads") $name
        Add-Stress 'Step 5A' $name $exit
    }
}

# ---------------------------------------------------------------- Step 5B
Log ''
Log '== Step 5B: stress 1 16 in 30 separate JVMs'
foreach ($jvm in 1..30) {
    $name = "05B-cold-jvm-{0:D2}" -f $jvm
    $exit = Invoke-Captured 'java' @('-cp', $classes, $mainClass, 'stress', '1', '16') $name
    Add-Stress 'Step 5B' $name $exit
}

# ---------------------------------------------------------------- Step 6
Log ''
Log '== Step 6: stress 3000 16, GC log, handle count every 0.25 s'
$exit = Invoke-Sampled @('-Xlog:gc:file=fix-evidence/quality-pass/06-A-default-heap-gc.log', '-cp', $classes,
                         $mainClass, 'stress', '3000', '16') '06-A-default-heap'
Add-Stress 'Step 6' '06-A-default-heap' $exit
$exit = Invoke-Sampled @('-Xms2g', '-Xmx2g', '-Xlog:gc:file=fix-evidence/quality-pass/06-B-large-heap-gc.log', '-cp',
                         $classes, $mainClass, 'stress', '3000', '16') '06-B-large-heap'
Add-Stress 'Step 6' '06-B-large-heap' $exit

# ---------------------------------------------------------------- totals and regression check
Log ''
Log '== Totals per step (stage 6 had the same run counts, all with 0 wrong, 0 crashed, 0 failed)'
$stage6Runs = @{ 'Step 4' = 1000; 'Step 5A' = 4200; 'Step 5B' = 30; 'Step 6' = 6000 }
foreach ($step in $totals.Keys) {
    $t = $totals[$step]
    Log ("  {0}: {1} invocations, {2} runs, {3} wrong, {4} with a crashed worker, {5} failed, readers {6}/{7}, non-zero exits {8}, unparsed {9}" -f `
        $step, $t.Invocations, $t.Runs, $t.Wrong, $t.Crashed, $t.Failed, $t.Opened, $t.Closed, $t.NonZeroExits, $t.Unparsed)
    if ($t.Runs -ne $stage6Runs[$step] -or $t.Wrong -ne 0 -or $t.Crashed -ne 0 -or $t.Failed -ne 0 -or
        $t.Opened -ne $t.Closed -or $t.NonZeroExits -ne 0 -or $t.Unparsed -ne 0) {
        Regression "$step differs from stage 6"
    }
}

Log ''
if ($regressions.Count -eq 0) {
    Log 'RESULT: no regression. Every step matches stage 6 and every report is byte-identical.'
} else {
    Log ("RESULT: {0} REGRESSION(S) - see the lines marked REGRESSION above." -f $regressions.Count)
}
Log "Done. All outputs are in fix-evidence\quality-pass\. Temporary files are in $work (safe to delete)."
if ($regressions.Count -ne 0) { exit 1 }
