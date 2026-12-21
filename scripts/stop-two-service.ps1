[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$EnvironmentFile,
    [string]$ProjectName = 'healthbridge-two-service'
)
$ErrorActionPreference = 'Stop'
if ($ProjectName -eq 'healthbridge') { throw 'Use the separate two-service project name.' }
$config = (Resolve-Path -LiteralPath $EnvironmentFile).Path
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    & docker compose -p $ProjectName --env-file $config -f docker-compose.yml -f compose.two-service.yaml --profile identity --profile reliability --profile medical --profile two-service stop
    if ($LASTEXITCODE -ne 0) { throw 'Two-service shutdown failed.' }
} finally { Pop-Location }
