<#
.SYNOPSIS
  Registers Antigravity Desktop Companion Bridge to run silently in the background
  at Windows logon (zero Administrator privileges required).

.DESCRIPTION
  Creates a per-user hidden launcher in the Windows Startup folder
  (`%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup\AntigravityRemoteBridge.vbs`)
  that starts `node src/index.js` on user logon with a built-in auto-restart loop,
  running independently of any terminal or Antigravity chat session.

.PARAMETER StartNow
  Also starts the background bridge immediately after registration.
#>
param(
    [switch]$StartNow
)

$ErrorActionPreference = "Stop"
$BridgeDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$NodeCmd = (Get-Command node -ErrorAction Stop).Source
$LogDir = Join-Path $BridgeDir ".data"
New-Item -ItemType Directory -Force -Path $LogDir | Out-Null

$RunnerScript = Join-Path $LogDir "run-autostart.ps1"
$LogFile = Join-Path $LogDir "bridge-autostart.log"
$StartupDir = [Environment]::GetFolderPath("Startup")
$VbsLauncher = Join-Path $StartupDir "AntigravityRemoteBridge.vbs"

$RunnerBody = @"
Set-Location "$BridgeDir"
while (`$true) {
    Add-Content -Path "$LogFile" -Value ("[`$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')] Starting Antigravity Bridge...")
    & "$NodeCmd" "src/index.js" *>> "$LogFile"
    Start-Sleep -Seconds 5
}
"@
Set-Content -Path $RunnerScript -Value $RunnerBody -Encoding UTF8

$VbsBody = @"
Set WshShell = CreateObject("WScript.Shell")
WshShell.Run "powershell.exe -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File ""$RunnerScript""", 0, False
"@
Set-Content -Path $VbsLauncher -Value $VbsBody -Encoding ASCII

Write-Host "[OK] Registered Windows logon autostart launcher (no admin needed):" -ForegroundColor Green
Write-Host "     Startup launcher  : $VbsLauncher"
Write-Host "     Working directory : $BridgeDir"
Write-Host "     Log file          : $LogFile"

if ($StartNow) {
    Start-Process -FilePath "wscript.exe" -ArgumentList "`"$VbsLauncher`"" -WindowStyle Hidden
    Write-Host "[OK] Started Antigravity Bridge in background." -ForegroundColor Green
} else {
    Write-Host "     Tip: run '.\install-autostart.ps1 -StartNow' to start it immediately."
}
