-- Knowledge packs (prepared knowledge of one connection: reviewed descriptions, joins, preferred paths, glossary
-- meanings and verified examples) are imported through the same job history as the other metadata files.
alter table metadata_import_job drop constraint if exists metadata_import_job_artifact_check;
alter table metadata_import_job add constraint metadata_import_job_artifact_check
    check (artifact in ('GLOSSARY', 'CATALOG', 'RELATIONSHIPS', 'BUNDLE', 'KNOWLEDGE'));
