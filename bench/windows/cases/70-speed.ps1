# Jam: Apple Music alone, against Apple Music with Jam, started the same way (its own icon), in turn on the same machine,
# with Windows' animation effects on as on a PC (the runner's Windows Server has them off). Measured: the time until the
# sidebar answers, the time from a click until the screen stops changing, and the processor used with nobody touching
# anything, silent and while a radio station plays. No account here: the pages are those anyone sees, and the machine
# has no graphics card, so frames cost processor time. Numbers go to the report; a crash or a missing hook fails.

if (-not ('JamScreenWatch' -as [type])) {
    Add-Type -TypeDefinition @'
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Threading;
// Copies a window's part of the screen, made small, as fast as it can, and notes when the picture changed.
public static class JamScreenWatch {
    [StructLayout(LayoutKind.Sequential)] struct RECT { public int L, T, R, B; }
    [StructLayout(LayoutKind.Sequential)] struct INFO { public int Size, Width, Height; public short Planes, Bits; public int Compression, Image, X, Y, Used, Important; }
    [DllImport("user32.dll")] static extern bool GetWindowRect(IntPtr w, out RECT r);
    [DllImport("user32.dll")] static extern IntPtr GetDC(IntPtr w);
    [DllImport("user32.dll")] static extern int ReleaseDC(IntPtr w, IntPtr dc);
    [DllImport("gdi32.dll")] static extern IntPtr CreateCompatibleDC(IntPtr dc);
    [DllImport("gdi32.dll")] static extern bool DeleteDC(IntPtr dc);
    [DllImport("gdi32.dll")] static extern bool DeleteObject(IntPtr o);
    [DllImport("gdi32.dll")] static extern IntPtr SelectObject(IntPtr dc, IntPtr o);
    [DllImport("gdi32.dll")] static extern int SetStretchBltMode(IntPtr dc, int mode);
    [DllImport("gdi32.dll")] static extern bool StretchBlt(IntPtr d, int x, int y, int w, int h, IntPtr s, int sx, int sy, int sw, int sh, int op);
    [DllImport("gdi32.dll")] static extern IntPtr CreateDIBSection(IntPtr dc, ref INFO i, uint usage, out IntPtr bits, IntPtr s, uint o);
    [DllImport("user32.dll", SetLastError = true)] static extern bool SystemParametersInfoW(int action, int p, IntPtr v, int flags);
    const int W = 320, H = 200;
    static Thread thread; static volatile bool stop; static List<double> changes; static int looks;
    public static bool Keep; static List<KeyValuePair<double, int[]>> kept = new List<KeyValuePair<double, int[]>>();
    public static bool Animations(bool on) { return SystemParametersInfoW(0x1043, 0, (IntPtr)(on ? 1 : 0), 2); }
    public static double Now() { return Stopwatch.GetTimestamp() * 1000.0 / Stopwatch.Frequency; }
    public static void Begin(IntPtr window) {
        stop = false; changes = new List<double>(); looks = 0; kept.Clear();
        thread = new Thread(() => Watch(window)); thread.Priority = ThreadPriority.AboveNormal; thread.Start();
    }
    static void Watch(IntPtr window) {
        RECT r; GetWindowRect(window, out r);
        IntPtr screen = GetDC(IntPtr.Zero), dc = CreateCompatibleDC(screen), bits;
        var info = new INFO { Size = 40, Width = W, Height = -H, Planes = 1, Bits = 32 };
        IntPtr bitmap = CreateDIBSection(dc, ref info, 0, out bits, IntPtr.Zero, 0), old = SelectObject(dc, bitmap);
        SetStretchBltMode(dc, 3);
        int[] before = null, now = new int[W * H];
        while (!stop) {
            double at = Now();
            StretchBlt(dc, 0, 0, W, H, screen, r.L, r.T, r.R - r.L, r.B - r.T, 0x00CC0020);
            Marshal.Copy(bits, now, 0, now.Length);
            looks++;
            if (before != null) {
                int different = 0;
                for (int i = 0; i < now.Length; i++) {
                    if (i % W >= W - 6) continue;  // the scroll bar, which hides by itself a second later
                    int a = now[i], b = before[i];
                    if (a != b && Math.Abs((a >> 16 & 255) - (b >> 16 & 255)) + Math.Abs((a >> 8 & 255) - (b >> 8 & 255)) + Math.Abs((a & 255) - (b & 255)) > 18) different++;
                }
                if (different > 24) { lock (changes) changes.Add(at); if (Keep && kept.Count < 400) kept.Add(new KeyValuePair<double, int[]>(at, (int[])now.Clone())); }
            } else before = new int[W * H];
            Array.Copy(now, before, now.Length);
            Thread.Sleep(8);
        }
        SelectObject(dc, old); DeleteObject(bitmap); DeleteDC(dc); ReleaseDC(IntPtr.Zero, screen);
    }
    // The frames kept since `since`, as raw 32-bit pixels one under the other, and their times: read by a person later.
    public static string Save(double since, string path) {
        var times = new List<string>();
        using (var file = System.IO.File.Create(path)) {
            foreach (var frame in kept) {
                if (frame.Key < since) continue;
                var bytes = new byte[W * H * 4]; Buffer.BlockCopy(frame.Value, 0, bytes, 0, bytes.Length);
                file.Write(bytes, 0, bytes.Length);
                times.Add(((int)(frame.Key - since)).ToString());
            }
        }
        return string.Join(",", times);
    }
    public static double LastChange() { lock (changes) return changes.Count == 0 ? 0 : changes[changes.Count - 1]; }
    // From `since`: first change, last change, changed looks, all looks. -1 when nothing changed.
    public static double[] End(double since) {
        stop = true; thread.Join();
        var after = changes.FindAll(t => t >= since);
        return new double[] { after.Count == 0 ? -1 : after[0] - since, after.Count == 0 ? -1 : after[after.Count - 1] - since, after.Count, looks };
    }
}
'@
}

