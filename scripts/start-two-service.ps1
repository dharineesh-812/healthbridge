[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$EnvironmentFile,
    [string]$ProjectName = 'healthbridge-two-service',
    [switch]$NoBuild,
    [switch]$OpenBrowser
)
$ErrorActionPreference = 'Stop'
if ($ProjectName -eq 'healthbridge') { throw 'Use a separate project for the two-service rehearsal.' }
$config = (Resolve-Path -LiteralPath $EnvironmentFile).Path
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    $null = Get-Command docker.exe -ErrorAction Stop
    & docker compose version
    if ($LASTEXITCODE -ne 0) { throw 'Docker Compose v2 is required.' }
    & docker info --format '{{.ServerVersion}}'
    if ($LASTEXITCODE -ne 0) { throw 'Start Docker Desktop with Linux containers enabled.' }
    $minimumFree = 5GB
    if (!$NoBuild) { $minimumFree = 10GB }
    $drives = @((Get-Item .).PSDrive.Name, (Get-Item $env:LOCALAPPDATA).PSDrive.Name) | Select-Object -Unique
    foreach ($drive in $drives) {
        $free = (Get-PSDrive -Name $drive).Free
        Write-Host ('{0}: has {1:N1} GiB free.' -f $drive, ($free / 1GB))
        if ($free -lt $minimumFree) { throw "Insufficient free space on ${drive}: for this startup. Retain all project data and free space manually." }
    }
    $composeArgs = @('-p', $ProjectName, '--env-file', $config, '-f', 'docker-compose.yml', '-f', 'compose.two-service.yaml', '--profile', 'identity', '--profile', 'reliability', '--profile', 'medical', '--profile', 'two-service')
    & docker compose @composeArgs config --quiet
    if ($LASTEXITCODE -ne 0) { throw 'Compose configuration is invalid.' }
    if (!$NoBuild) {
        & docker compose @composeArgs build oauth-service core-service frontend minio mysql postgres redis rabbitmq
        if ($LASTEXITCODE -ne 0) { throw 'Two-service image build failed.' }
    }
    Write-Host 'Starting infrastructure and waiting for database, broker, cache and storage readiness.'
    & docker compose @composeArgs up --no-build --detach --wait --wait-timeout 240 mysql postgres rabbitmq redis minio
    if ($LASTEXITCODE -ne 0) { throw 'Infrastructure startup failed. Inspect Compose logs.' }
    foreach ($service in @('oauth-service', 'core-service', 'frontend')) {
        Write-Host "Starting $service and waiting for dependencies and readiness."
        & docker compose @composeArgs up --no-build --detach --wait --wait-timeout 240 $service
        if ($LASTEXITCODE -ne 0) { throw "$service startup failed. Inspect Compose logs." }
    }
    & docker compose @composeArgs ps
    if ($LASTEXITCODE -ne 0) { throw 'Could not inspect the running project.' }
    foreach ($endpoint in @(@{Service='frontend'; Port=8080; Path=''}, @{Service='oauth-service'; Port=8081; Path='/actuator/health/readiness'}, @{Service='core-service'; Port=8082; Path='/api/v1/health/readiness'})) {
        $address = & docker compose @composeArgs port $endpoint.Service $endpoint.Port
        if ($LASTEXITCODE -ne 0) { throw "Could not determine the $($endpoint.Service) address." }
        $url = "http://$address$($endpoint.Path)"
        Write-Host "$($endpoint.Service): $url"
        if ($OpenBrowser -and $endpoint.Service -eq 'frontend') { Start-Process $url }
    }
} finally { Pop-Location }
