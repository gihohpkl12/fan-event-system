param(
    [Parameter(Mandatory)][ValidateRange(1, [long]::MaxValue)][long]$EventId,
    [ValidateRange(0, [int]::MaxValue)][int]$Expected
)
$ErrorActionPreference = 'Stop'
# Run after the consumer has drained. Both reads are scoped to one event.
$hash = @(docker compose exec -T redis-primary redis-cli --raw HGETALL "event:{$EventId}:winners")
if ($LASTEXITCODE -or !$hash.Count -or $hash.Count % 2) { throw 'Missing or invalid winner hash' }
$db = @(docker compose exec -T postgres psql -X -U fan_event -d fan_event -At -v ON_ERROR_STOP=1 -c "SELECT user_id,accepted_order FROM event_winner WHERE event_id=$EventId")
if ($LASTEXITCODE) { throw 'PostgreSQL query failed' }
$pairs = @{}
$ranks = @{}
for ($i=0; $i -lt $hash.Count; $i+=2) {
    $rank = [int]$hash[$i+1]
    if ($rank -lt 1 -or $rank -gt ($hash.Count / 2) -or $ranks.ContainsKey($rank)) { throw 'Invalid Redis rank' }
    $ranks[$rank] = $true
    $pairs.Add("$($hash[$i])|$rank", $true)
}
foreach ($row in $db) {
    if (!$pairs.ContainsKey($row)) { throw "Unexpected DB user|rank $row" }
    $pairs.Remove($row)
}
if ($pairs.Count) { throw "Missing DB rows: $($pairs.Count)" }
if ($PSBoundParameters.ContainsKey('Expected') -and $db.Count -ne $Expected) { throw "Expected $Expected, got $($db.Count)" }
"OK event=$EventId winners=$($db.Count) matching user IDs and ranks"
