-- Avoid a scan per subject when checking child references during staging cleanup.
CREATE INDEX stage_episodes_parent ON stage_episodes(run_id,parent_id);
CREATE INDEX stage_relations_target ON stage_relations(run_id,target_id);
