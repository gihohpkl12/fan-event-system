$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
Get-Content .env | ForEach-Object {
    if ($_ -match '^(REDIS_PASSWORD|POSTGRES_PASSWORD|REDIS_PORT|POSTGRES_PORT)=(.+)$') {
        Set-Item -Path "Env:$($Matches[1])" -Value $Matches[2]
    }
}
& "$PSScriptRoot/check.ps1"
.\gradlew.bat build infraTest --console=plain
if ($LASTEXITCODE) { throw 'Build or integration test failed' }
