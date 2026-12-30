CREATE TABLE sync_jobs (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    kind text NOT NULL CHECK(kind IN ('ARCHIVE','DISCOVER','REFRESH')),
    target text NOT NULL,
    window_key text NOT NULL,
    priority integer NOT NULL,
    state text NOT NULL DEFAULT 'QUEUED' CHECK(state IN ('QUEUED','RUNNING','RETRY','FAILED','DONE')),
    cursor_pos integer NOT NULL DEFAULT 0,
    expected integer,
    attempts integer NOT NULL DEFAULT 0,
    ready_at timestamptz NOT NULL DEFAULT now(),
    lease uuid, lease_until timestamptz,
    last_error text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(kind,target,window_key),
    CHECK((state='RUNNING')=(lease IS NOT NULL AND lease_until IS NOT NULL))
);
CREATE UNIQUE INDEX sync_active ON sync_jobs(kind,target) WHERE state IN ('QUEUED','RUNNING','RETRY');
CREATE INDEX sync_ready ON sync_jobs(priority,ready_at,id) WHERE state IN ('QUEUED','RETRY','RUNNING');
CREATE TABLE sync_runs (
    lease uuid PRIMARY KEY,
    job_id bigint NOT NULL REFERENCES sync_jobs,
    started_at timestamptz NOT NULL DEFAULT now(),
    ended_at timestamptz,
    outcome text NOT NULL DEFAULT 'RUNNING',
    detail text
);
CREATE TABLE discovery_items (
    job_id bigint REFERENCES sync_jobs,
    bangumi_id bigint NOT NULL,
    allowed boolean NOT NULL,
    PRIMARY KEY(job_id,bangumi_id)
);
CREATE TABLE upstream_budget (
    singleton boolean PRIMARY KEY DEFAULT true CHECK(singleton),
    next_at timestamptz NOT NULL DEFAULT now()
);
INSERT INTO upstream_budget DEFAULT VALUES;

CREATE TABLE archive_assets (
    sha256 text PRIMARY KEY CHECK(sha256 ~ '^[a-f0-9]{64}$'),
    asset_id bigint NOT NULL,
    filename text NOT NULL,
    source_time timestamptz NOT NULL,
    byte_size bigint NOT NULL,
    verified_at timestamptz
);
CREATE TABLE archive_runs (
    id uuid PRIMARY KEY,
    job_id bigint NOT NULL REFERENCES sync_jobs,
    sha256 text NOT NULL REFERENCES archive_assets,
    parser_version integer NOT NULL,
    base_run uuid REFERENCES archive_runs,
    lease uuid NOT NULL,
    state text NOT NULL CHECK(state IN ('STAGING','FAILED','PUBLISHED')),
    started_at timestamptz NOT NULL DEFAULT now(),
    completed_at timestamptz,
    downloaded bigint NOT NULL DEFAULT 0,
    report jsonb NOT NULL DEFAULT '{}',
    UNIQUE(job_id,sha256,parser_version)
);
CREATE UNIQUE INDEX archive_published ON archive_runs(sha256,parser_version) WHERE state='PUBLISHED';
CREATE TABLE archive_head (
    singleton boolean PRIMARY KEY DEFAULT true CHECK(singleton),
    run_id uuid REFERENCES archive_runs,
    source_time timestamptz
);
INSERT INTO archive_head DEFAULT VALUES;

CREATE TABLE archive_members (
    run_id uuid REFERENCES archive_runs,
    member text NOT NULL,
    input_count bigint NOT NULL, filtered bigint NOT NULL, selected bigint NOT NULL,
    duplicates bigint NOT NULL, missing_date bigint NOT NULL, invalid_date bigint NOT NULL,
    bytes bigint NOT NULL,
    PRIMARY KEY(run_id,member),
    CHECK(input_count=filtered+selected+duplicates)
);

CREATE TABLE stage_subjects (
    run_id uuid REFERENCES archive_runs, source_id bigint NOT NULL,
    payload jsonb NOT NULL, fingerprint text NOT NULL,
    stats jsonb NOT NULL, stats_hash text NOT NULL,
    PRIMARY KEY(run_id,source_id)
);
CREATE TABLE stage_episodes (
    run_id uuid REFERENCES archive_runs, source_id bigint NOT NULL, parent_id bigint NOT NULL,
    payload jsonb NOT NULL, fingerprint text NOT NULL,
    PRIMARY KEY(run_id,source_id),
    FOREIGN KEY(run_id,parent_id) REFERENCES stage_subjects
);
CREATE TABLE stage_relations (
    run_id uuid REFERENCES archive_runs, parent_id bigint NOT NULL, target_id bigint NOT NULL,
    relation text NOT NULL, position integer NOT NULL, fingerprint text NOT NULL,
    PRIMARY KEY(run_id,parent_id,target_id,relation),
    FOREIGN KEY(run_id,parent_id) REFERENCES stage_subjects,
    FOREIGN KEY(run_id,target_id) REFERENCES stage_subjects
);

ALTER TABLE subjects ADD COLUMN archive_hash text, ADD COLUMN archive_missing_since timestamptz,
    ADD COLUMN missing_snapshots integer NOT NULL DEFAULT 0,
    ADD COLUMN infobox text, ADD COLUMN source_platform integer,
    ADD COLUMN api_observed_at timestamptz;
UPDATE subjects SET api_observed_at=synced_at;
ALTER TABLE episodes ADD COLUMN archive_hash text, ADD COLUMN archive_missing_since timestamptz,
    ADD COLUMN description text, ADD COLUMN duration text, ADD COLUMN api_observed_at timestamptz;
UPDATE episodes e SET api_observed_at=s.api_observed_at FROM subjects s WHERE s.id=e.subject_id;
ALTER TABLE subject_stats ADD COLUMN stats_hash text, ADD COLUMN ranking integer, ADD COLUMN voters integer,
    ADD COLUMN api_observed_at timestamptz;
UPDATE subject_stats SET api_observed_at=synced_at;
ALTER TABLE subject_relations ADD COLUMN archive_hash text, ADD COLUMN archive_missing_since timestamptz,
    ADD COLUMN api_observed_at timestamptz;
UPDATE subject_relations r SET api_observed_at=s.api_observed_at FROM subjects s WHERE r.subject_id=s.id;
ALTER TABLE subject_names ADD COLUMN from_archive boolean NOT NULL DEFAULT false;
ALTER TABLE subject_tags ADD COLUMN from_archive boolean NOT NULL DEFAULT false;
CREATE INDEX episodes_by_date ON episodes(airdate,id) WHERE active AND category=0;
CREATE INDEX subjects_freshness ON subjects(api_observed_at NULLS FIRST) WHERE visible;

-- Pin an individual subject or episode against automatic writes, retaining its current values.
CREATE TABLE catalog_overrides (
    kind text NOT NULL CHECK(kind IN ('subject','episode')), source_id bigint NOT NULL,
    reason text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(kind,source_id)
);

-- The worker only needs an aggregate list of tracked titles.
CREATE VIEW sync_followed AS
    SELECT DISTINCT subject_id FROM library_entries
    WHERE NOT whole AND (planned_watch OR last_watch_at IS NOT NULL);

CREATE VIEW archive_coverage AS
    SELECT r.id,r.state,r.sha256,r.parser_version,r.started_at,r.completed_at,r.downloaded,
           r.report,m.member,m.input_count,m.filtered,m.selected,m.duplicates,m.missing_date,m.invalid_date,m.bytes
    FROM archive_runs r LEFT JOIN archive_members m ON m.run_id=r.id;
