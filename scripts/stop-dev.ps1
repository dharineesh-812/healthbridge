[CmdletBinding()]
param(
    [string]$EnvironmentFile,
    [string]$ProjectName = 'healthbridge-two-service',
    [switch]$Legacy
)

$ErrorActionPreference = 'Stop'
if (!$Legacy) {
    if (!$EnvironmentFile) { throw 'Supply the same -EnvironmentFile and -ProjectName used when starting the split project.' }
    & (Join-Path $PSScriptRoot 'stop-two-service.ps1') -EnvironmentFile $EnvironmentFile -ProjectName $ProjectName
    return
}
if ($EnvironmentFile -or $PSBoundParameters.ContainsKey('ProjectName')) {
    throw 'Split-project options cannot be used with -Legacy.'
}
$runtime = Join-Path (Split-Path -Parent $PSScriptRoot) '.dev-runtime'
$stateFile = Join-Path $runtime 'state.json'
if (!(Test-Path -LiteralPath $runtime)) {
    Write-Host 'No HealthBridge development services are recorded.'
    return
}

$lock = [IO.File]::Open((Join-Path $runtime 'lock'), 'OpenOrCreate', 'ReadWrite', 'None')
try {
    if (!(Test-Path -LiteralPath $stateFile)) {
        Write-Host 'No HealthBridge development services are recorded.'
        return
    }
    $state = Get-Content -LiteralPath $stateFile -Raw | ConvertFrom-Json
    foreach ($name in @('frontend', 'backend')) {
        $record = $state.$name
        if (!$record) { continue }
        $process = Get-Process -Id $record.Id -ErrorAction SilentlyContinue
        if ($process -and "$($process.StartTime.ToUniversalTime().Ticks)" -eq $record.StartTicks) {
            Stop-Process -InputObject $process
            if (!$process.WaitForExit(10000)) { throw "$name did not stop within 10 seconds." }
            Write-Host "Stopped $name."
        }
    }

    foreach ($name in @('rabbitmq','redis','minio','postgres')) {
        $container = $state.$name
        if (!$container) { continue }
        $docker = (Get-Command docker.exe).Source
        $runningId = & $docker container ls --quiet --no-trunc --filter "id=$($container.Id)"
        if ($LASTEXITCODE -ne 0) { throw "Could not check $name. Start Docker Desktop and retry." }
        if ($runningId -eq $container.Id) {
            $startedAt = & $docker inspect --format '{{.State.StartedAt}}' $runningId
            if ($LASTEXITCODE -ne 0) { throw "Could not verify the $name container." }
            if ($startedAt -eq $container.StartedAt) {
                $null = & $docker stop $runningId
                if ($LASTEXITCODE -ne 0) { throw "Could not stop the $name container." }
                Write-Host "Stopped $name. Its persistent volume was retained."
            }
        }
    }
    Remove-Item -LiteralPath $stateFile
} finally {
    $lock.Dispose()
}
