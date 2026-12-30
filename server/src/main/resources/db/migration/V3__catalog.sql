CREATE TABLE subjects (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    bangumi_id bigint NOT NULL UNIQUE CHECK (bangumi_id > 0),
    name_cn text NOT NULL DEFAULT '',
    original_name text NOT NULL,
    summary text NOT NULL DEFAULT '',
    platform text NOT NULL DEFAULT '',
    premiere date,
    planned integer CHECK (planned > 0),
    source_total integer CHECK (source_total >= 0),
    visible boolean NOT NULL DEFAULT true,
    synced_at timestamptz NOT NULL DEFAULT now(),
    source_updated_at timestamptz
);
CREATE INDEX subjects_premiere ON subjects(premiere, id) WHERE visible;
CREATE TABLE subject_stats (
    subject_id bigint PRIMARY KEY REFERENCES subjects,
    score numeric(4,2) CHECK (score BETWEEN 0 AND 10),
    synced_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE subject_names (
    subject_id bigint NOT NULL REFERENCES subjects,
    normalized text NOT NULL,
    name text NOT NULL,
    PRIMARY KEY(subject_id,normalized)
);
CREATE INDEX names_lookup ON subject_names(normalized text_pattern_ops);
CREATE TABLE subject_tags (
    subject_id bigint NOT NULL REFERENCES subjects,
    normalized text NOT NULL,
    tag text NOT NULL,
    PRIMARY KEY(subject_id,normalized)
);
CREATE INDEX tags_lookup ON subject_tags(normalized,subject_id);
-- Linked targets can arrive later. Only locally visible endpoints are served.
CREATE TABLE subject_relations (
    subject_id bigint NOT NULL REFERENCES subjects,
    target_bangumi_id bigint NOT NULL CHECK (target_bangumi_id > 0),
    relation text NOT NULL,
    position integer NOT NULL,
    PRIMARY KEY(subject_id,target_bangumi_id,relation)
);
CREATE INDEX related_target ON subject_relations(target_bangumi_id);
CREATE TABLE episodes (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    bangumi_episode_id bigint NOT NULL UNIQUE CHECK (bangumi_episode_id > 0),
    subject_id bigint NOT NULL REFERENCES subjects,
    category integer NOT NULL,
    sort numeric NOT NULL,
    name_cn text NOT NULL DEFAULT '',
    original_name text NOT NULL DEFAULT '',
    airdate date,
    active boolean NOT NULL DEFAULT true
);
CREATE INDEX episode_order ON episodes(subject_id,category,sort,id) WHERE active;
CREATE INDEX episode_airdate ON episodes(airdate,subject_id) WHERE active AND category=0;
