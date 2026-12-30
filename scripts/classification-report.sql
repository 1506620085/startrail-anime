-- Read-only. Counts the visible archive-backed catalog, excluding API-only test rows.
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;
SELECT h.source_time,r.parser_version,r.sha256,r.report
FROM archive_head h JOIN archive_runs r ON h.run_id=r.id;

SELECT facets->>'source' AS evidence, count(*) AS titles,
       count(*) FILTER (WHERE (facets->>'conflict')::boolean) AS conflicts,
       count(*) FILTER (WHERE jsonb_array_length(facets->'regions')>1) AS multiple_regions,
       count(*) FILTER (WHERE jsonb_array_length(facets->'hints')>0) AS with_hints
FROM subjects WHERE visible AND archive_hash IS NOT NULL GROUP BY 1 ORDER BY 1;

SELECT jsonb_array_elements_text(facets->'groups') AS region_group,count(*) AS titles
FROM subjects WHERE visible AND archive_hash IS NOT NULL GROUP BY 1 ORDER BY 2 DESC;

SELECT source_platform,platform,count(*) AS titles
FROM subjects WHERE visible AND archive_hash IS NOT NULL GROUP BY 1,2 ORDER BY 1,2;

SELECT catalog_airing(id,(now() AT TIME ZONE 'Asia/Shanghai')::date) AS estimate,count(*) AS titles
FROM subjects WHERE visible AND archive_hash IS NOT NULL GROUP BY 1;

SELECT bangumi_id,coalesce(nullif(name_cn,''),original_name) AS title,
       facets->'regions' AS regions,facets->'hints' AS conflicting_tags
FROM subjects WHERE visible AND archive_hash IS NOT NULL AND (facets->>'conflict')::boolean
ORDER BY bangumi_id;
COMMIT;
