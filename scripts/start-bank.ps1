# Starts the whole bank on this machine (task 6.12, DESIGN section 17).
#
#   MySQL                         started if its port is closed, and waited for (the services need it)
#   RabbitMQ, Zipkin              started if their port is closed, NOT waited for: the services start
#                                 without them and connect when they are ready (TopologyInitializer)
#   GreenMail                     local mail catcher (SMTP 1025, web 8025), if installed; not waited
#                                 for: emails wait in the database and are retried
#   jars                          rebuilt only if the code changed since this script last built them
#   5 services                    started in parallel from copies in .run\jars, then waited for
#   frontend                      Vite on 5173 (npm install first only when needed), started while
#                                 the services boot
#   browser                       opened on the login page once Vite and the gateway answer
#   RabbitMQ                      waited for at the end (login doesn't need it)
#
# Usage:  .\scripts\start-bank.ps1 [-Build] [-Demo] [-NoPause] [-NoBrowser]
#   -Build      rebuild the jars even if they look up to date
#   -Demo       start auth and ledger with the "demo" profile too (1,000 demo customers)
#   -NoPause    don't wait for Enter at the end (the desktop shortcut waits, so you can read it)
#   -NoBrowser  don't open the browser (for timing runs)
#
# Passwords come from your User environment variables, never from this file.
# Stop everything it started with .\scripts\stop-bank.ps1.

param([switch]$Build, [switch]$Demo, [switch]$NoPause, [switch]$NoBrowser)

$ErrorActionPreference = 'Stop'
$clock = [Diagnostics.Stopwatch]::StartNew()
$waitForRabbit = $false

$repo = Split-Path -Parent $PSScriptRoot
$run = Join-Path $repo '.run'
$jars = Join-Path $run 'jars'
$logs = Join-Path $run 'logs'
$frontend = Join-Path $repo 'frontend'
$pidFile = Join-Path $run 'pids.txt'

$mysqlBin = 'C:\Program Files\MySQL\MySQL Server 8.4\bin'
$mysqlData = 'C:/Users/PC/mysql84-data'
$rabbitSbin = 'C:\Users\PC\tools\rabbitmq_server-4.4.1\sbin'
$zipkinJar = 'C:\Users\PC\tools\zipkin\zipkin-server-3.6.1-exec.jar'
$greenmailJar = 'C:\Users\PC\tools\greenmail\greenmail-standalone-2.1.17.jar'

# name, port, folder. They need MySQL and RabbitMQ to start, not each other.
$services = @(
    @{ Name = 'auth-service';         Port = 8081 },
    @{ Name = 'ledger-service';       Port = 8082 },
    @{ Name = 'fraud-service';        Port = 8083 },
    @{ Name = 'notification-service'; Port = 8084 },
    @{ Name = 'gateway';              Port = 8080 }
)

function Say($text) { Write-Host ("[{0,5:N1} s] {1}" -f $clock.Elapsed.TotalSeconds, $text) }
function Fail($text) { Write-Host "ERROR: $text" -ForegroundColor Red; Finish 1 }
function Finish($code) {
    if (-not $NoPause) { Read-Host 'Press Enter to close' | Out-Null }
    exit $code
}

function Test-Port([int]$port) {
    $client = New-Object Net.Sockets.TcpClient
    try { return $client.ConnectAsync('127.0.0.1', $port).Wait(300) -and $client.Connected }
    catch { return $false }
    finally { $client.Dispose() }
}

function Wait-Port([int]$port, [string]$what, [int]$seconds) {
    $deadline = (Get-Date).AddSeconds($seconds)
    while (-not (Test-Port $port)) {
        if ((Get-Date) -gt $deadline) { Fail "$what did not open port $port within $seconds s" }
        Start-Sleep -Milliseconds 300
    }
}

function Remember($name, $value) { "$name=$value" | Add-Content -Path $pidFile -Encoding ascii }

New-Item -ItemType Directory -Force $jars, $logs | Out-Null

# The services read their passwords and keys from environment variables. Take them from the User
# scope, in case this window was opened before a variable was set. Never Path: replacing it drops the
# machine Path, and java disappears.
$userEnv = [Environment]::GetEnvironmentVariables('User')
foreach ($key in $userEnv.Keys) {
    if ($key -ne 'Path') { [Environment]::SetEnvironmentVariable($key, $userEnv[$key], 'Process') }
}
$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\java.exe' } else { 'java' }

