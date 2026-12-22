[CmdletBinding()]
param(
    [switch]$NoBrowser,
    [string]$EnvironmentFile,
    [string]$ProjectName = 'healthbridge-two-service',
    [switch]$NoBuild,
    [switch]$Legacy
)

$ErrorActionPreference = 'Stop'
if (!$Legacy) {
    if (!$EnvironmentFile) { throw 'Supply -EnvironmentFile for your existing split project, or generate a fresh preview environment as described in README.md.' }
    & (Join-Path $PSScriptRoot 'start-two-service.ps1') -EnvironmentFile $EnvironmentFile -ProjectName $ProjectName -NoBuild:$NoBuild -OpenBrowser:(!$NoBrowser)
    return
}
if ($EnvironmentFile -or $NoBuild -or $PSBoundParameters.ContainsKey('ProjectName')) {
    throw 'Split-project options cannot be used with -Legacy.'
}
$root = Split-Path -Parent $PSScriptRoot
$frontend = Join-Path $root 'frontend'
$runtime = Join-Path $root '.dev-runtime'
$stateFile = Join-Path $runtime 'state.json'

function Save-State {
    $pending = "$stateFile.tmp"
    $state | ConvertTo-Json | Set-Content -LiteralPath $pending -Encoding UTF8
    Move-Item -LiteralPath $pending -Destination $stateFile -Force
}

function Get-OwnedProcess($record) {
    if ($record) {
        $process = Get-Process -Id $record.Id -ErrorAction SilentlyContinue
        if ($process -and "$($process.StartTime.ToUniversalTime().Ticks)" -eq $record.StartTicks) {
            return $process
        }
    }
}

function Start-DevProcess($name, $executable, $arguments, $directory) {
    $process = Start-Process -FilePath $executable -ArgumentList $arguments -WorkingDirectory $directory `
        -RedirectStandardOutput (Join-Path $runtime "$name.log") `
        -RedirectStandardError (Join-Path $runtime "$name-error.log") -WindowStyle Hidden -PassThru
    $state | Add-Member -NotePropertyName $name -NotePropertyValue @{
        Id = $process.Id
        StartTicks = "$($process.StartTime.ToUniversalTime().Ticks)"
    } -Force
    Save-State
    return $process
}

function Test-Port($address, $port) {
    $client = [Net.Sockets.TcpClient]::new()
    try {
        return $client.ConnectAsync($address, $port).Wait(1000) -and $client.Connected
    } catch {
        return $false
    } finally {
        $client.Dispose()
    }
}

