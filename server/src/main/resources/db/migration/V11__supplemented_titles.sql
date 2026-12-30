-- Only fields actually supplied by an explicit Bangumi lookup take precedence.
-- A later API refresh can still correct them. Archive statistics and dates keep moving.
ALTER TABLE subjects
    ADD COLUMN supplemented_cn boolean NOT NULL DEFAULT false,
    ADD COLUMN supplemented_original boolean NOT NULL DEFAULT false,
    ADD COLUMN supplemented_summary boolean NOT NULL DEFAULT false;

CREATE FUNCTION preserve_supplemented_titles() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.supplemented_cn THEN NEW.name_cn := OLD.name_cn; END IF;
    IF OLD.supplemented_original THEN NEW.original_name := OLD.original_name; END IF;
    IF OLD.supplemented_summary THEN NEW.summary := OLD.summary; END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER archive_preserve_supplements BEFORE UPDATE OF archive_hash ON subjects
    FOR EACH ROW WHEN (OLD.supplemented_cn OR OLD.supplemented_original OR OLD.supplemented_summary)
    EXECUTE FUNCTION preserve_supplemented_titles();

-- Old archives sometimes have 中文名 only in the infobox. Repair without a reimport.
WITH repaired AS (
    UPDATE subjects s SET name_cn=btrim(substring(infobox FROM '(?n)^\|中文名[ \t]*=[ \t]*([^{}|\r\n]+)'), E' \t')
    WHERE name_cn='' AND infobox ~ '(?n)^\|中文名[ \t]*=[ \t]*[^{}|\r\n]+'
      AND NOT EXISTS(SELECT FROM catalog_overrides WHERE kind='subject' AND source_id=s.bangumi_id)
    RETURNING id,name_cn
)
INSERT INTO subject_names(subject_id,normalized,name,from_archive)
SELECT id,lower(normalize(name_cn,NFKC)),name_cn,true FROM repaired WHERE length(name_cn) BETWEEN 1 AND 512
ON CONFLICT DO NOTHING;