# --- 1. MySQL 8.4 ------------------------------------------------------------------------------
if (Test-Port 3306) {
    # XAMPP's MariaDB uses the same port: the services would fail with "Access denied".
    $version = & "$mysqlBin\mysql.exe" -uroot --host=127.0.0.1 -N -e 'SELECT @@version' 2>$null
    if ($version -notlike '8.4*') { Fail "port 3306 is taken by '$version', not MySQL 8.4 (XAMPP's MariaDB?). Stop it first." }
    Say "MySQL $version already running"
} else {
    Say 'Starting MySQL 8.4...'
    $mysqld = Start-Process "$mysqlBin\mysqld.exe" -WindowStyle Hidden -PassThru -ArgumentList @(
        "--datadir=$mysqlData", '--port=3306', '--bind-address=127.0.0.1')
    Remember 'mysql' $mysqld.Id
    Wait-Port 3306 'MySQL' 60
    Say 'MySQL up'
}

# --- 2. RabbitMQ -------------------------------------------------------------------------------
if (Test-Port 5672) {
    Say 'RabbitMQ already running'
} else {
    # Its config is in your %APPDATA%\RabbitMQ (node rabbit@localhost, 127.0.0.1 only).
    Say 'Starting RabbitMQ...'
    Start-Process "$rabbitSbin\rabbitmq-server.bat" -WindowStyle Hidden | Out-Null
    Remember 'rabbitmq' 'started'
    # Not waited for here: it takes ~20 s, and the services can start meanwhile (task 6.12). Events
    # wait in each service's outbox table, and the queues are declared again on the first connection.
    $waitForRabbit = $true
}

# --- 3. Zipkin (traces; the bank works without it) ---------------------------------------------
if (Test-Port 9411) {
    Say 'Zipkin already running'
} elseif (Test-Path $zipkinJar) {
    $zipkin = Start-Process $java -WindowStyle Hidden -PassThru `
        -RedirectStandardOutput "$logs\zipkin.log" -RedirectStandardError "$logs\zipkin.err" -ArgumentList @(
        '-jar', "`"$zipkinJar`"", '--armeria.ports[0].port=9411', '--armeria.ports[0].ip=127.0.0.1',
        '--armeria.ports[0].protocols=http')
    Remember 'zipkin' $zipkin.Id
    Say 'Zipkin starting (not waited for)'
} else {
    Say "Zipkin not found at $zipkinJar, skipped"
}

# --- 3b. GreenMail (catches the bank's emails; the services use it when SMTP_HOST=127.0.0.1) ----
if (Test-Port 1025) {
    Say 'Mail catcher already running on port 1025'
} elseif (Test-Path $greenmailJar) {
    # A Java program, run by the signed java.exe like Zipkin: Windows Smart App Control blocked
    # Mailpit's unsigned .exe (2026-12-12). 127.0.0.1 only. auth.disabled: any login is accepted,
    # because the services still send the Mailtrap username and password. starttlsenabled=false:
    # GreenMail would offer encryption with a certificate the services don't trust, and they'd fail
    # with "Could not convert socket to TLS"; nothing leaves this PC, so plain SMTP is fine. Its API
    # defaults to port 8080, the gateway's: moved to 8025. Emails are kept in memory only.
    try {
        $greenmail = Start-Process $java -WindowStyle Hidden -PassThru `
            -RedirectStandardOutput "$logs\greenmail.log" -RedirectStandardError "$logs\greenmail.err" -ArgumentList @(
            '-Dgreenmail.smtp.hostname=127.0.0.1', '-Dgreenmail.smtp.port=1025', '-Dgreenmail.auth.disabled',
            '-Dgreenmail.setup.starttlsenabled=false',
            '-Dgreenmail.api.hostname=127.0.0.1', '-Dgreenmail.api.port=8025', '-jar', "`"$greenmailJar`"")
        Remember 'greenmail' $greenmail.Id
        Say 'GreenMail starting (not waited for)'
    } catch {
        Write-Host "WARNING: GreenMail could not start ($($_.Exception.Message)). The bank starts anyway; emails wait and are retried." -ForegroundColor Yellow
    }
} else {
    Say "GreenMail not found at $greenmailJar, skipped (emails go to SMTP_HOST, Mailtrap by default)"
}

