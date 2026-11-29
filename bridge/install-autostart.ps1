<#
.SYNOPSIS
  Registers Antigravity Desktop Companion Bridge to run silently and independently
  in the background at Windows logon with automatic crash recovery and reconnect
  (zero Administrator privileges required).

.DESCRIPTION
  Creates a per-user hidden launcher in the Windows Startup folder
  (`%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup\AntigravityRemoteBridge.vbs`)
  that starts a single-instance supervisor loop running `node src/index.js`.
  Features:
    - Completely detached from any terminal or Antigravity chat session
    - Single-instance lock (never spawns duplicate bridge processes)
    - Automatic restart after crash/network drop (3-second backoff)
    - Automatic log rotation (caps log at 5 MB)
    - Full Unicode support for non-ASCII installation paths

.PARAMETER StartNow
  Also starts (or restarts) the independent background bridge immediately and
  verifies local health on port 38472.
#>
param(
    [switch]$StartNow,
    [int]$Port = 38472
)

$ErrorActionPreference = "Stop"
$BridgeDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$NodeCmd = (Get-Command node -ErrorAction Stop).Source
$LogDir = Join-Path $BridgeDir ".data"
New-Item -ItemType Directory -Force -Path $LogDir | Out-Null

$RunnerScript = Join-Path $LogDir "run-autostart.ps1"
$LogFile = Join-Path $LogDir "bridge-autostart.log"
$OldLogFile = Join-Path $LogDir "bridge-autostart.old.log"
$PidFile = Join-Path $LogDir "autostart-supervisor.pid"
$StartupDir = [Environment]::GetFolderPath("Startup")
$VbsLauncher = Join-Path $StartupDir "AntigravityRemoteBridge.vbs"

$RunnerBody = @"
`$ErrorActionPreference = 'Continue'
`$BridgeDir = '$($BridgeDir.Replace("'", "''"))'
`$NodeCmd = '$($NodeCmd.Replace("'", "''"))'
`$LogFile = '$($LogFile.Replace("'", "''"))'
`$OldLogFile = '$($OldLogFile.Replace("'", "''"))'
`$PidFile = '$($PidFile.Replace("'", "''"))'
`$Port = $Port

# Single-instance mutex so repeated triggers never launch duplicate supervisors
`$createdNew = `$false
`$mutex = New-Object System.Threading.Mutex(`$true, 'Local\AntigravityRemoteBridgeSupervisor', [ref]`$createdNew)
if (-not `$createdNew) {
    exit 0
}

try {
    Set-Content -Path `$PidFile -Value `$PID -Encoding ASCII -Force
    `$agyBin = Join-Path `$env:LOCALAPPDATA 'agy\bin'
    if ((Test-Path `$agyBin) -and (`$env:PATH -notlike "*`$agyBin*")) {
        `$env:PATH = "`$agyBin;`$env:PATH"
    }
    `$env:BRIDGE_PORT = "`$Port"
    Set-Location `$BridgeDir

    while (`$true) {
        if ((Test-Path `$LogFile) -and ((Get-Item `$LogFile).Length -gt 5MB)) {
            Move-Item -Path `$LogFile -Destination `$OldLogFile -Force -ErrorAction SilentlyContinue
        }
        `$errLogFile = Join-Path (Split-Path -Parent `$LogFile) 'bridge-autostart.err.log'
        if ((Test-Path `$errLogFile) -and ((Get-Item `$errLogFile).Length -gt 5MB)) {
            Remove-Item -Path `$errLogFile -Force -ErrorAction SilentlyContinue
        }
        Add-Content -Path `$LogFile -Value ("[`$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')] Starting Antigravity Bridge (port `$Port)...") -Encoding UTF8

        `$proc = Start-Process -FilePath `$NodeCmd -ArgumentList 'src/index.js' -WorkingDirectory `$BridgeDir -WindowStyle Hidden -PassThru -RedirectStandardOutput `$LogFile -RedirectStandardError `$errLogFile
        `$startedAt = Get-Date
        `$consecutiveFailures = 0

        while (-not `$proc.HasExited) {
            Start-Sleep -Seconds 20
            if (`$proc.HasExited) { break }
            if (((Get-Date) - `$startedAt).TotalSeconds -lt 15) { continue }
            try {
                `$health = Invoke-RestMethod -Uri "http://127.0.0.1:`$Port/api/health" -TimeoutSec 3 -ErrorAction Stop
                if (`$health.ok -eq `$true) {
                    `$consecutiveFailures = 0
                } else {
                    `$consecutiveFailures += 1
                }
            } catch {
                `$consecutiveFailures += 1
            }

            if (`$consecutiveFailures -ge 3) {
                Add-Content -Path `$LogFile -Value ("[`$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')] Health watchdog failed 3 times; restarting frozen bridge process...") -Encoding UTF8
                Stop-Process -Id `$proc.Id -Force -ErrorAction SilentlyContinue
                break
            }
        }

        `$code = if (`$proc.HasExited) { `$proc.ExitCode } else { -1 }
        Add-Content -Path `$LogFile -Value ("[`$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')] Bridge exited with code `$code. Restarting in 3s...") -Encoding UTF8
        Start-Sleep -Seconds 3
    }
} finally {
    Remove-Item -Path `$PidFile -Force -ErrorAction SilentlyContinue
    `$mutex.ReleaseMutex() | Out-Null
    `$mutex.Dispose()
}
"@
Set-Content -Path $RunnerScript -Value $RunnerBody -Encoding UTF8

# Use Unicode (UTF-16LE) so wscript.exe handles Chinese / non-ASCII paths reliably
$VbsBody = @"
Set WshShell = CreateObject("WScript.Shell")
WshShell.Run "powershell.exe -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File ""$RunnerScript""", 0, False
"@
Set-Content -Path $VbsLauncher -Value $VbsBody -Encoding Unicode

# Try registering a Windows Scheduled Task when running elevated; fall back cleanly to
# per-user Startup folder + WMI detached process spawn (zero admin needed).
$TaskName = "AntigravityRemoteBridge"
$TaskRegistered = $false
try {
    $Action = New-ScheduledTaskAction -Execute "wscript.exe" -Argument "`"$VbsLauncher`""
    $Trigger = New-ScheduledTaskTrigger -AtLogOn -User $env:USERNAME
    $Settings = New-ScheduledTaskSettingsSet `
        -AllowStartIfOnBatteries `
        -DontStopIfGoingOnBatteries `
        -ExecutionTimeLimit ([TimeSpan]::Zero) `
        -RestartCount 999 `
        -RestartInterval (New-TimeSpan -Minutes 1) `
        -MultipleInstances IgnoreNew
    Register-ScheduledTask -TaskName $TaskName -Action $Action -Trigger $Trigger -Settings $Settings -Force -ErrorAction Stop | Out-Null
    $TaskRegistered = $true
} catch {
    $TaskRegistered = $false
}

