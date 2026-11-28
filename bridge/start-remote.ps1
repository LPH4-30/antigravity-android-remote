<#
.SYNOPSIS
    One-click launcher for Antigravity Desktop Companion Bridge with Cloudflare Tunnel enabled.
#>
param(
    [int]$Port = 38472,
    [string]$Driver = "auto"
)

$ErrorActionPreference = "Stop"
$BridgeDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$StartScript = Join-Path $BridgeDir "start-bridge.ps1"

& $StartScript -Port $Port -Driver $Driver -Tunnel
