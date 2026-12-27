<#
.SYNOPSIS
  Dynamic portability check for a Windows app folder: launches the app, then lists every file and HKCU
  registry value it created or changed outside its own folder, and every absolute path of the folder
  that it saved (so moving the folder would break it).

.DESCRIPTION
  Criteria
    A. Runs without installing: starts with JAVA_HOME removed and Java dropped from PATH (bundled runtime only).
    B. Writes only inside the app folder: files under the roots (default %TEMP%, %APPDATA%, %LOCALAPPDATA%,
       %USERPROFILE%, %PROGRAMDATA%) and HKCU values that the run added or changed.
    C. Movable: the folder is copied to -MoveTo and started again; files inside the folder must not contain
       the original absolute path (UTF-8 or UTF-16).
  A control window of the same length runs first without the app; paths that change in it are background
  noise (Defender, the runner agent) and are not counted.
  Lines in -AllowFile are regular expressions; a finding that matches one is reported as allowed.

.EXAMPLE
  pwsh -File portable_probe.ps1 -AppDir desktopApp\build\compose\binaries\main\app\MyApp -AllowFile portable-allow.txt
#>
param(
    [Parameter(Mandatory = $true)][string]$AppDir,
    [string]$Exe,
    [int]$Seconds = 40,
    [string]$AllowFile,
    [string]$OutDir = "portable-report",
    [string[]]$Roots,
    [string]$MoveTo,
    [switch]$NoMove,
    [int]$Depth = 8,
    # folders not walked (toolchains preinstalled on the GitHub runner); listed in the report
    [string]$Exclude = '[\\/]\.(cargo|rustup|nuget|dotnet|m2|npm|conda|vscode)([\\/]|$)',
    # Sysinternals Process Monitor (Procmon64.exe). When given, B is judged only by the writes that the
    # app's own processes made (by process name); the before/after diff is kept as "other changes" for reference.
    [string]$Procmon,
    # where the raw trace (.pml, can be hundreds of MB) goes; keep it out of -Roots and -OutDir
    [string]$TraceDir,
    # process names traced as the app (default: the launcher exe; jpackage runs the JVM in that process)
    [string[]]$ProcessNames,
    # paths of writes that Windows itself makes during any run (Defender updates, Storage Sense...);
    # shown apart from the findings of the diff, never counted
    [string]$SystemNoise = '(?i)\\Windows Defender\\|\\Windows Security Health\\|\\DiagnosticLogCSP\\|\\USOShared\\|\\USOPrivate\\|\\WebCache\\|\\ntuser\.dat|\\CurrentVersion\\(StorageSense|PushNotifications|Notifications)|SystemAppData\\Microsoft\.AAD\.BrokerPlugin|\\Sysinternals\\'
)
$ErrorActionPreference = "Stop"
$onWindows = $IsWindows -or ($env:OS -eq "Windows_NT")
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
$OutDir = (Resolve-Path $OutDir).Path
$AppDir = (Resolve-Path $AppDir).Path.TrimEnd('\', '/')
if (-not $Exe) {
    $pattern = if ($onWindows) { "*.exe" } else { "*.sh" }
    $Exe = (Get-ChildItem -Path $AppDir -Filter $pattern -File | Select-Object -First 1).FullName
}
if (-not $Exe -or -not (Test-Path $Exe)) { throw "No executable found in $AppDir (pass -Exe)" }
$exeRel = $Exe.Substring($AppDir.Length).TrimStart('\', '/')
if (-not $ProcessNames) { $ProcessNames = @(Split-Path $Exe -Leaf) }
$ProcessNames = @($ProcessNames | ForEach-Object { $_ -split ',' } | Where-Object { $_ })
if (-not $Roots) {
    $Roots = @($env:TEMP, $env:APPDATA, $env:LOCALAPPDATA, $env:USERPROFILE, $env:PROGRAMDATA) | Where-Object { $_ }
}
function Get-LongPath([string]$p) {
    # %TEMP% is often an 8.3 path (C:\Users\RUNNER~1\...); enumeration returns long names
    $p = (Resolve-Path $p).Path.TrimEnd('\', '/')
    if (-not $onWindows) { return $p }
    if (-not ("LongPath" -as [type])) {
        Add-Type -Namespace "" -Name LongPath -MemberDefinition @'
[System.Runtime.InteropServices.DllImport("kernel32.dll", CharSet = System.Runtime.InteropServices.CharSet.Unicode)]
public static extern uint GetLongPathNameW(string shortPath, System.Text.StringBuilder longPath, uint size);
'@
    }
    $sb = [System.Text.StringBuilder]::new(1024)
    if ([LongPath]::GetLongPathNameW($p, $sb, 1024) -gt 0) { return $sb.ToString() } else { return $p }
}
# "pwsh -File" passes "a,b" as one string, so split on commas too
$Roots = $Roots | ForEach-Object { $_ -split ',' } | Where-Object { $_ } | ForEach-Object { Get-LongPath $_ } | Sort-Object -Unique
$AppDir = Get-LongPath $AppDir
if (-not $MoveTo) { $MoveTo = Join-Path (Get-LongPath ([System.IO.Path]::GetTempPath())) "portable-moved" }
$allow = @()
if ($AllowFile -and (Test-Path $AllowFile)) {
    $allow = Get-Content $AllowFile | Where-Object { $_.Trim() -and -not $_.TrimStart().StartsWith("#") }
}
$skipPrefixes = @($AppDir, $OutDir, (Resolve-Path $MoveTo -ErrorAction SilentlyContinue).Path, $MoveTo) | Where-Object { $_ }
function Write-Log([string]$m) { Write-Host "[portable] $m" }

function Get-Snapshot {
    $snap = @{}
    $opt = [System.IO.EnumerationOptions]::new()
    $opt.IgnoreInaccessible = $true
    $opt.AttributesToSkip = [System.IO.FileAttributes]::ReparsePoint   # junctions such as "Application Data"
    $walk = {
        param([System.IO.DirectoryInfo]$dir, [int]$level, [string]$root)
        foreach ($e in $dir.EnumerateFileSystemInfos("*", $opt)) {
            $p = $e.FullName
            $skip = $false
            foreach ($s in $skipPrefixes) { if ($p.StartsWith($s, [StringComparison]::OrdinalIgnoreCase)) { $skip = $true; break } }
            # a nested root (e.g. %APPDATA% inside %USERPROFILE%) is walked on its own
            foreach ($r in $Roots) { if ($r -ne $root -and $p -ieq $r) { $skip = $true; break } }
            if ($skip -or $p -match $Exclude) { continue }
            if ($e -is [System.IO.DirectoryInfo]) {
                $snap[$p] = "dir|$($e.LastWriteTimeUtc.Ticks)"
                if ($level -lt $Depth) { & $walk $e ($level + 1) $root }
            } else {
                $snap[$p] = "$($e.Length)|$($e.LastWriteTimeUtc.Ticks)"
            }
        }
    }
    foreach ($r in $Roots) { & $walk ([System.IO.DirectoryInfo]::new($r)) 1 $r }
    return $snap
}

function Get-RegSnapshot([string]$name) {
    $set = [System.Collections.Generic.HashSet[string]]::new()
    if (-not $onWindows) { return , $set }
    $file = Join-Path $OutDir "$name.reg"
    & reg.exe export HKCU $file /y | Out-Null
    $key = ""
    foreach ($line in [System.IO.File]::ReadLines($file)) {
        if ($line.StartsWith("[")) { $key = $line; [void]$set.Add($key); continue }
        if ($line.Trim()) { [void]$set.Add("$key $line") }
    }
    Remove-Item $file -Force
    return , $set
}

function Compare-Snapshot($before, $after) {
    $out = @()
    foreach ($k in $after.Keys) {
        if (-not $before.ContainsKey($k)) { $out += "added    $k" }
        elseif ($before[$k] -ne $after[$k] -and -not $after[$k].StartsWith("dir")) { $out += "changed  $k" }
    }
    foreach ($k in $before.Keys) { if (-not $after.ContainsKey($k)) { $out += "removed  $k" } }
    return $out
}

function Compare-RegSnapshot($before, $after) {
    $out = @()
    foreach ($l in $after) { if (-not $before.Contains($l)) { $out += "registry $l" } }
    return $out
}

function Get-ChildProcesses([int]$parentId) {
    if (-not $onWindows) { return @() }
    $kids = @(Get-CimInstance Win32_Process -Filter "ParentProcessId = $parentId" -ErrorAction SilentlyContinue)
    $out = @()
    foreach ($k in $kids) {
        $pr = Get-Process -Id $k.ProcessId -ErrorAction SilentlyContinue
        if ($pr) { $out += $pr; $out += Get-ChildProcesses $k.ProcessId }
    }
    return $out
}

function Invoke-App([string]$exePath, [int]$secs) {
    # A: no Java from the PC, only the bundled runtime
    $saved = @{ JAVA_HOME = $env:JAVA_HOME; PATH = $env:PATH }
    $env:JAVA_HOME = $null
    $sep = [System.IO.Path]::PathSeparator
    $env:PATH = ($env:PATH -split [regex]::Escape($sep) | Where-Object { $_ -notmatch '(?i)java|jdk|jre|temurin' }) -join $sep
    try {
        $p = Start-Process -FilePath $exePath -WorkingDirectory (Split-Path $exePath) -PassThru
        Start-Sleep -Seconds $secs
        $alive = -not $p.HasExited
        $code = if ($alive) { $null } else { $p.ExitCode }
        if ($alive) {
            # graceful close first: some libraries clean up only on a normal exit. The jpackage launcher
            # starts a child process of the same name that owns the window, so ask every process in the tree.
            $tree = @($p) + @(Get-ChildProcesses $p.Id)
            $closed = @($tree | Where-Object { -not $_.HasExited -and $_.CloseMainWindow() })
            Write-Log "close: asked $($closed.Count) of $($tree.Count) processes ($(($tree | ForEach-Object { $_.Id }) -join ', '))"
            if (-not $p.WaitForExit(15000)) {
                if ($onWindows) { & taskkill.exe /PID $p.Id /T /F | Out-Null } else { Stop-Process -Id $p.Id -Force }
                [void]$p.WaitForExit(10000)
            }
        }
        $graceful = $alive -and $p.HasExited -and $p.ExitCode -eq 0
        return @{ alive = $alive; exitCode = $code; graceful = $graceful; finalExit = $(if ($p.HasExited) { $p.ExitCode } else { $null }) }
    } finally {
        $env:JAVA_HOME = $saved.JAVA_HOME; $env:PATH = $saved.PATH
    }
}

function Find-AbsolutePath([string]$dir, [string]$needle) {
    $hits = @()
    $u8 = [System.Text.Encoding]::UTF8.GetBytes($needle)
    $u16 = [System.Text.Encoding]::Unicode.GetBytes($needle)
    $alt = $needle.Replace('\', '/')
    $u8b = [System.Text.Encoding]::UTF8.GetBytes($alt)
    $esc = [System.Text.Encoding]::UTF8.GetBytes($needle.Replace('\', '\\'))   # JSON-escaped
    Get-ChildItem -LiteralPath $dir -Recurse -File -Force -ErrorAction SilentlyContinue |
        Where-Object { $_.Length -lt 64MB } | ForEach-Object {
            $b = [System.IO.File]::ReadAllBytes($_.FullName)
            foreach ($n in @($u8, $u16, $u8b, $esc)) {
                if ($n.Length -gt 0 -and (Find-Bytes $b $n)) { $hits += $_.FullName; break }
            }
        }
    return $hits
}

function Find-Bytes([byte[]]$hay, [byte[]]$n) {
    $first = $n[0]; $last = $hay.Length - $n.Length
    for ($i = [Array]::IndexOf($hay, $first); $i -ge 0 -and $i -le $last; $i = [Array]::IndexOf($hay, $first, $i + 1)) {
        $ok = $true
        for ($j = 1; $j -lt $n.Length; $j++) { if ($hay[$i + $j] -ne $n[$j]) { $ok = $false; break } }
        if ($ok) { return $true }
    }
    return $false
}

function Split-Allowed($items) {
    $ng = @(); $ok = @()
    foreach ($i in @($items)) { if (-not $i) { continue }
        $m = $false
        foreach ($a in $allow) { if ($i -match $a) { $m = $true; break } }
        if ($m) { $ok += $i } else { $ng += $i }
    }
    return @{ ng = $ng; ok = $ok }
}

function Start-Trace {
    if (-not $Procmon) { return $null }
    $dir = if ($TraceDir) { $TraceDir } else { $OutDir }
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    $pml = Join-Path (Resolve-Path $dir).Path "trace.pml"
    Start-Process -FilePath $Procmon -ArgumentList "/AcceptEula", "/Quiet", "/Minimized", "/BackingFile", "`"$pml`""
    # returns once the capturing instance is up and running (Process Monitor "Scripting Process Monitor")
    & $Procmon /AcceptEula /WaitForIdle | Out-Null
    return $pml
}

function Stop-Trace([string]$pml) {
    if (-not $pml) { return $null }
    # stops capturing, commits outstanding data to the backing file and exits
    Start-Process -FilePath $Procmon -ArgumentList "/AcceptEula", "/Terminate" -Wait
    $csv = [System.IO.Path]::ChangeExtension($pml, ".csv")
    Start-Process -FilePath $Procmon -ArgumentList "/AcceptEula", "/Quiet", "/Minimized", "/OpenLog", "`"$pml`"", "/SaveAs", "`"$csv`"" -Wait
    if (-not (Test-Path $csv)) { throw "Process Monitor did not write $csv" }
    return $csv
}

function Split-CsvLine([string]$line) {
    # Process Monitor's CSV: every field quoted, quotes inside doubled
    $fields = [System.Collections.Generic.List[string]]::new()
    $sb = [System.Text.StringBuilder]::new(); $inQ = $false
    for ($k = 0; $k -lt $line.Length; $k++) {
        $ch = $line[$k]
        if ($inQ) {
            if ($ch -eq '"') { if ($k + 1 -lt $line.Length -and $line[$k + 1] -eq '"') { [void]$sb.Append('"'); $k++ } else { $inQ = $false } }
            else { [void]$sb.Append($ch) }
        } elseif ($ch -eq '"') { $inQ = $true }
        elseif ($ch -eq ',') { $fields.Add($sb.ToString()); [void]$sb.Clear() }
        else { [void]$sb.Append($ch) }
    }
    $fields.Add($sb.ToString())
    return , $fields
}

function Get-TraceWrites([string]$csv, [string[]]$names, [string[]]$insidePrefixes) {
    # a write: data written, renamed, deleted, truncated, or a file / registry key created, or a value set / deleted
    $writeOps = @("WriteFile", "SetRenameInformationFile", "SetRenameInformationEx", "SetDispositionInformationFile",
        "SetDispositionInformationEx", "SetEndOfFileInformationFile", "SetAllocationInformationFile",
        "RegSetValue", "RegDeleteValue", "RegDeleteKey")
    $keep = @("Process Start", "Process Exit", "Load Image")
    # cheap text tests first: the export holds every process on the machine (697 MB for two 1-minute runs)
    $opNeedles = @($writeOps + $keep + @("CreateFile", "RegCreateKey") | ForEach-Object { '"' + $_ + '"' })
    $nameNeedles = @($names | ForEach-Object { '"' + $_ + '"' })
    $byPath = [ordered]@{}
    $reader = [System.IO.StreamReader]::new($csv)
    $header = Split-CsvLine ($reader.ReadLine().Trim([char]0xFEFF))
    $col = @{}; for ($k = 0; $k -lt $header.Count; $k++) { $col[$header[$k]] = $k }
    foreach ($h in "Process Name", "Operation", "Path", "Result", "Detail") { if (-not $col.ContainsKey($h)) { throw "Process Monitor CSV has no column '$h'" } }
    # the app's process starts / exits, loaded images and writes, for reading in a spreadsheet
    $out = [System.IO.StreamWriter]::new((Join-Path $OutDir "app-trace.csv"), $false, [System.Text.UTF8Encoding]::new($false))
    $out.WriteLine(($header | ForEach-Object { '"' + $_ + '"' }) -join ',')
    try {
        while ($null -ne ($line = $reader.ReadLine())) {
            $hit = $false; foreach ($n in $nameNeedles) { if ($line.Contains($n)) { $hit = $true; break } }
            if (-not $hit) { continue }
            $hit = $false; foreach ($n in $opNeedles) { if ($line.Contains($n)) { $hit = $true; break } }
            if (-not $hit) { continue }
            $f = Split-CsvLine $line
            if ($names -notcontains $f[$col["Process Name"]]) { continue }
            $op = $f[$col["Operation"]]; $path = $f[$col["Path"]]; $detail = $f[$col["Detail"]]
            $isWrite = ($writeOps -contains $op) -or
                ($op -eq "CreateFile" -and $detail -match 'OpenResult: (Created|Overwritten|Superseded)') -or
                ($op -eq "RegCreateKey" -and $detail -match 'REG_CREATED_NEW_KEY')
            if ($isWrite -or $keep -contains $op) { $out.WriteLine($line) }
            if ($f[$col["Result"]] -ne "SUCCESS" -or -not $isWrite) { continue }
            if ($path -notmatch '^([A-Za-z]:\\|HK)') { continue }          # pipes, devices, sockets
            # NTFS metafiles ($LogFile, $Mft...): the file system's own journal, charged to the writing process
            if ($path -match '^[A-Za-z]:\\\$') { continue }
            $inside = $false
            foreach ($p in $insidePrefixes) { if ($path.StartsWith($p + '\', [StringComparison]::OrdinalIgnoreCase)) { $inside = $true; break } }
            if ($inside) { continue }
            if (-not $byPath.Contains($path)) { $byPath[$path] = [System.Collections.Generic.List[string]]::new() }
            if (-not $byPath[$path].Contains($op)) { $byPath[$path].Add($op) }
        }
    } finally { $reader.Dispose(); $out.Dispose() }
    return @($byPath.Keys | ForEach-Object { "trace    $_  ($($byPath[$_] -join ', '))" })
}

Write-Log "app: $Exe"
Write-Log "roots: $($Roots -join ', ')"
$insideBefore = @{}
Get-ChildItem -LiteralPath $AppDir -Recurse -Force -File -ErrorAction SilentlyContinue | ForEach-Object { $insideBefore[$_.FullName] = 1 }

Write-Log "control window ($Seconds s, app not running)"
$s0 = Get-Snapshot; $r0 = Get-RegSnapshot "r0"
Start-Sleep -Seconds $Seconds
$s1 = Get-Snapshot; $r1 = Get-RegSnapshot "r1"
$noise = @{}
foreach ($l in @(Compare-Snapshot $s0 $s1) + @(Compare-RegSnapshot $r0 $r1)) { $noise[$l.Substring(9)] = 1 }
Write-Log "noise: $($noise.Count) entries"

$pml = Start-Trace
Write-Log "run 1 from $AppDir"
$run1 = Invoke-App $Exe $Seconds
$s2 = Get-Snapshot; $r2 = Get-RegSnapshot "r2"
$outside = @(Compare-Snapshot $s1 $s2) + @(Compare-RegSnapshot $r1 $r2) | Where-Object { $_ -and -not $noise.ContainsKey($_.Substring(9)) }
$inside = Get-ChildItem -LiteralPath $AppDir -Recurse -Force -File -ErrorAction SilentlyContinue |
    Where-Object { -not $insideBefore.ContainsKey($_.FullName) } | ForEach-Object { $_.FullName.Substring($AppDir.Length + 1) }

$moved = $null; $savedPaths = @(); $outside2 = @(); $dest = $null
if (-not $NoMove) {
    $savedPaths = Find-AbsolutePath $AppDir $AppDir
    $dest = Join-Path $MoveTo (Split-Path $AppDir -Leaf)
    if (Test-Path $dest) { Remove-Item $dest -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $MoveTo | Out-Null
    Copy-Item -LiteralPath $AppDir -Destination $dest -Recurse -Force
    Write-Log "run 2 from $dest (moved copy)"
    $s3 = Get-Snapshot; $r3 = Get-RegSnapshot "r3"
    $moved = Invoke-App (Join-Path $dest $exeRel) $Seconds
    $s4 = Get-Snapshot; $r4 = Get-RegSnapshot "r4"
    $outside2 = @(Compare-Snapshot $s3 $s4) + @(Compare-RegSnapshot $r3 $r4) | Where-Object { $_ -and -not $noise.ContainsKey($_.Substring(9)) }
}

$csv = Stop-Trace $pml
$traced = @(); $hasTrace = [bool]$csv
if ($hasTrace) {
    $insidePrefixes = @($AppDir) + $(if (-not $NoMove) { @($dest) } else { @() })
    $traced = @(Get-TraceWrites $csv $ProcessNames $insidePrefixes)
    Write-Log "trace: $($traced.Count) writes outside the app folder by $($ProcessNames -join ', ')"
}

# one line per path: run 1 and run 2 often touch the same file ("added" then "changed")
$byPath = [ordered]@{}
foreach ($l in @($outside) + @($outside2)) { if (-not $l) { continue } $k = $l.Substring(9); if (-not $byPath.Contains($k)) { $byPath[$k] = $l } }
$diff = @($byPath.Values | Sort-Object { $_.Substring(9) })
$sysNoise = @($diff | Where-Object { $_.Substring(9) -match $SystemNoise })
$diff = @($diff | Where-Object { $_.Substring(9) -notmatch $SystemNoise })
# with a trace, only the app's own writes decide B; the diff (other processes too) is for reference
$b = if ($hasTrace) { Split-Allowed $traced } else { Split-Allowed $diff }
$other = if ($hasTrace) { Split-Allowed $diff } else { $null }
$c = Split-Allowed $savedPaths
$aNg = @()
if (-not $run1.alive) { $aNg += "run 1 exited after less than $Seconds s (exit code $($run1.exitCode)) without Java from the PC" }
if ($moved -and -not $moved.alive) { $aNg += "run 2 (moved copy) exited early (exit code $($moved.exitCode))" }
$closeNote = "Close: run 1 $(if ($run1.graceful) { 'closed normally' } else { "was killed (exit code $($run1.finalExit))" })" +
    $(if ($moved) { ", run 2 $(if ($moved.graceful) { 'closed normally' } else { "was killed (exit code $($moved.finalExit))" })" } else { "" }) +
    ". Writes that a library makes only on a normal exit are missing when it was killed."

$md = @("# Portability check", "", "App: ``$exeRel``  Window: $Seconds s  Noise entries ignored: $($noise.Count)",
    "Roots: $($Roots -join ', ')  Depth: $Depth  Not walked: ``$Exclude``", "", $closeNote, "",
    "## A. Runs without installing: $(if ($aNg) { 'NG' } else { 'ok' })", "")
$md += $(if ($aNg) { $aNg | ForEach-Object { "- $_" } } else { "- Stayed running with JAVA_HOME removed and Java dropped from PATH" })
$how = if ($hasTrace) { "Process Monitor trace of $($ProcessNames -join ', ')" } else { "before/after diff (every process)" }
$md += @("", "## B. Writes only inside the app folder: $($b.ng.Count) NG, $($b.ok.Count) allowed", "", "Judged by: $how", "")
$md += $b.ng | ForEach-Object { "- $_" }
if ($b.ok) { $md += @("", "Allowed:", "") + ($b.ok | ForEach-Object { "- $_" }) }
if ($other) {
    $md += @("", "Other changes during the runs (any process, not counted): $($other.ng.Count + $other.ok.Count)", "")
    $md += ($other.ng + $other.ok) | Select-Object -First 300 | ForEach-Object { "- $_" }
}
$md += @("", "Windows background writes (-SystemNoise, not counted): $($sysNoise.Count)", "")
$md += @("", "Created inside the app folder (fine):", "") + ($inside | Select-Object -First 200 | ForEach-Object { "- $_" })
$md += @("", "## C. Movable: $(if ($NoMove) { 'skipped' } else { "$($c.ng.Count) NG" })", "")
$md += $c.ng | ForEach-Object { "- saves the absolute folder path: $_" }
$md | Set-Content -Path (Join-Path $OutDir "report.md") -Encoding utf8
@{ a = @($aNg); b = @($b.ng); bAllowed = @($b.ok); c = @($c.ng); inside = @($inside); noise = $noise.Count
   judgedBy = $how; other = @($(if ($other) { $other.ng + $other.ok })); systemNoise = @($sysNoise) } |
    ConvertTo-Json -Depth 4 | Set-Content -Path (Join-Path $OutDir "report.json") -Encoding utf8
Get-Content (Join-Path $OutDir "report.md") | Write-Host
$bad = $aNg.Count + $b.ng.Count + $c.ng.Count
Write-Log "NG total: $bad"
exit $(if ($bad) { 1 } else { 0 })
