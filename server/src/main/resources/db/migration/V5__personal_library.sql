CREATE TABLE library_entries (
    user_id uuid REFERENCES users,
    subject_id bigint REFERENCES subjects,
    favorite boolean NOT NULL DEFAULT false,
    planned_watch boolean NOT NULL DEFAULT false,
    whole boolean NOT NULL DEFAULT false,
    whole_listed integer,
    whole_planned integer,
    version bigint NOT NULL DEFAULT 0,
    review_version bigint NOT NULL DEFAULT 0,
    last_watch_at timestamptz,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(user_id, subject_id),
    CHECK (whole = (whole_listed IS NOT NULL))
);
CREATE INDEX library_recent ON library_entries(user_id, last_watch_at DESC NULLS LAST, subject_id);
CREATE INDEX library_updates ON library_entries(user_id, updated_at DESC, subject_id DESC);

ALTER TABLE episodes ADD CONSTRAINT episodes_subject_pair UNIQUE(subject_id,id);
CREATE TABLE episode_watches (
    user_id uuid NOT NULL,
    subject_id bigint NOT NULL,
    episode_id bigint NOT NULL,
    watched_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(user_id, episode_id),
    FOREIGN KEY(user_id,subject_id) REFERENCES library_entries,
    FOREIGN KEY(subject_id,episode_id) REFERENCES episodes(subject_id,id)
);
CREATE INDEX watches_subject ON episode_watches(user_id,subject_id,episode_id);

CREATE TABLE reviews (
    user_id uuid NOT NULL,
    subject_id bigint NOT NULL,
    body text NOT NULL CHECK (char_length(body) BETWEEN 1 AND 5000),
    version bigint NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(user_id,subject_id),
    FOREIGN KEY(user_id,subject_id) REFERENCES library_entries
);

-- Keep the exact request fields and the original batch result, never note text.
CREATE TABLE idempotency_records (
    user_id uuid NOT NULL,
    operation text NOT NULL,
    request_key uuid NOT NULL,
    subject_id bigint NOT NULL,
    requested_version bigint NOT NULL,
    result_version bigint NOT NULL,
    added bigint[] NOT NULL,
    expires_at timestamptz NOT NULL DEFAULT now()+interval '24 hours',
    PRIMARY KEY(user_id,operation,request_key),
    FOREIGN KEY(user_id,subject_id) REFERENCES library_entries
);
CREATE INDEX idempotency_expiry ON idempotency_records(expires_at);

-- A shared projection for detail, lists, counts and the home page. Dates use
-- the business clock supplied by the application. A detail can have no entry.
CREATE FUNCTION library_progress(owner_id uuid, today date, target bigint)
RETURNS TABLE (
    subject_id bigint, favorite boolean, planned_watch boolean, whole boolean,
    version bigint, review_version bigint, last_watch_at timestamptz, updated_at timestamptz,
    has_review boolean, listed integer, aired integer, watched integer, next_id bigint,
    state text, needs_check boolean, can_whole boolean
) LANGUAGE sql STABLE AS $$
    SELECT s.id, coalesce(l.favorite,false), coalesce(l.planned_watch,false), coalesce(l.whole,false),
        coalesce(l.version,0),coalesce(l.review_version,0),l.last_watch_at,l.updated_at,
        EXISTS(SELECT 1 FROM reviews r WHERE r.user_id=owner_id AND r.subject_id=s.id),
        a.listed,a.aired,a.watched,
        CASE WHEN l.whole THEN NULL ELSE a.next_id END,
        CASE WHEN l.whole OR (s.planned=a.listed AND a.listed=a.aired AND a.aired=a.watched
                        AND a.unique_sorts=a.listed AND (s.premiere IS NULL OR s.premiere<=today)) THEN 'DONE'
             WHEN a.watched>0 THEN 'WATCHING'
             WHEN l.planned_watch THEN 'PLANNED'
             ELSE 'NONE' END,
        coalesce(a.rescheduled OR a.unique_sorts<>a.listed OR a.listed>s.planned OR
            (l.whole AND (l.whole_listed<>a.listed OR l.whole_planned IS DISTINCT FROM s.planned OR a.future>0)),false),
        (s.premiere IS NOT NULL AND s.premiere<=today OR a.aired>0)
          AND (s.premiere IS NULL OR s.premiere<=today) AND a.future=0
          AND (s.planned IS NULL OR a.listed<>s.planned OR a.aired<>a.listed OR a.unique_sorts<>a.listed)
    FROM subjects s
    LEFT JOIN library_entries l ON l.user_id=owner_id AND l.subject_id=s.id
    CROSS JOIN LATERAL (
        SELECT count(*)::int listed,count(DISTINCT e.sort)::int unique_sorts,
          count(*) FILTER (WHERE e.airdate<=today)::int aired,
          count(*) FILTER (WHERE e.airdate>today)::int future,
          count(w.episode_id)::int watched,
          (array_agg(e.id ORDER BY e.sort,e.id) FILTER (WHERE e.airdate<=today AND w.episode_id IS NULL))[1] next_id,
          bool_or(w.episode_id IS NOT NULL AND e.airdate>today) rescheduled
        FROM episodes e
        LEFT JOIN episode_watches w ON w.user_id=owner_id AND w.episode_id=e.id
        WHERE e.subject_id=s.id AND e.active AND e.category=0
    ) a
    WHERE s.visible AND (s.id=target OR (target IS NULL AND l.subject_id IS NOT NULL))
$$;
