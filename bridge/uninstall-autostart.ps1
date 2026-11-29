<#
.SYNOPSIS
  Removes the AntigravityRemoteBridge Windows logon autostart launcher and stops
  the running background supervisor & bridge process.
#>
param(
    [int]$Port = 38472
)

$ErrorActionPreference = "SilentlyContinue"
$BridgeDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$PidFile = Join-Path (Join-Path $BridgeDir ".data") "autostart-supervisor.pid"
$StartupDir = [Environment]::GetFolderPath("Startup")
$VbsLauncher = Join-Path $StartupDir "AntigravityRemoteBridge.vbs"
$TaskName = "AntigravityRemoteBridge"

if (Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue) {
    Stop-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
    Unregister-ScheduledTask -TaskName $TaskName -Confirm:$false -ErrorAction SilentlyContinue
    Write-Host "[OK] Removed Windows Scheduled Task: $TaskName" -ForegroundColor Green
}

if (Test-Path $VbsLauncher) {
    Remove-Item -Path $VbsLauncher -Force
    Write-Host "[OK] Removed Windows autostart launcher: $VbsLauncher" -ForegroundColor Green
} else {
    Write-Host "[Info] Autostart launcher was not found in Startup folder." -ForegroundColor Yellow
}

if (Test-Path $PidFile) {
    $supPid = (Get-Content -Path $PidFile | Select-Object -First 1)
    if ($supPid -and ($supPid -match '^\d+$')) {
        Stop-Process -Id ([int]$supPid) -Force
        Write-Host "[OK] Stopped background supervisor (PID $supPid)." -ForegroundColor Green
    }
    Remove-Item -Path $PidFile -Force
}

$conns = Get-NetTCPConnection -LocalPort $Port -State Listen
foreach ($c in $conns) {
    if ($c.OwningProcess -gt 0) {
        Stop-Process -Id $c.OwningProcess -Force
        Write-Host "[OK] Stopped bridge process on port $Port (PID $($c.OwningProcess))." -ForegroundColor Green
    }
}
