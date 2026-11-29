<#
.SYNOPSIS
  Unregisters the AntigravityRemoteBridge Windows logon autostart task.
#>
$ErrorActionPreference = "SilentlyContinue"
$TaskName = "AntigravityRemoteBridge"

$existing = Get-ScheduledTask -TaskName $TaskName
if ($existing) {
    Stop-ScheduledTask -TaskName $TaskName
    Unregister-ScheduledTask -TaskName $TaskName -Confirm:$false
    Write-Host "[OK] Removed Windows autostart task: $TaskName" -ForegroundColor Green
} else {
    Write-Host "[Info] Scheduled task '$TaskName' was not found." -ForegroundColor Yellow
}
