CREATE TABLE media_objects (
    sha256 varchar(64) PRIMARY KEY CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    object_key text UNIQUE NOT NULL,
    byte_size bigint NOT NULL CHECK (byte_size > 0),
    mime text NOT NULL,
    width integer NOT NULL CHECK (width>0),
    height integer NOT NULL CHECK (height>0),
    created_at timestamptz NOT NULL DEFAULT now(),
    verified_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE poster_bindings (
    bangumi_id bigint REFERENCES subjects(bangumi_id),
    variant text NOT NULL DEFAULT 'master',
    active_sha256 varchar(64) REFERENCES media_objects,
    state text NOT NULL CHECK (state IN ('FETCHING','READY','ABSENT','RETRY_AT','REPAIR')),
    lease uuid,
    lease_until timestamptz,
    failures integer NOT NULL DEFAULT 0,
    retry_at timestamptz,
    last_error text,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(bangumi_id,variant),
    CHECK ((lease IS NULL) = (lease_until IS NULL)),
    CHECK (state!='FETCHING' OR lease IS NOT NULL),
    CHECK (lease IS NULL OR state IN ('FETCHING','READY','REPAIR')),
    CHECK ((state IN ('READY','REPAIR')) = (active_sha256 IS NOT NULL))
);
CREATE INDEX posters_by_hash ON poster_bindings(active_sha256);
