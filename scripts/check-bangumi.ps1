$ErrorActionPreference = 'Stop'
$base = 'https://api.bgm.tv/v0'
function Read-BangumiSample([string]$path, [object]$payload) {
    Start-Sleep -Milliseconds 1100
    $options = @{Uri="$base/$path"; UserAgent="Startrail/0.1 (local contract probe)"; TimeoutSec=25}
    if ($payload) {
        $options.Method = 'Post'
        $options.ContentType = 'application/json; charset=utf-8'
        $options.Body = ConvertTo-Json $payload -Depth 5 -Compress
    }
    Invoke-RestMethod @options
}
function Select-SubjectSample($item) {
    if ($item.type -ne 2) {throw 'Expected animation'}
    $item | Select-Object id,type,name_cn,date,eps,total_episodes
}
$sample = [ordered]@{date=(Get-Date -Format yyyy-MM-dd)}
$search = Read-BangumiSample 'search/subjects?limit=3' @{keyword='星际牛仔';filter=@{type=@(2)}}
$sample.search = @($search.data | ForEach-Object { Select-SubjectSample $_ })
if (253 -notin $sample.search.id) {throw 'Title mismatch'}
$sample.finished = Select-SubjectSample (Read-BangumiSample 'subjects/253')
$sample.episodes = @()
foreach ($offset in 0,20) {
    $page = Read-BangumiSample "episodes?subject_id=253&type=0&limit=20&offset=$offset"
    $sample.episodes += @($page.data | Select-Object id,sort,type,airdate)
}
if (($sample.episodes.id | Sort-Object -Unique).Count -ne $page.total) {throw 'Pagination mismatch'}
$sample.longSeries = (Read-BangumiSample 'episodes?subject_id=975&type=0&limit=2&offset=100') | Select-Object total,@{n='ids';e={$_.data.id}}
if ($sample.longSeries.total -le 100) {throw 'Long series fixture changed'}
$sample.quarter=@()
foreach ($offset in 0,5) {
    $q=Read-BangumiSample "search/subjects?limit=5&offset=$offset" @{keyword='';sort='rank';filter=@{type=@(2);air_date=@('>=2026-10-01','<2027-01-01')}}
    foreach($item in $q.data){
        if(!$item.date -or $item.date -lt '2026-10-01' -or $item.date -ge '2027-01-01'){throw 'Outside quarter'}
        $sample.quarter+=Select-SubjectSample $item
    }
}
if(($sample.quarter.id | Sort-Object -Unique).Count -ne 10){throw 'Quarter pages overlap or missing'}
$future = Read-BangumiSample 'search/subjects?limit=3' @{keyword='';filter=@{type=@(2);air_date=@('>=2027-01-01','<2027-04-01')}}
$sample.upcoming=Select-SubjectSample $future.data[0]
foreach ($item in $sample.quarter) {
    $eps = Read-BangumiSample "episodes?subject_id=$($item.id)&type=0&limit=100"
    $dates = @($eps.data.airdate | Where-Object {$_ -match '^20\d\d-\d\d-\d\d$'} | Sort-Object)
    if($dates.Count -and $dates[0] -le $sample.date -and $dates[-1] -gt $sample.date){
        $sample.airing=@{id=$item.id;first=$dates[0];last=$dates[-1]}
        break
    }
}
if(!$sample.airing){throw 'Need newer airing fixtures'}
$sample | ConvertTo-Json -Depth 6 | Set-Content "$PSScriptRoot/../docs/s1/bangumi.json" -Encoding utf8

