[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$EnvironmentFile,
    [string]$ProjectName = 'healthbridge-two-service',
    [switch]$NoBuild
)
$ErrorActionPreference = 'Stop'
if ($ProjectName -eq 'healthbridge') { throw 'Use a separate project for the two-service rehearsal.' }
$config = (Resolve-Path -LiteralPath $EnvironmentFile).Path
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    $composeArgs = @('-p', $ProjectName, '--env-file', $config, '-f', 'docker-compose.yml', '-f', 'compose.two-service.yaml', '--profile', 'identity', '--profile', 'reliability', '--profile', 'medical', '--profile', 'two-service')
    & docker compose @composeArgs config --quiet
    if ($LASTEXITCODE -ne 0) { throw 'Compose configuration is invalid.' }
    if (!$NoBuild) {
        & docker compose @composeArgs build oauth-service core-service frontend minio mysql postgres redis rabbitmq
        if ($LASTEXITCODE -ne 0) { throw 'Two-service image build failed.' }
    }
    & docker compose @composeArgs up --no-build --detach --wait --wait-timeout 240
    if ($LASTEXITCODE -ne 0) { throw 'Two-service startup failed. Inspect Compose logs.' }
    & docker compose @composeArgs ps
} finally { Pop-Location }
