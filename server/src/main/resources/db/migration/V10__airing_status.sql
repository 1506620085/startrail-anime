-- Calendar estimates only. Never write inferred counts into personal progress.
CREATE FUNCTION catalog_airing(subject bigint, today date) RETURNS text
LANGUAGE sql STABLE AS $$
    SELECT CASE
        WHEN s.premiere>today AND e.aired=0 THEN '未开播'
        WHEN s.premiere>today THEN '待确认'
        WHEN e.aired>0 AND e.upcoming>0 THEN '预计连载中'
        WHEN e.total>0 AND e.total=e.aired AND e.total=e.distinct_sorts
             AND e.total=coalesce(s.planned,box.episodes) THEN '预计完结'
        ELSE '待确认' END
    FROM subjects s
    CROSS JOIN LATERAL (
        SELECT count(*) total,count(DISTINCT sort) distinct_sorts,
               count(*) FILTER (WHERE airdate<=today) aired,
               count(*) FILTER (WHERE airdate>today) upcoming
        FROM episodes WHERE subject_id=s.id AND active AND category=0
    ) e
    CROSS JOIN LATERAL (
        SELECT CASE WHEN count(*)=1 THEN max(m[1]::integer) END episodes
        FROM regexp_matches(s.infobox,'^\|[ \t]*(?:话数|集数)[ \t]*=[ \t]*([1-9][0-9]{0,4})[ \t]*$','gn') m
    ) box
    WHERE s.id=subject
$$;
