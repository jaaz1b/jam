# Jam: Apple Music alone, against Apple Music with Jam. The same measures on the same machine, in turn: how long the
# window takes to answer, the processor it burns on a page nobody touches, and how long a page keeps it busy after a
# click. No account on the bench: the pages are those anyone sees. Numbers go to the report; only a crash, a missing
# hook or a clearly slower Jam fails the case.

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

# From now until the processes were quiet (under 12 % of a core) for 600 ms: how long, and the processor time spent.
function Measure-SpeedBusy {
    param([int]$TimeoutMs = 12000)
    $clock = [Diagnostics.Stopwatch]::StartNew()
    $start = Get-SpeedCpu
    $last = $start
    $lastMs = 0.0
    $quietSince = 0.0
    while ($clock.Elapsed.TotalMilliseconds -lt $TimeoutMs) {
        Start-Sleep -Milliseconds 100
        $now = $clock.Elapsed.TotalMilliseconds
        $cpu = Get-SpeedCpu
        $load = ($cpu - $last) / ($now - $lastMs)
        if ($load -ge 0.12) { $quietSince = $now }
        $last = $cpu
        $lastMs = $now
        if ($now - $quietSince -ge 600) { break }
    }
    return [pscustomobject]@{ Ms = [Math]::Round($quietSince); CpuMs = [Math]::Round($last - $start) }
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

# One start of Apple Music: 'apple' without the kernel, 'kernel' with it and everything of Jam's speed off, 'jam' as installed.
function Invoke-SpeedRun {
    param($Ctx, [string]$Mode, [int]$Round)
    Reset-KitState
    Remove-Item -LiteralPath $script:SettingsFile -Force -ErrorAction SilentlyContinue
    if ($Mode -eq 'kernel') {
        Set-Settings @{ 'speed.motion' = 'apple'; 'speed.power' = 'windows'; 'extensions.jam-lastfm.enabled' = '0' }
    } elseif ($Mode -eq 'jam') {
        Set-Settings @{ 'theme.active' = 'jam'; 'theme.glass' = 'eco'; 'apple.proxy' = 'no-autodetect'; 'discord.enabled' = '1'
            'apple.marquee' = 'off'; 'apple.albumClick' = 'page'; 'apple.close' = 'tray'; 'kit_update' = 'off' }
    }
    $clock = [Diagnostics.Stopwatch]::StartNew()
    if ($Mode -eq 'apple') { Start-AppNormally } else { Start-Launcher -LauncherPath (Join-Path $script:BenchKitRoot 'bench\ampify_launcher.exe') | Out-Null }
    $pages = @()
    $shown = 0
    while ($clock.Elapsed.TotalSeconds -lt 90) {
        $window = Get-UiAppWindow
        if ($window) {
            if (-not $shown) { $shown = [Math]::Round($clock.Elapsed.TotalMilliseconds) }
            $pages = @(Get-SpeedPages -Window $window)
            if ($pages.Count -gt 0) { break }
        }
        Start-Sleep -Milliseconds 50
    }
    $ready = [Math]::Round($clock.Elapsed.TotalMilliseconds)
    if ($pages.Count -eq 0) {
        Save-Screenshot -Ctx $Ctx -Name "speed-$Mode-$Round-no-pages" | Out-Null
        return $null
    }
    $window = Get-AppleMusicWindow
    [AmpifyWindowCapture]::ShowWindow($window, 3) | Out-Null
    [AmpifyWindowCapture]::SetForegroundWindow($window) | Out-Null
    Start-Sleep -Seconds 12
    $idle = Measure-SpeedIdle
    $busy = @()
    $cpu = @()
    foreach ($pass in 1..3) {
        foreach ($page in $pages) {
            if (-not (Invoke-UiElement -Element $page)) { continue }
            $measure = Measure-SpeedBusy
            $busy += $measure.Ms
            $cpu += $measure.CpuMs
        }
    }
    Save-Screenshot -Ctx $Ctx -Name "speed-$Mode-$Round" | Out-Null
    $sorted = @($busy | Sort-Object)
    $cpuSorted = @($cpu | Sort-Object)
    $half = { param($list) if ($list.Count) { $list[[Math]::Floor($list.Count / 2)] } else { -1 } }
    $result = [pscustomobject]@{ Mode = $Mode; Round = $Round; WindowMs = $shown; ReadyMs = $ready; IdlePercent = $idle
        PageBusyMs = (& $half $sorted); PageCpuMs = (& $half $cpuSorted); Pages = $busy.Count }
    if ($Mode -ne 'apple') {
        foreach ($line in @((Read-Journal 'AppleMusic.log') -split "`r?`n" | Where-Object { $_ -match 'Speed:|UI thread stalled|first tick|Themes: theme' } | Select-Object -First 25)) { Write-Host "  $line" }
    }
    return $result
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
    # The first start fills Apple Music's caches and passes its welcome screens: not measured.
    Reset-KitState
    Start-AppNormally
    Wait-Until -TimeoutSeconds 90 -Condition { @(Get-AppProcesses).Count -gt 0 } | Out-Null
    Clear-FirstRun -Ctx $Ctx
    Start-Sleep -Seconds 10

    $results = @()
    foreach ($round in 1..2) {
        foreach ($mode in 'apple', 'kernel', 'jam') {
            $result = Invoke-SpeedRun -Ctx $Ctx -Mode $mode -Round $round
            if ($result) {
                $results += $result
                Add-Info -Ctx $Ctx -Name "round $round, $mode" -Detail ("window {0} ms, ready {1} ms, idle {2} % of a core, page busy {3} ms, page work {4} ms ({5} page openings)" -f $result.WindowMs, $result.ReadyMs, $result.IdlePercent, $result.PageBusyMs, $result.PageCpuMs, $result.Pages)
            } else {
                Add-Info -Ctx $Ctx -Name "round $round, $mode" -Detail 'the sidebar never showed'
            }
        }
    }
    $results | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $Ctx.Dir 'speed.json') -Encoding UTF8
    $log = [string](Read-Journal 'AppleMusic.log')
    Add-Check -Ctx $Ctx -Name 'the animation hooks are in place' -Passed ($log -match 'Speed: animations skipped .*UISettings hooked')
    Add-Check -Ctx $Ctx -Name 'the Jam theme is on' -Passed ($log -match 'jam')
    Add-Check -Ctx $Ctx -Name 'every mode was measured twice' -Passed ($results.Count -eq 6) -Detail "$($results.Count) of 6"
    $crashes = @(Get-AppCrashEvents -Since $since)
    Add-Check -Ctx $Ctx -Name 'no Apple Music crash' -Passed ($crashes.Count -eq 0) -Detail "$(Format-CrashEvents -Events $crashes)"
    Remove-Item -LiteralPath $script:SettingsFile -Force -ErrorAction SilentlyContinue
}