$script:SpeedResults = @()

function Get-SpeedCpu {
    $total = 0.0
    foreach ($name in 'AppleMusic', 'AMPLibraryAgent', 'dwm') {
        foreach ($process in @(Get-Process -Name $name -ErrorAction SilentlyContinue)) {
            try { $total += $process.TotalProcessorTime.TotalMilliseconds } catch { }
        }
    }
    return $total
}

# Percent of one core used over $Seconds.
function Measure-SpeedIdle {
    param([int]$Seconds = 15)
    $clock = [Diagnostics.Stopwatch]::StartNew()
    $before = Get-SpeedCpu
    Start-Sleep -Seconds $Seconds
    return [Math]::Round(100 * ((Get-SpeedCpu) - $before) / $clock.Elapsed.TotalMilliseconds, 1)
}

# Opens a page and waits until the window was still for 700 ms: when the first and the last change came after the click.
function Measure-SpeedPage {
    param($Page, [IntPtr]$Window, [int]$TimeoutMs = 9000, [string]$Film = '')
    [JamScreenWatch]::Keep = [bool]$Film
    [JamScreenWatch]::Begin($Window)
    Start-Sleep -Milliseconds 120
    $cpu = Get-SpeedCpu
    $clicked = [JamScreenWatch]::Now()
    $way = Invoke-UiElement -Element $Page
    while (([JamScreenWatch]::Now() - $clicked) -lt $TimeoutMs) {
        Start-Sleep -Milliseconds 40
        $last = [Math]::Max([JamScreenWatch]::LastChange(), $clicked + 300)
        if (([JamScreenWatch]::Now() - $last) -ge 700) { break }
    }
    $seen = [JamScreenWatch]::End($clicked)
    if ($Film) { Write-Host "  film $(Split-Path -Leaf $Film): $([JamScreenWatch]::Save($clicked, $Film))" }
    if (-not $way -or $seen[1] -lt 0) { return $null }
    return [pscustomobject]@{ First = $seen[0]; Last = $seen[1]; CpuMs = (Get-SpeedCpu) - $cpu }
}

function Get-SpeedMedian {
    param([double[]]$Values)
    if (-not $Values -or $Values.Count -eq 0) { return -1 }
    $sorted = @($Values | Sort-Object)
    return [Math]::Round($sorted[[Math]::Floor($sorted.Count / 2)])
}

function Get-SpeedPages {
    param($Window)
    $type = New-Object System.Windows.Automation.PropertyCondition ([System.Windows.Automation.AutomationElement]::ControlTypeProperty), ([System.Windows.Automation.ControlType]::ListItem)
    $pages = @()
    try {
        foreach ($item in $Window.FindAll([System.Windows.Automation.TreeScope]::Descendants, $type)) {
            if ([string]$item.Current.ClassName -match 'NavigationViewItem' -and $item.Current.Name -match '^(Home|New|Browse|Radio|Listen Now)$') { $pages += $item }
        }
    } catch { }
    return $pages
}

