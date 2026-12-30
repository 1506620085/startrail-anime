-- Search results may arrive before a subject is imported. A hint never grants visibility.
CREATE TABLE poster_sources (
    bangumi_id bigint PRIMARY KEY CHECK (bangumi_id > 0),
    source_url text NOT NULL CHECK (length(source_url) BETWEEN 1 AND 512),
    observed_at timestamptz NOT NULL DEFAULT now()
);
