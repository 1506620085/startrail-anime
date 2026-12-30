-- Use the same completion rules as the library. A last_watch_at timestamp
-- survives undo and completion, so it cannot be the source of truth.
CREATE OR REPLACE VIEW sync_followed AS
    SELECT DISTINCT e.subject_id FROM library_entries e
    CROSS JOIN LATERAL library_progress(e.user_id,(now() AT TIME ZONE 'Asia/Shanghai')::date,e.subject_id) p
    WHERE NOT e.whole AND p.state IN ('PLANNED','WATCHING');
