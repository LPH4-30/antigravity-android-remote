<#
.SYNOPSIS
  Removes the AntigravityRemoteBridge Windows logon autostart launcher.
#>
$ErrorActionPreference = "SilentlyContinue"
$StartupDir = [Environment]::GetFolderPath("Startup")
$VbsLauncher = Join-Path $StartupDir "AntigravityRemoteBridge.vbs"

if (Test-Path $VbsLauncher) {
    Remove-Item -Path $VbsLauncher -Force
    Write-Host "[OK] Removed Windows autostart launcher: $VbsLauncher" -ForegroundColor Green
} else {
    Write-Host "[Info] Autostart launcher was not found in Startup folder." -ForegroundColor Yellow
}
