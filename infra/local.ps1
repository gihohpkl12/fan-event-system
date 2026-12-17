param(
    [ValidateSet('start','schema','serve','consumer','reconcile')]
    [string]$Action = 'start',
    [long]$EventId = 1
)
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
if (!(Test-Path .env)) {
    "REDIS_PASSWORD=$([guid]::NewGuid().ToString('N'))", "POSTGRES_PASSWORD=$([guid]::NewGuid().ToString('N'))" | Set-Content .env -Encoding ascii
}
Get-Content .env | ForEach-Object {
    if ($_ -match '^(REDIS_PASSWORD|POSTGRES_PASSWORD|REDIS_HOST|REDIS_PORT|POSTGRES_HOST|POSTGRES_PORT)=(.+)$') {
        Set-Item -Path "Env:$($Matches[1])" -Value $Matches[2]
    }
}
switch ($Action) {
    'start' { docker compose up -d --wait }
    'schema' {
        Get-Content infra/postgres/002-local-event.sql | docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -U fan_event -d fan_event -v ON_ERROR_STOP=1
    }
    'serve' { .\gradlew.bat :event-api:run "--args=--spring.profiles.active=local" }
    'consumer' { .\gradlew.bat :event-consumer:run "--args=--spring.profiles.active=consumer" }
    'reconcile' { .\gradlew.bat :event-consumer:run "--args=--spring.profiles.active=consumer --event.reconcile-id=$EventId --event.reconcile-only=true" }
}
if ($LASTEXITCODE) { throw "Local operation failed: $Action" }
