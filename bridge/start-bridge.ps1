<#
.SYNOPSIS
    Starts the Antigravity Desktop Companion Bridge on LAN (default port 38472),
    optionally with a Cloudflare Tunnel for remote HTTPS access.
#>
param(
    [int]$Port = 38472,
    [string]$Driver = "auto",
    [switch]$Tunnel
)

$ErrorActionPreference = "Stop"
$BridgeDir = Split-Path -Parent $MyInvocation.MyCommand.Path

Set-Location $BridgeDir

if (-not (Test-Path (Join-Path $BridgeDir "node_modules"))) {
    Write-Host "Installing bridge dependencies..." -ForegroundColor Cyan
    npm install --no-audit --no-fund
}

$env:BRIDGE_PORT = "$Port"
$env:BRIDGE_DRIVER = $Driver

$nodeArgs = @("src/index.js")
if ($Tunnel) {
    $env:ENABLE_TUNNEL = "1"
    $nodeArgs += "--tunnel"
    Write-Host "Starting Antigravity Companion Bridge on port $Port (driver: $Driver, tunnel: enabled)..." -ForegroundColor Green
} else {
    Write-Host "Starting Antigravity Companion Bridge on port $Port (driver: $Driver)..." -ForegroundColor Green
}

& node @nodeArgs
