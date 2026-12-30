-- Only the public, non-restricted animation search has this cache. Upstream order is
-- preserved by a JSON array. Local IDs and visibility are resolved on every read.
CREATE TABLE search_cache (
    query_hash bytea NOT NULL,
    page_offset integer NOT NULL CHECK(page_offset BETWEEN 0 AND 10000),
    items jsonb NOT NULL CHECK(jsonb_typeof(items)='array' AND jsonb_array_length(items)<=20),
    next_cursor bigint,
    fetched_at timestamptz NOT NULL,
    hits integer NOT NULL DEFAULT 0,
    PRIMARY KEY(query_hash,page_offset)
);
CREATE INDEX search_cache_age ON search_cache(fetched_at);
