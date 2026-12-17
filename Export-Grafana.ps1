# Grafana dashboard CSV export, Windows PowerShell 5.1 / PowerShell 7.
param(
    [string]$DashboardUrl,
    [string]$From,
    [string]$To,
    [int]$StepSeconds = 0,
    [int]$ScrapeSeconds = 15,
    [string]$OutputDirectory = "$env:USERPROFILE\Downloads"
)
$ErrorActionPreference = 'Stop'
function SecureText($s) {
    $p = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($s)
    try { [Runtime.InteropServices.Marshal]::PtrToStringBSTR($p) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($p) }
}
function Api($Path, $Body = $null) {
    $opts = @{ Uri = "$base$Path"; Headers = $headers; TimeoutSec = 120; ErrorAction = 'Stop' }
    if ($null -ne $Body) {
        $opts.Method = 'Post'
        $opts.ContentType = 'application/json; charset=utf-8'
        $opts.Body = $Body | ConvertTo-Json -Depth 75 -Compress
    }
    Invoke-RestMethod @opts
}
function Parse-Time([string]$Value) {
    if ($Value -match '^\d{13}$') { return [long]$Value }
    if ($Value -eq 'now') { return $nowMs }
    if ($Value -match '^now-(\d+)([smhdw])$') {
        $units = @{ s=1000; m=60000; h=3600000; d=86400000; w=604800000 }
        return [long]($nowMs - [long]$Matches[1]*$units[$Matches[2]])
    }
    if ($Value -match '^now') { throw "Unsupported time expression '$Value'. Enter an absolute date/time." }
    return ([DateTimeOffset]::Parse($Value)).ToUnixTimeMilliseconds()
}
function Duration-Ms([string]$Value) {
    if ($Value -match '^>?([0-9]+)(ms|s|m|h|d|w)$') {
        $units = @{ms=1;s=1000;m=60000;h=3600000;d=86400000;w=604800000}
        return [long]$Matches[1]*$units[$Matches[2]]
    }
    return 0L
}
function Safe-Name([string]$Name) {
    $v = ($Name -replace '[\\/:*?"<>|\x00-\x1F]', '_').Trim(' ','.')
    if (!$v) { $v = 'panel' }
    if ($v.Length -gt 100) { $v = $v.Substring(0,100) }
    return $v
}
function Get-Panels($Items) {
    foreach ($p in $Items) {
        if ($null -eq $p) { continue }
        if ($p.targets -and $p.type -ne 'row') { $p }
        if ($p.panels) { Get-Panels $p.panels }
    }
}
function Expand-Template([string]$Text, [hashtable]$Lookup) {
    [regex]::Replace($Text, '\$\{([A-Za-z_][A-Za-z0-9_]*)(?::([A-Za-z0-9_]+))?\}|\$([A-Za-z_][A-Za-z0-9_]*)|\[\[([A-Za-z_][A-Za-z0-9_]*)\]\]', {
        param($m)
        $key = if ($m.Groups[1].Success) {$m.Groups[1].Value} elseif ($m.Groups[3].Success) {$m.Groups[3].Value} else {$m.Groups[4].Value}
        if (!$Lookup.ContainsKey($key)) { return $m.Value }
        $values = @($Lookup[$key])
        $format = $m.Groups[2].Value
        if ($values.Count -eq 1 -and [string]$values[0] -eq '.*') { return '.*' }
        if ($format -eq 'raw' -or $format -eq 'csv') { return ($values -join ',') }
        if ($format -eq 'pipe') { return ($values -join '|') }
        if ($format -eq 'regex' -or $values.Count -gt 1) {
            $escaped = @($values | ForEach-Object { [regex]::Escape([string]$_).Replace('\','\\') })
            if ($escaped.Count -gt 1) { return '(' + ($escaped -join '|') + ')' }
            return ($escaped -join '')
        }
        return [string]$values[0]
    })
}
function Resolve-Source($Target, $Panel, $Vars) {
    $source = $Target.datasource
    if (!$source) { $source = $Panel.datasource }
    if (!$source -or ($source -isnot [string] -and !$source.uid -and !$source.type)) { $source = $defaultSource }
    if (!$source) { throw 'No data source specified and no default found.' }
    $uid = if ($source -is [string]) {$source} else {$source.uid}
    $type = if ($source -is [string]) {''} else {$source.type}
    $uid = Expand-Template ([string]$uid) $Vars
    if (!$uid -or $uid -eq 'default' -or $uid -eq '-100') { $uid = $defaultSource.uid }
    $found = @($sources | Where-Object { $_.uid -eq $uid -or $_.name -eq $uid }) | Select-Object -First 1
    if ($found) { $uid = $found.uid; $type = $found.type }
    if (!$type -and $Target.expr) { $type='prometheus' }
    if ($type -ne 'prometheus' -or !$uid) { throw "Unsupported/unresolved data source: $uid ($type). This exporter supports Prometheus." }
    return @{ uid=$uid; type=$type; config=$found }
}
function Get-FieldName($Frame, $Field, $Target, $Index) {
    if ($Field.type -eq 'time') { return 'Time' }
    $labels = @()
    if ($Field.labels) {
        $labels = @($Field.labels.PSObject.Properties | Sort-Object Name | ForEach-Object { "$($_.Name)=$($_.Value)" })
    }
    $name = [string]$Field.config.displayNameFromDS
    if (!$name -and $Target.legendFormat -and $Target.legendFormat -ne '__auto') {
        $name = [regex]::Replace([string]$Target.legendFormat,'\{\{\s*([^}]+?)\s*\}\}', {
            param($m)
            $prop = if ($Field.labels) { $Field.labels.PSObject.Properties[$m.Groups[1].Value.Trim()] } else { $null }
            if ($prop) { [string]$prop.Value } else { $m.Value }
        })
    }
    if (!$name) { $name = [string]$Frame.schema.name }
    if (!$name) { $name = [string]$Field.name }
    if ($labels.Count) { $name += ' {' + ($labels -join ', ') + '}' }
    if (!$name) { $name = "Value$Index" }
    return "$($Target.refId): $name"
}
function Format-Time($Value) {
    if ($null -eq $Value) { return '' }
    try { return [DateTimeOffset]::FromUnixTimeMilliseconds([long]$Value).ToLocalTime().ToString('yyyy-MM-dd HH:mm:ss.fff zzz') }
    catch { return [string]$Value }
}
function Export-Table($Frame, $Target, $Path) {
    $fields = @($Frame.schema.fields)
    if (!$fields.Count -or !$Frame.data.values) { return 0 }
    $names = @(); $used = @{}
    for ($i=0; $i -lt $fields.Count; $i++) {
        $name=Get-FieldName $Frame $fields[$i] $Target $i
        if ($used.ContainsKey($name)) { $name += " [$i]" }
        $used[$name]=$true; $names += $name
    }
    $count = @($Frame.data.values[0]).Count
    if (!$count) { return 0 }
    & {
        for ($r=0; $r -lt $count; $r++) {
            $row=[ordered]@{}
            for ($c=0; $c -lt $fields.Count; $c++) {
                $value=$Frame.data.values[$c][$r]
                if ($fields[$c].type -eq 'time') { $value=Format-Time $value }
                $row[$names[$c]]=$value
            }
            [pscustomobject]$row
        }
    } | Export-Csv -LiteralPath $Path -NoTypeInformation -Encoding UTF8
    return $count
}

try {
    if (!$DashboardUrl) { $DashboardUrl = Read-Host 'Paste the Grafana dashboard URL (with selected time range)' }
    $uri = [Uri]$DashboardUrl.Trim()
    if (!$uri.IsAbsoluteUri -or $uri.Scheme -notin @('http','https') -or $uri.AbsolutePath -notmatch '^(.*?)/d/([^/]+)(?:/|$)') {
        throw 'Use the full dashboard URL, e.g. http://localhost:3000/d/abc/my-dashboard?from=now-5m&to=now'
    }
    $base = $uri.GetLeftPart([UriPartial]::Authority) + $Matches[1]
    $dashboardUid = [Uri]::UnescapeDataString($Matches[2])
    $urlParams=@{}
    foreach ($pair in $uri.Query.TrimStart('?').Split('&')) {
        if (!$pair) { continue }
        $parts=$pair -split '=',2
        $k=[Uri]::UnescapeDataString($parts[0].Replace('+',' '))
        $v=if ($parts.Count -eq 2) {[Uri]::UnescapeDataString($parts[1].Replace('+',' '))} else {''}
        if ($urlParams.ContainsKey($k)) { $urlParams[$k]=@($urlParams[$k])+@($v) } else { $urlParams[$k]=@($v) }
    }
    if (!$From) { if ($urlParams.from) {$From=[string]$urlParams.from[0]} else {$From=Read-Host 'From (e.g. 2026-12-16 14:43:30 or now-5m)'} }
    if (!$To) { if ($urlParams.to) {$To=[string]$urlParams.to[0]} else {$To=Read-Host 'To (e.g. 2026-12-16 14:45:30 or now)'} }
    $nowMs=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    $fromMs=Parse-Time $From; $toMs=Parse-Time $To
    if ($fromMs -ge $toMs) { throw 'From must be earlier than To.' }
    if ($StepSeconds -lt 0 -or $ScrapeSeconds -lt 1) { throw 'Invalid step/scrape interval.' }
    $headers=@{Accept='application/json'}
    if ($urlParams.orgId) { $headers['X-Grafana-Org-Id']=[string]$urlParams.orgId[0] }
    $auth=Read-Host 'Authentication: [1] Service account token (default), [2] Username/password, [3] Anonymous'
    if ($auth -eq '2') {
        $user=Read-Host 'Grafana username'
        $pass=SecureText (Read-Host 'Grafana password' -AsSecureString)
        $headers.Authorization='Basic '+[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes(("${user}:${pass}")))
        Remove-Variable pass
    } elseif ($auth -ne '3') {
        $token=SecureText (Read-Host 'Grafana service account token' -AsSecureString)
        $headers.Authorization="Bearer $token"
        Remove-Variable token
    }
    $dash=(Api "/api/dashboards/uid/$([Uri]::EscapeDataString($dashboardUid))").dashboard
    if (!$dash) { throw 'Dashboard response has no classic dashboard model.' }
    $sources=@()
    try { $sources=@(Api '/api/datasources') } catch { Write-Warning 'Data source list unavailable; using explicit panel data source UIDs.' }
    $defaultSource=$sources | Where-Object {$_.isDefault} | Select-Object -First 1
    $vars=@{}
    foreach ($v in @($dash.templating.list)) {
        if (!$v -or !$v.name) { continue }
        $key='var-'+$v.name
        $selected=if ($urlParams.ContainsKey($key)) {$urlParams[$key]} else {$v.current.value}
        if (@($selected) -contains '$__all' -or @($selected) -contains 'All') {
            if ($v.allValue) {$selected=$v.allValue} else {$selected='.*'}
        }
        if ($null -ne $selected) { $vars[$v.name]=@($selected) }
    }
    $vars['__from']=[string]$fromMs; $vars['__to']=[string]$toMs
    $rangeSeconds=[long][Math]::Ceiling(($toMs-$fromMs)/1000.0)
    $vars['__range']=("${rangeSeconds}s")
    $vars['__range_s']=[string]$rangeSeconds; $vars['__range_ms']=[string]($toMs-$fromMs)
    $panels=@(Get-Panels $dash.panels)
    if (!$panels.Count) { throw 'No query panels found.' }

    $stamp=Get-Date -Format 'yyyyMMdd-HHmmss-fff'
    $folder=Join-Path $OutputDirectory ("grafana-"+(Safe-Name $dashboardUid)+"-"+$stamp)
    New-Item -ItemType Directory -Path $folder -Force | Out-Null
    $report=New-Object 'System.Collections.Generic.List[object]'
    $warnings=New-Object 'System.Collections.Generic.List[string]'
    $queryMetadata=New-Object 'System.Collections.Generic.List[object]'
    Write-Host "Dashboard: $($dash.title), query panels: $($panels.Count)"
    Write-Host "$(Format-Time $fromMs) -> $(Format-Time $toMs)"
    foreach ($panel in $panels) {
        $title=[string]$panel.title
        $prefix=('{0:D3}-{1}' -f [int]$panel.id,(Safe-Name $title))
        Write-Host "Collecting $prefix ..."
        if ($panel.transformations) { $warnings.Add("$prefix : frontend transformations are not applied.") }
        if ($panel.timeFrom -or $panel.timeShift -or $panel.repeat) { $warnings.Add("$prefix : panel-specific time override/repeat not reproduced; dashboard range/selected variables used.") }
        $series=New-Object 'System.Collections.Generic.List[object]'
        $tableNo=0; $done=0; $failed=0; $empty=0
        $targets=@($panel.targets | Where-Object { !$_.hide })
        foreach ($target in $targets) {
            $refId=[string]$target.refId
            try {
                $ds=Resolve-Source $target $panel $vars
                if (!$target.expr) { throw 'Target does not contain a PromQL expression.' }
                $scrapeMs=Duration-Ms $ds.config.jsonData.timeInterval
                if (!$scrapeMs) {$scrapeMs=$ScrapeSeconds*1000L}
                $targetMin=Duration-Ms $target.interval
                if ($targetMin) { $scrapeMs=$targetMin }
                $panelMin=Duration-Ms $panel.interval
                $points=if ($panel.maxDataPoints -gt 0) {[int]$panel.maxDataPoints} else {1000}
                $stepMs=if ($StepSeconds -gt 0) {$StepSeconds*1000L} else {[long]([Math]::Ceiling(($toMs-$fromMs)/$points/1000.0)*1000)}
                $stepMs=[long][Math]::Max($stepMs,[Math]::Max($panelMin,$scrapeMs))
                $effectivePoints=[int][Math]::Min(100000,[Math]::Ceiling(($toMs-$fromMs)/$stepMs)+1)
                if (($toMs-$fromMs)/$stepMs -gt 99999) { throw 'Too many data points. Select a shorter time range or larger StepSeconds.' }
                $panelVars=$vars.Clone()
                $intervalSeconds=[long][Math]::Ceiling($stepMs/1000.0)
                $rateSeconds=[long][Math]::Ceiling([Math]::Max($stepMs+$scrapeMs,4*$scrapeMs)/1000.0)
                $panelVars['__interval']="${intervalSeconds}s"; $panelVars['__interval_ms']=[string]$stepMs
                $panelVars['__rate_interval']="${rateSeconds}s"; $panelVars['__rate_interval_ms']=[string]($rateSeconds*1000)
                $expr=Expand-Template $target.expr $panelVars
                if ($expr -match '\$\{?[A-Za-z_]|\[\[[A-Za-z_]') { throw "Unresolved dashboard variable in query: $expr" }
                $query=@{}
                foreach ($property in $target.PSObject.Properties) { $query[$property.Name]=$property.Value }
                $query.expr=$expr; $query.datasource=@{uid=$ds.uid;type='prometheus'}
                $query.intervalMs=$stepMs; $query.maxDataPoints=$effectivePoints
                if (!$query.ContainsKey('range') -and !$query.ContainsKey('instant')) { $query.range=$true; $query.instant=$false }
                $body=@{from=[string]$fromMs;to=[string]$toMs;queries=@($query)}
                $queryMetadata.Add([pscustomobject]@{panel=$title;panelId=$panel.id;refId=$refId;expr=$expr;intervalMs=$stepMs;dataSource=$ds.uid})
                $response=Api '/api/ds/query' $body
                $resultProp=$response.results.PSObject.Properties[$refId]
                if (!$resultProp) { throw 'No result returned for query.' }
                $result=$resultProp.Value
                if ($result.error -or ($result.status -and [int]$result.status -ge 400)) { throw "Grafana query error: $($result.error) (status $($result.status))" }
                $foundData=$false
                foreach ($frame in @($result.frames)) {
                    if (!$frame -or !$frame.schema.fields -or !$frame.data.values) { continue }
                    $fields=@($frame.schema.fields)
                    if (@($frame.data.values[0]).Count -eq 0) { continue }
                    $timeIndex=-1
                    for ($i=0;$i -lt $fields.Count;$i++) { if ($fields[$i].type -eq 'time') {$timeIndex=$i;break} }
                    if ($timeIndex -lt 0 -or $query.format -eq 'table') {
                        $tableNo++
                        $file=Join-Path $folder "$prefix-table-$tableNo.csv"
                        $rows=Export-Table $frame $target $file
                        if ($rows -gt 0) {$foundData=$true}
                        continue
                    }
                    for ($i=0;$i -lt $fields.Count;$i++) {
                        if ($i -eq $timeIndex) {continue}
                        $name=Get-FieldName $frame $fields[$i] $target $i
                        $series.Add([pscustomobject]@{Name=$name; Times=$frame.data.values[$timeIndex]; Values=$frame.data.values[$i]})
                        $foundData=$true
                    }
                }
                if ($foundData) {$done++;$status='OK'} else {$empty++;$status='EMPTY'}
                $report.Add([pscustomobject]@{PanelId=$panel.id;Panel=$title;Query=$refId;Status=$status;Detail=''})
            } catch {
                $failed++
                $msg=$_.Exception.Message
                if ($_.ErrorDetails.Message) {$msg += ' '+$_.ErrorDetails.Message}
                $report.Add([pscustomobject]@{PanelId=$panel.id;Panel=$title;Query=$refId;Status='ERROR';Detail=$msg})
                Write-Warning "$prefix / $refId : $msg"
            }
        }
        if ($series.Count) {
            $allTimes=New-Object 'System.Collections.Generic.SortedSet[long]'
            $columnNames=New-Object 'System.Collections.Generic.List[string]'
            $maps=New-Object 'System.Collections.Generic.List[object]'
            $used=@{}
            foreach ($s in $series) {
                $name=$s.Name; $n=2
                while ($used.ContainsKey($name)) {$name="$($s.Name) [$n]";$n++}
                $used[$name]=$true; $columnNames.Add($name)
                $map=@{}
                for ($i=0;$i -lt $s.Times.Count;$i++) {
                    if ($null -eq $s.Times[$i]) {continue}
                    $ts=[long]$s.Times[$i]
                    $map[$ts]=$s.Values[$i]; [void]$allTimes.Add($ts)
                }
                $maps.Add($map)
            }
            if ($allTimes.Count) {
                & {
                    foreach ($ts in $allTimes) {
                        $row=[ordered]@{Time=(Format-Time $ts)}
                        for ($i=0;$i -lt $columnNames.Count;$i++) {$row[$columnNames[$i]]=$maps[$i][$ts]}
                        [pscustomobject]$row
                    }
                } | Export-Csv -LiteralPath (Join-Path $folder "$prefix.csv") -NoTypeInformation -Encoding UTF8
            }
        }
        if (!$targets.Count) {$report.Add([pscustomobject]@{PanelId=$panel.id;Panel=$title;Query='';Status='SKIPPED';Detail='No visible targets.'})}
        Write-Host "  OK=$done EMPTY=$empty ERROR=$failed"
    }
    $report | Export-Csv -LiteralPath (Join-Path $folder '_collection-report.csv') -NoTypeInformation -Encoding UTF8
    $meta=[ordered]@{dashboard=$dash.title;uid=$dashboardUid;from=(Format-Time $fromMs);to=(Format-Time $toMs);fromEpochMs=$fromMs;toEpochMs=$toMs;variables=$vars;warnings=@($warnings.ToArray());queries=@($queryMetadata.ToArray())}
    $meta | ConvertTo-Json -Depth 30 | Set-Content -LiteralPath (Join-Path $folder '_metadata.json') -Encoding UTF8
    $zip="$folder.zip"
    Compress-Archive -LiteralPath $folder -DestinationPath $zip -Force
    $okCount=@($report | Where-Object Status -eq 'OK').Count
    $errorCount=@($report | Where-Object Status -eq 'ERROR').Count
    Write-Host ""
    Write-Host "ZIP: $zip"
    Write-Host "Successful queries: $okCount; failed queries: $errorCount. See _collection-report.csv."
    if ($errorCount -gt 0) { Write-Warning 'Partial export: check error entries before analysis.' }
    if (!$okCount) { Write-Warning 'No query data exported.' }
} catch {
    Write-Error $_
    exit 1
}
