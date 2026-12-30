-- A successful empty list is different from a resource that has never been checked.
ALTER TABLE subjects ADD COLUMN episodes_checked_at timestamptz,
    ADD COLUMN relations_checked_at timestamptz;
ALTER TABLE subject_relations ADD COLUMN preview_name text,
    ADD COLUMN preview_cn text, ADD COLUMN preview_hidden boolean NOT NULL DEFAULT false;

ALTER TABLE sync_jobs DROP CONSTRAINT sync_jobs_kind_check;
ALTER TABLE sync_jobs ADD CONSTRAINT sync_jobs_kind_check
    CHECK(kind IN ('ARCHIVE','DISCOVER','REFRESH','EPISODES','RELATIONS'));

-- A worker never needs an account identifier or the contents of a review.
CREATE VIEW sync_favorites AS SELECT DISTINCT subject_id FROM library_entries WHERE favorite;

-- Request attempts only. No keywords, URLs, addresses or user identifiers.
CREATE TABLE upstream_metrics (
    day date NOT NULL DEFAULT (now() AT TIME ZONE 'Asia/Shanghai')::date,
    kind text NOT NULL, calls bigint NOT NULL, failures bigint NOT NULL,
    elapsed_ms bigint NOT NULL, consecutive integer NOT NULL, paused_until timestamptz,
    PRIMARY KEY(day,kind)
);
