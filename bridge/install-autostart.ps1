<#
.SYNOPSIS
  Registers Antigravity Desktop Companion Bridge to run silently in the background
  at Windows logon (no Administrator privileges required).

.DESCRIPTION
  Creates a per-user Windows Scheduled Task ("AntigravityRemoteBridge") that launches
  `node src/index.js` on user logon and keeps it running independently of any terminal
  or Antigravity chat session.

  Notes:
  - Monitoring (history, workspace diff, terminal logs, swarm board, usage metrics)
    works 24/7 automatically after reboot.
  - Remote execution also works 24/7 if GEMINI_API_KEY is configured in your user
    environment. If you use the zero-key Desktop Account engine, re-launch the bridge
    once inside Antigravity's built-in terminal after restarting Antigravity Desktop.

.PARAMETER StartNow
  Also starts the scheduled task immediately after registration.
#>
param(
    [switch]$StartNow
)

$ErrorActionPreference = "Stop"
$TaskName = "AntigravityRemoteBridge"
$BridgeDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$NodeCmd = (Get-Command node -ErrorAction Stop).Source
$LogDir = Join-Path $BridgeDir ".data"
New-Item -ItemType Directory -Force -Path $LogDir | Out-Null

$RunnerScript = Join-Path $LogDir "run-autostart.ps1"
$LogFile = Join-Path $LogDir "bridge-autostart.log"

$RunnerBody = @"
Set-Location "$BridgeDir"
& "$NodeCmd" "src/index.js" *>> "$LogFile"
"@
Set-Content -Path $RunnerScript -Value $RunnerBody -Encoding UTF8

$Action = New-ScheduledTaskAction `
    -Execute "powershell.exe" `
    -Argument "-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File `"$RunnerScript`"" `
    -WorkingDirectory $BridgeDir

$Trigger = New-ScheduledTaskTrigger -AtLogOn -User $env:USERNAME

$Settings = New-ScheduledTaskSettingsSet `
    -AllowStartIfOnBatteries `
    -DontStopIfGoingOnBatteries `
    -ExecutionTimeLimit ([TimeSpan]::Zero) `
    -RestartCount 3 `
    -RestartInterval (New-TimeSpan -Minutes 1)

Register-ScheduledTask `
    -TaskName $TaskName `
    -Action $Action `
    -Trigger $Trigger `
    -Settings $Settings `
    -Description "Antigravity Android Remote Desktop Companion Bridge" `
    -Force | Out-Null

Write-Host "[OK] Registered Windows logon autostart task: $TaskName" -ForegroundColor Green
Write-Host "     Working directory : $BridgeDir"
Write-Host "     Log file          : $LogFile"

if ($StartNow) {
    Start-ScheduledTask -TaskName $TaskName
    Write-Host "[OK] Started $TaskName in background." -ForegroundColor Green
} else {
    Write-Host "     Tip: run '.\install-autostart.ps1 -StartNow' to start it immediately."
}
