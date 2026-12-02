[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$runtime = Join-Path $PSScriptRoot '.dev-runtime'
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

    if ($state.postgres) {
        $docker = (Get-Command docker.exe).Source
        $runningId = & $docker container ls --quiet --no-trunc --filter "id=$($state.postgres.Id)"
        if ($LASTEXITCODE -ne 0) { throw 'Could not check PostgreSQL. Start Docker Desktop and retry.' }
        if ($runningId -eq $state.postgres.Id) {
            $startedAt = & $docker inspect --format '{{.State.StartedAt}}' $runningId
            if ($LASTEXITCODE -ne 0) { throw 'Could not verify the PostgreSQL container.' }
            if ($startedAt -eq $state.postgres.StartedAt) {
                $null = & $docker stop $runningId
                if ($LASTEXITCODE -ne 0) { throw 'Could not stop the PostgreSQL container.' }
                Write-Host 'Stopped PostgreSQL. The database volume was retained.'
            }
        }
    }
    Remove-Item -LiteralPath $stateFile
} finally {
    $lock.Dispose()
}
