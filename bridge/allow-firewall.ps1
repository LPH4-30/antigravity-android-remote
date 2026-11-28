<#
.SYNOPSIS
    Adds a Windows Defender Firewall inbound rule allowing LAN TCP traffic on port 38472
    for the Antigravity Desktop Companion Bridge. Requires Administrator privileges.
#>
param(
    [int]$Port = 38472
)

$ErrorActionPreference = "Stop"
$RuleName = "Antigravity Companion Bridge (TCP $Port)"

$isAdmin = ([Security.Principal.WindowsPrincipal] [Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole(
    [Security.Principal.WindowsBuiltInRole]::Administrator
)

if (-not $isAdmin) {
    Write-Warning "Administrator privileges are required to modify Windows Firewall."
    Write-Host "Re-launching elevated PowerShell prompt..." -ForegroundColor Yellow
    Start-Process powershell -Verb RunAs -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`" -Port $Port"
    exit 0
}

$existing = Get-NetFirewallRule -DisplayName $RuleName -ErrorAction SilentlyContinue
if ($existing) {
    Write-Host "Firewall rule '$RuleName' already exists. Updating..." -ForegroundColor Cyan
    Remove-NetFirewallRule -DisplayName $RuleName
}

New-NetFirewallRule `
    -DisplayName $RuleName `
    -Direction Inbound `
    -Protocol TCP `
    -LocalPort $Port `
    -Action Allow `
    -Profile Private,Domain `
    -Description "Allows Antigravity Android Remote Control to connect to the local Desktop Companion Bridge on LAN." | Out-Null

Write-Host "Successfully opened inbound TCP port $Port on Private/Domain profiles." -ForegroundColor Green
