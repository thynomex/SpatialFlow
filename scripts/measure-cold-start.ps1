param(
    [string]$Serial = 'emulator-5580',
    [int]$Samples = 7,
    [string]$Label = 'current',
    [string]$OutputDirectory = ''
)

$ErrorActionPreference = 'Stop'
$taskRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$taskSdk = $env:ANDROID_HOME
if (-not $taskSdk) { $taskSdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$taskAdb = Join-Path $taskSdk 'platform-tools\adb.exe'
if (-not $OutputDirectory) { $OutputDirectory = Join-Path $taskRoot 'build\e2e-pass' }
New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
$taskRows = @()
# First launch is saved separately; filesystem/JIT profile caches are not dropped between samples.
foreach ($taskSample in 0..$Samples) {
    & $taskAdb -s $Serial shell am force-stop com.codetrio.spatialflow
    if ($LASTEXITCODE -ne 0) { throw 'force-stop failed' }
    Start-Sleep -Milliseconds 1000
    $taskRaw = & $taskAdb -s $Serial shell am start -W -n com.codetrio.spatialflow/.MainActivity
    if ($LASTEXITCODE -ne 0 -or -not ($taskRaw -match 'Status: ok')) { throw ($taskRaw -join ' ') }
    $taskFields = @{}
    foreach ($taskLine in $taskRaw) {
        if ($taskLine -match '^(TotalTime|WaitTime|ThisTime):\s+(\d+)') { $taskFields[$Matches[1]] = [int]$Matches[2] }
        if ($taskLine -match '^LaunchState:\s+(.+)') { $taskFields['LaunchState'] = $Matches[1].Trim() }
    }
    if ($taskFields.LaunchState -ne 'COLD') { throw "Expected cold launch: $($taskRaw -join ' ')" }
    $taskRows += [ordered]@{sample=$taskSample;warmup=($taskSample -eq 0);totalMs=$taskFields.TotalTime;waitMs=$taskFields.WaitTime;raw=$taskRaw}
    Start-Sleep -Milliseconds 1500
}
$taskMeasured = @($taskRows | Where-Object { -not $_.warmup } | Sort-Object totalMs)
$taskReport = [ordered]@{
    label=$Label; measuredUtc=(Get-Date).ToUniversalTime().ToString('s')+'Z'; serial=$Serial
    operation='am force-stop followed by am start -W MainActivity'; buildType='debug'; route='guest Explore, onboarding complete'
    profile='same emulator and app data; process cold, filesystem/page and ART profile caches retained; 1s force-stop settle, 1.5s post-launch settle'
    sampleCount=$Samples; medianTotalMs=$taskMeasured[[int][math]::Floor($taskMeasured.Count/2)].totalMs
    medianWaitMs=(@($taskMeasured.waitMs | Sort-Object))[[int][math]::Floor($taskMeasured.Count/2)]
    samples=$taskRows
}
$taskReport | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath (Join-Path $OutputDirectory "cold-start-$Label.json") -Encoding utf8
Write-Output ([pscustomobject]$taskReport | Select-Object label,sampleCount,medianTotalMs,medianWaitMs | ConvertTo-Json)
