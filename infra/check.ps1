$ErrorActionPreference = 'Stop'

# Use one redis-cli session for the write and its durability check.
$key = "smoke:$([guid]::NewGuid().ToString('N'))"
$result = @("SET $key ok EX 60", "WAITAOF 1 1 5000") |
    docker compose exec -T redis-primary redis-cli --raw
if ($LASTEXITCODE -ne 0 -or ($result -join ',') -ne 'OK,1,1') {
    throw "Expected primary + replica AOF confirmation. Received $result"
}
$copy = docker compose exec -T redis-replica redis-cli --raw GET $key
if ($LASTEXITCODE -ne 0 -or $copy -ne 'ok') {
    throw 'Replica did not return the probe value.'
}
docker compose exec -T postgres psql -U fan_event -d fan_event -v ON_ERROR_STOP=1 -f /checks/winner.sql
if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL schema check failed.' }
Write-Output 'Replication, WAITAOF and winner constraints passed.'