# One start of Apple Music from its icon: 'apple' alone, 'jam' as installed, 'jam-animated' the same with the animations kept.
function Invoke-SpeedRun {
    param($Ctx, [string]$Mode, [int]$Round)
    $fullName = (Get-AppxPackage -Name $script:AppleFacts.package.name | Select-Object -First 1).PackageFullName
    Remove-AttachSetting -FullName $fullName
    Reset-KitState
    Remove-Item -LiteralPath $script:SettingsFile -Force -ErrorAction SilentlyContinue
    if ($Mode -ne 'apple') {
        Set-Settings @{ 'theme.active' = 'jam'; 'theme.glass' = 'eco'; 'apple.proxy' = 'no-autodetect'; 'discord.enabled' = '1'
            'apple.marquee' = 'off'; 'apple.albumClick' = 'page'; 'apple.close' = 'tray'; 'kit_update' = 'off'
            'extensions.jam-lastfm.connect' = 'false'  # no sign-in, and no call to the relay, from a test
            'speed.motion' = $(if ($Mode -eq 'jam') { 'instant' } else { 'apple' }) }
        $launcher = Join-Path $script:BenchKitRoot 'bench\ampify_launcher.exe'
        (Start-Process -FilePath $launcher -ArgumentList '--register' -WorkingDirectory (Split-Path -Parent $launcher) -PassThru).WaitForExit(30000) | Out-Null
    }
    Start-Sleep -Seconds 3
    $clock = [Diagnostics.Stopwatch]::StartNew()
    Start-AppNormally
    $pages = @()
    while ($clock.Elapsed.TotalSeconds -lt 90) {
        $window = Get-UiAppWindow
        if ($window) {
            $pages = @(Get-SpeedPages -Window $window)
            if ($pages.Count -gt 0) { break }
        }
        Start-Sleep -Milliseconds 25
    }
    $ready = [Math]::Round($clock.Elapsed.TotalMilliseconds)
    if ($pages.Count -lt 2) {
        Save-Screenshot -Ctx $Ctx -Name "speed-$Mode-$Round-no-pages" | Out-Null
        return $null
    }
    Start-Sleep -Seconds 10
    Save-Screenshot -Ctx $Ctx -Name "speed-$Mode-$Round" | Out-Null  # maximizes and brings forward too
    $handle = Get-AppleMusicWindow
    Start-Sleep -Seconds 8
    $idle = Measure-SpeedIdle
    $opened = @()
    foreach ($pass in 1..6) {
        foreach ($page in $pages) {
            $measure = Measure-SpeedPage -Page $page -Window $handle
            if ($measure -and $pass -gt 1) { $opened += $measure }  # the first pass fills the caches
        }
    }
    if ($Round -eq 1 -and $Mode -ne 'jam-animated') {
        foreach ($take in 1..2) {
            foreach ($page in $pages) {
                Measure-SpeedPage -Page $page -Window $handle -Film (Join-Path $Ctx.Dir "film-$Mode-$($page.Current.Name)-$take.raw") | Out-Null
            }
        }
    }
    # A live station plays without an account: the first tile of the Radio page that starts one.
    $playing = -1
    $station = ''
    try {
        $radio = @($pages | Where-Object { $_.Current.Name -eq 'Radio' }) | Select-Object -First 1
        if ($radio) { Invoke-UiElement -Element $radio | Out-Null; Start-Sleep -Seconds 4 }
        $names = @()
        $tile = $null
        foreach ($element in (Get-UiAppWindow).FindAll([System.Windows.Automation.TreeScope]::Descendants, [System.Windows.Automation.Condition]::TrueCondition)) {
            $name = [string]$element.Current.Name
            $kind = ([string]$element.Current.ControlType.ProgrammaticName) -replace 'ControlType\.', ''
            if ($name -and $kind -in 'Button', 'ListItem', 'DataItem', 'Hyperlink') { $names += "${kind}:$name" }
            if (-not $tile -and $kind -in 'Button', 'ListItem', 'DataItem' -and $name -match 'LiveRadioGridLockup') { $tile = $element; $station = "${kind}:$name" }
        }
        if ($Mode -eq 'apple' -and $Round -eq 1) { Write-Host "  radio page: $(($names | Select-Object -First 120) -join ' | ')" }
        if ($tile) {
            $station += ' ' + (Invoke-UiElement -Element $tile)
            Start-Sleep -Seconds 15
            $playing = Measure-SpeedIdle
        }
    } catch {
        $station = "not started: $($_.Exception.Message)"
    }
    Save-Screenshot -Ctx $Ctx -Name "speed-$Mode-$Round-station" | Out-Null
    return [pscustomobject]@{ Mode = $Mode; Round = $Round; ReadyMs = $ready; IdlePercent = $idle
        FirstMs = (Get-SpeedMedian @($opened | ForEach-Object { $_.First })); SettledMs = (Get-SpeedMedian @($opened | ForEach-Object { $_.Last }))
        PageCpuMs = (Get-SpeedMedian @($opened | ForEach-Object { $_.CpuMs })); Opened = $opened.Count; StationPercent = $playing; Station = $station }
}