function Wait-Health($url, $process, $name) {
    $deadline = [DateTime]::UtcNow.AddSeconds(90)
    do {
        if ($process.HasExited) { break }
        try {
            if ((Invoke-RestMethod -Uri $url -TimeoutSec 3).status -eq 'UP' -and !$process.HasExited) { return }
        } catch {
            Write-Verbose $_.Exception.Message
        }
        Start-Sleep -Seconds 1
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "$name did not become healthy at $url. See $runtime\$name.log and $runtime\$name-error.log."
}

function Get-Setting($name, $default) {
    $value = [Environment]::GetEnvironmentVariable($name)
    if ($value) { return $value }
    if ($settings[$name]) { return $settings[$name] }
    return $default
}

function Invoke-Checked($command, [string[]]$arguments) {
    & $command @arguments
    if ($LASTEXITCODE -ne 0) { throw "$command failed with exit code $LASTEXITCODE." }
}

function Add-LocalSetting($name, $value) {
    if (!(Get-Setting $name '')) {
        Add-Content -LiteralPath (Join-Path $root '.env') -Value "$name=$value"
        $settings[$name] = $value
    }
}

$null = New-Item -Path $runtime -ItemType Directory -Force
$lock = [IO.File]::Open((Join-Path $runtime 'lock'), 'OpenOrCreate', 'ReadWrite', 'None')
Push-Location -LiteralPath $root
try {
    $state = [pscustomobject]@{ backend = $null; frontend = $null; postgres = $null; minio = $null; redis = $null; rabbitmq = $null }
    if (Test-Path -LiteralPath $stateFile) { $state = Get-Content -LiteralPath $stateFile -Raw | ConvertFrom-Json }

    $java = if ($env:JAVA_HOME) { (Get-Item -LiteralPath (Join-Path $env:JAVA_HOME 'bin\java.exe')).FullName }
        else { (Get-Command java.exe).Source }
    $javaVersion = & $java --version
    if ($LASTEXITCODE -ne 0 -or $javaVersion[0] -notmatch '^(?:openjdk|java) (\d+)' -or [int]$Matches[1] -lt 21) {
        throw 'Install a Java 21 JDK or set JAVA_HOME to its location.'
    }
    $node = (Get-Command node.exe).Source
    $npm = (Get-Command npm.cmd).Source
    $nodeVersion = [version]((& $node --version).TrimStart('v'))
    if ($nodeVersion -lt [version]'22.18.0' -or $nodeVersion.Major -eq 23) {
        throw 'Use Node.js 22.18+ from the 22 LTS line or Node.js 24 or newer.'
    }

    $settings = @{}
    if (Test-Path -LiteralPath '.env') {
        Get-Content -LiteralPath '.env' | ForEach-Object {
            if ($_ -match '^\s*([A-Za-z_][A-Za-z0-9_]*)=(.*)$') { $settings[$Matches[1]] = $Matches[2].Trim() }
        }
    }
    $dbHost = Get-Setting POSTGRES_HOST '127.0.0.1'
    $dbPort = [int](Get-Setting POSTGRES_PORT '5432')
    $apiPort = [int](Get-Setting SERVER_PORT '8080')
    $api = "http://127.0.0.1:$apiPort"
    $web = 'http://127.0.0.1:5173'
    $backend = Get-OwnedProcess $state.backend
    $vite = Get-OwnedProcess $state.frontend

    if (!$backend -and (Test-Port '127.0.0.1' $apiPort)) { throw "Backend port $apiPort is already in use." }
    if (!$vite -and (Test-Port '127.0.0.1' 5173)) { throw 'Frontend port 5173 is already in use.' }

    if ($dbHost -in @('127.0.0.1', 'localhost') -and !(Test-Port $dbHost $dbPort)) {
        $docker = (Get-Command docker.exe).Source
        Invoke-Checked $docker @('compose', 'version')
        Invoke-Checked $docker @('info', '--format', '{{.ServerVersion}}')
        if (!(Test-Path -LiteralPath '.env') -and !$env:POSTGRES_PASSWORD) {
            $password = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')
            (Get-Content -LiteralPath '.env.example') -replace '^POSTGRES_PASSWORD=.*$', "POSTGRES_PASSWORD=$password" |
                Set-Content -LiteralPath '.env' -Encoding ASCII
        }
        Invoke-Checked $docker @('compose', 'config', '--quiet')
        $startedBefore = @(Invoke-Checked $docker @('compose', 'ps', '-q', 'postgres'))
        try {
            Invoke-Checked $docker @('compose', 'up', '-d', '--no-recreate', '--wait', '--wait-timeout', '90', 'postgres')
        } finally {
            $container = Invoke-Checked $docker @('compose', 'ps', '-q', 'postgres')
            if ($container -and !$startedBefore) {
                $startedAt = Invoke-Checked $docker @('inspect', '--format', '{{.State.StartedAt}}', $container)
                $state.postgres = @{ Id = $container; StartedAt = $startedAt }
                Save-State
            }
        }
    }
    $deadline = [DateTime]::UtcNow.AddSeconds(30)
    while (!(Test-Port $dbHost $dbPort)) {
        if ([DateTime]::UtcNow -ge $deadline) { throw "PostgreSQL is unreachable at ${dbHost}:$dbPort." }
        Start-Sleep -Seconds 1
    }

    $minioPort = [int](Get-Setting MINIO_PORT '9000')
    $minioConsole = [int](Get-Setting MINIO_CONSOLE_PORT '9001')
    $localMinio = "http://127.0.0.1:$minioPort"
    $minio = (Get-Setting MINIO_ENDPOINT $localMinio).TrimEnd('/')
    if ($minio -eq $localMinio -or $minio -eq "http://localhost:$minioPort") {
        Add-LocalSetting MINIO_ENDPOINT $minio
        Add-LocalSetting MINIO_ROOT_USER ("hbroot" + [guid]::NewGuid().ToString('N').Substring(0,12))
        Add-LocalSetting MINIO_ROOT_PASSWORD ([guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N'))
        Add-LocalSetting MINIO_ACCESS_KEY ("hbmedical" + [guid]::NewGuid().ToString('N').Substring(0,12))
        Add-LocalSetting MINIO_SECRET_KEY ([guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N'))
        $docker = (Get-Command docker.exe).Source
        $existing = @(Invoke-Checked $docker @('compose','--profile','medical','ps','-q','minio'))
        & $docker image inspect healthbridge-storage:2026-12-16 *> $null
        if ($LASTEXITCODE -ne 0) { Invoke-Checked $docker @('compose','--profile','medical','build','minio') }
        if (!(Test-Port '127.0.0.1' $minioPort)) {
            Invoke-Checked $docker @('compose','--profile','medical','up','-d','--no-recreate','--wait','--wait-timeout','100','minio')
            $container = Invoke-Checked $docker @('compose','--profile','medical','ps','-q','minio')
            if ($container -and !$existing) {
                $startedAt = Invoke-Checked $docker @('inspect','--format','{{.State.StartedAt}}',$container)
                $state | Add-Member -NotePropertyName minio -NotePropertyValue @{ Id=$container; StartedAt=$startedAt } -Force
                Save-State
            }
            $existing = @($container)
        }
        if ($existing) { Invoke-Checked $docker @('compose','--profile','medical','run','--rm','--no-deps','minio-init') }
    }
    $null = Invoke-WebRequest -Uri "$minio/minio/health/ready" -UseBasicParsing -TimeoutSec 10

    $stage7 = (Get-Setting HEALTHBRIDGE_STAGE7_ENABLED 'true') -eq 'true'
    $redisHost = Get-Setting REDIS_HOST '127.0.0.1'
    $redisPort = [int](Get-Setting REDIS_PORT '6379')
    $rabbitHost = Get-Setting RABBITMQ_HOST '127.0.0.1'
    $rabbitPort = [int](Get-Setting RABBITMQ_PORT '5672')
    if ($stage7) {
        Add-LocalSetting HEALTHBRIDGE_STAGE7_ENABLED 'true'
        foreach ($service in @(@{Name='redis'; Address=$redisHost; Port=$redisPort}, @{Name='rabbitmq'; Address=$rabbitHost; Port=$rabbitPort})) {
            $name = $service.Name
            if ($service.Address -in @('127.0.0.1','localhost')) {
                if ($name -eq 'redis') {
                    Add-LocalSetting REDIS_PASSWORD ([guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N'))
                } else {
                    Add-LocalSetting RABBITMQ_USERNAME 'healthbridge'
                    Add-LocalSetting RABBITMQ_PASSWORD ([guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N'))
                    Add-LocalSetting RABBITMQ_VHOST 'healthbridge'
                }
                $docker = (Get-Command docker.exe).Source
                $existing = @(Invoke-Checked $docker @('compose','--profile','reliability','ps','-q',$name))
                if (!(Test-Port $service.Address $service.Port) -or $existing) {
                    try { Invoke-Checked $docker @('compose','--profile','reliability','up','-d','--no-recreate','--wait','--wait-timeout','120',$name) }
                    finally {
                        $container = @(Invoke-Checked $docker @('compose','--profile','reliability','ps','-q',$name))
                        if ($container -and !$existing) {
                            $startedAt = Invoke-Checked $docker @('inspect','--format','{{.State.StartedAt}}',$container[0])
                            $state | Add-Member -NotePropertyName $name -NotePropertyValue @{ Id=$container[0]; StartedAt=$startedAt } -Force
                            Save-State
                        }
                    }
                }
            }
            if (!(Test-Port $service.Address $service.Port)) { throw "$name is unreachable at $($service.Address):$($service.Port)." }
        }
    }

    if (!$backend) {
        if (!(Get-Setting HEALTHBRIDGE_JWT_SECRET '')) {
            $key = New-Object byte[] 48
            $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
            try { $rng.GetBytes($key) } finally { $rng.Dispose() }
            Add-Content -LiteralPath (Join-Path $root '.env') -Value ("HEALTHBRIDGE_JWT_SECRET=" + [Convert]::ToBase64String($key))
        }
        if (!(Get-Setting HEALTHBRIDGE_SECURE_COOKIES '')) {
            Add-Content -LiteralPath (Join-Path $root '.env') -Value 'HEALTHBRIDGE_SECURE_COOKIES=false'
        }
        Invoke-Checked (Join-Path $root 'backend/mvnw.cmd') @('-f', 'backend/core-service/pom.xml', '-DskipTests', 'package')
        $jar = Join-Path $root 'backend\core-service\target\healthbridge-core-0.1.0-SNAPSHOT.jar'
        $javaArgs = @('-Duser.timezone=UTC', '-jar', ('"' + $jar + '"'), '--server.address=127.0.0.1')
        if ((Get-Setting HEALTHBRIDGE_DEV_SEED 'false') -eq 'true') { $javaArgs += '--spring.profiles.include=dev' }
        $backend = Start-DevProcess 'backend' $java $javaArgs $root
    }
    Wait-Health "$api/api/v1/health" $backend 'backend'

    if (!$vite) {
        $viteEntry = Join-Path $frontend 'node_modules\vite\bin\vite.js'
        if (!(Test-Path -LiteralPath $viteEntry)) {
            Push-Location -LiteralPath $frontend
            try { Invoke-Checked $npm @('ci') } finally { Pop-Location }
        }
        $previousTarget = $env:HEALTHBRIDGE_API_TARGET
        try {
            $env:HEALTHBRIDGE_API_TARGET = $api
            $vite = Start-DevProcess 'frontend' $node @(('"' + $viteEntry + '"'), '--host', '127.0.0.1', '--port', '5173', '--strictPort') $frontend
        } finally {
            $env:HEALTHBRIDGE_API_TARGET = $previousTarget
        }
    }
    Wait-Health "$web/api/v1/health" $vite 'frontend'
    $null = Invoke-WebRequest -Uri $web -UseBasicParsing -TimeoutSec 10

    Write-Host "Frontend  $web"
    Write-Host "Backend   $api"
    Write-Host "Health    $api/api/v1/health"
    Write-Host "Swagger   $api/swagger-ui/index.html"
    Write-Host "MinIO     $minio"
    if ($stage7) {
        Write-Host "Redis     $($redisHost):$redisPort"
        Write-Host "RabbitMQ  $($rabbitHost):$rabbitPort"
        if ($rabbitHost -in @('127.0.0.1','localhost')) {
            Write-Host "Rabbit UI http://127.0.0.1:$(Get-Setting RABBITMQ_MANAGEMENT_PORT '15672')"
        }
        Write-Host "System    $web/admin/system"
    }
    if ($minio -eq $localMinio -or $minio -eq "http://localhost:$minioPort") {
        Write-Host "Console   http://127.0.0.1:$minioConsole"
    }
    if (!$NoBrowser) {
        try { Start-Process $web } catch { Write-Warning "Could not open the default browser. Open $web directly." }
    }
} finally {
    Pop-Location
    $lock.Dispose()
}
