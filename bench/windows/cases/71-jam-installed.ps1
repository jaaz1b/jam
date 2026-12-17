# Jam as people get it: the package is installed, Apple Music opened from its icon, and Jam's button, settings page and
# a change of theme looked at. The pictures show what a person sees.

function New-JamPackage {
    param([string]$Folder)
    $files = $script:ReleaseFacts.files
    New-Item -ItemType Directory -Force -Path $Folder | Out-Null
    foreach ($name in $files.launcher, $files.kernel, $files.setup, $files.cli) {
        Copy-Item -LiteralPath (Join-Path $script:BenchKitRoot "release\$name") -Destination $Folder
    }
    foreach ($element in $script:ReleaseFacts.elements | Where-Object { -not $_.builtIn }) {
        $target = Join-Path $Folder "examples\$($element.folder)"
        New-Item -ItemType Directory -Force -Path $target | Out-Null
        Copy-Item -LiteralPath (Join-Path $script:RepoRoot "$($element.folder)\$($element.id)") -Destination $target -Recurse
    }
}

Register-Case -Id 'jam-installed' -Title 'Jam installed from its package, opened and used' -Requires 'apple-music', 'kit:release' -Action {
    param($Ctx)
    if (-not (Initialize-UiAutomation)) { Add-Skip -Ctx $Ctx -Name 'jam' -Reason 'no UI Automation'; return }
    $package = Join-Path $Ctx.Dir 'package'
    New-JamPackage -Folder $package
    $setup = Join-Path $package $script:ReleaseFacts.files.setup
    $since = Get-Date
    try {
        Start-AppNormally
        Wait-Until -TimeoutSeconds 90 -Condition { @(Get-AppProcesses).Count -gt 0 } | Out-Null
        Clear-FirstRun -Ctx $Ctx
        Stop-BenchProcesses
        Invoke-KitProgram -Path $setup -Arguments @('/uninstall', '/silent', '/purgedata') | Out-Null
        $code = Invoke-KitProgram -Path $setup -Arguments @('/silent')
        Add-Check -Ctx $Ctx -Name 'the installer ends well' -Passed ($code -eq 0) -Detail "code $code"
        $settings = if (Test-Path -LiteralPath $script:SettingsFile) { Get-Content -LiteralPath $script:SettingsFile -Raw } else { '' }
        Add-Check -Ctx $Ctx -Name "Jam's defaults are written" -Passed ($settings -match 'theme\.active\s*=\s*jam' -and $settings -match 'discord\.enabled\s*=\s*1') -Detail ($settings -replace '\s+', ' ')
        $themes = @(Get-ChildItem -LiteralPath (Join-Path $script:KitDir 'themes') -Directory -ErrorAction SilentlyContinue)
        Add-Check -Ctx $Ctx -Name 'the themes are installed' -Passed ($themes.Count -ge 20) -Detail "$($themes.Count)"
        # No sign-in, and no call to the relay, from a test.
        Set-Settings @{ 'extensions.jam-lastfm.connect' = 'false' }
        $fullName = Get-AppleMusicFullName
        $attached = Wait-Until -TimeoutSeconds 20 -Condition { Test-Path -LiteralPath "$script:PackagesDebugKey\$fullName" }
        Add-Check -Ctx $Ctx -Name 'Windows will start Jam with Apple Music' -Passed $attached

        Start-Sleep -Seconds 3
        Start-AppNormally
        $themed = Wait-Journal -FileName 'AppleMusic.log' -Text 'Theme "jam"' -TimeoutSeconds 90
        Add-Check -Ctx $Ctx -Name 'the Jam theme is on' -Passed $themed
        Start-Sleep -Seconds 8
        Save-Screenshot -Ctx $Ctx -Name '1-home' | Out-Null

        $entry = $null
        Wait-Until -TimeoutSeconds 20 -Condition { $script:JamEntry = Find-UiByName -Root (Get-UiAppWindow) -Pattern '^Jam$'; [bool]$script:JamEntry } | Out-Null
        $way = Invoke-UiElement -Element $script:JamEntry
        Add-Check -Ctx $Ctx -Name 'the Jam button is in the sidebar and answers' -Passed ([bool]$way) -Detail $way
        $page = Wait-Until -TimeoutSeconds 15 -Condition { [bool](Find-UiById -Root (Get-UiAppWindow) -Id 'AMPIFY_ThemeChoice') }
        Add-Check -Ctx $Ctx -Name 'its page opens on the themes' -Passed $page
        Start-Sleep -Seconds 2
        Save-Screenshot -Ctx $Ctx -Name '2-jam-look' | Out-Null
        foreach ($tab in 'Speed', 'Sound and extensions') {
            $item = Find-UiByName -Root (Get-UiAppWindow) -Pattern "^$tab$"
            $way = Invoke-UiElement -Element $item
            Start-Sleep -Seconds 2
            Save-Screenshot -Ctx $Ctx -Name "3-jam-$(($tab -split ' ')[0].ToLower())" | Out-Null
            Add-Check -Ctx $Ctx -Name "the $tab tab opens" -Passed ([bool]$way) -Detail $way
        }
        # What the menu of themes writes; the running window follows it.
        Set-Settings @{ 'theme.active' = 'jam-berry' }
        $changed = Wait-Journal -FileName 'AppleMusic.log' -Text 'Theme "jam-berry"' -TimeoutSeconds 20
        Add-Check -Ctx $Ctx -Name 'another theme applies while Apple Music runs' -Passed $changed
        Start-Sleep -Seconds 3
        $radio = @(Get-SpeedPages -Window (Get-UiAppWindow) | Where-Object { $_.Current.Name -eq 'Radio' }) | Select-Object -First 1
        Invoke-UiElement -Element $radio | Out-Null
        Start-Sleep -Seconds 5
        Save-Screenshot -Ctx $Ctx -Name '4-strawberry' | Out-Null

        $extras = Wait-Until -TimeoutSeconds 15 -Condition { $text = [string](Read-Journal 'AppleMusic.log'); $text -match 'jam-discord' -and $text -match 'jam-lastfm' }
        Add-Check -Ctx $Ctx -Name 'Discord and Last.fm start with Apple Music, before any song' -Passed $extras
        $main = Get-AppleMusicWindow
        @(Get-AppProcesses)[0].CloseMainWindow() | Out-Null
        Start-Sleep -Seconds 4
        Add-Check -Ctx $Ctx -Name 'closing the window keeps Apple Music ready' -Passed (@(Get-AppProcesses).Count -gt 0)
        $clock = [Diagnostics.Stopwatch]::StartNew()
        Start-AppNormally
        while ((Get-AppleMusicWindow) -eq [IntPtr]::Zero -and $clock.Elapsed.TotalSeconds -lt 20) { Start-Sleep -Milliseconds 20 }
        $back = (Get-AppleMusicWindow) -ne [IntPtr]::Zero
        Add-Check -Ctx $Ctx -Name 'opening it again shows the window' -Passed $back -Detail "$($clock.ElapsedMilliseconds) ms"

        # What Windows runs at the sign-in: Apple Music's files read ahead, then Apple Music opened out of sight.
        Stop-BenchProcesses
        Set-Settings @{ 'speed.prelaunch' = 'on' }
        $run = (Get-ItemProperty -Path 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run').JamForAppleMusic
        Add-Check -Ctx $Ctx -Name 'the sign-in entry says it is the sign-in' -Passed ($run -match '--register --sign-in') -Detail $run
        $exe = ([regex]::Match($run, '^"([^"]+)"')).Groups[1].Value
        Start-Process -FilePath $exe -ArgumentList '--register', '--sign-in' | Out-Null
        $waits = Wait-Journal -FileName 'background.log' -Text 'Prelaunch:' -TimeoutSeconds 120
        $background = [string](Read-Journal 'background.log')
        Add-Check -Ctx $Ctx -Name "Apple Music's files are read ahead" -Passed ($background -match 'Warm-up: \d+ of \d+ files read') -Detail ([regex]::Match($background, 'Warm-up:.*')).Value
        Add-Check -Ctx $Ctx -Name 'Apple Music waits out of sight' -Passed ($waits -and $background -match 'waits in the notification area' -and (Get-AppleMusicWindow) -eq [IntPtr]::Zero) -Detail ([regex]::Match($background, 'Prelaunch:.*')).Value
        $crashes = @(Get-AppCrashEvents -Since $since)
        Add-Check -Ctx $Ctx -Name 'no Apple Music crash' -Passed ($crashes.Count -eq 0) -Detail "$(Format-CrashEvents -Events $crashes)"
    } finally {
        Copy-JournalToResults -Ctx $Ctx
        Stop-BenchProcesses
        Invoke-KitProgram -Path $setup -Arguments @('/uninstall', '/silent', '/purgedata') | Out-Null
        Remove-Item -LiteralPath $package -Recurse -Force -ErrorAction SilentlyContinue
    }
}