Register-Case -Id 'speed' -Title 'Speed: Apple Music alone against Apple Music with Jam' -Requires 'apple-music', 'kit:bench' -Action {
    param($Ctx)
    if (-not (Initialize-UiAutomation)) { Add-Skip -Ctx $Ctx -Name 'speed' -Reason 'no UI Automation'; return }
    foreach ($folder in 'apps\jam-menu', 'extensions\jam-discord', 'extensions\jam-lastfm', 'extensions\playback-guard', 'themes\jam') {
        $target = Join-Path $script:KitDir $folder
        New-Item -ItemType Directory -Force -Path (Split-Path -Parent $target) | Out-Null
        Copy-Item -LiteralPath (Join-Path $script:RepoRoot $folder) -Destination (Split-Path -Parent $target) -Recurse -Force
    }
    $since = Get-Date
    $on = [JamScreenWatch]::Animations($true)
    Add-Info -Ctx $Ctx -Name "Windows' animation effects turned on" -Detail "$on"
    # The first start fills Apple Music's caches and passes its welcome screens: not measured.
    Reset-KitState
    Start-AppNormally
    Wait-Until -TimeoutSeconds 90 -Condition { @(Get-AppProcesses).Count -gt 0 } | Out-Null
    Clear-FirstRun -Ctx $Ctx
    Start-Sleep -Seconds 10

    $results = @()
    $hooked = $false
    foreach ($round in 1..$(if ($env:JAM_SPEED_ROUNDS) { [int]$env:JAM_SPEED_ROUNDS } else { 3 })) {
        foreach ($mode in 'apple', 'jam-animated', 'jam') {
            $result = Invoke-SpeedRun -Ctx $Ctx -Mode $mode -Round $round
            $log = [string](Read-Journal 'AppleMusic.log')
            if ($mode -eq 'jam') { $hooked = $hooked -or ($log -match 'Speed: animations skipped .*UISettings hooked') }
            if ($mode -ne 'apple') { foreach ($line in @($log -split "`r?`n" | Where-Object { $_ -match 'Speed:|stalled|first tick|Player: .*playing=yes' } | Select-Object -First 20)) { Write-Host "  $line" } }
            if ($result) {
                $results += $result
                Add-Info -Ctx $Ctx -Name "round $round, $mode" -Detail ("ready {0} ms; click to first change {1} ms, to a still screen {2} ms, processor {3} ms ({4} openings); untouched {5} % of a core, station {6} % [{7}]" -f $result.ReadyMs, $result.FirstMs, $result.SettledMs, $result.PageCpuMs, $result.Opened, $result.IdlePercent, $result.StationPercent, $result.Station)
            } else {
                Add-Info -Ctx $Ctx -Name "round $round, $mode" -Detail 'the sidebar never showed'
            }
        }
    }
    $results | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $Ctx.Dir 'speed.json') -Encoding UTF8
    foreach ($mode in 'apple', 'jam-animated', 'jam') {
        $own = @($results | Where-Object { $_.Mode -eq $mode })
        Add-Info -Ctx $Ctx -Name "median, $mode" -Detail ("ready {0} ms, still screen {1} ms, page processor {2} ms, untouched {3} %, station {4} %" -f (Get-SpeedMedian @($own.ReadyMs)), (Get-SpeedMedian @($own.SettledMs)), (Get-SpeedMedian @($own.PageCpuMs)), (Get-SpeedMedian @($own.IdlePercent)), (Get-SpeedMedian @($own.StationPercent)))
    }
    Add-Check -Ctx $Ctx -Name 'the animation hooks are in place' -Passed $hooked
    Add-Check -Ctx $Ctx -Name 'every mode was measured three times' -Passed ($results.Count -eq 9) -Detail "$($results.Count) of 9"
    $crashes = @(Get-AppCrashEvents -Since $since)
    Add-Check -Ctx $Ctx -Name 'no Apple Music crash' -Passed ($crashes.Count -eq 0) -Detail "$(Format-CrashEvents -Events $crashes)"
    Remove-AttachSetting -FullName (Get-AppxPackage -Name $script:AppleFacts.package.name | Select-Object -First 1).PackageFullName
    Remove-Item -LiteralPath $script:SettingsFile -Force -ErrorAction SilentlyContinue
}
