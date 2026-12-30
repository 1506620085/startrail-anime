# Use a dedicated operations connection configured through PGHOST/PGDATABASE/PGUSER.
param(
    [Parameter(Mandatory)]
    [ValidateSet('status','report','metrics','archive','discover','refresh','retry')]
    [string]$Action,
    [long]$Id=0
)
$ErrorActionPreference='Stop'
if (-not $env:PGDATABASE) {throw 'Set PGDATABASE for the intended environment.'}
if ($Action -in 'refresh','retry' -and $Id -le 0) {throw 'Provide a positive -Id.'}
$sql=switch ($Action) {
    'status' {
        'SELECT id,kind,target,state,attempts,cursor_pos,expected,ready_at,last_error FROM sync_jobs ORDER BY updated_at DESC LIMIT 50'
    }
    'report' {
        'SELECT * FROM archive_coverage ORDER BY started_at DESC,member LIMIT 30'
    }
    'metrics' {
        'SELECT day,kind,calls,failures,round(elapsed_ms::numeric/nullif(calls,0)) AS mean_ms,paused_until FROM upstream_metrics ORDER BY day DESC,kind LIMIT 70'
    }
    'archive' {
        "INSERT INTO sync_jobs(kind,target,window_key,priority) VALUES ('ARCHIVE','latest','manual-'||gen_random_uuid(),0) ON CONFLICT DO NOTHING RETURNING id"
    }
    'discover' {
        @"
INSERT INTO sync_jobs(kind,target,window_key,priority)
SELECT 'DISCOVER',(date_trunc('quarter',now() AT TIME ZONE 'Asia/Shanghai')+n*interval '3 months')::date::text,
       'manual-'||gen_random_uuid(),2 FROM generate_series(-1,1) n
ON CONFLICT DO NOTHING RETURNING id
"@
    }
    'refresh' {
        "INSERT INTO sync_jobs(kind,target,window_key,priority) VALUES ('REFRESH','$Id','manual-'||gen_random_uuid(),1) ON CONFLICT DO NOTHING RETURNING id"
    }
    'retry' {
        @"
WITH reset AS (
    UPDATE sync_jobs SET attempts=0,state='QUEUED',ready_at=now(),updated_at=now(),
      cursor_pos=0,expected=NULL,last_error=NULL
    WHERE id=$Id AND state='FAILED' RETURNING id
), cleared AS (
    DELETE FROM discovery_items d USING reset WHERE d.job_id=reset.id
)
SELECT id FROM reset
"@
    }
}
& psql -X --set=ON_ERROR_STOP=1 -P pager=off -c $sql
if ($LASTEXITCODE -ne 0) {throw 'Operation failed.'}
