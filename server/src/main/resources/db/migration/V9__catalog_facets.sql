ALTER TABLE subjects ADD COLUMN facets jsonb NOT NULL DEFAULT
    '{"regions":["待确认"],"groups":["待确认"],"source":"待确认","genres":[],"audiences":[],"origins":[],"forms":[],"hints":[],"conflict":false}';
ALTER TABLE users ADD COLUMN catalog_preferences jsonb NOT NULL DEFAULT
    '{"regions":[],"platforms":[],"searchAll":true,"preferChinese":false}';
CREATE INDEX subjects_facets ON subjects USING gin(facets jsonb_path_ops) WHERE visible;
CREATE INDEX subjects_platform ON subjects(platform,id) WHERE visible;