# --- 4. Jars: rebuild only if the code is newer ------------------------------------------------
$toStart = @($services | Where-Object { -not (Test-Port $_.Port) })
foreach ($s in $services | Where-Object { $toStart -notcontains $_ }) { Say "$($s.Name) already running on port $($s.Port), skipped" }

if ($toStart.Count -gt 0) {
    $built = $services | ForEach-Object { Join-Path $repo "$($_.Name)\target\$($_.Name)-0.1.0-SNAPSHOT.jar" }
    $missing = @($built | Where-Object { -not (Test-Path $_) })
    # The jars' own dates can't be used: the build is reproducible, so every jar says 1980-02-01.
    # This file's date is "when this script last built them".
    $stamp = Join-Path $run 'built.txt'
    $reason = $null
    if ($Build) { $reason = 'asked for (-Build)' }
    elseif ($missing.Count -gt 0) { $reason = "$($missing.Count) jar(s) missing" }
    elseif (-not (Test-Path $stamp)) { $reason = 'first start with this script' }
    else {
        $oldestJar = (Get-Item $stamp).LastWriteTime
        # Only what goes into the jars: each module's src\main, and the poms.
        $sources = @(Get-ChildItem -Path "$repo\*\src\main", "$repo\common\*\src\main" -Directory -ErrorAction SilentlyContinue)
        $newer = @($sources | Get-ChildItem -Recurse -File) + @(Get-ChildItem -Path "$repo\pom.xml", "$repo\*\pom.xml", "$repo\common\*\pom.xml" -File) |
            Where-Object { $_.LastWriteTime -gt $oldestJar } |
            Select-Object -First 1
        if ($newer) { $reason = "code changed ($($newer.Name))" }
    }
    if ($reason) {
        Say "Building the jars: $reason (tests skipped, about 1-2 min)..."
        Push-Location $repo
        try { & mvn -q package -DskipTests 2>&1 | Out-File "$logs\build.log" -Encoding utf8 }
        finally { Pop-Location }
        if ($LASTEXITCODE -ne 0) { Fail "the build failed, see $logs\build.log" }
        Get-Date -Format o | Out-File $stamp -Encoding ascii
        Say 'Jars built'
    } else {
        Say 'Jars up to date, no build'
    }

    # --- 5. Services, in parallel, from copies (a running service never locks target\*.jar) ----
    # Tried in task 7B.0 and dropped: class data sharing (AppCDS). It saved ~12 % (40.6 s against
    # 46.4 s, 3 runs each), under the 20 % asked for, and each new build would cost a ~2.5 min
    # training run. Numbers in DESIGN section 17.
    $profiles = 'dev'
    foreach ($s in $toStart) {
        $copy = Join-Path $jars "$($s.Name).jar"
        Copy-Item (Join-Path $repo "$($s.Name)\target\$($s.Name)-0.1.0-SNAPSHOT.jar") $copy -Force
        $p = $profiles
        if ($Demo -and ($s.Name -eq 'auth-service' -or $s.Name -eq 'ledger-service')) { $p = 'dev,demo' }
        Remove-Item "$logs\$($s.Name).log", "$logs\$($s.Name).err" -ErrorAction SilentlyContinue
        # Working folder = the repo: the demo profile writes load-tests\data\demo-customers.csv there.
        $proc = Start-Process $java -WorkingDirectory $repo -WindowStyle Hidden -PassThru `
            -RedirectStandardOutput "$logs\$($s.Name).log" -RedirectStandardError "$logs\$($s.Name).err" `
            -ArgumentList @('-jar', "`"$copy`"", "--spring.profiles.active=$p")
        $s.Process = $proc
        Remember $s.Name $proc.Id
    }
    Say "Started $($toStart.Count) service(s)"
}

# --- 6. Frontend (Vite dev server on 5173), while the services boot ------------------------------
$viteStarted = $false
if (Test-Port 5173) {
    Say 'Frontend already running on port 5173'
} elseif (-not (Get-Command node -ErrorAction SilentlyContinue)) {
    Write-Host 'WARNING: node is not on PATH, so the frontend was not started. Install Node 22 or newer.' -ForegroundColor Yellow
} else {
    # npm writes node_modules\.package-lock.json at the end of each install. If package-lock.json
    # is newer, someone changed the dependencies since: install again. Otherwise skip (it takes ~1 min).
    $installed = Join-Path $frontend 'node_modules\.package-lock.json'
    $lock = Join-Path $frontend 'package-lock.json'
    if (-not (Test-Path $installed) -or (Get-Item $lock).LastWriteTime -gt (Get-Item $installed).LastWriteTime) {
        Say 'Installing the frontend libraries (npm install, about 1 min)...'
        Push-Location $frontend
        try { & npm.cmd install --no-audit --no-fund *> "$logs\npm-install.log" }
        finally { Pop-Location }
        if ($LASTEXITCODE -ne 0) { Fail "npm install failed, see $logs\npm-install.log" }
        Say 'Frontend libraries installed'
    }
    # node runs Vite itself, not "npm run dev": npm would be a parent process that starts node
    # under it, and the pid written down would be npm's, not the server's. (stop-bank.ps1 still
    # stops the whole process tree, in case Vite starts helpers of its own.)
    Remove-Item "$logs\frontend.log", "$logs\frontend.err" -ErrorAction SilentlyContinue
    $vite = Start-Process node -WorkingDirectory $frontend -WindowStyle Hidden -PassThru `
        -RedirectStandardOutput "$logs\frontend.log" -RedirectStandardError "$logs\frontend.err" `
        -ArgumentList @('node_modules\vite\bin\vite.js')
    Remember 'frontend' $vite.Id
    $viteStarted = $true
    Say 'Frontend starting'
}

# --- 7. Wait for the services --------------------------------------------------------------------
if ($toStart.Count -gt 0) {
    $deadline = (Get-Date).AddSeconds(180)
    $waiting = [Collections.ArrayList]@($toStart)
    while ($waiting.Count -gt 0) {
        foreach ($s in @($waiting)) {
            $log = "$logs\$($s.Name).log"
            # Case-sensitive: the first log line says "started by PC in", which isn't the end of startup.
            if ((Test-Path $log) -and (Select-String -CaseSensitive -Path $log -Pattern 'Started \w+Application in' -Quiet)) {
                Say "$($s.Name) up (port $($s.Port))"
                $waiting.Remove($s)
            } elseif ($s.Process.HasExited -or ((Test-Path $log) -and (Select-String -Path $log -Pattern 'APPLICATION FAILED TO START' -Quiet))) {
                Fail "$($s.Name) failed to start, see $log"
            }
        }
        if ((Get-Date) -gt $deadline) { Fail "still waiting for: $(($waiting | ForEach-Object Name) -join ', ') after 180 s; see $logs" }
        Start-Sleep -Milliseconds 500
    }
}

# --- 8. The login page ---------------------------------------------------------------------------
# One real call through the whole chain the browser will use: Vite's proxy, the gateway, the
# ledger. /api/products is public, so it needs no login. When it answers, the login page works.
$loginUrl = 'http://localhost:5173/login'
if ($viteStarted -or (Test-Port 5173)) {
    $deadline = (Get-Date).AddSeconds(60)
    while ($true) {
        try {
            $answer = Invoke-WebRequest -UseBasicParsing -TimeoutSec 5 'http://localhost:5173/api/products'
            if ($answer.StatusCode -eq 200) { break }
        } catch { }
        if ($viteStarted -and $vite.HasExited) { Fail "the frontend stopped, see $logs\frontend.log and frontend.err" }
        if ((Get-Date) -gt $deadline) { Fail "no answer from http://localhost:5173/api/products within 60 s; see $logs\frontend.log" }
        Start-Sleep -Milliseconds 300
    }
    $readyIn = $clock.Elapsed.TotalSeconds
    Say 'Login page ready'
    if (-not $NoBrowser) { Start-Process $loginUrl }
}

if ($waitForRabbit) {
    Wait-Port 5672 'RabbitMQ' 90
    Say 'RabbitMQ up'
}

Write-Host ''
if ($readyIn) { Write-Host ("Login page ready in {0:N1} s." -f $readyIn) -ForegroundColor Green }
Write-Host ("The bank is up in {0:N0} s." -f $clock.Elapsed.TotalSeconds) -ForegroundColor Green
Write-Host "  The app (use this):  $loginUrl"
Write-Host '  Gateway (API):       http://127.0.0.1:8080'
Write-Host '  RabbitMQ console:    http://127.0.0.1:15672'
Write-Host '  Zipkin traces:       http://127.0.0.1:9411'
Write-Host '  Emails (GreenMail):  .\scripts\show-emails.ps1  (API: http://127.0.0.1:8025)'
Write-Host "  Logs:                $logs"
Write-Host '  Stop it all with "Stop Bank" (scripts\stop-bank.ps1).'
Finish 0