Write-Host "[OK] Registered independent Windows logon autostart service (no admin needed):" -ForegroundColor Green
Write-Host "     Startup launcher  : $VbsLauncher"
if ($TaskRegistered) {
    Write-Host "     Scheduled task    : $TaskName (detached system host)"
}
Write-Host "     Working directory : $BridgeDir"
Write-Host "     Log file          : $LogFile"

if ($StartNow) {
    # Stop any existing supervisor or bridge process on the target port cleanly
    if ($TaskRegistered) {
        Stop-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
    }
    if (Test-Path $PidFile) {
        $oldSupPid = (Get-Content -Path $PidFile -ErrorAction SilentlyContinue | Select-Object -First 1)
        if ($oldSupPid -and ($oldSupPid -match '^\d+$')) {
            Stop-Process -Id ([int]$oldSupPid) -Force -ErrorAction SilentlyContinue
        }
    }
    $existingConns = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
    foreach ($c in $existingConns) {
        if ($c.OwningProcess -gt 0) {
            Stop-Process -Id $c.OwningProcess -Force -ErrorAction SilentlyContinue
        }
    }
    Start-Sleep -Milliseconds 600

    if ($TaskRegistered) {
        Start-ScheduledTask -TaskName $TaskName
    } else {
        # Spawn via Win32_Process.Create so the supervisor is hosted by WMI and
        # completely detached from any calling terminal or IDE job object.
        $wmiCmd = "wscript.exe `"$VbsLauncher`""
        $spawned = $false
        try {
            $res = Invoke-CimMethod -ClassName Win32_Process -MethodName Create -Arguments @{ CommandLine = $wmiCmd } -ErrorAction Stop
            if ($res.ReturnValue -eq 0) {
                $spawned = $true
            }
        } catch {
            $spawned = $false
        }
        if (-not $spawned) {
            Start-Process -FilePath "wscript.exe" -ArgumentList "`"$VbsLauncher`"" -WindowStyle Hidden
        }
    }

    $healthy = $false
    for ($i = 0; $i -lt 16; $i++) {
        Start-Sleep -Milliseconds 500
        try {
            $resp = Invoke-RestMethod -Uri "http://127.0.0.1:$Port/api/health" -TimeoutSec 2 -ErrorAction Stop
            if ($resp.ok -eq $true) {
                $healthy = $true
                break
            }
        } catch {
            # still starting
        }
    }

    if ($healthy) {
        Write-Host "[OK] Independent Antigravity Bridge is running and healthy on port $Port." -ForegroundColor Green
    } else {
        Write-Host "[WARN] Launched background supervisor, but health check did not respond within 8s. Check: $LogFile" -ForegroundColor Yellow
    }
} else {
    Write-Host "     Tip: run '.\install-autostart.ps1 -StartNow' to start it immediately."
}
