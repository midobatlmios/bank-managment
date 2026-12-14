# Stops what scripts\start-bank.ps1 started, and nothing else (task 6.12, DESIGN section 17).
# The start script writes each thing it started in .run\pids.txt. MySQL and RabbitMQ are shut down
# cleanly (no killed database), and only if the start script started them.
#
# Usage:  .\scripts\stop-bank.ps1 [-NoPause]

param([switch]$NoPause)

$repo = Split-Path -Parent $PSScriptRoot
$pidFile = Join-Path $repo '.run\pids.txt'
$mysqlBin = 'C:\Program Files\MySQL\MySQL Server 8.4\bin'
$rabbitSbin = 'C:\Users\PC\tools\rabbitmq_server-4.4.1\sbin'
$erlangHome = 'C:\Users\PC\tools\erlang-28.5.0.9'

function Finish {
    if (-not $NoPause) { Read-Host 'Press Enter to close' | Out-Null }
    exit 0
}

if (-not (Test-Path $pidFile)) {
    Write-Host 'Nothing to stop: the start script has not started anything (no .run\pids.txt).'
    Finish
}

$entries = Get-Content $pidFile | Where-Object { $_ -match '=' } | ForEach-Object {
    $name, $value = $_ -split '=', 2
    [pscustomobject]@{ Name = $name; Value = $value }
}

# The frontend first (no new clicks), with every process under it: taskkill /T stops the whole
# tree, so nothing Vite started is left holding port 5173.
foreach ($e in $entries | Where-Object Name -eq 'frontend') {
    $proc = Get-Process -Id ([int]$e.Value) -ErrorAction SilentlyContinue
    # Check it's still node: Windows reuses PIDs.
    if ($proc -and $proc.ProcessName -eq 'node') {
        & taskkill.exe /PID $proc.Id /T /F *> $null
        Write-Host "Stopped frontend (pid $($proc.Id))"
    }
}

# Services next (the gateway first: no new requests), then Zipkin and GreenMail, RabbitMQ, MySQL last.
$order = 'gateway', 'auth-service', 'ledger-service', 'fraud-service', 'notification-service', 'zipkin', 'greenmail'
foreach ($name in $order) {
    foreach ($e in $entries | Where-Object Name -eq $name) {
        $proc = Get-Process -Id ([int]$e.Value) -ErrorAction SilentlyContinue
        # Check it's still a java process: Windows reuses PIDs.
        if ($proc -and $proc.ProcessName -eq 'java') {
            Stop-Process -Id $proc.Id -Confirm:$false
            Write-Host "Stopped $name (pid $($proc.Id))"
        }
    }
}

if ($entries | Where-Object Name -eq 'rabbitmq') {
    Write-Host 'Stopping RabbitMQ...'
    & "$rabbitSbin\rabbitmqctl.bat" -n rabbit@localhost stop *> $null
    # Erlang's port mapper (epmd) outlives the broker. -kill refuses while any Erlang node still runs.
    $epmd = Get-ChildItem "$erlangHome\erts-*\bin\epmd.exe" -ErrorAction SilentlyContinue | Select-Object -First 1
    # rabbitmqctl returns before the node has fully gone, so try for up to 15 s.
    if ($epmd) {
        for ($i = 0; $i -lt 30 -and (Get-Process epmd -ErrorAction SilentlyContinue); $i++) {
            & $epmd.FullName -kill *> $null
            Start-Sleep -Milliseconds 500
        }
    }
    Write-Host 'Stopped RabbitMQ'
}

foreach ($e in $entries | Where-Object Name -eq 'mysql') {
    if (Get-Process -Id ([int]$e.Value) -ErrorAction SilentlyContinue) {
        Write-Host 'Stopping MySQL...'
        & "$mysqlBin\mysqladmin.exe" -uroot --host=127.0.0.1 shutdown
        Write-Host 'Stopped MySQL'
    }
}

Remove-Item $pidFile
Write-Host 'The bank is stopped.' -ForegroundColor Green
Finish
