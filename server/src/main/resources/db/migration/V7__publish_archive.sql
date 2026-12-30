-- Caller holds the job row for the entire short-lived publication transaction.
CREATE FUNCTION publish_archive(batch uuid, token uuid) RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE
    r archive_runs%ROWTYPE;
    h archive_head%ROWTYPE;
    stamp timestamptz;
    total bigint;
    created bigint;
    changed bigint;
    stats_count bigint;
    eps_count bigint;
    rel_count bigint;
    missing bigint;
    hidden bigint;
    report_data jsonb;
BEGIN
    SELECT * INTO STRICT h FROM archive_head WHERE singleton FOR UPDATE;
    SELECT * INTO STRICT r FROM archive_runs WHERE id=batch AND state='STAGING' AND lease=token FOR UPDATE;
    SELECT source_time INTO STRICT stamp FROM archive_assets WHERE sha256=r.sha256 AND verified_at IS NOT NULL;
    IF h.run_id IS DISTINCT FROM r.base_run OR stamp<h.source_time OR NOT EXISTS(
        SELECT 1 FROM sync_jobs WHERE id=r.job_id AND lease=token AND lease_until>clock_timestamp()
    ) THEN RAISE EXCEPTION 'ARCHIVE_STALE'; END IF;
    SELECT count(*) INTO total FROM stage_subjects WHERE run_id=batch AND NOT (payload ? 'restricted');
    IF total=0 OR (SELECT count(*) FROM archive_members WHERE run_id=batch AND selected>0)<>3
        OR total < 0.95*(SELECT (report->>'total')::bigint FROM archive_runs WHERE id=h.run_id)
        OR EXISTS (SELECT 1 FROM archive_members WHERE run_id=batch AND invalid_date>greatest(100,selected/20))
        OR EXISTS (SELECT 1 FROM stage_episodes t JOIN episodes e ON e.bangumi_episode_id=t.source_id
            JOIN subjects s ON s.id=e.subject_id WHERE t.run_id=batch AND s.bangumi_id<>t.parent_id)
    THEN RAISE EXCEPTION 'ARCHIVE_QUALITY'; END IF;

    UPDATE subjects s SET visible=false FROM stage_subjects t
        WHERE t.run_id=batch AND t.payload ? 'restricted' AND s.bangumi_id=t.source_id AND s.visible;
    GET DIAGNOSTICS hidden=ROW_COUNT;

    CREATE TEMP TABLE archive_delta ON COMMIT DROP AS
        SELECT t.*,s.id IS NULL AS fresh FROM stage_subjects t LEFT JOIN subjects s ON s.bangumi_id=t.source_id
        WHERE t.run_id=batch AND NOT (t.payload ? 'restricted')
          AND (s.archive_hash IS DISTINCT FROM t.fingerprint OR s.archive_missing_since IS NOT NULL)
          AND NOT EXISTS(SELECT FROM catalog_overrides o WHERE o.kind='subject' AND o.source_id=t.source_id);
    SELECT count(*) INTO created FROM archive_delta WHERE fresh;
    INSERT INTO subjects AS s(bangumi_id,name_cn,original_name,summary,platform,premiere,infobox,source_platform,
                              archive_hash,source_updated_at)
        SELECT source_id,payload->>'cn',payload->>'name',payload->>'summary',payload->>'platform',
            (payload->>'day')::date,payload->>'info',(payload->>'platformId')::int,fingerprint,stamp
        FROM archive_delta ORDER BY source_id
    ON CONFLICT(bangumi_id) DO UPDATE SET
        name_cn=CASE WHEN s.api_observed_at>stamp THEN s.name_cn ELSE coalesce(nullif(excluded.name_cn,''),s.name_cn) END,
        original_name=CASE WHEN s.api_observed_at>stamp THEN s.original_name ELSE coalesce(nullif(excluded.original_name,''),s.original_name) END,
        summary=CASE WHEN s.api_observed_at>stamp THEN s.summary ELSE coalesce(nullif(excluded.summary,''),s.summary) END,
        platform=CASE WHEN s.api_observed_at>stamp THEN s.platform ELSE coalesce(nullif(excluded.platform,''),s.platform) END,
        premiere=CASE WHEN s.api_observed_at>stamp THEN s.premiere ELSE coalesce(excluded.premiere,s.premiere) END,
        infobox=excluded.infobox,source_platform=excluded.source_platform,
        archive_hash=excluded.archive_hash,archive_missing_since=NULL,missing_snapshots=0,
        source_updated_at=stamp,synced_at=now()
    WHERE s.archive_hash IS DISTINCT FROM excluded.archive_hash OR s.archive_missing_since IS NOT NULL;
    GET DIAGNOSTICS changed=ROW_COUNT;

    DELETE FROM subject_names n USING subjects s,archive_delta d
        WHERE n.from_archive AND n.subject_id=s.id AND s.bangumi_id=d.source_id;
    DELETE FROM subject_tags n USING subjects s,archive_delta d
        WHERE n.from_archive AND n.subject_id=s.id AND s.bangumi_id=d.source_id;
    INSERT INTO subject_names(subject_id,normalized,name,from_archive)
        SELECT s.id,k,v,true FROM archive_delta d JOIN subjects s ON s.bangumi_id=d.source_id
        CROSS JOIN LATERAL jsonb_each_text(d.payload->'names') AS a(k,v) ON CONFLICT DO NOTHING;
    INSERT INTO subject_tags(subject_id,normalized,tag,from_archive)
        SELECT s.id,k,v,true FROM archive_delta d JOIN subjects s ON s.bangumi_id=d.source_id
        CROSS JOIN LATERAL jsonb_each_text(d.payload->'tags') AS a(k,v) ON CONFLICT DO NOTHING;

    INSERT INTO subject_stats AS st(subject_id,score,ranking,voters,stats_hash)
        SELECT s.id,(t.stats->>'score')::numeric,(t.stats->>'rank')::int,(t.stats->>'voters')::int,t.stats_hash
        FROM stage_subjects t JOIN subjects s ON s.bangumi_id=t.source_id
        LEFT JOIN subject_stats prior ON prior.subject_id=s.id
        WHERE t.run_id=batch AND NOT (t.payload ? 'restricted')
          AND prior.stats_hash IS DISTINCT FROM t.stats_hash
          AND NOT EXISTS (SELECT FROM catalog_overrides o WHERE o.kind='subject' AND o.source_id=t.source_id)
    ON CONFLICT(subject_id) DO UPDATE SET
        score=CASE WHEN st.api_observed_at>stamp THEN st.score ELSE coalesce(excluded.score,st.score) END,
        ranking=excluded.ranking,voters=excluded.voters,stats_hash=excluded.stats_hash,synced_at=now()
    WHERE st.stats_hash IS DISTINCT FROM excluded.stats_hash;
    GET DIAGNOSTICS stats_count=ROW_COUNT;

    INSERT INTO episodes AS e(bangumi_episode_id,subject_id,category,sort,name_cn,original_name,airdate,description,duration,archive_hash)
        SELECT t.source_id,s.id,(payload->>'category')::int,(payload->>'sort')::numeric,payload->>'cn',
               payload->>'name',(payload->>'day')::date,payload->>'description',payload->>'duration',fingerprint
        FROM stage_episodes t JOIN subjects s ON s.bangumi_id=t.parent_id
        LEFT JOIN episodes prior ON prior.bangumi_episode_id=t.source_id
        WHERE t.run_id=batch AND (prior.archive_hash IS DISTINCT FROM t.fingerprint OR prior.archive_missing_since IS NOT NULL)
          AND NOT EXISTS (SELECT FROM catalog_overrides o WHERE o.kind='episode' AND o.source_id=t.source_id)
        ORDER BY t.source_id
    ON CONFLICT(bangumi_episode_id) DO UPDATE SET
        category=CASE WHEN e.api_observed_at>stamp THEN e.category ELSE excluded.category END,
        sort=CASE WHEN e.api_observed_at>stamp THEN e.sort ELSE excluded.sort END,
        name_cn=CASE WHEN e.api_observed_at>stamp THEN e.name_cn ELSE coalesce(nullif(excluded.name_cn,''),e.name_cn) END,
        original_name=CASE WHEN e.api_observed_at>stamp THEN e.original_name ELSE coalesce(nullif(excluded.original_name,''),e.original_name) END,
        airdate=CASE WHEN e.api_observed_at>stamp THEN e.airdate ELSE coalesce(excluded.airdate,e.airdate) END,
        description=excluded.description,duration=excluded.duration,archive_hash=excluded.archive_hash,archive_missing_since=NULL
    WHERE e.subject_id=excluded.subject_id AND (e.archive_hash IS DISTINCT FROM excluded.archive_hash OR e.archive_missing_since IS NOT NULL);
    GET DIAGNOSTICS eps_count=ROW_COUNT;

    INSERT INTO subject_relations AS a(subject_id,target_bangumi_id,relation,position,archive_hash)
        SELECT s.id,t.target_id,t.relation,t.position,t.fingerprint
        FROM stage_relations t JOIN subjects s ON s.bangumi_id=t.parent_id
        LEFT JOIN subject_relations prior ON prior.subject_id=s.id AND prior.target_bangumi_id=t.target_id AND prior.relation=t.relation
        WHERE t.run_id=batch AND (prior.archive_hash IS DISTINCT FROM t.fingerprint OR prior.archive_missing_since IS NOT NULL)
    ON CONFLICT(subject_id,target_bangumi_id,relation) DO UPDATE SET
        position=CASE WHEN a.api_observed_at>stamp THEN a.position ELSE excluded.position END,
        archive_hash=excluded.archive_hash,archive_missing_since=NULL
    WHERE a.archive_hash IS DISTINCT FROM excluded.archive_hash OR a.archive_missing_since IS NOT NULL;
    GET DIAGNOSTICS rel_count=ROW_COUNT;

    UPDATE subjects s SET archive_missing_since=coalesce(archive_missing_since,stamp),
        missing_snapshots=least(2,missing_snapshots+1)
    WHERE s.archive_hash IS NOT NULL AND s.missing_snapshots<2
        AND NOT EXISTS(SELECT FROM stage_subjects t WHERE t.run_id=batch AND t.source_id=s.bangumi_id)
        AND (h.run_id IS NULL OR r.sha256<>(SELECT sha256 FROM archive_runs WHERE id=h.run_id));
    GET DIAGNOSTICS missing=ROW_COUNT;
    UPDATE episodes e SET archive_missing_since=stamp WHERE e.archive_hash IS NOT NULL
        AND e.archive_missing_since IS NULL AND NOT EXISTS(
            SELECT FROM stage_episodes t WHERE t.run_id=batch AND t.source_id=e.bangumi_episode_id);
    UPDATE subject_relations a SET archive_missing_since=stamp FROM subjects s
        WHERE a.subject_id=s.id AND a.archive_hash IS NOT NULL AND a.archive_missing_since IS NULL
        AND NOT EXISTS(SELECT FROM stage_relations t WHERE t.run_id=batch AND t.parent_id=s.bangumi_id
            AND t.target_id=a.target_bangumi_id AND t.relation=a.relation);

    report_data=jsonb_build_object('total',total,'new',created,'updated',changed-created,'unchangedOrPinned',total-changed,
        'needsReview',(SELECT count(*) FROM subjects WHERE missing_snapshots>=2),
        'missingNames',(SELECT count(*) FROM stage_subjects WHERE run_id=batch AND payload->>'cn'='' AND payload->>'name'=''),
        'missingEpisodes',(SELECT count(*) FROM episodes WHERE archive_missing_since IS NOT NULL),
        'missingRelations',(SELECT count(*) FROM subject_relations WHERE archive_missing_since IS NOT NULL),
        'statsWritten',stats_count,'episodesWritten',eps_count,'relationsWritten',rel_count,
        'missingFlagged',missing,'restrictedHidden',hidden);
    IF NOT EXISTS(SELECT FROM sync_jobs WHERE id=r.job_id AND lease=token AND lease_until>clock_timestamp())
        THEN RAISE EXCEPTION 'ARCHIVE_STALE'; END IF;
    UPDATE archive_runs SET state='PUBLISHED',completed_at=clock_timestamp(),report=report_data WHERE id=batch;
    UPDATE archive_head SET run_id=batch,source_time=stamp WHERE singleton;
    RETURN report_data;
END;
$$;
